// Aggregator P2 wiring: telemetry_report tool + summary routes exist and
// the pure core carries the v1 thresholds (behavior itself is JVM-tested).
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const read = p => fs.readFileSync(path.join(__dirname, '..', p), 'utf8');

test('telemetry: MCP tool registered and dispatched to the service', () => {
  const core = read('app/src/main/java/dev/phoneserver/McpCore.kt');
  assert.match(core, /Tool\("telemetry_report"/, 'telemetry_report tool in catalog');
  const mcp = read('app/src/main/java/dev/phoneserver/Mcp.kt');
  assert.match(mcp, /"telemetry_report" -> TelemetryService\.reportJson/, 'exec dispatch wired');
});

test('telemetry: dashboard summary routes exist behind the existing auth gate', () => {
  const dash = read('app/src/main/java/dev/phoneserver/Dashboard.kt');
  assert.match(dash, /listOf\("telemetry", "fingerprints"\)/, 'fingerprints list route');
  assert.match(dash, /seg\[1\] == "fingerprint"/, 'fingerprint detail route');
  assert.match(dash, /listOf\("telemetry", "alerts"\)/, 'alerts route for monitor polling');
});

test('telemetry: client-facing v1 table is literal in the doc and enforced in code', () => {
  const doc = read('docs/TELEMETRY-AGGREGATOR.md');
  assert.match(doc, /Client-facing table \(v1, literal/, 'client table section present');
  for (const t of ['build', 'test', 'deploy', 'runtime', 'sync', 'other'])
    assert.match(doc, new RegExp(`\`${t}\``), `doc names taskType ${t}`);
  assert.match(doc, /skew:startedAt-future/, 'skew refusal documented');
  assert.match(doc, /4096/, 'payload cap documented');
  assert.match(doc, /50000/, 'dedup key cap documented');
  const core = read('app/src/main/java/dev/phoneserver/TelemetryCore.kt');
  assert.match(core, /TASK_TYPES = setOf\("build", "test", "deploy", "runtime", "sync", "other"\)/, 'core enforces the fixed taskType enum');
  assert.match(core, /OUTCOMES = setOf\("ok", "fail", "timeout"\)/, 'core enforces the fixed outcome enum');
  assert.match(core, /SKEW_TOLERANCE_MS = 300_000L/, 'core skew tolerance constant');
  assert.match(core, /"skew:startedAt-future"/, 'ingest refuses future skew');
  assert.match(core, /MAX_PAYLOAD_CHARS = 4096/, 'payload cap constant');
  const store = read('app/src/main/java/dev/phoneserver/TelemetryStore.kt');
  assert.match(store, /payload-too-large/, 'ingest boundary enforces the payload cap');
  const mcpCore = read('app/src/main/java/dev/phoneserver/McpCore.kt');
  assert.match(mcpCore, /\^\(build\|test\|deploy\|runtime\|sync\|other\)\$/, 'MCP schema carries the same enum');
});

test('telemetry: dashboard pane wired (list/filter/detail/alerts) with en/ar/pt + mock', () => {
  const html = read('app/src/main/assets/dashboard.html');
  assert.match(html, /id="telemetryBox"/, 'pane card in the modules view');
  assert.match(html, /async function telemetryPaint\(\)/, 'pane painter');
  assert.match(html, /api\('telemetry\/fingerprints'/, 'list route consumed');
  assert.match(html, /api\('telemetry\/fingerprint\/'/, 'detail route consumed');
  assert.match(html, /api\('telemetry\/alerts\?since='/, 'alerts route consumed');
  assert.match(html, /CHG\.telFilter/, 'status filter wired');
  assert.match(html, /data-act="telDetail"/, 'detail toggle wired');
  assert.match(html, /tab === 'modules'\) \{ await renderModules\(\); telemetryPaint\(\); \}/, 'pane repaints with the modules tab (kept out of renderModules itself)');
  const i18n = read('app/src/main/assets/dashboard-i18n.js');
  for (const key of ['telemetry.title', 'telemetry.filter', 'telemetry.empty', 'telemetry.detail', 'telemetry.st.critical'])
    assert.equal(i18n.split(`'${key}'`).length - 1, 3, `${key} present in en/ar/pt`);
  const mock = read('tests/dashboard-mock/server.cjs');
  assert.match(mock, /s\[0\] === 'telemetry'/, 'mock telemetry routes');
  assert.match(mock, /fingerprints/, 'mock fingerprints fixture');
});

test('telemetry: core carries v1 thresholds and retention bounds', () => {
  const core = read('app/src/main/java/dev/phoneserver/TelemetryCore.kt');
  assert.match(core, /failures >= 20 && rate >= 0\.25/, 'failure-count+rate threshold');
  assert.match(core, /p95 >= 2000/, 'p95 latency threshold');
  assert.match(core, /queueMax >= 100/, 'queue-depth threshold');
  assert.match(core, /ALERT_COOLDOWN_MS = 30L \* 60 \* 1000/, 'one alert per fingerprint per 30min');
  assert.match(core, /MAX_SEEN_KEYS = 50_000/, 'bounded dedup memory');
});
