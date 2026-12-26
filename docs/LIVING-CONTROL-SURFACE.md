# Living Control Surface — design system and working style guide (REQ-20261223-179)

Visual thesis: **AURORA / OBSIDIAN OPERATIONS** — calm, precise infrastructure control on deep
charcoal/graphite surfaces (light mode is a real light palette, not an inversion), one cool
teal accent, semantic status colours paired with text/icon/shape, restrained translucency,
numeric alignment for technical values, and motion that communicates real state only.

Canonical source: `tokens.json` -> `node tools/design-tokens.cjs --write` generates the
`dashboard.css` `DESIGN-TOKENS` region and `tokens.css`. Never hand-edit the generated region,
never add raw hex/spacing literals on migrated surfaces. Android `UiTokens.kt` keeps role parity
with the same table. See `docs/AURORA-TOKENS.md` for the measured inventory.

## Token reference (emitted as CSS custom properties)

- **Colour roles:** `--bg`, `--surface`, `--surface-2`, `--line`, `--line-2`, `--text`, `--text-2`,
  `--muted`, `--accent`, `--on-accent`, `--ok`, `--warn`, `--bad`, `--on-danger`, `--code`;
  semantic aliases `--sem-*`; `--focus-ring`.
- **Semantic states (colour only; never the sole signal):** `--state-idle`, `--state-loading`,
  `--state-active`, `--state-inactive`, `--state-stopped`, `--state-starting`, `--state-stopping`,
  `--state-degraded`, `--state-failed`, `--state-unavailable`, `--state-disconnected`. Always
  render the state word/badge next to the colour, driven by real API fields.
- **Typography:** `--type-display`, `--type-headline`, `--type-title`, `--type-body`,
  `--type-label`, `--type-caption`, `--type-mono`, `--type-numeric` (tabular figures for metrics,
  IPs, hashes, ports); `--font-sans`/`--font-mono`; Arabic falls back through the existing font
  stack and RTL uses logical properties.
- **Spacing:** `--spacing-1` … `--spacing-12` on the 4px grid, plus `--content-padding`,
  `--section-gap`, `--component-gap` (legacy `--space-*` names stay).
- **Geometry:** `--r-sm`, `--r`, `--radius-lg`, radius modes from `tokens.json`.
- **Motion:** `--motion-fast` (120ms), `--motion-standard` (200ms), `--motion-emphasized`
  (~300ms); `--easing-standard`, `--easing-enter`, `--easing-exit`; `prefers-reduced-motion`
  disables non-essential animation (AURORA-02).
- **Elevation:** `--elevation-0` through `--elevation-5` (`--shadow`/`--pop` remain live).

## Component contract (reuse existing DOM/CSS)

Existing shell/components are the component library: `.card`/`.pad`, `.row`, `.grid`, `.badge`,
`.hint`, `.btn` (primary/ghost/tonal/danger), `.field`, `.check`, `.tablewrap`/`.ftable`,
`.monoface`, `#auroraCore`, `#auroraNetViz`, `.modcard[data-state]`, `#ragBox`, and the
command palette/customize dialog. New states use `data-state` + a visible text badge; status
visuals read real endpoints (`/api/overview`, `/api/modules`, `/api/network`, `/api/metrics`,
`/api/rag/status`, `/api/cluster`, `/api/desktop/computers`) and show honest loading/empty/
unavailable/offline states. No fake data, no duplicate dashboard, no permanent blinking or
infinite decorative animation; no heavy blur on every surface.

## Accessibility and internationalization

WCAG 2.2 AA intent: keyboard reachable controls, visible `--focus-ring`, meaningful labels and
`aria-live` status text, 44px touch targets on phone layouts, contrast via tokens, reduced
motion respected, and EN/AR/PT-BR catalogue parity for every visible string (dashboard uses
`data-i18n` and `dt()`/`tx()` with keys in all three catalogues). **Reduced motion:** non-essential
animation is disabled via `prefers-reduced-motion` (AURORA-02). RTL uses logical properties and
does not mirror technical strings such as IPs and hashes.

## Responsive targets

1440 / 1280 / 1024 / 768 / 430 / 390 / 360 px web widths, dark + light, AR RTL + EN LTR; Android
compact/large portrait, landscape and expanded windows. Byte/perf budgets remain in
`tests/dashboard-syntax.test.cjs` and are re-derived only from measured values. **Visual
screenshots are BLOCKED / NOT VERIFIED on this Linux host** (no Chromium/Playwright binary, no
Android device/adb/JDK); `visual.yml` weekly CI and mock harness remain the evidence path.

## Phase status

Phase 1 audit: `docs/LIVING-CONTROL-SURFACE-AUDIT.md`. Phase 2 (this guide + tokens): done.
Phases 3–7: core shell, overview living topology/activity/quick ops, feature surfaces
(AURORA-10..13), motion/feedback and QA tracking live in `docs/ROADMAP.md` (`LIVING-3..7`).
