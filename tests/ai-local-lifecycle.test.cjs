'use strict';
// REQ-20261222-019: the on-device model can be started, stopped and hibernated
// explicitly, and the idle window before it lets go of memory is configurable.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const {createMockServer} = require('./dashboard-mock/server.cjs');

const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');

test('the AI runtime exposes start, stop and hibernate with a configurable idle unload', () => {
  const ai = read('app/src/main/java/dev/phoneserver/Ai.kt');
  for (const action of ['start', 'stop', 'hibernate'])
    assert.match(ai, new RegExp(`seg == listOf\\("local", "${action}"\\)`), `${action} route`);
  assert.match(ai, /d\.sleepNow\("manual"\)/, 'hibernate sleeps the daemon');
  assert.match(ai, /d\.stopNow\(\)/, 'stop is explicit');
  assert.match(ai, /d\.startNow\(\)/, 'start wakes or starts it');
  assert.match(ai, /--sleep-idle-seconds/, 'llama.cpp unloads after the idle window');
  assert.match(ai, /c\.hibernateMinutes \* 60/);
  assert.match(ai, /var hibernateMinutes: Int/);
  assert.match(ai, /if \(m !in 0\.\.1440\)/, 'the idle window is bounded');
  assert.match(ai, /d\?\.sleeping == true/, 'a hibernated model wakes on its next request');
  assert.match(ai, /localState", when \{[\s\S]*?sleeping -> "sleeping"/, 'sleeping is its own state');

  const html = read('app/src/main/assets/dashboard.html');
  for (const act of ['aiLocalStart', 'aiLocalHibernate', 'aiLocalStop', 'aiHibSave'])
    assert.match(html, new RegExp(`data-act="${act}"|${act}:`), act);
  assert.match(html, /ai\/local\/hibernate/);
  assert.match(html, /hibernateMinutes/);

  const i18n = read('app/src/main/assets/dashboard-i18n.js');
  for (const key of ['ai.localStart', 'ai.localHibernate', 'ai.localStop', 'ai.localHibernated', 'ai.localIdleHint'])
    assert.equal(i18n.split(`'${key}'`).length - 1, 3, `${key} in en/ar/pt`);
});

test('mock local AI lifecycle round-trips and rejects an invalid idle window', async t => {
  const server = createMockServer({log: () => {}});
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  t.after(() => { server.closeAllConnections(); server.close(); });
  const base = `http://127.0.0.1:${server.address().port}/api/ai`;
  const h = {Authorization: 'Bearer demo', 'Content-Type': 'application/json'};
  const before = await (await fetch(base, {headers: h})).json();
  assert.equal(before.hibernateMinutes, 10);
  const hib = await (await fetch(base + '/local/hibernate', {method: 'POST', headers: h, body: '{}'})).json();
  assert.equal(hib.localState, 'sleeping');
  assert.equal(hib.localSleeping, true);
  const woke = await (await fetch(base + '/local/start', {method: 'POST', headers: h, body: '{}'})).json();
  assert.equal(woke.localSleeping, false);
  const bad = await fetch(base + '/settings', {method: 'POST', headers: h, body: JSON.stringify({hibernateMinutes: 9999})});
  assert.equal(bad.status, 400);
  await fetch(base + '/settings', {method: 'POST', headers: h, body: JSON.stringify({hibernateMinutes: 30})});
  const after = await (await fetch(base, {headers: h})).json();
  assert.equal(after.hibernateMinutes, 30);
});
