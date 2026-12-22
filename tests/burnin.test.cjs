'use strict';
// BURNIN-R1: the standby burn-in protection is a visible setting again, in the Android app
// Settings and in the dashboard, with modes the code really applies (move / dim / both),
// an interval and intensity. A saved state is only shown after the server re-reads it.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const {createMockServer} = require('./dashboard-mock/server.cjs');

const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');
const html = read('app/src/main/assets/dashboard.html');
const i18n = read('app/src/main/assets/dashboard-i18n.js');
const burnIn = read('app/src/main/java/dev/phoneserver/BurnIn.kt');

test('the standby screen really applies the mode, interval and intensity', () => {
  assert.match(burnIn, /enum class Mode \{ MOVE, DIM, MOVE_DIM \}/);
  assert.match(burnIn, /fun interval\(raw: Int\): Int = raw\.coerceIn/);
  assert.match(burnIn, /fun intensity\(raw: Int\): Int = raw\.coerceIn/);
  assert.match(burnIn, /fun amplitudeDp\(raw: Int\): Int = 8 \+ intensity\(raw\) \* 2/);
  assert.match(burnIn, /fun brightness\(mode: Mode, raw: Int\): Float/);
  const main = read('app/src/main/java/dev/phoneserver/MainActivity.kt');
  assert.match(main, /BurnIn\.step\(standbySince, now, cfg\.burnInInterval\)/, 'the interval drives the drift step');
  assert.match(main, /screenBrightness = BurnIn\.brightness\(BurnIn\.mode\(cfg\.burnInMode\), cfg\.burnInIntensity\)/, 'the mode and intensity drive the brightness');
  assert.match(main, /BurnIn\.amplitudeDp\(cfg\.burnInIntensity\)/, 'the intensity widens the walk');
  assert.match(main, /if \(!BurnIn\.moves\(BurnIn\.mode\(cfg\.burnInMode\)\)\)/, 'dim-only keeps the clock still');
  const settings = read('app/src/main/java/dev/phoneserver/SettingsActivity.kt');
  for (const id of ['settings_burn_in_mode', 'settings_burn_in_interval', 'settings_burn_in_intensity'])
    assert.ok(settings.includes(id), `${id} is a visible Settings row`);
  assert.match(settings, /burnInMode\.setVisible\(cfg\.burnInProtection\)/);
});

test('Android strings exist in EN, AR and PT-BR for the new rows', () => {
  for (const dir of ['values', 'values-ar', 'values-pt-rBR']) {
    const strings = read(`app/src/main/res/${dir}/strings.xml`);
    for (const key of ['settings_burn_in_mode', 'settings_burn_in_mode_move', 'settings_burn_in_mode_dim',
      'settings_burn_in_mode_both', 'settings_burn_in_interval', 'settings_burn_in_intensity', 'settings_burn_in_note'])
      assert.ok(strings.includes(`name="${key}"`), `${dir} ${key}`);
  }
});

test('the dashboard exposes the setting with a live preview and honest scope notes', () => {
  assert.match(html, /id="burnInCard"/);
  assert.match(html, /id="burnInPreview"/);
  assert.match(html, /data-act="burnInSave"/);
  assert.match(html, /api\('power\/burn-in'/);
  assert.match(html, /\$\{burnInCard\}/);
  assert.match(html, /Polls\.register\('burnin-preview', 1500, /, 'the live preview runs through the central poll coordinator');
  assert.doesNotMatch(html, /burnInPreviewTimer/, 'no standalone setInterval poller is left');
  assert.match(html, /s\.burnIn/);
  assert.match(html, /id:'burnin'/, 'the feature index has a burn-in row');
  for (const key of ['burnin.title', 'burnin.hint', 'burnin.preview', 'burnin.save', 'burnin.saved',
    'burnin.notApplied', 'burnin.mode.move', 'burnin.mode.dim', 'burnin.mode.move_dim'])
    assert.equal(i18n.split(`'${key}'`).length - 1, 3, `${key} in en/ar/pt-BR`);
});

test('the mock saves and re-reads the protection settings', async t => {
  const server = createMockServer({log: () => {}});
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  t.after(() => { server.closeAllConnections(); server.close(); });
  const base = `http://127.0.0.1:${server.address().port}/api`;
  const h = {Authorization: 'Bearer demo', 'Content-Type': 'application/json'};
  const first = await (await fetch(base + '/power', {headers: h})).json();
  assert.equal(first.burnIn.enabled, true);
  assert.equal(first.burnIn.mode, 'move_dim');
  assert.deepEqual(first.burnIn.intervals, [1, 2, 5, 10]);
  const saved = await (await fetch(base + '/power/burn-in', {method: 'POST', headers: h,
    body: JSON.stringify({mode: 'dim', intensity: 9, interval: 5, standbyMinutes: 5, enabled: false})})).json();
  assert.equal(saved.burnIn.mode, 'dim');
  assert.equal(saved.burnIn.intensity, 9);
  const after = await (await fetch(base + '/power', {headers: h})).json();
  assert.equal(after.burnIn.mode, 'dim');
  assert.equal(after.burnIn.enabled, false);
  assert.equal(after.burnIn.interval, 5);
  assert.equal((await fetch(base + '/power/burn-in', {method: 'POST', headers: h, body: JSON.stringify({mode: 'nope'})})).status, 400);
  assert.equal((await fetch(base + '/power/burn-in', {method: 'POST', headers: h, body: JSON.stringify({intensity: 11})})).status, 400);
});

test('the pure Kotlin test covers modes, clamping, interval, amplitude and brightness', () => {
  const test = read('app/src/test/java/dev/phoneserver/BurnInTest.kt');
  for (const name of ['modesSayWhatTheyActuallyDo', 'intervalAndIntensityAreClamped', 'theIntervalChangesHowOftenTheClockMoves', 'dimmingIsDarkerWithMoreIntensityAndAbsentInMoveOnly'])
    assert.ok(test.includes(name), name);
});
