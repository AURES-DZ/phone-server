// Alerts v1 wiring: signed ingest bypass, inbox/sources/test management
// routes, HMAC + allowlist in the pure core, dashboard inbox UI with
// en/ar/pt keys, mock parity, and the already-shipped notify
// routing/webhook/digest round-trip fields. Routing/signature behavior is
// JVM-tested in AlertCoreTest; the OnePlus notification + ntfy delivery
// device check stays named NOT VERIFIED until a real alert is delivered.
// Run with node --test tests/alerts.test.cjs.
"use strict";
const test = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");

const root = path.join(__dirname, "..");
const read = p => fs.readFileSync(path.join(root, p), "utf8");

test("alerts: ingest bypasses the session gate but management routes keep it", () => {
  const dash = read("app/src/main/java/dev/phoneserver/Dashboard.kt");
  assert.match(dash, /r\.method == "POST" && r\.path == "\/api\/alerts"\) return alerts\.ingest\(r\)/,
    "signed ingest handled before authorized()");
  assert.match(dash, /seg\.firstOrNull\(\) == "alerts" -> alerts\.api\(r, seg\.drop\(1\)\)/,
    "inbox/sources/test dispatched inside route() behind the session gate");
});

test("alerts: service verifies HMAC per source and audits refusals", () => {
  const svc = read("app/src/main/java/dev/phoneserver/Alerts.kt");
  assert.match(svc, /secrets\.get\("alert_\$source"\)/, "per-source secret from SecretStore");
  assert.match(svc, /SecretStore\(ctx\.getSharedPreferences\("config"/, "secret store backed by the config prefs like Config");
  assert.match(svc, /AlertCore\.verify\(secret, alert, ts, sig/, "HMAC verified before filing");
  assert.match(svc, /auditEvent\(client, "alerts", "alert\.ingest:\$source"/, "attempts audit-logged");
  assert.match(svc, /Notify\.decideFor\(ctx, alert\.source/, "policy gate keyed by source");
  assert.match(svc, /notify\.externalAlert\(/, "delivery through the existing Notify channels");
  assert.match(svc, /INBOX_CAP|AlertCore\.prune/, "bounded inbox");
});

test("alerts: core allowlist, window and literal gate order", () => {
  const core = read("app/src/main/java/dev/phoneserver/AlertCore.kt");
  for (const s of ["monitor", "phone", "sanad", "aures", "wasl", "modem", "ci"])
    assert.match(core, new RegExp(`"${s}"`), `source ${s} allowlisted`);
  assert.match(core, /WINDOW_MS = 300_000L/, "5-minute signature window");
  assert.match(core, /"unknown-field:/, "strict field allowlist");
  assert.match(core, /"secret-shaped:/, "secret shapes refused");
  const decideAt = core.indexOf("fun decide(");
  const slice = core.slice(decideAt, decideAt + 1400);
  assert.ok(slice.indexOf("policyNotifies") < slice.indexOf('"disabled"'), "policy gate first");
  assert.ok(slice.indexOf('"disabled"') < slice.indexOf('"severity"'), "enabled before min severity");
  assert.ok(slice.indexOf("CRITICAL") < slice.indexOf("inQuietHours"), "critical bypasses quiet");
  assert.match(slice, /"cooldown"/, "dedupKey cooldown last");
});

test("alerts: dashboard inbox UI + en/ar/pt parity + mock routes", () => {
  const html = read("app/src/main/assets/dashboard.html");
  assert.match(html, /id="alertsInbox"/, "inbox list element");
  assert.match(html, /async function alertsPaint\(\)/, "inbox painter");
  assert.match(html, /data-act="alertAck"/, "ack action");
  assert.match(html, /data-act="alertSource"/, "source secret action");
  assert.match(html, /data-act="alertTest"/, "test alert action");
  const i18n = read("app/src/main/assets/dashboard-i18n.js");
  for (const key of ["alerts.title", "alerts.intro", "alerts.source", "alerts.makeSecret", "alerts.test", "alerts.inbox", "alerts.clearRead", "alerts.ack"])
    assert.equal(i18n.split(`'${key}'`).length - 1, 3, `${key} present in en/ar/pt`);
  const mock = read("tests/dashboard-mock/server.cjs");
  assert.match(mock, /s\[0\] === 'alerts'/, "mock alerts routes");
  assert.match(mock, /alertInbox/, "mock inbox store");
});

test("alerts: notify routing/webhook/digest fields round-trip (already shipped)", () => {
  const notify = read("app/src/main/java/dev/phoneserver/Notify.kt");
  assert.match(notify, /putString\("webhook", NotifyCore\.webhookTarget/, "webhook saved through validator");
  assert.match(notify, /putInt\("digest", NotifyCore\.parseClock/, "digest saved as clock minute");
  assert.match(notify, /putString\("routes", routesJson\(body\)\)/, "routes saved validated");
  const html = read("app/src/main/assets/dashboard.html");
  assert.match(html, /\$\('#notifyWebhook'\)\.value = s\.webhook/, "webhook loaded into the card");
  assert.match(html, /webhook: \$\('#notifyWebhook'\)\.value, digest: \$\('#notifyDigest'\)\.value/, "webhook+digest saved from the card");
});

test("alerts: roadmap item names the device check as NOT VERIFIED", () => {
  const roadmap = read("docs/ROADMAP.md");
  const at = roadmap.indexOf("Alerts & notifications");
  assert.ok(at > 0, "alerts roadmap item present");
  const slice = roadmap.slice(at, at + 5000);
  assert.match(slice, /NOT VERIFIED/, "device delivery check explicitly unverified");
});
