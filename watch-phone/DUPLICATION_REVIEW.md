# Phone Server Visual Duplication Review

**Status**: Research/Design Artifact — Read-Only Analysis  **Date**: 2026-12-17  **Branch**: `docs/face-phone-server`  **Scope**: Android (MainActivity, MobileUi, SettingsActivity, AppsActivity, DockActivity/DockSettings, StatusWidget, UiWidgets) + `dashboard.html` (1.1MB) + `desktop/src/ui.html`

---

## Executive Summary

Phone Server maintains **three independent design systems** with no shared token source, resulting in ~65% visual/functional duplication across platforms. The Android app has a Kotlin-based design system (`MobileUi.kt`), the web dashboard embeds 14 themes + full component library in a single HTML file, and the desktop companion reimplements its own teal-themed token system. Settings, module/app management, status display, and widget UIs are reimplemented 2–3 times with divergent behaviour.

**Priority**: Consolidate to **one token source + one component specification** consumed by all three surfaces.

---

## Duplication Inventory (Ranked by Impact)

### 🔴 DUP-001: Three Independent Design Token Systems
**Impact**: **Critical** — Colours, spacing, typography, radius, shadows, motion defined 3× with drift  
**Locations**:
- Android: `MobileUi.kt` lines 499–600 (`design` object: `Palette`, `TypeStyle`, `Space`, `Shape`, `Motion`, `ButtonKind`, `CardKind`, `Tone`)
- Web: `dashboard.html` lines 41–78 (`:root` + 14 `[data-skin]` blocks, 80+ CSS custom properties)
- Desktop: `desktop/src/ui.html` lines 6–156 (`:root` with `--color-*`, `--font-*`, `--space-*`, `--radius-*`, `--motion-*`, `--shadow-*`, `--bp-*`, `--z-*`)

**Divergence Examples**:
| Token | Android | Web (ps-dark) | Desktop (dark) |
|-------|---------|---------------|----------------|
| Primary | `p.primary` (dynamic) | `--accent: #a6a2ff` | `--color-primary: #7DD8C0` (teal) |
| Surface | `p.surfaceContainer` | `--surface: #18191e` | `--color-surface-container: #1A2122` |
| Success | `p.success` | `--ok: #4ade80` | `--color-success: #86D993` |
| Warning | `p.warning` | `--warn: #fbbf24` | `--color-warning: #F5BF6B` |
| Error | `p.error` | `--bad: #f87171` | `--color-error: #FFB4AB` |
| Radius LG | `Shape.LG = 28` | `--radius-lg: 16px` | `--radius-xl: 28px` |
| Motion | `Motion.MEDIUM = 240ms` | `--duration-normal: 200ms` | `--motion-medium: 300ms` |

**Merge Proposal**: Create `assets/design-tokens.json` as **single source of truth** (colour scales, spacing, type scale, radius, shadows, motion, breakpoints, z-index). All three platforms consume at build time:
- Android: Gradle task → `DesignTokens.kt` (data classes)
- Web: Injected into `dashboard.html` at build (replace `:root` blocks)
- Desktop: Included at compile (Rust `include_str!` or generate `.css.ts`)

**Acceptance Criteria**: 
- [ ] Single JSON file defines all 14 web themes + desktop light/dark + Android dynamic palettes
- [ ] `grep -r "primary\|accent\|success\|warning\|error" --include="*.kt" --include="*.html" | grep -v "design-tokens.json" | grep -v "\.json"` returns only consumption sites
- [ ] Changing a token in JSON updates all 3 platforms without manual edits
- [ ] All 14 web themes render identically before/after (visual regression test)

---

### 🔴 DUP-002: Component Library Reimplemented 3×
**Impact**: **Critical** — Buttons, cards, switches, badges, dialogs, gauges, lists, toasts built independently  
**Component Mapping**:

| Component | Android (`MobileUi.kt`) | Web (`dashboard.html`) | Desktop (`ui.html`) |
|-----------|------------------------|------------------------|---------------------|
| Button | `UiButton` (6 kinds) | `.btn` + 6 variants (primary, danger, warn, ghost, tonal, text) | `button` + 5 classes (primary, tonal, outlined, text-btn, danger) |
| Card | `design.card()` (3 kinds) | `.card` (single) | `.card` (single) |
| Switch | `M3Switch` (custom draw) | `.switch` (CSS-only) | `<input type="checkbox">` (native) |
| Badge/Pill | `Pill` + `MobileUi.pill()` | `.badge` (7 states) | — |
| Banner/Notice | `MobileUi.banner()` | `.notice` (4 tones) | `#notice` (toast) |
| Gauge/Stat | `GaugeTile` + `RingGauge` | `.stat` + `.meter` + `.spark` | `.stats` + CSS-only |
| Dialog/Sheet | `design.sheet()` (bottom sheet) | `<dialog>` + `.settings-pane` | `<fieldset>` |
| List Row | `MobileUi.listRow()` | `.item` + `.conn-row` | — |
| Action Tile | `MobileUi.actionTile()` | `.mod` + `.mod-foot` | — |
| Progress Ring | `RingGauge` (animated) | `.meter` + `.spark` | `<input type="range">` |
| Toast/Snackbar | `design.snackbar()` | `.toast` | `#notice` |
| Avatar | `IconView` + `module-avatar` | `.avatar` + `.module-avatar` | — |
| Chips | `design.chip()` + `FlowLayout` | `.chip` + `.chips` | — |
| Tabs/Segmented | — | `.seg` + `.dash-tabs` | — |

**Merge Proposal**: Define **component specification** in `docs/COMPONENT_SPEC.md` with:
- Anatomy (slots, states, variants)
- Token mappings (which design tokens each part uses)
- Behaviour (keyboard, focus, RTL, reduced motion, touch targets)
- Accessibility requirements (ARIA, TalkBack)

Generate platform-specific implementations from spec:
- Android: `DesignSystem.kt` consuming `DesignTokens.kt`
- Web: `dashboard.html` CSS/JS using token CSS variables
- Desktop: `ui.html` CSS using token CSS variables

**Acceptance Criteria**:
- [ ] Button: 6 variants render identically across platforms (visual diff < 2px)
- [ ] Switch: State (on/off/disabled) reads by shape not colour on all platforms
- [ ] Card: 3 elevation levels consistent; hover/focus states match
- [ ] Dialog/Sheet: Focus trap, ESC close, Enter confirm on all platforms
- [ ] Reduced motion: All animations instant on all platforms (`prefers-reduced-motion`)

---

### 🟠 DUP-003: Settings Screens Duplicated Across Android + Web + Dock
**Impact**: **High** — Same settings appear in 2–3 places with different UI, wording, behaviour  
**Duplicated Sections**:

| Setting | Android (`SettingsActivity.kt`) | Web (`dashboard.html` Settings pane) | Dock (`DockSettings.kt`) |
|---------|--------------------------------|--------------------------------------|--------------------------|
| Theme/Appearance | — (web only) | Full Customize panel (14 themes, 6 fonts, 3 densities, 3 radii, 3 shadows, backgrounds) | Clock face (6), Accent (8 + dynamic), OLED care (5 toggles) |
| Language | `LocaleCore` (system, en, pt-BR, ar) | `ps.lang` + selector in sidebar footer | — |
| Screen On/Timeout | `keepScreenOn`, `burnInProtection`, `standbyMinutes` | — | Night mode, Screen off hours, Auto-dim |
| Auto-start | `autostart` | — | Open when charging |
| Silent/Vibration | `silentMode` | — | — |
| SSH | `sshEnabled`, `sshPort` | — | — |
| Web Dashboard | `webEnabled` | — | — |
| Tailscale | `tailscaleEnabled`, hostname, auth key | — | — |
| Wi-Fi Repeater | `repeaterEnabled` + network details sheet | — | — |
| Cloudflare Tunnel | `tunnelToken` | — | — |
| DNS | `appsDns` + presets | — | — |
| MCP | `mcpEnabled`, `mcpAllowWrite`, `mcpToken` | — | Tile: AI |
| Credential Vault | Full CRUD (add/view/delete) | — | — |
| Backup/Restore | Native backup, copy to downloads, restore | — | — |
| App Lock | PIN, biometric, timeout | — | — |
| Battery Optimisation | `background` (ignore optimisations) | — | — |
| Service Protection | `serviceProtection` | — | — |
| Silent Installs | `PhoneAdmin.owner` check | — | — |
| **Updates** | `refreshUpdates()` + install/download | **Updates page** (full module/app update UI) | **Tile: Updates** |

**Critical Conflicts**:
- **Updates**: Android shows single app update check; Web shows full module list with per-app Update buttons + "Update all"; Dock shows only a tile with count. Three different mental models.
- **Theme**: Web has 14 themes + deep customization; Dock has 6 clock faces + 8 accents + OLED care; Android has no theme picker (follows web via WebView? No — native).
- **Language**: Android uses `LocaleCore` (4 options); Web uses `ps.lang` (3 options + system); Dock inherits system.

**Merge Proposal**: 
1. **Single Settings Schema** (`assets/settings-schema.json`) defining every setting: key, type, label, description, platform availability, validation, restart required.
2. **Platform Adapters**: Each platform renders from schema using its component library.
3. **Canonical Locations**: 
   - Web = full settings (all platforms manageable)
   - Android = quick toggles + deep links to web for complex flows (vault, backup, MCP token)
   - Dock = clock-specific only (face, accent, night, OLED care, charging behaviour)

**Acceptance Criteria**:
- [ ] Settings schema covers 100% of current settings across 3 platforms
- [ ] Android SettingsActivity delegates complex flows to web via `DashboardActivity.open("settings#vault")`
- [ ] DockSettings only contains clock/display settings (14 items vs current 40+)
- [ ] Update flow: single "Check for updates" entry point → web Updates page for details
- [ ] Language: single source (Android `LocaleCore` + web `ps.lang` sync via same backend pref)

---

### 🟠 DUP-004: Module/App Management Duplicated (AppsActivity ↔ dashboard.html Modules)
**Impact**: **High** — Two full-featured module browsers with install/update/open/remove  
**Current State**:
- **Android `AppsActivity`** (965 lines): Search, filter, categories, install from `apps.json`, update via `AppUpdates`, open/remove, storage picker, pending install handling
- **Web `#modules`** (`dashboard.html` ~400 lines): Category grid, module cards with avatar/title/desc/resources/footer actions, update badges, "Update all" batch, check updates, flash animation

**Divergence**:
- Android: Native Alpine `apk` install, shows storage size, proot status
- Web: Shows module status badges (running/starting/backoff/failed/sleeping), resource meters (CPU/RAM/storage), deploy actions
- Both: Install → shows progress → success toast; Update → shows progress → refresh

**Merge Proposal**:
- **Canonical Module Model**: `apps.json` + `AppDef` + `ModuleStatus` (single source)
- **Android**: Thin native shell → WebView for module list (reuse web `#modules` rendering) + native install/update callbacks via JS bridge
- **Web**: Full module management (already complete)
- **Shared**: `AppUpdatesCore` logic already shared (JVM + Node tests)

**Acceptance Criteria**:
- [ ] Module list renders identically on Android (WebView) and Web
- [ ] Install/Update triggered from WebView calls Android `AppUpdates.install()` via bridge
- [ ] Progress toasts appear on Android native layer
- [ ] "Update all" works from both platforms
- [ ] No duplicate module card rendering code

---

### 🟠 DUP-005: Status/Overview Display Duplicated (MainActivity ↔ dashboard.html Overview ↔ StatusWidget ↔ DockScreen)
**Impact**: **High** — Four surfaces showing server vitals, services, cluster phones  
**Mapping**:

| Surface | Vitals | Services | Cluster Phones | Actions |
|---------|--------|----------|----------------|---------|
| `MainActivity` | Hero: CPU, RAM, Battery, Temp, Uptime | Running services as `ActionTile` grid | — | Start/Stop server, SSH, Web, Dock |
| `dashboard.html` Overview | 6 stat cards (CPU, RAM, Battery, Temp, Uptime, Net) | Service list with toggle switches | Node selector in top bar | Module actions, Deploy, Files |
| `StatusWidget` (home screen) | Battery, CPU, Temp, RAM (large) | Up to N rows (sorted: crashing → running) | Other phones as rows | Tap → Dashboard / Start server |
| `DockScreen` | Clock + tiles (Battery, CPU, RAM, Storage, Network, Uptime, Address, Tailscale, Alarm, Cluster, Date, AI, Updates) | — | Cluster tile shows count | Tap tile → expand? |

**Duplication**: 
- Vitals formatting (`WidgetModel.percent`, `WidgetModel.degrees`) duplicated in `MainActivity` hero
- Service list rendering: `MainActivity` uses `ActionTile`, `dashboard.html` uses `.item` + switch, `StatusWidget` uses `RemoteViews` rows
- Cluster phone data: `StatusWidget.Data` fetches cluster JSON; `dashboard.html` uses `/api/cluster`; `DockScreen` has cluster tile

**Merge Proposal**:
- **Shared ViewModel**: `OverviewModel` (Kotlin) → serialized to JSON for web/widget/dock
- **Android**: `MainActivity` consumes `OverviewModel` directly
- **Web**: `/api/overview` returns `OverviewModel` JSON → dashboard renders
- **Widget/Dock**: Consume same `/api/overview` or `OverviewModel` via `WidgetModel` transform

**Acceptance Criteria**:
- [ ] Single `OverviewModel` data class defines all vitals, services, cluster phones
- [ ] `MainActivity`, `/api/overview`, `StatusWidget`, `DockScreen` all derive from it
- [ ] Vitals formatting (percent, degrees, uptime) defined once in `OverviewModel` extensions
- [ ] Service status colours (running/starting/backoff/stopped) use L0–L3 risk tokens

---

### 🟡 DUP-006: Text/Translation Strings Duplicated (Android XML + dashboard-i18n.js + Dock string resources)
**Impact**: **Medium** — Same labels in 2–3 catalogues, drift inevitable  
**Evidence**:
- Android: `res/values/strings.xml` + `values-pt-rBR/strings.xml` + `values-ar/strings.xml`
- Web: `dashboard-i18n.js` (en, pt-BR, ar catalogues)
- Dock: Uses Android string resources (`R.string.dock_*`)

**Examples of Drift**:
| Key | Android | Web |
|-----|---------|-----|
| Settings | `settings_*` prefixes | `settings_*` in i18n but different keys |
| Updates | `settings_updates`, `settings_updates_available` | `updates_*` |
| Modules | `apps_*` | `modules_*` (different terminology!) |
| Dock | `dock_tile_server`, `dock_tile_battery` | — |

**Merge Proposal**: 
- **Single Source**: `assets/i18n/{en,pt-BR,ar}.json` (flat key-value)
- **Build-time**: Generate Android `strings.xml` + web `dashboard-i18n.js` + desktop (if needed)
- **Key Convention**: `feature.action` (e.g., `settings.updates.check`, `modules.install`, `dock.face.select`)

**Acceptance Criteria**:
- [ ] Single JSON per locale defines all user-visible strings
- [ ] Android `strings.xml` generated (not hand-edited)
- [ ] Web `dashboard-i18n.js` generated
- [ ] Zero hardcoded strings in Kotlin/JS (all via `getString()` / `i18n.t()`)
- [ ] `node --test tests/i18n.test.cjs` passes (catalogue parity)

---

### 🟡 DUP-007: CSS/JS Patterns Copied in dashboard.html (Internal Duplication)
**Impact**: **Medium** — Single file but repeated patterns that should be componentized  
**Examples in `dashboard.html`**:
- `.card` + `.pad` + `.mod` + `.job` + `.ipcam-stack` all similar container patterns
- `.btn` variants repeated inline instead of composed
- `.stat` + `.stat .k` + `.stat .v` + `.stat .s` repeated for each metric
- `.section-head` + `.mod-cat-head` + `.mod-head` similar header patterns
- `.row` + `.row.wrap` + `.grow` utility classes scattered
- Dialog structure: `.dlg-head` + `.dlg-body` + `.dlg-foot` repeated for each dialog type
- `@media (max-width: 860px)` blocks repeated in 15+ places

**Merge Proposal**: 
- Extract component CSS into named sections with `/* ---- Component: Name ---- */` markers
- Use CSS custom properties for variant configuration (already done for themes)
- Consider CSS layers or `@scope` when browser support allows

**Acceptance Criteria**:
- [ ] Each component has one canonical CSS block
- [ ] Variants controlled by CSS custom properties (e.g., `--card-elevation`)
- [ ] Media queries consolidated per breakpoint (single `@media` per breakpoint)
- [ ] File size reduced by ≥15% without functional change

---

### 🟢 DUP-008: Desktop Companion Uses Different Colour Theme (Teal vs Indigo)
**Impact**: **Low** — Brand inconsistency, but separate codebase  
**Current**: Desktop uses teal (`#7DD8C0`) primary; Android/Web use indigo (`#4f46e5`/`#a6a2ff`)  
**Merge Proposal**: Desktop consumes shared design tokens → uses `--accent` from active theme (indigo by default, but respects user's theme choice if synced)

**Acceptance Criteria**:
- [ ] Desktop `ui.html` reads `--accent` from shared tokens
- [ ] Desktop respects `prefers-color-scheme` + user theme override (if synced via pairing)
- [ ] Brand colour consistent across all three surfaces

---

## Cross-Cutting: Agent UI Components (New — From DESIGN_RESEARCH.md)
**Not yet duplicated but will be if not planned**: `IntentCard`, `ConfirmationDialog`, `PushToTalkButton`, `RiskBanner`, `AuditLogEntry` need to be specified **once** in component spec and implemented on all three platforms.

---

## Top 3 Items for PhoneExec (Immediate Action)

### 1. **DUP-001: Single Design Token Source** (Foundation for everything)
**Why**: All other merges depend on shared tokens. Without this, every component fix drifts again.  
**Effort**: 1–2 weeks (JSON schema, 3 build integrations, visual regression)  
**Owner**: Platform team (Android + Web + Desktop)  
**Deliverable**: `assets/design-tokens.json` + generated `DesignTokens.kt` + updated `dashboard.html` + updated `desktop/src/ui.html`

### 2. **DUP-002: Component Specification + Implementation Parity** (User-facing consistency)
**Why**: Buttons, switches, cards, dialogs behave differently on each platform → user confusion, accessibility gaps.  
**Effort**: 2–3 weeks (spec doc, 3 implementations, a11y audit)  
**Owner**: Design + Android + Web  
**Deliverable**: `docs/COMPONENT_SPEC.md` + `DesignSystem.kt` + updated `dashboard.html` CSS/JS + updated `desktop/src/ui.html`

### 3. **DUP-003: Settings Consolidation** (Reduce maintenance burden, fix update flow)
**Why**: 3 settings UIs with different mental models; Updates especially broken (3 different flows).  
**Effort**: 2 weeks (schema, Android delegation to web, Dock trim)  
**Owner**: Android + Web  
**Deliverable**: `assets/settings-schema.json` + refactored `SettingsActivity.kt` + trimmed `DockSettings.kt` + web Settings pane as canonical

---

## Measurement Checklist (All Items)

| Item | Metric | Target |
|------|--------|--------|
| DUP-001 | Token drift (manual diff) | 0 differences after generation |
| DUP-001 | Theme parity (14 themes) | Visual regression < 2px per theme |
| DUP-002 | Component parity (15 components) | Visual regression < 2px per variant per platform |
| DUP-002 | A11y score (axe-core + TalkBack) | 100% WCAG 2.1 AA on all platforms |
| DUP-003 | Settings keys in schema | 100% coverage of current settings |
| DUP-003 | Update flow entry points | 1 (web) → Android deep-links |
| DUP-004 | Module list code lines | ≤500 shared vs 2× current |
| DUP-005 | Overview data source | 1 `OverviewModel` → 4 consumers |
| DUP-006 | String catalogue parity | 0 missing keys across 3 locales |
| DUP-007 | dashboard.html size | ≤950KB (from 1.1MB) |
| DUP-008 | Desktop primary colour | Matches `--accent` from tokens |

---

## Appendix: File Inventory for Reference

### Android (Kotlin)
- `app/src/main/java/dev/phoneserver/MobileUi.kt` (644 lines) — Design system + components
- `app/src/main/java/dev/phoneserver/UiWidgets.kt` (291 lines) — M3Switch, RingGauge, LinearProgress, FlowLayout, AdaptiveGrid
- `app/src/main/java/dev/phoneserver/UiTokens.kt` — Motion, Tone, ButtonKind, CardKind, Haptic, Trailing, Icon, TypeStyle, Space, Shape, Palette
- `app/src/main/java/dev/phoneserver/MainActivity.kt` (814 lines) — Landing screen
- `app/src/main/java/dev/phoneserver/SettingsActivity.kt` (837 lines) — All settings
- `app/src/main/java/dev/phoneserver/AppsActivity.kt` (965 lines) — Module management
- `app/src/main/java/dev/phoneserver/DockActivity.kt` + `DockScreen.kt` + `DockSettings.kt` (329 lines) — Dock mode
- `app/src/main/java/dev/phoneserver/StatusWidget.kt` (323 lines) — Home screen widget
- `app/src/main/java/dev/phoneserver/DashboardActivity.kt` — WebView bridge

### Web (Single HTML)
- `app/src/main/assets/dashboard.html` (~11,000 lines / 1.1MB) — 14 themes, full component library, all pages
- `app/src/main/assets/dashboard-i18n.js` — i18n catalogues (en, pt-BR, ar)

### Desktop (Rust + HTML)
- `desktop/src/ui.html` (709 lines) — Teal theme, camera companion UI
- `desktop/src/ui.rs` — Rust-side UI logic

---

**End of Review**