'use strict';
// REQ-140 Phase 4/5: per-defect ledger in docs/NOTES.md (report/cause/repro/fix/regression/
// CI/device/limitations) and the 20-item minimum defect audit that closes the programme.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');

test('20-item defect audit exists with evidence and honest status per item', () => {
  const doc = read('docs/UI-REBUILD-2-DEFECT-AUDIT.md');
  assert.match(doc, /20-item|20 item|### 1\./);
  const items = [...doc.matchAll(/^### (\d+)\. (.+)$/gm)].map(m => ({n: Number(m[1]), title: m[2]}));
  assert.ok(items.length >= 20, `expected >= 20 audit items, got ${items.length}`);
  assert.deepEqual(items.map(i => i.n), items.map((_, i) => i + 1), 'items numbered consecutively');
  for (const i of items) {
    const start = doc.indexOf(`### ${i.n}. `);
    const next = items.find(x => x.n === i.n + 1);
    const block = doc.slice(start, next ? doc.indexOf(`### ${next.n}. `, start) : undefined);
    for (const field of ['Report:', 'Cause:', 'Repro:', 'Fix:', 'Regression:', 'CI:', 'Device state:', 'Limitations:', 'Status:'])
      assert.ok(block.includes(field), `item ${i.n} missing ${field}`);
    assert.match(block, /Status:\*\* (Fixed|Open|BLOCKED|NOT VERIFIED)/, `item ${i.n} status vocabulary`);
  }
  assert.match(doc, /no new Android dependencies/i);
  assert.match(doc, /security gates? (not|must not) (be )?weaken|Security gates? unchanged/i);
  assert.match(doc, /BLOCKED|NOT VERIFIED/);
});

test('NOTES ledger records each REQ-140 defect with full fields', () => {
  const notes = read('docs/NOTES.md');
  for (const title of [
    'REQ-140-UI-01: Dashboard appearance could be shadowed by Config.appearance and was never mirrored back',
    'REQ-140-UI-02: Module primary action was not contextual and read state outside the service cores',
    'REQ-140-UI-03: Duplicate databases view declaration and duplicate native settings entry points',
    'REQ-140-UI-04: Polling lost query/filter/form state and did not mark stale data honestly',
  ]) {
    assert.ok(notes.includes(`### ${title}`), `missing NOTES entry: ${title}`);
    const start = notes.indexOf(`### ${title}`);
    const next = notes.indexOf('\n### ', start + 4);
    const block = notes.slice(start, next > start ? next : undefined);
    for (const field of ['Report', 'Cause', 'Repro', 'Fix', 'Regression', 'CI', 'Device state', 'Limitations', 'Status'])
      assert.match(block, new RegExp(`- \\*\\*${field}:\\*\\*`), `${title} missing ${field}`);
    assert.match(block, /- \*\*Status:\*\* Fixed/, `${title} status`);
  }
  const notesTest = read('tests/notes.test.cjs');
  assert.match(notesTest, /Report.*Cause.*Fix.*Status/);
});

test('Phase 5 verification record states every gate and blocked evidence honestly', () => {
  const doc = read('docs/EXPERIENCE-MASTER-PLAN-2.0.md');
  const start = doc.indexOf('## 16. Radical UI Rebuild 2.0');
  assert.ok(start > 0);
  const sec = doc.slice(start);
  assert.match(sec, /Phase 5|Verification/);
  assert.match(sec, /no Chromium|Chromium.*(absent|unavailable|BLOCKED)/);
  assert.match(sec, /no `?adb|adb.*(absent|unavailable)/);
  assert.match(sec, /BLOCKED/);
  assert.match(sec, /NOT VERIFIED/);
});
