'use strict';

// Token parity gate for every web surface (ROADMAP: "Token parity gate for every
// web surface, with one documented default identity").
//
// The documented default identity is the dashboard's indigo pair: ps-light
// (also the bare :root / no-explicit-skin default) and ps-dark. See the
// "Default web identity" section in docs/BRANDING.md. This gate covers WEB
// surfaces only; the Android UiTokens curated teal palette is mapped by role
// in the separate Android Appearance Adapter roadmap item, so it is not
// asserted here.
//
// The core role list is derived from dashboard.html: CORE_COLOR is every
// colour token its ps-light skin block defines except the terminal pair
// (--term-bg/--term-fg, terminal-only roles), and CORE_STRUCT is the
// structural subset of its :root tokens (radius/font/spacing/motion) that
// every surface must carry with identical values. If dashboard.html gains a
// new skin colour role the derivation check below fails until this list and
// the surfaces are updated together.

const {test} = require('node:test');
const assert = require('node:assert/strict');
const {readFileSync, readdirSync, statSync} = require('node:fs');
const {join} = require('node:path');

const ROOT = join(__dirname, '..');
const ASSETS = join(ROOT, 'app/src/main/assets');

const LIGHT_SKIN = 'ps-light';
const DARK_SKIN = 'ps-dark';

const CORE_COLOR = [
  '--bg', '--surface', '--surface-2', '--line', '--line-2',
  '--text', '--text-2', '--muted', '--accent', '--on-accent',
  '--ok', '--warn', '--bad', '--on-danger', '--code',
];
const CORE_STRUCT = [
  '--space-1', '--space-2', '--space-3', '--space-4', '--space-5', '--space-6',
  '--r', '--r-sm', '--radius-lg',
  '--font-sans', '--font-head', '--font-mono',
  '--ease', '--duration-normal',
];
const TERMINAL_ONLY = ['--term-bg', '--term-fg'];

// ---------------------------------------------------------------------------
// Small CSS parsing helpers (formatting-tolerant; no whole-file regexes over
// declarations). Supports the constructs these surfaces use: style blocks,
// @media nesting, [data-skin="…"] selectors and var(--x) values.
// ---------------------------------------------------------------------------

function normalizeValue(value) {
  return String(value)
    .trim()
    .replace(/\s+/g, ' ')
    .replace(/,\s/g, ',')
    .replace(/\(\s/g, '(')
    .replace(/\s\)/g, ')')
    .toLowerCase()
    .replace(/#([0-9a-f]{3,8})(?![0-9a-f])/g, (m, h) => {
      if (h.length === 3 || h.length === 4) return '#' + [...h].map(c => c + c).join('');
      return '#' + h; // 6 or 8 digits: already canonical
    });
}

function findHexes(text) {
  // The trailing lookahead also rejects identifier continuations, so a JS
  // selector such as '#back2Btn' is not mistaken for the colour #bac.
  return [...String(text).matchAll(/#(?:[0-9a-fA-F]{8}|[0-9a-fA-F]{6}|[0-9a-fA-F]{4}|[0-9a-fA-F]{3})(?![0-9a-zA-Z_-])/g)]
    .map(m => normalizeValue(m[0]));
}

function stripComments(css) {
  return css.replace(/\/\*[\s\S]*?\*\//g, '');
}

function blockEnd(text, open) {
  let depth = 0;
  for (let i = open; i < text.length; i++) {
    const ch = text[i];
    if (ch === '"' || ch === "'") {
      i++;
      while (i < text.length && text[i] !== ch) { if (text[i] === '\\') i++; i++; }
      continue;
    }
    if (ch === '{') depth++;
    else if (ch === '}' && --depth === 0) return i;
  }
  return text.length;
}

function parseDeclarations(body) {
  const decls = [];
  for (const part of body.split(';')) {
    const m = /^\s*(--[-\w]+|[a-z-]+)\s*:\s*([\s\S]+?)\s*$/.exec(part);
    if (m) decls.push({name: m[1], value: m[2]});
  }
  return decls;
}

function parseRules(css) {
  const text = stripComments(css);
  const rules = [];
  const walk = (start, end, media) => {
    let i = start;
    while (i < end) {
      while (i < end && /[\s;]/.test(text[i])) i++;
      if (i >= end) break;
      const brace = text.indexOf('{', i);
      const semi = text.indexOf(';', i);
      if (brace === -1 || brace >= end) break;
      if (semi !== -1 && semi < brace) { i = semi + 1; continue; }
      const prelude = text.slice(i, brace).trim();
      const close = blockEnd(text, brace);
      if (/^@media\b/i.test(prelude)) {
        walk(brace + 1, close, [...media, prelude]);
      } else if (!prelude.startsWith('@') && prelude) {
        const decls = parseDeclarations(text.slice(brace + 1, close));
        rules.push({
          selectorText: prelude,
          selectors: prelude.split(',').map(s => s.trim()).filter(Boolean),
          media,
          decls,
          bodyStart: brace + 1,
          bodyEnd: close,
        });
      }
      i = close + 1;
    }
  };
  walk(0, text.length, []);
  return {text, rules};
}

function isTokenRule(rule) {
  return rule.decls.length > 0 &&
    rule.decls.every(d => d.name.startsWith('--') || d.name === 'color-scheme');
}

function isBareRoot(sel) { return sel === ':root'; }

function skinOf(sel) {
  const m = /\[data-skin\s*=\s*["']([^"']+)["']\]/.exec(sel);
  return m ? m[1] : null;
}

function mergeInto(map, rule) {
  for (const d of rule.decls) if (d.name.startsWith('--')) map.set(d.name, d.value);
  return map;
}

function loadSurface(file) {
  const html = readFileSync(join(ASSETS, file), 'utf8');
  const blocks = [...html.matchAll(/<style[^>]*>([\s\S]*?)<\/style>/gi)].map(m => m[1]);
  const parsed = blocks.map(parseRules);
  const rules = parsed.flatMap(p => p.rules);

  // CSS text with token-definition bodies blanked: anything left is a
  // hardcoded value in a real rule, not a token definition.
  const outsideCss = parsed.map(({text, rules: rs}) => {
    const chars = [...text];
    for (const r of rs) {
      if (!isTokenRule(r)) continue;
      for (let i = r.bodyStart; i < r.bodyEnd; i++) chars[i] = ' ';
    }
    return chars.join('');
  }).join('\n');

  const inlineStyles = [...html.replace(/<style[^>]*>[\s\S]*?<\/style>/gi, '').matchAll(/style\s*=\s*"([^"]*)"|style\s*=\s*'([^']*)'/g)]
    .map(m => m[1] ?? m[2]);

  const defaultTokens = new Map();
  for (const r of rules) {
    if (r.media.length === 0 && r.selectors.some(isBareRoot)) mergeInto(defaultTokens, r);
  }
  const skinTokens = id => {
    const map = new Map();
    for (const r of rules) {
      if (r.media.length === 0 && r.selectors.some(s => skinOf(s) === id)) mergeInto(map, r);
    }
    return map;
  };
  const lightTokens = new Map([...defaultTokens, ...skinTokens(LIGHT_SKIN)]);
  const mediaDark = new Map();
  for (const r of rules) {
    if (r.media.some(m => /prefers-color-scheme:\s*dark/.test(m)) && r.selectors.some(isBareRoot)) mergeInto(mediaDark, r);
  }
  const skinDark = skinTokens(DARK_SKIN);
  const darkTokens = new Map([...mediaDark, ...skinDark]);

  // Tokens from a skin's primary block only (selectors drawn from bare
  // :root and that one [data-skin] selector), excluding multi-skin group
  // rules such as the shared light --shadow/--k-* block.
  const primarySkin = id => {
    const map = new Map();
    for (const r of rules) {
      if (r.media.length !== 0) continue;
      if (!r.selectors.some(s => skinOf(s) === id)) continue;
      if (!r.selectors.every(s => isBareRoot(s) || skinOf(s) === id)) continue;
      mergeInto(map, r);
    }
    return map;
  };
  return {file, html, rules, defaultTokens, lightTokens, darkTokens, mediaDark, skinDark, primarySkin, outsideCss, inlineStyles};
}

const dashboard = loadSurface('dashboard.html');
const shares = loadSurface('shares.html');
const directShare = loadSurface('direct-share.html');
const SURFACES = [dashboard, shares, directShare];

function colorValues(tokens) {
  const out = {};
  for (const name of CORE_COLOR) out[name] = tokens.has(name) ? normalizeValue(tokens.get(name)) : null;
  return out;
}

function structValues(tokens) {
  const out = {};
  for (const name of CORE_STRUCT) out[name] = tokens.has(name) ? normalizeValue(tokens.get(name)) : null;
  return out;
}

// ---------------------------------------------------------------------------

test('core role list is derived from the dashboard ps-light block and :root', () => {
  const dashSkin = dashboard.primarySkin(LIGHT_SKIN);
  for (const name of CORE_COLOR) assert.ok(dashSkin.has(name), `dashboard ps-light defines ${name}`);
  const extra = [...dashSkin.keys()].filter(k => !CORE_COLOR.includes(k));
  for (const name of extra) assert.ok(TERMINAL_ONLY.includes(name), `dashboard ps-light token ${name} is not in the derived core list; update CORE_COLOR and the surfaces together`);
  for (const name of TERMINAL_ONLY) assert.ok(dashSkin.has(name), `terminal-only ${name} still defined by dashboard`);
  assert.deepEqual([...dashboard.primarySkin(DARK_SKIN).keys()].sort(), [...dashSkin.keys()].sort(), 'ps-dark defines the same skin tokens as ps-light');
  for (const name of CORE_STRUCT) assert.ok(dashboard.defaultTokens.has(name), `dashboard :root defines ${name}`);
  for (const name of [LIGHT_SKIN, DARK_SKIN]) {
    assert.ok(dashboard.rules.some(r => r.selectors.some(s => skinOf(s) === name)), `dashboard defines [data-skin="${name}"]`);
  }
});

test('every web surface defines the same core token names', () => {
  for (const s of SURFACES) {
    for (const name of CORE_COLOR) {
      assert.ok(s.lightTokens.has(name), `${s.file} light defines ${name}`);
      assert.ok(s.darkTokens.has(name), `${s.file} dark defines ${name}`);
    }
    for (const name of CORE_STRUCT) assert.ok(s.defaultTokens.has(name), `${s.file} defines ${name}`);
  }
});

test('default (no explicit skin) identity is identical across web surfaces', () => {
  const refColors = colorValues(dashboard.defaultTokens);
  const refStruct = structValues(dashboard.defaultTokens);
  // :root must still be the ps-light default in the dashboard itself.
  assert.deepEqual(colorValues(dashboard.lightTokens), refColors, 'dashboard :root equals ps-light for the core colours');
  for (const s of SURFACES) {
    assert.deepEqual(colorValues(s.defaultTokens), refColors, `${s.file} :root (no explicit skin) matches the dashboard default`);
    assert.deepEqual(structValues(s.defaultTokens), refStruct, `${s.file} structural tokens match the dashboard :root`);
    assert.deepEqual(colorValues(s.lightTokens), refColors, `${s.file} ${LIGHT_SKIN} matches the dashboard default`);
  }
});

test('dark default identity is identical across web surfaces', () => {
  const refDark = colorValues(dashboard.darkTokens);
  for (const s of SURFACES) {
    assert.deepEqual(colorValues(s.darkTokens), refDark, `${s.file} dark matches dashboard ${DARK_SKIN}`);
  }
  // Where a surface carries both mechanisms, they must agree.
  for (const s of SURFACES) {
    if (s.mediaDark.size && s.skinDark.size) {
      assert.deepEqual(colorValues(s.mediaDark), colorValues(s.skinDark), `${s.file} media-dark and [data-skin="${DARK_SKIN}"] agree`);
    }
  }
});

test('dashboard SKINS table matches its CSS default pair', () => {
  const entries = [...dashboard.html.matchAll(/\{\s*id:\s*'(ps-light|ps-dark)'([^}]*)\}/g)];
  assert.equal(entries.length, 2, 'SKINS table defines ps-light and ps-dark');
  for (const [, id, rest] of entries) {
    const fields = Object.fromEntries([...rest.matchAll(/(\w+):\s*'(#[0-9a-fA-F]+)'/g)].map(m => [m[1], normalizeValue(m[2])]));
    const tokens = id === LIGHT_SKIN ? dashboard.lightTokens : dashboard.darkTokens;
    for (const jsName of ['bg', 'surface', 'text', 'accent']) {
      assert.equal(normalizeValue(tokens.get('--' + jsName)), fields[jsName], `SKINS ${id}.${jsName} matches CSS --${jsName}`);
    }
  }
});

test('no surface hardcodes a divergent accent hex outside its token definitions', () => {
  // Accents of every non-default dashboard skin, from its CSS skin blocks.
  const divergent = new Set();
  for (const r of dashboard.rules) {
    for (const sel of r.selectors) {
      const id = skinOf(sel);
      if (!id || id === LIGHT_SKIN || id === DARK_SKIN) continue;
      const decl = r.decls.find(d => d.name === '--accent');
      if (decl) divergent.add(normalizeValue(decl.value));
    }
  }
  assert.ok(divergent.size >= 5, 'collected the non-default skin accents from dashboard.css');
  for (const hex of findHexes(dashboard.outsideCss)) {
    assert.ok(!divergent.has(hex), `dashboard.css hardcodes a non-default accent ${hex} outside token definitions`);
  }
  // Owned surfaces are stricter: no hex colour at all outside token definitions.
  for (const s of [shares, directShare]) {
    const outside = [...findHexes(s.outsideCss), ...s.inlineStyles.flatMap(findHexes)];
    assert.deepEqual(outside, [], `${s.file} hardcodes hex colour(s) outside token definitions: ${outside.join(', ')}`);
  }
});

test('shares/direct-share scripts carry no hardcoded colours', () => {
  for (const file of ['shares.js', 'direct-share.js']) {
    const js = readFileSync(join(ASSETS, file), 'utf8');
    assert.deepEqual(findHexes(js), [], `${file} contains hex colour literal(s)`);
    assert.doesNotMatch(js, /\brgba?\s*\(|\bhsla?\s*\(/, `${file} contains an rgb()/hsl() literal; read the token instead`);
  }
});

test('shares resolves skins with the dashboard ps-* ids', () => {
  assert.match(shares.html, /\[data-skin="ps-light"\]/, 'shares defines the ps-light skin block');
  assert.match(shares.html, /\[data-skin="ps-dark"\]/, 'shares defines the ps-dark skin block');
  assert.doesNotMatch(shares.html, /\[data-skin="phoneserver-/, 'shares must not define phoneserver-* skin blocks');
  assert.doesNotMatch(shares.html, /'phoneserver-'\s*\+/, 'shares theme init must not mint phoneserver-* skin ids');
  assert.match(shares.html, /'ps-dark':'ps-light'/, 'shares theme init falls back to the ps-* pair');
});

test('guides assets carry no private palette', () => {
  const walk = dir => readdirSync(dir).flatMap(name => {
    const p = join(dir, name);
    return statSync(p).isDirectory() ? walk(p) : [p];
  });
  const files = walk(join(ASSETS, 'guides'));
  const textAssets = files.filter(f => /\.(?:html|css|js|svg)$/i.test(f));
  assert.deepEqual(textAssets, [], 'guides/ gains a text asset; gate it here instead of shipping a private palette');
  assert.ok(files.every(f => f.endsWith('.png')), 'guides/ holds only screenshot PNGs (no palette of its own)');
});

test('BRANDING.md documents the default identity the gate enforces', () => {
  const doc = readFileSync(join(ROOT, 'docs/BRANDING.md'), 'utf8');
  assert.ok(doc.includes(LIGHT_SKIN) && doc.includes(DARK_SKIN), 'BRANDING.md names the ps-light/ps-dark default pair');
  const accent = normalizeValue(dashboard.lightTokens.get('--accent'));
  assert.ok(normalizeValue(doc).includes(accent), `BRANDING.md names the default light accent ${accent}`);
});
