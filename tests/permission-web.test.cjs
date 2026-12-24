'use strict';
// PERMWEB-R1: camera and microphone access can be granted from the control panel -
// through the existing permission route, with the phone's own prompt and honest state.
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const {createMockServer} = require('./dashboard-mock/server.cjs');

const html = fs.readFileSync('app/src/main/assets/dashboard.html', 'utf8');
const i18n = fs.readFileSync('app/src/main/assets/dashboard-i18n.js', 'utf8');

async function fixture(t) {
  const server = createMockServer({log: () => {}, delayMs: 1, jobStepMs: 1});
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
  return {request};
}

test('the IPCam and Desktop pages show the live camera/microphone state with a Grant action', () => {
  const camera = html.slice(html.indexOf('<section data-view="camera"'), html.indexOf('<section data-view="deploys"'));
  const desktop = html.slice(html.indexOf('<section data-view="desktop"'), html.indexOf('<section data-view="mail"'));
  assert.match(camera, /data-cam-perm/, 'the IPCam page mounts the access box');
  assert.match(desktop, /data-cam-perm/, 'the Desktop webcam page mounts the same box');
  assert.match(html, /async function renderCameraPermissions\(\)/);
  assert.match(html, /await api\('phone\/permissions'\)/, 'the state comes from the existing permission route');
  assert.match(html, /api\('phone\/permissions\/request', \{method: 'POST', body: \{name\}\}\)/, 'granting uses the existing request route');
  assert.match(html, /'android\.permission\.CAMERA'/);
  assert.match(html, /'android\.permission\.RECORD_AUDIO'/);
  assert.match(html, /data-cam-grant=/, 'a grant button per missing permission');
  assert.match(html, /data-cam-check=/, 'a check-again button after the phone prompt');
  assert.match(html, /aria-live="polite"/, 'the state is announced');
  assert.match(html, /phone\.perms\.granted/, 'granted is shown as text, not colour only');
  assert.match(html, /phone\.perms\.missing/);
});

test('nothing is granted automatically: the request only runs from a click', () => {
  const calls = html.split('requestCameraPermission(').length - 1;
  assert.equal(calls, 2, 'one definition and one call');
  const callAt = html.indexOf('requestCameraPermission(grant.dataset.camGrant)');
  assert.ok(callAt > 0, 'the click handler calls the request');
  const before = html.slice(callAt - 300, callAt);
  assert.match(before, /document\.addEventListener\('click'/);
  assert.match(before, /data-cam-grant/);
  assert.doesNotMatch(html, /renderCameraPermissions\(\)[^;]*requestCameraPermission/, 'rendering never requests');
});

test('the webcam copy no longer claims it cannot be done from the dashboard', () => {
  assert.doesNotMatch(html, /can’t be turned on from this dashboard/);
  const sections = {
    en: i18n.slice(i18n.indexOf('en: {'), i18n.indexOf('ar: {')),
    ar: i18n.slice(i18n.indexOf('ar: {'), i18n.indexOf("'pt-BR': {")),
    'pt-BR': i18n.slice(i18n.indexOf("'pt-BR': {"), i18n.lastIndexOf('}')),
  };
  for (const [lang, src] of Object.entries(sections)) {
    assert.doesNotMatch(src, /can’t be turned on from this dashboard/, `${lang} drops the dead end`);
    assert.match(src, /'desktop\.webcamHint':/, `${lang} keeps the hint key`);
  }
});

test('the permission labels exist exactly once in each catalogue', () => {
  const sections = {
    en: i18n.slice(i18n.indexOf('en: {'), i18n.indexOf('ar: {')),
    ar: i18n.slice(i18n.indexOf('ar: {'), i18n.indexOf("'pt-BR': {")),
    'pt-BR': i18n.slice(i18n.indexOf("'pt-BR': {"), i18n.lastIndexOf('}')),
  };
  const keys = ['camera.perm.title', 'camera.perm.hint', 'camera.perm.camera', 'camera.perm.cameraWhy',
    'camera.perm.micWhy', 'camera.perm.check', 'camera.perm.pending', 'camera.perm.failed', 'phone.perm.grant'];
  for (const [lang, src] of Object.entries(sections)) {
    for (const key of keys) assert.equal(src.split(`'${key}':`).length - 1, 1, `${lang} has exactly one ${key}`);
  }
  assert.match(sections.ar, /'camera\.perm\.title': '[^']*الكاميرا/, 'Arabic title is translated');
});

test('the mock answers camera/microphone requests honestly', async t => {
  const f = await fixture(t);
  const perms = await f.request('phone/permissions');
  assert.equal(perms.status, 200);
  assert.equal(typeof perms.data.cameraMic.camera, 'boolean', 'live state per permission');
  assert.equal(typeof perms.data.cameraMic.microphone, 'boolean');

  for (const name of ['android.permission.CAMERA', 'android.permission.RECORD_AUDIO']) {
    const r = await f.request('phone/permissions/request', 'POST', {name});
    assert.equal(r.status, 200);
    assert.equal(r.data.ok, true);
    assert.equal(r.data.opened, true, 'the phone prompt was opened, not granted');
    assert.match(r.data.message, new RegExp(name.split('.').pop()), 'the answer names the permission');
  }
});
