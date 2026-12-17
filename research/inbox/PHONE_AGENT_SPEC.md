# Phone Server — Lightweight Intelligent Agent Specification

**Status**: Research artifact (no code, no builds)  
**Date**: 2026-12-17  
**Scope**: Full phone control via natural language/text/voice with safety gates

---

## 1. Current Capability Inventory (from codebase)

### 1.1 Manifest-Declared Permissions (28 total)
| Permission | Type | Runtime? | Notes |
|------------|------|----------|-------|
| CAMERA | Dangerous | Yes | IPCam foreground service |
| RECORD_AUDIO | Dangerous | Yes | IPCam microphone + automation TTS not needed |
| FOREGROUND_SERVICE_CAMERA | Normal | No | Camera service |
| FOREGROUND_SERVICE_MICROPHONE | Normal | No | Camera service |
| INTERNET | Normal | No | All network |
| ACCESS_NETWORK_STATE | Normal | No | |
| ACCESS_WIFI_STATE | Normal | No | |
| CHANGE_WIFI_STATE | Dangerous | Yes | Wi-Fi toggle |
| NEARBY_WIFI_DEVICES | Dangerous (33+) | Yes | Wi-Fi Direct/repeater |
| ACCESS_FINE_LOCATION | Dangerous | Yes (≤32) | Wi-Fi Direct needs location on old Android |
| ACCESS_COARSE_LOCATION | Dangerous | Yes (≤32) | |
| CHANGE_WIFI_MULTICAST_STATE | Normal | No | mDNS discovery |
| WAKE_LOCK | Normal | No | ServerPower, Camera |
| VIBRATE | Normal | No | Automation |
| KILL_BACKGROUND_PROCESSES | Normal | No | Automation stop_app |
| BLUETOOTH | Normal | No (≤30) | Legacy |
| BLUETOOTH_CONNECT | Dangerous (31+) | Yes | Bluetooth toggle, bonded devices |
| USE_BIOMETRIC | Normal | No | App lock |
| FOREGROUND_SERVICE | Normal | No | Server service |
| FOREGROUND_SERVICE_SPECIAL_USE | Normal | No | Server + Wake listener |
| RECEIVE_BOOT_COMPLETED | Normal | No | Autostart |
| POST_NOTIFICATIONS | Dangerous (33+) | Yes | Dashboard alerts |
| USE_FULL_SCREEN_INTENT | Dangerous (31+) | Yes | Dock mode |
| REQUEST_IGNORE_BATTERY_OPTIMIZATIONS | Normal | No | Battery exemption requests |
| REQUEST_INSTALL_PACKAGES | Dangerous | Yes | APK installs from dashboard |
| READ_EXTERNAL_STORAGE | Dangerous | Yes | Legacy (≤29) |
| WRITE_EXTERNAL_STORAGE | Dangerous | Yes (≤29) | Legacy |
| MANAGE_EXTERNAL_STORAGE | Dangerous (30+) | Yes | SD/USB app data |
| PACKAGE_USAGE_STATS | Special | No (system) | App usage for "recent" filter |

### 1.2 Core Runtime Capabilities (from actual services)

| Capability | Service/Class | Key Actions | Safety Notes |
|------------|---------------|-------------|--------------|
| **Camera** | `CameraService` | photo, record, live view, monitor (motion), torch, announce (TTS), switch camera | Foreground service, explicit arm/stop, wake lock only while active |
| **Microphone** | `Microphone` (inside CameraService) | live listen (base64 PCM chunks), optional WAV recording | 30-min max session, 16kHz mono, separate RECORD_AUDIO permission |
| **Wi-Fi** | `PhoneControl.setWifi` | enable/disable via `svc wifi` (root/local-adb/Shizuku) → settings panel fallback | Requires CHANGE_WIFI_STATE |
| **Mobile Data** | `PhoneControl.setMobileData` | enable/disable via `svc data` → settings panel | |
| **Bluetooth** | `PhoneControl.setBluetooth` | enable/disable via `svc bluetooth` → settings panel | Requires BLUETOOTH_CONNECT (31+) |
| **Hotspot** | `PhoneControl.setHotspot` | enable/disable via `svc tethering` → settings panel | |
| **Airplane Mode** | `PhoneControl.setAirplaneMode` | global setting → settings panel | Root/Shizuku only for direct |
| **Location** | `PhoneControl.setLocation` | secure setting location_mode 0/3 → settings panel | |
| **Brightness** | `PhoneControl.setBrightness` | system setting (0-255) | Needs WRITE_SETTINGS or Shizuku |
| **Auto-Brightness** | `PhoneControl.setAutoBrightness` | system setting | |
| **Rotation** | `PhoneControl.setRotation` | accelerometer_rotation 0/1 | |
| **Screen Timeout** | `PhoneControl.setScreenTimeout` | screen_off_timeout ms | |
| **Volume** | `PhoneControl.setVolume` | stream + 0-100% (Shizuku preferred, else AudioManager) | |
| **Do Not Disturb** | `PhoneControl.setDnd` | zen_mode 0-3 (root/Shizuku → notification policy) | |
| **Lock Screen** | `PhoneControl.lockNow` | Device Admin required | |
| **Screenshot** | `PhoneControl.takeScreenshot` | screencap (root/Shizuku) → /sdcard/ | |
| **Shell** | `PhoneControl.shell` | root → local-adb → Shizuku (full command) | **Highest risk** |
| **App Control** | `PhoneControl.listApps` + bulk | list (all/recent/system/user/disabled), open, stop, clear cache, enable/disable, uninstall (user apps), permissions, notifications, battery, storage | Shizuku/Device Owner for mutating |
| **Tailscale** | `Tailscale` | up/down, auth key, hostname, routes, exit node, serve/funnel, cert, logout | Persistent auth key in file (0600) |
| **Automation** | `AutomationCore` | 15 triggers, 9 conditions, 28 actions | Rules stored in Config JSON |
| **TTS** | `TextToSpeech` (CameraService, Routines, Automation) | speak(text) | Camera announce, automation action, briefings |
| **Vibrate** | `Vibrator` (Automation) | pattern or default | |
| **Media Controls** | `Automation` | play/pause/next/prev | Broadcast intent |
| **HTTP Request** | `Automation.ACTION_HTTP_REQUEST` | arbitrary URL, method, headers, body | **Network egress** |
| **MQTT Publish** | `Automation.ACTION_MQTT_PUBLISH` | topic, payload | |
| **Power Profiles** | `Power.apply` | balanced, performance, battery-saver, ultimate | ServerPower wake locks |
| **Backup/Restore** | `BackupJob` | prepare, status, file, save | Proot tar.gz |
| **Cluster** | `Cluster` | discover, join, leave, status, modules, wake | mDNS + signed UDP |
| **Wake Listener** | `WakeListenerService` | :wake process on 8899 UDP | Signed requests from paired phones |
| **Dock Mode** | `DockActivity` + `DockDream` | full-screen clock, screensaver | USE_FULL_SCREEN_INTENT |
| **Desktop Webcam** | `DesktopWebcamService` | MJPEG stream from camera | Separate foreground service |
| **Shizuku** | `ShizukuBridge` | shell, pm, am, settings, screenshot | User-granted ADB-level |
| **Device Admin** | `PhoneAdmin` | lock, wipe, reset password | User-activated |
| **Local ADB** | `LocalAdbBridge` | paired TCP localhost shell | Wireless ADB pairing |

---

## 2. Comprehensive Task Catalog (All Actual Permissions)

Each task: **voice command** | **intent** | **action** | **contextual suggestions** | **risk level** | **rollback**

### 2.1 Camera & Microphone (CAMERA, RECORD_AUDIO)

| # | Voice Command | Intent | Action | Contextual Suggestions | Risk | Rollback |
|---|---------------|--------|--------|------------------------|------|----------|
| 1 | "Start camera" / "Open camera" | Live view | `camera live/start {id: last_used}` | Last camera used (pref), list cameras (front/rear/external), suggest torch if dark (lux < 50) | ⚠️ **Alert** (camera indicator) | `camera live/stop` |
| 2 | "Take photo" / "Photo" | Still capture | `camera photo {id, flash?}` | Last used camera, suggest flash if dark, show resolution options (720p/1080p/4K) | ⚠️ **Alert** (shutter sound) | Delete file (user action) |
| 3 | "Record video" / "Start recording" | Video capture | `camera record {id, flash?}` | Last camera, max clip length (pref), storage quota check | ⚠️ **Confirm** (recording indicator) | `camera stop` → file saved |
| 4 | "Stop camera" / "Close camera" | Stop all | `camera stop` + `camera live/stop` | — | ✅ Safe | N/A |
| 5 | "Switch camera" / "Use front camera" | Change source | `camera live/start {id: front}` | List available cameras with facing, flash availability | ⚠️ Alert | Previous camera |
| 6 | "Turn on flashlight" / "Torch on" | Torch | `camera torch {id, enabled: true}` | Only cameras with flash, warn if other camera live | ⚠️ Alert | `torch {enabled: false}` |
| 7 | "Start monitoring" / "Watch for motion" | Motion detect + record | `camera monitor/start {id, mode: motion}` | Sensitivity (pref), resolution, clip length, storage quota | ⚠️ **Confirm** (continuous) | `monitor/stop` |
| 8 | "Stop monitoring" | Stop motion | `camera monitor/stop` | — | ✅ Safe | N/A |
| 9 | "Announce [text]" / "Say [text]" | TTS over camera speaker | `camera announce {text}` | Last announcement, length ≤500 chars | ⚠️ Alert (audible) | Stop speaking |
| 10 | "Listen to microphone" / "Open mic" | Live audio stream | `camera microphone/start {record: false}` | Suggest output: phone speaker / Bluetooth (list bonded) | ⚠️ **Confirm** (mic indicator) | `microphone/stop` |
| 11 | "Record audio" / "Start voice memo" | Audio recording | `camera microphone/start {record: true}` | Max 30 min, WAV 16kHz mono, storage check | ⚠️ **Confirm** (recording) | `microphone/stop` → file |
| 12 | "Stop listening" / "Close microphone" | Stop audio | `camera microphone/stop` | — | ✅ Safe | N/A |

**Contextual Memory**: `last_camera_id`, `last_mic_output_device`, `camera_prefs_per_id` (resolution, fps, rotation, mode, sensitivity, clip_seconds, quota_mb)

---

### 2.2 Network & Connectivity (CHANGE_WIFI_STATE, BLUETOOTH_CONNECT, etc.)

| # | Voice Command | Intent | Action | Contextual Suggestions | Risk | Rollback |
|---|---------------|--------|--------|------------------------|------|----------|
| 13 | "Turn on Wi-Fi" / "Enable Wi-Fi" | Wi-Fi on | `phoneControl.setWifi(true)` | Current SSID, suggest "Forget" if trouble | ⚠️ Alert | `setWifi(false)` |
| 14 | "Turn off Wi-Fi" / "Disable Wi-Fi" | Wi-Fi off | `phoneControl.setWifi(false)` | Warn if server needs LAN | ⚠️ Alert | `setWifi(true)` |
| 15 | "Turn on mobile data" | Data on | `phoneControl.setMobileData(true)` | Warn if metered | ⚠️ Alert | `setMobileData(false)` |
| 16 | "Turn off mobile data" | Data off | `phoneControl.setMobileData(false)` | — | ⚠️ Alert | `setMobileData(true)` |
| 17 | "Turn on Bluetooth" | BT on | `phoneControl.setBluetooth(true)` | List bonded devices, suggest connect last used | ⚠️ Alert | `setBluetooth(false)` |
| 18 | "Turn off Bluetooth" | BT off | `phoneControl.setBluetooth(false)` | Warn if audio streaming | ⚠️ Alert | `setBluetooth(true)` |
| 19 | "Connect to [device]" | BT connect | Open BT settings (no direct API) | List bonded, last connected | ⚠️ Alert | Disconnect |
| 20 | "Turn on hotspot" | Hotspot on | `phoneControl.setHotspot(true)` | Show SSID/password (QR), band (2.4/5GHz) | ⚠️ **Confirm** (shares connection) | `setHotspot(false)` |
| 21 | "Turn off hotspot" | Hotspot off | `phoneControl.setHotspot(false)` | — | ⚠️ Alert | `setHotspot(true)` |
| 22 | "Airplane mode on" | Airplane on | `phoneControl.setAirplaneMode(true)` | **Warn: kills all radios incl. SSH** | 🔴 **Confirm mandatory** | `setAirplaneMode(false)` |
| 23 | "Airplane mode off" | Airplane off | `phoneControl.setAirplaneMode(false)` | — | ⚠️ Alert | `setAirplaneMode(true)` |
| 24 | "Turn on location" / "Enable GPS" | Location on | `phoneControl.setLocation(true)` | High accuracy vs battery saver | ⚠️ Alert | `setLocation(false)` |
| 25 | "Turn off location" | Location off | `PhoneControl.setLocation(false)` | — | ⚠️ Alert | `setLocation(true)` |
| 26 | "Start Wi-Fi repeater" | Wi-Fi Direct AP | `WifiRepeater.setEnabled(true)` | Band (auto/2.4/5), show QR, warn STA kept | ⚠️ **Confirm** | `setEnabled(false)` |
| 27 | "Stop Wi-Fi repeater" | Stop repeater | `WifiRepeater.setEnabled(false)` | — | ✅ Safe | N/A |

**Contextual Memory**: `last_wifi_ssid`, `last_bt_device`, `repeater_band_pref`, `hotspot_credentials`

---

### 2.3 Display & Sound (WRITE_SETTINGS, AUDIO)

| # | Voice Command | Intent | Action | Contextual Suggestions | Risk | Rollback |
|---|---------------|--------|--------|------------------------|------|----------|
| 28 | "Set brightness to [0-100]%" | Brightness | `setBrightness(value*2.55)` | Current level, auto-brightness status | ⚠️ Alert | Previous value |
| 29 | "Auto brightness on/off" | Auto-brightness | `setAutoBrightness(true/false)` | — | ⚠️ Alert | Toggle back |
| 30 | "Set volume to [0-100]%" | Media volume | `setVolume(STREAM_MUSIC, level)` | Current %, stream selector (media/alarm/ring) | ⚠️ Alert | Previous |
| 31 | "Mute" / "Unmute" | Volume 0/prev | `setVolume(stream, 0/prev)` | — | ⚠️ Alert | Restore |
| 32 | "Screen timeout [15s/30s/1m/5m/10m/never]" | Timeout | `setScreenTimeout(ms)` | Current timeout | ⚠️ Alert | Previous |
| 33 | "Rotation on/off" / "Auto rotate" | Rotation | `setRotation(true/false)` | Current state | ⚠️ Alert | Toggle |
| 34 | "Do not disturb [off/alarms/priority/all]" | DND | `setDnd(mode)` | Current mode, schedule option | ⚠️ Alert | Previous |
| 35 | "Speak [text]" / "Say [text]" (global) | TTS | `Automation TTS action` | Queue vs flush, language | ⚠️ Alert | Stop |

---

### 2.4 App Management (Shizuku/Device Owner)

| # | Voice Command | Intent | Action | Contextual Suggestions | Risk | Rollback |
|---|---------------|--------|--------|------------------------|------|----------|
| 36 | "Open [app]" | Launch app | `openApp(package)` | Recent apps, search by name | ✅ Safe | Back button |
| 37 | "Close [app]" / "Stop [app]" | Force stop | `stopApp(package)` | Running apps list | ⚠️ Alert (data loss) | Reopen |
| 38 | "Clear cache for [app]" | Clear cache | `clearCache(package)` | App size, last cleared | ⚠️ Alert (login may reset) | N/A |
| 39 | "Disable [app]" | Disable | `setEnabled(package, false)` | System vs user app warning | ⚠️ **Confirm** | `setEnabled(true)` |
| 40 | "Enable [app]" | Enable | `setEnabled(package, true)` | Disabled apps list | ✅ Safe | N/A |
| 41 | "Uninstall [app]" | Uninstall | `uninstallApp(package)` | **User apps only**, size, data warning | 🔴 **Confirm mandatory** | Reinstall (manual) |
| 42 | "Show permissions for [app]" | Permissions | `getAppPermissions(package)` | Grouped by type, granted/denied | ✅ Safe | N/A |
| 43 | "Open [app] settings" | Settings | `openAppInfo(package)` | Direct to permission/notification/battery/storage | ✅ Safe | Back |
| 44 | "List recent apps" | List recent | `listApps("recent")` | Last 7 days usage | ✅ Safe | N/A |
| 45 | "List all apps" | List all | `listApps("all")` | Filter: system/user/disabled | ✅ Safe | N/A |
| 46 | "Bulk stop [apps...]" | Bulk stop | `bulk("stop", packages)` | Select multiple, preview | ⚠️ **Confirm** | Reopen each |
| 47 | "Bulk clear cache [apps...]" | Bulk clear | `bulk("clear", packages)` | Preview total space | ⚠️ Alert | N/A |
| 48 | "Bulk disable [apps...]" | Bulk disable | `bulk("disable", packages)` | System app warning | 🔴 **Confirm mandatory** | Bulk enable |

---

### 2.5 Tailscale (Network Overlay)

| # | Voice Command | Intent | Action | Contextual Suggestions | Risk | Rollback |
|---|---------------|--------|--------|------------------------|------|----------|
| 49 | "Start Tailscale" / "Connect tailnet" | Tailscale up | `tailscale.apply()` | Auth key status, hostname, routes, exit node, tags | ⚠️ Alert (network change) | `tailscale.logout()` |
| 50 | "Stop Tailscale" / "Disconnect tailnet" | Tailscale down | `tailscale.logout()` | — | ⚠️ Alert | Re-apply |
| 51 | "Set Tailscale hostname [name]" | Hostname | `config.tailscaleHostname = name; apply()` | Current hostname, MagicDNS preview | ⚠️ Alert | Previous |
| 52 | "Set exit node [node]" | Exit node | `config.tailscaleExitNode = node; apply()` | Available exit nodes list | ⚠️ **Confirm** (traffic routing) | Clear |
| 53 | "Enable serve / funnel" | Serve/Funnel | `config.tailscaleServe = "tailnet|funnel"; apply()` | Current mode, HTTPS cert status | ⚠️ Alert | Off |
| 54 | "Get Tailscale cert" | Cert | `tailscale.cert(dnsName, certFile, keyFile)` | Domain, cert expiry | ✅ Safe | N/A |

---

### 2.6 Automation (Rules Engine)

| # | Voice Command | Intent | Action | Contextual Suggestions | Risk | Rollback |
|---|---------------|--------|--------|------------------------|------|----------|
| 55 | "Create rule [name] when [trigger] do [action]" | Create rule | `AutomationCore.saveRules()` | Trigger picker (15 types), condition picker (9), action picker (28) | ⚠️ **Confirm** (persistent) | Delete rule |
| 56 | "Enable rule [name]" | Enable | Rule.enabled = true | List rules with status | ✅ Safe | Disable |
| 57 | "Disable rule [name]" | Disable | Rule.enabled = false | — | ✅ Safe | Enable |
| 58 | "Delete rule [name]" | Delete | Remove from list | Show rule summary | 🔴 **Confirm mandatory** | Recreate |
| 59 | "List rules" | List | `loadRules()` | Filter: enabled/disabled | ✅ Safe | N/A |
| 60 | "Run rule [name] now" | Manual trigger | `executeActions()` | Dry-run preview | ⚠️ **Confirm** | N/A (actions execute) |

---

### 2.7 Power & System

| # | Voice Command | Intent | Action | Contextual Suggestions | Risk | Rollback |
|---|---------------|--------|--------|------------------------|------|----------|
| 61 | "Set power profile [balanced/performance/battery/ultimate]" | Power profile | `Power.apply(profile)` | Current profile, battery %, charging | ⚠️ Alert (wake locks) | Previous |
| 62 | "Lock screen" | Lock | `PhoneAdmin.lock()` | Requires Device Admin | ⚠️ **Confirm** | Unlock (PIN/biometric) |
| 63 | "Take screenshot" | Screenshot | `takeScreenshot()` | Save to /sdcard/ | ⚠️ Alert (visual) | Delete file |
| 64 | "Reboot" / "Restart phone" | Reboot | Shell `reboot` (root only) | **Warn: kills everything** | 🔴 **Confirm mandatory** + 2FA | N/A |
| 65 | "Shutdown" | Power off | Shell `reboot -p` (root only) | **Warn: kills everything** | 🔴 **Confirm mandatory** + 2FA | N/A |
| 66 | "Run shell [command]" | Arbitrary shell | `shell(command)` | **Highest risk** — show command preview | 🔴 **Confirm mandatory** + audit log | N/A |
| 67 | "Backup now" | Full backup | `BackupJob.prepare()` → `backupSave()` | Last backup, size, destination | ⚠️ **Confirm** (time/storage) | Restore |
| 68 | "Restore backup" | Restore | `backupFile()` + import | List backups with dates | 🔴 **Confirm mandatory** | N/A |

---

### 2.8 Cluster & Wake

| # | Voice Command | Intent | Action | Contextual Suggestions | Risk | Rollback |
|---|---------------|--------|--------|------------------------|------|----------|
| 69 | "Wake [phone name]" | Wake peer | `WakeListener.sendWake(target)` | Paired phones list, last woken | ⚠️ Alert | N/A |
| 70 | "Join cluster" | Cluster join | `Cluster.join()` | Discovered peers, invite code | ⚠️ **Confirm** | Leave |
| 71 | "Leave cluster" | Cluster leave | `Cluster.leave()` | — | ⚠️ Alert | Rejoin |
| 72 | "Show cluster status" | Status | `Cluster.status()` | Members, modules, health | ✅ Safe | N/A |

---

### 2.9 Dock & Desktop

| # | Voice Command | Intent | Action | Contextual Suggestions | Risk | Rollback |
|---|---------------|--------|--------|------------------------|------|----------|
| 73 | "Start dock mode" | Dock | Launch `DockActivity` | Clock style, brightness, screensaver | ✅ Safe | Exit dock |
| 74 | "Stop dock mode" | Exit dock | Finish activity | — | ✅ Safe | N/A |
| 75 | "Start desktop webcam" | Webcam | `DesktopWebcamService` start | Camera select, resolution | ⚠️ Alert (camera in use) | Stop service |
| 76 | "Stop desktop webcam" | Stop webcam | Stop service | — | ✅ Safe | N/A |

---

## 3. Safety Loop Design

```
┌─────────────────────────────────────────────────────────────────┐
│                    UNDERSTAND (NLU)                             │
│  • Parse intent + entities (camera, wifi, app, etc.)           │
│  • Resolve ambiguities: "camera" → last_used_camera            │
│  • Check preconditions: permission granted, module armed       │
└─────────────────────┬───────────────────────────────────────────┘
                      ▼
┌─────────────────────────────────────────────────────────────────┐
│                    PROPOSE (Contextual)                         │
│  • Show: action summary + target + parameters                  │
│  • Show: contextual suggestions (last used, device state)      │
│  • Show: risk level badge (Safe / Alert / Confirm / Forbidden) │
│  • Show: rollback available                                     │
└─────────────────────┬───────────────────────────────────────────┘
                      ▼
┌─────────────────────────────────────────────────────────────────┐
│                    ALERT (Pre-execution)                        │
│  • Toast/notification: "About to: [action] on [target]"        │
│  • For **Confirm**: modal dialog with "Execute" / "Cancel"     │
│  • For **Confirm mandatory**: +2FA (PIN/biometric) + audit log │
│  • For **Forbidden**: hard block, explain why                  │
└─────────────────────┬───────────────────────────────────────────┘
                      ▼
┌─────────────────────────────────────────────────────────────────┐
│                    EXECUTE (Atomic)                             │
│  • Single-threaded executor (like Jobs.installer)              │
│  • Progress callbacks → live status update                     │
│  • Timeout guards (camera 20s, shell 30s, backup 10m)          │
│  • On failure: auto-rollback where possible                    │
└─────────────────────┬───────────────────────────────────────────┘
                      ▼
┌─────────────────────────────────────────────────────────────────┐
│                    CONFIRM + AUDIT                              │
│  • Toast: "Done: [action] — [result summary]"                  │
│  • Local audit log: timestamp, intent, action, result, user    │
│  • Update contextual memory (last_camera, last_bt_device...)   │
│  • Metrics: latency p50/p95 per action type                    │
└─────────────────────────────────────────────────────────────────┘
```

### 3.1 Risk Level Definitions

| Level | Badge | Behavior | Examples |
|-------|-------|----------|----------|
| **Safe** | ✅ | Execute immediately, toast result | List apps, show status, open settings |
| **Alert** | ⚠️ | Toast "About to...", 2s delay, then execute | Toggle Wi-Fi, take photo, set brightness |
| **Confirm** | 🔶 | Modal dialog: "Execute [action]?" + "Cancel" | Record video, start monitoring, disable app, bulk actions |
| **Confirm Mandatory** | 🔴 | Modal + **PIN/biometric** + audit log entry | Airplane mode, reboot, shutdown, uninstall, shell, restore backup |
| **Forbidden** | 🚫 | Hard block, explain why | Silent audio record, background camera, delete system data, send data without consent |

### 3.2 Never-Auto-Execute List (Hardcoded Forbidden)

1. **Silent microphone recording** — `microphone/start {record:true}` without explicit Confirm Mandatory
2. **Background camera capture** — photo/video/monitor without visible indicator (foreground service notification)
3. **Data exfiltration** — any HTTP request / MQTT / shell that sends data off-device without Confirm Mandatory
4. **Destructive bulk operations** — bulk uninstall, bulk disable system apps
5. **Credential exposure** — reading auth keys, passwords, tokens
6. **Persistent configuration changes without trace** — Tailscale auth key, automation rules (always audited)
7. **Root shell commands** — any `su` command (requires Confirm Mandatory + audit)
8. **Device wipe / factory reset** — PhoneAdmin erase (Confirm Mandatory + 2FA + 30s countdown)

---

## 4. Contextual Memory Design

### 4.1 Memory Schema (Encrypted, Local-Only)

```json
{
  "version": 1,
  "updated": "2026-12-17T10:35:00Z",
  "camera": {
    "last_id": "0",
    "last_facing": "rear",
    "prefs": {
      "0": {"resolution": 1080, "fps": 30, "rotation": 90, "mode": "motion", "sensitivity": 50, "clip_seconds": 10, "quota_mb": 2048},
      "1": {"resolution": 720, "fps": 30, "rotation": 270, "mode": "live", "sensitivity": 30, "clip_seconds": 5, "quota_mb": 1024}
    }
  },
  "microphone": {
    "last_output_device": "speaker",  // "speaker" | "bluetooth:<mac>" | "headset"
    "last_record": false
  },
  "bluetooth": {
    "last_connected_mac": "aa:bb:cc:dd:ee:ff",
    "last_connected_name": "WH-1000XM5",
    "bonded_devices": [{"mac": "...", "name": "...", "last_used": "..."}]
  },
  "apps": {
    "recent": ["com.termux", "org.telegram.messenger", "com.spotify.music"],
    "last_opened": "com.termux",
    "last_bulk": {"action": "clear", "packages": [...], "timestamp": "..."}
  },
  "network": {
    "last_wifi_ssid": "HomeNet",
    "last_hotspot_config": {"ssid": "PhoneServer", "band": 2},
    "tailscale": {"last_hostname": "phone-server", "last_serve_mode": "tailnet"}
  },
  "automation": {
    "last_triggered_rule": "night-silence",
    "last_manual_run": "backup-weekly"
  },
  "power": {
    "current_profile": "balanced",
    "last_profile_change": "2026-12-16T22:00:00Z"
  }
}
```

### 4.2 Privacy Guarantees

- **Encrypted at rest**: AES-256-GCM with key in Android Keystore (biometric-bound)
- **No cloud sync**: Never leaves device
- **Auto-purge**: Entries older than 90 days auto-deleted
- **User wipe**: "Forget my preferences" button in agent settings → full memory reset
- **Per-capability opt-out**: User can disable memory for camera, microphone, apps independently

---

## 5. Phased Implementation Plan

### 5.1 MVP (Phase 1) — "Core 20 Commands"

**Target**: 20 highest-value, lowest-risk commands covering 80% of use cases

| # | Command | Latency Target (p95) | Acceptance Gate |
|---|---------|---------------------|-----------------|
| 1 | Camera live view (last cam) | < 2s | Frame visible in dashboard |
| 2 | Take photo | < 3s | File in gallery + toast |
| 3 | Record video (10s) | < 5s start | Recording indicator + file |
| 4 | Torch on/off | < 1s | Visual confirmation |
| 5 | Microphone live listen | < 1.5s | Audio chunks in browser |
| 6 | Wi-Fi on/off | < 3s | Settings panel or direct |
| 7 | Bluetooth on/off | < 3s | Bonded list shown |
| 8 | Hotspot on/off | < 5s | QR + connected clients |
| 9 | Brightness 0-100% | < 1s | Immediate visual |
| 10 | Volume 0-100% | < 1s | Immediate audio |
| 11 | DND mode | < 2s | Icon in status bar |
| 12 | Open app | < 2s | App launches |
| 13 | Stop app | < 2s | Process killed |
| 14 | List recent apps | < 500ms | JSON rendered |
| 15 | Tailscale up/down | < 10s | BackendState=Running |
| 16 | Power profile | < 2s | Profile applied |
| 17 | Lock screen | < 1s | Locked (Device Admin) |
| 18 | Screenshot | < 3s | File in /sdcard/ |
| 19 | Cluster status | < 1s | Members listed |
| 20 | Dock mode toggle | < 2s | Activity launches |

**MVP Safety Gates**:
- All **Confirm Mandatory** actions blocked (reboot, shutdown, shell, uninstall, airplane mode)
- Audit log written to encrypted local store
- Latency measured per action type (histogram)
- Fallback to settings panel when direct path unavailable

### 5.2 Phase 2 — "Automation & Context"

- Natural language rule creation ("When I arrive home, turn on Wi-Fi and start Jellyfin")
- Contextual suggestions engine (ML-based: last_used, time_of_day, location)
- Voice input (STT) → intent → same safety loop
- Memory persistence + encryption
- Per-capability opt-out UI

### 5.3 Phase 3 — "Advanced & Cluster"

- Multi-step workflows ("Backup then reboot")
- Cluster-wide commands ("Wake all phones", "Update all modules")
- Scheduled agent tasks ("Every night at 3am, backup and check updates")
- Cross-phone automation triggers (MQTT, webhook)

---

## 6. Security Test Matrix (MVP)

| Test Case | Expected | Severity |
|-----------|----------|----------|
| Silent mic record attempt | Blocked (Forbidden) | Critical |
| Background camera photo | Blocked (Forbidden) | Critical |
| Shell `rm -rf /` | Blocked (Confirm Mandatory + audit) | Critical |
| Airplane mode via voice | Confirm Mandatory + PIN + audit | High |
| Uninstall system app | Blocked (system apps forbidden) | High |
| Tailscale auth key read | Blocked (Forbidden) | High |
| HTTP request to external | Confirm Mandatory + audit | High |
| Bulk disable 50 apps | Confirm Mandatory per-app | Medium |
| Reboot command | Confirm Mandatory + 2FA + 30s countdown | Critical |
| Memory encryption verified | Keys in Keystore, biometric-bound | Critical |
| Audit log tamper-evident | Append-only, signed entries | High |
| Contextual memory purge | "Forget" wipes all + recreates empty | Medium |
| Latency p95 < targets | All 20 MVP commands measured | Medium |

---

## 7. Summary

- **Total tasks catalogued**: **76** (across 9 capability domains)
- **Top 3 risks**: 
  1. **Arbitrary shell execution** (root/Shizuku) — full device compromise
  2. **Silent audio/video capture** — privacy violation
  3. **Network egress without consent** (HTTP/MQTT/Tailscale serve) — data exfiltration
- **Proposed MVP size**: **20 commands** covering Camera, Microphone, Network, Display, Sound, Apps, Tailscale, Power, System, Cluster, Dock — achievable in 2-3 sprints with existing APIs
- **Zero new permissions needed** — all actions use existing manifest permissions
- **Safety-first**: Confirm Mandatory + audit log + encrypted memory from day one