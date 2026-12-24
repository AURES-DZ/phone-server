'use strict';
// SMSUX-R1: messages are readable by default, conversations open in full, and every
// capability is honest about what Android lets Phone Server change.
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const {createMockServer} = require('./dashboard-mock/server.cjs');

const html = fs.readFileSync('app/src/main/assets/dashboard.html', 'utf8');
const i18n = fs.readFileSync('app/src/main/assets/dashboard-i18n.js', 'utf8');
const smsCore = fs.readFileSync('app/src/main/java/dev/phoneserver/SmsCore.kt', 'utf8');
const smsTest = fs.readFileSync('app/src/test/java/dev/phoneserver/SmsCoreTest.kt', 'utf8');
const telephony = fs.readFileSync('app/src/main/java/dev/phoneserver/PhoneTelephony.kt', 'utf8');
const routes = fs.readFileSync('app/src/main/java/dev/phoneserver/DashboardCallsMessagesRoutes.kt', 'utf8');

async function fixture(t) {
  const server = createMockServer({log: () => {}, delayMs: 1, jobStepMs: 1});
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  const base = `http://127.0.0.1:${server.address().port}`;
  t.after(() => { server.closeAllConnections(); server.close(); });
  const request = async (route, method = 'GET', body) => {
    const res = await fetch(base + '/api/' + route, {
      method,
      headers: {Authorization: 'Bearer demo', ...(body === undefined ? {} : {'Content-Type': 'application/json'})},
      body: body === undefined ? undefined : JSON.stringify(body),
    });
    return {status: res.status, data: await res.json()};
  };
  return {request};
}

test('full content is the default and the choice is remembered', () => {
  assert.match(smsCore, /const val DEFAULT_TIER = TIER_FULL/);
  assert.match(html, /sms: \{q: '', tier: stored\('ps\.smsTier'\) \|\| 'full'/);
  assert.match(html, /store\('ps\.smsTier', u\.tier\)/, 'the choice persists');
  assert.match(html, /COMMS_TIERS\.map\(t => `<option value="\$\{t\}"\$\{u\.tier === t \? ' selected' : ''\}>\$\{esc\(dt\('comms\.tier\.' \+ t, t\)\)\}/, 'tier labels are translated');
  assert.match(html, /'comms\.tier\.' \+ u\.tier \+ '\.hint'/, 'each tier explains itself');
});

test('a conversation opens with every message field and bilingual text direction', () => {
  assert.match(html, /function smsThreadHtml\(address\)/);
  assert.match(html, /function smsMessageHtml\(m\)/);
  for (const field of ['commsWhen(m.time)', "'comms.tier.' + tier", "comms.unread", 'm.body || m.code']) {
    assert.ok(html.includes(field), `the message shows ${field}`);
  }
  assert.match(html, /class="sms-body" dir="auto"/, 'Arabic and Latin bodies keep their own direction');
  assert.match(html, /esc\(m\.body \|\| m\.code \|\| ''\)/, 'the body is escaped');
  assert.match(html, /data-act="smsOpen"/);
  assert.match(html, /data-act="smsBack"/);
});

test('every capability is wired and destructive ones confirm', () => {
  for (const act of ['smsRead', 'smsDel', 'smsDelConv', 'smsDefaultApp', 'smsReply']) assert.match(html, new RegExp(`data-act="${act}"|${act}\\(b\\)|${act}\\(\\)`), act);
  assert.match(html, /async smsDel\(b\) \{[\s\S]{0,200}await ask\(/, 'a message delete asks first');
  assert.match(html, /async smsDelConv\(b\) \{[\s\S]{0,200}await ask\(/, 'a conversation delete asks first');
  assert.match(html, /api\('phone\/messages\/read'/, 'read state uses the real route');
  assert.match(html, /api\('phone\/messages\/delete'/, 'delete uses the real route');
  assert.match(html, /api\('phone\/messages\/default-app'/, 'the default-app shortcut is real');
  assert.match(html, /commsExport\('messages\.csv'/, 'export stays');
});

test('the backend deletes honestly and audits without content', () => {
  assert.match(smsCore, /fun opPlan\(isDefaultSmsApp: Boolean, target: OpTarget, id: Long\? = null\): OpPlan/);
  assert.match(smsTest, /inboxOperationsFollowTheDefaultSmsAppRule/);
  assert.match(telephony, /fun deleteSms\(actor: String, id: Long, targetText: String\?, address: String\?\): JSONObject/);
  assert.match(telephony, /systemCopyStays", true/, 'the local route says the system copy stays');
  assert.match(telephony, /isDefaultSmsApp\(\)/, 'the system-provider route requires being the default app');
  assert.match(telephony, /SmsCore\.maskAddress\(addr\)/, 'the audit keeps only the masked address');
  for (const kind of ['sms.delete', 'sms.readState']) {
    const at = telephony.indexOf(`put("kind", "${kind}")`);
    assert.ok(at > 0, kind);
    assert.doesNotMatch(telephony.slice(at, at + 500), /put\("body"/, `the ${kind} audit has no body`);
  }
  assert.match(routes, /listOf\("phone", "messages", "delete"\)/);
  assert.match(routes, /listOf\("phone", "messages", "read"\)/);
  assert.match(routes, /listOf\("phone", "messages", "default-app"\)/);
});

test('the message labels exist exactly once in each catalogue', () => {
  const sections = {
    en: i18n.slice(i18n.indexOf('en: {'), i18n.indexOf('ar: {')),
    ar: i18n.slice(i18n.indexOf('ar: {'), i18n.indexOf("'pt-BR': {")),
    'pt-BR': i18n.slice(i18n.indexOf("'pt-BR': {"), i18n.lastIndexOf('}')),
  };
  const keys = ['comms.tier.full', 'comms.tier.metadata', 'comms.tier.otp', 'comms.tier.full.hint', 'comms.tier.metadata.hint',
    'comms.tier.otp.hint', 'comms.unread', 'comms.markRead', 'comms.markUnread', 'comms.deleteConversation',
    'comms.deleteMessageAsk', 'comms.deleteMessageText', 'comms.deleted', 'comms.deletedLocal', 'comms.readSaved',
    'comms.opFailed', 'comms.smsNotDefault', 'comms.makeSmsApp', 'comms.defaultOpened'];
  for (const [lang, src] of Object.entries(sections)) {
    for (const key of keys) assert.equal(src.split(`'${key}':`).length - 1, 1, `${lang} has exactly one ${key}`);
  }
  assert.match(sections.ar, /'comms\.tier\.full': '[^']*الكامل/, 'Arabic tier label is translated');
});

test('the mock serves ids and answers read/delete/default honestly', async t => {
  const f = await fixture(t);
  const list = await f.request('phone/messages?tier=full');
  assert.equal(list.status, 200);
  assert.equal(list.data.isDefaultSmsApp, false, 'the mock is not the default SMS app');
  assert.ok(list.data.messages.every(m => Number.isInteger(m.id) && 'read' in m));

  const bad = await f.request('phone/messages/read', 'POST', {id: 0, read: true});
  assert.equal(bad.status, 400, 'an invalid id is refused');
  const read = await f.request('phone/messages/read', 'POST', {id: 101, read: true});
  assert.equal(read.data.route, 'local');
  assert.equal(read.data.systemCopyStays, true);

  const del = await f.request('phone/messages/delete', 'POST', {id: 101, target: 'message'});
  assert.equal(del.data.systemCopyStays, true, 'the system copy is never claimed deleted');
  const conv = await f.request('phone/messages/delete', 'POST', {target: 'conversation', address: '+213555010203'});
  assert.equal(conv.data.ok, true);
  const noAddress = await f.request('phone/messages/delete', 'POST', {target: 'conversation'});
  assert.equal(noAddress.status, 400);

  const app = await f.request('phone/messages/default-app', 'POST', {});
  assert.equal(app.data.opened, true);
});
