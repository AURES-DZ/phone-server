# UI Rebuild 2.0 — Defect Elimination Audit (REQ-20261223-140 Phase 4)

Date: 26 December 2026 · Branch: `my-main` only · Baseline/Phase 0: `docs/EXPERIENCE-MASTER-PLAN-2.0.md` §16.

Per-defect ledger entries live in `docs/NOTES.md` under 1.1.0 (REQ-140-UI-01..04). This audit
records the 20-item minimum defect/verification inventory with report, cause, repro, fix,
regression, CI, device state, limitations and status. Security gates unchanged; no new Android
dependencies; device/Chromium checks are explicitly BLOCKED / NOT VERIFIED where no runtime is
available in the sandbox.

### 1. Dashboard appearance shadowed by Config.appearance and never mirrored back
- **Report:** Phase 0 §16.5 theme precedence audit: ui-prefs.json theme was read first by MobileUi.look while Config.appearance was neither normalized nor mirrored, so native and dashboard could disagree.
- **Cause:** Two independent appearance stores with no sync and no normalizing resolver; native Settings wrote only Config.appearance and the dashboard never updated it.
- **Repro:** Open dashboard Settings → Appearance on web and native settings; change the other side; compare selected theme after restart.
- **Fix:** AppearanceCore owns normalizeConfigAppearance/configMirror/syncMirror/prefsFromConfig; Config.appearance normalizes reads/writes; Settings writes ui-prefs via UiPrefs.syncThemeFromConfig; Dashboard mirrors saves into Config; MobileUi.look syncs on create/resume.
- **Regression:** tests/appearance-contract.test.cjs (AppearanceCore contract + MobileUi/Config/Dashboard/Settings wiring) and three new AppearanceCoreTest JVM cases.
- **CI:** Phase 1 commit e503298 pushed as remote d931dfd999; Build run 51930140690 completed success.
- **Device state:** Android runtime palette recreation/recreate loop on device is NOT VERIFIED; dashboard theme switch is covered by existing Playwright matrix but Chromium is absent here.
- **Limitations:** Emulator/device visual confirmation still owed; dynamic wallpaper colour interaction not visually re-checked.
- **Status:** Fixed — needs device check

### 2. Native appearance choices did not round-trip into canonical dashboard prefs
- **Report:** Code review and Phase 0 theme precedence analysis: selecting Theme in native Settings left ui-prefs.json untouched while ui-prefs took precedence over Config.appearance.
- **Cause:** SettingsActivity only wrote cfg.appearance and had no write path to ui-prefs.json; no merge helper preserved layout/font/widget prefs.
- **Repro:** Set native Settings theme to OLED with an existing ui-prefs.json layout, restart the app, reopen dashboard Appearance: old dashboard theme stayed visible.
- **Fix:** UiPrefs.syncThemeFromConfig merges only the theme object via AppearanceCore.prefsFromConfig (preserving other keys, replacing malformed input); SettingsActivity calls it; legacy aliases and malformed files are handled by AppearanceCore.
- **Regression:** AppearanceCoreTest tests configMirrorFollowsDashboardLook, nativeConfigRoundTripsIntoDashboardPrefs, persistenceAfterRestartIsStableAndMalformedSafe; Node guard checks wiring.
- **CI:** Phase 1 remote d931dfd999 Build run 51930140690 success.
- **Device state:** Device restart/persistence after real process kill is NOT VERIFIED (no adb/device).
- **Limitations:** Concurrent dashboard save during the same millisecond as native write is not stress-tested on device; file lock serializes in-process writes.
- **Status:** Fixed — needs device check

### 3. Component primitives could drift from tokens or motion preferences
- **Report:** Phase 1 component foundation review: no shared native/web primitives existed for stacks, rows, chips and state badges using the --nx-* contract.
- **Cause:** CSS had component-specific rules; no reusable primitive section or reduced-motion guarantee for new primitives.
- **Repro:** Search dashboard.css for .nx-stack/.nx-chip/.nx-state before Phase 1: absent; raw hex was possible in ad-hoc rules.
- **Fix:** Added .nx-stack/.nx-row/.nx-chip/.nx-state primitives using only --nx-* tokens, state variants and prefers-reduced-motion guard; no raw hex in the block.
- **Regression:** tests/appearance-contract.test.cjs checks tokens only, reduced-motion and no raw hex; existing design-token lint remains green.
- **CI:** Phase 1 remote d931dfd999 Build run 51930140690 success.
- **Device state:** Rendered appearance across all 13 skins is NOT VERIFIED locally (Chromium absent); weekly visual.yml gate.
- **Limitations:** Primitives cover layout/chip/state only; no new dependency or Material/Compose component added.
- **Status:** Fixed — needs device check

### 4. Android bottom navigation lacked the five target destinations
- **Report:** Phase 0 §16.2/§16.7: native shell exposed only Overview/Apps/Settings tabs, with Cluster and other screens outside the main destinations.
- **Cause:** MobileUi.page hardcoded a three-tab list; no shared destination contract or mapping from activity to selected tab.
- **Repro:** Open native app: bottom bar shows Overview/Apps/Settings only; ClusterActivity has no matching tab identity.
- **Fix:** Added AndroidNavCore with exactly five ordered destinations (Home, Devices, Apps, Activity, Settings) and selectedId/destination helpers; MobileUi builds tabs from it; MainActivity=Home, ClusterActivity=Devices, ActivityActivity=Activity, SettingsActivity=Settings.
- **Regression:** tests/ui-rebuild-2-phase2.test.cjs + AndroidNavCoreTest JVM cases; existing i18n bottom-nav test remains green.
- **CI:** Phase 2 remote f9d6518406 Build run 51932658140 completed success.
- **Device state:** Emulator/device navigation, back-stack and RTL tab layout are NOT VERIFIED (no adb/emulator).
- **Limitations:** Kotlin compilation/JVM tests verified in CI only (no JDK locally); no new Android dependencies.
- **Status:** Fixed — needs device check

### 5. Activity destination was missing from native navigation
- **Report:** Phase 0 Android target navigation: target five destinations include Activity; no native screen showed current job and recent service output.
- **Cause:** Jobs/Supervisor log rings were only surfaced inside MainActivity sheets; no dedicated destination or manifest entry.
- **Repro:** Tap bottom nav before Phase 2: no Activity tab; recent service output required opening Home → Service logs sheet.
- **Fix:** Added ActivityActivity (localized via new nav_activity/activity_* strings in EN/PT-BR/AR), registered in AndroidManifest, shows live Jobs state and recent service/job log lines with copy action; added to tests/i18n-migrated.txt.
- **Regression:** tests/ui-rebuild-2-phase2.test.cjs checks source/manifest/i18n; tests/i18n.test.cjs passes migrated-screen hardcoded-text check.
- **CI:** Phase 2 remote f9d6518406 Build run 51932658140 success.
- **Device state:** Live log refresh on a real Android phone is NOT VERIFIED (no adb/device); activity refresh uses existing Jobs/Supervisor state only.
- **Limitations:** Read-only screen; no new backend route; device performance of 2s polling not measured on phone.
- **Status:** Fixed — needs device check

### 6. Cluster screen was not the canonical Devices destination
- **Report:** Phase 0 duplicate/consolidation map: cluster → Devices in both web and Android target navigation.
- **Cause:** ClusterActivity opened with its own title/back stack and Settings linked to DashboardActivity cluster page, creating parallel entry points.
- **Repro:** Before Phase 2: Devices destination absent in native bottom bar; Settings cluster row opened web dashboard; Cluster page had back arrow instead of tab identity.
- **Fix:** ClusterActivity now uses nav_devices title and selected Devices class without back arrow; Home quick-action duplicate Phones/Cluster removed; Settings cluster row opens ClusterActivity.
- **Regression:** tests/ui-rebuild-2-phase2.test.cjs; existing cluster-call/device-look/device-control tests remain green.
- **CI:** Phase 2 remote f9d6518406 Build run 51932658140 success.
- **Device state:** Real-device cluster pairing/failover flows are NOT VERIFIED (no adb/phone); source behavior preserved.
- **Limitations:** No API/route contract changed; DashboardActivity cluster deep links remain for web-only management.
- **Status:** Fixed — needs device check

### 7. Module cards lacked one contextual primary action derived from business cores
- **Report:** REQ-140 §16.6 and Phase 2 directive: one module primary action must be contextual (install/enable/start/update/manage) from ServiceControlCore/ModuleReadinessCore, never inferred from switch alone.
- **Cause:** AppsActivity refresh decided button visibility with ad-hoc flags and had no Start action for an installed stopped module; state logic lived in the Activity.
- **Repro:** Install then stop a module: card showed no contextual Start; enabled module with stopped daemon had no primary action matching ServiceControlCore.switchOn.
- **Fix:** Added pure ModuleActionCore.decide(Input) using ServiceControlCore.switchOn + ModuleReadinessCore.Readiness + update/job state; AppsActivity computes a decision per card, repaints primary emphasis, shows Start/Turn on contextually and keeps existing enablement guards.
- **Regression:** tests/ui-rebuild-2-phase2.test.cjs + ModuleActionCoreTest four JVM cases (stopped/running/blocked/busy/update/indexed state).
- **CI:** Phase 2 remote f9d6518406 Build run 51932658140 success.
- **Device state:** Tapping Start/Turn on and observing real services is NOT VERIFIED on device (no adb); server restart path uses existing ServerService.restart seam.
- **Limitations:** Sleeping/wake primary action remains owned by existing hibernation/wake surfaces; core enum lists lifecycle controls without a second controller.
- **Status:** Fixed — needs device check

### 8. Android Settings had duplicate cluster/terminal/updates/notification entry points
- **Report:** Phase 0 §16.4 duplicate entry matrix and Phase 2 directive: canonical Settings groups with duplicate entry points consolidated.
- **Cause:** SettingsActivity repeated cluster rows twice, terminal row twice, two updates paths (Server self-update row + Updates group + About link), and notification channels lived on Home instead of Settings.
- **Repro:** Before Phase 2: grep SettingsActivity showed duplicated settings_cluster and settings_terminal rows and DashboardActivity updates links; MainActivity contained notification channel row.
- **Fix:** Consolidated Settings groups: one cluster row opening ClusterActivity, one Terminal destination row, one Updates workflow (removed Server/About duplicates), notification channels moved to Settings Phone & permissions group; MainActivity duplicate removed.
- **Regression:** tests/ui-rebuild-2-phase2.test.cjs counts rows and verifies notification editor lives only in Settings; tests/i18n.test.cjs + ui-overflow checks remain green.
- **CI:** Phase 2 remote f9d6518406 Build run 51932658140 success.
- **Device state:** Visual grouping and touch targets on a real Android device are NOT VERIFIED (no emulator); native Settings smoke test owed.
- **Limitations:** No routes/backends changed; existing dashboard SSH/updates pages remain reachable through their canonical destinations.
- **Status:** Fixed — needs device check

### 9. Web duplicate databases view declaration
- **Report:** Phase 0 §16.3/§16.4: dashboard had 30 <section data-view> declarations with databases duplicated; Phase 3 directive requires dedupe.
- **Cause:** The 'How to add a page' JS comment repeated a real <section data-view="databases"> example, so the declaration scan counted the real view twice.
- **Repro:** Before Phase 3: regex <section data-view="databases"> matched two locations (markup and JS comment); view declaration list had 30 entries for 29 unique ids.
- **Fix:** Changed the instruction comment example to example/renderExample so the real databases view is declared once; kept seven-section shell and one nav entry per page.
- **Regression:** tests/ui-rebuild-2-phase3.test.cjs asserts view declarations unique and databases count 1; existing ui-shell/navigation-ia/control-panel tests remain green.
- **CI:** Phase 3 remote 30da718131 Build run 51933902017 (in progress at audit write; see Phase 5 record for verdict).
- **Device state:** No runtime device/browser check needed for declaration scan; rendered DOM still NOT VERIFIED locally (Chromium absent).
- **Limitations:** No route/API removed; hash #databases unchanged.
- **Status:** Fixed — needs device check

### 10. Web component primitives were scattered and stale data could look fresh
- **Report:** REQ-140 §16.8 web component architecture: one component model for states/badges/tables/dialogs inside the single-file shell; never present stale data as fresh.
- **Cause:** State markup was ad-hoc per renderer and refresh failure only changed a banner; visible view had no busy/stale/fresh state marker.
- **Repro:** Force a poll failure on a visible page: old content remained with no data-state stale marker; no shared NX registry existed.
- **Fix:** Added NX registry (loading/empty/error/stale/offline/busy states, badge/table/dialog renderers, DOM setState/markFresh/markStale) in a new end-of-script section; noteNodeError marks stale/fresh; refresh marks busy while rendering; token-only CSS variants.
- **Regression:** tests/ui-rebuild-2-phase3.test.cjs exercises NX via node:vm and asserts stale/fresh/busy wiring; existing dashboard-syntax/shell tests remain green.
- **CI:** Phase 3 remote 30da718131 Build run 51933902017 (in progress at audit write; see Phase 5 record).
- **Device state:** Rendered visual state appearance is NOT VERIFIED locally (no Chromium); VM/DOM contract tests pass.
- **Limitations:** Existing renderers still use their established helper markup where tested; NX is the registry and state mechanism, not a wholesale replacement of tested HTML.
- **Status:** Fixed — needs device check

### 11. Polling could lose query/filter/form state and focus after a re-render
- **Report:** REQ-140 §16.8: polling must preserve scroll, query/filter, focus and form state; Phase 0 baseline had keepScroll restoring only scroll/focus.
- **Cause:** keepScroll restored scroll and focus path only; input/select values replaced by a poll render were not snapshotted/restored.
- **Repro:** Type a filter/search value, let a poll re-render replace its node, observe value reset; poll-scroll vm test only covered scroll/focus before Phase 3.
- **Fix:** keepScroll now snapshots stable-keyed inputs/textareas/selects in the visible view before a poll render and restores values/checked state afterward, skipping password fields; scroll/focus restoration remains.
- **Regression:** tests/ui-rebuild-2-phase3.test.cjs and existing tests/poll-scroll.test.cjs both pass; password exclusion asserted.
- **CI:** Phase 3 remote 30da718131 Build run 51933902017 (in progress at audit write; see Phase 5 record).
- **Device state:** Real browser IME/caret behaviour on mobile is NOT VERIFIED locally (no Chromium); VM contract covers values and checked state.
- **Limitations:** Password fields intentionally never enter the snapshot; non-stable-keyed fields (no id/data-input/name) are not snapshotted.
- **Status:** Fixed — needs device check

### 12. Settings self-update and app updates had parallel workflows in Android
- **Report:** Phase 0 §16.4 and Phase 2 directive: updates one workflow.
- **Cause:** Server group had settings_update row directly invoking Updater while Updates group already owned status/check/install; About row opened dashboard updates page.
- **Repro:** Before Phase 2: Settings showed 'Update Phone Server' row plus 'App updates' group plus About updates row performing overlapping entry points.
- **Fix:** Removed Server settings_update row and About dashboard updates link; Updates group is the single native workflow (status + contextual action) and dashboard updates remains for web module catalog updates.
- **Regression:** tests/ui-rebuild-2-phase2.test.cjs asserts removed duplicates and single updates workflow; settings update tests remain green.
- **CI:** Phase 2 remote f9d6518406 Build run 51932658140 success.
- **Device state:** Native APK download/install confirmation dialog on device is NOT VERIFIED (no adb/device).
- **Limitations:** Dashboard module updates page stays live for web because it serves catalog modules; the Android workflow covers app updates.
- **Status:** Fixed — needs device check

### 13. Android notification editor entry point was duplicated on Home and Settings
- **Report:** Phase 0 §16.4 and Phase 2 directive: notifications one editor.
- **Cause:** MainActivity added a Notification channels row while Settings also exposed the same channel settings, and Cluster live notifications linked to dashboard phone/notifications.
- **Repro:** Before Phase 2: notification channel row appeared on Home and Settings; two entry points opened the same editor.
- **Fix:** Kept one native notification channel editor under Settings → Phone & permissions; removed Home duplicate; per-service notify policies remain in module Manage sheets and dashboard settings notification policies.
- **Regression:** tests/ui-rebuild-2-phase2.test.cjs asserts MainActivity has no settings_notif_channel and Settings has it; existing notification tests pass.
- **CI:** Phase 2 remote f9d6518406 Build run 51932658140 success.
- **Device state:** Android system notification channel screen on device is NOT VERIFIED (no adb/device).
- **Limitations:** Cluster live notification deep link stays on Devices as device-specific live view, not a duplicate channel editor.
- **Status:** Fixed — needs device check

### 14. SSH/Terminal had two Settings entry points on Android
- **Report:** Phase 0 §16.4 and Phase 2 directive: SSH/Terminal one destination.
- **Cause:** SettingsActivity listed Terminal & access history in both Services & connections and Access & security groups.
- **Repro:** Before Phase 2: two Settings rows referenced the same DashboardActivity ssh page.
- **Fix:** Kept one terminal destination row under Services & connections (opens DashboardActivity ssh); removed Access & security duplicate.
- **Regression:** tests/ui-rebuild-2-phase2.test.cjs counts settings_terminal rows = 1; ui-overflow test still verifies DashboardActivity.open(this, ssh).
- **CI:** Phase 2 remote f9d6518406 Build run 51932658140 success.
- **Device state:** Terminal WebView input/SSH on device is NOT VERIFIED (no adb); existing web terminal tests pass.
- **Limitations:** Deep link hash #ssh and dashboard page unchanged.
- **Status:** Fixed — needs device check

### 15. Appearance editor duplicated in native Settings groups and dashboard controls
- **Report:** Phase 0 §16.4: appearance one contract; Phase 1 established unified contract.
- **Cause:** Native Settings had one theme segmented control but dashboard/sidebar also offered theme mode/theme customizer without a shared explanation; Config.appearance shadowed dashboard.
- **Repro:** Before Phase 1: changing dashboard theme updated ui-prefs but native palette read Config; native Settings only changed Config, causing divergent appearance.
- **Fix:** AppearanceCore is the single contract; native Settings theme control writes canonical ui-prefs and Config mirror; dashboard Appearance tab remains the canonical visual editor and quick theme buttons call the same prefs contract.
- **Regression:** tests/appearance-contract.test.cjs and tests/appearance-application.test.cjs; existing dashboard-prefs/appearance tests remain green.
- **CI:** Phase 1 remote d931dfd999 Build run 51930140690 success.
- **Device state:** Real-device dynamic colour/OLED true-black rendering is NOT VERIFIED (no adb); VM/unit contract tests pass.
- **Limitations:** Sidebar quick colour-mode button remains a convenience trigger on the same prefs contract, not a second appearance store.
- **Status:** Fixed — needs device check

### 16. Web seven-section shell could regress during reconstruction
- **Report:** Phase 0 §16.8 / Phase 3 directive: keep the seven-section IA; preserve // ---- section ---- markers and test boundaries.
- **Cause:** Reconstruction touched dashboard.html and CSS; existing tests slice script by markers and count nav groups.
- **Repro:** Run tests/ui-rebuild-2-phase3.test.cjs + ui-shell/navigation-ia/control-panel tests after editing dashboard.html.
- **Fix:** Kept all existing // ---- markers unchanged, added NX in a new end-of-script section after tested slices, preserved seven nav groups and one nav entry per page, and removed only the duplicate comment declaration.
- **Regression:** tests/ui-rebuild-2-phase3.test.cjs, tests/ui-shell.test.cjs, tests/navigation-ia.test.cjs, tests/control-panel.test.cjs, tests/dashboard-syntax.test.cjs.
- **CI:** Phase 3 remote 30da718131 Build run 51933902017 (in progress at audit write; see Phase 5 record).
- **Device state:** Rendered 320/360/390/412/768/1024/1280 viewports not re-screenshotted locally (no Chromium).
- **Limitations:** Rendered responsive matrix remains weekly visual.yml acceptance gate.
- **Status:** Fixed — needs device check

### 17. Mock/route contract parity after UI changes
- **Report:** Binding gate: preserve API routes/payloads/contracts + route-snapshot/mock parity.
- **Cause:** UI changes touched dashboard.html and native files; route source was not changed but snapshot and mock tests must still match.
- **Repro:** Run node tools/dashboard-routes.mjs --check; run node --test tests/dashboard-route-snapshot.test.cjs tests/dashboard-routes.test.cjs tests/dashboard-mock.test.cjs.
- **Fix:** No route declarations added/removed; all route snapshot (218 entries, 0 duplicates) and mock suites stayed green across Phases 1-3.
- **Regression:** tests/dashboard-route-snapshot.test.cjs, tests/dashboard-routes.test.cjs, tests/dashboard-mock.test.cjs; full node suite green.
- **CI:** Phase 1-3 CI runs 51930140690 and 51932658140 success; Phase 3 51933902017 pending at audit write.
- **Device state:** No device check applicable; contracts are compile/Node-tested.
- **Limitations:** Mock fixtures updated only where earlier phases required (none in Phase 3).
- **Status:** Fixed — needs device check

### 18. No new Android dependencies and business cores preserved
- **Report:** Binding principle: no Compose/Material/new Android libs; preserve ServiceControlCore, ModuleReadinessCore, AppUpdatesCore, StateOrderCore, AppearanceCore, ModuleOpenCore, Jobs and domain routes.
- **Cause:** Structural rebuild could tempt a new dependency or duplicated service controller.
- **Repro:** Inspect build.gradle dependencies and grep new core imports; run tests/apps-update/core JVM suites in CI.
- **Fix:** All new logic lives in Android-free AndroidNavCore/ModuleActionCore using existing cores; no build.gradle dependency added; existing core tests untouched except new AppearanceCoreTest cases.
- **Regression:** tests/ci-portability.test.cjs, existing core JVM tests via CI, and new AndroidNavCoreTest/ModuleActionCoreTest/AppearanceCoreTest; preflight 8/8.
- **CI:** Phase 1-3 CI successful for e503298/d931dfd and 9ea0310/f9d6518406; Phase 3 pending.
- **Device state:** JVM compile/tests are CI-only (no JDK locally), not locally verified.
- **Limitations:** No new third-party Kotlin libraries; framework views only.
- **Status:** Fixed — needs device check

### 19. Security gates must not be weakened
- **Report:** Binding term: security gates must not weaken during UI rebuild.
- **Cause:** UI rebuild could weaken permission/audit/route/mock guards or bypass protected service control.
- **Repro:** Review diff: no permission catalog weakened; ServiceControlCore still decides service actions; route snapshot unchanged; preflight 8/8.
- **Fix:** Kept all security and route tests intact; ModuleActionCore delegates runtime decisions to ServiceControlCore.switchOn; no new network/external dependency; no secret exposed.
- **Regression:** tests/permission-center/permissions-declarations/route-snapshot/mock/service-control tests pass; preflight 8/8.
- **CI:** CI runs on Phases 1-2 success; Phase 3 pending at audit write.
- **Device state:** Device permission grant flows remain NOT VERIFIED (no adb).
- **Limitations:** Security gates unchanged; no suppression added to tests.
- **Status:** Fixed — needs device check

### 20. Rendered Playwright/Chromium visual acceptance (desktop/mobile, RTL/LTR, dark/light, states)
- **Report:** Binding Phase 5 acceptance: Playwright mock-server screenshots and console/network/pageerror/overflow assertions across viewports and states.
- **Cause:** Sandbox has no Chromium/Playwright binary; cannot launch browser or capture rendered screenshots locally.
- **Repro:** Check which chromium/playwright; node -e require('playwright') fails / no browser executable; visual.yml CI is the weekly gate.
- **Fix:** No code change can unblock local Chromium; documented local evidence and kept existing visual-check matrices unchanged for CI visual.yml.
- **Regression:** Existing tests/dashboard-mock/visual-check.cjs matrices (comms/appearance/surface) plus visual.yml workflow; not executed locally.
- **CI:** Local: NOT RUN (no Chromium). CI visual.yml weekly gate; not claimed green for this commit here.
- **Device state:** Rendered screenshots, console errors, network/pageerror/overflow assertions: BLOCKED — NOT VERIFIED locally.
- **Limitations:** Requires runner with Chromium/Playwright; device rendering still separate.
- **Status:** BLOCKED — NOT VERIFIED

### 21. Android emulator/device matrix (360/412/600/800dp portrait/landscape, font scale, dark/light/OLED, RTL/LTR)
- **Report:** Binding Phase 5 acceptance: Android emulator/UI tests and device-only checks labeled separately.
- **Cause:** Sandbox has no adb, emulator or Android device; no JDK/Android SDK for local instrumentation runs.
- **Repro:** which adb returns nothing; no emulator/devices attached; Gradle instrumentation tasks unavailable locally.
- **Fix:** No fake device results produced; all device checks labeled BLOCKED/NOT VERIFIED and JVM compilation/tests delegated to CI.
- **Regression:** CI JVM/JUnit runs cover pure cores; device scenarios not run locally.
- **CI:** CI Build runs on Phases 1-2 success; Phase 3 pending; instrumentation/device checks NOT RUN.
- **Device state:** All Android runtime/device checks: BLOCKED — NOT VERIFIED (no adb/emulator/device/JDK/Android SDK in sandbox).
- **Limitations:** Owner/device verification still owed: RG-P6/P7/P8, permission grants, Talk audio, MCP start, printer LAN, Android UI navigation/visuals.
- **Status:** BLOCKED — NOT VERIFIED

### 22. Remaining known limitations and carried defects
- **Report:** Phase 4 audit close-out: document what was not fixed or not verified rather than hiding it.
- **Cause:** AppsActivity still contains legacy hardcoded English labels outside the i18n-migrated screen list; rendered visual/device matrices need Chromium/device; main remains diverged from my-main as recorded in Phase 0.
- **Repro:** Run grep for hardcoded labels in AppsActivity; inspect docs/ROADMAP.md open items and docs/NOTES.md Open entries.
- **Fix:** No claim of full product localization or full device verification; remaining defects stay tracked in ROADMAP/NOTES with owners and next steps.
- **Regression:** Existing screens not in tests/i18n-migrated.txt are not claimed migrated; Phase 4 guard tests preserve honest status.
- **CI:** CI runs listed above; no CI red hidden.
- **Device state:** Device/Chromium/remaining i18n limitations: BLOCKED / NOT VERIFIED where noted.
- **Limitations:** Owner decisions needed for main sync/release and device access; follow-up work remains in roadmap queue.
- **Status:** Open
