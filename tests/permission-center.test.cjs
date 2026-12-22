'use strict';
// PERM-R1: one honest Permissions Center over the existing 35-entry catalog, a Grant-All
// wizard that only turns green from a fresh Android check, OEM background guidance, and the
// same states/actions on the Android side. Prompted by the owner: permission failures were
// confusing and had to be hunted through Android settings.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const {createMockServer} = require('./dashboard-mock/server.cjs');

const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');
const html = read('app/src/main/assets/dashboard.html');
const i18n = read('app/src/main/assets/dashboard-i18n.js');
const core = read('app/src/main/java/dev/phoneserver/PermissionCore.kt');
const center = read('app/src/main/java/dev/phoneserver/PermissionCenter.kt');

test('the center reuses the manifest catalog instead of duplicating it', () => {
  assert.match(core, /for \(e in PermissionAuditCore\.CATALOG\)/, 'the matrix iterates the one catalog');
  assert.doesNotMatch(core, /<uses-permission/, 'no second manifest parser');
  assert.match(center, /PermissionAuditCore\.RUNTIME_CORE/, 'runtime checks come from the shared catalog');
  assert.match(core, /purposeAr/, 'every item carries an Arabic purpose');
  assert.match(core, /special:overlay/);
  assert.match(core, /DEVICE_CONTROL/);
});

test('every new Permissions Center string is translated in EN, AR and PT-BR', () => {
  const keys = ['phone.perm.grantedCount', 'phone.perm.requiredMissing', 'phone.perm.optionalMissing', 'phone.perm.required',
    'phone.perm.state.granted', 'phone.perm.state.denied', 'phone.perm.state.not_asked', 'phone.perm.state.restricted',
    'phone.perm.state.unsupported', 'phone.perm.group.camera', 'phone.perm.group.special', 'phone.perm.group.phone',
    'phone.perm.special.overlay', 'phone.perm.special.notification_listener', 'phone.perm.special.accessibility',
    'phone.perm.special.exact_alarm', 'phone.perm.wizard.open', 'phone.perm.wizard.title', 'phone.perm.wizard.step',
    'phone.perm.wizard.skip', 'phone.perm.wizard.recheck', 'phone.perm.wizard.done', 'phone.perm.wizard.hint',
    'phone.perm.stillMissing', 'phone.perm.noneMissing', 'phone.perm.oem.title', 'phone.perm.oem.noLink',
    'phone.perm.showDeviceControl', 'phone.perms.oemPosted'];
  for (const key of keys) assert.equal(i18n.split(`'${key}'`).length - 1, 3, `${key} in en/ar/pt-BR`);
  // The still-missing line keeps its placeholder in every catalogue.
  const lines = [...i18n.matchAll(/'phone\.perm\.stillMissing': '([^']*)'/g)].map(m => m[1]);
  assert.equal(lines.length, 3);
  for (const line of lines) assert.ok(line.includes('${names}'), line);
});

test('the dashboard renders the matrix and a wizard that never advances on a tap alone', () => {
  const start = html.indexOf('let permShowDevice');
  const end = html.indexOf('// ---- Guided permissions tour', start);
  const perms = html.slice(start, end);
  assert.match(perms, /api\('phone\/permissions'\)/, 'the existing endpoint is reused');
  assert.match(perms, /renderTour\(s\)/, 'the existing tour still renders');
  assert.match(perms, /center\.items/);
  assert.match(perms, /permWizardBox\(center\)/);
  assert.match(perms, /data-perm-wizard-open/);
  assert.match(perms, /data-oem-id/);
  assert.match(perms, /phone\.perm\.stillMissing/);
  assert.match(perms, /aria-label=/, 'grant buttons are labelled');
  const wiz = html.slice(html.indexOf('function permWizardBox'), html.indexOf('async function renderPermissions'));
  assert.match(wiz, /center\.wizard/, 'the order comes from the server');
  assert.doesNotMatch(wiz, /\.state\s*=\s*'granted'/, 'a tap never sets a green state locally');
  assert.match(html, /async permOem\(b\)/);
  assert.match(html, /api\('phone\/permissions\/oem'/);
});

test('the Android side checks, opens and never claims a grant', () => {
  assert.match(center, /fun snapshot\(/);
  assert.match(center, /fun items\(/);
  assert.match(center, /fun openSettings\(/);
  assert.match(center, /fun requestRuntime\(/);
  assert.match(center, /PhonePermissionActivity::class\.java/, 'the existing runtime screen is reused');
  assert.match(center, /markAsked\(/);
  assert.match(center, /"ok", opened/, 'ok means a screen opened, not a grant');
  assert.match(read('app/src/main/java/dev/phoneserver/SettingsActivity.kt'), /permissionsSheet\(\)/);
  const strings = ['values', 'values-ar', 'values-pt-rBR']
    .map(d => read(`app/src/main/res/${d}/strings.xml`)).join('\n');
  for (const key of ['settings_permissions_center', 'settings_permissions_center_body', 'settings_permissions_state'])
    assert.equal(strings.split(`name="${key}"`).length - 1, 3, `${key} in en/ar/pt-BR`);
});

test('the mock returns the center and answers grant and OEM actions', async t => {
  const server = createMockServer({log: () => {}});
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  t.after(() => { server.closeAllConnections(); server.close(); });
  const base = `http://127.0.0.1:${server.address().port}/api/phone`;
  const h = {Authorization: 'Bearer demo', 'Content-Type': 'application/json'};
  const s = await (await fetch(base + '/permissions', {headers: h})).json();
  assert.ok(Array.isArray(s.center.items) && s.center.items.length > 0);
  assert.ok(Array.isArray(s.center.wizard));
  assert.ok(s.center.summary.total >= s.center.summary.granted);
  assert.ok(s.center.oem[0].path);
  assert.ok(Array.isArray(s.oemScreens) && s.oemScreens.length > 0);
  const req = await (await fetch(base + '/permissions/request', {method: 'POST', headers: h,
    body: JSON.stringify({name: 'android.permission.CAMERA'})})).json();
  assert.match(req.message, /CAMERA/);
  const oem = await (await fetch(base + '/permissions/oem', {method: 'POST', headers: h,
    body: JSON.stringify({id: 'battery-list'})})).json();
  assert.equal(oem.ok, true);
});

test('the pure Kotlin core is unit-tested for the matrix rules', () => {
  const test = read('app/src/test/java/dev/phoneserver/PermissionCoreTest.kt');
  for (const name of ['theMatrixCoversEveryManifestPermissionAndTheSpecialExtras', 'statesFollowAndroidVersionAndRealChecks',
    'deviceControlPermissionsStayOptionalUntilTheFeatureIsEnabled', 'theWizardDoesRuntimeFirstThenSpecialInGroupOrder',
    'theSummaryAndStillMissingAreCountedFromTheMatrix', 'oemGuidanceIsHonestAboutDeepLinks', 'jsonCarriesTheItemsSummaryWizardAndOem'])
    assert.ok(test.includes(name), name);
});
