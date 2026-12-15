# Visual defect log — axis 1 pass (2026-12-15)

Method: Playwright/Chromium headless against the dashboard mock server
(`tests/dashboard-mock/`), login via mock password, hash-routed views.
Widths are CSS pixels. **Every shot here is a headless-browser render,
not the phone WebView** — real-device appearance stays NOT VERIFIED
until the owner installs the update (docs/CLEAN-UPDATE-TRIAL.md) and
shots are retaken on the device. Page-level horizontal overflow was
0 at every width in both states (`scrollWidth == innerWidth`, body
already clips); defects below manifested *inside* cards/layout.

## Fixed in TASK-002-52 (commit batch 03fe57fc, shots ui-*-before2/after2)

| # | Defect (root) | Evidence |
|---|---|---|
| D1 | `.btn` nowrap + fixed 34px height: long/Arabic labels wrapped word-by-word and spilled outside the button/card (edge case scrollWidth **478 > 360**) | `ui-before2-edge-360.png` → `ui-after2-edge-360.png` (360 == 360) |
| D2 | Flex text elements without `min-width:0` refuse to shrink (`.fname a`, `.mobile-bar span`, `.ellipsis` users, `.reqcell`, `.context-label`) | CSS invariants in `tests/ui-overflow.test.cjs` |
| D3 | `#dock a` flex `1 0 92px` (4×92px > 360px viewport) | same invariant test |
| D4 | `.wtools .wname` rigid `min-width:60px` floor | same |
| D5 | `.grid` `minmax(300px,1fr)` overflows sub-332px viewports | same |
| D6 | File table fixed columns 180+100+150px crush the name column at 360px | ≤640px media query hides `.c-date`, shrinks `.c-size`/`.c-acts` |
| D7 | `.mono` hashes/URLs cannot break | `overflow-wrap:anywhere` |
| D8 | `.menu` 190px floor uncapped vs viewport | `max-width: calc(100vw - 16px)` |
| D9 | `.badge` nowrap pushed flex rows; `#dockStrip` nowrap children unbounded | badge containment + strip ellipsis |

## Fixed in this pass (TASK-002-56)

| # | Defect (root) | Evidence |
|---|---|---|
| D10 | English paragraphs under RTL page direction: trailing punctuation rendered at line start (`.need them` leading the last line; `.Shell and file transfer…` leading period in card descriptions) — root: paragraph inherits `dir=rtl` while its first strong character is Latin | `[dir=rtl] p/.hint/.sub/.ipcam-title/.desc { unicode-bidi: plaintext }`; `ui-rtl412.png` (subtitle now correctly LTR) |
| D11 | Sort select label clipped by native select width ("Status (runn…") | label shortened to Status/الحالة/Estado in HTML + all catalogues (native clipping of the top device picker remains, accepted — device names are data) |

## Accepted cosmetics (documented, not defects)

- Native `<select>` truncation of long option text (top device picker,
  Status) — platform element behaviour; labels shortened where the
  product controls the text (D11).
- Mixed-direction template segments inside single strings (e.g. the
  memory/CPU line interleaving Arabic with the Latin token "CPU") can
  read awkwardly in RTL. Root fix would be per-string template
  restructuring in the i18n catalogue; logged here as known cosmetic,
  not layout-breaking.
- Some headings remain English under Arabic (partial translation
  coverage already tracked by the dashboard-Arabic roadmap item);
  layout/direction are correct, copy coverage is the remainder.

## Gates

- Headless widths 360/768/1280 + 412 re-verification + RTL 412 + dark
  412: all `scrollWidth == innerWidth` (see shot measurements in the
  session report, 2026-12-15).
- Real-device WebView rendering (density, font scaling, OEM WebView):
  **NOT VERIFIED** until the owner's clean-update trial installs this
  build; device screenshots then replace this set as the gate evidence.
