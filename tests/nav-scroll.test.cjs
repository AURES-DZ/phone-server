'use strict';
// The sidebar must scroll itself, never the window: routing and polling used to call
// scrollIntoView() on nav elements, which yanked the whole page (and the reader) around.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const html = fs.readFileSync(path.join(__dirname, '..', 'app/src/main/assets/dashboard.html'), 'utf8');

test('nav scrolling adjusts the nav list, not the window', () => {
  assert.match(html, /function scrollNavTo\(el\)/);
  assert.match(html, /nav\.scrollTop \+= r\.top - nr\.top - nr\.height \/ 2/);
  // Both nav call sites (openNavGroup and the aria-current highlight) go through it.
  assert.match(html, /if \(id && scroll\) scrollNavTo\(/);
  assert.match(html, /scrollNavTo\(\$\('\.nav a\[aria-current="page"\]'\)\)/);
});

test('no nav element is ever passed to scrollIntoView', () => {
  const calls = [...html.matchAll(/(\$\$?\(?[^)\n]*nav[^)\n]*\)?\.scrollIntoView|\.nav [^\n]*scrollIntoView)/gi)];
  assert.equal(calls.length, 0, `nav scrollIntoView calls remain: ${calls.map(c => c[0]).join(' | ')}`);
  assert.doesNotMatch(html, /\$\(`\.nav [^`]*`\)\?\.scrollIntoView/);
});

test('routing to a new page resets scroll, polling never does', () => {
  assert.match(html, /if \(tab !== lastRouteTab\) \{\s*\n\s*lastRouteTab = tab;\s*\n\s*window\.scrollTo\(0, 0\);/);
  const refresh = html.slice(html.indexOf('async function refresh()'), html.indexOf('document.addEventListener(\'visibilitychange\''));
  assert.doesNotMatch(refresh, /scrollTo|scrollIntoView|location\.(reload|hash)|route\(\)/);
});

test('the desktop sidebar is exactly one viewport tall, so its footer/fade never pop in at page bottom', () => {
  // Sticky + viewport height: the nav scrolls inside the sidebar and the footer stays pinned to
  // the viewport bottom at any page scroll position (glitch reported at the bottom of the page).
  assert.match(html, /\.side \{ position: sticky; top: 0; height: 100vh; height: 100dvh;/);
  // The topbar layout overrides the height, so the base rule must not leak into it.
  assert.match(html, /html\[data-layout="topbar"\] \.side \{[^}]*height: 56px/);
  // The mobile drawer is already fixed + full height.
  assert.match(html, /@media[^{]*\{[^}]*\.side \{ position: fixed;[^}]*height: 100dvh/);
});
