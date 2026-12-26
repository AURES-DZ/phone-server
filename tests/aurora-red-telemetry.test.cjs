'use strict';
// AURORA-07: HTTP RED telemetry strip rendered honestly from /api/metrics (counters + buckets only).
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');
const html = read('app/src/main/assets/dashboard.html');
const css = read('app/src/main/assets/dashboard.css');
const i18n = read('app/src/main/assets/dashboard-i18n.js');

test('Diagnostics carries the RED strip wired to /api/metrics', () => {
  assert.match(html, /id="auroraRedCard"/);
  assert.match(html, /id="auroraRedStrip"/);
  assert.match(html, /function parseRedMetrics\(text\)/);
  assert.match(html, /function redStripHtml\(m, error\)/);
  assert.match(html, /async function paintAuroraRed\(/);
  assert.match(html, /apiBase\(\) \+ 'metrics'/);
  assert.match(html, /paintAuroraRed\(/);
  const paint = html.slice(html.indexOf('async function paintAuroraRed('), html.indexOf('\n}', html.indexOf('async function paintAuroraRed(')) + 2);
  assert.match(paint, /res\.ok/);
  assert.match(paint, /redStripHtml\(parseRedMetrics\(text\)\)/);
  assert.match(paint, /redStripHtml\(null, e\.message/);
  assert.doesNotMatch(paint, /Math\.random|fake|mock/i);
  for (const key of ['red.title', 'red.hint', 'red.total', 'red.errors', 'red.rate', 'red.p95',
    'red.empty', 'red.unavailable', 'red.sinceStart', 'red.over'])
    assert.equal(i18n.split(`'${key}'`).length - 1, 3, `${key} in en/ar/pt-BR`);
});

function runFns(fns) {
  const ctx = vm.createContext({
    esc: s => String(s ?? '').replace(/[&<>"']/g, c => ({'&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;'}[c])),
    dt: (key, fallback) => fallback,
    tx: (key, fallback) => fallback,
  });
  for (const [name, next] of fns) {
    const start = html.indexOf(`function ${name}(`);
    const end = html.indexOf(next, start);
    const src = html.slice(start, end > start ? end : html.indexOf(`\nfunction ${name}`, start) + 1).trim();
    vm.runInContext(src + `\nthis.${name} = ${name};`, ctx);
  }
  return ctx;
}

test('parseRedMetrics reads counters and histogram bucket bounds honestly', () => {
  const ctx = runFns([['parseRedMetrics', 'function redStripHtml(']]);
  const text = [
    '# HELP phoneserver_http_requests_total Requests',
    'phoneserver_http_requests_total{code="2xx",route="api"} 10',
    'phoneserver_http_requests_total{code="5xx",route="api"} 2',
    'phoneserver_http_requests_total{code="4xx",route="static"} 1',
    'phoneserver_http_request_duration_seconds_bucket{le="0.005",route="api"} 1',
    'phoneserver_http_request_duration_seconds_bucket{le="0.01",route="api"} 3',
    'phoneserver_http_request_duration_seconds_bucket{le="0.1",route="api"} 12',
    'phoneserver_http_request_duration_seconds_bucket{le="+Inf",route="api"} 12',
    'phoneserver_http_request_duration_seconds_sum{route="api"} 0.8',
    'phoneserver_http_request_duration_seconds_count{route="api"} 12',
    'phoneserver_http_request_duration_seconds_bucket{le="0.05",route="static"} 1',
    'phoneserver_http_request_duration_seconds_bucket{le="+Inf",route="static"} 1',
    'phoneserver_http_request_duration_seconds_count{route="static"} 1',
    'garbage line with no value',
  ].join('\n');
  const m = ctx.parseRedMetrics(text);
  assert.equal(m.total, 13);
  assert.equal(m.errors, 2, 'only 5xx counts as server errors');
  assert.equal(m.routes.length, 2);
  assert.deepEqual([...m.routes.map(r => r.route)], ['api', 'static'], 'busiest route first');
  const api = m.routes[0];
  assert.equal(api.count, 12);
  assert.equal(api.errors, 2);
  assert.equal(api.p95.le, 0.1);
  assert.equal(api.p95.capped, false);
  assert.equal(api.avg, +(0.8 / 12).toFixed(4));
  assert.equal(m.routes[1].p95.le, 0.05);
  // Empty / malformed exposition never invents values.
  const empty = ctx.parseRedMetrics('# nothing here\nbad{');
  assert.equal(empty.total, 0);
  assert.equal(empty.errors, 0);
  assert.equal(empty.routes.length, 0);
  // p95 beyond the last finite bucket is reported as capped (+Inf), not interpolated.
  const cap = ctx.parseRedMetrics([
    'phoneserver_http_requests_total{code="2xx",route="other"} 20',
    'phoneserver_http_request_duration_seconds_bucket{le="0.005",route="other"} 5',
    'phoneserver_http_request_duration_seconds_bucket{le="+Inf",route="other"} 20',
    'phoneserver_http_request_duration_seconds_count{route="other"} 20',
  ].join('\n'));
  assert.equal(cap.routes[0].p95.capped, true);
});

test('redStripHtml renders only parsed data with honest empty/unavailable states', () => {
  const ctx = runFns([['redStripHtml', 'async function paintAuroraRed(']]);
  const empty = ctx.redStripHtml({total: 0, errors: 0, routes: [], p95: null});
  assert.match(empty, /nx-state" data-state="empty"/);
  assert.doesNotMatch(empty, /red-tile/);
  const err = ctx.redStripHtml(null, 'HTTP 500');
  assert.match(err, /nx-state" data-state="error"/);
  assert.match(err, /HTTP 500/);
  const htmlOut = ctx.redStripHtml({
    total: 13, errors: 2, p95: {le: 0.1, capped: false},
    routes: [{route: 'api', count: 12, errors: 2, clientErrors: 0, avg: 0.0667, p95: {le: 0.1, capped: false}, sum: 0.8}],
  });
  assert.match(htmlOut, /15\.4%/, 'error ratio from real counters');
  assert.match(htmlOut, /≤ 100 ms/, 'p95 shown as bucket upper bound');
  assert.match(htmlOut, /data-route="api"/);
  assert.match(htmlOut, /requests_total|Requests/);
  assert.doesNotMatch(htmlOut, /NaN|undefined/);
  const capped = ctx.redStripHtml({total: 20, errors: 0, p95: {le: null, capped: true},
    routes: [{route: 'other', count: 20, errors: 0, clientErrors: 0, avg: null, p95: {le: null, capped: true}, sum: null}]});
  assert.match(capped, /over 10 s/);
});

test('RED strip CSS uses tokens only', () => {
  const block = css.slice(css.indexOf('.red-strip'), css.indexOf('.red-strip') + 1400);
  assert.match(block, /\.red-strip \.red-tile/);
  assert.match(block, /var\(--nx-/);
  assert.doesNotMatch(block, /#[0-9a-fA-F]{3,8}\b/);
});
