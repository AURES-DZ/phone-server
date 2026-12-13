'use strict';
// Phone Control: install an APK streamed from the dashboard, without buffering it in memory.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');

test('the APK upload is streamed into a PackageInstaller session', () => {
  const dashboard = read('app/src/main/java/dev/phoneserver/Dashboard.kt');
  assert.match(dashboard, /phoneControl\.installApk\(name, r\.length\)/);
  assert.match(dashboard, /r\.bodyTo\(out\)/);
  assert.match(dashboard, /r\.query\["name"\]/);

  const control = read('app/src/main/java/dev/phoneserver/PhoneControl.kt');
  assert.match(control, /fun installApk\(name: String, size: Long, write: \(OutputStream\) -> Unit\)/);
  assert.match(control, /session\.openWrite\("base\.apk", 0, size\)/);
  assert.match(control, /abandonSession\(id\)/);
  assert.match(control, /class ApkHeaderStream/);
  assert.match(control, /starts with PK|must start with PK/);
  assert.match(control, /300L \* 1024 \* 1024/);
});

test('the Apps pane offers the APK picker and the one-time install switch', () => {
  const html = read('app/src/main/assets/dashboard.html');
  assert.match(html, /id="apkFile"/);
  assert.match(html, /type="file"[^>]*accept="\.apk/);
  assert.match(html, /data-act="apkInstall"/);
  assert.match(html, /data-act="apkPerm"/);
  assert.match(html, /apiRaw\('phone\/apps\/install'/);
  assert.match(html, /phone\/apps\/install-permission/);
  assert.match(html, /async function apiRaw\(/);
});

test('the APK install copy is translated in every catalogue', () => {
  const i18n = read('app/src/main/assets/dashboard-i18n.js');
  for (const key of ['phone.app.installTitle', 'phone.app.install', 'phone.app.installHint', 'phone.app.permOpened', 'phone.presets.title']) {
    assert.equal(i18n.split(`'${key}':`).length - 1, 3, `${key} must exist in en, ar and pt-BR`);
  }
});
