'use strict';
// AURORA-06: living service cards — state ring from real daemon state (DEVICEUI pattern).
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');
const html = read('app/src/main/assets/dashboard.html');
const css = read('app/src/main/assets/dashboard.css');

test('moduleRingState maps real module state only (never invents running)', () => {
  const start = html.indexOf('function moduleRingState(x)');
  assert.ok(start > 0, 'moduleRingState exists');
  const end = html.indexOf('\n}', start) + 2;
  const fn = html.slice(start, end);
  assert.doesNotMatch(fn, /Math\.random|setInterval|Date\.now|fetch|api\(/i, 'pure state mapping only');
  const ctx = vm.createContext({});
  vm.runInContext(fn + '\nthis.moduleRingState = moduleRingState;', ctx);
  const ring = ctx.moduleRingState;
  assert.equal(ring({installed: false, enabled: true, state: 'running'}), 'absent');
  assert.equal(ring({installed: true, enabled: false, state: 'running'}), 'off');
  assert.equal(ring({installed: true, enabled: true, state: 'running', readiness: {blocked: true, reason: 'root'}}), 'blocked');
  assert.equal(ring({installed: true, enabled: true, state: 'running'}), 'running');
  assert.equal(ring({installed: true, enabled: true, state: 'starting'}), 'starting');
  assert.equal(ring({installed: true, enabled: true, state: 'sleeping'}), 'sleeping');
  for (const s of ['backoff', 'error', 'failed', 'restarting']) assert.equal(ring({installed: true, enabled: true, state: s}), 'error', s);
  assert.equal(ring({installed: true, enabled: true, state: 'stopped'}), 'stopped');
  assert.equal(ring({installed: true, enabled: true, state: 'mystery'}), 'unknown');
  assert.equal(ring({installed: true, enabled: true}), 'unknown');
  assert.equal(ring({}), 'absent');
});

test('modCard exposes the ring state on the card and keeps the ring decorative', () => {
  const start = html.indexOf('function modCard(x)');
  const fn = html.slice(start, html.indexOf('\n// Typical memory and CPU use', start));
  assert.match(fn, /const ringState = typeof moduleRingState === 'function' \? moduleRingState\(x\)/);
  assert.match(fn, /<div class="card mod" id="mod-\$\{esc\(x\.id\)\}" data-state="\$\{esc\(ringState\)\}"/);
  // The avatar is the DEVICEUI pattern target: decorative (moduleAvatar keeps aria-hidden), text badges remain the accessible state.
  assert.match(fn, /\$\{moduleAvatar\(x\.id\)\}/);
});

test('CSS rings use real state selectors, tokens only, and reduced-motion disables breathing', () => {
  assert.match(css, /\/\* AURORA-06 living service cards/);
  const start = css.indexOf('/* AURORA-06 living service cards');
  const block = css.slice(start, start + 2200);
  for (const state of ['running', 'starting', 'error', 'sleeping', 'stopped', 'off', 'blocked', 'absent', 'unknown'])
    assert.ok(block.includes(`.card.mod[data-state="${state}"]`), `ring selector ${state}`);
  assert.match(block, /var\(--nx-ok\)/);
  assert.match(block, /var\(--nx-warn\)/);
  assert.match(block, /var\(--nx-bad\)/);
  assert.match(block, /var\(--nx-accent\)/);
  assert.doesNotMatch(block, /#[0-9a-fA-F]{3,8}\b/, 'no raw hex');
  assert.match(css, /@media \(prefers-reduced-motion: reduce\) \{ \.card\.mod \.module-avatar \{ animation: none !important; \} \}/);
});
