'use strict';
// REQ-20261223-140 Phase 0: the Dec-26 reconciliation section exists with all 12 required
// baseline items, literal branch/CI facts, per-failure JVM verdicts and honest limits.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const root = path.join(__dirname, '..');
const doc = fs.readFileSync(path.join(root, 'docs/EXPERIENCE-MASTER-PLAN-2.0.md'), 'utf8');
const start = doc.indexOf('## 16. Radical UI Rebuild 2.0');
assert.ok(start > 0, 'Dec-26 section exists');
const sec = doc.slice(start);

test('Phase 0 section covers all 12 required baseline items', () => {
  for (const h of ['16.1 Actual baseline', '16.2 Android screen inventory', '16.3 Web page and action inventory',
    '16.4 Duplicate route/surface matrix', '16.5 Theme precedence defect', '16.6 Module/service presentation matrix',
    '16.7 Android target navigation', '16.8 Web component architecture', '16.9 Relevant open NOTES items',
    '16.10 Test and screenshot baseline', '16.11 Dependency-aware execution plan', '16.12 Rollback and regression strategy'])
    assert.ok(sec.includes(`### ${h}`), h);
});

test('Phase 0 records literal branch/CI facts and per-failure JVM verdicts', () => {
  assert.match(sec, /5953f44b199063063d75db1640a111aa482c7ca8/);
  assert.match(sec, /be20e7339458798356c88a17d0e838fa91b7a309/);
  assert.match(sec, /186 ahead \/ 7 behind/);
  assert.match(sec, /not present.*local object store|not an ancestor/);
  assert.match(sec, /51919226909.*success/);
  assert.match(sec, /51918844433.*success/);
  for (const f of ['AiModelsCoreTest.freeClassificationKeepsPaidAndUnusableOut', 'PermissionAuditCoreTest.toJsonProducesValidJson',
    'PermissionAuditCoreTest.specialCoreHasCorrectPermissions', 'TimedStopCoreTest.parseAndFormatTime'])
    assert.ok(sec.includes(f), f);
  assert.match(sec, /production\s+classification bug|stale assertion|wrong fixture expectation/);
  assert.match(sec, /NOT VERIFIED/);
  assert.match(sec, /Five destinations: \*\*Home, Devices, Apps, Activity, Settings\*\*/);
  assert.match(sec, /7-section|7 sections|7-section|7-section/);
  assert.match(sec, /52 Open.*124 Fixed — needs device check/);
});
