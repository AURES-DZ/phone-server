# PHONE SERVER 2.0 — EXPERIENCE MASTER PLAN (REQ-20261222-004 · Signal Console 2.0)

> **Applied skills (CAPABILITY_POLICY, COMPLEX_PLANNING / Command):** `frontend-design-review` (Signal Console direction + quality pillars), `frontend-ui-engineering` (Android/Web component architecture), `accessibility-engineering` (WCAG 2.2 AA, 48 dp / 44 px, keyboard, TalkBack), `image-ui-analysis` (visual review of layouts/screenshots; **not an installed skill package in this session** — analysis done from source layouts + existing screenshots, stated honestly), `spec-driven-development` (acceptance criteria per proposal), `planning-and-task-breakdown` (Phases 0–5), `code-review-and-quality` + `security-and-hardening` (P0 trust findings), `performance-optimization` (budgets), `shipping-and-launch` (release train), `documentation-and-adrs` (this consolidation), `debugging-and-error-recovery` (CI failure classes), `context-engineering`.
> **Mission:** `REQ-20261222-004` / `tsk_2e75c38cb37b4232b8520b03a1a737b3` — one consolidated product experience plan for Phone Server 2.0 across Android, embedded Web Control Panel and Desktop companion.
> **Verified baseline (2026-12-22):** `my-main` **`9df743fb2977`** ("fix(opencode): preserve discovered provider model order…"), **latest green Build `50998868836`**; version **1.0.58 / 10058**; Web Control Panel 7 sections / 27 pages / 43 feature-index rows; route snapshot **193 entries** (`docs/dashboard-routes.json` — fields method/path/status/shape, **no auth mode**); Android 3 bottom tabs / 14 settings groups / 4 files with hardcoded UI strings; GAPGS DB 44 non-delivered requests.
> **In-flight P0 items folded in:** **WAKE-OFFLINE** (`tsk_a9048b9b`, RUNNING), **PERM-R1** (`tsk_63315348`, QUEUED), **BURNIN-R1** (`tsk_26445d3d`, QUEUED), **OPENCODE-R1** (`tsk_eabc6039`, RUNNING; source commits `f78d0dbe`, `49fe438d`, `9df743fb` landed). Also REQ-20261222-001 (burn-in), 002 (Android UI), 003 (wake), REV-R1 P0s.
> **Consolidation:** this plan **supersedes for experience planning** `docs/UI-OVERHAUL-REQ008.md`, `docs/CONTROL-PANEL-REBUILD-REQ014.md`, `docs/ANDROID-UI-REBUILD-REQ002.md` and `docs/FEATURE-REVIEW-REQ015.md` (evidence retained, requirements preserved here); `docs/RELEASE-2.0.0-PLAN.md` remains the canonical **release-mechanics** companion (versioning/tag/checklist). No competing spec is created.

---

## 1. Current-state inventory

### 1.1 Android application (66,084 Kotlin lines; 239 Kotlin files)

| Surface | Source | State |
|---|---|---|
| Design system | `MobileUi.kt` 1,261 · `UiTokens.kt` 252 | Material-3-style builders (page/header/group/listRow/switchRow/button/chip/banner/state/gaugeTile/actionTile/field/sheet/confirm/snackbar), 3-tab bottom nav (`MobileUi.kt:317`), tokens cover ~37 semantic roles (dark/light/OLED + dynamic colour) |
| Home | `MainActivity.kt` 815 | hero state, 6 vitals gauges, services + logs, 6 quick-action tiles (5 open the WebView), camera toggle, Dock/MacroPads tools, notification-channel row, credit; notification priming sheet |
| Apps | `AppsActivity.kt` 1,472 | installed + library, search/segment, job + update-all banners, module cards with 5 equal `Filled` buttons, manage sheet, connection/password/logs/danger |
| Settings | `SettingsActivity.kt` 1,051 | 14 groups in one scroll, 50+ rows, duplicated Cluster/Terminal/Updates rows, theme/OLED/burn-in/standby, services, MCP, vault, backup, app lock, access, phone, about |
| Cluster | `ClusterActivity.kt` 588 | self/members/actions/live controls, confirm sheet |
| Dock | `DockActivity` 171 · `DockScreen` 713 · `DockSettings` 329 | clock faces/tiles/night/dim/screen-off/burn-in; **DockSettings is a separate hand-built toolkit, all-English** |
| MacroPads | `MacroPadActivity.kt` 459 | deck grid, custom header, profiles/appearance/settings/computers sheets; 19 hardcoded strings |
| Control panel wrapper | `DashboardActivity.kt` 292 | WebView with back/open/error/retry; 4 hardcoded strings |
| Lock / Admin / telephony / save | `LockActivity` 134 · `PhoneAdmin.kt` (AdminActivity 83) · `PhoneTelephony.kt` 579/601 · `SaveFileActivity` 81 | app-lock, device-admin, permission + confirmation cards, SAF |

### 1.2 Web Control Panel (dashboard.html 12k+ lines, ~1 MB; 7 sections)

`Overview · Devices & Cluster · Apps & Modules · Storage · Network · AI & Automation · System` + bounded Pinned/Recent; 27 pages; 43-row feature index `#features`; command palette (pages/tabs/feature rows/top actions); breadcrumbs/deep links; responsive drawer; 13 themes; Signal Console styling; 193-route snapshot (0 duplicates); route modules split (DASH-R2: `Dashboard.kt` 483 + 15 `Dashboard*Routes.kt`).

### 1.3 Desktop companion

`desktop/src/ui.html` + Rust: Camera (stream/controls), Connect your phone (pair/unpair), MacroPads; local control page; versioned archives (v1.0.58 desktop) shipped with releases.

---

## 2. Existing work vs unfinished + coverage matrix

### 2.1 Coverage matrix (verified against current source/tests/docs)

| Capability | Implemented | Partial | Missing | Duplicated | Defect | Evidence |
|---|---|---|---|---|---|---|
| Web 7-section IA + merged Devices/Cluster | ✅ | | | | | CP-R2 (`9c52001c`), `dashboard.html` nav 7 groups |
| Web feature index + palette + breadcrumbs + pinned/recent | ✅ | | | palette "top actions" only | | 43 rows; `drawCommands` |
| Web Dashboard refactor (thin core + route modules) | ✅ | | | | snapshot lacks auth mode | DASH-R2 `35f2d86c`; `docs/dashboard-routes.json` |
| Android 5-tab IA | | | **✅ missing** | 3 tabs only | Home duplicates Web overview | `MobileUi.kt:317` |
| Android Settings sub-nav | | | **missing** | Cluster×2, Terminal×2, Updates×3 | no search/sub-nav | `SettingsActivity.kt:131,140-144,202-204,263,303` |
| Android appearance single source | | partial | **missing** | Settings theme, Dock palette, MacroPad look, Web 13 themes | 4 systems, 2 burn-in meanings | `SettingsActivity.kt:88-117`, `DockSettings.kt:113-155`, `MacroPadActivity.kt:113,204+` |
| Android i18n | | partial | **missing** | hardcoded English in 4 files (MacroPad 19, DockSettings all, Apps 8, DashboardActivity 4) | ar/pt parity broken there | strings.xml 628×3; grep |
| Module state model (6 dimensions) | partial (install/runtime/update/job exist) | startup/health UI conflated | **no unified adapter** | switch vs state in cards | `AppsActivity.kt`, route contract |
| Never hide stopped services | ✅ Apps groups | settings services rows | — | — | — | `AppsActivity` groups |
| Module lifecycle actions | ✅ install/update/remove/clear/enable/disable/sleep/wake/export/import | | restart/rollback/audit | buttons all `Filled` | no audit for destructive module ops | `DashboardModuleRoutes.kt`, `AppsActivity.kt:352-387` |
| Updates single destination | | | **missing** (3 Settings rows + Web) | Android×3 + Web | native vs Web behaviour | `SettingsActivity.kt:131,140-144,303` |
| Devices & Cluster live/control | ✅ Web | Android basic | Android live panel, rollout progress/cancel | — | presence alerts not critical/visible/identity | `Cluster.kt:789-810` |
| Calls / SMS / call log | ✅ guarded | 3.1 capture-only, 3.6 cast missing | device verification, security review PASS | — | conditional review | release notes; `PhoneTelephony.kt` |
| Notification per-app control + inbox | ✅ | opt-in default missing | listener health UI | policy editor ×2 (Apps + Web) | default capture ALLOW | `NotificationInboxCore` |
| Permissions audit | ✅ 35 catalog + daily | wizard missing | **PERM-R1** | — | device grant checks owed | `PermissionAuditCore`, task QUEUED |
| Wake-up reliability | partial | wake listener/send exist | **WAKE-OFFLINE** reliability | — | offline disable path | task RUNNING |
| Burn-in protection | partial (two concepts) | | **BURNIN-R1** single setting | Settings vs Dock | two switches/two meanings | REQ-20261222-001, task QUEUED |
| AI / OpenCode | ✅ providers/health/usage; **OPENCODE-R1** in flight | persistence across restart | 13-type routing | keys in config (not vault) | key in URL query | `AiProviders.kt:279,305,342,404`; tasks |
| MCP | ✅ tokens/accounts/certs/gateway/audit | UI polish | split 1,740-line file | — | body/timeout caps unverified | `Mcp.kt` |
| AdGuard / DNS / firewall / DDNS | ✅ self-check, DNS path fix | device verify owed | periodic verify chip | DDNS token plaintext | | `AdGuardTls.kt`, `Ddns.kt` |
| Files / Direct Share | files ✅ | Direct Share fallback 501 | auth on signaling | — | **P0** signaling token-less | `SharesApi.kt:43-125` |
| Vault | ✅ Keystore AES-GCM | re-auth per reveal missing | | — | reveal not user-auth gated | `CredentialVault.kt` |
| Backup / HA | ✅ manifest/restore/replication | scheduled/cloud partial | HA acceptance drill | — | "HA must be real" open | notes; `Ha.kt` |
| Diagnostics | ✅ (Web) | Android native missing | cache/timeouts/export | — | walks storage per request | `DashboardDiagnosticsRoutes.kt:95-97` |
| Desktop companion | ✅ camera/pair/MacroPads | design system not Signal Console | — | its own UI | — | `desktop/src/ui.html` |
| Route auth coverage | partial (session gate) | snapshot no auth | coverage test | — | D-S1 | `docs/dashboard-routes.json` |

### 2.2 Completed work to preserve
CP-R2/R3/R4 (v1.0.58), DASH-R2 split + snapshot, device control 3.2–3.5 with per-app notification control, permission audit 35 + daily summary, CI preflight gate + RULE-026 protocol, README/site repair, REV-R1 study, AUI-R1 study, REL2-R0 release plan, 522+ Node tests and 1,343+ JVM tests, preflight 8/8, visual matrix.

### 2.3 Unfinished / open
The P0s and P1s in §9–§10, the in-flight P0 fixes, and the missing Android native sections (Devices live, Updates, Activity, Permission wizard, Appearance, Vault/Backup/Diagnostics native).

---

## 3. Screen-by-screen UI review (summary)

| Screen | Strengths | Defects / gaps | Target |
|---|---|---|---|
| Android Home | clear hero, vitals, proper state colour | 5 quick actions open the WebView (incl. "Control panel" → duplicate overview); no recent activity; no alerts list | Home v2: one primary action, alerts, recent activity, ≤2 taps to every feature |
| Android Apps | complete lifecycle, job banner, search | 5 equal filled buttons per card; hardcoded strings; no update history; no health/startup split | one primary + Open/Manage/More; unified state adapter; one Updates destination |
| Android Settings | complete coverage, localized rows | 14 groups one scroll; 3 update rows; Cluster ×2; Terminal ×2; no search; appearance split | nested sub-nav (6 groups), global search, single canonical rows |
| Android Cluster | pairing/HA/actions | basic live data; no rollout progress/cancel; identity labels | full live panel + HA + rollout progress |
| Android Dock/DockSettings | rich clock/tiles/night/OLED | separate toolkit, all-English, palette/burn-in duplicate | migrate to MobileUi + tokens, localized |
| Android MacroPads | full editor | own header/toolkit, 19 English literals, own look system | MobileUi header + one appearance source |
| Android Lock/Admin/Confirm | functional | visual consistency | tokenized sheets + TalkBack |
| Web Overview | status-first, widgets | no unified activity; alerts spread | activity summary + attention strip |
| Web Devices & Cluster | merged list, live fields, control center | rollout progress/cancel; stale rules visible but not enforced in one place | single state adapter + actions |
| Web Apps & Modules | rich cards, search/filters | lifecycle action hierarchy; update history | module card v2 |
| Web Storage/Network/AI/System | full coverage | density, duplicated settings vs native | consistent forms + one canonical settings source |
| Desktop | focused role | not Signal Console styled | token parity, same states |

---

## 4. Exact design-token specification (measured WCAG AA)

Measured with WCAG 2.x relative-luminance (computed 2026-12-22). Threshold: **4.5:1 normal text**, **3.0:1 large/UI**.

### 4.1 Dark

| Pair | Ratio | Result |
|---|---|---|
| `#EAF1F6` text on `#0B1117` bg | **16.64** | AA |
| text on `#111A23` surface | **15.40** | AA |
| text on `#17232F` elevated | **13.97** | AA |
| text on `#1D2B38` highest | **12.65** | AA |
| `#A9B8C5` secondary on bg / surface | **9.35 / 8.65** | AA |
| `#58D9BD` accent on surface / bg | **10.10 / 10.91** | AA |
| accent on `#163F38` accent container | **6.70** | AA |
| success `#4ACB8A` / warning `#F3BB55` / danger `#F17878` / info `#6BAEFF` / stale `#8D9AAA` on surface | **8.53 / 10.08 / 6.44 / 7.63 / 6.13** | AA |
| **border** `#2C3B49` on bg | **1.65** | **FAIL as UI boundary** → keep for decorative hairlines; add **`border-strong #5A6F80` (3.63 on bg, 3.36 on surface)** for interactive boundaries/focus |

### 4.2 Light

| Pair | Ratio | Result |
|---|---|---|
| `#17212B` text on `#F4F7F9` bg / `#FFFFFF` surface | **15.14 / 16.29** | AA |
| text on elevated `#F8FAFC` | **15.57** | AA |
| `#596B79` secondary on bg / surface | **5.13 / 5.52** | AA |
| `#087F6D` accent on surface / bg | **4.92 / 4.57** | AA |
| accent on `#D8F4EC` accent container | **4.24** | **AA large/UI only** → for normal text on the container use **`#06705F` (5.18)**; keep `#087F6D` for icons/large |
| success `#167A49` / warning `#8A5A00` / danger `#B42318` / info `#175EA8` on surface | **5.37 / 5.93 / 6.57 / 6.56** | AA |
| **border** `#DCE4EA` on surface | **1.29** | **FAIL as UI boundary** → add **`border-strong #7C8C98` (3.46 on white, 3.22 on bg)** |

### 4.3 OLED

`#000000` bg with surfaces `#080B0F` / `#11161C`: text **18.41 / 17.29 / 15.94**; secondary **10.35 / 9.72 / 8.96**; accent **12.07 / 11.34 / 10.45**; success **10.2 / 9.58 / 8.83**; warning **12.05 / 11.31 / 10.43**; danger **7.7 / 7.23 / 6.66**; info **9.12 / 8.57 / 7.9**; stale **7.34 / 6.89 / 6.35** — all AA. Use `border-strong #3A4C5C` on pure black for boundaries and keep true-black surfaces with tonal steps (`#080B0F`, `#11161C`) so boundaries remain visible without outlines.

### 4.4 Token rules
- Status never color-only: label + icon + color. Green success vs mint accent: success uses a cooler/leaf hue and always a check icon; accent is UI emphasis only.
- Keep the existing user theme preference (`Config.appearance`: system/light/dark/oled + dynamic colour) and **migrate values 1:1**; web keeps its CSS variable names and 13 themes but maps semantic roles onto the same values.
- Typography: Instrument Sans (UI) + JetBrains Mono (telemetry/IDs) with tabular numerals; Arabic system fallback, line-height 1.5, no uppercase-only headings in Arabic. Scale 11/12/13/14/16/20/24/28/32–40 (hero only).
- Spacing 4/8/12/16/24/32; shapes 8/12/16/24/pill; one primary action per card; focus ring uses `border-strong`/accent at 2 px.

---

## 5. Component inventory + migration map

| Component | Source now | Target | Migration |
|---|---|---|---|
| Bottom nav / page shell | `MobileUi.page` (277), 3 tabs | `MobileUi` v2, 5 tabs | extend tab list; keep spring indicator |
| Group / list row / switch / segmented | `MobileUi` 441/484/539/segmented | same, with 48 dp targets + status trailing | token update only |
| Button set | `MobileUi.button` (5 kinds) | one-primary rule enforced in screens | screen-level hierarchy fix |
| Card / stat tile / gauge | `actionTile` 835, `gaugeTile` 806 | `StatTile`, `ModuleCard`, `DeviceRow` composites | build composites from primitives |
| Sheets / confirm / snackbar | `MobileUi.sheet` 1080, `confirm` 1117, `snackbar` 1139 | same, RTL mirror + a11y names | add semantic labels |
| Dock toolkit | `DockSettings.kt` hand-built (329) | `MobileUi` + tokens | rewrite DockSettings with MobileUi; keep DockScreen rendering |
| MacroPads header/look | custom header + look sheet | `MobileUi` header + `AppearanceScreen` tokens | replace header; move look to tokens |
| Web tokens | `dashboard.css` variables (bg/surface/accent/line/…) + prefs | same names, semantic aliases | map to §4 values; keep 13 themes + saved prefs |
| Web components | cards, pills, rows, dialogs, palette | unchanged IDs/contracts; density/hierarchy polish | CSS + markup order only |
| Desktop UI | `ui.html` own styles | same visual language via tokens | CSS variables parity, no new nav |

---

## 6. Android navigation + page specs (5 tabs)

Tabs: **Home · Devices · Apps · Activity · Settings** (≤5; every feature ≤2 taps from its tab). Bottom bar 48 dp targets, spring indicator, RTL mirrored.

- **Home** — order: state hero (online/offline, start/stop) → address row (copy/share/open) → critical alerts → six vitals (used/total, units, last update) → running/attention services → recent activity → shortcuts.
- **Devices** — current phone → paired phones/live cluster (presence, last-seen, battery, CPU/RAM/storage, RTT, version, jobs, notifications, role) → control center (allowlisted, confirm+audit) → HA/failover → cameras → desktop devices; rollout progress/cancel.
- **Apps** — installed groups (running → starting/stopping → needs attention → stopped/sleeping, **never hidden**) → **Updates** (server + modules, one screen) → catalog (search/category/runtime filters) → module detail (state 6 dimensions, one primary action, Open/Manage/More) → deployments.
- **Activity** — unified feed (module ops, updates, backup, deploys, cluster, notifications, security, system alerts) with search/date/device/service/severity filters, details, related actions, redaction.
- **Settings** — sub-nav: Account & Security · Appearance · Network & Services · Notifications · Backup & Recovery · Permissions & Health · About; global settings search; one canonical Updates row, Cluster→Devices, SSH→Network & Services, Vault in Security, Appearance single source.

---

## 7. Web navigation + page specs (preserve 7 sections)

Sections unchanged: **Overview · Devices & Cluster · Apps & Modules · Storage · Network · AI & Automation · System**. Preserve routes, deep links, feature index, palette, pinned/recent, drawer.

- **Overview**: attention strip → server card → vitals (context) → services → recent activity → widgets/quick actions.
- **Devices & Cluster**: live device table (identity, state, last-seen, CPU/RAM/storage, jobs, notifications, role, actions) → control center → HA/rollout (progress/cancel) → cameras → placement/wake.
- **Apps & Modules**: installed groups → updates → catalog → deployments/pipelines; module card per §8.3.
- **Storage**: Files → Shares → Databases → Documents (pagination, quotas).
- **Network**: overview/scan/tools → domains/DDNS/firewall/repeater/WOL/request logs.
- **AI & Automation**: AI providers/models/routines/briefs/usage → MCP → OpenCode → Integration Hub link.
- **System**: Settings (search + sub-nav) → Terminal & SSH → Vault → Diagnostics → Backup & Recovery → Emergency.

---

## 8. Service-state and action model (6 independent dimensions)

| Dimension | Values (backend-supported only) | UI |
|---|---|---|
| Install | not-installed, installed, installing, install-failed | badge + progress |
| Runtime | stopped, starting, running, stopping, sleeping, failed, unknown/stale | state chip + last-seen |
| Startup policy | enabled-at-boot, disabled-at-boot | **switch labelled "Start at boot"** (policy, not runtime) |
| Health | ok, warn, bad, unknown | health chip (never color-only) |
| Update | up-to-date, update-available, checking, check-failed, unknown/manual | update chip + action |
| Job | idle, queued, running (progress), done, failed | job banner, one running per installer |

**Action matrix:** Start (installed+stopped) · Stop (running) · Open (endpoint ready only) · Restart (secondary) · Update (only when update-available) · Manage (config/logs/credentials/export/import) · Remove/Clear Data (danger area, typed confirmation, audit). A switch is **only** startup policy. No two identical unlabeled switches; never hide a stopped installed service; cluster rollout shows progress and per-device results; cancel only where backend supports it.

---

## 9. Feature proposals + acceptance criteria

### P0 — Security/trust blockers (must close before 2.0.0)
1. **Direct Share authorization**: token-gate `signal/refresh/fallback`, rate-limit, implement or hide the 501 fallback. AC: token-less signal → 403; fallback returns a real file or the UI hides it; tests.
2. **Secrets at rest**: AI provider keys + DDNS tokens into Keystore-backed vault/`SecretStore` with migration. AC: no plaintext at rest; migration test; masked UI.
3. **Cluster presence identity/privacy**: `critical=true` for offline, `VISIBILITY_PRIVATE`, fingerprint suffix in body, runtime POST_NOTIFICATIONS. AC: silent-mode test receives alert; lock-screen hidden; JVM identity test.
4. **Route-auth evidence**: add `auth` to the route snapshot + 100 % `/api/**` coverage test. AC: test fails on missing auth; snapshot regenerated.
5. **Device-control verification**: grants, confirmation cards, live mute, real call/SMS; security review → PASS. AC: device checklist; review PASS.
6. **WAKE-OFFLINE** (in flight): never disable wake when offline; multi-path wake retry; status surface. AC: named device check starting a stopped app.
7. **PERM-R1**: one-button permission center + Grant-All wizard (runtime + special + OEM autostart). AC: all 35 permissions reachable, progress, re-check.
8. **BURNIN-R1**: restore one visible burn-in protection setting (app + control panel) without two conflicting switches. AC: single canonical toggle + test.
9. **OPENCODE-R1**: multi-provider catalog + real connection test + persistence. AC: test-connection per provider; survives restart with data.

### P1 — Product quality
Unified Activity Center; diagnostics cache + per-probe timeouts; presence failure logging/resilient polling; OpenCode persistence; vault re-auth before reveal; audit of module destructive ops; HA acceptance/recovery evidence; AI credentials via headers (never URL); feature-index/palette coverage test; APK checksum + download limit; AdGuard periodic verification + Overview chip; file pagination; bounded async telephony queries; notification capture opt-in + listener health. Each AC = named test + device check where required (see REV-R1 §15).

### P2 — Advanced
Per-module restart/rollback; rollout progress/cancel; diagnostics export; DNS self-query; filesystem quotas; firewall visualization; **Deployment Profiles** (Private Cloud/Media/Developer Lab/Network Protection/Home Automation; each explains components, deps, storage, RAM, ports, exposure, backup; transparent plan not opaque script); **Smart Resource Advisor** (measured CPU/RAM/battery/storage vs estimated needs, warns before install; facts vs estimates labelled); customizable dashboards; automation templates; optional local AI assistant.

### Integration Hub
One place for MCP, OpenCode, ntfy, webhooks, module integrations: permissions, connection state, last successful test, error details, credential protection, enable/disable policy, audit history. Never silently activates remote integrations.

---

## 10. P0/P1/P2 priority matrix

| Priority | Items | Impact | Effort | Owner |
|---|---|---|---|---|
| **P0** | Direct Share auth/fallback · secrets vault · cluster alerts · route auth · device verification · WAKE-OFFLINE · PERM-R1 · BURNIN-R1 · OPENCODE-R1 | trust/security/reliability | M | EXEC + GOVERNANCE |
| **P1** | Activity Center · diagnostics cache · presence logging · OpenCode persistence · vault re-auth · module audit · HA evidence · AI headers · index coverage · checksums · AdGuard verify · pagination · async telephony · notification opt-in | product quality | L (split) | EXEC + ASSURANCE |
| **P2** | restart/rollback · rollout progress · export · DNS test · quotas · firewall viz · Deployment Profiles · Resource Advisor · dashboards · automation · assistant | differentiation | XL | EXEC |

---

## 11. Dependency-aware sequence (Phases 0–5)

| Phase | Deliverables | Depends on | Exit gate |
|---|---|---|---|
| **0 — Baseline/reconciliation** (done: REL2-R0, REV-R1, AUI-R1, this plan) | repository state, matrix, duplicate map, priorities | — | this plan merged green |
| **1 — Design system consolidation** | semantic tokens (§4), type/spacing/shape, buttons/badges/cards/forms/sheets/nav/states; migrate DockSettings + MacroPads to MobileUi; web token aliases; keep saved prefs | Phase 0 | contrast table enforced by test; no hardcoded literals in migrated files |
| **2 — Android navigation/UX** | 5 tabs, Home/Devices/Apps/Activity/Settings sub-nav, single Updates, duplicate removal, Arabic/LTR | Phase 1 | AUI acceptance A1–A11 (AUI-R1 §7) |
| **3 — Web refinement** | page hierarchy, module cards, device panels, activity, settings forms, density, keyboard, responsive | Phases 1–2 | Web 7 sections preserved; route snapshot green; a11y |
| **4 — Operational experience** | service state adapter, module actions, Activity Center, Security Center, diagnostics, Integration Hub, backup/update, cluster health | Phases 1–3 + P0 fixes | controls wired only to verified backends; P0 closed |
| **5 — Quality gate/release** | Node/JVM/lint/i18n/route/a11y/responsive/visual/safe integration; ROADMAP/NOTES + generators; 2.0.0 | Phase 4 | 20 acceptance criteria (§12.3) |

**In-flight P0 placement:** WAKE-OFFLINE → Phase 4 (reliability) but can land in Phase 2 if ready; PERM-R1 → Phase 2 (settings/permissions) + Phase 4 wizard; BURNIN-R1 → Phase 1 (appearance single source); OPENCODE-R1 → Phase 4 (Integration Hub/AI) and unblocks the AI page specs. Dates for 2.0.0 target 2026-12-31 (see `docs/RELEASE-2.0.0-PLAN.md`).

---

## 12. Test and screenshot matrix

### 12.1 Web (Playwright, mock server)
Widths **360 / 390 / 412 / 1024 / 1280 / desktop-large**; directions **LTR/RTL**; themes **dark/light/OLED**; states **loading/empty/error/stale/offline/busy/permission-required**; checks: no horizontal overflow, 44 px targets, keyboard path, axe (0 critical/serious), console errors, network failures; traces + screenshots; before/after for redesigned pages. Naming `<page>-<width>-<dir>-<theme>-<state>.png`; stored under `docs/design/screens/`.

### 12.2 Android (emulator + device)
360/412/800 dp, **LTR/RTL**, dark/light/OLED, large font 200 %, states loading/empty/error/stale/offline/busy/permission; TalkBack labels; 48 dp targets; device checks for grants, calls/SMS confirmations, listener mute, wake from stopped app, AdGuard DNS (`100.100.100.100`), install/update 1.0.58 → 2.0.0, mirror cast consent. Device evidence labelled as device checks; mock screenshots never claimed as device verification.

### 12.3 20 acceptance criteria (from the brief)
1 no duplicate primary nav destinations · 2 stopped installed services never disappear · 3 no duplicate switch for the same state · 4 accurate state + context action · 5 clear card action hierarchy · 6 one canonical destination per capability · 7 Android ≤5 tabs · 8 Web 7 sections preserved · 9 RTL/LTR correct · 10 no horizontal overflow · 11 touch targets met · 12 large fonts no clipping · 13 consistent theme across app surfaces · 14 all UI strings localized · 15 API contracts/lifecycle intact · 16 existing tests green · 17 visual evidence recorded · 18 P0 security disposition verified · 19 nothing unsupported shown as complete · 20 `main` untouched.

---

## 13. Risks and rollback

| Risk | Impact | Mitigation | Rollback |
|---|---|---|---|
| Scope slip (5 phases, 2.0.0) | delay | land P0 first; phases independently shippable; P2 deferrable to 2.0.x | hold 2.0.0 tag until gates |
| Token migration breaks saved themes | user-visible | keep existing preference keys + 1:1 mapping; visual diff gate | revert token commit; prefs untouched |
| Hot-file conflicts (`dashboard.html`, `Dashboard*.kt`, `strings.xml`, `MobileUi.kt`) | lost work | one writer per file; phases sequenced | per-batch revert; no force-push |
| Android/web divergence | inconsistency | shared semantic token names + a11y rules; one canonical capability per surface | revert surface batch |
| Accessibility regressions | blocked quality gate | axe/contrast/keyboard/TalkBack gates per phase | fix before merge; gate blocks release |
| Device verification unavailable | cannot claim PASS | early device window; `NOT VERIFIED` honesty | release gate holds only device-only claims |
| P0 security not closed | release blocked | P0 first, security review PASS | do not tag; revert risky feature to hidden/planned |
| `main`/my-main drift | Website red | sync main (Phase 5) per CI red protocol | keep v1.0.58 rollback APK |

**Release rollback:** v2.0.0 tag only after gates; keep `v1.0.58` APK as rollback target; data/prefs compatible; no tag moves; release notes state migration and rollback.

---

## 14. Consolidation of existing specs (no competing documents)

| Existing doc | Disposition |
|---|---|
| `docs/UI-OVERHAUL-REQ008.md` (UI0-A..G) | **superseded for planning**; requirements folded into Phases 1–2; retained as evidence |
| `docs/CONTROL-PANEL-REBUILD-REQ014.md` (CP-R1..R5) | CP-R2/R3/R4 shipped in v1.0.58; remaining CP-R5 polish folded into Phase 3; retained as evidence |
| `docs/ANDROID-UI-REBUILD-REQ002.md` (AUI-R1) | **superseded for planning**; Android requirements folded into Phase 2; retained as audit evidence |
| `docs/FEATURE-REVIEW-REQ015.md` (REV-R1) | **superseded for planning**; P0/P1/P2 backlog folded into §9–§10; retained as evidence |
| `docs/DASHBOARD-REFACTOR-REQ012.md` (DASH-R1/R2) | DASH-R2 shipped; DASH-R3/R4 folded into Phase 3/4 |
| `docs/RELEASE-2.0.0-PLAN.md` | **retained as canonical release-mechanics companion** (versioning 2.0.0/20000, tag, assets, rollback) |
| `docs/design/dashboard-critique.md`, `docs/design/phone-critique.md` | retained as historical critique baselines |
| `docs/i18n.md`, `docs/BATTERY.md` | canonical rules, unchanged |

**Canonical roadmap items introduced (engineering to add to `docs/ROADMAP.md` via the generator in Phase 1):** EXP2-01 design tokens/contrast gate · EXP2-02 Android 5-tab IA · EXP2-03 Android settings sub-nav/search · EXP2-04 single Updates destination · EXP2-05 appearance single source (includes BURNIN-R1) · EXP2-06 service-state/action adapter · EXP2-07 Activity Center · EXP2-08 Security Center (P0 dispositions) · EXP2-09 Integration Hub · EXP2-10 Deployment Profiles · EXP2-11 Smart Resource Advisor · EXP2-12 diagnostics/diagnostics export · EXP2-13 notification capture opt-in/listener health · EXP2-14 permissions wizard (PERM-R1) · EXP2-15 wake reliability (WAKE-OFFLINE) · EXP2-16 OpenCode persistence/provider setup (OPENCODE-R1) · EXP2-17 a11y/RTL/visual gate · EXP2-18 release 2.0.0 (release plan).

---

## 15. Evidence

- GitHub API 2026-12-22: head `9df743fb2977`; latest green Build `50998868836`; version 1.0.58/10058; commits `f78d0dbe`/`49fe438d`/`9df743fb` (OPENCODE-R1 source), `eebc729d` (AUI-R1), `fa1999a4` (REV-R1), `663bfb67` (REL2-R0), CP-R2 `9c52001c`, CP-R3 `6fdedf88`, CP-R4 `f08eccea`, DASH-R2 `35f2d86c`.
- Source: `app/src/main/java/dev/phoneserver/` (Android inventory §1.1), `app/src/main/assets/dashboard.html` (7 groups/27 pages/43 feature rows), `docs/dashboard-routes.json` (193 entries), `MobileUi.kt`/`UiTokens.kt`, web `dashboard.css` variables, `SharesApi.kt:43-125`, `Cluster.kt:789-810`, `DashboardDiagnosticsRoutes.kt:95-97`, `AiProviders.kt:279,305,342,404`, `Ddns.kt:44-48`, `SettingsActivity.kt:131,140-144,202-204,263,303`, `DockSettings.kt:107-267`, `MacroPadActivity.kt` (19 literals), `AppsActivity.kt:194,352-387`, `MobileUi.kt:317,1034-1041`.
- Contrast: computed WCAG 2.x ratios from the brief's token values (§4; full table measured 2026-12-22).
- In-flight: tasks `tsk_a9048b9b` (WAKE-OFFLINE, RUNNING), `tsk_63315348` (PERM-R1, QUEUED), `tsk_26445d3d` (BURNIN-R1, QUEUED), `tsk_eabc6039` (OPENCODE-R1, RUNNING); requests REQ-20261222-001/002/003/004.

**Status:** Phase 0 EXPERIENCE MASTER PLAN complete — 13 sections, measured tokens, coverage matrix, consolidated specs, P0/P1/P2 and Phases 0–5. No UI code changed; no device claims. `main` untouched.
---

## 16. Radical UI Rebuild 2.0 — Phase 0 baseline (26 December 2026, REQ-20261223-140)

This section is the updated Phase 0 reconciliation required before any UI code change. It
extends this existing plan; no competing master spec is created. Literal tree facts were
measured on 26 December 2026.

### 16.1 Actual baseline (branch lock, CI, JVM failures)
- Branch lock: local `my-main` HEAD `5953f44b199063063d75db1640a111aa482c7ca8` (clean tree);
  remote `my-main` = `be20e7339458798356c88a17d0e838fa91b7a309`; remote `main` =
  `6138ed3a52f72b15f9a411493c9f4b472da1a44a`; GitHub compare `main...my-main` = **diverged,
  186 ahead / 7 behind** (the dispatch audit's 183/7 was stale and is not trusted).
- `1d3d934d8be6e5342a9b8d098c412bcb8abdc01b` is **not present** in the local object store
  (`git merge-base --is-ancestor` → fatal not a valid commit name); true relationship is
  recorded as "remote-only squash/merge commit, not an ancestor of local HEAD".
- CI Build: run `51919226909` on `a60f5c2b` = **success**; run `51918844433` on `24158a416c` = **success**; run `51926543298` on `be20e733` was **in_progress** at baseline capture.
  Prior failure `51913112580` on `1d3d934d` is the source of the four JVM failures below.
- Four JVM failures diagnosed per-failure (no test edited merely to pass):
  1. `AiModelsCoreTest.freeClassificationKeepsPaidAndUnusableOut` — **production
     classification bug**: `isKnownFree`/`rank` normalized away `:free`, so the paid
     `tokenharbor/deepseek-v4.1-flash` matched the free `tokenharbor/deepseek-v4.1-flash:free`
     route. Fixed at source in `c3ba76a` (exact matching; paid variant rank `10000`); JVM and
     mock parity guards added.
  2. `PermissionAuditCoreTest.toJsonProducesValidJson` — **stale assertion** after the manifest
     permission declaration (`SYSTEM_ALERT_WINDOW` made the catalog 36 entries); updated to 36
     in `c3ba76a`.
  3. `PermissionAuditCoreTest.specialCoreHasCorrectPermissions` — **stale assertion** (special
     core set did not include `SYSTEM_ALERT_WINDOW`); updated in `c3ba76a` with the manifest
     declaration test (`tests/permissions-declarations.test.cjs`).
  4. `TimedStopCoreTest.parseAndFormatTime` — **wrong fixture expectation** (`"05:07"` minute
     asserted as 5; actual minute is 7); corrected in `c3ba76a`.
  All four are verified fixed by the green CI runs on `24158a416c` and `a60f5c2b`; no JDK
  exists on this host, so CI logs are the JVM evidence.

### 16.2 Android screen inventory
- 9 activities in `app/src/main/java/dev/phoneserver`: `MainActivity`, `AppsActivity`,
  `ClusterActivity`, `SettingsActivity`, `DashboardActivity`, `DockActivity`, `LockActivity`,
  `MacroPadActivity`, `SaveFileActivity`.
- Design system: `MobileUi` + `UiTokens` + `AppearanceCore` (dashboard `ui-prefs.json` skin →
  native palette decision), framework views only; **no new Android dependencies** (no
  Compose/Material); `UiTokens` curated teal vs web indigo identity drift remains for the
  unified appearance contract.

### 16.3 Web page and action inventory
- 30 `<section data-view>` declarations in `dashboard.html` (one duplicate `databases` view
  entry is a real duplication to remove in Phase 3), **401 unique `data-act` actions**, 218
  committed routes in `docs/dashboard-routes.json`, 18 paths with more than one method
  (intentional GET/POST pairs).
- 120 Node test files (`tests/*.test.cjs`), 163 JVM test classes
  (`app/src/test/java/dev/phoneserver/*Test.kt`), 43 screenshot artifacts currently under
  `docs/design/screens/`.

### 16.4 Duplicate route/surface matrix
- The `databases` view appears twice in `dashboard.html` markup (duplicate surface id/route
  anchor); Web navigation also has duplicate entry points for cluster/Devices, SSH/Terminal,
  updates, appearance and notifications settings.
- Route snapshot pins 218 unique `method + path` entries with zero duplicates; any cleanup
  must keep `tests/dashboard-route-snapshot.test.cjs` and mock parity green.

### 16.5 Theme precedence defect
- Current resolution: `MobileUi.look` reads `ui-prefs.json` (`theme.mode/skin/light/dark`)
  first via `AppearanceCore.resolve`, falls back to `Config.appearance`/system mode;
  `UiTokens.Palette.create` still derives dynamic/OLED/curated colours from that decision.
  The dashboard also writes `--nx-*` tokens from `tokens.json` (indigo default identity),
  while native `UiTokens` curated palette is teal — so web and Android can disagree on the
  default identity and `Config.appearance` is not synced back from `ui-prefs.json`.
- Target: one preference contract (`ui-prefs.json` canonical, `Config.appearance` mirror/
  fallback, `AppearanceCore` the single resolver) with tests for both sync directions,
  system mode, OLED true-black, legacy skin aliases, malformed fallback, skin behavior and
  persistence across restart.

### 16.6 Module/service presentation matrix
- Preserve business cores: `ServiceControlCore`, `ModuleReadinessCore`, `AppUpdatesCore`,
  `StateOrderCore`, `AppearanceCore`, `ModuleOpenCore`, `Jobs`, domain routes,
  permissions/backup/cluster/HA. Service state dimensions stay separate: installed,
  enabled, runtime, health, readiness, update, job. One module primary action must be
  contextual (start/stop/enable/disable/sleep/wake/install/update/remove) from those cores —
  no second service controller and no state inferred from switch or HTTP alone.

### 16.7 Android target navigation
- Five destinations: **Home, Devices, Apps, Activity, Settings** (bottom navigation).
- Canonical consolidation: cluster → Devices; SSH/Terminal one destination; updates one
  workflow; appearance one contract; notifications one editor; Settings canonical groups.
- Existing activities/routes preserved where possible; deep links and business cores stay.

### 16.8 Web component architecture
- Stay inside the existing single-file `dashboard.html` (no build step, no new dependencies):
  one AppShell, registries, renderers, badges, tables, dialogs and loading/empty/error/stale/
  offline states; preserve all `// ---- section ----` markers and test boundaries unless the
  migration ships in the same verified batch; polling must preserve scroll, query/filter,
  focus and form state and never present stale data as fresh; validate 320/360/390/412/768/
  1024/1280, RTL+LTR, no page overflow, 44px touch targets.

### 16.9 Relevant open NOTES items
- `docs/NOTES.md` currently has **52 Open** entries and **124 Fixed — needs device check**
  entries. Relevant open themes: alerts/notification service on the phone, central report
  aggregator/emergency agent, signing/secret migration follow-ups, and remaining device-check
  items from Talk/permissions/OpenCode/printer/visual work. Every defect fixed in this
  programme gets a NOTES entry with report/cause/repro/fix/regression/status; device-only
  items stay labelled `needs device check` / NOT VERIFIED.

### 16.10 Test and screenshot baseline
- Node suite: **753 tests (752 pass, 1 skipped)** at HEAD `5953f44`; preflight **8/8**.
- JVM: 163 test classes; CI is the only compiler/runner (no JDK locally). Last green runs:
  `24158a416c` (51918844433) and `a60f5c2b` (51919226909).
- Screenshots: 43 existing artifacts in `docs/design/screens/`; Playwright mock matrices now
  include comms (360/412 × ar/en × light/dark), appearance skins/densities and surface
  overview/ai/printers (`runCommsMatrix`, `runAppearanceMatrix`, `runSurfaceMatrix`).
- Chromium/Playwright is **not available** in this sandbox, so rendered screenshot acceptance
  is NOT VERIFIED locally; `visual.yml` CI run is the gate.

### 16.11 Dependency-aware execution plan
- Phase 0 (this section): reconciliation, inventories, JVM-failure verdicts, plan — no UI code.
- Phase 1: component + appearance foundation (unified preference contract, token parity,
  OLED/legacy/malformed tests, component primitives) — depends on Phase 0 only.
- Phase 2: Android 5-tab structural rebuild reusing ServiceControlCore/ModuleReadinessCore,
  contextual module actions, canonical Settings — depends on Phase 1 contract.
- Phase 3: Web 7-section reconstruction preserving section markers and polling context,
  deduplicating surfaces/entry points — depends on Phase 1 components.
- Phase 4: defect elimination with per-defect records (20-item audit list from the owner
  directive) — depends on Phases 2–3 surfaces.
- Phase 5: verification/release — Playwright mock screenshots (desktop/mobile, RTL/LTR,
  dark/light, states) + Android emulator matrix (360/412/600/800dp portrait/landscape,
  font-scale, dark/light/OLED, RTL/LTR); device-only checks labelled separately.

### 16.12 Rollback and regression strategy
- `my-main` only; never force-push, never touch `main`, never merge divergent branches.
- One batch per commit; a regressing batch is reverted whole (not patched) and re-verified.
- Preserve API routes/payloads/contracts, route-snapshot (`docs/dashboard-routes.json`), mock
  parity, `// ----` markers, i18n catalogues and existing tests in every batch.
- Every UI batch runs focused tests + full node suite + preflight 8/8 + CI; screenshots or
  honest NOT VERIFIED; device checks recorded separately; NOTES/ROADMAP/status updated.


### 16.13 Phase 4/5 verification and release gates (26 December 2026)
- **Phase 4 defect elimination:** `docs/UI-REBUILD-2-DEFECT-AUDIT.md` records the 20+ item
  defect/verification inventory with report, cause, repro, fix, regression, CI, device state,
  limitations and status; `docs/NOTES.md` 1.1.0 carries REQ-140-UI-01..04 with the same
  fields. Security gates remained unchanged and no new Android dependency was added.
- **Commits (local `my-main` → remote `my-main`, both trees verified by API):**
  - Phase 0 `5fc80da` → remote `7a8c4aac84e767052dc802905570805dfcb54f59`, Build
    `51929209182` **success**.
  - Phase 1 `e503298` → remote `d931dfd999ead3b3c76f8a485dcdb0ebf8c62f7d`, Build
    `51930140690` **success**.
  - Phase 2 `9ea0310` → remote `f9d6518406eec699901d304150205261003e3e68`, Build
    `51932658140` **success**.
  - Phase 3 `f2124b3` → remote `30da718131f0f2f9cb7b4682b19126f1e3b04f1a`, Build
    `51933902017` **success**. Phase 4 `1db2aa3` → remote
    `f5d09ec11b482ef6885e80b7e96055f1cbe1d29e`, Build `51934361731` **success** (checks,
    apk, secrets).
- **Local verification (run at each batch):** focused red→green tests;
  `node --test tests/*.test.cjs` — Phase 1 757 tests (756 pass, 1 skipped), Phase 2 761
  tests (760 pass, 1 skipped), Phase 3 764 tests (763 pass, 1 skipped); Phase 4 suite count
  recorded in its report; `node tools/roadmap-count.mjs --check` and `node tools/preflight.mjs`
  **8/8** on each batch. JVM compilation/tests run in CI only (no JDK locally).
- **Blocked / NOT VERIFIED (exact evidence):** no Chromium browser binary (`chromium`,
  `chromium-browser` and `google-chrome` are not found; `playwright` CLI exists at
  `/usr/local/lib/nodejs/current/bin/playwright` but `require('playwright')` is absent); adb absent;
  `emulator` and `java` not found; no device/JDK/Android SDK in the sandbox
  (`visual.yml` weekly CI is the rendered screenshot gate; no local screenshots claimed); no
  `adb`, Android emulator, device, JDK or Android SDK in the sandbox (all Android runtime,
  emulator matrix, permission grants, Talk audio, MCP start, printer LAN and device-only
  scenarios are BLOCKED — NOT VERIFIED); owner `sha256sum`/install checklist and main-sync
  remain untouched/not verified as in Phase 0.
