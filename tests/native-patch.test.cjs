// Guards the per-client DNS feature: if a future upstream merge or build drops the native
// patch, the env that uses it, or ships an unpatched tailscaled, this fails loudly.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const root = path.join(__dirname, '..');
const read = f => fs.readFileSync(path.join(root, f), 'utf8');

test('the tailscale netstack patch still maps DNS to the local port', () => {
  const patch = read('native/patches/tailscale-local-port-map.patch');
  assert.match(patch, /TS_LOCAL_PORT_MAP/);
  assert.match(patch, /netstack/);
  // The build script must actually apply it.
  assert.match(read('native/build.sh'), /tailscale-local-port-map/);
  assert.match(read('native/build.sh'), /TAILSCALE_VERSION/);
});

test('the app passes TS_LOCAL_PORT_MAP and uses AdGuard on 1053', () => {
  const tailscale = read('app/src/main/java/dev/phoneserver/Tailscale.kt');
  assert.match(tailscale, /const val DNS_PORT = 1053/);
  assert.match(tailscale, /"TS_LOCAL_PORT_MAP" to "53=\$dnsProxyPort"/);
  // The supervisor has to hand the env to the process.
  assert.match(read('app/src/main/java/dev/phoneserver/Services.kt'), /val env: Map<String, String>/);
});

test('the shipped tailscaled binary carries the patch marker', (t) => {
  const lib = path.join(root, 'app/src/main/jniLibs/arm64-v8a/libtailscaled.so');
  // A fresh checkout has no built binary (the release/APK workflows build it); only check it when present.
  if (!fs.existsSync(lib)) { t.skip('no built libtailscaled.so in this checkout'); return; }
  const bytes = fs.readFileSync(lib);
  assert.ok(bytes.includes(Buffer.from('TS_LOCAL_PORT_MAP')), 'libtailscaled.so was built without the local-port-map patch');
});