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
    for (const key of ['camera.talk', 'camera.talking', 'camera.talkHint', 'camera.talkDenied', 'camera.talkInsecure', 'camera.talkNoMic', 'camera.talkBusy', 'camera.talkFailed']) {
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


// --- REQ-20261227-007: Talk permission refusals (WebView, secure context, duplicate toasts) ---

function talkVm(opts = {}) {
  const html = fs.readFileSync('app/src/main/assets/dashboard.html', 'utf8');
  const start = html.indexOf('let talkStream = null');
  const end = html.indexOf("$('#listenMic').onclick", start);
  assert.ok(start > 0 && end > start, 'talk block found');
  const toasts = [], apiCalls = [], stopped = [];
  const makeEl = attrs => ({attrs: {...attrs}, text: '', children: [],
    getAttribute(k) { return this.attrs[k] ?? null; }, setAttribute(k, v) { this.attrs[k] = String(v); },
    querySelector() { return {replaceChildren(n) { this.text = n; }}; },
    addEventListener(type, fn) { (this.listeners ||= {})[type] = fn; }, value: 'standard'});
  const els = {
    '#talkBtn': makeEl({'aria-pressed': 'false'}), '#talkQuality': makeEl({}), '#talkTransport': makeEl({}),
    '#talkStats': makeEl({}), '#talkTransportHint': makeEl({}),
  };
  els['#talkQuality'].value = 'standard'; els['#talkTransport'].value = 'reliable';
  let gumCalls = 0;
  const defaultGum = async () => ({getTracks: () => [{stop() { stopped.push(true); }}]});
  class FakeCtx {
    constructor(opts) { this.sampleRate = opts?.sampleRate || 16000; }
    createMediaStreamSource() { return {connect() {}}; }
    createScriptProcessor() { return {connect() {}, disconnect() {}, set onaudioprocess(fn) { this.fn = fn; }, get onaudioprocess() { return this.fn; }}; }
    close() { return Promise.resolve(); }
  }
  const ctx = {
    $: sel => els[sel] || null,
    stored: () => null, store: () => {}, dt: (k, f) => f, tx: (k, f) => f,
    toast: (m, bad) => toasts.push({m, bad}),
    document: {createTextNode: t => t},
    navigator: opts.navigator !== undefined ? opts.navigator : {mediaDevices: {getUserMedia: (...a) => { gumCalls++; return (opts.gum || defaultGum)(...a); }}},
    window: {AudioContext: function (props) { return Object.assign(new FakeCtx(props), opts.audioState || {}); }, ...(opts.window || {})},
    api: async (route, o) => { apiCalls.push({route, body: o?.body}); return {accepted: true, dropped: 0, running: true}; },
  };
  if (opts.isSecureContext !== undefined) ctx.window.isSecureContext = opts.isSecureContext;
  const vm = require('node:vm');
  const c = vm.createContext(ctx);
  vm.runInContext(html.slice(start, end) + '\nthis.__talk = {startTalk, stopTalk};', c);
  return {c, els, toasts, apiCalls, stopped, gumCalls: () => gumCalls};
}

test('REQ-20261227-007: plain HTTP LAN explains the secure-context requirement instead of blaming permission', async () => {
  const vm = talkVm({navigator: {}, isSecureContext: false});
  await vm.c.startTalk();
  assert.equal(vm.toasts.length, 1);
  assert.equal(vm.toasts[0].bad, true);
  assert.match(vm.toasts[0].m, /secure connection/);
  assert.equal(vm.apiCalls.length, 0);
  assert.equal(vm.els['#talkBtn'].getAttribute('aria-pressed'), 'false');
  assert.match(html, /talkInsecure/, 'dashboard uses a dedicated insecure-context message');
});

test('REQ-20261227-007: getUserMedia errors map to honest messages and a single toast', async () => {
  const denied = talkVm({gum: async () => { const e = new Error('denied'); e.name = 'NotAllowedError'; throw e; }});
  await Promise.all([denied.c.startTalk(), denied.c.startTalk()]);
  assert.equal(denied.toasts.length, 1, 'duplicate starts while pending show one toast');
  assert.match(denied.toasts[0].m, /permission was refused/i);
  assert.equal(denied.apiCalls.length, 0);

  const missing = talkVm({gum: async () => { const e = new Error('none'); e.name = 'NotFoundError'; throw e; }});
  await missing.c.startTalk();
  assert.match(missing.toasts[0].m, /No microphone/i);

  const busy = talkVm({gum: async () => { const e = new Error('busy'); e.name = 'NotReadableError'; throw e; }});
  await busy.c.startTalk();
  assert.match(busy.toasts[0].m, /busy in another app/i);
});

test('REQ-20261227-007: releasing while the permission prompt is open cancels the stream', async () => {
  let resolveGum;
  const vm = talkVm({gum: () => new Promise(r => { resolveGum = r; })});
  const pending = vm.c.startTalk();
  await vm.c.stopTalk();
  resolveGum({getTracks: () => [{stop() { vm.stopped.push(true); }}]});
  await pending;
  assert.equal(vm.stopped.length, 1, 'late stream is stopped');
  assert.equal(vm.apiCalls.filter(x => x.body?.op === 'start').length, 0, 'never starts a talk session after release');
  assert.equal(vm.els['#talkBtn'].getAttribute('aria-pressed'), 'false');
});

test('REQ-20261227-007: suspended AudioContext is resumed and the button ignores non-keyboard clicks', async () => {
  let resumed = false;
  const vm = talkVm({audioState: {state: 'suspended', resume: () => { resumed = true; return Promise.resolve(); }}});
  await vm.c.startTalk();
  assert.equal(resumed, true, 'AudioContext resumes so chunks flow');
  assert.equal(vm.els['#talkBtn'].getAttribute('aria-pressed'), 'true');
  // Pointer-generated click (detail 1) must not toggle a second start/stop.
  const listeners = vm.els['#talkBtn'].listeners;
  assert.ok(listeners.pointerdown && listeners.pointerup && listeners.pointercancel && listeners.pointerleave && listeners.click);
  const before = vm.apiCalls.filter(x => x.body?.op === 'start').length;
  listeners.click({detail: 1});
  assert.equal(vm.apiCalls.filter(x => x.body?.op === 'start').length, before);
  listeners.click({detail: 0}); // keyboard activation stops an active talk
  await new Promise(r => setImmediate(r));
  assert.equal(vm.els['#talkBtn'].getAttribute('aria-pressed'), 'false');
});

test('REQ-20261227-007: Android WebView grants audio capture only to the panel origin after RECORD_AUDIO', () => {
  const activity = fs.readFileSync('app/src/main/java/dev/phoneserver/DashboardActivity.kt', 'utf8');
  const core = fs.readFileSync('app/src/main/java/dev/phoneserver/DashboardWebPermissionCore.kt', 'utf8');
  const coreTest = fs.readFileSync('app/src/test/java/dev/phoneserver/DashboardWebPermissionCoreTest.kt', 'utf8');
  const manifest = fs.readFileSync('app/src/main/AndroidManifest.xml', 'utf8');
  assert.match(manifest, /android\.permission\.RECORD_AUDIO/);
  assert.doesNotMatch(core, /import android\./, 'permission decision is pure and JVM-tested');
  for (const part of ['object DashboardWebPermissionCore', 'AUDIO_CAPTURE', 'enum class Action { GRANT, REQUEST, DENY }',
    'PhoneSettings.isPanelUrl(origin, panelPort)', 'resources != setOf(AUDIO_CAPTURE)']) assert.ok(core.includes(part), part);
  for (const c of ['grantsAudioOnlyForPanelOriginWhenRuntimePermissionIsHeld',
    'asksForRuntimePermissionBeforeGrantingAudio', 'deniesForeignOriginsAndUserinfoTricks',
    'deniesVideoMixedOrEmptyRequests']) assert.ok(coreTest.includes(c), c);
  assert.match(activity, /override fun onPermissionRequest\(request: PermissionRequest\)/, 'WebView requests handled instead of default deny');
  assert.match(activity, /DashboardWebPermissionCore\.decide\(request\.origin\?\.toString\(\), port, request\.resources\.toSet\(\), audioGranted\)/);
  assert.match(activity, /request\.grant\(arrayOf\(PermissionRequest\.RESOURCE_AUDIO_CAPTURE\)\)/);
  assert.doesNotMatch(activity, /RESOURCE_VIDEO_CAPTURE/, 'never grants camera capture through Talk');
  assert.match(activity, /requestPermissions\(arrayOf\(Manifest\.permission\.RECORD_AUDIO\), MIC_REQUEST\)/, 'asks the Android runtime permission');
  assert.match(activity, /override fun onRequestPermissionsResult\(requestCode: Int/, 'result grants or denies the pending WebView request');
  assert.match(activity, /pending\.grant\(arrayOf\(PermissionRequest\.RESOURCE_AUDIO_CAPTURE\)\)/);
  assert.match(activity, /micRequest\?\.deny\(\); micRequest = null/, 'pending request denied on destroy');
});
