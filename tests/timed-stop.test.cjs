'use strict';
// REQ-20261223-120: timed-stop existing-service completion.
// Audit table first, then ONE unified service built from existing pieces: pure planner
// (TimedStopCore), single Android executor (TimedStop), real settings wiring, dashboard card,
// i18n and mock parity. Fire timing on a real phone stays NOT VERIFIED.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const {createMockServer} = require('./dashboard-mock/server.cjs');

const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');
const audit = read('docs/TIMED-STOP-AUDIT.md');
const core = read('app/src/main/java/dev/phoneserver/TimedStopCore.kt');
const timed = read('app/src/main/java/dev/phoneserver/TimedStop.kt');
const config = read('app/src/main/java/dev/phoneserver/Config.kt');
const routes = read('app/src/main/java/dev/phoneserver/DashboardSettingsRoutes.kt');
const manifest = read('app/src/main/AndroidManifest.xml');
const boot = read('app/src/main/java/dev/phoneserver/BootReceiver.kt');
const service = read('app/src/main/java/dev/phoneserver/ServerService.kt');
const html = read('app/src/main/assets/dashboard.html');
const i18n = read('app/src/main/assets/dashboard-i18n.js');
const fixtures = read('tests/dashboard-mock/fixtures.cjs');
const mock = read('tests/dashboard-mock/server.cjs');
const jvm = read('app/src/test/java/dev/phoneserver/TimedStopCoreTest.kt');

test('audit-first table maps every existing piece with state and file:line', () => {
  assert.match(audit, /## What exists today/);
  for (const piece of ['Routines.kt', 'RoutinesCore.kt', 'BootWatchdog.kt', 'BootReceiver.kt', 'ServerService.kt',
    'DashboardModuleRoutes.kt', 'dashboard.html', 'BackupScheduleCore.kt', 'DashboardSettingsRoutes.kt', 'PhoneControl.kt',
    'Tailscale.kt', 'AndroidManifest.xml', 'tests/dashboard-mock/server.cjs'])
    assert.ok(audit.includes(piece), `audit names ${piece}`);
  assert.match(audit, /\| Piece \| File:line \| State \|/);
  assert.match(audit, /BROKEN/);
  assert.match(audit, /ONE pure planner/);
  assert.match(audit, /no parallel scheduler/);
  assert.match(audit, /NOT VERIFIED/);
});

test('TimedStopCore keeps pure rules and JVM tests cover arm/fire/cancel/missed fire path', () => {
  for (const fn of ['fun build(', 'fun nextAfter(', 'fun decide(', 'fun resumeAt(', 'fun runDue('])
    assert.ok(core.includes(fn), `TimedStopCore has ${fn}`);
  assert.match(core, /const val MISSED_GRACE_MS/);
  // Audit runs before the stop sink inside the one fire path.
  const runDue = core.slice(core.indexOf('fun runDue('), core.lastIndexOf('}'));
  assert.ok(runDue.indexOf('audit()') > 0 && runDue.indexOf('stop()') > runDue.indexOf('audit()'), 'audit() is called before stop()');
  assert.match(core, /fun runDue\([\s\S]*?nowMs: Long/);
  for (const phrase of ['firePathIsAuditBeforeStopWithFakeClock', 'decideFiresAtMostGraceAndHonorsTimeZone',
    'buildValidatesEveryModeAndBounds', 'nextAfterOnlyRepeatsDailyPlans', 'resumeAtHonorsDelayAndZeroMeansStayStopped'])
    assert.ok(jvm.includes(phrase), `JVM test ${phrase}`);
  assert.match(jvm, /assertTrue\(ran\.fired\)/);
  assert.match(jvm, /assertEquals\(listOf\("audit", "stop"\), order\)/);
});

test('one executor uses existing pieces: Config defaults OFF, AlarmManager fallback, Boot/Service re-arm, canonical stop', () => {
  // Config: default OFF and bounded values.
  assert.match(config, /timed_stop_enabled", false/);
  assert.match(config, /timed_stop_mode", TimedStopCore\.MODE_DAILY/);
  assert.match(config, /timed_stop_time", "23:00"/);
  assert.match(config, /timed_stop_resume_minutes", 0\)\.coerceIn\(0, TimedStopCore\.MAX_RESUME_MINUTES\)/);
  assert.match(config, /timed_stop_resume_at_ms", 0L/);
  // Single executor: exact only when permitted, inexact fallback, never crashes.
  assert.match(timed, /canScheduleExactAlarms/);
  assert.match(timed, /setExactAndAllowWhileIdle/);
  assert.match(timed, /setAndAllowWhileIdle/);
  assert.match(timed, /FLAG_IMMUTABLE/);
  assert.match(timed, /ServerService\.stop\(ctx\)/);
  assert.match(timed, /ServerService\.start\(ctx\)/);
  assert.match(timed, /TimedStopCore\.runDue\(/);
  assert.match(timed, /server\.timed_stop\.fire/);
  assert.match(timed, /server\.timed_stop\.resume/);
  // Audit before canonical stop in executor order.
  const onStop = timed.slice(timed.indexOf('fun onStopAlarm'), timed.indexOf('fun onResumeAlarm'));
  assert.ok(onStop.indexOf('runDue(') > 0 && onStop.indexOf('ServerService.stop(ctx)') > 0);
  // Optional auto-resume survives a one-shot stop (and a reboot): pending instant persisted
  // before stopping, resume checks the pending instant rather than the stop schedule switch,
  // and re-arm keeps a pending resume even when the stop schedule itself is off.
  assert.ok(onStop.indexOf('cfg.timedStopResumeAtMs = resumeAt') > 0);
  assert.ok(onStop.indexOf('cfg.timedStopResumeAtMs = resumeAt') < onStop.indexOf('runDue('));
  const onResume = timed.slice(timed.indexOf('fun onResumeAlarm'), timed.indexOf('class TimedStopReceiver'));
  assert.match(onResume, /if \(cfg\.timedStopResumeAtMs <= 0L\)/);
  assert.match(onResume, /cfg\.timedStopResumeAtMs = 0L/);
  assert.doesNotMatch(onResume, /timedStopEnabled/);
  const rearm = timed.slice(timed.indexOf('fun rearm'), timed.indexOf('fun arm'));
  assert.match(rearm, /val resumeAt = cfg\.timedStopResumeAtMs/);
  assert.match(rearm, /scheduleResumeAt\(ctx, resumeAt\)/);
  assert.match(rearm, /else cancelStopAlarm\(ctx\)/);
  // Re-arm from existing boot receiver and existing service (no new service).
  assert.match(boot, /TimedStop\.rearm\(ctx\)/);
  assert.match(service, /TimedStop\.rearm\(this\)/);
  // Receiver is explicit/non-exported and declared.
  assert.match(manifest, /receiver android:name="\.TimedStopReceiver" android:exported="false"/);
  assert.match(manifest, /dev\.phoneserver\.TIMED_STOP/);
  assert.match(manifest, /dev\.phoneserver\.TIMED_RESUME/);
  assert.doesNotMatch(manifest, /SCHEDULE_EXACT_ALARM/);
  assert.match(timed, /class TimedStopReceiver : BroadcastReceiver/);
  assert.match(timed, /Intent\(ctx, TimedStopReceiver::class\.java\)/);
});

test('settings routes: real timedStop section, confirm-to-enable, validation and audit', () => {
  // settings(), allSettings() include timedStop; saveSettings and saveSection both route here.
  assert.match(routes, /\.put\("timedStop", TimedStop\.status\(ctx\)\)/g);
  assert.match(routes, /if \(body\.has\("timedStop"\)\)/);
  assert.match(routes, /"timedStop" -> applyTimedStop\(values, body\.optBoolean\("confirm", false\)\)/);
  const fn = routes.slice(routes.indexOf('internal fun Dashboard.applyTimedStop'), routes.indexOf('internal fun Dashboard.saveSecuritySection'));
  assert.match(fn, /if \(values\.has\("enabled"\) && values\.opt\("enabled"\) !is Boolean\) return Response\.error\(400/);
  assert.match(fn, /if \(!confirm\) return Response\.error\(400, "Confirm to enable timed stop"\)/);
  assert.match(fn, /TimedStopCore\.build\(/);
  assert.match(fn, /TimedStop\.arm\(ctx\)/);
  assert.match(fn, /TimedStop\.cancel\(ctx\)/);
  assert.match(fn, /cfg\.timedStopResumeAtMs = 0L/);
  assert.match(fn, /server\.timed_stop\.set/);
  // Confirmation is checked before any mutation/arm; cancel disarms without confirm.
  const enableAt = fn.indexOf('if (!confirm)');
  const armAt = fn.indexOf('TimedStop.arm(ctx)');
  assert.ok(enableAt > 0 && armAt > enableAt);
  const cancelAt = fn.indexOf('if (!enabled)');
  assert.ok(cancelAt > 0 && cancelAt < enableAt);
  assert.match(fn.slice(cancelAt, enableAt), /TimedStop\.cancel\(ctx\)/);
});

test('dashboard card sits beside restart with confirm, cancel and lockout warning in three locales', () => {
  const restartAt = html.indexOf('id="serverRestartCard"');
  const cardAt = html.indexOf('id="timedStopCard"');
  assert.ok(restartAt > 0 && cardAt > restartAt, 'timed-stop card follows the restart card');
  assert.ok(cardAt - restartAt < 4000, 'timed-stop card sits next to the restart card');
  const card = html.slice(cardAt, html.indexOf('</div>\n        <h2', cardAt));
  for (const id of ['timedStopStatus', 'timedStopMode', 'timedStopTime', 'timedStopMinutes', 'timedStopAt', 'timedStopResume', 'timedStopCancel'])
    assert.ok(card.includes(`id="${id}"`), `card has ${id}`);
  assert.match(card, /data-act="timedStopSave"/);
  assert.match(card, /data-act="timedStopCancel"/);
  assert.match(card, /data-i18n="timedstop\.lockout"/);
  assert.match(html, /async timedStopSave\(\)/);
  assert.match(html, /async timedStopCancel\(\)/);
  const save = html.slice(html.indexOf('async timedStopSave()'), html.indexOf('async timedStopCancel()'));
  assert.match(save, /await ask\(\{[\s\S]*?danger: true/);
  assert.match(save, /confirm: true/);
  assert.match(save, /timedstop\.lockout/);
  const cancel = html.slice(html.indexOf('async timedStopCancel()'), html.indexOf('async notifAccess()'));
  assert.match(cancel, /timedStop: \{enabled: false\}/);
  assert.match(html, /function timedStopFields\(\)/);
  assert.match(html, /function renderTimedStop\(ts\)/);
  assert.match(html, /renderTimedStop\(data\.timedStop \|\| \{\}\)/);
  // Every timedstop key exists in en, ar and pt-BR.
  const keys = new Set([...i18n.matchAll(/'(timedstop\.[A-Za-z]+)'/g)].map(m => m[1]));
  for (const key of ['timedstop.title', 'timedstop.hint', 'timedstop.lockout', 'timedstop.statusOff', 'timedstop.statusOn',
    'timedstop.modeDaily', 'timedstop.confirmTitle', 'timedstop.confirmText', 'timedstop.enabled', 'timedstop.cancelled'])
    assert.ok(keys.has(key), `i18n defines ${key}`);
  for (const key of keys)
    assert.equal(i18n.split(`'${key}'`).length - 1, 3, `${key} is in en, ar and pt-BR`);
  // Mock parity source has the section and defaults.
  assert.match(fixtures, /timedStop/);
  assert.match(mock, /'timedStop' in b/);
});

async function fixture(t) {
  const server = createMockServer({delayMs: 5, jobStepMs: 1});
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  const base = `http://127.0.0.1:${server.address().port}`;
  t.after(() => { server.closeAllConnections(); server.close(); });
  const request = async (route, method = 'GET', body, auth = true) => {
    const res = await fetch(base + '/api/' + route, {method, headers: {...(auth ? {Authorization: 'Bearer demo'} : {}), ...(body === undefined ? {} : {'Content-Type': 'application/json'})}, body: body === undefined ? undefined : JSON.stringify(body)});
    return {status: res.status, data: await res.json()};
  };
  return {request};
}

test('mock API: timedStop defaults OFF, requires confirm, validates, persists and cancels', async t => {
  const f = await fixture(t);
  const s0 = (await f.request('settings')).data.timedStop;
  assert.equal(s0.enabled, false);
  assert.equal(s0.mode, 'daily');
  assert.equal(s0.time, '23:00');
  assert.equal(s0.resumeMinutes, 0);
  assert.equal(s0.nextFireAt, 0);
  assert.equal(s0.resumeAt, 0);
  // Enabling without confirm is refused and leaves the schedule off.
  const refused = await f.request('settings', 'POST', {timedStop: {enabled: true, mode: 'countdown', countdownMinutes: 30}});
  assert.equal(refused.status, 400);
  assert.match(refused.data.error, /confirm/i);
  assert.equal((await f.request('settings')).data.timedStop.enabled, false);
  // Invalid inputs are 400s and do not arm anything.
  for (const body of [
    {timedStop: null},
    {timedStop: {enabled: 'yes'}},
    {timedStop: {enabled: true, mode: 'hourly'}, confirm: true},
    {timedStop: {enabled: true, mode: 'daily', time: '25:00'}, confirm: true},
    {timedStop: {enabled: true, mode: 'daily', time: '23:00', resumeMinutes: 1441}, confirm: true},
    {timedStop: {enabled: true, mode: 'countdown', countdownMinutes: 0}, confirm: true},
    {timedStop: {enabled: true, mode: 'once', stopAt: Date.now() - 1000}, confirm: true},
  ]) assert.equal((await f.request('settings', 'POST', body)).status, 400, JSON.stringify(body));
  assert.equal((await f.request('settings')).data.timedStop.enabled, false);
  // Countdown with confirm arms and round-trips.
  const before = Date.now();
  const ok = await f.request('settings', 'POST', {timedStop: {enabled: true, mode: 'countdown', countdownMinutes: 30, resumeMinutes: 10}, confirm: true});
  assert.equal(ok.status, 200);
  const armed = (await f.request('settings')).data.timedStop;
  assert.equal(armed.enabled, true);
  assert.equal(armed.mode, 'countdown');
  assert.equal(armed.resumeMinutes, 10);
  assert.equal(armed.lastAction, 'armed');
  assert.ok(armed.nextFireAt >= before + 30 * 60000 && armed.nextFireAt <= Date.now() + 30 * 60000, 'next fire is 30 minutes ahead');
  // Daily time is normalised to HH:mm and rolls past times to tomorrow.
  const daily = await f.request('settings', 'POST', {timedStop: {enabled: true, mode: 'daily', time: '5:07'}, confirm: true});
  assert.equal(daily.status, 200);
  const d = (await f.request('settings')).data.timedStop;
  assert.equal(d.time, '05:07');
  assert.ok(d.nextFireAt > Date.now());
  // Cancel needs no confirmation, clears the plan and both alarms source-wise.
  const off = await f.request('settings', 'POST', {timedStop: {enabled: false}});
  assert.equal(off.status, 200);
  const cleared = (await f.request('settings')).data.timedStop;
  assert.equal(cleared.enabled, false);
  assert.equal(cleared.nextFireAt, 0);
  assert.equal(cleared.lastAction, 'cancelled');
  assert.match(timed, /private fun cancelAlarms\(ctx: Context\) \{[\s\S]*?cancelStopAlarm\(ctx\)[\s\S]*?am\.cancel\(resumeIntent\(ctx\)\)/);
  assert.match(timed, /private fun cancelStopAlarm\(ctx: Context\) \{[\s\S]*?am\.cancel\(stopIntent\(ctx\)\)/);
  // Existing auth still guards the endpoint.
  assert.equal((await f.request('settings', 'POST', {timedStop: {enabled: false}}, false)).status, 401);
});
