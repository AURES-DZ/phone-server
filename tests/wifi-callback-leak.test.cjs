'use strict';
// W1 core-infra review: ServerService.launch() runs on every service restart. It used to
// register a fresh ConnectivityManager callback each time, leaking every old one and firing
// duplicate update checks. The callback is now registered once and unregistered in onDestroy.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');

test('the Wi-Fi update callback is registered once and unregistered with the service', () => {
  const src = read('app/src/main/java/dev/phoneserver/ServerService.kt');
  assert.match(src, /private var wifiCallback: ConnectivityManager\.NetworkCallback\? = null/);
  assert.match(src, /private fun watchWifiForUpdates\(\) \{\s*\n\s*if \(wifiCallback != null\) return/, 'guard against a second registration');
  assert.match(src, /wifiCallback = cb\s*\n\s*runCatching \{ cm\.registerDefaultNetworkCallback\(cb\) \}/);
  assert.match(src, /private fun stopWatchingWifi\(\)/);
  assert.match(src, /unregisterNetworkCallback\(cb\)/);
  assert.match(src, /stopWatchingWifi\(\)\s*\n\s*active = false/, 'onDestroy calls stopWatchingWifi');
  const regs = src.match(/registerDefaultNetworkCallback\(/g) || [];
  assert.equal(regs.length, 1, 'exactly one registration site');
});
