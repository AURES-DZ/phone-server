'use strict';
// REQ-20261221-013: the preflight gate must stay runnable locally and in CI, and must keep the
// failure classes that used to surface after a long Gradle build named and cheap to diagnose.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const {spawnSync} = require('node:child_process');

const root = path.join(__dirname, '..');
const read = f => fs.readFileSync(path.join(root, f), 'utf8');

test('preflight runs every named gate and is wired before the heavy CI jobs', () => {
  const script = read('tools/preflight.mjs');
  for (const name of ['status.json index', 'roadmap counts', 'NOTES ledger', 'README guard',
    'version consistency', 'native patches', 'changed-files quick tests', 'workflow policy']) {
    assert.ok(script.includes(`check('${name}'`), `preflight has the ${name} gate`);
  }
  const build = read('.github/workflows/build.yml');
  const preflight = build.indexOf('- name: Preflight gate');
  const nodeTests = build.indexOf('- name: Dashboard and helper tests');
  const gradle = build.indexOf('Unit tests and lint');
  assert.ok(preflight > 0 && preflight < nodeTests && nodeTests < gradle, 'preflight runs before the full suite and Gradle');
  assert.match(build, /PREFLIGHT_BASE_SHA: \$\{\{ github\.event\.pull_request\.base\.sha \|\| github\.event\.before \}\}/);
  assert.match(build, /- name: Upload failure logs\n\s+if: failure\(\)/);
  assert.match(build, /name: build-checks-failure-logs/);
  assert.match(build, /\.ci-logs\//);
  assert.match(read('.gitignore'), /^\.ci-logs\/$/m);
});

test('workflow concurrency never cancels a tag release', () => {
  const release = read('.github/workflows/release.yml');
  assert.match(release, /group: release-\$\{\{ github\.event\.inputs\.tag \|\| github\.ref_name \}\}/);
  assert.match(release, /cancel-in-progress: false/);
  const desktop = read('.github/workflows/desktop.yml');
  assert.match(desktop, /cancel-in-progress: \$\{\{ github\.event_name == 'pull_request' \|\| \(github\.event_name == 'push' && !startsWith\(github\.ref, 'refs\/tags\/'\)\) \}\}/);
  assert.doesNotMatch(desktop, /cancel-in-progress: true/);
  const build = read('.github/workflows/build.yml');
  assert.match(build, /cancel-in-progress: \$\{\{ github\.event_name == 'pull_request' \}\}/);
});

test('preflight exits 0 on the current tree with the quick tests skipped', () => {
  const run = spawnSync(process.execPath, ['tools/preflight.mjs', '--no-tests'], {
    cwd: root, encoding: 'utf8', timeout: 120_000,
  });
  assert.equal(run.status, 0, `preflight failed:\n${run.stdout}\n${run.stderr}`);
  assert.match(run.stdout, /preflight: 8\/8 checks passed/);
  assert.match(run.stdout, /\d+ action references are 40-hex pinned/);
});

test('preflight names the failing tests instead of hiding them in a tail', () => {
  assert.match(read('tools/preflight.mjs'), /function failingTests\(output\)/);
  assert.match(read('tools/preflight.mjs'), /Failing tests \(\$\{names\.length\}\)/);
  assert.match(read('tools/preflight.mjs'), /not ok \\d\+\\s\+-/);
});
