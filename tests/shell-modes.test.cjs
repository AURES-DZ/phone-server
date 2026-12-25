'use strict';
// REQ-115 chain: "One shell, modes instead of six layouts". The sidebar is ONE component
// (`#sidebar`) whose modes are derived from the legacy layout values: expanded / rail
// (collapsed) / topbar (horizontal variant of the same nav model) / split (sidebar plus
// inspector region) / focus+kiosk (chrome-visibility flags). Legacy `layout.shell` values
// stay readable for one release and migrate to the nearest mode, never a silent reset.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');
const html = read('app/src/main/assets/dashboard.html');
const css = read('app/src/main/assets/dashboard.css');
const script = html.split('<script>')[2].split('</script>')[0].replace(/\r\n/g, '\n');
const layoutSlice = script.slice(script.indexOf('// ---- Layout'), script.indexOf('// ---- end Layout'));

function api() {
  const ctx = vm.createContext({URL, console});
  vm.runInContext(layoutSlice + '\nthis.api = {defaultPrefs, sanitizePrefs, migratePrefs, shellFlagsOf, SHELL_MODES};', ctx);
  const plain = x => x === undefined ? x : JSON.parse(JSON.stringify(x));
  return Object.fromEntries(Object.entries(ctx.api).map(([k, v]) => [k, typeof v === 'function' ? (...a) => plain(v(...a)) : plain(v)]));
}

test('shellFlagsOf derives modes from every legacy layout value', () => {
  const A = api();
  assert.deepEqual(A.shellFlagsOf({shell: 'sidebar', sidebar: 'expanded'}), {mode: 'expanded', nav: 'expanded', inspector: false, chrome: true});
  assert.deepEqual(A.shellFlagsOf({shell: 'sidebar', sidebar: 'collapsed'}), {mode: 'rail', nav: 'rail', inspector: false, chrome: true});
  assert.deepEqual(A.shellFlagsOf({shell: 'rail', sidebar: 'expanded'}), {mode: 'rail', nav: 'rail', inspector: false, chrome: true});
  assert.deepEqual(A.shellFlagsOf({shell: 'topbar', sidebar: 'expanded'}), {mode: 'topbar', nav: 'topbar', inspector: false, chrome: true});
  assert.deepEqual(A.shellFlagsOf({shell: 'split', sidebar: 'expanded'}), {mode: 'split', nav: 'expanded', inspector: true, chrome: true});
  assert.deepEqual(A.shellFlagsOf({shell: 'split', sidebar: 'collapsed'}), {mode: 'split', nav: 'rail', inspector: true, chrome: true});
  assert.deepEqual(A.shellFlagsOf({shell: 'focus', sidebar: 'expanded'}), {mode: 'focus', nav: 'hidden', inspector: false, chrome: false});
  assert.deepEqual(A.shellFlagsOf({shell: 'kiosk', sidebar: 'expanded'}), {mode: 'kiosk', nav: 'hidden', inspector: false, chrome: false});
  // Garbage or missing layout falls back to the expanded sidebar, never an invented layout.
  assert.deepEqual(A.shellFlagsOf({shell: 'nope', sidebar: 'nope'}), {mode: 'expanded', nav: 'expanded', inspector: false, chrome: true});
  assert.deepEqual(A.shellFlagsOf(null), {mode: 'expanded', nav: 'expanded', inspector: false, chrome: true});
  assert.deepEqual(A.shellFlagsOf(undefined), {mode: 'expanded', nav: 'expanded', inspector: false, chrome: true});
  assert.deepEqual([...A.SHELL_MODES].sort(), ['expanded', 'focus', 'kiosk', 'rail', 'split', 'topbar']);
});

test('prefs migration maps legacy shell values to the nearest mode and keeps them readable', () => {
  const A = api();
  const d = A.defaultPrefs();
  assert.equal(d.layout.shell, 'sidebar');
  assert.equal(d.layout.mode, 'expanded');
  assert.deepEqual(A.sanitizePrefs(d), d, 'defaults survive sanitizing unchanged');
  for (const [shell, sidebar, mode] of [
    ['sidebar', 'expanded', 'expanded'], ['sidebar', 'collapsed', 'rail'], ['rail', 'expanded', 'rail'],
    ['topbar', 'expanded', 'topbar'], ['split', 'expanded', 'split'], ['focus', 'expanded', 'focus'], ['kiosk', 'expanded', 'kiosk'],
  ]) {
    const p = A.sanitizePrefs({layout: {shell, sidebar}});
    assert.equal(p.layout.shell, shell, `${shell} stays readable`);
    assert.equal(p.layout.mode, mode, `${shell}/${sidebar} migrates to ${mode}`);
  }
  const unknown = A.sanitizePrefs({layout: {shell: 'gone', sidebar: 'collapsed'}});
  assert.equal(unknown.layout.shell, 'sidebar', 'unknown shell falls back to sidebar, not a reset of other prefs');
  assert.equal(unknown.layout.mode, 'rail', 'the fallback sidebar keeps its collapsed (rail) style');
  // A stored mode that disagrees with the legacy values is re-derived, never trusted blindly.
  const stale = A.sanitizePrefs({layout: {shell: 'rail', sidebar: 'expanded', mode: 'kiosk'}});
  assert.equal(stale.layout.mode, 'rail');
  const migrated = A.migratePrefs({layout: {shell: 'topbar', width: 'full'}});
  assert.equal(migrated.layout.shell, 'topbar');
  assert.equal(migrated.layout.mode, 'topbar');
  assert.equal(migrated.layout.width, 'full');
});

test('one nav accordion model drives sidebar, split and topbar from the same flags', () => {
  const acc = script.slice(script.indexOf('function navAccordion()'), script.indexOf('function navGroupHead'));
  assert.match(acc, /shellFlagsOf\(prefs\.layout\)/, 'navAccordion reads the derived shell flags');
  assert.doesNotMatch(acc, /prefs\.layout\.shell/, 'no per-layout branch in the accordion predicate');
  const sync = script.slice(script.indexOf('function syncNavGroups()'), script.indexOf('/** Scrolls the sidebar'));
  assert.match(sync, /shellFlagsOf\(prefs\.layout\)/);
  assert.doesNotMatch(sync, /prefs\.layout\.shell === 'topbar'/, 'syncNavGroups branches on nav mode, not layout name');
  // applyAppearance publishes the derived mode for CSS/tests while data-layout stays for compatibility.
  const apply = script.slice(script.indexOf('function applyAppearance()'), script.indexOf("document.addEventListener('langchange'") >= 0 ? script.indexOf('function applyAppearance()') + 4000 : script.indexOf('function applyAppearance()') + 4000);
  assert.match(apply, /shellMode/);
  assert.match(apply, /layout: prefs\.layout\.shell/, 'legacy data-layout stays readable this release');
  // The topbar dropdown is governed by the same .open state as the accordion, not hover CSS.
  assert.doesNotMatch(css, /\.ng:hover > \.ng-items/, 'no hover-only dropdown universe');
  assert.match(css, /\.ng\.open > \.ng-items \{ display: flex; \}/);
  assert.match(css, /\.ng:focus-within > \.ng-items/, 'keyboard focus still opens the group');
  // One sidebar component in every mode; inspector is a region flag, not a layout.
  assert.equal((html.match(/<aside class="side" id="sidebar"/g) || []).length, 1);
  assert.match(script, /shellFlagsOf/);
});
