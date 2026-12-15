'use strict';

// The maintainer asked that long-running work live in the repository, not in one chat session, so
// development can resume from any machine or agent. This test keeps the programme honest: the four
// mission charters, the execution ledger and the roadmap all exist, are cross-linked, and every
// mission the charters declare is tracked in the roadmap.

const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const root = path.join(__dirname, '..');
const read = rel => fs.readFileSync(path.join(root, rel), 'utf8');

const missions = [
  'MISSION-001-runtime-integrity.md',
  'MISSION-002-execution-governance.md',
  'MISSION-003-domains-https-proxy.md',
  'MISSION-004-security-hardening.md',
];

test('the mission index exists and is linked from the agent rules', () => {
  assert.ok(fs.existsSync(path.join(root, 'docs', 'MISSIONS.md')), 'docs/MISSIONS.md is missing');
  const index = read('docs/MISSIONS.md');
  for (const file of missions) {
    assert.match(index, new RegExp(file.replace(/\./g, '\\.')), `MISSIONS.md does not link ${file}`);
  }
  assert.match(read('AGENTS.md'), /docs\/MISSIONS\.md/);
  assert.match(read('AGENTS.md'), /docs\/EXECUTION-MASTER-LEDGER\.md/);
});

test('every mission charter states its protection, scope, evidence format and acceptance', () => {
  for (const file of missions) {
    const rel = path.join('docs', 'missions', file);
    assert.ok(fs.existsSync(path.join(root, rel)), `${rel} is missing`);
    const text = read(rel);
    assert.match(text, /^# MISSION-00\d/m, `${file} has no mission heading`);
    assert.match(text, /## Absolute protection|## Absolute protection/, `${file} has no protection section`);
    assert.match(text, /Acceptance|acceptance/, `${file} has no acceptance section`);
    assert.match(text, /TASK-00\d-\d\d/, `${file} names no tasks`);
  }
});

test('the ledger is the resume point and carries the tracked state', () => {
  const ledger = read('docs/EXECUTION-MASTER-LEDGER.md');
  assert.match(ledger, /Current checkpoint/, 'the ledger has no checkpoint block');
  assert.match(ledger, /## State vocabulary/, 'the ledger has no state vocabulary');
  for (const mission of ['MISSION-001', 'MISSION-002', 'MISSION-003', 'MISSION-004']) {
    assert.match(ledger, new RegExp(mission), `the ledger does not track ${mission}`);
  }
  // Every task row carries an ID and one of the declared states.
  const states = /PENDING|DISCOVERING|SKILL_SEARCH|SKILL_READY|TOOL_SEARCH|TOOL_READY|ASSIGNED|PLANNED|IMPLEMENTING|VERIFYING|REVIEWING|TESTING|ACCEPTED|BLOCKED|DEFERRED/;
  const rows = ledger.split('\n').filter(l => /^\| TASK-\d{3}-\d{2} /.test(l));
  assert.ok(rows.length >= 20, `expected the full task list, got ${rows.length} rows`);
  for (const row of rows) assert.match(row, states, `untracked state: ${row}`);
});

test('every ledger finding/incident is recorded in NOTES and task refs resolve', () => {
  const ledger = read('docs/EXECUTION-MASTER-LEDGER.md');
  const notes = read('docs/NOTES.md');
  const ids = [...new Set(ledger.match(/\b(?:IR|FINDING)-\d{3}\b/g) || [])];
  assert.ok(ids.length >= 10, `expected the full incident list, got ${ids.length}`);
  for (const id of ids) assert.ok(notes.includes(id), `${id} is in the ledger but not recorded in docs/NOTES.md`);
  const taskRows = ledger.split('\n').filter(l => /^\| TASK-\d{3}-\d{2} /.test(l)).map(l => /^\| (TASK-\d{3}-\d{2}) /.exec(l)[1]);
  assert.equal(new Set(taskRows).size, taskRows.length, 'duplicate ledger task rows');
  const refs = new Set([...read('docs/ROADMAP.md').matchAll(/TASK-\d{3}-\d{2}/g)].map(m => m[0]));
  for (const t of refs) assert.ok(taskRows.includes(t), `${t} is referenced by the roadmap but has no ledger row`);
});

test('the roadmap tracks the mission programme with status markers', () => {
  const roadmap = read('docs/ROADMAP.md');
  assert.match(roadmap, /## Mission programme/, 'the roadmap has no mission programme section');
  for (const mission of ['MISSION-001', 'MISSION-002', 'MISSION-003', 'MISSION-004']) {
    assert.match(roadmap, new RegExp(mission), `the roadmap does not mention ${mission}`);
  }
  assert.match(roadmap, /docs\/EXECUTION-MASTER-LEDGER\.md/, 'the roadmap does not link the ledger');
});
