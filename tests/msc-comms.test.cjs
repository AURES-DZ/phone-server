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

test('inbox filters: direction=missed on both routes, Missed+Alerts options, debounced search', async t => {
  // Real routes filter by direction (missed calls) as well as kind.
  assert.match(routes, /r\.query\["direction"\]/);
  assert.match(routes, /\.filter \{ dirFilter\.isEmpty\(\) \|\| it\.direction == dirFilter \}/);
  const html = fs.readFileSync('app/src/main/assets/dashboard.html', 'utf8');
  const i18n = fs.readFileSync('app/src/main/assets/dashboard-i18n.js', 'utf8');
  // The kind filter carries its own label (not the SMS minimization tier key).
  const kindField = html.slice(html.indexOf('id="commsKind"') - 200, html.indexOf('id="commsKind"'));
  assert.match(kindField, /data-i18n="comms\.kind"/);
  assert.doesNotMatch(kindField, /phone\.messages\.tier/);
  for (const [value, key] of [['missed', 'comms.kind.missed'], ['alert', 'comms.kind.alert'], ['message', 'comms.kind.message'], ['notification', 'comms.kind.notification'], ['call', 'comms.kind.call']])
    assert.ok(html.includes(`value="${value}" data-i18n="${key}"`), `${value} option with ${key}`);
  for (const key of ['comms.kind', 'comms.kind.missed', 'comms.kind.alert'])
    assert.equal(i18n.split(`'${key}'`).length - 1, 3, `${key} in en/ar/pt-BR`);
  // Missed rides the direction parameter; other kinds ride kind.
  assert.match(html, /u\.kind === 'missed'\) qs\.set\('direction', 'missed'\)/);
  // Search is debounced on input, not fired on change.
  assert.match(html, /commsQ\.addEventListener\('input'/);
  assert.match(html, /setTimeout\(\(\) => \{ commsBox\.q = commsQ\.value\.trim\(\); renderComms\(\); \}, 300\)/);
  assert.doesNotMatch(html, /commsQ\.addEventListener\('change'/);
  // Mock parity: direction filter returns only the missed call; alerts filter by kind.
  const f = await fixture(t);
  const missed = await f.request('phone/comms?direction=missed');
  assert.equal(missed.status, 200);
  assert.ok(missed.data.items.length >= 1 && missed.data.items.every(x => x.direction === 'missed'), 'only missed items');
  assert.equal(missed.data.counts.missed, missed.data.items.length);
  const alerts = await f.request('phone/comms?kind=alert');
  assert.equal(alerts.status, 200);
  assert.ok(alerts.data.items.every(x => x.kind === 'alert'), 'alert kind filter');
  const clusterMissed = await f.request('phone/comms/cluster?direction=missed');
  assert.ok(clusterMissed.data.items.every(x => x.direction === 'missed'), 'cluster direction filter');
});

test('S6 retention: validated persisted config, route and UI card', async t => {
  const core = fs.readFileSync('app/src/main/java/dev/phoneserver/NotificationInboxCore.kt', 'utf8');
  const inbox = fs.readFileSync('app/src/main/java/dev/phoneserver/NotificationInbox.kt', 'utf8');
  assert.match(core, /fun retentionConfig\(/);
  assert.match(core, /notificationsDays/);
  assert.match(core, /1\.\.365|in 1\.\.365/);
  assert.match(inbox, /fun retention\(context: Context\): NotificationInboxCore\.Config/);
  assert.match(inbox, /fun saveRetention\(context: Context, body: JSONObject\)/);
  assert.match(inbox, /NotificationInboxCore\.add\(inbox, entry, retention\(context\)\)/, 'capture uses the persisted retention');
  assert.match(routes, /listOf\("phone", "comms", "retention"\)/);
  assert.match(routes, /comms\.retention\.set/);
  const html = fs.readFileSync('app/src/main/assets/dashboard.html', 'utf8');
  assert.match(html, /id="commsRetentionCard"/);
  for (const id of ['commsRetDays', 'commsRetMax', 'commsRetPerApp'])
    assert.ok(html.includes(`id="${id}"`), id);
  assert.match(html, /data-act="commsRetentionSave"/);
  const i18n = fs.readFileSync('app/src/main/assets/dashboard-i18n.js', 'utf8');
  for (const key of ['comms.retention.title', 'comms.retention.hint', 'comms.retention.days', 'comms.retention.max', 'comms.retention.perApp', 'comms.retention.save', 'comms.retention.saved'])
    assert.equal(i18n.split(`'${key}'`).length - 1, 3, `${key} in en/ar/pt-BR`);
  const f = await fixture(t);
  const g0 = await f.request('phone/comms/retention');
  assert.equal(g0.status, 200);
  assert.equal(g0.data.retention.notificationsDays, 30);
  const bad = await f.request('phone/comms/retention', 'POST', {notificationsDays: 0});
  assert.equal(bad.status, 400);
  const bad2 = await f.request('phone/comms/retention', 'POST', {notificationsMax: 5});
  assert.equal(bad2.status, 400);
  const ok = await f.request('phone/comms/retention', 'POST', {notificationsDays: 14, notificationsMax: 800, perAppMax: 60});
  assert.equal(ok.status, 200);
  assert.equal(ok.data.retention.notificationsDays, 14);
  assert.equal(ok.data.retention.notificationsMax, 800);
  assert.equal(ok.data.retention.perAppMax, 60);
  const g1 = await f.request('phone/comms/retention');
  assert.equal(g1.data.retention.notificationsDays, 14);
  const cluster = await f.request('phone/comms/cluster');
  assert.equal(cluster.data.retention.notificationsDays, 14, 'comms header reads the persisted retention');
});

test('S5 Devices: per-phone cards from real cluster state and comms counts', async t => {
  const html = fs.readFileSync('app/src/main/assets/dashboard.html', 'utf8');
  const i18n = fs.readFileSync('app/src/main/assets/dashboard-i18n.js', 'utf8');
  assert.match(html, /id="commsDevices"/);
  assert.match(html, /function renderCommsDevices\(/);
  assert.match(html, /api\('cluster', \{local: true\}/, 'device cards merge real cluster state');
  assert.match(html, /api\('phone\/comms\/cluster\?' \+ qs, \{local: true\}\)/);
  assert.match(html, /data-act="commsDeviceOnly"/);
  assert.match(html, /data-act="commsDeviceOpen"/);
  assert.match(html, /data-act="commsDeviceRefresh"/);
  assert.match(html, /comms\.devices\.online/);
  assert.match(html, /comms\.devices\.offline/);
  assert.match(html, /comms\.devices\.lastSeen/);
  assert.match(html, /comms\.devices\.unreadCount/);
  assert.match(html, /comms\.devices\.missedCount/);
  assert.match(html, /commsDeviceOnly\(b\)/);
  assert.match(html, /commsDeviceOpen\(b\)/);
  for (const key of ['comms.devices.title', 'comms.devices.online', 'comms.devices.offline', 'comms.devices.version', 'comms.devices.battery', 'comms.devices.lastSeen', 'comms.devices.unreadCount', 'comms.devices.missedCount', 'comms.devices.inboxOnly', 'comms.devices.details', 'comms.devices.refresh', 'comms.devices.noDevices', 'comms.devices.callState'])
    assert.equal(i18n.split(`'${key}'`).length - 1, 3, `${key} in en/ar/pt-BR`);
  // Real data source: the cluster payload carries status/battery and comms devices carry callState.
  const f = await fixture(t);
  const c = await f.request('cluster');
  assert.equal(c.status, 200);
  assert.ok(c.data.self && c.data.self.status && typeof c.data.self.status.battery === 'number', 'self status has battery');
  assert.ok(Array.isArray(c.data.members) && c.data.members.length >= 2, 'members present');
  const comms = await f.request('phone/comms/cluster');
  assert.ok(comms.data.devices.every(x => 'online' in x && 'callState' in x), 'comms devices carry presence + call state');
});

test('Playwright comms matrix covers 360/412 x ar/en x light/dark screens without fake pass', () => {
  const visual = fs.readFileSync('tests/dashboard-mock/visual-check.cjs', 'utf8');
  assert.match(visual, /async function runCommsMatrix\(/);
  assert.match(visual, /widths: \[360, 412\]/);
  assert.match(visual, /langs: \['en', 'ar'\]/);
  assert.match(visual, /themes: \['light', 'dark'\]/);
  for (const screen of ['inbox', 'messages', 'calls', 'notifications', 'devices', 'settings'])
    assert.ok(visual.includes(`${screen}: '`), `screen ${screen} mapped to its hash`);
  assert.match(visual, /comms-\$\{screen\}-\$\{w\}-\$\{lang\}-\$\{theme\}\.png/);
  assert.match(visual, /window\.DashboardI18n\.setLanguage\(lang\)|ps\.lang/);
  assert.match(visual, /scrollWidth > .*innerWidth|scrollWidth/, 'overflow checked per screen');
  assert.match(visual, /console\.error|pageerror/, 'console/page errors captured');
  assert.match(visual, /commsMatrix/);
  assert.match(visual, /if \(!commsMatrix\.pass\) issues\.push\(JSON\.stringify\(\{commsMatrix\}\)\)/);
  // Screens must be reachable deep links already pinned by the spec/sub-nav.
  const html = fs.readFileSync('app/src/main/assets/dashboard.html', 'utf8');
  for (const hash of ['#comms', '#phone/messages', '#phone/calllog', '#phone/notifications', '#devices', '#settings/server'])
    assert.ok(html.includes(`href="${hash}"`) || hash === '#comms');
});
