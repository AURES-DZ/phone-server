'use strict';
// REQ-115 chain: "One implementation per component" — tables slice.
// The Files table now uses the same sortable-header pattern as the database grid
// (dbGrid): a real <button class="th-sort"> inside each <th data-sort>, aria-sort on
// the th, and sorting scoped to its own table. No tabindex on th, no global
// Enter/Space interception for headers.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');
const html = read('app/src/main/assets/dashboard.html').replace(/\r\n/g, '\n');
const css = read('app/src/main/assets/dashboard.css');
const script = html.split('<script>')[2].split('</script>')[0];

test('Files headers are real buttons inside th[data-sort], like the database grid', () => {
  const head = html.slice(html.indexOf('<div class="card tray hidden" id="fXfer">'), html.indexOf('<tbody id="fRows">'));
  assert.match(head, /<th scope="col" data-sort="name"><button type="button" class="th-sort" data-i18n="common\.name">Name<\/button><\/th>/);
  assert.match(head, /<th scope="col" class="c-size" data-sort="size"><button type="button" class="th-sort" data-i18n="share\.step3\.size">Size<\/button><\/th>/);
  assert.match(head, /<th scope="col" class="c-date" data-sort="modified"><button type="button" class="th-sort" data-i18n="files\.modified">Modified<\/button><\/th>/);
  assert.doesNotMatch(head, /<th[^>]*tabindex=/, 'th is not a tab stop any more; the button is');
  // The database grid is the reference pattern and keeps it.
  assert.match(script, /<button type="button" class="th-sort"/);
  assert.match(css, /\.th-sort \{ all: unset;/);
  assert.match(css, /\.th-sort:focus-visible/);
});

test('sorting updates aria-sort on the th and the arrow on its button, scoped to the Files table', () => {
  const start = script.indexOf("$$('.ftable th[data-sort]').forEach(th => th.dataset.label");
  assert.ok(start > 0, 'drawFiles header sync exists');
  const sync = script.slice(start, script.indexOf('const parent =', start));
  assert.match(sync, /setAttribute\('aria-sort'/);
  assert.match(sync, /querySelector\('button'\)/, 'the arrow lands on the button, not the th text');
  // Behaviour: run the exact sync lines against fake headers.
  const mkTh = (sort, label) => {
    const btn = {textContent: label};
    return {dataset: {sort}, textContent: label, attrs: {}, btn,
      setAttribute(k, v) { this.attrs[k] = v; }, querySelector: () => btn};
  };
  const ths = [mkTh('name', 'Name'), mkTh('size', 'Size'), mkTh('modified', 'Modified')];
  const ctx = vm.createContext({
    files: {sort: 'size', desc: true, path: ''},
    sort: 'size', desc: true, // drawFiles destructures these from `files`
    $$: () => ths,
  });
  vm.runInContext(sync, ctx);
  assert.equal(ths[0].attrs['aria-sort'], 'none');
  assert.equal(ths[1].attrs['aria-sort'], 'descending');
  assert.equal(ths[1].btn.textContent, 'Size ↓');
  assert.equal(ths[0].btn.textContent, 'Name');
  assert.equal(ths[1].dataset.label, 'Size', 'label captured once from the button');
  // Click handling stays scoped to this table's thead (never a first-table grab).
  assert.match(script, /\$\('#fBox \.ftable thead'\)\.onclick/);
  assert.match(script, /e\.target\.closest\('th\[data-sort\]'\)/);
  // No global Enter/Space interception for table headers any more.
  assert.doesNotMatch(script, /#fBox th\[data-sort\]/, 'native button activation replaces the keydown hack');
  assert.match(script, /e\.target\.matches\('a\[data-act="cd"\]/, 'breadcrumb links keep their keyboard path');
});
