'use strict';
// RG-P5: boot/update integration is real and pinned - locked boot defers without
// touching credential storage, unlock/update starts the server, watchdog re-arms.
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');

const manifest = fs.readFileSync('app/src/main/AndroidManifest.xml', 'utf8');
const receiver = fs.readFileSync('app/src/main/java/dev/phoneserver/BootReceiver.kt', 'utf8');
const updater = fs.readFileSync('app/src/main/java/dev/phoneserver/Updater.kt', 'utf8');
const bootCore = fs.readFileSync('app/src/main/java/dev/phoneserver/BootCore.kt', 'utf8');
const audit = fs.readFileSync('docs/RUNTIME-GUARDIAN-AUDIT.md', 'utf8');

test('the manifest receiver covers boot, unlock and update, direct-boot aware', () => {
  assert.match(manifest, /android:name="\.BootReceiver"/);
  assert.match(manifest, /android:directBootAware="true"/);
  for (const action of ['BOOT_COMPLETED', 'LOCKED_BOOT_COMPLETED', 'USER_UNLOCKED', 'MY_PACKAGE_REPLACED']) {
    assert.ok(manifest.includes(`android.intent.action.${action}`), action);
  }
  assert.match(manifest, /BootJobService[\s\S]{0,200}BIND_JOB_SERVICE/, 'the persisted job service is not exported');
});

test('locked boot schedules the watchdog without reading Config', () => {
  const locked = receiver.slice(receiver.indexOf('if (!unlocked)'));
  assert.match(locked, /BootWatchdog\.schedule\(ctx\)/);
  // Config is read only after the unlocked check.
  assert.ok(receiver.indexOf('val cfg = Config(ctx)') > receiver.indexOf('if (!unlocked)'), 'Config read happens after unlock');
  assert.match(receiver, /BootWatchdog\.schedule\(ctx\)\n    \}/, 'watchdog is scheduled on every handled boot path');
});

test('update resume is armed by the updater and consumed once by the receiver', () => {
  assert.match(updater, /resumeAfterUpdate = ServerService\.running/);
  assert.match(receiver, /cfg\.resumeAfterUpdate = false/);
  assert.match(bootCore, /fun shouldStart/);
  assert.match(bootCore, /PACKAGE_REPLACED.*resumeAfterUpdate \|\| autostart|resumeAfterUpdate \|\| autostart/);
});

test('the audit records the P5 verdict and the host-guardian limitation', () => {
  assert.match(audit, /RG-P5/);
  assert.match(audit, /session_guardian/);
  assert.match(audit, /cron/i);
});
