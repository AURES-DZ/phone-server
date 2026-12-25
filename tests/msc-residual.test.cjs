'use strict';
// MSC-R1 honest residual acceptance check: criteria are marked MET / PARTIAL / NOT VERIFIED
// with real evidence; the item stays [~] until device + rendered matrix acceptance is true.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');

test('MSC-R1 residual acceptance table is honest and linked from the roadmap', () => {
  const doc = read('docs/MSC-R1-RESIDUAL.md');
  assert.match(doc, /MSC-R1 residual acceptance/);
  assert.match(doc, /REQ-20261223-078/);
  assert.match(doc, /REQ-078[^\n]*\[~\]|\[~\][^\n]*REQ-078|stays open|remains \*\*\[~\]\*\*/);
  const rows = doc.split('\n').filter(l => /^\| \d+ \|/.test(l));
  assert.equal(rows.length, 15, 'all 15 spec acceptance criteria listed');
  for (const row of rows) {
    const cols = row.split('|').map(s => s.trim());
    assert.match(cols[3], /^(MET|PARTIAL|NOT VERIFIED|GAP)$/, row.slice(0, 80));
    assert.ok(cols[4].length > 10, `criterion ${cols[1]} has evidence`);
  }
  assert.match(doc, /docs\/MSC-R1-PHASE0-AUDIT\.md/);
  assert.match(doc, /tests\/msc-comms\.test\.cjs/);
  assert.match(doc, /tests\/callsux\.test\.cjs/);
  assert.match(doc, /visual\.yml/);
  assert.match(doc, /NOT VERIFIED/);
  const roadmap = read('docs/ROADMAP.md');
  assert.match(roadmap, /docs\/MSC-R1-RESIDUAL\.md/);
  assert.match(roadmap, /- \[~\] Unified Communications section \(MSC-R1/, 'REQ-078 stays in progress, not falsely closed');
});
