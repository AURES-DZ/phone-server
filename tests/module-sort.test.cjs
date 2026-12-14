'use strict';
// Guards "sort by status": running services and modules must come first, and the dashboard must
// offer the sort selector that makes it explicit.
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const html = fs.readFileSync(path.join(__dirname, '..', 'app/src/main/assets/dashboard.html'), 'utf8');
const i18n = fs.readFileSync(path.join(__dirname, '..', 'app/src/main/assets/dashboard-i18n.js'), 'utf8');

test('running ranks before starting, failing, stopped and not installed', () => {
  const rank = html.match(/const STATE_RANK = \{[^}]+\}/);
  assert.ok(rank, 'STATE_RANK is defined');
  assert.match(rank[0], /running: 0/);
  assert.match(rank[0], /starting: 1/);
  assert.match(rank[0], /backoff: 2/);
  assert.match(rank[0], /stopped: 3/);
  const fn = html.match(/const stateRank = [^;]+;/);
  assert.ok(fn, 'stateRank helper exists');
  assert.match(fn[0], /installed === false \? 4/);
});

test('the overview services list is sorted by state', () => {
  assert.match(html, /\[\.\.\.services\]\s*\.sort\(\(a, b\) => \(STATE_RANK\[a\.state\] \?\? 3\) - \(STATE_RANK\[b\.state\] \?\? 3\)/);
});

test('the modules list offers the status sort and groups running first', () => {
  assert.match(html, /id="modSort"/, 'the sort selector exists');
  assert.match(html, /<option value="state"[^>]*>/, 'status is an option');
  assert.match(html, /const modCompare =/, 'the comparator exists');
  assert.match(html, /stateRank\(a\) - stateRank\(b\)/, 'status is part of the modules order');
  // Running leads the installed groups; needs-attention follows, then updates, then stopped.
  const groups = html.match(/\[\[tx\('mod\.group\.running'[\s\S]{0,220}\]\]/);
  assert.ok(groups, 'the installed groups start with Running');
  assert.match(groups[0], /mod\.group\.running.*mod\.group\.attention.*mod\.group\.updates.*mod\.group\.stopped/);
});

test('the new copy exists in every catalogue', () => {
  for (const key of ['mod.group.attention', 'mod.sortLabel', 'mod.sortState', 'mod.sortName', 'mod.sortCategory']) {
    const hits = (i18n.match(new RegExp(`'${key.replace('.', '\\.')}':`, 'g')) || []).length;
    assert.equal(hits, 3, `${key} must be in en, ar and pt-BR`);
  }
});