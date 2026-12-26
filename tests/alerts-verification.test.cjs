'use strict';
// P1-5 REQ-087 alerts verification closure: evidence doc records the classifier/route/UI
// checks with real test results and keeps device-only verification honest.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');

test('alerts verification closure doc records evidence and honest device limit', () => {
  const doc = read('docs/ALERTS-VERIFICATION.md');
  assert.match(doc, /Alerts verification closure/);
  assert.match(doc, /REQ-20261223-087/);
  assert.match(doc, /tests\/alerts\.test\.cjs/);
  assert.match(doc, /tests\/connection-guard\.test\.cjs/);
  assert.match(doc, /11\/11|11 tests|pass 11/);
  assert.match(doc, /loopback|LAN|CGNAT|PUBLIC|UNKNOWN/);
  assert.match(doc, /NOT VERIFIED/);
  assert.match(doc, /device/);
  const roadmap = read('docs/ROADMAP.md');
  assert.match(roadmap, /docs\/ALERTS-VERIFICATION\.md/);
});
