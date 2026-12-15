# Battery consumption review · مراجعة استهلاك البطارية

Reported in 1.0.13: «ملاحظة استهلاك غير منطقي للبطارية يجب إجراء مراجعة شاملة وتنظيم وحل تقني
متكامل للاستهلاك.» This page is the review: what the app did, what changed, what still needs a
physical-phone measurement. The short report and its status stay in [`NOTES.md`](NOTES.md).

## The headline fault: locks held around the clock

Until 1.0.13, `ServerService.onCreate()` acquired a **partial CPU wake lock** and a
**`WIFI_MODE_FULL_HIGH_PERF` Wi-Fi lock** and kept both until the server was stopped. A partial
wake lock prevents the CPU from entering deep sleep; the high-performance Wi-Fi lock keeps the
radio out of power save. Together they made an idle phone behave like a phone that is awake all
night, whether or not a dashboard was open or a module was doing work. That was the app's own,
avoidable share of the drain.

The policy is now in `ServerPowerCore` and enforced by `ServerPower`:

| State | CPU lock | Wi-Fi lock |
| --- | --- | --- |
| Charging (a server on a cable) | held | held (`WIFI_MODE_FULL`, not high-performance) |
| On battery, no job, **Balanced / Battery saver / Maximum saver** | released | released |
| On battery, no job, **Ultimate** profile | held | held |
| On battery, install/update/deploy/restore/backup running | held | held |
| Screen on, on battery | released (the display already keeps the CPU awake) | released |

`Jobs` notifies `ServerPower` when a job starts and ends, so an install cannot be suspended halfway
through; `BackupJob` does the same for a whole-server backup. The **Ultimate** profile opts back into
always-awake behaviour; the other profiles release the locks on battery when idle. `power_status`
(MCP) and the **Phone control → Power** page report the live state under `server`: `running`, `held`,
`wakeLock`, `wifiLock`, `charging`, `jobRunning`, `backupRunning`, `ultimateProfile`, `interactive`,
`reason`.

**Trade-off, stated openly:** on battery with the screen off, the Balanced and saver profiles may
enter Doze and delay a request until the next maintenance window. Choose **Ultimate** if the phone
must answer instantly on battery, or keep a 24/7 server on the charger; those are the modes in which
the locks are held. The app never silently claims that a battery phone on every profile will answer
with the same latency as a charging one.

## The rest of the review

These loops were audited together. Nothing was removed where it is needed for correctness; the
changes are caching, conditionality, or a longer interval where the data changes slowly.

| Source | Before | After | Why |
| --- | --- | --- | --- |
| `Metrics.sample` | scanned every `/proc/<pid>/stat` on every request | cached for 2 s | the Overview, dock and several dashboards can ask within the same second |
| `Device.localIps` | enumerated network interfaces every 2 s on the home screen | cached for 15 s | netlink traffic on every refresh, for an address that changes rarely |
| `AdGuardClients.sync` | every 60 s, spawning `tailscale status` and two HTTP calls | every 15 min, only while AdGuard Home is running | names and rewrites change rarely; the old loop kept the radio busy |
| `DesktopLink` acknowledgement sweep | every 250 ms forever once the desktop page is used | every 1 s | acknowledgements have a 10 s deadline; four wake-ups a second bought nothing |
| Status widgets | every 60 s | unchanged, but returns before any work when no widget is placed | placing a widget is an explicit request for fresh data |
| HA watch | every 30 s | unchanged, returns immediately without HA apps | failover needs the short interval when HA is configured |
| Auto-deploy | every 5 min | unchanged, returns before `proot` when no app has auto-deploy | only configured deployments pay for the git fetch |
| Caddy balancer | every 5 min | unchanged, returns before any peer request when no balanced deployment exists | only clusters with balanced deployments pay |
| Routines | every 30 s | unchanged, returns when AI is disabled | scheduled morning briefs need minute accuracy |
| DDNS | every 5 min | unchanged, returns when no domain is configured | only configured domains pay |
| Dashboard polling | 5 s while the page is visible, plus parallel timers (inspector 8 s, dock 10 s, cluster 30 s, logs 2.5 s, transfers/update 1.5 s, clocks 1 s) | unchanged cadences, now on one coordinator (`Polls`): a single 250 ms local tick fires only due polls — no requests while the tab is hidden or while a form field in the section is being edited, identical in-flight GETs share one request, and the 1 s clocks run only while a clock is visible | a hidden or being-edited tab makes no polling requests (named exempt fast paths aside), and returning resumes only polls that are due |
| Native Overview | 2 s while resumed | unchanged; removed on `onPause` | it is not a background poller |
| Dock clock | one tick per second (or minute) | unchanged; the coordinator ticks clocks only while one is visible (kiosk header, screensaver, or an Overview clock widget) | dock mode is an always-on display by design |
| Camera | wake lock held while the service was armed | wake lock only while live view, monitoring or a capture is active | an armed camera waiting for a remote command must not keep the CPU up |
| Motion recorder / capture | only while recording | unchanged | it is doing the work the user asked for |
| LAN DNS forwarder (`DnsForwardBridge`, opt-in, off by default) | no listener was wired up | unchanged, threads run only while enabled in its prefs | two blocked listener threads (UDP+TCP) while enabled; CPU is query-driven only (per-source rate-bounded in `DnsForwardCore`), with no polling loop and no wake lock added |

### What still consumes battery, and cannot be fixed by a lock

- **Installed modules** (Home Assistant, Jellyfin, databases, `proot` services) run continuously.
  An idle CPU lock hid part of their cost; after this change their own CPU and wake-ups remain.
  Stop modules you do not use, and check the Overview's CPU load at idle.
- **Module hibernation** (opt-in, off by default; **Modules → Module hibernation**): an opted-in
  module that stays idle past its threshold (5 min–24 h, default 30 min, or Never) is stopped by
  policy — graceful SIGTERM, grace, then SIGKILL — with its data untouched, and wakes on first
  use through the dashboard Open action or its Wake button. A sleeping element holds **no** wake
  lock and no process: it cannot keep the CPU or Wi-Fi awake, and `power_status.server` stays
  truthful because sleeping only ever follows the existing job/charging lock rules (a running
  install/update/backup blocks sleep; battery-saver/low-battery defers non-critical wakes with
  a named reason). DNS/AdGuard, HA-critical services, the dashboard itself and pinned elements
  can never sleep. The evaluator wakes once a minute to check idle time, and only while a
  hibernation element is opted in does that loop do any work beyond seeding activity baselines.
- **Camera monitoring / live view** keeps the camera open. Arm it only when needed.
- **Dock mode** keeps the screen on. It is a kiosk feature, not an idle mode.
- **The web dashboard** keeps a browser tab awake while it is visible. Closing or hiding the tab
  stops every non-exempt dashboard poll (page, inspector, dock, cluster list, logs, transfers);
  typing in a form field pauses the section's polls until the field is left. The named exempt
  fast paths keep running hidden by design: the active-job 1.5 s poll (so progress and completion
  are not missed during an install/update/backup), camera live view, the MCP audit stream and
  the terminal.
- **Large installs and backups** are CPU- and network-heavy by nature; they now hold the locks
  while they run, then release them.

## How to verify on a phone

1. Unplug the phone, turn the screen off, wait a minute, then read `power_status` (MCP) or
   **Phone control → Power**. The `server` block should say `held: false`, `charging: false`,
   `jobRunning: false`.
2. Plug the charger in. Within a few seconds `held` becomes `true` and `reason` says `charging`.
3. Start an app update or backup on battery. `jobRunning` and `held` become `true`; when the job
   ends they return to `false`.
4. For a 24-hour trace, with USB or wireless debugging enabled:
   ```sh
   adb shell dumpsys batterystats --charged dev.phoneserver
   adb shell dumpsys deviceidle
   ```
   Compare a night with no modules running against a night with the modules you actually need.
   The first number to look at is `mWakeLock` / `Partial wake locks` in the per-uid section: after
   this change it should be absent or measured in seconds, not hours.

## What is verified, and what is not

- Verified on the PC: the policy is unit-tested (`ServerPowerCoreTest`), the job hook is tested
  (`JobsTest`), Kotlin compiles and the JVM/Node suites pass.
- Verified on the OnePlus CPH2585 (Android 14, 1.0.13 build
  `e0b32e0f…`): on battery with the screen on and the **Balanced** profile, `power_status.server`
  returned `held: false`, `wakeLock: false`, `wifiLock: false`, `charging: false`; CPU load fell to
  0.0% and CPU temperature from 66.4 °C to 56.8 °C. Charging, a running job and the **Ultimate**
  profile still need the same live check.
- Needs a physical phone: the 24-hour `batterystats` comparison and the Doze latency on battery.
  Until that trace is recorded, the ledger entry stays **Fixed — needs device check**, not
  "verified".
