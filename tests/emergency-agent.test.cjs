// Emergency agent core wiring: pure policy exists with the scenario
// matrix, attempt caps, kill switch and the verb catalog asserted;
// message grammar refuses free-form text. Execution wiring (tick +
// transport) is a later slice — behavior is JVM-tested in
// EmergencyPolicyCoreTest; device drills stay NOT VERIFIED named.
// Run with node --test tests/emergency-agent.test.cjs.
"use strict";
const test = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");

const root = path.join(__dirname, "..");
const read = p => fs.readFileSync(path.join(root, p), "utf8");

test("emergency core: scenario matrix with caps and kill switch", () => {
  const core = read("app/src/main/java/dev/phoneserver/EmergencyPolicyCore.kt");
  for (const s of ["DISK_FULL", "MEMORY_PRESSURE", "FALLEN_SERVICE", "GATEWAY_DOWN", "DATABASE_DOWN", "NETWORK_CUT", "CRITICAL_BATTERY"])
    assert.match(core, new RegExp(s), `scenario ${s} present`);
  for (const a of ["SAFE_CLEAN_TEMP", "STOP_ELIGIBLE_MODULES", "RESTART_SERVICE", "LOG_ONLY", "RECORD_AND_RECHECK", "DEFER_NONCRITICAL_WAKES", "ESCALATE"])
    assert.match(core, new RegExp(a), `action ${a} present`);
  assert.match(core, /kill-switch/, "kill switch reason");
  assert.match(core, /attempt-cap/, "attempt cap escalation");
  assert.match(core, /restart-cap/, "service restart cap");
  assert.match(core, /dryRun: Boolean = true/, "dry-run default");
  assert.match(core, /IdlePolicyCore\.isHardExempt/, "memory pressure respects hard exemptions");
  assert.match(core, /never.*touched|never.*restarted/i, "database template never touches data (KDoc honesty)");
});

test("emergency core: message grammar catalog has no destructive/deploy verbs", () => {
  const core = read("app/src/main/java/dev/phoneserver/EmergencyPolicyCore.kt");
  const verbs = /enum class Verb[\s\S]*?\)\n/.exec(core)?.[0] || "";
  for (const w of ['START("start")', 'STOP("stop")', 'RESTART("restart")', 'STATUS("status")', 'SAFE_CLEAN("safe-clean")', 'TOGGLE("toggle")'])
    assert.ok(verbs.includes(w), `verb ${w} in catalog`);
  for (const bad of ['"deploy"', '"push"', '"delete"', '"wipe"', '"exec"', '"shell"'])
    assert.ok(!verbs.includes(bad), `no ${bad} verb`);
  assert.match(core, /free-form-refused/, "free-form refusal named");
  assert.match(core, /unknown-device/, "device allowlist refusal named");
  assert.match(core, /dangerous/, "dangerous verbs flagged for confirmation");
  assert.match(core, /fun parseCommand\(/, "pure parser exists");
});

test("emergency core: roadmap records the slice and the named device remainders", () => {
  const roadmap = read("docs/ROADMAP.md");
  const at = roadmap.indexOf("Light emergency agent");
  assert.ok(at > 0, "emergency item present");
  const slice = roadmap.slice(at, at + 9000);
  assert.match(slice, /EmergencyPolicyCore/, "progress names the core slice");
  assert.match(slice, /NOT VERIFIED/, "device drills named unverified");
});
