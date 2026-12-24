'use strict';
// MOBILEUI-R2: tables stay usable at phone widths - one scroller with a sticky first
// column and wrapped text, semantic tables kept, desktop layout untouched.
// Visual rendering at 320/360/390/412 px is NOT VERIFIED (no browser run here).
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');

const html = fs.readFileSync('app/src/main/assets/dashboard.html', 'utf8');
const css = fs.readFileSync('app/src/main/assets/dashboard.css', 'utf8');

test('dtables ride in one horizontal scroller, never the page', () => {
  const dgrid = html.indexOf('class="dtable dgrid"');
  assert.ok(dgrid > 0, 'the data grid exists');
  const before = html.slice(Math.max(0, dgrid - 120), dgrid);
  assert.match(before, /gridwrap/, 'the grid is wrapped in the scroller');
  assert.match(css, /\.gridwrap \{ overflow: auto;/);
  // No bare wide table outside a scroller wrapper in the static markup.
  for (const m of html.matchAll(/<table class="(ftable|dtable|transfer-table)/g)) {
    const start = Math.max(0, m.index - 160);
    const near = html.slice(start, m.index);
    assert.match(near, /overflow-x:auto|gridwrap|card drop/, `table at ${m.index} sits in a scroller`);
  }
});

test('phone widths get a sticky first column and a scroll affordance', () => {
  const mobile = css.slice(css.indexOf('MOBILEUI-R2'));
  assert.ok(mobile.length > 0, 'the mobile table block exists');
  assert.match(mobile, /overflow-x: clip/, 'no page-level horizontal scrollbar');
  assert.match(mobile, /position: sticky; inset-inline-start: 0/, 'the first column sticks');
  assert.match(mobile, /-webkit-overflow-scrolling: touch/);
  assert.match(mobile, /linear-gradient\(to left/, 'a fade affordance shows more to the side');
  assert.match(mobile, /\[dir="rtl"\]/, 'the sticky shadow mirrors in RTL');
});

test('text wraps and targets reach 44px at phone widths', () => {
  const mobile = css.slice(css.indexOf('MOBILEUI-R2'));
  assert.match(mobile, /\.dtable td, \.ftable td \{ overflow-wrap: anywhere; \}/);
  assert.match(mobile, /\.fname a \{ white-space: normal; overflow-wrap: anywhere; \}/, 'file names wrap instead of clipping');
  assert.match(mobile, /\.dtable \.btn, \.transfer-table \.btn, \.ftable \.acts \.btn \{ min-height: 44px; \}/);
  // Numbers stay end-aligned (existing rules, unchanged for desktop).
  assert.match(css, /\.dtable \.r \{ text-align: end;/);
  assert.match(css, /\.ftable \.c-size \{ width: 100px; text-align: end;/);
});

test('semantic tables are kept (thead and scoped headers remain)', () => {
  for (const cls of ['class="dtable', 'class="ftable', 'class="transfer-table']) {
    assert.ok(html.includes(cls), `${cls} still a real table`);
  }
  assert.ok((html.match(/scope="col"/g) || []).length >= 20, 'scoped headers remain');
  // Desktop layout is outside the media query: the sticky rule is phone-only.
  const desktopCss = css.slice(0, css.indexOf('MOBILEUI-R2'));
  assert.doesNotMatch(desktopCss, /\.dtable th:first-child, \.dtable td:first-child \{[^}]*position: sticky/, 'no sticky column on desktop');
});
