'use strict';
// IPCam gallery: delete one photo/video, confirmed and translated.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const {createMockServer} = require('./dashboard-mock/server.cjs');

test('camera delete removes a capture', async t => {
  const server = createMockServer({log: () => {}});
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  t.after(() => { server.closeAllConnections(); server.close(); });
  const base = `http://127.0.0.1:${server.address().port}/api/camera`;

  // Enable IPCam first.
  await fetch(`${base.replace('/camera', '')}/modules/camera/enable`, {method: 'POST', headers: {Authorization: 'Bearer demo'}});

  const get = await fetch(base, {headers: {Authorization: 'Bearer demo'}});
  assert.equal(get.status, 200);
  const state = await get.json();
  assert.ok(Array.isArray(state.files));
  const target = state.files.find(f => f.name.endsWith('.jpg') || f.name.endsWith('.mp4'));
  assert.ok(target, 'there is at least one photo or video to delete');
  const beforeCount = state.files.length;

  const del = await fetch(`${base}/files/${encodeURIComponent(target.name)}`, {
    method: 'DELETE', headers: {Authorization: 'Bearer demo'},
  });
  assert.equal(del.status, 200);
  const body = await del.json();
  assert.equal(body.deleted, target.name);

  const after = await fetch(base, {headers: {Authorization: 'Bearer demo'}});
  const afterState = await after.json();
  assert.equal(afterState.files.length, beforeCount - 1);
  assert.ok(!afterState.files.some(f => f.name === target.name));
});

test('the camera delete action and copy exist on the page', () => {
  const html = fs.readFileSync(path.join(__dirname, '..', 'app/src/main/assets/dashboard.html'), 'utf8');
  assert.match(html, /data-act="deleteCapture"/);
  assert.match(html, /async deleteCapture\(b\)/);
  assert.match(html, /camera\/files\/\$\{encodeURIComponent\(name\)\}/);
  assert.match(html, /danger.*data-act="deleteCapture"/);
});

test('the camera delete copy is translated in every catalogue', () => {
  const i18n = fs.readFileSync(path.join(__dirname, '..', 'app/src/main/assets/dashboard-i18n.js'), 'utf8');
  for (const key of ['camera.delete.title', 'camera.delete.text', 'camera.delete.confirm', 'camera.delete.done']) {
    assert.equal(i18n.split(`'${key}':`).length - 1, 3, `${key} must exist in en, ar and pt-BR`);
  }
});
