'use strict';
// CP-R3 (REQ-20261221-014): expose the census's hidden/buried controls with confirmation,
// audit, page-template organization and mock parity; telemetry moves to Diagnostics.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const {createMockServer} = require('./dashboard-mock/server.cjs');

const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');
const html = read('app/src/main/assets/dashboard.html');
const i18n = read('app/src/main/assets/dashboard-i18n.js');
const clusterKt = read('app/src/main/java/dev/phoneserver/DashboardClusterRoutes.kt');
const modulesKt = read('app/src/main/java/dev/phoneserver/DashboardModuleRoutes.kt');
const callsKt = read('app/src/main/java/dev/phoneserver/DashboardCallsMessagesRoutes.kt');

function section(name) {
  const start = html.indexOf(`<section data-view="${name}"`);
  assert.ok(start > 0, `section ${name}`);
  return html.slice(start, html.indexOf('</section>', start));
}

test('the hidden census controls are now real controls with confirmation + audit', () => {
  const devices = section('devices');
  assert.match(devices, /id="deviceFilter"/, 'devices list has a filter');
  assert.match(devices, /data-act="clusterRollout"/, 'cluster rollout control');
  assert.match(devices, /data-act="haAnalyze"/);
  assert.match(devices, /data-act="haRecommend"/);
  assert.match(devices, /data-act="haReplication"/);
  assert.match(html, /async clusterRollout\(\)[\s\S]*?await ask\([\s\S]*?cluster\/update-rollout/);
  assert.match(html, /async haAnalyze\(\)[\s\S]*?api\('ha\/analyze'\)/);
  assert.match(html, /async haRecommend\(\)[\s\S]*?api\('ha\/recommend/);
  assert.match(html, /async haReplication\(\)[\s\S]*?api\('ha\/replication'\)/);
  assert.match(clusterKt, /update_rollout\.start/, 'rollout audits at the server');
  const updates = section('updates');
  assert.match(updates, /data-act="updShizuku"/);
  assert.match(html, /async updShizuku\(\)[\s\S]*?update\/install\/shizuku/);
  assert.match(callsKt, /update\.install\.shizuku/);
  const settings = section('settings');
  assert.match(settings, /data-act="serverRestart"/);
  assert.match(html, /async serverRestart\(\)[\s\S]*?server\/restart/);
  assert.match(modulesKt, /server\.restart/);
  const phone = section('phone');
  assert.match(phone, /data-act="telPlacement"/);
  assert.match(phone, /data-act="telAudit"/);
  assert.match(html, /async telPlacement\(b\)[\s\S]*?phone\/telephony\/placement/);
  assert.match(callsKt, /telephony\.placement/);
});

test('telemetry moved out of Modules and into Diagnostics', () => {
  assert.doesNotMatch(section('modules'), /id="telemetryBox"/);
  assert.match(section('diagnostics'), /id="telemetryBox"/);
  assert.match(html, /paintDiagnostics\(d\);\s*if \(typeof telemetryPaint === 'function'\) telemetryPaint\(\)/);
});

test('the newly exposed controls are marked visible in the feature index', () => {
  for (const [id, hash] of Object.entries({
    telephony: '#phone/calllog', 'ha-analyze': '#devices', 'cluster-rollout': '#devices',
    'shizuku-install': '#updates', telemetry: '#diagnostics', 'server-restart': '#settings',
  })) {
    const line = html.split('\n').find(l => l.includes(`id:'${id}'`));
    assert.ok(line, id);
    assert.match(line, new RegExp(`state:'visible'`), `${id} is visible`);
    assert.ok(line.includes(hash), `${id} deep-links to ${hash}`);
  }
  assert.match(html.split('\n').find(l => l.includes("id:'settings-section'")), /state:'unavailable'/);
});

test('CP-R3 labels exist in EN, AR and PT-BR', () => {
  for (const key of ['devices.filter', 'cluster.rollout.title', 'cluster.rollout.hint', 'ha.advisor.analyze',
    'ha.advisor.recommend', 'ha.replication.refresh', 'updates.shizuku.title', 'updates.shizuku.hint',
    'settings.restart.title', 'settings.restart.hint', 'phone.placement.title', 'phone.audit.title',
    'phone.audit.hint']) assert.equal(i18n.split(`'${key}'`).length - 1, 3, `${key} in en/ar/pt`);
});

test('mock parity: every newly exposed control answers and audits', async t => {
  const server = createMockServer({log: () => {}});
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  t.after(() => { server.closeAllConnections(); server.close(); });
  const base = `http://127.0.0.1:${server.address().port}/api`;
  const h = {Authorization: 'Bearer demo', 'Content-Type': 'application/json'};
  const call = async (p, method = 'GET', body = undefined) => {
    const r = await fetch(base + p, {method, headers: h, body: body === undefined ? undefined : JSON.stringify(body)});
    return {status: r.status, data: await r.json()};
  };
  assert.equal((await call('/server/restart', 'POST', {})).status, 200);
  assert.equal((await call('/ha/analyze')).status, 200);
  assert.equal((await call('/ha/recommend?focus=all')).status, 200);
  assert.equal((await call('/ha/replication')).status, 200);
  const audit = await call('/phone/telephony/audit');
  assert.equal(audit.status, 200);
  assert.ok(Array.isArray(audit.data.entries));
  assert.equal((await call('/phone/telephony/placement', 'POST', {enabled: true})).data.enabled, true);
  assert.equal((await call('/update/install/shizuku', 'POST', {})).status, 200);
  assert.equal((await call('/cluster/update-rollout', 'POST', {})).status, 200);
});
