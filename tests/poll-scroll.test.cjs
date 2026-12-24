'use strict';
// POLLUX-R1: poll renders update in place. They never move the viewport to the top,
// never re-route the page, and the coordinator puts scroll and focus back afterwards.
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const vm = require('node:vm');

const html = fs.readFileSync('app/src/main/assets/dashboard.html', 'utf8');

/** Every `Polls.register(...)` call, with its balanced parentheses. */
function pollCalls() {
  const out = [];
  const start = 'Polls.register(';
  let i = 0;
  while ((i = html.indexOf(start, i)) >= 0) {
    let j = i + start.length - 1, depth = 0, quote = null;
    for (; j < html.length; j++) {
      const ch = html[j];
      if (quote) { if (ch === '\\') j++; else if (ch === quote) quote = null; continue; }
      if (ch === "'" || ch === '"' || ch === '`') { quote = ch; continue; }
      if (ch === '(') depth++;
      else if (ch === ')' && --depth === 0) { j++; break; }
    }
    out.push(html.slice(i, j));
    i = j;
  }
  return out;
}

test('every registered poll is wrapped by the coordinator', () => {
  assert.match(html, /function keepScroll\(fn\)/);
  assert.match(html, /const wrapped = keepScroll\(fn\)/, 'register wraps each callback');
  assert.match(html, /fn: wrapped/, 'the wrapped callback is what runs');
  assert.match(html, /document\.hidden/, 'polls still skip while the page is hidden');
  assert.match(html, /isEditing\(\)/, 'polls still skip a field being edited');
  assert.ok(pollCalls().length >= 15, `expected every poll registration, found ${pollCalls().length}`);
});

test('no poll re-routes the page, replaces the whole page or scrolls to the top', () => {
  for (const call of pollCalls()) {
    const name = (/Polls\.register\(\s*'([^']+)'/.exec(call) || [])[1] || call.slice(0, 40);
    assert.doesNotMatch(call, /\broute\s*\(/, `${name} must not re-route`);
    assert.doesNotMatch(call, /location\.hash\s*=/, `${name} must not change the hash`);
    assert.doesNotMatch(call, /scrollTo\(0\b/, `${name} must not jump to the top`);
    assert.doesNotMatch(call, /scrollIntoView/, `${name} must not scroll a node into view`);
    assert.doesNotMatch(call, /#mainContent['"]\)\.innerHTML/, `${name} must not replace the whole page`);
  }
});

test('keepScroll restores the scroll position and the focused element', async () => {
  const source = html.slice(html.indexOf('function focusPath'), html.indexOf('const Polls = (() => {'));
  assert.ok(source.includes('function keepScroll'), 'the helper is self-contained for the vm test');
  const refocused = [];
  const focused = {nodeType: 1, id: 'go', dataset: {}, isConnected: true};
  const again = {focus: opts => refocused.push(opts)};
  const context = {
    console,
    window: {scrollX: 0, scrollY: 640, scrollTo(x, y) { this.scrollX = x; this.scrollY = y; }},
    document: {activeElement: focused, querySelector: sel => (sel === '#go' ? again : null)},
    requestAnimationFrame: fn => fn(),
    CSS: {escape: s => s},
  };
  vm.createContext(context);
  vm.runInContext(`${source}\nthis.keepScroll = keepScroll;`, context);
  const wrapped = context.keepScroll(async () => {
    // A re-render loses the scroll position and replaces the focused node.
    context.window.scrollY = 0;
    focused.isConnected = false;
  });
  await wrapped();
  assert.equal(context.window.scrollY, 640, 'the viewport is put back');
  assert.equal(refocused.length, 1, 'the same element is focused once');
  assert.equal(refocused[0].preventScroll, true, 'focusing does not scroll');
});

test('refresh keeps its own scroll guard as a second line of defence', () => {
  assert.match(html, /const keepY = window\.scrollY/);
  assert.match(html, /window\.scrollY < keepY - 2\) window\.scrollTo\(0, keepY\)/);
});
