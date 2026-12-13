'use strict';
// IPCam gallery: the user can put captures in their own order, share them, and the order is kept.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const {createMockServer} = require('./dashboard-mock/server.cjs');

test('camera order is saved and survives a reload', async t => {
  const server = createMockServer({log: () => {}});
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  t.after(() => { server.closeAllConnections(); server.close(); });
  const api = `http://127.0.0.1:${server.address().port}/api/camera`;
  await fetch(`http://127.0.0.1:${server.address().port}/api/modules/camera/enable`, {method: 'POST', headers: {Authorization: 'Bearer demo'}});

  const first = await (await fetch(api, {headers: {Authorization: 'Bearer demo'}})).json();
  assert.ok(first.files.length >= 2, 'the fixture has at least two captures');
  const names = first.files.map(f => f.name);
  const wanted = names.slice().reverse();

  const saved = await fetch(`${api}/order`, {
    method: 'POST', headers: {Authorization: 'Bearer demo', 'Content-Type': 'application/json'},
    body: JSON.stringify({names: wanted}),
  });
  assert.equal(saved.status, 200);
  assert.deepEqual((await saved.json()).order, wanted);

  const after = await (await fetch(api, {headers: {Authorization: 'Bearer demo'}})).json();
  assert.deepEqual(after.files.map(f => f.name), wanted);

  // Deleting a capture removes it from the saved order too.
  const gone = wanted[0];
  await fetch(`${api}/files/${encodeURIComponent(gone)}`, {method: 'DELETE', headers: {Authorization: 'Bearer demo'}});
  const last = await (await fetch(api, {headers: {Authorization: 'Bearer demo'}})).json();
  assert.ok(!last.order.includes(gone));
  assert.deepEqual(last.files.map(f => f.name), wanted.slice(1));
});

test('the gallery offers ordering and sharing on every capture', () => {
  const html = fs.readFileSync(path.join(__dirname, '..', 'app/src/main/assets/dashboard.html'), 'utf8');
  assert.match(html, /data-act="captureMove"/);
  assert.match(html, /data-move="-1"/);
  assert.match(html, /data-move="1"/);
  assert.match(html, /async captureMove\(b\)/);
  assert.match(html, /api\('camera\/order', \{method: 'POST', body: \{names\}\}\)/);
  assert.match(html, /data-act="shareCapture"/);
  assert.match(html, /navigator\.share/);
  assert.match(html, /navigator\.canShare/);
});

test('the ordering and sharing copy exists in every catalogue', () => {
  const i18n = fs.readFileSync(path.join(__dirname, '..', 'app/src/main/assets/dashboard-i18n.js'), 'utf8');
  for (const key of ['camera.share', 'camera.moveUp', 'camera.moveDown', 'camera.shareLink', 'camera.shareCopy']) {
    assert.equal(i18n.split(`'${key}':`).length - 1, 3, `${key} must exist in en, ar and pt-BR`);
  }
});
