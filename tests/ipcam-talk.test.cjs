'use strict';
// IPCTALK-R1: push-to-talk sends the browser microphone to the phone speaker,
// only while pressed, bounded and never in the background.
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const {createMockServer} = require('./dashboard-mock/server.cjs');

const html = fs.readFileSync('app/src/main/assets/dashboard.html', 'utf8');
const i18n = fs.readFileSync('app/src/main/assets/dashboard-i18n.js', 'utf8');
const core = fs.readFileSync('app/src/main/java/dev/phoneserver/TalkCore.kt', 'utf8');
const coreTest = fs.readFileSync('app/src/test/java/dev/phoneserver/TalkCoreTest.kt', 'utf8');
const player = fs.readFileSync('app/src/main/java/dev/phoneserver/TalkPlayer.kt', 'utf8');

async function fixture(t) {
  const server = createMockServer({log: () => {}, delayMs: 1, jobStepMs: 1});
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  const base = `http://127.0.0.1:${server.address().port}`;
  t.after(() => { server.closeAllConnections(); server.close(); });
  const request = async (route, method = 'GET', body) => {
    const res = await fetch(base + '/api/' + route, {
      method,
      headers: {Authorization: 'Bearer demo', ...(body === undefined ? {} : {'Content-Type': 'application/json'})},
      body: body === undefined ? undefined : JSON.stringify(body),
    });
    return {status: res.status, data: await res.json()};
  };
  return {request};
}

test('the core is a bounded sequenced jitter buffer', () => {
  assert.doesNotMatch(core, /import android\./);
  for (const part of ['const val RATE = 16000', 'MAX_BUFFER_BYTES', 'fun offer', 'fun poll', 'dropped', 'duplicates']) assert.ok(core.includes(part), part);
  for (const c of ['acceptsSequencedChunksInOrder', 'duplicatesAndRedeliveriesAreIgnored', 'pressureDropsOldestAndNeverExceedsTheCap']) assert.ok(coreTest.includes(c), c);
  assert.match(player, /AudioTrack/);
  assert.match(player, /CHANNEL_OUT_MONO/);
  assert.match(player, /fun stop\(\)/, 'release stops playback');
});

test('the 100 ms frame arithmetic guards the whole-buffer value (CI JVM guard)', () => {
  // CI Build 51725955453: TalkCoreTest multiplied MAX_BUFFER_MS (2048) by
  // 100 ms expectations, giving 32768 != 3200. 100 ms of mono 16 kHz PCM16 is 3200 B.
  assert.doesNotMatch(coreTest, /RATE \* TalkCore\.MAX_BUFFER_MS \/ 1000 \* 2 \/ 2/);
  assert.match(coreTest, /assertEquals\(3200, TalkCore\.RATE \* 100 \/ 1000 \* 2\)/);
  assert.match(coreTest, /assertEquals\(65536, TalkCore\.MAX_BUFFER_BYTES\)/);
});

test('the button only records after an explicit press', () => {
  assert.match(html, /id="talkBtn" type="button" aria-pressed="false"/);
  assert.match(html, /pointerdown.*startTalk\(\)/);
  assert.match(html, /getUserMedia\(\{audio: \{echoCancellation: true, noiseSuppression: true, channelCount: 1\}\}\)/, 'mono, echo-cancelled capture');
  assert.match(html, /sampleRate: talkRate\(\)/);
  assert.match(html, /if \(talkBusy\) return;/, 'one chunk in flight, the rest dropped');
  assert.match(html, /getTracks\(\)\.forEach\(t => t\.stop\(\)\)/, 'tracks are released on let-go');
  assert.match(html, /aria-pressed', 'true'/);
  // Nothing starts on render: getUserMedia appears only inside startTalk.
  const at = html.indexOf('mediaDevices.getUserMedia');
  assert.ok(html.lastIndexOf('async function startTalk', at) > 0, 'capture starts inside startTalk only');
  assert.equal(html.split('mediaDevices.getUserMedia').length - 1, 1, 'exactly one capture site');
});

test('the talk labels exist exactly once in each catalogue', () => {
  const sections = {
    en: i18n.slice(i18n.indexOf('en: {'), i18n.indexOf('ar: {')),
    ar: i18n.slice(i18n.indexOf('ar: {'), i18n.indexOf("'pt-BR': {")),
    'pt-BR': i18n.slice(i18n.indexOf("'pt-BR': {"), i18n.lastIndexOf('}')),
  };
  for (const [lang, src] of Object.entries(sections)) {
    for (const key of ['camera.talk', 'camera.talking', 'camera.talkHint', 'camera.talkDenied']) {
      assert.equal(src.split(`'${key}':`).length - 1, 1, `${lang} has exactly one ${key}`);
    }
  }
  assert.match(sections.ar, /'camera\.talk': '[^']*تحدث/, 'Arabic label is translated');
});

test('the mock accepts bounded sequenced chunks and refuses junk', async t => {
  const f = await fixture(t);
  const start = await f.request('camera/talk', 'POST', {op: 'start'});
  assert.equal(start.status, 200);
  const chunk = await f.request('camera/talk', 'POST', {op: 'chunk', seq: 0, pcm: Buffer.alloc(3200).toString('base64')});
  assert.equal(chunk.status, 200);
  const noSeq = await f.request('camera/talk', 'POST', {op: 'chunk', pcm: Buffer.alloc(4).toString('base64')});
  assert.equal(noSeq.status, 400);
  const huge = await f.request('camera/talk', 'POST', {op: 'chunk', seq: 1, pcm: Buffer.alloc(9000).toString('base64')});
  assert.equal(huge.status, 400, 'an oversized chunk is refused, not buffered');
  const odd = await f.request('camera/talk', 'POST', {op: 'chunk', seq: 2, pcm: Buffer.alloc(3).toString('base64')});
  assert.equal(odd.status, 400);
  const stop = await f.request('camera/talk', 'POST', {op: 'stop'});
  assert.equal(stop.status, 200);
});

test('regression: Talk press works end-to-end in a VM (scope + valid ScriptProcessor size)', async () => {
  const start = html.indexOf('let talkStream = null');
  const end = html.indexOf("$('#listenMic').onclick", start);
  assert.ok(start > 0 && end > start, 'talk block found');
  const block = html.slice(start, end);
  // Source guards: helpers must be visible to startTalk (not block-scoped inside if (talkBtnEl)),
  // and the ScriptProcessor buffer size must be a valid power of two.
  assert.ok(html.indexOf('const talkRate =') < html.indexOf('const talkBtnEl'), 'talkRate is top-level');
  assert.ok(html.indexOf('const talkBitrate =') < html.indexOf('const talkBtnEl'), 'talkBitrate is top-level');
  assert.doesNotMatch(block, /createScriptProcessor\(1600/);
  const apiCalls = [], toasts = [];
  const makeEl = attrs => ({attrs: {...attrs}, text: '', children: [],
    getAttribute(k) { return this.attrs[k] ?? null; }, setAttribute(k, v) { this.attrs[k] = String(v); },
    querySelector() { return {replaceChildren(n) { this.text = n; }}; },
    addEventListener(type, fn) { (this.listeners ||= {})[type] = fn; }, value: 'standard'});
  const els = {
    '#talkBtn': makeEl({'aria-pressed': 'false'}), '#talkQuality': makeEl({}), '#talkTransport': makeEl({}),
    '#talkStats': makeEl({}), '#talkTransportHint': makeEl({}),
  };
  els['#talkQuality'].value = 'standard'; els['#talkTransport'].value = 'reliable';
  let processorSize = null;
  class FakeCtx {
    constructor(opts) { this.sampleRate = opts?.sampleRate || 16000; }
    createMediaStreamSource() { return {connect() {}}; }
    createScriptProcessor(size) { processorSize = size; return {connect() {}, disconnect() {}, set onaudioprocess(fn) { this.fn = fn; }, get onaudioprocess() { return this.fn; }}; }
    close() { return Promise.resolve(); }
  }
  const ctx = {
    $: sel => els[sel] || null,
    stored: () => null, store: () => {}, dt: (k, f) => f, tx: (k, f) => f,
    toast: (m, bad) => toasts.push({m, bad}),
    document: {createTextNode: t => t},
    navigator: {mediaDevices: {getUserMedia: async () => ({getTracks: () => [{stop() {}}]})}},
    window: {AudioContext: FakeCtx},
    api: async (route, opts) => { apiCalls.push({route, body: opts?.body}); return {accepted: true, dropped: 0, running: true}; },
  };
  const vm = require('node:vm');
  const c = vm.createContext(ctx);
  vm.runInContext(block + '\nthis.__talk = {startTalk, stopTalk};', c);
  await c.__talk.startTalk();
  assert.equal(toasts.filter(t => t.bad).length, 0, `no error toast: ${JSON.stringify(toasts)}`);
  assert.equal(els['#talkBtn'].getAttribute('aria-pressed'), 'true');
  assert.equal(apiCalls[0].route, 'camera/talk');
  assert.equal(apiCalls[0].body.op, 'start');
  assert.equal(apiCalls[0].body.quality, 'standard');
  assert.ok([256, 512, 1024, 2048, 4096, 8192, 16384].includes(processorSize), `ScriptProcessor buffer size is a power of two, got ${processorSize}`);
  await c.__talk.stopTalk();
  assert.equal(els['#talkBtn'].getAttribute('aria-pressed'), 'false');
  assert.equal(apiCalls.at(-1).body.op, 'stop');
});
