// The smart cleanup endpoint in the dashboard mock, plus the MCP tool declaration.
'use strict';
const {test} = require('node:test');
const assert = require('node:assert/strict');
const {createMockServer} = require('./dashboard-mock/server.cjs');

async function fixture(t) {
  const server = createMockServer({log: () => {}, delayMs: 15, jobStepMs: 1});
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  const base = `http://127.0.0.1:${server.address().port}`;
  t.after(() => { server.closeAllConnections(); server.close(); });
  const request = async (route, method = 'GET', body, headers = {}) => {
    const res = await fetch(base + '/api/' + route, {method, headers: {Authorization: 'Bearer demo', ...(body === undefined ? {} : {'Content-Type': 'application/json'}), ...headers}, body: body === undefined ? undefined : JSON.stringify(body)});
    return {status: res.status, data: await res.json().catch(() => null)};
  };
  return {request};
}

test('cleanup scan lists categories with sizes; apply reclaims only scanned ids and needs the CSRF header', async t => {
  const {request} = await fixture(t);
  const scan = await request('maintenance/cleanup');
  assert.equal(scan.status, 200);
  assert.ok(scan.data.totalReclaimable > 0);
  const ids = scan.data.categories.flatMap(c => c.items.map(i => i.id));
  assert.ok(ids.length >= 2);

  const denied = await request('maintenance/cleanup', 'POST', {apply: ids});
  assert.equal(denied.status, 403);

  const applied = await request('maintenance/cleanup', 'POST', {apply: [...ids, 'logs:notreal']}, {'x-phoneserver-request': '1'});
  assert.equal(applied.status, 200);
  assert.equal(applied.data.count, ids.length, 'unknown ids are ignored');
  assert.ok(applied.data.bytes > 0);

  const empty = await request('maintenance/cleanup', 'POST', {apply: []}, {'x-phoneserver-request': '1'});
  assert.equal(empty.status, 400);
});

test('MCP catalog declares the cleanup tool with scan|apply', () => {
  const src = require('fs').readFileSync(require('path').join(__dirname, '../app/src/main/java/dev/phoneserver/McpCore.kt'), 'utf8');
  assert.match(src, /Tool\("cleanup"/);
  assert.match(src, /\^\(scan\|apply\)\$/);
});
