'use strict';
// PHOTOREC-1: install-on-demand catalog + Files dry-run plan UI with explicit guards.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const {createMockServer} = require('./dashboard-mock/server.cjs');
const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');
const sleep = ms => new Promise(r => setTimeout(r, ms));

test('photorec catalog entry is install-on-demand toolOnly and documented', () => {
  const catalog = JSON.parse(read('app/src/main/assets/apps.json'));
  const app = catalog.find(a => a.id === 'photorec');
  assert.ok(app, 'photorec entry exists');
  assert.equal(app.toolOnly, true);
  assert.equal(app.port, 3004);
  assert.equal(app.openable, false);
  assert.equal(app.update.kind, 'apk');
  assert.deepEqual(app.update.packages, ['testdisk']);
  assert.match(app.install, /apk add --no-cache testdisk/);
  assert.ok(read('app/src/main/java/dev/phoneserver/Apps.kt').includes('val toolOnly: Boolean = false'));
  assert.ok(read('app/src/main/java/dev/phoneserver/Services.kt').includes('it.toolOnly'));
  const resources = JSON.parse(read('app/src/main/assets/resources.json'));
  assert.ok(resources.photorec, 'resource estimate exists');
  assert.ok(read('README.md').includes(resources.photorec.ram));
  assert.ok(read('site/index.html').includes(resources.photorec.ram));
});

test('PhotoRec backend routes and Files UI enforce confirmation, privilege and space guards', () => {
  const routes = read('app/src/main/java/dev/phoneserver/DashboardPhotoRecRoutes.kt');
  for (const token of ['listOf("photorec", "scan")', 'PhotoRecCore.decide(', 'PhotoRecCore.command(',
    'Raw block mode needs privileged access', 'photorec.plan', 'dryRun'])
    assert.ok(routes.includes(token), token);
  const html = read('app/src/main/assets/dashboard.html');
  for (const token of ['id="photorecBox"', 'id="photorecConfirm"', 'id="photorecRun"',
    'function photorecPaint()', 'async function photorecRun()', 'api(\'photorec/scan\''])
    assert.ok(html.includes(token), token);
  const i18n = read('app/src/main/assets/dashboard-i18n.js');
  for (const key of ['photorec.title', 'photorec.intro', 'photorec.confirm', 'photorec.plan',
    'photorec.modeImage', 'photorec.modeBlock', 'photorec.dryRun', 'photorec.confirmRequired'])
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

test('mock: install-on-demand, guard refusals, and dry-run read-only plan round-trip', async t => {
  const f = await fixture(t);
  let r = await f.request('photorec');
  assert.equal(r.status, 200);
  assert.equal(r.data.installed, false);
  assert.equal(r.data.execution, 'dry-run');
  assert.equal(r.data.blockSupported, false);
  r = await f.request('photorec/scan', 'POST', {mode: 'image', source: '/a.img', outputDir: '/out', confirmed: true, freeBytes: 2000, sourceBytes: 1000});
  assert.equal(r.status, 409, 'not installed');
  assert.equal((await f.request('modules/photorec/install', 'POST')).status, 200);
  await f.waitFor('job', d => !d.running);
  r = await f.request('photorec');
  assert.equal(r.data.installed, true);
  const base = {mode: 'image', source: '/work/disk.img', outputDir: '/work/out', fileFamilies: ['jpg', 'pdf'], confirmed: true, freeBytes: 2000, sourceBytes: 1000};
  assert.equal((await f.request('photorec/scan', 'POST', {...base, confirmed: false})).status, 400);
  assert.equal((await f.request('photorec/scan', 'POST', {...base, freeBytes: 100})).status, 400);
  assert.equal((await f.request('photorec/scan', 'POST', {...base, outputDir: '/work/disk.img'})).status, 400);
  assert.equal((await f.request('photorec/scan', 'POST', {...base, mode: 'block'})).status, 403, 'raw block deferred');
  r = await f.request('photorec/scan', 'POST', base);
  assert.equal(r.status, 200);
  assert.equal(r.data.dryRun, true);
  assert.equal(r.data.readOnly, true);
  assert.equal(r.data.requiredFreeBytes, 1200);
  assert.deepEqual(r.data.command, ['/d', '/work/out', '/cmd', '/work/disk.img', 'fileopt,jpg,pdf']);
});
