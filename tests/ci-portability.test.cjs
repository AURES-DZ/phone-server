'use strict';
// CI red guard (Build 51841708306): tests must never read absolute sandbox paths that do not
// exist on GitHub runners, and route source must not declare duplicate local vals.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');

test('tests and tools never depend on absolute sandbox paths', () => {
  const offenders = [];
  for (const dir of ['tests', 'tools']) {
    for (const name of fs.readdirSync(path.join(root, dir))) {
      if (!/\.(cjs|mjs|js)$/.test(name)) continue;
      const file = path.join(root, dir, name);
      if (!fs.statSync(file).isFile()) continue;
      const src = fs.readFileSync(file, 'utf8');
      if (src.includes('/root/workspace/' + 'GAPGS')) offenders.push(`${dir}/${name}`);
    }
  }
  assert.deepEqual(offenders, [], `absolute sandbox path in: ${offenders.join(', ')}`);
  assert.ok(fs.existsSync(path.join(root, 'docs/FREE-MODEL-ROUTES.md')), 'in-repo route snapshot exists');
});

test('comms route declares dirFilter once per route (no duplicate val)', () => {
  const src = read('app/src/main/java/dev/phoneserver/DashboardCallsMessagesRoutes.kt');
  assert.equal((src.match(/val dirFilter = r\.query\["direction"\]/g) || []).length, 2, 'one dirFilter in each comms read');
  assert.doesNotMatch(src, /val dirFilter = [^\n]+\n\s*val dirFilter =/, 'no stacked duplicate declaration');
});

test('Kotlin JUnit assertions use message-first order (CI Build 51843512673 guard)', () => {
  const dir = path.join(root, 'app/src/test/java/dev/phoneserver');
  const offenders = [];
  for (const name of fs.readdirSync(dir)) {
    if (!name.endsWith('.kt')) continue;
    const src = fs.readFileSync(path.join(dir, name), 'utf8');
    for (const line of src.split('\n')) {
      if (/\bassert(?:True|False)\([^;\n]*\),\s*"[^"]*"\)\s*$/.test(line)) offenders.push(`${name}: ${line.trim().slice(0, 80)}`);
    }
  }
  assert.deepEqual(offenders, [], `message-second JUnit assert found:\n${offenders.join('\n')}`);
});
