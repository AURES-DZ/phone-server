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
  const dash = read("app/src/main/java/dev/phoneserver/Dashboard.kt");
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

test("wake listener: ServerService re-arms it on every start", () => {
  const server = read("app/src/main/java/dev/phoneserver/ServerService.kt");
  assert.match(server, /WakeListenerService\.ensure\(this\)/, "ensure called from ServerService.onCreate");
});
