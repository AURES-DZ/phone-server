'use strict';
// P0-2 OCUI-0/OCUI-1: one catalog path cached per shape (re-probe on failure) and a
// ChatGPT-like OpenCode chat surface (conversation list/new/streaming/stop, picker limited to
// configured providers + free routes) proxied through the dashboard routes.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const {createMockServer} = require('./dashboard-mock/server.cjs');

const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');
const html = read('app/src/main/assets/dashboard.html');
const i18n = read('app/src/main/assets/dashboard-i18n.js');
const css = read('app/src/main/assets/dashboard.css');
const wrapper = read('app/src/main/java/dev/phoneserver/OpenCode.kt');
const core = read('app/src/main/java/dev/phoneserver/OpenCodeCore.kt');
const aiRoutes = read('app/src/main/java/dev/phoneserver/DashboardAiRoutes.kt');

test('OCUI-0: cached catalog probe sits alongside the exact legacy-first fetch', () => {
  assert.match(wrapper, /fetchProviders\(pass: String\): JSONObject\? = localGet\("\/provider", pass\) \?: localGet\("\/api\/provider", pass\)/,
    'the original probe line is preserved verbatim');
  assert.match(wrapper, /fun cachedFetchProviders\(/, 'the cached probe exists');
  assert.match(wrapper, /cachedCatalogPath/, 'the working path is remembered');
  assert.match(wrapper, /detectCatalogShape\(probed\)/, 'the shape decides which path is cached');
  assert.match(wrapper, /cachedFetchProviders\(pass\) != null/, 'readiness waits use the cached path');
  assert.match(core, /fun detectCatalogShape\(/, 'shape detection is pure and JVM-tested');
  // The status read/write ordering guards from the earlier slices still hold.
  const status = wrapper.slice(wrapper.indexOf('fun status('), wrapper.indexOf('private fun headers('));
  assert.ok(status.indexOf('fetchProviders(earlyPass!!)') < status.indexOf('syncConfig('), 'read live before writing');
  assert.ok(status.indexOf('providers = liveProviders ?: fetchProviders(pass)') > status.indexOf('syncConfig('), 'early read reused after the write');
});

test('OCUI-1: pure chat helpers are configured-only, free-only and strength-sorted', () => {
  assert.match(core, /fun chatModels\(configured: List<Configured>, live: List<String>\)/);
  assert.match(core, /AiModelsCore\.sortRefs\(pool\)\.filter \{ AiModelsCore\.isFreeRef\(it\) \}/,
    'the picker reuses the adopted free-route strength order');
  assert.match(core, /fun validateSessionId\(/, 'session ids are bounded before any upstream call');
  assert.match(core, /fun validateModelId\(/, 'model ids must be provider/model');
  assert.match(core, /fun sseFrame\(/, 'streaming frames share one pure builder');
});

test('OCUI-1: session routes, dashboard surface and styles exist without breaking guards', () => {
  for (const s of ['listOf\\("opencode", "chat-models"\\)', 'listOf\\("opencode", "sessions"\\)', '"messages"', '"stream"', '"abort"',
    'OpenCode\.listSessions', 'OpenCode\.createSession', 'OpenCode\.sendChatMessage', 'OpenCode\.abortSession', 'OpenCode\.chatModelsInfo'])
    assert.match(aiRoutes, new RegExp(s), `route surface has ${s}`);
  assert.match(aiRoutes, /text\/event-stream/, 'the stream route answers SSE');
  for (const s of ['id="ocChatLog"', 'id="ocChatInput"', 'id="ocChatModel"', 'id="ocChatSessions"',
    'data-act="openCodeChatSend"', 'data-act="openCodeChatNew"', 'data-act="openCodeChatStop"', 'data-act="openCodeChatOpen"',
    'ocFreeChatModels', 'message.delta', 'message.done'])
    assert.ok(html.includes(s), `dashboard chat surface has ${s}`);
  assert.match(html, /function renderOpenCode\(s\)/, 'the card renderer is intact');
  assert.ok(html.indexOf('function renderOpenCode(s)') < html.indexOf('function renderAiUsage('), 'renderOpenCode still ends before renderAiUsage');
  for (const key of ['opencode.chatTitle', 'opencode.chatSessions', 'opencode.chatNoSessions', 'opencode.chatOpen',
    'opencode.chatNew', 'opencode.chatModel', 'opencode.chatPrompt', 'opencode.chatPlaceholder', 'opencode.chatSend',
    'opencode.chatStop', 'opencode.chatEmpty', 'opencode.chatCopied', 'opencode.chatNoModels', 'opencode.chatNeedsReady'])
    assert.equal(i18n.split(`'${key}'`).length - 1, 3, `${key} in en/ar/pt`);
  assert.match(css, /\.oc-chat/, 'chat styles exist');
  assert.match(css, /oc-chat-input/, 'the chat input row wraps instead of overflowing');
});

test('mock chat flow: status 200 + default model, free-only picker, stream, abort, not-ready guard', async t => {
  const server = createMockServer({log: () => {}});
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  t.after(() => { server.closeAllConnections(); server.close(); });
  const base = `http://127.0.0.1:${server.address().port}/api`;
  const h = {Authorization: 'Bearer demo', 'Content-Type': 'application/json'};

  // Dashboard status: HTTP 200 with the canonical lifecycle and the exposed default model.
  const stRes = await fetch(base + '/opencode', {headers: h});
  assert.equal(stRes.status, 200);
  const st = await stRes.json();
  assert.equal(st.state, 'ready');
  assert.equal(st.status, 'running');
  assert.equal(st.defaultModel, 'tokenharbor/deepseek-v4.1-flash:free');
  assert.deepEqual(st.chatModels, ['tokenharbor/deepseek-v4.1-flash:free', 'tokenharbor/mimo-v2.6-flash:free']);

  // Picker: only the saved provider's free models, strongest first; unconfigured openai excluded.
  const cm = await (await fetch(base + '/opencode/chat-models', {headers: h})).json();
  assert.deepEqual(cm.models, ['tokenharbor/deepseek-v4.1-flash:free', 'tokenharbor/mimo-v2.6-flash:free']);
  assert.equal(cm.defaultModel, 'tokenharbor/deepseek-v4.1-flash:free');

  // Conversation list starts empty, a new chat is created, a reply streams back.
  const empty = await (await fetch(base + '/opencode/sessions', {headers: h})).json();
  assert.deepEqual(empty.sessions, []);
  const created = await (await fetch(base + '/opencode/sessions', {method: 'POST', headers: h, body: '{}'})).json();
  assert.equal(created.ok, true);
  const sid = created.sessionId;
  assert.ok(sid, 'a session id is returned');
  const listed = await (await fetch(base + '/opencode/sessions', {headers: h})).json();
  assert.equal(listed.sessions.length, 1);
  assert.equal(listed.sessions[0].id, sid);

  const sent = await (await fetch(`${base}/opencode/sessions/${sid}/messages`, {
    method: 'POST', headers: h, body: JSON.stringify({text: 'hello there', model: 'tokenharbor/mimo-v2.6-flash:free'}),
  })).json();
  assert.equal(sent.ok, true);
  assert.match(sent.message.content, /simulated OpenCode reply \(tokenharbor\/mimo-v2\.6-flash:free\)/);

  // A paid/unconfigured model is refused even though the provider exists in the catalog.
  const refused = await fetch(`${base}/opencode/sessions/${sid}/messages`, {
    method: 'POST', headers: h, body: JSON.stringify({text: 'hi', model: 'openai/gpt-4o-mini'}),
  });
  assert.equal(refused.status, 400);
  assert.match(await refused.text(), /free model from a saved provider/);

  // Streaming returns SSE delta frames followed by a done frame with the full content.
  const stream = await fetch(`${base}/opencode/sessions/${sid}/messages/stream`, {
    method: 'POST', headers: h, body: JSON.stringify({text: 'stream please'}),
  });
  assert.equal(stream.status, 200);
  assert.match(stream.headers.get('content-type') || '', /text\/event-stream/);
  const sse = await stream.text();
  assert.match(sse, /"type":"message\.delta"/);
  assert.match(sse, /"type":"message\.done"/);
  assert.match(sse, /simulated OpenCode reply/);

  // Abort is accepted and the history round-trips both exchanges.
  const aborted = await (await fetch(`${base}/opencode/sessions/${sid}/abort`, {method: 'POST', headers: h, body: '{}'})).json();
  assert.equal(aborted.ok, true);
  const history = await (await fetch(`${base}/opencode/sessions/${sid}/messages`, {headers: h})).json();
  assert.equal(history.messages.length, 4);
  assert.equal(history.messages[0].role, 'user');
  assert.equal(history.messages[3].role, 'assistant');

  // Stopped OpenCode honestly refuses chat (409), and module start flips the lifecycle back
  // to running with the default model still exposed (the MCP list_modules view of it).
  await fetch(base + '/opencode/stop', {method: 'POST', headers: h, body: '{}'});
  const stopped = await fetch(base + '/opencode/sessions', {headers: h});
  assert.equal(stopped.status, 409);
  await fetch(base + '/modules/opencode/start', {method: 'POST', headers: h, body: '{}'});
  const after = await (await fetch(base + '/opencode', {headers: h})).json();
  assert.equal(after.status, 'running');
  assert.equal(after.defaultModel, 'tokenharbor/deepseek-v4.1-flash:free');
  // No key material appears in any chat response.
  assert.doesNotMatch(JSON.stringify({cm, sent, history}), /sk-[A-Za-z0-9]{8,}|apiKey/);
});
