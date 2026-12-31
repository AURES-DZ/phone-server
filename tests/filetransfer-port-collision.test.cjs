'use strict';
// W4 files & data review: FileTransferCore.DEFAULT_WEBDAV_PORT was 8443, the same port as
// AdGuardTls.HTTPS_PORT (AdGuard Home HTTPS/DoH). The default WebDAV listener would collide
// with encrypted DNS, and RESERVED_PORTS did not list the module ports.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');

test('the file-transfer default WebDAV port does not collide with AdGuard HTTPS or the AI API', () => {
  const core = read('app/src/main/java/dev/phoneserver/FileTransferCore.kt');
  const defaultPort = Number((core.match(/const val DEFAULT_WEBDAV_PORT = (\d+)/) || [])[1]);
  const adguard = Number((read('app/src/main/java/dev/phoneserver/AdGuardTls.kt').match(/const val HTTPS_PORT = (\d+)/) || [])[1]);
  const ai = Number((read('app/src/main/java/dev/phoneserver/AiCore.kt').match(/const val PORT = (\d+)/) || [])[1]);
  assert.ok(defaultPort >= 1024);
  assert.equal(defaultPort, 8444);
  assert.notEqual(defaultPort, adguard, 'WebDAV default must not be AdGuard HTTPS');
  assert.notEqual(defaultPort, ai, 'WebDAV default must not be the AI API');
  assert.equal(adguard, 8443);

  const reserved = (core.match(/RESERVED_PORTS[^\n]*setOf\(([^)]*)\)/) || [])[1].split(',').map(x => Number(x.trim()));
  for (const p of [8443, 8090, 8091, 8446, 3000, 1053, 8854, 4096]) assert.ok(reserved.includes(p), `port ${p} reserved`);
  assert.ok(!reserved.includes(2121), 'the FTP default port 2121 must stay usable');
  assert.ok(!reserved.includes(defaultPort), 'the WebDAV default must stay usable');
});
