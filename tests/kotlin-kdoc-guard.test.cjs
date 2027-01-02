'use strict';
// Regression guard for the CI failure on run 53337556424: a KDoc comment contained
// `thermal_zone*/temp`, whose `*/` closed the comment early and made Kotlin parse the
// rest of the doc line as declarations. Every top-level `/**` comment must close where
// no code follows on that line (nested `/* ... */` inside KDoc is legal in Kotlin).
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

function scan(text) {
  const bad = [];
  let depth = 0, line = 1, i = 0;
  const n = text.length;
  const advanceTo = (next) => {
    const seg = text.slice(i, next);
    for (const ch of seg) if (ch === '\n') line++;
    i = next;
  };
  while (i < n) {
    if (depth === 0) {
      if (text.startsWith('/**', i)) { depth = 1; i += 3; continue; }
      if (text.startsWith('/*', i)) {
        // plain block comment: skip to its matching close, honouring nesting
        let d = 1, j = i + 2;
        while (j < n && d > 0) {
          if (text.startsWith('/*', j)) { d++; j += 2; }
          else if (text.startsWith('*/', j)) { d--; j += 2; }
          else j++;
        }
        advanceTo(j);
        continue;
      }
      if (text.startsWith('//', i)) {
        const j = text.indexOf('\n', i);
        advanceTo(j === -1 ? n : j);
        continue;
      }
      if (text.startsWith('"""', i)) {
        const j = text.indexOf('"""', i + 3);
        advanceTo(j === -1 ? n : j + 3);
        continue;
      }
      if (text[i] === '"') {
        let j = i + 1;
        while (j < n && text[j] !== '"') {
          if (text[j] === '\\') j++;
          j++;
        }
        advanceTo(Math.min(j + 1, n));
        continue;
      }
      if (text[i] === "'") {
        let j = i + 1;
        while (j < n && text[j] !== "'") {
          if (text[j] === '\\') j++;
          j++;
        }
        advanceTo(Math.min(j + 1, n));
        continue;
      }
      advanceTo(i + 1);
      continue;
    }
    // inside a KDoc comment
    if (text.startsWith('/*', i)) { depth++; i += 2; continue; }
    if (text.startsWith('*/', i)) {
      depth--; i += 2;
      if (depth === 0) {
        const nl = text.indexOf('\n', i);
        const rest = text.slice(i, nl === -1 ? n : nl).trim();
        if (rest && !rest.startsWith('//'))
          bad.push({ line, text: text.slice(text.lastIndexOf('\n', i) + 1, nl === -1 ? n : nl).trim() });
        if (nl !== -1) { line++; i = nl + 1; } else i = n;
      }
      continue;
    }
    if (text[i] === '\n') line++;
    i++;
  }
  return bad;
}

function kotlinFiles(dir) {
  const out = [];
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) out.push(...kotlinFiles(full));
    else if (entry.name.endsWith('.kt')) out.push(full);
  }
  return out;
}

test('KDoc comments close cleanly: no code follows */ on the same line', () => {
  const root = path.join(__dirname, '..');
  const problems = [];
  for (const file of kotlinFiles(path.join(root, 'app', 'src'))) {
    for (const hit of scan(fs.readFileSync(file, 'utf8')))
      problems.push(`${path.relative(root, file)}:${hit.line}: ${hit.text}`);
  }
  assert.deepEqual(problems, []);
});

test('scanner detects a midline KDoc terminator like thermal_zone*/temp', () => {
  const bad = scan('/**\n * Reads `<root>/thermal_zone*/temp` (type filtered)\n */\nfun x() = 1\n');
  assert.equal(bad.length, 1);
  const nested = scan('/**\n * comments (-- and /* */) stay inside\n */\nfun x() = 1\n');
  assert.equal(nested.length, 0);
});
