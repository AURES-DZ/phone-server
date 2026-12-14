'use strict';

// Guards against the corruption that reached 1.0.13: a UTF-8 file decoded as Windows-1252 and saved
// again turns one accented or symbol character into several Latin-1 characters (a degree sign, an
// arrow, e-acute, a box-drawing dash). Such text renders as mojibake on the phone, so the suite
// fails before a build can ship it.

const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const root = path.join(__dirname, '..');
const extensions = new Set(['.kt', '.xml', '.json', '.html', '.js', '.cjs', '.md']);
// docs/NOTES.md quotes the broken strings on purpose, to document the bug.
const skip = new Set([path.join(root, 'docs', 'NOTES.md')]);
const trigger = new RegExp('[\\u00c3\\u00c2\\u00e2\\u00f0\\u00d9\\u00d8\\u00db]');

const cp1252 = new Map(Object.entries({
  0x20ac: 0x80, 0x201a: 0x82, 0x0192: 0x83, 0x201e: 0x84, 0x2026: 0x85, 0x2020: 0x86,
  0x2021: 0x87, 0x02c6: 0x88, 0x2030: 0x89, 0x0160: 0x8a, 0x2039: 0x8b, 0x0152: 0x8c,
  0x017d: 0x8e, 0x2018: 0x91, 0x2019: 0x92, 0x201c: 0x93, 0x201d: 0x94, 0x2022: 0x95,
  0x2013: 0x96, 0x2014: 0x97, 0x02dc: 0x98, 0x2122: 0x99, 0x0161: 0x9a, 0x203a: 0x9b,
  0x0153: 0x9c, 0x017e: 0x9e, 0x0178: 0x9f,
}).map(([k, v]) => [Number(k), v]));

const decoder = new TextDecoder('utf-8', {fatal: true});

function byteFor(ch) {
  const code = ch.codePointAt(0);
  if (code <= 0xff) return code;
  return cp1252.get(code);
}

/** Returns the repaired line when it contains a double-encoded run, otherwise null. */
function repair(line) {
  if (!trigger.test(line)) return null;
  const chars = [...line];
  const bytes = chars.map(byteFor);
  let out = '';
  let changed = false;
  let i = 0;
  while (i < chars.length) {
    const b = bytes[i];
    if (b === undefined || b < 0x80) { out += chars[i++]; continue; }
    const len = b >= 0xf0 && b <= 0xf4 ? 4 : b >= 0xe0 && b <= 0xef ? 3 : b >= 0xc2 && b <= 0xdf ? 2 : 0;
    if (!len || i + len > chars.length) { out += chars[i++]; continue; }
    const seq = bytes.slice(i, i + len);
    if (seq.some((x) => x === undefined) || seq.slice(1).some((x) => x < 0x80 || x > 0xbf)) { out += chars[i++]; continue; }
    try {
      const decoded = decoder.decode(Buffer.from(seq));
      out += decoded;
      changed = true;
      i += len;
    } catch { out += chars[i++]; }
  }
  return changed ? out : null;
}

function walk(dir, out = []) {
  for (const entry of fs.readdirSync(dir, {withFileTypes: true})) {
    const p = path.join(dir, entry.name);
    if (entry.isDirectory()) {
      if (entry.name === 'build' || entry.name === 'node_modules') continue;
      walk(p, out);
    } else if (extensions.has(path.extname(entry.name)) && !skip.has(p)) out.push(p);
  }
  return out;
}

test('no source file is double-encoded (UTF-8 read as Windows-1252)', () => {
  const bad = [];
  for (const file of [...walk(path.join(root, 'app', 'src')), ...walk(path.join(root, 'site')), ...walk(path.join(root, 'tests'))]) {
    const lines = fs.readFileSync(file, 'utf8').split(/\r?\n/);
    lines.forEach((line, i) => {
      const fixed = repair(line);
      if (fixed !== null && fixed !== line) bad.push(`${path.relative(root, file)}:${i + 1}\n  now: ${line.trim()}\n  was: ${fixed.trim()}`);
    });
  }
  assert.deepEqual(bad, [], 'decode these lines back to UTF-8 (see docs/NOTES.md)');
});

test('the user-facing dashboard text keeps its real symbols', () => {
  const dashboard = fs.readFileSync(path.join(root, 'app/src/main/assets/dashboard.html'), 'utf8');
  const strings = fs.readFileSync(path.join(root, 'app/src/main/res/values/strings.xml'), 'utf8');
  assert.match(dashboard, /°C|·|→|—/);
  assert.match(strings, /°C/);
  const mojibake = /\u00c2\u00b0|\u00e2\u20ac|\u00e2\u2020|\u00e2\u201d|\u00c3\u00a9/;
  assert.doesNotMatch(dashboard, mojibake);
  assert.doesNotMatch(strings, mojibake);
});
