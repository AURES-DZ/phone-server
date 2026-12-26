'use strict';
// REQ-20261223-170 Phase 1: RAG study exists, grounded in real repo facts, study only.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const root = path.join(__dirname, '..');
const doc = fs.readFileSync(path.join(root, 'docs/RAG-STUDY.md'), 'utf8');
const roadmap = fs.readFileSync(path.join(root, 'docs/ROADMAP.md'), 'utf8');
test('RAG study covers architecture fit, approach, API, privacy and go/no-go', () => {
  for (const token of ['Mcp.kt', 'McpCore.kt', 'Http.kt', 'Jobs', 'AiCore.kt', 'Databases.kt',
    'NotificationRelayCore', 'SensitiveDataCore', 'FTS5', 'FTS4', 'BM25', 'embedding', '/api/rag/ingest',
    '/api/rag/query', '/api/rag/sources', 'rag_query', 'rag_ingest', 'citations', 'Own-data-only',
    'No cloud embedding', 'GO —', 'RAG-1', 'no product code'])
    assert.ok(doc.includes(token), token);
  assert.match(roadmap, /RAG-0|REQ-20261223-170|RAG-STUDY/);
});
