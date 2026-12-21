'use strict';
// REQ-20261219-015: the pure permission audit catalog must cover every uses-permission in the
// manifest (including telephony from device control), and the daily summary must stay a single
// once-per-day notification scheduled with a persisted 24h job.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');
const manifest = read('app/src/main/AndroidManifest.xml');
const core = read('app/src/main/java/dev/phoneserver/PermissionAuditCore.kt');
const audit = read('app/src/main/java/dev/phoneserver/PermissionAudit.kt');

test('the permission catalog matches every manifest permission', () => {
  const manifestPerms = new Set([...manifest.matchAll(/<uses-permission android:name="([^"]+)"/g)].map(m => m[1]));
  const catalogPerms = new Set([...core.matchAll(/Entry\("([^"]+)",/g)].map(m => m[1]));
  assert.deepEqual([...catalogPerms].sort(), [...manifestPerms].sort(), 'catalog and manifest permissions match');
  for (const perm of ['READ_CALL_LOG', 'READ_SMS', 'RECEIVE_SMS', 'SEND_SMS', 'CALL_PHONE', 'READ_PHONE_STATE']) {
    assert.match(core, new RegExp(`Entry\\("android\\.permission\\.${perm}", Kind\\.RUNTIME, true\\)`), `${perm} is a core runtime permission`);
  }
  assert.match(core, /CATALOG\.size == 35/);
});

test('the daily audit is one summary notification, capped once per day and scheduled 24h', () => {
  assert.match(core, /lastNotifyDay != null && lastNotifyDay == todayDay/);
  assert.match(core, /Decision\.SUPPRESS/);
  assert.match(audit, /Notify\.decideFor\(/);
  assert.match(audit, /setPeriodic\(TimeUnit\.HOURS\.toMillis\(24\)\)/);
  assert.match(audit, /setPersisted\(true\)/);
  assert.match(audit, /fireNotification\(context, decision\.missingCount\)/);
  assert.match(audit, /findMissingPermissions\(context\)/);
  assert.match(audit, /RUNTIME_CORE/);
  for (const file of ['values', 'values-ar', 'values-pt-rBR']) {
    const strings = read(`app/src/main/res/${file}/strings.xml`);
    for (const key of ['perm_missing_title', 'perm_missing_body', 'perm_audit_channel']) assert.ok(strings.includes(`name="${key}"`), `${file} ${key}`);
  }
});
