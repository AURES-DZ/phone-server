'use strict';
// Guards the Phone control tabs: every tab must own a real tabpanel, the selected tab must have a
// visible style (the strip read aria-pressed while the code wrote aria-selected), and the phone
// layout must keep one scrollable row instead of wrapping into several.
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const html = fs.readFileSync(path.join(__dirname, '..', 'app/src/main/assets/dashboard.html'), 'utf8');
const css = fs.readFileSync(path.join(__dirname, '..', 'app/src/main/assets/dashboard.css'), 'utf8');
const buttons = [...html.matchAll(/<button[^>]*role="tab"[^>]*>/g)].map(m => m[0]).filter(tag => tag.includes('data-phone-tab'));
const ids = buttons.map(tag => ({
  tab: /data-phone-tab="([a-z]+)"/.exec(tag)[1],
  pane: (/aria-controls="phonePane-([a-z]+)"/.exec(tag) || [, ''])[1],
}));

test('every phone tab points at a tabpanel that exists', () => {
  assert.ok(ids.length >= 6, 'expected the six Phone control tabs');
  for (const { tab, pane } of ids) {
    assert.equal(tab, pane, `tab ${tab} controls phonePane-${pane}`);
    assert.match(html, new RegExp(`data-phone-pane="${pane}"[^>]*id="phonePane-${pane}"`), `pane ${pane} needs an id`);
    assert.match(html, new RegExp(`-pane="${pane}"[^>]*role="tabpanel"[^>]*aria-labelledby="phoneTab-${pane}"`), `pane ${pane} needs the tabpanel role`);
  }
});

test('the selected tab is actually styled', () => {
  assert.match(css, /\.fchips button\[aria-selected="true"\]/, 'CSS must style the selected tab');
  assert.match(html, /setAttribute\('aria-selected'/, 'the code must update aria-selected');
});

test('tabs use a roving tabindex and the phone strip scrolls', () => {
  assert.match(html, /b\.tabIndex = on \? 0 : -1/, 'only the selected tab should be in the tab order');
  assert.match(css, /#phoneTabs \{ flex-wrap: nowrap; overflow-x: auto;/, 'the phone layout keeps one row');
  // The strip scrolls itself; window scrollIntoView here used to yank a scrolled-down
  // page back to the strip on every 5s poll.
  assert.match(html, /strip\.scrollTo\(/, 'the chosen tab is scrolled into view inside the strip');
  const show = html.slice(html.indexOf('function showPhoneTab'), html.indexOf("$('#phoneTabs').onclick"));
  assert.doesNotMatch(show, /scrollIntoView/, 'showPhoneTab must never scroll the window');
  assert.match(html, /showPhoneTab\(phoneSubTab, false\)/, 'poll renders do not scroll the strip');
});

test('the selected tab is not toggled with a class that has no style', () => {
  assert.doesNotMatch(html, /classList\.toggle\('primary', on\)/, 'the old dead .primary toggle is gone');
});