'use strict';
// Professional HA cluster dashboard: member health cards, per-app actions, translated copy.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const {createMockServer} = require('./dashboard-mock/server.cjs');

test('the HA status includes memberHealth with lastSeen and rtt', async t => {
  const server = createMockServer({log: () => {}});
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  t.after(() => { server.closeAllConnections(); server.close(); });
  const base = `http://127.0.0.1:${server.address().port}/api/ha`;

  const get = await fetch(base, {headers: {Authorization: 'Bearer demo'}});
  assert.equal(get.status, 200);
  const body = await get.json();
  assert.ok(Array.isArray(body.memberHealth));
  assert.ok(body.memberHealth.length >= 1);
  const self = body.memberHealth.find(m => m.rttMs === 0);
  assert.ok(self, 'self member has rttMs 0');
  assert.ok(typeof self.lastSeen === 'number');
});

test('the HA cluster page wires member health, actions and the health banner', () => {
  const html = fs.readFileSync(path.join(__dirname, '..', 'app/src/main/assets/dashboard.html'), 'utf8');
  assert.match(html, /clusterHealthBanner/);
  assert.match(html, /id="clusterHealth"/);
  assert.match(html, /async haSync\(b\)/);
  assert.match(html, /async haFailover\(b\)/);
  assert.match(html, /async haMigrate\(b\)/);
  assert.match(html, /data-act="haSync"/);
  assert.match(html, /data-act="haFailover"/);
  assert.match(html, /data-act="haMigrate"/);
  assert.match(html, /memberHealth/);
});

test('the HA cluster copy is translated in every catalogue', () => {
  const i18n = fs.readFileSync(path.join(__dirname, '..', 'app/src/main/assets/dashboard-i18n.js'), 'utf8');
  for (const key of [
    'ha.cluster.title', 'ha.cluster.ok', 'ha.health.online', 'ha.app.syncNow',
    'ha.app.failOver', 'ha.app.migrate', 'ha.app.migrateDone', 'ha.app.empty',
    'ha.app.failOverTitle', 'ha.app.failOverText', 'ha.app.failOverConfirm'
  ]) {
    const hits = i18n.split(`'${key}':`).length - 1;
    assert.equal(hits, 3, `${key} must exist in en, ar and pt-BR`);
  }
});

test('the HA status endpoint accepts sync, failover and primary', async t => {
  const server = createMockServer({log: () => {}});
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  t.after(() => { server.closeAllConnections(); server.close(); });
  const base = `http://127.0.0.1:${server.address().port}/api/ha`;

  // sync
  let post = await fetch(base, {
    method: 'POST', headers: {Authorization: 'Bearer demo', 'Content-Type': 'application/json'},
    body: JSON.stringify({id: 'jellyfin', sync: 1}),
  });
  assert.equal(post.status, 200);
  assert.ok((await post.json()).apps);

  // failover
  post = await fetch(base, {
    method: 'POST', headers: {Authorization: 'Bearer demo', 'Content-Type': 'application/json'},
    body: JSON.stringify({id: 'jellyfin', failover: 1}),
  });
  assert.equal(post.status, 200);
  const failoverBody = await post.json();
  console.log('Failover response:', JSON.stringify(failoverBody, null, 2));
  assert.ok(failoverBody.apps, `Expected apps in failover response, got: ${JSON.stringify(failoverBody)}`);

  // primary
  post = await fetch(base, {
    method: 'POST', headers: {Authorization: 'Bearer demo', 'Content-Type': 'application/json'},
    body: JSON.stringify({id: 'jellyfin', primary: 'some-other-id'}),
  });
  assert.equal(post.status, 200);
});
