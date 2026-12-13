'use strict';
// The phone is the primary screen: an app bar with the page name, a
// thumb-reachable dock, bottom-sheet dialogs and real touch feedback.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const root = path.join(__dirname, '..');
const html = fs.readFileSync(path.join(root, 'app/src/main/assets/dashboard.html'), 'utf8');
const phone = () => {
  const at = html.indexOf('/* ===== Phone experience');
  assert.ok(at > 0, 'the phone experience layer is missing');
  return html.slice(at, html.indexOf('</style>', at));
};

test('the phone viewport handles notches and the on-screen keyboard', () => {
  assert.match(html, /name="viewport"[^>]*viewport-fit=cover/);
  assert.match(html, /name="viewport"[^>]*interactive-widget=resizes-content/);
  assert.match(html, /name="theme-color"[^>]*data-theme-color/);
  const appearance = html.slice(html.indexOf('function applyAppearance()'), html.indexOf('systemDark.addEventListener'));
  assert.match(appearance, /meta\[name="theme-color"\]/);
  assert.match(appearance, /themeColor\.content = getComputedStyle\(rootEl\)/);
});

test('the app bar names the current page instead of repeating the brand', () => {
  assert.match(html, /id="mobilePageTitle"/);
  assert.match(html, /function syncMobileTitle\(\)/);
  assert.match(html, /syncMobileTitle\(\);\s*\n\s*refresh\(\);/);
  assert.match(html, /addEventListener\('langchange'[\s\S]{0,400}syncMobileTitle\(\)/);
  const css = phone();
  assert.match(css, /\.top \.brand \{ display: none; \}/);
  assert.match(css, /text-overflow: ellipsis/);
  assert.match(css, /env\(safe-area-inset-top\)/);
});

test('the bottom dock is hidden with the drawer and stays above the home indicator', () => {
  const css = phone();
  assert.match(css, /\.mobile-bar\[hidden\] \{ display: none !important; \}/);
  assert.match(css, /\.mobile-bar \{[\s\S]*?safe-area-inset-bottom/);
  assert.match(css, /main \{ padding-bottom: calc\(88px \+ env\(safe-area-inset-bottom\)\)/);
  assert.match(css, /\.toasts \{ bottom: calc\(88px \+ env\(safe-area-inset-bottom\)\)/);
  assert.match(css, /\.mobile-bar a\[aria-current="page"\] svg\.i \{ background: var\(--accent-soft\)/);
  // The dock belongs to the signed-in app, not the login card.
  assert.match(html, /mobileBar\.hidden = !mobile \|\| sidebarOpen \|\| !signedIn/);
  assert.match(html, /if \(mobileBar\) mobileBar\.hidden = true;/);
});

test('dialogs become bottom sheets and the palette fills the screen', () => {
  const css = phone();
  assert.match(css, /dialog:not\(\.slideover\):not\(#commandPalette\)[\s\S]*?margin: auto 0 0/);
  // The sheet follows the theme radius instead of a hardcoded 22px.
  assert.match(css, /border-radius: var\(--radius-lg\) var\(--radius-lg\) 0 0/);
  assert.match(css, /dialog:not\(\.slideover\):not\(#commandPalette\) \{\s*width: 100% !important;[\s\S]*?padding-top: 18px/);
  assert.match(css, /dialog:not\(\.slideover\):not\(#commandPalette\) \.dlg-head \{ padding-top: 8px; \}/);
  assert.match(css, /@keyframes sheet-up/);
  assert.match(css, /padding-bottom: env\(safe-area-inset-bottom\)/);
  assert.match(css, /#commandPalette[\s\S]*?height: 100dvh/);
  assert.match(css, /#commandPalette \.command-results \{ max-height: none; flex: 1; \}/);
});

test('phone typography is calm and touch targets answer the finger', () => {
  const css = phone();
  assert.match(css, /h2 \{[\s\S]*?text-transform: none/);
  assert.match(css, /text-wrap: balance/);
  assert.match(css, /\.breadcrumbs \{ display: none; \}/);
  assert.match(css, /@media \(hover: none\), \(pointer: coarse\)/);
  assert.match(css, /transform: scale\(\.97\)/);
  assert.match(css, /html \{ -webkit-tap-highlight-color: transparent; \}/);
  assert.match(css, /orientation: landscape/);
  assert.match(css, /html\[data-scrolled="1"\] \.top/);
});
