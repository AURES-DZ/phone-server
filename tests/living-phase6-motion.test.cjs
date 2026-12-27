'use strict';
// LIVING-6 Phase 6 Motion & Feedback guard (REQ-20261223-179):
// token-driven transitions, reduced-motion guards and consistent feedback states.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');

test('Phase 6 motion: transitions use motion/easing tokens and reduced motion disables them', () => {
  const css = read('app/src/main/assets/dashboard.css');
  const start = css.indexOf('/* LIVING-6 Phase 6 Motion & Feedback');
  assert.ok(start > 0, 'LIVING-6 CSS marker exists');
  const block = css.slice(start);
  assert.match(block, /var\(--nx-motion-fast\)/);
  assert.match(block, /var\(--nx-easing-standard\)/);
  assert.match(block, /\.badge, \.notice, \.toast, \.btn/);
  assert.match(block, /prefers-reduced-motion: reduce/);
  assert.match(block, /transition: none/);
  assert.match(block, /animation: none/);
  assert.doesNotMatch(block, /transition:\s*all/, 'no transition: all');
  assert.doesNotMatch(block, /#[0-9a-fA-F]{3,8}\b/, 'no raw hex colours');
  assert.doesNotMatch(block, /(?:padding|margin|gap|row-gap|column-gap)[a-z-]*\s*:[^;]*\d(?:\.\d+)?(?:px|rem|em)/, 'spacing uses tokens');
  assert.match(read('docs/ROADMAP.md'), /\[x\] LIVING-6/, 'roadmap marks LIVING-6');
});
