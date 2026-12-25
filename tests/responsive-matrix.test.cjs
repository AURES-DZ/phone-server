'use strict';
// REQ-115 chain: "Responsive & touch matrix". The browser verdict stays the weekly
// visual.yml run (overflow/CLS/targets measured per view); this gate pins the matrix
// shape in source so it cannot silently shrink: 360 + 390 viewports with screenshots for
// every migrated page, tables scroll inside their wrapper, the node selector yields
// width before the brand does, and the touch-target floors stay in the CSS.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');
const html = read('app/src/main/assets/dashboard.html').replace(/\r\n/g, '\n');
const css = read('app/src/main/assets/dashboard.css');
const visual = read('tests/dashboard-mock/visual-check.cjs');

test('visual matrix measures 360px and 390px for every page, with shots for migrated pages', () => {
  assert.match(visual, /\{name: 'mobile360', shot: 'mobile360', width: 360, height: \d+\}/);
  assert.match(visual, /\{name: 'mobile', shot: 'mobile', width: 390, height: 844\}/);
  assert.match(visual, /TARGET_MIN_PX = 40/, 'the harness measures the 40px WCAG floor per view');
  // Screenshots cover the migrated set (shell + Overview/Modules/Files/Cluster/Settings).
  const shots = visual.slice(visual.indexOf('if (shots && vp.shot'));
  assert.match(shots, /\['overview', 'modules', 'files', 'cluster', 'settings'/);
  // Overflow + target checks run for every page at every viewport (one measurement pass).
  assert.match(visual, /for \(const vp of viewports\) \{[\s\S]*?for \(const tab of pages\)/);
});

test('the Files table scrolls inside its wrapper, and wide tables share the pattern', () => {
  const box = html.slice(html.indexOf('id="fBox"'), html.indexOf('<tbody id="fRows">'));
  assert.match(box, /<div class="tablewrap"><table class="ftable">/, 'ftable sits in an overflow wrapper');
  assert.match(css, /\.tablewrap \{ overflow-x: auto; max-width: 100%; \}/);
  // The database grid pattern the wrapper mirrors.
  assert.match(css, /\.gridwrap \{ overflow: auto;/);
  assert.match(html, /class="gridwrap" tabindex="0"><table class="dtable dgrid"/);
});

test('the node selector yields width before the brand; 44px floors and reduced motion stay', () => {
  // Node selector shrinks fluidly from the first narrow breakpoint…
  assert.match(css, /\.top \.nodesel \{ max-width: min\(60vw, 280px\); min-width: 0; flex: 1; \}/);
  assert.match(css, /\.top \.nodesel select \{ text-overflow: ellipsis; min-height: 44px;/);
  // …while the brand never shrinks (flex-shrink: 0) and only its image drops at 480px.
  assert.match(css, /\.top \.brand \{ flex-shrink: 0; \}/);
  assert.match(css, /@media \(max-width: 480px\) \{ \.top \.brand img \{ display: none; \}/);
  // Touch floors in the shell CSS.
  assert.match(css, /\.top #navToggle \{ min-width: 44px; min-height: 44px;/);
  assert.match(css, /\.mobile-bar a, \.mobile-bar button \{[^}]*min-height: 56px;/);
  assert.match(css, /\.switch \{ width: 44px; height: 44px;/, 'density switch keeps the 44px target');
  assert.match(css, /\.ftable td \{[^}]*height: 48px;/, 'file rows keep the 48px row height');
  // Reduced motion is honoured globally and on the shell transitions.
  assert.match(css, /@media \(prefers-reduced-motion: reduce\) \{ \*, \*::before, \*::after \{ animation-duration: \.01ms !important;/);
  assert.match(css, /@media \(prefers-reduced-motion: reduce\) \{ \.side, #sidebarCollapse svg, \.nav-group \.chev \{ transition: none; \} \}/);
});
