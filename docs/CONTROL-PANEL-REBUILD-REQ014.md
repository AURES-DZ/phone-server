# CONTROL PANEL REBUILD — REQ-20261221-014 · Phase CP-R1 (study & target spec, docs only)

> **Skills applied explicitly (CAPABILITY_POLICY, COMPLEX_PLANNING / Command):** `frontend-design-review` (three quality pillars + creative direction), `web-design-guidelines` (navigation, forms, focus, touch targets), `accessibility-engineering` (WCAG 2.2 AA, keyboard, aria-live, 24/44 px), `spec-driven-development` (target spec + measurable acceptance), `planning-and-task-breakdown` (CP-R2…R5 with dependencies), `image-ui-analysis` (visual analysis of rendered screenshots + DOM/CSS; **not an installed skill package in this session**, so the visual pass was done from the live DOM/CSS and the existing screenshot matrix — flagged honestly, no screenshot tool was run).
> **Mission:** `REQ-20261221-014` / `tsk_82201ed7c9db450ca8a87300bacadb46` — the control panel is disorganized, many features are hidden or never listed, and the sidebar is bad. Rebuild comprehensively with a distinctive design, shipping in **v1.0.58**.
> **Inputs read:** `docs/DASHBOARD-REFACTOR-REQ012.md` §1 route inventory / §4 missing controls · `docs/UI-OVERHAUL-REQ008.md` §7 target IA / §10 live-cluster spec · current `app/src/main/assets/dashboard.html` on `my-main` (`4256a19`, 12,132 lines) · `Dashboard.kt` (3,984 lines).
> **Baseline:** **28** `data-view` page sections (29 tags; `databases` appears twice, once in a template comment), **28** real nav page entries (29 `data-tab` matches including the commented Pipelines entry; 4 entries conditionally hidden), **9** nav groups (8 section groups + Recent), **337 unique `data-act` controls / 437 instances**, 12 tablists, 8 dialogs.

---

## 1. Feature census — backend capability vs visible control

Every feature group from the DASH-R1 route inventory, its UI surface, and its real state. "Hidden" = implemented but no reachable control; "Buried" = reachable only deep inside another page; "Gated" = nav entry hidden until a module/capability is on; "Unavailable" = no backend capability (honest).

| # | Feature group | Backend routes (DASH-R1) | Visible surface today | State | Evidence |
|---|---|---|---|---|---|
| 1 | Overview / widget dashboard | `GET /status`, `/overview`, `/metrics` | `#overview` (dashboard.html:650) | Visible | widgets + dash tabs |
| 2 | Vitals/status cards | `GET /status` (3 s cache) | Overview + device cards | Visible | — |
| 3 | Modules catalog & lifecycle | `GET /modules`, `POST /modules/<id>/{install,update,remove,clear,enable,disable,sleep,wake,move}`, `/modules/{check-updates,update-all}`, `/modules/<id>/{connection,db-test,export,import,open}` | `#modules` (Built-in + Apps) | Visible | 1 page; lifecycle actions in card menu |
| 4 | **Bottleneck telemetry** | `GET /telemetry/fingerprints`, `/telemetry/fingerprint/<id>`, `/telemetry/alerts` | **inside `#modules` page** (`id="telemetryBox"`, line 709) | **Buried** | not in nav, not in palette actions |
| 5 | Deployments | `/deploys*`, `/deploys/<id>/{redeploy,restart,config,token,runs,settings,pipeline,move}` | `#deploys` | Visible | — |
| 6 | **Pipelines** | `#pipelines` tab inside a deployment | **nav entry commented out** (`dashboard.html:157`) | **Buried** | reachable only via `#deploys/<id>/pipelines` |
| 7 | Updates | `/update*` (`install`, `apply`, `upload`, `prefs`), `/modules/check-updates`, `/modules/update-all` | `#updates` | Visible | — |
| 8 | **Silent Shizuku update install** | `POST /update/install/shizuku` | **no UI caller** (0 refs) | **Hidden** | only normal install/apply/upload wired |
| 9 | Backup & restore | `/backup/*` (`prepare,status,file,save,restore,sql-import`) | Settings → Backup tab (`data-settings-tab="backup"`, line 737) | **Buried** | 4th-level tab inside Settings |
| 10 | **Emergency & recovery** | `/emergency/*` (`safe-mode`, `reset-ui`, `snapshot`, `restore-settings`, `update-latest`) | Settings → Recovery tab | **Buried** | critical page behind a settings tab |
| 11 | Settings | `GET/POST /settings`, `GET /settings/all`, **`POST /settings/section`** | Settings 4 tabs | Visible | **`settings/section` has no UI caller** (dead API) |
| 12 | Phone device control | `POST /phone/device/{wifi,mobile-data,bluetooth,hotspot,airplane,location,brightness,auto-brightness,rotation,volume,dnd,screen-timeout,lock,screenshot}` | `#phone` | Visible | 14 actions |
| 13 | Phone permissions tour | `GET /phone/permissions`, `POST /phone/permissions/request` | `#phone` | Visible | — |
| 14 | Apps on this phone | `GET /phone/apps`, `POST /phone/apps/{bulk,limit,open,stop,clear-cache,enable,disable,info,notifications,battery,storage,uninstall,permissions}` | `#phone` | Visible | — |
| 15 | Notification inbox | `/notifications*` | `#phone` → Notifications | Visible | new device-control section |
| 16 | Call log | `GET /phone/calllog` | `#phone` → Call log | Visible | — |
| 17 | Place a call | `POST /phone/call` | `#phone` → Call a number | Visible | confirm gated |
| 18 | Messages + SMS | `/phone/messages`, `POST /phone/sms` | `#phone` → Messages / Send SMS | Visible | — |
| 19 | **Telephony placement & audit** | `/phone/telephony/{status,permissions,placement,audit}` | **`placement` and `audit` have 0 UI callers** | **Hidden** | server capability without a surface |
| 20 | Shizuku bridge | `/shizuku`, `/shizuku/grant`, `/shizuku/open` | `#phone` → Shizuku card | Visible | — |
| 21 | Device administrator | `/phone/admin` (lock / erase / reset password) | `#phone` → Device settings (buried) | **Buried** | destructive controls deep in page |
| 22 | Agent folder | `/developer/folder`, `/developer/access` | Phone/MCP pages | Visible | — |
| 23 | Shell runner | `/phone/shell` | `#phone` → Run a shell command | Visible | — |
| 24 | **Server restart** | `POST /server/restart` | **no UI caller** (0 refs) | **Hidden** | only reachable via MCP/cluster quick action |
| 25 | Cluster live devices | `GET /cluster` | **two surfaces**: `#cluster` (line 337, `#clusterLiveBox` line 343) **and** `#devices` (line 346, `#devicesList` line 352) | **Duplicate** | UI0-B promised one canonical list |
| 26 | Cluster control center | `/cluster/{commands,exec}`, `nearby/pair/edition/leave/name/requests/members` | `#devices` control center | Visible | 15-action allowlist |
| 27 | **Cluster update rollout** | `POST /cluster/update-rollout` | **no UI caller** (0 refs) | **Hidden** | fleet update not exposed |
| 28 | HA status | `GET /ha`, `/ha/endpoint` | `#devices` → High availability | Visible | — |
| 29 | **HA analysis / recommendation / replication state** | `/ha/analyze`, `/ha/recommend`, `/ha/replication?app=` | **0 UI callers** | **Hidden** | server-only |
| 30 | Wake listener / wake a peer | `/wake-listener`, `POST /wake/send` | `#devices` → Wake listener + Wake up action | Visible | below fold |
| 31 | Cameras | `/camera*` (9 actions) | `#camera` | **Gated** | nav hidden until `cameraEnabled` (line 148) |
| 32 | All cameras | cluster camera wall | `#cameras` | **Gated** | nav hidden until cluster members exist |
| 33 | Network tools | `/network` | `#network` | **Gated** | nav hidden until networking enabled (line 166); redirects to `#modules` |
| 34 | DNS forwarding | `/dns-forward/{status,enable,config}` | Settings → SSH & DNS | Visible | — |
| 35 | Domains / service names | `/domains*`, `/domains/services` | `#domains` | Visible | — |
| 36 | Firewall | `/firewall*` | `#firewall` | Visible | presets/rules/simulation |
| 37 | Dynamic DNS | `/ddns*` | `#ddns` | Visible | — |
| 38 | Request logs | `#request-logs` page | `#request-logs` | Visible (buried last in Network) | — |
| 39 | Wi-Fi repeater | `/repeater*` | `#repeater` | Visible | — |
| 40 | Wake on LAN | `/wol*` | `#wol` | **Gated** | nav hidden until `wolEnabled` (line 171) |
| 41 | Files & transfers | `/files*`, `/files/transfers` | `#files` | Visible | — |
| 42 | Direct Share | `/shares*`, `/share` | `#shares` | Visible | — |
| 43 | Databases | `/db*`, `/databases/presets` | `#databases` | Visible | schema/SQL console |
| 44 | Documents | `/docs*` | `#documents` | Visible | — |
| 45 | Terminal & SSH | `/ssh*`, `/terminal` | `#ssh` | Visible | — |
| 46 | Credential vault | `/vault*` | `#vault` | Visible | — |
| 47 | Diagnostics | `GET /diagnostics` | `#diagnostics` | Visible (buried last in System) | 13 actions |
| 48 | AI providers/routines/models | `/ai*` | `#ai` | Visible | 8 sections |
| 49 | MCP | `/mcp*` | `#mcp` | Visible | 10 sections |
| 50 | OpenCode | `/opencode*` | `#ai` → OpenCode card | Visible | — |
| 51 | Alerts inbox/sources | `/alerts/*` | AI/notifications area | Visible | — |
| 52 | Notification policies | `/notify-policies` | Settings → Notification policies | **Buried** | inside Settings |
| 53 | Protected services | `/services-protection`, `PUT` | Settings → Protected services | **Buried** | inside Settings |
| 54 | Service actions | `/services/<name>/{logs,restart,start,stop}` | Services rows | Visible | — |
| 55 | Prometheus metrics | `GET /metrics` | **no UI** (scrape endpoint) | **Integration** | should be listed in the feature index as external |
| 56 | **SSO / OIDC / SAML** | **none** | none | **Unavailable** | verified: no route, no UI, no config |

**Hidden / unlisted feature shortlist (top 10 for the report):**
1. `POST /api/server/restart` — no control anywhere.
2. `POST /api/cluster/update-rollout` — fleet update invisible.
3. `GET /api/ha/analyze` + `/ha/recommend` — HA advisor invisible.
4. `GET /api/ha/replication` — per-app replication state invisible.
5. `POST /api/phone/telephony/placement` + `GET /audit` — telephony placement/audit invisible.
6. `POST /api/update/install/shizuku` — silent Shizuku install invisible.
7. Pipelines — nav entry commented out (`dashboard.html:157`), only a deployments tab.
8. Bottleneck telemetry — buried inside Modules (line 709), absent from nav and palette.
9. Emergency & recovery — 4th Settings tab (line 737), critical page behind a tab.
10. `POST /api/settings/section` — a whole settings-save API with no caller.
11. (extra) Prometheus `/metrics` — no entry at all; belongs in the feature index as an integration.
12. (extra) Device-admin erase/password reset and Wake listener — buried deep in Phone/Devices pages.

---

## 2. Sidebar audit

### 2.1 Current structure (evidence: `dashboard.html:137–200`)

| Group | Type | Pages | Notes |
|---|---|---|---|
| `overview` | solo link | overview | 1 item |
| **`cluster`** | **solo link** | **cluster** | **new standalone live-cluster page; duplicates "Devices & Cluster" and its device list** (line 143) |
| `devices` | collapsible | phone, camera*, cameras*, devices, desktop | *camera/cameras hidden until enabled |
| `apps` | collapsible | modules, deploys, mail | pipelines nav entry **commented out** (line 157) |
| `data` | collapsible | shares, files, databases, documents | labelled "Storage" |
| `network` | collapsible | network*, domains, ddns, firewall, repeater, wol*, request-logs | *network hidden until enabled; wol hidden until enabled |
| `intelligence` | collapsible | ai, mcp | labelled "AI & Automation" |
| `system` | collapsible | ssh, updates, settings, vault, diagnostics | 5 items; Diagnostics last |
| `recent` | solo | — | bounded Recent block |

**Counts:** 9 groups (8 section groups + Recent) — **exceeds the ≤7 target**; 29 page entries; 2 levels in the nav (group → page), then page-internal tabs/sections add a third level (Settings 4 tabs; Deployments tabs; AI 8 sections; MCP 10; Phone 13).

### 2.2 Defects

| ID | Defect | Evidence | Impact at 360/412 |
|---|---|---|---|
| S-1 | **"Cluster" duplicates "Devices & Cluster"** and shows a second devices list | `data-group="cluster"` (line 143), `#clusterLiveBox` (343) vs `#devicesList` (352) | two destinations, two lists, inconsistent live state |
| S-2 | **9 top-level groups** (target ≤7) | nav block lines 137–200 | drawer needs scroll before any page |
| S-3 | **Conditional hiding without discovery** — IPCam, All cameras, Network, Wake on LAN vanish entirely | `syncCameraNavigation` (`data-camera-nav`, `data-wol-nav`), `renderNetwork` (`data-network-nav`), `data-wall-nav` | users cannot learn the feature exists; no "enable" CTA in nav |
| S-4 | **Pipelines unreachable from nav** | commented nav entry line 157 | pipeline feature effectively invisible |
| S-5 | **Pipeline/telemetry/HA/emergency buried** | Modules telemetry line 709; Settings tab line 737; no HA analyze/replication UI | owner reports "many features hidden or never listed" |
| S-6 | **No feature index** — no page listing all capabilities | search: no "all features"/feature index | discovery depends on memorising the tree |
| S-7 | **Command palette indexes only visible nav links + 7 fixed actions + layouts/themes** | `drawCommands()` line 1950: `$$('.nav [data-tab]').filter(a => !a.classList.contains('hidden'))` | hidden pages, tabs, and most of the 337 actions are not searchable |
| S-8 | **Settings tabs hide 10 areas** (protected services, notify policies, LAN DNS, emergency…) | `data-settings-tab` (line 737) | no breadcrumb/sub-nav to individual settings areas |
| S-9 | Group labels vs page names still collide ("Network" group + "Network overview" page; "AI & Automation" group + "AI" page) | nav lines 165, 174 | mild confusion, fixed by naming rule |
| S-10 | **Recent** exists but **no "pinned" or "feature index"** entry; hidden pages also absent from Recent if never visited | lines 184–187 | no path back to a discovered-but-buried feature |
| S-11 | Deep links exist for several pages (`#deploys/<id>/pipelines`, `#settings/<tab>`) but are not surfaced in the UI | redirect/route code | shareable URLs exist without a UI entry point |

---

## 3. Target IA (≤7 sections) + navigation model

| # | Section | Pages | First screen |
|---|---|---|---|
| **1** | **Overview** | Home | status strip + widgets |
| **2** | **Devices & Cluster** | **Live cluster** (merged `#cluster` + `#devices`) · Phones/Nearby · Control center · Cameras · All cameras · Phone control · Desktop & MacroPads | one live devices table |
| **3** | **Apps & Modules** | Installed · Catalog · **Updates** · Deployments (with **Pipelines** tab) · Mail | installed + update badge |
| **4** | **Storage** | Files · Shares · Databases · Documents | Files |
| **5** | **Network** | Overview · Scan · Domains · DDNS · Firewall · Repeater · Wake on LAN · Request logs | addresses + health |
| **6** | **AI & Automation** | AI · MCP · OpenCode | AI status + models |
| **7** | **System** | Settings (with **visible sub-nav**) · Terminal & SSH · Vault · Diagnostics (+ telemetry) · Backup & restore · Emergency & recovery | Settings |

**Navigation rules**
- **No page name equals its section name**; Cluster is not a top-level entry.
- **Feature index page** `#features`: one searchable table of every capability (from the exposure matrix) with section, state chip, and a deep link; reachable from the sidebar footer and the palette.
- **Command palette** indexes: all 7 sections, all pages (including gated ones, marked "Enable …"), all page tabs (Settings/Deployments/AI/MCP), the top 40 actions, layouts/themes, and deep links — not just visible nav links.
- **Breadcrumbs** on every page: `Section › Page › Tab` with the current item non-link.
- **Pinned + Recent**: bounded (≤5 visible, ordered, collapse; already bounded in UI0-B), plus an explicit **"All features"** entry; hidden/gated pages appear in Recent when visited.
- **Deep links**: every page, tab, settings area and feature-index row has a stable hash (`#settings/backup`, `#deploys/<id>/pipelines`, `#features/firewall`); legacy redirects preserved.
- Mobile (360/412): same 7 sections, drawer with a section switcher, no third-level nesting in the drawer; page tabs become horizontal scroll chips.

---

## 4. Page templates & per-page content order

| Template | Pages | Order |
|---|---|---|
| **Status dashboard** | Overview | page head (title + state pill) → live status strip → widgets → quick actions |
| **Master list** | Devices & Cluster, Modules, Files, Databases, Domains, Updates, Diagnostics | head + primary action → filter/search → summary strip → list/table → detail sheet |
| **Detail** | Deployment, Module, Device, Domain | breadcrumb → identity + state chips → primary facts → actions (one primary) → tabs (Overview/Settings/Pipelines/Logs) |
| **Settings** | Settings, MCP, AI, Firewall, Phone control | breadcrumb → sub-nav (visible, not hidden tabs) → section cards in order → save/apply at section level |
| **Wizard** | Add phone, Add domain, Install module, Restore backup | step header + progress → one question per step → review → confirm |
| **Feature index** | `#features` | search → section groups → rows with state chips + deep link |

Per-page order examples: **Devices & Cluster**: live devices table → control center → HA/canvas → placement → nearby/wake → leave. **Modules**: installed (running→starting→needs attention→stopped) → updates → catalog → telemetry (moved to Diagnostics). **Settings**: sub-nav (Server · Appearance · Services · Notifications · Backup · Emergency · About) with one scroll per area.

---

## 5. Distinctive design language — "Signal Console"

A control panel that reads like an instrument panel for a phone that is a server: status-first, dense but calm, hardware-inspired.

| Axis | Spec |
|---|---|
| **Typography** | Display/UI: **Instrument Sans** (bundled, offline; fallback `system-ui, sans-serif`) with tight tracking on headings; data/telemetry: **JetBrains Mono** with `font-variant-numeric: tabular-nums`. No third-party font requests. Scale 1.25 ratio; 13/14/16/20/28/40 px roles; headings semibold, labels uppercase 11–12 px with 0.06em tracking. |
| **Spacing/density** | 4 px base; 8/12/16/24/32; two densities (comfortable default, compact for tables); card radius `--r-sm` 10, `--r-md` 14; hairline 1 px dividers instead of heavy borders. |
| **Color** | Graphite surface + **electric mint** accent (brand teal family); semantic signals: `ok` mint, `warn` amber, `bad` coral, `info` sky, `stale` slate; one accent per view; state never color-only (dot + label + icon). Dark default, light, explicit OLED black; contrast gate ≥4.5/3.0. |
| **Icons** | Existing 24 px stroke family, normalized to 1.75 px stroke, 20/24 sizes; device identity glyph (phone+signal), cluster glyph (two phones+bridge), telemetry glyph (pulse); never emoji in nav. |
| **States** | Skeleton, empty (with primary action), loading, error (message + retry), **stale** (greyed + "last seen"), offline, permission-required with the exact grant, busy/progress with cancel; every state has text, not only color. |
| **Motion** | 150–200 ms ease-out; one page-load stagger; live pulse on presence only; `prefers-reduced-motion` disables all. |
| **RTL/LTR** | Logical properties only; mirrored chevrons; numbers/timestamps LTR within RTL; drawer opens inline-start; 360/412 tested. |
| **Brand fit** | "The phone is the server": a status strip that always answers *is it up, is it healthy, what needs me*; hardware-meter aesthetics (tabular numbers, signal meters, last-seen clocks) rather than generic SaaS cards. |

---

## 6. Control exposure matrix (summary — every group from §1)

| Feature group | Actionable control | Control location (target) | If not actionable: honest reason |
|---|---|---|---|
| Overview widgets | add/edit/move widgets, dashboards | Overview | — |
| Modules lifecycle | install/update/start/stop/restart/remove/clear/sleep/wake/logs/export/import | Apps & Modules | — |
| Updates | check, update one/all, install/apply/upload, channel prefs, **silent Shizuku install** | Apps & Modules → Updates | silent install requires Shizuku; show CTA when ready |
| Deployments/Pipelines | create/deploy/redeploy/restart/settings/token/runs/pipeline | Apps & Modules → Deployments (tab) | — |
| Backup/restore | prepare/save/download/restore/SQL import | System → Backup | restore needs a chosen file |
| Emergency | safe-mode, exit, reset UI, snapshot, restore settings, update latest | System → Emergency | — |
| Settings | read/write sections, appearance, password | System → Settings (visible sub-nav) | `settings/section` API retired or wired |
| Phone device | 14 device toggles + screenshot + lock | Devices → Phone control | — |
| Phone apps | limit/open/stop/clear/enable/disable/info/notifs/battery/storage/uninstall/bulk | Devices → Phone control → Apps | uninstall/erase need device-admin/confirmation |
| Telephony | call log read, place call, messages, send SMS, permissions, **placement**, **audit** | Devices → Phone control → Calls/Messages (+Audit) | placement/audit expose read-only + guarded actions |
| Notifications inbox | read/clear/ack/cancel, per-app policy | Devices → Phone control → Notifications | listener access required (exact grant shown) |
| Cluster | pair/discover/approve/reject/rename/leave, control center (15 actions), **update rollout** | Devices & Cluster | rollout needs all phones online; confirm + audit |
| HA | status, single-active, failover, migrate, rollback, **analyze/recommend/replication** | Devices & Cluster → HA (sub-tab) | analysis is advisory; rollback needs verified snapshot |
| Wake | wake listener, wake peer | Devices & Cluster → Wake | — |
| Cameras | capture/record/torch/live/mic/announce/settings/storage/delete | Devices & Cluster → Cameras | module must be enabled |
| Network | scan, tools, domains/DDNS/firewall/repeater/WOL/request logs | Network | WOL/repeater need module enabled |
| Storage | files/share/databases/documents | Storage | — |
| AI/MCP/OpenCode | providers, models, routines, briefs, usage, tokens, gateway, tool test | AI & Automation | — |
| Diagnostics/telemetry | run checks, export, bottleneck telemetry | System → Diagnostics | telemetry reads crash/fingerprint data already collected |
| Server restart | **restart server** | System or Devices → danger zone | confirm + audit |
| Prometheus | — | — (documented in feature index) | scrape-only integration, no UI control |
| SSO/OIDC/SAML | — | — | **not implemented** (verified: no route/UI/config) |
| Root/Shizuku-only features | shell, silent install, some device toggles | Phone control | root or Shizuku required; state shown honestly |

---

## 7. Acceptance, screenshot matrix, phases

### 7.1 Acceptance metrics

| ID | Metric | Target | Guard |
|---|---|---|---|
| CP-A1 | Top-level sections | **≤7**; no duplicate Cluster entry | `tests/ui-shell.test.cjs` extended: exactly 7 groups, no `data-group="cluster"` |
| CP-A2 | Orphan pages | **0** — every view either in nav or in `#features` | `tests/control-panel.test.cjs` |
| CP-A3 | Hidden features | every §1 "Hidden/Buried" item has a control or an explicit reason row | `tests/feature-index.test.cjs` (matrix ↔ UI) |
| CP-A4 | Command palette | indexes all sections/pages/tabs + top 40 actions + feature index | `tests/command-palette.test.cjs` |
| CP-A5 | Discoverability | gated pages show a visible "enable" CTA instead of disappearing | `ui-shell`/`mobile-dashboard` tests |
| CP-A6 | Deep links | every page/tab/settings area has a stable hash; legacy redirects kept | `tests/dashboard-redesign.test.cjs` |
| CP-A7 | Responsive | no horizontal overflow at 360/412/1280; 44 px touch floor; drawer bounded | `tests/mobile-dashboard.test.cjs`, `ui-overflow.test.cjs` |
| CP-A8 | Accessibility | axe 0 critical/serious; keyboard path for palette/drawer/tabs; `aria-live` on live cluster | `tests/a11y` + manual |
| CP-A9 | RTL/LTR | every section at 360/412 mirrored, logical properties only | screenshot matrix + test |
| CP-A10 | No behavior change to existing endpoints | route table snapshot identical except new controls | DASH-R2 snapshot |

### 7.2 Screenshot matrix

7 sections × {360, 412, 1280} × {LTR, RTL} × {dark, light} = **84** baselines, plus state shots (empty, loading, error, stale, offline) on Devices & Cluster and Overview (10), plus phone-app screens (Overview, Apps, Cluster, Settings, Phone control) at 360/412 × dark/light (20), plus the feature index at 360/1280 (4). Naming `<section>-<width>-<dir>-<theme>-<state>.png`.

### 7.3 Phases

| Phase | Work | Depends on | Exit criteria |
|---|---|---|---|
| **CP-R1** (this) | study, census, IA, templates, design language, exposure matrix | — | this doc approved |
| **CP-R2** shell | 7-section nav (merge Cluster, remove duplicate list), visible gating CTAs, palette indexing, feature-index skeleton, breadcrumbs; no data changes | **DASH-R2 router scaffold** (stable contracts first) | CP-A1/A2/A4/A6 |
| **CP-R3** pages + controls | page templates; move telemetry to Diagnostics; surface server restart, HA analyze/recommend/replication, telephony placement/audit, Shizuku install, cluster rollout, emergency/backup sub-nav; confirm + audit on destructive actions | CP-R2 + REQ-004 endpoints (device control) | CP-A3/A5 |
| **CP-R4** design | tokens Phase 0 → typography/icon/state/density application, RTL/LTR, dark/light/OLED, feature index complete | CP-R3 + tokens Phase 0 (C2) | CP-A8/A9 |
| **CP-R5** quality + release | screenshot matrix, a11y audit, cross-device QA, release notes/CHANGELOG, **v1.0.58** | CP-R4 | CP-A7/A10 + device check |

Risks: DASH-R2 slippage (shell work depends on stable route/data contracts — sequence it first); endpoint additions for hidden controls must land in the same release or be listed as "planned" in the feature index (never fake a control); token work can collide with existing theme edits (serialize `dashboard.html` writers).

---

## 8. Evidence

- `dashboard.html` (my-main `4256a19`, 12,132 lines): nav 137–200; Cluster solo 143; hidden camera 148; pipelines comment 157; network hidden 166; wol hidden 171; cluster view 337 / `#clusterLiveBox` 343; devices view 346 / `#devicesList` 352; telemetry block 709; settings tabs 737; palette markup 1314; `drawCommands` 1950; phone sections 261+.
- `Dashboard.kt` (3,984 lines): routes from DASH-R1 inventory; `POST /server/restart`; `/cluster/update-rollout`; `/ha/analyze|recommend|replication`; `/phone/telephony/placement|audit`; `/update/install/shizuku`; `/settings/section`; `/metrics` — each verified as having **0 UI callers** in `dashboard.html` except where noted.
- Counts: 28 view sections, 28 nav entries (29 `data-tab` matches incl. commented Pipelines), 9 groups, 337 `data-act` names / 437 usages, 12 tablists.
- Inputs: `docs/DASHBOARD-REFACTOR-REQ012.md`, `docs/UI-OVERHAUL-REQ008.md`.
- Skills: `frontend-design-review`, `web-design-guidelines`, `accessibility-engineering`, `spec-driven-development`, `planning-and-task-breakdown` applied; `image-ui-analysis` applied as DOM/CSS + screenshot-matrix analysis (not an installed skill package in this session).

**Status:** CP-R1 COMPLETE — census, sidebar audit, 7-section IA, templates, design language, exposure matrix, acceptance and phases delivered. No code changed.