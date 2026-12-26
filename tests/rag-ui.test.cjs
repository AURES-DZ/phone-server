'use strict';
// RAG-2 (REQ-20261223-170): dashboard AI > Local RAG card: status, confirmations, citations, delete/clear.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');

test('dashboard Local RAG tab and card expose status, ingest, query, sources and confirmations', () => {
  const html = read('app/src/main/assets/dashboard.html');
  for (const token of ['data-ai-tab="rag"', 'id="aiPane-rag"', 'id="ragBox"', 'id="ragStatus"', 'id="ragTitle"',
    'id="ragPath"', 'id="ragText"', 'id="ragConfirm"', 'id="ragIngest"', 'id="ragRefresh"', 'id="ragQuery"',
    'id="ragAsk"', 'id="ragResults"', 'id="ragSources"', 'id="ragClear"'])
    assert.ok(html.includes(token), token);
  for (const fn of ['async function ragPaint()', 'async function ragIngestRun()', 'async function ragQueryRun()',
    'async function ragDeleteRun(id)', 'async function ragClearRun()'])
    assert.ok(html.includes(fn), fn);
  for (const api of ["api('rag/status')", "api('rag/sources')", "api('rag/ingest'", "api('rag/query'",
    "api('rag/delete'", "api('rag/clear'"])
    assert.ok(html.includes(api), api);
  assert.match(html, /const AI_TABS = \['chat', 'rag',/);
  assert.match(html, /if \(aiSubTab === 'rag' && typeof ragPaint === 'function'\) ragPaint\(\);/);
  assert.match(html, /ragDelete: b => ragDeleteRun\(b\.dataset\.id \|\| ''\)/);
  assert.match(html, /class="tablewrap" style="overflow-x:auto"><table class="ftable"/, 'sources table stays in a horizontal scroller');
  assert.match(html, /ask\(\{title: dt\('rag\.delete'/);
  assert.match(html, /ask\(\{title: dt\('rag\.clear'/);
  const i18n = read('app/src/main/assets/dashboard-i18n.js');
  const keys = ['ai.tab.rag', 'rag.title', 'rag.intro', 'rag.docTitle', 'rag.docPath', 'rag.docText',
    'rag.ingestConfirm', 'rag.ingest', 'rag.refresh', 'rag.queryLabel', 'rag.search', 'rag.sourcesTitle',
    'rag.clear', 'rag.statusLoading', 'rag.statusReady', 'rag.statusUnavailable', 'rag.unavailable',
    'rag.docs', 'rag.chunks', 'rag.embeddingsOff', 'rag.emptySources', 'rag.delete', 'rag.deleteAsk',
    'rag.clearAsk', 'rag.confirmRequired', 'rag.needText', 'rag.needQuery', 'rag.indexed', 'rag.deleted',
    'rag.cleared', 'rag.noEvidence', 'rag.resultsTitle', 'rag.score'];
  for (const key of keys) assert.equal(i18n.split(`'${key}'`).length - 1, 3, `${key} in en/ar/pt-BR`);
  assert.match(read('docs/ROADMAP.md'), /- \[x\] RAG-2/);
});

test('RAG card JS requires confirmation and renders honest citations', async () => {
  const html = read('app/src/main/assets/dashboard.html');
  const start = html.indexOf('async function ragIngestRun()');
  const end = html.indexOf('async function ragDeleteRun(');
  assert.ok(start > 0 && end > start, 'RAG functions exist');
  const code = html.slice(start, end);
  const setup = (answers = {}) => {
    const calls = [], toasts = [], paints = [];
    const els = {
      '#ragConfirm': {checked: false}, '#ragText': {value: 'Phone Server rotates SSH keys'},
      '#ragTitle': {value: 'Guide'}, '#ragPath': {value: 'docs/guide.md'},
      '#ragIngest': {disabled: false}, '#ragAsk': {disabled: false},
      '#ragQuery': {value: 'SSH keys'}, '#ragResults': {_html: ''},
    };
    const ctx = vm.createContext({
      $: sel => els[sel], val: id => els['#' + id]?.value ?? '',
      toast: (m, bad) => toasts.push({m, bad}),
      dt: (k, f) => f, esc: s => String(s),
      setHTML: (el, h) => { el._html = h; },
      ragPaint: () => paints.push(1),
      api: async (route, opts = {}) => { calls.push({route, opts}); return answers[route] || {}; },
    });
    vm.runInContext(code, ctx);
    return {ctx, els, calls, toasts, paints};
  };
  const denied = setup();
  await denied.ctx.ragIngestRun();
  assert.equal(denied.calls.length, 0, 'no request without confirmation');
  assert.equal(denied.toasts[0].bad, true);

  const ingest = setup();
  ingest.els['#ragConfirm'].checked = true;
  await ingest.ctx.ragIngestRun();
  assert.equal(ingest.calls[0].route, 'rag/ingest');
  assert.deepEqual(JSON.parse(JSON.stringify(ingest.calls[0].opts)), {
    method: 'POST', body: {title: 'Guide', path: 'docs/guide.md', text: 'Phone Server rotates SSH keys', confirm: true},
  });
  assert.equal(ingest.paints.length, 1, 'refreshes status/sources after indexing');

  const miss = setup({'rag/query': {insufficientEvidence: true, results: []}});
  await miss.ctx.ragQueryRun();
  assert.equal(miss.calls[0].route, 'rag/query');
  assert.match(miss.els['#ragResults']._html, /insufficient evidence/i);

  const hit = setup({'rag/query': {insufficientEvidence: false, results: [
    {title: 'Guide', path: 'docs/guide.md', heading: 'SSH', snippet: 'Phone Server rotates SSH keys', score: 0.9},
  ]}});
  await hit.ctx.ragQueryRun();
  assert.match(hit.els['#ragResults']._html, /Guide/);
  assert.match(hit.els['#ragResults']._html, /rotates SSH keys/);
  assert.match(hit.els['#ragResults']._html, /0\.90/);
});
