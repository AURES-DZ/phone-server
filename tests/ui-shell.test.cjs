'use strict';
// UI0-B one shell (REQ-20261221-008): 7 top-level sections + bounded Recent, one canonical
// devices list, one nav entry per page, old hashes redirect, no duplicate device lists.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const root = path.join(__dirname, '..');
const html = fs.readFileSync(path.join(root, 'app/src/main/assets/dashboard.html'), 'utf8');
const css = fs.readFileSync(path.join(root, 'app/src/main/assets/dashboard.css'), 'utf8');
const i18n = fs.readFileSync(path.join(root, 'app/src/main/assets/dashboard-i18n.js'), 'utf8');
const nav = html.match(/<nav class="nav"[\s\S]*?<\/nav>/)[0];

test('one shell: seven regular sections in the target order plus bounded Recent', () => {
  const groups = [...nav.matchAll(/class="ng(?: solo)?" data-group="(\w+)"/g)].map(m => m[1]);
  assert.deepEqual(groups.filter(g => g !== 'recent'), ['overview', 'apps', 'data', 'network', 'devices', 'intelligence', 'system'], 'CP-R2 exactly seven sections');
  assert.equal(groups.filter(g => g === 'recent').length, 1);
  assert.ok(!nav.includes('data-group="cluster"'), 'Cluster is merged into Devices & Cluster, never a duplicate top-level entry');
  assert.match(nav, /href="#devices"[^>]*data-tab="devices"[^>]*>[\s\S]*?nav\.liveCluster/, 'Live cluster is the Devices page');
  assert.match(html, /'cluster': 'devices'/, 'legacy #cluster deep links redirect to Live cluster');
  assert.ok(!html.includes('id="clusterLiveBox"'), 'one devices list only');
  assert.ok(nav.indexOf('data-group="recent"') > nav.indexOf('data-group="system"'), 'Recent sits at the end of the bounded nav');
  for (const page of ['overview', 'devices', 'modules', 'files', 'network', 'ai', 'settings'])
    assert.equal((nav.match(new RegExp(`data-tab="${page}"`, 'g')) || []).length, 1, `${page} has one nav entry`);
  assert.match(html, /<h1[^>]*>Network overview<\/h1>/, 'page name no longer equals its section name');
  assert.ok(!nav.includes('data-cluster-shortcut'), 'Cluster no longer hides inside a collapsed group');
  assert.match(html, /dt\('cluster\.wake\.send', 'Wake up'\)/, 'the per-device wake action is explicit');
  for (const key of ['nav.group.apps', 'nav.group.devices', 'nav.group.ai'])
    assert.equal(i18n.split(`'${key}'`).length - 1, 3, `${key} in en/ar/pt`);
});

test('Recent is bounded, scrolls, truncates and collapses on every breakpoint', () => {
  assert.match(nav, /id="ng-recent"[^>]*aria-expanded="true"[^>]*aria-controls="recentPages"/);
  assert.match(css, /\.ng\[data-group="recent"\] \{[^}]*max-height: 30dvh[^}]*overflow: hidden/, 'bound applies on desktop too');
  assert.match(css, /\.ng\[data-group="recent"\] #recentPages \{[^}]*overflow-y: auto[^}]*overscroll-behavior: contain/);
  assert.match(css, /\.ng\[data-group="recent"\] \.nav-label \{[^}]*white-space: nowrap[^}]*text-overflow: ellipsis/);
  assert.match(css, /#ng-recent\[aria-expanded="false"\] \+ #recentPages \{ display: none; \}/);
  assert.match(html, /\.slice\(0, 5\)/);
  assert.match(html, /group\?\.classList\.toggle\('hidden', !recent\.length\)/, 'empty Recent hides itself');
  assert.doesNotMatch(html, /data-group="recent"[^>]*style=/, 'no inline positioning/height for Recent');
});

test('one devices list remains canonical and legacy device hashes redirect', () => {
  assert.equal((html.match(/id="devicesList"/g) || []).length, 1);
  assert.equal((html.match(/function renderDevices\(/g) || []).length, 1);
  for (const legacy of ['id="clMembers"', 'id="clSelf"', 'id="netDevices"', 'id="nbFound"', 'memberCard('])
    assert.ok(!html.includes(legacy), `duplicate device surface removed: ${legacy}`);
  assert.match(html, /'phones': 'devices'/);
  assert.match(html, /'nearby': 'devices'/);
  assert.match(html, /'nearby': 'devices'/);
  assert.match(html, /const REDIRECTS = \{/, 'legacy redirect table stays');
});

test('the shell keeps the responsive/a11y floors for 360 and 412px', () => {
  assert.match(css, /\.side \.nav \{[^}]*min-height: 0[^}]*overflow-y: auto/, 'nav is the one scroll container');
  assert.doesNotMatch(css, /\.side > \.ng\[data-group="recent"\]/, 'Recent is no longer an external overlay');
  assert.match(css, /@media \(max-width: 860px\)/, 'mobile drawer breakpoint remains');
});
