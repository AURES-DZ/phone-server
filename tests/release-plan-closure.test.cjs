'use strict';
// P1-1 REQ-088 release plan formal closure: the REL2-R3 checklist may only be ticked with
// evidence or an explicit deviation; owner device verification and sync remain open honestly.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');

test('REL2-R3 checklist is evidenced and deviations stay honest', () => {
  const plan = read('docs/RELEASE-1.1.0-PLAN.md');
  const checklist = plan.slice(plan.indexOf('## 7. Release REL2-R3 checklist'), plan.indexOf('## 8. Risks'));
  assert.match(checklist, /- \[x\] `version\.properties` = `VERSION_NAME=1\.1\.0`/);
  assert.match(checklist, /- \[x\] `docs\/releases\/v1\.1\.0\.md` \+ `CHANGELOG\.md`/);
  assert.match(checklist, /- \[x\] `node tools\/preflight\.mjs` 8\/8/);
  assert.match(checklist, /- \[x\] Owner dispatches tag `v1\.1\.0`/);
  assert.match(checklist, /- \[x\] 14 assets \+ `SHA256SUMS` present/);
  assert.match(checklist, /14 assets verified via GitHub API 2026-12-25/);
  assert.match(checklist, /https:\/\/github\.com\/AURES-DZ\/phone-server\/releases\/tag\/v1\.1\.0/);
  // Honest open items: main/website sync and owner device verification are not faked.
  assert.match(checklist, /- \[ \] `main` synced; Website green/);
  assert.match(checklist, /main`? is at `6138ed3a`/);
  assert.match(checklist, /- \[ \] Owner verifies `sha256sum -c/);
  assert.match(checklist, /NOT VERIFIED|not yet verified by the owner/i);
  // Release URL recorded in evidence.
  assert.match(plan, /v1\.1\.0 release: https:\/\/github\.com\/AURES-DZ\/phone-server\/releases\/tag\/v1\.1\.0/);
});
