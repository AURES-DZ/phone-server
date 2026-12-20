'use strict';
// Guards the API route table (TASK-001-20): no (method, path) condition may be declared twice
// inside route() — the second copy is dead code that silently diverges — and an unknown /api/
// path must answer JSON, never the SPA page (FINDING-002).
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const root = path.join(__dirname, '..');
const dashboard = fs.readFileSync(path.join(root, 'app/src/main/java/dev/phoneserver/Dashboard.kt'), 'utf8');
const http = fs.readFileSync(path.join(root, 'app/src/main/java/dev/phoneserver/Http.kt'), 'utf8');

// route() is the big `when` between its signature and the auth section; other handlers in the
// same file legitimately reuse segment names against their own sub-paths.
const start = dashboard.indexOf('private fun route(');
const end = dashboard.indexOf('// --- auth', start);
assert.ok(start > 0 && end > start, 'route() body not found in Dashboard.kt');
const routeBody = dashboard.slice(start, end);

test('no (method, seg) route condition is declared twice inside route()', () => {
  const seen = new Set();
  const dupes = [];
  for (const m of routeBody.matchAll(/r\.method == "(GET|POST|PUT|DELETE)" && seg == listOf\(([^)]*)\)/g)) {
    const key = `${m[1]} ${m[2]}`;
    if (seen.has(key)) dupes.push(key);
    seen.add(key);
  }
  assert.deepEqual(dupes, [], `duplicate route conditions: ${dupes.join(', ')}`);
  assert.ok(seen.size > 40, `expected the full route table, matched only ${seen.size} conditions`);
});

test('the backup routes exist exactly once each', () => {
  for (const route of [
    'r.method == "POST" && seg == listOf("backup", "prepare")',
    'r.method == "GET" && seg == listOf("backup", "status")',
    'r.method == "POST" && seg == listOf("backup", "save")',
    'r.method == "GET" && seg == listOf("backup", "file")',
    // Served by Power.installedApps (the {access, apps} shape the Apps tab reads); a second
    // handler returning a bare array once shadowed it here and was removed.
    'r.method == "GET" && seg == listOf("phone", "apps") -> Response.json(Power.installedApps(ctx))',
  ]) {
    const hits = routeBody.split(route).length - 1;
    assert.equal(hits, 1, `${route} must be declared exactly once, found ${hits}`);
  }
});

test('unknown API paths answer JSON, never the SPA page (FINDING-002)', () => {
  // The page is served only for the two document paths.
  assert.match(dashboard, /r\.method == "GET" && \(r\.path == "\/" \|\| r\.path == "\/index\.html"\)\) return page\(r\)/);
  // Everything outside /api/ that is not a known asset is a JSON 404...
  assert.match(dashboard, /if \(!r\.path\.startsWith\("\/api\/"\)\) return Response\.error\(404, "not found"\)/);
  // ...and an unmatched /api/ route ends in the uniform JSON 404, so GET /api/config is JSON too.
  assert.match(dashboard, /else -> Response\.error\(404, "no such endpoint"\)/);
});

test('every error answer has the uniform {"error": …} shape', () => {
  assert.match(http, /fun error\(status: Int, message: String\) = json\(JSONObject\(\)\.put\("error", message\), status\)/);
});
