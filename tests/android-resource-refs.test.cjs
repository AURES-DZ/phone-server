'use strict';
// Guards every R.string.<key> referenced from Android Kotlin against values/strings.xml.
// Regression guard for the O-037 AdGuard dashboard CI red where adguard_hero_stats and
// adguard_user_rules were referenced in Kotlin but never added to strings.xml.
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const root = path.resolve(__dirname, '..');

function walk(dir, out = []) {
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) walk(full, out);
    else if (entry.name.endsWith('.kt')) out.push(full);
  }
  return out;
}

function definedStrings() {
  const xml = fs.readFileSync(path.join(root, 'app/src/main/res/values/strings.xml'), 'utf8');
  const set = new Set();
  for (const m of xml.matchAll(/<string\s+name="([^"]+)"/g)) set.add(m[1]);
  return set;
}

test('every R.string key used in Kotlin exists in values/strings.xml', () => {
  const defined = definedStrings();
  const missing = [];
  for (const file of walk(path.join(root, 'app/src/main/java'))) {
    const src = fs.readFileSync(file, 'utf8');
    for (const m of src.matchAll(/(?<!android\.)\bR\.string\.([A-Za-z0-9_]+)/g)) {
      if (!defined.has(m[1])) missing.push(`${path.relative(root, file)}: ${m[1]}`);
    }
  }
  assert.deepEqual(missing, [], `missing string resources:\n${missing.join('\n')}`);
});
