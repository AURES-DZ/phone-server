// The AdGuard watchdog endpoint in the dashboard mock, plus the MCP tool declaration.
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

test('adguard watchdog GET returns the cached report, POST repairs, writes need the CSRF header', async t => {
  const {request} = await fixture(t);
  const get = await request('adguard/watchdog');
  assert.equal(get.status, 200);
  assert.equal(get.data.ok, true);
  assert.equal(get.data.health.dnsPort, 1053);
  assert.equal(get.data.health.nonGlobalClients, 0);

  const post = await request('adguard/watchdog', 'POST', {force: true}, {'x-phoneserver-request': '1'});
  assert.equal(post.status, 200);
  assert.deepEqual(post.data.actions, ['forced pass']);

  const denied = await request('adguard/watchdog', 'POST', {});
  assert.equal(denied.status, 403);
});

test('MCP catalog declares the adguard_watchdog tool with status|repair', () => {
  const src = require('fs').readFileSync(require('path').join(__dirname, '../app/src/main/java/dev/phoneserver/McpCore.kt'), 'utf8');
  assert.match(src, /Tool\("adguard_watchdog"/);
  assert.match(src, /\^\(status\|repair\)\$/);
});

test('the watchdog self-heals the 13 Dec 2026 crash loop: corrupt sessions.db + protection flag', () => {
  const fs = require('fs'), path = require('path');
  const core = fs.readFileSync(path.join(__dirname, '../app/src/main/java/dev/phoneserver/AdGuardWatchdogCore.kt'), 'utf8');
  const wd = fs.readFileSync(path.join(__dirname, '../app/src/main/java/dev/phoneserver/AdGuardWatchdog.kt'), 'utf8');
  // Crash-loop markers from the live incident (session_storage timeout + supervisor gave up).
  assert.match(core, /fun crashLoopInLog\(logTail: String\)/);
  assert.match(core, /logTail\.contains\("session_storage"\) && logTail\.contains\("gave up after"\)/);
  // The db is quarantined, never deleted.
  assert.match(core, /fun quarantineSessionsDb\(dataDir: java\.io\.File\)/);
  assert.match(core, /\.ps-quarantine/);
  // Watchdog acts on it: scans the adguard log tail and restarts the daemon.
  assert.match(wd, /File\(paths\.logs, "adguard\.log"\)/);
  assert.match(wd, /crashLoopInLog\(logTail\)/);
  assert.match(wd, /quarantineSessionsDb\(dataDir\)/);
  // Protection has a YAML fallback when /control/protection/enable 404s (seen live).
  assert.match(core, /fun enableProtection\(yaml: String\)/);
  assert.match(wd, /AdGuardWatchdogCore\.enableProtection\(file\.readText\(\)\)/);
  assert.match(wd, /config\/protection-enabled/);
});
