'use strict';
// Wi-Fi repeater maintenance: rebuild the group without losing the settings, and show live speed.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const {createMockServer} = require('./dashboard-mock/server.cjs');

test('restarting the repeater rebuilds the network and keeps its settings', async t => {
  const server = createMockServer({log: () => {}});
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  t.after(() => { server.closeAllConnections(); server.close(); });
  const base = `http://127.0.0.1:${server.address().port}/api/repeater`;
  const auth = {Authorization: 'Bearer demo', 'Content-Type': 'application/json'};

  await fetch(`${base}/_mock`, {method: 'POST', headers: auth, body: JSON.stringify({state: 'running'})});
  const running = await (await fetch(base, {headers: auth})).json();
  assert.equal(running.state, 'running');
  const name = running.network.name, pass = running.network.passphrase;

  const res = await fetch(base, {method: 'POST', headers: auth, body: JSON.stringify({restart: true})});
  assert.equal(res.status, 200);
  const restarting = await res.json();
  assert.equal(restarting.state, 'starting');
  assert.equal(restarting.network.name, name);
  assert.equal(restarting.network.passphrase, pass);

  await new Promise(resolve => setTimeout(resolve, 1100));
  const after = await (await fetch(base, {headers: auth})).json();
  assert.equal(after.state, 'running');
});

test('the repeater offers a restart action and a speed history', () => {
  const html = fs.readFileSync(path.join(__dirname, '..', 'app/src/main/assets/dashboard.html'), 'utf8');
  assert.match(html, /data-act="rpRestart"/);
  assert.match(html, /rpPost\(\{restart: true\}/);
  assert.match(html, /function rpSparkline\(\)/);
  assert.match(html, /rp\.history\.push/);
  assert.match(html, /repeater\.restartAsk/);
});

test('the repeater maintenance copy is translated in every catalogue', () => {
  const i18n = fs.readFileSync(path.join(__dirname, '..', 'app/src/main/assets/dashboard-i18n.js'), 'utf8');
  for (const key of ['repeater.restart', 'repeater.restartAsk', 'repeater.restarting', 'repeater.speed']) {
    assert.equal(i18n.split(`'${key}':`).length - 1, 3, `${key} must exist in en, ar and pt-BR`);
  }
});
