'use strict';
// DESKTOP2-R2 connection slice: read-only connection details from real /api/status.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');
test('desktop connection card mirrors real /api/status state with safe unpaired dashes', () => {
  const ui = read('desktop/src/ui.html');
  for (const id of ['connectionCard', 'connState', 'connPhone', 'connAddress', 'connComputer', 'connCommands'])
    assert.ok(ui.includes(`id="${id}"`), id);
  assert.match(ui, /state\.paired \? state\.phone : '—'/);
  assert.match(ui, /state\.paired \? state\.address : '—'/);
  assert.match(ui, /state\.paired \? state\.computerId : '—'/);
  assert.match(ui, /state\.allowCommands \? 'Allowed' : 'Blocked'/);
  assert.doesNotMatch(ui, /connPhone['"]\)\.textContent\s*=\s*['"]192\./, 'no hardcoded paired values in connPhone binding');
  const audit = read('docs/DESKTOP-PARITY-AUDIT.md');
  assert.match(audit, /R2 connection progress \(26 December 2026\)/);
});
