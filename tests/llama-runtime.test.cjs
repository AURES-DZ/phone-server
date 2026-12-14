// Guards the on-phone AI runtime wiring. The local model feature only works when the APK carries
// assets/llama-runtime.json AND the matching llama-runtime-<abi>.tar.gz is attached to the same
// version's GitHub release. That manifest is produced by native/build-llama.sh during a release
// build, so it is not committed; these checks make sure the build that ships it is intact.
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('fs');
const path = require('path');

const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');
const repoOf = s => { const m = s.match(/const val REPO\s*=\s*"([^"]+)"/); return m && m[1]; };

test('the local AI runtime downloads from the same repo the updater uses', () => {
  const updater = read('app/src/main/java/dev/phoneserver/Updater.kt');
  const llama = read('app/src/main/java/dev/phoneserver/LlamaRuntime.kt');
  const want = repoOf(updater);
  assert.ok(want, 'Updater.REPO must be set');
  assert.equal(repoOf(llama), want,
    'LlamaRuntime.REPO must match Updater.REPO or the runtime is fetched from the wrong releases');
});

test('the release workflow builds and ships the on-phone AI runtime', () => {
  const wf = read('.github/workflows/release.yml');
  assert.match(wf, /native\/build-llama\.sh/, 'release.yml must run native/build-llama.sh');
  assert.match(wf, /llama-runtime-\*\.tar\.gz/, 'release.yml must upload the llama runtime tarball');
});

test('a bundled runtime manifest lists arm64-v8a with a file and a sha256', () => {
  const p = path.join(root, 'app/src/main/assets/llama-runtime.json');
  if (!fs.existsSync(p)) return; // generated only during a release build
  const m = JSON.parse(fs.readFileSync(p, 'utf8'));
  const a = m.abis && m.abis['arm64-v8a'];
  assert.ok(a, 'arm64-v8a entry in llama-runtime.json');
  assert.match(a.file, /llama-runtime-arm64-v8a\.tar\.gz/);
  assert.match(a.sha256, /^[0-9a-f]{64}$/);
  assert.ok(a.bytes > 0, 'the bundle size is recorded');
});