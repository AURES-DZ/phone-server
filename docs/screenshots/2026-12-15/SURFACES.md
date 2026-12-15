# UI surface inventory — visual verification axis 1 (2026-12-15)

Literal enumeration of every user-facing surface in this repo, taken
before any matrix capture. Paths are repo-relative. "Matrix" below means
the screenshot pass in this directory (mock server + headless Chromium);
native Android and desktop-binary surfaces are code-audited only here —
their real-device rendering stays **NOT VERIFIED** until the owner
installs the update (docs/CLEAN-UPDATE-TRIAL.md steps 0–9) and device
screenshots are retaken from the phone itself.

## A. Dashboard web pages (`app/src/main/assets/dashboard.html`)

27 `data-view` sections (hash routes `#<view>`):

`overview`, `modules`, `updates`, `cluster`, `files`, `databases`,
`documents`, `domains`, `deploys`, `ai`, `mcp`, `desktop`, `mail`,
`network`, `phone`, `settings`, `vault`, `ssh`, `wol`, `camera`,
`cameras`, `ddns`, `firewall`, `repeater`, `request-logs`, `shares`,
`settings` (panes: `appearance`, `backup`, `recovery`, `server`).

Plus shared chrome on every page: top bar (brand, node selector,
language picker), sidebar/topbar navigation, mobile bottom bar,
kiosk dock + dock strip, toasts, dialogs (`ask()` confirm sheets,
backup dialog, secret boxes), and generated cards (module cards,
member cards, telemetry pane, notifications card, hibernation box).

Related served pages/assets in the same design system:
`app/src/main/assets/shares.html` (+ `shares.js`), `direct-share.html`
(+ `direct-share.js`), `dashboard-i18n.js` (catalogues en/ar/pt),
`guides/` pages (rendered inside the dashboard shell).

## B. Android native activities (`app/src/main/java/dev/phoneserver/`)

9 activities, all programmatic UI via the in-app design system
(no layout XML screens): `MainActivity`, `DashboardActivity`
(hosts the dashboard WebView + Basic-auth module pages),
`AppsActivity`, `ClusterActivity`, `SettingsActivity`,
`DockActivity`, `LockActivity`, `MacroPadActivity`,
`SaveFileActivity`. Embedded WebViews also in: `Solver.kt`
(Cloudflare solver browser), `AppsActivity`/`ClusterActivity`
comments reference in-app WebView module pages.

Matrix treatment: code audit only in this pass (no device/emulator
available in this environment; grep found no hardcoded activity
widths — layouts are constraint/flex-style via the design system).
Device screenshots after the owner's update install are the named
completion step.

## C. Desktop app (`desktop/`)

Rust desktop application (`desktop/src/main.rs`, `app.rs`, `ui.rs`,
`ui.html`, `camera.rs` virtual-camera, `vcam-win/` Windows driver).
Its `ui.html` is an embedded web surface, desktop-natural size;
matrix treatment: standalone render at 1280px if it loads headless,
otherwise code audit. The phone-side protocol surface is
`DesktopLink.kt` + `docs/desktop-protocol.md` (covered under dashboard
`desktop` view + native audit).

## D. Matrix actually executed (this pass)

Dashboard pages: every view in §A at 360px and 412px (light, English),
412px dark, and 412px Arabic RTL; pt-BR spot-check at 412px on
modules/settings. States: populated (mock fixtures); loading states are
transient and not separately captured (noted, not claimed); error state
sampled via the telemetry-detail 404 path. Criteria per shot:
no horizontal page overflow (`scrollWidth ≤ innerWidth`), no text
spilling its card, touch targets ≥44px at coarse pointers, readable
contrast, RTL mirroring sane. Defects found are logged in
`DEFECTS.md` beside the shots with root causes and fixes.

Native (§B) and desktop-binary (§C) surfaces: NOT VERIFIED on device
in this pass — named, per the axis-1 rule.
