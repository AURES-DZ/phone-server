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
