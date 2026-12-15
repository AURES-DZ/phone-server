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

test('perf budget: the single-file dashboard stays under 1,150,000 bytes', () => {
  // Budget: the whole dashboard parses before first paint, so its raw size is capped at
  // 1,150,000 bytes (~1.03 MB measured at the firewall-presets/live-audit wave, leaving
  // headroom for small features). Raise only with a measured first-paint reason.
  const bytes = Buffer.byteLength(html, 'utf8');
  assert.ok(bytes < 1_150_000, `dashboard.html is ${bytes} bytes, over the 1,150,000-byte budget`);
});

test('perf budget: the i18n catalogue is deferred and no external script blocks the head', () => {
  const head = html.split('</head>')[0];
  assert.match(head, /<script[^>]*\bsrc="\/dashboard-i18n\.js"[^>]*\bdefer\b[^>]*>/,
    'dashboard-i18n.js must load with defer so the shell paints first');
  // Every external script (in the head and anywhere else) defers; the only synchronous
  // script allowed in the head is the inline theme-init (no src), which sets the skin
  // before first paint and therefore cannot be deferred.
  assert.match(head, /<script[^>]*data-theme-init[^>]*>/, 'the inline theme-init script is the documented exception');
  const srcTags = [...html.matchAll(/<script[^>]*\bsrc=[^>]*>/gi)].map(m => m[0]);
  assert.ok(srcTags.length >= 1, 'expected at least the deferred i18n script');
  for (const tag of srcTags) assert.match(tag, /\bdefer\b|\basync\b/, `${tag} is synchronous and would block first paint`);
});
