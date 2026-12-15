'use strict';
// Parity for GET/PUT /api/services-protection, the X-Service-Password gate on
// POST /api/services/<name>/start|stop|restart, and POST /api/cluster/update-rollout
// (see Dashboard.kt / Dashboard.clusterUpdateRollout and the mock in server.cjs).
const {test} = require('node:test');
const assert = require('node:assert/strict');
const {createMockServer} = require('./dashboard-mock/server.cjs');
const sleep = ms => new Promise(resolve => setTimeout(resolve, ms));

async function fixture(t) {
  const logs = [], server = createMockServer({log: s => logs.push(s), delayMs: 15, jobStepMs: 1});
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  const base = `http://127.0.0.1:${server.address().port}`;
  t.after(() => { server.closeAllConnections(); server.close(); });
  const request = async (route, method = 'GET', body, headers = {}) => {
    const res = await fetch(base + '/api/' + route, {method,
      headers: {Authorization: 'Bearer demo', ...(body === undefined ? {} : {'Content-Type': 'application/json'}), ...headers},
      body: body === undefined ? undefined : JSON.stringify(body)});
    return {status: res.status, data: await res.json().catch(() => ({})), headers: res.headers};
  };
  return {base, server, request, logs};
}

const PASSWORD = 'correct-horse-12'; // >= 12 chars, like the real server requires

test('services-protection round-trips, validates, and gates changes on the current password', async t => {
  const f = await fixture(t);
  assert.deepEqual((await f.request('services-protection')).data, {services: [], required: false});

  // Shape and entry validation.
  assert.equal((await f.request('services-protection', 'PUT', {})).status, 400);
  assert.equal((await f.request('services-protection', 'PUT', {services: 'sshd', password: PASSWORD})).status, 400);
  assert.equal((await f.request('services-protection', 'PUT', {services: [''], password: PASSWORD})).status, 400);
  assert.equal((await f.request('services-protection', 'PUT', {services: [42], password: PASSWORD})).status, 400);
  assert.equal((await f.request('services-protection', 'PUT', {services: ['bad name'], password: PASSWORD})).status, 400);
  // Password rules mirror the dashboard password (12-128, no control characters).
  assert.equal((await f.request('services-protection', 'PUT', {services: ['sshd']})).status, 400);
  assert.equal((await f.request('services-protection', 'PUT', {services: ['sshd'], password: 'short'})).status, 400);

  const set = await f.request('services-protection', 'PUT', {services: ['sshd', 'caddy', 'sshd'], password: PASSWORD});
  assert.equal(set.status, 200);
  assert.deepEqual(set.data, {services: ['caddy', 'sshd'], required: true});
  assert.deepEqual((await f.request('services-protection')).data, {services: ['caddy', 'sshd'], required: true});
  // The stored value is a hash, never the password.
  const stored = f.server.state.self.servicesProtection;
  assert.match(stored.passwordHash, /^[0-9a-f]{64}$/);
  assert.ok(!JSON.stringify(stored).includes(PASSWORD));

  // Changing the set (or rotating the password) now requires the current password.
  assert.equal((await f.request('services-protection', 'PUT', {services: ['sshd'], password: 'another-secret-99'})).status, 403);
  assert.equal((await f.request('services-protection', 'PUT', {services: ['sshd'], password: 'another-secret-99', currentPassword: 'wrong-password'})).status, 403);
  const changed = await f.request('services-protection', 'PUT', {services: ['sshd'], password: 'another-secret-99', currentPassword: PASSWORD});
  assert.equal(changed.status, 200);
  assert.deepEqual(changed.data, {services: ['sshd'], required: true});

  // Clearing needs the (new) current password too, then drops set and password.
  assert.equal((await f.request('services-protection', 'PUT', {services: []})).status, 403);
  const cleared = await f.request('services-protection', 'PUT', {services: [], currentPassword: 'another-secret-99'});
  assert.equal(cleared.status, 200);
  assert.deepEqual(cleared.data, {services: [], required: false});
  assert.equal(f.server.state.self.servicesProtection.passwordHash, null);
});

test('designated services require X-Service-Password; undesignated ones are unchanged', async t => {
  const f = await fixture(t);
  const svcs = (await f.request('services')).data;
  const guarded = svcs.find(s => s.state === 'running') || svcs[0];
  const other = svcs.find(s => s.name !== guarded.name && s.state === 'running') || svcs.find(s => s.name !== guarded.name);
  assert.equal((await f.request('services-protection', 'PUT', {services: [guarded.name], password: PASSWORD})).status, 200);

  // Missing header -> 401, wrong password -> 403, service untouched either way.
  const missing = await f.request(`services/${guarded.name}/stop`, 'POST');
  assert.equal(missing.status, 401);
  assert.match(missing.data.error, /X-Service-Password/);
  const wrong = await f.request(`services/${guarded.name}/stop`, 'POST', undefined, {'X-Service-Password': 'not-the-password'});
  assert.equal(wrong.status, 403);
  assert.match(wrong.data.error, /Incorrect service password/);
  assert.equal((await f.request('services')).data.find(s => s.name === guarded.name).state, guarded.state === 'running' ? 'running' : guarded.state);

  // Correct password lets the action through.
  assert.equal((await f.request(`services/${guarded.name}/stop`, 'POST', undefined, {'X-Service-Password': PASSWORD})).status, 200);
  assert.equal((await f.request('services')).data.find(s => s.name === guarded.name).state, 'stopped');
  assert.equal((await f.request(`services/${guarded.name}/restart`, 'POST', undefined, {'X-Service-Password': PASSWORD})).status, 200);

  // Undesignated services need no header.
  assert.equal((await f.request(`services/${other.name}/restart`, 'POST')).status, 200);

  // Every protected attempt (denied and allowed) is audited.
  const audit = (await f.request('mcp/audit')).data.entries;
  const attempts = audit.filter(e => e.tool === 'service.stop' || e.tool === 'service.restart');
  assert.ok(attempts.length >= 4, JSON.stringify(attempts));
  assert.ok(attempts.some(e => e.ok === false && e.args.includes(guarded.name)));
  assert.ok(attempts.some(e => e.ok === true && e.args.includes(guarded.name)));
});

test('cluster update-rollout orders leader last, refuses a second run, and audits both ends', async t => {
  const f = await fixture(t);
  // Two at once: exactly one starts, the other is refused while it runs.
  const [first, second] = await Promise.all([
    f.request('cluster/update-rollout', 'POST', {}),
    f.request('cluster/update-rollout', 'POST', {}),
  ]);
  const started = [first, second].find(r => r.status === 200);
  const refused = [first, second].find(r => r.status === 409);
  assert.ok(started, 'one rollout starts');
  assert.ok(refused, 'the concurrent rollout is refused');
  assert.match(refused.data.error, /already running/);
  assert.equal(started.data.ok, true);
  assert.equal(started.data.running, true);
  assert.equal(started.data.version, null);
  // Self (p7c1...) is the smallest online id, hence the leader — and therefore last.
  assert.equal(started.data.leader, 'p7c1e0a2b9d4');
  assert.deepEqual(started.data.order, ['q3f8d2c6e1a7', 'p7c1e0a2b9d4']);
  assert.deepEqual(started.data.skipped, ['r9b4a7e3c2f5']); // the offline member

  // It finishes on its own (mock steps are milliseconds) and is audited start to finish.
  const deadline = Date.now() + 5000;
  let audit = [];
  while (Date.now() < deadline) {
    audit = (await f.request('mcp/audit')).data.entries;
    if (audit.some(e => e.tool === 'update_rollout.finish')) break;
    await sleep(20);
  }
  const start = audit.find(e => e.tool === 'update_rollout.start');
  const finish = audit.find(e => e.tool === 'update_rollout.finish');
  assert.ok(start, 'rollout start audited');
  assert.ok(finish, 'rollout finish audited');
  assert.deepEqual(JSON.parse(finish.args).updated.sort(), [...started.data.order].sort());
  assert.deepEqual(JSON.parse(finish.args).failed, []);

  // After finishing, a new rollout may start again.
  assert.equal((await f.request('cluster/update-rollout', 'POST', {})).status, 200);
  await sleep(100);
});

test('update prefs carry the metered opt-in, defaulting to off', async t => {
  const f = await fixture(t);
  const d = (await f.request('update/prefs')).data;
  assert.equal(d.allowMeteredDownload, false);
  assert.equal(d.recommended.allowMeteredDownload, false);
  const saved = (await f.request('update/prefs', 'POST', {allowMeteredDownload: true})).data;
  assert.equal(saved.allowMeteredDownload, true);
  const reset = (await f.request('update/prefs', 'POST', {reset: true})).data;
  assert.equal(reset.allowMeteredDownload, false);
});
