# UI OVERHAUL — REQ-20261221-008 · Phase A (UI0-A): from-zero UI audit & target spec

> **Mapped skills (CAPABILITY_POLICY, COMPLEX_PLANNING / Command):** `spec-driven-development` (target IA + acceptance), `planning-and-task-breakdown` (UI0-A..G phases), `frontend-design-review` / `web-design-guidelines` (IA, order, a11y), `accessibility-engineering` (RTL/LTR, 360/412, touch floors), `documentation-and-adrs` (this spec), `context-engineering` (resume from disk).
> **Mission:** `tsk_537fb97276ae44fa9b84bdce062d227d` — UI0-A strict audit (owner `REQ-20261221-008`: full app UI review/rebuild from zero — remove duplication, order/organize elements and sections, more control, LIVE cluster dashboard, more control from the app UI).
> **Constraints:** docs only, no code; no local builds (GitHub Actions only); sandbox + repo docs commit (my-main, non-force push) only; `main` never touched.
> **Date:** 2026-12-21 · **Base:** `my-main` @ `1e70955` (v1.0.56 fix commit in the sandbox clone).

---

## 1. Method & evidence

Read-only inspection of the sandbox clone at `1e70955`:

| Evidence | Command / file | Result |
|---|---|---|
| Web views | `grep -c '<section data-view=' app/src/main/assets/dashboard.html` | **27** real views (lines 226–1222) + 1 JS template reference (`databases`, line 1294) |
| Nav groups | `dashboard.html:137–200` | 7 groups + **Recent** + footer (`side-foot`) |
| Nav entries | `data-tab` list | 27 page tabs + `pipelines` (sub-tab under `deploys`) |
| Dialogs | `dashboard.html` `<dialog>` | 8: guide, logs, modal, preview, commandPalette, customize, widgetGallery, widgetSettings |
| Overview widgets | `dashboard.html:1653–1702` | 17 widget types; 4 built-in defaults (`health`, `vitals`, `reach`, `services`) |
| Shell CSS | `app/src/main/assets/dashboard.css:59–125` | `.side` sticky 100dvh; `.nav` scroll; mobile drawer `@media (max-width:860px)`; Recent cap only at `dashboard.css:116` |
| Android screens | `app/src/main/java/dev/phoneserver/*Activity*.kt`, `DockScreen.kt` | 9 activities + DockScreen, 5 776 lines total |
| Desktop UI | `desktop/src/ui.html` (31 090 bytes), `desktop/src/ui.rs`, `app.rs` | 3 sections: Camera · Connect your phone · MacroPads |
| Prior map | `phone-work/docs/PRODUCT-MAP.md` | 28 tabs / 8 dialogs / 22 redirects (says 28; actual sections = 27 — corrected below) |

---

## 2. Surface inventory (every screen)

### 2.1 Web dashboard — 27 views in 7 nav groups + Recent (dashboard.html)

| # | View (`data-view`) | Nav group | h1 | Sections (h2) | `data-act` hooks in static HTML |
|---|---|---|---|---|---|
| 1 | `overview` | Apps | Overview | widgets grid (`#ovGrid`), dashboard tabs (`#dashTabs`), tools (`#ovTools`) | 0 (dynamic) |
| 2 | `modules` | Apps | Modules | Built-in · Apps | 1 |
| 3 | `deploys` | Apps | Deployments | (cards + recent runs + pipelines sub-tab) | 1 |
| 4 | `mail` | Apps | Mail | — | 0 |
| 5 | `shares` | Storage | Direct Share | Select files & folders | 0 |
| 6 | `files` | Storage | Files | — | 3 |
| 7 | `databases` | Storage | Databases | — | 0 |
| 8 | `documents` | Storage | Documents | — | 1 |
| 9 | `network` | Network | Network | This phone's network · Network scan · Tools | 3 |
| 10 | `domains` | Network | Domains | — | 1 |
| 11 | `ddns` | Network | Dynamic DNS | — | 1 |
| 12 | `firewall` | Network | Firewall | Presets · What this protects · Safe starting points · Rules · Other ports | 7 |
| 13 | `repeater` | Network | Wi-Fi repeater | — | 0 |
| 14 | `wol` | Network | Wake on LAN | — | 1 |
| 15 | `request-logs` | Network | Request logs | — | 7 |
| 16 | `phone` | Devices | Phone control | This phone · What Android allows · Run a shell command · Apps on this phone · Guided tour · Permissions & access · Optional access · Device settings | 2 |
| 17 | `camera` | Devices | IPCam | Camera settings · Capture storage · Microphone · Announce · Saved captures | 1 |
| 18 | `cameras` | Devices | All cameras | Latest captures | 0 |
| 19 | `devices` | Devices | Devices | devices list · cluster health · consensus · join requests · edition · Nearby devices · Wake listener · Control center · Where apps run · HA · network tools · timeline | 8 |
| 20 | `desktop` | Devices | Desktop & MacroPads | Your computers · MacroPads deck | 1 |
| 21 | `ai` | AI & automation | AI | Routines · Briefs · On this phone · Models · Cloud services · Usage & Cost · Per Provider · Use from other apps | 17 |
| 22 | `mcp` | AI & automation | MCP | Server addresses · Token · Connect a client · Tokens · MCP accounts · Trusted MCP gateway · Tool permissions · Test a tool | 10 |
| 23 | `ssh` | System | Terminal & SSH | SSH keys · Sessions · History | 10 |
| 24 | `updates` | System | Updates | Server card · module updates · Force update | 3 |
| 25 | `settings` | System | Settings | SSH & DNS · Dashboard password · LAN DNS forwarding · Protected services · Notification policies · This server · About · Appearance | 14 |
| 26 | `vault` | System | Credential Vault | Stored Credentials | 2 |
| 27 | `diagnostics` | System | Diagnostics | live sections (services, Tailscale, storage, updater, permissions) | 1 |

**Shell elements (always present):** brand + sidebar toggle (`dashboard.html:137`), 7 collapsible nav groups (`.ng`), `.nav-more` scroll chevron, Recent block (`dashboard.html:184–187`), `.side-foot` (update pill, device string, theme button, logout, language picker, signature), dock (`#dock`, line 1275), mobile bar (`#mobileBar`, line 1277), command palette, customize dialog, 8 dialogs, 22 legacy redirects (`REDIRECTS`, line 2154).

**Nav group memberships (as rendered):**
- **Apps**: Modules · Deployments · Mail (Overview is the standalone first entry)
- **Storage**: Shares · Files · Databases · Documents
- **Network**: Network · Domains · Dynamic DNS · Firewall · Wi-Fi repeater · Wake on LAN · Request logs
- **Devices**: Phone control · IPCam · All cameras · Devices · Desktop & MacroPads
- **AI & automation**: AI · MCP
- **System**: Terminal & SSH · Updates · Settings · Vault · Diagnostics

### 2.2 Android app — 9 activities + DockScreen (5 776 lines)

| Screen / file | Lines | What it shows today |
|---|---|---|
| `MainActivity.kt` (Overview) | 815 | Vitals gauges (battery, temperature, CPU, memory, storage, network), services group + logs, **Quick actions** tiles (Control panel → webview, Files, AI, Deploys, **Phones in the cluster → ClusterActivity**, Camera), permissions tour link |
| `AppsActivity.kt` | 1 472 | Installed group, Library, search + segment (All/Recently used), update-all banner, **job card**, module cards (state groups: Running/Starting/Needs attention/Stopped) |
| `ClusterActivity.kt` | 588 | Member cards, HA status, edition, join requests, member actions (confirm sheet) |
| `SettingsActivity.kt` | 1 051 | Server prefs, Services & connections, Credential vault, App lock, Backup/restore, About, Updates link |
| `DockScreen.kt` | 713 | Dock tiles: AI, Updates, cluster tile, clock faces, burn-in care |
| `DockActivity.kt` | 171 | Hosts the dock screen |
| `MacroPadActivity.kt` | 459 | MacroPad deck |
| `DashboardActivity.kt` | 292 | WebView wrapper opening `dashboard.html#<view>` |
| `LockActivity.kt` | 134 | PIN/biometric app lock |
| `SaveFileActivity.kt` | 81 | Save-file picker |

### 2.3 Desktop companion (`desktop/src/ui.html`, 31 090 bytes)

- `h1`: "Phone Server DESKTOP"; three sections: **Camera**, **Connect your phone**, **MacroPads**; ids: `connection`, `toggle`, `preview`, `stats`, `groups`, `presetName/savePreset/reset/presets/loadPreset/deletePreset`, `phone/pair/address/code/paired/phoneAddress/unpair`, `allow`, `log`, `notice`.
- Rust side: `ui.rs`, `app.rs`, `controls.rs`, `camera.rs`, `http.rs`, `platform/*`.

---

## 3. Duplication map (every duplicated fact)

| Fact | Duplicated in | Canonical target (after rebuild) | Phase |
|---|---|---|---|
| **Cluster devices list** | Web `devices` view `#devicesList` (`dashboard.html:309`) · `cameras` "All cameras" per-phone cards (`:599`) · Control-center target `<select id="clCtlTarget">` (`:332`) · Android `MainActivity` quick action → `ClusterActivity` · Android `ClusterActivity` member cards · DockScreen cluster tile (`dock_tile_*`) · Overview `cluster` widget (`dashboard.html:1662`) · Overview `health` widget | **One Devices & Cluster section** (web) + one `ClusterActivity` (Android) sharing one member model; quick-action target picker derives from the same list; dock tile is a one-line summary only | UI0-B/C |
| **Module cards** | Web `modules` view · `updates` view module rows (`:675`) · Overview `modules` widget · `apps.json` catalog · Android `AppsActivity` installed + library + update banner | **Apps & Modules section**: catalog + installed modules + updates tab inside one section; Overview widget links to it; Android AppsActivity mirrors the same grouping | UI0-C |
| **Job / activity feeds** | Web `modules` job log · `deploys` "Recent runs" (`:3698`) · `devices` `#clJobs` (`:344`) · notification history (`:5162`) · Android `AppsActivity` job card (`:183`) · Overview widgets (`actions`/`services`) | **One Activity feed** (jobs, deploys, updates, backups, notifications) with filters; job cards are links to the activity entry | UI0-C/E |
| **Devices presence / health summary** | Web `devices` `#clusterHealth` + `#clConsensus` + `#clTimelineBox` · Overview `health` widget · Overview `cluster` widget · Dock strip cluster text · Android Overview quick action label | **Live cluster panel** in Devices & Cluster + one-line summary widget; single data source (`membersJson`/cluster API) with one refresh clock | UI0-D |
| **Nav name collision** | Group "Network" and page "Network" · Group "Devices" and page "Devices" · Group "AI & automation" and page "AI" | Groups become section names; page names never equal the group name (e.g. section **Network** → pages: Overview · Scan · Domains · DDNS · Firewall · Repeater · Wake on LAN · Request logs) | UI0-B |
| **Phone apps** | Web `phone` view "Apps on this phone" (`dashboard.html` phone section) · Android `AppsActivity` library · Android Phone control | One "Phone control" page with tabs: Apps · Permissions · Shell · Device settings; Android AppsActivity is the module catalog, not the phone-app list | UI0-C |
| **Updates status** | Web `updates` page · sidebar update pill (`data-update-pill`, `:187`) · dock update dot · Android Settings → Updates · Overview `updates` widget? (not in catalogue; update pill only) | `updates` becomes a tab inside **Apps & Modules**; the pill is a global shortcut only | UI0-C |
| **Camera views** | Web `camera` (IPCam settings) · `cameras` (all phones) · `cameras` "Latest captures" · `ipcam` Overview widget | **Devices & Cluster → Cameras** tab; captures belong to the camera page, not a cluster list | UI0-C |
| **Vault** | Web `vault` page · Settings → "Credential vault" Android section · Vaultwarden module (different product — not a duplicate) | Vault stays under **System**; Android entry links to the same place | UI0-B |
| **Announce / settings** | Web `camera` Announce section · web `settings` (LAN DNS, SSH & DNS, Protected services, Notification policies, Appearance, About) · Android `SettingsActivity` | Section pages with ordered subsections; no duplicated toggles between Settings and module pages | UI0-C |

---

## 4. Element order problems

1. **Nav order does not match the user's job**: Overview is outside groups; "Apps" group starts with Modules/Deployments/Mail while the catalog is `modules`; "System" mixes Updates, Settings, Vault, Diagnostics (operational pages) with SSH.
2. **Devices group**: "Phone control" (local phone), "IPCam", "All cameras", "Devices" (cluster), "Desktop & MacroPads" — the cluster page is 4th, not first; cameras are split across two entries.
3. **Devices page internals**: the page starts with the device list, then `clusterHealth`, `clConsensus`, `clRequests`, `clEdition`, `clNearby`, `clWake`, `Control center`, `clNetBox`, `clTimelineBox`, `clPlacementBox`, `clHaBox`, `clLeave` — 12 stacked blocks with no priority order; "Where apps run"/"High availability" are hidden until data arrives (layout jump).
4. **Overview**: widgets are user-orderable (good) but the page head has no live status strip; status is buried in the `health` widget.
5. **Updates page**: Server card, module list, Force update — force-update is a destructive escape hatch placed last without separation.
6. **Settings**: 8 sections on one page; "Appearance" is last although it is the most-used; "About" mixed in the middle; no anchor nav.
7. **AI**: 8 sections stacked (Routines, Briefs, On this phone, Models, Cloud services, Usage & Cost, Per Provider, Use from other apps) — no tabs; long scroll on phones.
8. **Phone control**: 8 sections; "Apps on this phone" is 4th; "Device settings" last; shell command card sits before apps.
9. **Android Overview**: quick-actions tiles are a flat 6-tile grid; no cluster/health summary card; services group before quick actions.
10. **Android AppsActivity**: update-all banner and job card render above the installed group, pushing the installed list down on phones.

---

## 5. Missing controls (display-only today)

| Need | Today | Target |
|---|---|---|
| Per-device live stats (CPU/RAM/storage/temperature/uptime) | Not shown in the devices list; only `#clusterHealth` banner and `membersJson` health | **Live cluster panel** with per-device rows (UI0-D) |
| Per-device last-seen + stale indicator | Heartbeat exists (15 s tick) but UI does not show last-seen/age per device | Row shows "last seen 12 s ago" + stale badge |
| Per-device job status | `#clJobs` is placement-only | Per-device active job + last outcome |
| Per-device notifications | Only global notification history | Per-device unread/alert count + presence alert |
| Device actions from the app | Web control center (preview/run) exists; Android `ClusterActivity` has limited member actions | Same action set in app (confirm + audit) — UI0-E |
| Module actions on phone | Web module cards have update/start/stop; Android AppsActivity is mostly read + update | Parity for start/stop/restart/logs (UI0-E) |
| Notification/message/call controls | Not in UI (REQ-004 WIP stashed) | New section with guarded actions (UI0-E, depends on REQ-004) |
| Diagnostics export | Live diagnostics page exists; no export button visible | Export redacted report (UI0-E) |
| Recent pages bounded | Unbounded on desktop (see §9) | Cap + collapse (UI0-B) |
| Command palette coverage | Exists; no device/page action coverage | Palette entries for all sections + actions |

---

## 6. Current cluster display (as-is)

- **Web `devices`** (`dashboard.html:303–358`): `#devicesList` (unified responsive list shipped in v1.0.55, commits `6d30e45`/`b6a664d`), `#clusterHealth` banner (`clusterHealthBanner`, `:4112`), `#clConsensus`, `#clRequests`, `#clEdition`, `#clNearby` (discoverable/accept joins), `#clWake`, Control center (`#clCtlTarget`/`#clCtlAction`/preview/run, `:332–335`), `#clNetBox`, `#clTimelineBox` (lease timeline), `#clPlacementBox` (apps per phone), `#clHaBox` (HA), Leave cluster.
- **Web Overview**: `cluster` widget ("Your other phones at a glance", `:1662`), `health` widget (online banner + attention summary).
- **Web Dock strip**: cluster size + HA leader text.
- **Android `ClusterActivity`** (588 lines): member cards, HA, edition, join requests, confirm sheet for actions.
- **Data**: `membersJson` / `/api/nodes/<id>/…` via pinned mTLS; 15 s heartbeat tick (`Cluster.presenceTick()`), presence events `cluster.member.online/offline/degraded`.
- **Gap**: no per-device CPU/RAM/storage/jobs/notifications panel, no last-seen age, no stale rule, no refresh cadence visible to the user.

---

## 7. Target IA — 7 top-level sections (≤7)

| # | Section | Pages (tabs) inside | First screen |
|---|---|---|---|
| **1** | **Overview** | Home dashboard (widgets, live status strip) | Status strip + widgets |
| **2** | **Devices & Cluster** | Devices (live cluster) · Cameras · Phone control · Desktop & MacroPads | Live cluster panel |
| **3** | **Apps & Modules** | Catalog · Installed · Updates · Deployments · Mail | Installed modules + updates badge |
| **4** | **Storage** | Files · Shares · Databases · Documents | Files |
| **5** | **Network** | Overview · Scan · Domains · DDNS · Firewall · Repeater · Wake on LAN · Request logs | Network overview |
| **6** | **AI & Automation** | AI · MCP | AI status + models |
| **7** | **System** | Settings · Terminal & SSH · Vault · Diagnostics | Settings (with tabs) |

Rules: page names never equal their section name; every old hash redirects (22 existing `REDIRECTS` stay); mobile drawer shows the same 7 sections; Android screens mirror the same names (Overview, Devices & Cluster, Apps & Modules, Settings, …).

### 7.1 Per-section order (top → bottom)

1. **Overview**: page head (title + server state pill) → live status strip (server, cluster online N/M, updates, jobs running) → widgets (built-in first: health, vitals, reach, services) → quick actions.
2. **Devices & Cluster**: page head (Add phone, How failover works) → **live cluster table/cards** (self first, then leader, then online, then stale/offline) → control center (target + action + preview + run) → HA / consensus / lease timeline → placement ("Where apps run") → nearby devices + wake listener → leave cluster. Tabs: Devices · Cameras · Phone control · Desktop.
3. **Apps & Modules**: page head (Check updates, Update all) → installed modules (running → starting → needs attention → stopped) → updates available → catalog (search + category) → deployments tab → mail tab.
4. **Storage**: Files first (root picker, upload, search), then Shares, Databases, Documents as tabs.
5. **Network**: overview cards (addresses, ports, tailscale state) → scan → tools → domains/DDNS/firewall/repeater/wol/request-logs tabs.
6. **AI & Automation**: AI status + models → providers → usage/cost → routines/briefs → MCP tab.
7. **System**: Settings tabs (Server · Appearance · Services & connections · Notification policies · Backup/restore · About) → Terminal & SSH → Vault → Diagnostics.

---

## 8. Control inventory (display-only vs actionable)

| Section | Actionable (today) | Display-only (to add/upgrade) |
|---|---|---|
| Overview | theme, logout, customize, widget edit/add, quick actions | live status strip, cluster summary |
| Devices & Cluster | addPhone, nearbySet, wakeSet, clCtlPreview, clCtlRun, leaveCluster, guide(ha), member actions | per-device stats, last-seen, per-device jobs/notifications, device action parity on Android |
| Apps & Modules | update one/all, check updates, module open/settings/logs (via cards), deploys actions | start/stop/restart parity on Android, module health |
| Storage | upload, new folder, download, delete, share actions | quotas, usage per root |
| Network | scan, firewall rule add/del, wol wake, ddns save, request-logs actions | per-device network state |
| AI & Automation | provider add/check, model use/delete, routine run, MCP token create/revoke, tool test | usage trend, per-model latency |
| System | settings save, ssh key/session actions, vault add/reveal/delete, diagnostics refresh | diagnostics export, backup schedule |

---

## 9. Sidebar Recent overlap defect (`tsk_b29e495e16e04315864b7bcb0954c4fa`)

- **Defect:** the Recent block (`dashboard.html:184–187`, `.ng[data-group="recent"]`) lives **outside** the scrollable `.nav` container (`dashboard.css:80`) and is **not height-bounded on desktop** — only the mobile drawer caps it (`dashboard.css:116`: `max-height:34dvh; overflow-y:auto` under `@media (max-width:860px)`). With many recent pages `renderRecentPages()` (`dashboard.html:2141`) appends every entry unbounded, so the block grows, pushes the footer and can overlap/cover nav items and consume too much height (task: "P0 sidebar: Recent items overlap/cover other nav items and consume too much height").
- **Fix ownership:** **UI0-B (one shell)** — move Recent inside the bounded nav flow, cap items (≤5, with "show more" or collapse), apply the bound on **all** breakpoints, hide when empty, add a regression test in the mobile-dashboard/dashboard-redesign suites. **Confirmed: fixed in Phase B.**

---

## 10. Live-cluster view spec (UI0-D)

**One data source, one clock:** `GET /api/cluster/members` (existing `membersJson`) + per-node `/api/overview` forwarded via pinned mTLS. Poll every **5 s** while the Devices & Cluster page is visible; background poll stops when hidden.

| Column | Source | Display |
|---|---|---|
| Device identity | member id, name, fingerprint (short), role (leader/follower) | name + role chip + fingerprint tooltip |
| Presence | heartbeat age (`presenceTick` 15 s; 3 misses = offline) | Online · Degraded · Offline · Unknown |
| Last seen | timestamp of last successful heartbeat | "last seen 12 s ago" (relative, updates every 5 s) |
| Health | `membersJson` health + `/api/overview` state | OK / Warn / Bad chip |
| CPU % | overview `cpu` | % + mini sparkline |
| RAM | overview `memory` used/total | used / total + % |
| Storage | overview `storage` used/free | used / free + % |
| Uptime / temperature / battery | overview `uptime`, `temperature`, `battery` | compact values |
| Jobs | active job (name, progress %) + last outcome | job chip with progress; link to Activity |
| Notifications | unread count + latest severity + last presence alert | badge + one-line latest |

**Refresh & stale rules:**
- Fresh: heartbeat age ≤ 30 s → live values, normal styling.
- Stale: 30 s < age ≤ 90 s → greyed values, "stale · last seen Xs ago" badge, values kept but marked; no actions that assume live state without a confirm.
- Offline: age > 90 s or 3 missed probes → "Offline · last seen Xm ago"; hide live gauges, show last-known with timestamp.
- Unknown/never seen: never alerted (existing `ClusterNotifyCore` rule); show "Not seen yet".
- Errors: per-device `runCatching`-style isolation — one failed node shows an error cell, never blocks the list.
- Accessibility: `aria-live="polite"` on the list, labels for every value, 44 px touch targets on mobile.

---

## 11. Tokens & one-shell spec (UI0-B/F)

- **Single token source:** `design/tokens.json` (6 themes × 26 roles) → generates Android `UiTokens`/`Palette`, web CSS skins (13), desktop `:root`; `scripts/contrast-gate.cjs` in CI (normal ≥ 4.5, large/UI ≥ 3.0, `on*` pairing).
- **One shell:** one sidebar/rail/drawer component; 5 page archetypes (Dashboard, List, Detail, Settings, Wizard); no inline `style=` on migrated pages; nav = the 7 sections in §7; Recent bounded (≤5) inside nav; one command palette; one breadcrumb.
- **RTL + LTR:** logical CSS properties only (`padding-inline-start`, `inset-inline-start`); `dir="rtl"` tested for every section; no physical left/right spacing.
- **360 / 412 px:** no horizontal overflow (`overflow-x: clip`), touch floor 44 px, tables wrapped in scroll containers, safe-area insets on drawer and footer, bottom bar not covering content.
- **i18n:** EN / AR / PT-BR parity for every new string (`tx()` on web, `strings.xml` on Android).
- **A11y:** focus visible, aria labels on icon buttons, dialogs `dvh` with internal scroll, reduced-motion respected.

---

## 12. Phased acceptance checklist (UI0-A..G)

| Phase | Task | Acceptance (evidence required) |
|---|---|---|
| **UI0-A** | `tsk_537fb97276ae44fa9b84bdce062d227d` — this audit/spec | This doc delivered; inventory counts match grep (27 views, 7 groups + Recent, 9 activities + DockScreen, desktop 3 sections); duplication map, target IA, controls, live-cluster spec, tokens/shell spec, screenshot matrix present |
| **UI0-B** | `tsk_fa361b5d010b46bd8db103a7ce823e7e` — one shell | 7-section nav shipped; duplicate nav entries removed; Recent bounded ≤5 on all breakpoints (tsk_b29e495e fixed); single devices entry; old hashes redirect; tests updated; screenshots 360/412/1280 LTR+RTL |
| **UI0-C** | `tsk_197f24f7c5854e0d92bdfac8b4da7d13` — section pages | Overview, Devices/Cluster, Modules, Notifications, Messages, Calls, Activity, Diagnostics, Settings rebuilt to §7 order; no duplicated facts (§3 table all canonical); mock parity + render tests |
| **UI0-D** | `tsk_6835046d8d5a421bac34d584bd4aa3a3` — live cluster dashboard | Every column in §10 present per device; refresh 5 s; stale/offline rules implemented; one failed node isolated; aria-live; device check on phone pair |
| **UI0-E** | `tsk_4b68cadc95954d95ab24ce5aa159b1a0` — in-app control expansion | Actions for modules, devices, notifications/messages/calls, updates; confirm dialog for destructive actions; audit entry; Android parity; guarded permission flows |
| **UI0-F** | `tsk_9804613e9266407e9dd06e28f122b12a` — quality gate | Responsive/RTL/i18n/a11y checks in CI; screenshot matrix (§13) baseline committed; diffs beyond threshold fail; zero console errors |
| **UI0-G** | `tsk_d4e752de596942bbbe0d7b285dbb9847` — review + release | Independent verification of dedup/IA/live/control acceptance; CI green; release notes list the overhaul; owner device check |

---

## 13. Screenshot matrix (UI0-F baseline)

Pages: Overview · Devices & Cluster · Apps & Modules · Storage · Network · AI & Automation · System (7) × viewports: **360**, **412**, **1280** × direction: **LTR**, **RTL** × themes: **dark**, **light** (add **oled** if shipped) = 7 × 3 × 2 × 2 = **84** baseline shots (plus phone-app shots: Overview, Apps, Cluster, Settings at 360/412 × dark/light = 16; desktop: 3 sections × 1 = 3).

Naming: `<page>-<width>-<dir>-<theme>.png` (e.g. `devices-cluster-360-rtl-dark.png`).

---

## 14. Evidence trail

- `app/src/main/assets/dashboard.html` — 27 `<section data-view>` (lines 226–1222), nav 137–200, Recent 184–187, devices 303–358, overview 606–611, widgets 1653–1702, `renderRecentPages` 2141, `REDIRECTS` 2154, `clusterHealthBanner` 4112, `renderDevices` 4263, `renderCluster` 4330.
- `app/src/main/assets/dashboard.css` — `.side` 59, `.nav` 80, mobile `@media (max-width:860px)` 101–125, Recent cap 116–117.
- Android: `MainActivity.kt` 815, `AppsActivity.kt` 1472, `ClusterActivity.kt` 588, `SettingsActivity.kt` 1051, `DockScreen.kt` 713, `DockActivity.kt` 171, `MacroPadActivity.kt` 459, `DashboardActivity.kt` 292, `LockActivity.kt` 134, `SaveFileActivity.kt` 81.
- `desktop/src/ui.html` — 31 090 bytes; sections Camera, Connect your phone, MacroPads.
- `phone-work/docs/PRODUCT-MAP.md` — prior surface map (28 tabs claimed; actual 27 views — corrected here).
- GAPGS DB: `tsk_b29e495e16e04315864b7bcb0954c4fa` (P0 sidebar Recent), UI0-B..G tasks BLOCKED.

**Status:** UI0-A COMPLETE — audit + spec delivered, no code changed. **Next:** UI0-B one shell (fixes tsk_b29e495e) once dispatched.
