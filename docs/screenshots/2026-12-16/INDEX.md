# Visual batch V1 — checkbox / sidebar drawer / ar surfaces (2026-12-16)

Base: remote `dd842e84f859db0c5cd5768869e5ddbe974bf068` (CI run 49670533173).
Method: dashboard mock server (`tests/dashboard-mock/server.cjs`, password
`demo`, recent pages seeded to settings/vault/modules/cluster) + headless
Chromium (local `/opt/ms-playwright/chromium-1259`, no downloads).
**Headless renders, not the phone WebView** — device appearance stays
NOT VERIFIED until the owner installs a build containing this batch
(`docs/CLEAN-UPDATE-TRIAL.md`).

## Already fixed on this base (audited, not repeated)

From `docs/screenshots/2026-12-15/DEFECTS.md` (TASK-002-52/56, shipped in
`dd842e84` after the installed 1.0.48 build): D1 `.btn` wrap instead of
nowrap+fixed height (edge scrollWidth 478>360), D2 flex `min-width:0`
roots, D3 `#dock a` flex share, D4 `.wtools .wname` floor, D5 `.grid`
`minmax(min(300px,100%),1fr)`, D6 file-table date column drop ≤640px,
D7 `.mono` wrap-anywhere, D8 `.menu` viewport cap, D9 badge/dock-strip
containment, D10 RTL `unicode-bidi: plaintext` paragraphs, D11 sort
label shortening. The drawer width `min(300px,100vw-48px)`, inline-start
drawer + RTL mirror, collapsible nav groups and the pinned footer are
also already on this base; V1 fixes only the roots below that remained.

## Roots fixed in V1

| # | Root (base line) | Fix |
|---|---|---|
| R1 | Mobile checkbox/radio rule drew a 44px square (`width/height:44px !important; padding:14px; margin:-14px`, line 715) that covered the following label text (login remember, settings autostart, every `label.check`) | Glyph pinned at 20px in base + mobile rules; `label.check` is the 44px target (`min-height:44px`, centred, `gap:12px`, no negative margin); native control kept (keyboard focus, `:focus-visible` global) |
| R2 | Recent links are cloned outside `.nav`, so `.nav a` never styled them: bare inline anchors, icons squeezed against labels (worse in RTL) | `.ng[data-group="recent"] a` gets the nav row (flex, 20px icon, gap 10px; 44px on the drawer) |
| R3 | `.lang-picker` fixed `height:34px` while the mobile select floor is 44px: the select protruded 5px above/below the picker in every drawer shot | Picker `height:auto; min-height:44px`, select `min-height:44px` with its 92px width floor kept |
| R4 | `.nav-more` chevron overlay (negative top margin) sat on the last visible nav row in the drawer (AI & AUTOMATION header at 360x640) | Hidden in the drawer (`display:none !important` in the ≤860px block, after the desktop grid rule) |
| R5 | `button.nav-group` collapse headers had a ~20px hit height on mobile | `min-height:44px` in the drawer; accordion behaviour/roles unchanged |
| R6 | Settings autostart row was raw English (no i18n key); sidebar theme-mode label was JS-hardcoded English ("Dark" in ar) | `settings.autostart` + `theme.mode.auto/dark/light` keys in en/ar/pt (`dashboard-i18n.js`), wired at both call sites |

Inventory behind R1: 49 `type="checkbox"` occurrences and 3
`type="radio"` occurrences in `dashboard.html` (static + JS-templated);
every checkbox sits in a `label.check` (login, settings, backup,
notifications, DNS, deploys, macropads, MCP scopes, modal `ask()` checks,
service-protection chips incl. `.slim`), so the base+mobile rules cover
all of them. `.switch` controls are `<button role="switch">`, not native
checkboxes; their mobile 44x44 button with inset visual track was
already correct and is unchanged.

## Measurements (CSS px, mock render)

| Surface | Before | After |
|---|---|---|
| login 360 en `#loginRemember` | input 44x44 at x44 (margin pulled it over the label edge), label h62.5 | input 20x20 at x58, gap to text 12, label h62.5 |
| login 412 ar | input 44x44, label h54 | input 20x20, label h44, text fully clear |
| settings 360 en `#settingsAutostart` | input 44x44 at x36 (label x37) covering "boots" | input 20x20 at x50 (label x37 + border/padding), full text visible |
| settings 412 ar | input 44x44, label text English | input 20x20, label h44, text Arabic |
| drawer 360x640 en | picker h34, select h44 protruding to bottom 633 (picker bottom 628); group button h20; recent rows unstyled h146 | picker h46, select h44 inside (bottom 627<628); group button h44; recent h217.6 = 34dvh cap, internal scroll (scrollH 226 > clientH 218) |
| drawer 360x740 en | select protrudes to 733 > picker 728 | select bottom 727 < picker 728; footer bottom 728 = viewport −12 (safe-area pad) |
| drawer 412 ar | drawer from inline-start (right) ✓ already; select protrudes 908 > 903; theme label "Dark" | select inside (902<903); theme label Arabic; recent icons gapped from Arabic labels |

## Shots (this directory, 16 files)

Before/after pairs, taken with the same script and states:

- `before|after-login-360-en.png` (360x740, en, logged out)
- `before|after-login-412-ar.png` (412x915, ar, logged out)
- `before|after-settings-360-en.png` (360x740, en, `#settings` server pane scrolled to autostart)
- `before|after-settings-412-ar.png` (412x915, ar, same)
- `before|after-settings-412-pt.png` (412x915, pt-BR spot check, same)
- `before|after-sidebar-360x740-en.png` (360x740, en, drawer open, recent seeded)
- `before|after-sidebar-360x640-en.png` (360x640, en, drawer open, recent seeded)
- `before|after-sidebar-412-ar.png` (412x915, ar RTL, drawer open, recent seeded)

Pins: `tests/ui-overflow.test.cjs` (checkbox glyph/target, recent rows,
picker fit, chevron, group headers, pictured-surface i18n) and the
updated wave7 pin in `tests/mobile-dashboard.test.cjs`.

## NOT VERIFIED

- Phone WebView rendering (density/font scale/OEM) until the owner's
  clean-update trial installs a build with V1 (`docs/CLEAN-UPDATE-TRIAL.md`).
- The rest of the Settings pane and other page bodies remain English
  under ar (tracked dashboard-Arabic coverage in `docs/i18n.md`); V1
  translates only the pictured rows/surfaces named above.
- `focus-visible` appearance on the native checkbox is pinned by CSS
  (global outline retained, control never `display:none`) but not in a
  shot; desktop `.switch` hit size stays 38x22 by design (44px on mobile).
