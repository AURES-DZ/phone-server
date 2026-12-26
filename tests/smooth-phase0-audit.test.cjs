'use strict';
// REQ-20261223-163 Phase 0: phone-side SMOOTH audit (audit only, no product code changes).
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');
const doc = read('docs/SMOOTH-PHASE0-AUDIT.md');
test('SMOOTH Phase 0 audit covers spec files, transport/auth, privacy and gaps', () => {
  for (const f of ['Mcp.kt', 'McpCore.kt', 'NotificationInbox.kt', 'NotificationRelayCore.kt',
    'Notify.kt', 'NotifyCore.kt', 'DashboardNotifyRoutes.kt', 'Cluster.kt', 'Http.kt',
    'docs/guides/mcp.md', 'docs/guides/notifications.md', 'AGENTS.md', 'docs/AGENT-PROMPT.md',
    'docs/EXECUTION-MASTER-LEDGER.md', 'docs/EXPERIENCE-MASTER-PLAN-2.0.md', 'docs/NOTES.md', 'docs/ROADMAP.md'])
    assert.ok(doc.includes(f), f);
  for (const token of ['1d3d934d8be6e5342a9b8d098c412bcb8abdc01b', '62de641', '12c0432',
    '/mcp/sse', 'Authorization: Bearer', 'NotificationRelayCore', 'default OFF', 'phoneserver-smooth/v1',
    'QR', 'NOT VERIFIED'])
    assert.ok(doc.includes(token), token);
  assert.match(doc, /Audit only|no product code/i);
  assert.match(read('docs/ROADMAP.md'), /SMOOTH-P0|REQ-20261223-163/);
});
