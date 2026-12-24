'use strict';
// MSC-R1 Phase 0: the audit map must stay true - every file and route it names exists.
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');

const doc = fs.readFileSync('docs/MSC-R1-PHASE0-AUDIT.md', 'utf8');

test('the Phase 0 audit exists and classifies every capability', () => {
  assert.match(doc, /REAL/);
  assert.match(doc, /PARTIAL/);
  assert.match(doc, /MISSING/);
  assert.match(doc, /Normalized item contract/);
  assert.match(doc, /Playwright/);
  // No unified section yet (honest): the audit must not claim it exists.
  assert.match(doc, /no Communications section/i);
});

test('every route named in the audit exists in the Android routes', () => {
  const routesFile = fs.readFileSync('app/src/main/java/dev/phoneserver/DashboardCallsMessagesRoutes.kt', 'utf8');
  for (const seg of ['listOf("phone", "calllog")', 'listOf("phone", "messages")',
    'listOf("phone", "messages", "read")', 'listOf("phone", "messages", "delete")',
    'listOf("phone", "messages", "default-app")', 'listOf("phone", "call")', 'listOf("phone", "sms")',
    'listOf("phone", "telephony", "audit")', 'listOf("phone", "permissions")']) {
    assert.ok(routesFile.includes(seg), `route source has ${seg}`);
  }
  const notify = fs.readFileSync('app/src/main/java/dev/phoneserver/DashboardNotifyRoutes.kt', 'utf8');
  assert.match(notify, /notificationInbox\.handle/);
  const overview = fs.readFileSync('app/src/main/java/dev/phoneserver/DashboardOverviewRoutes.kt', 'utf8');
  assert.match(overview, /telephonyCallState/);
});

test('every model file named in the audit exists', () => {
  for (const file of ['CallLogCore.kt', 'SmsCore.kt', 'PhoneTelephony.kt', 'NotificationInboxCore.kt',
    'NotificationInbox.kt', 'Cluster.kt', 'PermissionCore.kt', 'ApprovalCore.kt', 'CallStateCore.kt', 'PhoneControl.kt']) {
    assert.ok(fs.existsSync(`app/src/main/java/dev/phoneserver/${file}`), `${file} exists`);
  }
  for (const view of ['data-view="phone"', 'data-view="devices"', 'registerPage(\'phone\'']) {
    assert.ok(fs.readFileSync('app/src/main/assets/dashboard.html', 'utf8').includes(view), `dashboard has ${view}`);
  }
});
