'use strict';
// RAG-1 (REQ-20261223-170): local FTS5/FTS4/LIKE store, /api/rag/* routes, MCP tools and mock parity.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const {createMockServer} = require('./dashboard-mock/server.cjs');
const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');

test('RAG-1 store, routes, MCP tools and mock parity are wired with no cloud/network calls', () => {
  const store = read('app/src/main/java/dev/phoneserver/RagStore.kt');
  for (const token of ['rag_docs', 'rag_chunks', 'fts5', 'fts4', 'bm25', 'RagCore.chunk', 'RagCore.ftsQuery', 'RagCore.likePattern', 'RagCore.redactSecrets'])
    assert.ok(store.includes(token), token);
  assert.doesNotMatch(store, /HttpURLConnection|java\.net\.|OkHttp|ProcessBuilder|URL\(/, 'RagStore must stay offline/local');
  const routes = read('app/src/main/java/dev/phoneserver/DashboardRagRoutes.kt');
  for (const route of ['"rag", "status"', '"rag", "sources"', '"rag", "ingest"', '"rag", "query"', '"rag", "delete"', '"rag", "clear"'])
    assert.ok(routes.includes(route), route);
  for (const token of ['confirm-required', 'empty-document', 'answerMode', 'extractive', 'insufficientEvidence'])
    assert.ok(routes.includes(token), token);
  assert.match(read('app/src/main/java/dev/phoneserver/Dashboard.kt'), /dashboardRagRoutes\(r, seg, peer, phoneControl\)/);
  const core = read('app/src/main/java/dev/phoneserver/McpCore.kt');
  for (const tool of ['rag_status', 'rag_sources', 'rag_query', 'rag_ingest', 'rag_delete'])
    assert.match(core, new RegExp(`Tool\\("${tool}"`), tool);
  for (const name of ['rag_ingest', 'rag_delete']) {
    const at = core.indexOf(`Tool("${name}"`);
    const end = core.indexOf('Tool("', at + 10);
    assert.match(core.slice(at, end < 0 ? undefined : end), /write = true, group = "files"/, name);
  }
  const mcp = read('app/src/main/java/dev/phoneserver/Mcp.kt');
  for (const line of [
    '"rag_status" -> call("GET", "/api/rag/status")',
    '"rag_sources" -> call("GET", "/api/rag/sources")',
    '"rag_query" -> call("POST", "/api/rag/query", body = a)',
    '"rag_ingest" -> call("POST", "/api/rag/ingest", body = a)',
    '"rag_delete" -> call("POST", "/api/rag/delete", body = a)',
  ]) assert.ok(mcp.includes(line), line);
  assert.match(read('tests/dashboard-mock/server.cjs'), /s\[0\] === 'rag'/);
  assert.match(read('docs/ROADMAP.md'), /- \[x\] RAG-1/);
});

async function fixture(t) {
  const logs = [], server = createMockServer({log: s => logs.push(s), delayMs: 15, jobStepMs: 1});
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  const base = `http://127.0.0.1:${server.address().port}`;
  t.after(() => { server.closeAllConnections(); server.close(); });
  const request = async (route, method = 'GET', body) => {
    const res = await fetch(base + '/api/' + route, {method, headers: {Authorization: 'Bearer demo', ...(body === undefined ? {} : {'Content-Type': 'application/json'})}, body: body === undefined ? undefined : JSON.stringify(body)});
    return {status: res.status, data: await res.json()};
  };
  return {request, logs};
}

test('mock RAG routes enforce confirmations, redact secrets and keep citations honest', async t => {
  const f = await fixture(t);
  const status0 = await f.request('rag/status');
  assert.equal(status0.status, 200);
  assert.deepEqual(status0.data, {ready: true, fts: 'fts5', docs: 0, chunks: 0, embedding: {configured: false, available: false}});

  assert.equal((await f.request('rag/ingest', 'POST', {title: 'Guide', text: 'SSH keys'} )).data.error, 'confirm-required');
  assert.equal((await f.request('rag/ingest', 'POST', {title: 'Guide', text: '  ', confirm: true})).data.error, 'empty-document');
  const doc = await f.request('rag/ingest', 'POST', {
    title: 'Phone Server Guide', path: 'docs/guide.md', confirm: true,
    text: 'Phone Server rotates SSH keys on install.\npassword=supersecret\nQuery the local RAG index for citations.',
  });
  assert.equal(doc.status, 200);
  assert.equal(doc.data.ok, true);
  assert.match(doc.data.docId, /^[0-9a-f]{24}$/);
  assert.ok(doc.data.chunks >= 1);

  const status1 = await f.request('rag/status');
  assert.equal(status1.data.docs, 1);
  assert.equal(status1.data.chunks, doc.data.chunks);
  const sources = await f.request('rag/sources');
  assert.equal(sources.data.sources.length, 1);
  assert.equal(sources.data.sources[0].docId, doc.data.docId);
  assert.equal(sources.data.sources[0].chunks, doc.data.chunks);

  const hit = await f.request('rag/query', 'POST', {query: 'SSH keys', topK: 3});
  assert.equal(hit.status, 200);
  assert.equal(hit.data.answerMode, 'extractive');
  assert.equal(hit.data.insufficientEvidence, false);
  assert.equal(hit.data.results[0].docId, doc.data.docId);
  assert.ok(!JSON.stringify(hit.data.results).includes('supersecret'), 'indexed secrets are redacted');

  const redacted = await f.request('rag/query', 'POST', {query: 'password=supersecret'});
  assert.equal(redacted.status, 200);
  assert.ok(redacted.data.query.includes('password=[redacted]'));
  assert.ok(!redacted.data.query.includes('supersecret'));

  const miss = await f.request('rag/query', 'POST', {query: 'zzzznotfound'});
  assert.equal(miss.status, 200);
  assert.equal(miss.data.insufficientEvidence, true);
  assert.deepEqual(miss.data.results, []);
  assert.equal((await f.request('rag/query', 'POST', {query: '   '})).status, 400);

  assert.equal((await f.request('rag/delete', 'POST', {docId: doc.data.docId})).data.error, 'confirm-required');
  assert.equal((await f.request('rag/delete', 'POST', {docId: 'missing', confirm: true})).status, 404);
  const del = await f.request('rag/delete', 'POST', {docId: doc.data.docId, confirm: true});
  assert.equal(del.data.ok, true);
  assert.equal((await f.request('rag/sources')).data.sources.length, 0);
  assert.equal((await f.request('rag/query', 'POST', {query: 'SSH keys'})).data.insufficientEvidence, true);

  await f.request('rag/ingest', 'POST', {title: 'Second', path: 'docs/second.md', text: 'Second document', confirm: true});
  assert.equal((await f.request('rag/clear', 'POST', {})).data.error, 'confirm-required');
  const cleared = await f.request('rag/clear', 'POST', {confirm: true});
  assert.equal(cleared.data.ok, true);
  assert.equal(cleared.data.clearedDocs, 1);
  assert.equal((await f.request('rag/status')).data.docs, 0);

  const tools = await f.request('mcp/settings');
  for (const name of ['rag_status', 'rag_sources', 'rag_query', 'rag_ingest', 'rag_delete'])
    assert.ok(tools.data.tools.some(x => x.name === name), `mock MCP catalog has ${name}`);
});
