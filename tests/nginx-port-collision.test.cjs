'use strict';
// W3 networking review: NginxProxyCore.DEFAULT_PORT was 8090, the AI module's API port
// (AiCore.PORT). Turning the proxy on with default settings would collide with the AI API.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');

test('the nginx proxy default port does not collide with the AI API or another service port', () => {
  const core = read('app/src/main/java/dev/phoneserver/NginxProxyCore.kt');
  const aiCore = read('app/src/main/java/dev/phoneserver/AiCore.kt');
  const defaultPort = Number((core.match(/const val DEFAULT_PORT = (\d+)/) || [])[1]);
  const aiPort = Number((aiCore.match(/const val PORT = (\d+)/) || [])[1]);
  assert.ok(defaultPort >= 1024, 'unprivileged default');
  assert.notEqual(defaultPort, aiPort, 'proxy default port must not be the AI API port');
  assert.equal(defaultPort, 8089);
  assert.equal(aiPort, 8090);

  const reserved = (core.match(/RESERVED_PORTS[^\n]*setOf\(([^)]*)\)/) || [])[1].split(',').map(x => Number(x.trim()));
  for (const p of [8090, 8091, 8446]) assert.ok(reserved.includes(p), `port ${p} reserved`);

  const dashboard = read('app/src/main/assets/dashboard.html');
  assert.match(dashboard, /function NginxProxyDefaultPort\(\) \{ return 8089; \}/);
  assert.ok(!/NginxProxyDefaultPort\(\) \{ return 8090; \}/.test(dashboard));
});
