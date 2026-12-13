// The mobile sidebar is a floating drawer where only the nav list scrolls; the brand header
// and footer stay pinned (the footer used to scroll away / pop in at the page bottom).
'use strict';
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const html = fs.readFileSync(path.join(__dirname, '..', 'app/src/main/assets/dashboard.html'), 'utf8');
const mobile = html.slice(html.indexOf('@media (max-width: 860px)'), html.indexOf('@media (min-width: 861px)'));

test('mobile sidebar is a floating rounded panel, not a full-height scrolling sheet', () => {
  assert.match(mobile, /\.side \{[^}]*border-radius: var\(--radius-lg\)/);
  assert.match(mobile, /\.side \{[^}]*inset: 10px auto 10px 10px/);
  assert.match(mobile, /\.side \{[^}]*height: auto/);
  // The drawer itself must not scroll — that is what pushed the footer around.
  const sideRule = mobile.match(/\.side \{([^}]*)\}/)[1];
  assert.doesNotMatch(sideRule, /overflow-y:\s*auto/);
});

test('only the nav scrolls inside the drawer; brand and footer are pinned', () => {
  assert.match(mobile, /\.side \.nav \{[^}]*flex: 1 1 auto; min-height: 0; overflow-y: auto/);
  assert.match(mobile, /\.side \.brand \{[^}]*position: sticky; top: 0/);
  assert.match(mobile, /\.side-foot \{ flex-shrink: 0; border-top: 1px solid var\(--line\)/);
  // The old rule that let the whole drawer (nav + footer) scroll together is gone.
  assert.doesNotMatch(mobile, /\.side \.nav, \.side-foot \{ flex-shrink: 0; \}/);
});

test('drawer animates in from its side, including RTL', () => {
  assert.match(mobile, /\.nav-open \.side \{ visibility: visible; opacity: 1; transform: none; \}/);
  assert.match(mobile, /\[dir="rtl"\] \.side \{[^}]*inset: 10px 10px 10px auto/);
  assert.match(mobile, /\[dir="rtl"\] \.nav-open \.side \{ transform: none; \}/);
});

test('touch targets stay at least 44px and the backdrop blurs', () => {
  assert.match(mobile, /\.side \.nav a \{ min-height: 44px/);
  assert.match(mobile, /\.nav-backdrop:not\(\[hidden\]\) \{[^}]*backdrop-filter: blur/);
});
