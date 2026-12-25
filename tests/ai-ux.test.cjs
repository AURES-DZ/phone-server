'use strict';
// AIUX-R1 (REQ-20261222-012): the AI section must be simple and honest - Phone Server AI and
// OpenCode are separate systems, advanced routing is behind a disclosure, and passing a model
// to OpenCode is a real route call that reports the server's answer (never a fake "saved").
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');
const html = read('app/src/main/assets/dashboard.html');
const i18n = read('app/src/main/assets/dashboard-i18n.js');

test('the AI page separates Phone Server AI from OpenCode and links both cards', () => {
  assert.match(html, /class="grid ai-systems"/);
  assert.match(html, /data-i18n="ai\.sys\.psText"/);
  assert.match(html, /data-i18n="ai\.sys\.ocText"/);
  assert.match(html, /data-act="aiGoProviders"/);
  assert.match(html, /data-act="aiGoOpenCode"/);
  assert.match(html, /aiGoProviders: \(\) => \{ location\.hash = '#ai\/providers'; \}/);
  assert.match(html, /aiGoOpenCode: \(\) => \{ \$\('#openCodeBox'\)\?\.scrollIntoView/);
  // The OpenCode card links back to the Phone Server AI card.
  const oc = html.slice(html.indexOf('function renderOpenCode(s)'), html.indexOf('function renderAiUsage'));
  assert.match(oc, /data-act="aiGoProviders"/);
  assert.match(oc, /ai\.sys\.separate/);
});

test('the AI page chrome and tab strip are in the catalogue, not English literals', () => {
  for (const key of ['ai.tabsLabel', 'ai.tab.chat', 'ai.tab.models', 'ai.tab.providers', 'ai.tab.ondevice', 'ai.tab.automation', 'ai.tab.usage', 'ai.title', 'ai.sub'])
    assert.equal(i18n.split(`'${key}'`).length - 1, 3, `${key} in en/ar/pt`);
  assert.match(html, /data-i18n-aria-label="ai\.tabsLabel"/);
  for (const tab of ['chat', 'models', 'providers', 'ondevice', 'automation', 'usage'])
    assert.match(html, new RegExp(`data-ai-tab="${tab}"[^>]*data-i18n="ai\\.tab\\.${tab}"`));
});

test('advanced AI settings are behind disclosures while every control stays in the DOM', () => {
  assert.match(html, /<summary style="cursor:pointer;font-weight:600" data-i18n="ai\.advanced">/);
  assert.match(html, /id="aiChainTask"/, 'the routing chain is still present');
  assert.match(html, /id="aiChainAdd"/);
  assert.match(html, /id="aiChainList"/);
  assert.match(html, /opencode\.advanced/);
  assert.match(html, /id="ocModelSearch"/, 'the advanced OpenCode picker is still present');
  assert.match(html, /data-act="openCodeSession"/);
  assert.match(html, /data-act="openCodePreference"/);
});

test('passing the selected AI model to OpenCode calls the real route and reports refusal', async () => {
  const start = html.indexOf('  async aiModelToOpenCode() {');
  assert.ok(start > 0, 'the action exists');
  const fn = html.slice(start, html.indexOf('\n  },', start) + 4);
  const run = async apiImpl => {
    const calls = [], toasts = [];
    const ctx = vm.createContext({
      $: () => ({value: 'openai/gpt-4o-mini'}),
      api: async (route, options) => { calls.push({route, options}); return apiImpl(route, options); },
      renderOpenCode: () => {},
      toast: (message, bad) => toasts.push({message, bad}),
      tx: (k, fallback) => fallback,
    });
    vm.runInContext(`const ACT = {${fn}};`, ctx);
    await vm.runInContext('ACT.aiModelToOpenCode()', ctx);
    return {calls, toasts};
  };
  const ok = await run(async () => ({defaultModel: 'openai/gpt-4o-mini'}));
  assert.equal(ok.calls[0].route, 'opencode/default');
  assert.deepEqual(JSON.parse(JSON.stringify(ok.calls[0].options.body)), {model: 'openai/gpt-4o-mini'});
  assert.equal(ok.toasts[0].bad, undefined);
  const refused = await run(async () => { throw new Error("That model's provider is not saved"); });
  assert.match(refused.toasts[0].message, /OpenCode did not accept it/);
  assert.match(refused.toasts[0].message, /provider is not saved/);
  assert.equal(refused.toasts[0].bad, true);
});

test('the new AI labels exist in EN, AR and PT-BR', () => {
  for (const key of ['ai.sys.ps', 'ai.sys.psText', 'ai.sys.psLink', 'ai.sys.oc', 'ai.sys.ocText', 'ai.sys.ocLink',
    'ai.sys.separate', 'ai.advanced', 'ai.useInOpenCode', 'ai.chooseModelFirst', 'ai.sentToOpenCode',
    'ai.openCodeRefused', 'opencode.advanced'])
    assert.equal(i18n.split(`'${key}'`).length - 1, 3, `${key} in en/ar/pt-BR`);
});

test('Arabic RTL: chat controls are translated and a primary button never wraps to two lines', () => {
  for (const key of ['ai.send', 'ai.stop', 'ai.chatEmpty', 'ai.filterModels', 'ai.askPlaceholder',
    'ai.modelLabel', 'ai.messageLabel', 'ai.deleteChat', 'ai.askTheAi'])
    assert.equal(i18n.split(`'${key}'`).length - 1, 3, `${key} in en/ar/pt`);
  // The Arabic catalogue carries real translations, not the English fallback.
  assert.match(i18n, /'ai\.send': 'إرسال'/);
  assert.match(i18n, /'ai\.stop': 'إيقاف'/);
  assert.match(i18n, /'ai\.filterModels': 'تصفية النماذج…'/);
  assert.match(i18n, /'ai\.askPlaceholder': 'اسأل أي شيء…'/);
  assert.match(i18n, /'ai\.chatEmpty': 'اختر نموذجًا/);
  // No bare English literal is left in the chat chrome or the empty state.
  assert.doesNotMatch(html, /placeholder="Filter models…"/);
  assert.doesNotMatch(html, /placeholder="Ask anything…"/);
  assert.doesNotMatch(html, /<div>Pick a model and ask something/);
  for (const call of ["tx('ai.chatEmpty'", "tx('ai.send', 'Send')", "tx('ai.stop', 'Stop')"])
    assert.ok(html.includes(call), `${call} is translated`);
  // Latin model ids render LTR and the full value is available on hover.
  assert.match(html, /id="aiModel"[^>]*dir="ltr"/);
  assert.match(html, /sel\.title = sel\.value/);
  // Layout guards: the primary button cannot wrap; RTL rows wrap instead.
  const css = read('app/src/main/assets/dashboard.css');
  assert.match(css, /\.ai-input \.btn \{[^}]*white-space: nowrap/);
  assert.match(css, /\.ai-input \.btn \{[^}]*flex: 0 0 auto/);
  assert.match(css, /\[dir="rtl"\] \.ai-chat \.job-head \{ flex-wrap: wrap; \}/);
});

test('the Android settings row explains where AI and OpenCode live, in every locale', () => {
  const settings = read('app/src/main/java/dev/phoneserver/SettingsActivity.kt');
  assert.match(settings, /settings_ai_center/);
  assert.match(settings, /DashboardActivity\.open\(this, "ai"\)/);
  for (const dir of ['values', 'values-ar', 'values-pt-rBR'])
    assert.ok(read(`app/src/main/res/${dir}/strings.xml`).includes('name="settings_ai_center"'), dir);
});

test('AIUX-R2 remaining AI JS copy is localized through the catalogue', () => {
  const start = html.indexOf('async function renderAi()');
  const seg = html.slice(start, html.indexOf('function renderAiUsage', start));
  for (const call of ["tx('ai.off'", "tx('ai.turnOn'", "dt('ai.status.'", "tx('ai.noCpu'", "tx('ai.installRuntime'", "tx('ai.runtimeNewer'", "tx('ai.installFromFile'", "tx('ai.runsOn'", "tx('ai.benchmark'", "tx('ai.logs'", "tx('ai.waitingModel'", "tx('ai.gpu'", "tx('ai.downloading'", "tx('ai.recommended'", "tx('ai.download'", "tx('ai.addedByYou'", "tx('ai.cancel'"])
    assert.ok(seg.includes(call), `renderAi uses ${call}`);
  assert.doesNotMatch(seg, />AI is off on this phone/, 'off notice has no hardcoded copy');
  assert.doesNotMatch(seg, />Turn on AI</, 'turn-on button has no hardcoded copy');
  for (const key of ['ai.off', 'ai.turnOn', 'ai.status.ready', 'ai.status.loading', 'ai.status.starting', 'ai.status.benchmarking', 'ai.status.backoff', 'ai.status.stopped', 'ai.status.none', 'ai.noCpu', 'ai.installRuntime', 'ai.runtimeNewer', 'ai.install', 'ai.update', 'ai.installFromFile', 'ai.runsOn', 'ai.threads', 'ai.benchmark', 'ai.logs', 'ai.waitingModel', 'ai.gpu', 'ai.gpuNone', 'ai.crashed', 'ai.benchmarkOf', 'ai.wordsPerSecond', 'ai.notMeasured', 'ai.none', 'ai.autoThreads', 'ai.checking', 'ai.downloading', 'ai.cancel', 'ai.downloadFailed', 'ai.recommended', 'ai.needsRam', 'ai.wordsPerSecHere', 'ai.addedByYou', 'ai.download'])
    assert.equal(i18n.split(`'${key}'`).length - 1, 3, `${key} in en/ar/pt-BR`);
});
