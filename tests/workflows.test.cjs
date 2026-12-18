'use strict';
// Regression guards for the 2026-12-18 workflow audit (W-01/W-02/W-03).
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const root = path.join(__dirname, '..');
const read = f => fs.readFileSync(path.join(root, f), 'utf8');

test('build.yml validates pushes to BOTH main and my-main (W-01)', () => {
  const y = read('.github/workflows/build.yml');
  assert.match(y, /branches:\s*\[main,\s*my-main\]/);
  assert.match(y, /pull_request:/);
  assert.match(y, /workflow_dispatch:/);
  // Concurrency must never cancel main-branch validation.
  assert.match(y, /cancel-in-progress:\s*\$\{\{ github\.event_name == 'pull_request' \}\}/);
});

test('secret scan is the pinned free gitleaks CLI, no licensed action (W-02)', () => {
  const y = read('.github/workflows/build.yml');
  assert.match(y, /gitleaks_8\.24\.2_linux_x64\.tar\.gz/);
  assert.match(y, /--config \.gitleaks\.toml --redact/);
  assert.doesNotMatch(y, /gitleaks-action|GITLEAKS_LICENSE/i);
  assert.ok(fs.existsSync(path.join(root, '.gitleaks.toml')));
});

test('README local targets referenced by the site validator exist (W-03)', () => {
  for (const f of ['docs/guides/remote-access.md', 'docs/modules.md', 'docs/guides/alpine-packages.md']) {
    assert.ok(fs.existsSync(path.join(root, f)), `missing ${f}`);
  }
});
