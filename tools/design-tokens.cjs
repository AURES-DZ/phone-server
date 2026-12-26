'use strict';
// Single-source design tokens for the dashboard.
//
// tokens.json is the one table. This script renders the token layer of
// app/src/main/assets/dashboard.css between the DESIGN-TOKENS markers:
//   structural tokens (spacing, radii, type scale, fonts, motion, elevations),
//   all 13 web skins, the EXP2 semantic reference palette, semantic aliases and
//   the Comfortable/Compact/Spacious density token sets.
//
// Usage:
//   node tools/design-tokens.cjs --write   regenerate dashboard.css
//   node tools/design-tokens.cjs --check   fail when dashboard.css is stale
//   node tools/design-tokens.cjs --print   print the generated CSS

const fs = require('node:fs');
const path = require('node:path');

const ROOT = path.join(__dirname, '..');
const TOKENS = path.join(ROOT, 'tokens.json');
const CSS_FILE = path.join(ROOT, 'app/src/main/assets/dashboard.css');
const TOKENS_FILE = path.join(ROOT, 'app/src/main/assets/tokens.css');
const START = '/* DESIGN-TOKENS:START';
const END = '/* DESIGN-TOKENS:END */';

const SKIN_ROLES = ['--bg', '--surface', '--surface-2', '--line', '--line-2', '--text', '--text-2',
  '--muted', '--accent', '--on-accent', '--ok', '--warn', '--bad', '--on-danger', '--code',
  '--term-bg', '--term-fg'];
const EXP2_ROLES = ['text', 'secondary', 'surface0', 'surface1', 'surface2', 'surface3', 'accent',
  'on-accent', 'accent-container', 'on-accent-container', 'success', 'warning', 'danger', 'info',
  'stale', 'border', 'border-strong'];
const TYPE_ORDER = ['xs', 'sm', 'base', 'lg', 'xl', '2xl', '3xl'];
const SPACE_ORDER = ['1', '2', '3', '4', '5', '6', '7', '8', '9', '10', '11', '12'];
const FONT_ORDER = ['system', 'humanist', 'geometric', 'rounded', 'serif', 'mono'];
const DENSITY_ORDER = ['comfortable', 'compact', 'spacious'];
const RADIUS_MODE_ORDER = ['sharp', 'pill'];
const SHADOW_MODE_ORDER = ['flat', 'elevated'];

function px(value) {
  return typeof value === 'number' ? `${value}px` : String(value);
}

function ms(value) {
  return typeof value === 'number' ? `${value}ms` : String(value);
}

function skinSelector(id, first) {
  if (first && id === 'ps-light') return ':root, [data-skin="ps-light"]';
  return `[data-skin="${id}"]`;
}

function renderTokens(tokens) {
  const web = tokens.web;
  if (!web) throw new Error('tokens.json has no "web" section');
  const out = [];
  const push = line => out.push(line);

  push(`${START} — generated from tokens.json by tools/design-tokens.cjs --write; do not edit */`);

  // 1. Structural tokens.
  push(`/* Design tokens. Colour tokens come from the active theme (see Themes below); the rest follow the Customize panel. */`);
  push(`:root {`);
  const comfortable = web.density.comfortable;
  push(`  --fscale: 1; --fs: var(--fscale); --lh: 1.5; --hw: 650; --pad: ${comfortable.pad}; --gap: ${comfortable.gap}; --row-h: ${comfortable['row-h']};`);
  push(`  ${SPACE_ORDER.map(k => `--space-${k}: ${px(web.spacing[k])};`).join(' ')}`);
  push(`  ${TYPE_ORDER.map(k => `--text-${k}: calc(${px(web.typeScale[k])} * var(--fs));`).join(' ')}`);
  for (const f of FONT_ORDER) push(`  --ff-${f}: ${web.fonts[f]};`);
  push(`  --font-sans: var(--ff-system); --font-head: var(--font-sans); --font-mono: var(--ff-mono);`);
  const r = tokens.radius;
  push(`  --duration-fast: ${ms(tokens.motion.durations.fast)}; --duration-normal: ${ms(tokens.motion.durations.normal)}; --radius-lg: ${px(r.lg)}; --r: ${px(r.md)}; --r-sm: ${px(r.sm)}; --ease: ${tokens.motion.easing.web};`);
  push(`}`);

  // 2. Derived colour roles (formulas over the active skin).
  push(`/* Themes. Every theme sets the same tokens; everything else is derived below. Add a theme in tokens.json web.skins. */`);
  push(`:root, [data-skin] {`);
  push(`  --hover: color-mix(in srgb, var(--text) 8%, var(--surface));`);
  push(`  --accent-2: color-mix(in srgb, var(--accent) 80%, var(--text));`);
  push(`  --accent-soft: color-mix(in srgb, var(--accent) 14%, var(--surface));`);
  push(`  --ok-soft: color-mix(in srgb, var(--ok) 12%, var(--surface)); --warn-soft: color-mix(in srgb, var(--warn) 12%, var(--surface)); --bad-soft: color-mix(in srgb, var(--bad) 12%, var(--surface));`);
  push(`  --k-video-bg: color-mix(in srgb, var(--k-video) 14%, var(--surface)); --k-image-bg: color-mix(in srgb, var(--k-image) 14%, var(--surface));`);
  push(`  --k-audio-bg: color-mix(in srgb, var(--k-audio) 14%, var(--surface)); --k-archive-bg: color-mix(in srgb, var(--k-archive) 14%, var(--surface));`);
  push(`  --chart-1: var(--accent); --chart-2: var(--ok); --chart-3: var(--warn); --chart-4: var(--bad);`);
  push(`}`);

  // 3. All 13 skins from the single table.
  const skinIds = Object.keys(web.skins);
  skinIds.forEach((id, i) => {
    const skin = web.skins[id];
    const decls = SKIN_ROLES.map(role => `${role}: ${skin.colors[role]};`).join(' ');
    push(`${skinSelector(id, i === 0)} { color-scheme: ${skin.mode}; ${decls} }`);
  });

  // 4. EXP2 §4 semantic reference palette (mirrored in UiTokens.kt Semantics).
  push(`/* EXP2 §4 semantic reference palette (Signal Console 2.0, measured 22 December 2026).`);
  push(`   Canonical values are mirrored in UiTokens.kt (Semantics) and guarded by tests/design-tokens.test.cjs.`);
  push(`   These are reference tokens: the live themes below keep their own names and values. */`);
  push(`:root {`);
  const exp2Lines = [
    ['dark', ['text', 'secondary', 'surface0', 'surface1', 'surface2', 'surface3']],
    ['dark', ['accent', 'on-accent', 'accent-container', 'on-accent-container']],
    ['dark', ['success', 'warning', 'danger', 'info', 'stale']],
    ['dark', ['border', 'border-strong']],
    ['light', ['text', 'secondary', 'surface0', 'surface1', 'surface2', 'surface3']],
    ['light', ['accent', 'on-accent', 'accent-container', 'on-accent-container']],
    ['light', ['success', 'warning', 'danger', 'info', 'stale']],
    ['light', ['border', 'border-strong']],
    ['oled', ['text', 'secondary', 'surface0', 'surface1', 'surface2', 'surface3']],
    ['oled', ['accent', 'on-accent', 'accent-container', 'on-accent-container']],
    ['oled', ['success', 'warning', 'danger', 'info', 'stale']],
    ['oled', ['border', 'border-strong']],
  ];
  for (const [theme, roles] of exp2Lines) {
    push(`  ${roles.map(role => `--exp2-${theme}-${role}: ${web.exp2[theme][role]};`).join(' ')}`);
  }
  push(`}`);

  // 5. Semantic aliases (skin-aware) and legacy palette aliases.
  push(`/* Semantic aliases for new components. Existing names stay the source of truth, so all 13`);
  push(`   themes and every saved user preference keep working; nothing is renamed or removed. */`);
  push(`:root, [data-skin] {`);
  push(`  ${Object.entries(web.aliases.skin).map(([k, v]) => `${k}: ${v};`).join(' ')}`);
  push(`}`);
  push(`/* Shared console components. Extend these classes for future pages. */`);
  push(`:root {`);
  push(`  ${Object.entries(web.aliases.root).map(([k, v]) => `${k}: ${v};`).join(' ')}`);
  push(`}`);

  // 6. Elevations and kind colours per colour mode (derived from web.skins modes).
  const lightIds = skinIds.filter(id => web.skins[id].mode === 'light');
  const darkIds = skinIds.filter(id => web.skins[id].mode === 'dark');
  const lightSel = [':root', ...lightIds.map(id => `[data-skin="${id}"]`)].join(', ');
  const darkSel = darkIds.map(id => `[data-skin="${id}"]`).join(', ');
  const shadowDecls = mode => {
    const s = web.shadows[mode];
    return `--shadow: ${s.shadow}; --pop: ${s.pop}; ` +
      Object.entries(s.kind).map(([k, v]) => `--${k}: ${v};`).join(' ');
  };
  push(`${lightSel} { ${shadowDecls('light')} }`);
  push(`${darkSel} { ${shadowDecls('dark')} }`);

  // 7. Radius, elevation and density modes as token sets (no scattered overrides).
  for (const mode of RADIUS_MODE_ORDER) {
    const m = web.radiusModes[mode];
    push(`html[data-radius="${mode}"] { --r: ${m.r}; --r-sm: ${m['r-sm']}; --radius-lg: ${m['radius-lg']}; }`);
  }
  for (const mode of SHADOW_MODE_ORDER) {
    const m = web.shadows.modes[mode];
    push(`html[data-shadow="${mode}"] { --shadow: ${m.shadow}; --pop: ${m.pop}; }`);
  }
  for (const mode of DENSITY_ORDER) {
    const d = web.density[mode];
    push(`html[data-density="${mode}"] { --pad: ${d.pad}; --gap: ${d.gap}; --row-h: ${d['row-h']}; }`);
  }

  // 8. Literal tokens: every raw colour literal migrated from dashboard.css lives in
  // tokens.json web.literals and is emitted here, so application CSS uses only --nx-*.
  const literals = web.literals || {};
  if (Object.keys(literals).length) {
    push(`/* Literal colour tokens (tokens.json web.literals): application CSS uses var(--nx-literal-*). */`);
    push(`:root { ${Object.entries(literals).map(([id, hex]) => `--nx-literal-${id}: ${hex};`).join(' ')} }`);
  }
  // 9. --nx-* aliases for every generated token, evaluated against the active skin and any
  // inline override (e.g. accent/font set by the Customize panel), so application CSS can
  // reference tokens only through the --nx- namespace.
  const bodySoFar = out.join('\n');
  const aliasNames = [...new Set([...bodySoFar.matchAll(/(--[a-zA-Z0-9_-]+)\s*:/g)].map(m => m[1]))]
    .filter(n => !n.startsWith('--nx-') && !n.startsWith('--exp2-'));
  push(`/* --nx-* aliases: canonical token names above, applied by dashboard.css and components. */`);
  push(`:root, [data-skin] { ${aliasNames.map(n => `--nx-${n.slice(2)}: var(${n});`).join(' ')} }`);
  push(`${END}`);
  return out.join('\n');
}

function replaceRegion(css, generated) {
  const start = css.indexOf(START);
  if (start < 0) throw new Error('dashboard.css has no DESIGN-TOKENS:START marker');
  const end = css.indexOf(END, start);
  if (end < 0) throw new Error('dashboard.css has no DESIGN-TOKENS:END marker');
  return css.slice(0, start) + generated + css.slice(end + END.length);
}

function main(argv) {
  const mode = argv[2] || '--check';
  const tokens = JSON.parse(fs.readFileSync(TOKENS, 'utf8'));
  const generated = renderTokens(tokens);
  if (mode === '--print') { process.stdout.write(generated + '\n'); return 0; }
  const css = fs.readFileSync(CSS_FILE, 'utf8');
  const next = replaceRegion(css, generated);
  const tokensCss = fs.existsSync(TOKENS_FILE) ? fs.readFileSync(TOKENS_FILE, 'utf8') : '';
  if (mode === '--write') {
    if (next !== css) fs.writeFileSync(CSS_FILE, next);
    if (tokensCss !== generated + '\n') fs.writeFileSync(TOKENS_FILE, generated + '\n');
    console.log('design-tokens: wrote dashboard.css token layer and tokens.css from tokens.json');
    return 0;
  }
  if (mode === '--check') {
    if (next !== css) {
      console.error('design-tokens: dashboard.css token layer is stale; run node tools/design-tokens.cjs --write');
      return 1;
    }
    if (tokensCss !== generated + '\n') {
      console.error('design-tokens: tokens.css is stale; run node tools/design-tokens.cjs --write');
      return 1;
    }
    console.log('design-tokens: dashboard.css token layer and tokens.css match tokens.json');
    return 0;
  }
  console.error(`unknown mode: ${mode} (use --write, --check or --print)`);
  return 2;
}

module.exports = {renderTokens, replaceRegion, TOKENS_FILE, SKIN_ROLES, EXP2_ROLES, TYPE_ORDER, SPACE_ORDER, FONT_ORDER, DENSITY_ORDER, RADIUS_MODE_ORDER, SHADOW_MODE_ORDER};

if (require.main === module) process.exitCode = main(process.argv);
