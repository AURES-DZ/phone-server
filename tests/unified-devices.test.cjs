'use strict';
// REQ-20261220-004 (second half): one responsive devices presentation. The dashboard must
// have exactly one devices list implementation, one data source (GET /api/cluster: self +
// members + nearby), identity name+id, item16 presence/last-seen, modules summary, a
// battery/storage snapshot, and the control actions. The old separate lists (cluster member
// grid, this-phone card, nearby list, network devices table) are gone; old hashes redirect.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const {createMockServer} = require('./dashboard-mock/server.cjs');

const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');
const html = read('app/src/main/assets/dashboard.html');
const i18n = read('app/src/main/assets/dashboard-i18n.js');
const css = read('app/src/main/assets/dashboard.css');
const start = html.indexOf('/** One normalised device list');
const end = html.indexOf('function nearbyPaint', start);
const deviceJs = html.slice(start, end);

test('exactly one devices list implementation and no legacy duplicate lists', () => {
  assert.ok(start > 0 && end > start, 'the shared devices functions are present');
  assert.equal((html.match(/id="devicesList"/g) || []).length, 1, 'one list container');
  assert.equal((html.match(/function renderDevices\(/g) || []).length, 1, 'one list renderer');
  assert.equal((html.match(/function deviceCard\(/g) || []).length, 1, 'one card renderer');
  for (const legacy of ['id="clMembers"', 'id="clSelf"', 'id="netDevices"', 'id="nbFound"', 'memberCard('])
    assert.ok(!html.includes(legacy), `legacy duplicate list removed: ${legacy}`);
  assert.ok(html.includes('<section data-view="devices"'), 'the unified devices page owns the list');
  assert.ok(html.includes('data-view="cluster"') && html.includes('data-tab="cluster"'), 'Cluster has its own live dashboard view');
  const nav = html.match(/<nav class="nav"[\s\S]*?<\/nav>/)[0];
  assert.equal((nav.match(/data-tab="devices"/g) || []).length, 1, 'one nav entry');
  assert.match(html, /<section data-view="cluster"/, 'Cluster has its own live dashboard view');
  assert.match(html, /'phones': 'devices'/, 'old #phones deep links redirect');
});

test('the one component is fed only by the cluster API and uses item16 presence', () => {
  assert.match(deviceJs, /function clusterDeviceList\(c = cluster, includeNearby = false\)/);
  assert.match(deviceJs, /c\?\.self/);
  assert.match(deviceJs, /c\?\.members/);
  assert.match(deviceJs, /c\?\.discovered/);
  assert.match(deviceJs, /d\.lastSeenAgeMs != null \? Date\.now\(\) - d\.lastSeenAgeMs/);
  assert.match(deviceJs, /function renderDevices\(c = null, ha = undefined\)/);
  assert.match(deviceJs, /loadCluster\(\)/);
  assert.doesNotMatch(deviceJs, /api\('network'|api\('modules'/, 'no second data source');
  for (const key of ['devices.self', 'devices.online', 'devices.offline', 'devices.modules', 'devices.battery', 'devices.storage',
    'devices.openDashboard', 'devices.notifications', 'devices.callLog', 'devices.messages', 'devices.call'])
    assert.ok(deviceJs.includes(key), `card uses ${key}`);
  for (const kind of ['notifications', 'calllog', 'messages', 'call'])
    assert.match(deviceJs, new RegExp(`devControl[^\\n]*data-kind="\\$\\{kind\\}"|control\\('${kind}'`), `card action ${kind}`);
});

function context() {
  const box = {innerHTML: ''};
  const ctx = vm.createContext({
    cluster: null,
    dt: (k, f) => f, esc: s => String(s).replaceAll('&', '&amp;').replaceAll('<', '&lt;').replaceAll('>', '&gt;').replaceAll('"', '&quot;'),
    icon: () => '', gb: mb => (mb / 1024).toFixed(1), pct: (a, b) => Math.round(a / b * 100),
    ago: sec => `${Math.round(sec / 60)} min`, healthState: (m) => ({label: m.online === false ? 'Down' : 'Online'}),
    $: sel => sel === '#devicesList' ? box : null, setHTML: (el, content) => { el.innerHTML = content; },
    api: async () => ({}), loadCluster: async () => ctx.cluster,
  });
  vm.runInContext(deviceJs + '\nthis.deviceCard = deviceCard; this.clusterDeviceList = clusterDeviceList; this.renderDevices = renderDevices;', ctx);
  return {ctx, box};
}

test('a card carries identity, presence, modules, battery/storage and the actions', async () => {
  const {ctx} = context();
  const selfStatus = {battery: 82, storageFreeMb: 93_760, ramTotalMb: 11_811, ramFreeMb: 7_500, version: '1.0.55'};
  const memberStatus = {battery: 64, storageFreeMb: 140_200, ramTotalMb: 7_680, ramFreeMb: 4_000, version: '1.0.55'};
  ctx.cluster = {self: {id: 'p7c1e0a2b9d4', name: 'Pixel 8 Pro', model: 'Google Pixel 8 Pro', fingerprint: 'abcdef0123456789', status: selfStatus, modules: {running: 5, installed: 9}},
    members: [
      {id: 'q3f8d2c6e1a7', name: 'Den phone', model: 'Samsung', address: '192.168.1.31', online: true, lastSeen: Date.now(), lastSeenAgeMs: 0, fingerprint: '1111222233334444', status: memberStatus, modules: {running: 3, installed: 6}},
      {id: 'r9b4a7e3c2f5', name: '<script>cam</script>', model: 'Xiaomi', address: '192.168.1.44', online: false, lastSeen: Date.now() - 120_000, lastSeenAgeMs: 120_000, fingerprint: '9999000011112222', status: null, modules: null},
    ], discovered: [{name: 'Kitchen', address: '192.168.1.52', port: 8801, fingerprint: 'aaaaaaaaaaaaaaaa'}]};
  const cards = ctx.clusterDeviceList(ctx.cluster, true);
  assert.equal(cards.length, 4, 'self + two members + one nearby');
  const self = ctx.deviceCard(cards[0], {lastSeen: Date.now(), rttMs: 0}, 'p7c1e0a2b9d4');
  assert.match(self, /Pixel 8 Pro/);
  assert.match(self, /p7c1e0a2/, 'short id is shown');
  assert.match(self, /data-self="1"/);
  assert.match(self, /data-role="leader"/, 'the elected leader is labelled');
  assert.match(self, /Leader/);
  assert.match(self, /82%/, 'battery snapshot');
  assert.match(self, /93,?760|91\.6 GB/, 'storage snapshot');
  assert.match(self, /5 running · 9 installed/, 'modules summary');
  assert.match(self, /CPU/, 'live CPU value is shown');
  assert.match(self, /Notifications/, 'per-device notification count is shown');
  assert.match(self, /Active job/, 'per-device job summary is shown');
  for (const kind of ['notifications', 'calllog', 'messages', 'call']) assert.match(self, new RegExp(`data-kind="${kind}"`));
  assert.match(self, /data-act="devOpen" data-kind="modules"/);
  const online = ctx.deviceCard(cards[1], {lastSeen: Date.now(), rttMs: 50});
  assert.match(online, /data-state="online"/);
  assert.match(online, /3 running · 6 installed/);
  assert.doesNotMatch(online, /disabled title="This phone is offline/);
  const offline = ctx.deviceCard(cards[2], {lastSeen: Date.now() - 120_000, online: false});
  assert.match(offline, /data-state="down"/);
  assert.match(offline, /Offline/);
  assert.match(offline, /2 min/, 'last seen age is shown');
  assert.match(offline, /disabled title="This phone is offline\."/, 'controls are disabled with the reason');
  assert.match(offline, /&lt;script&gt;cam&lt;\/script&gt;/, 'untrusted names are escaped');
  const nearby = ctx.deviceCard(cards[3], {});
  assert.match(nearby, /data-nearby="1"/);
  assert.match(nearby, /data-act="pairNearby"/);
});

test('renderDevices paints the one list from the cluster payload', async () => {
  const {ctx, box} = context();
  ctx.cluster = {self: {id: 'p7c1e0a2b9d4', name: 'Pixel', status: null}, members: [{id: 'q3', name: 'Den', online: true, status: null}], discovered: [{name: 'Kitchen', address: '192.168.1.52'}]};
  await ctx.renderDevices(ctx.cluster, {memberHealth: [{id: 'q3', online: true, lastSeen: Date.now(), rttMs: 12}]});
  assert.match(box.innerHTML, /Pixel/); assert.match(box.innerHTML, /Den/); assert.match(box.innerHTML, /Kitchen/);
  assert.equal((box.innerHTML.match(/class="card mod member device-card/g) || []).length, 3, 'one card per device');
});

test('the mock cluster payload is the single source and carries the card fields', async t => {
  const server = createMockServer({log: () => {}});
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  t.after(() => { server.closeAllConnections(); server.close(); });
  const res = await fetch(`http://127.0.0.1:${server.address().port}/api/cluster`, {headers: {Authorization: 'Bearer demo'}});
  assert.equal(res.status, 200);
  const body = await res.json();
  assert.ok(body.self.status && body.self.status.modules, 'self carries a live status/modules summary');
  assert.ok(body.self.modules && 'running' in body.self.modules);
  assert.equal(body.self.online, true);
  const online = body.members.find(m => m.online);
  const offline = body.members.find(m => !m.online);
  assert.ok(online && online.status && online.modules && online.fingerprint && online.lastSeen != null, 'online member carries identity, presence, modules and status');
  assert.ok(online.status.job && 'running' in online.status.job, 'status carries the active job summary');
  assert.ok(online.status.notifications && 'count' in online.status.notifications, 'status carries the notification count');
  assert.ok(online.lastSeenAgeMs != null && online.lastSeenAgeMs >= 0);
  assert.ok(offline && offline.status === null && offline.lastSeenAgeMs > 0, 'offline member carries last-seen age');
});

test('devices i18n keys exist in en, ar and pt-BR; CSS is responsive without horizontal scroll', () => {
  for (const key of ['devices.title', 'devices.sub', 'devices.self', 'devices.online', 'devices.offline', 'devices.nearby',
    'devices.lastSeen', 'devices.neverSeen', 'devices.modules', 'devices.battery', 'devices.storage', 'devices.openDashboard',
    'devices.notifications', 'devices.callLog', 'devices.messages', 'devices.call', 'devices.offlineReason', 'devices.pair',
    'devices.nearbyHint', 'devices.openDevices', 'devices.scanCount', 'devices.noScan', 'network.scanTitle'])
    assert.equal(i18n.split(`'${key}'`).length - 1, 3, `${key} present in en/ar/pt`);
  assert.match(css, /\.devices-list \{[^}]*grid-template-columns: repeat\(auto-fill, minmax\(min\(320px, 100%\), 1fr\)\)/);
  assert.match(css, /\.device-card \{[^}]*min-width: 0[^}]*overflow-wrap: anywhere/);
  assert.match(css, /\.device-card \.device-acts \{[^}]*flex-wrap: wrap/);
  assert.match(css, /@media \(max-width: 420px\) \{\s*\.devices-list \{ grid-template-columns: minmax\(0, 1fr\); \}/);
});
