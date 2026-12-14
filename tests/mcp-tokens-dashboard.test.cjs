// Run with node --test tests/mcp-tokens-dashboard.test.cjs (no dependencies).
// Guards the MCP page's scoped-token UI (1.0.46): the token table shows scopes/last-used/expiry and
// the create/edit dialog posts scopes + expiresDays + optional project to /api/mcp/tokens(*).
const {test} = require('node:test');
const assert = require('node:assert/strict');
const vm = require('node:vm');
const fs = require('node:fs');
const html = fs.readFileSync('app/src/main/assets/dashboard.html', 'utf8');
const full = html.split('<script>')[2].split('</script>')[0];

function setup() {
  const els = {};
  const mk = id => els[id] ||= {id, value: '', options: [], innerHTML: '', textContent: ''};
  const requests = [];
  const tokens = [
    {label: 'ops', project: '', hint: 'aabbccddeeff', created: 1, scopes: ['read', 'write', 'cluster'], lastUsed: 5, expiresAt: null, expired: false},
    {label: 'ci', project: 'demo', hint: '112233445566', created: 2, scopes: ['read'], lastUsed: 0, expiresAt: Date.now() - 1000, expired: true},
  ];
  const mcpx = {s: {projectTokens: tokens, scopes: ['read', 'write', 'shell', 'git']}, newProjectToken: null};
  const form = {
    innerHTML: '',
    elements: {},
    querySelectorAll: sel => sel === 'input[name="sc"]:checked' ? [{value: 'read'}, {value: 'shell'}] : [],
    replaceChildren() { this.innerHTML = ''; },
  };
  const dlg = {onclose: null, returnValue: '', showModal() {}};
  const context = vm.createContext({
    $: sel => sel === '#modal' ? dlg : sel === '#modalForm' ? form : mk(sel.replace(/^#/, '')),
    esc: s => String(s), dt: (k, f) => f, icon: () => '', copyText() {},
    setHTML: (el, html) => { el.innerHTML = html; },
    dateFmt: {format: () => 'date'},
    api: async (path, opts = {}) => {
      requests.push({path, opts});
      if (path === 'mcp/tokens' && opts.method === 'POST') return {token: 'ps_new', label: opts.body.label};
      if (path === 'mcp/settings') return mcpx.s;
      return {ok: true};
    },
    toast() {},
    mcpx,
  });
  return {els, form, dlg, requests, mcpx, run: code => vm.runInContext(code, context), context};
}

test('the token table renders scopes, last used, expiry and the edit/revoke actions', () => {
  const t = setup();
  const draw = full.slice(full.indexOf('function drawMcpProjectTokens()'), full.indexOf('/** Create/edit dialog'));
  assert.ok(draw.length > 100);
  vm.runInContext(draw, t.context);
  vm.runInContext('drawMcpProjectTokens()', t.context);
  const out = t.els.mcpProjectTokens.innerHTML;
  assert.match(out, /ops/);
  assert.match(out, /badge plain mono"[^>]*>read</);           // scope badges
  assert.match(out, /badge plain mono"[^>]*>cluster</);
  assert.match(out, /whole server/);                      // empty project
  assert.match(out, /demo/);                              // project token
  assert.match(out, /never/);                             // no expiry
  assert.match(out, /expired/);                           // the expired token is marked
  assert.match(out, /data-act="mcpEditToken" data-label="ops"/);
  assert.match(out, /data-act="mcpRevokeProject" data-label="ci"/);
  assert.match(out, /data-act="mcpTokNew"/);
});

test('the create dialog posts label, scopes (read always included), project and expiresDays', async () => {
  const t = setup();
  const dlgFn = full.slice(full.indexOf('function mcpTokDialog('), full.indexOf('function drawMcpTools()'));
  vm.runInContext(dlgFn, t.context);
  vm.runInContext('mcpTokDialog(null)', t.context);
  // Scope checkboxes for the whole catalogue, read locked on; days input present.
  assert.match(t.form.innerHTML, /name="sc" value="read" checked disabled/);
  assert.match(t.form.innerHTML, /name="sc" value="shell"/);
  assert.match(t.form.innerHTML, /name="tokDays"/);
  assert.match(t.form.innerHTML, /name="tokLabel"/);
  // Simulate OK with a label, empty project (server-wide) and 30 days.
  t.form.elements = {tokLabel: {value: 'ops2'}, tokProject: {value: ''}, tokDays: {value: '30'}};
  t.dlg.returnValue = 'ok';
  await t.dlg.onclose();
  const req = t.requests.find(r => r.path === 'mcp/tokens' && r.opts.method === 'POST');
  assert.ok(req, 'a POST to mcp/tokens was made');
  assert.equal(req.opts.body.label, 'ops2');
  assert.equal(req.opts.body.project, '');
  assert.deepEqual(JSON.parse(JSON.stringify(req.opts.body.scopes)), ['read', 'shell']);
  assert.equal(req.opts.body.expiresDays, 30);
  assert.equal(t.mcpx.newProjectToken, 'ps_new', 'the one-time secret is shown');
});

test('the edit dialog updates an existing token through tokens/update without a new secret', async () => {
  const t = setup();
  const dlgFn = full.slice(full.indexOf('function mcpTokDialog('), full.indexOf('function drawMcpTools()'));
  vm.runInContext(dlgFn, t.context);
  vm.runInContext('mcpTokDialog(mcpx.s.projectTokens[0])', t.context);
  assert.doesNotMatch(t.form.innerHTML, /name="tokLabel"/, 'editing never re-asks the label');
  assert.match(t.form.innerHTML, /name="tokProject"[^>]*value=""/);
  t.form.elements = {tokProject: {value: 'demo'}, tokDays: {value: '0'}};
  t.dlg.returnValue = 'ok';
  await t.dlg.onclose();
  const req = t.requests.find(r => r.path === 'mcp/tokens/update');
  assert.ok(req, 'a POST to mcp/tokens/update was made');
  assert.equal(req.opts.body.label, 'ops');
  assert.equal(req.opts.body.project, 'demo');
  assert.deepEqual(JSON.parse(JSON.stringify(req.opts.body.scopes)), ['read', 'shell']);
  assert.equal(req.opts.body.expiresDays, 0, '0 clears the expiry');
  assert.equal(t.mcpx.newProjectToken, null, 'no new secret on edit');
});

test('cancelling the dialog posts nothing', async () => {
  const t = setup();
  const dlgFn = full.slice(full.indexOf('function mcpTokDialog('), full.indexOf('function drawMcpTools()'));
  vm.runInContext(dlgFn, t.context);
  vm.runInContext('mcpTokDialog(null)', t.context);
  t.dlg.returnValue = 'cancel';
  await t.dlg.onclose();
  assert.equal(t.requests.length, 0);
});
