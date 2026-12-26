'use strict';
// DESKTOP2-R0: the parity audit is committed and describes the real desktop build.
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');

const doc = fs.readFileSync('docs/DESKTOP-PARITY-AUDIT.md', 'utf8');
const ui = fs.readFileSync('desktop/src/ui.html', 'utf8');
const main = fs.readFileSync('desktop/src/main.rs', 'utf8');

test('the audit covers every capability row with a status', () => {
  for (const cap of ['Webcam', 'MacroPads', 'Pairing', 'Files', 'Notifications', 'Updates', 'Settings', 'Logs', 'Cluster devices', 'AI chat', 'Printers', 'Phone control', 'Talk']) {
    assert.ok(doc.includes(cap), `audit covers ${cap}`);
  }
  for (const phase of ['DESKTOP2-R1', 'DESKTOP2-R2', 'DESKTOP2-R3', 'DESKTOP2-R4']) assert.ok(doc.includes(phase), phase);
  assert.match(doc, /No app code changed/);
});

test('the audit describes the real desktop UI, not an imagined one', () => {
  assert.match(ui, /<h2>Camera<\/h2>/);
  assert.match(ui, /<h2>MacroPads<\/h2>/);
  assert.match(main, /phone-server-desktop pair/);
  assert.match(ui, /id="filesCard"/, 'R2: read-only Files card exists');
  assert.doesNotMatch(ui, /printers|Notifications/, 'no printers/notifications cards yet (audit is honest)');
  assert.match(ui, /id="appVersion"/, 'R1: the running version is shown');
  assert.match(ui, /Check for updates/, 'R1: a manual update check link');
  assert.match(ui, /state\.version/, 'filled from /api/status version, not hardcoded');
});
