'use strict';
// vivo report: the server stopped with the screen off. The dashboard must offer Android's battery
// exemption and the OEM's own autostart screens, and the mock must answer the same way.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const {createMockServer} = require('./dashboard-mock/server.cjs');

test('the battery endpoint reports the exemption and the OEM screens', async t => {
  const server = createMockServer({log: () => {}});
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  t.after(() => { server.closeAllConnections(); server.close(); });
  const base = `http://127.0.0.1:${server.address().port}/api/phone/battery`;

  const get = await fetch(base, {headers: {Authorization: 'Bearer demo'}});
  assert.equal(get.status, 200);
  const body = await get.json();
  assert.equal(typeof body.exempt, 'boolean');
  assert.equal(body.autostart, true);
  assert.ok(body.screens.some(s => s.id === 'vivo-startup'), 'the vivo screen is offered');
  assert.ok(body.screens.some(s => s.id === 'battery-list'));

  const post = await fetch(base, {
    method: 'POST',
    headers: {Authorization: 'Bearer demo', 'Content-Type': 'application/json'},
    body: JSON.stringify({action: 'exempt'}),
  });
  assert.equal(post.status, 200);
  assert.match((await post.json()).message, /notification/);

  const open = await fetch(base, {
    method: 'POST',
    headers: {Authorization: 'Bearer demo', 'Content-Type': 'application/json'},
    body: JSON.stringify({action: 'open', id: 'vivo-startup'}),
  });
  assert.equal(open.status, 200);
  assert.match((await open.json()).message, /vivo-startup/);
});

test('the phone page wires the keep-alive card and its actions', () => {
  const html = fs.readFileSync(path.join(__dirname, '..', 'app/src/main/assets/dashboard.html'), 'utf8');
  assert.match(html, /id="batteryBox"/);
  assert.match(html, /async function renderBattery\(\)/);
  assert.match(html, /renderShizuku\(\), renderBattery\(\)/);
  assert.match(html, /data-act="batteryExempt"/);
  assert.match(html, /data-act="batteryOpen"/);
  assert.match(html, /api\('phone\/battery'/);
});

test('the keep-alive copy is translated in every catalogue', () => {
  const i18n = fs.readFileSync(path.join(__dirname, '..', 'app/src/main/assets/dashboard-i18n.js'), 'utf8');
  for (const key of ['phone.keepalive', 'phone.battery.title', 'phone.battery.allow', 'phone.battery.hint']) {
    const hits = i18n.split(`'${key}':`).length - 1;
    assert.equal(hits, 3, `${key} must exist in en, ar and pt-BR`);
  }
});
