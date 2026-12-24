'use strict';
// CLUSTERCALL-R1: the cluster shows each phone's live call state - state only,
// never a number, a contact or call content - on the device cards and in the app.
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');

const html = fs.readFileSync('app/src/main/assets/dashboard.html', 'utf8');
const i18n = fs.readFileSync('app/src/main/assets/dashboard-i18n.js', 'utf8');
const clusterActivity = fs.readFileSync('app/src/main/java/dev/phoneserver/ClusterActivity.kt', 'utf8');
const callState = fs.readFileSync('app/src/main/java/dev/phoneserver/CallState.kt', 'utf8');
const callStateCore = fs.readFileSync('app/src/main/java/dev/phoneserver/CallStateCore.kt', 'utf8');
const cluster = fs.readFileSync('app/src/main/java/dev/phoneserver/Cluster.kt', 'utf8');
const overview = fs.readFileSync('app/src/main/java/dev/phoneserver/DashboardOverviewRoutes.kt', 'utf8');
const serverService = fs.readFileSync('app/src/main/java/dev/phoneserver/ServerService.kt', 'utf8');

test('the phone observes call state with a permission-guarded callback', () => {
  assert.match(callState, /TelephonyCallback\.CallStateListener/);
  assert.match(callState, /PhoneStateListener/);
  assert.match(callState, /catch \(_: Exception\)/, 'a missing permission degrades instead of crashing');
  assert.match(callState, /CallStateCore\.UNKNOWN/, 'no permission means unknown');
  assert.match(callState, /never stored|ignored/i, 'the number argument is explicitly ignored');
  assert.doesNotMatch(callState, /\.put\([^)]*number/i, 'nothing from the call is stored');
  assert.match(serverService, /CallState\.start\(this\)/);
  assert.match(serverService, /CallState\.stop\(\)/);
});

test('the status payload carries only the call state', () => {
  assert.match(overview, /\.put\("telephonyCallState", CallState\.current\(\)\)/);
  // Nothing else from telephony enters the payload.
  assert.doesNotMatch(overview, /incomingNumber|phoneNumber|contactName|callerName/);
});

test('the cluster merges the state for self and every peer', () => {
  assert.match(cluster, /\.put\("callState", CallState\.current\(\)\)/, 'self reports its own state');
  assert.match(cluster, /memberCallState\(o\.optJSONObject\("status"\)\)/, 'peers merge the parsed status field');
  assert.match(callStateCore, /fun fromWire/, 'a pure parser clamps the wire value');
  assert.match(callStateCore, /ALL = setOf\(UNKNOWN, IDLE, RINGING, OFFHOOK\)/);
});

test('the dashboard card shows a text badge, not colour alone', () => {
  assert.match(html, /function callBadge\(d, st\)/);
  assert.match(html, /d\.callState \|\| st\?\.telephonyCallState \|\| 'unknown'/);
  assert.match(html, /data-call="offhook"[\s\S]{0,160}dt\('devices\.inCall'/, 'in-call badge has visible text');
  assert.match(html, /data-call="ringing"[\s\S]{0,160}dt\('devices\.ringing'/, 'ringing badge has visible text');
  assert.match(html, /\$\{show\.call \? callBadge\(d, st\) : ''\}/, 'the card renders the badge (and the appearance editor can hide it)');
});

test('the call labels exist exactly once in each catalogue', () => {
  const sections = {
    en: i18n.slice(i18n.indexOf('en: {'), i18n.indexOf('ar: {')),
    ar: i18n.slice(i18n.indexOf('ar: {'), i18n.indexOf("'pt-BR': {")),
    'pt-BR': i18n.slice(i18n.indexOf("'pt-BR': {"), i18n.lastIndexOf('}')),
  };
  for (const [lang, src] of Object.entries(sections)) {
    for (const key of ['devices.inCall', 'devices.ringing']) {
      const count = src.split(`'${key}':`).length - 1;
      assert.equal(count, 1, `${lang} has exactly one ${key}`);
    }
  }
  assert.match(sections.ar, /'devices\.inCall': '[^']*مكالمة/, 'Arabic in-call label');
  assert.match(sections.ar, /'devices\.ringing': '[^']*/, 'Arabic ringing label');
});

test('ClusterActivity lists the call state and every catalogue has its strings', () => {
  assert.match(clusterActivity, /CallStateCore\.fromWire\(callState\)/);
  assert.match(clusterActivity, /R\.string\.cluster_call_ringing/);
  assert.match(clusterActivity, /R\.string\.cluster_call_active/);
  for (const file of ['values', 'values-ar', 'values-pt-rBR']) {
    const xml = fs.readFileSync(`app/src/main/res/${file}/strings.xml`, 'utf8');
    assert.match(xml, /<string name="cluster_call_active">[^<]+<\/string>/, `${file} has the in-call label`);
    assert.match(xml, /<string name="cluster_call_ringing">[^<]+<\/string>/, `${file} has the ringing label`);
  }
});
