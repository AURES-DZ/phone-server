'use strict';
// SECMON-R1 (REQ-20261223-079): baseline security findings register and reproducible
// inventory. Guards the register shape (id/severity/evidence/fix/status), the standing
// rule, honest limits (no fabricated scanner runs), and the baseline tool output.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const {spawnSync} = require('node:child_process');

const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');

test('SECMON baseline register exists with severity, evidence, fix and status per finding', () => {
  const doc = read('docs/SECMON-R1-BASELINE.md');
  assert.match(doc, /# SECMON-R1 — Security baseline & findings register/);
  assert.match(doc, /الملخص التنفيذي|Executive summary/);
  assert.match(doc, /Standing rule/);
  assert.match(doc, /NEW -> TRIAGED -> FIXING -> VERIFIED -> CLOSED|NEW → TRIAGED/);
  const ids = [...doc.matchAll(/^\| (SEC-\d{3}) \|/gm)].map(m => m[1]);
  assert.ok(ids.length >= 4, `findings listed (${ids.length})`);
  assert.equal(new Set(ids).size, ids.length, 'finding ids unique');
  for (const line of doc.split('\n').filter(l => /^\| SEC-\d{3} \|/.test(l))) {
    const cols = line.split('|').map(s => s.trim());
    // id, severity, component, evidence, fix, status
    assert.ok(cols.length >= 8, `finding row has columns: ${line.slice(0, 80)}`);
    assert.match(cols[2], /^(Critical|High|Medium|Low|Info)$/);
    assert.ok(cols[4].length > 10, `${cols[1]} has evidence`);
    assert.ok(cols[5].length > 10, `${cols[1]} has fix/remediation`);
    assert.match(cols[6], /^(NEW|TRIAGED|FIXING|VERIFIED|CLOSED|ACCEPTED_RISK)\b/);
  }
  // No Critical/High may sit without either a fix or an owner-approved risk acceptance.
  for (const line of doc.split('\n').filter(l => /^\| SEC-\d{3} \|/.test(l))) {
    const cols = line.split('|').map(s => s.trim());
    if (/^(Critical|High)$/.test(cols[2])) assert.ok(/VERIFIED|CLOSED|ACCEPTED_RISK/.test(cols[6]), `${cols[1]} needs fix or owner approval`);
  }
  // Honest limits are stated, not hidden.
  assert.match(doc, /NOT RUN locally|not run locally|no gitleaks binary/i);
});

test('the reproducible baseline tool reports real inventory and exits 0', () => {
  const run = spawnSync(process.execPath, ['tools/secmon-baseline.mjs', '--json'], {cwd: root, encoding: 'utf8', timeout: 60000});
  assert.equal(run.status, 0, run.stderr || run.stdout);
  const out = JSON.parse(run.stdout);
  assert.ok(out.trackedFiles > 100);
  assert.ok(out.manifest.totalPermissions >= 30);
  assert.ok(out.manifest.exportedComponents >= 5);
  assert.ok(out.dependencies.length >= 4, 'gradle dependency inventory');
  assert.ok(out.ci.gitleaksPinned, 'gitleaks CI gate present');
  assert.equal(out.ci.actionRefsUnpinned, 0, 'all workflow actions SHA-pinned');
  assert.ok(out.secretPatterns.realHits === 0, 'no real secret-like pattern hits outside placeholders/fixtures');
  assert.ok(out.secretPatterns.placeholderOrFixtureHits >= 1, 'known PEM placeholders/fixtures are classified');
});

test('SECMON baseline is linked from the roadmap with a standing rule', () => {
  const roadmap = read('docs/ROADMAP.md');
  assert.match(roadmap, /SECMON-R1/);
  assert.match(roadmap, /docs\/SECMON-R1-BASELINE\.md/);
  const doc = read('docs/SECMON-R1-BASELINE.md');
  assert.match(doc, /security-and-hardening/);
});

test('SECMON CI guard runs the baseline inventory and the periodic report is current', () => {
  const wf = read('.github/workflows/build.yml');
  assert.match(wf, /- name: SECMON baseline inventory\n\s+run: node tools\/secmon-baseline\.mjs --json > \.ci-logs\/secmon-baseline\.json/);
  const report = read('docs/SECMON-R1-REPORT-20261225.md');
  assert.match(report, /SECMON-R1 periodic report/);
  assert.match(report, /25 December 2026/);
  assert.match(report, /Arabic|بالعربية|الملخص/);
  assert.match(report, /New: \d+ · Fixed: \d+ · Open: \d+|new \/ fixed \/ open/i);
  assert.match(report, /SEC-001/);
  assert.match(report, /SEC-004/);
  assert.match(report, /NOT RUN locally/);
  assert.doesNotMatch(report, /sk-[A-Za-z0-9]{20,}|ghp_[A-Za-z0-9]{30,}/);
  const roadmap = read('docs/ROADMAP.md');
  assert.match(roadmap, /SECMON-R1-REPORT-20261225\.md/);
});
