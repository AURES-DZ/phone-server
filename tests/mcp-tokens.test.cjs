'use strict';
// MCP access tokens: scope, role, lifetime and source addresses, with the token shown once.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const {createMockServer} = require('./dashboard-mock/server.cjs');

test('an access token can be limited to a project, role, lifetime and address range', async t => {
  const server = createMockServer({log: () => {}});
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  t.after(() => { server.closeAllConnections(); server.close(); });
  const base = `http://127.0.0.1:${server.address().port}/api/mcp`;
  const auth = {Authorization: 'Bearer demo', 'Content-Type': 'application/json'};

  const whole = await fetch(`${base}/tokens`, {method: 'POST', headers: auth, body: JSON.stringify({label: 'whole', allowWrite: true})});
  assert.equal(whole.status, 200);
  assert.match((await whole.json()).token, /^ps_[0-9a-f]{40}$/);

  const scoped = await fetch(`${base}/tokens`, {method: 'POST', headers: auth, body: JSON.stringify({
    label: 'laptop', project: 'site', allowWrite: false, expiresIn: 3600, ipAllow: '10.0.0.0/8',
  })});
  assert.equal(scoped.status, 200);

  const settings = await (await fetch(`${base}/settings`, {headers: auth})).json();
  const laptop = settings.projectTokens.find(t => t.label === 'laptop');
  assert.equal(laptop.project, 'site');
  assert.equal(laptop.allowWrite, false);
  assert.equal(laptop.ipAllow, '10.0.0.0/8');
  assert.ok(laptop.expires > Date.now());
  assert.equal(settings.projectTokens.find(t => t.label === 'whole').allowWrite, true);

  const badRange = await fetch(`${base}/tokens`, {method: 'POST', headers: auth, body: JSON.stringify({label: 'bad', ipAllow: 'not-an-address'})});
  assert.equal(badRange.status, 400);

  const duplicate = await fetch(`${base}/tokens`, {method: 'POST', headers: auth, body: JSON.stringify({label: 'laptop'})});
  assert.equal(duplicate.status, 409);
});

test('the MCP page offers the scope, role, lifetime and address fields', () => {
  const html = fs.readFileSync(path.join(__dirname, '..', 'app/src/main/assets/dashboard.html'), 'utf8');
  for (const id of ['mcpProjectRole', 'mcpProjectExpiry', 'mcpProjectIp']) assert.match(html, new RegExp(`id="${id}"`));
  assert.match(html, /data-act="mcpAddProjectToken"/);
  assert.match(html, /mcp\.tokens\.readonly/);
  assert.match(html, /t\.lastUsed/);
  assert.match(html, /t\.expires/);
});

test('the access-token copy is translated in every catalogue', () => {
  const i18n = fs.readFileSync(path.join(__dirname, '..', 'app/src/main/assets/dashboard-i18n.js'), 'utf8');
  for (const key of ['mcp.tokens.full', 'mcp.tokens.readonly', 'mcp.tokens.expires', 'mcp.tokens.ip', 'mcp.tokens.used']) {
    assert.equal(i18n.split(`'${key}':`).length - 1, 3, `${key} must exist in en, ar and pt-BR`);
  }
});
