// Run with node --test tests/mobile-dashboard.test.cjs (no dependencies).
const {test} = require('node:test');
const assert = require('node:assert/strict');
const vm = require('node:vm');
const fs = require('node:fs');
const html = fs.readFileSync('app/src/main/assets/dashboard.html', 'utf8');
const full = html.split('<script>')[2].split('</script>')[0];
const script = full.slice(full.indexOf('// ---- Mobile sidebar'), full.indexOf('// ---- Routing'));

function setup(mobile = true) {
  const nodes = new Map(), listeners = {};
  const classes = new Set();
  const document = {activeElement: null, body: {classList: {toggle(name, on) { on ? classes.add(name) : classes.delete(name); }}},
    addEventListener(name, handler) { listeners[name] = handler; }};
  function $(id) {
    if (!nodes.has(id)) nodes.set(id, {attributes: {}, inert: false, hidden: false, offsetParent: {}, onclick: null,
      setAttribute(k, v) { this.attributes[k] = v; }, removeAttribute(k) { delete this.attributes[k]; },
      addEventListener(k, v) { if (k === 'click') this.onclick = v; else this[k] = v; },
      click(event) { if (this.onclick) this.onclick(event); },
      focus() { document.activeElement = this; },
      querySelectorAll() { return [$('#navClose'), $('#firstLink'), $('#lastLink')]; }});
    return nodes.get(id);
  }
  // Pre-create firstLink and lastLink
  $('#firstLink'); $('#lastLink');
  const media = {matches: mobile, addEventListener(name, handler) { this.change = handler; }};
  const context = vm.createContext({$, document, matchMedia: () => media,
    stored: () => '', store: () => {}, prefs: {layout: {shell: 'sidebar'}},
    DashboardI18n: {initLanguageSelector: () => {}, translatePage: () => {}}});
  vm.runInContext(script, context);
  return {$, document, classes, media, listeners, run: code => vm.runInContext(code, context)};
}

test('mobile navigation opens a modal sidebar and makes the background inaccessible', () => {
  const t = setup();
  assert.equal(t.$('#sidebar').inert, true);
  t.$('#navToggle').onclick();
  assert.equal(t.$('#sidebar').inert, false);
  assert.equal(t.$('#sidebar').attributes['aria-modal'], 'true');
  assert.equal(t.$('#navToggle').attributes['aria-expanded'], 'true');
  assert.equal(t.$('main').inert, true);
  assert.equal(t.$('.top').inert, true);
  assert.equal(t.$('#navBackdrop').hidden, false);
  assert.equal(t.document.activeElement, t.$('#navClose'));
});
test('outside tap, Escape and a link to the current page all dismiss the drawer', () => {
  const t = setup();
  for (const close of [() => t.$('#navBackdrop').onclick(), () => t.listeners.keydown({key: 'Escape', preventDefault() {}}),
    () => t.$('#sidebar').click({target: {closest: () => ({})}})]) {
    t.$('#navToggle').onclick(); close();
    assert.equal(t.$('#navToggle').attributes['aria-expanded'], 'false');
    assert.equal(t.$('#sidebar').inert, true);
    assert.equal(t.$('main').inert, false);
    assert.equal(t.document.activeElement, t.$('#navToggle'));
  }
});
test('keyboard focus stays in the open sidebar in both directions', () => {
  const t = setup(); t.$('#navToggle').onclick();
  t.$('#lastLink').focus();
  t.listeners.keydown({key: 'Tab', shiftKey: false, preventDefault() {}});
  assert.equal(t.document.activeElement, t.$('#navClose'));
  t.listeners.keydown({key: 'Tab', shiftKey: true, preventDefault() {}});
  assert.equal(t.document.activeElement, t.$('#lastLink'));
});
test('resizing to desktop restores persistent navigation and unlocks the page', () => {
  const t = setup(); t.$('#navToggle').onclick();
  t.media.matches = false; t.media.change();
  assert.equal(t.$('#sidebar').inert, false);
  assert.equal(t.$('#sidebar').attributes['aria-hidden'], undefined);
  assert.equal(t.$('#sidebar').attributes['role'], undefined);
  assert.equal(t.$('main').inert, false);
  assert.equal(t.classes.has('nav-open'), false);
});
test('each page has one navigation entry, including optional cameras, and no bottom tab bar', () => {
  assert.ok(!html.includes('class="tabbar"'));
  const nav = html.match(/<nav class="nav"[\s\S]*?<\/nav>/)[0];
  for (const page of ['overview', 'modules', 'deploys', 'files', 'ssh', 'ai', 'camera', 'cameras', 'phone', 'cluster', 'updates', 'settings']) {
    assert.equal((nav.match(new RegExp(`data-tab="${page}"`, 'g')) || []).length, 1);
  }
});
test('settings is split into four tabs and updates is its own page', () => {
  const settings = html.match(/<section data-view="settings"[\s\S]*?<\/section>/)[0];
  for (const id of ['server', 'appearance', 'backup', 'recovery']) {
    assert.match(settings, new RegExp(`data-settings-tab="${id}"`));
    assert.match(settings, new RegExp(`data-settings-pane="${id}"`));
  }
  assert.doesNotMatch(settings, /data-settings-tab="updates"/, 'updates left Settings');
  assert.doesNotMatch(settings, /id="updateBox"/, 'updates live on their own page');
  assert.match(settings, /id="aboutBox"/, 'the author credit lives under Settings > Server > About');
  const updates = html.match(/<section data-view="updates"[\s\S]*?<\/section>/)[0];
  assert.match(updates, /id="updateBox"/);
  assert.match(updates, /data-act="emUpdate"/);
  assert.doesNotMatch(html, /href="#settings\/updates"/, 'update links no longer detour through Settings');
  assert.ok((html.match(/href="#updates"/g) || []).length >= 3, 'navigation and both update pills open Updates directly');
});

test('phone control owns power and Shizuku, and the new features have setup guides', () => {
  const phone = html.match(/<section data-view="phone"[\s\S]*?<\/section>/)[0];
  const settings = html.match(/<section data-view="settings"[\s\S]*?<\/section>/)[0];
  assert.match(phone, /id="powerBox"/);
  assert.match(phone, /id="shizukuBox"/);
  assert.match(phone, /id="appCtlBox"/);
  assert.match(html, /async function renderAppControl\(\)/);
  assert.match(html, /api\('phone\/apps'\)/);
  assert.match(html, /data-app-do="launch"/);
  assert.match(html, /async function appAction\(b\)/);
  const power = html.match(/async function renderPower\(\)[\s\S]*?\n}/)[0];
  assert.match(power, /s\.server/, 'the power page reports whether the server holds its locks');
  assert.match(power, /srv\.held/);
  assert.doesNotMatch(settings, /id="powerBox"|id="shizukuBox"/, 'power and Shizuku no longer live in Settings');
  assert.match(html, /data-shizuku="open"/);
  assert.match(html, /data-shizuku="grant"/);
  assert.match(html, /data-act="guide" data-id="shizuku"/);
  for (const id of ['phone', 'shizuku', 'backup', 'modules', 'ha', 'mcp', 'dock', 'encrypted-dns']) {
    assert.ok(html.includes(`\n  ${id}: {title:`) || html.includes(`\n  '${id}': {title:`), `missing in-dashboard guide: ${id}`);
  }
  assert.ok(!html.includes('<your-tailnet>'), 'MCP must show the real Tailscale address, not a placeholder');
});

test('mobile drawer reopens at the top and the footer junk stays hidden on phones', () => {
  const t = setup();
  t.$('.nav').scrollTop = 240;
  t.$('#navToggle').onclick();
  assert.equal(t.$('.nav').scrollTop, 0, 'opening the drawer resets the nav scroll to the top');
  // Safe-area rules must come AFTER the unguarded .side/main rules to win the cascade.
  const sideSafe = html.lastIndexOf('env(safe-area-inset-top)');
  assert.ok(sideSafe > html.indexOf('.side { grid-row: 1 / 3;'), 'safe-area .side padding must override the base rule');
  assert.match(html, /main \{ padding: 24px 16px calc\(80px \+ env\(safe-area-inset-bottom\)\); \}/, 'main bottom padding must clear the mobile bar');
  assert.doesNotMatch(html, /main \{ padding: 24px 16px 48px; \}/, 'the old 48px rule that hid content under the bar is gone');
  assert.match(html, /\.side-foot \.sig, #sideDevice, \.side-foot \.update-pill \{ display: none; \}/, 'signature/device/update pill stay out of the phone drawer');
  assert.match(html, /\.side\[data-more\] \.nav \{ -webkit-mask-image: none; mask-image: none; \}/, 'no top fade ghosting on mobile');
  assert.match(html, /\.mobile-bar\[hidden\] \{ display: none !important; \}/, 'hidden attribute must beat the mobile-bar display rule');
  assert.doesNotMatch(html, /\[dir="rtl"\] html\[data-layout=/, 'dead RTL selectors can never match');
});

test('poll refresh never rebuilds under the user and preserves scroll', () => {
  const body = html.slice(html.indexOf('async function refresh()'), html.indexOf("document.addEventListener('visibilitychange'"));
  assert.match(body, /activeElement/, 'editing guard reads the focused element');
  assert.match(body, /INPUT\|TEXTAREA\|SELECT/, 'form fields pause the poll');
  assert.match(body, /window\.scrollY < keepY - 2/, 'scroll position is restored after a render clamped it');
  assert.match(html, /html, body \{ overscroll-behavior: none; \}/, 'pull-to-refresh cannot reload the page');
  assert.match(html, /<script src="\/dashboard-i18n\.js" defer>/, 'i18n bundle must not block first paint');
});
