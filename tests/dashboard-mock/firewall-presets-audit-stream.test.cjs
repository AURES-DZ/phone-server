'use strict';
// Parity for the native firewall-preset endpoints and the live audit stream:
// GET /api/firewall/presets, POST /api/firewall/presets/apply, GET /api/mcp/audit/stream.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const {createMockServer} = require('./server.cjs');
async function mock(t) {
  const server = createMockServer({log() {}, delayMs: 10, jobStepMs: 1});
  await new Promise(r => server.listen(0, '127.0.0.1', r)); t.after(() => { server.closeAllConnections(); server.close(); });
  const base = `http://127.0.0.1:${server.address().port}`;
  const call = async (route, method = 'GET', body, raw) => { const res = await fetch(base + '/api/' + route, {method, headers: {Authorization: 'Bearer demo', ...(raw ? {'Content-Type': 'application/octet-stream'} : body === undefined ? {} : {'Content-Type': 'application/json'})}, body: raw || (body === undefined ? undefined : JSON.stringify(body))}); return {status: res.status, data: await res.json()}; };
  call.base = base; return call;
}
const cidrs = rules => rules.map(r => r.cidr);

test('mock: firewall preset catalog, active detection and apply', async t => {
  const r = await mock(t);
  const list = (await r('firewall/presets')).data;
  assert.deepEqual(list.presets.map(p => p.id), ['lockdown', 'home', 'tailnet-only', 'home-tailnet', 'custom']);
  assert.equal(list.active, 'custom'); // the seeded manual rules match no fixed preset
  assert.equal(list.you, '192.168.1.23');
  assert.deepEqual(list.presets.find(p => p.id === 'custom').rules, (await r('firewall')).data.rules);
  assert.ok(list.presets.find(p => p.id === 'custom').active);
  assert.deepEqual(cidrs(list.presets.find(p => p.id === 'lockdown').rules), ['0.0.0.0/0', '::/0']);
  assert.deepEqual(cidrs(list.presets.find(p => p.id === 'home').rules), ['10.0.0.0/8', '172.16.0.0/12', '192.168.0.0/16']);
  assert.deepEqual(cidrs(list.presets.find(p => p.id === 'tailnet-only').rules), ['100.64.0.0/10']);
  // No preset opens public exposure by default.
  for (const p of list.presets.filter(p => p.id !== 'custom'))
    assert.ok(!p.rules.some(rule => rule.action === 'allow' && (rule.cidr === '0.0.0.0/0' || rule.cidr === '::/0')), p.id);

  const home = await r('firewall/presets/apply', 'POST', {name: 'home'});
  assert.equal(home.status, 200);
  assert.equal(home.data.applied, 'home');
  assert.equal(home.data.active, 'home');
  assert.deepEqual(cidrs(home.data.rules), ['10.0.0.0/8', '172.16.0.0/12', '192.168.0.0/16']);
  const after = (await r('firewall/presets')).data;
  assert.equal(after.active, 'home');
  assert.ok(after.presets.find(p => p.id === 'home').active);

  // Lockout refusal mirrors the phone: tailnet-only and lockdown would block the mock's own address.
  assert.equal((await r('firewall/presets/apply', 'POST', {name: 'tailnet-only'})).status, 409);
  assert.equal((await r('firewall/presets/apply', 'POST', {name: 'lockdown'})).status, 409);
  assert.deepEqual(cidrs((await r('firewall')).data.rules), cidrs(home.data.rules));

  // The {id} alias works, validation matches the phone's messages, and custom changes nothing.
  const both = await r('firewall/presets/apply', 'POST', {id: 'home-tailnet'});
  assert.equal(both.status, 200);
  assert.ok(cidrs(both.data.rules).includes('100.64.0.0/10'));
  assert.equal((await r('firewall/presets/apply', 'POST', {})).status, 400);
  const unknown = await r('firewall/presets/apply', 'POST', {name: 'open'});
  assert.equal(unknown.status, 400);
  assert.match(unknown.data.error, /Unknown preset "open"; use lockdown, home, tailnet-only, home-tailnet, custom/);
  const before = (await r('firewall')).data.rules;
  const custom = await r('firewall/presets/apply', 'POST', {name: ' CUSTOM '});
  assert.equal(custom.status, 200);
  assert.equal(custom.data.applied, 'custom');
  assert.deepEqual(custom.data.rules, before);
});

test('mock: audit stream long-poll returns chained entries after an id', async t => {
  const r = await mock(t);
  const all = await r('mcp/audit/stream?wait=0&after=0');
  assert.equal(all.status, 200);
  assert.ok(all.data.entries.length >= 5);
  assert.equal(all.data.after, 0);
  assert.equal(all.data.next, all.data.entries.at(-1).id);
  const first = all.data.entries[0];
  assert.equal(first.id, 1);
  assert.equal(typeof first.at, 'number');
  assert.equal(first.actor, first.client);
  assert.equal(first.action, first.tool);
  assert.equal(first.hash.length, 64);
  assert.equal(first.prevHash.length, 64);

  const page = await r('mcp/audit/stream?wait=0&after=1&limit=2');
  assert.deepEqual(page.data.entries.map(e => e.id), [2, 3]);
  const none = await r('mcp/audit/stream?wait=0&after=' + all.data.next);
  assert.deepEqual(none.data.entries, []);
  assert.equal(none.data.next, all.data.next);
});

test('mock: audit stream is a real event stream with id and data per entry', async t => {
  const r = await mock(t);
  const ctrl = new AbortController();
  const res = await fetch(r.base + '/api/mcp/audit/stream?after=0&limit=100', {headers: {Authorization: 'Bearer demo'}, signal: ctrl.signal});
  assert.equal(res.status, 200);
  assert.match(res.headers.get('content-type'), /text\/event-stream/);
  const reader = res.body.getReader();
  const {value} = await reader.read();
  const text = new TextDecoder().decode(value);
  assert.match(text, /^id: 1\ndata: \{/);
  assert.match(text, /"action":"get_status"/);
  assert.match(text, /"hash":"0{63}1"/);
  assert.match(text, /\nid: 2\ndata: \{/);
  ctrl.abort();
  await reader.cancel().catch(() => {});
});
