'use strict';
// IPCAVOL-R1: the IPCam page controls the phone's real speaker volume and the
// browser's own listening volume, and an announcement can set its volume once.
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const {createMockServer} = require('./dashboard-mock/server.cjs');

const html = fs.readFileSync('app/src/main/assets/dashboard.html', 'utf8');
const i18n = fs.readFileSync('app/src/main/assets/dashboard-i18n.js', 'utf8');
const core = fs.readFileSync('app/src/main/java/dev/phoneserver/VolumeCore.kt', 'utf8');
const coreTest = fs.readFileSync('app/src/test/java/dev/phoneserver/VolumeCoreTest.kt', 'utf8');
const routes = fs.readFileSync('app/src/main/java/dev/phoneserver/DashboardCallsMessagesRoutes.kt', 'utf8');
const cameraService = fs.readFileSync('app/src/main/java/dev/phoneserver/CameraService.kt', 'utf8');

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

test('the pure core owns streams and the 0-100 bound', () => {
  assert.doesNotMatch(core, /import android\./);
  for (const part of ['"music" to 3', 'fun stream', 'fun validLevel', 'fun toIndex', 'fun toPercent']) assert.ok(core.includes(part), part);
  for (const c of ['namedStreamsMapToAndroidConstants', 'levelsAreBoundedTo0To100', 'percentAndIndexConvertBothWays']) assert.ok(coreTest.includes(c), c);
});

test('the route validates, names the stream and reads the value back', () => {
  assert.match(routes, /listOf\("phone", "device", "volume"\)/);
  assert.match(routes, /VolumeCore\.stream\(r\.query\["stream"\]\)/);
  assert.match(routes, /level must be 0-100/);
  assert.match(routes, /volumeStreamOf/);
  assert.match(routes, /phoneControl\.volumeState\(stream\)/, 'the response carries the real readback');
});

test('an announcement volume is applied, then the previous level is restored', () => {
  assert.match(cameraService, /body\.has\("volume"\)/);
  assert.match(cameraService, /VolumeCore\.validLevel\(requested\)/);
  assert.match(cameraService, /phone\.setVolume\(VolumeCore\.stream\("music"\)!!, requested\)/);
  assert.match(cameraService, /handler\.postDelayed/);
  assert.match(cameraService, /previous\) \} /, 'the previous level is scheduled back');
});

test('the IPCam page shows real values for both sliders', () => {
  assert.match(html, /id="phoneVolume" type="range" min="0" max="100"/);
  assert.match(html, /aria-valuetext/);
  assert.match(html, /api\('phone\/device\/volume\?stream=music'\)/, 'the phone level is read, not guessed');
  assert.match(html, /api\('phone\/device\/volume', \{method: 'POST', body: \{stream: 'music', level\}\}\)/);
  assert.match(html, /id="phoneMute" aria-pressed="false"/);
  assert.match(html, /stored\('ps\.listenVolume'\)/, 'the listening volume is remembered');
  assert.match(html, /listenGain\.gain\.value = v \/ 100/, 'the browser gain follows the slider');
  assert.match(html, /source\.connect\(listenGain \|\| audioContext\.destination\)/, 'playback goes through the gain');
  assert.match(html, /announceVolumeUse/, 'the announcement can opt into a volume');
  assert.match(html, /body\.volume = Number\(/, 'the announce request carries it');
});

test('the volume labels exist exactly once in each catalogue', () => {
  const sections = {
    en: i18n.slice(i18n.indexOf('en: {'), i18n.indexOf('ar: {')),
    ar: i18n.slice(i18n.indexOf('ar: {'), i18n.indexOf("'pt-BR': {")),
    'pt-BR': i18n.slice(i18n.indexOf("'pt-BR': {"), i18n.lastIndexOf('}')),
  };
  const keys = ['camera.volumeTitle', 'camera.volumeHint', 'camera.volumeNote', 'camera.mute', 'camera.listenVolume', 'camera.announceVolume'];
  for (const [lang, src] of Object.entries(sections)) {
    for (const key of keys) assert.equal(src.split(`'${key}':`).length - 1, 1, `${lang} has exactly one ${key}`);
  }
  assert.match(sections.ar, /'camera\.volumeTitle': '[^']*مستوى صوت المكبر/, 'Arabic title is translated');
});

test('the mock reads back and refuses out-of-range levels', async t => {
  const f = await fixture(t);
  const now = await f.request('phone/device/volume?stream=music');
  assert.equal(now.status, 200);
  assert.equal(now.data.percent, 60);
  const set = await f.request('phone/device/volume', 'POST', {stream: 'music', level: 25});
  assert.equal(set.data.ok, true);
  assert.equal(set.data.volume.percent, 25, 'the answer is the readback, not the request');
  const badLevel = await f.request('phone/device/volume', 'POST', {stream: 'music', level: 101});
  assert.equal(badLevel.status, 400);
  const badStream = await f.request('phone/device/volume', 'POST', {stream: 'speaker', level: 10});
  assert.equal(badStream.status, 400);
  const badAnnounce = await f.request('camera/announce', 'POST', {text: 'hi', volume: 999});
  assert.equal(badAnnounce.status, 400, 'an out-of-range announce volume is refused');
});
