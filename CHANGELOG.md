# Changelog

What changed in each Phone Server release, newest first. Each release also has fuller notes in
[`docs/releases`](docs/releases) and on the [releases page](https://github.com/mecheri-abdellatif-dz/phone-server/releases).

## 1.0.44

- **The supervisor never stays dead.** After a crash loop it used to give up permanently; now it
  pauses for 5 minutes and tries again, so a cause fixed while waiting (a quarantined database, a
  freed port, a new build) recovers without a manual restart. Every start also SIGKILLs the stale
  process group of the previous run, so orphan children (which survive a killed proot tracer) can
  no longer hold a daemon's port or database lock — the root cause of the 13 December AdGuard and
  OpenCode outages after `restart_server`.
- **HTTPS on the tailnet name beyond the dashboard.** Tailscale only serves 443/8443/10000, so
  `:3000`/`:4096` can never be ts.net ports; instead `/mcp` is mounted explicitly on 443, AdGuard's
  UI is published on `https://<name>:8443` and OpenCode on `https://<name>:10000` when installed
  (plain `http://100.x.y.z:3000/4096` still works inside the tailnet).
- **Mobile sidebar redesigned.** A floating rounded drawer in which only the nav scrolls: the brand
  header and footer are pinned (the footer used to scroll away or pop in at the page bottom), links
  are 44px with rounded active pills, the backdrop blurs, entry is animated, and in RTL the drawer
  slides from the right.
- **AdGuard clients report opened:** 6 named clients, none disallowed, but `/control/status` returns
  `stats.total_queries: null` — the red entry is still to be identified (see `docs/ROADMAP.md`).

## 1.0.43

- **AdGuard Home crash loop self-heals.** Found live via MCP: a corrupt/locked `sessions.db` made
  every fresh AdGuard instance exit with `session_storage … timeout` until the supervisor gave up,
  and `protection_enabled` had been left off in the YAML. The watchdog now detects the
  `session_storage` + `gave up` markers in `adguard.log`, quarantines `sessions.db*` (kept as
  `.ps-quarantine`) and restarts the daemon; protection repair also falls back to the YAML flag when
  `/control/protection/enable` is refused. Verified on the phone: service running, DNS 1053 answers,
  ads blocked (`doubleclick.net → 0.0.0.0`), DoH/DoT listening, watchdog `ok: true`.
- New reports recorded and open in `docs/ROADMAP.md`: control-panel performance, a sidebar glitch at
  the bottom of the page, and a cluster page/quick controls inside the app itself.

## 1.0.42

- **APK install failures now say why.** `installApk` checks the “install unknown apps” switch
  *before* creating the `PackageInstaller` session and returns a plain message pointing at the
  **Allow installs** button; the session is labelled and on Android 12+ may skip the system prompt
  when allowed. The result receiver maps every failure status to a readable toast, re-opens the
  confirmation through a high-priority notification when Android blocks `startActivity`, and hints
  at the missing switch. `install-permission` now also reports whether the switch is already on.
  New strings in EN/AR/PT-BR.
- **The sidebar no longer drags the page around.** Nav highlighting used `scrollIntoView`, which
  scrolled the whole window during polling/routing; a new `scrollNavTo()` scrolls only the nav
  list. Page changes still reset scroll; polling never does.
- **Bottom sheets follow the theme radius** (`var(--radius-lg)` instead of a hardcoded 22px) with
  proper top padding for the grab handle.
- Larger requests — MirrorCast calls, Cluster/Desktop/AI/Updates/Dock rebuilds, Alpine and
  Linux/Windows nodes — remain visibly open in `docs/ROADMAP.md`.

## 1.0.41

- **MCP access tokens**: optional project scope, read-only/full role, tool allow-list, server-enforced
  lifetime, IPv4/IPv6 source ranges, revoke and per-token uses/last-used; hashes only and constant-time
  matching. The dashboard shows scope, role, expiry, last use and key hint.
- **Install an APK from Phone Control**: the browser streams the file into an Android
  `PackageInstaller` session (PK check, 300 MB cap, abandoned on failure, one-time “allow installs”
  switch). Android still shows its own confirmation.
- **Ready-made shell commands** for battery, storage, memory, uptime, processes, packages, Wi-Fi,
  Doze and animations, reporting whether root, Shizuku or a plain shell ran them.
- **IPCam**: saved gallery order with up/down buttons (`POST /api/camera/order`) and capture sharing
  through the Web Share API, with a copied link as the fallback.
- **Wi-Fi repeater**: Restart/repair without losing the name or passphrase, and a download/upload
  speed-history chart beside the live client table.
- **Phone-first appearance**: a translucent app bar named after the current page, a thumb-reachable
  dock with a soft accent pill on the active icon, bottom-sheet dialogs with a grab handle and
  safe-area padding, a full-screen command palette that survives the keyboard, calmer section labels,
  touch press feedback, a scroll-aware app-bar hairline and a `theme-color` that follows the skin.
  The dock now really hides when the drawer opens.
- Larger requests — MirrorCast calls, Cluster/Desktop/AI/Updates/Dock rebuilds, Alpine and
  Linux/Windows nodes — remain visibly open in `docs/ROADMAP.md`.

## 1.0.40

- **Phone-first interface**: a final phone-breakpoint stylesheet layer stops cards, tables, dialogs
  and action rows from overlapping; the sidebar is a full-height drawer with one scroll area and a
  static footer; changing page scrolls back to the top; the Deployments button now lives only on
  Deployments.
- **Inbox**: a real `NotificationListenerService` (so Android finally lists the app under
  Notification access), plus notifications (open/dismiss/clear), SMS (read by conversation, send)
  and the call log (read, place a call) with each permission's real state and a one-tap request.
  New `#inbox` page and `/api/inbox*` routes.
- **Hide the app in one tap**: the launcher icon is an `activity-alias` that
  `POST /api/phone/hidden` can disable and restore; the mandatory foreground notification remains,
  as Android requires.
- **Firewall live connections**: `ConnectionTable` reads `/proc/net/{tcp,tcp6,udp,udp6}`, names
  each app by uid and shows sockets, states and counts, with a Block button that adds a deny rule.
- **Files**: `/mnt` is exposed as a readable root when Android allows it.
- Larger requests (repeater, Phone Control presets/install, IPCam, MirrorCast calls, Cluster /
  Desktop / AI / MCP / Settings / Dock rebuilds, Alpine update, Linux/Windows nodes) are tracked as
  open in `docs/ROADMAP.md`.

## 1.0.39

- **MirrorCast**: live screen mirroring in the dashboard — JPEG frames over HTTP (one request per
  frame, like IPCam), optional mic/internal PCM audio, 480p/720p/1080p · 15/24/30 fps · JPEG quality
  settings, per-session token, per-request path (phone/Tailscale/LAN/WAN) with measured fps, KB/s
  and RTT, Android's per-session consent on the phone, an always-on foreground notification
  (visible or quiet-text) with one-tap stop. MCP: `mirrorcast_status|start|stop|settings`.
- **Screenshot card**: one-off capture with size/format/quality via root/Shizuku `screencap`
  (raw bytes) or the newest MirrorCast frame; MCP `screenshot`.
- **Permissions checklist completed**: Write settings, All files access, Full-screen
  notifications and Do Not Disturb access join usage/notification/overlay/exact-alarm/battery, each
  with its granted state and a button opening the exact system screen; the manifest declares the
  matching permissions plus `FOREGROUND_SERVICE_MEDIA_PROJECTION`.
- **Security**: loopback no longer bypasses the dashboard password (the in-app WebView uses the
  normal session cookie); `tools/secret-scan.mjs` runs in CI and fails on real credential shapes;
  the Build workflow also triggers on `my-main`.

## 1.0.38

- **AdGuard survives updates**: the server saves the module settings before an update and the
  watchdog restarts AdGuard when its daemon reports a failure, with a cooldown and without touching
  one the user stopped.
- **Radical rename to `phoneserver`**: the Mosquitto/MinIO users, the `/var/lib/homedroid-*` data
  folders, the media-stack folder and the native-patch identifiers now use the new name, with a
  one-time migration and symlinks so pre-rename sessions keep working.
- **Modules page priority groups**: Needs attention → Running → Updates → Stopped & off →
  Not installed, in EN/AR/PT-BR.
- **System roots for OpenCode**: an explicit allow-list of folders the agent may open, with
  `AgentRootsCore` guarding every path.
- **Smart cleanup**: a scan and apply action that only removes Phone Server's own leftovers.
- **Dashboard**: a watchdog card on AdGuard, faster parallel overview/settings fetches and a mobile
  layout that scrolls as one page.
- **Alpine 3.24.4**: fresh installs unpack the newest 3.24 point release (still branch 3.24); the
  move to 3.25 is tracked as an opt-in, backed-up upgrade.

## 1.0.37

- **OpenCode V2**: the module installs and checks updates for `@opencode/cli` (including the musl
  arm64/x64 packages), uses `OPENCODE_PASSWORD`, and keeps the existing connection credentials.
- **OmniRoute routing mode**: choose Manual Chain, OmniRoute Only or OmniRoute First; Only hides the
  manual chain/fallback controls, while First tries OmniRoute before the manual route.
- **Platform roadmap**: the integrated P0–P3 home-infrastructure proposals are tracked in the
  roadmap without discarding the existing items.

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
  unique default password for MQTT clients. Requested in [#46](https://github.com/mecheri-abdellatif-dz/phone-server/issues/46).
- **USB storage:** Files can probe known removable mount paths when Android prevents listing
  `/mnt/media_rw`. This follows up on [#42](https://github.com/mecheri-abdellatif-dz/phone-server/issues/42).

See the [0.9.8 release notes](docs/releases/v0.9.8-beta.md).

## 0.9.7 beta

- **Apps and Modules:** Search by name or ID. The Android app library and web dashboard sort their
  lists alphabetically. Contributed in [#51](https://github.com/mecheri-abdellatif-dz/phone-server/pull/51).
- **Temperature:** The dashboard and Dock mode skip battery charge gauges when selecting a CPU
  temperature. Contributed in [#49](https://github.com/mecheri-abdellatif-dz/phone-server/pull/49).
- **USB storage:** Phone Server can discover readable drives that Android mounts under `/mnt/media_rw`
  without publishing an alias under `/storage`. Reported in [#42](https://github.com/mecheri-abdellatif-dz/phone-server/issues/42).

See the [0.9.7 release notes](docs/releases/v0.9.7-beta.md).

## 0.9.6.9 beta

- **Web hosting:** Caddy defaults to the numeric loopback address `127.0.0.1:2019` for its
  admin API, so startup and reload work on Android devices that cannot resolve `localhost`.
  Existing Caddyfiles keep their contents, and any explicit admin setting still takes precedence.
  Reported in [#44](https://github.com/mecheri-abdellatif-dz/phone-server/issues/44), with the fix started in
  [#45](https://github.com/mecheri-abdellatif-dz/phone-server/pull/45).

See the [0.9.6.9 release notes](docs/releases/v0.9.6.9-beta.md).

## 0.9.6.8 beta

- **Vaultwarden:** a self-hosted Bitwarden-compatible password manager, loopback-only with a
  hashed admin token and a setup guide for HTTPS. Apps can declare `"openable": false`.
  By @juniormichieletto in [#39](https://github.com/mecheri-abdellatif-dz/phone-server/pull/39).
- **Syncthing:** peer-to-peer folder sync with a generated web UI login and telemetry off.
  By @juniormichieletto in [#38](https://github.com/mecheri-abdellatif-dz/phone-server/pull/38).
- **aria2:** a lightweight torrent client that Radarr, Sonarr and Prowlarr connect to.
  By @blackout314 in [#21](https://github.com/mecheri-abdellatif-dz/phone-server/pull/21).
- **Cloudflare solver:** passes Cloudflare checks for Prowlarr with the phone's WebView, off by
  default and loopback-only. By @UjjwalBudha in [#36](https://github.com/mecheri-abdellatif-dz/phone-server/pull/36).
- **Security:** the solver refuses every spelling of a local address and names that resolve to
  one; aria2's RPC listens on this phone only.
- **Website:** the language switcher sits in the top right on phones.

See the [0.9.6.8 release notes](docs/releases/v0.9.6.8-beta.md).

## 0.9.6.6 beta

- **Servers stop restarting in a loop on Android 11 and 12:** where Android's `setsid` forks and
  exits at once, Phone Server now waits with `setsid -w` and stops the real process group.
  Reported in [#31](https://github.com/mecheri-abdellatif-dz/phone-server/issues/31), fixed in
  [#34](https://github.com/mecheri-abdellatif-dz/phone-server/pull/34).
- **32-bit phones can install apps again:** on "TLS: server certificate not trusted", Phone Server
  adds the phone's trusted certificates to Alpine's and retries, then falls back to http (package
  signatures are still checked). Reported in [#28](https://github.com/mecheri-abdellatif-dz/phone-server/issues/28).
- **USB drives show up in Files:** read-only drives and drives missing from Android's storage list
  are now found and labelled "USB drive". Reported in [#24](https://github.com/mecheri-abdellatif-dz/phone-server/issues/24).
- **Website download links only move once a release is built:** no more "Page not found" while
  the APKs are building. Reported in [#33](https://github.com/mecheri-abdellatif-dz/phone-server/issues/33).

See the [0.9.6.6 release notes](docs/releases/v0.9.6.6-beta.md).

## 0.9.6.5 beta

- **Local AI starts on Android 17:** every model crashed in a restart loop with
  `CANNOT LINK EXECUTABLE "/system/bin/setsid": cannot locate symbol "_ZNSt3__113__hash_memoryEPKvm"`,
  because the AI runtime's library path also reached Android's own `setsid`. It now reaches only
  llama.cpp. Reported in [#27](https://github.com/mecheri-abdellatif-dz/phone-server/issues/27).
- **Deleting an app's library takes a typed confirmation:** removing an app or clearing its data
  with "Also delete everything in the library" ticked now shows the folder and every other app
  that uses it, and needs the word "delete" typed, in the Android app and the web dashboard. The
  server refuses the request without it. Prompted by
  [#25](https://github.com/mecheri-abdellatif-dz/phone-server/issues/25).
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
  [#22](https://github.com/mecheri-abdellatif-dz/phone-server/pull/22).
- **Tailscale now starts on the phones 0.9.6.2 missed:** on some Android 11+ phones Tailscale still
  crashed at startup with `netmon.New: route ip+net: netlinkrib: permission denied`. The fallback
  added in 0.9.6.2 asked Android to open the same kind of network socket that Android blocks, so it
  failed too. It now asks for the address list without that step, the way Android's own
  `getifaddrs` does. If the fallback ever fails, the Tailscale log now shows why instead of only
  the first error. Phones where Tailscale already worked are unaffected. Reported in
  [#17](https://github.com/mecheri-abdellatif-dz/phone-server/issues/17) and
  [#20](https://github.com/mecheri-abdellatif-dz/phone-server/issues/20); fix by
  [@juniormichieletto](https://github.com/juniormichieletto) in
  [#23](https://github.com/mecheri-abdellatif-dz/phone-server/pull/23).
- **Rebuilding native binaries after a patch change** now starts from a clean copy of the cached
  source, so a changed patch no longer clashes with an older one.

See the [0.9.6.4 release notes](docs/releases/v0.9.6.4-beta.md).

## 0.9.6.2 beta

- **Tailscale starts on more phones:** on some Android 11+ phones (reported on Samsung One UI,
  Android 15) the Tailscale module crashed at startup with
  `netmon.New: route ip+net: netlinkrib: permission denied`, because Android blocks the call that
  lists network interfaces. Tailscale now falls back to a call Android still allows. Phones where
  it already worked are unaffected. Reported in
  [#17](https://github.com/mecheri-abdellatif-dz/phone-server/issues/17).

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
  [#15](https://github.com/mecheri-abdellatif-dz/phone-server/issues/15).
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
