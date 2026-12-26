'use strict';
// REQ-140 Phase 1: one appearance preference contract across ui-prefs.json, Config.appearance,
// AppearanceCore and MobileUi.look/UiTokens, plus reusable component primitives.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');

test('AppearanceCore owns one contract: normalize, mirror, config->prefs, sync both ways', () => {
  const core = read('app/src/main/java/dev/phoneserver/AppearanceCore.kt');
  for (const fn of ['fun normalizeConfigAppearance(', 'fun configMirror(', 'fun prefsFromConfig(', 'fun syncMirror('])
    assert.ok(core.includes(fn), fn);
  assert.match(core, /"oled"/);
  assert.match(core, /"system"/);
  const ui = read('app/src/main/java/dev/phoneserver/MobileUi.kt');
  assert.match(ui, /AppearanceCore\.syncMirror\(/);
  assert.match(ui, /cfg\.appearance = /);
  const cfg = read('app/src/main/java/dev/phoneserver/Config.kt');
  assert.match(cfg, /AppearanceCore\.normalizeConfigAppearance\(/);
  const prefs = read('app/src/main/java/dev/phoneserver/UiPrefs.kt');
  assert.match(prefs, /fun syncThemeFromConfig\(/);
  const settings = read('app/src/main/java/dev/phoneserver/SettingsActivity.kt');
  assert.match(settings, /\.syncThemeFromConfig\(/);
  const dash = read('app/src/main/java/dev/phoneserver/Dashboard.kt');
  assert.match(dash, /AppearanceCore\.syncMirror\(/);
  const jvm = read('app/src/test/java/dev/phoneserver/AppearanceCoreTest.kt');
  for (const name of ['configMirrorFollowsDashboardLook', 'nativeConfigRoundTripsIntoDashboardPrefs', 'persistenceAfterRestartIsStableAndMalformedSafe'])
    assert.ok(jvm.includes(name), name);
});

test('component primitives use --nx-* tokens only and reduced motion stays safe', () => {
  const css = read('app/src/main/assets/dashboard.css');
  for (const cls of ['.nx-stack', '.nx-row', '.nx-chip', '.nx-state', '.nx-state[data-state="error"]', '.nx-state[data-state="stale"]'])
    assert.ok(css.includes(cls), cls);
  const start = css.indexOf('/* Component primitives');
  assert.ok(start > 0, 'primitives section marker');
  const block = css.slice(start, start + 4000);
  assert.doesNotMatch(block, /#[0-9a-fA-F]{3,8}\b/, 'primitives carry no raw hex');
  assert.match(block, /var\(--nx-space-/);
  assert.match(block, /var\(--nx-r\b|var\(--nx-radius/);
  assert.match(block, /var\(--nx-surface/);
  assert.match(block, /var\(--nx-line/);
  assert.match(block, /prefers-reduced-motion/);
});
