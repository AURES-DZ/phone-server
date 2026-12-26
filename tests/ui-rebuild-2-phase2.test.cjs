'use strict';
// REQ-202140 Phase 2: Android 5-destination structural navigation, contextual module
// primary action from ServiceControlCore/ModuleReadinessCore, and consolidated settings.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');
const src = f => read(`app/src/main/java/dev/phoneserver/${f}`);

test('Android navigation has exactly five destinations in order and maps activities', () => {
  const core = src('AndroidNavCore.kt');
  for (const id of ['home', 'devices', 'apps', 'activity', 'settings'])
    assert.ok(core.includes(`"${id}"`), id);
  assert.match(core, /val DESTINATIONS = listOf\(/);
  assert.match(core, /fun selectedId\(/);
  const testKt = read('app/src/test/java/dev/phoneserver/AndroidNavCoreTest.kt');
  for (const fn of ['fiveDestinationsInOrder', 'activityMapsToSelectedDestination', 'consolidatedEntryPointsStayCanonical'])
    assert.ok(testKt.includes(fn), fn);
  const ui = src('MobileUi.kt');
  assert.match(ui, /AndroidNavCore\.DESTINATIONS/);
  assert.match(ui, /val on = target == selected/);
  assert.ok(ui.includes('ActivityActivity::class.java'));
  assert.ok(!ui.includes('Triple(activity.getString(R.string.nav_apps), Icon.Apps, AppsActivity::class.java)'));
  assert.match(src('MainActivity.kt'), /design\.page\(MainActivity::class\.java, getString\(R\.string\.nav_home\)/);
  assert.match(src('ClusterActivity.kt'), /design\.page\(ClusterActivity::class\.java, getString\(R\.string\.nav_devices\)/);
  const manifest = read('app/src/main/AndroidManifest.xml');
  assert.match(manifest, /android:name="\.ActivityActivity"/);
});

test('Activity destination exists, is localized, and renders real job/service output', () => {
  const act = src('ActivityActivity.kt');
  assert.match(act, /class ActivityActivity : MobileActivity\(\)/);
  assert.match(act, /design\.page\(ActivityActivity::class\.java, getString\(R\.string\.nav_activity\)/);
  assert.match(act, /Jobs\.running/);
  assert.match(act, /\.log\.tail\(/);
  assert.match(act, /R\.string\.activity_now/);
  assert.match(act, /R\.string\.activity_recent/);
  assert.ok(read('tests/i18n-migrated.txt').includes('app/src/main/java/dev/phoneserver/ActivityActivity.kt'));
  for (const file of ['values', 'values-pt-rBR', 'values-ar']) {
    const xml = read(`app/src/main/res/${file}/strings.xml`);
    for (const key of ['nav_home', 'nav_devices', 'nav_activity', 'activity_subtitle', 'activity_now',
      'activity_idle', 'activity_recent', 'activity_recent_body', 'activity_empty'])
      assert.match(xml, new RegExp(`<string name="${key}">[^<]+</string>`), `${key} in ${file}`);
  }
});

test('contextual module primary action derives from ServiceControlCore and ModuleReadinessCore', () => {
  const core = src('ModuleActionCore.kt');
  for (const token of ['ServiceControlCore.switchOn(', 'ModuleReadinessCore', 'fun decide(', 'enum class Action'])
    assert.ok(core.includes(token), token);
  const testKt = read('app/src/test/java/dev/phoneserver/ModuleActionCoreTest.kt');
  for (const fn of ['installedStoppedStartsAndRunningOpens', 'blockedAndBusyStayManage', 'updateAndDisabledPrecedeRuntime', 'serviceStateNeverInferredFromSwitchAlone'])
    assert.ok(testKt.includes(fn), fn);
  const apps = src('AppsActivity.kt');
  assert.match(apps, /ModuleActionCore\.decide\(ModuleActionCore\.Input\(/);
  assert.match(apps, /ModuleReadinessCore\.Readiness\(/);
  assert.match(apps, /ServiceControlCore\.parseState\(/);
  assert.match(apps, /R\.string\.apps_start\)/);
  assert.match(apps, /R\.string\.apps_turn_on\)/);
  assert.match(apps, /c\.turnOn\.isEnabled = !busy && !blocked/);
  assert.match(apps, /c\.install\.isEnabled = !busy && !blocked/);
  assert.match(apps, /c\.open\.isEnabled = !blocked/);
  for (const file of ['values', 'values-pt-rBR', 'values-ar']) {
    const xml = read(`app/src/main/res/${file}/strings.xml`);
    for (const key of ['apps_turn_on', 'apps_start', 'apps_starting'])
      assert.match(xml, new RegExp(`<string name="${key}">[^<]+</string>`), `${key} in ${file}`);
  }
});

test('settings canonical groups remove duplicate entry points', () => {
  const settings = src('SettingsActivity.kt');
  assert.equal((settings.match(/R\.string\.settings_cluster\)/g) || []).length, 1, 'one cluster row label');
  assert.equal((settings.match(/R\.string\.settings_cluster_body\)/g) || []).length, 1, 'one cluster row body');
  assert.match(settings, /ClusterActivity\.open\(this\)/);
  assert.doesNotMatch(settings, /DashboardActivity\.open\(this, "cluster"\)/);
  assert.equal((settings.match(/R\.string\.settings_terminal\)/g) || []).length, 1, 'one terminal destination row');
  assert.equal((settings.match(/R\.string\.settings_terminal_body\)/g) || []).length, 1, 'one terminal destination body');
  assert.doesNotMatch(settings, /DashboardActivity\.open\(this, "updates"\)/);
  assert.doesNotMatch(settings, /R\.string\.settings_update, getString\(R\.string\.settings_update_body\)/);
  const main = src('MainActivity.kt');
  assert.doesNotMatch(main, /R\.string\.settings_notif_channel/);
  assert.match(settings, /R\.string\.settings_notif_channel/);
});
