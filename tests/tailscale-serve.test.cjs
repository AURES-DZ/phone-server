// HTTPS on a ts.net name: Tailscale only serves 443/8443/10000, so the dashboard keeps 443,
// /mcp is mounted explicitly, AdGuard's UI gets 8443 and OpenCode 10000 when installed.
'use strict';
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const core = fs.readFileSync(path.join(__dirname, '..', 'app/src/main/java/dev/phoneserver/TailscaleServeCore.kt'), 'utf8');
const ts = fs.readFileSync(path.join(__dirname, '..', 'app/src/main/java/dev/phoneserver/Tailscale.kt'), 'utf8');

test('extraMounts always mounts /mcp on 443 at the dashboard port', () => {
  assert.match(core, /listOf\("--bg", "--yes", "--set-path=\/mcp", "http:\/\/127\.0\.0\.1:\$dashboardPort\/mcp"\)/);
});

test('AdGuard and OpenCode get 8443/10000 only when their install markers exist', () => {
  assert.match(core, /if \(adguardInstalled\) out \+= listOf\("--bg", "--yes", "--https=\$ADGUARD_HTTPS_PORT", ADGUARD_PORT\.toString\(\)\)/);
  assert.match(core, /if \(opencodeInstalled\) out \+= listOf\("--bg", "--yes", "--https=\$OPENCODE_HTTPS_PORT", OPENCODE_PORT\.toString\(\)\)/);
  assert.match(core, /const val ADGUARD_PORT = 3000/);
  assert.match(core, /const val OPENCODE_PORT = 4096/);
  assert.match(core, /const val ADGUARD_HTTPS_PORT = 8443/);
  assert.match(core, /const val OPENCODE_HTTPS_PORT = 10000/);
  assert.match(core, /val HTTPS_PORTS = listOf\(443, 8443, 10000\)/);
});

test('applyServe applies the extra mounts after the main serve/funnel and reports failures', () => {
  const serve = ts.slice(ts.indexOf('private fun applyServe()'));
  assert.match(serve, /File\(p\.root, "apps\/adguard"\)\.exists\(\)/);
  assert.match(serve, /File\(p\.root, "apps\/opencode"\)\.exists\(\)/);
  assert.match(serve, /TailscaleServeCore\.extraMounts\(c\.dashboardPort, adguardInstalled, opencodeInstalled\)/);
  assert.match(serve, /cli\(listOf\("serve"\) \+ args, 20\)/);
  assert.match(serve, /tailscale serve mount failed/);
  // Turning serve off still resets everything, extra mounts included.
  assert.match(serve, /else -> \{ cli\(listOf\("serve", "reset"\), 15\); return null \}/);
});
