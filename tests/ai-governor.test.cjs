'use strict';
// SPEC-ai-resource-governor: the on-device AI resource governor is wired from the dashboard
// and MCP down to the model spec, with settings, telemetry, a start decision and enforcement.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const {createMockServer} = require('./dashboard-mock/server.cjs');

const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');

test('the governor routes, MCP tools and spec enforcement exist in the source', () => {
  const ai = read('app/src/main/java/dev/phoneserver/Ai.kt');
  for (const route of ['"governor"', '"governor", "settings"', '"governor", "toggle"'])
    assert.ok(ai.includes(route), `route ${route}`);
  assert.match(ai, /fun governorJson\(\): JSONObject/);
  assert.match(ai, /fun saveGovernor\(body: JSONObject\)/);
  assert.match(ai, /checkModelStart\(gov, modelId, telemetry\)\.ok/, 'the model spec asks the governor before starting');
  assert.match(ai, /effective\(gov, modelId\)\.cpuPercentLimit/, 'thread count follows the CPU limit');
  assert.match(ai, /var governor: String/, 'settings persist in AiConfig');
  assert.match(ai, /governorSettings\(\)/, 'AiConfig parses stored settings');

  const core = read('app/src/main/java/dev/phoneserver/AiResourceGovernorCore.kt');
  for (const fn of ['fun parseSettings', 'fun settingsJson', 'fun telemetryJson', 'fun checkJson', 'fun enforcementJson'])
    assert.ok(core.includes(fn), fn);
  assert.ok(!/import android\./.test(core), 'governor core stays Android-free');

  const mcpCore = read('app/src/main/java/dev/phoneserver/McpCore.kt');
  assert.match(mcpCore, /Tool\("ai_governor_status"/);
  assert.match(mcpCore, /Tool\("ai_governor_configure"/);
  const mcp = read('app/src/main/java/dev/phoneserver/Mcp.kt');
  assert.match(mcp, /"ai_governor_status" -> call\("GET", "\/api\/ai\/governor"\)/);
  assert.match(mcp, /"ai_governor_configure" -> call\("POST", "\/api\/ai\/governor\/settings"/);

  const html = read('app/src/main/assets/dashboard.html');
  assert.match(html, /id="aiGovernor"/);
  assert.match(html, /function renderGovernor\(g\)/);
  assert.match(html, /aiGovToggle:/);
  assert.match(html, /aiGovSave:/);
  assert.match(html, /api\('ai\/governor\/toggle'/);
  assert.match(html, /api\('ai\/governor\/settings'/);

  const i18n = read('app/src/main/assets/dashboard-i18n.js');
  for (const key of ['ai.gov.title', 'ai.gov.on', 'ai.gov.off', 'ai.gov.cpu', 'ai.gov.ram', 'ai.gov.tokens', 'ai.gov.profile', 'ai.gov.p.power_save'])
    assert.equal(i18n.split(`'${key}'`).length - 1, 3, `${key} in en/ar/pt`);
});

test('mock governor round-trips settings and rejects out-of-range limits', async t => {
  const server = createMockServer({log: () => {}});
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  t.after(() => { server.closeAllConnections(); server.close(); });
  const base = `http://127.0.0.1:${server.address().port}/api/ai/governor`;
  const call = async (url, method = 'GET', body) => {
    const r = await fetch(url, {method, headers: {Authorization: 'Bearer demo', 'Content-Type': 'application/json'}, body: body ? JSON.stringify(body) : undefined});
    return {status: r.status, json: await r.json().catch(() => null)};
  };

  let res = await call(base);
  assert.equal(res.status, 200);
  assert.equal(res.json.settings.cpuPercentLimit, 80);
  assert.equal(res.json.check.ok, true);
  assert.ok(res.json.enforcement.memoryLimitBytes > 0);

  res = await call(`${base}/settings`, 'POST', {settings: {cpuPercentLimit: 60, ramLimitMb: 4096, maxConcurrentTokens: 1024, batteryProfile: 'power_save'}});
  assert.equal(res.status, 200);
  assert.equal(res.json.settings.cpuPercentLimit, 60);
  assert.equal(res.json.settings.batteryProfile, 'power_save');
  assert.equal(res.json.enforcement.maxConcurrentRequests, 4);

  res = await call(`${base}/settings`, 'POST', {settings: {cpuPercentLimit: 5}});
  assert.equal(res.status, 400);

  res = await call(`${base}/toggle`, 'POST', {enabled: false});
  assert.equal(res.status, 200);
  assert.equal(res.json.settings.enabled, false);
  assert.equal(res.json.check.ok, false);
  assert.match(String(res.json.check.error), /governor/i);

  res = await call(`${base}/toggle`, 'POST', {enabled: true});
  assert.equal(res.json.settings.enabled, true);
  assert.equal(res.json.check.ok, true);
});
