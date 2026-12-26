'use strict';
// REQ-20261223-160 Phase A: PhotoRec feasibility doc with cited package evidence and go/no-go.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const root = path.join(__dirname, '..');
const doc = fs.readFileSync(path.join(root, 'docs/PHOTOREC-INTEGRATION.md'), 'utf8');
const roadmap = fs.readFileSync(path.join(root, 'docs/ROADMAP.md'), 'utf8');
test('PhotoRec Phase A records package evidence, CLI/device limits and design safety', () => {
  for (const token of ['Alpine aarch64', 'testdisk', '7.2-r1', '7.2-r4', 'v3.20', 'v3.22', 'edge',
    'pkgs.alpinelinux.org', 'GO', 'image-file mode', 'read-only', 'Never default-scan internal system partitions',
    'TestDisk partition repair is deferred', 'NOT VERIFIED', 'command -v photorec'])
    assert.ok(doc.includes(token), token);
  assert.match(doc, /Go \/ no-go recommendation/i);
  assert.match(roadmap, /PHOTOREC-0|PHOTOREC-1|PHOTOREC-INTEGRATION/);
});
