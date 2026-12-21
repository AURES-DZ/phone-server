'use strict';
// CP-R2/CP-A3: every census group is listed in #features; buried rows deep-link to the
// existing surface, hidden rows name the server API and the CP-R3 follow-up, and
// unavailable/integration rows state the truth instead of presenting a fake control.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const root = path.join(__dirname, '..');
const html = fs.readFileSync(path.join(root, 'app/src/main/assets/dashboard.html'), 'utf8');
const block = /const FEATURES = \[([\s\S]*?)\n\];/.exec(html)?.[1] || '';
const rows = [...block.matchAll(/\{id:'([^']+)', title:'([^']+)', section:'([^']+)', state:'([^']+)'/g)]
  .map(m => ({id: m[1], title: m[2], section: m[3], state: m[4]}));

test('the feature matrix is populated and unique', () => {
  assert.ok(rows.length >= 35, `expected the census matrix, got ${rows.length}`);
  const ids = rows.map(r => r.id);
  assert.equal(new Set(ids).size, ids.length, 'no duplicate feature ids');
  for (const r of rows) {
    assert.match(r.state, /^(visible|buried|gated|hidden|integration|unavailable)$/, r.id);
    assert.ok(r.section.length > 2 && r.title.length > 2, r.id);
  }
});

test('every hidden/buried census item is represented with an honest state', () => {
  const expected = {
    'server-restart': 'visible', 'cluster-rollout': 'visible', 'ha-analyze': 'visible',
    telephony: 'visible', 'shizuku-install': 'visible', 'settings-section': 'unavailable',
    pipelines: 'buried', telemetry: 'visible', backup: 'buried', emergency: 'buried',
    opencode: 'buried', 'notify-policies': 'buried',
    cameras: 'gated', network: 'gated', wol: 'gated',
    prometheus: 'integration', sso: 'unavailable',
  };
  for (const [id, state] of Object.entries(expected)) {
    const row = rows.find(r => r.id === id);
    assert.ok(row, `feature row ${id}`);
    assert.equal(row.state, state, `${id} state`);
  }
  // Hidden rows must name the API and the follow-up, never pretend to be available.
  for (const row of rows.filter(r => r.state === 'hidden')) {
    const line = block.split('\n').find(l => l.includes(`id:'${row.id}'`));
    assert.match(line, /api:'/, `${row.id} names its API`);
    assert.match(line, /note:'/, `${row.id} states the CP-R3 follow-up`);
  }
  for (const row of rows.filter(r => r.state === 'buried')) {
    const line = block.split('\n').find(l => l.includes(`id:'${row.id}'`));
    assert.match(line, /hash:'#(?:modules|deploys|settings|ai)/, `${row.id} deep-links to its surface`);
  }
});

test('the feature index renders state chips, deep links and search', () => {
  assert.match(html, /function renderFeatureIndex\(\)/);
  assert.match(html, /FEATURE_STATE_LABEL/);
  assert.match(html, /features\.state\./);
  assert.match(html, /id="featureSearch"/);
  assert.match(html, /featureQuery = e\.target\.value; renderFeatureIndex\(\)/);
  assert.match(html, /featureFocus/);
  assert.match(html, /data-feature="\$\{esc\(f\.id\)\}"/);
  assert.match(html, /href="\$\{esc\(f\.hash \|\| '#features\/' \+ f\.id\)\}"/);
});