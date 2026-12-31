'use strict';
// TinyASR T3 (REQ-20261230-005): dashboard voice tab, i18n parity, mock parity.
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const vm = require('node:vm');
const {createMockServer} = require('./dashboard-mock/server.cjs');

const html = fs.readFileSync('app/src/main/assets/dashboard.html', 'utf8');
const i18n = fs.readFileSync('app/src/main/assets/dashboard-i18n.js', 'utf8');

test('voice AI tab and pane exist with press-to-talk controls', () => {
  assert.match(html, /data-ai-tab="voice"/);
  assert.match(html, /id="aiPane-voice"/);
  assert.match(html, /id="voiceRecBtn"[\s\S]*data-act="voiceToggle"/);
  assert.match(html, /id="voiceLang"/);
  assert.match(html, /id="voiceModel"/);
  assert.match(html, /id="voiceText"/);
  assert.match(html, /id="voiceAutoSend"/);
  assert.match(html, /AI_TABS = \['chat', 'rag', 'models', 'providers', 'ondevice', 'automation', 'opencode', 'usage', 'voice'\]/);
  assert.match(html, /async function voiceLoad\(\)/);
  assert.match(html, /async function voiceToggle\(\)/);
  assert.match(html, /api\('ai\/voice\/transcribe'/);
});

test('tinyasr voice i18n keys exist in en/ar/pt-BR', () => {
  const sections = {
    en: i18n.slice(i18n.indexOf('en: {'), i18n.indexOf('ar: {')),
    ar: i18n.slice(i18n.indexOf('ar: {'), i18n.indexOf("'pt-BR': {")),
    'pt-BR': i18n.slice(i18n.indexOf("'pt-BR': {")),
  };
  const keys = ['tinyasr.tab','tinyasr.title','tinyasr.subtitle','tinyasr.language','tinyasr.model','tinyasr.autoSend','tinyasr.record','tinyasr.stop','tinyasr.refresh','tinyasr.sendPlaceholder','tinyasr.transcriptLabel','tinyasr.sendToChat','tinyasr.gateway','tinyasr.needModel','tinyasr.noMic','tinyasr.tooShort','tinyasr.queueError','tinyasr.working','tinyasr.noText','tinyasr.langAr','tinyasr.langEn','tinyasr.langFr','tinyasr.installed','tinyasr.notInstalled','tinyasr.install','tinyasr.remove','tinyasr.tgTitle','tinyasr.tgHint','tinyasr.tgAllowlist','tinyasr.tgToken','tinyasr.tgSave','tinyasr.tgBridge','tinyasr.tgOn','tinyasr.tgOff','tinyasr.tgChats','tinyasr.tgSaved'];
  for (const [lang, src] of Object.entries(sections)) {
    for (const key of keys) assert.equal(src.split(`'${key}':`).length - 1, 1, `${lang} has ${key}`);
  }
  assert.match(sections.ar, /'tinyasr\.tab': 'الصوت'/);
});

async function fixture(t) {
  const server = createMockServer({log: () => {}, delayMs: 1, jobStepMs: 1});
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  const base = `http://127.0.0.1:${server.address().port}`;
  t.after(() => { server.closeAllConnections(); server.close(); });
  const req = async (route, method='GET', body) => {
    const res = await fetch(base + '/api/' + route, {method, headers: {Authorization: 'Bearer demo', ...(body===undefined?{}:{'Content-Type': 'application/json'})}, body: body===undefined?undefined:JSON.stringify(body)});
    return {status: res.status, data: await res.json()};
  };
  return {req};
}

test('mock voice routes expose status, transcribe, jobs and packs', async t => {
  const f = await fixture(t);
  const st = await f.req('ai/voice/status');
  assert.equal(st.status, 200);
  assert.equal(st.data.state, 'running');
  assert.ok(Array.isArray(st.data.models));
  const bad = await f.req('ai/voice/transcribe', 'POST', {language:'en', model:'missing', audioBase64:'QQ=='});
  assert.equal(bad.status, 400);
  const q = await f.req('ai/voice/transcribe', 'POST', {language:'en', model:'tinyasr-en', audioBase64:'UklGRg=='});
  assert.equal(q.status, 200);
  assert.ok(q.data.jobId);
  await new Promise(r => setTimeout(r, 40));
  const job = await f.req('ai/voice/jobs/' + encodeURIComponent(q.data.jobId));
  assert.equal(job.status, 200);
  assert.equal(job.data.state, 'done');
  assert.match(String(job.data.checkpoint?.text || ''), /NOT VERIFIED/);
});

test('telegram bridge UI wiring exists', () => {
  assert.match(html, /id="voiceTgAllowlist"/);
  assert.match(html, /id="voiceTgToken" type="password"/);
  assert.match(html, /data-act="voiceTgSave"/);
  assert.match(html, /api\('ai\/voice\/telegram\/settings'/);
  assert.match(html, /voiceTgSave: \(\) => voiceTgSave\(\)/);
});

test('mock telegram routes: status, token never echoed, allowlist gate', async t => {
  const f = await fixture(t);
  const fakeToken = '123456789:AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA';
  const st0 = await f.req('ai/voice/telegram');
  assert.equal(st0.status, 200);
  assert.equal(st0.data.enabled, false);
  assert.equal(st0.data.hasToken, false);
  const bad = await f.req('ai/voice/telegram/settings', 'POST', {token: 'nope', allowlist: '111'});
  assert.equal(bad.status, 400);
  const save = await f.req('ai/voice/telegram/settings', 'POST', {token: fakeToken, allowlist: '111222333, junk', language: 'ar', model: 'tinyasr-ar'});
  assert.equal(save.status, 200);
  assert.equal(JSON.stringify(save.data).includes(fakeToken), false, 'token must never be echoed');
  assert.equal(save.data.status.hasToken, true);
  assert.equal(save.data.status.enabled, true);
  assert.equal(save.data.status.allowedChats, 1);
  const denied = await f.req('ai/voice/telegram/simulate', 'POST', {chatId: '999', voice: true});
  assert.equal(denied.data.processed, false);
  assert.equal(denied.data.reason, 'not-allowed');
  const allowed = await f.req('ai/voice/telegram/simulate', 'POST', {chatId: '111222333', voice: true});
  assert.equal(allowed.data.processed, true);
});
