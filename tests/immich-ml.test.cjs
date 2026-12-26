'use strict';
// REQ-20261223-089 / IMML-1: Immich ML opt-in default OFF with companion guard and mock round-trip.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const {createMockServer} = require('./dashboard-mock/server.cjs');
const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');
const sleep = ms => new Promise(r => setTimeout(r, ms));

test('immich-ml catalog companion is pinned, oci, default OFF and has resource figures', () => {
  const catalog = JSON.parse(read('app/src/main/assets/apps.json'));
  const immich = catalog.find(a => a.id === 'immich');
  const ml = catalog.find(a => a.id === 'immich-ml');
  assert.ok(immich && ml, 'both immich and immich-ml entries exist');
  assert.equal(immich.services.find(s => s.name === 'server').env.IMMICH_MACHINE_LEARNING_ENABLED, 'false', 'default OFF');
  assert.equal(ml.update.kind, 'oci');
  assert.equal(ml.images.server, 'ghcr.io/immich-app/immich-machine-learning:v3.2.4');
  assert.ok(!ml.images.server.endsWith(':latest'));
  assert.equal(ml.openable, false);
  const resources = JSON.parse(read('app/src/main/assets/resources.json'));
  assert.ok(resources['immich-ml'], 'resource estimate exists');
  assert.ok(read('README.md').includes(resources['immich-ml'].ram), 'README carries the figure');
  assert.ok(read('site/index.html').includes(resources['immich-ml'].ram), 'website carries the figure');
  const core = read('app/src/main/java/dev/phoneserver/ImmichMlCore.kt');
  for (const token of ['const val ML_APP_ID = "immich-ml"', 'fun decide(', 'fun envOverride(', 'IMMICH_MACHINE_LEARNING_URL'])
    assert.ok(core.includes(token), token);
  const testKt = read('app/src/test/java/dev/phoneserver/ImmichMlCoreTest.kt');
  for (const fn of ['defaultOffKeepsServerEnvDisabled', 'enablingRequiresCompanionAndImmich', 'enabledWithCompanionSetsTrueAndRealLoopbackUrl'])
    assert.ok(testKt.includes(fn), fn);
});

test('dashboard Immich card and backend routes wire the opt-in with heavy warning', () => {
  const html = read('app/src/main/assets/dashboard.html');
  const i18n = read('app/src/main/assets/dashboard-i18n.js');
  assert.match(html, /id="immichMlBox"/);
  assert.match(html, /data-act="immichMl"/);
  assert.match(html, /async function paintImmichMl\(\)/);
  assert.match(html, /api\('modules\/immich\/ml'\)/);
  assert.match(html, /immich\.ml\.warning/);
  const routes = read('app/src/main/java/dev/phoneserver/DashboardModuleRoutes.kt');
  assert.match(routes, /listOf\("modules", "immich", "ml"\)/);
  assert.match(routes, /immich\.ml\.set/);
  assert.match(routes, /Install the Immich ML companion first/);
  const services = read('app/src/main/java/dev/phoneserver/Services.kt');
  assert.match(services, /ImmichMlCore\.envOverride\(/);
  assert.match(services, /ImmichMlCore\.ML_APP_ID/);
  for (const key of ['immich.ml.title', 'immich.ml.warning', 'immich.ml.notInstalled', 'immich.ml.needCompanion',
    'immich.ml.on', 'immich.ml.off', 'immich.ml.savedOn', 'immich.ml.savedOff'])
    assert.equal(i18n.split(`'${key}'`).length - 1, 3, `${key} in en/ar/pt-BR`);
});

async function fixture(t) {
  const server = createMockServer({log: () => {}, delayMs: 2, jobStepMs: 1});
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  const base = `http://127.0.0.1:${server.address().port}`;
  t.after(() => { server.closeAllConnections(); server.close(); });
  const request = async (route, method = 'GET', body) => {
    const res = await fetch(base + '/api/' + route, {
      method,
      headers: {Authorization: 'Bearer demo', ...(body === undefined ? {} : {'Content-Type': 'application/json'})},
      body: body === undefined ? undefined : JSON.stringify(body),
    });
    return {status: res.status, data: await res.json()};
  };
  const waitFor = async (route, ready) => {
    const deadline = performance.now() + 5000;
    do {
      const {status, data} = await request(route);
      assert.equal(status, 200, route);
      if (ready(data)) return data;
      await sleep(15);
    } while (performance.now() < deadline);
    assert.fail(`${route} did not reach expected state`);
  };
  return {request, waitFor};
}

test('mock round-trip: default off, companion guard, env true+URL and restored false', async t => {
  const f = await fixture(t);
  let r = await f.request('modules/immich/ml');
  assert.equal(r.status, 200);
  assert.equal(r.data.enabled, false);
  assert.equal(r.data.effective, false);
  assert.equal(r.data.env.IMMICH_MACHINE_LEARNING_ENABLED, 'false');
  assert.equal((await f.request('modules/immich/ml', 'POST', {enabled: true})).status, 409, 'companion guard');
  assert.equal((await f.request('modules/immich/install', 'POST')).status, 200);
  await f.waitFor('job', d => !d.running);
  assert.equal((await f.request('modules/immich-ml/install', 'POST')).status, 200);
  await f.waitFor('job', d => !d.running);
  r = await f.request('modules/immich/ml');
  assert.equal(r.data.mlInstalled, true);
  assert.equal(r.data.immichInstalled, true);
  r = await f.request('modules/immich/ml', 'POST', {enabled: true});
  assert.equal(r.status, 200);
  assert.equal(r.data.enabled, true);
  assert.equal(r.data.effective, true);
  assert.equal(r.data.env.IMMICH_MACHINE_LEARNING_ENABLED, 'true');
  assert.equal(r.data.env.IMMICH_MACHINE_LEARNING_URL, 'http://127.0.0.1:3003');
  r = await f.request('modules/immich/ml', 'POST', {enabled: false});
  assert.equal(r.status, 200);
  assert.equal(r.data.effective, false);
  assert.equal(r.data.env.IMMICH_MACHINE_LEARNING_ENABLED, 'false');
  assert.equal(r.data.env.IMMICH_MACHINE_LEARNING_URL, undefined);
});
