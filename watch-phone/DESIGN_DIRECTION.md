# Phone Server Design Direction Specification

**Status**: Research/Design Artifact — Zero Production Code  
**Author**: Monitor Session (Read-Only Analysis)  
**Date**: 2026-12-17  
**Branch**: `docs/face-phone-server` (diff from `my-main`)  
**Dependencies**: `DESIGN_RESEARCH.md` (S1–S18, L0–L3, 7-step loop, T1–T17), `REPO_FACE_DIRECTIVES.md` (§40), current `dashboard.html` + Android `MobileUi.kt`

---

## 1. Executive Summary

Phone Server is a **self-hosted phone automation platform** that turns an Android device into a controllable server: camera, microphone, sensors, shell, file access, tunneling, and cluster orchestration — all exposed via a local web dashboard and REST API. The design must communicate **technical capability without complexity**, **trust without marketing fluff**, and **control without surprise**.

**Design Goal**: A cohesive visual language across Web Dashboard (single-file HTML) and Android App (Kotlin + XML) that:
- Reflects the "phone as server" metaphor (industrial, utilitarian, honest)
- Surfaces risk levels (L0–L3) visually in every agent interaction
- Meets REPO_FACE_DIRECTIVES §40 compliance (live badges, org paths, no stale version numbers)
- Scales from 320px phone to 4K desktop to wall-mounted kiosk
- Supports 14 themes + user customization (font, density, radius, shadow, background)
- Arabic RTL as first-class citizen (not afterthought)

---

## 2. Brand Identity & Metaphor

### 2.1 Core Metaphor: "Industrial Control Panel"

Not a consumer app. Not a dev tool. **An instrument panel** — like a mixing console, PLC interface, or network operations center. Every element has a function; nothing is decorative.

| Attribute | Expression |
|-----------|------------|
| **Tone** | Calm, competent, precise |
| **Voice** | "Camera ready. Flash available. Last used: rear." — not "📸 Snap a pic!" |
| **Visual Weight** | Data-dense but scannable; monospace for IDs/paths; tabular nums for metrics |
| **Trust Signals** | Live badges (CI, release), explicit risk badges (L0–L3), audit log visibility |

### 2.2 Logo / Mark

**Current**: None (text "Phone Server" + generic icon)  
**Direction**: A minimal mark combining:
- **Phone silhouette** (server role) + **bracket/angle brackets** (code/control) + **radial tick** (status/heartbeat)
- Works at 16px (favicon), 28px (sidebar), 40px (kiosk header), 120px (splash)
- Single-color (uses `--accent`), no gradients, no drop shadows
- SVG, 24×24 viewBox, stroke-width 2, miter join

```svg
<!-- Concept only — final in /assets/logo.svg -->
<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2">
  <rect x="3" y="2" width="18" height="20" rx="2" ry="2"/>  <!-- phone -->
  <path d="M7 6h10M7 10h6M7 14h10"/>                        <!-- UI rows -->
  <path d="M12 2v2M12 20v2M2 12h2M20 12h2"/>               <!-- radial ticks -->
</svg>
```

---

## 3. Color System

### 3.1 Semantic Token Architecture (Already in dashboard.html — Extend to Android)

The dashboard's 14 themes already define a complete semantic system. **Android must consume the same tokens** via a shared JSON manifest (`assets/design-tokens.json`) generated at build time.

```json
{
  "color": {
    "bg": { "value": "{theme.bg}" },
    "surface": { "value": "{theme.surface}" },
    "surfaceElevated": { "value": "{theme.surface-2}" },
    "border": { "value": "{theme.line}" },
    "borderStrong": { "value": "{theme.line-2}" },
    "text": { "value": "{theme.text}" },
    "textSecondary": { "value": "{theme.text-2}" },
    "textMuted": { "value": "{theme.muted}" },
    "accent": { "value": "{theme.accent}" },
    "accentHover": { "value": "{theme.accent-2}" },
    "accentSoft": { "value": "{theme.accent-soft}" },
    "onAccent": { "value": "{theme.on-accent}" },
    "success": { "value": "{theme.ok}" },
    "successSoft": { "value": "{theme.ok-soft}" },
    "warning": { "value": "{theme.warn}" },
    "warningSoft": { "value": "{theme.warn-soft}" },
    "danger": { "value": "{theme.bad}" },
    "dangerSoft": { "value": "{theme.bad-soft}" },
    "onDanger": { "value": "{theme.on-danger}" },
    "codeBg": { "value": "{theme.code}" },
    "termBg": { "value": "{theme.term-bg}" },
    "termFg": { "value": "{theme.term-fg}" }
  }
}
```

### 3.2 Theme Palette (14 Themes — Preserve All, Add 2)

| Theme | Mood | Primary Use Case |
|-------|------|------------------|
| `ps-light` | Clean, clinical | Daytime desktop, accessibility default |
| `ps-dark` | Standard dark | Default for OLED phones |
| `oled` | True black | Battery savings, AMOLED |
| `midnight` | Deep blue-night | Low-light ops, reduced glare |
| `forest` | Green-technical | Server room aesthetic |
| `ember` | Warm amber | Night shift, reduced blue light |
| `nordic` | Cool polar | High contrast, color-blind safe |
| `paper` | Warm off-white | Print-like, reduced eye strain |
| `solar` | Solarized light | Classic dev preference |
| `contrast-dark` | Max contrast dark | WCAG AAA, bright sun |
| `contrast-light` | Max contrast light | WCAG AAA, print |
| `terminal` | Green phosphor | Retro, logs-heavy workflows |
| `lavender` | Soft purple | Personal preference, calm |
| `phoneserver-brand` | **NEW** — Brand accent (#4f46e5 / #a6a2ff) | Marketing, splash, empty states |
| `high-visibility` | **NEW** — Yellow/black industrial | Outdoor, glare, safety-critical |

**New Theme Rules**:
- `phoneserver-brand`: Uses brand indigo as `--accent`, neutral surfaces. For onboarding, website, empty states.
- `high-visibility`: `--bg: #000`, `--surface: #1a1a1a`, `--accent: #ffd600`, `--text: #fff`, `--warn: #ffd600`, `--ok: #00e676`, `--bad: #ff1744`. Meets WCAG 2.1 AA at 3:1 for all UI chrome.

### 3.3 Risk-Level Color Mapping (L0–L3 from DESIGN_RESEARCH.md)

| Level | Label | Color Token | Usage |
|-------|-------|-------------|-------|
| L0 | **Read/Query** | `--ok` (green) | Badge dot, border, icon tint |
| L1 | **Local Reversible** | `--accent` (brand) | Button primary, toggle active |
| L2 | **Sensitive Capture** | `--warn` (amber) | Confirmation dialog border, banner |
| L3 | **Destructive/Privileged** | `--bad` (red) | Destructive button, alert banner, requires separate-channel confirm |

**Implementation**: Every agent action card shows a **risk pill** (6px radius, 2px height) with the level color. L2/L3 get a pulsing dot (reduced-motion: static).

---

## 4. Typography

### 4.1 Font Stack (Shared Tokens)

| Role | Token | Web Default | Android Equivalent |
|------|-------|-------------|---------------------|
| UI Sans | `--font-sans` | System UI → Seravek → Gill Sans → Ubuntu | `FontFamily.Default` / `sans-serif` |
| Headline | `--font-head` | Same as UI (configurable) | `FontFamily.Serif` for brand, else sans |
| Mono | `--font-mono` | JetBrains Mono (woff2 bundled) | `monospace` / `JetBrainsMono` TTF in assets |

**User Customization** (already in dashboard): 5 UI fonts (system, humanist, geometric, rounded, serif, mono), 5 headline fonts, 1 mono. **Android exposes same 6 options** in Appearance settings.

### 4.2 Type Scale (Fluid, `--fs` multiplier)

| Token | Base (--fs=1) | Compact (--fs=0.875) | Spacious (--fs=1.125) | Use |
|-------|---------------|----------------------|------------------------|-----|
| `--text-xs` | 12px | 10.5px | 13.5px | Labels, badges, timestamps |
| `--text-sm` | 13px | 11.5px | 14.5px | Body secondary, button text |
| `--text-base` | 14px | 12.25px | 15.75px | **Default body** |
| `--text-lg` | 16px | 14px | 18px | Emphasized body, card titles |
| `--text-xl` | 20px | 17.5px | 22.5px | Section heads, stats |
| `--text-2xl` | 28px | 24.5px | 31.5px | Page titles |
| `--text-3xl` | 32px | 28px | 36px | Kiosk metrics, hero numbers |

**Line Height**: `--lh: 1.5` (tight: 1.35, relaxed: 1.7)  
**Font Weight**: `--hw: 650` (headlines), 550 (medium), 400 (regular)

### 4.3 Tabular Figures

`font-variant-numeric: tabular-nums` on **all metrics, timestamps, version numbers, port numbers, PID, memory/CPU values**. Controlled by `html[data-tnum="1"]` (default on).

### 4.4 Arabic RTL

- `dir="rtl"` on `<html>` flips layout via logical properties (already implemented)
- Font: System UI → Noto Sans Arabic → Tahoma
- `unicode-bidi: plaintext` on paragraphs/hints prevents punctuation misplacement
- **Mirroring**: Icons with direction (chevrons, back arrows) flip; media controls, progress bars do NOT flip

---

## 5. Layout System

### 5.1 Breakpoints (Dashboard-Defined)

| Name | Width | Layout Shift |
|------|-------|--------------|
| `mobile` | ≤860px | Sidebar → drawer, top bar visible, bottom bar (5 tabs) |
| `tablet` | 861–1100px | Sidebar rail (72px), stats 2-col |
| `desktop` | 1101–1559px | Full sidebar (248px), stats 3-col |
| `wide` | ≥1560px | Stats 2×2 in list mode, bento 4-col |
| `kiosk` | ≥860px + `data-layout="kiosk"` | No chrome, dock bar, 115% scale |

### 5.2 Layout Modes (data-layout on `<html>`)

| Mode | Description | Use Case |
|------|-------------|----------|
| `sidebar` (default) | 248px rail + main | Desktop default |
| `rail` | 72px icon-only rail | Power users, wide screens |
| `topbar` | Horizontal top nav + dropdowns | Tablet, low vertical space |
| `split` | Sidebar + main + 300px inspector | Debugging, cluster ops |
| `focus` | No chrome, centered 920px max | Reading, kiosk sub-mode |
| `kiosk` | Full-screen, dock bar, large touch targets | Wall-mounted tablet |

**Android App**: Single Activity, `MobileActivity` base. Mirrors `sidebar`/`rail` via `BottomNavigationView` (5 destinations) + optional `NavigationRail` on tablets. No web-style layout modes.

### 5.3 Spacing System (Shared Tokens)

| Token | Value | Use |
|-------|-------|-----|
| `--space-1` | 4px | Icon gaps, checkbox size |
| `--space-2` | 8px | Inline gaps, button padding |
| `--space-3` | 12px | Card internal padding (compact) |
| `--space-4` | 16px | **Default card padding**, grid gap |
| `--space-5` | 20px | Section gaps |
| `--space-6` | 24px | Page padding, card padding (default) |
| `--space-8` | 32px | Major section gaps |
| `--space-10` | 40px | Hero sections |
| `--space-12` | 48px | Kiosk padding |

**Density Modes** (user-selectable):
- `compact`: `--pad: 16px; --gap: 10px; --row-h: 52px`
- `default`: `--pad: 24px; --gap: 16px; --row-h: 68px`
- `spacious`: `--pad: 32px; --gap: 24px; --row-h: 84px`

---

## 6. Component Library

### 6.1 Core Components (Web — Already Implemented)

| Component | Variants | States | Notes |
|-----------|----------|--------|-------|
| **Button** | primary, ghost, danger, warn, solid danger, icon, sm | hover, active, disabled, loading (spinner) | 44px min touch target on mobile |
| **Switch** | default, pill (mobile) | on/off, disabled | Shape indicates state, not just color |
| **Badge** | running, starting, backoff, failed, sleeping, notrunnable, plain | — | Dot indicator + text, truncated |
| **Card** | boxed, bare | hover, selected (edit mode) | `box-shadow: var(--shadow)` |
| **Stat Card** | default, big, bento, list | — | Tabular nums, sparkline optional |
| **Module Card** | default, flash (update) | — | Avatar, title, desc, resources, footer actions |
| **Dialog** | default, wide, slideover (customize) | open/closed, backdrop | Focus trap, ESC close, Enter confirms |
| **Toast** | default, bad | — | Bottom center, 4s auto-dismiss |
| **Table** | sortable, responsive (hide cols <640px) | hover, focus | Monospace for IDs, paths |
| **Input/Select/Textarea** | default, field (label+hint) | focus, error, disabled | 44px mobile, accent focus ring |
| **Tabs** | default, dash-tabs (pill) | selected, hover | Keyboard navigable |
| **Avatar** | logo, logo-bare, color, image | — | 38px/40px, 10px/12px radius |
| **Meter** | ok, warn, bad | animated width | 6px height, 99px radius |
| **Sparkline** | accent, ok (area) | — | 30–52px height, non-scaling stroke |
| **Tooltip** | — | hover/focus | Not yet implemented — add for truncated text |

### 6.2 Agent-Specific Components (NEW — From DESIGN_RESEARCH.md)

| Component | Purpose | Visual Spec |
|-----------|---------|-------------|
| **IntentCard** | Shows parsed intent + slots before execution | Card with risk pill (L0–L3), tool name, slots as chips, "Confirm" (L2/L3) or "Run" (L0/L1) |
| **ConfirmationDialog** | Separate-channel confirm for L2/L3 | Modal with risk banner (amber/red), tool + slots read-only, checkbox "I understand this will…", primary=Confirm, ghost=Cancel |
| **ResultToast** | Post-execution feedback | Toast with result summary, "Undo" button (L1 only, 8s), "View Log" link |
| **AuditLogEntry** | Single audit row | Timestamp, channel (mic/keyboard), intent, tool, risk, confirm hash, result, rollback icon |
| **PushToTalkButton** | Voice input trigger | 56px circle, hold to record, waveform animation, haptic on start/stop, accessibility label "Press and hold to speak" |
| **RiskBanner** | Inline warning for L2/L3 contexts | Full-width banner, amber/red left border, icon + text, dismissible only after confirm |

### 6.3 Android Components (MobileUi.kt → Extract to Design System)

**Current**: Inline in `MobileUi.kt` (`design.banner`, `design.gaugeTile`, `design.page`, `design.header`, `design.applyWindow`)

**Target**: Extract to `DesignSystem.kt` + `DesignTokens.kt` consuming shared JSON. Components:
- `GaugeTile(icon, label, value, unit, trend?)`
- `Banner(tone: Tone, icon, title, message, actions?)`
- `ModuleCard(module, onAction)`
- `ServiceRow(service, status, onToggle)`
- `ConfirmationSheet(risk: RiskLevel, tool, slots, onConfirm, onCancel)`
- `PushToTalkFab(onStart, onStop, onCancel)`

---

## 7. Motion & Interaction

### 7.1 Motion Principles

| Principle | Spec |
|-----------|------|
| **Respect reduced motion** | `prefers-reduced-motion: reduce` → all animations 0.01ms, transitions 0.01ms (already in dashboard) |
| **Purposeful only** | Animation = state change feedback, not decoration |
| **Fast by default** | `--duration-fast: 120ms`, `--duration-normal: 200ms`, `--ease: cubic-bezier(.2,.7,.3,1)` |
| **Staggered entrance** | List items: 30ms stagger, max 300ms total |
| **No parallax, no scroll-jacking** | Native scroll only |

### 7.2 Motion Inventory

| Animation | Duration | Easing | Trigger | Reduced Motion |
|-----------|----------|--------|---------|----------------|
| Dialog pop | 140ms | `--ease` | `dialog[open]` | Instant |
| Slideover panel | 200ms | `--ease` | Customize panel | Instant |
| Toast pop | 140ms | `--ease` | Toast show | Instant |
| Button press | 50ms | linear | `:active` | None |
| Switch toggle | 150ms | `--ease` | `[aria-checked]` change | Instant |
| Badge pulse (starting/backoff) | 1.2s | ease-in-out | `.badge.starting::before` | Static (opacity 1) |
| Nav nudge (chevron) | 2.4s | ease-in-out | `data-more~="down"` | None |
| Pane in (settings) | 160ms | ease | `.settings-pane` | None |
| Command palette | 120ms | `--ease` | `K` / `Cmd+K` | Instant |
| Screensaver drift | 3s | ease-in-out | `#saver .sv` | None (screensaver off) |
| Idle dim | 1.5s | linear | `body.idle-dim` | Instant |
| Push-to-talk wave | 200ms loop | ease-in-out | Recording | Static ring |
| IntentCard appear | 120ms | `--ease` | Agent proposal | Instant |
| ConfirmationDialog slide-up | 160ms | `--ease` | L2/L3 confirm | Instant |

### 7.3 Haptics (Android Only)

| Event | Pattern |
|-------|---------|
| Push-to-talk start | `VibrationEffect.createOneShot(30, VIBRATION_AMPLITUDE)` |
| Push-to-talk stop | `VibrationEffect.createOneShot(20, VIBRATION_AMPLITUDE)` |
| L2/L3 confirm required | `VibrationEffect.createWaveform([0, 40, 30, 40], -1)` (double tap) |
| Tool execution success | `VibrationEffect.createOneShot(15, VIBRATION_AMPLITUDE)` |
| Tool execution failure | `VibrationEffect.createWaveform([0, 60, 40, 60], -1)` |

---

## 8. Agent UI Integration (DESIGN_RESEARCH.md Compliance)

### 8.1 Visual Risk Language (L0–L3)

Every agent-facing surface **must** show the risk level:

```
┌─────────────────────────────────────────────┐
│ L2  ●  Camera Capture — Rear + Flash ON     │  ← Risk pill (amber), tool name
│     Slots: camera=rear, flash=torch         │  ← Slots as chips
│     Last used: rear (2 min ago)             │  ← Context line
│     ┌─────────────┐  ┌──────────────┐       │
│     │  Cancel     │  │  Confirm ✓   │       │  ← Separate-channel confirm (L2)
│     └─────────────┘  └──────────────┘       │
└─────────────────────────────────────────────┘
```

**Rules**:
- L0: Inline toast "Running…" → result toast (no confirm)
- L1: Inline banner "Switching to front camera" → runs immediately → undo toast (8s)
- L2: **Modal ConfirmationDialog** (blocks, separate channel, checkbox for destructive ops)
- L3: **Not in MVP** — if added: Settings gated, explicit per-tool allowlist, second confirm

### 8.2 Push-to-Talk Visual States

| State | Visual | ARIA |
|-------|--------|------|
| Idle | 56px circle, `--accent` border, mic icon | `aria-label="Press and hold to speak"` |
| Listening | Border pulses (200ms), waveform rings expand, mic icon → stop icon | `aria-live="polite"` "Listening…" |
| Processing | Spinner replaces waveform, border `--warn` | `aria-live="polite"` "Processing…" |
| Error | Border `--bad`, shake (reduced: flash), toast "Could not understand" | `aria-live="assertive"` |
| Success | Border `--ok`, checkmark 400ms → idle | `aria-live="polite"` "Captured: rear camera" |

### 8.3 Contextual Memory Display

"Last used" context appears in IntentCard as **subtle hint line** (muted text, 12px):
- Camera: "Last used: rear (2 min ago)"
- Audio: "Last output: Bluetooth headset (connected)"
- Flash: "Flash available on rear"
- **Never auto-apply** — always shown as suggestion, user confirms

### 8.4 Audit Log Visualization

| Column | Format |
|--------|--------|
| Time | `HH:MM:SS` (tabular nums) |
| Channel | Icon: ⌨️ keyboard / 🎤 mic |
| Intent | Tool name (monospace) |
| Risk | Colored dot (L0–L3) |
| Confirm | Hash prefix `a1b2…` (L2/L3 only) |
| Result | Badge: success/warning/error |
| Rollback | Icon ⟲ (click → undo if L1) |

**Privacy**: No raw audio, no image thumbnails, no full slot values (PII). Truncated: `camera=rear` not `camera=rear,flash=torch,quality=high,path=/storage/...`

---

## 9. Accessibility (WCAG 2.1 AA + AAA where feasible)

| Requirement | Implementation |
|-------------|----------------|
| **Contrast** | All themes meet 4.5:1 (AA) for text; `contrast-*` themes meet 7:1 (AAA) |
| **Focus Visible** | `:focus-visible { outline: 2px solid var(--accent); outline-offset: 2px; }` — never removed |
| **Touch Targets** | 44×44px minimum on mobile (enforced in `@media (max-width: 860px)`) |
| **Reduced Motion** | `prefers-reduced-motion: reduce` disables all non-essential animation |
| **Screen Reader** | Semantic HTML (`<nav>`, `<main>`, `<dialog>`, `<button>`, `aria-*`), live regions for toasts/agent status |
| **RTL** | Logical properties throughout; `dir="rtl"` on `<html>`; Arabic numerals option |
| **Language** | `lang` attribute per page; i18n catalog for all visible strings (en, pt-BR, ar) |
| **Zoom** | Text scales with `--fs` (user setting); layout reflows at 200% zoom |
| **Color Independence** | Status never color-only: badge has dot + text; switch has shape + color; risk pill has label + color |

---

## 10. REPO_FACE_DIRECTIVES §40 Compliance (Design Impact)

| Violation | Design Fix |
|-----------|------------|
| Old owner in badges/links (`mecheri-abdellatif-dz`) | **Badge component** accepts `href` + `label`; CI badge → `https://github.com/AURES-DZ/phone-server/actions/workflows/build.yml/badge.svg?branch=my-main`; Release badge → `https://img.shields.io/github/v/release/AURES-DZ/phone-server?label=release&color=4f46e5` |
| GPL-3.0 badge on first screen | **Remove badge**; add "License: GPL-3.0" text link in License section only |
| Hardcoded `1.0.45` (9+ occurrences) | **Version component** reads from `window.__bootStatus` or `/api/overview` → displays `v{version}` dynamically |
| Stale "What's new" at 1.0.32 | **Remove from README**; link to `CHANGELOG.md` + "Release notes" dialog in dashboard (already exists: `.wn` component) |
| Owner contradiction ("Free software, built by Mecheri") | **Unified attribution**: "Maintained by AURES-DZ" + link to org profile; LICENSE section links to file |
| README 740 lines | **Not a design task** — but design system supports concise README: badge component, version component, screenshot component with real alt text |

---

## 11. Delivery Checklist

### 11.1 Design Tokens (Shared)
- [ ] `assets/design-tokens.json` generated from dashboard `:root` themes (14 themes + 2 new)
- [ ] Android `DesignTokens.kt` reads JSON at build time (Gradle task)
- [ ] Color, spacing, typography, radius, shadow, motion tokens all present
- [ ] Risk-level colors (L0–L3) defined in tokens

### 11.2 Web Dashboard (dashboard.html)
- [ ] Logo mark integrated (favicon, sidebar brand, kiosk header)
- [ ] Version component replaces all hardcoded `1.0.45` strings
- [ ] Badge component replaces static badges with live GitHub badges (org: AURES-DZ, branch: my-main)
- [ ] Agent UI components added: `IntentCard`, `ConfirmationDialog`, `ResultToast`, `AuditLogEntry`, `PushToTalkButton`, `RiskBanner`
- [ ] Push-to-talk button in top bar (mobile) / command palette (desktop)
- [ ] Risk pill on every module card showing highest-risk available action
- [ ] OLED care: screensaver respects `data-skin="oled"` true black
- [ ] All 14 themes + 2 new verified in light/dark/contrast
- [ ] RTL verified for Arabic (all components, nav, dialogs, tables)
- [ ] Reduced motion verified (all animations instant)
- [ ] Touch targets 44px verified on 320px–480px viewports
- [ ] Focus order logical (skip link, sidebar, top bar, main, footer)

### 11.3 Android App
- [ ] `DesignSystem.kt` + `DesignTokens.kt` created, consuming shared JSON
- [ ] `MobileUi.kt` refactored to use design system components
- [ ] `ConfirmationSheet` for L2/L3 (separate channel: button press, not voice)
- [ ] `PushToTalkFab` with haptics, waveform animation, accessibility
- [ ] Risk banner inline for L2/L3 contexts (camera, microphone, shell)
- [ ] Audit log screen (read-only, local, clearable)
- [ ] Appearance settings: 6 fonts, 3 densities, 3 radii, 3 shadows, 3 backgrounds, 14 themes
- [ ] RTL layout verified (Arabic strings in `values-ar/`, `values-pt-rBR/`)
- [ ] TalkBack / VoiceOver tested on all agent flows

### 11.4 Documentation & Handoff
- [ ] `DESIGN_SYSTEM.md` written (token reference, component usage, theming guide)
- [ ] Figma file (if used) mirrors tokens + components 1:1
- [ ] Design review with maintainer: walkthrough of L0–L3 visual language, agent flows
- [ ] Accessibility audit report (automated + manual)
- [ ] Performance budget: dashboard < 100KB gzipped (CSS+JS), 60fps animations

---

## 12. Measurement Goals (T1–T17 Alignment)

| Target | Design Metric | Measurement Method |
|--------|---------------|-------------------|
| T1 | IntentCard appears < 300ms p95 after text input | `performance.mark('intent-shown')` in dashboard |
| T2 | Push-to-talk → IntentCard < 2s p95 | `performance.mark('ptt-end')` → `performance.mark('intent-shown')` |
| T3 | Zero silent executions on ambiguous input | Automated test: 100 ambiguous phrases → 0 executions |
| T4 | Zero network requests in airplane mode (full flow) | Network tab + `fetch` mock verification |
| T5 | Permission denied → explanatory toast, no crash | Espresso test: deny CAMERA/RECORD_AUDIO → assert toast |
| T6 | System kill switch → "Access blocked by system" banner | Android 12+ kill switch → assert UI state |
| T7 | Background camera start → rejected | Service start attempt → assert `SecurityException` caught |
| T8 | Missing last camera → fallback + toast | Unplug USB camera → assert rear selected + toast shown |
| T9 | Dark + no flash → no torch suggestion | Light sensor < threshold + no flash unit → assert no torch chip |
| T10 | A2DP-only BT → no mic suggestion | Connect A2DP headset → assert "No communication device" |
| T11 | Audio route change → toast + re-check | Switch BT during recording → assert callback fires + toast |
| T12 | Hidden text injection → ignored | Inject `data-test="inject"` → assert no intent derived |
| T13 | TV audio during idle → no session | Play audio near phone, no PTT → assert no `IntentCard` |
| T14 | Replay confirm after slot change → rejected | Confirm L2, change slot, re-submit → assert new confirm required |
| T15 | L1 undo → state restored | Toggle flash → undo within 8s → assert flash off |
| T16 | Audit log → no raw audio, truncated slots | Export log → assert no base64 audio, slots < 50 chars |
| T17 | Shell injection in slot → rejected | Slot `camera=rear; rm -rf /` → assert validation error |

**All T1–T17 are MEASUREMENT GOALS — not achieved results. Each requires device verification per `docs/CLEAN-UPDATE-TRIAL.md`.**

---

## 13. Open Questions for Maintainer

1. **Brand mark**: Approve minimal SVG concept (Section 2.2) or provide existing assets?
2. **Theme default**: Keep `ps-dark` as default for phones, or switch to `oled` for battery?
3. **Agent entry point**: Top bar PTT button (always visible) vs. Command Palette (Cmd+K) vs. Floating Action Button (Android)?
4. **L3 boundary**: Confirm "no L3 in MVP" — or scope Shizuku/Accessibility as opt-in plugin with separate settings screen?
5. **Audit log retention**: 30 days? 1000 entries? User-configurable?
6. **Kiosk mode**: Ship as default layout option or behind `data-layout="kiosk"` only?

---

## 14. Appendix: Current Dashboard Token Reference

```css
/* From dashboard.html:54-78 — Single Source of Truth */
:root, [data-skin] {
  --hover: color-mix(in srgb, var(--text) 8%, var(--surface));
  --accent-2: color-mix(in srgb, var(--accent) 80%, var(--text));
  --accent-soft: color-mix(in srgb, var(--accent) 14%, var(--surface));
  --ok-soft: color-mix(in srgb, var(--ok) 12%, var(--surface));
  --warn-soft: color-mix(in srgb, var(--warn) 12%, var(--surface));
  --bad-soft: color-mix(in srgb, var(--bad) 12%, var(--surface));
  --k-video-bg: color-mix(in srgb, var(--k-video) 14%, var(--surface));
  --k-image-bg: color-mix(in srgb, var(--k-image) 14%, var(--surface));
  --k-audio-bg: color-mix(in srgb, var(--k-audio) 14%, var(--surface));
  --k-archive-bg: color-mix(in srgb, var(--k-archive) 14%, var(--surface));
  --chart-1: var(--accent); --chart-2: var(--ok); --chart-3: var(--warn); --chart-4: var(--bad);
}
/* 14 themes follow — each defines: --bg, --surface, --surface-2, --line, --line-2,
   --text, --text-2, --muted, --accent, --on-accent, --ok, --warn, --bad, --on-danger,
   --code, --term-bg, --term-fg, --shadow, --pop, --k-video, --k-image, --k-audio, --k-archive */
```

**End of Specification**