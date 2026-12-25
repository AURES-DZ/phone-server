'use strict';
// MSC-R1 P2a: one normalized read over this phone's real providers.
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const {createMockServer} = require('./dashboard-mock/server.cjs');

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

test('the route merges all three real providers through CommsCore', () => {
  assert.match(routes, /listOf\("phone", "comms"\)/);
  assert.match(routes, /CommsCore\.fromCall/);
  assert.match(routes, /CommsCore\.fromMessage/);
  assert.match(routes, /CommsCore\.fromNotification/);
  assert.match(routes, /CommsCore\.merge\(items\)/);
  assert.match(routes, /CommsCore\.counts\(merged\)/);
  assert.match(routes, /NotificationInbox\.load\(ctx\)/);
});

test('the Communications section has exactly one nav entry and a deep link', () => {
  const html = fs.readFileSync('app/src/main/assets/dashboard.html', 'utf8');
  assert.equal((html.match(/href="#comms" data-tab="comms"/g) || []).length, 1, 'one sidebar entry');
  assert.match(html, /<section data-view="comms" class="hidden">/);
  assert.match(html, /registerPage\('comms', renderComms, 10000\)/);
  assert.match(html, /\bcomms: \{label: 'nav\.comms', parent: 'devices'\}/, 'breadcrumb registered');
  assert.match(html, /api\('phone\/comms\/cluster\?' \+ qs, \{local: true\}\)/, 'reads the cluster merge');
  assert.match(html, /data-i18n="comms\.title"/);
});

test('the active-call banner is read-only and device-attributed', () => {
  const html = fs.readFileSync('app/src/main/assets/dashboard.html', 'utf8');
  assert.match(html, /id="commsCallBanner"/);
  assert.match(html, /x\.callState === 'offhook' \|\| x\.callState === 'ringing'/);
  assert.match(html, /comms\.inCallBanner/);
  assert.match(html, /comms\.ringingBanner/);
  assert.doesNotMatch(html.split('commsCallBanner')[1].slice(0, 900), /hangup|speaker.*button/i);
});

test('call-log deletion is honest unless Phone Server is the default dialer', async () => {
  const telephony = fs.readFileSync('app/src/main/java/dev/phoneserver/PhoneTelephony.kt', 'utf8');
  assert.match(telephony, /fun deleteCallLog\(actor: String, id: Long\)/);
  assert.match(telephony, /isDefaultDialerApp/);
  assert.match(telephony, /phone\.calllog\.op\.notDefault/);
  assert.match(telephony, /calllog\.delete/);
  const routes = fs.readFileSync('app/src/main/java/dev/phoneserver/DashboardCallsMessagesRoutes.kt', 'utf8');
  assert.match(routes, /listOf\("phone", "calllog", "delete"\)/);
});

test('the section sub-navigation deep-links to the real panes, no duplicates', () => {
  const html = fs.readFileSync('app/src/main/assets/dashboard.html', 'utf8');
  for (const href of ['#phone/messages', '#phone/calllog', '#phone/notifications', '#devices', '#settings/server']) {
    assert.ok(html.includes(`href="${href}"`), href);
  }
  assert.match(html, /id="commsListenerBanner"/);
  assert.match(html, /comms\.listenerOff/);
  assert.match(html, /st\.notificationAccess/, 'listener state comes from the real status route');
});

test('the aggregate strip reads counts, devices and retention', () => {
  const html = fs.readFileSync('app/src/main/assets/dashboard.html', 'utf8');
  assert.match(html, /id="commsAgg"/);
  assert.match(html, /comms\.devicesOnline/);
  assert.match(html, /comms\.retention/);
  assert.match(html, /d\.counts/);
});

test('the mock comms read is merged, filtered and counted', async t => {
  const f = await fixture(t);
  const all = await f.request('phone/comms');
  assert.equal(all.status, 200);
  assert.equal(all.data.items.length, 3);
  assert.equal(all.data.items[0].kind, 'message', 'newest first');
  assert.equal(all.data.counts.messages, 1);
  assert.equal(all.data.counts.unread, 1);
  for (const item of all.data.items) {
    assert.ok(item.id && item.deviceId && item.sourceRef && item.state, 'contract fields present');
  }
  const cluster = await f.request('phone/comms/cluster');
  assert.equal(cluster.data.devices.length, 3);
  assert.equal(cluster.data.devices[2].online, false, 'an offline peer is listed, never hidden');
  assert.equal(cluster.data.items[1].state, 'stale', 'peer data past the window is stale');
  assert.equal(cluster.data.items[1].deviceName, 'Kitchen Phone');
  assert.equal(cluster.data.devices[1].callState, 'offhook', 'peer call state rides the devices list');
  assert.equal(cluster.data.retention.notificationsDays, 30);
  const calls = await f.request('phone/comms?kind=call');
  assert.equal(calls.data.items.length, 1);
  assert.equal(calls.data.items[0].kind, 'call');
});
