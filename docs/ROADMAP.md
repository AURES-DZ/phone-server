# Roadmap — every requested feature, one source of truth

This file exists so nothing the maintainer asks for is forgotten across sessions. **Update it in the
same change** that ships a feature: move the item to *Done* (with the version) or adjust its status.
`tests/roadmap.test.cjs` fails if an item loses its status marker or if the file is removed.

Status: `[x]` done, `[~]` partial, `[ ]` to do.

## First priority — rename the `homedroid` folder everywhere (requested 12 December 2026)

`homedroid` was still a real folder in three places, not only a label: the Alpine bind mount
`/mnt/homedroid` (the whole developer workspace lives at `/mnt/homedroid/projects`), the media-stack
tools at `/usr/local/lib/homedroid`, and the module data folders `/var/lib/homedroid-*`. Because
OpenCode sessions, shell profiles, Caddy snippets, aliases and installed module data already point at
the old paths, this was a migration with a one-release compatibility shim, not a search-and-replace.

- [x] Rename the folder to `phoneserver` in one release and keep every existing install working: bind
  `${paths.home.path}` at `/mnt/phoneserver` and the linked folder at
  `/mnt/phoneserver/projects/${AgentFolderCore.GUEST_NAME}` in `Alpine.kt`, and also keep `/mnt/homedroid`
  and `/usr/local/lib/homedroid` as rootfs symlinks (`Alpine.LEGACY_LINKS`) so sessions, aliases and
  scripts that hard-code the old path keep running; update the `Projects.kt` workdir to
  `/mnt/phoneserver/projects/$id`, `DatabaseDump.kt` to `/mnt/phoneserver/dbdump`, and the OpenCode
  module `run` script to `cd /mnt/phoneserver/projects`. Move `/usr/local/lib/homedroid` (the ffmpeg
  shim and `media-stack`) to `/usr/local/lib/phoneserver` with `Migrations` and update `Alpine.kt`
  `FFMPEG_SHIM`/`MEDIA_STACK`, `apps.json`, `assets/media-stack.sh`, `tools/bench.py` and
  `tests/media-stack.test.cjs`. Migrate `/var/lib/homedroid-*` (gitea, forgejo, mosquitto, minio,
  navidrome, grafana, prometheus, ntfy, memos, radicale, gonic) to `/var/lib/phoneserver-*` with a
  one-time `mv` in `MigrationsCore`, and add the `phoneserver` Mosquitto user to an existing password
  file on repair. Update the user-visible copy: the OpenCode guide in `dashboard.html`/`dashboard-i18n.js`
  (EN/AR/PT-BR), the `Phone Server Gitea`/`Phone Server Forgejo` `APP_NAME`, and the Mosquitto/MinIO
  users, which are now `phoneserver`. Shipped in 1.0.38; `grep -rI homedroid` now finds only the
  documented read-fallbacks in `docs/BRANDING.md`, and `node --test tests/*.test.cjs` plus
  `AppsTest`/`media-stack.test.cjs` pass.
- [ ] Drop the legacy binds/symlinks and read-fallbacks in 1.1: `/mnt/homedroid`,
  `/usr/local/lib/homedroid`, `HOMEDROID_TERMINAL_TOKEN`, the old session cookie and header names.
  Accept when a fresh 1.1 install greps clean and an upgraded one still keeps its workspace.

## 1.0.40 — phone-fit interface, inbox, live sockets and honest limits (requested 13 December 2026)

This release responds to a long list of interface and control requests. Each line says what shipped
and what is still open; nothing is marked done unless the code is in this tree and the tests pass.

- [x] **Stop the Control Panel opening slowly and overlapping on a phone.** One ruleset at the end of
  the stylesheet (inside the phone breakpoints only) sets `min-width: 0` on cards, grids and rows,
  wraps action rows and page headers, scrolls wide tables inside their card, keeps dialogs within
  `100dvh`, and stops iOS zooming inputs below 16px, which was pushing the whole layout sideways.
- [x] **Reorder every page for a phone and stop elements overlapping.** The sidebar is a modal drawer
  with one scroll area (the nav), a static footer, safe-area padding and a full-height background, so
  it no longer stops short or shows a gap above the icon; cards, list rows, buttons and tabs stack or
  scroll horizontally instead of colliding.
- [x] **Return to the top when the page changes.** `route()` remembers the last page and scrolls the
  window and `#mainContent` to the top only when the tab actually changes, so polling does not jump
  the reader back while they are scrolling.
- [x] **Remove the deployment button from the other sections.** The Deployments header and its list
  lived outside a `data-view` wrapper and were rendered inside the neighbouring page; it now has its
  own hidden section, so the button appears only on `#deploys`.
- [x] **Make Phone Server appear in Android's Notification access list.** Added a real
  `NotificationListenerService` (`PhoneNotificationService`) declared with
  `BIND_NOTIFICATION_LISTENER_SERVICE`; Android only lists an app there when the service exists.
- [x] **Add Inbox pages for notifications, SMS and calls, with controls.** New `#inbox` page and
  `/api/inbox*` routes: read and dismiss notifications (one or all), open the owning app, list SMS by
  conversation, send an SMS, read the call log and place a call. Each permission is shown with its
  real granted state and a one-tap request; the SMS/call/contact permissions are now declared.
- [x] **Hide every trace of the app in one tap.** The launcher icon moved to an `activity-alias`, so
  `POST /api/phone/hidden` can disable it and bring it back later. The mandatory foreground-service
  notification cannot be removed by Android law; the quieter notification option remains the honest
  limit.
- [x] **Show `/mnt` (the phone's mounts) in Files and OpenCode.** `FileBrowser.roots()` now exposes
  `/mnt` as a readable root when Android lets the app read it, next to the existing explicit roots.
- [x] **Firewall: live connections, states and one-tap blocking.** New `ConnectionTable` reads
  `/proc/net/{tcp,tcp6,udp,udp6}`, resolves each uid to its app, and the Firewall page shows the
  sockets, their states, established/listening counts and a *Block* button that adds a deny rule.
- [~] **Firewall policies, sections and real-time alerts.** Rules, presets, simulation, scopes and
  the live table are in place; pushing an Android-side packet filter is not possible without root or
  a VPN service, so alerts read the socket table on demand rather than watching every packet.
- [~] **Wi-Fi repeater maintenance, speed, client count and advanced settings.** 1.0.41 adds
  **Restart** (rebuilds the group without changing the name or passphrase and resets the retry
  delay), a live **speed-history** chart beside the client table and the existing sent/received
  totals, and the client list is polled every three seconds while the page is open. Advanced
  channel selection, per-client limits and a proxy rate cap are still open.
- [~] **Phone Control: ADB wireless/Shizuku presets, per-app permission editing and app install/delete
  from the dashboard.** 1.0.41 ships the ready-made command buttons (battery, storage, memory,
  uptime, top, packages, Wi-Fi, Doze whitelist, animation on/off) that run through root or Shizuku
  and report which mechanism ran them, **APK install streamed from the browser** into Android's
  `PackageInstaller` (PK check, 300 MB cap, one-time “allow installs” switch, abandoned session on
  failure) and a package-name-checked uninstall endpoint. Per-permission **editing** (grant/revoke)
  and wireless-ADB pairing are still open.
- [~] **IPCam: ordering, image/video controls, delete/share/stream.** 1.0.41 adds a saved gallery
  order with up/down buttons (`POST /api/camera/order`), sharing through the browser's Web Share API
  (file when supported, otherwise a copied link), and keeps the existing delete/select-all and
  preview/download actions. Deleting a capture also removes it from the saved order. Stream quality
  presets and per-capture trimming remain open.
- [x] **MCP: multiple tokens with scope, address/domain rules, advanced settings and a usage table.**
  1.0.41 replaces project-only tokens with **access tokens**: optional project scope, read-only or
  full role, tool allow-list, lifetime (enforced by the server), IPv4/IPv6 source ranges, revoke,
  and per-token `uses`/`lastUsed`; only the SHA-256 hash is stored, comparison is constant time, and
  every request re-checks expiry, address and tool scope. The dashboard table shows scope, role,
  expiry, last use and key hint. One limit remains honest: an SSE stream opened before a token
  expires keeps its session until it reconnects.
- [ ] **MirrorCast: direct audio/video calls to one or many phones, direct messages and a silent
  background mode.** Screen mirroring, screenshots and permission checks shipped in 1.0.39; calls,
  group calls and messaging are a separate WebRTC/signalling project.
- [ ] **Rebuild Cluster from scratch with real data, a dedicated dashboard, technical detail and
  Linux/Windows node support.** The current cluster pages and HA engine are the starting point; the
  rebuild is not done.
- [ ] **Desktop/Macro rebuild: mouse, keyboard, folders, camera and settings access.** Unchanged.
- [ ] **AI rebuild: provider grouping, enabled → installed → not installed ordering and multiple
  tokens with scope and lifetime.** The current AI page is unchanged in this release.
- [ ] **Rebuild Updates/Settings, app shortcuts and the cluster dashboard page.** Not in this slice.
- [ ] **Dock: extensions, display controls, cluster and phone status.** Not in this slice.
- [ ] **Update Alpine and its components.** Needs a chosen stable version and a CI verification pass.
- [ ] **Linux/Windows cluster nodes.** Depends on the cluster rebuild above.

## 1.0.41 — access tokens, app installs, media order and repeater repair (requested 13 December 2026)

The maintainer asked for the remaining large items to be solved properly. This slice ships the parts
that can be verified without new hardware or a signalling service, and leaves the rest visibly open.

- [x] **MCP access tokens with real scope.** Project scope (optional), read-only/full role, tool
  allow-list, server-enforced lifetime, IPv4/IPv6 source ranges, revoke, per-token uses/last-used and
  a key hint. Hashes only, constant-time matching; the endpoint re-checks expiry, address and tool
  scope on every request. Files: `McpCore.kt`, `Config.kt`, `Mcp.kt`, `dashboard.html`.
- [x] **Install an APK from the dashboard.** The browser streams the file; the phone writes it straight
  into a `PackageInstaller` session (never buffering 60 MB in memory), rejects a non-PK stream, caps
  at 300 MB, abandons the session on failure, and opens the one-time “install unknown apps” screen.
  Android still shows its own confirmation — silent installs need Device Owner. Files:
  `PhoneControl.kt`, `Dashboard.kt`, `AndroidManifest.xml`, `dashboard.html`.
- [x] **Ready-made shell commands in Phone Control.** Battery, storage, memory, uptime, top, installed
  apps, Wi-Fi, Doze whitelist and animation switches fill and run the shell box; the output says
  whether root, Shizuku or a plain shell ran it.
- [x] **IPCam gallery order and sharing.** `POST /api/camera/order` stores the user's order (unknown
  names are dropped, deletes clean it up), up/down buttons reorder without leaving the page, and each
  capture can be shared through the Web Share API (file when the browser supports it, copied link
  otherwise). Files: `CameraOrderCore.kt`, `CameraPreferences.kt`, `Dashboard.kt`, `dashboard.html`.
- [x] **Wi-Fi repeater repair and speed history.** Restart rebuilds the group without changing the
  name/passphrase and resets the retry delay; the Devices card draws a download/upload history next
  to the live client table. Files: `WifiRepeater.kt`, `dashboard.html`.
- [x] **Phone-first appearance and screen fit.** The phone breakpoint gets a translucent app bar that
  names the current page (the brand stays in the drawer), a thumb-reachable bottom dock whose active
  icon sits in an accent pill, bottom-sheet dialogs with a grab handle and safe-area padding, a
  full-screen command palette that survives the on-screen keyboard, balanced page titles and calmer
  section labels, press feedback on touch, a scroll-aware app-bar hairline, `interactive-widget` in
  the viewport, and a `theme-color` that follows the active skin. The dock is now really hidden when
  the drawer opens (its old `hidden` attribute lost to `display:flex`) and never covers the login
  screen; breadcrumbs no longer repeat the app-bar title. Files: `dashboard.html`. Not yet checked
  on a physical phone in light, dark and RTL.
- [ ] **MirrorCast calls, group calls and direct messages.** Needs a WebRTC/signalling service and
  real-device acceptance; not attempted here.
- [ ] **Cluster, Desktop, AI, Updates/Settings and Dock rebuilds.** Tracked open below; no partial
  claim is made in this release.
- [ ] **Alpine update and Linux/Windows cluster nodes.** Need a chosen stable version / the cluster
  rebuild first. No advertising of automatic failover or unsupported editions.

## 1.0.42 — install-failure diagnosis, sidebar scroll, sheet radius (requested 13 December 2026)

Follow-up reports against 1.0.41: the APK install still failed without a usable reason, and the
polling/route path could still scroll the window while reading. Both are addressed here; the
install path still needs one real-device confirmation.

- [x] **«النسخة 41 لا تثبت خلل في التثبيت» — the install failure now says why.** `PhoneControl.installApk`
  checks `canRequestPackageInstalls()` *before* creating the session and returns a plain message
  pointing at the “Allow installs” button (Android otherwise fails the session with an opaque
  error); the session is labelled (`setAppLabel`) and on Android 12+ asks the system to skip its
  own prompt when allowed (`USER_ACTION_NOT_REQUIRED`). `InstallResultReceiver` now maps every
  `STATUS_FAILURE_*` to a readable toast, re-opens the confirmation via a high-priority
  notification when Android blocks `startActivity` (`PENDING_USER_ACTION`), and appends the
  “allow install unknown apps” hint when that switch is off.
  `POST /api/phone/apps/install-permission` now also returns `allowed`, so the dashboard can say
  “already allowed” instead of re-opening a screen. Files: `PhoneControl.kt`, `Dashboard.kt`,
  `strings.xml` (en/ar/pt-BR), `dashboard.html`, `dashboard-i18n.js`. Guarded by
  `tests/phone-apk-install.test.cjs`. **Needs one real install on the phone.**
- [x] **Polling/routing no longer yanks the reader to the top (sidebar).** `openNavGroup()` and the
  `aria-current` highlight used `scrollIntoView({block:'nearest'})` on nav elements, which scrolled
  the whole window; both now go through `scrollNavTo()`, which adjusts only `.side .nav`
  `scrollTop`. `route()` still resets scroll only when the tab actually changes, and `refresh()`
  never touches scroll, hash or reload. Files: `dashboard.html`. Guarded by
  `tests/nav-scroll.test.cjs`.
- [x] **Bottom sheets follow the theme radius.** `dialog:not(.slideover):not(#commandPalette)` now
  uses `var(--radius-lg)` instead of a hardcoded `22px`, with `padding-top: 18px` and a `.dlg-head`
  of `8px`, so sheets respect the radius preference. Guarded by `tests/mobile-appearance.test.cjs`.
- [ ] **MirrorCast calls, group calls and direct messages.** Needs a WebRTC/signalling service and
  real-device acceptance; not attempted here.
- [ ] **Cluster, Desktop, AI, Updates/Settings and Dock rebuilds.** Tracked open below; no partial
  claim is made in this release.
- [ ] **Alpine update and Linux/Windows cluster nodes.** Need a chosen stable version / the cluster
  rebuild first. No advertising of automatic failover or unsupported editions.

## 1.0.43 — AdGuard crash-loop self-heal + new reports (requested 13 December 2026)

Live incident found through MCP (`/mcp` on the phone): AdGuard Home crash-looped on a corrupt
`sessions.db` and the supervisor gave up, while `protection_enabled: false` had been left in the
YAML. Fixed live on the phone (quarantine + YAML flag + restart; ads blocked again, watchdog ok),
and the watchdog now repairs the same crash loop by itself.

- [x] **AdGuard Home crash loop self-heal.** When the API stops answering and the tail of
  `adguard.log` shows the `session_storage … gave up after` markers, the watchdog quarantines
  `data/sessions.db*` (`.ps-quarantine`, never deleted) and restarts the daemon. Protection repair
  also falls back to flipping `protection_enabled` in the YAML when `/control/protection/enable`
  returns non-2xx (404 observed on v0.107.77). Files: `AdGuardWatchdogCore.kt`, `AdGuardWatchdog.kt`,
  `AdGuardWatchdogCoreTest.kt`, `tests/adguard-watchdog.test.cjs`. Verified live on the phone via MCP.
- [x] **«الكونترول بانال ما زالت ثقيلة جدًا وتأخذ وقت» — dashboard performance, first pass.**
  `api('settings')` is no longer fetched on every poll on every page: it is cached for 30 s
  (`settingsCached`), always fresh on the Settings tab and invalidated by any write call; and
  `renderOverview` skips the inspector/grid/widget repaint when the payload is byte-identical to the
  last poll (`ovSig`) — widgets already self-throttle via `wFetch`. The 1 MB single-file parse in the
  phone WebView remains; splitting it is a bigger change, not done here. Guarded by
  `tests/dashboard-refresh-parallel.test.cjs`. Needs an on-device timing check.
- [x] **«sidebar خلل في الظهور عندما الصفحة في الأسفل»** — the desktop sidebar is now exactly one
  viewport tall and sticky (`height: 100dvh`), so the nav scrolls inside it (with the edge fade) and
  the footer stays pinned to the viewport bottom; previously it stretched to the full page height,
  so the footer/fade popped in only at the very bottom of the page. The topbar layout still overrides
  the height (56px). Guarded by `tests/nav-scroll.test.cjs`. Needs one on-phone scroll check.
- [ ] **Cluster page with a pro dashboard inside the app, and app-level controls without opening the
  control panel.** `DashboardActivity` opens a single web page; the native app screens (MainActivity)
  have no cluster view. Needs a scope decision: native cluster screen vs in-app dashboard shortcuts.

## 1.0.44 — supervisor self-heal, HTTPS mounts on the tailnet name, mobile sidebar redesign (requested 13 December 2026)

Follow-up to the 13 December live incident: after `restart_server`, orphan daemon processes survived
and held their ports, so freshly started daemons crash-looped ("port in use" / `sessions.db` lock
timeout) until the supervisor gave up and stayed dead. Also requested: the sidebar bug still showed
on the phone, and HTTPS access to `/mcp`, AdGuard (3000) and OpenCode (4096) on the tailnet name.

- [x] **Supervisor never stays dead.** A give-up is now a 5-minute cooldown, after which the daemon
  is tried again (`SupervisorCore.GIVEUP_RETRY_MS`, `inGiveupCooldown`), so a fixed cause recovers
  without a manual restart; a `restart()` during the cooldown still works. And every start first
  SIGKILLs the stale process group of the previous run, so orphan children (proot's traced process
  survives a killed tracer) can no longer hold the port or the database lock. Files:
  `Supervisor.kt`, `SupervisorCore.kt`; guarded by `tests/supervisor-selfheal.test.cjs`.
- [x] **HTTPS mounts on the ts.net name.** Tailscale serves only ports 443/8443/10000 on a tailnet
  name, so `https://<name>:3000` / `:4096` can never exist; instead the dashboard keeps 443,
  `/mcp` is mounted explicitly on 443, AdGuard's UI is served on `https://<name>:8443` and OpenCode
  on `https://<name>:10000` when those modules are installed (`TailscaleServeCore.extraMounts`,
  applied in `Tailscale.applyServe`; `serve reset` still clears everything when serve is off).
  Inside the tailnet the modules stay reachable as plain HTTP on `100.x.y.z:3000` / `:4096`.
  Guarded by `tests/tailscale-serve.test.cjs`.
- [x] **«الخلل ما زال في sidebar في نسخة الهاتف — أصلح المظهر والمكونات جذريًا»** — the mobile sidebar
  is now a floating rounded drawer (`border-radius: var(--radius-lg)`, inset 10px, safe-area aware)
  in which **only** `.nav` scrolls (`flex: 1 1 auto; min-height: 0; overflow-y: auto`); the brand
  header is pinned (`position: sticky; top: 0`) and `.side-foot` stays at the bottom
  (`flex-shrink: 0`, own border-top) — the old rule that let the whole drawer scroll together is
  removed. Links are 44px with rounded active pills, the backdrop blurs, the drawer slides in with a
  scale/fade animation, and in RTL it slides from the right. `dashboard.html`; guarded by
  `tests/sidebar-mobile-css.test.cjs`. Needs one on-phone check.
- [ ] **Red device in AdGuard's clients list** (reported 13 December with the query log). Live check
  via the admin API: 6 named clients (OnePlus 12R, ThinkPad-L16, V2109, home-server-2,
  phone-server-p, phone-server-s-2), all `use_global_settings: true`, none `disallowed`;
  `auto_clients` only 127.0.0.1/::1; `/control/status` answers `protection_enabled: true` but
  `stats.total_queries` is null. Next: find which entry AdGuard's UI renders red (likely a client
  whose name the app published but that never queried) and either stop publishing it or mark it.

## Security fixes — defensive audit of 12 December 2026

Read-only audit of this repo (Gitleaks 8.30.1 over 310 commits, OSV-Scanner 2.7.1, a token-pattern
regex, manual review) plus harmless live checks through the phone's MCP. No real secrets were found;
the findings below are what needs fixing. Each item names its evidence.

- [x] **Loopback must not bypass the dashboard password.** `Dashboard.kt` (`localRequest`, `sessionValid` and `authorized`) used to trust any socket from `127.0.0.1`; verified live that `GET /api/status` on loopback returned 200 with no credentials (also with a `Cf-Connecting-Ip` header), while the Tailscale address returned 401. Any app on the phone could reach the dashboard this way, and a Cloudflare tunnel whose ingress points at `127.0.0.1:8800` would expose it to the internet once enabled (currently off). **1.0.39:** loopback is no longer trusted — the in-app WebView logs in with the normal session cookie that `Dashboard.sessionForPhone` issues before loading the page, and every other visitor still needs the password or bearer. `Mcp`'s internal tool calls bypass the HTTP auth layer entirely (they call `route()` in-process), so no loopback privilege is needed. Acceptance: loopback without a session now returns 401, and the in-app dashboard still opens without a password; verified by the build plus the dashboard auth tests.
- [ ] **Project-scoped MCP tokens must actually be confined to their project.** `Projects.kt:26-31` (`dir()`) never checks the project folder's canonical path (a symlinked project escapes), `Projects.kt:100-122` (`search()`) follows symlinked directories via `walkTopDown`, `Mcp.kt:121-129` (`scopedResources`) reads `README.md` directly without `resolve()`, and `Projects.kt:124-135` (`run_command`) runs a shell whose cwd is the project but whose proot binds cover the whole home folder and storage (`Alpine.kt:45,69,395`), contradicting `docs/guides/mcp.md`. Fix: canonical-prefix check in `dir()`, per-file canonical checks in `search()`, route the scoped README through `projects.read`, and run scoped `run_command` with only the project bound (or refuse it). Add JVM tests for the symlink cases and update the guide.
- [ ] **Update `serde_json` to ≥1.0.157 in the desktop app.** `desktop/Cargo.lock:138-140` pins 1.0.154, flagged by OSV as RUSTSEC-2026-0649/0650 (fixed 1.0.157) and RUSTSEC-2026-0659 (fixed 1.0.156). Run `cargo update -p serde_json` and add a `cargo audit` step to the desktop workflow.
- [ ] **CI hardening.** `build.yml` triggers on `main`, which does not exist (only `my-main`), so pushes to the default branch run no build; pin every action by commit SHA instead of mutable tags; extend Dependabot beyond `github-actions`/`gradle` to `cargo` and `gomod`.
- [ ] **Clean up the stale Go manifests or document the override.** OSV flags `native/go-jose-v3-patched/go.mod|go.sum` and `native/sshd/go.mod`, but `native/go-security-deps.txt` + `build.sh patchdeps` already pin fixed versions at build time; confirm `pkg/sftp v1.13.13` covers GO-2026-7077 and either refresh the vendored manifests or add a documented scanner exclusion.
- [x] **Run secret scanning in CI.** The 12 December manual scan found no real secrets (only test fixtures and false positives). **1.0.39:** `tools/secret-scan.mjs` runs in the Build workflow on every push/PR/dispatch and fails the job on high-signal credential shapes (GitHub tokens, fine-grained PATs, AWS keys, Slack tokens, Phone Server MCP tokens, long PEM private keys) found in the source tree; test fixtures, docs and dashboard assets are excluded by design because they ship publicly with placeholders.

## 1.1 → 1.2 — control, real HA, navigation (requested 8 December 2026)

Plan and current-code gap table: [`PLAN-1.1.md`](PLAN-1.1.md). 1.1 ships the interface and control
work; 1.2 ships the HA engine. Every item below is `[ ]` until it is implemented and tested.

- [x] Write the grounded 1.1/1.2 plan from the current code (`docs/PLAN-1.1.md`): per-area gap table, navigation map, design system, Direct Share 2.0 protocol, phone-action capability matrix, HA terms/leases/quorum/witness/replication/hot migration, AI/MCP, Dock 2.0, unified guides, work breakdown, risks and the decisions still open (8 December 2026).
- [x] Rebuild Direct Share from zero in the dashboard design system: three-step wizard (select → connect → transfer), files **and** folders, QR plus 6-digit invite, nearby device, per-file progress/resume/retry, SHA-256 verification, an explicit one-time-link fallback when P2P fails, and a room/signal API with TTL, size and rate limits (1.1: integrated into dashboard at `#shares`, WebRTC data channel with binary framing, IndexedDB resume, chunk-level SHA-256, fallback download endpoint).
- [~] Complete Phone control into one centre covering Overview, Apps, Permissions, Device and Automation: device settings (Wi-Fi, data, Bluetooth, hotspot, brightness, rotation, volume, DND, timeout, lock), per-app permissions/notifications/cache/disable/uninstall, bulk actions, and an honest capability matrix that hides nothing and explains every disabled action (Shizuku / Device Owner / system deep link). (1.1: PhoneControl.kt with full API surface; Dashboard endpoints wired; Shizuku bridge extended; PhoneAdmin lock/wipe/password integrated; 1.1 also adds the pure `PhoneControlCore.kt` capability matrix, bulk/package guards and device clamping with JVM tests, the dashboard Capabilities/Device/Bulk/Apps panels in three languages and the phone-control mock. On-device Shizuku round-trip and Device Owner checks still to do. 1.0.27 adds plain fallbacks when Shizuku is absent: volume via AudioManager, DND via notification-policy access, brightness/rotation/timeout via "Modify system settings", and the Wi-Fi/data/Bluetooth/hotspot/airplane/location panels, with the matrix marking them available in plain mode. 1.0.29 adds the **root** mechanism: when `su` works the matrix shows `root` for force-stop/disable/settings and the other device actions, and a **Shell** tab (`POST /api/phone/shell`) runs any command as root or through Shizuku, reporting which one it used. **1.0.39 adds the missing special-app-access entries to the Permissions checklist:** Write settings (`WRITE_SETTINGS`), All files access (`MANAGE_EXTERNAL_STORAGE`), Full-screen notifications, Do Not Disturb access, on top of overlay/exact-alarm/battery — each with its granted state and a one-tap button that opens the exact system screen (`PhoneControl.hasWriteSettings/requestWriteSettings/hasAllFilesAccess/requestAllFilesAccess/hasFullScreenIntent/requestFullScreenIntent/hasDndAccess/requestDndAccess`), and the manifest declares the corresponding permissions.
- [~] Real HA membership and failure detection: a signed `POST /cluster/heartbeat` exchanges lease terms between members, member liveness comes from the heartbeat/status probe timestamps, the fail-after window is configurable from 15 to 300 seconds on the cluster page, and the cluster protocol moved to 2 so a mixed-version cluster cannot promote on stale data (1.1: terms, liveness and fencing are wired end to end; the suspect/draining/maintenance display and round-trip time are still to do).
- [~] Real HA ownership: per-app term and lease, fencing so a stale owner cannot act, quorum of healthy members, and an explicit witness mode — 3 nodes automatic, 2 nodes manual or witness, never a silent claim of automatic failover (1.1: `HaLeaseCore` and 17 JVM tests cover quorum, term movement, witness grants and fencing; `Ha` now persists the term and owner per app, exchanges terms over `/cluster/heartbeat` before every decision, and only hands an app back to a returning primary once that phone reports the current term — the actual data copy before a handover is still to come).
- [~] HA replication engine: content-addressed chunk store and per-app manifest, resumable full snapshot then delta sync on a configurable interval, quiesce/resume/verify hooks in `apps.json`, retention and pinning, battery-aware scheduling, encryption at rest and mutual TLS in transit. 1.1 (merged): `HaReplicationCore.kt` gives a SHA-256 content-addressed chunk store with atomic writes and tamper rejection, AES-256-GCM at rest, v3 + legacy manifest parsing, delta diff/plan/apply with path-traversal guards and hash verification, resumable snapshots (torn-tail truncation), retention/pinning and a battery-aware interval policy; `HaEndpointCore.kt` adds the `ha-<app>.<cluster>.home.arpa` 30 s TTL lease with term no-regress rules; the cluster exposes mTLS `GET /cluster/ha/manifest|chunk` and `/api/ha/replication|replicate|pin|endpoint|reconnect`, and a follower pulls and applies on demand. 25 + 8 JVM tests. Still to do: the automatic follower pull loop and owner push, the mDNS/AdGuard DNS update on lease change, the dashboard reconnect button, one owned app per interval instead of a single global `lastSync`, and the `apps.json` quiesce/resume/verify hook entries.
- [~] Hot migration per app: the existing **Move** action already stops the source, streams its archive, restores it on the target and starts it there; moving an HA app now also hands the lease over (this phone becomes the primary, the term moves forward and every member is told), so the source cannot reclaim the app on its next watch (1.1). Still to do: live pre-sync and final delta, per-app quiesce/verify hooks, explicit policies (stateless, config+data, database snapshot, media path, manual), the rollback window and measured RTO/RPO.
- [~] Stable HA endpoint and reconnect: advertise the current owner (AdGuard/mDNS plus the tailnet name), update DNS/reverse proxy with the lease, short TTL, redirect hint and a dashboard reconnect action, so clients return to the primary once it is back and the data is refreshed. 1.1 (merged): `HaEndpointCore.kt`/`HaEndpoint.kt` give the stable `ha-<app>.<cluster>.home.arpa` lease with a 30 s TTL and term no-regress rules, `/api/ha/endpoint` and a reconnect action. Still to do: publish the lease through AdGuard/mDNS automatically and add the dashboard reconnect button.
- [~] HA UI and guides: the cluster page now shows the failover mode, the majority it needs, the per-app term and a visible warning while a majority is missing, and lets the user switch between automatic (three or more phones) and manual (two phones) and set the fail-after window; member health detail, RPO/RTO, snapshot size, Sync now / Migrate / Fail over / Test failover / Rollback / Maintenance and the guided stepper are still to do.
- [x] Sort services and modules by status so what runs is at the top (requested 11 December 2026: «اريد اضافة ترتيب حسب الحالة حتى يظهر services أو المودل المشغل في الاعلى») (1.0.36): one order in `StateOrderCore.kt` (running, starting, backoff/error, stopped, not installed) used by `GET /api/services`, `GET /api/modules` and the Overview services list; the Modules page groups **Running → Needs attention → Updates → Stopped** and offers **Sort: Status (running first) / Name / Category**. JVM test `StateOrderCoreTest` and dashboard test `tests/module-sort.test.cjs`. The native Apps list still groups by category — sorting it the same way is the next step.
- [x] Radical navigation rebuild: seven destinations (Home, Apps, Data, Network, Devices, AI, System) with nested tabs instead of 24 flat pages, one primary action per page, breadcrumbs, pinned and recent pages, a `Ctrl/⌘+K` command palette, a mobile bottom bar plus drawer, and redirects for every old hash (1.1: all 7 groups in sidebar, Terminal/SSH as tabs, command palette, breadcrumbs, recent pages in sidebar, mobile bottom bar, legacy hash redirects).
- [ ] Design system and identity: 4/8 px spacing, three radii, two elevations, one type scale and icon family, mandatory interaction states, Comfortable/Compact density, reduced motion and high contrast; six professional themes (Light, Dark, OLED, Midnight, Forest, Paper) plus high-contrast, `homedroid-*` ids kept as aliases, and the official Phone Server name with Mecheri Abdellatif credited as maintainer everywhere.
- [~] Notification Intelligence, built on the ntfy and Telegram settings routines already use instead of a second notification server: a severity-aware event catalogue (server online, job finished or failed, updates waiting, low battery, low storage, a stopped module), quiet hours that never silence critical alerts, per-event cooldowns, a test button, and a history with the result per channel. Shipped in 1.0.17 with the dashboard card, `/api/notify` endpoints, JVM rules tests and a step-by-step ntfy/Telegram guide in three languages; 1.0.21 adds the `disk.low` and `module.down` events, per-event channel routing, and a **webhook** (`notify/settings` `webhook`, validated as http(s) and POSTed as a JSON event) and a **daily digest** (`notify/settings` `digest` as HH:mm: one summary a day of the last day's events, `NotifyCore.digestDue` tested). Still to do: the dashboard fields for routing, webhook and digest.
- [~] AI and MCP control: provider presets and model discovery shipped in 1.0.17 — OpenAI, Gemini, OpenRouter, Groq, DeepSeek, Mistral, xAI, Together, Fireworks, Ollama, LM Studio and a custom OpenAI-compatible endpoint, each with a key link and `/models` discovery; multiple providers can be connected at once, the chat picker filters out models the user hides per provider, and sessions can be created, renamed, deleted and migrated from the old single chat (1.0.17). 1.0.18 adds the OmniRoute preset, an ordered routing chain per task (`default`, `chat`, `brief`, `coding`: requested model first, then the chain, then the single fallback), a usage/cost/latency view with optional per-provider prices in USD per million tokens (cost only appears for providers whose price the user set), and a model manager that lists downloads with Use and Delete. 1.0.18 also adds an MCP tool permission matrix, a tool test console that runs read-only tools, a per-client request limit and copy-ready configs for five clients; project tokens still narrow a client to one project's developer tools. Still to do: per-token tool scopes and a destructive-action confirmation policy.
- [~] Dock 2.0: Clock/Dashboard/Media/Photo modes, a tile library (weather, CPU/RAM/storage, updates, HA owner, cameras, now playing, quick actions, clock/battery/network, photo frame), 1×1/2×2/3×3 layouts with drag reorder and live preview, burn-in shift, dim schedule, face/proximity wake, RTL, and no network calls from the dock. 1.0.21 adds the pure `Dock20Core.kt` (modes, tile catalogue, layout/order normalisation, drag/drop maths, preview placement, burn-in serpentine, dim windows, wake source, RTL mirroring, the network-free invariant, JSON load/save) with 17 JVM tests and the `Dock2.kt` adapter. **1.0.33 adds what Dock 2.0 was missing in the live screen**: two new tiles — **AI model** (whether `ai-llama` answers, and which model) and **Updates** (modules + Phone Server from the last completed check, never a network call from the dock) — plus localised tile names and content in EN/AR/PT (the sheet's tile rows and the two new tiles) and a regression test for the tile behaviour. Still to do: the Clock/Dashboard/Media/Photo board with 1×1/2×2/3×3 drag reorder and live preview, and localising the rest of the sheet's prose.
- [ ] Unified guides and onboarding: one `GuideCore` JSON schema with why/requires/steps/action/check/troubleshoot, automatic step checks, saved progress, the same component in the dashboard and Android, a first-run wizard from zero to a configured server, and one guide source for the site.
- [~] Performance gates for the shell: ≤300 ms first paint on LAN, ≤100 ms view switch, ≤50 ms main-thread task, polling only while the tab is visible, virtualized long lists, lazy sections, and a 2 % APK growth budget. The dashboard page already gzips on the phone (251 KB on the wire for an 894 KB page, verified on the device); 1.0.21 extends gzip to every other text response (`HttpCompressionTest`). The first open is dominated by parsing the ~715 KB inline script in the WebView. Still to do: split that script or lazy-load sections, measure and enforce the gates, and virtualize the long lists.

- [x] New Phone Server icon from `docs/logo/phone-server-mark.svg` (a phone that serves a home: signal arcs, roof and two server units, green on dark): the adaptive launcher vector `ic_launcher_fg.xml`, a monochrome `ic_launcher_mono.xml` for Android 13 themed icons, the `launcher_bg` colour, the dashboard `/favicon.svg`, and `site/img/icon-192.png`, `icon-512.png`, `apple-touch-icon.png` and `favicon-32.png` (1.0.16; it replaces the earlier MA monogram so the app and the site share one mark).
- [~] Retake every GitHub/site capture from the current build: the dashboard pages were recaptured at 1440×900, the social card was regenerated with the Phone Server 1.0.16 copy and the new mark, and the site icons/social preview were replaced (1.0.16). Still to do: the Android phone screens and the Desktop app windows, which need a real device/desktop capture session (requested 8 December 2026).
- [x] IPCam media management: the gallery shows photo thumbnails with preview/download per capture and a **Delete** button on every item with a typed confirmation (`camera/delete` endpoint on the phone, the mock confirms removal, and `tests/camera-delete.test.cjs` covers it in en, ar and pt-BR). 1.0.21 adds selection checkboxes, a **Select all** / **Delete selected** toolbar with one confirmation, the used and free bytes from `GET /api/camera` (`storage.freeBytes`), and the empty-state copy (requested 8 December 2026).
- [~] High availability only for the apps the user picks, never for everything: the cluster page already toggles HA per app; 1.1 adds a per-app replication policy (stateless, config+data, database, media path, manual) and per-app failover settings so nothing becomes highly available by default.
- [~] A professional HA cluster dashboard: member cards with heartbeat age, round-trip time, version and health, the quorum and witness state, per-app owner/term/sync/RPO, a live timeline of leases and failovers, one-click Sync/Migrate/Fail over/Rollback, and the cluster network tools (ping, traceroute, speed test, reachability) on the same page (requested 8 December 2026). 1.0.21 ships all of this on the cluster page: enhanced member cards, the quorum/witness/leader panel, per-app sync state and RPO, a live lease/failover timeline, a Rollback action, the network tools, the read-only `/api/ha` fields behind them (`Ha.kt`) and 9 new tests. Still to do: persisted static-witness config (it is shown as dynamic/none) and the real replication engine behind the numbers.
- [~] Phone Server Desktop is part of every release, not an afterthought: the dashboard and the site offer the desktop installer for the user's platform as an **offline download** for each published version, with SHA-256 checksums and the desktop version shown beside the phone version — Windows x86_64, Linux x86_64 and Linux aarch64 only; macOS is not built or offered for now (requested 8 December 2026; platform scope confirmed 10 December 2026). The README and the site already give a per-version desktop archive table with the shared `SHA256SUMS` and a `--version` check; still to do: the in-dashboard offline download button that picks the visitor's platform.
- [~] Keep serving with the screen off on vivo and other OEM skins (1.1): the watchdog now also arms a `setAndAllowWhileIdle` alarm that fires in Doze, `BootReceiver` answers the new `KEEPALIVE` broadcast and the service re-arms it on every start; Phone control has a **Keep the server running** card with Android's battery-exemption request and only the OEM screens the phone really resolves (vivo, MIUI, ColorOS, OnePlus, EMUI, Samsung), each delivered as a notification tap, in three languages. Still to verify on the vivo phone.
- [~] OmniRoute and OpenRouter provider presets with `/v1/models` discovery and a health check, so the user only pastes a base URL and key (1.1; the OpenRouter preset and `/models` discovery for all twelve presets shipped in 1.0.17, the OmniRoute preset shipped in 1.0.18, and 1.0.21 adds `POST /api/ai/providers/<id>/health` — it probes `/models`, returns `ok`, latency in ms, the model count and the error, and is covered by the mock and an endpoint test; the dashboard button for it is still to add).

- [~] A complete, easy naming scheme for every service and component (1.1): `ServiceNamesCore` gives each installed module, each deployment and each camera, plus the phone's own tools, a stable `<name>.home.arpa` plus a URL, and the Domains page lists them with Copy and Open and a **Publish to AdGuard** button that writes one rewrite per address (Tailscale first) without overwriting names the user set by hand. 1.0.21 publishes on a user-set interval from the Domains page (hourly by default, 0 turns the periodic pass off), republishes immediately when AdGuard Home is (re)started — so a delete and reinstall gets every name back without waiting — and names every camera. `GET /api/domains/services?check=1` flags a name whose port is not listening. Still to do: publish the check on the site's name list automatically.
- [~] AdGuard Home DHCP guidance and control: show the DHCP settings (range, gateway, DNS handed to clients), let the user enable it from the dashboard, and say plainly when the phone cannot bind the privileged port 67 without root, with the working alternative of keeping the router as DHCP and AdGuard as DNS (requested 8 December 2026; the DHCP server must actually answer before it is called working). 1.0.21 adds the honest guidance to the AdGuard setup guide: DHCP must answer on UDP port 67, which Android forbids below 1024 without root, so the switch is left off on purpose; the guide gives the working router-DHCP + AdGuard-DNS alternative. Still to do (only on a rooted phone): a real DHCP server, which is what "working" would require.

## Platform evolution — integrated home-infrastructure roadmap (requested 12 December 2026)

**Vision:** evolve Phone Server from an app that runs Linux services on a phone into a complete,
local-first home-infrastructure platform. It should run services, understand their real health,
diagnose resource and dependency failures, protect and restore data, manage several phones, and
give development agents safe, auditable tools. This section expands the existing roadmap; it does
not replace or silently close any earlier item.

**Delivery order:** stability and security → performance and diagnostics → usability → advanced
features. P0 is the trust gate before substantial expansion. P1 builds the operating platform, P2
adds advanced capabilities, and P3 covers long-term product maturity. Every work item must preserve
local-first operation, honest Android/proot limits, backward-compatible migrations, and EN/AR/PT-BR
coverage. External publication, cloud AI and destructive automation remain explicit user choices.

The main differentiator is one **Diagnostics + MCP + Supervisor** loop: detect a failed service,
identify the likely cause, provide redacted evidence to an agent, and propose a reviewable repair.
Analysis stays read-only; repair requires the appropriate permission and, for sensitive actions,
user approval.

### P0 — System truth and trust

- [ ] **PostgreSQL on Android kernels without System V IPC (High; estimate 3–5 engineering days plus the device matrix):** OnePlus CPH2585 / Android 14 / Phone Server 1.0.36 fails in `initdb` with `shmget … Function not implemented` (`ENOSYS`), because Android kernels are commonly built without `CONFIG_SYSVIPC`. This is not a RAM, storage, root or permission failure. Plan only for now: use a scoped System V shared-memory shim such as Termux `libandroid-shmem`, never claim that root is required, and keep MariaDB as the working alternative until acceptance passes. References: https://github.com/termux/libandroid-shmem and the PostgreSQL kernel-resource documentation.
  - [ ] **Capture and classify the failure (0.5 day):** preserve the exact OnePlus log, record Android/kernel/Alpine/PostgreSQL/ABI versions, detect `ENOSYS` distinctly, show a translated unsupported-on-this-kernel message, recommend MariaDB and prevent silent repeated install retries.
  - [ ] **Build a reproducible shim package (1–2 days):** compile `libandroid-shmem` for `arm64-v8a`, document the source revision/build flags, verify the artifact checksum and licence, and package it without changing global process environment.
  - [ ] **Scope the PostgreSQL workaround (1 day):** load the shim through `LD_PRELOAD` only for `initdb` and `postgres`, pass `shared_memory_type=mmap` and `dynamic_shared_memory_type=mmap` as supplementary settings, and create the Unix-socket and `pg_dynshmem` directories before first start. Do not ship this subtask until the shim is built and reviewed.
  - [ ] **Run the acceptance matrix (1–1.5 days):** on non-rooted Android 12–15 prove successful `initdb`, a running `postgres`, a real connection on port 5432, restart/reinstall behaviour and a useful failure log; keep the safe unsupported message on kernels where the shim does not work.
- [ ] **Official architecture map and layer boundaries:** create `docs/architecture/` with C4 component diagrams, data-flow diagrams, trust boundaries and dependency maps covering Android, Alpine/proot, `Supervisor`, the HTTP API, MCP and the Rust desktop companion. Separate Core Logic, Platform Integration, Service Runtime, API, UI and Automation; extract shared code from oversized files incrementally rather than attempting a whole-project rewrite.
- [ ] **One state and API contract:** unify service/job state across Android, the dashboard and MCP; define versioned JSON schemas, compatibility checks and stable error codes shared by Kotlin, JavaScript and Rust. Add API contract tests that reject accidental response changes and a dashboard/API compatibility suite.
- [ ] **Safe upgrades and long-running jobs:** add settings/data migrations, idempotency keys for install/restore/deploy operations, and persistent, queryable jobs that can resume where the platform allows. A server restart must not silently lose the operation state or repeat a destructive step.
- [~] **Real service health and dependency orchestration:** extend `Supervisor.kt` beyond process liveness with HTTP/TCP/command health checks and the states `starting`, `ready`, `degraded`, `failed` and `stopped by user`. Add a service dependency graph, dependency-aware startup/shutdown, per-service restart policies, restart budgets, and exponential backoff with jitter; never report a running process as a healthy service without a readiness result.
- [~] **Service evidence and recovery:** add bounded log rotation/retention, last crash reason/time/attempt count, crash-loop detection, a recovery plan with likely cause and safe next action, and an independent server watchdog. Keep user-requested stops distinct from failures and expose the same evidence through the dashboard and MCP.
- [~] **Fine-grained MCP and client authorization:** evolve the global write gate and project tokens into per-tool scopes and the roles Read Only, Diagnostics, Service Operator, Project Developer and Administrator. Add per-token expiry/rate limits/immediate revocation, tool discovery filtered by permission, sensitive-action approval, and path/command restrictions for `run_command`, `git` and patching. Extend the audit trail with actor, client, trace ID, target, result and failure reason.
- [ ] **Connection and web security hardening:** provide a manageable local HTTPS mode, require explicit approval for Tailscale/reverse-proxy exposure, and audit every management endpoint for DNS rebinding, CSRF, CORS, WebSocket, CSP and WebView risks. Add secret redaction to logs, API errors, diagnostics and support bundles, plus session/token leakage regression tests.
- [~] **Backup confidentiality and restore trust:** review `Backup.kt` because archives can contain authentication settings, TLS certificates, SSH keys and Tailscale identity. Add authenticated encryption with an independent key or passphrase, never store the decryption key beside the archive, verify integrity before restore, and test restoration of every secret class. Add pre-restore rollback and post-restore verification before reporting success.
- [x] **Truthful cluster telemetry:** the synthetic connected-member `rttMs = 50` fallback is gone — `Ha.kt` reports `rttMs: 0` for self and `null` (unknown) for peers, the dashboard renders null as «unknown» instead of a number, and `tests/ha-dashboard.test.cjs` fails if any member ever reports a fabricated 50 ms or a fake 0 ms. Remaining audit of other monitoring fields for placeholders: [ ] grep the status/health payloads for hardcoded latency/RPO/RTO values and guard each with a test — ~0.5 day.
- [~] **Release and documentation truth:** establish one version source for Android, desktop, README, site/SEO, release docs, `HANDOFF.md` and `status.json`; generate version references where practical and decide explicitly whether the desktop companion has an independent version. Protect `my-main` from force-push/deletion and require relevant checks before merge without breaking the existing tag-release path.
- [~] **P0 verification gate:** add integration/E2E coverage for authentication, sensitive API operations, backup/restore and service health; run the open Adreno 740 GPU failure and other platform-sensitive checks on real hardware. A successful build is not proof of GPU, failover, installation or recovery correctness.

### P1 — Integrated operating platform

#### Diagnostics and observability

- [ ] **Phone Server Diagnostics Center:** monitor phone CPU, RAM, storage, network, thermal and battery state; attribute CPU/RAM use to individual services where the OS permits; retain resource history and measure startup time, latency, crash loops, storage growth and log growth. Detect developing bottlenecks, dependency failures and unusual outbound/listening connections before a complete outage without adding external tracking.
- [ ] **Diagnostic snapshots and reviewable recommendations:** collect service state, relevant logs, dependency failures and system information into one report; generate a redacted Support Bundle and explain likely causes plus safe remediation steps. Keep diagnostics separate from repair and require confirmation before applying a suggested fix.
- [ ] **Diagnostics through MCP:** add structured, permission-checked `get_diagnostics`, `get_service_logs`, `get_bottlenecks`, `get_dependency_graph`, `analyze_crash`, `get_resource_history` and `recommend_recovery` tools. Return typed evidence and timestamps rather than free-form text alone; destructive recovery remains a separate, authorised operation.

#### Modules and application lifecycle

- [~] **Honest module catalogue and compatibility:** classify entries in `apps.json` as stable/experimental, heavy/lightweight, database/network/media; record Android/Alpine/ABI compatibility, RAM/CPU/storage needs, download/final size, ports, dependencies, proot/root/kernel limits and real-device validation. Do not label a module fully supported before an on-phone test; distinguish tun-based VPN requirements from an ordinary userspace proxy.
- [ ] **Validated, recoverable module lifecycle:** check free space and compatibility before download, resolve dependencies, run pre-install validation and post-install health checks, make install/update atomic where possible, retain the previous version on failure, support per-module rollback/version history, and export/import configuration without requiring a full data migration. Keep lifecycle rules declarative in `apps.json` rather than adding app-specific exceptions.
- [ ] **Availability groups that explain why a module cannot run (Medium; estimate 2–4 engineering days):** replace the ambiguous unavailable/disabled presentation with Ready to install, Needs root/Shizuku/Device Admin, Needs a system permission, and Unsupported on this device. Permission actions must open the relevant system flow; kernel constraints must never recommend root as a fix.
  - [ ] **Availability decision core (0.5–1 day):** combine real root/Shizuku/Device Admin/system-permission state with declarative module requirements and kernel/Android/ABI compatibility; return a stable reason code and remediation action instead of inferring support from a disabled switch.
  - [ ] **Grouped dashboard and native UI (1 day):** render the four availability groups with a Request permission/Open settings action where applicable, and an Unsupported explanation with alternatives and fix status where no permission can help.
  - [ ] **PostgreSQL guidance (0.5 day):** classify `CONFIG_SYSVIPC`/`ENOSYS` as a kernel limitation, link MariaDB as the alternative, and point to the P0 shim work rather than offering root.
  - [ ] **Localisation and regression coverage (0.5–1 day):** translate all reason/action copy in English and Arabic (and PT-BR with the rest of the catalogue), and test automatic permission detection, group assignment and the rule that kernel failures never produce a root recommendation.

#### Network operations

- [~] **Network topology and diagnostics:** map the phone, router, discovered LAN devices and services; persist user-assigned device names; monitor reachability; and provide ping, traceroute, DNS lookup, port checks, throughput, latency and packet-loss measurements with clear local-only boundaries.
- [~] **One network centre and explicit exposure:** unify DDNS, DNS, domains, Tailscale, internal/external addresses and Cloudflare Tunnel status. Explain local vs tailnet vs tunnel access, publish external access per service only after user approval, and produce a Network Exposure Report listing listening addresses, open ports and exposed services.
- [~] **Network Policy Matrix:** show each service's bind address, port, access scope, authentication and encryption; extend the firewall simulator so proposed rules and exposure changes can be reviewed before application. Add tests for unsafe publication, rule conflicts and unrooted Android enforcement limits.

#### Data protection and databases

- [~] **Incremental, selectable recovery:** support per-app/category incremental backups, deduplication, configurable compression, per-file hashes and retention based on available space. Add Restore Preview, selective app/settings-only restore, database-compatible dumps, a rollback snapshot, safe phone-to-phone transfer and restore-sandbox verification where resources permit. Schedule Backup Recovery Verification: creating an archive is never sufficient evidence that it can be restored.
- [~] **Reliable database workflows:** finish Smart Database Presets with connection testing before save and optional database/user/grant provisioning. Keep PostgreSQL/MariaDB support tied to real proot device tests and SQLite for apps that do not need a server; add dump scheduling/verification, engine health checks, pool metrics where supported, size/growth reporting and engine-specific check/repair tools. Removing an app must never delete its database without explicit confirmation.

#### Performance, power and availability

- [~] **Resource budgets and pressure response:** define per-module CPU/RAM/storage budgets, detect memory/storage pressure, add Low Memory and Low Storage modes, limit concurrent installs/updates, and apply temperature-aware throttling. Measure idle/load battery use and test on a low-spec target phone as well as flagship hardware.
- [~] **Measured dashboard performance:** complete `docs/DASHBOARD-REBUILD.md`: split/defer JavaScript and render pages on first visit, virtualize long lists, cache stable data, coalesce polling and prefer event-driven updates. Enforce measured First Paint, view-switch, main-thread-blocking and APK-size gates on named target devices rather than presenting theoretical budgets as guarantees.
- [~] **Power and continuity centre:** improve OEM restriction detection, battery-health guidance, thermal-state reporting, Doze explanations and Balanced/Saver/Ultimate behaviour; avoid unnecessary wake locks, handle notification-permission loss, verify reboot recovery and run long-duration availability tests. Add a Server Availability Report with measured daily availability percentages that distinguishes phone downtime, app downtime and individual service outages with their reasons.

#### Product experience and documentation

- [~] **Guided daily workflow:** add first-run setup and Quick Start, a Unified Activity Center for running/finished/failed jobs, global search, favourites/pinned services, consistent per-service setup pages, and actionable errors containing cause and next step. Keep everyday operations separate from advanced administration and explain every unavailable capability on the current phone.
- [~] **Accessible, consistent interface:** finish the design system and navigation plan, command palette, full accessibility/RTL pass, unified alerts and localisation in English, Arabic and PT-BR. Do not expose controls that cannot work without showing the missing permission, dependency or platform limitation; provide one Capability Matrix for Android features and available permission mechanisms.
- [~] **Unified documentation portal:** synchronize release docs; complete Arabic service/dashboard guides; publish architecture diagrams, error-based troubleshooting, version migration guides, proot/Android limits, per-client MCP setup, an API reference and a Module Developer Guide. Generate documentation version/state from the release source instead of maintaining conflicting hand-written values.

#### Quality and supply chain

- [~] **Full-path regression coverage:** add API integration and sensitive-workflow E2E tests; module install/update/uninstall tests by category; real backup/restore and multi-node failover tests; security regressions; JSON/archive/input fuzzing; dashboard/API contract, visual, localisation and performance gates; and hardware compatibility reports for a named real-device matrix.
- [ ] **Release provenance and dependency safety:** generate an SBOM, check third-party licences, run secret/dependency-vulnerability scanning, sign release artifacts, and publish checksums and provenance. Make branch protection require the appropriate test matrix while preserving the documented release workflow.

### P2 — Advanced capabilities

#### MCP, OpenCode and AI operations

- [~] **Agent Operations Platform:** organise MCP tools by domain; provide permission-aware discovery, a permission matrix, pre-connection tool tests, validated JSON Schemas, trace IDs, explicit execution timeouts, cancellation, structured results, diagnostic resources/prompt templates, OpenCode/client profiles, API versioning and compatibility checks.
- [~] **Purpose-built OpenCode integration:** show agent connection state, authorised project and scopes; offer read/diagnostics sessions and temporary write grants; display executed operations; support immediate session/token revocation; isolate workspaces; and expose redacted diagnostic reports. Add an end-to-end test that proves scope enforcement across files, commands, git and service actions.
- [~] **Resource-aware local and routed AI:** verify model downloads with SHA-256, classify models by memory need, record per-device/backend benchmarks, select models by task, support local fallback, enforce RAM/CPU/thermal limits, and keep a safe CPU fallback. Add privacy policies that block project data from cloud providers without opt-in and configurable external-provider cost limits; fix and physically validate the Adreno/Vulkan/OpenCL path before claiming GPU support.

#### High availability and clustering

- [~] **Verified automatic HA:** complete `docs/CLUSTER-REBUILD.md` with a unified heartbeat, measured RTT, per-app sync cursors, automatic follower pull/owner push, integrity verification before promotion, per-app replication policies, node maintenance mode, manual/test failover and a rollback window. Couple ownership changes to DNS/reverse-proxy updates and display measured RPO/RTO only.
- [ ] **Cluster recovery and consistency:** add a Cluster Recovery Wizard, configuration-drift detection, verified member recovery and clear split-brain/majority-loss guidance. Never advertise reliable automatic failover until data arrival/integrity and the replacement node's ability to run the service have been demonstrated by multi-node tests.

#### Desktop companion and Dock

- [~] **Desktop operations companion:** retain the lightweight Rust app for Windows x86_64, Linux x86_64 and Linux aarch64; add multiple paired phones, a complete connection view, camera stream/latency diagnostics, reconnect improvements, per-device settings and camera profiles, preset import/export, unified MacroPad management and connection history. Do not add macOS to the matrix until a real build/test environment exists.
- [~] **Dock 2.0 completion:** finish Clock/Dashboard/Media/Photo boards, drag-and-drop tiles, live preview, 1×1/2×2/3×3 sizes, OLED burn-in protection, sleep schedule, service quick actions, cluster/thermal tiles and full localisation. Preserve the no-periodic-network-request invariant and test long-running OLED behaviour.

#### Extensibility and automation

- [~] **MirrorCast: screen mirroring with optional audio capture to the dashboard and clients (Medium; estimate 3–5 engineering days):** stream the phone screen (and optionally its microphone or the phone's own playback) over the local network/Tailscale to a browser page or native viewer with low latency and configurable quality. **1.0.39 ships the working core** (`MirrorService` MediaProjection + `ImageReader` JPEG frames, `AudioRecord` PCM, `MirrorCore` tiers/path/token rules + JVM tests, `/api/mirror*` endpoints, the dashboard MirrorCast page with canvas + Web Audio, MCP `mirrorcast_status|start|stop|settings`, per-session token, one-tap stop, visible/quiet notification, consent prompt on the phone, screenshot card with size/format/quality); **still to do: WebRTC/UDP and HLS/DASH transports, the native desktop receiver, and on-device acceptance.**
  - [x] **Protocol and transport selection (1 day):** **1.0.39** uses one HTTP request per JPEG frame (like the IPCam live view) plus raw 16-bit PCM audio over HTTP — dependency-free, works in every browser, and is honest about latency instead of claiming WebRTC numbers. Quality tiers 480p/720p/1080p, 15/24/30 fps, JPEG quality and audio off/mic/internal at 16k/48k are all user-selectable and clamped by `MirrorCore.Options.sanitized`. WebRTC data channels / HLS-DASH remain planned for 1.0.40+.
  - [x] **Shortest-path routing (0.5 day):** **1.0.39** detects and exposes the route per request — `phone` (loopback), `tailscale` (100.64/10, fd7a:115c:a1e0::/48), `lan` (RFC1918/CGNAT/link-local) or `wan` — via `MirrorCore.pathFor`, shown in the MirrorCast card, and the page measures real RTT (ping endpoint), frame rate and KB/s instead of inventing them (`MirrorCoreTest` guards the classification).
  - [x] **Permissions and privacy (0.5 day):** **1.0.39** requires Android's MediaProjection consent on the phone for every session (`MirrorConsentActivity`), the microphone grant for audio, and a per-session random token that the `/api/mirror/frame|audio|ping` endpoints require and that stop revokes immediately (`MirrorCore.tokenMatches`, constant-time). A foreground-service notification with a Stop action is always present; «quiet» only hides its text and cannot remove Android's notification/privacy indicator (documented in the UI and code).
  - [~] **Receiver implementation (1–2 days):** **1.0.39** ships the dashboard receiver: the page asks for the next frame after painting the previous one, draws it to a canvas, and plays PCM through Web Audio with measured fps/KB/s/RTT and a mute toggle. The optional native desktop companion page is still to do.
  - [~] **Acceptance (0.5 day):** still needs a real non-rooted Android 12+ phone over LAN and Tailscale (glass-to-glass latency, audio, clean teardown). 1.0.39 is verified by unit tests + CI build only; no latency number is claimed without a device.

- [~] **Remote microphone access with quality/bandwidth/path control (Medium; estimate 2–3 engineering days):** expose the phone microphone as a real-time audio source to authorised clients (web, desktop, MCP agents) with the same transport and quality controls as MirrorCast but audio-only, for intercom, baby-monitor or voice-agent scenarios. **1.0.39:** the microphone (and the phone's own playback) can be streamed together with the screen through MirrorCast (`audio=mic|internal`, 16k/48k PCM) and is served to authorised dashboard clients with the per-session token; **still to do: a standalone audio-only session without screen capture, Opus bitrate selection, VAD and the dedicated MCP tool.**
  - [ ] **Audio-only WebRTC track with Opus bitrate selection (1 day):** add an MCP tool `mirrorcast_audio_start` that returns an SDP/ICE offer or a WebSocket endpoint; let the caller request bitrate (16k–128k), sample rate (16k/48k), and the preferred path (LAN/Tailscale/tunnel) with automatic shortest-path negotiation.
  - [ ] **Session management and privacy (0.5 day):** per-session token, microphone grant enforcement, on-device indicator, explicit stop, and optional VAD/voice-activation to reduce upstream data when silent.
  - [ ] **Dashboard card and MCP surface (0.5 day):** a card that shows active sessions, chosen quality/path, real-time bitrate and latency, and a stop button; MCP tools list/start/stop sessions with the same parameters.
  - [ ] **Acceptance (0.5 day):** on a non-rooted device over LAN and Tailscale, verify the chosen Opus bitrate, path selection, latency below 50 ms at 32k, and clean stop from both dashboard and MCP.

- [ ] **Stealth/background mode: run the server completely hidden with zero visible footprint (Medium; estimate 2–3 engineering days):** a single button that stops the foreground service, removes the persistent notification, hides the app icon from launcher/recent apps, and keeps the server running in a background Service with a `startForeground` call that uses a 1-pixel transparent notification channel (or a `JobScheduler`/`WorkManager` periodic restart) so the process survives Doze and OEM killers without any user-visible trace. The dashboard must still be reachable via its URL and MCP; reopening the app from the hidden state restores the UI and shows a "Server was running hidden" banner.
  - [ ] **Foreground-to-background transition (1 day):** implement a `StealthModeManager` that stops the current foreground service, starts a minimal `Service` with `START_STICKY`, and uses a `NotificationChannel` with `IMPORTANCE_MIN` and no visuals; handle the Android 14+ foreground service type restrictions (`dataSync` or `mediaProcessing` as appropriate) and OEM-specific battery exemptions.
  - [ ] **Launcher icon toggle (0.5 day):** add a `PackageManager.setComponentEnabledSetting` call to hide/show the main Activity alias; keep a secret dialer code or long-press gesture to restore the UI when the icon is hidden.
  - [ ] **One-button dashboard control (0.5 day):** a "Go stealth" / "Show UI" toggle in System settings that performs the transition, persists the choice, and survives reboots.
  - [ ] **Acceptance (0.5 day):** on Android 12–15, verify the server stays alive for 24 h with screen off, no notification visible, launcher icon hidden, dashboard reachable, and restore works via the secret gesture.

- [ ] **Notification appearance overhaul (Medium; estimate 2–3 engineering days):** replace the current plain notification layout with a Material 3–style card that supports grouped channels, inline actions, image previews (camera captures, QR), progress bars with throughput, and per-channel colour/avatar. Add a compact summary mode for the lock screen and a rich expanded mode with quick-reply for ntfy/Telegram actions.
  - [ ] **Notification template library (1 day):** define XML templates for each channel type (server, job, module, backup, camera, network, AI, cluster) with consistent header/icon/title/subtitle/action layout; use `NotificationCompat.DecoratedCustomViewStyle` or `MessagingStyle` where appropriate.
  - [ ] **Channel groups and priorities (0.5 day):** group related channels (e.g., "Server operations", "Module events", "AI & MCP", "Cluster"), set importance per group, and let the user collapse/expand groups in system settings.
  - [ ] **Inline actions and media (0.5 day):** add "View log", "Open dashboard", "Retry", "Dismiss" buttons inline; support `BigPictureStyle` for camera QR/captures and `ProgressStyle` for install/update/backup jobs with live throughput.
  - [ ] **Theming and localisation (0.5 day):** respect the dashboard theme (Light/Dark/OLED), apply the same accent colours, and translate all notification copy to EN/AR/PT-BR.
  - [ ] **Acceptance (0.5 day):** on a physical device, verify grouped channels appear correctly, actions fire the right intents, progress updates animate smoothly, and RTL layout works in Arabic.

- [ ] **Reusable deployment system:** add a curated Home Server Marketplace, App Profiles (media/developer/home automation), reviewed Configuration Templates and One-Click Deployment that validates dependencies, DNS, connectivity and storage before applying changes. Include rollback and a clear record of every setting a template changes.
- [ ] **Local automation and maintenance:** add a Service Dependency Visualizer, local Event Bus, bounded Automation Rules, Maintenance Center for updates/cleanup/backups/checks, Storage Explorer and Safe Mode. Rules need explicit scopes, rate limits, audit records and user approval for destructive actions; local administration must continue during internet outages.
- [ ] **Secure remote recovery:** provide opt-in remote diagnostics/recovery using existing authenticated channels, redacted Support Bundles and least-privilege temporary access. Recovery must not bypass MCP scopes, expose secrets or require an external telemetry service.

### P3 — Long-term product maturity

- [ ] **Multi-phone management:** operate several phones from a central view with per-phone identity, capabilities, health, update state and authorised remote actions; keep failure domains isolated so one unavailable phone does not block local management of the others.
- [ ] **Broader validated hardware and cluster management:** expand the device/ABI matrix only with reproducible compatibility reports; add advanced cluster placement/maintenance policies, long-term availability/resource reporting and cross-node configuration consistency without weakening quorum or fencing.
- [ ] **Mature recovery operations and integrations:** schedule cross-device backup recovery verification, add carefully scoped external integrations, and retain offline administration and exportable evidence. Each integration must document its trust boundary, data flow, failure mode and removal/rollback procedure.

### Strategic assessment

- **Strengths:** local-first design, MCP integration, multiple modules, Android + Rust, and an existing test culture.
- **Weaknesses:** the monolithic dashboard, incomplete automatic HA, uneven documentation/version state, and incomplete real-device verification.
- **Opportunities:** a smart home-infrastructure platform, multi-phone management, automated diagnostics and safe development-agent operations.
- **Risks:** Android/proot constraints, resource and thermal pressure, data loss, secret exposure and cluster split-brain.

The preferred strategy is **stability first**, not feature count: a smaller set of dependable services,
verified recovery and truthful telemetry is more valuable than unsupported modules or nominal HA.
Design and advanced automation follow once the P0 trust gate and P1 operating foundations are green.

## Next major release — radical identity and editions (requested 10 December 2026)

The maintainer asked for the next release to change the product identity radically and to ship it as
many editions/variants (global/universal, per-ABI, and the other builds the old HomeDroid published).
Every item below is `[ ]` until it ships; the whole roadmap must be reviewed in the same release so
no earlier request is silently dropped.

- [x] Identity resolved with the maintainer (1.0.19): the name stays **Phone Server** (the "Cellar" proposal was declined) and the mark was refined into a clean icon — a phone with a subtle green gradient frame whose screen holds a house (a roof over two server units with status LEDs) under two signal arcs — across the Android app, the launcher icon, the dashboard, the website and the desktop companion. The package id, the protocol ids, the repo and asset names and the GPL-3.0 licence are unchanged, so upgrades and existing clients keep working.
- [x] A full edition matrix for every release: one tag (`v1.0.17`) published the universal APK plus per-ABI APKs (`arm64-v8a`, `armeabi-v7a`, `x86_64`), the on-phone llama.cpp runtimes (`arm64-v8a`, `x86_64`), the desktop archives for Windows x86_64, Linux x86_64 and Linux aarch64 (no macOS build for now) and a `SHA256SUMS` file, all signed where applicable and uploaded to the same GitHub release. 1.0.18 adds the **Lite/Full** split the maintainer named: an `edition` product flavor, `"edition": "full"` marks in `apps.json` and a `BuildConfig.LITE` flag, with Lite shipping the core (dashboard, files/NAS, SSH, Direct Share, MCP, cloud AI) and only the core catalog apps.
- [~] Explain the editions on the site, README and release page: the README download table, the site's Android paragraph and the release page name the ABIs and the desktop targets, and the `SHA256SUMS` file lets a download be checked. 1.0.18 adds a Lite/Full comparison table. Still to do: one table covering every ABI and desktop target with install/upgrade order.
- [~] Automate the matrix in CI so one tag builds every edition and publishes it: pushing a `v*` tag starts the Release and Desktop workflows, which build every APK (both editions) and the llama runtimes; the Release workflow now fails loudly when the Full arm64-v8a APK or any Lite APK is missing, and `release-docs.yml` refuses to move the docs until the release has its files. Still to do: extend the documented release contract (`release-docs` expected assets) to the Lite files.
- [ ] Review every open `[ ]`/`[~]` item in this roadmap before the next release and either ship it, re-scope it with the maintainer, or keep it visibly open — never drop one.

## Identity & releases
- [x] Sign with the maintainer key `CN=Mecheri Abdellatif` (from 0.9.9.x).
- [x] Merge upstream and keep module updates coming from their source.
- [x] Rename Homedroid → Phone Server (display, dashboard, site, README, repo `mecheri-abdellatif-dz/phone-server`).
- [x] Batch-release policy and anti-suspension rules (docs/RELEASES.md).
- [x] Package id changed to `dev.phoneserver` (1.0.13). In-place upgrades from ≤1.0.12 not supported — users must backup → uninstall → install → restore.
- [ ] Move the Alpine rootfs from 3.24 to 3.25 (`Alpine.BRANCH`/`VERSION`, currently 3.24.4 for
  fresh installs) with an opt-in, backed-up in-place branch upgrade: rewrite `etc/apk/repositories`
  from `v3.24` to `v3.25`, run `apk upgrade --available`, restart every module, and keep the old
  rootfs until the next start succeeds. Accept when a fresh install and an upgraded 3.24 install both
  run the same modules, `apk` uses apk-tools 3.0 and the phone can roll back on failure. 3.25.0 is
  the current stable branch; existing phones stay on 3.24 until this item ships.

## Data & recovery
- [x] Restore the maintainer's data (prefs, Tailscale, Home Assistant, Gitea, AdGuard).
- [x] One-file whole-server backup with a manifest; restore reinstalls missing modules and restarts.
- [x] Per-app Export/Import data.
- [x] Emergency & recovery (safe mode, reset panel layout, pre-update settings snapshot, update-to-latest) — dashboard + MCP.
- [x] Whole-server restore UI polish and a clearer export/import experience with a choose-where-to-save dialog (1.0.6).

## DNS & AdGuard
- [x] **Permanent AdGuard guarantee (watchdog), requested 12 December 2026** after a report that «nothing is blocked» even with AdGuard running. Root cause: per-client entries created with `use_global_settings:false` exempted tailnet clients arriving as `127.a.b.c`. Shipped in the release branch: clients are added/repaired with global settings (`AdGuardClients`), and a reconciler (`AdGuardWatchdog`, every 60 s, cooldown-guarded) re-enables protection, refreshes empty blocklists, restores per-client global settings, re-applies encrypted DNS and removes a restrictive `bind_hosts` — all through AdGuard's HTTP API and config file with `.ps-backup`, so it survives AdGuard updates/reinstalls without patching AdGuard. Surface: `GET/POST /api/adguard/watchdog`, MCP `adguard_watchdog`, AdGuard daemon TCP health check. Verified on the phone: protection on, 64 filters / 4,871,782 rules, 6/6 clients global, `doubleclick.net` from `127.72.53.126` → `0.0.0.0` with reason `FilteredBlackList`, clean domains resolve. Subtasks: [x] client global-settings fix + tests, [x] watchdog core + reconciler + cooldown, [x] dashboard endpoint + MCP tool + mock + tests, [x] on-phone verification, [ ] watchdog entry in the Modules/AdGuard card UI (status line + Repair now button) — ~0.5 day.
- [x] Per-client DNS attribution fixed (rebuilt patched tailscaled).
- [x] AdGuard encrypted DNS: HTTPS admin + DoH + DoT 853. 1.0.9 reuses the certificate tailscaled caches for HTTPS Serve (Android builds have no LocalAPI cert route); 1.0.10 moves AdGuard's DoT to 8854 so it no longer collides with the app's own DoH listener on 8853. Verified on the phone: DoH answered a real query and DoT served the `.ts.net` certificate over TLS 1.3.
- [x] Automatic naming: tailnet devices keep `<name>.home.arpa` rewrites, and named LAN devices are published the same way through the 15-minute AdGuard sync (1.0.14).
- [x] LAN/gateway device discovery and naming: the default gateway is discovered and reverse-resolved, names survive a rescan in the `network` prefs, and the dashboard shows the gateway hostname (1.0.14).

## MCP (AI control) & OpenCode
- [x] Core tools (status, services, modules, deploys, files, diagnostics, settings, jobs, audit, updates, module_action, restart_server, emergency).
- [x] OpenCode module (1.0.18): npm `opencode-ai` installed from the musl platform package with SHA-512 verification, a generated password, a browser UI on port 4096, and the developer workspace mounted at `/mnt/homedroid/projects`; the reusable `npm` update driver reads `/opt/opencode/version` and checks `registry.npmjs.org`, with JVM and schema tests. On-phone install and a real model/tool call still need a check.
- [x] Developer workspace: list/read/write/patch/search, `run_command` in Alpine, `git`; optional shared projects folder.
- [x] MCP card shows the real Tailscale `.ts.net` address (direct HTTP port when Serve is off) instead of a `<your-tailnet>` placeholder; `run_command` defaults to `scratch` and accepts `timeout` (1.0.11).
- [x] Resources + prompts (projects, README, services, modules; review_changes, fix_failing_tests).
- [x] Write settings and update preferences (`set_settings`, `set_update_prefs`).
- [x] Separate developer token scope / per-project tokens: a token is bound to one project and only exposes the developer tools (`list_files`, `read_text_file`, `write_text_file`, `search_files`, `run_command`, `git`), stored as a SHA-256 hash, creatable and revocable from the dashboard or MCP (1.0.14).
- [x] `opencode` shown in the MCP card with a copy-paste `opencode.json` config and a connection status read from the audit log (1.0.14).

## Modules: databases, connected presets and full UI localization (requested 11 December 2026)
- [~] A database module family: **MariaDB** ships (1.0.26) installed like any other module — `apk add mariadb`, `mariadb-install-db` with a generated root password, `mariadbd --user=root` on `127.0.0.1:3306`, a data folder under `/var/lib/mariadb`, an `apk` update driver and **Connection details** (host, port, user `root`, generated password). PostgreSQL is deliberately not used: `initdb` refuses to run as root, which proot always is, so it cannot initialize without a real privileged user. **Needs a device check** (install and connect). The presets endpoint `GET /api/databases/presets` returns each installed database's host, port, user, password, database and DSN, read from what is installed and never guessed (`DatabasePresetCore` + test). Still to do: a one-click fill in each app's own configuration page (Gitea/Forgejo, Grafana, Immich, Memos) and the honest guide line that apps with their own embedded store (AdGuard Home's SQLite query log) keep it. **PostgreSQL** also ships (1.0.26): `initdb` and `postgres` refuse root, so the install runs them as the unprivileged `postgres` user through `su-exec` (proot fakes setuid); it needs a device check that the fake identity is honored, otherwise MariaDB remains the working database.
- [ ] Smart preset wiring between modules: when a database module is installed, offer one-click presets that fill another module's connection settings with the values that actually exist (host `127.0.0.1`, port, user, password, database name) and **test the connection before saving** — Gitea/Forgejo, Grafana, Immich, Memos, Radicale and every module whose guide today asks the user to type a database URL by hand. Presets are read from what is installed, never guessed, and a module without a database keeps working on its bundled SQLite.
- [x] Every module with a login page offers **Connection details**: generated credentials where the install creates them (AdGuard Home, OpenCode, MinIO), and a plain note where it does not (Memos, Immich and Home Assistant create their first account in the web UI; Gonic starts as `admin`/`admin`, change it in the UI) (1.0.23).
- [x] Full localization of the module install UI: the memory/CPU notes in `assets/resources.json` carry `i18n` (EN/AR/PT-BR) rendered on the card, every card button and the storage labels come from the catalogue, and the Mosquitto one-off is gone (1.0.23).
- [~] The **ntfy** module's install works end to end (reported failing 11 December 2026). 1.0.24 fixes the cause found in the phone log — `flag provided but not defined: -config`: ntfy takes `--config` only as a root flag, so the install now runs `ntfy --config "$data/server.yml" user add --role=admin admin`. Still to do: verify the install, the login shown in **Connection details** and the setup guide on a real phone.
- [~] A **VPN server / VPN service** module, free and open source (requested 11 December 2026). Unrooted Android forbids opening `/dev/net/tun` from the Alpine side, so a kernel-tun daemon (OpenVPN, ocserv) cannot run. The honest options are (a) **Tailscale exit node** (userspace WireGuard, already installed — the phone is an exit node today) as the real VPN service, and (b) a userspace proxy. 1.0.26 ships a **Shadowsocks-rust** module: `apk add shadowsocks-rust`, a generated password, `ssserver` on `0.0.0.0:8388` (AEAD `aes-256-gcm`), an `apk` update driver and **Connection details**. Still to do: a client step in the guide through it on the phone, and stating plainly that a tun-based VPN needs root.
- [~] Give **OpenCode access to the phone's local files** (requested 11 December 2026). `Alpine` binds each storage volume at its Android path when all-files access is granted, and 1.0.26 binds the **linked folder** (`Config.sharedProjectsDir`, or the phone's primary storage when none is set) at `phone/` inside the OpenCode workspace on every start, so the link survives an OpenCode reinstall. **1.0.32 fixes the part that was never created**: `/mnt/homedroid/projects` is created even before file access is granted, the default `/storage/emulated/0/Projects` is **created and saved at every server start** (`Storage.ensureAgentFolder`), `GET /api/developer/folder` reports the resolved folder, whether it exists and the `phone/` guest name, `POST` creates the folder (blank = default) or refuses with a clear message when access is missing, and the MCP page gained **Create the folder** plus a live status line. The whole phone storage stays reachable at its real `/storage/emulated/0` path. Still to do: verify on the phone that the agent lists and edits a real `/sdcard` file.
- [ ] llama.cpp's GPU path crashes on Adreno and falls back to the CPU (requested 11 December 2026: «Adreno (TM) 740 crashed llama.cpp in the benchmark, so models run on the CPU · Benchmark of qwen2.5-0.5b-instruct-q4_k_m.gguf: CPU 55.5 words/s (reads 8/s), QUALCOMM Adreno(TM) 8.3 words/s (reads 92/s)»). The runtime builds Vulkan and OpenCL with Adreno kernels (`native/build-llama.sh`); on this Adreno 740 the OpenCL path aborts the benchmark, so `LlamaRuntime` marks the GPU failed and the model runs on the CPU. Investigate the crash (update llama.cpp, prefer Vulkan on Adreno, or fix the Adreno-kernel build), keep the safe CPU fallback, and re-benchmark on the phone.
- [~] Choose what a backup includes and make restore failure-safe (requested 11 December 2026: «أريد أن تعاين وتحقق وتحسن النسخ الاحتياطي والاستعادة في حالة حدوث خلل، مع إمكانية الاختيار ماذا يضمّن… تطبيقات وبيانات خاصة بالمودلات»). 1.0.26 records the selection in the manifest (`settings`, `modules`, `media`, `databases`) and filters `Backup.roots`/`manifest`; `GET /api/backup?include=…` selects it, and an older manifest without the field still restores everything. The dashboard checkboxes and a restore guard now ship: a restore refuses a file that is not a valid backup (`Backup.verifyBackup`) and snapshots the current settings to `pre-restore.psbackup` first, so a bad restore can be undone (`Backup.snapshotBeforeRestore`/`restoreBeforeRestore`). The **SQL import** now ships as its own step (1.0.34): `POST /api/backup/sql-import` waits for MariaDB/PostgreSQL to run, then loads `dbdump/<module>.sql` back (`DatabaseDump.after`) and reports the lines in the job log; the dashboard has **Import the SQL dumps** next to **Restore from a file**, so nothing is imported on top of a restored data folder by surprise. Still to do: a full rollback of module data (not just settings). The **database dump** now ships: `DatabaseDump.before` writes `mariadb-dump`/`pg_dumpall` to `/mnt/homedroid/dbdump` and the `databases` category archives it (`DatabaseDumpCore` + test).

## Phone control & security
- [x] App consumption control: four power profiles, UsageStats app list, screen time, standby buckets, force-stop and app-info actions (1.0.8).
- [x] Comprehensive battery-consumption audit with an integrated fix: the permanent CPU/Wi-Fi locks became charging/job/Ultimate-scoped (`ServerPower` + `ServerPowerCore`), `/proc` metrics are cached 2 s, network addresses 15 s, AdGuard sync 15 min and conditional, the desktop acknowledgement sweep 1 s, and `docs/BATTERY.md` records every loop, the Doze trade-off and the remaining physical-phone `batterystats` trace (1.0.13).
- [x] Device Admin (lock/wipe/password) plus the optional Device Owner check: policies in `res/xml/device_admin.xml`, the system's own activation dialog from Settings or `phoneserver://admin`, typed `ERASE` confirmation and a confirmation dialog per action; `device_admin` MCP tool and a Phone control card (1.0.14). Activation and `active: true` / `owner: false` status were verified on the OnePlus; the three actions still need an on-device run, and Device Owner needs a factory-reset phone.
- [x] Dedicated **Phone control** page under Devices: power profiles, app use and Shizuku moved out of Settings; Settings keeps server preferences and Services & connections (1.0.11).
- [x] Shizuku (optional `dev.rikka.shizuku:api` 13.1.5): status/permission card, shell actions, silent install with fallback; untested on a physical phone (1.0.8).
- [x] MCP audit log and a write-token gate.
- [x] MCP power, app-use, Shizuku and backup tools (`power_status`, `set_power_profile`, `app_usage`, `app_control`, `shizuku_status`, `shizuku_grant`, `backup_status`, `backup_make`).
- [x] Reliable automatic server/module recovery after reboot and process death: direct-boot-aware receiver for `BOOT_COMPLETED`/`LOCKED_BOOT_COMPLETED`/`USER_UNLOCKED`/OEM quick boot/`MY_PACKAGE_REPLACED`, plus a persisted 15-minute JobScheduler watchdog that restarts the server only when autostart is on and it is not running; the watchdog follows the setting from Android and the dashboard (1.0.15; physical reboot sign-off pending).
- [x] Working IPCam startup with real permission/service/error state and recovery actions rather than the generic `needs phone setup`: camera-only permission, microphone checked at use time, enable arms the service, and the dashboard shows the specific reason (1.0.15; on-phone camera sign-off pending).
- [x] One organised phone-application control surface: one Phone control page lists every launchable app with Open/Limit/Stop/Info, search and All/Recently-used chips, keeps power profiles beside it and removes the duplicate guide/usage buttons; launching uses Shizuku `monkey` with an honest Android-10+ fallback (1.0.15; the usage list and `/api/phone/apps` were verified on the OnePlus, launching still needs a check).

## Modules & monitoring
- [x] Gitea, Navidrome, MinIO.
- [x] Prometheus and Grafana.
- [x] vnStat, Ntfy and Gonic with install/run/data/update rules and tests (1.0.8).
- [x] Memos as a pinned arm64 stamp (1.0.8).
- [x] Forgejo as an optional module beside Gitea: `apk` driver, port 13001, its own `app.ini`/data folder and a note that both are one code lineage, so install one of the two (1.0.14).
- [x] Strict per-module update drivers with schema tests.
- [x] Module inventory and reject list in `docs/MODULES-INVENTORY.md` (1.0.8).
- [x] Grafana 12.4 startup fixed (`/etc/grafana.ini`, not `/etc/grafana/grafana.ini`); install succeeded after one transient apk extraction retry and the corrected command starts the server on the phone (1.0.8).
- [x] Network tools re-check their Alpine binary before every run and reinstall the single missing package (`curl`, `dig`, `nmap`, `ping`, `whois`, `traceroute`, `iperf3`), so a stripped proot root no longer leaves the internet speed test failing with `env: can't execute 'curl'` (exit 127); the speed test also gets 120 s (1.0.13).
- [x] The Wi-Fi repeater's **Join with a camera** QR card is the first card under the page header, and a header button opens it in a dialog with the network name and a copy-passphrase action; the new labels are translated (1.0.13).
- [x] Direct Share keeps a visible **Dashboard** link and its own language picker (English, Português, العربية), follows the shared `hd.lang` choice, switches in place and is fully translated to Arabic (1.0.13).
- [x] The Android app no longer shows double-encoded text (`Â°C`, `â†‘`/`â†“` with a cross-like †, `â€”`, four-dash job logs): every mojibake run in the Kotlin sources is decoded, `Jobs` keeps its `──` prefix, and `tests/encoding.test.cjs` rejects a repeat (1.0.13).
- [x] `docs/NOTES.md` is the fault-and-notes ledger: every report keeps the reporter's words, cause, fix and status, is required by `AGENTS.md` and is guarded by `tests/notes.test.cjs` (1.0.13).

## High availability
- [x] Cluster reachability across networks: phones advertise every local IPv4 (Tailscale first), members persist alternate addresses, requests try them in order, and a member whose saved address died is recovered by probing pinned tailnet peers on port 8801 (1.0.13; fixes the OnePlus/vivo pair after a Wi-Fi change).
- [~] Choose what is HA per cluster node: leader election and promotion (automatic failover to the next online node, dashboard + MCP), plus an opt-in **single-active** mode that stops each follower's copy and starts it again when the node becomes leader, single-active is turned off, or the cluster goes away (1.0.14). The two-phone run still needs the phones to validate failover and the short outage.
- [x] Real per-app HA placement: each HA app stores a chosen primary phone on every member (synced over `/api/ha`), `HaCore.owner` keeps it on the primary while that phone answered within 90 seconds and otherwise falls back to the smallest online id, the primary reclaims it when it returns, and the cluster page lets the user pick the phone per app (1.0.15; two-phone acceptance remains). Cluster leave now tells every member before clearing local state and reports `told`/`failed`, and per-peer `lastSeen` keeps keepalive from trusting a silent phone (1.0.15).

## Interface & localisation
- [x] Arabic for the Android app with Latin digits.
- [~] Arabic for the web dashboard, the website **and every guide page** (in-dashboard setup guides and the public guides), with a full RTL/phone-fit pass (open; English remains the base catalogue). 1.0.13 shipped the dashboard sidebar and signature in Arabic; 1.0.14 adds the Device administrator, project-token, single-active HA and network-naming copy in English, Arabic and Portuguese; 1.0.21 adds Arabic website routes (`site/ar/`, index and FAQ, RTL) with the language selector, `hreflang` and sitemap updated. Still to do: guide page bodies and the in-dashboard guide copy.
- [x] Cloudflare Solver card fits phones; update card shows what's new.
- [x] Module catalog sorted by category with a category filter and search (1.0.8).
- [x] Module categories are declared once in `apps.json`: the dashboard, the module filter and the Android app library group the same way, with category headings that hide when a search or filter empties them (1.0.12).
- [x] Sidebar/split navigation uses one remembered accordion group; Settings was split into five tabs in 1.0.12, and 1.0.13 gives **Updates** its own System page so update links no longer detour through Settings (Settings keeps Server, Appearance, Backup and Recovery).
- [x] The maintainer signature is visible in the sidebar footer, the dock strip, the Android home screen and **Settings → Server → About**, labelled "Maintained by" so it never reads like the signed-in user (1.0.13).
- [x] A labelled language picker (English, العربية, Português) in the dashboard sidebar; changing it retranslates the sidebar entries and signature and applies RTL immediately (1.0.13).
- [x] Toggling a module on or off redraws its card without moving the page scroll or dropping keyboard focus (1.0.13).
- [x] Installed modules lead the Apps list in an **Installed** group next to **Update all**; categories group the remaining catalogue and filtered results sort installed first (1.0.13).
- [x] Direct Share page: Phone Server brand, one custom **Choose files** control, selection summary, visible one-time-invitation fallback when discovery is unavailable, informational LAN-only note, and same-tab opening in the Android WebView (1.0.12).
- [x] Dock status strip: blinking orange when an update is waiting, green when current, red on failure, plus app/tool download and backup progress, cluster size and HA leader state (1.0.8).
- [x] Settings → Services & connections: dashboard/SSH/web/Tailscale/tunnel/MCP/cluster/DNS/backup addresses, state dots, copy buttons (1.0.8).
- [x] Safe module connection details: no credentials in polled notices or routine logs (`SensitiveDataCore.redactLog`); one explicit no-store reveal per module with a label and resolved username, English/Arabic/Portuguese copy, and coverage for AdGuard, Stalwart, Syncthing, Ntfy, Radicale, MinIO, Grafana, Mosquitto, Vaultwarden, qBittorrent and aria2 (1.0.15; real generated-password check pending on a phone with those modules installed).
- [x] Unified module guides and card actions: Start/Pause (`modRunBtn`) and one `modGuideBtn` per card, persistent start/stop, installed modules grouped into Updates/Running/Stopped with update state in every group, and `i18n.ar.description` on all 25 `apps.json` entries rendered per the selected dashboard language (1.0.15; on-device visual pass pending).
- [x] Repair sidebar icon/footer rendering, Android Settings → Updates routing and dock cluster/peer status: the nav scrolls under a sticky footer without the doubled border, the collapse chevron rotates, `DashboardActivity.pages` includes `updates`, and the dock cluster tile shows peer reachability and leader state from a 30 s cached `membersJson()` (1.0.15; Android/dock appearance pending).
- [x] Firewall redesign with coverage/exposure explanation, safe guided baselines and rule simulation: `FirewallCore` gains scopes, presets and `simulate`, allow-only presets keep deny precedence, module ports are listed with exposure, the page shows cover cards and an unsaved-changes verdict, and unrooted Android enforcement limits stay explicit (1.0.15; on-phone reachability pending).

## Repository & public identity
- [x] Audit the complete README/site/screenshots against the current Phone Server app: dashboard and phone stills were recaptured from the current mock, identity and author credit were corrected (built and maintained by Mecheri Abdellatif), stale 0.9.x copy is gone, the desktop companion, issue templates, guides, site and `llms.txt`/`llms-full.txt` carry the Phone Server name, and `.gitattributes` marks docs/site as documentation and native/vendor trees as vendored so GitHub language stats stay truthful (1.0.16; published in `v1.0.16` with the APK, llama runtimes and desktop archives).

## Guides & explanation
- [x] English in-dashboard step-by-step guides for the 1.0.8–1.0.11 additions: phone control, Shizuku (what it unlocks, safety, fallback), backup save-where and progress, dock strip colours, module categories, encrypted DNS (HTTPS/DoH/DoT, certificate steps, limits, DoT 8854), HA and MCP. Each says what it does, when to use it, what it needs and how to check it. `docs/guides/new-features.md` matches them (1.0.11), covers the 1.0.12 navigation groups, `apps.json` categories and Direct Share invitation fallback, and now also the 1.0.13 standalone Updates page, About credit and installed-first module list.
- [~] Arabic for every in-dashboard guide and the public guide pages, with RTL/phone-fit; the Android app is translated, 1.0.21 adds the Arabic website index and FAQ (RTL), and the guide bodies remain English (requested 6 December 2026).

## Update experience
- [x] Update center: notifications, auto-download, download-then-install, triggers, MCP `list_updates`.
- [x] v1.0.8 release assets verified (APK, llama runtimes, desktop bundles, SHA256SUMS); the phone updater resolves 1.0.8 and downloads the signed APK (1.0.8).
- [x] Update card/notes always show a human summary of what the new build carries (including prose release bodies, 1.0.6).
- [x] The Updates page lists every installed module with its own Update button, always shows What's new (including the installed version), and says "newer than the latest release" when the installed build is ahead of the public one (1.0.13).
- [x] The Android app library shows the same five update states and buttons for installed modules as the dashboard (1.0.13).
- [x] Choose-where-to-save for backups and per-app exports (File System Access API with a download fallback, 1.0.6).

## Hard Android limits (design around, never hide)
- Downgrade without root/ADB is blocked (`INSTALL_FAILED_VERSION_DOWNGRADE`); “rollback” = re-ship old code as a higher version.
- Device Owner requires a factory-reset phone; Device Admin works without it for lock/wipe/password only.

## Rebuilds (requested 12 December 2026)
- [x] **Modules page redesigned around priority** (requested 12 December 2026): installed modules group as **Needs attention** (backoff/error/failed/degraded, warned heading) → **Running** → **Updates available** → **Stopped & off**, and everything not installed sits last under **Not installed**, grouped by category. Sort selector (status/name/category) and search unchanged; EN/AR/PT-BR keys added (`mod.group.available`); `tests/module-sort.test.cjs` guards the new order. ~1 day.
- [x] **OpenCode can use chosen system folders** (requested 12 December 2026): explicit allow-listed roots (`Config.agentExtraRoots`, `AgentRootsCore` denies `/`, `/proc`, `/sys`, `/dev`, Android read-only partitions, traversal; max 16) set in MCP → Developer workspace → «System folders for the agent», saved via `GET/POST /api/developer/roots`, bound into Alpine at their real absolute path, and appearing as their own `sys-*` locations in the file browser and MCP `list_files`/`read_text_file`. Path-escape guards unchanged. ~1 day.
- [x] **Smart cleanup** (requested 12 December 2026): `Cleanup` scans only Phone Server's own leftovers — dead daemons (restart), rotated `*.log.1` and oversized uncapped logs, temp files in the app cache (age-guarded), Alpine `/tmp` leftovers — grouped with sizes in a dry-run report; apply reclaims exactly the scanned ids (`GET/POST /api/maintenance/cleanup`, MCP `cleanup`, Files page «Maintenance & cleanup» card with confirm). User data is never scanned. `CleanupCore` + tests. ~1 day.
- [~] **Radical `homedroid` → `phoneserver` rename for the next release** (requested 12 December 2026; must not touch draft v1.1.0): done on the release branch — `/mnt/homedroid` → `/mnt/phoneserver`, `/var/lib/homedroid-*` → `/var/lib/phoneserver-*`, `/usr/local/{lib,bin}/homedroid*` → `phoneserver*`, `.phoneserver-*` markers, keystore aliases with legacy fallback (`phoneserver_secrets`, `phoneserver_vault_aes`), pairing salt `phoneserver-pair-v1` (legacy code accepted), cert CN, mDNS already dual (`_phoneserver._tcp` + legacy), `X-Phoneserver-Request` (legacy accepted), session cookie `ps_session` (legacy accepted), share channel, deploy env `PHONESERVER_STEP` (legacy kept), androidTest package, dev tools. Migrations rename persisted dirs at server start (`Migrations`) and the visible `Homedroid/` folder once (`Storage.folderOn`); deliberately kept: mosquitto/minio usernames (persisted in their auth stores), `HDMOVE1` archive magic, legacy skins/cookies/headers as read-fallbacks, historical docs. Subtasks: [x] code + assets + migrations + tests, [ ] on-phone check that a module's data survives the rename (start server, confirm e.g. Gitea data dir is at the new path and the app runs) — ~0.5 day.
- [ ] **Account & notifications report** («هناك خلل حصل على الحساب و التنبيهات», 12 December 2026): probed on the phone — `GET /api/settings` (account/password form) and `GET /api/notify` both answer 200 with sane data, Telegram channel delivers (history shows `sent`), no job running now. The new Modules «Needs attention» group surfaces any module failure at the top. Subtasks: [ ] reproduce the exact symptom with the user (which page, what happened — password change rejected? a notification that never arrived?), [ ] fix, [ ] on-phone verify — ~0.5 day.
- [ ] PostgreSQL `shmget ENOSYS` remains planning only; no shim yet (see Hard Android limits).

## Rebuilds (requested 11 December 2026)
- [ ] Full modular dashboard rebuild: extract the styles and the 721 KB inline script into deferred pp.css + js/* modules, render a page on first visit, add a design system and perf-budget gates. Plan: docs/DASHBOARD-REBUILD.md.
- [ ] Cluster rebuild for real HA: keepalive, automatic recovery (follower pull loop + owner push, per-app cursor), a safe failover sequence with quorum and rollback, and the moved-DNS publication on owner change. Plan: docs/CLUSTER-REBUILD.md.
- [~] Remove the remaining **`homedroid`** branding everywhere (requested 11 December 2026: «كلمة homedroid ما زالت تظهر في العديد من الأماكن… مثلا api key الخاص بـ server ai يعتمد HD بدل PS» ثم «مازالت هناك أسماء توحي إلى homedroid مثلا توكن mcp باسم hdm يجب تغييره و ابحث أكثر عن اي دلالة لتغييرها»). The full inventory and the reason each remaining name stays is [`docs/BRANDING.md`](BRANDING.md). **1.0.34:** MCP tokens are `ps_…` (stored `hdm_` tokens migrated, same secret), the session cookie is `ps_session` (old cookie still read), theme ids are `ps-dark`/`ps-light` (old ids mapped), mDNS is `_phoneserver._tcp` with the old type still advertised and browsed, the SSH banner/terminal prefix are `SSH-2.0-PhoneServer`/`phone-server:`, the terminal token env is `PHONE_SERVER_TERMINAL_TOKEN` (sshd reads both), Caddy snippets/firewall matchers/verify path are `ps-*`/`/.well-known/phoneserver-verify/`, deploy folders are `.ps` (old pipeline/metadata still read), OCI files are `.phoneserver-image*.json` (old read as fallback), and the Gradle name, dev scripts, wake-lock tags, MCP realm, shell history helpers, comments root id and fake kernel string are clean. **Remaining, each with a migration plan in `BRANDING.md`:** module data folders `/var/lib/homedroid-*`, the guest mount `/mnt/homedroid`, `.homedroid-*` module markers, the Keystore aliases, the visible `Homedroid/` storage folder, the cluster pairing salt, the Direct Share channel name, Mosquitto's default user, and `HDMOVE1` (a file format, kept on purpose).
