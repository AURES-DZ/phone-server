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

test('accessibility pass: icon-only buttons always carry an accessible name', () => {
  // Buttons whose whole content is one icon (static svg, a JS icon() call, or empty
  // like the guide dots / switches) have no text to name them, so aria-label must exist.
  let iconOnly = 0;
  for (const m of html.matchAll(/<button\b([^>]*)>([\s\S]*?)<\/button>/g)) {
    const text = m[2].replace(/<svg[\s\S]*?<\/svg>/g, '').replace(/\$\{icon\([^}]*\)\}/g, '').replace(/<[^>]+>/g, '').trim();
    if (text) continue; // a text label (or a ${...} label) names the button
    iconOnly++;
    assert.match(m[1], /aria-label=/, `icon-only button without a name: ${m[0].slice(0, 140)}`);
  }
  assert.ok(iconOnly >= 20, `audit stopped matching real templates (${iconOnly})`);
  assert.match(html, /data-act="removeNode"[^>]*aria-label="[^"]*common\.remove/, 'the cluster member remove button is named (with the member name)');
});

test('accessibility pass: every static table header is scoped and every dialog is named', () => {
  const staticHtml = html.slice(0, html.indexOf('// ----'));
  const ths = [...staticHtml.matchAll(/<th\b[^>]*>/g)];
  assert.ok(ths.length >= 20, `expected the static AI-usage/network/files/transfer headers, got ${ths.length}`);
  for (const m of ths) assert.match(m[0], /scope="col"/, `static table header without scope: ${m[0]}`);
  const dialogs = [...html.matchAll(/<dialog\b[^>]*>/g)];
  assert.ok(dialogs.length >= 8, `expected every dialog in the shell, got ${dialogs.length}`);
  for (const m of dialogs) assert.match(m[0], /aria-(labelledby|label)=/, `dialog without an accessible name: ${m[0]}`);
});

test('accessibility pass: tab strips sync roving tabindex with aria-selected', () => {
  for (const fn of ['showAiTab', 'showMcpTab']) {
    const body = html.match(new RegExp(`function ${fn}[\\s\\S]*?\\n}`))[0];
    assert.match(body, /b\.tabIndex = on \? 0 : -1/, `${fn} must move roving tabindex with the selected tab`);
  }
  for (const strip of ['aiTabs', 'mcpTabs']) {
    assert.match(html, new RegExp(`\\$\\('#${strip}'\\)\\?\\.addEventListener\\('keydown'`), `${strip} needs arrow/Home/End keys like the phone strip`);
  }
  assert.match(html, /data-ssh-tab[\s\S]{0,200}t\.tabIndex = on \? 0 : -1/, 'sshTab handler must sync roving tabindex');
  assert.match(html, /id="sshTab-terminal" aria-controls="sshTerminalTab" tabindex="0"/);
  assert.match(html, /id="sshTab-ssh" aria-controls="sshSshTab" tabindex="-1"/);
  assert.match(html, /id="sshTerminalTab" role="tabpanel" aria-labelledby="sshTab-terminal"/);
  assert.match(html, /id="sshSshTab" role="tabpanel" aria-labelledby="sshTab-ssh"/);
  assert.match(html, /id="stab-server"[^>]*tabindex="0"/, 'settings first tab starts in the tab order like the other strips');
});

test('accessibility pass: menus are named and phone tab chips meet the 44px target', () => {
  assert.match(html, /menuEl\.setAttribute\('role', 'menu'\);\s*\n\s*const menuName = /, 'openMenu derives a name for role=menu');
  assert.match(html, /menuEl\.setAttribute\('aria-label', menuName\)/);
  const iconRule = html.indexOf('.btn.icon, .btn.sm.icon { min-width: 44px; }');
  const chipRule = html.indexOf('.fchips button, .dash-tabs button { min-height: 44px; }');
  assert.ok(iconRule > 0 && chipRule > iconRule, 'tab-chip 44px rule must sit in the mobile block after the icon-button rule');
});

test('URL-as-state: route() parses phone/mcp/ai/ssh subpaths like settings', () => {
  const routeBody = html.slice(html.indexOf('function route()'), html.indexOf("addEventListener('hashchange', route)"));
  assert.match(routeBody, /showPhoneTab\(rest\[0\]\)/, '#phone/<pane> must drive the phone pane');
  assert.match(routeBody, /showAiTab\(rest\[0\]\)/, '#ai/<tab> must drive the AI tab');
  assert.match(routeBody, /showMcpTab\(rest\[0\]\)/, '#mcp/<tab> must drive the MCP tab');
  assert.match(routeBody, /\['terminal', 'ssh'\]\.includes\(rest\[0\]\)/, '#ssh/<terminal|ssh> must be validated before use');
  assert.match(routeBody, /ACT\.sshTab\(b\)/, '#ssh subpath reuses the existing sshTab handling');
  assert.match(html, /addEventListener\('hashchange', route\)/, 'back/forward restores pane state through hashchange -> route');
});

test('URL-as-state: tab strips sync the hash with replaceState only (no hashchange loop)', () => {
  const sync = html.slice(html.indexOf('function syncTabHash'), html.indexOf('\nfunction route()'));
  assert.match(sync, /history\.replaceState\(null, '', want\)/, 'tab clicks rewrite the current history entry in place');
  assert.match(sync, /location\.hash !== want/, 'sync is a no-op when the hash already matches (per-poll renders)');
  assert.doesNotMatch(sync, /location\.hash\s*=/, 'assigning location.hash would fire hashchange and loop/scroll');
  for (const [fn, page] of [['showPhoneTab', 'phone'], ['showAiTab', 'ai'], ['showMcpTab', 'mcp']]) {
    const body = html.match(new RegExp(`function ${fn}[\\s\\S]*?\\n}`))[0];
    assert.ok(body.includes(`syncTabHash('${page}',`), `${fn} must keep the #${page}/ subpath in step`);
  }
  assert.match(html, /syncTabHash\('ssh', tab\)/, 'sshTab keeps #ssh/<tab> in step');
  // localStorage stays the fallback when the hash has no subpath (mcp/ai), in-memory for phone.
  assert.match(html, /store\('ps\.ai\.tab', aiSubTab\)/);
  assert.match(html, /store\('ps\.mcp\.tab', mcpSubTab\)/);
  assert.match(html, /AI_TABS\.includes\(aiSubTab\)/, 'a missing/invalid #ai subpath keeps the remembered AI tab');
  assert.match(html, /MCP_TABS\.includes\(mcpSubTab\)/, 'a missing/invalid #mcp subpath keeps the remembered MCP tab');
  assert.match(html, /PHONE_PANES\.includes\(id\) \? id : phoneSubTab/, 'a missing/invalid #phone subpath keeps the current phone pane');
});

test('accessibility pass: focus appearance is defined in CSS for every control (static check)', () => {
  // Static rather than a runtime keyboard-focus sample: :focus-visible matches by input
  // modality heuristics, and programmatic focus in automation often does not trigger it,
  // so a runtime probe would be flaky and could pass vacuously. The stylesheet rules below
  // are the contract every interactive element inherits.
  assert.match(html, /:focus-visible \{ outline: 2px solid var\(--accent\); outline-offset: 2px;/, 'global keyboard focus indicator');
  assert.doesNotMatch(html, /outline:\s*none\s*!important/, 'a focus outline must never be removed with !important');
  assert.doesNotMatch(html, /(?:^|\n)\s*:focus \{ outline: none; \}/, 'a bare :focus outline removal would hide focus on every control');
  const lang = html.match(/#langSelect:focus \{[^}]*\}/)[0];
  assert.match(lang, /outline: none;/);
  assert.match(lang, /box-shadow:/, 'the one :focus outline removal carries a replacement shadow');
  const menuNone = html.indexOf('.menu button:hover, .menu button:focus-visible { background: var(--hover); outline: none; }');
  assert.ok(menuNone > 0, 'menu hover rule found');
  const menuFocus = html.indexOf('.menu button:focus-visible { outline: 2px solid var(--accent); outline-offset: -2px; }');
  assert.ok(menuFocus > menuNone, 'menu buttons regain a visible outline under :focus-visible after the hover removal');
});

// ---- Wave 7: language bootstrap, primary touch targets, cold CLS (append-only) ----
test('wave7: early lang-init script runs before the deferred catalogue and sets rtl for saved Arabic', () => {
  const earlyAt = html.indexOf('<script data-lang-init>');
  const deferredAt = html.indexOf('<script src="/dashboard-i18n.js" defer></script>');
  assert.ok(earlyAt > 0 && deferredAt > earlyAt, 'the inline lang/dir script must come before the deferred i18n load');
  const code = html.slice(earlyAt, html.indexOf('</script>', earlyAt)).replace(/<script[^>]*>/, '');
  assert.match(code, /hd\.lang/, 'early script reads the saved hd.lang');
  assert.match(code, /navigator\.language/, 'early script falls back to navigator');
  const run = (stored, nav) => {
    const documentElement = {};
    const context = vm.createContext({document: {documentElement},
      localStorage: {getItem: k => (k in stored ? stored[k] : null)}, navigator: {language: nav}});
    vm.runInContext(code, context);
    return documentElement;
  };
  assert.deepEqual(run({'hd.lang': 'ar'}, 'en-US'), {lang: 'ar', dir: 'rtl'}, 'saved Arabic from hd.lang is rtl on first paint');
  assert.equal(run({'ps.lang': 'ar'}, 'en-US').dir, 'rtl', 'ps.lang (written by applyLanguage) also applies');
  assert.deepEqual(run({'hd.lang': 'pt-BR'}, 'en-US'), {lang: 'pt-BR', dir: 'ltr'});
  assert.deepEqual(run({}, 'ar-EG'), {lang: 'ar', dir: 'rtl'}, 'navigator Arabic activates rtl');
  assert.deepEqual(run({}, 'en-US'), {lang: 'en', dir: 'ltr'}, 'default stays English ltr');
});

test('wave7: remaining primary touch targets keep a 44px hit box on mobile', () => {
  // Settings/camera checkboxes that carry inline width:auto rendered 13x44: the mobile
  // checkbox rule must beat the inline style and resist flex shrinking.
  assert.match(html, /input\[type="checkbox"\], input\[type="radio"\] \{ width: 44px !important; min-width: 44px; height: 44px; min-height: 44px; padding: 14px; margin: -14px; flex: none; \}/,
    'checkbox hit box survives inline width:auto');
  // #updVersion collapsed to 26px wide at 320px inside its flex row.
  assert.match(html, /label\.field:has\(> #updVersion\) \{ flex-basis: 100%; \}/, 'version label takes the full row so the select cannot collapse');
  assert.match(html, /#updVersion \{ min-width: 44px; \}/, 'version select keeps a 44px floor');
  // MacroPad keys squeezed to 38x44 by the configured column count.
  assert.match(html, /\.mpgrid \{ grid-template-columns: repeat\(var\(--cols\), minmax\(44px, 1fr\)\); overflow-x: auto; \}/,
    'macropad tracks floor at 44px and scroll instead of squeezing');
  assert.match(html, /\.mpkey, \.mpempty \{ min-width: 44px; min-height: 44px; \}/, 'macropad keys meet the 44px goal both ways');
});

test('wave7: camera tiles/media reserve their shape so arriving frames do not resize the grid', () => {
  assert.match(html, /\.vf \{ position: relative;[^}]*aspect-ratio: 4 \/ 3;/, 'live box reserves 4/3 before frames');
  assert.match(html, /\.wall \.vf \{ aspect-ratio: 4 \/ 3; \}/, 'wall tiles reserve 4/3');
  assert.match(html, /#preview \.media img, #preview \.media video \{[^}]*aspect-ratio: 4 \/ 3;/, 'capture preview media reserves its box');
  assert.match(html, /\.capture \.thumb \{ width: 56px; height: 42px; aspect-ratio: 4 \/ 3;/, 'capture thumbs reserve 4/3');
  const fit = html.slice(html.indexOf('function fitLive()'), html.indexOf('function renderLive(state)'));
  assert.doesNotMatch(fit, /\.style\.aspectRatio/, 'fitLive must not resize the live box when a frame lands');
  assert.doesNotMatch(fit, /\.style\.maxWidth/, 'fitLive must not resize the live box width when a frame lands');
  assert.match(fit, /fitCanvas\(img, \$\('#liveFrame'\), r\)/, 'frames letterbox inside the reserved box');
  const reserve = html.slice(html.indexOf('function reserveLiveBox'), html.indexOf('function fitLive()'));
  assert.match(reserve, /side \? '3 \/ 4' : '4 \/ 3'/, 'the reserved shape follows the camera rotation up front');
  const open = html.slice(html.indexOf('function openLive(id)'), html.indexOf('async function liveLoop'));
  assert.ok(open.indexOf('reserveLiveBox(') > -1 && open.indexOf('reserveLiveBox(') < open.indexOf("$('#liveBox').classList.remove('hidden')"),
    'openLive reserves the box shape before showing it');
  const render = html.slice(html.indexOf('function renderLive(state)'), html.indexOf('// ---- All cameras'));
  assert.match(render, /reserveLiveBox\(cam\)/, 'renderLive re-reserves from the live camera metadata');
});

// ---- Wave 8: settings pane + permissions-tour step in the hash route (append-only) ----
const w8Sync = html.slice(html.indexOf('function syncTabHash'), html.indexOf('\nfunction route()'));
const w8Settings = html.slice(html.indexOf('const SETTINGS_TABS'), html.indexOf('async function renderSettings'));
const w8TourText = html.slice(html.indexOf('const TOUR_STEP_TEXT'), html.indexOf('\n};', html.indexOf('const TOUR_STEP_TEXT')) + 3);
const w8TourHelpers = html.slice(html.indexOf('function tourKnownStep'), html.indexOf('function tourResultRow'));
const w8PhonePanes = html.slice(html.indexOf('const PHONE_PANES'), html.indexOf('\n', html.indexOf('const PHONE_PANES')));
const w8ShowPhone = html.slice(html.indexOf('function showPhoneTab'), html.indexOf("$('#phoneTabs').onclick"));
function wave8Ctx(initialHash) {
  assert.ok(w8Sync.includes('replaceState') && w8Settings.includes('showSettingsTab') && w8TourHelpers.includes('showTourHash'), 'wave8 slices must be found');
  const tabs = ['server', 'appearance', 'backup', 'recovery'].map(id => ({
    dataset: {settingsTab: id}, attributes: {}, tabIndex: 0,
    setAttribute(k, v) { this.attributes[k] = v; }, focus() { this._focused = true; },
  }));
  const panes = ['server', 'appearance', 'backup', 'recovery'].map(id => ({
    dataset: {settingsPane: id}, classList: {hidden: false, toggle(k, on) { this.hidden = on; }},
  }));
  const noteEl = {textContent: ''};
  const tabsEl = {onclick: null, onkeydown: null, focus() {}};
  const stripEl = {scrollTo() {}, clientWidth: 400};
  const els = new Map();
  let hashVal = initialHash, assigns = 0, refreshCalls = 0;
  const replaced = [];
  const $ = sel => {
    if (sel === '#settingsRouteNote') return noteEl;
    if (sel === '#settingsTabs') return tabsEl;
    if (sel === '#phoneTabs') return stripEl;
    const m = /data-settings-tab="([^"]+)"/.exec(sel);
    if (m) return tabs.find(t => t.dataset.settingsTab === m[1]);
    if (/data-phone-tab=/.test(sel)) return {offsetLeft: 0, clientWidth: 40};
    if (!els.has(sel)) els.set(sel, {textContent: '', style: {}, dataset: {}, scrollTo() {}, focus() {}, setAttribute() {}, removeAttribute() {}, classList: {toggle() {}, add() {}, remove() {}}});
    return els.get(sel);
  };
  const $$ = sel => sel.startsWith('#settingsTabs') ? tabs : (sel.includes('data-settings-pane') ? panes : []);
  const ctx = vm.createContext({$, $$, console,
    location: {get hash() { return hashVal; }, set hash(v) { assigns++; hashVal = v.startsWith('#') ? v : '#' + v; }},
    history: {replaceState(s, t, u) { replaced.push(u); hashVal = u; }},
    tx: (k, f) => f, esc: s => String(s ?? ''), refresh: () => { refreshCalls++; },
    stored: () => null, store: () => {}});
  const code = w8Sync + "\nlet tab = 'overview';\nlet tourSnapshot = null;\nlet tourOpen = false, tourFocusStep = '', tourRouteNote = '';\n"
    + w8TourText + '\n' + w8PhonePanes + "\nlet phoneSubTab = 'overview';\n"
    + w8TourHelpers + '\n' + w8ShowPhone + '\n' + w8Settings
    + '\nthis.exports = {showSettingsTab, showPhoneTab, showTourHash, syncTourHash, syncTabHash, tourOpenAt, tourClose,'
    + ' get state() { return {settingsTab, tourOpen, tourFocusStep, tourRouteNote, phoneSubTab}; },'
    + ' setTab: t => { tab = t; },'
    + " dispatch: h => { const [raw, ...rest] = h.slice(1).split('/').map(s => { try { return decodeURIComponent(s); } catch (e) { return s; } }); tab = raw;"
    + " if (raw === 'settings') showSettingsTab(rest[0]);"
    + " if (raw === 'phone') { showPhoneTab(rest[0]); showTourHash(rest[1], rest[2]); } }};";
  vm.runInContext(code, ctx);
  const go = h => { hashVal = h; ctx.exports.dispatch(hashVal); return hashVal; };
  return {exports: ctx.exports, go, noteEl, tabsEl, tabs, panes, replaced,
    hash: () => hashVal, assigns: () => assigns, refreshCalls: () => refreshCalls};
}

test('wave8: route() wires settings pane and tour step subpaths into their show* helpers', () => {
  const routeBody = html.slice(html.indexOf('function route()'), html.indexOf("addEventListener('hashchange', route)"));
  assert.match(routeBody, /showSettingsTab\(rest\[0\]\)/, '#settings/<pane> drives the settings pane');
  assert.match(routeBody, /showTourHash\(rest\[1\], rest\[2\]\)/, '#phone/permissions/tour/<STEP> drives the tour state');
  assert.match(routeBody, /showPhoneTab\(rest\[0\]\)/, '#phone/<pane> still drives the phone pane');
  const handlers = html.slice(html.indexOf("$('#settingsTabs').onclick"), html.indexOf('async function renderSettings'));
  assert.match(handlers, /showSettingsTab\(b\.dataset\.settingsTab\)/, 'settings clicks flow through showSettingsTab');
  assert.match(handlers, /showSettingsTab\(SETTINGS_TABS\[next\]\)/, 'settings arrow keys flow through showSettingsTab');
  assert.doesNotMatch(handlers, /location\.hash\s*=/, 'settings handlers never assign location.hash');
  const show = html.slice(html.indexOf('function showSettingsTab'), html.indexOf("$('#settingsTabs').onclick"));
  assert.match(show, /syncTabHash\('settings', settingsTab\)/, 'showSettingsTab syncs #settings/<pane> itself');
});

test('wave8: every settings pane round-trips hash -> route dispatch -> same hash (reload-safe)', () => {
  for (const pane of ['server', 'appearance', 'backup', 'recovery']) {
    const t = wave8Ctx('#settings');
    t.go('#settings/' + pane);
    assert.equal(t.exports.state.settingsTab, pane, `#settings/${pane} restores the ${pane} pane`);
    assert.equal(t.hash(), '#settings/' + pane, `#settings/${pane} syncs back unchanged`);
    assert.equal(t.assigns(), 0, 'settings sync is replaceState-only');
    const reloaded = wave8Ctx(t.hash());
    reloaded.go(t.hash());
    assert.equal(reloaded.exports.state.settingsTab, pane, `copied link #settings/${pane} reopens the same pane`);
    assert.equal(reloaded.hash(), '#settings/' + pane);
  }
});

test('wave8: stale settings pane falls back to Server with inline note; absent subpath keeps memory', () => {
  const t = wave8Ctx('#settings');
  t.go('#settings/nope');
  assert.equal(t.exports.state.settingsTab, 'server', 'unknown pane falls back to the section default');
  assert.match(t.noteEl.textContent, /nope/, 'note names the bogus pane');
  assert.match(t.noteEl.textContent, /server/i, 'note names the fallback pane');
  assert.equal(t.hash(), '#settings/server', 'hash is cleaned to the default pane');
  t.go('#settings/backup');
  assert.equal(t.noteEl.textContent, '', 'a known pane clears the note');
  t.go('#settings');
  assert.equal(t.exports.state.settingsTab, 'backup', 'no subpath keeps the in-memory pane');
  assert.equal(t.hash(), '#settings/backup', 'absent subpath re-syncs the remembered pane');
  assert.equal(t.assigns(), 0);
});

test('wave8: tour subpath round-trips through route dispatch (valid, bare, stale, absent, pane-switch)', () => {
  const t = wave8Ctx('#phone');
  t.go('#phone/permissions/tour/SHIZUKU');
  assert.equal(t.exports.state.tourOpen, true);
  assert.equal(t.exports.state.tourFocusStep, 'SHIZUKU', 'known step restores exactly');
  assert.equal(t.hash(), '#phone/permissions/tour/SHIZUKU');
  assert.equal(t.assigns(), 0, 'tour sync is replaceState-only');
  const reloaded = wave8Ctx(t.hash());
  reloaded.go(t.hash());
  assert.equal(reloaded.exports.state.tourFocusStep, 'SHIZUKU', 'copied tour link reopens the same step');
  t.go('#phone/permissions/tour');
  assert.deepEqual([t.exports.state.tourOpen, t.exports.state.tourFocusStep], [true, ''], 'bare tour opens unresolved (renderTour picks the current step)');
  assert.equal(t.hash(), '#phone/permissions/tour');
  t.go('#phone/permissions/tour/BOGUS_STEP');
  assert.deepEqual([t.exports.state.tourOpen, t.exports.state.tourFocusStep, t.exports.state.tourRouteNote], [true, '', 'BOGUS_STEP'], 'stale step opens bare with the bogus id kept as a note');
  assert.equal(t.hash(), '#phone/permissions/tour', 'stale step hash falls back to bare tour until renderTour resolves it');
  t.go('#phone/permissions/notatour');
  assert.deepEqual([t.exports.state.tourOpen, t.exports.state.tourRouteNote], [false, 'notatour'], 'unknown permissions sub-segment closes the tour with a note');
  assert.equal(t.hash(), '#phone/permissions');
  t.go('#phone/permissions/tour/SHIZUKU');
  t.go('#phone/permissions');
  assert.equal(t.exports.state.tourFocusStep, 'SHIZUKU', 'absent tour segment keeps the in-memory focused step');
  assert.equal(t.hash(), '#phone/permissions/tour/SHIZUKU');
  t.go('#phone/apps');
  assert.equal(t.exports.state.tourOpen, false, 'leaving the permissions pane closes the tour');
  assert.equal(t.hash(), '#phone/apps');
  assert.equal(t.assigns(), 0);
});

test('wave8: syncTabHash accepts segment arrays, no-ops when current, and respects the page guard', () => {
  const t = wave8Ctx('#overview');
  t.exports.setTab('phone');
  t.exports.syncTabHash('phone', ['permissions', 'tour', 'SHIZUKU']);
  assert.equal(t.hash(), '#phone/permissions/tour/SHIZUKU', 'array segments join into the tour subpath');
  const replacedCount = t.replaced.length;
  t.exports.syncTabHash('phone', ['permissions', 'tour', 'SHIZUKU']);
  assert.equal(t.replaced.length, replacedCount, 'matching hash is a no-op (cheap on poll re-renders)');
  t.exports.syncTabHash('phone', 'apps');
  assert.equal(t.hash(), '#phone/apps', 'single-segment form still works (wave 6 callers)');
  t.exports.setTab('ai');
  t.exports.syncTabHash('phone', 'permissions');
  assert.equal(t.hash(), '#phone/apps', 'sync for another page is ignored');
  assert.equal(t.assigns(), 0, 'syncTabHash never assigns location.hash');
});

test('wave8: settings click and arrow-key handlers switch, sync and keep focus without hash assignment', () => {
  const t = wave8Ctx('#settings/server');
  t.go('#settings/server');
  t.tabsEl.onclick({target: {closest: () => ({dataset: {settingsTab: 'backup'}})}});
  assert.equal(t.exports.state.settingsTab, 'backup', 'click flows through showSettingsTab');
  assert.equal(t.hash(), '#settings/backup');
  assert.ok(t.refreshCalls() >= 1, 'click refreshes pane content');
  t.tabsEl.onkeydown({key: 'ArrowRight', preventDefault() {}});
  assert.equal(t.exports.state.settingsTab, 'recovery');
  assert.equal(t.hash(), '#settings/recovery');
  assert.equal(t.tabs.find(x => x.dataset.settingsTab === 'recovery')._focused, true, 'arrow key keeps focus on the newly selected tab');
  assert.equal(t.assigns(), 0, 'handlers never assign location.hash');
});

// ---- Wave 9: unknown-pane key, focus appearance + forced-colors (append-only) ----
test('wave9: invalid settings pane note uses route.settings.unknownPane with naming placeholders', () => {
  const t = wave8Ctx('#settings');
  t.go('#settings/nope');
  assert.match(t.noteEl.textContent, /Unknown settings pane "nope" — showing server instead\./, 'note is the single catalogue sentence with name+pane filled');
  assert.equal(t.hash(), '#settings/server');
  const show = html.slice(html.indexOf('function showSettingsTab'), html.indexOf("$('#settingsTabs').onclick"));
  assert.match(show, /route\.settings\.unknownPane/);
  assert.match(show, /typeof tx === 'function'/, 'typeof tx guard kept for vm slices');
});

test('wave9: focus appearance is not obscured and every outline:none carries a compensation', () => {
  assert.match(html, /:focus-visible \{ outline: 2px solid var\(--accent\); outline-offset: 2px; scroll-margin: 12px 8px;/, 'global focus ring keeps scroll-margin so sticky chrome cannot cover it');
  assert.doesNotMatch(html, /outline:\s*none\s*!important/);
  const noneRules = [...html.matchAll(/\{[^}]*outline:\s*none[^}]*\}/g)].map(m => m[0]);
  assert.equal(noneRules.length, 4, `expected the four audited outline:none sites, found ${noneRules.length}: ${noneRules.join(' | ')}`);
  const lang = html.match(/#langSelect:focus \{[^}]*\}/)[0];
  assert.match(lang, /box-shadow:/, '#langSelect:focus compensates with a shadow ring in the same rule');
  const recorder = html.match(/\.recorder \{[^}]*\}/)[0];
  assert.match(recorder, /border: 2px dashed/, '.recorder compensates with its dashed border in the same rule');
  assert.match(html, /\.recorder:focus-visible \{ outline: 2px solid var\(--accent\); outline-offset: 2px; \}/, '.recorder regains a focus ring under :focus-visible');
  assert.match(html, /\.rel-node:hover \.rel-box, \.rel-node:focus-visible \.rel-box \{ stroke: var\(--accent\); stroke-width: 2; \}/, '.rel-node compensates with the .rel-box focus stroke');
  const menuNone = html.indexOf('.menu button:hover, .menu button:focus-visible { background: var(--hover); outline: none; }');
  const menuFocus = html.indexOf('.menu button:focus-visible { outline: 2px solid var(--accent); outline-offset: -2px; }');
  assert.ok(menuNone > 0 && menuFocus > menuNone, 'menu buttons compensate via background plus the later :focus-visible outline (wave 7 contract)');
});

test('wave9: forced-colors block maps focus, borders, selected and switch states to system colours', () => {
  const start = html.indexOf('@media (forced-colors: active)');
  assert.ok(start > 0, 'forced-colors media block exists');
  const fc = html.slice(start, html.indexOf('</style>', start));
  assert.match(fc, /:focus-visible \{ outline: 2px solid Highlight; outline-offset: 2px; \}/, 'focus outline uses Highlight');
  assert.match(fc, /border: 1px solid CanvasText;/, 'borders use CanvasText');
  assert.match(fc, /\[aria-selected="true"\][^}]*background: Highlight; color: HighlightText;/, 'selected tabs/options use Highlight/HighlightText');
  assert.match(fc, /\[aria-pressed="true"\]/, 'pressed buttons are covered');
  assert.match(fc, /\.switch\[aria-checked="true"\] \{ background: Highlight;/, 'checked switch uses Highlight');
  assert.match(fc, /\.switch\[aria-checked="true"\]::after \{ background: HighlightText; \}/, 'checked switch knob uses HighlightText');
  assert.match(fc, /\.badge, \.dot \{ forced-color-adjust: none; border: 1px solid CanvasText; \}/, 'badges/dots keep colour meaning via forced-color-adjust:none + border');
  assert.match(fc, /\.badge\.running, \.dot\.running \{ background: Highlight; color: HighlightText; \}/);
  assert.match(fc, /\.badge\.backoff, \.dot\.backoff \{ background: Canvas; color: CanvasText; \}/);
  assert.match(fc, /#langSelect:focus-visible \{ outline: 2px solid Highlight;/, 'lang select focus survives forced colours (shadow alone would vanish)');
  assert.match(fc, /\.recorder:focus-visible \{ outline: 2px solid Highlight;/);
  assert.match(fc, /\.rel-node:focus-visible \.rel-box \{ stroke: Highlight;/);
  assert.match(fc, /Canvas/, 'the block names the Canvas system colour');
  assert.equal((html.match(/@media \(forced-colors: active\)/g) || []).length, 1, 'exactly one forced-colors block');
});

test('wave9: route.settings.unknownPane exists in all dashboard catalogues with placeholder parity', () => {
  const i18n9 = fs.readFileSync('app/src/main/assets/dashboard-i18n.js', 'utf8');
  const cat = slice => new Map([...slice.matchAll(/'([^']+)': '([^']*)'/g)].map(m => [m[1], m[2]]));
  const en = cat(i18n9.slice(i18n9.indexOf('en: {'), i18n9.indexOf('ar: {')));
  const ar = cat(i18n9.slice(i18n9.indexOf('ar: {'), i18n9.indexOf("'pt-BR': {")));
  const pt = cat(i18n9.slice(i18n9.indexOf("'pt-BR': {"), i18n9.indexOf('let currentLang')));
  const ph = v => [...String(v || '').matchAll(/\$\{([^}]+)\}/g)].map(m => m[1]).sort();
  for (const key of ['route.settings.unknownPane']) {
    assert.ok(en.get(key)?.trim() && ar.get(key)?.trim() && pt.get(key)?.trim(), `${key} must exist in en/ar/pt-BR`);
    assert.deepEqual(ph(ar.get(key)), ph(en.get(key)), `${key} ar placeholders differ`);
    assert.deepEqual(ph(pt.get(key)), ph(en.get(key)), `${key} pt-BR placeholders differ`);
    assert.deepEqual(ph(en.get(key)), ['name', 'pane']);
  }
});

test('wave10: notification-policies card sits in Settings Server pane and saves through the PUT contract', async () => {
  const svcAt = html.indexOf('id="svcProtectionCard"'), cardAt = html.indexOf('id="notifyPoliciesCard"'), connAt = html.indexOf('id="settingsConnections"');
  assert.ok(svcAt > 0 && cardAt > svcAt && connAt > cardAt, 'card follows Protected services and precedes Connections');
  for (const id of ['notifyPolicyList', 'saveNotifyPolicies', 'notifyPolicyStatus', 'notifyPolicyError'])
    assert.ok(html.includes(`id="${id}"`), `static id ${id}`);
  assert.match(html, /id="saveNotifyPolicies"[^>]*disabled/, 'save starts disabled until loaded');
  assert.match(html, /renderNotifyPolicies\(\);/, 'Settings render loads the policies');
  const i18n10 = fs.readFileSync('app/src/main/assets/dashboard-i18n.js', 'utf8');
  for (const key of ['notify.policy.title', 'notify.policy.hint', 'notify.policy.save', 'notify.policy.saved', 'notify.policy.none', 'notify.policy.all', 'notify.policy.errors', 'notify.policy.never', 'notify.policy.svc.updates', 'notify.policy.svc.backup', 'notify.policy.svc.cluster', 'notify.policy.svc.power', 'notify.policy.svc.battery', 'notify.policy.svc.camera', 'notify.policy.svc.service', 'notify.policy.svc.job', 'notify.policy.svc.test', 'mcp.audit.anchors.title', 'mcp.audit.anchors.hint', 'mcp.audit.anchors.export', 'mcp.audit.anchors.none', 'mcp.audit.anchors.entries', 'mcp.audit.anchors.root', 'mcp.audit.anchors.at', 'mcp.audit.anchors.source', 'mcp.audit.anchors.signed', 'mcp.audit.anchors.unsigned', 'mcp.audit.anchors.noVerdict', 'mcp.audit.anchors.exportedTo', 'mcp.audit.anchors.exportLocal', 'mcp.audit.anchors.peerErrors'])
    assert.ok(i18n10.split(`'${key}'`).length - 1 >= 3, `${key} translated in en/ar/pt-BR`);

  const allScript = html.split('<script>')[2].split('</script>')[0];
  const start = allScript.indexOf('function notifyPolicyText');
  const slice = allScript.slice(start, allScript.indexOf('\n/** Phone control', start));
  assert.ok(start > 0 && slice.length > 0, 'policy editor slice found');
  assert.match(slice, /api\('notify-policies'\)/);
  assert.match(slice, /method: 'PUT'/);

  const els = {}, el = sel => els[sel] ||= {innerHTML: '', textContent: '', value: '', disabled: false, className: '', onclick: null};
  let state = {updates: 'errors', jellyfin: 'never'}, failPut = false, selects = [];
  const calls = [];
  const ctx = vm.createContext({
    $: sel => el(sel), $$: () => selects,
    setHTML: (node, h) => { node.innerHTML = h; return true; },
    esc: s => String(s ?? '').replace(/[&<>"']/g, c => ({'&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;'}[c])),
    tx: (k, f) => f,
    api: async (path, opts) => {
      calls.push({path, opts});
      if (path === 'notify-policies' && opts?.method === 'PUT') {
        if (failPut) throw Object.assign(new Error('Policy for updates must be one of: all, errors, never'), {status: 400});
        state = {...opts.body.policies};
        for (const k of Object.keys(state)) if (state[k] === 'all') delete state[k];
        return {policies: state, services: [], valid: ['all', 'errors', 'never']};
      }
      if (path === 'notify-policies') return {policies: state, services: [{key: 'updates', label: 'updates'}, {key: 'jellyfin', label: 'Jellyfin'}, 'backup'], valid: ['all', 'errors', 'never']};
      throw new Error('unexpected ' + path);
    },
  });
  vm.runInContext(slice + '\nthis.renderNotifyPolicies = renderNotifyPolicies;', ctx);
  await ctx.renderNotifyPolicies();
  assert.match(el('#notifyPolicyList').innerHTML, /data-notify-policy="updates"/);
  assert.match(el('#notifyPolicyList').innerHTML, /value="errors" selected/, 'stored errors policy preselected');
  assert.match(el('#notifyPolicyList').innerHTML, /data-notify-policy="jellyfin"/);
  assert.match(el('#notifyPolicyList').innerHTML, /Jellyfin/, 'module service label shown');
  assert.match(el('#notifyPolicyList').innerHTML, /data-notify-policy="backup"/, 'string service entries accepted');
  assert.equal(typeof el('#saveNotifyPolicies').onclick, 'function');
  assert.equal(el('#saveNotifyPolicies').disabled, false, 'save enabled after load');

  selects = [{dataset: {notifyPolicy: 'updates'}, value: 'never'}, {dataset: {notifyPolicy: 'jellyfin'}, value: 'all'}];
  await el('#saveNotifyPolicies').onclick();
  const put = calls.find(c => c.path === 'notify-policies' && c.opts?.method === 'PUT');
  assert.ok(put, 'PUT sent');
  assert.deepEqual(JSON.parse(JSON.stringify(put.opts.body)), {policies: {updates: 'never', jellyfin: 'all'}});
  assert.match(el('#notifyPolicyStatus').textContent, /Notification policies saved/);
  assert.match(el('#notifyPolicyList').innerHTML, /data-notify-policy="updates"[^>]*aria-label="Updates"><option value="all">All<\/option><option value="errors">Errors only<\/option><option value="never" selected>/, 'list re-read with the saved choice selected');

  failPut = true;
  await el('#saveNotifyPolicies').onclick();
  assert.match(el('#notifyPolicyError').textContent, /must be one of: all, errors, never/, 'PUT failure shown inline');
  assert.match(el('#notifyPolicyError').className, /notice bad/);
});

test('wave10: audit anchors card renders canned anchors and the latest verdict, and export posts{}', async () => {
  const auditAt = html.indexOf('id="mcpAudit"'), anchorsAt = html.indexOf('id="mcpAnchors"'), desktopAt = html.indexOf('data-view="desktop"');
  assert.ok(auditAt > 0 && anchorsAt > auditAt && desktopAt > anchorsAt, 'anchors card sits in the audit pane after the log');
  for (const id of ['mcpAnchorList', 'mcpAnchorVerdict'])
    assert.ok(html.includes(`id="${id}"`), `static id ${id}`);
  assert.match(html, /data-act="mcpAnchorExport"/);

  const allScript = html.split('<script>')[2].split('</script>')[0];
  const start = allScript.indexOf('function drawMcpAnchors()');
  const slice = allScript.slice(start, allScript.indexOf('\n// The agent', start));
  assert.ok(start > 0 && slice.length > 0, 'anchors slice found');
  assert.match(slice, /mcp\/audit\/checkpoint\/anchors/);
  const actAt = allScript.indexOf('async mcpAnchorExport(b)');
  const actSlice = allScript.slice(actAt, allScript.indexOf('\n  notifyHistory:', actAt));
  assert.match(actSlice, /mcp\/audit\/checkpoint\/export', \{method: 'POST', body: \{\}\}/);
  assert.match(actSlice, /exportedTo/);
  assert.match(actSlice, /peerErrors/);

  const canned = [
    {entries: 3, root: 'abc12345' + '0'.repeat(56), head: '1'.repeat(64), at: 1700000000000, signed: true, signing: 'hmac-sha256', source: 'local'},
    {entries: 5, root: 'def67890' + '0'.repeat(56), head: '2'.repeat(64), at: 0, signed: false, signing: 'none', source: 'kitchen'},
  ];
  const longReason = 'OK_EXTENSION anchor entries=5 ' + 'x'.repeat(200) + 'TAILMARKER';
  const els = {}, el = sel => els[sel] ||= {innerHTML: '', textContent: '', className: ''};
  const calls = [];
  const ctx = vm.createContext({
    mcpx: {},
    $: sel => el(sel),
    setHTML: (node, h) => { node.innerHTML = h; return true; },
    esc: s => String(s ?? '').replace(/[&<>"']/g, c => ({'&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;'}[c])),
    notifyPolicyText: (k, f) => f,
    dateFmt: {format: v => 'T' + v},
    clip: (s, n) => String(s).slice(0, n),
    api: async path => { calls.push(path); return {anchors: canned, latest: canned.at(-1), latestVerdict: {code: 'OK_EXTENSION', ok: true, reason: longReason}, retained: canned.length}; },
  });
  vm.runInContext(slice + '\nthis.load = loadMcpAnchors; this.draw = drawMcpAnchors;', ctx);
  await ctx.load();
  assert.deepEqual(calls, ['mcp/audit/checkpoint/anchors']);
  const list = el('#mcpAnchorList').innerHTML;
  assert.match(list, /<td class="oc-num">3<\/td>/, 'entry count shown');
  assert.match(list, /title="abc12345/, 'full root in the title');
  assert.match(list, />abc12345</, 'root prefix shown');
  assert.match(list, /T1700000000000/, 'anchor time formatted');
  assert.match(list, /kitchen/, 'source shown');
  assert.match(list, /badge running">signed/, 'signed badge');
  assert.match(list, /badge plain">unsigned/, 'unsigned badge');
  const verdict = el('#mcpAnchorVerdict').innerHTML;
  assert.match(verdict, /badge running" title="/);
  assert.match(verdict, /OK_EXTENSION/);
  assert.match(verdict, new RegExp(`title="${longReason}"`), 'full reason kept in the badge title');
  assert.doesNotMatch(verdict.split('</span>').slice(1).join(''), /TAILMARKER/, 'reason truncated in the visible text');
});

test('wave11: MCP accounts card sits in Clients & tokens after Tokens and creates/lists/disables through the accounts contract', async () => {
  const tokensAt = html.indexOf('id="mcpProjectTokens"'), cardAt = html.indexOf('id="mcpAccountsCard"'), toolsAt = html.indexOf('data-mcp-pane="tools"');
  assert.ok(tokensAt > 0 && cardAt > tokensAt && toolsAt > cardAt, 'accounts card follows Tokens in the clients pane and precedes the tools pane');
  for (const id of ['mcpAccountsList', 'mcpAccountName', 'mcpAccountRole', 'mcpAccountPassword', 'mcpAccountPasswordConfirm', 'createMcpAccount', 'mcpAccountStatus', 'mcpAccountError'])
    assert.ok(html.includes(`id="${id}"`), `static id ${id}`);
  assert.match(html, /id="createMcpAccount"[^>]*\bdisabled\b/, 'create starts disabled until loaded');
  assert.match(html, /<option value="admin">Admin<\/option><option value="operator">Operator<\/option><option value="viewer" selected>Viewer<\/option>/, 'static role select offers admin/operator/viewer, viewer preselected');
  assert.match(html, /renderMcpAccounts\(\)/, 'MCP render and the clients sub-tab load the accounts');

  const i18n11 = fs.readFileSync('app/src/main/assets/dashboard-i18n.js', 'utf8');
  for (const key of ['mcp.accounts.title', 'mcp.accounts.hint', 'mcp.accounts.name', 'mcp.accounts.role', 'mcp.accounts.role.admin', 'mcp.accounts.role.operator', 'mcp.accounts.role.viewer', 'mcp.accounts.password', 'mcp.accounts.passwordConfirm', 'mcp.accounts.passwordHint', 'mcp.accounts.create', 'mcp.accounts.created', 'mcp.accounts.none', 'mcp.accounts.createdAt', 'mcp.accounts.disabled', 'mcp.accounts.disable', 'mcp.accounts.disableTitle', 'mcp.accounts.disableText', 'mcp.accounts.disabledDone', 'mcp.accounts.errName', 'mcp.accounts.errRole', 'mcp.accounts.errPassword', 'mcp.accounts.errTooLong', 'mcp.accounts.errConfirm'])
    assert.ok(i18n11.split(`'${key}'`).length - 1 >= 3, `${key} translated in en/ar/pt-BR`);
  const cat11 = slice => new Map([...slice.matchAll(/'([^']+)': '([^']*)'/g)].map(m => [m[1], m[2]]));
  const en11 = cat11(i18n11.slice(i18n11.indexOf('en: {'), i18n11.indexOf('ar: {')));
  const ar11 = cat11(i18n11.slice(i18n11.indexOf('ar: {'), i18n11.indexOf("'pt-BR': {")));
  const pt11 = cat11(i18n11.slice(i18n11.indexOf("'pt-BR': {"), i18n11.indexOf('let currentLang')));
  const ph11 = v => [...String(v || '').matchAll(/\$\{([^}]+)\}/g)].map(m => m[1]).sort();
  for (const key of ['mcp.accounts.created', 'mcp.accounts.disableTitle', 'mcp.accounts.disabledDone']) {
    assert.deepEqual(ph11(ar11.get(key)), ph11(en11.get(key)), `${key} ar placeholders differ`);
    assert.deepEqual(ph11(pt11.get(key)), ph11(en11.get(key)), `${key} pt-BR placeholders differ`);
  }

  const allScript11 = html.split('<script>')[2].split('</script>')[0];
  const start11 = allScript11.indexOf('function mcpAccountText');
  const slice11 = allScript11.slice(start11, allScript11.indexOf('\nfunction drawMcpTools', start11));
  assert.ok(start11 > 0 && slice11.length > 0, 'accounts slice found before drawMcpTools');
  assert.match(slice11, /api\('mcp\/accounts'\)/, 'GET shape read');
  assert.match(slice11, /api\('mcp\/accounts', \{method: 'POST', body: \{name, role, password\}\}\)/, 'create posts name/role/password only');
  assert.match(slice11, /api\('mcp\/accounts\/disable', \{method: 'POST', body: \{name\}\}\)/, 'disable posts the name only');
  const actAt11 = allScript11.indexOf('async mcpDisableAccount(b)');
  const actSlice11 = allScript11.slice(actAt11, allScript11.indexOf('\n  mcpClient(b)', actAt11));
  assert.ok(actAt11 > 0, 'mcpDisableAccount ACT handler found');
  assert.match(actSlice11, /await ask\(\{title:.*danger: true\}\)/, 'disable confirms via ask()');
  assert.match(actSlice11, /disableMcpAccount\(name\)/);
  assert.doesNotMatch(slice11 + actSlice11, /location\.hash\s*=/, 'accounts code adds no location.hash assignment');
  const updateAt11 = allScript11.indexOf('  async updateMod(b)');
  assert.ok(actAt11 < updateAt11 || actAt11 > allScript11.indexOf('\n  retry:', updateAt11), 'disable handler stays out of the updateMod slice');
  assert.doesNotMatch(allScript11.slice(updateAt11, allScript11.indexOf('\n  retry:', updateAt11)), /mcpDisableAccount/);
  const chkAt11 = allScript11.indexOf('  async checkModUpdates(b)');
  assert.doesNotMatch(allScript11.slice(chkAt11, allScript11.indexOf('\n  toggleMod,', chkAt11)), /mcpDisableAccount/);

  const els = {}, el = sel => els[sel] ||= {innerHTML: '', textContent: '', value: '', disabled: false, className: '', onclick: null};
  let accounts = [
    {id: 'acct-1', name: 'alice', role: 'viewer', disabled: false, created: 1700000000000, version: 1},
    {id: 'acct-2', name: 'bob', role: 'admin', disabled: true, created: 1700000001000, version: 2},
  ];
  let failCreate = false;
  const calls = [];
  const postCount = () => calls.filter(c => c.opts?.method === 'POST').length;
  const ctx = vm.createContext({
    $: sel => el(sel),
    setHTML: (node, h) => { node.innerHTML = h; return true; },
    esc: s => String(s ?? '').replace(/[&<>"']/g, c => ({'&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;'}[c])),
    tx: (k, f) => f,
    dateFmt: {format: v => 'T' + v},
    api: async (path, opts) => {
      calls.push({path, opts});
      if (path === 'mcp/accounts' && opts?.method === 'POST') {
        if (failCreate) throw Object.assign(new Error('An account with that name already exists'), {status: 400});
        const acct = {id: 'acct-new', name: opts.body.name, role: opts.body.role, disabled: false, created: 1700000002000, version: 1};
        accounts = [...accounts, acct];
        return {...acct};
      }
      if (path === 'mcp/accounts/disable' && opts?.method === 'POST') {
        const acct = accounts.find(a => a.name === opts.body.name);
        if (!acct) throw Object.assign(new Error('No such account'), {status: 404});
        acct.disabled = true; acct.version += 1;
        return {...acct};
      }
      if (path === 'mcp/accounts') return {accounts: accounts.map(a => ({...a})), roles: ['admin', 'operator', 'viewer']};
      throw new Error('unexpected ' + path);
    },
  });
  vm.runInContext(slice11 + '\nthis.renderMcpAccounts = renderMcpAccounts; this.disableMcpAccount = disableMcpAccount;', ctx);
  await ctx.renderMcpAccounts();
  const list = () => el('#mcpAccountsList').innerHTML;
  assert.deepEqual(calls.map(c => c.path), ['mcp/accounts']);
  assert.match(list(), /<b>alice<\/b>/, 'enabled account name listed');
  assert.match(list(), /badge plain">viewer/, 'role badge shown for alice');
  assert.match(list(), /T1700000000000/, 'created date formatted for alice');
  assert.match(list(), /data-act="mcpDisableAccount" data-name="alice"/, 'enabled account offers Disable');
  assert.equal((list().match(/mcpDisableAccount/g) || []).length, 1, 'disabled account offers no Disable button');
  assert.match(list(), /<b>bob<\/b> <span class="badge plain">Disabled<\/span>/, 'disabled badge shown for bob');
  assert.match(list(), /badge plain">admin/, 'role badge shown for bob');
  assert.equal(typeof el('#createMcpAccount').onclick, 'function', 'create wired like svcProt save');
  assert.equal(el('#createMcpAccount').disabled, false, 'create enabled after load');

  const posts0 = postCount();
  el('#mcpAccountName').value = 'carol'; el('#mcpAccountRole').value = 'operator';
  el('#mcpAccountPassword').value = 'carol-password-12'; el('#mcpAccountPasswordConfirm').value = 'carol-password-99';
  await el('#createMcpAccount').onclick();
  assert.equal(postCount(), posts0, 'confirm mismatch posts nothing');
  assert.match(el('#mcpAccountError').textContent, /Passwords do not match/);
  assert.equal(el('#mcpAccountPassword').value, '', 'password cleared after a rejected submit');
  assert.equal(el('#mcpAccountPasswordConfirm').value, '', 'confirm cleared after a rejected submit');

  el('#mcpAccountPassword').value = 'short12'; el('#mcpAccountPasswordConfirm').value = 'short12';
  await el('#createMcpAccount').onclick();
  assert.equal(postCount(), posts0, 'weak password posts nothing (server rule mirrored)');
  assert.match(el('#mcpAccountError').textContent, /Use 12–128 characters without control characters/);

  el('#mcpAccountPassword').value = 'carol-password-12'; el('#mcpAccountPasswordConfirm').value = 'carol-password-12';
  await el('#createMcpAccount').onclick();
  const createPost = calls.find(c => c.path === 'mcp/accounts' && c.opts?.method === 'POST');
  assert.ok(createPost, 'create POST sent');
  assert.deepEqual(JSON.parse(JSON.stringify(createPost.opts.body)), {name: 'carol', role: 'operator', password: 'carol-password-12'});
  assert.equal(el('#mcpAccountPassword').value, '', 'password cleared after create');
  assert.equal(el('#mcpAccountPasswordConfirm').value, '', 'confirm cleared after create');
  assert.equal(el('#mcpAccountName').value, '', 'name cleared after create');
  assert.match(el('#mcpAccountStatus').textContent, /Account carol created/, 'status line reports the create');
  assert.match(list(), /<b>carol<\/b>/, 'list re-read after create');
  assert.doesNotMatch(list(), /carol-password-12/, 'the password is never rendered back');

  failCreate = true;
  el('#mcpAccountName').value = 'carol'; el('#mcpAccountRole').value = 'viewer';
  el('#mcpAccountPassword').value = 'carol-password-12'; el('#mcpAccountPasswordConfirm').value = 'carol-password-12';
  await el('#createMcpAccount').onclick();
  assert.match(el('#mcpAccountError').textContent, /An account with that name already exists/, 'server 400 shown inline verbatim');
  assert.match(el('#mcpAccountError').className, /notice bad/);
  assert.equal(el('#mcpAccountPassword').value, '', 'password cleared after a server rejection too');

  const disabledAlice = await ctx.disableMcpAccount('alice');
  assert.equal(disabledAlice.disabled, true);
  const disablePost = calls.find(c => c.path === 'mcp/accounts/disable');
  assert.deepEqual(JSON.parse(JSON.stringify(disablePost.opts.body)), {name: 'alice'});
  assert.match(list(), /<b>alice<\/b> <span class="badge plain">Disabled<\/span>/, 'list re-read with alice disabled');
  assert.match(el('#mcpAccountStatus').textContent, /Account alice disabled/);

  assert.equal(await ctx.disableMcpAccount('nobody'), null, 'failed disable returns null');
  assert.match(el('#mcpAccountError').textContent, /No such account/, 'disable failure shown inline');
  assert.match(el('#mcpAccountError').className, /notice bad/);
});

test('wave12: Polls coordinator skips hidden/editing, exempts fast paths, dedupes GETs and gates clocks', async () => {
  const pollsAt = full.indexOf('const Polls =');
  const pollsSlice = full.slice(pollsAt, full.indexOf('\nfunction toast', pollsAt));
  assert.ok(pollsAt > 0 && pollsSlice.includes('async function api'), 'Polls + api slice found');
  const flush12 = async () => { for (let i = 0; i < 5; i++) await Promise.resolve(); };
  const doc12 = {hidden: false, activeElement: null, addEventListener() {}};
  const seen12 = [];
  const ctx12 = vm.createContext({
    document: doc12,
    setTimeout: () => 1, clearTimeout() {},
    apiBase: () => '/api/',
    showLogin() { throw new Error('must not log out'); },
    fetch: async path => { seen12.push(path); return {status: 200, ok: true, json: async () => ({path})}; },
  });
  vm.runInContext(pollsSlice + '\nthis.Polls = Polls; this.api = api;', ctx12);
  const Polls12 = ctx12.Polls;
  assert.deepEqual([...Polls12.EXEMPT], ['job-fast', 'camera-live', 'audit-live', 'terminal', 'update-install', 'listen-audio'],
    'exemptions are a named list in code');

  let probe12 = 0;
  Polls12.register('probe', 1000, () => { probe12++; });
  const t0 = Date.now();
  Polls12.tick(t0 + 500); await flush12();
  assert.equal(probe12, 0, 'not due before its interval');
  Polls12.tick(t0 + 1500); await flush12();
  assert.equal(probe12, 1, 'due poll fires while visible');
  Polls12.tick(t0 + 2000); await flush12();
  assert.equal(probe12, 1, 'interval runs from the last firing, not from registration');
  doc12.hidden = true;
  Polls12.tick(t0 + 60000); await flush12();
  assert.equal(probe12, 1, 'non-exempt polls make no requests while hidden');
  doc12.hidden = false;
  Polls12.tick(t0 + 61000); await flush12();
  assert.equal(probe12, 2, 'overdue poll fires on return');

  const inView = {tagName: 'INPUT', closest: () => ({})};
  doc12.activeElement = inView;
  Polls12.tick(t0 + 90000); await flush12();
  assert.equal(probe12, 2, 'polls pause while the user edits a field in the section');
  doc12.activeElement = {tagName: 'INPUT', closest: () => null};
  Polls12.tick(t0 + 91000); await flush12();
  assert.equal(probe12, 3, 'a field outside any section does not block polls');
  doc12.activeElement = null;

  let fast12 = 0;
  Polls12.register('job-fast-probe', 1500, () => { fast12++; }, {exempt: true});
  doc12.hidden = true;
  Polls12.tick(t0 + 120000); await flush12();
  assert.equal(fast12, 1, 'exempt active-job fast path runs while hidden');
  doc12.activeElement = inView;
  Polls12.tick(t0 + 122000); await flush12();
  assert.equal(fast12, 2, 'exempt fast path also runs while editing');
  doc12.hidden = false; doc12.activeElement = null;

  let gated12 = 0;
  Polls12.register('surface-probe', 1000, () => { gated12++; }, {when: () => false});
  Polls12.tick(t0 + 200000); await flush12();
  assert.equal(gated12, 0, 'the when gate keeps a poll off its hidden surface');

  // In-flight GET dedupe: two surfaces asking for `overview` at once share one fetch.
  seen12.length = 0;
  let release12;
  ctx12.fetch = () => { seen12.push('/api/overview'); return new Promise(r => { release12 = r; }); };
  const a12 = ctx12.api('overview'), b12 = ctx12.api('overview');
  assert.equal(seen12.length, 1, 'concurrent identical GETs share one request');
  release12({status: 200, ok: true, json: async () => ({ok: 1})});
  assert.deepEqual(await a12, {ok: 1});
  assert.deepEqual(await b12, {ok: 1});
  const c12 = ctx12.api('overview');
  assert.equal(seen12.length, 2, 'dedupe is in-flight only: a later GET fetches again');
  release12({status: 200, ok: true, json: async () => ({ok: 2})});
  assert.deepEqual(await c12, {ok: 2});
  ctx12.fetch = async path => { seen12.push(path); return {status: 200, ok: true, json: async () => ({})}; };
  await Promise.all([ctx12.api('x', {method: 'POST', body: {}}), ctx12.api('x', {method: 'POST', body: {}})]);
  assert.equal(seen12.filter(p => p.endsWith('/x')).length, 2, 'POSTs are never deduped');

  // Clock gating: the 1s tick runs only while a clock is visible.
  const clockAt = full.indexOf('function clockVisible()');
  const clockFn = full.slice(clockAt, full.indexOf('\nPolls.register(\'clocks\'', clockAt));
  const clockCtx = vm.createContext({stage: 'active', prefs: {layout: {shell: 'rail'}}, tab: 'modules', $$: () => []});
  vm.runInContext(clockFn + '\nthis.clockVisible = clockVisible;', clockCtx);
  assert.equal(clockCtx.clockVisible(), false, 'no clock on the Modules tab');
  clockCtx.tab = 'overview';
  assert.equal(clockCtx.clockVisible(), false, 'Overview without a clock widget does not tick');
  clockCtx.$$ = () => [{}];
  assert.equal(clockCtx.clockVisible(), true, 'Overview with a clock widget ticks');
  clockCtx.tab = 'modules'; clockCtx.$$ = () => [];
  clockCtx.prefs.layout.shell = 'kiosk';
  assert.equal(clockCtx.clockVisible(), true, 'kiosk header clock ticks');
  clockCtx.prefs.layout.shell = 'rail'; clockCtx.stage = 'saver';
  assert.equal(clockCtx.clockVisible(), true, 'screensaver clock ticks');
  assert.match(full, /Polls\.register\('clocks', 1000, tickClocks, \{editAware: false, when: clockVisible\}\)/);

  // One-coordinator inventory: every former surface timer is registered, none keeps its own interval.
  for (const name of ['page', 'cluster-list', 'dock', 'inspector', 'clocks', 'logs', 'pair-discover', 'transfers', 'update-busy', 'oled-shift', 'oled-idle', 'oled-swap', 'pair-count'])
    assert.ok(full.includes(`Polls.register('${name}'`), `${name} poll is coordinator-registered`);
  assert.doesNotMatch(full, /setInterval\(/, 'no standalone setInterval pollers remain');
  assert.doesNotMatch(full, /pollTimer/, 'the old page-poll timeout chain is gone');
  assert.match(full, /Polls\.mark\('page'\)/, 'manual refreshes reset the coordinator clock');
  assert.match(full, /exempt: jobFast/, 'the busy-job fast path is explicitly exempt');
  const updAt = full.indexOf('  async updateMod(b)');
  assert.doesNotMatch(full.slice(updAt, full.indexOf('\n  retry:', updAt)), /Polls/, 'updateMod slice untouched by the coordinator');
  const chkAt = full.indexOf('  async checkModUpdates(b)');
  assert.doesNotMatch(full.slice(chkAt, full.indexOf('\n  toggleMod,', chkAt)), /Polls/, 'checkModUpdates slice untouched by the coordinator');
});

test('wave13: conditional GETs send If-None-Match after an ETag 200 and replay the cache on 304', async () => {
  const pollsAt = full.indexOf('const Polls =');
  const slice = full.slice(pollsAt, full.indexOf('\nfunction toast', pollsAt));
  assert.ok(slice.includes('apiEtagCache') && slice.includes('If-None-Match'), 'Polls + api slice carries the ETag cache');
  const plain13 = v => JSON.parse(JSON.stringify(v));
  const calls13 = [];
  let settingsBody = {sshPort: 8022, nested: {on: true}};
  let settingsEtag = '"v1"';
  let plainSeq = 0;
  let hold13 = false, release13 = null;
  const headers13 = etag => ({get: name => String(name).toLowerCase() === 'etag' ? etag : null});
  const ctx13 = vm.createContext({
    document: {hidden: false, activeElement: null, addEventListener() {}},
    setTimeout: () => 1, clearTimeout() {},
    apiBase: () => '/api/',
    showLogin() { throw new Error('must not log out'); },
    fetch: async (path, opts = {}) => {
      calls13.push({path, opts});
      if (hold13) await new Promise(r => { release13 = r; });
      if (opts.method === 'POST') return {status: 200, ok: true, headers: headers13('"post-etag"'),
        text: async () => JSON.stringify({saved: true}), json: async () => ({saved: true})};
      if (path.endsWith('/settings')) {
        if (opts.headers?.['If-None-Match'] === settingsEtag) return {status: 304, ok: false, statusText: 'Not Modified',
          headers: headers13(settingsEtag), text: async () => '', json: async () => ({})};
        return {status: 200, ok: true, headers: headers13(settingsEtag),
          text: async () => JSON.stringify(settingsBody), json: async () => settingsBody};
      }
      if (path.endsWith('/plain')) return {status: 200, ok: true, headers: headers13(null),
        text: async () => JSON.stringify({seq: ++plainSeq}), json: async () => ({seq: plainSeq})};
      throw new Error('unexpected path ' + path);
    },
  });
  vm.runInContext(slice + '\nthis.api = api;', ctx13);
  const last13 = () => calls13[calls13.length - 1];

  const first13 = await ctx13.api('settings');
  assert.deepEqual(plain13(first13), {sshPort: 8022, nested: {on: true}});
  assert.equal(last13().opts.headers['If-None-Match'], undefined, 'first GET is unconditional');
  first13.sshPort = 1; first13.nested.on = false;

  const second13 = await ctx13.api('settings');
  assert.equal(last13().opts.headers['If-None-Match'], '"v1"', 'repeat GET sends the cached ETag');
  assert.deepEqual(plain13(second13), {sshPort: 8022, nested: {on: true}}, '304 replays the cached body, immune to caller mutation');
  assert.notEqual(second13, first13, '304 body is a fresh parse, not the mutated first object');

  // 304 under dedupe: two concurrent waiters share one conditional fetch.
  hold13 = true;
  const before13 = calls13.length;
  const a13 = ctx13.api('settings'), b13 = ctx13.api('settings');
  assert.equal(calls13.length, before13 + 1, 'concurrent conditional GETs are deduped');
  assert.equal(last13().opts.headers['If-None-Match'], '"v1"');
  hold13 = false; release13();
  assert.deepEqual(plain13(await a13), {sshPort: 8022, nested: {on: true}});
  assert.deepEqual(plain13(await b13), {sshPort: 8022, nested: {on: true}});

  // A different base (another node) must not reuse this phone's validator.
  await ctx13.api('settings', {at: 'n1'});
  assert.equal(last13().path, '/api/nodes/n1/settings');
  assert.equal(last13().opts.headers['If-None-Match'], undefined, 'node-scoped key: no cross-node ETag reuse');
  await ctx13.api('settings', {at: 'n1'});
  assert.equal(last13().opts.headers['If-None-Match'], '"v1"', 'the node has its own cache entry after its first 200');

  // POSTs are never conditional and never populate the GET cache.
  await ctx13.api('settings', {method: 'POST', body: {sshPort: 9999}});
  assert.equal(last13().opts.method, 'POST');
  assert.equal(last13().opts.headers['If-None-Match'], undefined, 'POST sends no If-None-Match');
  await ctx13.api('settings');
  assert.equal(last13().opts.headers['If-None-Match'], '"v1"', 'POST ETag was not cached over the GET entry');

  // A 200 carrying a new ETag replaces the cache entry.
  settingsEtag = '"v2"'; settingsBody = {sshPort: 2222, nested: {on: false}};
  assert.deepEqual(plain13(await ctx13.api('settings')), settingsBody);
  assert.equal(last13().opts.headers['If-None-Match'], '"v1"', 'changed settings are revalidated with the old ETag first');
  assert.deepEqual(plain13(await ctx13.api('settings')), settingsBody);
  assert.equal(last13().opts.headers['If-None-Match'], '"v2"', 'next GET sends the replacement ETag and gets the 304 replay');

  // Endpoints without an ETag are unchanged: every GET fetches, never conditional.
  assert.deepEqual(plain13(await ctx13.api('plain')), {seq: 1});
  assert.equal(last13().opts.headers['If-None-Match'], undefined);
  assert.deepEqual(plain13(await ctx13.api('plain')), {seq: 2}, 'no-ETag endpoint is never replayed from cache');
  assert.equal(last13().opts.headers['If-None-Match'], undefined);

  // Legacy mocks without text()/headers (the wave-12/vm pattern) still work via json().
  ctx13.fetch = async (path, opts = {}) => { calls13.push({path, opts}); return {status: 200, ok: true, json: async () => ({legacy: 1})}; };
  assert.deepEqual(plain13(await ctx13.api('legacy')), {legacy: 1});
  assert.deepEqual(plain13(await ctx13.api('legacy')), {legacy: 1});
  assert.equal(calls13.filter(c => c.path.endsWith('/legacy')).length, 2, 'json-only responses are fetched every time');
  assert.equal(last13().opts.headers['If-None-Match'], undefined, 'json-only responses stay unconditional');
});

// ---- Wave 14: boot snapshot stale-while-revalidate first paint (append-only) ----
const w14SnapAt = full.indexOf('// ---- Boot snapshot');
const w14Snap = full.slice(w14SnapAt, full.indexOf('const Polls =', w14SnapAt));
const w14PaintAt = full.indexOf('function paintOverview(d)');
const w14Paint = full.slice(w14PaintAt, full.indexOf('\n// ---- Edit mode', w14PaintAt));
function wave14Overview(model, extra = {}) {
  return {
    status: {model, android: '15', battery: 88, batteryTemp: 31, charging: true, hot: false, ramFreeMb: 4000, ramTotalMb: 8000,
      storageFreeMb: 60000, storageTotalMb: 128000, ips: ['192.168.1.50'], uptime: 3600, running: true, version: '1.0.49',
      rootSu: '/su/bin', node: {id: 'phone-1', name: 'Kitchen'},
      metrics: {cpu: 12, rxBps: 100, txBps: 50, cpuTemp: 34, cores: 8, thermal: 'normal', secretMetric: 'drop-me-marker'}},
    modules: {core: [{id: 'web', name: 'Web', description: 'heavy-desc-marker', port: 8800, kind: 'core', installed: true, enabled: true,
        state: 'running', restarts: 0, open: {scheme: 'https', port: 8800}, hasConnection: false},
      {id: 'tailscale', name: 'Tailscale', description: 'heavy-ts-desc', port: 0, kind: 'core', installed: true, enabled: true,
        state: 'running', restarts: 1, tailscale: {status: {state: 'Running', dnsName: 'kitchen.tail.ts.net', ips: ['100.64.1.2'], authKey: 'drop-me-ts'}} }],
      apps: [{id: 'jellyfin', name: 'Jellyfin', description: 'heavy-app-desc', port: 8096, kind: 'app', installed: true, enabled: true,
        state: 'running', restarts: 0, open: null, openable: true, hasConnection: false, services: ['jellyfin'],
        update: {status: 'outdated'}, notice: 'notice-marker'}],
      job: {title: 'Installing', running: false, error: null, log: ['log-line-marker-1', 'log-line-marker-2']},
      updateChecking: true},
    deploys: [{id: 'd1', name: 'Site', port: 9000, open: null, state: 'running', domain: 'drop-me-domain', path: '/drop/me'}],
    services: [{name: 'caddy', state: 'running', restarts: 2, pid: 4242}],
    ...extra,
  };
}
function wave14Ctx(storeMap, {throwStore = false} = {}) {
  assert.ok(w14Snap.includes('BOOT_SNAP_KEY') && w14Paint.includes('paintBootSnapshot(settingsP)'), 'wave14 slices must be found');
  const store = throwStore
    ? () => { throw new Error('QuotaExceeded'); }
    : (k, v) => { v == null ? storeMap.delete(k) : storeMap.set(k, v); };
  const stored = throwStore ? () => { throw new Error('denied'); } : k => storeMap.get(k) ?? null;
  const els = {};
  const paints = [];
  let ovPromise = null, ovResolve = null;
  const sandbox = {
    store, stored, node: null, connectionSettings: {}, console,
    $: sel => els[sel] ||= {textContent: ''},
    setHTML: () => {}, esc: s => String(s ?? ''), ago: () => '1 h', push: () => {}, noteJob: () => {},
    paintInspector: d => paints.push(`${d.status.model}`), renderDash: () => {}, paintWidgets: () => {},
    api: path => { assert.equal(path, 'overview'); return ovPromise; },
  };
  const ctx = vm.createContext(sandbox);
  vm.runInContext(w14Snap + '\n' + w14Paint + '\nthis.__snap = {BOOT_SNAP_TTL, BOOT_SNAP_MAX, bootSettingsSubset, bootOverviewSubset, '
    + 'bootSnapshotOverview, readBootSnapshot, saveBootOverview, noteBootSettings, paintBootSnapshot, renderOverview, '
    + 'bootNodeKey: () => bootNodeKey(null), setBoot: v => { bootStatusData = v; }, setNodeKey: v => { node = v; }, '
    + 'setEdition: v => { bootEdition = v; }, snapOverview: () => bootSnapOverview };', ctx);
  return {snap: ctx.__snap, sandbox, paints, els, storeMap,
    deferOverview: () => { ovPromise = new Promise(r => { ovResolve = r; }); return v => ovResolve(v); },
    flush: async () => { for (let i = 0; i < 6; i++) await Promise.resolve(); await new Promise(r => setImmediate(r)); }};
}
const w14Settings = {autostart: true, sessionTimeoutHours: 24, cameraEnabled: true, wolEnabled: false, dashboardPort: 8800,
  sshPort: 2222, webPort: 8080, appsDns: '', sshEnabled: true, webEnabled: true, tunnelEnabled: true, tailscaleEnabled: true,
  mcpEnabled: false, mcpAllowWrite: false, clusterName: 'Kitchen', nodeName: 'Kitchen', edition: 'full',
  tunnelToken: 'SECRET-TOKEN-MARKER', apiKey: 'SECRET-KEY-MARKER', tailscaleAuthKey: 'SECRET-TS-MARKER', password: 'SECRET-PW-MARKER'};

test('wave14: snapshot round-trips a reduced overview + whitelisted settings, secrets and heavy fields dropped', () => {
  const map = new Map();
  const t = wave14Ctx(map);
  const sub = t.snap.bootSettingsSubset(w14Settings);
  assert.deepEqual(Object.keys(sub).sort(), ['appsDns', 'autostart', 'cameraEnabled', 'clusterName', 'dashboardPort', 'edition',
    'mcpAllowWrite', 'mcpEnabled', 'nodeName', 'sessionTimeoutHours', 'sshEnabled', 'sshPort', 'tailscaleEnabled',
    'tunnelEnabled', 'webEnabled', 'webPort', 'wolEnabled'], 'settings subset is the explicit secret-free whitelist');
  assert.equal(sub.tunnelEnabled, true, 'tunnelEnabled stays the boolean the server sends, not the token');
  t.snap.setBoot({node: {id: 'phone-1'}});
  t.snap.noteBootSettings(w14Settings);
  t.snap.saveBootOverview(wave14Overview('Pixel 9'));
  const text = map.get('ps.bootSnap.v1');
  assert.ok(text, 'snapshot persisted under ps.bootSnap.v1');
  for (const marker of ['SECRET-TOKEN-MARKER', 'SECRET-KEY-MARKER', 'SECRET-TS-MARKER', 'SECRET-PW-MARKER',
    'log-line-marker', 'heavy-desc-marker', 'heavy-app-desc', 'heavy-ts-desc', 'drop-me-marker', 'drop-me-domain',
    'drop-me-ts', 'notice-marker', '/su/bin', '4242'])
    assert.ok(!text.includes(marker), `snapshot must not contain ${marker}`);
  const rec = JSON.parse(text);
  assert.equal(rec.v, 1);
  assert.equal(rec.nodeKey, 'self:phone-1', 'keyed by the local phone id from status.node');
  assert.equal(rec.edition, 'full');
  assert.ok(Math.abs(Date.now() - rec.at) < 5000, 'snapshot stamped at save time');
  assert.deepEqual(rec.settings, JSON.parse(JSON.stringify(sub)), 'stored settings are exactly the whitelist subset');
  assert.deepEqual(rec.overview.modules.job, {title: 'Installing', running: false, error: null}, 'job log lines dropped, job flags kept');
  assert.deepEqual(Object.keys(rec.overview.modules.apps[0]).sort(),
    ['enabled', 'hasConnection', 'id', 'installed', 'kind', 'name', 'open', 'openable', 'port', 'restarts', 'services', 'state'],
    'module rows keep only first-paint fields (no description/update/notice)');
  assert.deepEqual(rec.overview.modules.core[1].tailscale, {status: {state: 'Running', dnsName: 'kitchen.tail.ts.net', ips: ['100.64.1.2']}},
    'tailscale status reduced to what Reach renders');
  assert.deepEqual(rec.overview.deploys[0], {id: 'd1', name: 'Site', port: 9000, open: null, state: 'running'});
  assert.equal(map.get('ps.bootEdition'), 'full', 'last-known edition hint stored beside the snapshot');
  assert.equal(t.snap.BOOT_SNAP_TTL, 600000, '10-minute TTL');

  const read = t.snap.readBootSnapshot('full');
  assert.ok(read, 'same node + edition reads back');
  const rebuilt = t.snap.bootSnapshotOverview(read);
  assert.equal(rebuilt.status.model, 'Pixel 9');
  assert.deepEqual(JSON.parse(JSON.stringify(rebuilt.modules.job.log)), [], 'rebuilt job carries an empty log for renderJob-shaped consumers');
  assert.deepEqual(JSON.parse(JSON.stringify(rebuilt.status.metrics)), {cpu: 12, rxBps: 100, txBps: 50, cpuTemp: 34, cores: 8, thermal: 'normal'});
});

test('wave14: node mismatch, edition mismatch and expiry are ignored and cleared', () => {
  const map = new Map();
  const t = wave14Ctx(map);
  t.snap.setBoot({node: {id: 'phone-1'}});
  const save = () => { t.snap.noteBootSettings(w14Settings); t.snap.saveBootOverview(wave14Overview('Pixel 9')); assert.ok(map.has('ps.bootSnap.v1')); };

  save();
  t.snap.setBoot({node: {id: 'other-phone'}}); // a different local phone now answers this origin
  assert.equal(t.snap.readBootSnapshot('full'), null, 'another node\'s snapshot never paints');
  assert.equal(map.has('ps.bootSnap.v1'), false, 'mismatched snapshot cleared');

  t.snap.setBoot({node: {id: 'phone-1'}});
  save();
  assert.equal(t.snap.readBootSnapshot('lite'), null, 'edition mismatch never paints');
  assert.equal(map.has('ps.bootSnap.v1'), false, 'edition-mismatched snapshot cleared');

  save();
  const rec = JSON.parse(map.get('ps.bootSnap.v1'));
  const now = Date.now();
  assert.ok(t.snap.readBootSnapshot('full', rec.at + t.snap.BOOT_SNAP_TTL), 'exactly at the TTL boundary still reads');
  map.set('ps.bootSnap.v1', JSON.stringify({...rec, at: now - t.snap.BOOT_SNAP_TTL - 1}));
  assert.equal(t.snap.readBootSnapshot('full', now), null, 'expired snapshot ignored');
  assert.equal(map.has('ps.bootSnap.v1'), false, 'expired snapshot cleared');
});

test('wave14: first paint renders the snapshot before the overview fetch resolves, then revalidates', async () => {
  const map = new Map();
  const seed = wave14Ctx(map);
  seed.snap.setBoot({node: {id: 'phone-1'}});
  seed.snap.noteBootSettings(w14Settings);
  seed.snap.saveBootOverview(wave14Overview('SnapshotModel'));

  const t = wave14Ctx(map); // cold page load: fresh JS state, same localStorage
  t.snap.setBoot({node: {id: 'phone-1'}});
  const resolveOv = t.deferOverview();
  const settingsP = Promise.resolve(w14Settings);
  const pending = t.snap.renderOverview(settingsP);
  await t.flush();
  assert.deepEqual(t.paints, ['SnapshotModel'], 'snapshot painted through paintOverview while the fetch is still pending');
  assert.equal(t.sandbox.connectionSettings.sshPort, 2222, 'snapshot settings give the right SSH port for Reach on first paint');
  resolveOv(wave14Overview('FreshModel'));
  await pending;
  assert.deepEqual(t.paints, ['SnapshotModel', 'FreshModel'], 'fresh fetch repaints over the snapshot');
  const rec = JSON.parse(map.get('ps.bootSnap.v1'));
  assert.equal(rec.overview.status.model, 'FreshModel', 'revalidated snapshot replaces the stored one');
  assert.equal(rec.edition, 'full', 'revalidated snapshot carries the fetched edition');
});

test('wave14: a snapshot resolving after fresh data never overwrites it', async () => {
  const map = new Map();
  const seed = wave14Ctx(map);
  seed.snap.setBoot({node: {id: 'phone-1'}});
  seed.snap.noteBootSettings(w14Settings);
  seed.snap.saveBootOverview(wave14Overview('SnapshotModel'));

  const t = wave14Ctx(map);
  t.snap.setBoot({node: {id: 'phone-1'}});
  const resolveOv = t.deferOverview();
  let settingsResolve;
  const settingsP = new Promise(r => { settingsResolve = r; });
  const pending = t.snap.renderOverview(settingsP);
  resolveOv(wave14Overview('FreshModel')); // overview beats the slow settings fetch
  await pending;
  assert.deepEqual(t.paints, ['FreshModel'], 'fresh data paints first when it wins the race');
  settingsResolve(w14Settings);
  await t.flush();
  assert.deepEqual(t.paints, ['FreshModel'], 'late snapshot paint is token-guarded off');
});

test('wave14: quota/private-mode storage failures stay silent and oversized snapshots are dropped', () => {
  const blocked = wave14Ctx(new Map(), {throwStore: true});
  assert.doesNotThrow(() => {
    blocked.snap.noteBootSettings(w14Settings);
    blocked.snap.saveBootOverview(wave14Overview('Pixel 9'));
    blocked.snap.readBootSnapshot('full');
  }, 'throwing storage (quota/private mode) never breaks boot');

  const map = new Map();
  const t = wave14Ctx(map);
  t.snap.setBoot({node: {id: 'phone-1'}});
  const huge = wave14Overview('Pixel 9');
  huge.modules.apps = Array.from({length: 120}, (_, i) => ({id: 'app' + i, name: 'App' + i + 'x'.repeat(900), port: 1,
    kind: 'app', installed: true, enabled: true, state: 'running', restarts: 0, open: null, hasConnection: false}));
  t.snap.saveBootOverview(huge);
  assert.equal(map.has('ps.bootSnap.v1'), false, 'a subset still over the cap after reduction is not stored');
});

test('wave14: wiring keeps one /api/status probe, passes settings into the first overview paint, settings/all untouched', () => {
  assert.equal((html.match(/fetch\('\/api\/status'/g) || []).length, 1, 'exactly one boot status fetch, in <head>');
  assert.ok(html.includes("(typeof window !== 'undefined' && window.__bootStatus || api('status', {local: true})).then(showApp).catch(showLogin);"),
    'the single __bootStatus consumption line is unchanged');
  assert.match(html, /function showApp\(bootStatus\) \{[^}]*bootStatusData = bootStatus;/, 'showApp captures the probe payload for node keying, no second request');
  assert.match(w14Snap, /bootStatusData\?\.node\?\.id/, 'local node key comes from the boot status payload');
  assert.doesNotMatch(w14Snap, /api\('settings\/all'\)/, 'snapshot code never fetches settings/all');
  assert.doesNotMatch(w14Snap, /tunnelToken|tailscaleAuthKey|apiKey/, 'boot snapshot names no secret fields');
  assert.doesNotMatch(html, /api\('settings\/all'\)/, 'the dashboard never reads settings/all into local state');

  const refreshAt = full.indexOf('async function refresh()');
  const refreshBody = full.slice(refreshAt, full.indexOf('\nfunction showLogin', refreshAt));
  assert.match(refreshBody, /const settingsP = api\('settings'\)\.catch\(\(\) => null\);/, 'settings fetch still starts in parallel');
  assert.match(refreshBody, /await renderOverview\(settingsP\)/, 'first overview paint receives the settings promise for edition checks');
  assert.match(refreshBody, /noteBootSettings\(settings\);/, 'fetched settings refresh the snapshot after the seq guard');
  assert.match(refreshBody, /Polls\.register\('page'/, 'page poll registration intact');

  assert.ok(w14Paint.indexOf("api('overview')") < w14Paint.indexOf('paintBootSnapshot(settingsP)'),
    'overview fetch starts before the snapshot paint awaits settings (parallel, not serialized)');
  assert.match(w14Paint, /bootFreshPainted = true; bootPaintToken\+\+;/, 'fresh paint invalidates a pending snapshot paint');
  assert.match(w14Paint, /saveBootOverview\(d\);/, 'successful overview fetch saves the next snapshot');

  const setNodeAt = full.indexOf('function setNode(id)');
  const setNodeBody = full.slice(setNodeAt, full.indexOf("$$('[data-nodesel]')", setNodeAt));
  assert.match(setNodeBody, /clearBootSnapshot\(\);/, 'switching node clears the snapshot');
  const edBody = full.slice(full.indexOf('async editionSet(b)'), full.indexOf('\n  pairFound:', full.indexOf('async editionSet(b)')));
  assert.match(edBody, /bootEdition = r\.mode \|\| mode; clearBootSnapshot\(\);/, 'edition switch clears the snapshot and records the new edition');
});

// ---- Wave 15: catalog readiness badge (append-only) ----
// Server contract (sibling change, modules()): per app `readiness:{blocked:Boolean,
// reason:""|"root"|"shizuku"|"abi"|"prereq"|"storage"}`. Missing field (old server) = ready.
test('wave15: modCard renders the gray not-runnable badge, disables run actions, tolerates missing readiness', () => {
  const allScript = html.split('<script>')[2].split('</script>')[0];
  const start = allScript.indexOf('function modCard(x)');
  assert.ok(start > 0, 'modCard slice found');
  const slice = allScript.slice(start, allScript.indexOf('\nfunction modResources', start));
  assert.match(slice, /x\.readiness/, 'card reads the readiness contract');
  assert.match(slice, /badge notrunnable/, 'card renders the notrunnable badge class');
  const ctx = vm.createContext({
    modules: {job: {running: false}},
    moduleConnectionLocale: () => 'en', moduleConnectionCopy: {en: {connection: 'Connection'}},
    MODULE_SIGNIN: {}, GUIDES: {}, VIDEO_GUIDES: {},
    esc: s => String(s ?? '').replace(/[&<>"']/g, c => ({'&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;'}[c])),
    tx: (k, f) => f, icon: () => '', moduleAvatar: () => '',
    modText: (x, f) => x[f] || '', storageLabelText: () => 'Storage', modResources: () => '',
    modGuideBtn: () => '', tailscaleInfo: () => '', modOpenUrl: () => 'http://127.0.0.1:1/',
    modUpdateBtn: () => '', badge: s => `<span class="badge ${s}">${s}</span>`,
  });
  vm.runInContext(slice + '\nthis.modCard = modCard;', ctx);
  const base = {id: 'appx', name: 'App X', description: 'Desc', kind: 'app', port: 8090};

  // Blocked (root), not installed: gray badge with named reason, Install disabled with title.
  const blocked = ctx.modCard({...base, installed: false, enabled: true, readiness: {blocked: true, reason: 'root'}});
  assert.match(blocked, /<span class="badge notrunnable" title="[^"]*Needs root on this phone[^"]*">Not runnable here · Needs root on this phone<\/span>/, 'gray badge carries base + named reason');
  assert.match(blocked, /data-act="install"[^>]*disabled[^>]*title="[^"]*Needs root/, 'Install disabled, badge reason as title');
  assert.doesNotMatch(blocked, /mod-blocked-note/, 'data-kept note is installed-only');

  // Ready (blocked:false) and missing-field tolerance (old server): no badge, Install enabled.
  for (const [label, extra] of [['ready explicit', {readiness: {blocked: false, reason: ''}}], ['missing field', {}], ['empty object', {readiness: {}}]]) {
    const out = ctx.modCard({...base, installed: false, enabled: true, ...extra});
    assert.doesNotMatch(out, /notrunnable/, `${label}: no readiness badge`);
    assert.doesNotMatch(out, /data-act="install"[^>]*disabled/, `${label}: Install stays enabled`);
  }
  // Blocked with no/unknown reason: base badge only, no crash.
  const baseOnly = ctx.modCard({...base, installed: false, enabled: true, readiness: {blocked: true, reason: ''}});
  assert.match(baseOnly, /badge notrunnable"[^>]*>Not runnable here<\/span>/, 'unknown reason falls back to base text');
  assert.match(baseOnly, /data-act="install"[^>]*disabled/, 'base-only blocked still disables Install');

  // Installed + blocked + running: badge + data-kept note, Open disabled, switch still
  // enabled (turning OFF stays possible), safe data actions untouched.
  const inst = ctx.modCard({...base, installed: true, enabled: true, state: 'running', readiness: {blocked: true, reason: 'shizuku'}});
  assert.match(inst, /badge notrunnable" title="[^"]*Needs Shizuku/, 'installed blocked shows the badge');
  assert.match(inst, /mod-blocked-note">Its data is kept; it is not removed\.<\/div>/, 'installed blocked says its data is kept');
  assert.doesNotMatch(inst, /modOpenUrl|href="http:\/\/127\.0\.0\.1:1\/"/, 'no live Open link for a blocked running app');
  assert.match(inst, /<button class="btn primary sm" disabled title="[^"]*Needs Shizuku[^"]*">Open<\/button>/, 'Open rendered disabled with the reason');
  assert.doesNotMatch(inst, /data-act="toggleMod"[^>]*disabled/, 'an enabled blocked app can still be turned off');
  assert.match(inst, /data-act="modExport"/, 'Export data action untouched');
  assert.match(inst, /data-act="removeMod"/, 'Remove action untouched');
  assert.match(inst, /badge running/, 'existing state badge preserved beside the readiness badge');

  // Installed + blocked + off: the switch (turn-on) is disabled with the reason as title.
  const off = ctx.modCard({...base, installed: true, enabled: false, readiness: {blocked: true, reason: 'abi'}});
  assert.match(off, /data-act="toggleMod"[^>]*disabled[^>]*>|disabled[^>]*data-act="toggleMod"/, 'turn-on switch disabled when blocked');
  assert.match(off, /title="Not runnable here · Not built for this phone/, 'switch title names the reason');
});

test('wave15: notrunnable gray is a distinct token from running/starting/stopped, readiness keys translated everywhere', () => {
  const running = html.match(/\.badge\.running \{[^}]*\}/)[0];
  const starting = html.match(/\.badge\.starting, \.badge\.building \{[^}]*\}/)[0];
  const blockedRule = html.match(/\.badge\.notrunnable \{[^}]*\}/)[0];
  assert.ok(blockedRule, 'notrunnable rule exists');
  assert.doesNotMatch(blockedRule, /--ok|--warn|--bad/, 'blocked gray never reuses running/amber/error tokens');
  assert.match(blockedRule, /border: 1px dashed var\(--line-2\)/, 'dashed gray outline distinguishes it from the solid stopped badge');
  assert.notEqual(blockedRule, running); assert.notEqual(blockedRule, starting);
  assert.doesNotMatch(html.match(/\.badge\.backoff, \.badge\.failed \{[^}]*\}/)[0], /notrunnable/, 'blocked class is not folded into failed/backoff');
  assert.match(html, /\.badge\.notrunnable::before \{ background: transparent; box-shadow: inset 0 0 0 2px currentColor; \}/, 'hollow dot (stopped badge keeps the solid dot)');
  assert.match(html, /\.badge\.notrunnable \{ background: Canvas; color: CanvasText; border-style: dashed; \}/, 'forced-colors keeps the dashed distinction');

  const i18n15 = fs.readFileSync('app/src/main/assets/dashboard-i18n.js', 'utf8');
  for (const key of ['readiness.blocked', 'readiness.root', 'readiness.shizuku', 'readiness.abi', 'readiness.prereq', 'readiness.storage', 'readiness.dataKept'])
    assert.ok(i18n15.split(`'${key}'`).length - 1 >= 3, `${key} translated in en/ar/pt-BR`);

  for (const [label, file] of [['en', 'app/src/main/res/values/strings.xml'], ['ar', 'app/src/main/res/values-ar/strings.xml'], ['pt-BR', 'app/src/main/res/values-pt-rBR/strings.xml']]) {
    const xml = fs.readFileSync(file, 'utf8');
    for (const key of ['apps_readiness_blocked', 'apps_readiness_root', 'apps_readiness_shizuku', 'apps_readiness_abi', 'apps_readiness_prereq', 'apps_readiness_storage', 'apps_readiness_data_kept'])
      assert.match(xml, new RegExp(`<string name="${key}">[^<]+</string>`), `${key} present in ${label} strings`);
  }

  const appsKt = fs.readFileSync('app/src/main/java/dev/phoneserver/AppsActivity.kt', 'utf8');
  assert.match(appsKt, /parseReadiness\(api\("GET", "\/api\/modules"\)\)/, 'AppsActivity reads readiness from GET /api/modules');
  assert.match(appsKt, /optJSONObject\("readiness"\)/, 'missing readiness field tolerated (ready)');
  assert.match(appsKt, /setStroke\(design\.dp\(1\), p\.outline, design\.dpf\(4f\), design\.dpf\(3f\)\)/, 'Android badge is a dashed-outline gray pill, distinct from the solid state pill');
  assert.match(appsKt, /c\.install\.isEnabled = !busy && !blocked/, 'Install disabled when blocked');
  assert.match(appsKt, /c\.turnOn\.isEnabled = !busy && !blocked/, 'Turn-on disabled when blocked');
  assert.match(appsKt, /c\.open\.isEnabled = !blocked/, 'Open disabled when blocked');
  assert.match(appsKt, /contentDescription = spoken\.takeIf/, 'TalkBack speaks badge + buttons descriptions');
});

// ---- Wave 18: nearby-device cluster join card (append-only) ----
// Server contract (sibling change): GET /api/cluster carries booleans `discoverable` and
// `acceptJoins` (read from cluster self, tolerated at top level); pending-request flow, the
// #clRequests notices and pairAnswer handlers are unchanged. No cluster-route POST persists
// the toggles yet (clusterRoute has edition/name/discover/pair only), so nearbySet must not
// invent a call — it reports unavailable until that endpoint lands.
test('wave18: nearby card sits after Edition, switches are role=switch with refusal banner', () => {
  const edAt = html.indexOf('id="clEdition"'), nbAt = html.indexOf('id="clNearby"'), ctlAt = html.indexOf('id="clControl"');
  assert.ok(edAt > 0 && nbAt > edAt && ctlAt > nbAt, 'nearby card follows Edition and precedes Control center');
  assert.match(html, /class="switch" role="switch" aria-checked="false" aria-label="Discoverable on this network" data-act="nearbySet" data-key="discoverable" id="nbD" disabled>/, 'discoverable switch present, starts disabled');
  assert.match(html, /class="switch" role="switch" aria-checked="false" aria-label="Accept join requests" data-act="nearbySet" data-key="acceptJoins" id="nbA" disabled>/, 'accept switch present, starts disabled');
  assert.match(html, /id="nbR"[^>]*>[\s\S]*?Join requests are refused — turn on Accept join requests to review nearby phones\./, 'refusal banner carries the exact sentence');
  assert.match(html, /data-i18n="cluster\.nearby\.unavailable"/, 'unavailable note is localized');
  const render = html.slice(html.indexOf('async function renderCluster()'), html.indexOf('\nfunction timelineEventText'));
  assert.match(render, /nearbyPaint\(c\);/, 'renderCluster paints the nearby card from cluster status');
});

test('wave18: nearbyPaint renders toggles from canned status (self fields, top-level fields, absence)', () => {
  const start = full.indexOf('function nearbyPaint(c){');
  assert.ok(start > 0, 'nearbyPaint slice found');
  const slice = full.slice(start, full.indexOf('\nasync function renderCluster()', start));
  assert.match(slice, /s\.discoverable\?\?c\.discoverable/, 'reads discoverable from self, tolerates top level');
  assert.match(slice, /s\.acceptJoins\?\?c\.acceptJoins/, 'reads acceptJoins from self, tolerates top level');
  assert.match(slice, /dt\('cluster\.nearby\.discoverable'/, 'discoverable aria-label via dt key');
  assert.match(slice, /dt\('cluster\.nearby\.accept'/, 'accept aria-label via dt key');

  const els = new Map();
  const el = sel => {
    if (!els.has(sel)) els.set(sel, {disabled: false, attrs: {}, innerHTML: '', textContent: '',
      setAttribute(k, v) { this.attrs[k] = v; },
      classList: {toggle(k, force) { this._hidden = force; }}});
    return els.get(sel);
  };
  const ctx = vm.createContext({
    $: el, setHTML: (node, h) => { node.innerHTML = h; },
    setSwitch: (b, on) => b.setAttribute('aria-checked', String(!!on)),
    dt: (k, f) => f, esc: s => String(s ?? ''),
  });
  vm.runInContext(slice + '\nthis.nearbyPaint = nearbyPaint;', ctx);
  const hidden = id => el('#' + id).classList._hidden;

  // Fields under self: visible + refusing -> refused banner shown, discovered filtered to non-members.
  ctx.nearbyPaint({self: {discoverable: true, acceptJoins: false},
    discovered: [{name: 'Kitchen', address: '192.168.1.52', fingerprint: 'abcdef0123456789'},
      {name: 'MemberPhone', address: '192.168.1.9', member: true}]});
  assert.equal(el('#nbD').disabled, false, 'discoverable switch enabled when fields present');
  assert.equal(el('#nbA').disabled, false, 'accept switch enabled when fields present');
  assert.equal(el('#nbD').attrs['aria-checked'], 'true');
  assert.equal(el('#nbA').attrs['aria-checked'], 'false');
  assert.equal(el('#nbD').attrs['aria-label'], 'Visible');
  assert.equal(el('#nbA').attrs['aria-label'], 'Join');
  assert.equal(hidden('nbU'), true, 'unavailable note hidden when fields present');
  assert.equal(hidden('nbR'), false, 'refusal banner shown while acceptJoins is off');
  assert.equal(hidden('nbVis'), false); assert.equal(hidden('nbHid'), true);
  assert.equal(hidden('nbAcc'), true); assert.equal(hidden('nbRef'), false);
  assert.match(el('#nbFound').innerHTML, /Kitchen/, 'discovered phone listed');
  assert.match(el('#nbFound').innerHTML, /192\.168\.1\.52/, 'discovered address listed');
  assert.match(el('#nbFound').innerHTML, /abcdef01…/, 'short fingerprint shown when present');
  assert.doesNotMatch(el('#nbFound').innerHTML, /MemberPhone/, 'members are not listed as nearby candidates');
  assert.equal(hidden('nbNone'), true, 'empty hint hidden when a phone is found');

  // Fields at top level: hidden + accepting -> no banner, empty discovered hint shown.
  ctx.nearbyPaint({self: {}, discoverable: false, acceptJoins: true, discovered: []});
  assert.equal(el('#nbD').attrs['aria-checked'], 'false');
  assert.equal(el('#nbA').attrs['aria-checked'], 'true');
  assert.equal(hidden('nbR'), true, 'no refusal banner while accepting');
  assert.equal(hidden('nbVis'), true); assert.equal(hidden('nbHid'), false);
  assert.equal(hidden('nbAcc'), false); assert.equal(hidden('nbRef'), true);
  assert.equal(hidden('nbNone'), false, 'empty hint shown when nothing discovered');
  assert.equal(el('#nbFound').innerHTML, '');

  // Absence (old server / mock shape): switches disabled, unavailable note, status blank, no crash.
  for (const c of [{self: {name: 'x'}, discovered: []}, {}]) {
    ctx.nearbyPaint(c);
    assert.equal(el('#nbD').disabled, true, 'absent fields disable the discoverable switch');
    assert.equal(el('#nbA').disabled, true, 'absent fields disable the accept switch');
    assert.equal(hidden('nbU'), false, 'unavailable note shown without fields');
    assert.equal(hidden('nbR'), true, 'refusal banner hidden without fields');
    assert.equal(hidden('nbVis'), true); assert.equal(hidden('nbAcc'), true);
  }
});

test('wave18: pending pair UI reused unchanged, nearby handlers stay out of ACT update slices', () => {
  const render = html.slice(html.indexOf('async function renderCluster()'), html.indexOf('\nfunction timelineEventText'));
  assert.match(render, /data-act="pairAnswer"[^>]*data-answer="approve"/, 'pending approve button reused');
  assert.match(render, /data-act="pairAnswer"[^>]*data-answer="reject"/, 'pending reject button reused');
  assert.match(render, /p\.code\.slice\(0, 3\)/, 'verification code compare reused');
  const pairAt = full.indexOf('  pairAnswer:');
  const pairSlice = full.slice(pairAt, full.indexOf('\n  async nearbySet', pairAt));
  assert.match(pairSlice, /cluster\/requests\/.*\$\{b\.dataset\.answer\}/, 'pairAnswer posts approve/reject to the existing route');
  assert.match(pairSlice, /method: 'POST', local: true/, 'pairAnswer stays local POST');

  const nbAt = full.indexOf('  async nearbySet');
  assert.ok(nbAt > pairAt, 'nearbySet sits beside the other cluster actions');
  const nbSlice = full.slice(nbAt, full.indexOf('\n  manageNode', nbAt));
  assert.match(nbSlice, /api\('cluster\/nearby'/, 'nearbySet persists via the cluster/nearby endpoint');
  assert.match(nbSlice, /method:'POST'/, 'nearbySet posts the toggle');

  const updAt = full.indexOf('  async updateMod(b)');
  assert.doesNotMatch(full.slice(updAt, full.indexOf('\n  retry:', updAt)), /nearby/, 'updateMod slice untouched');
  const chkAt = full.indexOf('  async checkModUpdates(b)');
  assert.doesNotMatch(full.slice(chkAt, full.indexOf('\n  toggleMod,', chkAt)), /nearby/, 'checkModUpdates slice untouched');
});

test('wave18: cluster.nearby keys translated in en/ar/pt-BR with placeholder parity', () => {
  const i18n18 = fs.readFileSync('app/src/main/assets/dashboard-i18n.js', 'utf8');
  const cat = slice => new Map([...slice.matchAll(/'([^']+)': '([^']*)'/g)].map(m => [m[1], m[2]]));
  const en = cat(i18n18.slice(i18n18.indexOf('en: {'), i18n18.indexOf('ar: {')));
  const ar = cat(i18n18.slice(i18n18.indexOf('ar: {'), i18n18.indexOf("'pt-BR': {")));
  const pt = cat(i18n18.slice(i18n18.indexOf("'pt-BR': {"), i18n18.indexOf('let currentLang')));
  const ph = v => [...String(v || '').matchAll(/\$\{([^}]+)\}/g)].map(m => m[1]).sort();
  for (const key of ['cluster.nearby.title', 'cluster.nearby.discoverable', 'cluster.nearby.accept', 'cluster.nearby.visible',
    'cluster.nearby.hidden', 'cluster.nearby.accepting', 'cluster.nearby.refusing', 'cluster.nearby.refused',
    'cluster.nearby.unavailable', 'cluster.nearby.found', 'cluster.nearby.none']) {
    assert.ok(en.get(key)?.trim() && ar.get(key)?.trim() && pt.get(key)?.trim(), `${key} must exist in en/ar/pt-BR`);
    assert.deepEqual(ph(ar.get(key)), ph(en.get(key)), `${key} ar placeholders differ`);
    assert.deepEqual(ph(pt.get(key)), ph(en.get(key)), `${key} pt-BR placeholders differ`);
    assert.equal(i18n18.split(`'${key}':`).length - 1, 3, `${key} exactly once per catalogue`);
  }
  assert.equal(en.get('cluster.nearby.refused'), 'Join requests are refused — turn on Accept join requests to review nearby phones.');
});

// ---- Wave 19: PR #24 OmniRoute routing mode in the AI tab (append-only) ----
// Settings contract (sibling Ai.kt change): GET /api/ai carries `routingMode`
// ("MANUAL" | "OMNIROUTE_ONLY" | "OMNIROUTE_FIRST", absent on old servers = MANUAL);
// POST /api/ai/settings {routingMode} persists it (400 on any other value).
// OMNIROUTE_ONLY hides the manual chain pad and the local-fallback label;
// MANUAL and OMNIROUTE_FIRST keep both visible.
const w19CloudStart = html.indexOf('function renderAiCloud(s)');
const w19Cloud = html.slice(w19CloudStart, html.indexOf("\n$('#aiRunForm').onchange", w19CloudStart));
const w19RoutingStart = html.indexOf('function toggleChainEditor(mode)');
const w19Routing = html.slice(w19RoutingStart, html.indexOf('$(\'[data-act="aiUsageReset"]\')', w19RoutingStart));





test('wave21: trusted MCP gateway card in Clients & tokens renders CA status, issues once, revokes via ask()', async () => {
  const accountsAt = html.indexOf('id="mcpAccountsCard"'), cardAt = html.indexOf('id="mcpGatewayCard"'), toolsAt = html.indexOf('data-mcp-pane="tools"');
  assert.ok(accountsAt > 0 && cardAt > accountsAt && toolsAt > cardAt, 'gateway card follows MCP accounts in the clients pane');
  for (const id of ['mcpGatewayToggle', 'mcpGatewayCa', 'mcpGatewayList', 'gwProject', 'gwLevel', 'gwCsr', 'gwJust', 'gwDays', 'issueGwCert', 'mcpGatewayResult', 'mcpGatewayError'])
    assert.ok(html.includes(`id="${id}"`), `static id ${id}`);
  const toggleTag = html.match(/<button[^>]*id="mcpGatewayToggle"[^>]*>/)[0];
  assert.match(toggleTag, /role="switch"/, 'gateway toggle is a switch');
  assert.match(toggleTag, /aria-checked="false"/, 'gateway toggle starts off in static markup');
  assert.match(toggleTag, /aria-label="[^"]+"/, 'gateway toggle has an accessible name');
  assert.match(html, /id="issueGwCert"[^>]*\bdisabled\b/, 'issue starts disabled until status loads');
  assert.match(html, /<option value="L0"[^>]*>L0 · read only<\/option><option value="L1"[^>]*>L1 · operate<\/option><option value="L2"[^>]*>L2 · restricted edit<\/option>/, 'level select offers L0/L1/L2 with labels');
  assert.match(html, /id="gwDays"[^>]*value="30"/, 'validity defaults to 30 days');
  assert.match(html, /mcpSubTab === 'clients'\) \{ renderMcpAccounts\(\); renderGateway\(\); \}/, 'clients sub-tab loads the gateway, like accounts');

  const i18n21 = fs.readFileSync('app/src/main/assets/dashboard-i18n.js', 'utf8');
  const gwKeys = ['gateway.title', 'gateway.hint', 'gateway.ca', 'gateway.project', 'gateway.level', 'gateway.expires', 'gateway.cert', 'gateway.level.L0', 'gateway.level.L1', 'gateway.level.L2', 'gateway.expired', 'gateway.revoked', 'gateway.revoke', 'gateway.revokeTitle', 'gateway.revokeText', 'gateway.none', 'gateway.csr', 'gateway.justification', 'gateway.days', 'gateway.issue', 'gateway.issued', 'gateway.copy', 'gateway.copied'];
  for (const key of gwKeys) assert.ok(i18n21.split(`'${key}'`).length - 1 >= 3, `${key} translated in en/ar/pt-BR`);
  const cat21 = slice => new Map([...slice.matchAll(/'([^']+)': '([^']*)'/g)].map(m => [m[1], m[2]]));
  const en21 = cat21(i18n21.slice(i18n21.indexOf('en: {'), i18n21.indexOf('ar: {')));
  const ar21 = cat21(i18n21.slice(i18n21.indexOf('ar: {'), i18n21.indexOf("'pt-BR': {")));
  const pt21 = cat21(i18n21.slice(i18n21.indexOf("'pt-BR': {"), i18n21.indexOf('let currentLang')));
  const ph21 = v => [...String(v || '').matchAll(/\$\{([^}]+)\}/g)].map(m => m[1]).sort();
  assert.deepEqual(ph21(ar21.get('gateway.revokeTitle')), ph21(en21.get('gateway.revokeTitle')), 'gateway.revokeTitle ar placeholder');
  assert.deepEqual(ph21(pt21.get('gateway.revokeTitle')), ph21(en21.get('gateway.revokeTitle')), 'gateway.revokeTitle pt placeholders');

  const gwSlice = full.slice(full.indexOf('const gwShort'), full.indexOf('\nfunction drawMcpTools'));
  assert.ok(gwSlice.length > 0, 'gateway slice found before drawMcpTools');
  assert.match(gwSlice, /api\('mcp\/ca\/status'\)/, 'status shape read');
  assert.match(gwSlice, /api\('mcp\/ca\/issue', \{method: 'POST', body: \{project: v\('#gwProject'\), csrB64: csrEl\.value, level: v\('#gwLevel'\) \|\| 'L0', validityDays:/, 'issue posts project/csrB64/level/validityDays/justification');
  assert.match(gwSlice, /api\('mcp\/ca\/revoke', \{method: 'POST', body: \{fingerprint: fp\}\}\)/, 'revoke posts the fingerprint only');
  assert.doesNotMatch(gwSlice, /localStorage|\bstore\(/, 'the issued PEM is never persisted client-side');
  const act21 = full.slice(full.indexOf('async mcpGatewayToggle(b)'), full.indexOf('\n  mcpClient(b)'));
  assert.ok(act21.includes('mcpGatewayRevoke') && act21.includes('mcpGatewayCopy'), 'gateway ACT handlers found');
  assert.match(act21, /api\('mcp\/settings', \{method: 'POST', body: \{gatewayEnabled: on\}\}\)/, 'enable persists via mcp/settings gatewayEnabled (Mcp.kt settings POST)');

  const els21 = {}, el21 = sel => els21[sel] ||= {innerHTML: '', textContent: '', value: '', disabled: false, className: '', onclick: null, attrs: {},
    setAttribute(k, v) { this.attrs[k] = v; }};
  const caFp21 = 'ca' + 'a'.repeat(62);
  const alphaFp = 'aa'.repeat(32), betaFp = 'bb'.repeat(32), gammaFp = 'cc'.repeat(32);
  const gwState = {enabled: true, caFingerprint: caFp21, issued: [
    {project: 'alpha', fingerprint: alphaFp, level: 'L1', scopes: ['read', 'services', 'write'], justification: 'laptop', created: 1700000000000, expiresAt: 1999999999999, revoked: false, expired: false},
    {project: 'beta', fingerprint: betaFp, level: 'L0', scopes: ['read'], justification: '', created: 1600000000000, expiresAt: 1601000000000, revoked: false, expired: true},
    {project: 'gamma', fingerprint: gammaFp, level: 'L2', scopes: ['read'], justification: 'old', created: 1600000000000, expiresAt: 1999999999999, revoked: true, expired: false}]};
  const PEM21 = '-----BEGIN CERTIFICATE-----\nRkFLRUNFUlQ=\n-----END CERTIFICATE-----\n';
  let failIssue = false, askAnswer = true;
  const calls21 = [], copies21 = [], askCalls21 = [];
  const ctx21 = vm.createContext({
    $: sel => el21(sel),
    ACT: {},
    setHTML: (node, h) => { node.innerHTML = h; return true; },
    esc: s => String(s ?? '').replace(/[&<>"']/g, c => ({'&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;'}[c])),
    tx: (k, f) => f,
    dateFmt: {format: v => 'T' + v},
    icon: () => '',
    setSwitch: (b, on) => b.setAttribute('aria-checked', String(!!on)),
    isOn: b => b.attrs['aria-checked'] === 'true',
    ask: async opts => { askCalls21.push(opts); return askAnswer; },
    copyText: async (text, what) => { copies21.push({text, what}); },
    api: async (path, opts) => {
      calls21.push({path, opts});
      if (path === 'mcp/ca/status') return JSON.parse(JSON.stringify(gwState));
      if (path === 'mcp/ca/issue' && opts?.method === 'POST') {
        if (failIssue) throw Object.assign(new Error('csrB64 (the client\'s base64 DER CSR) is required; the client generates its keypair, the phone never sees the private key'), {status: 400});
        gwState.issued.push({project: opts.body.project, fingerprint: 'dd'.repeat(32), level: opts.body.level, scopes: ['read'], justification: opts.body.justification, created: 1700000001000, expiresAt: 1700000002000, revoked: false, expired: false});
        return {project: opts.body.project, level: opts.body.level, fingerprint: 'dd'.repeat(32), expiresAt: 1700000002000, certPem: PEM21, caFingerprint: caFp21};
      }
      if (path === 'mcp/ca/revoke' && opts?.method === 'POST') {
        const rec = gwState.issued.find(c => c.fingerprint === opts.body.fingerprint);
        if (!rec) throw Object.assign(new Error('No issued certificate with that fingerprint'), {status: 404});
        rec.revoked = true;
        return JSON.parse(JSON.stringify(gwState));
      }
      if (path === 'mcp/settings' && opts?.method === 'POST') { gwState.enabled = opts.body.gatewayEnabled; return {gatewayEnabled: gwState.enabled}; }
      throw new Error('unexpected ' + path);
    },
  });
  vm.runInContext(gwSlice + '\nthis.renderGateway = renderGateway; this.revokeGateway = revokeGateway;', ctx21);
  vm.runInContext('Object.assign(ACT, {' + act21 + '});\nthis.ACT = ACT;', ctx21);
  const list21 = () => el21('#mcpGatewayList').innerHTML;

  await ctx21.renderGateway();
  assert.deepEqual(calls21.map(c => c.path), ['mcp/ca/status']);
  assert.equal(el21('#mcpGatewayToggle').attrs['aria-checked'], 'true', 'switch reflects enabled status');
  assert.equal(el21('#mcpGatewayToggle').attrs['aria-label'], 'Trusted MCP gateway', 'switch aria-label localized on render');
  assert.equal(el21('#mcpGatewayCa').textContent, 'caaaaaa…aaaaaaa', 'CA fingerprint mono-truncated in the middle');
  assert.match(list21(), /<b>alpha<\/b>/);
  assert.match(list21(), /badge plain">L1</);
  assert.match(list21(), /T1999999999999/, 'active cert shows its expiry date');
  assert.match(list21(), /aaaaaaa…aaaaaaa/, 'cert fingerprint shown short');
  assert.doesNotMatch(list21(), />aa[0-9a-f]{60}</, 'full fingerprint never shown');
  assert.match(list21(), /<b>beta<\/b>/);
  assert.match(list21(), /badge plain">Expired</, 'expired badge shown');
  assert.doesNotMatch(list21(), /T1601000000000/, 'expired cert shows the badge instead of a date');
  assert.match(list21(), /<b>gamma<\/b> <span class="badge plain">Revoked</, 'revoked badge shown');
  assert.equal((list21().match(/mcpGatewayRevoke/g) || []).length, 1, 'only the active cert offers Revoke');
  assert.match(list21(), new RegExp(`data-act="mcpGatewayRevoke" data-fp="${alphaFp}"`));
  assert.equal(typeof el21('#issueGwCert').onclick, 'function', 'issue wired like svcProt save');
  assert.equal(el21('#issueGwCert').disabled, false, 'issue enabled after load');

  const CSR21 = '-----BEGIN CERTIFICATE REQUEST-----\nQUFBQUE=\n-----END CERTIFICATE REQUEST-----';
  el21('#gwProject').value = ' site-x '; el21('#gwLevel').value = 'L1'; el21('#gwCsr').value = CSR21;
  el21('#gwJust').value = ' laptop '; el21('#gwDays').value = '7';
  await el21('#issueGwCert').onclick();
  const issuePost = calls21.find(c => c.path === 'mcp/ca/issue');
  assert.ok(issuePost, 'issue POST sent');
  assert.deepEqual(JSON.parse(JSON.stringify(issuePost.opts.body)), {project: 'site-x', csrB64: CSR21, level: 'L1', validityDays: 7, justification: 'laptop'});
  assert.equal(el21('#gwCsr').value, '', 'CSR field cleared after a successful issue');
  const result21 = () => el21('#mcpGatewayResult').innerHTML;
  assert.equal((result21().match(/RkFLRUNFUlQ=/g) || []).length, 1, 'PEM shown exactly once');
  assert.match(result21(), /BEGIN CERTIFICATE/, 'PEM displayed after issue');
  assert.match(result21(), /data-act="mcpGatewayCopy"/, 'copy button shown with the PEM');
  assert.doesNotMatch(list21(), /RkFLRUNFUlQ=/, 'PEM is not re-rendered into the cert list');
  assert.match(list21(), /<b>site-x<\/b>/, 'list re-read after issue');
  await ctx21.ACT.mcpGatewayCopy();
  assert.deepEqual(copies21, [{text: PEM21, what: 'Certificate copied'}], 'copy button copies the shown PEM via copyText');

  failIssue = true;
  el21('#gwCsr').value = 'AAAA';
  await el21('#issueGwCert').onclick();
  assert.equal(el21('#mcpGatewayError').textContent, 'csrB64 (the client\'s base64 DER CSR) is required; the client generates its keypair, the phone never sees the private key', 'server error shown inline verbatim');
  assert.match(el21('#mcpGatewayError').className, /notice bad/);
  assert.equal(el21('#gwCsr').value, 'AAAA', 'CSR retained after a rejected issue');
  failIssue = false;

  askAnswer = false;
  await ctx21.ACT.mcpGatewayRevoke({dataset: {fp: alphaFp}});
  assert.equal(calls21.filter(c => c.path === 'mcp/ca/revoke').length, 0, 'declined confirm posts nothing');
  assert.equal(askCalls21.at(-1).danger, true, 'revoke confirms via ask() as dangerous');
  assert.match(askCalls21.at(-1).title, /aaaaaaa…aaaaaaa/, 'confirm title names the short fingerprint');
  askAnswer = true;
  await ctx21.ACT.mcpGatewayRevoke({dataset: {fp: alphaFp}});
  const revokePost = calls21.find(c => c.path === 'mcp/ca/revoke');
  assert.deepEqual(JSON.parse(JSON.stringify(revokePost.opts.body)), {fingerprint: alphaFp});
  assert.match(list21(), /<b>alpha<\/b> <span class="badge plain">Revoked</, 'revoked badge after revoke, from the caStatus response');
  assert.doesNotMatch(list21(), new RegExp(`data-fp="${alphaFp}"`), 'revoked cert offers no further Revoke');

  await ctx21.ACT.mcpGatewayToggle(el21('#mcpGatewayToggle'));
  const settingsPost = calls21.find(c => c.path === 'mcp/settings');
  assert.deepEqual(JSON.parse(JSON.stringify(settingsPost.opts.body)), {gatewayEnabled: false}, 'toggle persists gatewayEnabled via mcp/settings');
  assert.equal(el21('#mcpGatewayToggle').attrs['aria-checked'], 'false', 'switch re-read from status after toggle');
});
test('wave19: routing-mode card sits between the fallback picker and the chain, with the omniroute highlight CSS', () => {
  assert.ok(w19CloudStart > 0 && w19RoutingStart > w19CloudStart, 'AI routing slices found');
  const fbAt = html.indexOf('id="aiFallback"'), manAt = html.indexOf('id="rmManual"'), onlyAt = html.indexOf('id="rmOmniOnly"'),
    firstAt = html.indexOf('id="rmOmniFirst"'), chainAt = html.indexOf('id="aiChainList"');
  assert.ok(fbAt > 0 && manAt > fbAt && onlyAt > manAt && firstAt > onlyAt && chainAt > firstAt,
    'radios sit after the fallback picker and before the routing chain');
  assert.match(html, /<input type="radio" name="routingMode" value="MANUAL" id="rmManual">/, 'MANUAL radio');
  assert.match(html, /<input type="radio" name="routingMode" value="OMNIROUTE_ONLY" id="rmOmniOnly">/, 'OMNIROUTE_ONLY radio');
  assert.match(html, /<input type="radio" name="routingMode" value="OMNIROUTE_FIRST" id="rmOmniFirst">/, 'OMNIROUTE_FIRST radio');
  for (const [key, fallback] of [['ai.routing.mode', 'Routing Mode'], ['ai.routing.manual', 'Manual Chain'],
    ['ai.routing.manual.desc', 'Use the routing chain below. OmniRoute is just another provider.'],
    ['ai.routing.omniOnly', 'OmniRoute Only'],
    ['ai.routing.omniOnly.desc', 'OmniRoute replaces the chain. It decides which upstream provider to use.'],
    ['ai.routing.omniFirst', 'OmniRoute First'],
    ['ai.routing.omniFirst.desc', 'Try OmniRoute first, then fall back to the manual chain.'],
    ['ai.omniroute.desc', 'OmniRoute is a self-hosted router that automatically falls back across multiple providers.']])
    assert.ok(html.includes(`data-i18n="${key}">${fallback}<`), `${key} carries its English fallback`);
  assert.match(html, /\.omniroute-card \{ background: var\(--accent-soft\); border-left: 3px solid var\(--accent\); \}/, 'omniroute provider card highlight');
  assert.match(w19Cloud, /initRoutingMode\(s\);/, 'renderAiCloud seeds the radios from the server state');
  assert.match(w19Routing, /api\('ai\/settings',\{method:'POST',body:\{routingMode:e\.target\.value\}\}\)/, 'changing a radio posts routingMode to ai/settings');
  assert.match(w19Routing, /mode!=='OMNIROUTE_ONLY'/, 'only OMNIROUTE_ONLY hides the manual controls');

  const updAt = full.indexOf('  async updateMod(b)');
  assert.doesNotMatch(full.slice(updAt, full.indexOf('\n  retry:', updAt)), /routingMode|toggleChainEditor/, 'updateMod slice untouched');
  const chkAt = full.indexOf('  async checkModUpdates(b)');
  assert.doesNotMatch(full.slice(chkAt, full.indexOf('\n  toggleMod,', chkAt)), /routingMode|toggleChainEditor/, 'checkModUpdates slice untouched');
});

test('wave19: init/toggle/onchange drive the radios, chain visibility and the settings POST', async () => {
  const radios = [{value: 'MANUAL', checked: false, onchange: null},
    {value: 'OMNIROUTE_ONLY', checked: false, onchange: null},
    {value: 'OMNIROUTE_FIRST', checked: false, onchange: null}];
  const chainPad = {style: {}}, fallbackLabel = {style: {}};
  const els = new Map();
  const el = sel => {
    if (sel === '#rmManual') return radios[0];
    if (!els.has(sel)) els.set(sel, {innerHTML: '', textContent: '', value: '', options: [], style: {}, dataset: {},
      closest: () => sel === '#aiChainList' ? chainPad : fallbackLabel});
    return els.get(sel);
  };
  const calls = [], runs = [];
  let refreshCalls = 0;
  const ctx = vm.createContext({
    $: el, setHTML: (node, h) => { node.innerHTML = h; return true; },
    esc: s => String(s ?? ''), icon: () => '', tx: (k, f) => f,
    hostFor: () => '127.0.0.1', renderAiChain: () => {}, aiPreset: () => {},
    document: {activeElement: null,
      querySelector: sel => radios.find(r => sel.includes('"' + r.value + '"')),
      querySelectorAll: () => radios},
    api: async (path, opts) => { calls.push({path, opts}); return {}; },
    run: async (p, msg) => { runs.push(msg); await p; return true; },
    refresh: () => { refreshCalls++; },
  });
  vm.runInContext(w19Cloud + '\n' + w19Routing
    + '\nthis.renderAiCloud = renderAiCloud; this.initRoutingMode = initRoutingMode; this.toggleChainEditor = toggleChainEditor;', ctx);

  // A fresh render with OMNIROUTE_ONLY: radio set, both manual pads hidden, OmniRoute card highlighted.
  ctx.renderAiCloud({enabled: false, port: 8090, fallback: '', routingMode: 'OMNIROUTE_ONLY', providerPresets: [],
    models: [{id: 'openai/gpt-4o-mini', label: 'OpenAI', name: 'gpt-4o-mini', local: false}],
    providers: [{id: 'omniroute', name: 'OmniRoute', baseUrl: 'http://127.0.0.1:20128/v1', hidden: [], models: ['omni-fast']},
      {id: 'openai', name: 'OpenAI', baseUrl: 'https://api.openai.com/v1', hidden: [], models: ['gpt-4o-mini']}]});
  const cards = el('#aiProviders').innerHTML;
  assert.equal((cards.match(/omniroute-card/g) || []).length, 1, 'only the OmniRoute provider card is highlighted');
  assert.match(cards, /badge sleeping">Router<\/span> OmniRoute/, 'OmniRoute card carries the Router badge');
  assert.equal(radios[1].checked, true, 'OMNIROUTE_ONLY radio checked from server state');
  assert.equal(chainPad.style.display, 'none', 'chain editor hidden in OmniRoute Only');
  assert.equal(fallbackLabel.style.display, 'none', 'local fallback hidden in OmniRoute Only');

  // Absent (old server) and bogus modes fall back to MANUAL with the manual controls visible.
  // (Stubs reset checked first: a real radio group unchecks siblings itself.)
  for (const s of [{}, {routingMode: 'BOGUS'}, {routingMode: 'MANUAL'}, {routingMode: 'OMNIROUTE_FIRST'}]) {
    radios.forEach(r => { r.checked = false; });
    ctx.initRoutingMode(s);
    assert.equal(chainPad.style.display, '', `${s.routingMode || 'absent'} keeps the chain visible`);
    assert.equal(fallbackLabel.style.display, '', `${s.routingMode || 'absent'} keeps the fallback visible`);
  }
  radios.forEach(r => { r.checked = false; });
  ctx.initRoutingMode({routingMode: 'OMNIROUTE_FIRST'});
  assert.equal(radios[2].checked, true, 'OMNIROUTE_FIRST radio checked');

  // Changing a radio toggles first, posts only {routingMode}, then refreshes.
  await radios[1].onchange({target: radios[1]});
  assert.equal(chainPad.style.display, 'none', 'switching to OmniRoute Only hides the chain at once');
  assert.deepEqual(JSON.parse(JSON.stringify(calls)), [{path: 'ai/settings', opts: {method: 'POST', body: {routingMode: 'OMNIROUTE_ONLY'}}}]);
  assert.deepEqual(runs, ['Saved']);
  assert.equal(refreshCalls, 1);
  await radios[0].onchange({target: radios[0]});
  assert.equal(chainPad.style.display, '', 'switching back to Manual shows the chain');
  assert.deepEqual(JSON.parse(JSON.stringify(calls[1])), {path: 'ai/settings', opts: {method: 'POST', body: {routingMode: 'MANUAL'}}});
  assert.equal(refreshCalls, 2);
});

test('wave19: ai.routing / ai.omniroute keys translated in en/ar/pt-BR', () => {
  const i18n19 = fs.readFileSync('app/src/main/assets/dashboard-i18n.js', 'utf8');
  const cat = slice => new Map([...slice.matchAll(/'([^']+)': '([^']*)'/g)].map(m => [m[1], m[2]]));
  const en = cat(i18n19.slice(i18n19.indexOf('en: {'), i18n19.indexOf('ar: {')));
  const ar = cat(i18n19.slice(i18n19.indexOf('ar: {'), i18n19.indexOf("'pt-BR': {")));
  const pt = cat(i18n19.slice(i18n19.indexOf("'pt-BR': {"), i18n19.indexOf('let currentLang')));
  for (const key of ['ai.routing.mode', 'ai.routing.manual', 'ai.routing.manual.desc', 'ai.routing.omniOnly',
    'ai.routing.omniOnly.desc', 'ai.routing.omniFirst', 'ai.routing.omniFirst.desc', 'ai.omniroute.desc', 'ai.omniroute.router']) {
    assert.ok(en.get(key)?.trim() && ar.get(key)?.trim() && pt.get(key)?.trim(), `${key} must exist in en/ar/pt-BR`);
    assert.equal(i18n19.split(`'${key}':`).length - 1, 3, `${key} exactly once per catalogue`);
  }
  assert.equal(en.get('ai.routing.mode'), 'Routing Mode');
  assert.equal(en.get('ai.routing.omniOnly'), 'OmniRoute Only');
  assert.equal(en.get('ai.routing.omniFirst.desc'), 'Try OmniRoute first, then fall back to the manual chain.');
});

test('wave19: mock AI settings persist routingMode and reject invalid modes', async t => {
  const {createMockServer} = require('./dashboard-mock/server.cjs');
  const server = createMockServer({log: () => {}, delayMs: 1, jobStepMs: 1});
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  t.after(() => { server.closeAllConnections(); server.close(); });
  const base = `http://127.0.0.1:${server.address().port}`;
  const req = async (method, route, body) => {
    const res = await fetch(base + '/api/ai' + route, {method,
      headers: {Authorization: 'Bearer demo', 'Content-Type': 'application/json'},
      body: body === undefined ? undefined : JSON.stringify(body)});
    return {status: res.status, data: await res.json().catch(() => ({}))};
  };
  assert.equal((await req('GET', '')).data.routingMode, 'MANUAL', 'mock defaults to Manual Chain');
  assert.equal((await req('POST', '/settings', {routingMode: 'OMNIROUTE_ONLY'})).status, 200);
  assert.equal((await req('GET', '')).data.routingMode, 'OMNIROUTE_ONLY', 'mock persists OmniRoute Only');
  const bogus = await req('POST', '/settings', {routingMode: 'BOGUS'});
  assert.equal(bogus.status, 400, 'mock rejects an invalid routing mode');
  assert.match(bogus.data.error || '', /routing mode/i);
  assert.equal((await req('GET', '')).data.routingMode, 'OMNIROUTE_ONLY', 'a rejected mode changes nothing');
  assert.equal((await req('POST', '/settings', {routingMode: 'OMNIROUTE_FIRST'})).status, 200);
  assert.equal((await req('GET', '')).data.routingMode, 'OMNIROUTE_FIRST', 'mock persists OmniRoute First');
});
