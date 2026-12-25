// Permanent wake listener wiring: separate :wake process on UDP 8899, signed
// protocol core, dashboard route + cluster card, ServerService re-arm.
// Protocol behavior itself (valid/expired/replay/wrong-signer/scope) is
// JVM-tested in WakeProtocolCoreTest; this guards the wiring and i18n parity.
// Run with node --test tests/wake-listener.test.cjs.
"use strict";
const test = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");

const root = path.join(__dirname, "..");
const read = p => fs.readFileSync(path.join(root, p), "utf8");

test("wake listener: manifest declares a separate :wake specialUse process", () => {
  const manifest = read("app/src/main/AndroidManifest.xml");
  const block = /<service\s+[^>]*android:name="\.WakeListenerService"[\s\S]*?(?:\/>|<\/service>)/.exec(manifest)?.[0] || "";
  assert.ok(block, "WakeListenerService missing from manifest");
  assert.match(block, /android:process=":wake"/, "listener runs in its own :wake process");
  assert.match(block, /android:foregroundServiceType="specialUse"/, "listener declares specialUse");
  assert.match(block, /PROPERTY_SPECIAL_USE_FGS_SUBTYPE/, "specialUse subtype present");
  assert.match(block, /android:exported="false"/, "listener is not exported");
});

test("wake listener: dedicated non-colliding port and signed protocol core", () => {
  const core = read("app/src/main/java/dev/phoneserver/WakeProtocolCore.kt");
  assert.match(core, /const val PORT = 8899/, "dedicated UDP port 8899");
  assert.match(core, /const val EXPIRY_MS = 60_000L/, "60-second expiry");
  assert.match(core, /SHA256withECDSA/, "device-key signatures");
  for (const reason of ["unknown-device", "expired", "replay", "bad-signature", "cert-mismatch", "unsupported-action"])
    assert.match(core, new RegExp(`"${reason}"`), `named refusal ${reason}`);
  const svc = read("app/src/main/java/dev/phoneserver/WakeListenerService.kt");
  assert.match(svc, /DatagramSocket/, "UDP socket owned by the service");
  assert.match(svc, /WakeProtocolCore\.parseAndVerify/, "every packet verified by the core before acting");
  assert.match(svc, /WakeProtocolCore\.inScope/, "source network scope enforced");
  assert.match(svc, /ServerService::class\.java/, "verified wake starts ServerService");
  assert.match(svc, /auditEvent\("wake:/, "every attempt audit-logged");
  assert.match(svc, /bind-failed/, "port conflict surfaces as bind-failed status, not a crash loop");
});

test("wake listener: dashboard route and cluster card with en/ar/pt parity", () => {
  const dash = require("./helpers/dashboard-source.cjs");
  assert.match(dash, /listOf\("wake-listener"\)/, "GET/POST /api/wake-listener routes");
  assert.match(dash, /WakeListenerService\.statusJson/, "status served from the listener heartbeat");
  const html = read("app/src/main/assets/dashboard.html");
  assert.match(html, /id="clWake"/, "cluster wake card present");
  assert.match(html, /async function wakePaint\(\)/, "card paints from the route");
  assert.match(html, /data-act="wakeSet"/, "enable switch wired");
  const i18n = read("app/src/main/assets/dashboard-i18n.js");
  for (const key of ["cluster.wake.title", "cluster.wake.hint", "cluster.wake.enabled",
                     "cluster.wake.alive", "cluster.wake.stopped", "cluster.wake.needs"])
    assert.equal(i18n.split(`'${key}'`).length - 1, 3, `${key} present in en/ar/pt`);
});

test("wake listener: dashboard mock simulates the route", () => {
  const mock = read("tests/dashboard-mock/server.cjs");
  assert.match(mock, /s\[0\] === 'wake-listener'/, "mock GET/POST wake-listener handler");
  assert.match(mock, /wake_listener\.set/, "mock toggle is audit-logged like the real route");
});

test("wake sender: client, ack cert pinning, route and member button wired", () => {
  const client = read("app/src/main/java/dev/phoneserver/WakeClient.kt");
  assert.match(client, /WakeProtocolCore\.buildPacket\(/, "sender signs with the device key");
  assert.match(client, /WakeProtocolCore\.parseAck\(/, "ack verified before reporting success");
  assert.match(client, /peer\.candidates\(\)/, "every known peer address tried");
  const svc = read("app/src/main/java/dev/phoneserver/WakeListenerService.kt");
  assert.match(svc, /put\("cert", Base64\.getEncoder\(\)\.encodeToString\(identity\.cert\.encoded\)\)/,
    "ack carries the receiver cert for fingerprint pinning");
  const core = read("app/src/main/java/dev/phoneserver/WakeProtocolCore.kt");
  assert.match(core, /fun parseAck\(/, "pure ack verifier");
  for (const reason of ["nonce-mismatch", "cert-mismatch", "bad-signature", "expired"])
    assert.match(core, new RegExp(`"${reason}"`), `named ack refusal ${reason}`);
  const dash = require("./helpers/dashboard-source.cjs");
  assert.match(dash, /listOf\("wake", "send"\)/, "POST /api/wake/send route");
  assert.match(dash, /"wake\.send"/, "send audit-logged");
  const html = read("app/src/main/assets/dashboard.html");
  assert.match(html, /data-act="clWake"/, "member card Wake button");
  assert.match(html, /async clWake\(b\)/, "Wake action handler");
  const i18n = read("app/src/main/assets/dashboard-i18n.js");
  for (const key of ["cluster.wake.send", "cluster.wake.sent", "cluster.wake.failed"])
    assert.equal(i18n.split(`'${key}'`).length - 1, 3, `${key} present in en/ar/pt`);
});

test("wake lifecycle (mock): alive -> stopped (kill/disable) -> re-armed alive; sender ack + unknown-peer refusal", async t => {
  const {createMockServer} = require("./dashboard-mock/server.cjs");
  const server = createMockServer({log: () => {}, delayMs: 5, jobStepMs: 1});
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  t.after(() => { server.closeAllConnections(); server.close(); });
  const base = `http://127.0.0.1:${server.address().port}`;
  const req = async (route, method = 'GET', body) => {
    const res = await fetch(base + '/api/' + route, {method, headers: {Authorization: 'Bearer demo', 'Content-Type': 'application/json'}, body: body === undefined ? undefined : JSON.stringify(body)});
    return {status: res.status, data: await res.json()};
  };
  assert.equal((await req('wake-listener')).data.state, 'alive');
  // Simulated kill: listener disabled/stopped — dashboard shows Stopped, not Alive.
  assert.equal((await req('wake-listener', 'POST', {enabled: false})).data.state, 'stopped');
  assert.equal((await req('wake-listener')).data.state, 'stopped');
  // Re-arm (ServerService start -> ensure): back to Alive.
  assert.equal((await req('wake-listener', 'POST', {enabled: true})).data.state, 'alive');
  // Sender: a known member acks verified; an unknown peer is refused by name.
  const cluster = (await req('cluster')).data;
  const member = (cluster.members || []).find(m => m.id);
  assert.ok(member, 'mock cluster has at least one member');
  const sent = await req('wake/send', 'POST', {peerId: member.id});
  assert.equal(sent.data.ok, true);
  assert.equal(sent.data.ackStatus, 'started');
  assert.equal(sent.data.ackVerified, true);
  const refused = await req('wake/send', 'POST', {peerId: 'deadbeefdeadbeef'});
  assert.equal(refused.data.ok, false);
  assert.equal(refused.data.reason, 'unknown-peer');
});

test("wake listener: native app parity (ClusterActivity status line, en/ar/pt strings)", () => {
  const act = read("app/src/main/java/dev/phoneserver/ClusterActivity.kt");
  assert.match(act, /WakeListenerService\.statusJson\(this\)/, "native self card reads the same status source");
  assert.match(act, /R\.string\.cluster_wake_alive/, "alive word from resources");
  assert.match(act, /R\.string\.cluster_wake_needs/, "needs-permission word from resources");
  assert.match(act, /R\.string\.cluster_wake_stopped/, "stopped word from resources");
  for (const [file, alive] of [
    ["app/src/main/res/values/strings.xml", "Wake listener: alive"],
    ["app/src/main/res/values-ar/strings.xml", "مستمع التنبيه: يعمل"],
    ["app/src/main/res/values-pt-rBR/strings.xml", "Listener de ativação: ativo"],
  ]) {
    const xml = read(file);
    assert.match(xml, /name="cluster_wake_alive"/, `${file} alive`);
    assert.match(xml, new RegExp(alive.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')), `${file} alive text`);
    assert.match(xml, /name="cluster_wake_needs"/, `${file} needs`);
    assert.match(xml, /name="cluster_wake_stopped"/, `${file} stopped`);
  }
});

test("wake listener: ServerService re-arms it on every start", () => {
  const server = read("app/src/main/java/dev/phoneserver/ServerService.kt");
  assert.match(server, /WakeListenerService\.ensure\(this\)/, "ensure called from ServerService.onCreate");
});

// Regression guard for Release run 51729971152: ModuleWakeGatewayTest failed
// with NoSuchElementException at teardown (line 116) while the same tree
// passed in Build 51728735474. Socket-set snapshots race handler threads
// removing sockets; cleanup paths must snapshot defensively, never throw.
test("module wake gateway: socket snapshots in cleanup are guarded (Release flake guard)", () => {
  const gateway = read("app/src/main/java/dev/phoneserver/ModuleWakeGateway.kt");
  const gatewayTest = read("app/src/test/java/dev/phoneserver/ModuleWakeGatewayTest.kt");
  assert.match(gateway, /runCatching \{ activeSockets\.toList\(\) \}/, "stop() snapshots defensively");
  assert.match(gatewayTest, /runCatching \{ clients\.toList\(\) \}/, "fake module close snapshots defensively");
  assert.match(gatewayTest, /modules\.toList\(\)\.forEach \{ runCatching \{ it\.close\(\) \} \}/, "teardown closes a snapshot, guarded");
  assert.doesNotMatch(gatewayTest, /modules\.forEach \{ it\.close\(\) \}/, "no unguarded teardown iteration");
});
