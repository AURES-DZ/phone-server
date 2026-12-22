'use strict';
// REQ-20261222-015: the states the audit could not reach because the mock was missing
// their endpoints now answer, so their error states are auditable.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const {createMockServer} = require('./dashboard-mock/server.cjs');

test('the previously unaudited console routes answer in the mock', async t => {
  const server = createMockServer({log: () => {}});
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  t.after(() => { server.closeAllConnections(); server.close(); });
  const base = `http://127.0.0.1:${server.address().port}/api`;
  const h = {Authorization: 'Bearer demo', 'Content-Type': 'application/json'};
  const get = async p => (await fetch(base + p, {headers: h})).json();
  const post = async (p, body) => (await fetch(base + p, {method: 'POST', headers: h, body: JSON.stringify(body)})).json();
  assert.ok((await get('/vault')).entries.length, 'vault entries');
  assert.ok((await get('/emergency')).version, 'emergency status');
  assert.equal((await get('/notifications/policies')).packages['com.whatsapp'], 'mute');
  assert.ok(Array.isArray((await get('/notifications/summary')).packages));
  assert.equal((await get('/phone/telephony/status')).ok, true);
  assert.ok((await get('/phone/calllog?limit=50')).entries.length);
  assert.ok((await get('/phone/messages?tier=otp&limit=50')).messages.length);
  assert.match((await post('/phone/shell', {command: 'echo phoneserver-tour-ok'})).output, /phoneserver-tour-ok/);
});
