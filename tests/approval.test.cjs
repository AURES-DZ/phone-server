'use strict';
// APPROVE-R1: one-time approval for calls and messages is a setting, defaults to ask,
// and never skips a permission or an audit.
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const {createMockServer} = require('./dashboard-mock/server.cjs');

const html = fs.readFileSync('app/src/main/assets/dashboard.html', 'utf8');
const i18n = fs.readFileSync('app/src/main/assets/dashboard-i18n.js', 'utf8');
const config = fs.readFileSync('app/src/main/java/dev/phoneserver/Config.kt', 'utf8');
const telephony = fs.readFileSync('app/src/main/java/dev/phoneserver/PhoneTelephony.kt', 'utf8');
const core = fs.readFileSync('app/src/main/java/dev/phoneserver/ApprovalCore.kt', 'utf8');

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

test('the setting is persisted and defaults to ask', () => {
  assert.match(config, /var sensitiveApproval: String/);
  assert.match(config, /ApprovalCore\.normalize\(prefs\.getString\("sensitive_approval", ApprovalCore\.ASK\)\)/, 'ask is the default');
  assert.match(core, /const val ASK = "ask"/);
  assert.match(core, /const val APPROVED = "approved"/);
});

test('the telephony path consults the decision for calls and SMS but keeps every check', () => {
  const decisions = telephony.split('ApprovalCore.decide(').length - 1;
  assert.equal(decisions, 2, 'one decision for calls, one for SMS');
  assert.match(telephony, /if \(!callPlacementEnabled\(\)\)/, 'placement is still required');
  assert.match(telephony, /granted\(Manifest\.permission\.CALL_PHONE\)/, 'call permission is still required');
  assert.match(telephony, /granted\(Manifest\.permission\.SEND_SMS\)/, 'SMS permission is still required');
  assert.match(telephony, /PhoneCallCore\.rateAllowed/, 'rate limits still apply');
  for (const audit of ['put("actor", actor)', 'put("approval", ApprovalCore.APPROVED)', 'PhoneCallCore.audit', 'SmsCore.maskAddress']) {
    assert.ok(telephony.includes(audit), `the direct path still audits: ${audit}`);
  }
});

test('the dashboard exposes one switch and reads the saved value', () => {
  assert.match(html, /id="sensitiveApproval" data-act="sensitiveApproval"/);
  assert.match(html, /data-act="sensitiveApproval"/);
  assert.match(html, /body: \{sensitiveApproval: on \? 'approved' : 'ask'\}/);
  assert.match(html, /\$\('#sensitiveApproval'\)\?\.setAttribute\?\.\('aria-checked', String\(data\.sensitiveApproval === 'approved'\)\)/);
  assert.match(html, /if \(btn\.getAttribute\?\.\('role'\) === 'switch'\) return;/, 'a switch keeps its own face');
});

test('the approval labels exist exactly once in each catalogue', () => {
  const sections = {
    en: i18n.slice(i18n.indexOf('en: {'), i18n.indexOf('ar: {')),
    ar: i18n.slice(i18n.indexOf('ar: {'), i18n.indexOf("'pt-BR': {")),
    'pt-BR': i18n.slice(i18n.indexOf("'pt-BR': {"), i18n.lastIndexOf('}')),
  };
  const keys = ['approval.title', 'approval.hint', 'approval.on', 'approval.off', 'phone.call.done', 'phone.sms.sent'];
  for (const [lang, src] of Object.entries(sections)) {
    for (const key of keys) assert.equal(src.split(`'${key}':`).length - 1, 1, `${lang} has exactly one ${key}`);
  }
  assert.match(sections.ar, /'approval\.title': '[^']*موافقة/, 'Arabic title is translated');
});

test('the mock keeps ask by default, saves approved and answers the call/SMS routes', async t => {
  const f = await fixture(t);
  const before = await f.request('settings');
  assert.equal(before.data.sensitiveApproval, 'ask', 'the default never changes by itself');

  const askCall = await f.request('phone/call', 'POST', {number: '+213555000000', place: false});
  assert.equal(askCall.data.approved, false);
  assert.equal(askCall.data.confirm, 'on-phone');

  const bad = await f.request('settings', 'POST', {sensitiveApproval: 'always'});
  assert.equal(bad.status, 400);

  const saved = await f.request('settings', 'POST', {sensitiveApproval: 'approved'});
  assert.equal(saved.status, 200);
  assert.equal((await f.request('settings')).data.sensitiveApproval, 'approved');

  const directCall = await f.request('phone/call', 'POST', {number: '+213555000000', place: false});
  assert.equal(directCall.data.approved, true);
  assert.equal(directCall.data.confirm, 'not-needed');
  const directSms = await f.request('phone/sms', 'POST', {address: '+213555000000', body: 'hello'});
  assert.equal(directSms.data.approved, true);
  const emptySms = await f.request('phone/sms', 'POST', {address: '+213555000000', body: ''});
  assert.equal(emptySms.status, 400, 'an empty SMS is still refused');

  await f.request('settings', 'POST', {sensitiveApproval: 'ask'});
  const backToAsk = await f.request('phone/call', 'POST', {number: '+213555000000', place: false});
  assert.equal(backToAsk.data.approved, false, 'switching back takes effect immediately');
});
