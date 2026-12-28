'use strict';
// Phase 2 Slice 1 (REQ-20261228-006): the mock mirrors the real /api/opencode* contract —
// one lifecycle with reasons, configured-provider-only catalog, keys never echoed anywhere.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const {createMockServer} = require('./dashboard-mock/server.cjs');

async function fixture(t) {
  const server = createMockServer({log: () => {}, delayMs: 1, jobStepMs: 1});
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  const base = `http://127.0.0.1:${server.address().port}`;
  t.after(() => { server.closeAllConnections(); server.close(); });
  const request = async (route, method = 'GET', body) => {
    const res = await fetch(base + '/api/' + route, {method, headers: {Authorization: 'Bearer demo', ...(body === undefined ? {} : {'Content-Type': 'application/json'})}, body: body === undefined ? undefined : JSON.stringify(body)});
    return {status: res.status, data: await res.json()};
  };
  return {request};
}

test('status starts stopped with no-provider, and catalog lists specs unconfigured', async t => {
  const f = await fixture(t);
  const s = await f.request('opencode');
  assert.equal(s.status, 200);
  assert.equal(s.data.status, 'stopped');
  assert.equal(s.data.reason, 'no-provider');
  assert.equal(s.data.defaultModel, null);
  assert.deepEqual(s.data.providers, []);
  assert.equal(s.data.port, 4096);
  const c = await f.request('opencode/catalog');
  assert.equal(c.status, 200);
  assert.ok(c.data.specs.length >= 5);
  assert.ok(c.data.specs.every(x => x.configured === false));
  assert.ok(c.data.specs.some(x => x.id === 'tokenharbor' && x.models.some(m => m.endsWith(':free'))));
});

test('start without a provider is refused, provider save validates and never echoes the key', async t => {
  const f = await fixture(t);
  const start = await f.request('opencode/start', 'POST', {});
  assert.equal(start.status, 400);
  assert.equal(start.data.error, 'no-provider');

  const bad = await f.request('opencode/provider', 'POST', {provider: '../evil', apiKey: 'th-0123456789abcdef'});
  assert.equal(bad.status, 400);
  assert.equal(bad.data.error, 'bad-provider');

  const short = await f.request('opencode/provider', 'POST', {provider: 'tokenharbor', apiKey: 'abc'});
  assert.equal(short.status, 400);
  assert.equal(short.data.error, 'bad-key');
  assert.ok(!JSON.stringify(short.data).includes('abc'));

  const good = await f.request('opencode/provider', 'POST', {provider: 'tokenharbor', apiKey: 'th-0123456789abcdef'});
  assert.equal(good.status, 200);
  assert.equal(good.data.saved, 'tokenharbor');
  assert.deepEqual(good.data.providers, ['tokenharbor']);
  assert.equal(good.data.defaultModel, 'tokenharbor/deepseek-v4-flash:free');
  assert.ok(!JSON.stringify(good.data).includes('th-0123456789abcdef'), 'the key must never appear in a response');
});

test('start/stop are audited lifecycle transitions; remove clears the provider', async t => {
  const f = await fixture(t);
  await f.request('opencode/provider', 'POST', {provider: 'ollama', apiKey: ''});
  const started = await f.request('opencode/start', 'POST', {});
  assert.equal(started.status, 200);
  assert.equal(started.data.status, 'running');
  assert.equal(started.data.audited, 'start');
  assert.equal(started.data.catalogSource, 'health');
  const stopped = await f.request('opencode/stop', 'POST', {});
  assert.equal(stopped.status, 200);
  assert.equal(stopped.data.status, 'stopped');
  assert.equal(stopped.data.reason, 'not-running');
  assert.equal(stopped.data.audited, 'stop');
  const removed = await f.request('opencode/provider/remove', 'POST', {provider: 'ollama'});
  assert.equal(removed.status, 200);
  assert.equal(removed.data.removed, 'ollama');
  assert.deepEqual(removed.data.providers, []);
  assert.equal(removed.data.reason, 'no-provider');
});
