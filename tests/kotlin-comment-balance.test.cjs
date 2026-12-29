'use strict';
// Permanent guard for the 90a352e Build failure class (REQ-20261229-020):
// a KDoc containing `(/api/smooth/*)` opened a nested block comment that swallowed
// the rest of the file ("Syntax error: Unclosed comment" → cascading unresolved
// references in both CI jobs). This scans every Kotlin source for unbalanced
// block comments and for the two SmoothCore type/API typos that failed CI.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const root = path.join(__dirname, '..');
const ktDirs = [path.join(root, 'app/src/main/java'), path.join(root, 'app/src/test/java')];

function kotlinFiles(dir, out = []) {
  for (const entry of fs.readdirSync(dir, {withFileTypes: true})) {
    const p = path.join(dir, entry.name);
    if (entry.isDirectory()) kotlinFiles(p, out);
    else if (entry.name.endsWith('.kt')) out.push(p);
  }
  return out;
}

/** Nesting-aware block-comment balance, ignoring comment markers inside string/char literals. */
function blockCommentDepth(src) {
  let depth = 0;
  let i = 0;
  const n = src.length;
  while (i < n) {
    if (depth > 0) {
      // Inside a block comment: only comment markers matter (apostrophes/quotes in prose do not).
      if (src[i] === '/' && src[i + 1] === '*') { depth++; i += 2; continue; }
      if (src[i] === '*' && src[i + 1] === '/') { depth--; i += 2; if (depth < 0) return depth; continue; }
      i++;
      continue;
    }
    const c = src[i];
    if (c === '/' && src[i + 1] === '/') { // line comment: skip to EOL (its /* is not an opener)
      while (i < n && src[i] !== '\n') i++;
      continue;
    }
    if (c === '"' || c === "'") {
      // skip literal (handles simple escapes; Kotlin text blocks are not used here)
      const q = c;
      i++;
      while (i < n) {
        if (src[i] === '\\') i += 2;
        else if (src[i] === q) { i++; break; }
        else i++;
      }
      continue;
    }
    if (c === '/' && src[i + 1] === '*') { depth++; i += 2; continue; }
    i++;
  }
  return depth;
}

test('every Kotlin source has balanced block comments', () => {
  const files = ktDirs.flatMap(d => fs.existsSync(d) ? kotlinFiles(d) : []);
  assert.ok(files.length > 50, `expected many .kt files, found ${files.length}`);
  const bad = [];
  for (const f of files) {
    const src = fs.readFileSync(f, 'utf8');
    if (blockCommentDepth(src) !== 0) bad.push(path.relative(root, f));
  }
  assert.deepEqual(bad, [], `unbalanced block comments in: ${bad.join(', ')}`);
});

test('SmoothCore type/API regressions that failed CI on 90a352e stay fixed', () => {
  const core = fs.readFileSync(path.join(root, 'app/src/main/java/dev/phoneserver/SmoothCore.kt'), 'utf8');
  assert.ok(!/val\s+\w+\s*:\s*listOf</.test(core), 'val x: listOf<...> is not a Kotlin type (CI failure 90a352e)');
  assert.ok(!/\.plusDays\(/.test(core), 'Instant has no plusDays(); use plus(7, ChronoUnit.DAYS)');
  const routes = fs.readFileSync(path.join(root, 'app/src/main/java/dev/phoneserver/DashboardSmoothRoutes.kt'), 'utf8');
  assert.ok(!/\/\*\)\./.test(routes), 'no /* inside KDoc (opens a nested comment that swallows the file)');
  // isValidPairingCode is a member of object PairingCore, not a top-level function
  // (CI run 52576919599 failed compileFullDebugUnitTestKotlin on unqualified calls).
  const test = fs.readFileSync(path.join(root, 'app/src/test/java/dev/phoneserver/SmoothCoreTest.kt'), 'utf8');
  const unqualified = test.split('\n').filter(l => /(^|[^.\w])isValidPairingCode\(/.test(l));
  assert.deepEqual(unqualified, [], `call PairingCore.isValidPairingCode(...): ${unqualified.join(' | ')}`);
});

test('the Smooth routes file is reachable from Dashboard.route()', () => {
  const dash = fs.readFileSync(path.join(root, 'app/src/main/java/dev/phoneserver/Dashboard.kt'), 'utf8');
  assert.ok(dash.includes('dashboardSmoothRoutes(r, seg, peer, phoneControl)'));
  // dashboardSmoothRoutes is a same-package top-level function; importing the FILE
  // name (a symbol that does not exist) is itself an unresolved reference (90a352e).
  assert.ok(!dash.includes('import dev.phoneserver.DashboardSmoothRoutes'),
    'never import the DashboardSmoothRoutes file name — same-package top-level fun needs no import');
});
