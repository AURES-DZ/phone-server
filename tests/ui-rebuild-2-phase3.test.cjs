'use strict';
// REQ-140 Phase 3: Web 7-section shell stays intact, the duplicate databases declaration is
// gone, one component model (states/badges/tables/dialogs) sits inside the single-file
// architecture, and polling preserves scroll/focus/form state with stale marked honestly.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');
const html = read('app/src/main/assets/dashboard.html');
const css = read('app/src/main/assets/dashboard.css');
const script = html.split('<script>')[2].split('</script>')[0];

test('seven-section shell stays and the duplicate databases declaration is removed', () => {
  const nav = html.match(/<nav class="nav"[\s\S]*?<\/nav>/)[0];
  const groups = [...nav.matchAll(/class="ng(?: solo)?" data-group="(\w+)"/g)].map(m => m[1]).filter(g => g !== 'recent');
  assert.deepEqual(groups, ['overview', 'apps', 'data', 'network', 'devices', 'intelligence', 'system']);
  const navTabs = [...nav.matchAll(/data-tab="([^"]+)"/g)].map(m => m[1]);
  assert.equal(new Set(navTabs).size, navTabs.length, 'each page has one nav entry');
  const views = [...html.matchAll(/<section\b[^>]*data-view="([^"]+)"/g)].map(m => m[1]);
  assert.equal(views.length, new Set(views).size, `duplicate view declaration(s): ${views.filter((v, i) => views.indexOf(v) !== i)}`);
  assert.equal(views.filter(v => v === 'databases').length, 1, 'databases declared once');
  assert.match(html, /<section data-view="databases" class="hidden">/);
});

test('web component model exposes states, badges, tables and dialogs in one registry', () => {
  assert.match(html, /\/\/ ---- Web component primitives \(REQ-140 Phase 3\) ----/);
  assert.match(html, /const NX = \(\(\) => \{/);
  const start = html.indexOf('// ---- Web component primitives (REQ-140 Phase 3) ----');
  const end = html.indexOf('(typeof window !== \'undefined\' && window.__bootStatus');
  const nxSource = html.slice(start, end);
  const ctx = vm.createContext({
    esc: s => String(s ?? '').replace(/[&<>"']/g, c => ({'&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;'}[c])),
    tx: (k, fallback) => fallback,
  });
  vm.runInContext(`${nxSource}\nthis.NX = NX;`, ctx);
  const NX = ctx.NX;
  assert.deepEqual([...NX.STATES], ['loading', 'empty', 'error', 'stale', 'offline', 'busy']);
  for (const s of NX.STATES) {
    const out = NX.stateHtml(s, 'detail');
    assert.match(out, new RegExp(`class="nx-state" data-state="${s}"`), `${s} state renders`);
    assert.match(out, /detail/);
  }
  assert.match(NX.stateHtml('error', 'red'), /role="alert"/, 'errors are alerts');
  assert.match(NX.badge('Running', 'running'), /class="badge running">Running<\/span>/);
  const table = NX.table(['Name', 'State'], [['app', 'running']], {caption: 'Apps'});
  assert.match(table, /<div class="gridwrap"><table class="dtable">/);
  assert.match(table, /<caption>Apps<\/caption>/);
  assert.match(table, /<th scope="col">Name<\/th>/);
  assert.match(table, /<td>app<\/td>/);
  const dlg = NX.dialog({title: 'Confirm', body: '<p>Body</p>', actions: '<button>OK</button>'});
  assert.match(dlg, /class="dlg-head"><h3>Confirm<\/h3>/);
  assert.match(dlg, /class="dlg-body"><p>Body<\/p><\/div>/);
  assert.match(dlg, /class="dlg-foot"><button>OK<\/button><\/div>/);
  // DOM state marking marks stale/offline/busy honestly and clears aria-busy when fresh.
  const el = {dataset: {}, attrs: {}, setAttribute(k, v) { this.attrs[k] = v; }};
  NX.setState(el, 'busy');
  assert.equal(el.dataset.state, 'busy');
  assert.equal(el.attrs['aria-busy'], 'true');
  NX.markStale(el, 'offline');
  assert.equal(el.dataset.state, 'stale');
  assert.equal(el.dataset.stateMessage, 'offline');
  assert.equal(el.attrs['aria-busy'], 'false');
  NX.markFresh(el);
  assert.equal(el.dataset.state, 'ready');
  assert.match(css, /\.nx-state\[data-state="offline"\]/);
  assert.match(css, /\.nx-state\[data-state="busy"\]/);
});

test('polling keeps form/filter state and refresh marks busy/stale/fresh', () => {
  const source = script.slice(script.indexOf('function focusPath'), script.indexOf('const Polls = (() => {'));
  const input = {id: 'search', tagName: 'INPUT', type: 'search', dataset: {}, value: 'changed', checked: false, isConnected: true};
  const check = {id: 'only', tagName: 'INPUT', type: 'checkbox', dataset: {}, value: 'on', checked: true, isConnected: true};
  const pwd = {id: 'secret', tagName: 'INPUT', type: 'password', dataset: {}, value: 'do-not-keep', checked: false, isConnected: true};
  const fields = [input, check, pwd];
  const view = {querySelectorAll: () => fields};
  const again = {focus: () => {}};
  const context = {
    console,
    window: {scrollX: 0, scrollY: 720, scrollTo(x, y) { this.scrollX = x; this.scrollY = y; }},
    document: {
      activeElement: input,
      querySelector: sel => (sel === '#search' ? input : sel === '[data-view]:not(.hidden)' ? view : sel === '#only' ? check : sel === '#go' ? again : null),
      querySelectorAll: sel => (sel === '[data-view]:not(.hidden)' ? [view] : []),
    },
    requestAnimationFrame: fn => fn(),
    CSS: {escape: s => s},
  };
  vm.createContext(context);
  vm.runInContext(`${source}\nthis.keepScroll = keepScroll;`, context);
  const wrapped = context.keepScroll(async () => {
    context.window.scrollY = 0;
    input.value = ''; check.checked = false; pwd.value = 'cleared';
  });
  return wrapped().then(() => {
    assert.equal(context.window.scrollY, 720, 'scroll restored');
    assert.equal(input.value, 'changed', 'query/filter input restored');
    assert.equal(check.checked, true, 'checkbox restored');
    assert.equal(pwd.value, 'cleared', 'password fields are never restored into memory');
    assert.match(script, /Polls\.register\('page'/, 'page poll still registered');
    assert.match(script, /isEditing\(\)/, 'poll edit guard stays');
    const note = script.slice(script.indexOf('function noteNodeError(e)'), script.indexOf('/** Switches every page to phone'));
    assert.match(note, /NX\.markStale\(v, e\.message\)/, 'failed refresh marks stale');
    assert.match(note, /NX\.markFresh\(v\)/, 'successful refresh marks fresh');
    const refresh = script.slice(script.indexOf('async function refresh()'), script.indexOf('Polls.register(\'page\''));
    assert.match(refresh, /NX\.setState\(viewEl, 'busy'\)/, 'refresh marks busy while working');
    assert.match(refresh, /noteNodeError\(null\)/, 'successful refresh clears stale');
  });
});
