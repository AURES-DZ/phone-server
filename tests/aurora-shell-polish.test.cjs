'use strict';
// AURORA-09: dashboard shell polish within existing budgets (tokens, focus/touch, reduced motion).
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');
const css = read('app/src/main/assets/dashboard.css');
const html = read('app/src/main/assets/dashboard.html');

test('shell polish keeps seven-section shell and adds token-only focus/touch/scroll rules', () => {
  const nav = html.match(/<nav class="nav"[\s\S]*?<\/nav>/)[0];
  const groups = [...nav.matchAll(/class="ng(?: solo)?" data-group="(\w+)"/g)].map(m => m[1]).filter(g => g !== 'recent');
  assert.deepEqual(groups, ['overview', 'apps', 'data', 'network', 'devices', 'intelligence', 'system']);
  const start = css.indexOf('/* AURORA-09 dashboard shell polish');
  assert.ok(start > 0, 'polish section marker');
  const block = css.slice(start, start + 2200);
  assert.match(block, /\.side \.nav \{[^}]*scrollbar-width: thin/);
  assert.match(block, /\.side \.nav \{[^}]*overscroll-behavior: contain/);
  assert.match(block, /\.top \.btn:focus-visible/);
  assert.match(block, /\.mobile-bar button:focus-visible/);
  assert.match(block, /var\(--nx-accent\)/);
  assert.match(block, /min-height: 44px/);
  assert.match(block, /prefers-reduced-motion: reduce/);
  assert.doesNotMatch(block, /#[0-9a-fA-F]{3,8}\b/, 'no raw hex');
  assert.match(read('docs/ROADMAP.md'), /AURORA-09/);
});
