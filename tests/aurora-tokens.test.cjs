'use strict';
// AURORA-01: the token inventory must match the tree it describes.
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');

const doc = fs.readFileSync('docs/AURORA-TOKENS.md', 'utf8');
const html = fs.readFileSync('app/src/main/assets/dashboard.html', 'utf8');
const css = fs.readFileSync('app/src/main/assets/dashboard.css', 'utf8');

test('every SKINS id is named in the inventory', () => {
  const seg = html.slice(html.indexOf('SKINS = ['), html.indexOf('SKINS = [') + 3000);
  const ids = [...seg.matchAll(/id:\s*'([^']+)'/g)].map(m => m[1]);
  assert.ok(ids.length >= 13, `expected the skin list, got ${ids.length}`);
  for (const id of ids) assert.ok(doc.includes(id), `inventory names ${id}`);
});

test('token counts in the doc match the CSS today', () => {
  const rootStart = css.indexOf(':root');
  const root = css.slice(rootStart, css.indexOf('}', rootStart));
  const rootVars = [...root.matchAll(/(--[a-z0-9-]+)\s*:/g)].length;
  assert.ok(doc.includes(`| \`dashboard.css\` \`:root\` | ${rootVars} vars |`), `:root count ${rootVars} is recorded`);
  const all = new Set([...css.matchAll(/(--[a-z0-9-]+)\s*:/g)].map(m => m[1])).size;
  assert.ok(doc.includes(`| ${all} custom properties |`), `all-vars count ${all} is recorded`);
});

test('the parity gate still pins the default identity', () => {
  const parity = fs.readFileSync('tests/token-parity.test.cjs', 'utf8');
  assert.match(parity, /ps-light/);
  assert.match(doc, /ps-light/);
  assert.match(doc, /ps-dark/);
});
