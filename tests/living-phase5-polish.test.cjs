'use strict';
// LIVING-5 Phase 5 Feature Screens polish guard (REQ-20261223-179):
// token-only, RTL-safe, reduced-motion-safe CSS; DOM/actions preserved.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');

test('Phase 5 polish: Modules/Files/Devices/Settings use tokens, logical props and reduced motion', () => {
  const css = read('app/src/main/assets/dashboard.css');
  const html = read('app/src/main/assets/dashboard.html');
  const start = css.indexOf('/* LIVING-5 Phase 5 Feature Screens polish');
  assert.ok(start > 0, 'LIVING-5 CSS marker exists');
  const block = css.slice(start);
  assert.match(block, /var\(--nx-focus-ring\)/);
  assert.match(block, /min-height: 44px/);
  assert.match(block, /overflow-wrap: anywhere/);
  assert.match(block, /prefers-reduced-motion: reduce/);
  assert.doesNotMatch(block, /#[0-9a-fA-F]{3,8}\b/, 'no raw hex colours');
  assert.doesNotMatch(block, /\b(margin|padding|border)-(left|right)\s*:|text-align:\s*(left|right)/, 'no physical inline properties');
  assert.doesNotMatch(block, /(?:padding|margin|gap|row-gap|column-gap)[a-z-]*\s*:[^;]*\d(?:\.\d+)?(?:px|rem|em)/, 'spacing uses tokens, not raw literals');
  // feature screens keep their canonical DOM hooks (no action regressions)
  for (const id of ['settingsTabs', 'stab-server', 'spanel-server', 'fileList', 'devicesList', 'modSearch', 'modCategory', 'deviceFilter'])
    assert.ok(html.includes(`id="${id}"`), `#${id} preserved`);
  assert.match(read('docs/ROADMAP.md'), /\[x\] LIVING-5/, 'roadmap marks LIVING-5');
});
