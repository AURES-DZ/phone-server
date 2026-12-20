// Diagnostics page: GET /api/diagnostics + the in-app renderer (tests/diagnostics.test.cjs).
// Runs the pure render slice on its own with a fake DOM, like tests/network-dashboard.test.cjs.
"use strict";
const test = require("node:test");
const assert = require("node:assert/strict");
const vm = require("node:vm");
const fs = require("node:fs");
const html = fs.readFileSync("app/src/main/assets/dashboard.html", "utf8");
const kotlin = fs.readFileSync("app/src/main/java/dev/phoneserver/Dashboard.kt", "utf8");
const core = fs.readFileSync("app/src/main/java/dev/phoneserver/DiagnosticsCore.kt", "utf8");
const script = html.slice(html.indexOf("// ---- Diagnostics ----"), html.indexOf("// ---- Mail and repeater helpers"));

function setup(payload = null) {
  const nodes = new Map(), calls = [];
  function $(key) {
    if (!nodes.has(key)) nodes.set(key, {innerHTML: "", textContent: ""});
    return nodes.get(key);
  }
  const context = vm.createContext({
    $, api: async path => { calls.push(path); if (payload instanceof Error) throw payload; return payload; },
    tab: "diagnostics", ACT: {}, registerPage: () => {},
    esc: s => String(s).replaceAll("&", "&amp;").replaceAll("<", "&lt;").replaceAll(">", "&gt;"),
    setHTML: (el, content) => { el.innerHTML = content; },
    tx: (k, f) => f, dt: (k, f) => f,
    notice: (kind, text) => `<div class="notice ${kind}">${text}</div>`,
  });
  vm.runInContext(script, context);
  return {$, calls, context, run: code => vm.runInContext(code, context)};
}

const sample = {
  status: "warn", generatedAt: 1700000000000, version: "1.0.0", model: "Pixel 8", android: "15",
  sections: [
    {id: "services", tone: "warn", fields: {total: 2, running: 1, serverRunning: true, daemons: [{name: "web", state: "running"}, {name: "cron", state: "backoff"}]}},
    {id: "network", tone: "warn", fields: {enabled: true, state: "NeedsLogin", dnsName: "", peers: 0, peersOnline: 0, dnsPort: 1053, warnings: 0, error: ""}},
    {id: "storage", tone: "bad", fields: {freeMb: 4096, totalMb: 100000, freePercent: 4.096, dataDirMb: 12}},
    {id: "updates", tone: "ok", fields: {version: "1.0.0", latest: "", available: false, cleanInstallRequired: false, state: "idle", checkError: "", checkedAt: 0}},
    {id: "permissions", tone: "warn", fields: {done: 4, total: 6, complete: false, next: "SHIZUKU"}},
  ],
};

test("route, core and page are wired with no placeholder text", () => {
  assert.match(kotlin, /r\.method == "GET" && seg == listOf\("diagnostics"\) -> Response\.json\(diagnosticsJson\(\)\)/);
  assert.match(kotlin, /private fun diagnosticsJson\(\): JSONObject/);
  assert.match(core, /enum|object DiagnosticsCore/);
  assert.match(html, /registerPage\('diagnostics', renderDiagnostics, 0\)/);
  assert.match(html, /data-act="diagRefresh"/);
  assert.doesNotMatch(html, /not yet wired/i, "the diagnostics page no longer shows static placeholders");
  assert.doesNotMatch(html, /static placeholders shown until wired/i);
});

test("renders five live sections, tones and service rows", async () => {
  const t = setup(sample);
  await t.run("renderDiagnostics()");
  assert.deepEqual(t.calls, ["diagnostics"]);
  assert.match(t.$("#diagSummary").innerHTML, /class="badge warn"/, "overall status is warn");
  assert.match(t.$("#diagSummary").innerHTML, /Pixel 8/);
  const cards = t.$("#diagCards").innerHTML;
  assert.equal((cards.match(/data-diag="/g) || []).length, 5);
  assert.match(cards, /1 of 2 services running/);
  assert.match(cards, /web: running/);
  assert.match(cards, /cron: backoff/);
  assert.match(cards, /State: NeedsLogin/);
  assert.match(cards, /4\.0 GB free of 97\.7 GB \(4\.1%\)/);
  assert.match(cards, /Next: shizuku/);
  assert.match(cards, /class="badge bad"/, "storage bad tone is shown");
});

test("escapes untrusted values and says Unavailable instead of faking a section", async () => {
  const t = setup({status: "warn", sections: [
    {id: "services", tone: "warn", fields: {error: "<img src=x onerror=1>"}},
    {id: "network", tone: "warn", fields: {state: "<script>x</script>", peers: 1, peersOnline: 0}},
  ]});
  await t.run("renderDiagnostics()");
  const cards = t.$("#diagCards").innerHTML;
  assert.doesNotMatch(cards, /<img src=x/);
  assert.doesNotMatch(cards, /<script>x/);
  assert.match(cards, /Unavailable: &lt;img src=x onerror=1&gt;/);
  assert.match(cards, /&lt;script&gt;x&lt;\/script&gt;/);
});

test("a failed request shows an error notice and clears stale cards", async () => {
  const t = setup(new Error("boom"));
  t.$("#diagCards").innerHTML = "stale";
  await t.run("renderDiagnostics()");
  assert.match(t.$("#diagSummary").innerHTML, /class="notice bad"/);
  assert.match(t.$("#diagSummary").innerHTML, /boom/);
  assert.equal(t.$("#diagCards").innerHTML, "");
});

test("a response for a tab the user already left is not painted", async () => {
  const t = setup(sample);
  const pending = t.run("renderDiagnostics()");
  t.run('tab = "overview"');
  await pending;
  assert.equal(t.$("#diagSummary").innerHTML, "");
  assert.equal(t.$("#diagCards").innerHTML, "");
});
