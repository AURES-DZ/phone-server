'use strict';
// REQ-20261222-054: the desktop app serves the same brand mark as the dashboard.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const root = path.join(__dirname, '..');

test('the desktop favicon is the current Phone Server mark, not the old H', () => {
  const svg = fs.readFileSync(path.join(root, 'app/src/main/assets/favicon.svg'), 'utf8').trim();
  const ui = fs.readFileSync(path.join(root, 'desktop/src/ui.rs'), 'utf8');
  assert.ok(ui.includes(svg), 'desktop/src/ui.rs embeds app/src/main/assets/favicon.svg verbatim');
  assert.ok(!ui.includes('#b1f177'), 'the old green H icon is gone');
});
