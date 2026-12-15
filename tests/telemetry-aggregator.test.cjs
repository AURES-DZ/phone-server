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

test('telemetry: core carries v1 thresholds and retention bounds', () => {
  const core = read('app/src/main/java/dev/phoneserver/TelemetryCore.kt');
  assert.match(core, /failures >= 20 && rate >= 0\.25/, 'failure-count+rate threshold');
  assert.match(core, /p95 >= 2000/, 'p95 latency threshold');
  assert.match(core, /queueMax >= 100/, 'queue-depth threshold');
  assert.match(core, /ALERT_COOLDOWN_MS = 30L \* 60 \* 1000/, 'one alert per fingerprint per 30min');
  assert.match(core, /MAX_SEEN_KEYS = 50_000/, 'bounded dedup memory');
});
