'use strict';
// REQ-20261223-179 Living Control Surface (phases 1-7): audit + token/phase guards.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');

test('Phase 1 audit is committed with measured inventory, real sources and honest visual-QA limits', () => {
  const doc = read('docs/LIVING-CONTROL-SURFACE-AUDIT.md');
  for (const token of ['REQ-20261223-179', 'Phase 1', 'Phase 2', 'Phase 3', 'Phase 4', 'Phase 5',
    'Phase 6', 'Phase 7', 'dashboard.html', 'dashboard.css', 'tokens.json', 'UiTokens', 'AURORA',
    'data-view', 'BRANCH', 'my-main', 'BLOCKED / NOT VERIFIED', 'visual.yml', 'no screenshot'])
    assert.ok(doc.toLowerCase().includes(token.toLowerCase()), token);
  assert.match(doc, /never `main`/);
  assert.match(read('docs/ROADMAP.md'), /LIVING-1/);
});
