'use strict';
// REQ-20261222-055: the Windows zip must be runnable - the exe is not on PATH,
// so the docs give the exact command and the zip carries a forwarding launcher.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');

test('Windows users get an exact command and a forwarding launcher', () => {
  const readme = read('desktop/README.md');
  assert.match(readme, /\\phone-server-desktop\.exe pair 192\.168\.1\.20 123456/);
  assert.match(readme, /not in your PATH/);
  const cmd = read('desktop/packaging/windows/phone-server-desktop.cmd');
  assert.match(cmd, /"%~dp0phone-server-desktop\.exe" %\*/);
  const workflow = read('.github/workflows/desktop.yml');
  assert.match(workflow, /packaging\/windows\/phone-server-desktop\.cmd dist\//, 'the launcher is in the Windows zip');
});
