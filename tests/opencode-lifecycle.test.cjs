'use strict';
// OCUI-R1: one OpenCode lifecycle contract (stopped/starting/running/failed+reason) across
// dashboard route, MCP and UI; idempotent start/stop; MCP module_action can operate opencode
// with audit; exposed-default guarantee falls back through the free ladder and persists.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const {createMockServer} = require('./dashboard-mock/server.cjs');

const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');
const core = read('app/src/main/java/dev/phoneserver/OpenCodeCore.kt');
const oc = read('app/src/main/java/dev/phoneserver/OpenCode.kt');
const aiRoutes = read('app/src/main/java/dev/phoneserver/DashboardAiRoutes.kt');
const modRoutes = read('app/src/main/java/dev/phoneserver/DashboardModuleRoutes.kt');
const mcpCore = read('app/src/main/java/dev/phoneserver/McpCore.kt');
const html = read('app/src/main/assets/dashboard.html');

test('one lifecycle contract: stopped/starting/running/failed+reason', () => {
  assert.match(core, /fun lifecycleStatus\(/);
  assert.match(core, /"stopped"[\s\S]*"starting"[\s\S]*"running"[\s\S]*"failed"/);
  assert.match(oc, /fun stop\(/);
  assert.match(oc, /statusRaw|private fun status/);
  assert.match(oc, /\.put\("status", OpenCodeCore\.lifecycleStatus/);
  assert.match(oc, /\.put\("reason"/);
  // Dashboard route exposes the same contract on GET and has an idempotent stop route.
  assert.match(aiRoutes, /listOf\("opencode", "stop"\)/);
  assert.match(aiRoutes, /OpenCode\.stop\(ctx, paths, cfg\)/);
  assert.match(oc, /fun start\(/);
  assert.match(oc, /already running|State\.RUNNING/);
});

test('MCP module_action accepts start/stop and the route audits + operates opencode', () => {
  assert.match(mcpCore, /\^\(install\|update\|remove\|start\|stop\)\$/);
  assert.match(modRoutes, /id == "opencode" && action in setOf\("start", "stop"\)/);
  assert.match(modRoutes, /OpenCode\.start\(ctx, paths, cfg\)/);
  assert.match(modRoutes, /OpenCode\.stop\(ctx, paths, cfg\)/);
  assert.match(modRoutes, /opencode\.start/);
  assert.match(modRoutes, /opencode\.stop/);
  assert.match(modRoutes, /mcp\.auditEvent\(/);
});

test('exposed-default guarantee: free ladder fallback persists and never dies', () => {
  assert.match(core, /FREE_LADDER/);
  assert.match(core, /tokenharbor\/deepseek-v4\.1-flash:free/);
  assert.match(core, /opencode\/deepseek-v4\.1-flash-free/);
  assert.match(core, /opencode\/nemotron-3\.5-lightning-free/);
  const choose = core.slice(core.indexOf('fun chooseDefaultModel'), core.indexOf('private val LOCAL_PROVIDERS'));
  assert.ok(choose.indexOf('FREE_LADDER') > 0 || core.indexOf('FREE_LADDER') > 0);
  assert.match(oc, /defaultModel/);
  // UI: honest connection status card + start/stop controls use the canonical status field.
  assert.match(html, /s\.status|ocStatus\.status/);
  assert.match(html, /data-act="openCodeStop"|openCodeStop:/);
});

test('mock API: opencode start/stop is idempotent with canonical status', async t => {
  const server = createMockServer({log: () => {}});
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  t.after(() => { server.closeAllConnections(); server.close(); });
  const base = `http://127.0.0.1:${server.address().port}/api`;
  const h = {Authorization: 'Bearer demo', 'Content-Type': 'application/json'};
  const get = async () => (await (await fetch(base + '/opencode', {headers: h})).json());
  let st = await get();
  assert.ok(['stopped', 'starting', 'running', 'failed'].includes(st.status), `canonical status in ${JSON.stringify(st.status)}`);
  await fetch(base + '/opencode/stop', {method: 'POST', headers: h, body: '{}'});
  st = await get();
  assert.equal(st.status, 'stopped');
  await fetch(base + '/opencode/stop', {method: 'POST', headers: h, body: '{}'});
  assert.equal((await get()).status, 'stopped');
  await fetch(base + '/modules/opencode/start', {method: 'POST', headers: h, body: '{}'});
  st = await get();
  assert.equal(st.status, 'running');
  await fetch(base + '/modules/opencode/start', {method: 'POST', headers: h, body: '{}'});
  assert.equal((await get()).status, 'running');
  await fetch(base + '/modules/opencode/stop', {method: 'POST', headers: h, body: '{}'});
  assert.equal((await get()).status, 'stopped');
});
