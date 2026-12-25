'use strict';
// REQ-20261223-116 (STEP 3): app-facing AI model/provider lists prune paid/unusable choices
// and sort free-first by strength using the GAPGS FREE_MODEL_ROUTES.md order, never silently
// defaulting to a paid model. Paid choices are hidden or clearly separated and labelled.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const {createMockServer} = require('./dashboard-mock/server.cjs');

const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');
const routesDoc = read('docs/FREE-MODEL-ROUTES.md'); // in-repo snapshot of the adopted GAPGS route order
const core = read('app/src/main/java/dev/phoneserver/AiModelsCore.kt');
const aiCore = read('app/src/main/java/dev/phoneserver/AiCore.kt');
const ai = read('app/src/main/java/dev/phoneserver/Ai.kt');
const openCore = read('app/src/main/java/dev/phoneserver/OpenCodeCore.kt');
const html = read('app/src/main/assets/dashboard.html');
const i18n = read('app/src/main/assets/dashboard-i18n.js');
const fixtures = read('tests/dashboard-mock/fixtures.cjs');
const extras = read('tests/dashboard-mock/extras.cjs');

const FREE_ROUTES = [
  'nvidia/nvidia/nemotron-3.5-super-vl-120b-a12b',
  'opencode/deepseek-v4.1-flash-free',
  'tokenharbor/deepseek-v4.1-flash:free',
  'opencode/muse-ember-1.1-free',
  'opencode/nemotron-3.5-super-vl-free',
  'nvidia/nvidia/nemotron-3-nano-omni-30b-a3b-reasoning',
  'nvidia2/nvidia/nemotron-3-nano-omni-30b-a3b-reasoning',
  'opencode/nemotron-3.5-lightning-free',
  'opencode/mimo-v2.6-flash-free',
  'opencode/flint-v1.1-free',
  'opencode/iceman-free',
  'opencode/hy4-flash-free',
  'opencode/big-pickle',
  'nvidia3/nvidia/nemotron-3-nano-omni-30b-a3b-reasoning',
];

test('AiModelsCore pins the GAPGS FREE_MODEL_ROUTES order and classifies free vs paid', () => {
  const start = core.indexOf('val FREE_ROUTES');
  assert.ok(start > 0, 'AiModelsCore has FREE_ROUTES');
  const block = core.slice(start, core.indexOf(')', start) + 1);
  const listed = [...block.matchAll(/"([^"]+)"/g)].map(m => m[1]);
  assert.deepEqual(listed, FREE_ROUTES);
  // Every adopted route appears in the doc in the same order.
  let at = -1;
  for (const r of FREE_ROUTES) {
    const i = routesDoc.indexOf('`' + r + '`');
    assert.ok(i > at, `${r} follows the doc order`);
    at = i;
  }
  for (const fn of ['fun isFreeModel(', 'fun sortRefs(', 'fun defaultRef(', 'fun rank('])
    assert.ok(core.includes(fn), `AiModelsCore has ${fn}`);
  assert.match(core, /fun defaultRef\([^)]*\): String\? = sortRefs\(refs\)\.firstOrNull \{ isFreeRef\(it\) \} \?: refs\.firstOrNull\(\)/);
  assert.match(core, /:free/);
  assert.match(core, /PAID_PROVIDERS/);
  assert.match(core, /FREE_TIER_PROVIDERS/);
});

test('Phone Server AI offers only free/free-tier provider presets, strength-ordered', () => {
  const block = aiCore.slice(aiCore.indexOf('val PRESETS'), aiCore.indexOf('fun preset('));
  const ids = [...block.matchAll(/AiPreset\("([^"]+)"/g)].map(m => m[1]);
  for (const paid of ['openai', 'deepseek', 'xai', 'together', 'fireworks', 'anthropic'])
    assert.ok(!ids.includes(paid), `${paid} is not offered as a preset`);
  assert.deepEqual(ids.slice(0, 2), ['nvidia', 'tokenharbor'], 'GAPGS-proven free routes come first');
  assert.ok(ids.includes('gemini') && ids.includes('groq') && ids.includes('mistral') && ids.includes('openrouter'));
  assert.ok(ids.includes('ollama') && ids.includes('lmstudio') && ids.includes('custom'));
  assert.match(block, /AiPreset\("tokenharbor"[^\n]*tokenharbor\.ai\/v1/);
  assert.doesNotMatch(block, /GPT and reasoning models/, 'paid OpenAI copy is gone from the offered list');
  // Local/free providers follow the proven free routes, before the free-tier clouds.
  assert.ok(ids.indexOf('nvidia') < ids.indexOf('tokenharbor'));
  assert.ok(ids.indexOf('tokenharbor') < ids.indexOf('gemini'));
  assert.match(aiCore, /fun preset\(id: String\): AiPreset\? = PRESETS\.firstOrNull/);
});

test('AI models JSON is free-first by strength, carries free/paid flags and never defaults paid', () => {
  assert.match(ai, /AiModelsCore/);
  const models = ai.slice(ai.indexOf('fun models()'), ai.indexOf('// --- chat'));
  assert.match(models, /"free"/);
  assert.match(models, /"paid"/);
  assert.match(models, /sort|sorted/i);
  assert.match(models, /AiModelsCore\.isFreeModel\(/);
  assert.match(models, /AiModelsCore\.rank\(/);
  assert.match(ai, /\.put\("providerPresets", JSONArray\(\)\.apply \{ AiCore\.PRESETS\.forEach \{ put\(it\.json\(\)\) \} \}\)/);
});

test('OpenCode catalog marks paid providers, orders free first, and prefers a free default', () => {
  assert.match(openCore, /AiModelsCore/);
  const spec = openCore.slice(openCore.indexOf('data class ProviderSpec'), openCore.indexOf('val DEFAULT_SPECS'));
  assert.match(spec, /val paid: Boolean = false/);
  const block = openCore.slice(openCore.indexOf('val DEFAULT_SPECS'), openCore.indexOf('/** A configured provider entry'));
  const ids = [...block.matchAll(/"([a-z]+)" to ProviderSpec\("/g)].map(m => m[1]);
  assert.equal(ids.length, 14);
  // Free providers come before paid ones; the paid group is at the end.
  const paidIds = ['openai', 'anthropic', 'deepseek', 'xai', 'together', 'fireworks'];
  const freeIds = ids.filter(id => !paidIds.includes(id));
  assert.deepEqual(ids.slice(0, freeIds.length), freeIds, 'all free providers precede paid ones');
  assert.deepEqual(ids.slice(freeIds.length).sort(), [...paidIds].sort());
  for (const id of paidIds)
    assert.match(block, new RegExp(`"${id}" to ProviderSpec\\([\\s\\S]*?paid = true`), `${id} is marked paid`);
  assert.match(openCore, /\.put\("paid", s\.paid\)/);
  assert.match(openCore, /catalog\.models\.map \{ "\$\{it\.providerId\}\/\$\{it\.id\}" \}/);
  // verify() uses free-first sorting and chooseDefaultModel prefers free models.
  assert.match(openCore, /AiModelsCore\.sortRefs/);
  const choose = openCore.slice(openCore.indexOf('fun chooseDefaultModel'), openCore.indexOf('private val LOCAL_PROVIDERS'));
  assert.match(choose, /AiModelsCore\.defaultRef|AiModelsCore\.sortRefs/);
  assert.match(choose, /isFreeModel|isFreeRef|free/i);
});

test('dashboard labels and sorts free/paid models and hides paid providers from the default list', () => {
  const picker = html.slice(html.indexOf('function aiModelOptions()'), html.indexOf('function aiWhere()'));
  assert.match(picker, /m\.free/);
  assert.match(picker, /ai\.freeTag|ai\.paidTag/);
  assert.match(picker, /models\.find\(m => m\.free\)|firstFree|defaultRef/);
  // Saved choice preserved; otherwise a free model is picked before any paid one.
  assert.ok(picker.indexOf('models.find(m => m.free)') > 0);
  const cloud = html.slice(html.indexOf('function renderAiCloud(s)'), html.indexOf("$('#aiRunForm').onchange"));
  assert.match(cloud, /m\.free/);
  assert.match(cloud, /ai\.paidTag|ai\.freeTag/);
  const chain = html.slice(html.indexOf('function drawAiChain()'), html.indexOf('function aiChainMove('));
  assert.match(chain, /m\.free/);
  assert.match(chain, /ai\.paidTag|ai\.freeTag/);
  // Provider presets come sorted from the server; paid is labelled if ever present.
  assert.match(cloud, /providerPresets/);
  // OpenCode setup: paid providers are separated/hidden, paid models labelled.
  const oc = html.slice(html.indexOf('function renderOpenCode(s)'), html.indexOf('function renderAiUsage('));
  assert.match(oc, /c\.paid/);
  assert.match(oc, /ocPaidGroup|paidCatalog|freeCatalog/);
  assert.match(oc, /opencode\.paidTag|opencode\.paidHidden/);
  for (const key of ['ai.freeTag', 'ai.paidTag', 'ai.paidOnlyHint', 'opencode.paidTag', 'opencode.paidHidden'])
    assert.equal(i18n.split(`'${key}'`).length - 1, 3, `${key} in en/ar/pt-BR`);
});

test('mock parity mirrors free presets and free-first model sorting', async t => {
  const presets = fixtures.slice(fixtures.indexOf('const PROVIDER_PRESETS'), fixtures.indexOf('// ---- Files'));
  for (const paid of ['openai', 'deepseek', 'xai', 'together', 'fireworks'])
    assert.doesNotMatch(presets, new RegExp(`id: '${paid}'`), `${paid} removed from mock presets`);
  assert.match(presets, /id: 'nvidia'/);
  assert.match(presets, /id: 'tokenharbor'/);
  assert.ok(presets.indexOf("id: 'nvidia'") < presets.indexOf("id: 'tokenharbor'"));
  const fn = fixtures.slice(fixtures.indexOf('function aiModels(p)'), fixtures.indexOf('function aiJson(p)'));
  assert.match(fn, /free/);
  assert.match(fn, /paid/);
  assert.match(fn, /sort/);
  assert.match(extras, /paid:\s*true/);
  const server = createMockServer({log: () => {}});
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  t.after(() => { server.closeAllConnections(); server.close(); });
  const base = `http://127.0.0.1:${server.address().port}/api`;
  const h = {Authorization: 'Bearer demo'};
  const aiData = await (await fetch(base + '/ai', {headers: h})).json();
  const presetIds = aiData.providerPresets.map(p => p.id);
  assert.deepEqual(presetIds.slice(0, 2), ['nvidia', 'tokenharbor']);
  for (const paid of ['openai', 'deepseek', 'xai', 'together', 'fireworks']) assert.ok(!presetIds.includes(paid));
  assert.ok(aiData.models.every(m => typeof m.free === 'boolean'));
  const firstPaid = aiData.models.findIndex(m => !m.free);
  const lastFree = aiData.models.map(m => m.free).lastIndexOf(true);
  assert.ok(firstPaid === -1 || firstPaid > lastFree, 'free models precede paid models');
  if (aiData.models.some(m => m.free)) assert.equal(aiData.models[0].free, true, 'first model is free');
  const oc = await (await fetch(base + '/opencode', {headers: h})).json();
  assert.ok(oc.catalog.some(c => c.paid === true), 'OpenCode catalog marks paid providers');
  const firstOcPaid = oc.catalog.findIndex(c => c.paid);
  const lastOcFree = oc.catalog.map(c => !c.paid).lastIndexOf(true);
  assert.ok(firstOcPaid > lastOcFree, 'free providers precede paid providers');
  assert.ok(oc.availableModels.every((m, i, a) => i === 0 || a[i - 1] !== m));
});
