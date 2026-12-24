'use strict';
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const vm = require('node:vm');
const html = fs.readFileSync('app/src/main/assets/dashboard.html', 'utf8');
// Normalise CRLF: the file may be checked out with Windows line endings, and the multi-line
// slice markers below ('\n/**…', '\nfunction …') must still match.
const script = html.split('<script>')[2].split('</script>')[0].replace(/\r\n/g, '\n');
test('module update calls the selected-phone API and recovers its button after failure', async () => {
  const start = script.indexOf('  async updateMod(b)');
  const method = script.slice(start, script.indexOf('\n  retry:', start));
  const calls = [], button = {dataset: {id: 'jellyfin'}, disabled: false};
  const context = vm.createContext({button, findMod: id => ({id, name: 'Jellyfin'}),
    api: async (path, options) => { calls.push({path, options}); throw new Error('Busy'); },
    run: async promise => { try { await promise; } catch {} },
  });
  await vm.runInContext(`const ACT = {${method}}; ACT.updateMod(button)`, context);
  assert.equal(calls[0].path, 'modules/jellyfin/update'); assert.equal(calls[0].options.method, 'POST');
  assert.equal(button.disabled, false);
});
test('release notes become a tidy grouped changelog', () => {
  const start = script.indexOf('function releaseNotesHtml(notes, version, url)');
  const fn = script.slice(start, script.indexOf('\n}', start) + 2);
  const context = vm.createContext({esc: s => String(s).replace(/[&<>"]/g, c => ({'&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;'}[c]))});
  vm.runInContext(fn + '\nthis.releaseNotesHtml = releaseNotesHtml;', context);
  const body = [
    "## What's Changed",
    '* fix: serialize apk runs by @beta700 in https://github.com/beta700/phoneserver/pull/21',
    '* feat: update center by @beta700 in https://github.com/beta700/phoneserver/pull/22',
    '* chore: release 0.9.8.2 (9082) by @beta700 in https://github.com/beta700/phoneserver/pull/24',
    '**Full Changelog**: https://github.com/beta700/phoneserver/compare/v0.9.8.1...v0.9.8.2',
  ].join('\n');
  const html = context.releaseNotesHtml(body, '0.9.8.2', 'https://github.com/beta700/phoneserver/releases/tag/v0.9.8.2');
  assert.match(html, /3 changes in 0\.9\.8\.2/);
  assert.match(html, />New</);
  assert.match(html, />Fixes</);
  assert.match(html, /serialize apk runs/);
  assert.match(html, /#21/);
  assert.doesNotMatch(html, /@beta700/);
  assert.match(html, /Full changelog/);
  assert.equal(context.releaseNotesHtml('', 'x'), '');
});
test('app updater flags older versions as downgrades', () => {
  const start = script.indexOf('function verNewer(a, b)');
  const fn = script.slice(start, script.indexOf('\n}', start) + 2);
  const context = vm.createContext({});
  vm.runInContext(fn + '\nthis.verNewer = verNewer;', context);
  assert.equal(context.verNewer('0.9.7.1', '0.9.7'), true);
  assert.equal(context.verNewer('0.9.7', '0.9.7.1'), false);
  assert.equal(context.verNewer('0.9.5', '0.9.3'), true);
  assert.equal(context.verNewer('0.9.3', '0.9.5'), false);
  assert.equal(context.verNewer('0.9.3', '0.9.3'), false);
});
test('the author signature renders the monogram and name', () => {
  const start = script.indexOf('function authorSignature(compact)');
  const fn = script.slice(start, script.indexOf('\n}', start) + 2);
  const context = vm.createContext({});
  vm.runInContext(fn + '\nthis.authorSignature = authorSignature;', context);
  const html = context.authorSignature();
  assert.match(html, /Mecheri Abdellatif/);
  assert.match(html, /sig-mono/);
  assert.match(html, />MA</);
  assert.match(html, /Maintained by/);
});
test('toggling a module keeps the page scroll and the focused switch in place', () => {
  const start = script.indexOf('function drawModuleList()');
  const body = script.slice(start, script.indexOf('\n}\n', start));
  assert.match(body, /const keepY = window\.scrollY/);
  assert.match(body, /focus\(\{preventScroll: true\}\)/);
  assert.match(body, /window\.scrollTo\(0, keepY\)/);
});
test('the Updates page carries module updates and explains a newer local build', () => {
  assert.match(html, /id="updateModulesBox"/);
  assert.match(script, /async function renderUpdateModules\(\)/);
  assert.match(script, /api\('modules'\)/);
  assert.match(script, /modUpdateBtn\(x, busy\)/);
  assert.match(script, /renderUpdateModules\(\);/);
  assert.match(script, /newer than the latest release/);
  assert.match(script, /if \(l\?\.notes\)/);
});
test('the Wi-Fi repeater puts the camera QR first and opens it from its header', () => {
  const at = html.indexOf('<section data-view="repeater"');
  const section = html.slice(at, html.indexOf('</section>', at));
  assert.ok(section.indexOf('id="rpQr"') > 0);
  assert.ok(section.indexOf('id="rpQr"') < section.indexOf('class="rpgrid"'), 'the join QR comes before the network and proxy cards');
  assert.match(script, /data-act="rpJoin"/);
  assert.match(script, /rpJoin\(\) \{/);
  assert.match(script, /rpText\('repeater\.joinCamera'/);
});
test('the sidebar language picker and signature are initialized after login', () => {
  const i18n = fs.readFileSync('app/src/main/assets/dashboard-i18n.js', 'utf8');
  assert.match(i18n, /initLanguageSelector, translatePage, catalogs/);
  assert.match(i18n, /'about\.signature'/);
  for (const key of ['repeater.joinCamera', 'repeater.qrHint', 'repeater.qrOn', 'repeater.qrOff', 'repeater.showText', 'repeater.copyPass',
    'admin.title', 'admin.lock', 'admin.erase', 'admin.wipeAsk', 'admin.activate',
    'mcp.projects.title', 'mcp.projects.body', 'mcp.projects.revoke', 'mcp.opencode.where', 'mcp.opencode.waiting',
    'ha.single.title', 'ha.single.on', 'ha.single.off', 'ha.single.askConfirm', 'network.discoveryHint'])
    assert.ok(i18n.split(`'${key}'`).length - 1 >= 3, `${key} is translated in every catalogue`);
  assert.match(html, /function dt\(key, fallback\)/);
  assert.match(html, /dt\('admin\.lock'/);
  assert.match(html, /class="lang-picker"/);
  assert.match(html, /initLanguageSelector\?\.\(\)/);
  assert.match(html, /translatePage\?\.\(\)/);
});
test('every literal translated key used by the dashboard exists in English', () => {
  const i18n = fs.readFileSync('app/src/main/assets/dashboard-i18n.js', 'utf8');
  const en = i18n.slice(i18n.indexOf("en: {"), i18n.indexOf("ar: {"));
  const known = new Set([...en.matchAll(/'([^']+)':/g)].map(m => m[1]));
  const used = new Set();
  for (const m of html.matchAll(/data-i18n(?:-html|-aria-label|-title|-placeholder)?="([^"]+)"/g)) used.add(m[1]);
  for (const m of html.matchAll(/\b(?:dt|tx)\('([^']+)'/g)) used.add(m[1]);
  const missing = [...used].filter(key => !key.endsWith('.') && !known.has(key));
  assert.deepEqual(missing, [], 'these keys would render as their own name');
});
test('no dashboard catalogue repeats a key inside one language', () => {
  const i18n = fs.readFileSync('app/src/main/assets/dashboard-i18n.js', 'utf8');
  const sections = [
    ['en', i18n.indexOf('en: {'), i18n.indexOf('ar: {')],
    ['ar', i18n.indexOf('ar: {'), i18n.indexOf("'pt-BR': {")],
    ['pt-BR', i18n.indexOf("'pt-BR': {"), i18n.lastIndexOf('}')],
  ];
  for (const [lang, from, to] of sections) {
    assert.ok(from >= 0 && to > from, `${lang} section exists`);
    const keys = [...i18n.slice(from, to).matchAll(/'([^']+)':\s*['"]/g)].map(m => m[1]);
    const dup = [...new Set(keys.filter((k, i) => keys.indexOf(k) !== i))];
    assert.deepEqual(dup, [], `${lang} repeats these keys (the last one silently wins)`);
  }
});
test('every dashboard catalogue has exactly the English key set', () => {
  const i18n = fs.readFileSync('app/src/main/assets/dashboard-i18n.js', 'utf8');
  const sections = [
    ['en', i18n.indexOf('en: {'), i18n.indexOf('ar: {')],
    ['ar', i18n.indexOf('ar: {'), i18n.indexOf("'pt-BR': {")],
    ['pt-BR', i18n.indexOf("'pt-BR': {"), i18n.lastIndexOf('}')],
  ];
  const sets = Object.fromEntries(sections.map(([lang, from, to]) =>
    [lang, [...i18n.slice(from, to).matchAll(/'([^']+)':\s*['"]/g)].map(m => m[1]).sort()]));
  assert.deepEqual(sets.ar, sets.en, 'Arabic covers every English key and adds none');
  assert.deepEqual(sets['pt-BR'], sets.en, 'Portuguese covers every English key and adds none');
});
test('the notification centre reuses the routine channels and lists every event', () => {
  assert.match(html, /id="notifyCard"/);
  assert.match(html, /api\('notify'\)/);
  assert.match(html, /api\('notify\/settings'/);
  assert.match(html, /id="notifyEvents"/);
  const i18n = fs.readFileSync('app/src/main/assets/dashboard-i18n.js', 'utf8');
  for (const key of ['notify.event.server.started', 'notify.event.job.failed', 'notify.event.updates.available', 'notify.event.battery.low', 'guide.notify.step5.text']) {
    assert.ok(i18n.includes(`'${key}':`), `${key} is missing from the catalogue`);
  }
  assert.match(script, /async function renderNotify\(\)/);
  assert.match(script, /async notifySave\(b\)/);
});
test('the update card offers the full update settings form', () => {
  assert.match(script, /id="updatePrefsForm"/);
  assert.match(script, /api\('update\/prefs'/);
  assert.match(script, /id="updPrefsReset"/);
  for (const field of ['channel', 'checkEveryHours', 'notify', 'autoDownload', 'wifiOnly', 'autoInstall', 'keepApk', 'sound']) {
    assert.ok(script.includes(`'${field}'`) || script.includes(`name="${field}"`), field);
  }
});
test('installing a chosen older version confirms the downgrade first', async () => {
  const start = script.indexOf('  async updInstallVersion()');
  const method = script.slice(start, script.indexOf('\n  updUpload:', start));
  const fnStart = script.indexOf('function verNewer(a, b)');
  const fn = script.slice(fnStart, script.indexOf('\n}', fnStart) + 2);
  const calls = [], asked = [];
  const context = vm.createContext({
    update: {version: '0.9.5', releases: [{version: '0.9.3'}, {version: '0.9.5'}]},
    $: () => ({value: '0.9.3'}),
    ask: async q => { asked.push(q); return true; },
    api: async (path, options) => { calls.push({path, options}); },
    toast: () => {}, renderUpdate: () => {},
  });
  vm.runInContext(fn, context);
  await vm.runInContext(`const ACT = {${method}}; ACT.updInstallVersion()`, context);
  assert.equal(asked.length, 1);
  assert.match(asked[0].title, /Downgrade to 0\.9\.3/);
  assert.equal(calls[0].path, 'update/install?version=0.9.3');
  assert.equal(calls[0].options.method, 'POST');
});
test('installing the newest version skips the downgrade prompt', async () => {
  const start = script.indexOf('  async updInstallVersion()');
  const method = script.slice(start, script.indexOf('\n  updUpload:', start));
  const fnStart = script.indexOf('function verNewer(a, b)');
  const fn = script.slice(fnStart, script.indexOf('\n}', fnStart) + 2);
  const calls = [], asked = [];
  const context = vm.createContext({
    update: {version: '0.9.5', releases: [{version: '0.9.5'}]},
    $: () => ({value: '0.9.5'}),
    ask: async q => { asked.push(q); return true; },
    api: async (path, options) => { calls.push({path, options}); },
    toast: () => {}, renderUpdate: () => {},
  });
  vm.runInContext(fn, context);
  await vm.runInContext(`const ACT = {${method}}; ACT.updInstallVersion()`, context);
  assert.equal(asked.length, 0);
  assert.equal(calls[0].path, 'update/install?version=0.9.5');
});
test('SSH command and setup guides use the selected phone port', async () => {
  const elements = new Map();
  const element = s => { if (!elements.has(s)) elements.set(s, {textContent: ''}); return elements.get(s); };
  const context = vm.createContext({$: element, api: async p => p === 'ssh/history' ? {phone: []} : [], term: {histKind: 'phone'},
    sshPort: () => 2222, hostFor: () => 'den.local', setHTML() {}, icon() {}, esc: String, ext: (url, label) => label});
  const start = script.indexOf('async function renderSsh()');
  vm.runInContext(script.slice(start, script.indexOf("$('#keyForm').onsubmit", start)), context);
  await vm.runInContext('renderSsh()', context); assert.equal(element('#sshCmd').textContent, 'ssh -p 2222 den.local');
  const guides = script.slice(script.indexOf('const GUIDES ='), script.indexOf('/** The address this dashboard'));
  vm.runInContext(guides, context);
  const tunnel = vm.runInContext('GUIDES.tunnel.steps.at(-1).html()', context); // ext is needed by this step
  assert.match(tunnel, /port 2222/);
});
test('the Mosquitto card localizes connection details and reads them on demand', async () => {
  const start = script.indexOf('// ---- Modules');
  const end = script.indexOf('const findMod =', start);
  const requests = [], errors = [], form = {innerHTML: '', replaceChildren() { this.innerHTML = ''; }};
  const dialog = {showModal() { this.open = true; }};
  const ctx = vm.createContext({
    esc: s => String(s ?? '').replaceAll('<', '&lt;'), icon: () => '', badge: () => '', GUIDES: {},
    hostFor: () => 'remote-phone.local', toast: message => errors.push(message), navigator: {language: 'pt-BR'},
    window: {DashboardI18n: {currentLang: () => 'pt-BR', t: () => null}},
    api: async path => { requests.push(path); return {port: 18830, username: 'phoneserver', password: '<secret>'}; },
    $: selector => selector === '#modal' ? dialog : form,
  });
  vm.runInContext(script.slice(start, end), ctx);
  const card = vm.runInContext(`modules = {job: {running: false}}; modCard({id: 'mosquitto', name: 'Eclipse Mosquitto',
    kind: 'app', installed: true, enabled: true, port: 18830, openable: false, hasConnection: true,
    i18n: {'pt-BR': {description: 'Broker MQTT para Home Assistant, Zigbee2MQTT e outros dispositivos de automação residencial.'}}})`, ctx);
  assert.match(card, /Broker MQTT.*automação residencial/);
  assert.match(card, /Dados de conexão/);
  assert.doesNotMatch(card, />Open</);
  assert.deepEqual(requests, []);
  const action = script.slice(script.indexOf('  modConnection: b =>'), script.indexOf('  async updateMod(b)'));
  await vm.runInContext(`const testActions = {${action}}; testActions.modConnection({dataset: {id: 'mosquitto'}})`, ctx);
  assert.deepEqual(requests, ['modules/mosquitto/connection']);
  assert.equal(dialog.open, true);
  assert.match(form.innerHTML, /remote-phone\.local/);
  assert.match(form.innerHTML, /Senha padrão/);
  assert.match(form.innerHTML, /&lt;secret>/);
  assert.deepEqual(errors, []);
  dialog.onclose();
  assert.equal(form.innerHTML, '');
});
test('module cards render all five update states and header Update all controls', () => {
  const start = script.indexOf('// ---- Modules');
  const end = script.indexOf('const findMod =', start);
  assert.ok(start > 0 && end > start);
  const modSlice = script.slice(start, end);
  const ctx = vm.createContext({
    esc: s => String(s ?? '').replace(/[&<>"']/g, c => ({'&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;'}[c])),
    icon: name => `<i-${name}/>`,
    badge: st => `<badge>${st}</badge>`,
    appUrl: p => `http://host:${p}`, apiBase: () => '/api/',
    GUIDES: {},
    tailscaleInfo: () => '',
    setHTML() {},
    renderJob() {},
    $: () => ({}),
    api: async () => ({}),
    node: null,
  });
  vm.runInContext(modSlice + '\nthis.exports = {modUpdateBtn, renderModAppsActsMarkup, modCard, setModules: m => { modules = m; }};', ctx);
  const {modUpdateBtn, renderModAppsActsMarkup, modCard, setModules} = ctx.exports;
  const app = (id, name, update) => ({id, name, description: 'desc', port: 8000, kind: 'app', installed: true, enabled: true, state: 'running', update});

  const outBtn = modUpdateBtn(app('jellyfin', 'Jellyfin', {status: 'outdated', installedVersion: '10.10.6', availableVersion: '10.10.7'}), false);
  assert.match(outBtn, /class="btn primary sm"/);
  assert.doesNotMatch(outBtn, / disabled/);
  assert.match(outBtn, /10\.10\.6 → 10\.10\.7/);

  const curBtn = modUpdateBtn(app('qbittorrent', 'qBittorrent', {status: 'current', installedVersion: '5.1.0'}), false);
  assert.match(curBtn, /Up to date/);
  assert.match(curBtn, / disabled>/);

  const chkBtn = modUpdateBtn(app('adguard', 'AdGuard', {status: 'checking'}), false);
  assert.match(chkBtn, /Checking…/);
  assert.match(chkBtn, / disabled>/);

  const errApp = app('homeassistant', 'Home Assistant', {status: 'error', error: '<timeout>'});
  const errBtn = modUpdateBtn(errApp, false);
  assert.match(errBtn, /class="btn warn sm"/);
  assert.doesNotMatch(errBtn, / disabled/);
  setModules({job: {running: false}, core: [], apps: [errApp]});
  const errCard = modCard(errApp);
  assert.match(errCard, /Couldn't check for updates: &lt;timeout&gt;/);

  const unkBtn = modUpdateBtn(app('immich', 'Immich', {status: 'unknown'}), false);
  assert.match(unkBtn, /class="btn ghost sm"/);
  assert.doesNotMatch(unkBtn, / disabled/);

  const actsOut = renderModAppsActsMarkup({
    job: {running: false},
    updateChecking: false,
    apps: [
      app('jellyfin', 'Jellyfin', {status: 'outdated'}),
      app('qbittorrent', 'qBittorrent', {status: 'current'}),
      app('adguard', 'AdGuard', {status: 'outdated'}),
      errApp,
    ],
  });
  assert.match(actsOut, /Update all \(2\)/);
  assert.match(actsOut, /data-act="updateAllMods" >/);

  const actsCur = renderModAppsActsMarkup({
    job: {running: false},
    updateChecking: false,
    apps: [app('qbittorrent', 'qBittorrent', {status: 'current'})],
  });
  assert.match(actsCur, /All up to date/);
  assert.match(actsCur, /data-act="updateAllMods" disabled>/);
});
test('modCard renders installed-not-running (daemonPresent=false) as stopped with no Install button', () => {
  const start = script.indexOf('// ---- Modules');
  const end = script.indexOf('const findMod =', start);
  const modSlice = script.slice(start, end);
  const ctx = vm.createContext({
    esc: s => String(s ?? '').replace(/[&<>"']/g, c => ({'&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;'}[c])),
    icon: name => `<i-${name}/>`,
    badge: st => `<badge>${st}</badge>`,
    appUrl: p => `http://host:${p}`, apiBase: () => '/api/',
    GUIDES: {},
    tailscaleInfo: () => '',
    setHTML() {},
    renderJob() {},
    $: () => ({}),
    api: async () => ({}),
    node: null,
  });
  vm.runInContext(modSlice + '\nthis.exports = {modCard, setModules: m => { modules = m; }};', ctx);
  const {modCard, setModules} = ctx.exports;

  // Installed, enabled, but daemon not present → state='stopped', daemonPresent=false
  const stoppedApp = {
    id: 'test-stopped',
    name: 'Test Stopped',
    description: 'desc',
    port: 8000,
    kind: 'app',
    installed: true,
    enabled: true,
    state: 'stopped',
    restarts: 0,
    daemonPresent: false,
    update: {status: 'current'}
  };
  setModules({job: {running: false}, core: [], apps: [stoppedApp]});
  const card = modCard(stoppedApp);

  // Shows 'stopped' badge (from badge(state))
  assert.match(card, /<badge>stopped<\/badge>/);

  // No Install button (only for !installed)
  assert.doesNotMatch(card, /data-act="install"/);

  // Toggle switch IS shown (for installed modules)
  assert.match(card, /data-act="toggleMod"/);

  // No Open button (not running, no port openable condition met)
  assert.doesNotMatch(card, /mod\.open|Open<\/a>/);

  // No Wake button (not sleeping)
  assert.doesNotMatch(card, /data-act="wakeMod"/);
});
test('the module catalog uses bundled app logos and meaningful fallback glyphs', () => {
  const start = script.indexOf('// ---- Modules');
  const end = script.indexOf('const findMod =', start);
  const context = vm.createContext({icon: name => `<i-${name}/>`});
  vm.runInContext(script.slice(start, end) + '\nthis.exports = {moduleAvatar, MODULE_LOGOS};', context);
  const {moduleAvatar, MODULE_LOGOS} = context.exports;
  const logoDir = 'app/src/main/assets/module-icons';
  const apps = JSON.parse(fs.readFileSync('app/src/main/assets/apps.json', 'utf8'));
  for (const {id} of apps) assert.match(moduleAvatar(id), /<img |<i-[a-z]+\/>/);
  const bundled = fs.readdirSync(logoDir).filter(name => name.endsWith('.png')).sort();
  assert.deepEqual(bundled, [...MODULE_LOGOS].map(id => `${id}.png`).sort());
  assert.match(moduleAvatar('jellyfin'), /src="\/module-icons\/jellyfin\.png" alt=""/);
  assert.match(moduleAvatar('aria2'), /<i-download\/>/);
  assert.match(moduleAvatar('ssh'), /<i-terminal\/>/);
  assert.match(moduleAvatar('"/untrusted'), /<i-modules\/>/);
});
test('renderModules triggers ?check=1 once per selected phone and retries after failure', async () => {
  const start = script.indexOf('// ---- Modules');
  const end = script.indexOf('const findMod =', start);
  const modSlice = script.slice(start, end);
  const calls = [];
  const elements = new Map();
  function element(id) {
    if (!elements.has(id)) elements.set(id, {value: '', classList: {toggle(_, hidden) { this.hidden = hidden; }}});
    return elements.get(id);
  }
  let failNext = true;
  const ctx = vm.createContext({
    esc: String,
    icon: n => `<i-${n}/>`,
    badge: String,
    appUrl: p => `http://host:${p}`, apiBase: () => '/api/',
    dt: (k, f) => f,
    GUIDES: {},
    tailscaleInfo: () => '',
    setHTML(el, html) { el.html = html; },
    renderJob() {},
    $: element,
    node: null,
    window: {scrollY: 0, scrollTo() {}},
    document: {activeElement: null, querySelectorAll: () => []},
    api: async path => {
      calls.push(path);
      if (failNext) { failNext = false; throw new Error('Offline'); }
      return {core: [{name: "Zulu", id: "z"}, {name: "alpha", id: "a"}], apps: [{name: "Beta", id: "app-z"}], job: {running: false}, updateChecking: false};
    },
  });
  vm.runInContext(modSlice + '\nmodCard = x => x.name + "|"; this.exports = {drawModuleList, renderModules, setNodeVal: n => { node = n; }};', ctx);
  const {renderModules, setNodeVal} = ctx.exports;

  await assert.rejects(() => renderModules(), /Offline/);
  await renderModules();
  await renderModules();
  assert.equal(element('#modCore').html, 'alpha|Zulu|');
  assert.equal(element('#modApps').html, 'Beta|');
  element('#modSearch').value = ' Z ';
  ctx.exports.drawModuleList();
  assert.equal(element('#modCore').html, 'Zulu|');
  assert.equal(element('#modApps').html, 'Beta|');
  element('#modSearch').value = 'missing';
  setNodeVal('phone-2');
  await renderModules();
  await renderModules();

  assert.equal(element('#modCoreHeading').classList.hidden, true);
  assert.equal(element('#modAppsHeading').classList.hidden, true);
  assert.equal(element('#modNoMatches').classList.hidden, false);
  element('#modSearch').value = '';
  ctx.exports.drawModuleList();
  assert.equal(element('#modCore').html, 'alpha|Zulu|');
  assert.deepEqual(calls, ['modules?check=1', 'modules?check=1', 'modules', 'modules?check=1', 'modules']);
});
test('checkModUpdates and updateAllMods call expected APIs, prompt cleanly and recover button state', async () => {
  const start = script.indexOf('  async checkModUpdates(b)');
  const end = script.indexOf('\n  toggleMod,', start);
  assert.ok(start > 0 && end > start);
  const methods = script.slice(start, end);

  const calls = [], toasts = [], prompts = [];
  const apps = [
    {id: 'jellyfin', name: 'Jellyfin', installed: true, update: {status: 'outdated'}},
    {id: 'qbittorrent', name: 'qBittorrent', installed: true, update: {status: 'current'}},
    {id: 'adguard', name: 'AdGuard Home', installed: true, update: {status: 'outdated'}},
    {id: 'homeassistant', name: 'Home Assistant', installed: true, update: {status: 'error'}},
  ];
  let refreshed = 0, askResult = null, failNext = false;
  const ctx = vm.createContext({
    modules: {core: [], job: {running: false}, apps},
    $: () => ({}),
    setHTML() {},
    drawModuleList() {},
    toast: (msg, bad) => toasts.push({msg, bad: !!bad}),
    refresh: () => { refreshed++; },
    ask: async opts => { prompts.push(opts); return askResult; },
    run: async promise => { try { await promise; return true; } catch (e) { toasts.push({msg: e.message, bad: true}); return false; } },
    api: async (path, options) => {
      calls.push({path, options});
      if (failNext) { failNext = false; throw new Error('Busy'); }
      return {core: [], apps, job: {running: false}, updateChecking: false};
    },
  });
  vm.runInContext(`const ACT = {${methods}}; this.ACT = ACT;`, ctx);

  const chkBtn = {disabled: false};
  await ctx.ACT.checkModUpdates(chkBtn);
  assert.equal(calls[0].path, 'modules/check-updates');
  assert.equal(calls[0].options.method, 'POST');
  assert.equal(chkBtn.disabled, false);
  assert.equal(refreshed, 1);
  assert.equal(toasts[0].msg, 'Checked for updates');

  failNext = true;
  await ctx.ACT.checkModUpdates(chkBtn);
  assert.equal(chkBtn.disabled, false);
  assert.equal(refreshed, 2);
  assert.equal(toasts[1].bad, true);

  // Cancelled confirmation makes no API call.
  const allBtn = {disabled: false};
  askResult = null;
  await ctx.ACT.updateAllMods(allBtn);
  assert.equal(calls.length, 2);
  assert.match(prompts[0].text, /Jellyfin, AdGuard Home/);
  assert.doesNotMatch(prompts[0].text, /qBittorrent|Home Assistant/);

  // Confirmed sends only eligible outdated IDs and recovers button even on API error.
  askResult = {checks: []};
  failNext = true;
  await ctx.ACT.updateAllMods(allBtn);
  assert.equal(calls[2].path, 'modules/update-all');
  assert.equal(calls[2].options.method, 'POST');
  assert.deepEqual(JSON.parse(JSON.stringify(calls[2].options.body)), {ids: ['jellyfin', 'adguard']});
  assert.equal(allBtn.disabled, false);
});
test('deleting a library takes a typed word on top of the checkbox, for remove and clear', async () => {
  const start = script.indexOf('function libraryCheck(x)');
  const slice = script.slice(start, script.indexOf('async function toggleMod', start));
  assert.ok(start > 0);
  const media = {id: 'jellyfin', name: 'Jellyfin', storageLabel: 'Media library', storageDir: '/storage/emulated/0/Phone Server/Media', sharedWith: ['qBittorrent', 'Radarr']};
  const setup = answers => {
    const asked = [], calls = [], toasts = [];
    const ctx = vm.createContext({
      ask: async o => { asked.push(o); return answers.shift(); },
      api: (path, options) => { calls.push({path, body: options.body}); return Promise.resolve(); },
      run: async () => {}, toast: (m, bad) => toasts.push({m, bad}),
    });
    vm.runInContext(slice + '\nthis.exports = {removeMod, clearMod};', ctx);
    return {...ctx.exports, asked, calls, toasts};
  };

  // Library ticked, word typed: the second dialog names the folder and the other apps, and the word is sent.
  let s = setup([{checks: [false, true], value: ''}, {checks: [], value: 'DELETE'}]);
  await s.removeMod(media);
  assert.equal(s.asked.length, 2);
  assert.match(s.asked[1].text, /\/storage\/emulated\/0\/Phone Server\/Media/);
  assert.match(s.asked[1].text, /qBittorrent and Radarr use it too/);
  assert.equal(s.asked[1].input.placeholder, 'delete');
  assert.deepEqual(JSON.parse(JSON.stringify(s.calls)), [{path: 'modules/jellyfin/remove', body: {deleteData: true, deleteLibrary: true, confirmLibrary: 'DELETE'}}]);

  // Wrong word or cancel: nothing is sent.
  s = setup([{checks: [true, true], value: ''}, {checks: [], value: 'yes'}]);
  await s.removeMod(media);
  assert.equal(s.calls.length, 0); assert.equal(s.toasts[0].bad, true); assert.match(s.toasts[0].m, /Nothing was deleted/);
  s = setup([{checks: [true], value: ''}, null]);
  await s.clearMod(media);
  assert.equal(s.calls.length, 0);

  // Clear with the library and the word.
  s = setup([{checks: [true], value: ''}, {checks: [], value: 'delete'}]);
  await s.clearMod(media);
  assert.deepEqual(JSON.parse(JSON.stringify(s.calls)), [{path: 'modules/jellyfin/clear', body: {deleteLibrary: true, confirmLibrary: 'delete'}}]);

  // Without the library ticked there is no second step.
  s = setup([{checks: [true, false], value: ''}]);
  await s.removeMod(media);
  assert.equal(s.asked.length, 1);
  assert.deepEqual(JSON.parse(JSON.stringify(s.calls)), [{path: 'modules/jellyfin/remove', body: {deleteData: true, deleteLibrary: false}}]);
  s = setup([{checks: [false], value: ''}]);
  await s.clearMod(media);
  assert.deepEqual(JSON.parse(JSON.stringify(s.calls)), [{path: 'modules/jellyfin/clear', body: {deleteLibrary: false}}]);
});
test('Vaultwarden setup guide renders all steps and module card shows Setup guide button', () => {
  const guidesSlice = script.slice(script.indexOf('const GUIDES ='), script.indexOf('/** The address this dashboard'));
  const guideCtx = vm.createContext({
    lanIp: () => '192.168.1.20',
    tsDns: () => 'phoneserver.tail1234.ts.net',
    sshPort: () => 8022,
    esc: s => String(s ?? ''),
    ext: (url, label) => `<a href="${url}">${label}</a>`,
  });
  vm.runInContext(guidesSlice + '\nthis.GUIDES = GUIDES;', guideCtx);
  const vwGuide = guideCtx.GUIDES.vaultwarden;
  assert.ok(vwGuide && vwGuide.steps.length === 6);
  const combined = vwGuide.steps.map(s => `${s.title}\n${s.html()}`).join('\n');
  assert.match(combined, /HTTPS/);
  assert.match(combined, /Cloudflare Tunnel/);
  assert.match(combined, /Cloudflare Access/);
  assert.match(combined, /Allow new signups/);
  assert.match(combined, /tailscale serve --bg --https=8443 http:\/\/127\.0\.0\.1:8000/);
  assert.match(combined, /Off.*Tailnet|serve reset.*funnel reset/);
  assert.match(combined, /caddy reverse-proxy --from https:\/\/127\.0\.0\.1:8443 --to http:\/\/127\.0\.0\.1:8000 --internal-certs --disable-redirects/);
  assert.match(combined, /ssh -L 8443:127\.0\.0\.1:8443/);
  assert.match(combined, /ws:\/\//);
  assert.match(combined, /cat \/var\/lib\/vaultwarden\/\.admin-token/);
  assert.match(combined, /phoneserver\.tail1234\.ts\.net:8443/);
  assert.match(combined, /\/admin/);
  assert.match(combined, /Self-hosted/);

  const modSlice = script.slice(script.indexOf('// ---- Modules'), script.indexOf('const findMod ='));
  const modCtx = vm.createContext({
    esc: s => String(s ?? ''),
    icon: name => `<i-${name}/>`,
    badge: st => `<badge>${st}</badge>`,
    appUrl: p => `http://host:${p}`, apiBase: () => '/api/',
    GUIDES: guideCtx.GUIDES,
    tailscaleInfo: () => '',
    setHTML() {},
    renderJob() {},
    $: () => ({}),
    api: async () => ({}),
    node: null,
  });
  vm.runInContext(modSlice + '\nthis.exports = {modCard, setModules: m => { modules = m; }};', modCtx);
  const vwApp = {id: 'vaultwarden', name: 'Vaultwarden', description: 'desc', port: 8000, openable: false, kind: 'app', installed: true, enabled: true, state: 'running', update: {status: 'current'}};
  const jfApp = {id: 'jellyfin', name: 'Jellyfin', description: 'desc', port: 8096, openable: true, kind: 'app', installed: true, enabled: true, state: 'running', update: {status: 'current'}};
  const ocApp = {id: 'opencode', name: 'OpenCode', description: 'desc', port: 4096, openable: true, hasConnection: true, open: {scheme: 'http', auth: 'basic'}, kind: 'app', installed: true, enabled: true, state: 'running', update: {status: 'current'}};
  modCtx.exports.setModules({job: {running: false}, core: [], apps: [vwApp, jfApp, ocApp]});
  const card = modCtx.exports.modCard(vwApp);
  assert.match(card, /data-act="guide" data-id="vaultwarden"/);
  assert.match(card, />Guide</);
  assert.doesNotMatch(card, />.*Open</);
  assert.match(modCtx.exports.modCard(jfApp), />.*Open</);
  // Basic-auth modules open through the redirect that adds the account (IR-001); others stay direct.
  assert.match(modCtx.exports.modCard(ocApp), /href="\/api\/modules\/opencode\/open"/);
  assert.match(modCtx.exports.modCard(jfApp), /href="http:\/\/host:8096"/);
});

test('module descriptions follow the selected dashboard language', () => {
  const slice = script.slice(script.indexOf('// ---- Modules'), script.indexOf('const findMod ='));
  const make = lang => {
    const ctx = vm.createContext({
      esc: s => String(s ?? ''), icon: n => `<i-${n}/>`, badge: st => `<badge>${st}</badge>`,
      appUrl: p => `http://host:${p}`, apiBase: () => '/api/', GUIDES: {}, tailscaleInfo: () => '', setHTML() {}, renderJob() {},
      $: () => ({}), api: async () => ({}), node: null,
      window: {DashboardI18n: {currentLang: () => lang}},
    });
    vm.runInContext(slice + '\nthis.exports = {modCard, setModules: m => { modules = m; }};', ctx);
    ctx.exports.setModules({job: {running: false}, core: [], apps: []});
    return ctx.exports;
  };
  const app = {
    id: 'jellyfin', name: 'Jellyfin', description: 'English description', port: 8096,
    kind: 'app', installed: true, enabled: true, state: 'running', update: {status: 'current'},
    i18n: {ar: {description: 'وصف عربي'}},
  };
  const arabic = make('ar').modCard(app);
  assert.match(arabic, /وصف عربي/);
  assert.doesNotMatch(arabic, /English description/);
  assert.match(arabic, /Jellyfin/, 'product names stay in Latin');
  // A language without a translation falls back to the catalog English, never to a blank card.
  assert.match(make('pt-BR').modCard(app), /English description/);
  assert.match(make('ar').modCard({...app, i18n: undefined}), /English description/);
});

test('modules are grouped by category and filtered/sorted by the category bar', () => {
  const slice = script.slice(script.indexOf('// ---- Modules'), script.indexOf('const findMod ='));
  const els = {};
  const el = id => els[id] ||= {value: '', textContent: '', html: '', classList: {hidden: false, toggle(token, force) { this.hidden = force === undefined ? !this.hidden : force; }}};
  const ctx = vm.createContext({
    esc: s => String(s ?? ''), icon: n => `<i-${n}/>`, badge: s => s, appUrl: p => p, apiBase: () => '/api/',
    dt: (k, f) => f,
    GUIDES: {}, tailscaleInfo: () => '', renderJob() {},
    setHTML: (node, html) => { node.html = html; },
    $: sel => el(sel),
    api: async () => ({}),
    node: null,
    window: {scrollY: 0, scrollTo() {}},
    document: {activeElement: null, querySelectorAll: () => []},
    modCard: x => `<div data-id="${x.id}">${x.name}</div>`,
    renderModAppsActsMarkup: () => '',
  });
  vm.runInContext(slice + `
    this.exports = {
      draw: () => drawModuleList(),
      setModules: m => { modules = m; },
      category: (id, kind) => modCategory({id, kind}),
      categoryOf: x => modCategory(x),
      title: id => modCategoryTitle(id),
    };`, ctx);
  const {exports} = ctx;
  assert.equal(exports.category('gonic', 'app'), 'media');
  assert.equal(exports.category('memos', 'app'), 'files');
  assert.equal(exports.category('ntfy', 'app'), 'home');
  assert.equal(exports.category('vnstat', 'app'), 'dev');
  assert.equal(exports.category('adguard', 'app'), 'security');
  assert.equal(exports.category('ssh', 'core'), 'network');
  assert.equal(exports.category('mystery', 'core'), 'system');
  assert.equal(exports.category('mystery', 'app'), 'other');
  assert.equal(exports.categoryOf({id: 'new-app', kind: 'app', category: 'dev'}), 'dev', 'apps.json category wins over the fallback map');
  assert.equal(exports.categoryOf({id: 'mystery', kind: 'app', category: 'media'}), 'media');
  assert.equal(exports.title('media'), 'Media');
  assert.equal(exports.title('nope'), 'Other apps');
  const core = [{id: 'ssh', name: 'SSH', kind: 'core'}, {id: 'mystery', name: 'Mystery', kind: 'core'}, {id: 'web', name: 'Web', kind: 'core'}];
  const apps = [{id: 'gonic', name: 'Gonic', kind: 'app'}, {id: 'memos', name: 'Memos', kind: 'app'},
    {id: 'ntfy', name: 'Ntfy', kind: 'app'}, {id: 'foo', name: 'Foo', kind: 'app'}];
  exports.setModules({job: {running: false}, core, apps});
  el('#modSearch').value = '';
  el('#modCategory').value = '';
  exports.draw();
  assert.match(el('#modApps').html, /gonic[\s\S]*ntfy[\s\S]*memos[\s\S]*foo/, 'category rank, then name');
  assert.match(el('#modApps').html, /class="mod-cat-head"[\s\S]*Media[\s\S]*data-id="gonic"/, 'category headings show where a new app lands');
  assert.match(el('#modCore').html, /mystery[\s\S]*ssh[\s\S]*web/, 'system modules come first');
  exports.setModules({job: {running: false}, core, apps: [
    {id: 'foo', name: 'Foo', kind: 'app', installed: true},
    {id: 'gonic', name: 'Gonic', kind: 'app'}, {id: 'memos', name: 'Memos', kind: 'app'},
    {id: 'ntfy', name: 'Ntfy', kind: 'app'}]});
  exports.draw();
  assert.match(el('#modApps').html, /Installed[\s\S]*data-id="foo"[\s\S]*Media[\s\S]*data-id="gonic"/,
    'installed apps lead the list, category groups follow');
  exports.setModules({job: {running: false}, core, apps});
  el('#modCategory').value = 'media';
  exports.draw();
  assert.match(el('#modApps').html, /data-id="gonic"/);
  assert.doesNotMatch(el('#modApps').html, /data-id="memos"/);
  assert.equal(el('#modCategoryHint').textContent, 'Media · 1 module');
  el('#modCategory').value = '';
  el('#modSearch').value = 'ntf';
  exports.draw();
  assert.match(el('#modApps').html, /data-id="ntfy"/);
  assert.doesNotMatch(el('#modApps').html, /data-id="gonic"/);
  assert.equal(el('#modNoMatches').classList.hidden, true);
  el('#modSearch').value = 'zzz';
  exports.draw();
  assert.equal(el('#modNoMatches').classList.hidden, false);
});

test('settings tabs switch panes, keep one tab in the tab order and support arrow keys', () => {
  const start = script.indexOf('const SETTINGS_TABS');
  const slice = script.slice(start, script.indexOf('async function renderSettings', start));
  const syncStart = script.indexOf('function syncTabHash');
  const syncSlice = script.slice(syncStart, script.indexOf('\nfunction route()', syncStart));
  const tabs = ['server', 'appearance', 'backup', 'recovery'].map(id => ({
    dataset: {settingsTab: id}, attributes: {}, tabIndex: 0,
    setAttribute(k, v) { this.attributes[k] = v; }, focus() { focused = this; },
  }));
  const panes = ['server', 'appearance', 'backup', 'recovery'].map(id => ({
    dataset: {settingsPane: id}, classList: {hidden: false, toggle(k, on) { this.hidden = on; }},
  }));
  let focused = null;
  let hashVal = '#settings/server', hashAssigns = 0, refreshCalls = 0;
  const replaced = [];
  const tabsEl = {focus() {}};
  const noteEl = {textContent: ''};
  const ctx = vm.createContext({
    $$: sel => sel.startsWith('#settingsTabs') ? tabs : panes,
    $: sel => {
      if (sel === '#settingsRouteNote') return noteEl;
      const m = /data-settings-tab="([^"]+)"/.exec(sel);
      return m ? tabs.find(t => t.dataset.settingsTab === m[1]) : tabsEl;
    },
    location: {get hash() { return hashVal; }, set hash(v) { hashAssigns++; hashVal = v; }},
    history: {replaceState(s, t, u) { replaced.push(u); hashVal = u; }},
    tab: 'settings',
    tx: (k, f) => f,
    refresh: () => { refreshCalls++; },
  });
  vm.runInContext(syncSlice + '\n' + slice + '\nthis.exports = {showSettingsTab, current: () => settingsTab};', ctx);
  ctx.exports.showSettingsTab('backup');
  assert.equal(ctx.exports.current(), 'backup');
  assert.equal(tabs.find(t => t.dataset.settingsTab === 'backup').attributes['aria-selected'], 'true');
  assert.equal(tabs.find(t => t.dataset.settingsTab === 'server').attributes['aria-selected'], 'false');
  assert.equal(tabs.find(t => t.dataset.settingsTab === 'backup').tabIndex, 0);
  assert.equal(tabs.find(t => t.dataset.settingsTab === 'server').tabIndex, -1);
  assert.equal(panes.filter(p => !p.classList.hidden).map(p => p.dataset.settingsPane).join(','), 'backup');
  assert.equal(replaced.at(-1), '#settings/backup', 'pane switch syncs #settings/<pane> via replaceState');
  assert.equal(hashAssigns, 0, 'canonical settings path never assigns location.hash');
  tabsEl.onkeydown({key: 'ArrowRight', preventDefault() {}});
  assert.equal(ctx.exports.current(), 'recovery', 'arrow key flows through showSettingsTab');
  assert.equal(replaced.at(-1), '#settings/recovery', 'arrow key syncs the hash via replaceState');
  assert.equal(hashAssigns, 0, 'arrow key never assigns location.hash');
  assert.ok(refreshCalls >= 1, 'arrow key refreshes pane content like the old route() round-trip');
  assert.equal(focused, tabs.find(t => t.dataset.settingsTab === 'recovery'));
  ctx.exports.showSettingsTab('nope');
  assert.equal(ctx.exports.current(), 'server', 'unknown pane falls back to server');
  assert.match(noteEl.textContent, /nope/, 'unknown pane shows the inline route note naming the bogus value');
  assert.match(noteEl.textContent, /server/i, 'the note names the fallback pane');
  assert.equal(replaced.at(-1), '#settings/server', 'fallback syncs the default pane into the hash');
  ctx.exports.showSettingsTab('backup');
  assert.equal(noteEl.textContent, '', 'a known pane clears the route note');
  ctx.exports.showSettingsTab(undefined);
  assert.equal(ctx.exports.current(), 'backup', 'no subpath keeps the in-memory pane');
  ctx.exports.showSettingsTab('');
  assert.equal(ctx.exports.current(), 'backup', 'an empty subpath also keeps the in-memory pane');
});

test('the dock strip shows update, download, backup, cluster and HA state with a coloured dot', async () => {
  const start = script.indexOf('async function refreshDockStrip()');
  const fn = script.slice(start, script.indexOf('\nfunction startDockStrip', start));
  const run = async (data) => {
    const strip = {html: ''};
    const ctx = vm.createContext({
      $: sel => sel === '#dockStrip' ? strip : null,
      setHTML: (node, html) => { node.html = html; },
      esc: s => String(s ?? '').replace(/[&<>"]/g, c => ({'&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;'}[c])),
      bytesText: n => `${Math.round(n / 1048576)} MB`,
      api: async path => {
        if (!(path in data)) throw new Error('offline: ' + path);
        return data[path];
      },
    });
    vm.runInContext(`let dockTicker = null, dockTicks = 0, dockUpdateCache = null, dockHaCache = null;\n${fn}\nthis.refresh = refreshDockStrip;`, ctx);
    await ctx.refresh();
    return strip.html;
  };
  const base = {
    status: {running: true, version: '1.0.8'},
    modules: {apps: [{id: 'grafana', update: {status: 'outdated'}}], job: {running: false}},
  };
  let html = await run({'overview': {status: base.status, modules: base.modules},
    'update': {available: true, latest: {version: '1.0.8'}, state: 'downloading', done: 52428800, total: 104857600},
    'ha': {members: 2, isLeader: true, apps: [{id: 'syncthing'}]},
    'backup/status': {running: true, percent: 42}});
  assert.match(html, /class="dot blink"/);
  assert.match(html, /Update available: Phone Server 1\.0\.8 \+ 1 module/);
  assert.match(html, /50% · 50 MB \/ 100 MB/);
  assert.match(html, /Backup 42%/);
  assert.match(html, /Cluster: 2 online · HA leader/);
  assert.match(html, /v1\.0\.8/);
  html = await run({'overview': {status: {running: true, version: '1.0.8'}, modules: {apps: [], job: {running: false}}},
    'update': {available: false}, 'ha': {members: 1, isLeader: false, apps: []}, 'backup/status': {running: false}});
  assert.match(html, /class="dot running"/);
  assert.match(html, />Up to date</);
  assert.match(html, /Cluster: 1 online · HA off/);
  html = await run({'overview': {status: {running: false, version: '1.0.8'}, modules: {apps: [], job: {running: false}}},
    'update': {available: false}, 'ha': {}, 'backup/status': {running: false}});
  assert.match(html, /class="dot backoff"/);
  assert.match(html, /Server stopped/);
  html = await run({'overview': {status: {running: true, version: '1.0.8'}, modules: {apps: [{id: 'gitea', update: {status: 'error'}}], job: {running: false}}},
    'update': {available: false}, 'ha': {}, 'backup/status': {running: false}});
  assert.match(html, /class="dot backoff"/);
  assert.match(html, /1 update check failed/);
  html = await run({});
  assert.match(html, /Dashboard offline/);
});
test('AI chat sessions migrate the old single conversation', () => {
  const start = script.indexOf('function aiReadSessions()');
  const fn = script.slice(start, script.indexOf('\nfunction aiLoad()', start));
  const data = {'aiChat:': JSON.stringify([
    {role: 'user', content: 'Explain the cluster setup in detail'},
    {role: 'assistant', content: 'A cluster pairs two phones.'},
  ])};
  const ctx = vm.createContext({
    stored: k => data[k] ?? null, tx: (k, fallback) => fallback,
    aiSessionsKey: () => 'aiSessions:', aiKey: () => 'aiChat:',
    aiNewId: () => 's1', aiTitle: s => String(s).trim().slice(0, 60),
  });
  vm.runInContext(`${fn}\nthis.read = aiReadSessions;`, ctx);
  const list = ctx.read();
  assert.equal(list.length, 1);
  assert.equal(list[0].id, 's1');
  assert.match(list[0].title, /^Explain the cluster setup/);
  assert.equal(list[0].msgs.length, 2);
});
test('AI model picker filters the visible models and keeps a valid pick', () => {
  const start = script.indexOf('function aiModelOptions()');
  const fn = script.slice(start, script.indexOf('\nfunction aiWhere()', start));
  const select = {innerHTML: '', value: ''}, filter = {value: ''};
  const ctx = vm.createContext({
    aiState: {s: {models: [
      {id: 'local/qwen', name: 'Qwen 1.5B', local: true, label: 'On this phone'},
      {id: 'openai/gpt-4o', name: 'gpt-4o', local: false, label: 'OpenAI'},
      {id: 'openai/o4-mini', name: 'o4-mini', local: false, label: 'OpenAI'},
    ]}},
    aiCurrent: () => null, stored: () => '', tx: (k, fallback) => fallback,
    esc: s => String(s ?? '').replace(/[&<>"']/g, c => ({'&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;'}[c])),
    $: sel => sel === '#aiModel' ? select : filter,
    setHTML: (el, html) => { const changed = el.innerHTML !== html; el.innerHTML = html; return changed; },
    aiWhere: () => {},
  });
  vm.runInContext(`${fn}\nthis.pick = aiModelOptions;`, ctx);
  ctx.pick();
  assert.match(select.innerHTML, /gpt-4o/);
  assert.match(select.innerHTML, /o4-mini/);
  filter.value = 'gpt';
  ctx.pick();
  assert.match(select.innerHTML, /gpt-4o/);
  assert.doesNotMatch(select.innerHTML, /o4-mini/);
  assert.equal(select.value, 'openai/gpt-4o');
  filter.value = 'nothing-here';
  ctx.pick();
  assert.match(select.innerHTML, /No model matches this filter/);
});
test('AI model manager lists downloads with a Use action for the model that is not running', () => {
  const start = script.indexOf('function renderAiModels(');
  const fn = script.slice(start, script.indexOf('\nconst AI_TASK_FALLBACK', start));
  const nodes = {'#aiStorageInfo': {textContent: ''}, '#aiModelList': {innerHTML: ''}};
  const ctx = vm.createContext({
    aiState: {}, $: sel => nodes[sel],
    setHTML: (el, html) => { el.innerHTML = html; }, bytes: n => `${n} B`, tx: (k, fallback) => fallback,
    esc: s => String(s ?? ''), icon: () => '<svg></svg>',
  });
  vm.runInContext(`${fn}\nthis.render = renderAiModels;`, ctx);
  ctx.render({files: [{file: 'a.gguf', bytes: 10}, {file: 'b.gguf', bytes: 20}], localModel: 'a.gguf', modelsFree: 100});
  assert.match(nodes['#aiStorageInfo'].textContent, /2 models/);
  assert.match(nodes['#aiStorageInfo'].textContent, /100 B free/);
  assert.match(nodes['#aiModelList'].innerHTML, /b\.gguf/);
  assert.match(nodes['#aiModelList'].innerHTML, /data-act="aiUse" data-file="b.gguf"/);
  assert.doesNotMatch(nodes['#aiModelList'].innerHTML, /data-act="aiUse" data-file="a.gguf"/);
  assert.match(nodes['#aiModelList'].innerHTML, /in use/);
});
test('AI routing chain editor renders the saved order and moves entries', () => {
  const start = script.indexOf('const AI_TASK_FALLBACK');
  const fn = script.slice(start, script.indexOf('\nfunction renderAiCloud', start));
  const nodes = {'#aiChainTask': {value: 'chat', options: {length: 0}, onchange: null}, '#aiChainList': {innerHTML: ''}, '#aiChainAdd': {innerHTML: ''}};
  const ctx = vm.createContext({
    aiState: {chain: null, chainDirty: false, chainS: null},
    $: sel => nodes[sel], setHTML: (el, html) => { el.innerHTML = html; },
    esc: s => String(s ?? ''), tx: (k, fallback) => fallback, icon: () => '<svg></svg>',
  });
  vm.runInContext(`${fn}\nthis.render = renderAiChain; this.move = aiChainMove;`, ctx);
  ctx.render({chain: '{"chat":["p/a","p/b"]}', tasks: ['default', 'chat'],
    models: [{id: 'p/a', name: 'A', label: 'P'}, {id: 'p/b', name: 'B', label: 'P'}, {id: 'p/c', name: 'C', label: 'P'}]});
  assert.equal(ctx.aiState.chain.chat.length, 2);
  assert.match(nodes['#aiChainList'].innerHTML, /p\/a/);
  assert.match(nodes['#aiChainList'].innerHTML, /p\/b/);
  assert.match(nodes['#aiChainAdd'].innerHTML, /p\/c/);
  assert.doesNotMatch(nodes['#aiChainAdd'].innerHTML, /p\/a/);
  ctx.move(0, 1);
  assert.equal(JSON.stringify(Array.from(ctx.aiState.chain.chat)), '["p/b","p/a"]');
  assert.equal(ctx.aiState.chainDirty, true);
});
test('MCP tool matrix lists tools and the test console picks an enabled tool', () => {
  const start = script.indexOf('function drawMcpTools()');
  const fn = script.slice(start, script.indexOf('\nfunction drawMcpAudit', start));
  const nodes = {'#mcpTools': {innerHTML: ''}, '#mcpTest': {innerHTML: ''}, '#mcpTestTool': {onchange: null}, '#mcpTestArgs': {value: '', oninput: null}, '#mcpTestOut': {innerHTML: ''}};
  const ctx = vm.createContext({
    mcpx: {s: {rateLimit: 0, tools: [
      {name: 'get_status', title: 'Phone status', write: false, enabled: true, schema: {type: 'object', properties: {}}},
      {name: 'restart_service', title: 'Restart service', write: true, enabled: false, schema: {type: 'object', properties: {name: {type: 'string'}}}},
    ]}, testTool: '', testArgs: '{}', testOut: ''},
    $: sel => nodes[sel], setHTML: (el, html) => { el.innerHTML = html; },
    esc: s => String(s ?? ''), dt: (k, fallback) => fallback,
    switchBtn: (act, on, label, extra = '') => `<button data-act="${act}" ${extra} aria-checked="${!!on}"></button>`,
  });
  vm.runInContext(`${fn}\nthis.draw = drawMcpTools;`, ctx);
  ctx.draw();
  assert.match(nodes['#mcpTools'].innerHTML, /get_status/);
  assert.match(nodes['#mcpTools'].innerHTML, /data-name="restart_service"/);
  assert.match(nodes['#mcpTools'].innerHTML, /aria-checked="false"/);
  assert.match(nodes['#mcpTools'].innerHTML, /mcpRateLimit/);
  assert.equal(ctx.mcpx.testTool, 'get_status');
  assert.match(nodes['#mcpTest'].innerHTML, /get_status/);
  assert.match(nodes['#mcpTest'].innerHTML, /Arguments this tool accepts/);
  assert.equal(nodes['#mcpTestArgs'].value, '{}');
});

test('live audit tail: EventSource primary with Last-Event-ID resumption, long-poll fallback', () => {
  const sse = script.slice(script.indexOf('function mcpAuditLiveSse'), script.indexOf('\n/**\n * Live audit tail, fallback transport'));
  assert.match(sse, /typeof EventSource === 'undefined'/, 'webviews without EventSource use the long-poll loop only');
  assert.match(sse, /new EventSource\(`\$\{apiBase\(\)\}mcp\/audit\/stream\?after=\$\{mcpx\.auditLastId \|\| 0\}&limit=100`\)/,
    'first connect seeds the replay position with ?after= (same-origin cookie auth)');
  assert.match(sse, /es\.onmessage/, 'each SSE event carries one audit entry');
  assert.match(sse, /JSON\.parse\(ev\.data\)/);
  assert.match(sse, /ev\.lastEventId/, 'the last event id tracks resumption across reconnects');
  assert.match(sse, /es\.onerror/);
  assert.match(sse, /readyState === 2/, 'a stream the browser will not retry (CLOSED) falls back at once');
  assert.match(sse, /mcpAuditLiveLoop\(gen\)/, 'SSE failure hands over to the long-poll loop');
  const start = script.slice(script.indexOf('function startMcpAuditLive'), script.indexOf('\nfunction drawMcpAudit'));
  assert.match(start, /mcpAuditLiveSse\(gen\)/, 'start tries the event stream first');
  assert.match(start, /mcpAuditLiveLoop\(gen\)/, 'start falls back to long-poll when SSE is unavailable');
  const stopStart = script.indexOf('function stopMcpAuditLive');
  const stop = script.slice(stopStart, script.indexOf('function mcpAuditIngest', stopStart));
  assert.match(stop, /auditSource\.close\(\)/, 'stop closes the EventSource (tab leave / route change / logout all land here)');
  assert.ok(script.includes('mcp/audit/stream?after=${mcpx.auditLastId || 0}&wait=25&limit=100'), 'the long-poll fallback loop stays wired');
});

test('live audit ingest dedupes by id, caps at 200 and redraws only on the audit tab', () => {
  const fn = script.slice(script.indexOf('function mcpAuditIngest'), script.indexOf('\n/**\n * Live audit tail, primary transport'));
  assert.ok(fn.length > 100, 'ingest helper found');
  let draws = 0;
  const ctx = vm.createContext({mcpx: {audit: [{id: 3, tool: 'c'}, {id: 2, tool: 'b'}], auditLastId: 3},
    mcpSubTab: 'audit', drawMcpAudit: () => { draws++; }});
  vm.runInContext(fn + '\nthis.ingest = mcpAuditIngest;', ctx);
  ctx.ingest([{id: 3, tool: 'c'}, {id: 4, tool: 'd'}, {id: 5, tool: 'e'}]);
  assert.equal(JSON.stringify(Array.from(ctx.mcpx.audit, a => a.id)), '[5,4,3,2]', 'replayed ids are deduped, newest first');
  assert.equal(ctx.mcpx.auditLastId, 5);
  assert.equal(draws, 1);
  ctx.ingest([{id: 5, tool: 'e'}]);
  assert.equal(JSON.stringify(Array.from(ctx.mcpx.audit, a => a.id)), '[5,4,3,2]', 'a reconnect replay adds nothing');
  assert.equal(draws, 1, 'no change, no redraw');
  ctx.mcpSubTab = 'server';
  ctx.ingest([{id: 6, tool: 'f'}]);
  assert.equal(ctx.mcpx.audit[0].id, 6);
  assert.equal(draws, 1, 'entries still land off-tab but are not drawn');
  ctx.ingest(Array.from({length: 300}, (_, i) => ({id: 100 + i})));
  assert.equal(ctx.mcpx.audit.length, 200, 'the list is capped');
  assert.equal(ctx.mcpx.auditLastId, 399);
});

// ---- Wave 7: deferred i18n self-init applies the saved language (append-only) ----
test('wave7: the deferred i18n catalogue self-inits and resolves the saved language', () => {
  const i18n = fs.readFileSync('app/src/main/assets/dashboard-i18n.js', 'utf8');
  assert.match(i18n, /document\.readyState === 'loading'/, 'deferred load self-inits on DOMContentLoaded');
  assert.match(i18n, /init\(\); translatePage\(\);/, 'self-init applies translations, not just lang/dir');
  assert.match(i18n, /toLowerCase\(\) === 'pt-br'/, 'init normalization matches the early head script for pt-BR');
  // The login/boot wiring stays: showApp still (re)populates the selector and translates.
  assert.match(html, /initLanguageSelector\?\.\(\)/);
  assert.match(html, /translatePage\?\.\(\)/);

  const load = ({stored, nav, readyState}) => {
    const documentElement = {}, listeners = {}, writes = {};
    const context = vm.createContext({
      window: {},
      document: {
        documentElement, readyState,
        addEventListener: (name, handler) => { listeners[name] = handler; },
        dispatchEvent: () => true,
        querySelectorAll: () => [],
        getElementById: () => null,
      },
      localStorage: {getItem: k => (k in stored ? stored[k] : null), setItem: (k, v) => { writes[k] = v; }},
      navigator: {language: nav},
      CustomEvent: class { constructor(type, opts) { this.type = type; this.detail = opts && opts.detail; } },
    });
    vm.runInContext(i18n, context);
    return {context, documentElement, listeners, writes};
  };

  // Deferred (readyState interactive/complete): applies immediately on load.
  const saved = load({stored: {'hd.lang': 'ar'}, nav: 'en-US', readyState: 'complete'});
  assert.equal(saved.context.window.DashboardI18n.currentLang(), 'ar', 'saved Arabic from hd.lang resolves');
  assert.equal(saved.documentElement.lang, 'ar');
  assert.equal(saved.documentElement.dir, 'rtl');
  assert.equal(saved.context.window.DashboardI18n.t('nav.overview'), saved.context.window.DashboardI18n.catalogs.ar['nav.overview'],
    'translations come from the resolved catalogue');
  assert.notEqual(saved.context.window.DashboardI18n.t('nav.overview'), 'Overview');
  assert.equal(saved.writes['ps.lang'], 'ar', 'resolution is remembered as before');

  // Still parsing: waits for DOMContentLoaded, then applies the same way.
  const pending = load({stored: {'ps.lang': 'pt-BR'}, nav: 'en-US', readyState: 'loading'});
  assert.equal(pending.context.window.DashboardI18n.currentLang(), 'en', 'nothing applied before DOMContentLoaded');
  assert.equal(typeof pending.listeners.DOMContentLoaded, 'function', 'a DOMContentLoaded handler is registered');
  pending.listeners.DOMContentLoaded();
  assert.equal(pending.context.window.DashboardI18n.currentLang(), 'pt-BR');
  assert.equal(pending.documentElement.dir, 'ltr');

  // Navigator pt-BR (canonical case) resolves to the pt-BR catalogue, not English.
  const navPt = load({stored: {}, nav: 'pt-BR', readyState: 'complete'});
  assert.equal(navPt.context.window.DashboardI18n.currentLang(), 'pt-BR');
});

test('wave12: 60-second simulated run counts requests per surface and stays quiet hidden/editing', async () => {
  // Acceptance proxy for the Playwright 60 s harness (visual-check scenario is
  // specified in the wave report): drive the real Polls slice with a fake clock
  // at the real cadences and count firings per surface.
  const pollsAt = script.indexOf('const Polls =');
  const slice = script.slice(pollsAt, script.indexOf('\nconst apiInflight', pollsAt));
  assert.ok(pollsAt > 0 && slice.includes('register(name, ms, fn'), 'Polls slice found');
  const doc = {hidden: false, activeElement: null, addEventListener() {}};
  const ctx = vm.createContext({document: doc, setTimeout: () => 1, clearTimeout() {}});
  const helper = script.slice(script.indexOf('function focusPath'), pollsAt);
  vm.runInContext(helper + slice + '\nthis.Polls = Polls;', ctx);
  const counts = {page: 0, inspector: 0, dock: 0, cluster: 0, clocks: 0, jobFast: 0};
  let busy = false;
  ctx.Polls.register('page', () => busy ? 1500 : 5000, () => { counts.page++; }, {exempt: () => busy});
  ctx.Polls.register('inspector', 8000, () => { counts.inspector++; });
  ctx.Polls.register('dock', 10000, () => { counts.dock++; });
  ctx.Polls.register('cluster-list', 30000, () => { counts.cluster++; });
  ctx.Polls.register('clocks', 1000, () => { counts.clocks++; }, {editAware: false, when: () => false});
  ctx.Polls.register('job-fast', 1500, () => { counts.jobFast++; }, {exempt: true});
  const flush = async () => { for (let i = 0; i < 4; i++) await Promise.resolve(); };
  const base = Date.now();
  const drive = async (fromMs, toMs) => {
    for (let t = fromMs; t <= toMs; t += 250) { ctx.Polls.tick(base + t); await flush(); }
  };
  await drive(250, 60000);
  assert.deepEqual(counts, {page: 12, inspector: 7, dock: 6, cluster: 2, clocks: 0, jobFast: 40},
    '60 s visible: one plan per surface at its cadence, gated clocks stay off');
  const total60 = Object.values(counts).reduce((a, b) => a + b, 0);
  assert.equal(total60, 67, 'declared 60 s request cap for this surface mix');

  const beforeHidden = {...counts};
  doc.hidden = true;
  await drive(60250, 120000);
  for (const k of ['page', 'inspector', 'dock', 'cluster', 'clocks'])
    assert.equal(counts[k], beforeHidden[k], `${k} makes zero requests while hidden`);
  assert.equal(counts.jobFast, beforeHidden.jobFast + 40, 'exempt job fast path keeps its 1.5 s cadence hidden');
  assert.equal(counts.page, beforeHidden.page, 'page poll stays quiet hidden while no job runs');

  doc.hidden = false;
  doc.activeElement = {tagName: 'TEXTAREA', closest: () => ({})};
  const beforeEdit = {...counts};
  await drive(120250, 150000);
  for (const k of ['page', 'inspector', 'dock', 'cluster', 'clocks'])
    assert.equal(counts[k], beforeEdit[k], `${k} makes zero requests while editing`);
  doc.activeElement = null;
});
