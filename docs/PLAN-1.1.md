# Phone Server 1.1–1.2 — plan for control, real HA, navigation and identity

This plan turns the 8 December 2026 report into shippable work. It is grounded in the current
code, not a wish list: every section names the files, APIs and tests that change.

- **Product name:** Phone Server. **Maintainer and author:** Mecheri Abdellatif. One spelling and
  one credit everywhere (Android, dashboard, site, README, notifications,
  About, APK metadata).
- **One release:** **1.1** ships navigation and the design system, Direct Share 2.0, the Phone
  Control Center, real HA with replication and hot migration, AI/MCP with OmniRoute, Dock 2.0 and
  the unified guides. Chosen by the maintainer on 8 December 2026; the phases in §10 keep the work
  reviewable even though it all ships once.
- **Topology:** three phones, automatic failover with a real quorum. Two-phone clusters stay
  manual or use the optional witness; the UI never claims automatic failover it cannot guarantee.

---

## 0. What exists today (verified in the code)

| Area | Current implementation | Gap the report names |
| --- | --- | --- |
| Direct Share | Standalone `direct-share.html` + `direct-share.js` (38 KB), WebRTC data channel, `/api/share` lobby in `DirectShareCore.kt`, LAN scope only | Separate visual language, no queue/resume/fallback, no QR, no folder flow, weak errors |
| Phone control | `phone` view in `dashboard.html`; `Power.kt` + `PowerCore.kt`; open/stop/standby/info; Device Admin card | No device settings, permissions, network/display/sound/storage controls, bulk actions or real app management |
| HA | `Ha.kt` + `HaCore.kt`: per-app primary, 90 s `lastSeen` grace, start/stop only; `Cluster.kt` mTLS peer API and `/api/nodes/<id>/…` forwarding | No heartbeat/lease/quorum, no data replication, no fencing, no hot migration, no stable endpoint |
| Data movement | `AppArchive`, `Backup.kt`, `/api/modules/<id>/export` and `/import`; whole-server backup | Full snapshots only, no incremental/delta, no per-app migration policy |
| Navigation | 24 `data-view` pages, 7 accordion groups, one sidebar shell (plus rail/topbar) | Too many top-level targets, hidden groups, duplicated concepts, no command palette |
| Appearance | 13 skins, tokens in `dashboard.html`, mixed icons | Some skins still named `phoneserver-*`, novelty themes, no density/motion scale, inconsistent icon family |
| AI | Local GGUF catalog + OpenAI-compatible providers, fallback model, chat | No provider presets, no routing policy, no cost/usage view, no OmniRoute |
| MCP | Project tokens, tool catalog, audit log, opencode card | No tool permission matrix, no test console, no per-client limits |
| Dock | `DockScreen.kt`, `DockFaces.kt`, `DockCore.kt`, fixed tile set | Limited tile choice/layout, no editor preview, no HA/cluster media tiles |
| Guides | HTML/JS guides inside `dashboard.html`, English body | Not one schema, no progress, no automatic completion check, not fully localized |

`tests/media-stack.test.cjs` remains POSIX-only and is excluded on Windows.

---

## 1. Principles

1. **One primary action per screen.** Every page header has a title, one sentence of purpose, and
   the single next action.
2. **No duplicate control.** A setting lives in exactly one place; other pages link to it.
3. **Honest Android limits.** If unrooted Android cannot do it, the UI says so and offers the
   deepest available path (Shizuku → Device Owner → system settings).
4. **Data before automation.** HA never claims failover until the follower has a verified copy.
5. **Local-first.** No telemetry, no cloud dependency for the dashboard, AI or HA. OmniRoute is
   opt-in.
6. **Measured performance.** Budgets below are release gates, not aspirations.
7. **Every visible string is translatable** in English, Arabic and PT-BR from the first change.

---

## 2. Target navigation and shell (1.1)

### 2.1 Seven destinations, nested tabs

| Destination | Tabs | Pages absorbed |
| --- | --- | --- |
| **Home** | Overview · Activity · Alerts | overview, jobs/logs summary, update pill |
| **Apps** | Installed · Catalog · Updates · Deployments · Mail | modules, updates, deploys, mail |
| **Data** | Files · Shares · Backups · Databases · Documents | files, direct share, backup, databases, documents |
| **Network** | Status · Domains & DNS · Firewall · Repeater · Wake-on-LAN · Request logs | network, domains, ddns, firewall, repeater, wol, request-logs |
| **Devices** | Phone · Cameras · Cluster & HA · Dock · Desktop & MacroPads | phone, camera, cameras, cluster, dock settings, desktop |
| **AI** | Chat · Models · Providers · Routing · MCP · Automations | ai, mcp, routines |
| **System** | Server · Appearance · Security · Updates · About | settings tabs, updates, about, recovery |

- Domains, Dynamic DNS and the request log become tabs of **Domains & DNS**.
- Terminal and SSH become two tabs of one **Terminal** page under System (not two nav entries).
- Direct Share is **Data → Shares** and also opens from the Files header; it is no longer a
  separate top-level link.
- IPCam and All cameras are **Devices → Cameras** tabs.

### 2.2 Navigation mechanics

- Persistent left rail on desktop (icons + labels), collapsible to icons; remembers group and
  width. Mobile: bottom bar with Home, Apps, Data, Devices, More; the drawer holds everything.
- **Command palette** (`Ctrl/⌘+K` or `/`): pages, modules, apps, settings, actions (“Start
  Jellyfin”, “Create a share”), with recent and pinned. Keyboard-first.
- **Breadcrumbs** on every page and a single primary button in the header.
- **Pinned and recent** pages in the rail; drag to reorder.
- **Deep links preserved:** every old `#hash` maps to its new route with a redirect table in
  `dashboard.html`; the Android app can open either.
- **Contextual subnav** inside pages (tabs) instead of growing the global menu.
- Page transitions are instant: switch visibility and render only the active view.

### 2.3 Performance gates

| Metric | Budget |
| --- | --- |
| First paint on LAN (1440×900, cold cache) | ≤ 300 ms |
| View switch | ≤ 100 ms |
| Main-thread task | ≤ 50 ms |
| Polling requests | only while the tab is visible, one coalesced `/api/overview` every 5 s |
| Module/app lists | virtualized above 50 rows |
| APK | no growth above 2% for the shell work |
| Dashboard HTML/JS | lazy sections; no re-render of an unchanged view |

Implementation: route table `{id, title, icon, tabs, render}`, `showView(id)` renders once and
caches; `AbortController` for stale fetches; `requestIdleCallback` for secondary cards; inline
SVG sprite pruned to used icons.

---

## 3. Design system and identity (1.1)

### 3.1 Tokens

- Spacing on a 4/8 px grid, three radii (`6/10/16`), two elevation levels, one type scale
  (12/13/14/16/20/28), one icon family (24 px, 1.6 px stroke).
- Semantic colours: `accent`, `ok`, `warn`, `bad`, `info`, surfaces, lines. No hardcoded colours
  in components.
- Density: Comfortable / Compact. Font scale 90–125 %. Reduced motion. High contrast.
- States are mandatory: hover, focus-visible, active, disabled, loading (skeleton), empty, error,
  success.

### 3.2 Themes

- **Professional set (default):** Phone Server Light, Dark, OLED, Midnight, Forest, Paper.
- **High contrast:** Light and Dark.
- Remove `phoneserver-*` skin ids; keep old ids as aliases so saved preferences do not break.
- Accent picker (6 colours), not a free colour wheel. Theme preview cards, no dropdown-only.
- Rename novelty skins (`terminal`, `lavender`, `ember`, `nordic`, `solar`, `contrast-*`) as an
  optional “Classic” pack, off by default.

### 3.3 Identity

- Strings: `Phone Server`, `Mecheri Abdellatif` (maintainer and author).
- Apply to: launcher label, notification channel, IPCam, Direct Share, Dock, About, APK
  `applicationLabel`, site metadata/JSON-LD, README, release notes, MCP server name.
- About shows the maintainer credit and links; no “Phone Server” in user-visible copy.
- Add `tests/identity.test.cjs` that rejects user-visible `Phone Server`/`phoneserver` in assets,
  resources and site while allowing internal ids/paths.

---

## 4. Direct Share 2.0 (1.1) — rebuilt, not patched

### 4.1 Product flow

**Step 1 — Select.** Drop zone, file picker, folder picker, paste; list with size and total;
remove/clear; remembered “recent devices”.

**Step 2 — Connect.** Three equivalent paths:
1. **Nearby device** (same LAN): discovered phones/computers, one tap.
2. **Invite code**: 6-digit code + QR link; the other side opens `/share#<code>`.
3. **Link fallback**: upload to the phone and copy a one-time download link.

**Step 3 — Transfer.** Per-file progress, speed, ETA, pause/resume, cancel, retry, SHA-256
verification, “open folder”/download. Works with one or many files and folders (manifest +
relative paths). Clear states for “waiting for the other side”, “connection lost, resuming”,
“rejected”, “disk full”, “file too large”.

### 4.2 Protocol

- Keep the authenticated dashboard session and the cluster mTLS trust; replace the standalone
  lobby with:
  - `POST /api/share/rooms` → `{room, code, hostToken, expiresAt}`
  - `POST /api/share/rooms/{id}/join` `{code}` → guest token
  - `GET /api/share/rooms/{id}/events` (SSE) → join/answer/cancel/leave
  - `POST /api/share/rooms/{id}/signal` → SDP/ICE only, size-limited
  - `POST /api/share/rooms/{id}/fallback` → one-time HTTP upload slot
- WebRTC data channel is the default (P2P, no server storage). If ICE fails after 15 s, offer
  the fallback link explicitly; never silently upload.
- Chunked transfer: 64 KiB chunks, sequence + SHA-256 per chunk, manifest with file hashes.
  Resume from the last acknowledged chunk; store partial state in IndexedDB (browser) and a
  temporary file (phone).
- Limits: 2 GB per file (configurable), 10 GB per room, 4 concurrent rooms, 10-minute room TTL,
  one guest per room, rate limit on join/signal.
- Security: codes are random and single-use, room scoped to LAN or an authenticated session,
  path traversal rejected, filenames sanitized, no directory execution, CSRF header required,
  `Cache-Control: no-store`.

### 4.3 UI

- New view `data-view="shares"` using the dashboard design system, not a second CSS universe.
- Wizard header (1 Select · 2 Connect · 3 Transfer), drop zone, device cards with kind icon,
  QR panel, progress table, activity log, “How it works” guide.
- Mobile-first: one column, large touch targets, share sheet entry from Android (`ACTION_SEND`
  still points to the dashboard Shares view).
- i18n keys under `share.*` in en/ar/pt-BR; RTL verified.

### 4.4 Tests

- `DirectShareCoreTest`: room TTL, wrong code, replay, oversized signal, traversal filenames,
  full/expired rooms, resume indexes.
- `tests/direct-share.test.cjs`: mock `/api/share` flows, SSE order, fallback, UI render,
  progress, errors, RTL.
- Browser E2E in `tools/marketing` with two tabs; phone check of Android share intent.

---

## 5. Phone Control Center (1.1)

### 5.1 One surface, five sections

| Section | Contents | Mechanism |
| --- | --- | --- |
| **Overview** | Battery, temperature, CPU, memory, storage, uptime, charging state, active power profile, quick actions (lock, screenshot) | `/api/phone/overview`, `/api/phone/capabilities`, `Power.status` |
| **Apps** | Search, All/Recent filters, sort by name/use; per-app Open, Stop, Limit, Clear cache, Disable/Enable, Permissions, Notifications, Battery, Storage, Uninstall, App info; bulk selection with Stop/Limit/Clear cache/Disable | `Power.installedApps`, UsageStats, Shizuku `am`/`pm`, `appops` |
| **Permissions** | Usage access, notification access, Shizuku state, Device Admin/Owner, camera/mic, overlay, exact alarm, battery exemption; one-tap request; lock, wipe, password reset | `PhoneControl`, `ShizukuBridge`, `PhoneAdmin` |
| **Device** | Wi-Fi, mobile data, Bluetooth, hotspot, airplane, location, brightness, auto-brightness, rotation, volume, DND, screen timeout, lock, screenshot | Android intents + Shizuku `svc`/`settings`; honest limits |
| **Automation** | Power profiles (Ultimate/Balanced/Saver/Maximum saver), keep-the-server-running, a link to AI Routines for time/charging/network rules | `Power`, AI Routines |

The Admin actions (lock, wipe, password, device owner) live inside **Permissions**. A **What
Android allows** capability matrix on **Overview** lists every action with the mechanism it needs
and a plain reason whenever it is disabled, so nothing is hidden.

### 5.2 Action matrix (what is actually possible)

| Action | No root, no Shizuku | Shizuku | Device Owner |
| --- | --- | --- | --- |
| Open app | Intent / `monkey` (background-start limits) | `monkey -p` | `monkey` |
| Force stop | — (only own app) | `am force-stop` | `am force-stop` |
| Disable/enable | — | `pm disable-user` | `pm disable-user` |
| Clear cache | App info deep link | `pm trim-caches` / `pm clear --cache-only` where supported | same |
| Grant/revoke runtime permission | System settings | `pm grant/revoke`, `appops` | same |
| Uninstall | System dialog | `pm uninstall` | silent `pm uninstall` |
| Wi-Fi/data/Bluetooth | System settings | `svc wifi/data`, `cmd bluetooth_manager` | same |
| Hotspot | System settings | `cmd tethering` (OEM-dependent) | same |
| Brightness/rotation/DND/volume | In-app where allowed | `settings put`, `cmd audio` | same |
| Screenshot/screen record | MediaProjection consent, foreground service | same | same |
| Lock/wipe/password | Device Admin (user-activated) | same | silent |
| Reboot | — | `reboot` (may be denied) | `reboot` |

Every action returns a result and an explanation on failure. Unsupported actions are hidden or
shown disabled with the reason, never silently ignored.

### 5.3 UI

- Overview cards with a compact control center; Apps as a virtualized table/cards with bulk
  selection; Permissions as checklist rows; Device as grouped toggles; Automation as rule cards.
- A “What Android allows” guide panel per section; deep links to the exact system screen.
- All destructive actions require a typed confirmation when they affect another app or the device.

### 5.4 Tests

- `PhoneControlCoreTest`: the capability matrix, bulk-action and package guards, device-value clamping.
- `tests/phone-control.test.cjs`: sections, disabled reasons, bulk actions, confirmations, and mock
  coverage for every new endpoint.
- On-phone: open/stop/disable/permission round-trip with Shizuku; Device Owner on a spare phone.

---

## 6. Real HA, replication and hot migration (1.1)

> **Honesty first:** two phones alone cannot guarantee split-brain-free automatic failover. The
> product must offer a witness (a third phone or a small external endpoint) or require manual
> approval. Quorum is not optional for “real” HA.

### 6.1 Membership, heartbeat and failure detection

- New authenticated `POST /api/cluster/heartbeat` every **5 s** (configurable 2–30 s), carrying
  `{term, epoch, leaseUntil, appliedIndex, apps, load, version}`.
- `Peer.lastSeen` is refreshed only by authenticated heartbeats (not by a status poll).
- Failure detector: after **3 missed beats** or `now - lastSeen > failAfter` (default 30 s,
  configurable 15/30/60/90 s) the peer is `suspect`; after the grace period it is `down`.
- States shown in Cluster UI: `online`, `suspect`, `down`, `draining`, `maintenance`, plus
  round-trip time and last heartbeat age.

### 6.2 Ownership: term, lease, quorum, fencing

- Each HA app has a **term** and a **lease**. The owner is the phone holding the current lease.
- On promotion, the new owner increments the term and writes it to the app's config and to every
  reachable peer; followers reject start/stop commands with a lower term (fencing token).
- Quorum = `floor(n/2)+1` of **healthy** members. `n=2` has no quorum on one failure, so automatic
  failover requires a **witness**:
  - third Phone Server node (recommended), or
  - a small `POST /api/witness` endpoint with a shared secret (optional), or
  - manual approval in the dashboard (safe default for two phones).
- The UI states the mode plainly: “Automatic (3 nodes)”, “Automatic with witness”, “Manual
  (2 nodes)”.
- Clock skew is bounded by using monotonic local time for leases and terms for ordering; the
  witness stores the last term per app, not timestamps.

### 6.3 Replication engine

- Reuse `AppArchive` and the per-app archive roots; add a content-addressed store
  `files/ha/chunks/<sha256>` and a manifest per app:
  `{app, term, snapshotId, files:[{path, size, mtime, mode, sha256}], totalBytes}`.
- **Initial sync:** full snapshot from the primary to each follower, resumable.
- **Incremental sync:** compare manifest, send changed chunks only; default every 15 min (5 min
  minimum), configurable per app. Idle sync never runs on battery below 20 % unless “Ultimate”.
- **Consistency:** per-app hooks in `apps.json`:
  - `quiesce`: e.g. `pg_dump`, `sqlite3 .backup`, `stop service`
  - `resume`: start the service after the copy
  - `verify`: command or HTTP check that must pass before a promotion.
- **Encryption:** peer transport is already mutual TLS; chunk store at rest uses the existing
  app-private storage. Optional archive password for off-phone copies.
- **Retention:** last N snapshots (default 3), size budget, “pin” a snapshot before migration.

### 6.4 Hot migration (“النقل الساخن”)

Migration is per app and data-aware; the user picks a policy:

| Policy | What moves | Downtime | Examples |
| --- | --- | --- | --- |
| **Stateless** | config only | < 2 s | AdGuard config, Caddy, MCP settings |
| **Config + data** | config and app data | stop → sync → start (seconds–minutes) | Gitea, Vaultwarden, Ntfy |
| **Database snapshot** | dump + restore | stop → dump → restore → start | PostgreSQL, MariaDB, Home Assistant DB |
| **Media/library** | path/mount only; no media copy | seconds | Jellyfin, Immich (shared storage or rescan) |
| **Manual** | user script/hook | user-defined | anything unusual |

Hot migration sequence:
1. Preflight: target has the app, matching version, free space, hooks available.
2. Initial sync while the source keeps serving.
3. Quiesce source, final delta sync, verify hashes and `verify` hook.
4. Start on target, acquire lease/term, update the stable endpoint.
5. Keep the source cold for a rollback window (default 10 min), then stop it.
6. Record an audit entry with bytes, duration, RPO/RTO, and result.

### 6.5 Stable endpoint and client reconnection

- Advertise `ha.<cluster>.local` (AdGuard/mDNS) and a tailnet name; the record points to the
  current owner. On failover, update DNS/reverse proxy in the same transaction as the lease.
- If DNS is unavailable, the dashboard shows the owner address and a “reconnect” action; the
  cluster API can proxy to the owner.
- Clients that cache the old address get a short TTL (30 s) and a redirect hint.

### 6.6 HA UI

- Cluster page: members with heartbeat age/RTT, quorum state, witness state, “why this phone
  owns the app”, term, last sync, RPO/RTO, snapshot size, buttons **Sync now**, **Migrate**,
  **Fail over**, **Test failover**, **Rollback**, **Maintenance**.
- Per-app card: primary select, policy, interval, retention, hooks, “verified copy” badge.
- A guided “Make this app highly available” stepper: install on target → sync → verify → arm.
- Logs: a timeline of heartbeats, leases, syncs, promotions and errors.

### 6.7 Tests

- `HaCoreTest`: terms, leases, quorum, witness, split-brain refusal, grace boundaries.
- `HaMigrationCoreTest`: policy selection, manifest diff, resume, verify failure, rollback.
- Node integration: three mock peers with a controllable clock/network; partition, heal,
  duplicate promotion attempt, stale term rejection, delta sync.
- Two-phone device run: pull Wi-Fi, watch suspect/down, failover, restore, primary reclamation,
  data equality; measure RTO and data loss.

---

## 7. AI and MCP (1.1)

### 7.1 AI

- **Providers:** first-class presets for OpenAI, Google Gemini, OpenRouter, **OmniRoute**, and
  “OpenAI-compatible”. Each preset has base URL, auth style, model discovery and a health check.
- **OmniRoute:** self-hosted or hosted OpenAI-compatible endpoint. The card accepts base URL and
  key, discovers `/v1/models`, marks free/paid, and can be used as the fallback router. Optional
  features (smart routing, quota-aware fallback, caching, token compression) are opt-in and
  documented; Phone Server never sends data to a router the user did not add.
- **Routing:** ordered chain `local → provider → router`, per-task overrides (chat, tools,
  summarization), cost/latency preference, local-first toggle, hot-phone fallback (already in
  `AiCore.resolve`).
- **Usage:** requests, tokens in/out, estimated cost, latency, failures per provider; reset per
  month. No content logging by default.
- **Models:** download manager with resume/checksum, RAM fit advice, one active local model,
  benchmarks, delete; show why a model does not fit.
- **UI:** tabs Chat · Models · Providers · Routing · Usage · MCP.

### 7.2 MCP

- Server status, connected clients, last call, error rate.
- **Tool permission matrix:** read/write/destructive per tool, per token, per client; default
  read-only; destructive requires an explicit grant and a confirmation policy.
- **Test console:** pick a tool, edit JSON, run, see the redacted result.
- **Configs:** one-click snippets for Claude Desktop, Cursor, VS Code, opencode, with the real
  tailnet URL and token placeholder.
- **Rate limits and audit filters**; export audit as JSONL.
- **Guides:** “Connect Claude”, “Connect opencode”, “Safe automation”, each with checks.

### 7.3 Tests

- `AiCoreTest`: provider presets, OmniRoute URL validation, routing order, fallback, cost math.
- `McpCoreTest`: permission matrix, token scopes, destructive gating.
- `tests/ai-mcp.test.cjs`: tabs, provider add/edit, routing preview, console, i18n.

---

## 8. Dock 2.0 (1.1)

- **Modes:** Clock, Dashboard, Media, Photo frame; switch by tap or schedule.
- **Tile library:** clock/date, weather (opt-in provider), battery, CPU/memory, storage, server
  state, updates, cluster/HA owner, cameras, now playing, quick actions, notes, photo.
- **Layouts:** 1×1, 2×2, 3×3 grid; drag to reorder; per-tile size; live preview in settings.
- **Comfort:** burn-in shift, dim schedule, proximity/face wake, tap zones, night mode, font
  scale, 12/24 h, seconds on/off, RTL.
- **Performance:** reuse one snapshot every 15 s; no network calls on the dock; pause rendering
  when the screen is off.

Tests: `DockCoreTest` tile selection/layout, `tests/dock.test.cjs` render/preview, on-phone
burn-in and wake check.

---

## 9. Unified guides and onboarding (1.1)

### 9.1 One schema

`GuideCore` reads JSON (assets or `apps.json`) with:

```json
{
  "id": "jellyfin",
  "title": "Jellyfin from zero",
  "why": "Your films and series on the phone.",
  "requires": ["storage", "network"],
  "steps": [
    {"id": "install", "title": "Install", "body": "...", "action": {"label": "Install", "endpoint": "/api/modules/jellyfin/install"},
     "check": {"endpoint": "/api/modules/jellyfin", "expect": "installed"},
     "troubleshoot": "..."}
  ]
}
```

- Rendered as a stepper with progress saved per guide in `Config`.
- Checks run automatically and tick the step; “Skip” and “Start over” are explicit.
- Same component in the dashboard and Android; the module card opens the guide at the first
  unfinished step.
- Localized in en/ar/pt-BR; product names stay Latin.

### 9.2 First-run wizard

Network → dashboard password → storage → install the first app → remote access → backup → HA.
Every step has a check and can be skipped; the Home page shows the remaining steps.

### 9.3 Migration

Convert the existing HTML guides and `docs/guides/*.md` sources into the schema; keep the public
site pages generated from the same content so they cannot drift.

---

## 10. Work breakdown and acceptance

All phases ship in one **1.1** release. Phase A lands first because Phase B's HA screens use the new
shell and tokens; each phase is a reviewable series of commits with its own tests.

### Phase A — interface, control, share, AI (ships in 1.1)

| Work | Files | Acceptance |
| --- | --- | --- |
| Shell, routes, command palette | `dashboard.html`, `dashboard-i18n.js`, new `tests/navigation.test.cjs` | Old hashes redirect; 7 destinations; keyboard palette; budgets met |
| Design system + themes + identity | `dashboard.html`, `res/values*/strings.xml`, `site/**` | No `phoneserver` in visible copy; 6 professional themes; contrast AA |
| Direct Share 2.0 | `direct-share.*` or new `shares` view, `DirectShareCore.kt`, `Dashboard.kt` | Wizard flow, queue/resume, fallback, QR, tests, phone share-intent |
| Phone Control Center | `Power.kt`, `PowerCore.kt`, `dashboard.html`, `AppsActivity.kt` | Six sections, action matrix, honest disabled reasons, on-phone Shizuku round-trip |
| AI/MCP + OmniRoute | `AiCore.kt`, `Ai.kt`, `McpCore.kt`, `dashboard.html` | Provider presets, routing preview, usage, MCP console and permissions |
| Dock 2.0 | `DockCore.kt`, `DockScreen.kt`, `DockFaces.kt`, `DockSettings.kt` | Tile library, layouts, preview, no dock network calls |
| Guides framework + onboarding | new `GuideCore.kt`, assets, dashboard/Android renderers | Schema tests, progress, first-run wizard, 3 languages |

### Phase B — HA engine (ships in the same 1.1)

| Work | Files | Acceptance |
| --- | --- | --- |
| Heartbeat/lease/quorum/witness | `Cluster.kt`, `Ha.kt`, new `HaLeaseCore.kt`, `Dashboard.kt` | Deterministic state-machine tests; UI shows suspect/down and why |
| Replication engine | `HaReplication.kt`, `AppArchive`, `Config`, peer API | Full + delta sync, resume, checksums, retention, battery rules |
| Migration policies + hot migration | `apps.json` `ha` blocks, `HaMigration.kt`, UI | Stateless/config/db/media/manual; preflight, verify, rollback |
| Stable endpoint | AdGuard/DNS/Caddy integration, `Ha.kt` | Owner change updates DNS; clients reconnect; TTL 30 s |
| HA UI + guides + MCP tools | `dashboard.html`, `apps.json`, `Mcp` | Per-app policy, sync/migrate/test, timeline, docs |
| Two-phone/three-node acceptance | device + Node harness | Documented RTO/RPO; no split-brain in partition tests |

### Phase C — polish (still 1.1)

Full Arabic site/guides, accessibility audit, performance regression suite, store-ready metadata,
and any remaining device checks.

---

## 11. Tests and verification

- **JVM:** pure cores for navigation? (no), share state, phone capability, HA lease/migration,
  AI routing, guide schema; `TemporaryFolder` for archives.
- **Node:** dashboard render/actions, mock API parity, route aliases, Direct Share SSE, HA
  simulator with fake clock, i18n parity, identity guard.
- **Android:** compile + unit tests, lint, APK size budget; on-phone Shizuku/Device Owner and
  media/camera.
- **Two-phone HA:** partition, heal, failover, rollback, data equality, measured RTO/RPO.
- **Site:** `node tools/marketing/check-site.mjs`, release-docs, screenshots recaptured.

No claim of “verified” without a device run; the Notes ledger records exactly what was automated.

---

## 12. Risks and mitigations

| Risk | Mitigation |
| --- | --- |
| Scope too large for one release | Two releases; 1.1 ships value first, HA isolated |
| 2-node split brain | Witness or manual mode; never claim automatic quorum with 2 nodes |
| Large app data (Immich/Jellyfin) | Media policy copies paths, not bytes; configurable budgets |
| Android blocks an action | Capability matrix + disabled reason + system deep link |
| Dashboard regressions from rerouting | Route alias tests and mock render tests for every old hash |
| Theme/icon churn | Tokens first, then skins; visual snapshot review |
| OmniRoute sends data off-phone | Explicit opt-in, local-only default, clear provider card |
| Hot migration data loss | Quiesce + verify hook + checksum + rollback window |

---

## 13. Decisions (8 December 2026)

Accepted by the maintainer:

| # | Decision | Consequence in the plan |
| --- | --- | --- |
| 1 | **Three phones, automatic HA** | Quorum is real: a promotion needs `floor(n/2)+1` healthy members. Two-node clusters fall back to manual or witness and say so in the UI. |
| 2 | **One release (1.1)** | Every phase in §10 ships together; Phase A lands first and Phase B builds on the new shell. No separate 1.2 tag. |
| 3 | **Explicit one-time link fallback** | When ICE fails after 15 s, the transfer offers a clearly labelled one-time upload/download link that expires, and the file is deleted when the room closes. Never a silent upload. |
| 4 | **Calm default plus compact density** | Professional Light, Dark, OLED, Midnight, Forest and Paper themes on one token set, with a Comfortable default and a Compact switch on the same 4/8 px grid. |
| 5 | **OmniRoute as a preset only** | The card ships the OpenAI-compatible preset with `/v1/models` discovery and a health check; the user enters the base URL and key. No endpoint or key is bundled. |

Still needed before those specific screens are finished:

1. **HA apps:** which must migrate data first (Home Assistant, Immich, Gitea, Vaultwarden,
   databases) and which only need a media path. Default until answered: Home Assistant = database
   snapshot, Gitea/Vaultwarden = config + data, Jellyfin/Immich = media path.
2. **Phone control depth:** whether Shizuku is granted on the main phone, and whether a spare phone
   can be reset for Device Owner. Default: Shizuku-assisted with an honest fallback; Device Owner
   stays optional.
3. **Third phone:** which device joins as the third member and whether it stays on power.
