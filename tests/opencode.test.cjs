'use strict';
// REQ-20261221-006/007: OpenCode must never open a silent session with zero/unknown models.
// The wrapper pins only providers with a key, defaults model/small/title to a working model,
// stores owner keys in CredentialVault, and verifies /api/provider + /api/model.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const {createMockServer} = require('./dashboard-mock/server.cjs');

const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');
const html = read('app/src/main/assets/dashboard.html');
const i18n = read('app/src/main/assets/dashboard-i18n.js');

test('OpenCode wrapper pins providers, default model and agents and verifies the live API', () => {
  const core = read('app/src/main/java/dev/phoneserver/OpenCodeCore.kt');
  for (const fn of ['fun buildConfig(', 'fun chooseDefaultModel(', 'fun configuredProviders(', 'fun verify('])
    assert.ok(core.includes(fn), `core has ${fn}`);
  assert.match(core, /enabled_providers/);
  assert.match(core, /small_model/);
  assert.match(core, /listOf\("build", "plan", "title", "summary"\)/);
  const wrapper = read('app/src/main/java/dev/phoneserver/OpenCode.kt');
  assert.match(wrapper, /\/api\/provider/, 'verifies /api/provider');
  assert.match(wrapper, /\/api\/model/, 'verifies /api/model');
  assert.match(wrapper, /CredentialVault\(ctx\)/, 'keys come from the encrypted vault');
  assert.match(wrapper, /encrypted vault and never shown in logs/);
  assert.match(wrapper, /needs-provider/);
  assert.match(wrapper, /Connect a provider/);
  assert.match(wrapper, /setReadable\(false, false\)/, 'key files are 0600');
  const dash = require('./helpers/dashboard-source.cjs');
  assert.match(dash, /seg == listOf\("opencode", "provider"\)/);
  assert.match(dash, /OpenCode\.blockedPage\(oc\)/, 'module open is gated on a verified provider/model');
});

test('OpenCode card shows Connect a provider and the setup form without leaking keys', () => {
  assert.match(html, /id="openCodeBox"/);
  assert.match(html, /function renderOpenCode\(s\)/);
  assert.match(html, /opencode\.needs/);
  assert.match(html, /data-act="openCodeSave"/);
  assert.match(html, /type="password"/);
  assert.match(html, /opencode\/provider/);
  for (const key of ['opencode.ready', 'opencode.needs', 'opencode.starting', 'opencode.errorState', 'opencode.provider',
    'opencode.apiKey', 'opencode.keyPlaceholder', 'opencode.save', 'opencode.saved', 'opencode.open', 'opencode.verify',
    'opencode.models', 'opencode.hint', 'opencode.keyMissing'])
    assert.equal(i18n.split(`'${key}'`).length - 1, 3, `${key} in en/ar/pt`);
});

test('OpenCode setup docs and guide step name the guarded Connect-a-provider path', () => {
  const guide = read('docs/guides/opencode.md');
  assert.match(guide, /AI → OpenCode/);
  assert.match(guide, /Connect a provider/);
  assert.match(guide, /CredentialVault/);
  assert.match(guide, /0600/);
  assert.match(guide, /\/api\/provider/);
  assert.match(guide, /\/api\/model/);
  assert.match(guide, /never returned or logged/);
  const step = [...i18n.matchAll(/'guide\.opencode\.step4\.text': '([^']*)'/g)].map(m => m[1]);
  assert.equal(step.length, 3, 'guide step 4 in en/ar/pt');
  assert.match(step[0], /Connect a provider/);
  assert.match(step[1], /ربط مزوّد/);
  assert.match(step[2], /Conectar um provedor/);
  for (const s of step) assert.match(s, /\/api\/provider/);
  assert.match(html, /Connect a provider and paste a provider key/);
  assert.match(html, /state === 'ready'/, 'the Open button is gated on the ready state');
});

test('mock OpenCode reports a verified provider and rejects an empty key', async t => {
  const server = createMockServer({log: () => {}});
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  t.after(() => { server.closeAllConnections(); server.close(); });
  const base = `http://127.0.0.1:${server.address().port}/api/opencode`;
  const h = {Authorization: 'Bearer demo', 'Content-Type': 'application/json'};
  const s = await (await fetch(base, {headers: h})).json();
  assert.equal(s.state, 'ready');
  assert.ok(s.providers.includes('tokenharbor'));
  assert.ok(s.models > 0);
  assert.equal(s.defaultModel, 'tokenharbor/deepseek-v4.1-flash:free');
  const bad = await fetch(base + '/provider', {method: 'POST', headers: h, body: JSON.stringify({provider: 'tokenharbor', apiKey: ''})});
  assert.equal(bad.status, 400);
  assert.match(await bad.text(), /Enter the provider API key/);
  const ok = await (await fetch(base + '/provider', {method: 'POST', headers: h, body: JSON.stringify({provider: 'openai', apiKey: 'sk-test-12345678'})})).json();
  assert.equal(ok.ok, true);
  assert.deepEqual(ok.providers, ['openai']);
});
