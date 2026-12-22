'use strict';
// CP-R4 quality gate: shell consistency, complete feature matrix, state/touch/overflow rules
// and the Signal Console design tokens before v1.0.58. Complements the shell/exposure suites.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');
const html = read('app/src/main/assets/dashboard.html');
const css = read('app/src/main/assets/dashboard.css');
const i18n = read('app/src/main/assets/dashboard-i18n.js');
const nav = html.match(/<nav class="nav"[\s\S]*?<\/nav>/)[0];

test('CP-R4 shell: exactly seven sections, one live list and bounded navigation', () => {
  const groups = [...nav.matchAll(/class="ng(?: solo)?" data-group="(\w+)"/g)].map(m => m[1]).filter(g => g !== 'recent');
  assert.deepEqual(groups, ['overview', 'devices', 'apps', 'data', 'network', 'intelligence', 'system']);
  assert.ok(!nav.includes('data-group="cluster"'));
  assert.equal((html.match(/id="devicesList"/g) || []).length, 1);
  assert.match(css, /\.console-status/);
  assert.match(css, /\.nav-group > span:first-child \{[^}]*text-transform: uppercase/);
  assert.match(css, /\.ng\[data-group="pinned"\] \{[^}]*max-height: 26dvh/);
  assert.match(css, /@media \(max-width: 860px\) \{[\s\S]*?\.feature-main \{ flex-basis: 100%; \}/);
});

test('CP-R4 feature matrix is complete and every state has a translation', () => {
  const block = /const FEATURES = \[([\s\S]*?)\n\];/.exec(html)?.[1] || '';
  const rows = [...block.matchAll(/\{id:'([^']+)', title:'([^']+)', section:'([^']+)', state:'([^']+)'/g)];
  assert.ok(rows.length >= 40, `feature rows ${rows.length}`);
  const ids = rows.map(r => r[1]);
  assert.equal(new Set(ids).size, ids.length);
  for (const state of ['visible', 'buried', 'gated', 'hidden', 'integration', 'unavailable'])
    assert.equal(i18n.split(`'features.state.${state}'`).length - 1, 3, `state ${state} en/ar/pt`);
});

test('CP-R4 exposed controls keep labels, confirmation hooks and touch-safe classes', () => {
  for (const act of ['clusterRollout', 'haAnalyze', 'haRecommend', 'haReplication', 'updShizuku', 'serverRestart', 'telPlacement', 'telAudit'])
    assert.ok(html.includes(`data-act="${act}"`), act);
  for (const handler of ['async clusterRollout()', 'async haAnalyze()', 'async updShizuku()', 'async serverRestart()', 'async telPlacement(b)'])
    assert.ok(html.includes(handler), handler);
  assert.match(html, /async clusterRollout\(\)[\s\S]*?await ask\(/);
  assert.match(html, /async serverRestart\(\)[\s\S]*?await ask\(/);
  assert.match(html, /class="switch"[^>]*id="telPlacement/);
  assert.match(css, /button\.nav-group \{ min-height: 44px; \}/, 'drawer groups keep the touch floor');
  assert.match(css, /prefers-reduced-motion/, 'motion respects the preference');
});

test('CP-R4 release docs and version are consistent', () => {
  const version = /^VERSION_NAME=(.+)$/m.exec(read('version.properties'))[1].trim();
  const esc = version.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
  const hint = `after bumping version.properties to ${version}, update docs/releases/v${version}.md, CHANGELOG.md, docs/NOTES.md and docs/status.json`;
  const notesPath = `docs/releases/v${version}.md`;
  assert.ok(fs.existsSync(path.join(root, notesPath)), `${notesPath} is missing: ${hint}`);
  const notes = read(notesPath);
  assert.match(notes, new RegExp(`^# Phone Server ${esc}\\b`), `${notesPath} must start with "# Phone Server ${version}": ${hint}`);
  assert.ok(notes.trim().length > 200, `${notesPath} is too short to be real release notes: ${hint}`);
  assert.match(read('CHANGELOG.md'), new RegExp(`^## ${esc}\\b`, 'm'), `CHANGELOG.md has no "## ${version}" section: ${hint}`);
  assert.match(read('docs/NOTES.md'), new RegExp(`^## ${esc}\\b`, 'm'), `docs/NOTES.md has no "## ${version}" heading: ${hint}`);
  assert.match(read('docs/status.json'), new RegExp(`"version": "${esc}"`), `docs/status.json does not name ${version}: ${hint}`);
  // The history stays documented after it leaves the current release.
  assert.match(read('docs/releases/v1.0.58.md'), /Signal Console/);
  assert.match(read('CHANGELOG.md'), /## 1\.0\.58/);
});
