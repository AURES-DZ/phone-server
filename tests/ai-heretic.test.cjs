'use strict';
// REQ-118: Qwen3.5-4B Heretic (uncensored distill) catalog inclusion.
// The entry is an optional (opt-in) download only: advise() never recommends it,
// the API and mock require explicit confirmation, and the dashboard labels it
// honestly (Apache-2.0, uncensored Qwen3.5-4B distill, not original DeepSeek,
// mmproj/vision not bundled).
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const {createMockServer} = require('./dashboard-mock/server.cjs');

const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');
const core = read('app/src/main/java/dev/phoneserver/AiCore.kt');
const ai = read('app/src/main/java/dev/phoneserver/Ai.kt');
const html = read('app/src/main/assets/dashboard.html');
const i18n = read('app/src/main/assets/dashboard-i18n.js');
const fixtures = read('tests/dashboard-mock/fixtures.cjs');

const SHA = '1f4fc7260a536f3fbbb9bf23fe85f6fe7e544b7a858bedb6fc7f7000e7622b81';
const FILE = 'DeepSeek-V4-Pro-Qwen3.5-4B-UNCENSORED-heretic.Q4_K_M.gguf';
const REPO = 'https://huggingface.co/mradermacher/DeepSeek-V4-Pro-Qwen3.5-4B-UNCENSORED-heretic-GGUF/resolve/main/';

test('AiCore catalog carries the heretic Q4_K_M entry with pinned facts and opt-in flags', () => {
  const start = core.indexOf('LocalModel("qwen35-4b-heretic"');
  assert.ok(start > 0, 'qwen35-4b-heretic is in AiCore.CATALOG');
  const next = core.indexOf('LocalModel(', start + 10);
  const entry = core.slice(start, next > 0 ? next : start + 1200);
  const repoSource = '$HF/mradermacher/DeepSeek-V4-Pro-Qwen3.5-4B-UNCENSORED-heretic-GGUF/resolve/main/' + FILE;
  assert.ok(core.includes(repoSource), 'URL points at the pinned upstream repo file');
  assert.match(REPO, /^https:\/\/huggingface\.co\/mradermacher\/DeepSeek-V4-Pro-Qwen3\.5-4B-UNCENSORED-heretic-GGUF\/resolve\/main\/$/);
  assert.match(core, /LocalModel\("qwen35-4b-heretic"[\s\S]*?2783449152,\s*"1f4fc7260a536f3fbbb9bf23fe85f6fe7e544b7a858bedb6fc7f7000e7622b81"/);
  assert.match(core, /LocalModel\("qwen35-4b-heretic"[\s\S]*?license\s*=\s*"Apache-2\.0"[\s\S]*?optIn\s*=\s*true/);
  for (const phrase of ['uncensored', 'Qwen3.5-4B', 'not original DeepSeek', 'mmproj'])
    assert.ok(entry.includes(phrase), `note carries the honest label: ${phrase}`);
  assert.match(core, /class LocalModel\([^)]*val license: String = ""[^)]*val optIn: Boolean = false/);
  assert.ok(SHA.length === 64 && core.includes(SHA), 'sha256 is pinned');
});

test('advise() never auto-recommends an opt-in model and downloadGate requires confirmation', () => {
  const advise = core.slice(core.indexOf('fun advise('), core.indexOf('val PRESETS'));
  assert.match(advise, /!m\.optIn/, 'advise usable filter excludes opt-in models');
  assert.match(advise, /m\.optIn\s*->/, 'advise explains the opt-in reason');
  assert.match(core, /fun downloadGate\(/, 'pure download gate exists');
  assert.match(ai, /downloadGate\(/, 'startDownload enforces the gate');
  assert.match(ai, /\.put\("license",\s*m\.license\)\.put\("optIn",\s*m\.optIn\)/, 'catalog JSON exposes license and optIn');
});

test('dashboard labels the opt-in model and asks before downloading it', () => {
  assert.match(html, /c\.optIn/, 'catalog render reads optIn');
  assert.match(html, /ai\.optIn/, 'uses translated opt-in copy');
  const fnStart = html.indexOf('  async aiDownload(b) {');
  const fn = html.slice(fnStart, html.indexOf('\n  },', fnStart) + 4);
  assert.ok(fnStart > 0 && fn.includes('optIn'), 'aiDownload confirms opt-in models');
  assert.match(fn, /confirm:\s*true/);
  assert.match(fn, /await ask\(/);
  for (const key of ['ai.optIn', 'ai.optInBadge', 'ai.optInConfirmTitle', 'ai.optInConfirmText', 'ai.optInConfirmAction'])
    assert.equal(i18n.split(`'${key}'`).length - 1, 3, `${key} in en/ar/pt-BR`);
  assert.match(i18n, /'ai\.optInBadge': 'Optional/);
});

// Live mock parity: the same gate on the simulated phone API.
async function fixture(t) {
  const server = createMockServer({delayMs: 5, jobStepMs: 1});
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  const base = `http://127.0.0.1:${server.address().port}`;
  t.after(() => { server.closeAllConnections(); server.close(); });
  const request = async (route, method = 'GET', body) => {
    const res = await fetch(base + '/api/' + route, {method, headers: {Authorization: 'Bearer demo', ...(body === undefined ? {} : {'Content-Type': 'application/json'})}, body: body === undefined ? undefined : JSON.stringify(body)});
    return {status: res.status, data: await res.json()};
  };
  return {request};
}

test('mock API lists the heretic entry opt-in, never recommended, and gates its download', async t => {
  const f = await fixture(t);
  const ai = (await f.request('ai')).data;
  const entry = ai.catalog.find(c => c.id === 'qwen35-4b-heretic');
  assert.ok(entry, 'mock catalog carries the entry');
  assert.equal(entry.bytes, 2783449152);
  assert.equal(entry.optIn, true);
  assert.equal(entry.license, 'Apache-2.0');
  assert.equal(entry.recommended, false, 'never auto-recommended');
  assert.equal(entry.file, FILE);
  assert.ok(entry.note.includes('not original DeepSeek'));
  const refused = await f.request('ai/download', 'POST', {id: 'qwen35-4b-heretic'});
  assert.equal(refused.status, 409, 'opt-in download needs explicit confirmation');
  assert.match(refused.data.error, /confirm/i);
  const started = await f.request('ai/download', 'POST', {id: 'qwen35-4b-heretic', confirm: true});
  assert.equal(started.status, 200);
  assert.equal(started.data.total, 2783449152);
  assert.match(fixtures, /qwen35-4b-heretic/);
});
