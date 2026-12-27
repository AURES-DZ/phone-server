'use strict';
// AURORA-10..13 Feature surfaces polish guard (REQ-20261222-066):
// Modules / Files / Devices & Communications / Settings token-only polish on top
// of the LIVING-5 sweep; DOM/actions unchanged, rendered QA stays NOT VERIFIED.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');

function auroraBlock(css) {
  const start = css.indexOf('/* AURORA-10..13 Feature surfaces polish');
  assert.ok(start > 0, 'AURORA-10..13 CSS marker exists');
  const end = css.indexOf('/* LIVING-6 Phase 6 Motion', start);
  assert.ok(end > start, 'AURORA block ends before LIVING-6');
  return css.slice(start, end);
}

test('AURORA-10 Modules surface: cards shrink and wrap safely with a token focus ring', () => {
  const block = auroraBlock(read('app/src/main/assets/dashboard.css'));
  assert.match(block, /\.card\.mod \{ min-width: 0; \}/);
  assert.match(block, /\.card\.mod \.mod-head \{ flex-wrap: wrap; \}/);
  assert.match(block, /\.card\.mod \.btn:focus-visible/);
});

test('AURORA-11 Files surface: file actions meet the 44px touch target', () => {
  const block = auroraBlock(read('app/src/main/assets/dashboard.css'));
  assert.match(block, /\.file-list \.btn, \.devices-list \.btn[^{]*\{ min-height: 44px; \}/);
});

test('AURORA-12 Devices & Communications: comms lists shrink, wrap and focus visibly', () => {
  const block = auroraBlock(read('app/src/main/assets/dashboard.css'));
  const html = read('app/src/main/assets/dashboard.html');
  assert.match(html, /id="commsList"/);
  assert.match(html, /id="commsDevices"/);
  assert.match(block, /#commsList, #commsDevices, \.settings-pane \{ min-width: 0; \}/);
  assert.match(block, /#commsList \.btn:focus-visible, #commsList a:focus-visible, #commsDevices \.btn:focus-visible/);
  assert.match(block, /#commsList \.dev-name, #commsDevices \.dev-name \{ overflow-wrap: anywhere; \}/);
});

test('AURORA-13 Settings surface: panes shrink safely with 44px actions and focus ring', () => {
  const block = auroraBlock(read('app/src/main/assets/dashboard.css'));
  assert.match(block, /\.settings-pane \.btn:focus-visible/);
  assert.match(block, /\.settings-pane \.btn \{ min-height: 44px; \}/);
});

test('AURORA-10..13 block stays token-only and logical (no raw hex, no physical props)', () => {
  const block = auroraBlock(read('app/src/main/assets/dashboard.css'));
  assert.match(block, /var\(--nx-focus-ring\)/);
  assert.doesNotMatch(block, /#[0-9a-fA-F]{3,8}\b/, 'no raw hex colours');
  assert.doesNotMatch(block, /\b(margin|padding|border)-(left|right)\s*:|text-align:\s*(left|right)/, 'no physical inline properties');
  assert.doesNotMatch(block, /\b(margin|padding|gap)\s*:\s*[0-9]/, 'no raw spacing literals');
});
