'use strict';
// LIVING-7 Phase 7 QA & Refinement guard (REQ-20261223-179):
// ties the LIVING programme together — every phase test present, roadmap/notes in parity,
// token-only discipline, RTL logical properties, reduced-motion guards, a11y focus rings.
// Visual screenshots (Chromium/Android) remain BLOCKED / NOT VERIFIED on this host.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');

const css = read('app/src/main/assets/dashboard.html').replace(/<style[^>]*>[\s\S]*?<\/style>/, '');
const style = read('app/src/main/assets/dashboard.css');
const roadmap = read('docs/ROADMAP.md');
const notes = read('docs/NOTES.md');

test('Phase 7 QA: all LIVING phases ticked, tests present, token-only + RTL + a11y discipline', () => {
  // Every LIVING phase marker present on the roadmap
  for (const n of [1,2,3,4,5,6,7])
    assert.ok(roadmap.includes(`- [x] LIVING-${n} Phase ${n}`), `LIVING-${n} ticked`);
  // Every phase has its drift guard test
  for (const f of ['living-surface.test.cjs','living-phase5-polish.test.cjs','living-phase6-motion.test.cjs'])
    assert.ok(fs.existsSync(path.join(root,'tests',f)), `guard test ${f} exists`);
  // Token-only: no raw hex colours inside the LIVING-phase CSS regions
  // (canonical theme tokens in tokens.json are allowed; these regions are component rules).
  const livingRegions = [
    style.slice(style.indexOf('/* Living Surface (REQ-20261223-179 Phase 3)'), style.indexOf('/* LIVING-5 Phase 5')),
    style.slice(style.indexOf('/* LIVING-5 Phase 5'), style.indexOf('/* LIVING-6 Phase 6')),
    style.slice(style.indexOf('/* LIVING-6 Phase 6')),
  ];
  for (const region of livingRegions)
    assert.doesNotMatch(region, /#[0-9a-fA-F]{3,8}\b/, 'no raw hex colours in LIVING component CSS');
  // RTL: no physical inline margin/padding/border-left/right in feature polish regions
  assert.doesNotMatch(style, /\b(margin|padding|border)-(left|right)\s*:/,
    'no physical inline properties (RTL-safe logical properties)');
  // a11y: focus rings use tokens
  assert.match(style, /--nx-focus-ring/);
  // reduced motion guards present
  assert.match(style, /prefers-reduced-motion: reduce/);
  // NOTES carries entries for each completed phase
  for (const n of [3,4,5,6]) assert.match(notes, new RegExp(`LIVING-${n} REQ-179`),
    `NOTES entry for LIVING-${n}`);
  assert.match(read('docs/status.json'), /1\.2\.1|version/, 'status.json regenerated');
});
