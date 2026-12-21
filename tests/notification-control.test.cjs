'use strict';
// DEVICE-CONTROL §3 / REQ-040: notification inbox verification + per-app allow/mute control.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');
const inbox = read('app/src/main/java/dev/phoneserver/NotificationInbox.kt');
const core = read('app/src/main/java/dev/phoneserver/NotificationInboxCore.kt');
const manifest = read('app/src/main/AndroidManifest.xml');
const html = read('app/src/main/assets/dashboard.html');
const i18n = read('app/src/main/assets/dashboard-i18n.js');

test('the notification listener is bound and the inbox reports access state', () => {
  assert.match(manifest, /android:name="\.NotificationInboxListenerService"[\s\S]*?BIND_NOTIFICATION_LISTENER_SERVICE/);
  assert.match(manifest, /android\.service\.notification\.NotificationListenerService/);
  assert.match(inbox, /isNotificationListenerAccessGranted/);
  assert.match(inbox, /r\.method == "GET" && seg == listOf\("access"\)/);
  assert.match(inbox, /open-access/);
  assert.match(html, /phone\.notifications\.accessOk/);
  assert.match(html, /phone\.notifications\.accessMissing/);
  assert.match(html, /data-act="notifAccess"/);
});

test('per-app allow/mute is pure, persisted, audited and enforced before capture', () => {
  assert.match(core, /enum class AppMode/);
  assert.match(core, /fun shouldCapture/);
  assert.match(core, /fun notifyPolicyFor/);
  assert.match(core, /NotifyPolicyCore\.Policy\.NEVER/);
  assert.match(inbox, /fun policyStatus/);
  assert.match(inbox, /fun setAppPolicy/);
  assert.match(inbox, /r\.method == "GET" && seg == listOf\("policies"\)/);
  assert.match(inbox, /r\.method == "POST" && seg == listOf\("policies"\)/);
  assert.match(inbox, /PhoneAudit\.append\(context, JSONObject\(\)\.put\("kind", "notification\.policy"\)/);
  assert.match(inbox, /if \(!NotificationInbox\.shouldCapture\(this, sbn\.packageName\)\) return/);
  assert.match(inbox, /if \(!shouldCapture\(context, sbn\.packageName\)\) return null/);
  assert.match(core, /if \(mode == AppMode\.ALLOW\) policies\.remove\(pkg\) else policies\[pkg\] = AppMode\.MUTE/);
});

test('the dashboard exposes per-app allow/mute controls in en/ar/pt', () => {
  assert.match(html, /data-act="notifPolicy"/);
  assert.match(html, /notifications\/policies/);
  assert.match(html, /notifPolicy\(b\)/);
  for (const key of ['phone.notifications.perApp', 'phone.notifications.policyHint', 'phone.notifications.allow',
    'phone.notifications.mute', 'phone.notifications.muted', 'phone.notifications.policySaved'])
    assert.equal(i18n.split(`'${key}'`).length - 1, 3, `${key} in en/ar/pt`);
});

test('the device-control security review gate is recorded with residual checks', () => {
  const review = read('docs/SECURITY-REVIEW-DEVICE-CONTROL.md');
  const program = read('docs/DEVICE-CONTROL-PROGRAM.md');
  assert.match(review, /CONDITIONAL PASS/);
  assert.match(review, /STRIDE/);
  assert.match(review, /Restricted numbers never reveal/);
  assert.match(review, /Per-app mute enforced before capture/);
  assert.match(review, /device checks owed/i);
  assert.match(program, /REQ-040 phase 2 acceptance 3\.1–3\.6 status/);
  assert.match(program, /3\.6 \| Mirror cast/);
});
