'use strict';
// CALLSUX-R1: Calls, Messages and Notifications are one clear surface each. These guards
// keep the behaviour honest: numbers stay masked until an explicit reveal, filters survive
// the poll, and every action reuses an existing guarded route (nothing calls ACTION_CALL or
// sends an SMS directly from the dashboard).
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');

const read = f => fs.readFileSync(f, 'utf8');
const html = read('app/src/main/assets/dashboard.html');
const i18n = read('app/src/main/assets/dashboard-i18n.js');
const between = (a, b) => html.slice(html.indexOf(a), html.indexOf(b));

test('call log keeps masking by default and offers search, filters, reveal, export and paging', () => {
  const body = between('async function renderCallLog()', 'async function renderTelAudit()');
  assert.match(body, /phone\/calllog\?limit=\$\{u\.limit\}&windowDays=\$\{u\.windowDays\}/);
  assert.match(body, /u\.type !== 'all' \? `&type=\$\{encodeURIComponent\(u\.type\)\}` : ''/);
  assert.match(body, /u\.reveal \? '&reveal=1' : ''/, 'reveal is opt-in, never the default');
  for (const id of ['callsSearch', 'callsType', 'callsWindow', 'callsReveal', 'callsExport']) {
    assert.match(body, new RegExp(`id="${id}"`), `missing control ${id}`);
  }
  assert.match(body, /aria-pressed="\$\{u\.reveal\}"/, 'reveal reports its state');
  assert.match(body, /data-act="telPermissions"/, 'a permission refusal stays actionable');
  assert.match(html, /x\.masked \? '' : `<button[^>]*data-act="callBack"/, 'call back only when the number is visible');
});

test('filters live outside the DOM so the 5 s poll cannot reset them, and the toolbar is built once', () => {
  assert.match(html, /const comms = \{\s*calls: \{q: '', type: 'all', windowDays: 30, reveal: false/);
  assert.match(html, /function commsChrome\(box, key, html\) \{\s*if \(box\.dataset\.chrome === key\) return false;/);
  assert.match(html, /commsChrome\(box, 'calls'/);
  assert.match(html, /commsChrome\(box, 'sms'/);
  assert.match(html, /commsChrome\(box, 'notif'/);
});

test('messages are grouped per sender and the read stays within the minimization tiers', () => {
  const body = between('async function renderSmsInbox()', 'function renderCallLogData');
  assert.match(body, /phone\/messages\?tier=\$\{encodeURIComponent\(u\.tier\)\}&limit=\$\{u\.limit\}/);
  assert.match(body, /u\.q \? `&q=\$\{encodeURIComponent\(u\.q\)\}` : ''/);
  assert.match(html, /function messageGroups\(rows\)/);
  assert.match(html, /data-act="smsReply" data-address=/);
  assert.match(html, /comms\.tierHint/, 'search limited to Full/Metadata is explained');
  // The composer and dialer keep using the guarded phone routes; no direct telephony intent.
  assert.match(html, /api\('phone\/sms', \{method: 'POST'/);
  assert.match(html, /api\('phone\/call', \{method: 'POST'/);
});

test('notifications are grouped per app with policy, dismiss and a confirmed bulk clear', () => {
  assert.match(html, /function notifGroupsHtml\(d, pol, sum\)/);
  assert.match(html, /notifications\?limit=100\$\{n\.app !== 'all'/);
  assert.match(html, /data-act="notifDismiss" data-key=/);
  assert.match(html, /data-act="notifDismissAll" data-pkg=/);
  assert.match(html, /async notifDismissAll\(b\) \{[\s\S]*?await ask\(/, 'bulk dismiss confirms first');
  assert.match(html, /data-act="notifPolicy" data-pkg=[\s\S]*?data-mode="mute"/);
  assert.match(html, /aria-pressed="\$\{!muted\}"/, 'policy buttons report their state');
});

test('the new surfaces are accessible: live regions, labelled controls and text beside colour', () => {
  assert.match(html, /id="callsList" role="region" aria-live="polite"/);
  assert.match(html, /id="smsList" role="region" aria-live="polite"/);
  assert.match(html, /id="notifList" role="region" aria-live="polite"/);
  assert.match(html, /role="search"/);
  assert.match(html, /class="badge \$\{commsTone\(x\.type\)\}">\$\{esc\(x\.type/, 'the badge carries the type text, not only a colour');
  assert.match(html, /aria-label="\$\{esc\(dt\('comms\.dismiss'/, 'icon-only dismiss is named');
});

test('every CALLSUX label exists in en, ar and pt', () => {
  for (const key of ['comms.search', 'comms.allTypes', 'comms.days', 'comms.window', 'comms.reveal', 'comms.hide',
    'comms.refresh', 'comms.export', 'comms.loadMore', 'comms.loading', 'comms.noMatch', 'comms.showing',
    'comms.masked', 'comms.callBack', 'comms.callBackReady', 'comms.reply', 'comms.dismiss', 'comms.clearApp',
    'comms.clearConfirm', 'comms.cleared', 'comms.mutedOnly', 'comms.allApps', 'comms.tierHint']) {
    assert.equal(i18n.split(`'${key}'`).length - 1, 3, `${key} in en/ar/pt`);
  }
});
