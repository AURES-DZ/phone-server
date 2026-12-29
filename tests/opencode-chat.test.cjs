'use strict';
// Phase 2 Slice 2 (REQ-20261228-006): OpenCode chat contract — conversation list, streaming
// replies, stop/abort, configured-provider-only model picker, keys never echoed.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const {createMockServer} = require('./dashboard-mock/server.cjs');

async function fixture(t) {
  const server = createMockServer({log: () => {}, delayMs: 1, jobStepMs: 1});
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  const base = `http://127.0.0.1:${server.address().port}`;
  t.after(() => { server.closeAllConnections(); server.close(); });
  const request = async (route, method = 'GET', body) => {
    const res = await fetch(base + '/api/' + route, {method, headers: {Authorization: 'Bearer demo', ...(body === undefined ? {} : {'Content-Type': 'application/json'})}, body: body === undefined ? undefined : JSON.stringify(body)});
    return {status: res.status, data: await res.text(), headers: res.headers};
  };
  return {request};
}

test('chat-models returns configured providers only, free-first', async t => {
  const f = await fixture(t);
  // no provider configured -> empty models
  let cm = await f.request('opencode/chat-models');
  assert.equal(cm.status, 200);
  assert.deepEqual(JSON.parse(cm.data).models, []);

  // configure tokenharbor (free model deepseek-v4-flash:free) and nvidia (non-free)
  await f.request('opencode/provider', 'POST', {provider: 'tokenharbor', apiKey: 'th-0123456789abcdef'});
  await f.request('opencode/provider', 'POST', {provider: 'nvidia', apiKey: 'nv-0123456789abcdef'});
  cm = await f.request('opencode/chat-models');
  assert.equal(cm.status, 200);
  const models = JSON.parse(cm.data).models;
  assert.ok(models.length >= 2);
  // tokenharbor's :free model first (free-first), nvidia's non-free after
  assert.equal(models[0].provider, 'tokenharbor');
  assert.equal(models[0].free, true);
  assert.ok(models.some(m => m.provider === 'nvidia' && m.free === false));
  // no paid built-in defaults, no keys anywhere
  const text = cm.data;
  assert.ok(!text.includes('th-0123456789abcdef') && !text.includes('nv-0123456789abcdef'), 'keys must not be echoed');
});

test('sessions: create, list, get messages', async t => {
  const f = await fixture(t);
  await f.request('opencode/provider', 'POST', {provider: 'ollama', apiKey: ''});
  let list = await f.request('opencode/sessions');
  assert.equal(JSON.parse(list.data).sessions.length, 0);

  const created = await f.request('opencode/sessions', 'POST', {title: 'My chat', model: 'ollama/qwen2.5:0.5b'});
  assert.equal(created.status, 200);
  const session = JSON.parse(created.data).session;
  assert.equal(session.title, 'My chat');
  assert.equal(session.model, 'ollama/qwen2.5:0.5b');
  assert.ok(session.id);

  list = await f.request('opencode/sessions');
  assert.equal(JSON.parse(list.data).sessions.length, 1);
  assert.equal(JSON.parse(list.data).sessions[0].id, session.id);

  const got = await f.request(`opencode/sessions/${session.id}/messages`);
  assert.equal(got.status, 200);
  assert.deepEqual(JSON.parse(got.data).session.msgs, []);

  const notfound = await f.request('opencode/sessions/does-not-exist/messages');
  assert.equal(notfound.status, 404);
});

test('stream returns SSE deltas and appends user+assistant messages', async t => {
  const f = await fixture(t);
  await f.request('opencode/provider', 'POST', {provider: 'ollama', apiKey: ''});
  const created = await f.request('opencode/sessions', 'POST', {title: 'Stream chat'});
  const sid = JSON.parse(created.data).session.id;

  const stream = await f.request(`opencode/sessions/${sid}/messages/stream`, 'POST', {content: 'hello', model: 'ollama/qwen2.5:0.5b'});
  assert.equal(stream.status, 200);
  assert.equal(stream.headers.get('content-type'), 'text/event-stream');
  const body = stream.data;
  assert.ok(body.includes('data:'), 'SSE data lines present');
  assert.ok(body.includes('[DONE]'), 'stream terminated');

  const got = await f.request(`opencode/sessions/${sid}/messages`);
  const msgs = JSON.parse(got.data).session.msgs;
  assert.ok(msgs.some(m => m.role === 'user' && m.content === 'hello'));
  assert.ok(msgs.some(m => m.role === 'assistant' && m.content.includes('canned OpenCode mock reply')));
});

test('abort marks a conversation aborted', async t => {
  const f = await fixture(t);
  await f.request('opencode/provider', 'POST', {provider: 'ollama', apiKey: ''});
  const created = await f.request('opencode/sessions', 'POST', {title: 'To abort'});
  const sid = JSON.parse(created.data).session.id;
  const aborted = await f.request(`opencode/sessions/${sid}/abort`, 'POST', {});
  assert.equal(aborted.status, 200);
  assert.equal(JSON.parse(aborted.data).aborted, true);
});
