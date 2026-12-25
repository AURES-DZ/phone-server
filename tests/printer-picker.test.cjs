'use strict';
// Printer auto-discover professional picker UI: the existing POST /api/printers/discover
// result renders as candidate cards (kind/address/port/status) with an Add action, plus
// loading/empty/error states; no new route is added and Add reuses POST /api/printers/add.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const {createMockServer} = require('./dashboard-mock/server.cjs');

const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');
const html = read('app/src/main/assets/dashboard.html');
const i18n = read('app/src/main/assets/dashboard-i18n.js');

test('printer box has a candidate picker with loading/empty/error/list states', () => {
  const box = html.slice(html.indexOf('id="printersBox"'), html.indexOf('</section>', html.indexOf('id="printersBox"')));
  assert.match(box, /id="prFound"/);
  assert.match(html, /function renderPrinterFound\(/);
  assert.match(html, /printerFound = \{/);
  assert.match(html, /data-act="prFoundAdd"/);
  assert.match(html, /print\.discovering/);
  assert.match(html, /print\.discoverEmpty/);
  assert.match(html, /print\.discoverFailed/);
  assert.match(html, /print\.candidate/);
  assert.match(html, /print\.foundTitle/);
  assert.match(html, /kind.*address.*port/s);
  // No duplicate backend route: existing discover/add endpoints only.
  const routes = read('app/src/main/java/dev/phoneserver/DashboardPrinterRoutes.kt');
  assert.equal((routes.match(/listOf\("printers", "discover"\)/g) || []).length, 1);
  assert.equal((routes.match(/listOf\("printers", "add"\)/g) || []).length, 1);
  assert.match(html, /api\('printers\/discover'|printerAction\('discover'/);
  assert.match(html, /printerAction\('add'|api\('printers\/add'/);
  for (const key of ['print.discovering', 'print.discoverEmpty', 'print.discoverFailed', 'print.candidate', 'print.foundTitle', 'print.addDevice', 'print.retry'])
    assert.equal(i18n.split(`'${key}'`).length - 1, 3, `${key} in en/ar/pt-BR`);
  assert.match(i18n, /'print\.discovering': '[^']*(Discover|Scanning|searching|البحث|Procurando)/i);
});

test('mock discover returns candidates with kind/address/port/status and add works', async t => {
  const server = createMockServer({log: () => {}, delayMs: 1, jobStepMs: 1});
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  t.after(() => { server.closeAllConnections(); server.close(); });
  const base = `http://127.0.0.1:${server.address().port}/api`;
  const req = async (route, method = 'GET', body) => {
    const res = await fetch(base + '/' + route, {method, headers: {Authorization: 'Bearer demo', ...(body === undefined ? {} : {'Content-Type': 'application/json'})}, body: body === undefined ? undefined : JSON.stringify(body)});
    return {status: res.status, data: await res.json()};
  };
  const d = await req('printers/discover', 'POST', {});
  assert.equal(d.status, 200);
  assert.ok(Array.isArray(d.data.found) && d.data.found.length >= 1, 'candidates found');
  for (const c of d.data.found) {
    assert.ok(c.kind && c.address && Number.isInteger(c.port), 'candidate has kind/address/port');
    assert.ok('status' in c, 'candidate has status');
  }
  const first = d.data.found[0];
  const added = await req('printers/add', 'POST', {name: first.name || first.address, kind: first.kind, address: first.address, port: first.port});
  assert.equal(added.status, 200, JSON.stringify(added.data));
});
