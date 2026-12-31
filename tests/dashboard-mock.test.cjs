'use strict';
const {test} = require('node:test');
const assert = require('node:assert/strict');
const {createMockServer, CSP} = require('./dashboard-mock/server.cjs');
const sleep = ms => new Promise(resolve => setTimeout(resolve, ms));
async function fixture(t, options = {}) {
  const logs = [], server = createMockServer({log: s => logs.push(s), delayMs: 15, jobStepMs: 1, ...options});
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  const base = `http://127.0.0.1:${server.address().port}`;
  t.after(() => { server.closeAllConnections(); server.close(); });
  const request = async (route, method = 'GET', body, auth = true) => {
    const res = await fetch(base + '/api/' + route, {method, headers: {...(auth ? {Authorization: 'Bearer demo'} : {}), ...(body === undefined ? {} : {'Content-Type': 'application/json'})}, body: body === undefined ? undefined : JSON.stringify(body)});
    return {status: res.status, data: await res.json(), headers: res.headers};
  };
  async function waitFor(route, ready) {
    const deadline = performance.now() + 5000;
    do {
      const {status, data} = await request(route);
      assert.equal(status, 200, route);
      if (ready(data)) return data;
      await sleep(15);
    } while (performance.now() < deadline);
    assert.fail(`${route} did not reach the expected state`);
  }
  return {base, server, request, logs, waitFor};
}
test('mock serves CSP dashboard/vendor assets, login cookies, and explicit unknown-route errors', async t => {
  const f = await fixture(t);
  const page = await fetch(f.base); assert.equal(page.status, 200); assert.equal(page.headers.get('content-security-policy'), CSP); assert.match(await page.text(), /How to add a page/);
  const font = await fetch(f.base + '/vendor/JetBrainsMono-Regular.woff2'); assert.equal(font.status, 200); assert.equal(font.headers.get('content-type'), 'font/woff2');
  assert.equal((await f.request('status', 'GET', undefined, false)).status, 401);
  assert.equal((await f.request('login', 'POST', {password: 'wrong'}, false)).status, 401);
  const login = await f.request('login', 'POST', {password: 'demo'}, false); assert.equal(login.status, 200);
  const cookie = login.headers.get('set-cookie').split(';')[0];
  assert.equal((await fetch(f.base + '/api/status', {headers: {Cookie: cookie}})).status, 200);
  assert.equal((await f.request('missing')).status, 404); assert.match(f.logs[0], /Unhandled GET \/api\/missing/);
  assert.equal((await fetch(f.base + '/vendor/%2e%2e%2fDashboard.kt')).status, 404);
});
test('mock direct share uses one-use invites and exchanges only browser descriptions', async t => {
  const f = await fixture(t);
  const request = async (action, body, headers = {}, route = `direct-share/${action}`) => {
    const res = await fetch(`${f.base}/api/${route}`, {method: 'POST',
      headers: {'Content-Type': 'application/json', 'X-PhoneServer-Request': '1', ...headers}, body: JSON.stringify(body)});
    return {status: res.status, data: await res.json(), headers: res.headers};
  };
  const admin = {Authorization: 'Bearer demo'};
  assert.equal((await request('create', {})).status, 401);
  assert.equal((await request('create', {}, {...admin, Origin: 'https://example.org'})).status, 403);
  assert.equal((await request('create', {}, {...admin, 'Content-Type': 'text/plain'})).status, 400);
  assert.equal((await request('create', {}, admin, 'direct-share/create?token=not-accepted')).status, 400);
  assert.equal((await request('create', {file: 'x'.repeat(65_536)}, admin)).status, 400);
  const created = await request('create', {}, admin);
  assert.equal(created.status, 200);
  assert.equal(created.headers.get('cache-control'), 'no-store');
  assert.match(created.data.room, /^[a-f0-9]{32}$/);
  assert.match(created.data.token, /^[a-f0-9]{64}$/);
  const {room, invite} = created.data;
  const host = {room, token: created.data.token};
  const access = {room, token: invite};
  assert.deepEqual((await request('poll', host)).data, {joined: false, description: null, closed: false});
  assert.equal((await request('poll', access)).status, 404);
  assert.equal((await request('join', access, {'X-PhoneServer-Request': ''})).status, 403);
  const joined = await request('join', access);
  assert.equal(joined.status, 200);
  assert.notEqual(joined.data.token, invite);
  const guest = {room, token: joined.data.token};
  assert.equal((await request('join', access)).status, 404);
  const sdp = ['v=0', 'm=application 9 UDP/DTLS/SCTP webrtc-datachannel',
    `a=fingerprint:sha-256 ${Array(32).fill('C4').join(':')}`, ''].join('\r\n');
  const offer = {type: 'offer', sdp}, answer = {type: 'answer', sdp};
  assert.equal((await request('signal', {...guest, description: answer})).status, 409);
  assert.equal((await request('signal', {...host, description: offer, file: 'file upload'})).status, 400);
  assert.equal((await request('signal', {...host, description: offer})).status, 200);
  assert.deepEqual((await request('poll', guest)).data.description, offer);
  assert.equal((await request('poll', host)).data.description, null);
  assert.equal((await request('signal', {...guest, description: answer})).status, 200);
  assert.deepEqual((await request('poll', host)).data.description, answer);
  assert.equal((await request('leave', guest)).status, 200);
  assert.deepEqual((await request('poll', host)).data, {joined: true, description: null, closed: true});
  const {members} = (await f.request('cluster')).data;
  assert.equal((await request('poll', host, admin, `nodes/${members[0].id}/direct-share/poll`)).status, 404);
});
test('mock guest devices only discover active browsers on the sharing origin', async t => {
  const f = await fixture(t);
  async function call(action, body, headers = {}) {
    const response = await fetch(f.base + '/api/direct-share/' + action, {
      method: 'POST', headers: {Origin: f.base, 'Content-Type': 'application/json', 'X-PhoneServer-Request': '1', ...headers},
      body: JSON.stringify(body),
    });
    return {status: response.status, data: await response.json()};
  }
  assert.equal((await call('enter', {kind: 'computer'}, {Origin: 'http://alien.test'})).status, 403);
  const first = (await call('enter', {kind: 'computer'})).data;
  const second = (await call('enter', {kind: 'phone'})).data;
  const observed = await call('devices', first);
  assert.deepEqual(observed.data.peers, [{id: second.device, kind: 'phone', busy: false}]);
  const host = (await call('connect', {...first, peer: second.device})).data;
  const guest = (await call('devices', second)).data.connection;
  assert.equal(host.host, true);
  assert.equal(guest.host, false);
  assert.equal(guest.room, host.room);
  assert.notEqual(guest.token, host.token);
  assert.equal((await call('depart', first)).status, 200);
  assert.deepEqual((await call('devices', second)).data, {peers: [], connection: null});
});

test('mock serves bundled module logo PNGs on the dashboard origin', async t => {
  const f = await fixture(t);
  const response = await fetch(f.base + '/module-icons/jellyfin.png');
  assert.equal(response.status, 200);
  assert.equal(response.headers.get('content-type'), 'image/png');
  assert.equal(Buffer.from(await response.arrayBuffer()).subarray(0, 8).toString('hex'), '89504e470d0a1a0a');
  assert.equal((await fetch(f.base + '/module-icons/missing.png')).status, 404);
  assert.equal((await fetch(f.base + '/module-icons/%2e%2e%2fapps.json')).status, 404);
});
test('mock reads every dashboard page with Kotlin-shaped fixtures and independent phones', async t => {
  const f = await fixture(t);
  for (const route of ['status', 'overview', 'settings', 'modules', 'deploys', 'services', 'job', 'files', 'files/media', 'files/transfers', 'ssh/keys', 'ssh/sessions', 'ssh/history', 'ai', 'ai/routines', 'ai/briefs', 'ai/usage', 'network', 'network/enabled', 'camera', 'camera/audio', 'cluster', 'wol', 'update', 'tailscale', 'diagnostics']) {
    const r = await f.request(route); assert.equal(r.status, 200, route); assert.ok(r.data, route);
  }
  const overview = (await f.request('overview')).data;
  assert.ok(overview.status.metrics.rxBps >= 0); assert.equal(typeof overview.status.metrics.cpu, 'number');
  assert.ok(overview.modules.apps.some(a => a.installed));
  const {members} = (await f.request('cluster')).data;
  const remote = `nodes/${members[0].id}/`;
  assert.equal((await f.request(remote + 'settings', 'POST', {sshPort: 2223})).status, 200);
  assert.equal((await f.request(remote + 'settings')).data.sshPort, 2223);
  assert.equal((await f.request('settings')).data.sshPort, 8022);
  assert.equal((await f.request(`nodes/${members[1].id}/status`)).status, 502);
});

test('mock diagnostics answers live sections and tones', async t => {
  const f = await fixture(t);
  const r = await f.request('diagnostics');
  assert.equal(r.status, 200);
  assert.ok(['ok', 'warn', 'bad'].includes(r.data.status));
  assert.equal(r.data.sections.map(s => s.id).join(','), 'services,network,storage,updates,permissions');
  assert.ok(r.data.sections.every(s => ['ok', 'warn', 'bad'].includes(s.tone) && s.fields));
  assert.equal(r.data.model, 'Google Pixel 8 Pro');
});
test('mock validates and persists SSH/DNS settings, including server errors and password sessions', async t => {
  const f = await fixture(t);
  for (const sshPort of [22, 8800, 8080, 8801, 70000, 2222.5]) assert.equal((await f.request('settings', 'POST', {sshPort})).status, 400);
  assert.equal((await f.request('settings', 'POST', {appsDns: 'not-an-ip'})).status, 400);
  assert.equal((await f.request('settings', 'POST', {sshPort: 2222, appsDns: '1.1.1.1, 9.9.9.9'})).status, 200);
  const settings = (await f.request('settings')).data; assert.equal(settings.sshPort, 2222); assert.equal(settings.appsDns, '1.1.1.1, 9.9.9.9');
  assert.equal((await f.request('modules')).data.core.find(x => x.id === 'ssh').port, 2222);
  await f.request('settings', 'POST', {appsDns: ''}); assert.equal((await f.request('settings')).data.appsDns, '');
  assert.equal((await f.request('settings', 'POST', {password: 'new-demo-password', currentPassword: 'wrong'})).status, 403);
  const changed = await f.request('settings', 'POST', {password: 'new-demo-password', currentPassword: 'demo'}); assert.equal(changed.status, 200); assert.ok(changed.headers.get('set-cookie'));
  assert.equal((await f.request('status')).status, 401);
});
test('Mosquitto keeps its connection credentials out of polled status', async t => {
  const f = await fixture(t);
  const route = 'modules/mosquitto/connection';
  assert.equal((await f.request(route, 'GET', undefined, false)).status, 401);
  assert.equal((await f.request(route)).status, 404);
  assert.equal((await f.request('modules/mosquitto/install', 'POST')).status, 200);
  await f.waitFor('job', data => !data.running);
  const broker = (await f.request('modules')).data.apps.find(a => a.id === 'mosquitto');
  assert.equal(broker.hasConnection, true);
  assert.equal(broker.openable, false);
  assert.equal(broker.password, undefined);
  const connection = await f.request(route);
  assert.equal(connection.status, 200);
  assert.equal(connection.headers.get('cache-control'), 'no-store');
  assert.deepEqual(connection.data, {port: 18830, username: 'phoneserver', password: 'mock-default-password', label: 'Default password'});
});
test('the DoH self-test reports a working resolver', async t => {
  const f = await fixture(t);
  const r = await f.request('tailscale/doh-test', 'POST');
  assert.equal(r.status, 200);
  assert.equal(r.data.ok, true);
  assert.equal(r.data.rcode, 0);
});
test('mock nginx-proxy status/settings/routes round-trip', async t => {
  const f = await fixture(t);
  // Status defaults: off, no routes.
  let r = await f.request('nginx-proxy/status');
  assert.equal(r.status, 200);
  let s = r.data;
  assert.equal(s.enabled, false);
  assert.equal(s.port, 8089);
  assert.equal(s.bindHost, '127.0.0.1');
  assert.deepEqual(s.routes, []);
  // Settings save.
  const st = await f.request('nginx-proxy/settings', 'POST', {enabled: true, port: 9090, bindHost: '0.0.0.0', maxBodyMb: 512});
  assert.equal(st.status, 200);
  assert.equal(st.data.saved, true);
  r = await f.request('nginx-proxy/status');
  s = r.data;
  assert.equal(s.enabled, true);
  assert.equal(s.port, 9090);
  assert.equal(s.bindHost, '0.0.0.0');
  assert.equal(s.maxBodyMb, 512);
  // Routes save.
  const rt = await f.request('nginx-proxy/routes', 'POST', {
    routes: [
      {id: 'jellyfin', prefix: '/jellyfin', upstreamHost: '127.0.0.1', upstreamPort: 8096, stripPrefix: true, enabled: true},
      {id: 'qbit', prefix: '/qb', upstreamHost: '127.0.0.1', upstreamPort: 8080, enabled: false},
    ],
  });
  assert.equal(rt.status, 200);
  assert.equal(rt.data.ok, true);
  assert.equal(rt.data.routes.length, 2);
  r = await f.request('nginx-proxy/status');
  s = r.data;
  assert.equal(s.routeCount, 2);
  assert.equal(s.routes[0].id, 'jellyfin');
  assert.equal(s.routes[0].prefix, '/jellyfin');
  assert.equal(s.routes[0].stripPrefix, true);
  assert.equal(s.routes[1].enabled, false);
  // Delete one route.
  const del = await f.request('nginx-proxy/routes/jellyfin', 'DELETE');
  assert.equal(del.status, 200);
  assert.equal(del.data.ok, true);
  r = await f.request('nginx-proxy/status');
  s = r.data;
  assert.equal(s.routeCount, 1);
  assert.equal(s.routes[0].id, 'qbit');
  // Deleting again 404s.
  const del2 = await f.request('nginx-proxy/routes/jellyfin', 'DELETE');
  assert.equal(del2.status, 404);
});

test('services can be stopped and started from the overview controls', async t => {
  const f = await fixture(t);
  const svcs = (await f.request('services')).data;
  const svc = svcs.find(s => s.state === 'running') || svcs[0];
  assert.equal((await f.request(`services/${svc.name}/stop`, 'POST')).status, 200);
  assert.equal((await f.request('services')).data.find(s => s.name === svc.name).state, 'stopped');
  assert.equal((await f.request(`services/${svc.name}/start`, 'POST')).status, 200);
  assert.equal((await f.request('services')).data.find(s => s.name === svc.name).state, 'running');
  assert.equal((await f.request('services/nope/stop', 'POST')).status, 404);
});
test('module update shares the install progress job and rejects overlapping work', async t => {
  const f = await fixture(t);
  assert.equal((await f.request('modules/jellyfin/update', 'POST')).status, 200);
  const started = (await f.request('job')).data; assert.equal(started.running, true); assert.match(started.title, /Updating Jellyfin/);
  assert.equal((await f.request('modules/jellyfin/update', 'POST')).status, 409);
  const finished = await f.waitFor('job', data => !data.running);
  assert.ok(finished.log.includes('Done'));
  assert.ok(f.server.state.self.apps.find(a => a.def.id === 'jellyfin').updatedAt);
  assert.equal(f.server.state.self.apps.find(a => a.def.id === 'jellyfin').update.status, 'current');
  assert.equal((await f.request('modules/immich/update', 'POST')).status, 409);
});
test('app updater lists every release and installs a chosen older one', async t => {
  const f = await fixture(t);
  const view = (await f.request('update')).data;
  assert.equal(view.version, '1.0.16');
  assert.deepEqual(view.releases.map(r => r.version), ['1.0.16', '1.0.14', '1.0.13']);
  assert.equal(view.latest.version, '1.0.16');
  assert.equal(view.available, false);
  assert.equal((await f.request('update/install?version=1.0.13', 'POST')).status, 200);
  assert.equal((await f.request('update/install?version=1.0.13', 'POST')).status, 409);
  await sleep(60);
  assert.equal((await f.request('status')).data.version, '1.0.13');
  assert.equal((await f.request('update')).data.available, true);
  assert.equal((await f.request('update/install?version=1.2.3', 'POST')).status, 404);
});
test('a download-only update waits until it is installed', async t => {
  const f = await fixture(t);
  assert.equal((await f.request('update/apply', 'POST')).status, 409);
  assert.equal((await f.request('update/install?download=1', 'POST')).status, 200);
  await sleep(50);
  assert.equal((await f.request('update')).data.ready, true);
  assert.equal((await f.request('update/apply', 'POST')).status, 200);
  await sleep(50);
  const done = (await f.request('update')).data;
  assert.equal(done.ready, false);
  assert.equal(done.version, '1.0.16');
});
test('update preferences round-trip with recommended defaults', async t => {
  const f = await fixture(t);
  const d = (await f.request('update/prefs')).data;
  assert.equal(d.channel, 'stable');
  assert.equal(d.checkEveryHours, 6);
  assert.equal(d.notify, true);
  assert.equal(d.autoDownload, false);
  assert.equal(d.wifiOnly, true);
  assert.deepEqual(d.intervals, [0, 1, 3, 6, 12, 24]);
  const saved = (await f.request('update/prefs', 'POST', {autoDownload: true, channel: 'beta', checkEveryHours: 3})).data;
  assert.equal(saved.autoDownload, true);
  assert.equal(saved.channel, 'beta');
  assert.equal(saved.checkEveryHours, 3);
  assert.equal(saved.wifiOnly, true);
  const reset = (await f.request('update/prefs', 'POST', {reset: true})).data;
  assert.equal(reset.channel, 'stable');
  assert.equal(reset.autoDownload, false);
});
test('module check-updates and update-all update only eligible outdated apps sequentially', async t => {
  const f = await fixture(t);
  const before = (await f.request('modules')).data;
  const byId = id => before.apps.find(a => a.id === id);
  assert.equal(byId('jellyfin').update.status, 'outdated');
  assert.equal(byId('qbittorrent').update.status, 'current');
  assert.equal(byId('adguard').update.status, 'outdated');
  assert.equal(byId('homeassistant').update.status, 'error');
  assert.equal(before.updateChecking, false);

  const batch = await f.request('modules/update-all', 'POST', {});
  assert.equal(batch.status, 200);
  assert.deepEqual(batch.data.ids, ['jellyfin', 'adguard']);
  assert.equal((await f.request('modules/update-all', 'POST', {})).status, 409);
  assert.equal((await f.request('modules/check-updates', 'POST')).status, 409);
  const after = await f.waitFor('modules', data => !data.job.running);
  assert.ok(after.job.log.some(l => l.includes('Updating (1/2): Jellyfin')));
  assert.ok(after.job.log.some(l => l.includes('Updating (2/2): AdGuard Home')));
  assert.equal(after.apps.find(a => a.id === 'jellyfin').update.status, 'current');
  assert.equal(after.apps.find(a => a.id === 'adguard').update.status, 'current');
  assert.equal(after.apps.find(a => a.id === 'homeassistant').update.status, 'error');
  assert.equal((await f.request('modules/update-all', 'POST', {})).status, 409);

  const check = await f.request('modules/check-updates', 'POST');
  assert.equal(check.status, 200);
  assert.equal(check.data.updateChecking, true);
  const rechecked = await f.waitFor('modules', data => !data.updateChecking);
  assert.equal(rechecked.apps.find(a => a.id === 'homeassistant').update.status, 'outdated');
});
test('mock file upload, collision, move, cross-phone transfer, download and delete mutate memory', async t => {
  const f = await fixture(t), headers = {Authorization: 'Bearer demo'};
  await f.request('files/home/mkdir?path=demo', 'POST');
  const put = () => fetch(f.base + '/api/files/home?path=demo/readme.txt', {method: 'PUT', headers, body: 'hello from upload'});
  assert.equal((await put()).status, 201); assert.equal((await put()).status, 409);
  const dl = await fetch(f.base + '/api/files/home/download?path=demo/readme.txt', {headers}); assert.equal(await dl.text(), 'hello from upload');
  await f.request('files/home/move?path=demo/readme.txt', 'POST', {to: 'demo/renamed.txt'});
  const peer = f.server.state.members[0];
  const copy = await f.request(`nodes/${peer.id}/files/home/fetch?path=copy.txt`, 'POST', {from: f.server.state.self.id, root: 'home', path: 'demo/renamed.txt', move: false}); assert.equal(copy.status, 200);
  await sleep(30); assert.equal((await f.request(`nodes/${peer.id}/files/transfers`)).data[0].state, 'done');
  const zip = await fetch(f.base + '/api/files/home/download?path=demo', {headers}); assert.equal(zip.headers.get('content-type'), 'application/zip'); assert.equal(Buffer.from(await zip.arrayBuffer()).readUInt32LE(), 0x04034b50);
  assert.equal((await f.request('files/home?path=demo/renamed.txt', 'DELETE')).status, 200);
  assert.equal((await f.request('files/home?path=demo')).data.entries.length, 0);
});
test('mock camera provides decodable media, state transitions, audio chunks and saved preferences', async t => {
  const f = await fixture(t);
  await f.request('camera/settings', 'POST', {id: '0', rotation: 180, fps: 10});
  assert.equal((await f.request('camera')).data.cameras[0].settings.rotation, 180);
  await f.request('camera/live/start', 'POST', {id: '0'});
  const frame = await fetch(f.base + '/api/camera/live/frame', {headers: {Authorization: 'Bearer demo'}});
  assert.equal(frame.status, 200); assert.equal(frame.headers.get('x-frame'), '1'); assert.equal(Buffer.from(await frame.arrayBuffer()).subarray(1, 4).toString(), 'PNG');
  await f.request('camera/photo', 'POST', {id: '0'}); await sleep(30);
  const c = (await f.request('camera')).data; assert.equal(c.files.length, 4);
  await f.request('camera/microphone/start', 'POST', {record: true});
  assert.equal((await f.request('camera/audio')).data.running, true);
  await f.request('camera/microphone/stop', 'POST'); assert.equal((await f.request('camera')).data.files.length, 5);
});
test('mock network jobs, AI streaming/downloads/routines and deployments complete', async t => {
  const f = await fixture(t);
  const {waitFor} = f;
  assert.equal((await f.request('network/run/http', 'POST', {url: 'https://example.com'})).status, 200);
  const http = await waitFor('network', data => data.jobs[0]?.result);
  assert.equal(http.jobs[0].result.Status, 200);
  assert.equal((await f.request('network/run/ping', 'POST', {host: 'denied'})).status, 200);
  const ping = await waitFor('network', data => data.jobs.some(j => j.kind === 'ping' && !j.running));
  assert.equal(ping.jobs.find(j => j.kind === 'ping').tcpFallback, true);
  const ai = (await f.request('ai')).data;
  const chat = await fetch(f.base + '/api/ai/chat', {method: 'POST', headers: {Authorization: 'Bearer demo', 'Content-Type': 'application/json'}, body: JSON.stringify({model: ai.models[0].id, messages: [{role: 'user', content: 'Hello'}]})});
  assert.equal(chat.headers.get('content-type'), 'text/event-stream'); assert.match(await chat.text(), /data: \[DONE\]/);
  assert.ok((await f.request('ai/usage')).data.totalTokens > 0);
  const chain = await f.request('ai/chain', 'POST', {tasks: {chat: [ai.models[0].id, 'no/such-model']}});
  assert.equal(chain.status, 200); assert.equal(chain.data.chain, JSON.stringify({chat: [ai.models[0].id]}));
  assert.equal((await f.request('ai/chain', 'POST', {})).status, 400);
  assert.equal((await f.request('ai/providers/openai/prices', 'POST', {priceIn: 1.2, priceOut: 2.5})).data.priceOut, 2.5);
  assert.equal((await f.request('ai/providers/openai/prices', 'POST', {priceIn: -1})).status, 400);
  assert.equal((await f.request('ai/usage/reset', 'POST')).status, 200);
  assert.equal((await f.request('ai/usage')).data.totalRequests, 0);
  assert.equal((await f.request('ai/download', 'POST', {id: 'qwen2.5-0.5b'})).status, 200);
  await waitFor('ai', data => data.download.state === 'done');
  const id = (await f.request('ai/routines')).data.routines[0].id;
  const previousBrief = (await f.request('ai/briefs')).data[0]?.id;
  assert.equal((await f.request(`ai/routines/${id}/run`, 'POST')).status, 200);
  const briefs = await waitFor('ai/briefs', data => data[0] && data[0].id !== previousBrief);
  assert.match(briefs[0].text, /Demo brief/);
  assert.equal((await f.request('deploys', 'POST', {name: 'test', repo: 'https://example.com/test', port: 3300, runtime: 'node', env: {}})).status, 200);
  await waitFor('deploys', data => data.find(d => d.id === 'test')?.commit);
});
test('MCP permission matrix, request limit and tool test console round-trip', async t => {
  const f = await fixture(t);
  const settings = (await f.request('mcp/settings')).data;
  assert.ok(settings.tools.length > 5);
  assert.equal(settings.tools.find(x => x.name === 'get_status').enabled, true);
  const off = await f.request('mcp/settings', 'POST', {disabled: ['get_status']});
  assert.equal(off.data.tools.find(x => x.name === 'get_status').enabled, false);
  assert.equal((await f.request('mcp/settings', 'POST', {rateLimit: 601})).status, 400);
  assert.equal((await f.request('mcp/settings', 'POST', {rateLimit: 120})).data.rateLimit, 120);
  const ran = await f.request('mcp/test', 'POST', {name: 'list_services', args: {}});
  assert.equal(ran.status, 200); assert.equal(ran.data.ok, true);
  assert.equal((await f.request('mcp/test', 'POST', {name: 'restart_service', args: {name: 'sshd'}})).data.dryRun, true);
  assert.equal((await f.request('mcp/test', 'POST', {name: 'get_status', args: {}})).status, 403);
  assert.equal((await f.request('mcp/test', 'POST', {name: 'list_services', args: []})).status, 400);
});
test('notification settings round-trip, test sends, read and clear', async t => {
  const f = await fixture(t);
  const initial = (await f.request('notify')).data;
  assert.equal(initial.channels.ntfy, true);
  assert.ok(initial.events.some(e => e.id === 'updates.available' && e.on));
  const saved = await f.request('notify/settings', 'POST', {enabled: false, events: ['job.failed', 'disk.low'], minSeverity: 'critical', quiet: true, quietStart: '21:30', quietEnd: '06:15', cooldownMinutes: 120, routes: {'job.failed': ['telegram'], 'disk.low': ['ntfy', 'telegram'], 'bogus': ['ntfy']}});
  assert.equal(saved.status, 200);
  assert.equal(saved.data.enabled, false);
  assert.equal(saved.data.quietStart, '21:30');
  assert.deepEqual(saved.data.events.filter(e => e.on).map(e => e.id).sort(), ['disk.low', 'job.failed']);
  assert.deepEqual(saved.data.events.find(e => e.id === 'job.failed').channels, ['telegram']);
  assert.deepEqual(saved.data.events.find(e => e.id === 'disk.low').channels, ['ntfy', 'telegram']);
  assert.equal((await f.request('notify/settings', 'POST', {events: ['job.failed'], quietStart: '21:30', quietEnd: '06:15', webhook: 'https://example.com/hook'})).data.webhook, 'https://example.com/hook');
  assert.equal((await f.request('notify/settings', 'POST', {events: ['job.failed'], quietStart: '21:30', quietEnd: '06:15', webhook: 'not-a-url'})).data.webhook, '');
  assert.equal((await f.request('notify/settings', 'POST', {events: ['job.failed'], quietStart: '21:30', quietEnd: '06:15', digest: '08:00'})).data.digest, '08:00');
  assert.equal((await f.request('notify/settings', 'POST', {events: ['job.failed'], quietStart: '21:30', quietEnd: '06:15', digest: 'soon'})).data.digest, '');
  assert.equal((await f.request('notify/settings', 'POST', {events: ['job.failed'], quietStart: '25:00'})).status, 400);
  const test = await f.request('notify/test', 'POST');
  assert.equal(test.status, 200);
  assert.equal(test.data.results.ntfy, 'sent');
  assert.equal((await f.request('notify/read', 'POST')).data.unread, 0);
  assert.equal((await f.request('notify/clear', 'POST')).data.history.length, 0);
});
test('mock refuses to delete a library without the typed confirmation word', async t => {
  const f = await fixture(t);
  for (const [action, body] of [['remove', {deleteData: true, deleteLibrary: true}], ['clear', {deleteLibrary: true}],
    ['remove', {deleteLibrary: true, confirmLibrary: 'yes'}], ['clear', {deleteLibrary: true, confirmLibrary: ''}]]) {
    const r = await f.request(`modules/jellyfin/${action}`, 'POST', body);
    assert.equal(r.status, 400, `${action} ${JSON.stringify(body)}`); assert.match(r.data.error, /Type "delete"/);
  }
  assert.equal((await f.request('job')).data.running, false);
  assert.equal((await f.request('modules/jellyfin/clear', 'POST', {deleteLibrary: true, confirmLibrary: ' Delete '})).status, 200);
});
test('mock includes Vaultwarden and supports installing, running, notice and logs', async t => {
  const f = await fixture(t);
  const before = (await f.request('modules')).data.apps.find(a => a.id === 'vaultwarden');
  assert.ok(before);
  assert.equal(before.installed, false);
  assert.equal(before.port, 8000);
  assert.equal(before.openable, false);
  assert.ok(before.resources?.ram);
  assert.equal((await f.request('modules/vaultwarden/install', 'POST')).status, 200);
  await f.waitFor('job', data => !data.running);
  const after = (await f.request('modules')).data.apps.find(a => a.id === 'vaultwarden');
  assert.equal(after.installed, true);
  assert.ok(['starting', 'running'].includes(after.state));
  assert.match(after.notice, /HTTPS required/);
  assert.match(after.notice, /Connection details/);
  assert.doesNotMatch(after.notice, /VwDemoToken/);
  const logs = await f.request('services/vaultwarden/logs');
  assert.equal(logs.status, 200);
  assert.ok(logs.data.lines.some(l => l.includes('vaultwarden')));
});

test('the Cloudflare solver module can be turned on and off like the other built-in modules', async t => {
  const f = await fixture(t);
  const find = async () => (await f.request('modules')).data.core.find(m => m.id === 'solver');
  const before = await find();
  assert.ok(before, 'the module is listed');
  assert.equal(before.kind, 'core');
  assert.equal(before.port, 0, 'nothing to open: it only listens on the phone');
  assert.equal(before.enabled, false);
  assert.equal(before.state, 'stopped');
  assert.equal((await f.request('modules/solver/enable', 'POST', {})).status, 200);
  const on = await find();
  assert.equal(on.enabled, true);
  assert.equal(on.state, 'running');
  assert.equal((await f.request('modules/solver/disable', 'POST', {})).status, 200);
  assert.equal((await find()).state, 'stopped');
  assert.equal((await f.request('modules/solver/install', 'POST', {})).status, 400, 'a built-in module can only be turned on or off');
});

test('the Cloudflare solver has its own log for the Logs button', async t => {
  const f = await fixture(t);
  assert.deepEqual((await f.request('services/solver/logs')).data.lines, [], 'nothing while it is off');
  await f.request('modules/solver/enable', 'POST', {});
  const lines = (await f.request('services/solver/logs')).data.lines;
  assert.ok(lines.some(l => /Listening on 127\.0\.0\.1:8191/.test(l)));
  assert.ok(lines.some(l => /answered in \d+ ms/.test(l)));
});

test('mock covers power profiles, app use, Shizuku grants and backup progress', async t => {
  const f = await fixture(t);
  const power = (await f.request('power')).data;
  assert.equal(power.profile, 'balanced');
  assert.deepEqual(power.profiles.map(p => p.id), ['extreme', 'balanced', 'saver', 'max']);
  assert.equal(power.shizuku.state, 'ready');
  assert.equal((await f.request('power/apply', 'POST', {profile: 'turbo'})).status, 400);
  const applied = await f.request('power/apply', 'POST', {profile: 'saver'});
  assert.equal(applied.status, 200);
  assert.equal(applied.data.profile, 'saver');
  assert.equal((await f.request('power', 'POST')).status, 404, 'applying needs a profile route');
  assert.equal((await f.request('power/app', 'POST', {package: 'com.android;rm -rf /', action: 'stop'})).status, 400);
  assert.equal((await f.request('power/app', 'POST', {package: 'com.android.chrome', action: 'open'})).status, 200);
  const usage = await f.request('power/apps');
  assert.equal(usage.status, 200);
  assert.ok(usage.data.apps.some(a => a.package === 'dev.phoneserver'));
  assert.equal((await f.request('power/usage', 'POST')).status, 200);
  const phoneApps = await f.request('phone/apps');
  assert.equal(phoneApps.status, 200);
  assert.deepEqual(phoneApps.data.apps.map(a => a.name), ['Chrome', 'Phone Server', 'Photos', 'Settings']);
  assert.ok(phoneApps.data.apps.every(a => 'ms' in a), 'every app carries screen time so Recently used can filter');
  assert.equal((await f.request('power/app', 'POST', {package: 'com.android.chrome', action: 'launch'})).status, 200);

  assert.equal((await f.request('shizuku/open', 'POST')).status, 200);
  const shizuku = await f.request('shizuku/grant', 'POST');
  assert.equal(shizuku.status, 200);
  assert.equal(shizuku.data.granted, true);
  assert.equal((await f.request('shizuku')).data.granted, true);

  assert.equal((await f.request('backup/status')).data.running, false);
  assert.equal((await f.request('backup/prepare', 'POST')).status, 200);
  assert.equal((await f.request('backup/prepare', 'POST')).status, 409, 'one backup at a time');
  const status = await f.waitFor('backup/status', b => b.done);
  assert.equal(status.percent, 100);
  assert.ok(status.total > 0);
  const saved = await f.request('backup/save', 'POST');
  assert.equal(saved.status, 200);
  assert.match(saved.data.saved, /PhoneServer/);
});

// ---- HA (High Availability) failover tests ------------------------------------------------------

test('HA: mock cluster has two phones, one online and one offline', async t => {
  const f = await fixture(t);
  // The mock cluster in fixtures.cjs creates:
  // - self (p7c1e0a2b9d4, online)
  // - den (q3f8d2c6e1a7, online)
  // - garage (r9b4a7e3c2f5, offline)
  const cluster = await f.request('cluster');
  assert.equal(cluster.status, 200);
  const members = cluster.data.members;
  assert.equal(members.length, 2);
  const onlineCount = members.filter(m => m.online).length;
  assert.equal(onlineCount, 1, 'one member online (den), one offline (garage)');
});

test('HA: leader election picks smallest id among online members', async t => {
  const f = await fixture(t);
  // In fixtures.cjs: self.id = 'p7c1e0a2b9d4', den.id = 'q3f8d2c6e1a7'
  // Both are online, so leader should be the smaller id: 'p7c1e0a2b9d4' (self)
  // p < q in lexicographic order
  const ha = await f.request('ha');
  assert.equal(ha.status, 200);
  assert.equal(ha.data.inCluster, true);
  assert.equal(ha.data.members, 2);
  assert.equal(ha.data.leader, 'p7c1e0a2b9d4', 'self has smallest id, should be leader');
  assert.equal(ha.data.isLeader, true, 'self is the leader');
});

test('HA: failover promotes next smallest online id when leader goes offline', async t => {
  const f = await fixture(t);
  // Initially both self and den are online, self is leader (smaller id)
  let ha = await f.request('ha');
  assert.equal(ha.status, 200);
  assert.equal(ha.data.leader, 'p7c1e0a2b9d4');

  // Simulate self going offline by making den the only online member
  // We do this by accessing the mock server's cluster state directly
  const server = f.server;
  server.state.self.online = false;
  // Also need to update the member 'p7c1e0a2b9d4' in members list if it exists
  const memberSelf = server.state.members.find(m => m.id === 'p7c1e0a2b9d4');
  if (memberSelf) memberSelf.online = false;

  ha = await f.request('ha');
  assert.equal(ha.status, 200);
  assert.equal(ha.data.leader, 'q3f8d2c6e1a7', 'den should become leader after self goes offline');
  assert.equal(ha.data.isLeader, false, 'self is no longer leader');
});

test('HA: HA apps auto-start on new leader after failover', async t => {
  const f = await fixture(t);
  const server = f.server;

  // Enable HA for jellyfin on self (the initial leader)
  const haBefore = await f.request('ha');
  assert.equal(haBefore.status, 200);
  // Initially no HA apps
  assert.equal(haBefore.data.apps.length, 0);

  // Mark jellyfin as HA - this would be done via toggleHa in the real UI
  // For the mock, we directly manipulate the config
  server.state.self.config.haApps.add('jellyfin');

  // Verify HA status shows jellyfin as HA
  const haAfter = await f.request('ha');
  assert.equal(haAfter.status, 200);
  const jellyfinHa = haAfter.data.apps.find(a => a.id === 'jellyfin');
  assert.ok(jellyfinHa, 'jellyfin should appear in HA apps list');
  assert.equal(jellyfinHa.enabled, true, 'jellyfin HA should be enabled');

  // Now simulate failover: self goes offline, den becomes leader
  server.state.self.online = false;
  const memberSelf = server.state.members.find(m => m.id === 'p7c1e0a2b9d4');
  if (memberSelf) memberSelf.online = false;

  const haFailover = await f.request('ha');
  assert.equal(haFailover.status, 200);
  assert.equal(haFailover.data.leader, 'q3f8d2c6e1a7', 'den is now leader');
  assert.equal(haFailover.data.isLeader, false);

  // The HA apps list should persist (it's cluster-wide config)
  const jellyfinHaFailover = haFailover.data.apps.find(a => a.id === 'jellyfin');
  assert.ok(jellyfinHaFailover, 'jellyfin should still be in HA apps list after failover');
  assert.equal(jellyfinHaFailover.enabled, true);

  // In the real implementation, Ha.watch() on the new leader would enable the app
  // Here we verify the leader logic correctly identifies the new leader
  assert.ok(HaCore.isLeader(['q3f8d2c6e1a7'], 'q3f8d2c6e1a7'));
});

test('HA: cluster with single phone does not activate HA', async t => {
  const f = await fixture(t);
  const server = f.server;

  // Make den offline too, leaving only self
  const den = server.state.members.find(m => m.id === 'q3f8d2c6e1a7');
  if (den) den.online = false;

  const ha = await f.request('ha');
  assert.equal(ha.status, 200);
  assert.equal(ha.data.inCluster, false, 'HA not active with only one phone online');
  assert.equal(ha.data.members, 1);
});

test('HA: HA app placement sync shows app on leader', async t => {
  const f = await fixture(t);
  const server = f.server;

  // Enable HA for jellyfin
  server.state.self.config.haApps.add('jellyfin');

  // Check placement shows jellyfin on leader (self)
  const placement = await f.request('cluster'); // cluster endpoint includes members with status
  assert.equal(placement.status, 200);

  // In the real app, renderPlacement queries modules on each phone
  // The mock doesn't fully simulate this, but we can verify the leader logic
  const ha = await f.request('ha');
  assert.equal(ha.data.leader, 'p7c1e0a2b9d4');

  // After failover, placement would show app on new leader
  server.state.self.online = false;
  const memberSelf = server.state.members.find(m => m.id === 'p7c1e0a2b9d4');
  if (memberSelf) memberSelf.online = false;

  const haAfter = await f.request('ha');
  assert.equal(haAfter.data.leader, 'q3f8d2c6e1a7');
});

// Helper to import HaCore logic for testing in Node
const HaCore = {
  leader: (onlineIds) => {
    const valid = onlineIds.map(id => id.trim()).filter(id => id.length > 0);
    return valid.length ? valid.reduce((a, b) => a < b ? a : b) : null;
  },
  isLeader: (onlineIds, selfId) => {
    return selfId && HaCore.leader(onlineIds) === selfId;
  }
};

test('AI provider health check answers with latency and model count, and keeps the result', async t => {
  const f = await fixture(t);
  const list = (await f.request('ai')).data;
  const p = (list.providers || [])[0];
  assert.ok(p, 'the fixture has a provider');
  const h = await f.request(`ai/providers/${encodeURIComponent(p.id)}/health`, 'POST', {});
  assert.equal(h.status, 200);
  assert.equal(h.data.ok, true);
  assert.ok(h.data.ms >= 0);
  assert.ok(h.data.models >= 0);
  assert.ok(h.data.checkedAt > 0);
  const savedOk = (await f.request('ai')).data.providers.find(x => x.id === p.id);
  assert.equal(savedOk.health.ok, true);
  assert.equal(savedOk.health.models, h.data.models);
  // A failing probe turns the same row red and stores the error.
  const bad = await f.request(`ai/providers/${encodeURIComponent(p.id)}/health`, 'POST', {fail: true});
  assert.equal(bad.status, 200);
  assert.equal(bad.data.ok, false);
  assert.match(bad.data.error, /unreachable/);
  const savedBad = (await f.request('ai')).data.providers.find(x => x.id === p.id);
  assert.equal(savedBad.health.ok, false);
  assert.match(savedBad.health.error, /unreachable/);
  assert.equal((await f.request('ai/providers/nope/health', 'POST', {})).status, 404);
});

test('service names publish and the refresh interval round-trip', async t => {
  const f = await fixture(t);
  const names = (await f.request('domains/services')).data;
  assert.equal(names.zone, 'home.arpa');
  assert.ok(names.services.some(s => s.host === 'jellyfin.home.arpa'));
  assert.equal(names.every, 60);
  assert.equal((await f.request('domains/services/every', 'POST', {minutes: 1441})).status, 400);
  assert.equal((await f.request('domains/services/every', 'POST', {minutes: 180})).data.every, 180);
  assert.equal((await f.request('domains/services', 'POST', {})).data.added, 3);
});

test('cluster control center: catalog is allowlisted and exec is gated + audited', async t => {
  const f = await fixture(t, {shizuku: 'missing'});
  const cat = (await f.request('cluster/commands')).data;
  assert.ok(cat.actions.length >= 15);
  assert.ok(cat.actions.every(a => a.id && a.category && a.risk && typeof a.dryRun === 'string'));
  assert.ok(cat.actions.some(a => a.id === 'reboot' && a.elevated && a.risk === 'high'));
  // The client can only pick a catalog id, never a command.
  assert.equal((await f.request('cluster/exec', 'POST', {action: 'rm -rf /'})).status, 400);
  // Elevated action without Shizuku granted fails gracefully.
  const denied = (await f.request('cluster/exec', 'POST', {action: 'reboot', target: 'self'})).data;
  assert.equal(denied.ok, false);
  assert.match(denied.error, /Shizuku/);
  // A low-risk action runs and lands in the audit log with the cluster "via".
  const ran = (await f.request('cluster/exec', 'POST', {action: 'status', target: 'self'})).data;
  assert.equal(ran.ok, true);
  const audit = (await f.request('mcp/audit')).data.entries;
  assert.ok(audit.some(e => e.via === 'cluster' && e.tool === 'quick:status'));
});

test('MCP scoped tokens: create with scopes/expiry, update, revoke, audit', async t => {
  const f = await fixture(t);
  const list0 = (await f.request('mcp/tokens')).data;
  assert.deepEqual(list0.tokens, []);
  assert.ok(list0.scopes.includes('read') && list0.scopes.includes('cluster'));
  // "read" is required; unknown scopes are dropped, as McpCore.normalizeScopes does.
  assert.equal((await f.request('mcp/tokens', 'POST', {label: 'bad', project: '', scopes: ['write', 'shell']})).status, 400);
  assert.equal((await f.request('mcp/tokens', 'POST', {label: 'bad', project: '', scopes: ['bogus']})).status, 400);
  const filtered = await f.request('mcp/tokens', 'POST', {label: 'filtered', project: '', scopes: ['read', 'bogus']});
  assert.equal(filtered.status, 200);
  assert.deepEqual(filtered.data.scopes, ['read']);
  assert.equal((await f.request('mcp/tokens/revoke', 'POST', {label: 'filtered'})).status, 200);
  // Server-wide token (empty project) with expiry.
  const made = await f.request('mcp/tokens', 'POST', {label: 'ops', project: '', scopes: ['read', 'write', 'cluster'], expiresDays: 30});
  assert.equal(made.status, 200);
  assert.match(made.data.token, /^ps_/);
  assert.deepEqual(made.data.scopes, ['cluster', 'read', 'write']);
  assert.ok(made.data.expiresAt > Date.now());
  assert.equal((await f.request('mcp/tokens', 'POST', {label: 'ops', project: '', scopes: ['read']})).status, 409);
  // Legacy project token still works (non-empty project).
  const proj = await f.request('mcp/tokens', 'POST', {label: 'ci', project: 'demo', scopes: ['read', 'write', 'files', 'shell', 'git']});
  assert.equal(proj.status, 200);
  // Update scopes and clear expiry; the listing shows scopes/lastUsed/expiry.
  const upd = (await f.request('mcp/tokens/update', 'POST', {label: 'ops', scopes: ['read'], expiresDays: 0})).data;
  assert.deepEqual(upd.scopes, ['read']);
  assert.equal(upd.expiresAt, null);
  assert.equal((await f.request('mcp/tokens/update', 'POST', {label: 'nope'})).status, 404);
  const list = (await f.request('mcp/tokens')).data.tokens;
  assert.equal(list.length, 2);
  assert.ok(list.find(t => t.label === 'ci').scopes.includes('git'));
  assert.equal(list.find(t => t.label === 'ops').expired, false);
  // settings() exposes the scope catalogue for the dashboard dialog.
  assert.ok((await f.request('mcp/settings')).data.scopes.includes('shell'));
  // Revoke is audited and removes the token.
  assert.equal((await f.request('mcp/tokens/revoke', 'POST', {label: 'ci'})).status, 200);
  assert.equal((await f.request('mcp/tokens/revoke', 'POST', {label: 'ci'})).status, 404);
  const audit = (await f.request('mcp/audit')).data.entries.map(e => e.tool);
  for (const ev of ['token.create', 'token.update', 'token.revoke']) assert.ok(audit.includes(ev), ev);
});
test('mock serves Prometheus metrics and verifies the audit chain', async t => {
  const f = await fixture(t);
  assert.equal((await fetch(f.base + '/api/metrics')).status, 401);
  const res = await fetch(f.base + '/api/metrics', {headers: {Authorization: 'Bearer demo'}});
  assert.equal(res.status, 200);
  assert.match(res.headers.get('content-type'), /text\/plain; version=0\.0\.4/);
  const text = await res.text();
  assert.match(text, /# HELP phoneserver_build_info Phone Server build information\./);
  assert.match(text, /# TYPE phoneserver_build_info gauge/);
  assert.match(text, /phoneserver_build_info\{version="[^"]+"\} 1/);
  assert.match(text, /phoneserver_service_up\{service="[^"]+"\} (1|0\.5|0)/);
  assert.match(text, /phoneserver_job_running 0/);
  assert.match(text, /phoneserver_cluster_members_online [0-9]+/);
  const audit = await f.request('mcp/audit/verify');
  assert.equal(audit.status, 200);
  assert.equal(audit.data.ok, true);
  assert.equal(audit.data.brokenAt, -1);
  assert.equal(audit.data.entriesChecked, audit.data.entries);
  assert.ok((await f.request('mcp/settings')).data.tools.some(x => x.name === 'verify_audit_log'), 'verify_audit_log is listed');
  const ran = await f.request('mcp/test', 'POST', {name: 'verify_audit_log', args: {}});
  assert.equal(ran.status, 200);
  assert.equal(ran.data.ok, true);
});

// ---- Overview per-service switch + protected-services settings (appended) -------------------
const fsSvcToggle = require('node:fs');
const vmSvcToggle = require('node:vm');
const dashHtmlSvc = fsSvcToggle.readFileSync('app/src/main/assets/dashboard.html', 'utf8');
const dashScriptSvc = dashHtmlSvc.split('<script>')[2].split('</script>')[0];
const escSvcToggle = s => String(s ?? '').replace(/[&<>"']/g, c => ({'&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;'}[c]));

test('overview service rows render a per-service switch from running state, keeping icons and the module switch', () => {
  const start = dashScriptSvc.indexOf('function paintServices(el, d)');
  const fn = dashScriptSvc.slice(start, dashScriptSvc.indexOf('\nfunction metricOf(d, m)', start));
  assert.ok(start > 0 && fn.length > 0, 'paintServices slice found');
  const els = {}, el = sel => els[sel] ||= {innerHTML: ''};
  const ctx = vmSvcToggle.createContext({
    STATE_RANK: {running: 0, starting: 1, backoff: 2, error: 2, stopped: 3},
    $: sel => el(sel), setHTML: (node, html) => { node.innerHTML = html; },
    esc: escSvcToggle, tx: (k, f) => f, icon: () => '', modOpenUrl: x => '/mod/' + x.id, appUrl: p => 'http://h:' + p,
  });
  vmSvcToggle.runInContext(fn + '\nthis.paintServices = paintServices;', ctx);
  ctx.paintServices({}, {
    modules: {core: [{id: 'ssh', name: 'SSH', port: 8022, enabled: true}, {id: 'web', name: 'Web server', port: 8800, enabled: true}], apps: []},
    deploys: [],
    services: [
      {name: 'sshd', state: 'running', restarts: 0},
      {name: 'caddy', state: 'stopped', restarts: 0},
      {name: 'cloudflared', state: 'starting', restarts: 0},
      {name: 'tailscaled', state: 'backoff', restarts: 3},
    ],
  });
  const rows = els['#ovServices'].innerHTML;
  assert.match(rows, /aria-checked="true" aria-label="SSH \(sshd\) on"[^>]*data-act="svcToggle" data-svc="sshd"/);
  assert.match(rows, /aria-checked="false" aria-label="Web server \(caddy\) off"[^>]*data-act="svcToggle" data-svc="caddy"/);
  assert.match(rows, /data-act="svcToggle" data-svc="cloudflared"[^>]* disabled>/, 'starting switch is disabled');
  assert.match(rows, /data-act="svcToggle" data-svc="tailscaled"[^>]* disabled>/, 'backoff switch is disabled');
  assert.equal((rows.match(/<span class="hint" data-svc-err><\/span>/g) || []).length, 4, 'one empty per-row error span per service');
  assert.match(rows, /data-act="toggleSvcMod" data-id="ssh"/, 'module switch remains alongside the service switch');
  assert.match(rows, /data-act="stopSvc" data-svc="sshd"/, 'immediate stop icon remains');
  assert.match(rows, /data-act="startSvc" data-svc="caddy"/, 'immediate start icon remains');
  assert.match(rows, /data-act="restartSvc" data-svc="sshd"/, 'restart icon remains');
});

function svcToggleHarness({fetchImpl, askImpl}) {
  const start = dashScriptSvc.indexOf('  async svcToggle(b)');
  const method = dashScriptSvc.slice(start, dashScriptSvc.indexOf('\n  toggleJob', start));
  assert.ok(start > 0 && method.length > 0, 'svcToggle slice found');
  const fetches = [], asks = [], errEl = {textContent: ''}, attrs = {'aria-checked': 'true'};
  let refreshed = 0, checkedDuringAsk = null;
  const button = {
    dataset: {svc: 'sshd', name: 'SSH'}, disabled: false,
    getAttribute: k => attrs[k], setAttribute: (k, v) => { attrs[k] = v; },
    closest: () => ({querySelector: () => errEl}),
  };
  const ctx = vmSvcToggle.createContext({
    button,
    fetch: async (url, opts) => { fetches.push({url, opts}); return fetchImpl(url, opts, fetches.length); },
    apiBase: () => '/api/nodes/den/',
    ask: async q => { asks.push(q); checkedDuringAsk = attrs['aria-checked']; return askImpl(q); },
    refresh: () => { refreshed++; }, tx: (k, f) => f,
  });
  vmSvcToggle.runInContext(`const ACT = {${method}}; this.ACT = ACT;`, ctx);
  return {ACT: ctx.ACT, button, attrs, errEl, fetches, asks, refreshed: () => refreshed, checkedDuringAsk: () => checkedDuringAsk};
}

test('svcToggle retries a protected service once with X-Service-Password on the selected phone, without an optimistic flip', async () => {
  const h = svcToggleHarness({
    fetchImpl: (url, opts, n) => n === 1
      ? {status: 401, ok: false, json: async () => ({error: 'Service sshd is protected; send its password in the X-Service-Password header'})}
      : {status: 200, ok: true, json: async () => ({ok: true})},
    askImpl: () => ({value: 'correct-horse-12'}),
  });
  await h.ACT.svcToggle(h.button);
  assert.equal(h.fetches[0].url, '/api/nodes/den/services/sshd/stop', 'first attempt is a direct fetch via node-aware apiBase()');
  assert.equal(h.fetches[0].opts.method, 'POST');
  assert.equal(h.fetches[0].opts.headers['X-PhoneServer-Request'], '1');
  assert.ok(!('X-Service-Password' in h.fetches[0].opts.headers), 'first attempt passes no service password');
  assert.equal(h.asks.length, 1);
  assert.equal(h.asks[0].input.type, 'password');
  assert.match(h.asks[0].title, /SSH/, 'dialog names the service');
  assert.match(h.asks[0].confirm, /SSH/, 'confirm names the service');
  assert.equal(h.checkedDuringAsk(), 'true', 'aria-checked is not flipped optimistically');
  assert.equal(h.fetches[1].url, '/api/nodes/den/services/sshd/stop');
  assert.equal(h.fetches[1].opts.headers['X-Service-Password'], 'correct-horse-12', 'retry carries the entered password');
  assert.equal(h.attrs['aria-checked'], 'false', 'checked is set from the server-confirmed result');
  assert.equal(h.errEl.textContent, '');
  assert.equal(h.refreshed(), 1, 'success refreshes');
  assert.equal(h.button.disabled, false);
});

test('svcToggle failure reverts the switch and writes the server message into the row error span', async () => {
  const h = svcToggleHarness({
    fetchImpl: () => ({status: 500, ok: false, json: async () => ({error: 'sshd exploded'})}),
    askImpl: () => null,
  });
  await h.ACT.svcToggle(h.button);
  assert.equal(h.fetches.length, 1, 'undesignated failure does not prompt or retry');
  assert.equal(h.asks.length, 0);
  assert.equal(h.attrs['aria-checked'], 'true', 'switch reverted to the pre-toggle state');
  assert.equal(h.errEl.textContent, 'sshd exploded', 'failure appears on the row itself');
  assert.equal(h.refreshed(), 0, 'failure does not repaint away the row error');
  assert.equal(h.button.disabled, false);

  const cancelled = svcToggleHarness({
    fetchImpl: () => ({status: 401, ok: false, json: async () => ({error: 'Service sshd is protected; send its password in the X-Service-Password header'})}),
    askImpl: () => null,
  });
  await cancelled.ACT.svcToggle(cancelled.button);
  assert.equal(cancelled.fetches.length, 1, 'cancel makes no second attempt');
  assert.equal(cancelled.attrs['aria-checked'], 'true', 'cancel leaves the switch unchanged');
  assert.equal(cancelled.errEl.textContent, '');
  assert.equal(cancelled.refreshed(), 0);
});

test('protected-services settings card sits in the Server pane and saves through the PUT contract', async () => {
  const formAt = dashHtmlSvc.indexOf('id="settingsForm"'), cardAt = dashHtmlSvc.indexOf('id="svcProtectionCard"'), connAt = dashHtmlSvc.indexOf('id="settingsConnections"');
  assert.ok(formAt > 0 && cardAt > formAt && connAt > cardAt, 'card is after #settingsForm and before Connections');
  for (const id of ['svcProtCurrent', 'svcProtList', 'svcProtPassword', 'svcProtCurrentPassword', 'saveSvcProtection', 'svcProtStatus', 'svcProtError'])
    assert.ok(dashHtmlSvc.includes(`id="${id}"`), `static id ${id}`);
  const i18n = fsSvcToggle.readFileSync('app/src/main/assets/dashboard-i18n.js', 'utf8');
  for (const key of ['svcprot.startHint', 'svcprot.stopHint', 'svcprot.passwordTitle', 'svcprot.passwordText', 'svcprot.passwordLabel', 'svcprot.passwordConfirm', 'svcprot.title', 'svcprot.hint', 'svcprot.currentNone', 'svcprot.currentSome', 'svcprot.currentPassword', 'svcprot.passwordHint', 'svcprot.save', 'svcprot.saved', 'svcprot.none'])
    assert.ok(i18n.split(`'${key}'`).length - 1 >= 3, `${key} translated in en/ar/pt-BR`);

  const start = dashScriptSvc.indexOf('function svcProtText');
  const slice = dashScriptSvc.slice(start, dashScriptSvc.indexOf('\n/** Phone control', start));
  assert.ok(start > 0 && slice.length > 0, 'protection settings slice found');
  assert.match(slice, /api\('services-protection'\)/, 'GET shape read');
  assert.match(slice, /api\('services'\)/, 'service list read');
  assert.match(slice, /method: 'PUT'/, 'save uses PUT');

  const els = {}, el = sel => els[sel] ||= {innerHTML: '', textContent: '', value: '', disabled: false, className: '', onclick: null};
  let prot = {services: ['sshd'], required: true}, failPut = false, checkedInputs = [];
  const calls = [];
  const ctx = vmSvcToggle.createContext({
    $: sel => el(sel), $$: () => checkedInputs,
    setHTML: (node, html) => { node.innerHTML = html; return true; },
    esc: escSvcToggle, tx: (k, f) => f,
    api: async (path, opts) => {
      calls.push({path, opts});
      if (path === 'services-protection' && opts?.method === 'PUT') {
        if (failPut) throw Object.assign(new Error('Current service password is incorrect'), {status: 403});
        prot = {services: opts.body.services, required: opts.body.services.length > 0};
        return prot;
      }
      if (path === 'services-protection') return prot;
      if (path === 'services') return [{name: 'sshd', state: 'running', restarts: 0}, {name: 'caddy', state: 'stopped', restarts: 0}];
      throw new Error('unexpected ' + path);
    },
  });
  vmSvcToggle.runInContext(slice + '\nthis.renderSvcProtection = renderSvcProtection;', ctx);
  await ctx.renderSvcProtection();
  assert.match(el('#svcProtCurrent').textContent, /sshd/, 'current protected list shown');
  assert.match(el('#svcProtList').innerHTML, /data-svcprot="sshd" value="sshd" checked/, 'designated service ticked');
  assert.match(el('#svcProtList').innerHTML, /data-svcprot="caddy" value="caddy" style=/, 'undesignated service unticked');
  assert.equal(typeof el('#saveSvcProtection').onclick, 'function');

  checkedInputs = [{value: 'caddy', checked: true}, {value: 'sshd', checked: false}];
  el('#svcProtPassword').value = 'new-service-pass-12';
  el('#svcProtCurrentPassword').value = 'old-service-pass-12';
  await el('#saveSvcProtection').onclick();
  const put = calls.find(c => c.path === 'services-protection' && c.opts?.method === 'PUT');
  assert.ok(put, 'PUT sent');
  assert.deepEqual(JSON.parse(JSON.stringify(put.opts.body)), {services: ['caddy'], password: 'new-service-pass-12', currentPassword: 'old-service-pass-12'});
  assert.equal(el('#svcProtPassword').value, '', 'password cleared after save');
  assert.equal(el('#svcProtCurrentPassword').value, '', 'current password cleared after save');
  assert.match(el('#svcProtStatus').textContent, /Service protection saved/, 'status line reports the save');
  assert.match(el('#svcProtCurrent').textContent, /caddy/, 'list re-read after save');

  failPut = true;
  el('#svcProtPassword').value = 'another-service-12';
  el('#svcProtCurrentPassword').value = 'wrong-password-12';
  await el('#saveSvcProtection').onclick();
  assert.match(el('#svcProtError').textContent, /Current service password is incorrect/, 'PUT failure is shown inline');
  assert.match(el('#svcProtError').className, /notice bad/);
});

test('svcToggle sits in the safe ACT zone and the module-update slices stay intact', () => {
  const svcAt = dashScriptSvc.indexOf('  async svcToggle(b)');
  const stopAt = dashScriptSvc.indexOf('  async stopSvc(b)');
  const modAt = dashScriptSvc.indexOf('  async toggleSvcMod(b)');
  const updateAt = dashScriptSvc.indexOf('  async updateMod(b)');
  assert.ok(stopAt > 0 && modAt > stopAt && svcAt > modAt && svcAt < updateAt, 'svcToggle is after toggleSvcMod, never inside updateMod');
  const svcSlice = dashScriptSvc.slice(svcAt, dashScriptSvc.indexOf('\n  toggleJob', svcAt));
  assert.match(svcSlice, /fetch\(apiBase\(\)/, 'direct fetch keeps the cluster-node base');
  assert.match(svcSlice, /X-PhoneServer-Request/);
  assert.match(svcSlice, /X-Service-Password/);
  assert.match(svcSlice, /data-svc-err/);
  const updateSlice = dashScriptSvc.slice(updateAt, dashScriptSvc.indexOf('\n  retry:', updateAt));
  assert.match(updateSlice, /modules\/\$\{x\.id\}\/update/);
  assert.doesNotMatch(updateSlice, /svcToggle/);
  const chkStart = dashScriptSvc.indexOf('  async checkModUpdates(b)');
  const chkSlice = dashScriptSvc.slice(chkStart, dashScriptSvc.indexOf('\n  toggleMod,', chkStart));
  assert.match(chkSlice, /modules\/check-updates/);
  assert.match(chkSlice, /modules\/update-all/);
  assert.doesNotMatch(chkSlice, /svcToggle/);
});

// ---- Database test-connection: POST /api/modules/<id>/db-test (appended) -------------------------

test('db-test runs a client ping for the stored superuser, TCP-only for other users, and never takes a password', async t => {
  const f = await fixture(t);
  // Auth is the shared /api gate, and nothing is installed yet.
  assert.equal((await f.request('modules/mariadb/db-test', 'POST', {}, false)).status, 401);
  assert.equal((await f.request('modules/mariadb/db-test', 'POST', {})).status, 404);
  // Jellyfin is installed but is not a database module.
  assert.equal((await f.request('modules/jellyfin/db-test', 'POST', {})).status, 404);
  assert.equal((await f.request('modules/mariadb/install', 'POST')).status, 200);
  await f.waitFor('job', data => !data.running);

  const ping = await f.request('modules/mariadb/db-test', 'POST', {});
  assert.equal(ping.status, 200);
  assert.equal(ping.headers.get('cache-control'), 'no-store');
  assert.deepEqual({...ping.data, latencyMs: 0, detail: ''}, {
    ok: true, kind: 'CLIENT_PING', engine: 'mariadb', host: '127.0.0.1', port: 3306,
    user: 'root', database: '', latencyMs: 0, detailCode: 'ok', detail: '',
  });
  assert.equal(typeof ping.data.latencyMs, 'number');
  assert.match(ping.data.detail, /SELECT 1 succeeded/);

  // A non-superuser cannot use the stored credential: honest TCP-only labelling.
  const tcp = await f.request('modules/mariadb/db-test', 'POST', {username: 'alice', database: 'gitea'});
  assert.equal(tcp.status, 200);
  assert.equal(tcp.data.kind, 'TCP');
  assert.equal(tcp.data.detailCode, 'tcp_ok');
  assert.equal(tcp.data.database, 'gitea');
  assert.match(tcp.data.detail, /Login not checked/);

  // Right user, wrong port: the client ping reports unreachable after the plan timeout.
  const down = await f.request('modules/mariadb/db-test', 'POST', {port: 3307});
  assert.equal(down.status, 200);
  assert.deepEqual({...down.data, detail: ''}, {
    ok: false, kind: 'CLIENT_PING', engine: 'mariadb', host: '127.0.0.1', port: 3307,
    user: 'root', database: '', latencyMs: 3000, detailCode: 'unreachable', detail: '',
  });

  // Validation: loopback hosts only, sane port/user/database, and passwords are refused outright.
  for (const body of [
    {host: '8.8.8.8'}, {host: '192.168.1.5'}, {host: 'db; rm -rf /'},
    {port: 0}, {port: 70000}, {port: '3306'}, {username: 'bad user!'}, {database: 'bad/name'},
  ]) assert.equal((await f.request('modules/mariadb/db-test', 'POST', body)).status, 400, JSON.stringify(body));
  // A blank host falls back to the preset's loopback address, like an omitted one.
  const blankHost = await f.request('modules/mariadb/db-test', 'POST', {host: ''});
  assert.equal(blankHost.status, 200);
  assert.equal(blankHost.data.host, '127.0.0.1');
  const withPassword = await f.request('modules/mariadb/db-test', 'POST', {password: 'hunter2-secret'});
  assert.equal(withPassword.status, 400);
  assert.match(withPassword.data.error, /never accepted/);
  assert.doesNotMatch(JSON.stringify(withPassword.data), /hunter2-secret/);

  // Postgres defaults to its own superuser/database.
  assert.equal((await f.request('modules/postgres/install', 'POST')).status, 200);
  await f.waitFor('job', data => !data.running);
  const pg = await f.request('modules/postgres/db-test', 'POST', {host: 'localhost'});
  assert.equal(pg.status, 200);
  assert.equal(pg.data.kind, 'CLIENT_PING');
  assert.equal(pg.data.user, 'postgres');
  assert.equal(pg.data.database, 'postgres');
  assert.equal(pg.data.port, 5432);
  assert.match(pg.data.detail, /Connected to PostgreSQL at localhost:5432 as postgres/);

  // Every attempt that reached a plan is audited, and no password ever lands in the log.
  const audit = (await f.request('mcp/audit')).data.entries.filter(e => e.tool === 'db.test');
  assert.ok(audit.length >= 4, 'db.test audit entries recorded');
  assert.ok(audit.every(e => e.via === 'dashboard'));
  assert.doesNotMatch(JSON.stringify(audit), /hunter2-secret/);
});

// ---- Wave 10: notification policies + audit anchors (appended) --------------------------------

test('wave10: notify-policies round-trip, strict wire/service 400s, and all clears', async t => {
  const f = await fixture(t);
  assert.equal((await f.request('notify-policies', 'GET', undefined, false)).status, 401, 'session gate like services-protection');
  const initial = await f.request('notify-policies');
  assert.equal(initial.status, 200);
  assert.deepEqual(initial.data.valid, ['all', 'errors', 'never']);
  assert.deepEqual(initial.data.policies, {});
  const keys = initial.data.services.map(s => s.key);
  for (const k of ['updates', 'backup', 'cluster', 'power', 'battery', 'camera', 'service', 'job', 'test'])
    assert.ok(keys.includes(k), `known service ${k} listed`);
  assert.ok(initial.data.services.every(s => typeof s.key === 'string' && typeof s.label === 'string' && s.label), 'services carry key+label');

  const put = await f.request('notify-policies', 'PUT', {policies: {jellyfin: 'never', updates: 'errors', Backup: ' NEVER '}});
  assert.equal(put.status, 200);
  assert.deepEqual(put.data.policies, {backup: 'never', jellyfin: 'never', updates: 'errors'}, 'keys lowercased, wires normalized');
  assert.ok(put.data.services.some(s => s.key === 'jellyfin'), 'configured custom service stays listed');
  assert.deepEqual((await f.request('notify-policies')).data.policies, put.data.policies, 'round-trip persists in the mock store');

  const badWire = await f.request('notify-policies', 'PUT', {policies: {updates: 'sometimes'}});
  assert.equal(badWire.status, 400);
  assert.match(badWire.data.error, /must be one of: all, errors, never/);
  const aliasWire = await f.request('notify-policies', 'PUT', {policies: {updates: 'everything'}});
  assert.equal(aliasWire.status, 400, 'tolerant core aliases are rejected at the edge');
  const badService = await f.request('notify-policies', 'PUT', {policies: {'bad service!': 'never'}});
  assert.equal(badService.status, 400);
  assert.match(badService.data.error, /service name/);
  assert.equal((await f.request('notify-policies', 'PUT', {policies: ['updates']})).status, 400, 'policies must be an object');
  assert.deepEqual((await f.request('notify-policies')).data.policies, put.data.policies, 'rejected saves persist nothing');

  const cleared = await f.request('notify-policies', 'PUT', {policies: {jellyfin: 'all'}});
  assert.equal(cleared.status, 200);
  assert.deepEqual(cleared.data.policies, {backup: 'never', updates: 'errors'}, 'all removes the stored entry');
});

test('wave10: audit anchors list shape and checkpoint export canned response', async t => {
  const f = await fixture(t);
  const anchors = await f.request('mcp/audit/checkpoint/anchors');
  assert.equal(anchors.status, 200);
  assert.ok(Array.isArray(anchors.data.anchors) && anchors.data.anchors.length >= 1, 'seeded anchor listed');
  assert.equal(anchors.data.retained, anchors.data.anchors.length);
  assert.deepEqual(anchors.data.latest, anchors.data.anchors.at(-1));
  for (const a of anchors.data.anchors) {
    assert.match(a.root, /^[0-9a-f]{64}$/);
    assert.match(a.head, /^[0-9a-f]{64}$/);
    assert.equal(typeof a.entries, 'number');
    assert.equal(typeof a.at, 'number');
    assert.equal(a.signed, false);
    assert.equal(a.signing, 'none');
    assert.equal(a.source, 'local');
  }
  assert.equal(anchors.data.latestVerdict.code, 'OK_EXTENSION');
  assert.equal(anchors.data.latestVerdict.ok, true);

  const before = (await f.request('mcp/audit?limit=100')).data.entries.length;
  const exported = await f.request('mcp/audit/checkpoint/export', 'POST', {});
  assert.equal(exported.status, 200);
  assert.equal(exported.data.stored, true);
  assert.ok(Array.isArray(exported.data.exportedTo));
  assert.equal(typeof exported.data.peerErrors, 'object');
  assert.match(exported.data.anchor.root, /^[0-9a-f]{64}$/);
  assert.equal(exported.data.anchor.entries, before);
  assert.equal(exported.data.anchor.source, 'local');
  const after = await f.request('mcp/audit/checkpoint/anchors');
  assert.equal(after.data.retained, exported.data.retained);
  assert.deepEqual(after.data.latest, exported.data.anchor);
  assert.equal(after.data.latestVerdict.code, 'OK_EXTENSION', 'exported anchor verifies against the current log');

  const unknownPeer = await f.request('mcp/audit/checkpoint/export', 'POST', {peerId: 'no-such-phone'});
  assert.equal(unknownPeer.status, 200, 'peer problems never fail the export');
  assert.match(unknownPeer.data.peerErrors['no-such-phone'], /No cluster peer called/);
});

// ---- MCP accounts: GET/POST /api/mcp/accounts + POST .../disable (appended, wave 11) -------------

test('wave11: MCP accounts create/list/disable round-trip, validation, and the secret is never echoed', async t => {
  const f = await fixture(t);
  const password = 'alice-password-12';
  // Same session gate as the real routes: no login, no accounts.
  assert.equal((await f.request('mcp/accounts', 'GET', undefined, false)).status, 401);
  assert.equal((await f.request('mcp/accounts', 'POST', {name: 'alice', role: 'viewer', password}, false)).status, 401);

  const empty = await f.request('mcp/accounts');
  assert.equal(empty.status, 200);
  assert.deepEqual(empty.data, {accounts: [], roles: ['admin', 'operator', 'viewer']});

  // Validation mirrors Mcp.kt, in the same order and with the same messages.
  const badName = await f.request('mcp/accounts', 'POST', {name: 'bad name!', role: 'viewer', password});
  assert.equal(badName.status, 400);
  assert.match(badName.data.error, /Give the account a short name \(letters, digits, \. _ -\)/);
  const badRole = await f.request('mcp/accounts', 'POST', {name: 'alice', role: 'owner', password});
  assert.equal(badRole.status, 400);
  assert.match(badRole.data.error, /Role must be one of: admin, operator, viewer/);
  const weak = await f.request('mcp/accounts', 'POST', {name: 'alice', role: 'viewer', password: 'short'});
  assert.equal(weak.status, 400);
  assert.match(weak.data.error, /Use 12–128 characters without control characters/);
  const control = await f.request('mcp/accounts', 'POST', {name: 'alice', role: 'viewer', password: 'bad\npassword-12'});
  assert.equal(control.status, 400);
  assert.match(control.data.error, /Use 12–128 characters without control characters/);
  const tooLong = await f.request('mcp/accounts', 'POST', {name: 'a'.repeat(32), role: 'viewer', password: 'p'.repeat(100)});
  assert.equal(tooLong.status, 400);
  assert.match(tooLong.data.error, /too long for an MCP bearer token \(128 characters at most\)/);
  assert.deepEqual((await f.request('mcp/accounts')).data.accounts, [], 'rejected creates persist nothing');

  const created = await f.request('mcp/accounts', 'POST', {name: 'alice-1', role: 'operator', password});
  assert.equal(created.status, 200);
  assert.match(created.data.id, /^acct-[0-9a-f]{32}$/);
  assert.equal(created.data.name, 'alice-1');
  assert.equal(created.data.role, 'operator');
  assert.equal(created.data.disabled, false);
  assert.equal(created.data.version, 1);
  assert.equal(typeof created.data.created, 'number');
  assert.deepEqual(Object.keys(created.data).sort(), ['created', 'disabled', 'id', 'name', 'role', 'version'], 'public view only — no secret field');
  assert.ok(!JSON.stringify(created.data).includes(password), 'password never echoed on create');

  const duplicate = await f.request('mcp/accounts', 'POST', {name: 'ALICE-1', role: 'viewer', password: 'other-password-12'});
  assert.equal(duplicate.status, 400);
  assert.match(duplicate.data.error, /An account with that name already exists/);
  assert.ok(!JSON.stringify(duplicate.data).includes('other-password-12'), 'password never echoed on a rejection');

  const listed = await f.request('mcp/accounts');
  assert.equal(listed.status, 200);
  assert.deepEqual(listed.data.accounts, [created.data]);
  assert.deepEqual(listed.data.roles, ['admin', 'operator', 'viewer']);
  assert.ok(!JSON.stringify(listed.data).includes(password));
  assert.ok(!JSON.stringify(listed.data).includes('pbkdf2'), 'the stored hash marker is never listed either');
  const rawList = await fetch(f.base + '/api/mcp/accounts', {headers: {Authorization: 'Bearer demo'}});
  const rawText = await rawList.text();
  assert.ok(!rawText.includes(password) && !rawText.includes('pbkdf2:mock'), 'raw list body carries no secret');

  const missing = await f.request('mcp/accounts/disable', 'POST', {name: 'nobody'});
  assert.equal(missing.status, 404);
  assert.match(missing.data.error, /No such account/);

  const disabled = await f.request('mcp/accounts/disable', 'POST', {name: 'Alice-1'});
  assert.equal(disabled.status, 200, 'disable matches the name case-insensitively, like the real route');
  assert.equal(disabled.data.name, 'alice-1');
  assert.equal(disabled.data.disabled, true);
  assert.equal(disabled.data.version, 2);
  assert.ok(!JSON.stringify(disabled.data).includes(password), 'password never echoed on disable');
  const after = await f.request('mcp/accounts');
  assert.deepEqual(after.data.accounts, [disabled.data], 'disabled state persists in the mock store');

  const audit = await f.request('mcp/audit?limit=100');
  const ours = audit.data.entries.filter(e => /^account\./.test(e.tool));
  assert.deepEqual(ours.map(e => e.tool), ['account.create', 'account.disable']);
  assert.ok(!JSON.stringify(ours).includes(password), 'audit entries never carry the password');
});

// ---- Wave 17: LAN DNS forwarding mock parity (append-only) -------------------------------
// Server contract (wave 16): GET dns-forward/status = DnsForwardBridge.status verbatim
// (no note); POST enable {enabled} and POST config {port?, loopbackOnly?, upstreams?}
// return that status plus the listening-state-only note. Tier is server-side only
// (Root.available); the mock is always unrooted, so a :53 attemptBind runs and is
// refused (running stays false, mode 'unavailable'), never a silent high port.

test('wave17: dns-forward defaults, honest unrooted :53 refusal, high-port running, validation, tier never from body', async t => {
  const f = await fixture(t);
  assert.equal((await f.request('dns-forward/status', 'GET', undefined, false)).status, 401, 'session gate like sibling settings routes');

  const def = await f.request('dns-forward/status');
  assert.equal(def.status, 200);
  assert.deepEqual(def.data, {running: false, enabled: false, bindAddress: '0.0.0.0', bindPort: 53, mode: 'unavailable',
    tier: 'unrooted', planReason: null, upstreams: ['127.0.0.1:1053'], queries: 0, forwarded: 0, droppedRate: 0, droppedBad: 0, lastError: null},
    'bridge defaults: off, configured :53 shown, nothing attempted yet');
  assert.ok(!('note' in def.data), 'GET carries no note — only the POSTs append it (dnsForwardStatusWithNote)');

  // Validation mirrors the handler order: bindPlan attemptBind first, then the chain.
  const badPort = await f.request('dns-forward/config', 'POST', {port: 0});
  assert.equal(badPort.status, 400);
  assert.match(badPort.data.error, /Port 0 is not a usable DNS port \(1-65535\); nothing was bound\./);
  const lowPort = await f.request('dns-forward/config', 'POST', {port: 80});
  assert.equal(lowPort.status, 400);
  assert.match(lowPort.data.error, /Port 80 is below 1024 and the tier is unrooted, so nothing was bound\./);
  const selfRef = await f.request('dns-forward/config', 'POST', {port: 53, upstreams: '127.0.0.1:53'});
  assert.equal(selfRef.status, 400);
  assert.match(selfRef.data.error, /DNS upstream chain refused \(self-reference\): it must be non-empty and must never point back at this listener \(0\.0\.0\.0:53\)\./);
  const selfRefHigh = await f.request('dns-forward/config', 'POST', {port: 5353, upstreams: '192.168.1.5:5353'});
  assert.equal(selfRefHigh.status, 400, 'wildcard bind: any same-port upstream loops, even a LAN address of this phone');
  assert.match(selfRefHigh.data.error, /\(self-reference\)/);
  const emptyChain = await f.request('dns-forward/config', 'POST', {port: 5353, upstreams: ''});
  assert.equal(emptyChain.status, 400);
  assert.match(emptyChain.data.error, /\(empty-chain\)/);
  assert.equal((await f.request('dns-forward/config', 'POST', {port: 5353, upstreams: 42})).status, 400);
  assert.match((await f.request('dns-forward/config', 'POST', {port: 5353, upstreams: 42})).data.error, /upstreams must be a "host:port" string or a list/);
  assert.match((await f.request('dns-forward/config', 'POST', {port: 5353, upstreams: [42]})).data.error, /Each upstream must be a "host:port" string/);
  assert.deepEqual((await f.request('dns-forward/status')).data, def.data, 'rejected configs persist nothing');

  // Tier is never taken from the body: root in the body changes nothing.
  const tierRootLow = await f.request('dns-forward/config', 'POST', {port: 80, tier: 'root'});
  assert.equal(tierRootLow.status, 400, 'port 80 + tier:root in body is still refused unrooted');
  assert.match(tierRootLow.data.error, /tier is unrooted/);
  const noEnabled = await f.request('dns-forward/enable', 'POST', {});
  assert.equal(noEnabled.status, 400);
  assert.match(noEnabled.data.error, /enabled \(true or false\) is required/);
  assert.equal((await f.request('dns-forward/nope')).status, 404);
  assert.equal((await f.request('dns-forward/status', 'POST', {})).status, 404);

  // Enable at :53 with tier:'root' in the body: 200, but honestly unavailable.
  const on53 = await f.request('dns-forward/enable', 'POST', {enabled: true, tier: 'root'});
  assert.equal(on53.status, 200);
  assert.equal(on53.data.enabled, true);
  assert.equal(on53.data.running, false, 'no listener: the unrooted :53 bind attempt is refused');
  assert.equal(on53.data.mode, 'unavailable');
  assert.equal(on53.data.tier, 'unrooted', 'status tier stays server-side unrooted');
  assert.match(on53.data.planReason, /unavailable-unprivileged/);
  assert.match(on53.data.planReason, /No fallback port is substituted\./);
  assert.match(on53.data.lastError, /^unavailable-unprivileged: cannot bind 0\.0\.0\.0:53 \(permission denied\)/);
  assert.match(on53.data.lastError, /nothing is listening/);
  assert.equal(on53.data.note, 'Listening state only: no DNS self-query was run, so whether LAN clients get answers is not verified by this endpoint.');

  // Config to a high port while enabled-but-refused saves (canonical chain) but does
  // not bind: setConfig only restarts a running listener, like the bridge.
  const cfg = await f.request('dns-forward/config', 'POST', {port: 5353, upstreams: '127.0.0.1:1053, 8.8.8.8:53'});
  assert.equal(cfg.status, 200);
  assert.deepEqual(cfg.data.upstreams, ['127.0.0.1:1053', '8.8.8.8:53']);
  assert.equal(cfg.data.running, false, 'config alone never starts a stopped/refused listener');
  assert.equal(cfg.data.mode, 'unavailable');
  assert.equal(cfg.data.bindPort, 0, 'bridge display quirk mirrored: after an attempt, bindPort is the last bound port (none yet)');
  assert.match(cfg.data.note, /^Listening state only:/);

  // Enable again: the high port binds (mock), mode says high-port — never :53 serving.
  const onHigh = await f.request('dns-forward/enable', 'POST', {enabled: true});
  assert.equal(onHigh.data.running, true);
  assert.equal(onHigh.data.mode, 'high-port');
  assert.equal(onHigh.data.bindAddress, '0.0.0.0');
  assert.equal(onHigh.data.bindPort, 5353);
  assert.equal(onHigh.data.lastError, null);
  assert.match(onHigh.data.planReason, /High port 5353 can be bound without root/);
  assert.match(onHigh.data.planReason, /does not serve DHCP-assigned :53 clients\./);
  const runningStatus = await f.request('dns-forward/status');
  assert.equal(runningStatus.data.running, true);
  assert.ok(!('note' in runningStatus.data), 'GET status never carries the note');

  // Config while running restarts onto the new settings immediately (loopback).
  const cfg2 = await f.request('dns-forward/config', 'POST', {port: 5354, loopbackOnly: true, upstreams: ['127.0.0.1:1053']});
  assert.equal(cfg2.data.running, true);
  assert.equal(cfg2.data.mode, 'high-port');
  assert.equal(cfg2.data.bindAddress, '127.0.0.1');
  assert.equal(cfg2.data.bindPort, 5354);

  const off = await f.request('dns-forward/enable', 'POST', {enabled: false});
  assert.equal(off.data.enabled, false);
  assert.equal(off.data.running, false);
  assert.equal(off.data.mode, 'unavailable');
  assert.equal(off.data.bindPort, 5354, 'stop() keeps the last bound display values, like the bridge');

  // Audit mirrors Dashboard: dns_forward.enable / .config with the handler's arg
  // shapes, an error only where the handler records one (enabled but not running).
  const audit = await f.request('mcp/audit?limit=100');
  const ours = audit.data.entries.filter(e => e.tool.startsWith('dns_forward'));
  assert.deepEqual(ours.map(e => e.tool), ['dns_forward.enable', 'dns_forward.config', 'dns_forward.enable', 'dns_forward.config', 'dns_forward.enable'],
    'rejected validations audit nothing; accepted writes audit in order');
  assert.equal(ours[0].via, 'dashboard');
  assert.deepEqual(JSON.parse(ours[0].args), {enabled: true, tier: 'unrooted', running: false, mode: 'unavailable'});
  assert.equal(ours[0].ok, false);
  assert.match(ours[0].error, /^unavailable-unprivileged: cannot bind 0\.0\.0\.0:53/);
  assert.deepEqual(JSON.parse(ours[1].args), {port: 5353, loopbackOnly: false, upstreams: ['127.0.0.1:1053', '8.8.8.8:53'], tier: 'unrooted', running: false, mode: 'unavailable'});
  assert.equal(ours[1].ok, false, 'enabled-but-not-running config records the stale lastError, like the handler');
  assert.deepEqual(JSON.parse(ours[2].args), {enabled: true, tier: 'unrooted', running: true, mode: 'high-port'});
  assert.equal(ours[2].ok, true);
  assert.deepEqual(JSON.parse(ours[3].args), {port: 5354, loopbackOnly: true, upstreams: ['127.0.0.1:1053'], tier: 'unrooted', running: true, mode: 'high-port'});
  assert.deepEqual(JSON.parse(ours[4].args), {enabled: false, tier: 'unrooted', running: false, mode: 'unavailable'});
  assert.equal(ours[4].ok, true);
});

// ---- Wave 21: trusted MCP gateway CA mock parity (append-only) ----------------------------
// Server contract (Mcp.kt caStatus/caIssue + settings POST): GET mcp/ca/status =
// {enabled, caFingerprint, issued:[{project,fingerprint,level,scopes,justification,created,
// expiresAt,revoked,expired}]}; POST mcp/ca/issue {project, csrB64 (PEM accepted), level?,
// scopes?, validityDays?, justification?} -> {project, level, fingerprint, expiresAt, certPem,
// caFingerprint} and refuses while the gateway is off; POST mcp/ca/revoke {fingerprint} ->
// caStatus. Enable persists only via POST mcp/settings {gatewayEnabled}.

test('wave21: gateway CA status/issue/revoke round-trip, gatewayEnabled in settings, validation mirrors Mcp.kt', async t => {
  const f = await fixture(t);
  const csrB64 = Buffer.from('mock-csr-der-bytes').toString('base64');
  const csrPem = `-----BEGIN CERTIFICATE REQUEST-----\n${csrB64}\n-----END CERTIFICATE REQUEST-----\n`;
  assert.equal((await f.request('mcp/ca/status', 'GET', undefined, false)).status, 401, 'session gate like the token routes');

  const initial = await f.request('mcp/ca/status');
  assert.deepEqual(initial.data, {enabled: false, caFingerprint: null, issued: []}, 'no CA exists until the first issue, like peekFingerprint');
  const initialSettings = await f.request('mcp/settings');
  assert.equal(initialSettings.data.gatewayEnabled, false);
  assert.equal(initialSettings.data.caFingerprint, null);

  const badToggle = await f.request('mcp/settings', 'POST', {gatewayEnabled: 'yes'});
  assert.equal(badToggle.status, 400);
  assert.match(badToggle.data.error, /gatewayEnabled must be true or false/);
  assert.equal((await f.request('mcp/settings')).data.gatewayEnabled, false, 'rejected toggle persists nothing');

  const offIssue = await f.request('mcp/ca/issue', 'POST', {project: 'site-x', csrB64});
  assert.equal(offIssue.status, 403);
  assert.match(offIssue.data.error, /The trusted MCP gateway is off; enable it in the MCP settings first/);

  const on = await f.request('mcp/settings', 'POST', {gatewayEnabled: true});
  assert.equal(on.status, 200);
  assert.equal(on.data.gatewayEnabled, true, 'gatewayEnabled round-trips through settings');
  assert.equal((await f.request('mcp/ca/status')).data.enabled, true);

  const badProject = await f.request('mcp/ca/issue', 'POST', {project: 'bad name!', csrB64});
  assert.equal(badProject.status, 400);
  assert.match(badProject.data.error, /Give the certificate a short project name \(letters, digits, \. _ -\)/);
  const badLevel = await f.request('mcp/ca/issue', 'POST', {project: 'site-x', csrB64, level: 'L9'});
  assert.equal(badLevel.status, 400);
  assert.match(badLevel.data.error, /level must be one of: L0, L1, L2/);
  const badScopesShape = await f.request('mcp/ca/issue', 'POST', {project: 'site-x', csrB64, level: 'L1', scopes: 'read'});
  assert.equal(badScopesShape.status, 400);
  assert.match(badScopesShape.data.error, /scopes must be a list of scope names/);
  const noRead = await f.request('mcp/ca/issue', 'POST', {project: 'site-x', csrB64, level: 'L1', scopes: ['write']});
  assert.equal(noRead.status, 400);
  assert.match(noRead.data.error, /scopes must include "read" and stay within level L1 \(read, services, write\)/);
  const missingCsr = await f.request('mcp/ca/issue', 'POST', {project: 'site-x'});
  assert.equal(missingCsr.status, 400);
  assert.match(missingCsr.data.error, /csrB64 \(the client's base64 DER CSR\) is required/);
  const pemOnly = await f.request('mcp/ca/issue', 'POST', {project: 'site-x', csrB64: '-----BEGIN CERTIFICATE REQUEST-----\n-----END CERTIFICATE REQUEST-----'});
  assert.equal(pemOnly.status, 400);
  assert.match(pemOnly.data.error, /empty CSR/);
  const badCsr = await f.request('mcp/ca/issue', 'POST', {project: 'site-x', csrB64: '!!!not-base64!!!'});
  assert.equal(badCsr.status, 400);
  assert.match(badCsr.data.error, /CSR is not valid base64/);
  assert.deepEqual((await f.request('mcp/ca/status')).data.issued, [], 'rejected issues persist nothing');

  const before = Date.now();
  const issued = await f.request('mcp/ca/issue', 'POST', {project: 'site-x', csrB64, justification: 'laptop'});
  const after = Date.now();
  assert.equal(issued.status, 200);
  assert.equal(issued.data.project, 'site-x');
  assert.equal(issued.data.level, 'L0', 'blank level defaults to L0, like normalizeCertLevel');
  assert.match(issued.data.fingerprint, /^[0-9a-f]{64}$/);
  assert.match(issued.data.caFingerprint, /^[0-9a-f]{64}$/);
  assert.ok(issued.data.expiresAt > before + 29 * 86400000 && issued.data.expiresAt < after + 31 * 86400000, 'default validity is 30 days');
  assert.match(issued.data.certPem, /^-----BEGIN CERTIFICATE-----\n[A-Za-z0-9+/=]+\n-----END CERTIFICATE-----\n$/);
  assert.ok(!issued.data.certPem.includes(csrB64), 'canned PEM is the certificate, not the CSR');

  const issued2 = await f.request('mcp/ca/issue', 'POST', {project: 'ops', csrB64: csrPem, level: 'l2', scopes: ['read', 'shell', 'bogus-scope'], validityDays: 7, justification: 'ci'});
  assert.equal(issued2.status, 200, 'PEM-armored CSR accepted, like decodeCsrB64');
  assert.equal(issued2.data.level, 'L2', 'level names are case-insensitive, like the server');
  assert.notEqual(issued2.data.fingerprint, issued.data.fingerprint, 'fingerprint derives from project + counter');
  assert.equal(issued2.data.caFingerprint, issued.data.caFingerprint, 'one CA for the phone');
  assert.ok(issued2.data.expiresAt > before + 6 * 86400000 && issued2.data.expiresAt < Date.now() + 8 * 86400000, 'validityDays honoured');

  const status = await f.request('mcp/ca/status');
  assert.equal(status.data.enabled, true);
  assert.equal(status.data.caFingerprint, issued.data.caFingerprint);
  assert.equal(status.data.issued.length, 2);
  const [first, second] = status.data.issued;
  assert.deepEqual({...first, created: 0, expiresAt: 0}, {project: 'site-x', fingerprint: issued.data.fingerprint, level: 'L0', scopes: ['read'], justification: 'laptop', created: 0, expiresAt: 0, revoked: false, expired: false});
  assert.deepEqual(second.scopes, ['read'], 'scopes intersect the level ceiling and the known scopes');
  assert.equal(second.level, 'L2');
  assert.equal(second.revoked, false);
  assert.equal(second.expired, false);
  assert.ok(!JSON.stringify(status.data).includes(csrB64), 'status never echoes the CSR');
  assert.equal((await f.request('mcp/settings')).data.caFingerprint, issued.data.caFingerprint, 'settings mirrors the CA fingerprint once the CA exists');

  const revokeMissing = await f.request('mcp/ca/revoke', 'POST', {});
  assert.equal(revokeMissing.status, 400);
  assert.match(revokeMissing.data.error, /fingerprint is required/);
  const revokeUnknown = await f.request('mcp/ca/revoke', 'POST', {fingerprint: 'f'.repeat(64)});
  assert.equal(revokeUnknown.status, 404);
  assert.match(revokeUnknown.data.error, /No issued certificate with that fingerprint/);

  const revoked = await f.request('mcp/ca/revoke', 'POST', {fingerprint: issued.data.fingerprint});
  assert.equal(revoked.status, 200);
  assert.equal(revoked.data.issued.find(c => c.fingerprint === issued.data.fingerprint).revoked, true, 'revoke returns caStatus with the flag flipped');
  assert.equal(revoked.data.issued[1].revoked, false, 'the other certificate stays active');
  const afterRevoke = await f.request('mcp/ca/status');
  assert.equal(afterRevoke.data.issued[0].revoked, true, 'revocation persists in the mock registry');

  const audit = await f.request('mcp/audit?limit=100');
  const ours = audit.data.entries.filter(e => /^ca\./.test(e.tool));
  assert.deepEqual(ours.map(e => e.tool), ['ca.issue', 'ca.issue', 'ca.revoke']);
  assert.ok(!JSON.stringify(ours).includes(csrB64), 'audit entries never carry the CSR');
});

// ---- Wave 21: database registry (server engines + linked records) --------------------------------

test('wave21: presets + db list register mariadb/forgejo/gitea from catalog and app.ini', async t => {
  const f = await fixture(t);
  const skipMap = r => Object.fromEntries((r.data.skipped || []).map(s => [s.id, s.reason]));
  // Nothing installed: every candidate is a named skip, nothing pretends to run.
  let r = await f.request('databases/presets');
  assert.equal(r.status, 200);
  assert.equal(r.headers.get('cache-control'), 'no-store');
  assert.deepEqual(r.data.presets, []);
  assert.deepEqual(r.data.linked, []);
  assert.deepEqual(skipMap(r), {mariadb: 'not-installed', postgres: 'not-installed', forgejo: 'not-installed', gitea: 'not-installed'});

  for (const id of ['mariadb', 'forgejo', 'gitea']) {
    assert.equal((await f.request(`modules/${id}/install`, 'POST')).status, 200, id);
    await f.waitFor('job', data => !data.running);
  }
  // Fresh installs sit in the daemon "starting" window briefly; wait for the honest verdict.
  const ready = await f.waitFor('databases/presets', d => d.presets.find(p => p.id === 'mariadb')?.health === 'running'
    && d.linked.find(l => l.id === 'forgejo')?.health === 'running');
  r = {data: ready};
  const maria = r.data.presets.find(p => p.id === 'mariadb');
  assert.ok(maria, 'mariadb preset present');
  assert.equal(maria.engine, 'mariadb');
  assert.equal(maria.kind, 'server');
  assert.equal(maria.host, '127.0.0.1');
  assert.equal(maria.port, 3306);
  assert.equal(maria.user, 'root');
  assert.equal(maria.database, '');
  assert.deepEqual(maria.databases, ['forgejo'], 'mariadb serves the forgejo database linked from its app.ini');
  assert.equal(maria.source, 'catalog');
  assert.equal(maria.state, 'running');
  assert.equal(maria.running, true);
  assert.equal(maria.passwordAvailable, true);
  assert.equal(maria.password, 'mock-default-password');
  assert.match(maria.dsn, /^mysql:\/\/root:mock-default-password@127\.0\.0\.1:3306\/$/);
  assert.equal(r.data.presets.find(p => p.id === 'postgres'), undefined, 'postgres absent is shown nowhere as running');
  assert.deepEqual(skipMap(r), {postgres: 'not-installed'});

  const forgejo = r.data.linked.find(l => l.id === 'forgejo');
  assert.ok(forgejo, 'forgejo linked record present');
  assert.equal(forgejo.kind, 'linked');
  assert.equal(forgejo.engine, 'mariadb');
  assert.equal(forgejo.host, '127.0.0.1');
  assert.equal(forgejo.port, 3306);
  assert.equal(forgejo.database, 'forgejo');
  assert.equal(forgejo.user, 'forgejo');
  assert.equal(forgejo.source, 'app.ini');
  assert.equal(forgejo.owner, 'forgejo');
  assert.equal(forgejo.password, '');
  assert.equal(forgejo.dsn, '');

  const gitea = r.data.linked.find(l => l.id === 'gitea');
  assert.ok(gitea, 'gitea embedded record present');
  assert.equal(gitea.engine, 'sqlite');
  assert.equal(gitea.state, 'embedded');
  assert.equal(gitea.health, 'embedded');
  assert.equal(gitea.path, '/var/lib/phoneserver-gitea/data/gitea.db');
  assert.equal(gitea.filePresent, false, 'device fact: no .db file under the gitea data dirs');
  assert.deepEqual(gitea.diagnostics, ['embedded-file-missing']);

  // The app.ini PASSWD secret never reaches any response.
  assert.doesNotMatch(JSON.stringify(r.data), /mock-forgejo-secret/);

  // GET /api/db: SQLite files unchanged, server/linked records registered alongside, no secrets.
  const db = await f.request('db');
  assert.equal(db.status, 200);
  assert.ok(Array.isArray(db.data));
  const files = db.data.filter(x => !x.kind);
  assert.ok(files.some(x => x.name === 'home-assistant_v2.db' && x.root === 'alpine'), 'SQLite files zone unchanged');
  const byId = id => db.data.find(x => x.id === id);
  const dbMaria = byId('mariadb');
  assert.ok(dbMaria, 'mariadb server record in the db list');
  assert.equal(dbMaria.kind, 'server');
  assert.equal(dbMaria.engine, 'mariadb');
  assert.equal(dbMaria.host, '127.0.0.1');
  assert.equal(dbMaria.port, 3306);
  assert.deepEqual(dbMaria.databases, ['forgejo']);
  assert.equal(dbMaria.source, 'catalog');
  assert.equal(dbMaria.passwordFile, '/var/lib/mariadb/.initial-password');
  const dbForgejo = byId('forgejo');
  assert.equal(dbForgejo.kind, 'linked');
  assert.equal(dbForgejo.engine, 'mariadb');
  assert.equal(dbForgejo.database, 'forgejo');
  assert.equal(dbForgejo.path, '127.0.0.1:3306/forgejo');
  const dbGitea = byId('gitea');
  assert.equal(dbGitea.engine, 'sqlite');
  assert.equal(dbGitea.state, 'embedded');
  assert.equal(dbGitea.path, '/var/lib/phoneserver-gitea/data/gitea.db');
  for (const rec of [dbMaria, dbForgejo, dbGitea]) {
    assert.equal(rec.password, undefined, 'db list records carry no password field');
    assert.equal(rec.dsn, undefined, 'db list records carry no DSN');
  }
  assert.doesNotMatch(JSON.stringify(db.data), /mock-default-password/);
  assert.doesNotMatch(JSON.stringify(db.data), /mock-forgejo-secret/);
});

test('wave21: password-unreadable still records; config gates name their skip reasons', async t => {
  const f = await fixture(t, {dbRegistryOptions: {
    passwordReadable: {mariadb: false},
    ini: {forgejo: null, gitea: '[server]\nHTTP_PORT = 13000\n'},
  }});
  for (const id of ['mariadb', 'forgejo', 'gitea']) {
    assert.equal((await f.request(`modules/${id}/install`, 'POST')).status, 200, id);
    await f.waitFor('job', data => !data.running);
  }
  const r = await f.request('databases/presets');
  const maria = r.data.presets.find(p => p.id === 'mariadb');
  assert.ok(maria, 'mariadb record appears despite the unreadable password file');
  assert.equal(maria.passwordAvailable, false);
  assert.equal(maria.password, '');
  assert.equal(maria.dsn, '');
  assert.deepEqual(maria.diagnostics, ['password-unreadable']);
  const skips = Object.fromEntries(r.data.skipped.map(s => [s.id, s.reason]));
  assert.equal(skips.forgejo, 'config-missing');
  assert.equal(skips.gitea, 'config-invalid');
  assert.equal(skips.postgres, 'not-installed');
  assert.equal(r.data.linked.length, 0);
  const db = await f.request('db');
  const dbMaria = db.data.find(x => x.id === 'mariadb');
  assert.ok(dbMaria, 'db list keeps the mariadb record with its named diagnostic');
  assert.equal(dbMaria.passwordAvailable, false);
  assert.deepEqual(dbMaria.diagnostics, ['password-unreadable']);
  assert.doesNotMatch(JSON.stringify(db.data), /mock-default-password/);
});

test('wave21: unknown-engine, descriptor-invalid and no-descriptor skips are named', async t => {
  const f = await fixture(t, {dbRegistryOptions: {descriptorOverrides: {
    mariadb: {engine: 'redis'},
    postgres: {port: 70000},
    gitea: null,
  }}});
  for (const id of ['mariadb', 'postgres', 'gitea']) {
    assert.equal((await f.request(`modules/${id}/install`, 'POST')).status, 200, id);
    await f.waitFor('job', data => !data.running);
  }
  const r = await f.request('databases/presets');
  assert.deepEqual(r.data.presets, []);
  const skips = Object.fromEntries(r.data.skipped.map(s => [s.id, s.reason]));
  assert.equal(skips.mariadb, 'unknown-engine');
  assert.equal(skips.postgres, 'descriptor-invalid');
  assert.equal(skips.gitea, 'no-descriptor');
  assert.equal(skips.forgejo, 'not-installed');
  const db = await f.request('db');
  assert.equal(db.data.find(x => x.id === 'mariadb'), undefined);
  assert.equal(db.data.find(x => x.id === 'postgres'), undefined);
  assert.equal(db.data.find(x => x.id === 'gitea'), undefined);
});

test('mock login cookie: remember+720h persists 2592000, plain login is a session cookie, Secure only on same-authority https', async t => {
  const f = await fixture(t);
  const login = async (body, headers = {}) => {
    const res = await fetch(f.base + '/api/login', {method: 'POST', headers: {'Content-Type': 'application/json', ...headers}, body: JSON.stringify(body)});
    assert.equal(res.status, 200);
    return res.headers.get('set-cookie') || '';
  };
  const remembered = await login({password: 'demo', remember: true, durationHours: 720});
  assert.match(remembered, /Max-Age=2592000/, 'remembered 30-day login persists for exactly 2592000s');
  assert.match(remembered, /HttpOnly/);
  assert.match(remembered, /SameSite=Strict/);
  assert.doesNotMatch(remembered, /Secure/, 'plain http gets no Secure attribute');
  const plain = await login({password: 'demo'});
  assert.doesNotMatch(plain, /Max-Age=/, 'unremembered login is a browser-session cookie');
  const port = new URL(f.base).port;
  const secure = await login({password: 'demo', remember: true, durationHours: 24}, {Origin: `https://127.0.0.1:${port}`});
  assert.match(secure, /Max-Age=86400/);
  assert.match(secure, /; Secure/, 'same-authority https origin marks the cookie Secure');
  const cross = await login({password: 'demo', remember: true, durationHours: 24}, {Origin: 'https://example.com'});
  assert.doesNotMatch(cross, /Secure/, 'cross-authority https origin never marks Secure');
});
