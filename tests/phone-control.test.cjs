'use strict';
// Phone control centre (PLAN-1.1 §5): the page must cover Overview, Apps, Permissions, Device and
// Automation, show an honest capability matrix, run bulk actions, and translate every new string
// in EN, AR and PT-BR. The mock must answer every one of those endpoints.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const {createMockServer} = require('./dashboard-mock/server.cjs');

const root = path.join(__dirname, '..');
const html = fs.readFileSync(path.join(root, 'app/src/main/assets/dashboard.html'), 'utf8');
const i18n = fs.readFileSync(path.join(root, 'app/src/main/assets/dashboard-i18n.js'), 'utf8');

async function fixture(t) {
  const server = createMockServer({log: () => {}, delayMs: 10, jobStepMs: 1});
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  t.after(() => { server.closeAllConnections(); server.close(); });
  const base = `http://127.0.0.1:${server.address().port}`;
  const request = async (route, method = 'GET', body) => {
    const res = await fetch(base + '/api/' + route, {method,
      headers: {Authorization: 'Bearer demo', ...(body === undefined ? {} : {'Content-Type': 'application/json'})},
      body: body === undefined ? undefined : JSON.stringify(body)});
    return {status: res.status, data: await res.json()};
  };
  return {base, request};
}

test('the page is one surface with five sections and every control', () => {
  assert.match(html, /id="phoneTabs"/);
  for (const tab of ['overview', 'apps', 'permissions', 'device', 'automation'])
    assert.match(html, new RegExp(`data-phone-tab="${tab}"`), `${tab} tab is missing`);
  for (const pane of ['overview', 'apps', 'permissions', 'device', 'automation'])
    assert.match(html, new RegExp(`data-phone-pane="${pane}"`), `${pane} pane is missing`);
  for (const id of ['phoneOverviewBox', 'capBox', 'appCtlBox', 'permsBox', 'shizukuBox', 'adminBox', 'deviceBox', 'powerBox', 'batteryBox', 'autoBox'])
    assert.match(html, new RegExp(`id="${id}"`), `${id} is missing`);
  for (const fn of ['renderPhoneOverview', 'renderCapabilities', 'renderPermissions', 'renderDevice', 'renderAppControl', 'renderPhone'])
    assert.match(html, new RegExp(`async function ${fn}\\(\\)`), `${fn} is missing`);
  // The keep-alive test relies on this exact slice staying put.
  assert.match(html, /renderShizuku\(\), renderBattery\(\)/);
});

test('the page wires every new endpoint and an honest matrix', () => {
  for (const endpoint of ['phone/overview', 'phone/capabilities', 'phone/device', 'phone/permissions',
    'phone/permissions/request', 'phone/apps/bulk', 'phone/apps/permissions?package='])
    assert.ok(html.includes(`api('${endpoint}`), `missing call to ${endpoint}`);
  assert.match(html, /phone\/apps\/' \+ endpoint/);
  assert.match(html, /phone\.cap\.unsupported/);
  assert.match(html, /phone\.cap\.sub/);
  assert.match(html, /phone\.bulk\.stop/);
  assert.match(html, /phone\.bulk\.disable/);
});

test('every new phone string is translated in EN, AR and PT-BR', () => {
  const keys = ['phone.tab.overview', 'phone.tab.automation', 'phone.cap.title', 'phone.cap.needShizuku',
    'phone.cap.needAdmin', 'phone.cap.works', 'phone.perms.title', 'phone.perms.request', 'phone.device.title',
    'phone.device.brightness', 'phone.device.dnd', 'phone.app.cache', 'phone.app.permHint', 'phone.bulk.stop',
    'phone.bulk.askTitle', 'phone.auto.routines', 'phone.lockNow', 'phone.uninstallAsk'];
  for (const key of keys) {
    const hits = i18n.split(`'${key}':`).length - 1;
    assert.equal(hits, 3, `${key} must exist in en, ar and pt-BR`);
  }
});

test('the mock answers the capability matrix with reasons, not silence', async t => {
  const f = await fixture(t);
  const caps = await f.request('phone/capabilities');
  assert.equal(caps.status, 200);
  assert.equal(typeof caps.data.shizuku, 'boolean');
  const byId = Object.fromEntries(caps.data.actions.map(a => [a.id, a]));
  assert.ok(byId.open, 'open row is missing');
  assert.ok(byId.lock, 'lock row is missing');
  assert.equal(byId.open.available, true, 'opening an app always works');
  assert.equal(byId.open.mode, 'plain');
  // A response for the phone must never omit the row it is explaining.
  for (const a of caps.data.actions) {
    assert.ok(['apps', 'device', 'admin'].includes(a.group), `${a.id} has a group`);
    if (!a.available) assert.ok(a.reason, `${a.id} must explain why it is disabled`);
  }
});

test('the mock reports device state and applies validated device settings', async t => {
  const f = await fixture(t);
  const state = await f.request('phone/device');
  assert.equal(state.status, 200);
  assert.equal(typeof state.data.brightness, 'number');
  assert.equal(typeof state.data.wifi, 'boolean');

  assert.equal((await f.request('phone/device/brightness', 'POST', {value: 400})).status, 400);
  const ok = await f.request('phone/device/brightness', 'POST', {value: 120});
  assert.equal(ok.status, 200);
  const dnd = await f.request('phone/device/dnd', 'POST', {mode: 9});
  assert.equal(dnd.status, 400);
  assert.equal((await f.request('phone/device/rotate', 'POST', {enabled: true})).status, 404);
});

test('the mock runs bulk actions with the real command set only', async t => {
  const f = await fixture(t);
  const bad = await f.request('phone/apps/bulk', 'POST', {action: 'wipe', packages: ['com.android.chrome']});
  assert.equal(bad.status, 400);
  const none = await f.request('phone/apps/bulk', 'POST', {action: 'stop', packages: ['not a package']});
  assert.equal(none.status, 400);
  const ok = await f.request('phone/apps/bulk', 'POST', {action: 'stop', packages: ['com.android.chrome', 'dev.phoneserver', 'com.android.chrome']});
  assert.equal(ok.status, 200);
  assert.deepEqual(ok.data.done, ['com.android.chrome', 'dev.phoneserver']);
  assert.equal(ok.data.failed.length, 0);
});

test('the mock answers the permissions checklist and per-app permissions', async t => {
  const f = await fixture(t);
  const perms = await f.request('phone/permissions');
  assert.equal(perms.status, 200);
  assert.equal(typeof perms.data.usageAccess, 'boolean');
  assert.equal(typeof perms.data.cameraMic.camera, 'boolean');
  const appPerms = await f.request('phone/apps/permissions?package=com.android.chrome');
  assert.equal(appPerms.status, 200);
  assert.ok(Array.isArray(appPerms.data));
  assert.ok(appPerms.data.every(p => 'permission' in p && 'granted' in p));
  const req = await f.request('phone/permissions/request', 'POST', {type: 'usageAccess'});
  assert.equal(req.status, 200);
  assert.match(req.data.message, /usageAccess/);
});

test('the mock runs each per-app action and refuses a bad package', async t => {
  const f = await fixture(t);
  for (const action of ['clear-cache', 'disable', 'enable', 'info', 'notifications', 'battery', 'storage', 'uninstall', 'limit'])
    assert.equal((await f.request('phone/apps/' + action, 'POST', {package: 'com.android.chrome'})).status, 200, action);
  assert.equal((await f.request('phone/apps/stop', 'POST', {package: 'com.android;rm -rf /'})).status, 400);
  assert.equal((await f.request('phone/apps/nonsense', 'POST', {package: 'com.android.chrome'})).status, 404);
});
