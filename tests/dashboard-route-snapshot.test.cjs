'use strict';
// DASH-R2 (REQ-20261221-012): the committed route snapshot is the no-behavior-change guard for
// the Dashboard.kt structural split. Every dispatch branch across Dashboard*.kt must keep the
// same method/path/status/shape, and no (method, path) may be declared twice.
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const {spawnSync} = require('node:child_process');

const root = path.join(__dirname, '..');

test('dashboard route snapshot matches the source with zero duplicates', () => {
  const run = spawnSync(process.execPath, ['tools/dashboard-routes.mjs', '--check'], {
    cwd: root, encoding: 'utf8', timeout: 60_000,
  });
  assert.equal(run.status, 0, `route snapshot drift:\n${run.stdout}${run.stderr}`);
  assert.match(run.stdout, /dashboard routes match: \d+ entries, 0 duplicates/);
});

test('the snapshot pins method/path/status/shape for every route', () => {
  const snap = JSON.parse(fs.readFileSync(path.join(root, 'docs/dashboard-routes.json'), 'utf8'));
  assert.ok(Array.isArray(snap.routes) && snap.routes.length >= 150, `expected the full route table, got ${snap.routes && snap.routes.length}`);
  const seen = new Set();
  for (const r of snap.routes) {
    assert.match(r.method, /^(GET|POST|PUT|DELETE|ANY)$/);
    assert.match(r.path, /^\/api\//);
    assert.ok(r.status && r.shape, `missing status/shape for ${r.method} ${r.path}`);
    const key = `${r.method} ${r.path}`;
    assert.ok(!seen.has(key), `duplicate route ${key}`);
    seen.add(key);
  }
  for (const path of ['/api/status', '/api/overview', '/api/modules', '/api/settings/all',
    '/api/backup/restore', '/api/phone/calllog', '/api/phone/messages', '/api/cluster/commands',
    '/api/diagnostics', '/api/update']) {
    assert.ok(snap.routes.some(r => r.path === path), `snapshot lost ${path}`);
  }
});