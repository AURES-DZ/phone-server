// MCP auth cascade fix (2026-12-15 cross-seat 401->429): cheap token
// compares verify BEFORE the brute-force guard so a correct token is
// never locked out by other clients' failures on the same address;
// successes clear the global failure budget. Behavior is JVM-tested in
// AuthSecurityTest; this pins the wiring. Live-seat proof (get_status
// from both seats) additionally needs the bridge credential
// re-provisioned — named in the session report, not claimed here.
// Run with node --test tests/mcp-auth-cascade.test.cjs.
"use strict";
const test = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");

const root = path.join(__dirname, "..");
const read = p => fs.readFileSync(path.join(root, p), "utf8");

test("mcp auth: cheap tokens verify before the guard, accounts keep PBKDF2 guard", () => {
  const mcp = read("app/src/main/java/dev/phoneserver/Mcp.kt");
  assert.match(mcp, /val cheapOk = certScoped != null \|\|/, "cheap-verify bypass exists");
  assert.match(mcp, /scoped != null \|\| oauthScoped != null \|\| McpCore\.tokenMatches\(given, cfg\.mcpToken\)/, "main/scoped/oauth compare is the cheap path");
  assert.match(mcp, /guard\.noteSuccess\(r\.client\)/, "cheap success clears budgets");
  assert.match(mcp, /isAccount -> guard\.password\(r\.client\)/, "account PBKDF2 stays behind the guard");
  assert.match(mcp, /else -> guard\.password\(r\.client\) \{ false \}/, "wrong cheap tokens still count as failures");
});

test("mcp auth: a success clears the global failure budget in AuthSecurity", () => {
  const auth = read("app/src/main/java/dev/phoneserver/AuthSecurity.kt");
  assert.match(auth, /fun noteSuccess\(peer: String\)/, "noteSuccess API exists");
  const succAt = auth.indexOf("if (verify())");
  const slice = auth.slice(succAt, succAt + 700);
  assert.match(slice, /state\.remove\("global"\)/, "success removes the global budget entry");
  const t = read("app/src/test/java/dev/phoneserver/AuthSecurityTest.kt");
  assert.match(t, /successClearsTheGlobalBudget/, "JVM test for global reset");
  assert.match(t, /noteSuccessClearsPeerAndGlobal/, "JVM test for noteSuccess");
});
