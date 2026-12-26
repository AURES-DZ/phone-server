'use strict';
// REQ-136 appearance application: the dashboard's saved appearance (ui-prefs.json skin,
// mode system/fixed, density) must reach the native palette and be screenshot-gated.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');

test('AppearanceCore maps dashboard skins to the native palette and MobileUi uses it', () => {
  const core = read('app/src/main/java/dev/phoneserver/AppearanceCore.kt');
  assert.match(core, /object AppearanceCore/);
  assert.match(core, /fun resolve\(/);
  assert.match(core, /phoneserver-dark/);
  assert.match(core, /"oled" ->|OLED/);
  for (const fn of ['skinsFollowDashboardPrefs', 'systemModeUsesLightDarkPairAndAliases', 'invalidOrMissingPrefsFallBackToConfig', 'customSkinsMapToNearestPalette'])
    assert.ok(read('app/src/test/java/dev/phoneserver/AppearanceCoreTest.kt').includes(fn), fn);
  const ui = read('app/src/main/java/dev/phoneserver/MobileUi.kt');
  assert.match(ui, /AppearanceCore\.(resolve|syncMirror)\(/);
  assert.match(ui, /ui-prefs\.json/);
  assert.match(ui, /look\.oled|l\.oled/);
});

test('visual matrix includes the appearance screenshot gate', () => {
  const visual = read('tests/dashboard-mock/visual-check.cjs');
  assert.match(visual, /async function runAppearanceMatrix\(/);
  assert.match(visual, /skins: \[[^\]]*'ps-light'[^\]]*'ps-dark'[^\]]*'oled'[^\]]*'midnight'/);
  assert.match(visual, /densities: \['comfortable', 'compact'\]/);
  assert.match(visual, /appearance-\$\{skin\}-\$\{density\}-\$\{w\}\.png/);
  assert.match(visual, /dataset\.skin/);
  assert.match(visual, /if \(!appearanceMatrix\.pass\) issues\.push\(JSON\.stringify\(\{appearanceMatrix\}\)\)/);
  assert.match(visual, /const appearanceMatrix = await runAppearanceMatrix\(/);
  // The dashboard applyAppearance already publishes data-skin + density to HTML.
  const html = read('app/src/main/assets/dashboard.html');
  assert.match(html, /Object\.assign\(d, \{skin: skin\.id/);
  assert.match(html, /density: t\.density/);
});
