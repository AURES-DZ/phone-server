# Changelog

What changed in each Phone Server release, newest first. Each release also has fuller notes in
[`docs/releases`](docs/releases) and on the [releases page](https://github.com/AURES-DZ/phone-server/releases).

## 1.3.0

- **V1.3 wave release on `my-main`** (32 commits since 1.2.2, all CI-green): AI Resource Governor, TinyASR voice pipeline, deployment controls, W7 phone-control hardening, and the W1–W5 review fix train.
- **AI Resource Governor (W6)**: pure `AiResourceGovernorCore` with 8 JVM tests; routes, MCP tools, dashboard card and spec enforcement wired in one pass.
- **TinyASR voice (T2–T4)**: Voice Gateway + MCP voice tools; dashboard voice tab with press-to-talk and EN/AR/PT-BR i18n; Telegram voice-note bridge with allowlist and encrypted token.
- **Deployment controls**: Stop, Start and Restart for deployments.
- **W7 phone control**: notification inbox dedupe by key, `limit` bulk action in the capability matrix, `bulkNeedsShizuku` closed-set fix (only real bulk actions claim the Shizuku/root gate).
- **Review fix train (W1–W5)**: Wi-Fi callback lifecycle, literal `+` in decoded URL paths, PEP 440 `post`/`dev`/epoch ordering, WebDAV port 8444, nginx proxy port 8089, `browserAllowed` duplicate-check removal, pure `AutomationCore` split.
- **Platform fixes**: Adreno 740 OpenCL filter for llama.cpp, `LlamaRuntime` companion-object dedupe, DuckDNS token redaction in audit docs.
- **Governance**: AI Platform directive v1.4.0 (SPEC/PLAN/ADR + cross-links); v1.3.1 candidate specs locked (MCP OAuth, Reasoning Effort); full notes in `docs/releases/v1.3.0.md`.

## 1.2.2

- **Platform infrastructure release on `my-main`**: File Transfer hub (T3/T4/T5), Nginx path proxy with custom block page, AdGuard block page, TinyASR model packs (ar/en/fr), and SMOOTH protocol endpoints.
- **File Transfer (REQ-20261230-011)**: T3 dashboard API/UI/i18n (GET status, POST settings/users/rotate/delete/audit), T4 SFTP audit (public-key-only, host key, logs), T5 docs/roadmap/status closure; CI green on `9b517c7`.
- **Nginx path proxy (REQ-20261230-021)**: T1 pure core (route validation, longest-prefix selection, deterministic nginx config, reserved-port rejection), T2 API/dashboard UI + i18n (GET/POST/DELETE /api/nginx-proxy/{status,settings,routes}), T3 docs/roadmap/status; default off, port 8090, bind host, body cap.
- **AdGuard block page (REQ-20261230-021 T3)**: self-contained `blockpage/index.html` (EN/AR/PT-BR, RTL, dark/light, reassurance phrase, no external requests), `NginxProxyCore` block page settings + catch-all config + 4 JVM tests.
- **TinyASR (REQ-20261230-005)**: local speech recognition model packs for Arabic `ar`, English `en`, French `fr`; Apache-2.0 packs downloaded after SHA-256 verification, not embedded in APK.
- **SMOOTH protocol**: notification core + event ack core with unique ack_id per test, secret drop in both `redaction.secret` and `privacy.secret`, `MISSING_ERROR_CODE` vs `INVALID_ERROR_CODE` split.
- **AI provider health**: Check button shows green **Answers** / red **No answer** badge with latency, model count, error and last-checked time; result persisted with provider.
- **Documentation**: `docs/releases/v1.2.2.md` full release notes; roadmap updated to 45 sections (198 done / 128 in progress / 74 open); AI resource governor SPEC added (`docs/specs/SPEC-ai-resource-governor.md`).

## 1.2.1

- **Urgent dashboard boot hotfix (REQ-20261226-014)**: moved the PhotoRec/RAG
  `Object.assign(ACT, …)` helpers after `const ACT` and moved the AURORA-08 wake
  visualization call inside `wakePaint()`, restoring the login screen and Overview
  (previously the page stopped at "Skip to content"); marked the early `/api/status`
  probe rejection handled; added declaration-order and wakePaint-scope guards in
  `tests/dashboard-syntax.test.cjs`.
- **Phase 3 Core Shell (LIVING-3, carried on my-main for v1.3.0)**: read-only Living
  Surface cards in Overview for devices, notifications, AI model and jobs with honest
  stale/empty states, token-only CSS and EN/AR/PT-BR strings.

## 1.2.0

- **Living Control Surface phases 1-2 (REQ-20261223-179)**: phase 1 measured audit
  (`docs/LIVING-CONTROL-SURFACE-AUDIT.md`) and phase 2 design foundation - semantic
  `--state-*` aliases, `--focus-ring`, motion/easing aliases, elevation 0-5, typography
  aliases and the complete spacing scale in `tokens.json`, regenerated `dashboard.css` /
  `tokens.css`, style guide guarded by `tests/living-surface.test.cjs`. No second UI stack,
  no fake data; rendered Chromium/Android visual QA remains NOT VERIFIED on this host.
- **Local RAG (RAG-1/RAG-2)**: on-device document store (SQLite FTS5 with BM25 to FTS4 to
  LIKE fallback), six `/api/rag/*` endpoints, five MCP rag tools and a dashboard Local RAG
  card with extractive citations and confirmations.
- **Windows desktop Files (DESKTOP2-R2)**: read-only Files over the paired phone API
  (`/desktop/v1/files`, `/desktop/v1/files/download`); the pairing token never leaves the
  desktop process.
- **Fixes**: inline-format desktop download path guard, rag-core comment guard, RAG sources
  horizontal scroller, desktop rustfmt/build fixes.

Device-only behaviour in this release is labelled NOT VERIFIED where no phone or Chromium
evidence exists.

## 1.1.0

- **Communications section (MSC-R1)**: one inbox for the cluster's calls, messages and
  notifications - attributed per device, stale marked stale, honest delete/read actions.
- **Runtime Guardian (REQ-083)**: one guardian status, watchdog armed state, rate-limited
  signed wakes, plain force-stop copy.
- **Outside-connection alerts (REQ-087)**: one alert per address+port per hour, verdict only.
- **IPCam audio**: speaker + listening volume, push-to-talk to the phone speaker, quality
  profiles and an honest reliable/low-latency transport choice.
- **Devices & printers (PRINT-R1)**: LAN/Bluetooth/USB inventory, bounded ESC/POS printing.
- **One-time approval (APPROVE-R1)**: calls/messages without per-action confirmation when
  enabled; ask remains the default.
- **Messages readable by default (SMSUX-R1)** with conversation view and honest deletion;
  **camera/mic grants from the panel (PERMWEB-R1)**; **save confirmations (SAVEFB-R1)**;
  **scroll-safe polls (POLLUX-R1)**; **phone-friendly tables (MOBILEUI-R2)**.
- **Windows desktop (SIGN-R1/DESKTOP2)**: publisher metadata, secrets-only Authenticode,
  version + manual update check.
- **Mirror cast**: consent state machine landed; capture service pending device
  verification - not claimed in this release.

## 1.0.61

- **OpenCode uses your saved providers (OPENCODE-R4)**: the legacy `/provider` catalog is read
  first, unconfigured providers can never be selected, and each saved provider shows loaded /
  no models / not loaded with a Retry action.
- **Calls, messages and notifications rebuilt (CALLSUX-R1)**: shared filters, search, grouped
  rows, actions and bounded paging driven by the UI state.
- **On-device model control (REQ-20261222-019)**: explicit Start/Stop/Hibernate, a configurable
  idle unload, and wake-on-request.
- **Cluster live call state (CLUSTERCALL-R1)**: state only, never the number.
- **Save feedback (SAVEFB-R1)**: one accessible confirmation for every settings save.
- **Voice AI Studio programme (VOICEAI-R1)**: gateway core with jobs, model manager, hardware
  profiles and a resource governor; no engine bundled yet.
- **Arabic and accessibility sweep (REQ-20261222-015)**: page chrome, subtitles, tabs and nav
  attributes in en/ar/pt with parity guards (AIUX-R2), plus the axe-core critical/serious fixes.
- **Desktop companion**: current brand icon, runnable Windows instructions and launcher, and a
  valid token header that the server checks.
- **Documentation**: emergency continuity plans; the planned 2.0.0 release is renamed 1.1.0.

Device checks are still owed for hardware-dependent items.

## 1.0.60

- **AI provider health status (REQ-20261222-008)**: the Check button shows a green **Answers** /
  red **No answer** badge (neutral before the first check) with latency, model count, error and
  last-checked time; the result is persisted with the provider and survives reloads, and stored
  errors are stripped of keys and Authorization headers.
- **OpenCode is model-agnostic (REQ-20261222-010)**: the default comes from the live models (no
  pinned ids), a stale default self-heals with an honest warning instead of config-error,
  normalized id matching, a searchable all-provider picker, per-agent and per-session model
  slots, an ordered fallback chain with live/offline results and a local/cloud preference.
- Device acceptance on real hardware is still pending.

## 1.0.59

- **OpenCode provider management (REQ-20261221-018, OPENCODE-R1)**: 14-provider catalog with
  official base URLs, key files referenced relatively (`{file:<provider>.key}`), a real test
  connection (`GET /models` + one-token completion) required before saving, model discovery with
  the provider's order preserved, explicit lifecycle states and the dashboard card (EN/AR/PT).
- **Wake a phone that is offline (REQ-20261222-003, WAKE-OFFLINE)**: Wake stays enabled for
  offline members and tries signed UDP → Wake-on-LAN → signed SMS → optional local ADB, reporting
  every attempt honestly as verified/sent/failed; per-phone MAC/number/broadcast/port targets,
  signed-SMS verification with expiry and replay guard, and the force-stop limitation always
  surfaced.
- Device acceptance on real hardware is still pending.

## 1.0.58

- **Signal Console control panel (REQ-20261221-014)**: seven-section IA with the duplicate Cluster
  entry/list removed (`#cluster` → single Live cluster page), bounded Pinned + Recent, visible gated
  entries with Enable tags, searchable `#features` feature index and a palette that indexes sections,
  pages, tabs, features and top actions; CP-R3 exposes confirmed+audited cluster rollout, HA
  analyze/recommend/replication, Shizuku install, server restart and telephony placement/audit, and
  moves telemetry to Diagnostics.
- **Per-app notification control + device-control completion (REQ-040)**: Allow/Mute per package
  enforced before capture/relay with masked audit; call log, guarded calls/SMS and on-phone
  confirmation remain from 1.0.57; security review gate recorded with honest 3.1–3.6 status.
- **Permission audit** covers all 35 manifest permissions including telephony/SMS; one daily summary
  notification; **lightweight AI feasibility/resource budget** documented for the shipped llama
  runtime and opt-in vision/face/call packs.
- Device checks for runtime grants, confirmation cards, listener mute and real calls/SMS remain owed.

## 1.0.57

- **UI0-B one shell (REQ-20261221-008)**: seven target nav sections in order (Overview, Devices &
  Cluster, Apps & Modules, Storage, Network, AI & Automation, System), localized group labels,
  page names distinct from their section, and a bounded Recent nav block (≤5 items, own scroll,
  ellipsis, collapse, hidden when empty) replacing the unbounded/overlapping overlay.
  `tests/ui-shell.test.cjs` + updated prefs/overflow suites guard it; the canonical unified
  devices list and legacy redirects remain.
- **Top-level Cluster button + native Cluster dashboard**: Cluster is an always-visible top-level
  sidebar entry opening a dedicated live cluster view (`#cluster`, `#clusterLiveBox`, 5 s refresh);
  the Android app's `ClusterActivity` shows live per-device presence/last-seen/version/modules/
  CPU/RAM/storage/active job/notifications/stale states and a Full control group.
- **Cluster-wide device control (REQ-20261220-004)**: per-node call log (masked, 90-day window,
  keyset pages, reveal action), SMS in minimization tiers, guarded dial/opt-in placement and
  guarded SMS with on-phone confirmation and append-only masked audit; runtime permission flows;
  per-device routes via the pinned node proxy; web Phone control Notifications/Call log/Messages
  tabs; capability rows report real permission state and shell paths refuse telecom patterns.
- **Recent activity at 360/412px**: the sidebar Recent list and rows are width-bounded inside the
  phone drawer, clip horizontal overflow, ellipsize labels and keep the 44px touch rows
  (`tests/ui-overflow.test.cjs` adds explicit 360/412px coverage).
- No guessed or impossible state is claimed; device checks for telephony permissions,
  confirmation cards and real calls/SMS remain owed on Android 14/15.
## 1.0.56

- **AdGuard filtering hotfix (REQ-20261221-002)**: AdGuard persistent clients created by
  `AdGuardClients.sync` defaulted to `use_global_settings: false` / `filtering_enabled: false`,
  bypassing the filter lists for every tailnet device; the client payload now enables global
  filtering and existing broken clients are repaired in place (`AdGuardClientsCore` tests).
- **Tailscale DNS override gate**: keyed off the real AdGuard module state (installed + enabled
  + running 1053) instead of the legacy default-false preference, with the reason exposed in
  `/api/tailscale` and logged; tailscaled restarts with a refreshed env when module state changes.
  Added `--accept-dns=true`, and a post-update/startup reconcile watchdog (`TailscaleCore`
  JVM tests) when the backend is running without a local 100.x interface.
- **Note**: v1.0.55 was installed on the phone through the `SILENT_PACKAGE_INSTALLER` transport.
- **OpenCode provider/verification wrapper (REQ-20261221-006/007)**: `OpenCodeCore`/`OpenCode`
  enable only providers with a real key, pin `model`/`small_model` and build/plan/title/summary
  agents to a working model, restart and verify `/api/provider` + `/api/model`, store owner keys
  in `CredentialVault` (0600 key file, never logged), and show an explicit **Connect a provider**
  page/card instead of opening a silent no-model session (`OpenCodeCoreTest`,
  `tests/opencode.test.cjs`).

## 1.0.55

- **Cluster device connect/disconnect notifications (Item 16)**: new pure `ClusterNotifyCore`
  tracker (first online silent, 1 miss silent, 2nd `DEGRADED`, 3rd `OFFLINE`, 5-minute
  per-member/kind cooldown, 12 s observation gap, JVM tests), wired to `Cluster.membersJson()`
  liveness and a 15 s `ServerService` heartbeat tick that posts policy-gated (`Notify.decideFor`)
  member-named notifications with the distinct `ic_cluster` icon and push events
  (`9034e6a`, `741173a`); `cluster.member.online/offline/degraded` events + en/ar/pt labels.
- **AdGuard Home filtering fix**: `/control/filtering/status` self-check (`AdGuardFilteringCore.parseFilteringStatus`,
  honest `apiHealthy` states, TLS hostname verification), canonical template `filtering:` block and
  migration guard for existing installs (`73f5a44`).
- **In-app Diagnostics**: `GET /api/diagnostics` wired live with `DiagnosticsCore` tone rules,
  composed `Dashboard.diagnosticsJson()` sections wrapped per probe, localized dashboard rendering,
  mock/fixture and Node tests (`b5d8132`, `a994837`).
- **Real AdGuard filtering path**: the native Tailscale DNS patch routes `100.100.100.100` through
  AdGuard `127.0.0.1:1053` (split-DNS/MagicDNS preserved, delayed fail-open), with pure
  `TailscaleDnsCore`, honest `/api/tailscale` fields and native-patch tests (`b6a664d`, `557f059`,
  `715cf38`); fixes the phone bypassing filtering while AdGuard itself answered correctly.
- **Unified responsive cluster devices UI (REQ-20261220-004 UI)**: one `#devicesList` from the
  cluster API (self + members + nearby) with identity, item16 presence/last-seen, modules and
  battery/storage snapshots, device actions and `#cluster`/`#phones`/`#nearby` redirects; EN/AR/PT
  labels and 360/412px overflow tests (`6d30e45`, `b6a664d`). Cluster-wide control phases remain
  in progress and are not claimed in this release.

## 1.0.54

- **Route-table cleanup (API audit TASK-001-20)**: removed dead duplicate routes in `Dashboard.route()` —
  a second identical `POST /api/backup/prepare` + `GET /api/backup/status` pair, and a second
  `GET /api/phone/apps` branch (`phoneControl.listApps`, bare array) shadowed by the live
  `Power.installedApps` handler (`{access, apps}`) the Apps tab reads. No behaviour change: the
  winning branches are untouched. `tests/dashboard-routes.test.cjs` now fails on any duplicated
  `(method, seg)` condition and pins unknown `/api/` paths (e.g. `GET /api/config`) to the uniform
  JSON 404 instead of the SPA page (FINDING-002).
- **Needs a device check**: Phone control → Apps still lists apps; Backup prepare/status round trip.

## 1.0.53

- **AdGuard Home filtering self-heal**: canonical schema (top-level `filtering:` flags, root-level `filters:`),
  backup-before-write, idempotent pure-Kotlin repair, no API-password dependency, supervisor restart,
  `/api/adguard/status|repair|verify` monitoring with live DNS verification; detail in
  [`docs/releases/v1.0.53.md`](docs/releases/v1.0.53.md).
- **Permission audit & notification inbox**: 29-entry permission catalog with daily persisted job and
  notify-guard-compliant notification; encrypted, redacted notification inbox with listener service and
  dashboard API.
- **Docs/CI**: `docs/status.json` regenerated for 1.0.53; CI pending on `my-main`.

## 1.0.52

- **Android design-token alignment**: unified `tokens.json` palette (Material 3
  dark/light/OLED, dynamic colour, type scale, spacing, radii, motion, semantic
  tones incl. new `Tone.Info`); duplicate enums removed (single source in
  `UiTokens.kt`); full detail in [`docs/releases/v1.0.52.md`](docs/releases/v1.0.52.md).

## 1.0.51

- **Maintenance release**: version bump to 1.0.51, release-pipeline hygiene
  (certificate fingerprint printed and verified before packaging), baseline for
  the parallel desktop/Android UI-token tracks; detail in
  [`docs/releases/v1.0.51.md`](docs/releases/v1.0.51.md).

## 1.0.50

- **Signing epoch fixed**: the clean-slate certificate pin inside the app was missing three
  hex characters, so a correctly clean-signed install could never be recognised as such and
  the app always demanded a clean install instead of offering updates. The pin is now the
  full release fingerprint, guarded by tests, so clean-signed installs again report
  `epoch=clean` and update in place.
- **Dashboard fixes from the phone sweep**: service rows on phones keep readable names
  beside a single switch (the remaining actions wrap below instead of crushing the name to
  one letter per line); the Phone control title no longer collapses into a word-wide
  column; module descriptions wrap in full instead of being silently clamped; sign-in
  dialogs align their details in a grid with a dimmer backdrop and a header close button;
  and a 401 from another cluster phone no longer bounces your own session to the login
  screen in the middle of a poll.
- **Updates panel**: shows both signing epochs (`Signing epoch: legacy → clean`), and when
  a clean install is required it now offers the clean-install package (arm64 APK)
  directly.
- **Release verification**: release builds verify the decoded signing keystore and its
  certificate fingerprint before packaging, and print the fingerprint when publishing.

## 1.0.49

- **Dashboard visual fixes**: checkboxes and radios now draw a 20px box inside a 44px label
  target instead of a giant square covering their labels — `Keep me signed in` at login,
  `Start server when the phone boots` in Settings, and every other checkbox row. On phones,
  the drawer’s Recent links get the same icon-and-label rows as the main nav, the language
  picker is no longer clipped at the bottom of the drawer, collapsible group headers meet
  the 44px touch floor, and the menu scroll chevron no longer covers nav rows. The autostart
  row and the sidebar theme-mode label now translate in Arabic and Portuguese too.
  Before/after screenshots at 360px and 412px in `docs/screenshots/2026-12-16/`, pinned by
  `tests/ui-overflow.test.cjs`.
- **Version alignment**: the app’s internal version now matches this release’s tag and file
  names (`VERSION_NAME=1.0.49`, `VERSION_CODE=10049`). The previously published v1.0.0 assets
  carried 1.0.48 inside the APK despite their file names, which made an install look like a
  different version than the file that was installed.

## 1.0.48

- **Remote access can no longer lock you out (IR-005)**: token fields are blank-means-keep on every
  surface, and `tailscale up --reset` is never sent while the backend runs (hostname/routes/tags use
  `tailscale set`), with regression tests.
- **Loopback no longer bypasses the dashboard password**: a request from `127.0.0.1` is not trusted
  as local by itself.
- **OpenCode opens once and stays (IR-001)**: the module page answers its Basic-auth prompt from the
  surface that opened it.
- **Tamper-evident audit log**: hash-chained `AuditCore` behind the MCP audit log; **LivenessCore**
  makes cluster calls prefer the fastest live endpoint; **PermissionsTourCore** adds a live `tour`
  snapshot to `GET /api/phone/permissions`.
- **Also**: branding sweep finished where compatibility allows, NVIDIA NIM added to the suggested AI
  providers, guides formatted, and CI now gates the generated docs.
- **Needs a device check**: OpenCode from the dashboard and the app, and a Tailscale save with a
  blank token on a live backend. The vivo V2109 member was unreachable for this cycle.

## 1.0.47

- **Module Open uses the real admin URL**: catalog entries may declare an `open` block; `auto`
  resolves AdGuard's TLS state (https/8443 with TLS, http/3000 without) and `tailnet` picks the
  MagicDNS name for the certificate. Dashboard, connection sheet and the Android Open button.
- **AdGuard names devices again**: `AdGuardEndpointCore` reads `AdGuardHome.yaml`, so client
  naming reaches the TLS admin API instead of the dead plain port.
- **Security**: project-token confinement on disk (symlink escape closed), Gitleaks in CI
  (`.gitleaks.toml`), `serde_json` 1.0.157, `pkg/sftp` v1.13.13, `native/README.md` documents the
  Go override.
- **CI**: `my-main` builds on push, grouped gomod Dependabot, `cargo audit` gate; `Mcp.kt`, JUnit 4
  argument order and the scoped-token round-trip test fixed — `checks`, `secrets`, `apk` green.

## 1.0.46

- **Cluster control center**: a fixed, allowlisted quick-action catalog (`ClusterCommandsCore`, 15 actions)
  runnable on any cluster phone — `GET /api/cluster/commands` + `POST /api/cluster/exec` (audited;
  peers reach it via `/api/nodes/<id>/cluster/exec`). Elevated actions run one fixed Shizuku/root
  command only (`svc power reboot`), never a free-form command. Dashboard Cluster page gets a
  Control center card (target, preview, confirm for non-low risk); the app gets a native
  `ClusterActivity`. EN/AR/PT-BR; mock parity + tests.
- **MCP scoped tokens v2**: scopes (`read`/`write` + `files`/`shell`/`git`/`services`/`network`/`device`/`cluster`),
  optional expiry, last-used, `tokens/update` endpoint, empty project = server-wide token; expired
  tokens never authenticate; refusals name the missing scope; every token event is audited.
- **HA fixes**: Rollback now restores the newest verified local snapshot (`HaReplication.restoreLatest`)
  instead of silently turning HA off; witness policy is wired into `HaLeaseCore` (`witnessTerm`);
  a per-app numeric failover no longer overwrites the global mode.
- **Storage fix**: `safeDirName` keeps FAT serials uppercase and uses dashes — unblocks the v1.0.45
  release (tag moved to include it).
- **Docs**: new central `docs/INVENTORY.md`; ledgers and `status.json` updated.

## 1.0.45

- **AdGuard named clients fixed (root cause)**: Alpine edge ships AdGuard Home v1.0.0, which rejects
  `clients/add` with HTTP 400 when the name/IP is already taken; the sync now plans add/skip/update
  per device (`AdGuardClientsCore` + JVM tests), so device names register again.
- **Cluster-wide Lite mode**: one switch (dashboard Cluster page, or app Settings → Control & cluster)
  moves every paired phone between Full and Lite over mTLS; Lite only hides the heavy modules —
  nothing installed is stopped, so the host notices nothing.
- **Phone storage bridge**: with all-files access, modules can create folders and files directly on
  the phone — primary storage at `/mnt/phone`, extra volumes under `/mnt/phones/`.
- **UI unification**: module card buttons share one grammar (primary action / ghost / danger, uniform
  height); sidebar icons are always sized and legible.
- **App**: new **Control & cluster** section in Settings (phone control, cluster, edition).

## 1.0.36

- **Status order**: running → starting → failing → stopped → not installed for services and modules
  (`StateOrderCore`), applied to the API, the Overview services list and the Modules page, with a
  **Sort: Status / Name / Category** selector.

## 1.0.35

- **ntfy install**: starts the server briefly to create `auth.db`, then adds the admin.
- **Disabled modules**: a start re-enables them; installs enable the module; logs are readable from
  disk when the module is stopped. MariaDB verified running on the phone with 1.0.33.

## 1.0.34

- **Branding sweep**: MCP tokens `ps_…` (old `hdm_` migrated), `ps_session` cookie (old accepted),
  `ps-dark`/`ps-light` themes, `_phoneserver._tcp` mDNS (old type still advertised), SSH/terminal
  names, Caddy snippets and verify path, `.ps` deploy folders, OCI metadata — all with fallbacks where
  the old name persisted. Full inventory in `docs/BRANDING.md`.
- **SQL import**: `POST /api/backup/sql-import` + a Settings → Backup button reload the dumps a
  restored backup carried, after waiting for the database module to run.

## 1.0.33

- **Dock**: **AI model** and **Updates** tiles (cached, no network), localised names and copy
  (EN/AR/PT), and tests for the tile behaviour.
- **Phone control**: the selected tab is highlighted (the strip read `aria-pressed` while the code
  set `aria-selected`), one scrollable tab row on a phone, and real tablist/tabpanel semantics.

## 1.0.32

- **MariaDB starts**: proot has no init, so `/run/mysqld` is created by the install and before every
  `mariadbd` start.
- **A real phone folder for OpenCode**: `/storage/emulated/0/Projects` is created and saved at every
  server start and appears as `phone/`; the page shows the resolved folder and has **Create the folder**.

## 1.0.31

- **ntfy installs**: ntfy has no `--config` flag on the root or `user` command; it reads
  `/etc/ntfy/server.yml`. The install writes that file and creates the admin with
  `NTFY_AUTH_FILE=… ntfy user add`, and runs `ntfy serve`.

## 1.0.30

- **AI page tidied**: Notifications is a collapsed section, the history shows six with Show all and
  a capped panel, the model manager is flattened, and the chat fits a phone.
- **App Settings**: **Phones in the cluster** and **Update Phone Server** rows.
- **Projects folder**: created if missing, and OpenCode's install makes `/storage/emulated/0/Projects`.
- Carries 1.0.29: root mode, the Shell runner, the PostgreSQL install fix, one `ai-llama` daemon,
  plain phone-control fallbacks and the shaped backup.

## 1.0.29

- **Root is a real mechanism**: the capability matrix reports `root` when `su` works, for
  force-stop/disable/settings and the device toggles, with Shizuku as the fallback.
- **Run a shell command** (Phone control → Advanced): `POST /api/phone/shell` runs as root first,
  else Shizuku, and says which.
- **Calmer menu**: navigation group arrows are hidden until hover/open.

## 1.0.28

- **PostgreSQL installs**: `initdb` needs an empty data folder, so the password moved to
  `/var/lib/postgres/password` and the cluster is initialised in `/var/lib/postgres/data`.
- Includes 1.0.27: one `ai-llama` daemon, phone control without Shizuku, and the shaped backup.

## 1.0.27

- **One `ai-llama` daemon.** `Services.enabled` added the AI spec twice, so two daemons fought over
  port 8091 and one looped; it is added once now, so the local model starts cleanly.
- **Phone control without Shizuku.** Volume (AudioManager), DND (notification-policy access),
  brightness/rotation/timeout ("Modify system settings") and the network/hotspot/Bluetooth/airplane/
  location panels now work in plain mode, and the capability matrix marks them available.
- **Shaped backup.** Checkboxes for settings, module data, media and database dumps; a restore
  refuses an invalid file and snapshots the settings first (`pre-restore.psbackup`).

## 1.0.26

- **MariaDB and PostgreSQL modules** with generated passwords and **Connection details**; a
  **Shadowsocks-rust** userspace proxy module; `GET /api/databases/presets` for ready DSNs read from
  what is installed.
- **A phone folder for the agent**: a linked folder (or the phone's storage) at `phone/` inside the
  OpenCode workspace, surviving a reinstall, with **Save** and **Grant file access** on the MCP page.
- **A safer supervisor**: a daemon that crashes quickly six times in a row is left stopped with a
  reason instead of restarting forever.
- **A backup you can shape**: `?include=settings,modules,media,databases`, recorded in the manifest,
  with `mariadb-dump`/`pg_dumpall` SQL files.
- **Names**: request/API headers are `X-PhoneServer-*` (old accepted), and saved preferences move to
  `ps.*` with a fallback.

## 1.0.25

- **AI keys are `PS-…`** (`Ai.newKey()`); the repeater SSID prefix is `DIRECT-ps-…` and the
  Website's saved-stars key is `ps-stars`.
- **An external AI service can name its model.** The Connect form has a **Model** field for
  OpenAI-compatible services, so a server whose `/models` endpoint does not answer is still saved
  and its model is selectable (OmniRoute, Ollama, a gateway).
- **The AI chat buttons render again** (New chat / Delete had shown raw `${icon(…)}`).
- **Uninstall protection** (Phone control → Device administrator): keep the administrator on and
  require the dashboard password to turn it off; a device owner also blocks the uninstall.
- **AdGuard** logs the API's exact error on a refused client/rewrite and sends `ids` as a JSON
  array — fixes the silent HTTP 400 that left the query log showing only `127.a.b.c`.
- **OpenCode** pins its `XDG_*` directories under `/var/lib/opencode` (restarts keep its state) and
  sets `OPENCODE_SERVER_PASSWORD`.
- **ntfy** installs: `--config` is a root flag, so the admin account is created.

## 1.0.24

- **Phone control centre.** One page: the capability matrix (Shizuku / Device Owner / system deep
  link) that explains every disabled action, device settings (Wi‑Fi, data, Bluetooth, hotspot,
  brightness, rotation, volume, DND, timeout, lock), per‑app permissions, notifications, cache,
  disable and uninstall, bulk actions and an enabled state per app — in three languages
  (`PhoneControlCore.kt` + JVM tests + mock).
- **Real HA replication engine and a stable endpoint.** `HaReplicationCore.kt`: a SHA‑256
  content‑addressed chunk store (atomic writes, tamper rejection), AES‑256‑GCM at rest, v3 + legacy
  manifests, a delta plan/apply with traversal guards, resumable snapshots, retention/pinning and a
  battery‑aware policy; `HaEndpointCore.kt`: a `ha‑<app>.<cluster>.home.arpa` lease with a 30 s TTL;
  mTLS `/cluster/ha/manifest|chunk` and an on‑demand follower pull. 33 JVM tests.
- **A new mark.** The logo is a phone broadcasting a service (dark blue + emerald) across the
  launcher icon, the notification icon, the favicon, the site and the README.
- **ntfy installs.** `--config` is a root flag: the admin account is now created with
  `ntfy --config … user add --role=admin`.
- **OpenCode secured.** Its run command sets `OPENCODE_SERVER_PASSWORD` (it had set
  `OPENCODE_PASSWORD`), so the server is no longer open to the network.
- **AdGuard names after a reinstall.** Restarting AdGuard Home re-registers the named clients instead
  of waiting for the periodic pass.

## 1.0.23

- **AdGuard Home names, for real.** The client sync no longer reports success while AdGuard refuses
  the request: only HTTP 2xx counts, failures are logged with the status, a failed pass retries on
  the next minute, and starting or reinstalling AdGuard Home retries for about 80 seconds.
- **OpenCode starts.** Its install adds `libstdc++`, which the musl binary needs, so the module
  leaves backoff and shows its Open and Connection details buttons.
- **Root detection.** `/api/status` reports whether a working `su` exists and the phone capability
  note lists what root unlocks (DHCP on 67, low ports, silent installs) with a clear warning.
- **Reachability.** `GET /api/domains/services?check=1` marks a name whose service is down.
- **Arabic guide pages** on the website (16 pages, RTL, `hreflang`, sitemap).
- **The module install UI is translated.** Every module card's memory/CPU note and storage label, the
  Install/Open/Pause/Settings/Export/Import/Clear/Remove buttons and the connection dialog follow the
  selected language (EN/AR/PT-BR); `resources.json` carries the Arabic and Portuguese notes, kept
  complete by a JVM test and a Node guard.
- **Modules with no default password explain how to sign in.** Memos, Immich, Home Assistant,
  Navidrome, Seerr, Gitea, Forgejo, Radicale, Jellyfin and Gonic now show a **Connection details**
  button that explains the first-run account (or `admin`/`admin` for Gonic) instead of nothing.

## 1.0.22

- **AdGuard Home now names the devices that query it.** The client sync reads the Tailscale peer
  list through the same `/localapi/v0/status` call the dashboard uses, so every Tailscale device is
  registered as a named AdGuard client (and saved LAN names too), repeated runs no longer duplicate
  a rewrite, and both passes log their result to the job log.

## 1.0.21

- **The control panel opens without a password on the phone itself.** A genuine loopback
  connection (`http://127.0.0.1:8800`, the WebView inside the app) is trusted; browsers, LAN
  clients and tunnel visitors still need the password.
- **IPCam captures: select many and see free space.** Selection checkboxes, a **Select all** /
  **Delete selected** toolbar with one confirmation, and the used and free bytes at the top of the
  gallery.
- **Arabic website.** The website home and FAQ now have Arabic routes (`/ar/`) with right-to-left
  layout, the language selector, `hreflang` links and the sitemap updated.
- **HA cluster dashboard.** Member cards with health, heartbeat age, round-trip time and version; a
  quorum/witness/leader panel; per-app sync state and RPO; a live lease/failover timeline; a
  Rollback action; and the cluster network tools (ping, traceroute, speed test, reachability).
- **Dock 2.0 core.** Modes, a local tile library, 1×1/2×2/3×3 layouts with drag reorder and
  preview, burn-in shift, a dim schedule, wake sources, RTL and a network-free invariant, in
  `Dock20Core.kt` with 17 tests.
- **Notifications.** A **webhook** (validated http(s), POSTed as JSON) and a **daily digest** at a
  chosen time, both with their own fields in the Notifications card.
- **AI provider health.** A **Check** button on every provider, backed by
  `POST /api/ai/providers/<id>/health` (ok, latency, model count, error).
- **No more process death on an interrupted run.** Reading a child process's output no longer lets
  an `InterruptedIOException` escape the thread and kill the app when a run is stopped or restarted.
- **Every text response compressed.** The dashboard page was already gzipped; the HTTP layer now
  also gzips the other text responses (the i18n script, JSON, SVG) that did not set
  `Content-Encoding`, so nothing reaches the browser uncompressed.

## 1.0.19

- **Refined look, same name.** The product stays **Phone Server**; the mark was redrawn as a
  cleaner gradient phone that serves a home (a roof over two server units, with signal arcs) and
  applied to the app, the launcher icon, the dashboard favicon, the website PNGs and the desktop
  companion. The package id, the protocol ids and the GPL-3.0 licence are unchanged.
- **Lite and Full editions.** *Lite* is a minimal core — dashboard, files/NAS, SSH, Direct Share,
  MCP and cloud AI — and ships only the core catalog apps; *Full* adds the media stack, the
  on-device llama.cpp runtime and every optional module. Both share the package name, so switching
  edition keeps your data.
- **AI routing, usage and cost.** Providers keep an ordered routing chain per task (`default`,
  `chat`, `brief`, `coding`) tried after the requested model, an OmniRoute preset, optional
  per-provider prices driving a usage/cost/latency view, and a model manager that lists downloaded
  GGUF files with Use and Delete.
- **MCP control.** A per-tool permission matrix that hides a disabled tool from every client, a
  per-client request limit (0–600 per minute, HTTP 429), and a test console that runs read-only
  tools for real and only validates the arguments of tools that change the phone.
- **Notifications.** Two more events (low storage, a module that stopped) and per-event channel
  routing, so one event can go to ntfy only and another to Telegram only.
- **OpenCode module.** Run the OpenCode coding agent on the phone with a generated login, a
  browser UI on port 4096 and the developer workspace at `/mnt/homedroid/projects`.

## 1.0.17

- **Hotfix — server stopped at launch on Android 14+:** the foreground service asked for the
  `dataSync` type while its manifest declared only `specialUse`, so Android killed it as it
  started. It now asks only for the declared `specialUse` type.
- **Notification intelligence:** a Notifications card sends server events (online, job finished or
  failed, updates available, low battery) through the existing ntfy topic or Telegram bot, with
  severity, quiet hours, cooldowns, per-event toggles and a 100-entry history.
- **AI providers and sessions:** provider presets with key links, a model filter and per-provider
  visibility, and browser-local chat sessions with rename and delete.

## 1.0.16

- **Rebrand finished:** the phone app, dashboard, desktop companion, site, issue templates and
  guides use the Phone Server name. Old protocol ids (`X-Homedroid-*`, `_homedroid._tcp`,
  `homedroid-*` theme aliases and data paths) keep working, and the desktop companion reads its
  pre-rename config once so existing pairings survive.
- **Dashboard navigation rebuilt:** seven sidebar groups, breadcrumbs, a command palette, recent
  pages, a mobile tab bar and redirects for every old hash.
- **Direct Share 2.0:** browser-to-browser transfers with binary framing, resumable transfers
  through IndexedDB, SHA-256 verification and a fallback link.
- **Phone control:** launchable apps, 24-hour screen time, power, Shizuku and device
  administration in one page.
- **AI usage and cost:** per-provider tokens, cost and latency, with a reset action.
- **Model manager:** downloaded GGUF files, disk usage and delete.
- **HA replication encryption:** every chunk is sealed with AES-256-GCM before it leaves the
  phone; delta sync is unchanged.
- **Screenshots:** every dashboard capture is regenerated from the current build for the README
  and site.

## 1.0.15

- **Restart that survives:** the server returns after a reboot, quick boot or update, and a
  15-minute watchdog restarts it if Android stops the service.
- **Phone control:** every launchable app with Open, Limit, Stop and Info, plus 24-hour screen
  time after Usage access is granted.
- **HA ownership:** each app stays on the chosen phone, moves to another online member after
  90 seconds without an answer, and moves back when the chosen phone returns. Leaving a cluster
  tells every member first.
- **Updates and screens:** installed modules are grouped under Updates, Running and Stopped, with
  clearer update actions.

## 1.0.14

- **Device administrator (optional):** activate it from the phone or the dashboard, then lock the
  screen, erase the phone or reset its lock-screen password from **Phone control → Device
  administrator** or MCP (`device_admin`). Erase needs `ERASE` typed and a second confirmation;
  passwords need 4–64 characters. Device owner is reported and still needs a factory-reset phone.
- **Project tokens for MCP:** a token bound to one project that only opens the developer tools and
  cannot see other projects, stored as a SHA-256 hash, created and revoked in the dashboard or over
  `/api/mcp/tokens`. The master token is unchanged.
- **opencode tab in the MCP card:** the exact `opencode.json` snippet plus the last call from
  opencode, read from the audit log.
- **LAN naming and gateway discovery:** discovery includes the default gateway, resolves names and
  keeps them across rescans; named LAN devices are published as `<name>.home.arpa` in AdGuard Home
  by the 15-minute sync, without overwriting a different existing answer.
- **Single-active HA (opt-in):** followers stop their copy of the HA apps so only the leader serves
  them, and Phone Server starts those apps again when the phone becomes leader, the option is
  turned off, or the cluster goes away.
- **Forgejo:** optional module beside Gitea, port 13001, its own data folder and `apk` updates.
- **Localization:** the new dashboard copy is in English, Arabic and Portuguese with key parity.
- **Docs:** `docs/guides/mcp.md`, `docs/guides/opencode.md`, `docs/guides/new-features.md`,
  `docs/MODULES-INVENTORY.md` and `docs/releases/v1.0.14.md` cover the release.

## 1.0.13

- **Package renamed to `dev.phoneserver`** (was `dev.homedroid`): the Android application ID now
  matches the public name. In-place upgrades from 1.0.12 and earlier are NOT supported — users must
  backup via **Settings → Backup**, uninstall the old app, install the new APK, then restore the
  backup. This is a one-time migration.
- **Updates is its own page:** the update pills and the System menu open **Updates** directly,
  instead of routing through Settings and then the Updates tab. Settings keeps four tabs (Server,
  Appearance, Backup, Recovery); old `#settings/updates` links still land on the Updates page.
- **Author credit, labelled and visible:** the maintainer signature appears, marked **Maintained
  by**, in the dashboard sidebar footer, the dock strip, the Android home screen and
  **Settings → Server → About**. It no longer reads like the signed-in user because the label says
  whose signature it is. The update card no longer repeats it.
- **Module updates on the Updates page:** every installed module is listed with its own version
  and Update button, so phone and module updates live in one place. The card always shows
  **What's new** (including the installed version's notes) and says **newer than the latest
  release** when the installed build is ahead of the public one, instead of claiming "up to date".
- **The sidebar language picker works:** it is populated from the shipped catalogues (English,
  العربية, Português), styled as a labelled control, and changing it retranslates the sidebar
  entries and signature and applies RTL immediately.
- **No jump when toggling a module:** turning a module on or off keeps the page scroll and the
  focused switch where they were instead of redrawing the list from the top.
- **Network tools repair themselves:** before a run, the selected tool checks that its Alpine
  binary is still present and reinstalls only that package if the proot root lost it. The internet
  speed test no longer fails with `env: can't execute 'curl': No such file or directory` (exit
  127), and it gets 120 seconds for a slow link instead of timing out at 60.
- **The Wi-Fi repeater's QR is easy to find:** the **Join with a camera** card is now the first
  card under the page header, and a **Join with a camera** button in the header opens it as a
  dialog with the network name and a copy-passphrase action. The new labels and dialog are
  translated in English, Arabic and Portuguese.
- **Direct Share has a way out and a language picker:** the page header now carries a **Dashboard**
  link and a language selector (English, Português, العربية). It follows the dashboard's saved
  language (`hd.lang`) and switches in place, without leaving the page or losing an invitation.
  The Direct Share copy is now fully translated to Arabic as well.
- **Garbled symbols fixed:** the Kotlin sources had been saved as UTF-8 twice, so the phone showed
  `Â°C` instead of °C, `â†‘`/`â†“` instead of the network arrows (the † in that garbage looked like a
  cross), `â€”` instead of an em dash, and box-drawing job logs as `────`. Every double-encoded
  sequence was decoded back to its real character, and `tests/encoding.test.cjs` now fails the
  suite if it happens again.
- **A notes/fault ledger:** `docs/NOTES.md` records every report with the reporter's words, its
  cause, the fix and a status, so nothing said between sessions is lost. `tests/notes.test.cjs`
  keeps the structure and `AGENTS.md` requires the entry in the same change.
- **Battery consumption reviewed and fixed:** the server no longer holds a partial CPU wake lock
  and a high-performance Wi-Fi lock for its whole lifetime. `ServerPower` holds them only while
  charging, while an install/update/deploy/restore/backup runs, or when Ultimate is selected, and
  releases them on battery otherwise. The camera holds its partial lock only during live view,
  monitoring or a capture. `/proc` metrics
  are cached for 2 s, network addresses for 15 s, AdGuard client sync runs every
  15 min and only while AdGuard is running, and the desktop acknowledgement sweep runs once a
  second. The full audit, the Doze trade-off and the `adb dumpsys batterystats` procedure are in
  `docs/BATTERY.md`.
- **Installed modules first:** the Apps list opens with an **Installed** group, so a module you just
  installed is at the top next to the **Update all** controls. Categories still group the apps that
  are not installed, and search/filter results sort installed apps first.
- **Cluster finds a phone that moved:** every phone advertises all of its local IPv4 addresses
  (Tailscale first), each paired member remembers every address it was seen at, and status/forwarded
  requests try them in order. When none answer, the phone probes pinned tailnet peers on the cluster
  port and adopts the address whose certificate matches — fixing a member stuck on an old Wi-Fi
  address after it changed networks.
- **Arabic RTL localization (phase 1):** the web dashboard sidebar (group headings and every nav
  entry) and the maintainer signature are translated. Language selector in the sidebar footer. RTL
  layout supported via `dir=rtl` and logical CSS properties. Settings, module cards, the Updates
  page and every other page body will follow in subsequent releases.

## 1.0.12

- **Less crowded navigation:** sidebar and split layouts use one accordion group at a time
  (Apps, Storage, Network, Devices, AI & automation, System). The active page opens its own group,
  the choice is remembered, and Wake on LAN/Direct Share sit with the pages they belong to.
- **Settings in five tabs:** Server, Appearance, Updates, Backup and Recovery, addressable as
  `#settings/<tab>`; each tab loads only what it shows. Update links open the Updates tab directly.
- **One module catalogue:** categories now come from `apps.json`, so the web dashboard and the
  Android app library group Media, Home, Files, Developer, Security and Mail the same way. New
  apps no longer need a second category list, and the Android library shows category headings
  that hide with filtered results.
- **Direct Share page:** current Phone Server branding, a single clear **Choose files** control
  instead of a duplicated native file input, a file-count/selection line, and a visible
  **Create invitation** fallback when device discovery cannot see the other browser. The LAN-only
  note is now informational instead of an error, and the in-app WebView opens the page in the same
  tab so Back returns to the dashboard.

## 1.0.11

- **Phone control page:** power profiles, app use and Shizuku moved out of Settings into a
  dedicated page under **Devices**, next to IPCam and Cluster. Settings keeps the server and app
  preferences, including Services & connections.
- **Shizuku card:** rebuilt for phone widths with a clear state row, wrapped chips and the missing
  actions: **Open Shizuku**, **Grant permission**, **Check again** and **Setup guide**. When
  Android blocks a background activity start, Open posts a notification whose tap opens Shizuku.
- **In-dashboard guides:** setup guides for phone control, Shizuku, backups, module categories,
  high availability, MCP, the dock status strip and encrypted DNS, using the existing
  step-by-step dialog. The encrypted-DNS guide now says DoT **8854**, not 8853.
- **MCP:** the Tailscale address is built from the phone's real `.ts.net` name instead of showing
  `<your-tailnet>`, so the copied URL connects. `run_command` defaults to the `scratch` project and
  accepts `timeout` as an alias for `timeoutSec`, fixing the two argument errors in the audit log.

## 1.0.10

- **Encrypted DNS:** AdGuard's DoT listener now uses port 8854. The app's own loopback DoH
  listener already owns 8853, so AdGuard used to exit with "address already in use" even when the
  certificate was valid. The status card now requires both the HTTPS and DoT listeners, not just
  the web UI.
- **Verified on the phone:** with the new port, DoH answered a real `example.com` query and DoT
  presented the `phone-server-p.tail3d28bc.ts.net` certificate over TLS 1.3.

## 1.0.9

- **Encrypted DNS:** Android builds of tailscaled compile the LocalAPI certificate route out, so
  `tailscale cert` always answered 404. Encrypted DNS now reuses the certificate tailscaled caches
  for HTTPS Serve, briefly configuring Serve when needed, and checks that the key matches the
  certificate before AdGuard starts with it.

## 1.0.8

- **Power & app use:** Ultimate, Balanced, Battery saver and Maximum saver profiles, UsageStats app
  use with screen time, and force-stop/open actions. Optional Shizuku adds shell actions and silent
  updates.
- **Backups:** live progress percentage and a choose-where-to-save dialog.
- **Dock strip:** update dot (blinking orange/green/red), download and backup percent, cluster and
  HA state.
- **Modules:** category filter/sort, plus Ntfy, Memos, Radicale, Gonic and vnStat (24 apps).
- **Fixes:** Grafana starts with Alpine's `/etc/grafana.ini`; MCP power/app/Shizuku/backup tools.

## 0.9.8.1 beta

- **Direct Share:** browsers with the sharing page open can discover one another on the LAN
  and transfer files without a dashboard login. Plain HTTP works on a trusted LAN, with
  file data encrypted by WebRTC and a notice about device identity.

See the [0.9.8.1 release notes](docs/releases/v0.9.8.1-beta.md).

## 0.9.8 beta

- **Direct Share:** pair browsers with a one-time invitation and send files over an encrypted,
  direct WebRTC connection on the local network.
- **Modules:** the dashboard displays bundled app logos. Eclipse Mosquitto is available with a
  unique default password for MQTT clients. Requested in [#46](https://github.com/AURES-DZ/phone-server/issues/46).
- **USB storage:** Files can probe known removable mount paths when Android prevents listing
  `/mnt/media_rw`. This follows up on [#42](https://github.com/AURES-DZ/phone-server/issues/42).

See the [0.9.8 release notes](docs/releases/v0.9.8-beta.md).

## 0.9.7 beta

- **Apps and Modules:** Search by name or ID. The Android app library and web dashboard sort their
  lists alphabetically. Contributed in [#51](https://github.com/AURES-DZ/phone-server/pull/51).
- **Temperature:** The dashboard and Dock mode skip battery charge gauges when selecting a CPU
  temperature. Contributed in [#49](https://github.com/AURES-DZ/phone-server/pull/49).
- **USB storage:** Phone Server can discover readable drives that Android mounts under `/mnt/media_rw`
  without publishing an alias under `/storage`. Reported in [#42](https://github.com/AURES-DZ/phone-server/issues/42).

See the [0.9.7 release notes](docs/releases/v0.9.7-beta.md).

## 0.9.6.9 beta

- **Web hosting:** Caddy defaults to the numeric loopback address `127.0.0.1:2019` for its
  admin API, so startup and reload work on Android devices that cannot resolve `localhost`.
  Existing Caddyfiles keep their contents, and any explicit admin setting still takes precedence.
  Reported in [#44](https://github.com/AURES-DZ/phone-server/issues/44), with the fix started in
  [#45](https://github.com/AURES-DZ/phone-server/pull/45).

See the [0.9.6.9 release notes](docs/releases/v0.9.6.9-beta.md).

## 0.9.6.8 beta

- **Vaultwarden:** a self-hosted Bitwarden-compatible password manager, loopback-only with a
  hashed admin token and a setup guide for HTTPS. Apps can declare `"openable": false`.
  By @juniormichieletto in [#39](https://github.com/AURES-DZ/phone-server/pull/39).
- **Syncthing:** peer-to-peer folder sync with a generated web UI login and telemetry off.
  By @juniormichieletto in [#38](https://github.com/AURES-DZ/phone-server/pull/38).
- **aria2:** a lightweight torrent client that Radarr, Sonarr and Prowlarr connect to.
  By @blackout314 in [#21](https://github.com/AURES-DZ/phone-server/pull/21).
- **Cloudflare solver:** passes Cloudflare checks for Prowlarr with the phone's WebView, off by
  default and loopback-only. By @UjjwalBudha in [#36](https://github.com/AURES-DZ/phone-server/pull/36).
- **Security:** the solver refuses every spelling of a local address and names that resolve to
  one; aria2's RPC listens on this phone only.
- **Website:** the language switcher sits in the top right on phones.

See the [0.9.6.8 release notes](docs/releases/v0.9.6.8-beta.md).

## 0.9.6.6 beta

- **Servers stop restarting in a loop on Android 11 and 12:** where Android's `setsid` forks and
  exits at once, Phone Server now waits with `setsid -w` and stops the real process group.
  Reported in [#31](https://github.com/AURES-DZ/phone-server/issues/31), fixed in
  [#34](https://github.com/AURES-DZ/phone-server/pull/34).
- **32-bit phones can install apps again:** on "TLS: server certificate not trusted", Phone Server
  adds the phone's trusted certificates to Alpine's and retries, then falls back to http (package
  signatures are still checked). Reported in [#28](https://github.com/AURES-DZ/phone-server/issues/28).
- **USB drives show up in Files:** read-only drives and drives missing from Android's storage list
  are now found and labelled "USB drive". Reported in [#24](https://github.com/AURES-DZ/phone-server/issues/24).
- **Website download links only move once a release is built:** no more "Page not found" while
  the APKs are building. Reported in [#33](https://github.com/AURES-DZ/phone-server/issues/33).

See the [0.9.6.6 release notes](docs/releases/v0.9.6.6-beta.md).

## 0.9.6.5 beta

- **Local AI starts on Android 17:** every model crashed in a restart loop with
  `CANNOT LINK EXECUTABLE "/system/bin/setsid": cannot locate symbol "_ZNSt3__113__hash_memoryEPKvm"`,
  because the AI runtime's library path also reached Android's own `setsid`. It now reaches only
  llama.cpp. Reported in [#27](https://github.com/AURES-DZ/phone-server/issues/27).
- **Deleting an app's library takes a typed confirmation:** removing an app or clearing its data
  with "Also delete everything in the library" ticked now shows the folder and every other app
  that uses it, and needs the word "delete" typed, in the Android app and the web dashboard. The
  server refuses the request without it. Prompted by
  [#25](https://github.com/AURES-DZ/phone-server/issues/25).
- **Phone Server Desktop no longer freezes after Unpair:** Unpair deadlocked the companion, so its
  control page stopped updating and the webcam could not connect. The status page also no longer
  waits on camera settings while holding other locks.
- **The Windows 11 virtual camera works:** "Phone Server Camera" now appears to Windows apps and
  delivers 1280x720 at 30 fps in NV12, YUY2 or RGB32. Before, Windows could not activate it, and
  frames could not reach the Frame Server service that hosts it.
- **Dashboard switches are clear in single-colour themes:** off is an outlined track, on a filled
  one.

See the [0.9.6.5 release notes](docs/releases/v0.9.6.5-beta.md).

## 0.9.6.4 beta

- **Installed apps show whether an update is really available:** each app now shows Update
  (highlighted), Up to date or Checking..., or a notice when the check failed, in which case Update
  stays clickable. A new "Check for updates" button rechecks, and "Update all" updates only the
  outdated apps, one by one, within one restart. Works in both the web dashboard and the Android app.
  Contributed by [@juniormichieletto](https://github.com/juniormichieletto) in
  [#22](https://github.com/AURES-DZ/phone-server/pull/22).
- **Tailscale now starts on the phones 0.9.6.2 missed:** on some Android 11+ phones Tailscale still
  crashed at startup with `netmon.New: route ip+net: netlinkrib: permission denied`. The fallback
  added in 0.9.6.2 asked Android to open the same kind of network socket that Android blocks, so it
  failed too. It now asks for the address list without that step, the way Android's own
  `getifaddrs` does. If the fallback ever fails, the Tailscale log now shows why instead of only
  the first error. Phones where Tailscale already worked are unaffected. Reported in
  [#17](https://github.com/AURES-DZ/phone-server/issues/17) and
  [#20](https://github.com/AURES-DZ/phone-server/issues/20); fix by
  [@juniormichieletto](https://github.com/juniormichieletto) in
  [#23](https://github.com/AURES-DZ/phone-server/pull/23).
- **Rebuilding native binaries after a patch change** now starts from a clean copy of the cached
  source, so a changed patch no longer clashes with an older one.

See the [0.9.6.4 release notes](docs/releases/v0.9.6.4-beta.md).

## 0.9.6.2 beta

- **Tailscale starts on more phones:** on some Android 11+ phones (reported on Samsung One UI,
  Android 15) the Tailscale module crashed at startup with
  `netmon.New: route ip+net: netlinkrib: permission denied`, because Android blocks the call that
  lists network interfaces. Tailscale now falls back to a call Android still allows. Phones where
  it already worked are unaffected. Reported in
  [#17](https://github.com/AURES-DZ/phone-server/issues/17).

See the [0.9.6.2 release notes](docs/releases/v0.9.6.2-beta.md).

## 0.9.6.1 beta

- **A calmer sidebar:** the heavy scrollbar on the slim Rail and the sidebar is gone. A soft
  fade on the cut-off edge and a small chevron now show that the menu scrolls.
- **Less empty space on big screens:** the Overview fills wide monitors (the Terminal theme's list
  style used to stop at 820 px), services flow into columns, vitals sit side by side, and content
  is centred instead of hugging the left edge.
- **Fixed:** a stray 1 px page scrollbar on short pages.

See the [0.9.6.1 release notes](docs/releases/v0.9.6.1-beta.md).

## 0.9.6 beta

- **Automated movies and TV:** Prowlarr, Radarr, Sonarr and Jellyseerr (now called Seerr) join
  the app library. Ask for a movie or show and the phone finds it, downloads it with
  qBittorrent and files it in Jellyfin. Phone Server wires the apps together, so there are no API
  keys to copy between them. Sonarr is version 5, Sonarr's test release, because version 4
  can't run on Android. Requested in
  [#15](https://github.com/AURES-DZ/phone-server/issues/15).
- **Know what each module costs:** typical memory and CPU use on every module, in the
  dashboard, the phone app and [the module table in the README](README.md#how-much-memory-and-cpu-each-module-needs).
- **A tighter phone app:** a denser Overview that fits small phones and spreads out on
  tablets, one-row app actions, and less empty space throughout.
- **Fixed:** the web terminal, which didn't open in 0.9.5.
- **Security updates** for the Go libraries inside Caddy, cloudflared and Tailscale.

See the [0.9.6 release notes](docs/releases/v0.9.6-beta.md).

## 0.9.5 beta

- **A redesigned phone app:** Material 3, wallpaper colours on Android 12+, OLED black and
  burn-in protection. The app library and settings have been rebuilt too.
- **A dashboard you can arrange:** six layouts (sidebar, rail, top bar, split, focus and kiosk),
  13 themes, font choices, overview widgets and a Ctrl/Cmd+K command palette. Preferences live
  on the phone and follow you between browsers.
- **Dock mode:** five clock faces, live server tiles, a red night mode and OLED care. Works
  while charging or as Android’s screen saver. Four status widget sizes and a new clock widget.
- **MacroPads + Phone Server Desktop:** custom phone buttons for your computer, plus a wireless
  phone webcam. Linux, Windows and macOS companion downloads below.
- **Hosting from the dashboard:** add your own domain, keep dynamic DNS (DuckDNS or Cloudflare)
  updated, set firewall rules and read request logs. Go, PHP, Bun and Deno join Node.js, Python
  and static deployments. Upload ZIP/tar archives, trigger deploys from CI, run build pipelines
  and roll deployments across load-balanced cluster phones.
- **MCP and databases:** let AI assistants such as Claude, Cursor and VS Code manage the server
  over MCP, with write tools off until you allow them and an on-phone agent that asks before
  it changes anything. Browse SQLite databases with a schema diagram and a SQL console, or use
  the JSON document store.
- **Your own mail server:** install Stalwart from the app catalog and follow the guided setup
  in the dashboard. It lists the DNS records to copy, runs health checks and shows the settings
  for your mail apps. Many home internet providers block port 25, so you may need a relay.
- **Wi-Fi repeater:** the phone hosts a Wi-Fi Direct network and shares its connection through
  a built-in HTTP, SOCKS5 and PAC proxy. Join with a QR code. It is proxy-based, so apps that
  ignore proxy settings will not work.
- **Security and fixes:** PIN/biometric app lock, Keystore-encrypted secrets, DNS install fixes,
  configurable SSH port, a terminal that works with SSH off, and installed-app updates from
  the phone or dashboard.

- **Camera controls and a custom MacroPads look:** zoom, torch, focus, exposure, white balance
  and presets for the PC webcam; backgrounds, fonts and icons for the button deck.

See the [0.9.5 release notes](docs/releases/v0.9.5-beta.md).

## Older releases

- [0.9.4 beta](docs/releases/v0.9.4-beta.md)
- [0.9.3 beta](docs/releases/v0.9.3-beta.md)
- [0.9.2 beta](docs/releases/v0.9.2-beta.md)
- [0.9.1 beta](docs/releases/v0.9.1-beta.md)
- [0.9.0 beta](docs/releases/v0.9.0-beta.md)
- [0.8.5 beta](docs/releases/v0.8.5-beta.md)
- [0.8.4](docs/releases/v0.8.4.md)
- [0.8.3](docs/releases/v0.8.3.md)
- [0.8.1 beta](docs/releases/v0.8.1-beta.md)
- [0.4.1 beta](docs/releases/v0.4.1-beta.md)
