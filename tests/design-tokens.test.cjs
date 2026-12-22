'use strict';
// EXP2 Phase 1 exit gate: the §4 semantic palette is identical in UiTokens.kt and dashboard.css,
// every pair in the measured contrast table passes WCAG 2.x AA, and the migrated Android files
// carry no hardcoded colour/size literals or English UI strings.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');
const uiTokens = read('app/src/main/java/dev/phoneserver/UiTokens.kt');
const css = read('app/src/main/assets/dashboard.css');
const dock = read('app/src/main/java/dev/phoneserver/DockSettings.kt');

const ROLES = ['text', 'secondary', 'surface0', 'surface1', 'surface2', 'surface3', 'accent', 'onAccent',
  'accentContainer', 'onAccentContainer', 'success', 'warning', 'danger', 'info', 'stale', 'border', 'borderStrong'];
const CSS_ROLE = {text: 'text', secondary: 'secondary', surface0: 'surface0', surface1: 'surface1', surface2: 'surface2',
  surface3: 'surface3', accent: 'accent', 'on-accent': 'onAccent', 'accent-container': 'accentContainer', 'on-accent-container': 'onAccentContainer',
  success: 'success', warning: 'warning', danger: 'danger', info: 'info', stale: 'stale', border: 'border', 'border-strong': 'borderStrong'};

function kotlinPalette(name, next) {
  const start = uiTokens.indexOf(`fun ${name}() = Semantics(`);
  assert.ok(start > 0, `Semantics.${name} exists`);
  const chunk = uiTokens.slice(start, uiTokens.indexOf(`fun ${next}(`, start));
  const hexes = [...chunk.matchAll(/Palette\.c\("#([0-9A-Fa-f]{6})"\)/g)].map(m => '#' + m[1].toUpperCase());
  assert.equal(hexes.length, ROLES.length, `${name} has every role`);
  return Object.fromEntries(ROLES.map((r, i) => [r, hexes[i]]));
}
const KOTLIN = {dark: kotlinPalette('dark', 'light'), light: kotlinPalette('light', 'oled'), oled: kotlinPalette('oled', 'of')};

function cssPalette(theme) {
  const out = {};
  for (const m of css.matchAll(new RegExp(`--exp2-${theme}-([a-z0-9-]+):\\s*(#[0-9A-Fa-f]{6})`, 'g'))) {
    const role = CSS_ROLE[m[1]];
    if (role) out[role] = m[2].toUpperCase();
  }
  return out;
}

function channel(c) { c /= 255; return c <= 0.03928 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4); }
function luminance(hex) {
  const h = hex.replace('#', '');
  return 0.2126 * channel(parseInt(h.slice(0, 2), 16)) + 0.7152 * channel(parseInt(h.slice(2, 4), 16)) + 0.0722 * channel(parseInt(h.slice(4, 6), 16));
}
function contrast(a, b) {
  const [x, y] = [luminance(a), luminance(b)].sort((m, n) => n - m);
  return (x + 0.05) / (y + 0.05);
}
const AA_TEXT = 4.5, AA_UI = 3.0;

test('the §4 semantic palette is identical in UiTokens.kt and dashboard.css', () => {
  for (const theme of ['dark', 'light', 'oled']) {
    const web = cssPalette(theme);
    assert.deepEqual(web, KOTLIN[theme], `${theme} roles match`);
  }
});

test('every §4 contrast pair passes WCAG AA (4.5 text, 3.0 large/UI/border-strong)', () => {
  for (const [theme, t] of Object.entries(KOTLIN)) {
    for (const s of ['surface0', 'surface1', 'surface2', 'surface3']) {
      const r = contrast(t.text, t[s]);
      assert.ok(r >= AA_TEXT, `${theme} text on ${s}: ${r.toFixed(2)}`);
    }
    for (const s of ['surface0', 'surface1']) {
      const r = contrast(t.secondary, t[s]);
      assert.ok(r >= AA_TEXT, `${theme} secondary on ${s}: ${r.toFixed(2)}`);
    }
    for (const s of ['surface0', 'surface1']) {
      const r = contrast(t.accent, t[s]);
      assert.ok(r >= AA_TEXT, `${theme} accent on ${s}: ${r.toFixed(2)}`);
    }
    const container = contrast(t.onAccentContainer, t.accentContainer);
    assert.ok(container >= AA_TEXT, `${theme} on accent-container: ${container.toFixed(2)}`);
    for (const role of ['success', 'warning', 'danger', 'info', 'stale']) {
      const r = contrast(t[role], t.surface1);
      assert.ok(r >= AA_TEXT, `${theme} ${role} on surface: ${r.toFixed(2)}`);
    }
    for (const s of ['surface0', 'surface1']) {
      const r = contrast(t.borderStrong, t[s]);
      assert.ok(r >= AA_UI, `${theme} border-strong on ${s}: ${r.toFixed(2)} (UI boundary)`);
    }
  }
});

test('web keeps its variable names, all 13 themes and the semantic aliases', () => {
  const skins = new Set([...css.matchAll(/\[data-skin="([^"]+)"\]/g)].map(m => m[1]));
  for (const id of ['ps-light', 'ps-dark', 'oled', 'midnight', 'forest', 'ember', 'nordic', 'paper', 'solar', 'contrast-dark', 'contrast-light', 'terminal', 'lavender'])
    assert.ok(skins.has(id), `theme ${id} still exists`);
  assert.equal(skins.size, 13, 'no theme was added or removed');
  for (const alias of ['--sem-text: var(--text)', '--sem-surface-1: var(--surface)', '--sem-success: var(--ok)',
    '--sem-danger: var(--bad)', '--sem-border: var(--line)', '--border-strong: var(--line-2)'])
    assert.ok(css.includes(alias), alias);
  assert.match(read('app/src/main/assets/dashboard.html'), /ps\.prefs/, 'saved user preferences keep their key');
});

test('the migrated Dock settings carry no hardcoded colour/size literals or English strings', () => {
  assert.doesNotMatch(dock, /0x[0-9A-Fa-f]{8}/, 'no ARGB literals');
  assert.doesNotMatch(dock, /#[0-9A-Fa-f]{6}\b/, 'no hex colours');
  assert.doesNotMatch(dock, /\btextSize\s*=/, 'text sizes come from TypeStyle');
  assert.doesNotMatch(dock, /"[A-Za-z][A-Za-z ]{3,}"/, 'visible copy comes from strings.xml');
  assert.match(dock, /MobileUi\(ctx as Activity\)/, 'uses the shared toolkit');
  assert.match(dock, /ui\.switchRow\(/, 'toggles are MobileUi switches');
  assert.match(dock, /ui\.listRow\(/, 'actions are MobileUi rows');
  assert.match(dock, /ui\.chip\(/, 'choices are MobileUi chips');
});

test('the dock and MacroPads string keys exist in EN, AR and PT-BR', () => {
  const strings = Object.fromEntries(['values', 'values-ar', 'values-pt-rBR']
    .map(d => [d, read(`app/src/main/res/${d}/strings.xml`)]));
  const keys = new Set([
    ...[...dock.matchAll(/R\.string\.(dock_settings_[a-z0-9_]+)/g)].map(m => m[1]),
    ...[...read('app/src/main/java/dev/phoneserver/MacroPadActivity.kt').matchAll(/R\.string\.(macropad_[a-z0-9_]+)/g)].map(m => m[1]),
    ...[...read('app/src/main/java/dev/phoneserver/MacroLookEditor.kt').matchAll(/R\.string\.(macropad_[a-z0-9_]+)/g)].map(m => m[1]),
  ]);
  assert.ok(keys.size > 30, `found ${keys.size} keys`);
  for (const k of keys) for (const [dir, text] of Object.entries(strings))
    assert.ok(text.includes(`name="${k}"`), `${dir} has ${k}`);
});
