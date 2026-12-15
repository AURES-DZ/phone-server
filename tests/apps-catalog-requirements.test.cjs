// Run with node --test tests/apps-catalog-requirements.test.cjs (no dependencies).
// Schema governance for the wave-17 catalog requirement fields declared in
// app/src/main/assets/apps.json and consumed by ModuleReadinessCore:
//
//   "minPrivilege":      "root" | "shizuku"   (absent = no privilege condition)
//   "prerequisites":     ["<catalog id>", ...] (absent/empty = no prerequisite condition)
//   "needsPhoneStorage": true | false          (absent = no storage condition)
//
// The shipped-catalog grammar is deliberately stricter than the tolerant Kotlin
// parsers (Apps.parse + ModuleReadinessCore.parsePrivilege/parsePrerequisites/
// parseNeedsPhoneStorage), which map unknown values to "absent" and never block:
// here only the canonical values below may appear in the committed catalog, every
// prerequisite id must exist, and the prerequisite graph must be acyclic. The
// existing "arches" field (the ABI condition) is guarded against the same known
// registry names so readiness-relevant values cannot drift silently.
//
// Declaring a field is an audited claim, not decoration: add one only for an entry
// whose install/run scripts genuinely require that condition today (see the wave-17
// audit in the change report). As of wave 17 no entry declares any of the three new
// fields, because no entry provably qualifies — this suite goes green on the empty
// declaration and will validate the first audited addition when one lands.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');

const catalog = JSON.parse(fs.readFileSync('app/src/main/assets/apps.json', 'utf8'));
const appsKt = fs.readFileSync('app/src/main/java/dev/phoneserver/Apps.kt', 'utf8');
const dashboardKt = fs.readFileSync('app/src/main/java/dev/phoneserver/Dashboard.kt', 'utf8');

const validPrivileges = new Set(['root', 'shizuku']);
const validArches = new Set(['arm64', 'arm', 'amd64']);
const ids = new Set(catalog.map(a => a.id));

test('catalog parses with unique ids, so prerequisite references are unambiguous', () => {
  assert.ok(Array.isArray(catalog), 'apps.json must be a JSON array');
  assert.equal(ids.size, catalog.length, 'catalog ids must be unique');
  for (const app of catalog) assert.ok(typeof app.id === 'string' && app.id.length > 0, 'every entry needs a non-empty string id');
});

test('minPrivilege, when declared, is a canonical known tier', () => {
  for (const app of catalog.filter(a => 'minPrivilege' in a)) {
    assert.equal(typeof app.minPrivilege, 'string', `${app.id} minPrivilege must be a string`);
    assert.ok(validPrivileges.has(app.minPrivilege),
      `${app.id} has unknown minPrivilege "${app.minPrivilege}" (known: ${[...validPrivileges].join(', ')})`);
  }
});

test('prerequisites, when declared, are existing catalog ids (no self-reference, no duplicates)', () => {
  for (const app of catalog.filter(a => 'prerequisites' in a)) {
    assert.ok(Array.isArray(app.prerequisites), `${app.id} prerequisites must be an array`);
    const seen = new Set();
    for (const dep of app.prerequisites) {
      assert.equal(typeof dep, 'string', `${app.id} prerequisite must be a string id`);
      assert.ok(dep.length > 0 && dep === dep.trim(), `${app.id} prerequisite "${dep}" must be a non-empty trimmed id`);
      assert.ok(ids.has(dep), `${app.id} prerequisite "${dep}" does not exist in the catalog`);
      assert.notEqual(dep, app.id, `${app.id} must not depend on itself`);
      assert.ok(!seen.has(dep), `${app.id} lists prerequisite "${dep}" more than once`);
      seen.add(dep);
    }
  }
});

test('the prerequisite graph is acyclic', () => {
  const graph = new Map(catalog.map(a => [a.id, Array.isArray(a.prerequisites) ? a.prerequisites : []]));
  const state = new Map(); // id -> 'visiting' | 'done'
  const visit = (id, trail) => {
    assert.notEqual(state.get(id), 'visiting', `prerequisite cycle detected: ${[...trail, id].join(' -> ')}`);
    if (state.get(id) === 'done') return;
    state.set(id, 'visiting');
    for (const dep of graph.get(id) || []) visit(dep, [...trail, id]);
    state.set(id, 'done');
  };
  for (const id of graph.keys()) visit(id, []);
});

test('needsPhoneStorage, when declared, is a known boolean', () => {
  for (const app of catalog.filter(a => 'needsPhoneStorage' in a)) {
    assert.equal(typeof app.needsPhoneStorage, 'boolean',
      `${app.id} needsPhoneStorage must be a boolean (got ${typeof app.needsPhoneStorage})`);
  }
});

test('arches, when declared, use only known registry arch names', () => {
  for (const app of catalog.filter(a => 'arches' in a)) {
    assert.ok(Array.isArray(app.arches) && app.arches.length > 0, `${app.id} arches must be a non-empty array when present`);
    for (const arch of app.arches) {
      assert.ok(validArches.has(arch), `${app.id} has unknown arch "${arch}" (known: ${[...validArches].join(', ')})`);
    }
    assert.equal(new Set(app.arches).size, app.arches.length, `${app.id} arches must not repeat a value`);
  }
});

test('Apps.kt parses the requirement fields and Dashboard wires them through the core parsers', () => {
  for (const field of ['"minPrivilege"', '"prerequisites"', '"needsPhoneStorage"']) {
    assert.ok(appsKt.includes(field), `Apps.kt must read the ${field} catalog field`);
  }
  assert.ok(dashboardKt.includes('ModuleReadinessCore.parsePrivilege(a.minPrivilege)'),
    'Dashboard must pass the declared privilege through ModuleReadinessCore.parsePrivilege');
  assert.ok(dashboardKt.includes('ModuleReadinessCore.parsePrerequisites(a.prerequisites)'),
    'Dashboard must pass the declared prerequisites through ModuleReadinessCore.parsePrerequisites');
  assert.ok(dashboardKt.includes('ModuleReadinessCore.parseNeedsPhoneStorage(a.needsPhoneStorage)'),
    'Dashboard must pass the declared storage need through ModuleReadinessCore.parseNeedsPhoneStorage');
});
