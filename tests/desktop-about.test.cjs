'use strict';
// DESKTOP2-R1 polish: About & updates card is honest about manual-only freshness.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');
test('desktop About card shows publisher, running version and manual-only updates', () => {
  const ui = read('desktop/src/ui.html');
  assert.match(ui, /id="about"/);
  assert.match(ui, /id="aboutVersion"/);
  assert.match(ui, /Published by <b>Mecheri Abdellatif<\/b>/);
  assert.match(ui, /Update checks are manual only/);
  assert.match(ui, /never auto-downloads or installs updates/);
  assert.match(ui, /Check for updates on GitHub/);
  assert.match(ui, /aboutVersion'\)\.textContent = 'v' \+ state\.version/);
  const audit = read('docs/DESKTOP-PARITY-AUDIT.md');
  assert.match(audit, /about polish 26 December 2026/);
});
