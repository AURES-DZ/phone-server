# AURORA-01 — design token inventory (measured 24 December 2026)

Source of truth for every token the Living UI / Aurora work may use. Numbers below
were measured from the tree on this date; `tests/aurora-tokens.test.cjs` re-derives
the skin list and the token counts so this table cannot silently rot.

## Web surfaces

| Surface | Tokens | Notes |
|---|---|---|
| `dashboard.css` `:root` | 38 vars | structural: spacing, radii, fonts, motion (`--ease`, `--duration-normal`), density |
| `dashboard.css` (all blocks) | 165 custom properties | includes skin overrides, density/layout variants |
| `dashboard.html` `SKINS` | 31 entries | colour skins first (`ps-dark`, `ps-light` default identity, `oled`, `midnight`, `forest`, `ember`, `nordic`, `terminal`, `contrast-dark`, `paper`, `solar`, `lavender`, `contrast-light`), then layouts (`sidebar`, `rail`, `topbar`, `split`, `focus`, `kiosk`) and density/card styles (`cards`, `list`, `big`, `bento`, `indigo`, `blue`, `teal`, `green`, `amber`, `orange`, `rose`, `violet` accents) |
| `shares.html` | 43 custom properties | private token set, parity-gated |
| `direct-share.html` | 41 custom properties | private token set, parity-gated |

Core colour roles (parity gate, `tests/token-parity.test.cjs`): `--bg`,
`--surface`, `--surface-2`, `--line`, `--line-2`, `--text`, `--text-2`, `--muted`,
`--accent`, `--on-accent`, `--ok`, `--warn`, `--bad`, `--on-danger`, `--code`.
Default identity: `ps-light` / `ps-dark` (documented in `docs/BRANDING.md`).

## Android

`UiTokens.kt` (356 lines) carries the curated palettes the Appearance Adapter maps
by role onto the web identity. Android is **not** hex-identical to web by design;
role parity is the contract (AURORA-14).

## Single source (25 December 2026)

`tokens.json` is the one token table. Its `web` section carries the 13 skins, fonts,
type scale, spacing, density token sets (`comfortable`/`compact`/`spacious`), radius
modes, elevation/kind colours, the EXP2 semantic reference palette and the semantic
aliases; the shared `spacing`, `radius`, `typography` and `motion` fields stay in
parity with Android `UiTokens.kt`.

- `node tools/design-tokens.cjs --write` regenerates the token layer of
  `dashboard.css` between the `DESIGN-TOKENS:START` / `DESIGN-TOKENS:END` markers;
  never edit that region by hand. `--check` and `tests/design-tokens-source.test.cjs`
  fail on drift, missing skins or Android structural parity drift.
- Density, radius and shadow modes are emitted as token sets from that table; no
  scattered `html[data-density|radius|shadow]` overrides live outside it.
- Lint budgets in `tests/dashboard-syntax.test.cjs` cap raw `font-size` (28) and
  spacing (513) literals outside token rules (measured 25 December 2026). Lower a
  budget as pages migrate to tokens; never raise it to hide a new literal.

## Rules for Aurora work

1. New colours/spacing/motion come from `tokens.json` (and this table) in the same
   change — no raw hex/spacing literals on migrated surfaces.
2. Motion tokens: reuse `--ease` / `--duration-normal` (and density tokens);
   `prefers-reduced-motion` behaviour is AURORA-02.
3. Any skin change must keep `token-parity`, `design-tokens-source` and
   `dashboard-syntax` budgets green; byte budgets are re-derived only with measured
   values (see the test header).
