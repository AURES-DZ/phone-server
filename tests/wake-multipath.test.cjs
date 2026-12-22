// Multi-path wake-up (REQ-20261222-003): offline Wake button stays enabled, paths run in the
// honest order (signed UDP -> Wake-on-LAN -> signed SMS -> local ADB), per-phone wake settings
// are validated and stored, and every result names the real outcome/next step.
// Pure decision tests live in WakePathsCoreTest.kt; this guards wiring, i18n, mock parity and
// the native screen.
"use strict";
const test = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");

const root = path.join(__dirname, "..");
const read = p => fs.readFileSync(path.join(root, p), "utf8");

test("wake paths: signed SMS receiver, certificate pinning and file-backed replay guard", () => {
  const manifest = read("app/src/main/AndroidManifest.xml");
  const block = /<receiver\s+[^>]*android:name="\.WakeSmsReceiver"[\s\S]*?(?:\/>|<\/receiver>)/.exec(manifest)?.[0] || "";
  assert.ok(block, "WakeSmsReceiver missing from manifest");
  assert.match(block, /android:permission="android\.permission\.BROADCAST_SMS"/, "only the system SMS broadcast can reach the receiver");
  assert.match(block, /android:process=":wake"/, "receiver runs in the lightweight wake process");
  assert.match(block, /Telephony\.Sms\.Intents\.SMS_RECEIVED_ACTION|SMS_RECEIVED/, "listens for SMS_RECEIVED");
  const rx = read("app/src/main/java/dev/phoneserver/WakeSmsReceiver.kt");
  assert.match(rx, /WakeSmsCore\.parse/, "parses the PSW1 token");
  assert.match(rx, /WakeSmsCore\.verify\(token, cert, peer\.fingerprint, now\)/, "verifies against the paired cert fingerprint");
  assert.match(rx, /peer-cert-unknown/, "names the missing-certificate state honestly");
  assert.match(rx, /WakeNonceStore/, "uses the file-backed replay guard");
  assert.match(rx, /WakeListenerService\.ACTION_START_SERVER/, "verified SMS asks the foreground listener to start the server");
  const core = read("app/src/main/java/dev/phoneserver/WakePathsCore.kt");
  assert.match(core, /const val PREFIX = "PSW1"/);
  assert.match(core, /SHA256withECDSA/, "signature uses the device key");
  assert.match(core, /val ORDER = listOf\(UDP, WOL, SMS, ADB\)/, "official path order");
  assert.match(core, /fun plan\(/, "pure plan decides usable paths");
  assert.match(core, /fun summary\(/, "pure honest summary");
  assert.match(core, /FORCE_STOP_NOTE/, "force-stop limitation is part of every result");
  assert.match(core, /class WakeNonceStore/, "replay store");
  assert.match(core, /const val MAX = 128/, "replay store is bounded");
});

test("wake sender: tries every usable path in order and stops only on proof", () => {
  const client = read("app/src/main/java/dev/phoneserver/WakeClient.kt");
  assert.match(client, /WakePathsCore\.plan\(target, adbAvailable, prefer\)/, "order comes from the pure plan");
  assert.match(client, /WakePathsCore\.UDP -> tryUdp/, "signed UDP first");
  assert.match(client, /WakePathsCore\.WOL -> tryWol/, "Wake-on-LAN second");
  assert.match(client, /WakePathsCore\.SMS -> trySms/, "signed SMS third");
  assert.match(client, /WakePathsCore\.ADB -> tryAdb/, "local ADB fallback");
  assert.match(client, /attempt\.state == WakePathsCore\.VERIFIED\) break/, "stops only on a proved path");
  assert.match(client, /WakeSmsCore\.build\(identity\.key, state\.id, nonce, exp\)/, "SMS is signed by this phone");
  assert.match(client, /SEND_SMS/, "SMS permission is checked before sending");
  assert.match(client, /am start -n \$ACTIVITY/, "ADB wake starts the activity");
  assert.match(client, /WakePathsCore\.summary\(peer\.name, attempts\)/, "result is the honest summary");
});

test("wake routes: targets store and prefer parameter exist once", () => {
  const dash = require("./helpers/dashboard-source.cjs");
  assert.match(dash, /listOf\("wake", "targets"\)/, "GET/POST/DELETE /api/wake/targets");
  assert.match(dash, /body\.optString\("prefer"\)/, "send accepts a preferred path");
  assert.match(dash, /WakeTargets\(ctx\)\.save/, "settings validated before saving");
  assert.match(dash, /wake\.targets\.set/, "saving wake settings is audit-logged");
  assert.match(dash, /wake\.targets\.remove/, "removing wake settings is audit-logged");
  const snap = JSON.parse(read("docs/dashboard-routes.json"));
  for (const [method, p] of [["GET", "/api/wake/targets"], ["POST", "/api/wake/targets"], ["DELETE", "/api/wake/targets"]]) {
    assert.ok(snap.routes.some(r => r.method === method && r.path === p), `route snapshot has ${method} ${p}`);
  }
  const targets = read("app/src/main/java/dev/phoneserver/WakeTargets.kt");
  assert.match(targets, /WolCore\.parseMac/, "MAC validated with the shared parser");
  assert.match(targets, /WakePathsCore\.normalizePhone/, "phone validated with the shared normalizer");
  assert.match(targets, /writeDurably/, "settings written durably");
});

test("wake dashboard: offline button stays enabled and shows honest progress/result", () => {
  const html = read("app/src/main/assets/dashboard.html");
  const wakeButton = /data-act="clWake"[^>]*>/.exec(html)?.[0] || "";
  assert.ok(wakeButton, "member Wake button present");
  assert.doesNotMatch(wakeButton, /\bdisabled\b/, "Wake button is never disabled just because the peer is offline");
  assert.doesNotMatch(html, /\$\{offline \? 'disabled' : ''\}/, "no offline-disabled wake branch remains");
  assert.match(html, /data-act="wakeCfg"/, "per-phone wake settings gear");
  assert.match(html, /async wakeCfg\(b\)/, "wake settings handler");
  assert.match(html, /wake\/targets/, "dashboard calls the targets route");
  assert.match(html, /function wakeReportHtml\(r\)/, "result dialog lists attempts and next step");
  assert.match(html, /cluster\.wake\.forceStopHint/, "force-stop limitation is shown in settings");
  assert.match(html, /dt\('cluster\.wake\.progress',\s*'Waking…'\)/, "progress state is visible");
  const i18n = read("app/src/main/assets/dashboard-i18n.js");
  for (const key of ["cluster.wake.progress", "cluster.wake.verified", "cluster.wake.delivered",
                     "cluster.wake.next", "cluster.wake.settings", "cluster.wake.mac",
                     "cluster.wake.phone", "cluster.wake.forceStopHint", "cluster.wake.path.udp",
                     "cluster.wake.path.wol", "cluster.wake.path.sms", "cluster.wake.path.adb",
                     "cluster.wake.lastPath", "cluster.wake.saved"]) {
    assert.equal(i18n.split(`'${key}'`).length - 1, 3, `${key} present in en/ar/pt`);
  }
});

test("wake dashboard mock: targets validation, preferred path and multi-path attempts", async t => {
  const {createMockServer} = require("./dashboard-mock/server.cjs");
  const server = createMockServer({log: () => {}, delayMs: 5, jobStepMs: 1});
  await new Promise(resolve => server.listen(0, "127.0.0.1", resolve));
  t.after(() => { server.closeAllConnections(); server.close(); });
  const base = `http://127.0.0.1:${server.address().port}`;
  const req = async (route, method = "GET", body) => {
    const res = await fetch(base + "/api/" + route, {
      method,
      headers: {Authorization: "Bearer demo", "Content-Type": "application/json"},
      body: body === undefined ? undefined : JSON.stringify(body),
    });
    return {status: res.status, data: await res.json()};
  };
  const cluster = (await req("cluster")).data;
  const member = (cluster.members || []).find(m => m.id);
  assert.ok(member, "mock cluster has a member");
  assert.deepEqual((await req("wake/targets")).data.targets, {}, "starts with no saved targets");

  // Bad MAC and bad phone are refused with a reason, not stored.
  const badMac = await req("wake/targets", "POST", {peerId: member.id, mac: "not-a-mac"});
  assert.equal(badMac.status, 400);
  assert.match(badMac.data.error, /MAC/);
  const badPhone = await req("wake/targets", "POST", {peerId: member.id, phone: "123"});
  assert.equal(badPhone.status, 400);
  assert.match(badPhone.data.error, /country code/);

  const saved = await req("wake/targets", "POST", {
    peerId: member.id, mac: "3C-7C-3F-12-34-56", phone: "+213 555 123 456",
    broadcast: "192.168.1.255", port: 9,
  });
  assert.equal(saved.status, 200);
  assert.equal(saved.data.target.mac, "3c:7c:3f:12:34:56");
  assert.equal(saved.data.target.phone, "+213555123456");
  const list = await req("wake/targets");
  assert.equal(list.data.targets[member.id].mac, "3c:7c:3f:12:34:56");
  assert.equal(list.data.targets[member.id].name, member.name);
  assert.equal(list.data.targets[member.id].certKnown, true);
  assert.deepEqual(list.data.order, ["udp", "wol", "sms", "adb"]);

  // With MAC + phone saved, Wake tries UDP, WOL and SMS; prefer moves one to the front.
  const multi = await req("wake/send", "POST", {peerId: member.id});
  assert.equal(multi.data.ok, true);
  assert.equal(multi.data.verified, true);
  assert.equal(multi.data.path, "udp");
  assert.deepEqual(multi.data.attempts.map(a => a.path), ["udp", "wol", "sms"]);
  assert.equal(multi.data.attempts[1].state, "sent");
  assert.equal(multi.data.attempts[2].state, "sent");
  assert.ok(multi.data.forceStop.length > 0, "force-stop truth is always returned");

  const preferred = await req("wake/send", "POST", {peerId: member.id, prefer: "sms"});
  assert.deepEqual(preferred.data.attempts.map(a => a.path), ["sms", "udp", "wol"]);

  const refused = await req("wake/send", "POST", {peerId: "deadbeefdeadbeef"});
  assert.equal(refused.data.ok, false);
  assert.equal(refused.data.delivered, false);
  assert.equal(refused.data.reason, "unknown-peer");
  assert.ok(refused.data.nextStep.length > 0, "named next step on refusal");
  assert.deepEqual(refused.data.attempts, []);

  const removed = await req("wake/targets?peerId=" + member.id, "DELETE");
  assert.equal(removed.status, 200);
  assert.deepEqual((await req("wake/targets")).data.targets, {});
});

test("wake native: offline row can wake and every string ships in en/ar/pt", () => {
  const act = read("app/src/main/java/dev/phoneserver/ClusterActivity.kt");
  assert.match(act, /private fun wakeMember\(/, "native wake handler");
  assert.match(act, /\/api\/wake\/send/, "calls the multi-path wake route");
  assert.match(act, /R\.string\.cluster_wake_offline_hint/, "offline row says tap to wake");
  assert.match(act, /R\.string\.cluster_wake_sending/, "progress word");
  assert.match(act, /R\.string\.cluster_wake_verified/, "verified word");
  assert.match(act, /R\.string\.cluster_wake_delivered/, "sent word");
  assert.match(act, /R\.string\.cluster_wake_refused/, "refusal word");
  assert.match(act, /R\.string\.cluster_wake_next_step/, "next step label");
  assert.match(act, /R\.string\.cluster_wake_attempts/, "attempts label");
  assert.doesNotMatch(act, /row\.setEnabled\(false\)\s*\n\s*membersGroup\.item\(row\.view\)\s*\n\s*continue/,
    "offline member row is no longer hard-disabled");
  for (const file of [
    "app/src/main/res/values/strings.xml",
    "app/src/main/res/values-ar/strings.xml",
    "app/src/main/res/values-pt-rBR/strings.xml",
  ]) {
    const xml = read(file);
    for (const key of ["cluster_wake_action", "cluster_wake_sending", "cluster_wake_verified",
                       "cluster_wake_delivered", "cluster_wake_refused", "cluster_wake_failed",
                       "cluster_wake_next_step", "cluster_wake_attempts", "cluster_wake_offline_hint"]) {
      assert.match(xml, new RegExp(`name="${key}"`), `${file} has ${key}`);
    }
  }
});
