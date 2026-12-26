'use strict';
// RG-P10 release gate: every scenario evidenced or honestly NOT VERIFIED with reasons.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const root = path.join(__dirname, '..');
const doc = fs.readFileSync(path.join(root, 'docs/RG-P10-RELEASE-GATE.md'), 'utf8');
test('RG-P10 gate names every scenario and keeps device items honestly NOT VERIFIED', () => {
  for (const id of ['RG-P6', 'RG-P7', 'RG-P8', 'RG-P9', 'RG-P10']) assert.ok(doc.includes(id), id);
  assert.match(doc, /NOT VERIFIED on device/);
  assert.match(doc, /51944356777/);
  assert.match(doc, /no Chromium browser binary|require\('playwright'\) absent/);
  assert.match(doc, /adb.*absent/);
});
