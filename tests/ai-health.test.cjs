'use strict';
// REQ-20261222-008: the AI provider Check button must show the last result: green when the
// service answers, red when it is unreachable, neutral before any check, and keep it after a
// reload (the server stores it with the provider).
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const vm = require('node:vm');

const html = fs.readFileSync('app/src/main/assets/dashboard.html', 'utf8');

function badgeContext() {
  const start = html.indexOf('function aiHealthLabel(h)');
  const end = html.indexOf('function renderAiCloud(s)');
  assert.ok(start > 0 && end > start, 'the health helpers sit before renderAiCloud');
  const ctx = vm.createContext({
    tx: (k, fallback) => fallback,
    esc: s => String(s).replace(/[&<>"]/g, c => ({'&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;'}[c])),
  });
  vm.runInContext(html.slice(start, end) + '\nthis.badge = aiHealthBadge; this.detail = aiHealthDetail;', ctx);
  return ctx;
}

test('a provider health badge is neutral before a check, green when it answers and red when it fails', () => {
  const c = badgeContext();
  const unknown = c.badge(null);
  assert.match(unknown, /class="badge ai-health"/);
  assert.doesNotMatch(unknown, /badge (ok|bad)/);
  const ok = c.badge({ok: true, ms: 42, models: 3, error: null, checkedAt: 1_700_000_000_000});
  assert.match(ok, /class="badge ok ai-health"/);
  assert.match(ok, /aria-label="[^"]*Answers/);
  assert.match(ok, /title="[^"]*42 ms[^"]*3 models/);
  const bad = c.badge({ok: false, ms: 8, models: 0, error: 'HTTP 401 <bad key>', checkedAt: 1_700_000_000_000});
  assert.match(bad, /class="badge bad ai-health"/);
  assert.match(bad, /HTTP 401 &lt;bad key&gt;/, 'the error text is shown escaped');
  assert.match(bad, /aria-label="[^"]*HTTP 401/);
  assert.match(bad, /title="[^"]*No answer/);
  assert.match(c.detail({ok: false, ms: 8, models: 0, error: 'nope', checkedAt: 1_700_000_000_000}), /8 ms · 0 models · nope · checked /);
});

test('the Check action stores the result and repaints the provider row', () => {
  const start = html.indexOf('  async aiHealth(b) {');
  assert.ok(start > 0, 'the aiHealth action exists');
  const fn = html.slice(start, html.indexOf('\n  },', start));
  assert.match(fn, /api\(`ai\/providers\/\$\{encodeURIComponent\(b\.dataset\.id\)\}\/health`/);
  assert.match(fn, /p\.health = \{ok: !!r\.ok, ms: r\.ms \|\| 0, models: r\.models \|\| 0, error: r\.error \|\| null/);
  assert.match(fn, /catch[\s\S]*p\.health = \{ok: false/);
  assert.match(fn, /drawAiProviders\(aiState\.s\)/);
  const render = html.slice(html.indexOf('function renderAiCloud(s)'), html.indexOf('const presetSel', html.indexOf('function renderAiCloud(s)')));
  assert.match(render, /drawAiProviders\(s\)/, 'renderAiCloud keeps the rows in their own painter');
  const draw = html.slice(html.indexOf('function drawAiProviders(s)'), html.indexOf('function renderAiCloud(s)'));
  assert.match(draw, /aiHealthBadge\(h\)/);
  assert.match(draw, /ai-check \$\{h \? \(h\.ok \? 'ok' : 'bad'\) : ''\}/);
});

test('the health labels are translated in every dashboard catalogue', () => {
  const i18n = fs.readFileSync('app/src/main/assets/dashboard-i18n.js', 'utf8');
  for (const key of ['ai.healthUnknown', 'ai.healthChecking', 'ai.checkedAt'])
    assert.equal(i18n.split(`'${key}'`).length - 1, 3, `${key} in en/ar/pt-BR`);
});
