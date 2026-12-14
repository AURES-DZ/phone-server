'use strict';
// One name per service, published to AdGuard Home so it resolves on the LAN and over Tailscale.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const {createMockServer} = require('./dashboard-mock/server.cjs');

test('the service-name endpoint lists names and publishes them', async t => {
  const server = createMockServer({log: () => {}});
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  t.after(() => { server.closeAllConnections(); server.close(); });
  const base = `http://127.0.0.1:${server.address().port}/api/domains/services`;

  const get = await fetch(base, {headers: {Authorization: 'Bearer demo'}});
  assert.equal(get.status, 200);
  const body = await get.json();
  assert.equal(body.zone, 'home.arpa');
  assert.equal(body.adguard, true);
  assert.ok(body.services.some(s => s.host === 'jellyfin.home.arpa' && s.url.includes(':8096')));
  assert.ok(body.addresses.length > 0);

  const post = await fetch(base, {method: 'POST', headers: {Authorization: 'Bearer demo'}});
  assert.equal(post.status, 200);
  const published = await post.json();
  assert.equal(published.added, body.services.length);
});

test('the domains page lists the names with copy, open and publish', () => {
  const html = fs.readFileSync(path.join(__dirname, '..', 'app/src/main/assets/dashboard.html'), 'utf8');
  assert.match(html, /id="svcNames"/);
  assert.match(html, /async function renderServiceNames\(\)/);
  assert.match(html, /renderServiceNames\(\);/);
  assert.match(html, /data-act="svcPublish"/);
  assert.match(html, /data-act="svcCopy"/);
  assert.match(html, /api\('domains\/services'/);
});

test('the service-name copy is translated in every catalogue', () => {
  const i18n = fs.readFileSync(path.join(__dirname, '..', 'app/src/main/assets/dashboard-i18n.js'), 'utf8');
  for (const key of ['svc.title', 'svc.publish', 'svc.copy', 'svc.noAdguard']) {
    assert.equal(i18n.split(`'${key}':`).length - 1, 3, `${key} must exist in en, ar and pt-BR`);
  }
});
