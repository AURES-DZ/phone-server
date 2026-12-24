'use strict';
// CP-R2 (REQ-20261221-014): the control-panel shell has exactly seven top-level sections,
// no duplicate Cluster entry/list, a feature index reachable from the sidebar, visible gated
// entries, and a command palette that indexes sections, pages, tabs and features.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');
const html = read('app/src/main/assets/dashboard.html');
const css = read('app/src/main/assets/dashboard.css');
const nav = html.match(/<nav class="nav"[\s\S]*?<\/nav>/)[0];

function group(group) {
  const start = nav.indexOf(`data-group="${group}"`);
  assert.ok(start > 0, `group ${group}`);
  return nav.slice(start, nav.indexOf('</div></div>', start));
}

test('exactly seven top-level sections in the CP-R2 IA order', () => {
  const groups = [...nav.matchAll(/class="ng(?: solo)?" data-group="(\w+)"/g)].map(m => m[1]).filter(g => g !== 'recent');
  assert.deepEqual(groups, ['overview', 'devices', 'apps', 'data', 'network', 'intelligence', 'system']);
  assert.ok(!nav.includes('data-group="cluster"'), 'Cluster is merged into Devices & Cluster');
  assert.ok(!html.includes('clusterLiveBox'), 'one devices list only');
  assert.match(html, /'cluster': 'devices'/, 'legacy #cluster deep link redirects');
});

test('pages follow the target IA (no page equals its section)', () => {
  assert.deepEqual([...group('devices').matchAll(/data-tab="([^"]+)"/g)].map(m => m[1]), ['devices', 'phone', 'comms', 'camera', 'cameras', 'desktop']);
  assert.deepEqual([...group('apps').matchAll(/data-tab="([^"]+)"/g)].map(m => m[1]), ['modules', 'updates', 'deploys', 'mail']);
  assert.deepEqual([...group('data').matchAll(/data-tab="([^"]+)"/g)].map(m => m[1]), ['files', 'shares', 'databases', 'documents']);
  assert.deepEqual([...group('system').matchAll(/data-tab="([^"]+)"/g)].map(m => m[1]), ['settings', 'ssh', 'vault', 'diagnostics']);
  assert.match(nav, /title="Live cluster"[^>]*href="#devices"[^>]*data-tab="devices"/);
  assert.match(html, /<h1 data-i18n="devices.title">Live cluster<\/h1>/);
});

test('gated pages stay visible with an Enable tag instead of disappearing', () => {
  for (const tab of ['camera', 'cameras', 'network', 'wol']) {
    const link = new RegExp(`data-tab="${tab}"[^>]*data-gate=`).exec(nav)?.[0];
    assert.ok(link, `${tab} is a gated visible entry`);
    assert.ok(!new RegExp(`data-tab="${tab}"[^>]*class="[^"]*hidden`).test(nav), `${tab} is not hidden`);
  }
  assert.match(css, /\.nav a\.gated \.nav-gate \{ display: inline-flex; \}/);
  assert.match(html, /data-camera-nav[^>]*data-gate="camera"/);
  assert.match(html, /data-network-nav[^>]*data-gate="network"/);
});

test('feature index is reachable from the sidebar and the palette', () => {
  assert.match(html, /<a class="side-features" href="#features">/);
  assert.match(html, /<section data-view="features" class="hidden">/);
  assert.match(html, /id="featuresList"/);
  assert.match(html, /id="featureSearch"/);
  assert.match(html, /features: 0/);
  assert.match(html, /if \(tab === 'features'\) featureFocus = rest\[0\] \|\| ''/);
  assert.match(html, /\{label: 'All features', run: \(\) => \{ location\.hash = '#features'; \}\}/);
  assert.match(html, /features: \{label: 'nav\.features', parent: null\}/);
});

test('command palette indexes sections, pages, page tabs, features and actions', () => {
  const start = html.indexOf('function drawCommands()');
  const body = html.slice(start, html.indexOf('function openCommands()', start));
  assert.match(body, /const sections = \$\$\('\.nav \.ng\[data-group\]'\)/);
  assert.match(body, /const pages = navLinks\.map/);
  assert.match(body, /\[data-settings-tab\]/);
  assert.match(body, /\[data-ai-tab\]/);
  assert.match(body, /\[data-mcp-tab\]/);
  assert.match(body, /typeof FEATURES !== 'undefined' \? FEATURES/);
  const actions = /const actions = \[([\s\S]*?)\n  \];/.exec(body)?.[1] || '';
  assert.ok((actions.match(/\{label:/g) || []).length >= 10, 'top actions are indexed');
});

test('CP-R2 shell strings exist in EN, AR and PT-BR', () => {
  const i18n = read('app/src/main/assets/dashboard-i18n.js');
  for (const key of ['nav.liveCluster', 'nav.features', 'nav.enable', 'features.title', 'features.sub',
    'features.search', 'features.empty', 'features.state.visible', 'features.state.buried', 'features.state.gated',
    'features.state.hidden', 'features.state.integration', 'features.state.unavailable'])
    assert.equal(i18n.split(`'${key}'`).length - 1, 3, `${key} in en/ar/pt`);
  assert.match(i18n, /'nav\.liveCluster': 'Live cluster'/);
  assert.match(i18n, /'nav\.liveCluster': 'الكلستر المباشر'/);
  assert.match(i18n, /'nav\.liveCluster': 'Cluster ao vivo'/);
});
