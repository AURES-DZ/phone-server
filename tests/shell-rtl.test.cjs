'use strict';
// REQ-115 chain: "i18n & RTL completion for the shell" — logical-properties audit slice.
// Shell CSS uses logical properties (inset-inline-*, margin-inline-*, padding-inline-*);
// the remaining physical `left:` values are 50% centering only. The switch knob follows
// the inline direction instead of a scaleX(-1) mirror hack. Guide keys stay in parity
// across en/ar/pt-BR (the CI gate for the catalogue-to-guide extension).
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');
const css = read('app/src/main/assets/dashboard.css');
const html = read('app/src/main/assets/dashboard.html');
const i18n = read('app/src/main/assets/dashboard-i18n.js');

test('shell CSS carries no physical inline properties; left: is centering only', () => {
  assert.doesNotMatch(css, /\b(margin|padding|border)-(left|right)\s*:/, 'no physical margin/padding/border side properties');
  assert.doesNotMatch(css, /\btext-align:\s*(left|right)\b/, 'no physical text alignment');
  const lefts = [...css.matchAll(/(?<![\w-])left:\s*([^;}]+)/g)].map(m => m[1].trim());
  assert.ok(lefts.length > 0 && lefts.every(v => v === '50%'), `every left: is 50% centering, got ${JSON.stringify(lefts)}`);
  assert.doesNotMatch(css, /(?<![\w-])right:\s*[0-9]/, 'no physical right anchoring');
});

test('switch knob follows the inline direction (logical inset + directional travel)', () => {
  assert.match(css, /\.switch::after \{[^}]*inset-inline-start: 3px/, 'base knob anchored logically');
  assert.match(css, /\.switch::after \{ top: 14px; inset-inline-start: 4px; \}/, 'density knob anchored logically');
  assert.doesNotMatch(css, /\[dir="rtl"\] \.switch \{ transform: scaleX\(-1\); \}/, 'no whole-switch mirror hack');
  assert.match(css, /\[dir="rtl"\] \.switch\[aria-checked="true"\]::after \{ transform: translateX\(-16px\); \}/);
  assert.match(css, /\[dir="rtl"\] \.switch\[aria-checked="true"\]::after \{ transform: translateX\(-20px\); \}/);
  // Drawer reference: the sidebar already slides from the inline-start side in both directions.
  assert.match(css, /inset-inline-start: 0;[^}]*translateX\(calc\(-100% - 8px\)\)/);
  assert.match(css, /\[dir="rtl"\] \.side \{ transform: translateX\(calc\(100% \+ 8px\)\); \}/);
});

test('guide keys are in parity across en/ar/pt-BR and every used guide key exists', () => {
  const enAt = i18n.indexOf('en: {');
  const arAt = i18n.indexOf('ar: {', enAt);
  const ptAt = i18n.indexOf("'pt-BR': {", arAt);
  assert.ok(enAt > 0 && arAt > enAt && ptAt > arAt, 'all three catalogues found');
  const guideKeys = seg => new Set([...seg.matchAll(/'(guide\.[\w.]+)'\s*:/g)].map(m => m[1]));
  const en = guideKeys(i18n.slice(enAt, arAt));
  const ar = guideKeys(i18n.slice(arAt, ptAt));
  const pt = guideKeys(i18n.slice(ptAt));
  assert.ok(en.size >= 100, `guide catalogue is substantial (${en.size} keys)`);
  assert.deepEqual([...ar].sort(), [...en].sort(), 'Arabic guide keys match English exactly');
  assert.deepEqual([...pt].sort(), [...en].sort(), 'Portuguese guide keys match English exactly');
  const used = new Set([...html.matchAll(/'(guide\.[\w.]+)'/g)].map(m => m[1]));
  for (const key of used) assert.ok(en.has(key), `guide key used in the dashboard exists in English: ${key}`);
});
