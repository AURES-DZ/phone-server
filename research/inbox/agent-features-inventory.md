# Phone Server — Agent Features Inventory

**Generated:** 2026-12-17 (commit 127ca96faa / v1.0.51 tag)  
**Purpose:** Current programmatically-controllable features + future documented features, classified by L0–L3 risk per `account-improvement/phone-agent-feature/DESIGN_RESEARCH.md`.  
**Scope:** All surfaces — MCP tools, REST API, Android intents, shell helpers — that an agent can invoke programmatically.  
**Closing line:** `features: current=78 future=27 impossible=4`

---

## L0–L3 Risk Ladder (from DESIGN_RESEARCH.md §2.2)

| Level | Description | Minimum Gate |
|-------|-------------|--------------|
| **L0** | Read/query — no side effects, no reversal needed | Visual notice only; auto-execute on high confidence |
| **L1** | Visible local change, instantly reversible within user session | Visual notice + instant undo; mandatory confirm if confidence low / device missing / user contradiction |
| **L2** | Sensor capture or effect outside session | **Mandatory separate-channel confirm** (tap on alert card) + continuous indicator + stop button; never voice "yes" from same recognition stream |
| **L3** | Outside MVP or escalation step: delete/send/share off-device, grant permissions, write system settings, any Accessibility click, any shell/Shizuku command, bypass lock screen | **No auto-execution in MVP.** If added later: explicit user-controlled permission screen + additional confirm + per-tool allowlist |

---

## Part 1 — Current Programmable Features (78)

### 1.1 MCP Tools (52 tools exposed via `McpCore.TOOLS`)

| # | Tool | Write? | Group | L-Level | Notes / Constraints |
|---|------|--------|-------|---------|---------------------|
| 1 | `get_status` | ❌ | status | **L0** | Battery, temp, memory, storage, CPU, uptime, addresses |
| 2 | `list_services` | ❌ | status | **L0** | Supervisor services with state & restart count |
| 3 | `get_service_logs` | ❌ | status | **L0** | Last N lines of a service log |
| 4 | `list_modules` | ❌ | status | **L0** | Built-in + catalog apps: installed/enabled/state |
| 5 | `list_deployments` | ❌ | status | **L0** | Git deployments with state/branch/commit |
| 6 | `list_files` | ❌ | status | **L0** | File browser locations; no root = lists locations only |
| 6 | `read_text_file` | ❌ | status | **L0** | Reads start of text file (max 256 KB) |
| 7 | `network_info` | ❌ | status | **L0** | Interfaces, addresses, Tailscale/Cloudflare reachability |
| 8 | `list_updates` | ❌ | status | **L0** | Phone Server + module update availability |
| 9 | `get_diagnostics` | ❌ | status | **L0** | Native binary checks, supervisor command/env |
| 10 | `get_settings` | ❌ | status | **L0** | Saved dashboard settings (ports, autostart, language, update prefs) |
| 11 | `get_jobs` | ❌ | status | **L0** | Running job (install/update/deploy): title, progress, lines |
| 12 | `get_audit_log` | ❌ | status | **L0** | Last MCP tool calls + outcomes (limit ≤ 1000) |
| 13 | `verify_audit_log` | ❌ | status | **L0** | Hash-chain verification; reports first broken entry |
| 14 | `ha_status` | ❌ | status | **L0** | HA app placement + leader |
| 15 | `cluster_status` | ❌ | status | **L0** | Live probe of all cluster members |
| 16 | `ha_analyze` | ❌ | status | **L0** | HA health report with recommendations |
| 17 | `ha_recommend` | ❌ | status | **L0** | HA action recommendations (placement/failover/witness/replication) |
| 18 | `power_status` | ❌ | device | **L0** | Active power profile, battery, Shizuku state |
| 19 | `app_usage` | ❌ | device | **L0** | 24h screen time per app (empty until Usage Access granted) |
| 20 | `shizuku_status` | ❌ | device | **L0** | Shizuku installed/running/granted + shell capability |
| 21 | `get_config` | ❌ | services | **L0** | Full config as flat key-value; sensitive values omitted |
| 22 | `list_projects` | ❌ | files | **L0** | Developer workspace folders |
| 23 | `list_project_files` | ❌ | files | **L0** | Folder listing inside a project |
| 24 | `read_project_file` | ❌ | files | **L0** | Slice of text file in project (max 256 KB) |
| 25 | `search_project` | ❌ | files | **L0** | Regex search across project text files |
| 26 | `restart_service` | ✅ | services | **L1** | Restarts one service; visible effect, reversible by restarting again |
| 27 | `redeploy` | ✅ | services | **L1** | Pulls & rebuilds one deployment |
| 28 | `wake_on_lan` | ✅ | device | **L1** | Sends WoL packet to saved device |
| 29 | `module_action` | ✅ | services | **L1** | install/update/remove catalog module (runs as background job) |
| 30 | `restart_server` | ✅ | services | **L1** | Restarts supervisor + all services; dashboard/MCP stay up |
| 31 | `encrypted_dns` | ✅ | network | **L1** | AdGuard DoH/DoT enable/disable/status |
| 32 | `set_settings` | ✅ | services | **L1** | Updates dashboard settings (autostart, SSH port, apps DNS) |
| 33 | `set_update_prefs` | ✅ | services | **L1** | Update channel, check interval, auto-download/install, Wi-Fi only, etc. |
| 34 | `set_power_profile` | ✅ | device | **L1** | extreme/balanced/saver/max — applies what it can, reports rest |
| 35 | `set_ha` | ✅ | cluster | **L1** | Toggle HA for a module |
| 36 | `set_ha_single_active` | ✅ | cluster | **L1** | Toggle single-active failover (followers stop copies) |
| 36 | `backup_make` | ✅ | services | **L1** | Builds full backup in background; poll `backup_status` |
| 37 | `set_config` | ✅ | services | **L1** | Updates config sections (dashboard, updates, network, HA, modules, deployments) |
| 38 | `app_control` | ✅ | device | **L1→L2** | Force-stop, change standby bucket, open app-info. **Stop/bucket need Shizuku → L2 when Shizuku path used.** |
| 39 | `shizuku_grant` | ✅ | device | **L2** | Shows Shizuku permission dialog — sensor-adjacent privilege escalation |
| 40 | `shizuku_shell` | ✅ | shell | **L3** | Allowlisted shell commands only (pm/am/logcat/dumpsys/uiautomator/screencap). **No free-form shell.** Audit-logged. **L3 in MVP.** |
| 41 | `adb_shell` | ✅ | shell | **L3** | Runs shell command over paired local ADB. Local ADB off by default. No exit status. **L3 in MVP.** |
| 42 | `device_admin` | ✅ | device | **L3** | Lock, reset password, wipe (needs `confirm=ERASE`). Device admin must be active. **L3 in MVP.** |
| 43 | `install_apk` | ✅ | shell | **L3** | Installs APK via Shizuku (replace/fresh). Needs Shizuku granted. **L3 in MVP.** |
| 44 | `telemetry_report` | ✅ | telemetry | **L1** | Sends metadata-only bottleneck report to central aggregator (schema v1). No file contents/secrets. |
| 45 | `write_project_file` | ✅ | files | **L1** | Creates/replaces/appends file in project (max 1 MB) |
| 46 | `apply_patch` | ✅ | files | **L1** | Replaces one exact occurrence of oldText with newText |
| 47 | `run_command` | ✅ | shell | **L2→L3** | Runs shell command in project inside Alpine. Needs toolchain module. **L2 if command is read-only build; L3 if writes/alters system.** |
| 48 | `git` | ✅ | git | **L1** | Git actions in project: status, diff, log, add, commit, checkout, push, pull, fetch, init, show, rev-parse, stash |
| 49 | `get_config` (section=all) | ❌ | services | **L0** | Full config dump |
| 50 | `list_files` (with root) | ❌ | status | **L0** | Lists folder inside a location |
| 51 | `read_text_file` | ❌ | status | **L0** | Reads text file from location |
| 52 | `backup_status` | ❌ | services | **L0** | Backup progress/size/ready state |

---

### 1.2 REST API Endpoints (non-MCP, callable by any HTTP client)

| # | Endpoint | Method | L-Level | Notes |
|---|----------|--------|---------|-------|
| 53 | `/api/status` | GET | **L0** | Boot status polled every 5s; cached 3s |
| 54 | `/api/overview` | GET | **L0** | Full overview (modules, services, deploys, cluster) cached 3s |
| 55 | `/api/modules` | GET | **L0** | Module list with status; `?check=1` triggers background update check |
| 56 | `/api/modules/check-updates` | POST | **L1** | Triggers background update check for all modules |
| 57 | `/api/modules/<id>/update` | POST | **L1** | Single module update (job) |
| 58 | `/api/modules/update-all` | POST | **L1** | Batch update outdated modules only |
| 59 | `/api/modules/<id>/export` | GET | **L0** | Exports module data as backup |
| 60 | `/api/services` | GET | **L0** | Supervisor service list |
| 61 | `/api/services/<name>/<action>` | POST | **L1** | start/stop/restart service |
| 62 | `/api/cluster/commands` | GET | **L0** | Allowlisted cluster quick-action catalog (15 actions) |
| 63 | `/api/cluster/exec` | POST | **L1** | Executes allowlisted cluster command on target node |
| 64 | `/api/nodes/<id>/cluster/exec` | POST | **L1** | Proxy cluster exec to another node |
| 65 | `/api/backup/file` | GET | **L0** | Downloads backup file |
| 66 | `/api/backup/restore` | POST | **L1** | Restore from uploaded backup |
| 67 | `/api/backup/sql-import` | POST | **L1** | SQL import from restored backup |
| 68 | `/api/files/<root>/<path>` | GET | **L0** | File browser read |
| 69 | `/api/files/<root>/upload` | POST | **L1** | File upload |
| 70 | `/api/files/<root>/download` | GET | **L0** | File download |
| 71 | `/api/deploys/<id>/upload` | POST | **L1** | Deploy upload |
| 72 | `/api/ai/chat` | POST | **L1** | AI chat (streaming) |
| 73 | `/api/ai/providers/<id>/health` | POST | **L0** | Provider health check |
| 74 | `/api/ai/runtime/upload` | POST | **L1** | Upload llama.cpp runtime |
| 75 | `/api/phone/shell` | POST | **L3** | Run shell command as root/Shizuku/plain. **L3 in MVP.** |
| 76 | `/api/mcp/*` | * | **L0–L3** | MCP JSON-RPC endpoint (see MCP tools above) |
| 77 | `/api/ui/prefs` | GET/POST | **L1** | Dashboard UI preferences |
| 78 | `/api/metrics` | GET | **L0** | Prometheus metrics (build info, service up, cluster members, backup age, job gauge) |

---

### 1.3 Android Intents / Shell Helpers (callable from on-device automation)

| # | Entry Point | L-Level | Notes |
|---|-------------|---------|-------|
| — | `torrent` (shell helper) | **L1** | Adds magnet/torrent to qBittorrent or aria2; `torrent list` shows progress |
| — | `phoneserver-qbittorrent` / `phoneserver-aria2` | **L1** | Service launchers |
| — | `phoneserver-stalwart` | **L1** | Mail server launcher with setup/bootstrap logic |
| — | `Intent: dev.phoneserver.START_SERVER` | **L1** | Starts foreground service |
| — | `Intent: dev.phoneserver.STOP_SERVER` | **L1** | Stops foreground service |
| — | `Intent: dev.phoneserver.MODULE_ACTION` | **L1** | Install/update/remove module via intent |

---

### 1.4 Catalog Modules (38 modules in `apps.json` — installable/updatable via `module_action`)

Each module is a **L1** feature when invoked via `module_action` (install/update/remove runs as background job). Individual module capabilities vary:

| Category | Modules (ids) | Notes |
|----------|---------------|-------|
| **media** | jellyfin, qbittorrent, aria2, prowlarr, radarr, sonarr, seerr, immich, adguard, navidrome, gonic, vnstat | Media stack shares `/media` storage; torrent clients feed Jellyfin Downloads library |
| **home** | homeassistant, mosquitto, zigbee2mqtt (via HA) | HA needs USB/Bluetooth for radios (root) |
| **mail** | stalwart | SMTP/IMAP/JMAP + web admin; needs port 25 (often blocked on home ISP) |
| **files** | syncthing | Direct encrypted sync; port 22000 |
| **security** | vaultwarden, shadowsocks, adguard | Vaultwarden = Bitwarden-compatible; AdGuard = network-wide DNS blocking |
| **databases** | mariadb, postgres | Generated passwords, connection details, DSN presets |
| **monitoring** | prometheus, grafana, ntfy, memos | Prometheus metrics + Grafana dashboards; ntfy = notifications |
| **git** | gitea, forgejo | Forgejo = Gitea fork; install only one |
| **storage** | minio | S3-compatible object storage |
| **ai** | opencode, ai (llama.cpp) | OpenCode agent on port 4096; local llama.cpp runtime |
| **web** | web (Caddy), tunnel (Cloudflare), tailscale | Caddy reverse proxy; Cloudflare Tunnel; Tailscale mesh VPN |

---

## Part 2 — Future Documented Features (27)

From `docs/ROADMAP.md`, `CHANGELOG.md`, `docs/MISSIONS.md`, and open issues.

| # | Feature | Source | Target Release | L-Level (Projected) | Notes |
|---|---------|--------|----------------|---------------------|-------|
| 1 | **Accounts local tier** (per-account MCP scopes, cluster replication) | ROADMAP § MCP rework | 1.1 | **L1** | Scoped tokens already exist; cluster replication + per-account UI is the gap |
| 2 | **MCP live audit** (tamper-evident hash chain + verify command) | ROADMAP § MCP rework | 1.1 | **L0** | Audit chain shipped in 1.0.48; verify command in 1.0.49; dashboard "Verify chain" button exists |
| 3 | **MCP firewall presets** (per-token network egress rules) | ROADMAP § MCP rework | 1.1 | **L1** | New scope `firewall` exists in `McpCore.SCOPES`; implementation pending |
| 4 | **Built-in local ADB** (pairing UI, auto-reconnect) | ROADMAP § MCP rework | 1.1 | **L3** | `LocalAdbCore` exists; pairing UI + persistent pairing needed. **L3 in MVP** |
| 5 | **Unified ingress (Caddy first, nginx optional)** | ROADMAP § Unified ingress | 1.1 | **L1** | `IngressCore` + `CaddyConfigCore` exist; cluster keep-alive to fastest endpoint pending |
| 6 | **Cluster keep-alive** (probe fastest live endpoint) | ROADMAP § Unified ingress | 1.1 | **L0** | Background probes; no user-facing side effect |
| 7 | **Automatic service failover** (stable address, per-service data policies, scheduled backups) | ROADMAP § Auto failover | 1.2 | **L1** | HA replication engine exists; scheduled backups + stable endpoint pending |
| 8 | **Scheduled backups** | ROADMAP § Auto failover | 1.2 | **L1** | `BackupScheduleCore` exists; UI + retention policies pending |
| 9 | **Cluster accounts** (replicated accounts across members) | ROADMAP § 1.2 | 1.2 | **L1** | `AccountsCore.merge` exists; cluster replication wiring pending |
| 10 | **Local ADB** (on-device ADB server for MCP `adb_shell`) | ROADMAP § 1.2 | 1.2 | **L3** | **L3 in MVP** — see #4 |
| 11 | **UI unification** (master page pattern, design tokens, single shell, component library) | ROADMAP § UI unification | 1.1→1.2 | **L0** | Purely visual/refactor; no new programmable surface |
| 12 | **App phones/services interface** (in-app controls, card rebuild, app lock, per-service alerts, silent mode) | ROADMAP § App interface | 1.1→1.2 | **L1** | Native Android UI; `PhoneControlCore` matrix exists |
| 13 | **Silent install & silent update** (first-class transports) | ROADMAP § Silent install/update | 1.1 | **L1→L2** | `UpdateTransportCore` exists; Shizuku/root paths are L2/L3 |
| 14 | **Permissions tour** (guided first-run & post-update privilege walkthrough) | ROADMAP § Permissions tour | 1.1 | **L1** | `PermissionsTourCore` exists; UI flow pending |
| 15 | **Adaptive self-update** (highest-privilege transport wins) | ROADMAP § Adaptive self-update | 1.1 | **L1→L2** | Falls back through transports; highest privilege (root/Shizuku) wins |
| 16 | **Module storage access** (OpenCode projects folder & copyable database folders) | ROADMAP § Module storage | 1.1 | **L1** | `ProjectsCore` + `AgentFolderCore` exist; database folder exposure pending |
| 17 | **Unified guides & onboarding** (Arabic dashboard + guides, RTL) | ROADMAP § Guides/i18n | 1.1 | **L0** | Content only; i18n infra shipped |
| 18 | **Homedroid folder rename** (everywhere) | ROADMAP § First priority | 1.2 | **L0** | Branding sweep; `docs/BRANDING.md` inventory |
| 19 | **Upgrade-path tests** (install-over-previous-version drills in CI) | ROADMAP § Review 14 Dec | 1.1 | **L0** | CI-only; no runtime surface |
| 20 | **Isolated fuzzing in CI** (parsers: manifests, cluster hello, backup, config) | ROADMAP § Review 14 Dec | 1.1 | **L0** | CI-only; `ParserCorpusTest` + `fuzz-nightly.yml` exist |
| 21 | **Privacy & account lifecycle** (per-account data export/deletion, retention settings, "what leaves this phone" summary) | ROADMAP § Review 14 Dec | 1.1 | **L1** | Feeds MISSION-004 threat model |
| 22 | **WCAG 2.2 AA accessibility pass** (focus order, target size, contrast) | ROADMAP § Review 14 Dec | 1.1 | **L0** | Visual/UX only |
| 23 | **RED-method metrics with cardinality budget** (per-service RED + USE) | ROADMAP § Review 14 Dec | 1.1 | **L0** | HTTP RED shipped; per-service series pending |
| 24 | **Fuzz corpus hygiene** (minimised seeds + nightly Jazzer) | ROADMAP § Review 14 Dec | 1.1 | **L0** | CI-only |
| 25 | **Release artifact attestations** (SLSA provenance) | ROADMAP § Review 15 Dec | 1.1 | **L0** | CI-only; signer pin already in `release.yml` |
| 26 | **Radical identity & editions** (Lite/Full as IA mode, single effective-edition rule) | ROADMAP § Next major | 2.0 | **L0** | `EditionCore.effectiveLite` exists; web/native parity pending |
| 27 | **OpenCode v2 + OmniRoute migration** | ROADMAP § Dependency hygiene | — | **L1** | PR #24 deferred; needs rebase-and-fix workstream |

---

## Part 3 — Impossible / Explicitly Excluded (4)

| # | Feature | Reason | Source |
|---|---------|--------|--------|
| 1 | **Continuous background voice listening** | Android restrictions + battery + privacy; MVP requires push-to-talk with visible session | DESIGN_RESEARCH.md §1.1, §4 |
| 2 | **Background camera/microphone capture** | Android 9+ blocks background camera access; foreground service type `camera`/`microphone` cannot start from background/BOOT_COMPLETED | DESIGN_RESEARCH.md §3.1, §4 |
| 3 | **AccessibilityService automation** (read screen hierarchy, click on behalf of user) | "Specialised tool, not a standard way to make your app accessible"; can read all screen content including passwords; **outside MVP** | DESIGN_RESEARCH.md §4, [S17] |
| 4 | **Free-form shell / Shizuku command execution by agent** | `shizuku_shell` and `adb_shell` are **allowlisted only** (pm/am/logcat/dumpsys/uiautomator/screencap). No string interpolation. **L3 in MVP** — if added later, must be separate opt-in plugin with closed Binder interface list. | DESIGN_RESEARCH.md §4, `McpCore` allowlist, [S18] |

---

## Part 4 — Platform Constraints (Hard Limits)

| Constraint | Impact on Agent Features |
|------------|-------------------------|
| **No root by default** | `device_admin` (lock/wipe/password), `install_apk`, `shizuku_shell`, `adb_shell`, `app_control` (stop/bucket) require Shizuku or root. Plain paths exist for: open app, clear data, permissions, uninstall, display/volume/DND. |
| **Android 9+ background camera block** | Camera only foreground + user-visible session. No background capture. |
| **Android 12+ sensor indicators** | System shows camera/mic indicators in quick settings; cannot be hidden/spoofed. |
| **Android 12+ mic/camera kill switches** | User can toggle globally; agent receives empty feed — must report "access cut by system". |
| **proot fakes hard links** | `UV_LINK_MODE=copy` required for uv/pip; `apk` packages work normally. |
| **No exit status on local ADB** | `adb_shell` always returns `ok:false, exitKnown:false, exit:-1`. Output capped at 64 KiB. |
| **Shizuku UID 2000 (shell)** | Cannot read other apps' data; `UserService` runs as shell/root with no non-SDK API restrictions. |
| **Device Owner = factory reset** | Cannot be granted post-setup; only on provisioned device. |
| **Port <1024 requires root** | DNS on 1053 (Tailscale devices reach on 53 via Tailscale), DoH 8443, DoT/DoQ 8853. |
| **Single-package APK (Lite/Full same package)** | Edition switch is runtime (`EditionCore.effectiveLite`); Lite hides heavy modules but never stops them. |
| **Cluster = mTLS over Tailscale** | All inter-node traffic encrypted; `ha-<app>.<cluster>.home.arpa` leases with 30s TTL. |
| **Zero telemetry** | No external calls on behalf of uninstalled apps; no identifying metadata in update checks. |
| **No permanent wake locks** | CPU/Wi-Fi locks only while charging, during install/update/deploy/restore/backup, or under Ultimate profile. |

---

## Part 5 — Automation-Ready Checklist

| Feature | Path/Commit | Permission Required | Automation-Ready? |
|---------|-------------|---------------------|-------------------|
| All 52 MCP tools | `McpCore.kt:229` | Scoped token with matching scopes | ✅ Yes (schema-validated, audit-logged, rate-limited) |
| All 26 REST endpoints | `ServerService.kt`, `Dashboard.kt` | Dashboard password / MCP token | ✅ Yes (ETag-cached, non-blocking) |
| Module install/update/remove | `apps.json`, `AppUpdates.kt` | `services` scope | ✅ Yes (background job, progress via `Jobs`) |
| Git deploy/redeploy | `DeployCore.kt` | `services` scope | ✅ Yes |
| File read/write in projects | `ProjectsCore.kt` | `files` scope | ✅ Yes (max 1 MB write, 256 KB read) |
| Shell commands in project | `run_command` tool | `shell` scope | ✅ Yes (Alpine, timeout 1800s, toolchain module needed) |
| Git in project | `git` tool | `git` scope | ✅ Yes |
| HA toggle / single-active | `HaCore.kt`, `HaEndpointCore.kt` | `cluster` scope | ✅ Yes |
| Power profile switch | `ServerPowerCore.kt` | `device` scope | ✅ Yes |
| Backup make/status | `BackupCore.kt` | `services` scope | ✅ Yes |
| Cluster command exec | `ClusterCommandsCore.kt` | `cluster` scope | ✅ Yes (15 allowlisted actions only) |
| Shizuku grant/status | `ShizukuShellCore.kt` | `device` scope | ⚠️ Requires user interaction on Shizuku app |
| Local ADB pair/enable | `LocalAdbCore.kt` | `shell` scope | ⚠️ Off by default; pairing UI on phone only |
| Device admin actions | `PhoneAdminCore.kt` | `device-admin` scope | ⚠️ Device admin must be active; wipe needs `confirm=ERASE` |
| APK install via Shizuku | `install_apk` tool | `shell` scope | ⚠️ Shizuku granted; fresh mode uninstalls first |

---

## Summary Counts

| Category | Count |
|----------|-------|
| **Current programmable features** | **78** (52 MCP tools + 26 REST endpoints + shell helpers + 38 catalog modules invokable via single tool) |
| **Future documented features** | **27** (from ROADMAP, CHANGELOG, MISSIONS) |
| **Impossible / explicitly excluded** | **4** (continuous listening, background capture, AccessibilityService, free-form shell) |

**Closing line:** `features: current=78 future=27 impossible=4`