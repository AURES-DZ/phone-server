'use strict';
// REQ-115 chain: "Navigation IA order kept, one nav model everywhere".
// Overview (solo, pinned) -> Apps -> Storage -> Network -> Devices -> AI & automation ->
// System; Recent/Pinned/Quick-links are first-class sections INSIDE <nav> sharing the
// accordion/keyboard model; navPages() is the single deduped source (Recent copies excluded).
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');
const html = read('app/src/main/assets/dashboard.html').replace(/\r\n/g, '\n');
const i18n = read('app/src/main/assets/dashboard-i18n.js');
const script = html.split('<script>')[2].split('</script>')[0];

test('nav groups follow the IA order with Recent last inside <nav>', () => {
  const nav = html.slice(html.indexOf('<nav class="nav"'), html.indexOf('</nav>', html.indexOf('<nav class="nav"')));
  const groups = [...nav.matchAll(/data-group="([^"]+)"/g)].map(m => m[1]).filter(g => g !== 'links');
  assert.deepEqual(groups, ['overview', 'apps', 'data', 'network', 'devices', 'intelligence', 'system', 'recent']);
  // Overview stays the solo pinned entry.
  assert.match(nav, /<div class="ng solo" data-group="overview">/);
});

test('Quick links and Pinned are real accordion sections with translated heads', () => {
  const applyNav = script.slice(script.indexOf('function applyNav()'), script.indexOf('/** Every page the nav knows'));
  assert.match(applyNav, /<button type="button" class="nav-group" id="ng-links" aria-expanded="true" aria-controls="ng-items-links">/);
  assert.match(applyNav, /id="ng-items-links"/);
  assert.match(applyNav, /tx\('nav\.quickLinks', 'Quick links'\)/);
  assert.match(applyNav, /tx\('nav\.pinned', 'Pinned'\)/);
  assert.doesNotMatch(applyNav, /<div class="nav-group" id="ng-links">/);
  const headFn = script.slice(script.indexOf('function navGroupHead'), script.indexOf('function syncNavGroups'));
  assert.doesNotMatch(headFn, /'links'/, 'the links group shares the accordion model, no exclusion');
  assert.match(headFn, /!ng\.classList\.contains\('solo'\)/);
  // The sidebar keyboard model reaches every group head and link, new sections included.
  assert.match(script, /#sidebar a\[data-tab\], #sidebar button\.nav-group/);
  for (const key of ['nav.pinned', 'nav.quickLinks'])
    assert.equal(i18n.split(`'${key}'`).length - 1, 3, `${key} in en/ar/pt-BR`);
});

test('navPages() is the deduped single source: Recent copies never appear twice', () => {
  const fn = script.slice(script.indexOf('function navPages()'), script.indexOf('// Dock (Kiosk)'));
  const group = (id, label) => ({dataset: {group: id}, _label: label});
  const overview = group('overview', 'Overview'), data = group('data', 'Storage'), recent = group('recent', 'Recent'), ai = group('intelligence', 'AI & Automation');
  const anchor = (tab, home, title) => ({
    dataset: {tab}, title, textContent: ' ' + title + ' ',
    _home: home,
    closest: sel => (sel.includes('recent') && home === recent ? home : home),
  });
  const anchors = [
    anchor('overview', overview, 'Overview'),
    anchor('files', data, 'Files'),
    anchor('files', recent, 'Files'),
    anchor('ai', ai, 'AI'),
    anchor('overview', recent, 'Overview'),
  ];
  const ctx = vm.createContext({
    $$: () => anchors,
    $: (sel, within) => ({textContent: within?._label || 'Overview'}),
    document: {},
  });
  vm.runInContext(fn + '\nthis.navPages = navPages;', ctx);
  const pages = JSON.parse(JSON.stringify(ctx.navPages())); // cross-realm plain data
  assert.deepEqual(pages.map(p => p.id), ['overview', 'files', 'ai']);
  assert.deepEqual(pages.map(p => p.group), ['overview', 'data', 'intelligence']);
  assert.equal(pages[1].groupLabel, 'Storage');
});

test('command palette reads the same deduped pages (no Recent copies)', () => {
  const drawStart = script.indexOf('function drawCommands()');
  const draw = script.slice(drawStart, script.indexOf('const tabs = [', drawStart));
  assert.match(draw, /recent/, 'palette filter drops Recent-section copies');
  assert.match(draw, /navPages\(\)|data-group="recent"/);
});
