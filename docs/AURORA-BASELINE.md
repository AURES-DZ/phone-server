# AURORA baseline (Phase 0) — inventory, duplication, evidence

Owner request `REQ-20261222-066` (Aurora Adaptive). **Phase 0 is discovery only:**
no restyling happened in this change. Screenshots are NOT VERIFIED — no browser run
was available in this environment, so none are claimed; the visual harness
(`tests/dashboard-mock/visual-check.cjs`) is the existing evidence path for P1+.

## Identity lock

- Repo: `AURES-DZ/phone-server`, branch `my-main` (never `main`).
- Baseline HEAD at audit time: `766c499` (mirror-cast core) on top of the
  IPCAVOL/AUDIOQ/SIGN/SMSUX/APPROVE/PRINT/PERMWEB commits; working tree clean
  except this document.

## Measured baseline (24 December 2026, this host)

| Surface | Measured |
|---|---|
| Dashboard HTML | 1,146,956 B raw · 324,443 B gzip · 4 inline script blocks totalling 997,004 B (budgets in `tests/dashboard-syntax.test.cjs`) |
| Dashboard CSS | 140,344 B (`dashboard.css`) |
| i18n catalogue | 425,615 B · 122,038 B gzip; 738 `data-i18n*` attributes, ~1,225 `dt()/tx()` calls |
| Web views | 28 distinct `data-view` pages + dialogs (customize, widgets, command palette, guides) |
| Android | 258 Kotlin files, 9 `*Activity.kt` screens + `design.*` system (`MobileUi`/`UiTokens`) |
| Desktop | 3,383 lines (Rust + single-page UI): Camera, pairing, MacroPads |

## Inventory (what Aurora must not break)

- **Web:** 28 views (overview, modules, updates, settings×5 panes, files, databases,
  documents, domains, request-logs, mcp, mail, wol, desktop, repeater, ipcam,
  deploys, ssh, cameras, ddns, firewall, diagnostics, phone×9 panes, devices,
  ai×6 panes, features, vault, shares). Shell: sidebar/topbar/dock/mobile-bar,
  command palette, customize slideover, widget gallery, guide dialogs.
- **Android:** MainActivity, SettingsActivity, AppsActivity, ClusterActivity,
  DashboardActivity (WebView), DockScreen, LockActivity, PhonePermissionActivity,
  PhoneConfirmActivity + widgets. Shared `MobileUi` components and `UiTokens` skins.
- **Desktop:** main.rs commands (ui/run/webcam/pair/status/unpair), ui.html
  (Camera + pair + MacroPads cards), vcam virtual camera.

## Duplication & coupling found

- Three style universes already reconciled by tests: dashboard CSS skins,
  Android `UiTokens`, shares/direct-share tokens (`tests/token-parity.test.cjs`).
  Aurora must extend that gate, not add a fourth system.
- The same facts render in sidebar/topbar/dock/mobile-bar/palette from multiple
  templates; nav order is already single-sourced in `navPages()` for most surfaces.
- Poll-driven re-renders are safe since POLLUX-R1 (`keepScroll`); any motion work
  must preserve that contract and the edit-aware skip.
- i18n is catalogue-complete for static copy; JS-rendered copy is the remaining
  sweep (tracked in Interface & localisation).

## Risks

- Combinatorial surface: 13 skins × layouts × densities; token changes must pass
  `token-parity` + syntax budgets or the build goes red.
- Byte budgets are near their ceilings (html gzip budget 324,222+); Aurora tokens
  must land by consolidation, not accretion.
- RTL: logical properties are mostly migrated; motion/position code must be
  audited per component (P1), never assumed.

## Proposed breakdown AURORA-01..16 (acceptance in ROADMAP section)

01 token audit + parity extension · 02 motion tokens + reduced-motion · 03 living
heartbeat (real state only) · 04 server-core visual · 05 network viz (real data) ·
06 living service cards · 07 telemetry strip · 08 wake-listener viz (Runtime
Guardian link) · 09 dashboard shell polish · 10 modules surface · 11 files surface ·
12 devices/communications surface (MSC link) · 13 settings surface · 14 Android
token parity · 15 desktop surface · 16 perf budget + screenshot matrix gate.

No duplicate programme: EXP2/Signal Console items remain the shell reference;
Aurora renames/extends them through the token/motion layers above.
