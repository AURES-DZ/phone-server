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
  const wrapper = read('app/src/main/java/dev/phoneserver/OpenCode.kt');
  for (const fn of ['fun buildConfig(', 'fun chooseDefaultModel(', 'fun configuredProviders(', 'fun verify(', 'fun testProvider(', 'fun catalogJson('])
    assert.ok(core.includes(fn) || wrapper.includes(fn), `core/wrapper has ${fn}`);
  assert.match(core, /enabled_providers/);
  assert.match(core, /small_model/);
  assert.match(core, /listOf\("build", "plan", "title", "summary"\)/);
  assert.match(wrapper, /\/api\/provider/, 'verifies /api/provider');
  assert.match(wrapper, /\/api\/model/, 'verifies /api/model');
  assert.match(wrapper, /fetchProviders\(pass: String\): JSONObject\? = localGet\("\/provider", pass\) \?: localGet\("\/api\/provider", pass\)/,
    'the legacy /provider catalog is read first');
  assert.match(core, /fun parseLiveCatalog\(/, 'both catalog shapes are reconciled in one pure parser');
  assert.match(wrapper, /CredentialVault\(ctx\)/, 'keys come from the encrypted vault');
  assert.match(wrapper, /encrypted vault and never shown in logs/);
  assert.match(wrapper, /needs-provider/);
  assert.match(wrapper, /Connect a provider/);
  assert.match(wrapper, /setReadable\(false, false\)/, 'key files are 0600');
  const dash = require('./helpers/dashboard-source.cjs');
  assert.match(dash, /seg == listOf\("opencode", "provider"\)/);
  assert.match(dash, /OpenCode\.blockedPage\(oc\)/, 'module open is gated on a verified provider/model');
});

test('OpenCode writes relative key refs and exposes the full provider catalog', () => {  const core = read('app/src/main/java/dev/phoneserver/OpenCodeCore.kt');
  const wrapper = read('app/src/main/java/dev/phoneserver/OpenCode.kt');
  assert.match(core, /fun keyRef\(path: String\): String = path\.trim\(\)\.substringAfterLast\('\/'\)/);
  assert.match(core, /\{file:\$\{keyRef\(c\.keyFile\)\}\}/, 'buildConfig writes a relative basename');
  assert.doesNotMatch(core, /\{file:\$\{c\.keyFile\}\}/, 'no absolute key path can be written');
  assert.match(wrapper, /keyFileFor = \{ id -> "\$id\.key" \}/, 'vault keys are referenced relative to config dir');
  for (const id of ['tokenharbor', 'openai', 'anthropic', 'gemini', 'openrouter', 'groq', 'mistral', 'xai',
    'deepseek', 'nvidia', 'together', 'fireworks', 'ollama', 'custom']) {
    assert.match(core, new RegExp(`"${id}" to ProviderSpec\\(`), `catalog has ${id}`);
  }
  assert.match(core, /https:\/\/api\.openai\.com\/v1/);
  assert.match(core, /https:\/\/api\.anthropic\.com\/v1/);
  assert.match(core, /https:\/\/generativelanguage\.googleapis\.com\/v1beta/);
  assert.match(core, /http:\/\/127\.0\.0\.1:11434\/v1/);
  assert.match(wrapper, /fun testProvider\(/);
  assert.match(wrapper, /\/models/);
  assert.match(wrapper, /\/chat\/completions/);
  assert.match(wrapper, /state", "stopped"/);
  assert.match(wrapper, /state", "config-error"/);
  assert.match(wrapper, /fun start\(/);
  assert.match(wrapper, /setProviderEnabled/);
  assert.match(core, /fun buildConfig\(/);
});

test('OpenCode default selection is live-driven and self-healing, never pinned to one model', () => {
  const core = read('app/src/main/java/dev/phoneserver/OpenCodeCore.kt');
  const wrapper = read('app/src/main/java/dev/phoneserver/OpenCode.kt');
  assert.doesNotMatch(core, /preferred = listOf\("tokenharbor\//, 'no hardcoded preferred model ids');
  assert.match(core, /fun normalizeModel\(/);
  assert.match(core, /fun matchModel\(/);
  assert.match(core, /liveModels: List<String> = emptyList\(\)/);
  assert.match(core, /no longer offered/);
  assert.match(core, /warning = warning/);
  assert.match(wrapper, /st\.warning/, 'the self-heal warning reaches the dashboard');
  assert.match(wrapper, /fun setDefaultModel\(/, 'any live model can become the default');
  assert.match(wrapper, /matchModel\(defaultModel\.trim\(\)\.removePrefix/, 'test/save accept any discovered id');
  const dash = require('./helpers/dashboard-source.cjs');
  assert.match(dash, /seg == listOf\("opencode", "default"\)/, 'the default/repair route exists');
});

test('model selection reads the cached live catalog before writing config', () => {
  const wrapper = read('app/src/main/java/dev/phoneserver/OpenCode.kt');
  assert.match(wrapper, /private fun lastLiveModels\(ctx: Context\)/);
  assert.match(wrapper, /liveModels: List<String> = lastLiveModels\(ctx\)/, 'selection is live-driven by default');
  assert.match(wrapper, /val allowed = if \(configured\.isEmpty\(\)\) liveModels/, 'only saved providers are selectable');
  const status = wrapper.slice(wrapper.indexOf('fun status('), wrapper.indexOf('private fun headers('));
  assert.ok(status.indexOf('fetchProviders(earlyPass!!)') < status.indexOf('syncConfig('), 'read live before writing');
  assert.match(status, /syncConfig\(ctx, paths, cfg, earlyLive\)/, 'the fresh catalog reaches selection');
  assert.ok(status.indexOf('rememberLiveModels\(ctx, earlyLoaded\)') > status.indexOf('syncConfig('), 'only saved providers are remembered');
  assert.ok(status.indexOf('modelsFrom\(configured') > status.indexOf('syncConfig('), 'the remembered list is filtered by configured providers');
  assert.ok(status.indexOf('providers = liveProviders ?: fetchProviders(pass)') > status.indexOf('syncConfig('), 'the early read is reused after the write');
});

test('OpenCode card shows Connect a provider and the setup form without leaking keys', () => {
  assert.match(html, /id="openCodeBox"/);
  assert.match(html, /function renderOpenCode\(s\)/);
  assert.match(html, /opencode\.state\./);
  assert.match(html, /data-act="openCodeSave"/);
  assert.match(html, /type="password"/);
  assert.match(html, /opencode\/provider/);
  for (const key of ['opencode.ready', 'opencode.needs', 'opencode.starting', 'opencode.errorState', 'opencode.provider',
    'opencode.apiKey', 'opencode.keyPlaceholder', 'opencode.save', 'opencode.saved', 'opencode.open', 'opencode.verify',
    'opencode.models', 'opencode.hint', 'opencode.keyMissing', 'opencode.test', 'opencode.testOk', 'opencode.testFailed',
    'opencode.baseUrl', 'opencode.modelDefault', 'opencode.modelTitle', 'opencode.modelSmall', 'opencode.start',
    'opencode.providersSaved', 'opencode.enable', 'opencode.disable', 'opencode.state.stopped', 'opencode.state.config-error'])
    assert.equal(i18n.split(`'${key}'`).length - 1, 3, `${key} in en/ar/pt`);
  assert.match(html, /data-act="openCodeTest"/);
  assert.match(html, /data-act="openCodeStart"/);
  assert.match(html, /data-act="openCodeToggle"/);
  assert.match(html, /api\('opencode\/test'/);
  assert.match(html, /id="ocModelSearch"/, 'the model picker is searchable');
  assert.match(html, /id="ocModelPick"/, 'the model picker lists all providers');
  assert.match(html, /<optgroup label=/, 'models are grouped by provider');
  assert.match(html, /s\.warning/, 'the self-heal warning is shown honestly');
  assert.match(html, /s\.providerStates/, 'per-provider loaded/no-models/not-loaded states are shown');
  for (const key of ['opencode.providersLive', 'opencode.pstate.loaded', 'opencode.pstate.no-models', 'opencode.pstate.not-loaded', 'opencode.retry'])
    assert.equal(i18n.split(`'${key}'`).length - 1, 3, `${key} in en/ar/pt`);
  assert.match(html, /data-act="openCodeRepair"/);
  assert.match(html, /api\('opencode\/default'/);
  for (const key of ['opencode.modelsListed', 'opencode.allModels', 'opencode.searchModels', 'opencode.allProviders', 'opencode.repair', 'opencode.useDefault', 'opencode.repaired'])
    assert.equal(i18n.split(`'${key}'`).length - 1, 3, `${key} in en/ar/pt`);
  assert.match(html, /class="oc-agent"/, 'per-agent model slots are editable');
  assert.match(html, /data-act="openCodeAgents"/);
  assert.match(html, /data-act="openCodeSession"/);
  assert.match(html, /data-act="openCodeFallbackAdd"/);
  assert.match(html, /data-act="openCodePreference"/);
  assert.match(html, /api\('opencode\/settings'/);
  assert.match(html, /s\.fallbackChain/, 'the fallback chain is shown');
  assert.match(html, /s\.agents/, 'the saved agent slots are shown');
  for (const key of ['opencode.agents', 'opencode.session', 'opencode.fallback', 'opencode.preference', 'opencode.pref.local', 'opencode.live', 'opencode.offline'])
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
  assert.match(guide, /\/provider\b/, 'the legacy catalog OpenCode 1.19 answers is documented');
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
  const test = await (await fetch(base + '/test', {method: 'POST', headers: h, body: JSON.stringify({provider: 'openai', apiKey: 'sk-test-12345678'})})).json();
  assert.equal(test.ok, true);
  assert.equal(test.provider, 'openai');
  assert.ok(test.modelCount > 0);
  const blocked = await fetch(base + '/provider', {method: 'POST', headers: h, body: JSON.stringify({provider: 'openai', apiKey: 'sk-test-12345678'})});
  assert.equal(blocked.status, 400);
  assert.match(await blocked.text(), /Run Test connection first/);
  const ok = await (await fetch(base + '/provider', {method: 'POST', headers: h, body: JSON.stringify({provider: 'openai', apiKey: 'sk-test-12345678', verified: true, defaultModel: 'gpt-4o-mini'})})).json();
  assert.equal(ok.ok, true);
  assert.deepEqual(ok.providers, ['openai']);
  assert.ok(ok.availableModels.includes('openai/gpt-4o-mini'));
  const started = await (await fetch(base + '/start', {method: 'POST', headers: h, body: JSON.stringify({})})).json();
  assert.equal(started.state, 'ready');
  const toggled = await (await fetch(base + '/providers', {method: 'POST', headers: h, body: JSON.stringify({provider: 'openai', enabled: false})})).json();
  assert.equal(toggled.ok, true);
  // A stale saved default is repaired with an honest warning, and any live model can be set.
  const stale = await (await fetch(base + '/check', {method: 'POST', headers: h, body: JSON.stringify({stale: true})})).json();
  assert.equal(stale.state, 'ready');
  assert.match(stale.warning, /no longer offered/);
  const picked = await (await fetch(base + '/default', {method: 'POST', headers: h, body: JSON.stringify({model: stale.availableModels[0]})})).json();
  assert.equal(picked.ok, true);
  assert.equal(picked.defaultModel, stale.availableModels[0]);
  const refused = await fetch(base + '/default', {method: 'POST', headers: h, body: JSON.stringify({model: 'nope/none'})});
  assert.equal(refused.status, 400);
  // Per-session switch, agent slots, fallback chain and local/cloud preference round-trip.
  const session = await (await fetch(base + '/settings', {method: 'POST', headers: h, body: JSON.stringify({session: 'work', model: 'openai/gpt-4o'})})).json();
  assert.equal(session.ok, true);
  assert.equal(session.sessions.work, 'openai/gpt-4o');
  const agents = await (await fetch(base + '/settings', {method: 'POST', headers: h, body: JSON.stringify({agents: {build: 'openai/gpt-4o'}})})).json();
  assert.equal(agents.agents.build, 'openai/gpt-4o');
  const fb = await (await fetch(base + '/settings', {method: 'POST', headers: h, body: JSON.stringify({fallback: ['openai/gpt-4o', 'nope/x']})})).json();
  assert.deepEqual(fb.fallbackChain, ['openai/gpt-4o', 'nope/x']);
  assert.deepEqual(fb.fallbackAttempts.map(a => a.live), [true, false]);
  const pref = await (await fetch(base + '/settings', {method: 'POST', headers: h, body: JSON.stringify({preference: 'local'})})).json();
  assert.equal(pref.preference, 'local');
});
