'use strict';
// REQ-20261223-087 / SECMON-R1 slice: outside connection attempts alert once,
// after classification, with a settings toggle - never with secrets or payloads.
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const {createMockServer} = require('./dashboard-mock/server.cjs');

const html = fs.readFileSync('app/src/main/assets/dashboard.html', 'utf8');
const i18n = fs.readFileSync('app/src/main/assets/dashboard-i18n.js', 'utf8');
const core = fs.readFileSync('app/src/main/java/dev/phoneserver/ConnectionGuardCore.kt', 'utf8');
const coreTest = fs.readFileSync('app/src/test/java/dev/phoneserver/ConnectionGuardCoreTest.kt', 'utf8');
const alerts = fs.readFileSync('app/src/main/java/dev/phoneserver/Alerts.kt', 'utf8');
const dashboard = fs.readFileSync('app/src/main/java/dev/phoneserver/Dashboard.kt', 'utf8');

async function fixture(t) {
  const server = createMockServer({log: () => {}, delayMs: 1, jobStepMs: 1});
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  const base = `http://127.0.0.1:${server.address().port}`;
  t.after(() => { server.closeAllConnections(); server.close(); });
  const request = async (route, method = 'GET', body) => {
    const res = await fetch(base + '/api/' + route, {
      method,
      headers: {Authorization: 'Bearer demo', ...(body === undefined ? {} : {'Content-Type': 'application/json'})},
      body: body === undefined ? undefined : JSON.stringify(body),
    });
    return {status: res.status, data: await res.json()};
  };
  return {request};
}

test('the classifier covers loopback, LAN, CGNAT, public and unknown', () => {
  assert.doesNotMatch(core, /import android\./);
  for (const part of ['LOOPBACK', 'LAN', 'CGNAT', 'PUBLIC', 'UNKNOWN', 'fun classify', 'fun shouldAlert', 'COOLDOWN_MS', 'fun dedupKey']) {
    assert.ok(core.includes(part), part);
  }
  for (const c of ['classifiesEveryNetworkKind', 'allowedNetworksNeverAlert', 'outsideAttemptsAlertOncePerCooldownAndKey']) {
    assert.ok(coreTest.includes(c), c);
  }
});

test('the request path files through Alerts with ip/port/verdict only', () => {
  assert.match(alerts, /fun fileConnection\(ip: String, port: Int\)/);
  assert.match(alerts, /ConnectionGuardCore\.shouldAlert/);
  assert.match(alerts, /saveCooldown\(key, now\)/);
  assert.match(dashboard, /alerts\.fileConnection\(r\.remote, cfg\.dashboardPort\)/);
  const body = alerts.slice(alerts.indexOf('fun fileConnection'), alerts.indexOf('private fun audit'));
  assert.doesNotMatch(body, /token|password|payload|header/i, 'no secrets or payloads in the alert');
  assert.match(body, /verdict\.wire/);
});

test('the toggle is persisted, exposed and defaults on', () => {
  assert.match(fs.readFileSync('app/src/main/java/dev/phoneserver/Config.kt', 'utf8'), /conn_alerts", true/);
  assert.match(html, /id="connAlerts" data-act="connAlerts"/);
  assert.match(html, /body: \{connAlertsEnabled: on\}/);
  assert.match(html, /data\.connAlertsEnabled !== false/);
});

test('the labels exist exactly once in each catalogue', () => {
  const sections = {
    en: i18n.slice(i18n.indexOf('en: {'), i18n.indexOf('ar: {')),
    ar: i18n.slice(i18n.indexOf('ar: {'), i18n.indexOf("'pt-BR': {")),
    'pt-BR': i18n.slice(i18n.indexOf("'pt-BR': {"), i18n.lastIndexOf('}')),
  };
  for (const [lang, src] of Object.entries(sections)) {
    for (const key of ['connAlert.title', 'connAlert.hint']) assert.equal(src.split(`'${key}':`).length - 1, 1, `${lang} ${key}`);
  }
  assert.match(sections.ar, /'connAlert\.title': '[^']*تنبيه/, 'Arabic title is translated');
});

test('the mock saves the toggle and refuses a non-boolean', async t => {
  const f = await fixture(t);
  assert.equal((await f.request('settings')).data.connAlertsEnabled, true);
  const bad = await f.request('settings', 'POST', {connAlertsEnabled: 'yes'});
  assert.equal(bad.status, 400);
  const off = await f.request('settings', 'POST', {connAlertsEnabled: false});
  assert.equal(off.status, 200);
  assert.equal((await f.request('settings')).data.connAlertsEnabled, false);
});
