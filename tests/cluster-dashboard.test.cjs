// Run with node --test tests/cluster-dashboard.test.cjs (no dependencies).
const {test} = require('node:test');
const assert = require('node:assert/strict');
const vm = require('node:vm');
const fs = require('node:fs');
const html = fs.readFileSync('app/src/main/assets/dashboard.html', 'utf8');
const full = html.split('<script>')[2].split('</script>')[0];
const script = full.slice(full.indexOf('const $ ='), full.indexOf('// ---- Dialogs'));

function setup(hostname = 'phone.local') {
  const requests = [];
  const context = vm.createContext({
    document: {querySelector: () => null, querySelectorAll: () => []},
    location: {hostname, protocol: 'http:'},
    fetch: async (path, options) => { requests.push({path, options}); return {status: 200, ok: true, json: async () => ({})}; },
    showLogin() {},
  });
  vm.runInContext(script, context);
  return {requests, run: s => vm.runInContext(s, context)};
}

test('without a selected phone, everything goes to this phone', async () => {
  const t = setup();
  await t.run("api('modules')");
  assert.equal(t.requests[0].path, '/api/modules');
  assert.equal(t.run("appUrl(8096)"), 'http://phone.local:8096');
});

test('a selected phone gets every call, except logins and the cluster itself', async () => {
  const t = setup();
  t.run("cluster = {members: [{id: 'a1b2c3d4e5f60718', address: '192.168.1.31'}]}; node = 'a1b2c3d4e5f60718'");
  await t.run("api('files/media?path=x')");
  await t.run("api('cluster', {local: true})");
  await t.run("api('login', {method: 'POST', body: {}})");
  await t.run("api('logout', {method: 'POST'})");
  assert.deepEqual(t.requests.map(r => r.path), [
    '/api/nodes/a1b2c3d4e5f60718/files/media?path=x', '/api/cluster', '/api/login', '/api/logout']);
  // Its apps open on its own address, over plain HTTP like the phone serves them.
  assert.equal(t.run("appUrl(8096)"), 'http://192.168.1.31:8096');
  assert.equal(t.run("hostFor()"), '192.168.1.31');
});

test('phone ids are encoded into the forwarding path', async () => {
  const t = setup();
  t.run("node = '../x?y'");
  await t.run("api('status')");
  assert.equal(t.requests[0].path, '/api/nodes/..%2Fx%3Fy/status');
});

test('IPv6 addresses are bracketed in app links', () => {
  const t = setup();
  t.run("cluster = {members: [{id: 'n', address: 'fe80::1'}]}; node = 'n'");
  assert.equal(t.run("appUrl(8080)"), 'http://[fe80::1]:8080');
});

// --- Professional HA cluster dashboard -------------------------------------------------------
const i18n = fs.readFileSync('app/src/main/assets/dashboard-i18n.js', 'utf8');
const {createMockServer} = require('./dashboard-mock/server.cjs');

async function withMock(t, run) {
  const server = createMockServer({log: () => {}});
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  t.after(() => { server.closeAllConnections(); server.close(); });
  return run(`http://127.0.0.1:${server.address().port}`);
}

test('device cards expose identity, presence, heartbeat age, round-trip time, version and health', () => {
  const start = html.indexOf('function deviceCard(');
  const card = html.slice(start, html.indexOf('\n}\n', start));
  assert.match(card, /data-member=/);
  assert.match(card, /data-device=/);
  assert.match(card, /data-state=/);
  for (const key of ['ha.fact.health', 'ha.fact.heartbeat', 'ha.fact.rtt', 'ha.fact.version'])
    assert.ok(card.includes(key), `device card shows ${key}`);
  assert.match(html, /function healthState\(m, c, hb\)/);
});

test('the cluster page shows quorum and witness state', () => {
  assert.match(html, /id="clConsensus"/);
  assert.match(html, /function consensusPanel\(c, s\)/);
  for (const key of ['ha.consensus.quorum', 'ha.consensus.leader', 'ha.consensus.witness'])
    assert.ok(html.includes(key), `consensus panel shows ${key}`);
});

test('each HA app shows owner, term, sync state and RPO', () => {
  const start = html.indexOf('const appCard = a =>');
  const card = html.slice(start, html.indexOf('\n  };\n', start));
  assert.match(card, /ha\.app\.owner/);
  assert.match(card, /ha\.app\.termLabel/);
  assert.match(card, /ha\.app\.syncLabel/);
  assert.match(card, /ha\.app\.rpoLabel/);
  assert.match(card, /syncLabel\(h\?\.sync\)/);
  assert.match(card, /rpoText\(h\?\.rpo\)/);
});

test('the cluster page offers Sync, Migrate, Fail over and Rollback', () => {
  for (const act of ['haSync', 'haMigrate', 'haFailover', 'haRollback'])
    assert.ok(html.includes(`data-act="${act}"`), `${act} button exists`);
  assert.match(html, /async haRollback\(b\)/);
  assert.match(html, /rollback: 1/);
});

test('a live lease and failover timeline is rendered', () => {
  assert.match(html, /id="clTimelineBox"/);
  assert.match(html, /function renderClusterTimeline\(s\)/);
  for (const key of ['ha.timeline.title', 'ha.timeline.promote', 'ha.timeline.failover', 'ha.timeline.rollback'])
    assert.ok(html.includes(key), `timeline uses ${key}`);
  assert.match(html, /s\?\.timeline/);
});

test('the cluster network tools sit on the same page', () => {
  assert.match(html, /id="clNetBox"/);
  assert.match(html, /function renderClusterNetwork\(c\)/);
  assert.match(html, /data-act="clNetRun"/);
  for (const key of ['ha.net.ping', 'ha.net.traceroute', 'ha.net.speed', 'ha.net.reach'])
    assert.ok(html.includes(key), `network tools include ${key}`);
});

test('the new cluster copy is translated in every catalogue', () => {
  for (const key of [
    'ha.fact.health', 'ha.fact.heartbeat', 'ha.fact.rtt', 'ha.fact.version',
    'ha.consensus.quorum', 'ha.consensus.witness', 'ha.timeline.title', 'ha.timeline.rollback',
    'ha.app.syncLabel', 'ha.app.rpoLabel', 'ha.app.rollback', 'ha.net.title', 'ha.net.ping', 'ha.net.reach'
  ]) {
    const hits = i18n.split(`'${key}':`).length - 1;
    assert.equal(hits, 3, `${key} must exist in en, ar and pt-BR`);
  }
});

test('GET /api/ha carries sync, RPO, witness and the timeline', async t => {
  await withMock(t, async base => {
    // Turn on one HA app so the status carries per-app sync and RPO facts.
    await fetch(base + '/api/ha', {method: 'POST', headers: {Authorization: 'Bearer demo', 'Content-Type': 'application/json'},
      body: JSON.stringify({id: 'jellyfin', on: true})});
    const res = await fetch(base + '/api/ha', {headers: {Authorization: 'Bearer demo'}});
    assert.equal(res.status, 200);
    const body = await res.json();
    assert.ok(Array.isArray(body.timeline) && body.timeline.length >= 1, 'timeline is exposed');
    assert.ok('witness' in body && 'witnessPhone' in body, 'witness state is exposed');
    const app = body.apps[0];
    assert.ok(app, 'at least one HA app');
    for (const f of ['sync', 'rpo', 'lastSync', 'snapshotSize'])
      assert.ok(f in app, `app exposes ${f}`);
  });
});

test('POST /api/ha rollback is accepted and lands in the timeline', async t => {
  await withMock(t, async base => {
    const res = await fetch(base + '/api/ha', {
      method: 'POST', headers: {Authorization: 'Bearer demo', 'Content-Type': 'application/json'},
      body: JSON.stringify({id: 'jellyfin', rollback: 1}),
    });
    assert.equal(res.status, 200);
    const body = await res.json();
    assert.ok(body.apps, 'rollback returns the status payload');
    assert.equal(body.timeline[0].kind, 'rollback');
  });
});

// --- Control center (1.0.46): the allowlisted quick-action catalog drives the UI ------------------
test('control center: catalog fills the selects, exec targets self or a peer, non-low risk asks first', async () => {
  const helpers = full.slice(full.indexOf('let clCmds = null;'), full.indexOf('async function renderCluster()'));
  const acts = full.slice(full.indexOf('  clCtlPreview() {'), full.indexOf('  pairAnswer:'));
  assert.ok(helpers.includes('function renderControlCenter(') && acts.includes('clCtlRun()'), 'slices must contain the control-center code');
  const els = {};
  const mk = id => els[id] ||= {id, value: '', options: [], innerHTML: '', textContent: ''};
  const requests = [];
  let asked = null;
  const catalog = {categories: ['system', 'device'], actions: [
    {id: 'status', category: 'system', risk: 'low', elevated: false, dryRun: 'GET /api/status'},
    {id: 'reboot', category: 'device', risk: 'high', elevated: true, dryRun: 'shizuku shell: svc power reboot (timeout 15s)'},
  ]};
  const context = vm.createContext({
    $: sel => mk(sel.slice(2)),
    esc: s => String(s), dt: (k, f) => f, clip: s => s, icon: () => '',
    api: async (path, opts = {}) => { requests.push({path, opts}); return path === 'cluster/commands' ? catalog : {ok: true, result: {ran: 'ok'}}; },
    setHTML: (el, html) => { el.innerHTML = html; el.options = [...String(html).matchAll(/<option value="([^"]*)"/g)].map(m => ({value: m[1]})); },
    nodeLabel: (id, name) => name,
    ask: async q => { asked = q; return {checks: [], value: ''}; },
    toast() {}, renderCluster() {},
    cluster: {self: {id: 'self', name: 'Pixel'}, members: [{id: 'm1', name: 'Kitchen', online: true}]},
  });
  vm.runInContext(helpers + '\nconst ACT = {\n' + acts + '\n};', context);
  await vm.runInContext('renderControlCenter(cluster)', context);
  assert.deepEqual(vm.runInContext("$('#clCtlTarget').options.map(o => o.value)", context), ['', 'm1']);
  assert.deepEqual(vm.runInContext("$('#clCtlAction').options.map(o => o.value)", context), ['status', 'reboot']);
  // Low risk on this phone: no confirmation, one loopback POST with the catalog id only.
  vm.runInContext("$('#clCtlAction').value = 'status'; $('#clCtlTarget').value = '';", context);
  await vm.runInContext('ACT.clCtlRun()', context);
  assert.equal(asked, null, 'low-risk actions skip the confirmation');
  assert.equal(requests.at(-1).path, 'cluster/exec');
  assert.equal(requests.at(-1).opts.local, true);
  assert.deepEqual(JSON.parse(JSON.stringify(requests.at(-1).opts.body)), {action: 'status', target: 'self'});
  // High risk on a peer: confirmation with danger styling, then the nodes proxy path.
  vm.runInContext("$('#clCtlAction').value = 'reboot'; $('#clCtlTarget').value = 'm1'; updateClCtlHint();", context);
  await vm.runInContext('ACT.clCtlRun()', context);
  assert.equal(asked.danger, true);
  assert.match(asked.text, /svc power reboot/);
  assert.equal(requests.at(-1).path, 'cluster/exec');
  assert.equal(requests.at(-1).opts.at, 'm1');
  assert.deepEqual(JSON.parse(JSON.stringify(requests.at(-1).opts.body)), {action: 'reboot'});
  // The hint names the dry run, the target and the elevation requirement.
  assert.match(vm.runInContext("$('#clCtlHint').textContent", context), /svc power reboot/);
  assert.match(vm.runInContext("$('#clCtlHint').textContent", context), /Kitchen/);
});
