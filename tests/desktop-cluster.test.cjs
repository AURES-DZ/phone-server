'use strict';
// DESKTOP2-R2: multi-phone picker from real /api/cluster via phone DesktopLink + desktop proxy.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');
test('phone DesktopLink exposes read-only cluster summary and desktop reads real /api/cluster', () => {
  const link = read('app/src/main/java/dev/phoneserver/DesktopLink.kt');
  assert.match(link, /"GET" to "\/desktop\/v1\/cluster" -> clusterSummary\(\)/);
  assert.match(link, /private fun clusterSummary\(\)/);
  assert.match(link, /Cluster\.instance \?: return Response\.json\(JSONObject\(\)\.put\("active", false\)/);
  assert.match(link, /m\.optBoolean\("online"\)/);
  const app = read('desktop/src/app.rs');
  assert.match(app, /pub fn cluster\(&self\) -> Value/);
  assert.match(app, /http::json\(&c\.address, &c\.token, "GET", "\/desktop\/v1\/cluster", None\)/);
  const uirs = read('desktop/src/ui.rs');
  assert.match(uirs, /"\/api\/cluster"=>json_reply\(s,200,&app\.cluster\(\)\)/);
  const ui = read('desktop/src/ui.html');
  for (const id of ['clusterCard', 'clusterPick', 'clusterStatus'])
    assert.ok(ui.includes(`id="${id}"`), id);
  assert.match(ui, /fetch\('\/api\/cluster'\)/);
  assert.match(ui, /Read-only cluster list/);
  assert.doesNotMatch(ui, /Peer Phone|Mock Phone/, 'no hardcoded cluster members');
  assert.match(read('docs/desktop-protocol.md'), /GET \/desktop\/v1\/cluster/);
  assert.match(read('docs/DESKTOP-PARITY-AUDIT.md'), /R2 multi-phone picker slice \(26 December 2026\)/);
});
