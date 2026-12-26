'use strict';
// RAG-1 pure core slice (REQ-20261223-170): chunking/query/citations guards.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');
test('RagCore provides deterministic chunking, redacting query builders and citations', () => {
  const core = read('app/src/main/java/dev/phoneserver/RagCore.kt');
  for (const token of ['fun chunk(', 'fun normalizeQuery(', 'fun redactSecrets(', 'fun ftsQuery(', 'fun likePattern(', 'fun citation(', 'fun topK(', 'MAX_QUERY_CHARS', 'MAX_TERMS'])
    assert.ok(core.includes(token), token);
  const code = core.replace(/\/\*[\s\S]*?\*\//g, '').replace(/\/\/.*$/gm, '');
  assert.doesNotMatch(code, /ProcessBuilder|java\.net|HttpURLConnection|embedding/i, 'pure core: no network/cloud/embeddings');
  const testKt = read('app/src/test/java/dev/phoneserver/RagCoreTest.kt');
  for (const fn of ['chunksAreDeterministicOrderedAndBounded', 'queryNormalizationRedactsSecretsAndBuildsSafeFts', 'citationsAndTopKAreBoundedStable'])
    assert.ok(testKt.includes(fn), fn);
  assert.match(read('docs/ROADMAP.md'), /RAG-1/);
});
