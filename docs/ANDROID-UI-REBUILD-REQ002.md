# ANDROID UI REBUILD — REQ-20261222-002 · AUI-R1 (study & target spec, docs only)

> **Applied skills (CAPABILITY_POLICY, COMPLEX_PLANNING / Command):** `frontend-design-review` (quality pillars + creative direction), `frontend-ui-engineering` (Material 3 component architecture), `accessibility-engineering` (WCAG 2.2 AA, TouchTarget 48 dp, TalkBack), `image-ui-analysis` (visual/DOM-equivalent analysis of the native views; **not an installed skill package in this session** — done from layout code + existing screenshots, stated honestly), `spec-driven-development` (target spec + acceptance), `planning-and-task-breakdown` (AUI-R2…R5), `documentation-and-adrs` (this audit).
> **Mission:** `REQ-20261222-002` / `tsk_30376425` — the **Android app** needs a total UI review: duplications (Updates, Appearance/theme/formatting, button order), radical professional redesign for 2.0.0 with professional UX, distinctive design, comprehensive control, full section coverage.
> **Baseline:** `my-main` **`023b695`** (v1.0.58 / `10058`); Android Kotlin **66,084 lines**; `MobileUi.kt` **1,261 lines**; `strings.xml` **628 keys × 3 locales** (en / ar / pt-BR). Docs only; no code changed.

---

## 1. Screen inventory (file/line evidence)

| Screen / component | File : lines | Content today |
|---|---|---|
| **Design system + nav** | `MobileUi.kt` 1,261 | `MobileUi` builders (`page` 277, `header` 405, `group` 441, `listRow` 484, `switchRow` 539, `button` 555, `chip` 638, `banner` 712, `state` 733, `gaugeTile` 806, `actionTile` 835, `field` 879, `sheet` 1080, `confirm` 1117, `snackbar` 1139), `MobileActivity` 1,226; `UiTokens.kt` 252; bottom nav **3 tabs** (`nav_overview`/`nav_apps`/`nav_settings`, line 317) with spring indicator |
| **Overview (home)** | `MainActivity.kt` 815 | hero (buildHero 160+), heat banner, vitals grid (6 gauges: battery, temperature, CPU, memory, storage, network), services group + empty state, logs row, **quick actions grid** (6 tiles: control panel→WebView overview, files→WebView, AI→WebView, deploys→WebView, phones→`ClusterActivity`, camera→WebView), camera toggle group, tools grid (Dock, MacroPads), notification channel row, credit; `showLogs`, `showCredentials`, `showNotificationPriming` (445), `showVitals` (732) |
| **Settings** | `SettingsActivity.kt` 1,051 | **14 groups** in one long scroll: language (74), display (88: theme segmented system/light/dark/oled + wallpaper dynamic + keep-on + burn-in + standby), server (121: start on boot, silent mode, **update row 131**), **updates group (140–144)**, control (147: phone control→WebView, cluster→WebView, edition segmented), services (181: SSH, port, **terminal 186**, web, tailscale + setup, repeater + network, cloudflare, DNS, **cluster 202**, all modules), service protection (210), MCP (216), vault (228: add + entries), backup (234: save/restore), app lock (241: PIN, biometric, lock after), access (260: password, SSH keys, **terminal 263**), phone (268: background, permissions, admin, silent installs, storage, phantom), about (302: **updates row 303**, maintainer, version); sheets: vault entry/add, password, SSH keys, repeater network, tailscale, tunnel, DNS, edition, service protection, backup restore, lock; 50+ rows |
| **Apps (modules)** | `AppsActivity.kt` 1,472 | job banner (178) + progress, **Update all banner (185)**, installed group (189), **"Library" header hardcoded (194)**, segment All/Recently used, search, empty states (hardcoded at 212), installed cards (name, pill, description, resources summary, readiness badge, notice, progress, storage row "Change", actions: **Install · Open · Turn on · Update · Manage** all `Filled`), update-all confirm, update confirm, manage sheet (connection, notification policy row at 737/1231, password, logs, danger group remove/clear) |
| **Cluster** | `ClusterActivity.kt` 588 | status banner, self group (69), members group (73), actions group (74), live controls group (75), member rows/confirm sheet (289), services empty (208), device sheet (478) |
| **Dock** | `DockActivity.kt` 171 + `DockScreen.kt` 713 + `DockSettings.kt` 329 | full-screen clock/tiles (`DockScreen`: clock faces, tiles, night/dim/screen-off, burn-in pixel shift 194, layout swap, chrome fade); **`DockSettings` is its own hand-built UI** (own `text/pill/toggle/chips/action/rowBase/Swatch`, own colours `c.ink/c.muted/c.accent`, **all-English hardcoded** copy): faces, palette swatches, 24h, seconds, tiles, night mode (off/auto/always, dim from/until), **OLED care** (`prefs.oledCare`, Pixel shift, Swap layout, Dim text, Fade labels, auto-dim), screen-off (off/black/sleep), open when charging |
| **MacroPads** | `MacroPadActivity.kt` 459 | custom header with 4 icon buttons (exit/edit/appearance/computers/settings), deck grid, page dots; sheets: profiles, deck settings (pages, JSON copy/share/import), import, computers (unpair, pair command, Desktop webcam); **19 hardcoded English UI literals**; own "Deck appearance" look system (`look` theme/background/fonts/icons/sizes) |
| **Control panel (WebView)** | `DashboardActivity.kt` 292 | top bar "Control panel" + "Back to Phone Server" + "Open in browser" (hardcoded), loading/error/retry, WebView opening `dashboard.html#<view>`; `openModule` (basic-auth module WebView) |
| **App lock** | `LockActivity.kt` 134 | PIN + biometric unlock sheet |
| **Device admin** | `PhoneAdmin.kt` 83 (`AdminActivity`) | device-admin activation/owner flow |
| **Telephony confirm / permission** | `PhoneTelephony.kt` 579 (`PhonePermissionActivity`), 601 (`PhoneConfirmActivity`) | runtime telephony permission request; on-phone confirmation card for call/SMS |
| **Save file** | `SaveFileActivity.kt` 81 | SAF save-file picker |
| **Services/notification helpers** | `MainActivity.kt:445` notification priming sheet; `UpdateNotifications` (channel settings row); `PermissionAudit` (daily summary) | onboarding is a sheet, not a wizard |

**Not present as native screens** (only via `DashboardActivity` WebView): Diagnostics, Files, Network, AI/OpenCode, Domains/DDNS/Firewall, Deployments, Databases, Documents, MCP, Notifications per-app policy list, Calls/Messages/Call log, Permission center/wizard, Vault management (only a small Settings sheet), Backup/restore (Settings sheet only).

---

## 2. Duplication map (top 10 + extras)

| # | Duplication | Evidence | Impact |
|---|---|---|---|
| **1** | **Updates appears 3× in Settings** | `settings_update` Server row (`SettingsActivity.kt:131`), **Updates group** `settings_updates` (140–144), About row `settings_updates` → WebView updates (303); plus `MainActivity.kt:515` triggers auto-check and `AppsActivity` has module updates + Update all banner (185) | user sees three "updates" entry points with different behaviour (native vs WebView) |
| **2** | **Cluster row twice in Settings** | `settings_cluster` in Control group (147–151) **and** in Services group (202–204), both → WebView `#cluster`; plus native `ClusterActivity` from Home quick action | two identical rows opening the WebView, while the native Cluster screen is elsewhere |
| **3** | **Terminal/SSH row twice in Settings** | `settings_terminal` in Services group (186) **and** in Access group (263), both → WebView `#ssh`; SSH toggle + port + keys are separate rows | duplicate navigation, unclear where SSH is managed |
| **4** | **Two Overviews / Control panel duplication** | native `MainActivity` (hero + vitals + services) vs Home quick action **"Control panel" → `DashboardActivity` overview WebView** (120) — the same information twice (native and web), plus "Files/AI/Deploys/Camera" tiles all open the WebView | Home is a launcher of the web dashboard; two design languages in one app |
| **5** | **Two independent UI toolkits** | `MobileUi.kt` (Material 3 tokens) vs `DockSettings.kt` (own `text/pill/toggle/chips/action/Swatch` at 107–267, raw sp/dp, own colour fields) | Dock settings ignore theme, typography, density, RTL/localization, accessibility |
| **6** | **Appearance / theme split 4 ways** | Settings `look`: theme segmented (system/light/dark/oled) + dynamic colour + keep-on + burn-in + standby (`SettingsActivity.kt:88–117`); Dock palette + night mode + OLED care (`DockSettings.kt:113–155`); MacroPad "Deck appearance" (`MacroPadActivity.kt:113,204+`); web dashboard 13 themes | four places to style the app, three different token systems, inconsistent OLED/dark behaviour |
| **7** | **Burn-in/OLED care in two places with two meanings** | Settings `cfg.burnInProtection` + `cfg.standbyMinutes` (110–117, note at 117 points to Dock); DockSettings `prefs.oledCare` + `prefs.burnIn` + swap layout + dim text + fade + auto-dim (147–155) | owner cannot tell which switch protects what; "Burn-in" vs "OLED care" vs "Pixel shift" |
| **8** | **Hardcoded English strings vs 628-key catalogue** | `MacroPadActivity.kt` 19 literals ("Your profiles", "Deck settings", "Pair a computer"…), `DockSettings.kt` ~all labels ("Dock", "Done", "24-hour clock", "OLED care"…), `AppsActivity.kt` 8 ("Library" 194, "Update all", "Change", "Update ${app.name}?", "Turn on"), `DashboardActivity.kt` 4 ("Control panel", "Connecting to your phone…"…) | Arabic-first users see mixed English; i18n rule (AGENTS) violated in 4 files |
| **9** | **Per-app notification policy in two UIs** | `AppsActivity.kt:737/1231` notification policy row per app vs web dashboard `/notify-policies` + per-app control in `#phone` Notifications (v1.0.58) | two different editors for the same policy, different scope words |
| **10** | **Button order / hierarchy inconsistency** | Apps card actions all `ButtonKind.Filled` (Install/Open/Turn on/Update/Manage, `AppsActivity.kt:352–387`) → up to 3 primaries per card; sheets use `secondary(Cancel, Text)` + primary (`MobileUi.kt:1034–1041`); vault/macro sheets put danger as `DangerText` last; `Update` is `Tonal` in cards but the only action in Settings is a `ListRow` | no single primary action per view; "Update" looks secondary in apps but is primary in Settings; inconsistent destructive placement |
| **E1** | MCP rows duplicate | `settings_mcp` group header (216) + row (217) + MCP write row (222) | repeated label in same group |
| **E2** | Service rows vs dashboard | SSH/Web/Tailscale/Repeater/Cloudflare/DNS toggles native (`SettingsActivity.kt:181–204`) while the web `#settings` has the same preferences (port, DNS, tailscale, tunnel) | native and web settings can drift |
| **E3** | Formatting helpers | sizes/dates formatted inline (`DockScreen.kt:184–186` `DateFormat`; `AppsActivity` "${app.size}"; `Strings` scattered) with no shared formatter | inconsistent units, Arabic numerals/plural handling |
| **E4** | Dialogs vs sheets | `design.confirm` (sheet-based, `MobileUi.kt:1117`) vs `design.choose` vs custom nested sheets (`MacroPadActivity` builds its own sub-sheets; `SettingsActivity` calls `design.sheet` directly many times) | mixed modal patterns, back/close semantics vary |

---

## 3. Navigation + button hierarchy (as-is)

- **Bottom nav:** 3 tabs only (Overview, Apps, Settings) — `MobileUi.kt:317`. Cluster, Dock, MacroPads, Control panel (WebView), Lock, Admin, confirm/permission activities are reachable only from Home tiles, Settings rows, or intents.
- **Home** is a dashboard + launcher: 6 quick-action tiles (5 open the WebView), a tools grid, a camera toggle row, a notification channel row, credit. Duplicated destination: "Control panel" opens the web overview (same content as Home).
- **Settings** is one long scroll of 14 groups with no search, no tabs/sub-nav, and duplicated rows (Cluster ×2, Terminal ×2, Updates ×3).
- **Button hierarchy:** sheets follow "Cancel (text) + Primary (filled/tonal)" at the bottom end; cards put 3–5 equal-width `Filled` buttons; destructive actions are `DangerText` inside sheets/confirm but not always last; `ListRow` trailing is Chevron/External/None inconsistently for "open sheet" vs "open WebView".

---

## 4. Target IA for the Android app (2.0.0) — "Signal Console, native"

**5 bottom tabs** (max 5, Material 3 navigation bar): **Home · Devices · Apps · Activity · Settings** — or 4 + More; every existing capability maps natively or links to its web page with a single, explicit "Open in dashboard" row (never a duplicate native screen).

| Section | Native screens | Content order |
|---|---|---|
| **Home** (Overview) | `HomeScreen` | status hero (server state, address, start/stop) → live vitals strip (battery/temp/CPU/RAM/storage/network) → alerts/attention banner → running services → **quick actions** (Permissions, Notifications, Control panel, Files, AI, Dock, MacroPads) → recent activity |
| **Devices** | `DevicesScreen` (Live cluster + self), `PhoneControlScreen`, `ClusterScreen` (pairing/HA/rollout/control center), `CamerasScreen` | live cluster list (presence/last-seen/CPU/RAM/storage/jobs/notifications per device) → control center → HA/rollout → phone control (14 toggles, permissions wizard, calls/SMS/call log, notifications) → cameras |
| **Apps** | `AppsScreen` (installed + library), `UpdatesScreen` (single home for server + module updates), `DeploymentsScreen` | installed (running → starting → needs attention → stopped) → updates → library → deployments |
| **Activity** | `ActivityScreen` | jobs, notifications inbox, alerts, telemetry, diagnostics summary; filter chips |
| **Settings** | `SettingsScreen` with sub-nav (not one scroll) | **Account & security** (password, SSH keys, app lock, vault) · **Appearance** (single theme system + density + dock/MacroPad look) · **Network & services** (SSH, web, Tailscale, tunnel, DNS, repeater, WOL, firewall link) · **Backup & recovery** (backup, restore, emergency) · **Permissions & health** (permissions wizard, battery, storage, diagnostics, updates) · **About** |
| Secondary | `OnboardingWizard` (first run), `PermissionWizard` (one button, all 35), `ConfirmSheet`, `LockActivity`, `Dock`, `MacroPads` | guided, skippable, resumable |

**Removed duplicates:** Updates → one native `UpdatesScreen` (+ one row in Settings → Permissions & health); Cluster rows → one entry in Devices (native), no WebView duplicates; Terminal/SSH → one row under Network & services; "Control panel" tile → renamed "Open dashboard" with a distinct destination (diagnostics/files or the web home), never the same overview; per-app notification policy → one editor (native, with link from the web page); appearance → one `AppearanceScreen` controlling app theme, dock palette/night, MacroPad look from the same tokens.

---

## 5. Distinctive design language — Material 3 × Signal Console (Android)

| Axis | Spec |
|---|---|
| **Direction** | "Instrument panel in your pocket": status-first, calm graphite surfaces, electric-mint signal accent, tabular numerals, hairline dividers; one hero state block per screen; distinctive without novelty. |
| **Tokens** | Single source `UiTokens.kt` (already exists, 252 lines) extended with semantic roles: surface/container/high, on-*, primary/secondary/tertiary, error/warn/ok/info, outline/line; dark, light, OLED; dynamic colour opt-in; contrast gate ≥4.5 / 3.0. |
| **Typography** | Instrument Sans for UI (bundled) + JetBrains Mono for telemetry/numbers (`fontVariationSettings` tabular), type scale 11/12/13/14/16/20/24/28; Arabic: system Arabic UI font fallback with proper line-height (1.5); no hardcoded sp values outside tokens. |
| **Spacing/shape** | 4 dp base (4/8/12/16/24/32), shape tokens (sm 8, md 12, lg 16, xl 24); cards with tonal surface, 1 dp hairline; lists grouped in `Group` with headers. |
| **Components** | `MobileUi` is the only toolkit (DockSettings/MacroPad migrate to it): buttons (Filled/Tonal/Outlined/Text/Danger) with **one primary per screen**; chips; switches (44–48 dp target); segmented; list rows (48/64 dp min height); stat tiles; banners; empty/error/loading states; bottom sheets with Cancel-left/Primary-right (RTL mirrored); snackbar above nav. |
| **States** | loading skeleton, empty with CTA, error with retry + message, stale/offline badges (grey + "last seen"), permission-required with exact grant, busy/progress, success chips. |
| **Motion** | 150–200 ms standard easing; spring indicator on nav; page-load stagger; respect `prefers-reduced-motion`/`animator duration scale`; no perpetual animation. |
| **Arabic-first RTL/LTR** | All layouts use `start/end` (already in `MobileUi.lp`), mirror chevrons/icons, Arabic numerals/date formats via locale, strings from `strings.xml` only (zero literals); LTR English/Portuguese complete. |
| **Accessibility** | WCAG 2.2 AA: 48 dp touch targets (existing MobileUi mostly 48 dp; DockSettings has raw rows), TalkBack labels on icon buttons (existing `iconButton` does), heading semantics (`isAccessibilityHeading`), color never sole state, focus order = visual order, font scale 200 % no clipping, screen reader for live cluster/updates (`accessibilityLiveRegion`). |

---

## 6. Control coverage matrix (native today → target)

| Capability | Native today | Target 2.0.0 |
|---|---|---|
| Start/stop server, address, credentials | Home hero | Home |
| Vitals (battery/temp/CPU/RAM/storage/network) | Home gauges | Home strip |
| Services start/stop/logs | Home services + logs | Home + Devices |
| Modules install/update/remove/clear/logs/connection | Apps (complete) | Apps (same, unified buttons) |
| App updates | Apps + Settings ×3 + WebView | **UpdatesScreen** single place |
| Cluster live/control/pair/HA/rollout | ClusterActivity (basic) + WebView | **Devices** native (live panel, control center, rollout, HA) |
| Phone control (14 device toggles) | WebView only | **PhoneControlScreen** native or explicit "Open dashboard" |
| Permissions audit / wizard | Settings → system app settings + daily notification | **PermissionWizard** (one button, 35 permissions, deep links) |
| Notifications inbox + per-app control | WebView + AppsActivity policy row | **Notifications** native + per-app editor |
| Calls / SMS / call log | only confirmation cards + WebView | **Calls & Messages** native (guarded) |
| Updates (server) | Settings rows ×3 | UpdatesScreen |
| Appearance/theme/OLED | Settings + Dock + MacroPad separately | **AppearanceScreen** single token-driven |
| Dock / MacroPads | native (own toolkits) | native on MobileUi |
| Vault | Settings sheet | Settings → Security screen |
| Backup/restore/emergency | Settings rows | Settings → Backup & recovery |
| Diagnostics | WebView only | Activity/Diagnostics native summary + link |
| Files/Network/AI/OpenCode/Domains/Firewall/DB/MCP | WebView only (tiles/rows) | explicit "Open dashboard" rows + deep links (native only where high-frequency) |
| Onboarding | notification priming sheet only | **OnboardingWizard** (first run, skippable) |

---

## 7. Acceptance, screenshot matrix and phases

### 7.1 Acceptance
| ID | Metric | Target |
|---|---|---|
| AUI-A1 | Hardcoded UI literals | **0** in activity/screen files (all via `strings.xml` in en/ar/pt-BR) |
| AUI-A2 | Updates entry points | **1** native screen + 1 Settings row; no WebView duplicate |
| AUI-A3 | Duplicate Settings rows | **0** (Cluster, Terminal, MCP, Updates) |
| AUI-A4 | Toolkits | **1** (`MobileUi` + tokens); DockSettings/MacroPad use it |
| AUI-A5 | Appearance systems | **1** theme source (app + dock palette + MacroPad look tokens) |
| AUI-A6 | Button hierarchy | 1 primary action per screen/card; consistent Cancel/Confirm order in LTR+RTL |
| AUI-A7 | Touch targets | ≥48 dp interactive, ≥24 dp minimum spacing; font scale 200 % no clipping |
| AUI-A8 | Bottom nav | ≤5 tabs; every section reachable ≤2 taps; deep links open right tab |
| AUI-A9 | RTL/LTR | mirrors correctly at 360/412; Arabic default verified |
| AUI-A10 | Accessibility | TalkBack labels on all icon buttons; live regions on live data; contrast AA |
| AUI-A11 | Tests | `tests/android-ui.test.cjs` (or JVM UI tests) + existing i18n/strings parity; screenshots matrix |

### 7.2 Screenshot matrix
Screens (Home, Devices, PhoneControl, Apps, Updates, Activity, Settings ×6 sub-nav, Appearance, Permissions wizard, Notifications, Calls/Messages, Dock, MacroPads, Lock, Onboarding) × {360, 412, 800 dp} × {LTR, RTL} × {dark, light, oled} → **~270 baselines** generated from emulator/UI tests; naming `<screen>-<width>-<dir>-<theme>.png`.

### 7.3 Phases (for 2.0.0)

| Phase | Scope | Owner / skills | Exit |
|---|---|---|---|
| **AUI-R1** (this) | audit, duplication map, IA, design language, coverage, acceptance | Command · frontend-design-review, frontend-ui-engineering, accessibility, spec-driven | doc approved |
| **AUI-R2** foundation | 5-tab shell, tokens extended (semantic roles, density, Arabic typography), `MobileUi` v2 components (button hierarchy, list rows, stat tiles, states); migrate `DockSettings` + `MacroPad` to MobileUi; kill hardcoded strings | EXEC + ASSURANCE · frontend-ui-engineering, accessibility | AUI-A1/A4/A6/A7 |
| **AUI-R3** sections | Home, Devices (live cluster + PhoneControl), Apps + **UpdatesScreen**, Activity (notifications/calls/messages/alerts), Settings sub-nav; remove duplicated rows/entry points | EXEC + ASSURANCE · spec-driven, accessibility | AUI-A2/A3/A8 |
| **AUI-R4** completeness | PermissionWizard (35), OnboardingWizard, AppearanceScreen, Vault/Backup/Diagnostics native screens, "Open dashboard" rows for WebView-only features, RTL/LTR + Arabic pass, screenshot matrix | EXEC + ASSURANCE · frontend-design-review, accessibility | AUI-A5/A9/A10 |
| **AUI-R5** quality gate + release | UI tests, TalkBack pass, 200 % font, 360/412 screenshots, performance (startup/Jank), release notes + CHANGELOG, bundled in **v2.0.0** | ASSURANCE + GOVERNANCE · shipping-and-launch | AUI-A11; gates in `docs/RELEASE-2.0.0-PLAN.md` |

Target: AUI-R2 **2026-12-24**, AUI-R3 **2026-12-27**, AUI-R4 **2026-12-29**, AUI-R5 with 2.0.0 release **2026-12-31**.

---

## 8. Evidence

- `app/src/main/java/dev/phoneserver/`: `MobileUi.kt` (1,261), `MainActivity.kt` (815), `SettingsActivity.kt` (1,051), `AppsActivity.kt` (1,472), `ClusterActivity.kt` (588), `DockActivity.kt` (171), `DockScreen.kt` (713), `DockSettings.kt` (329), `MacroPadActivity.kt` (459), `DashboardActivity.kt` (292), `LockActivity.kt` (134), `PhoneAdmin.kt` (AdminActivity at 83), `PhoneTelephony.kt` (PhonePermissionActivity 579, PhoneConfirmActivity 601), `SaveFileActivity.kt` (81), `UiTokens.kt` (252).
- Line evidence: bottom nav `MobileUi.kt:317`; Settings duplicates `SettingsActivity.kt:131,140–144,303` (updates), `147–151,202–204` (cluster), `186,263` (terminal), `216–222` (MCP); display group `88–117`; DockSettings own toolkit `DockSettings.kt:107–267`; OLED/burn-in `DockSettings.kt:147–155`; hardcoded literals in `MacroPadActivity.kt` (19), `DockSettings.kt` (all), `AppsActivity.kt` (8), `DashboardActivity.kt` (4); cards actions `AppsActivity.kt:352–387`; sheet action order `MobileUi.kt:1034–1041`.
- `strings.xml`: 628 keys × 3 locales (en, ar, pt-BR).
- Existing screenshots: `docs/screenshots/phone-*.png`; tests: `tests/i18n.test.cjs`, `tests/ui-shell.test.cjs`, `tests/mobile-dashboard.test.cjs` (web side).
- Related: `docs/CONTROL-PANEL-REBUILD-REQ014.md` (web IA to mirror), `docs/RELEASE-2.0.0-PLAN.md` (2.0.0 phases).

**Status:** AUI-R1 COMPLETE — inventory, duplication map, IA, design language, coverage matrix, acceptance and phases delivered. No code changed.