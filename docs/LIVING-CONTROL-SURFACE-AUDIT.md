# LIVING CONTROL SURFACE — owner mission REQ-20261223-179 (phases 1–7)

Locked scope: repository `AURES-DZ/phone-server`, branch `my-main` only (never `main`, never force-push).
Baseline at Phase 1 start: local `7029c9e` / remote `e6f6beb`, working tree clean.
This programme extends AURORA (REQ-20261222-066) and EXP2/CP-R2; it does not add a second UI stack.

## Phase 1 — Audit (26 December 2026)

### Inventory (measured from this tree, not assumed)

| Surface | Evidence |
|---|---|
| Web dashboard | `app/src/main/assets/dashboard.html` = 1,216,080 B raw · 341,297 B gzip (level 9) · 4 inline script blocks = 1,051,977 B; `dashboard.css` = 158,208 B |
| Web views | 30 static `data-view` sections (overview, modules, updates, settings, files, databases, documents, domains, request-logs, mcp, mail, wol, desktop, repeater, ipcam, deploys, ssh, cameras, ddns, firewall, diagnostics, phone, devices, ai, features, vault, shares, comms, camera, example) plus dynamic template matches; 7-section control-panel shell from CP-R2 |
| Web tokens | `tokens.json` canonical; `tools/design-tokens.cjs` generates `dashboard.css` `DESIGN-TOKENS` region and `tokens.css`; 13 colour skins; EXP2 semantic palette; `--nx-*` aliases |
| Android | 10 `*Activity.kt` screens (Main, Settings, Apps, Cluster, Dashboard, Dock, Lock, MacroPad, Activity, SaveFile) plus `MobileUi`/`UiTokens`; 3 shipped string catalogues (EN/AR/PT-BR) |
| Desktop | Rust binary + single-page `desktop/src/ui.html`; DESKTOP2-R2 Files slice added 26 December 2026 (read-only) |
| Automated guards | 145 Node test files before this mission; JVM unit tests in `app/src/test/java/dev/phoneserver/`; CI `build.yml` (checks/apk/secrets) and `desktop.yml` (Linux/Windows checks) |
| Baseline CI evidence | Build 51969626296 on `2ab447d` = success (RAG-2 fixed); Build 51975736749 on `12349189` = checks failure fixed forward in `e6f6beb`; Desktop 51975736783 on `12349189` = success (Linux + Windows) |

Prior audits reused: `docs/AURORA-BASELINE.md`, `docs/AURORA-TOKENS.md`,
`docs/UI-REBUILD-2-DEFECT-AUDIT.md` (22 recorded defects), `docs/CONTROL-PANEL-REBUILD-REQ014.md`,
`docs/ANDROID-UI-REBUILD-REQ002.md`. Existing completed AURORA slices: 00 baseline, 01 tokens,
02 motion/reduced-motion, 03 heartbeat, 04 Server Core, 05 network viz, 06 service rings,
07 RED telemetry strip, 08 wake viz, 09 shell polish. Open: AURORA-10..16.

### Duplication, navigation and coupling audit

- Navigation destinations are already canonical in the seven-section shell (Overview; Devices & Cluster;
  Apps & Modules; Storage; Network; AI & Automation; System). Cluster lives in `devices`, terminal/SSH in
  `ssh`, updates in `updates`, settings in `settings` tabs; no duplicate destination is introduced here.
- Same facts render in sidebar/topbar/dock/mobile-bar/palette; `navPages()` remains single source and
  POLLUX-R1 preserves scroll/focus on poll redraws.
- Three token universes are reconciled by `token-parity`/`design-tokens-source`; mission tokens must extend
  `tokens.json` and be regenerated, never added as scattered literals.
- Existing live/health data comes from `/api/overview`, `/api/modules`, `/api/network`, `/api/metrics`,
  `/api/wake-listener`, `/api/phone/guardian`, `/api/rag/*`; no fabricated state is permitted.

### Recorded gaps / defects to address in phases 2–7

1. **Token names vs mission contract:** `tokens.json` has colour, typography, spacing, radius, motion,
   shadow, breakpoints and EXP2 semantics, but no emitted `--state-*` aliases for the requested semantic
   states (idle/loading/active/inactive/stopped/starting/stopping/degraded/failed/unavailable/disconnected),
   no explicit `--elevation-0..5` aliases, no `--motion-*`/`--easing-enter`/`--easing-exit` aliases, and
   no `--focus-ring` alias. (Phase 2)
2. **Overview:** Server Core + heartbeat exist, but there is no unified living topology over real cluster /
   computers / services, no live activity timeline and no prioritized quick-operations strip on Overview.
   (Phase 4)
3. **Feature surfaces:** AURORA-10 Modules, AURORA-11 Files, AURORA-12 Devices/Communications, AURORA-13
   Settings remain open; polish must be token-only and preserve DOM/actions. (Phase 5)
4. **Motion/feedback:** heartbeat/rings/network flow have reduced-motion guards, but new state transitions
   need explicit reduced-motion and pending/feedback checks. (Phase 6)
5. **Visual QA:** no Chromium/Playwright browser binary, no `adb`/`emulator`/JDK on this Linux host; rendered
   web screenshots (1440/1280/1024/768/430/390/360, dark+light, AR RTL + EN LTR) and Android screenshots
   are **BLOCKED / NOT VERIFIED** here. Existing `visual.yml` weekly CI and `tests/dashboard-mock/visual-check.cjs`
   remain the evidence path; no screenshot is claimed without a real run.
6. **Desktop:** Windows/Linux Desktop CI is green for R2 Files; rendered desktop UI remains NOT VERIFIED;
   Talk controls/settings view/AUDIOQ display remain (tracked in DESKTOP-PARITY-AUDIT).

### Phase plan and acceptance gates

| Phase | Scope | Gate |
|---|---|---|
| Phase 1 Audit | this document + inventory/duplication/gap evidence | `tests/living-surface.test.cjs` audit guard |
| Phase 2 Design Foundation | state/motion/elevation/focus tokens in `tokens.json`, regenerate CSS, style guide `docs/LIVING-CONTROL-SURFACE.md`, drift test | `design-tokens-source`, `aurora-tokens`, `living-surface` |
| Phase 3 Core Shell | canonical nav/keyboard/focus/motion audit + token-only shell polish if a real gap is found | existing shell/nav/i18n/syntax tests |
| Phase 4 Overview | living topology + live activity + quick operations from real overview/cluster/desktop data, honest empty/offline states | `living-surface` VM/render guards, budgets |
| Phase 5 Feature Screens | AURORA-10..13 token-only polish slices with before/after selectors and guards | module/files/devices/settings tests + perf budgets |
| Phase 6 Motion & Feedback | pending/service transitions, reduced-motion and notification/feedback consistency | motion/a11y VM guards |
| Phase 7 QA & Refinement | full CI green runs, defect fixes, honest visual-QA limitation record | Build + Desktop + docs/roadmap/handoff |

No phase is declared complete without its commit, non-force push to `my-main`, and CI verdict checked via
GitHub API in-context. Device/Chromium checks stay **BLOCKED / NOT VERIFIED** until a real run exists.
