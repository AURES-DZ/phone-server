'use strict';
// Parity for the native audit checkpoint and RED metrics:
// GET|POST /api/mcp/audit/checkpoint (Mcp.auditCheckpoint + AuditCore Merkle) and the
// phoneserver_http_* families on GET /api/metrics (MetricsCore.histogramFamilies).
const {test} = require('node:test');
const assert = require('node:assert/strict');
const crypto = require('node:crypto');
const {createMockServer} = require('./server.cjs');
async function mock(t) {
  const server = createMockServer({log() {}, delayMs: 10, jobStepMs: 1});
  await new Promise(r => server.listen(0, '127.0.0.1', r)); t.after(() => { server.closeAllConnections(); server.close(); });
  const base = `http://127.0.0.1:${server.address().port}`;
  const call = async (route, method = 'GET', body) => { const res = await fetch(base + '/api/' + route, {method, headers: {Authorization: 'Bearer demo', ...(body === undefined ? {} : {'Content-Type': 'application/json'})}, body: body === undefined ? undefined : JSON.stringify(body)}); return {status: res.status, data: await res.json()}; };
  call.base = base; return call;
}
const sha256 = (...parts) => crypto.createHash('sha256').update(Buffer.concat(parts.map(p => Buffer.isBuffer(p) ? p : Buffer.from(String(p), 'hex')))).digest();
const leafOfHash = hashHex => sha256(Buffer.from([0]), Buffer.from(hashHex, 'hex'));
const nodeHash = (l, r) => sha256(Buffer.from([1]), l, r);
/** Folds an inclusion proof (deepest sibling first) up to the root, mirroring AuditCore.verifyInclusion. */
function foldProof(leafHex, proof, index, total) {
  const fold = (cur, idx, size, path) => {
    if (size === 1) return path.length === 0 ? cur : null;
    if (!path.length) return null;
    let k = 1; while (k * 2 < size) k *= 2;
    const sib = Buffer.from(path.at(-1), 'hex');
    const sub = path.slice(0, -1);
    if (idx < k) { const left = fold(cur, idx, k, sub); return left && nodeHash(left, sib); }
    const right = fold(cur, idx - k, size - k, sub); return right && nodeHash(sib, right);
  };
  const out = fold(Buffer.from(leafHex, 'hex'), index, total, proof);
  return out && out.toString('hex');
}

test('mock: audit checkpoint reports root/head and a verifiable inclusion proof for the last entry', async t => {
  const r = await mock(t);
  const entries = (await r('mcp/audit?limit=100')).data.entries;
  const cp = await r('mcp/audit/checkpoint');
  assert.equal(cp.status, 200);
  assert.equal(cp.data.entries, entries.length);
  assert.match(cp.data.root, /^[0-9a-f]{64}$/);
  assert.notEqual(cp.data.root, cp.data.head);
  assert.equal(cp.data.head, String(entries.length).padStart(64, '0'));
  assert.equal(cp.data.signed, false); // the mock has no device key
  assert.equal(cp.data.signature, null);
  assert.equal(cp.data.signing, 'none');
  assert.equal(cp.data.index, entries.length - 1);
  assert.equal(cp.data.entryId, entries.length);
  // The proof folds the last entry's leaf up to the reported root.
  assert.equal(foldProof(cp.data.leafHash, cp.data.inclusionProof, cp.data.index, cp.data.entries), cp.data.root);
  assert.equal(cp.data.leafHash, leafOfHash(entries.at(-1).hash ?? String(entries.length).padStart(64, '0')).toString('hex'));
});

test('mock: audit checkpoint can prove any index and rejects bad ones', async t => {
  const r = await mock(t);
  const cp = await r('mcp/audit/checkpoint?index=1');
  assert.equal(cp.status, 200);
  assert.equal(cp.data.index, 1);
  assert.equal(cp.data.entryId, 2);
  assert.equal(foldProof(cp.data.leafHash, cp.data.inclusionProof, 1, cp.data.entries), cp.data.root);
  assert.equal((await r('mcp/audit/checkpoint?index=999')).status, 400);
  assert.equal((await r('mcp/audit/checkpoint?index=-1')).status, 400);
  assert.equal((await r('mcp/audit/checkpoint?index=abc')).status, 400);
});

test('mock: POST audit checkpoint appends an audit_checkpoint entry committing to the pre-append root', async t => {
  const r = await mock(t);
  const before = (await r('mcp/audit/checkpoint')).data;
  const posted = await r('mcp/audit/checkpoint', 'POST', {});
  assert.equal(posted.status, 200);
  assert.equal(posted.data.entries, before.entries); // root covered only pre-append entries
  assert.equal(posted.data.root, before.root);
  assert.equal(posted.data.checkpointEntryId, before.entries + 1);
  const after = (await r('mcp/audit/checkpoint')).data;
  assert.equal(after.entries, before.entries + 1);
  assert.notEqual(after.root, before.root); // the checkpoint entry itself extends the tree
  const audit = (await r('mcp/audit?limit=100')).data.entries;
  const entry = audit.at(-1);
  assert.equal(entry.tool, 'audit_checkpoint');
  assert.match(entry.args, new RegExp(before.root));
  assert.match(entry.args, new RegExp(`"entries":${before.entries}`));
});

test('mock: metrics carries RED families within the cardinality budget', async t => {
  const r = await mock(t);
  const res = await fetch(r.base + '/api/metrics', {headers: {Authorization: 'Bearer demo'}});
  assert.equal(res.status, 200);
  const text = await res.text();
  assert.match(text, /# TYPE phoneserver_http_requests_total counter\n/);
  assert.match(text, /# TYPE phoneserver_http_request_duration_seconds histogram\n/);
  assert.match(text, /phoneserver_http_requests_total\{code="2xx",route="api"\} 3\n/);
  assert.match(text, /phoneserver_http_request_duration_seconds_bucket\{le="0\.005",route="api"\} 1\n/);
  assert.match(text, /phoneserver_http_request_duration_seconds_bucket\{le="\+Inf",route="api"\} 3\n/);
  assert.match(text, /phoneserver_http_request_duration_seconds_count\{route="api"\} 3\n/);
  assert.match(text, /phoneserver_http_request_duration_seconds_sum\{route="api"\} [0-9.]+\n/);
  // Buckets are cumulative: values never decrease across le (in bucket order).
  const bucketValues = ['0.005', '0.01', '0.025', '0.05', '0.1', '0.25', '0.5', '1', '2.5', '5', '10', '+Inf']
    .map(le => +new RegExp(`le="${le.replace('+', '\\+')}"[^}]*\\} ([0-9.]+)`).exec(text)[1]);
  assert.deepEqual(bucketValues, [...bucketValues].sort((a, b) => a - b));
  // Every route label is from the fixed allowlist, and RED stays within 8x4 + 8x14 = 144 series.
  const allowed = new Set(['api', 'dashboard-page', 'mcp', 'cluster', 'static', 'vendor', 'guides', 'other']);
  const red = text.split('\n').filter(l => l.startsWith('phoneserver_http_'));
  assert.ok(red.length <= 144, `RED series ${red.length} exceeds the 144 budget`);
  for (const line of red) {
    const route = /route="([^"]+)"/.exec(line)[1];
    assert.ok(allowed.has(route), `route ${route} outside the allowlist`);
    const code = /code="([^"]+)"/.exec(line)?.[1];
    if (code) assert.ok(['2xx', '3xx', '4xx', '5xx'].includes(code), `code ${code}`);
  }
});
