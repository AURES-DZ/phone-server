'use strict';
// REQ-20261220-004: per-device notifications / call log / messages / guarded calls and SMS,
// authenticated per-node routes, confirm-on-phone + audit, honest unavailable states, and the
// same controls visible in the app UI (web tabs + native Cluster screen links).
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');
const dash = read('app/src/main/assets/dashboard.html');
const i18n = read('app/src/main/assets/dashboard-i18n.js');
const manifest = read('app/src/main/AndroidManifest.xml');
const strings = ['values', 'values-ar', 'values-pt-rBR'].map(l => read(`app/src/main/res/${l}/strings.xml`));

test('telephony data plane exists with real permissions and confirm activities', () => {
  const t = read('app/src/main/java/dev/phoneserver/PhoneTelephony.kt');
  for (const fn of ['fun readCallLog', 'fun readSms', 'fun requestCall', 'fun requestSms', 'fun confirmPending', 'fun permissionStatus'])
    assert.ok(t.includes(fn), `provider has ${fn}`);
  for (const perm of ['READ_CALL_LOG', 'READ_SMS', 'RECEIVE_SMS', 'SEND_SMS', 'CALL_PHONE', 'READ_PHONE_STATE'])
    assert.match(manifest, new RegExp(`android.permission.${perm}`), `manifest declares ${perm}`);
  for (const activity of ['PhonePermissionActivity', 'PhoneConfirmActivity'])
    assert.match(manifest, new RegExp(`activity android:name="\\.${activity}"`), `manifest declares ${activity}`);
  assert.match(t, /PhoneCallCore\.MODE_DIAL/, 'dial fallback mode is labelled');
  assert.match(t, /PhoneCallCore\.MODE_CALL/, 'opt-in placement mode exists');
  assert.match(t, /postConfirmNotification/, 'calls/SMS post an on-phone confirmation');
  assert.match(t, /PhoneAudit\.append/, 'actions are audited');
  const control = read('app/src/main/java/dev/phoneserver/PhoneControl.kt');
  assert.match(control, /PhoneCallCore\.denyReason\(cmd\)/, 'generic shell refuses telecom patterns');
  assert.match(control, /PhoneControlCore\.matrix\(shizuku, owner, admin, Root\.available, permissions\)/, 'capability matrix sees telephony grants');
});

test('dashboard exposes per-node telephony routes and the device identity proxy path', () => {
  const d = require('./helpers/dashboard-source.cjs');
  for (const route of ['"phone", "telephony", "status"', '"phone", "telephony", "permissions"', '"phone", "telephony", "placement"', '"phone", "calllog"', '"phone", "messages"', '"phone", "call"', '"phone", "sms"', '"phone", "telephony", "audit"'])
    assert.ok(d.includes(route), `dashboard route ${route}`);
  assert.match(d, /\/api\/nodes\/.*proxy/s, 'the authenticated node proxy remains the per-device transport');
});

test('web UI has notifications, call log, messages and calls tabs with confirm/audit copy', () => {
  for (const tab of ['notifications', 'calllog', 'messages']) {
    assert.match(dash, new RegExp(`data-phone-tab="${tab}"`), `tab ${tab}`);
    assert.match(dash, new RegExp(`data-phone-pane="${tab}"[^>]*id="phonePane-${tab}"`), `pane ${tab}`);
  }
  assert.match(dash, /data-act="telDial"/);
  assert.match(dash, /data-act="telCall"/);
  assert.match(dash, /data-act="telSms"/);
  assert.match(dash, /data-act="telPermissions"/);
  // CALLSUX-R1 made both queries follow the UI's filter state; the default stays 50.
  assert.match(dash, /phone\/calllog\?limit=\$\{u\.limit\}/);
  assert.match(dash, /calls: \{[^}]*limit: 50/);
  assert.match(dash, /phone\/messages\?tier=\$\{encodeURIComponent\(u\.tier\)\}/);
  assert.match(dash, /sms: \{[^}]*tier: stored\('ps\.smsTier'\) \|\| 'full'[^}]*limit: 50/);
  assert.match(dash, /confirm on the phone|confirmed on the phone first/i);
  for (const key of ['phone.tab.calllog', 'phone.tab.messages', 'phone.tab.notifications', 'phone.calllog.reveal',
    'phone.call.reason.placementOff', 'phone.sms.reason.needPermission', 'phone.telephony.needCallLogPermission',
    'phone.telephony.needSmsPermission', 'phone.confirm.reason.expired', 'phone.cap.needPermission'])
    assert.equal(i18n.split(`'${key}'`).length - 1, 3, `${key} in en/ar/pt`);
});

test('native Cluster screen shows live fields and full-control entries', () => {
  const c = read('app/src/main/java/dev/phoneserver/ClusterActivity.kt');
  assert.match(c, /fun liveBits/);
  assert.match(c, /lastSeenAgeMs/);
  assert.match(c, /CPU /);
  assert.match(c, /notifications/);
  assert.match(c, /job:/);
  assert.match(c, /cluster_live_controls/);
  assert.match(c, /DashboardActivity\.open\(this, pageName\)/);
  for (const key of ['cluster_live_controls', 'cluster_live_notifications', 'cluster_live_calllog', 'cluster_live_messages', 'cluster_live_calls', 'cluster_live_stale'])
    for (const xml of strings) assert.ok(xml.includes(`name="${key}"`), `${key} in all string catalogues`);
});
