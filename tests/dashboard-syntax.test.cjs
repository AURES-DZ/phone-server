'use strict';
// The dashboard is one large HTML file whose inline scripts are never executed by the other
// Node tests, which slice it with regular expressions. A single quoting mistake therefore
// shipped a blank dashboard. This test compiles every inline script so that cannot happen again.
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

const root = path.join(__dirname, '..');
const html = fs.readFileSync(path.join(root, 'app/src/main/assets/dashboard.html'), 'utf8');

function inlineScripts(source) {
  const out = [];
  const re = /<script(?![^>]*\bsrc=)([^>]*)>([\s\S]*?)<\/script>/gi;
  let m;
  while ((m = re.exec(source))) {
    const attrs = m[1] || '';
    const type = /type\s*=\s*["']?([^"'\s>]+)/i.exec(attrs);
    if (type && !/javascript|module/i.test(type[1])) continue;
    out.push({ code: m[2], attrs });
  }
  return out;
}

test('dashboard inline scripts compile', () => {
  const blocks = inlineScripts(html);
  assert.ok(blocks.length > 1, `expected inline scripts, found ${blocks.length}`);
  blocks.forEach((block, i) => {
    assert.doesNotThrow(() => new vm.Script(block.code, { filename: `dashboard.html:script${i + 1}` }),
      `inline script ${i + 1} has a syntax error`);
  });
});

test('dashboard asset scripts compile', () => {
  for (const name of ['dashboard-i18n.js', 'direct-share.js', 'shares.js', 'guides.js', 'main.js']) {
    const file = path.join(root, 'app/src/main/assets', name);
    if (!fs.existsSync(file)) continue;
    const code = fs.readFileSync(file, 'utf8');
    // Browser assets are classic or module scripts; wrapping keeps the syntax check while
    // staying compatible with the default CommonJS vm context used by the test runner
    // (shares.js uses top-level await).
    const wrapped = /(^|\n)\s*(import|export)\b/.test(code) ? code : `(async () => {\n${code}\n})`;
    assert.doesNotThrow(() => new vm.Script(wrapped, { filename: name }), `${name} has a syntax error`);
  }
});

test('every element id referenced by $() exists in the dashboard markup', () => {
  const ids = new Set();
  for (const m of html.matchAll(/\bid\s*=\s*"([^"]+)"/g)) ids.add(m[1]);
  const missing = new Set();
  for (const m of html.matchAll(/\$\('#([A-Za-z0-9_-]+)'\)/g)) {
    if (!ids.has(m[1])) missing.add(m[1]);
  }
  assert.deepEqual([...missing], [], `dashboard scripts reference missing ids: ${[...missing].join(', ')}`);
});
