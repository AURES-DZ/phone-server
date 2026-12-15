// Shizuku MCP tools wiring: install_apk + allowlisted shizuku_shell are
// registered write+shell tools, dispatched through ShizukuShellCore, and the
// scope matrix admits them only with the shell scope. The allowlist behavior
// itself (accept/refuse per grammar, metachars) is JVM-tested in
// ShizukuShellCoreTest; the on-device Sanad install/run/logcat/screenshot
// check stays named NOT VERIFIED until the first real use.
// Run with node --test tests/shizuku-mcp.test.cjs.
"use strict";
const test = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");

const root = path.join(__dirname, "..");
const read = p => fs.readFileSync(path.join(root, p), "utf8");

test("shizuku mcp: both tools registered write+shell in the catalog", () => {
  const core = read("app/src/main/java/dev/phoneserver/McpCore.kt");
  assert.match(core, /Tool\("install_apk"/, "install_apk in catalog");
  assert.match(core, /Tool\("shizuku_shell"/, "shizuku_shell in catalog");
  for (const name of ["install_apk", "shizuku_shell"]) {
    const at = core.indexOf(`Tool("${name}"`);
    const slice = core.slice(at, at + 1400);
    assert.match(slice, /write = true, group = "shell"/, `${name} is write+shell`);
  }
  assert.match(core, /"shell", "git"/, "shell scope exists in SCOPES");
});

test("shizuku mcp: dispatch validates through the allowlist core, reusing the bridge", () => {
  const mcp = read("app/src/main/java/dev/phoneserver/Mcp.kt");
  assert.match(mcp, /"install_apk" -> installApkTool\(a\)/, "install_apk dispatch");
  assert.match(mcp, /"shizuku_shell" -> shizukuShellTool\(a\)/, "shizuku_shell dispatch");
  assert.match(mcp, /ShizukuShellCore\.validate\(a\.optString\("command"\)\)/, "shell commands validated before exec");
  assert.match(mcp, /ShizukuBridge\.exec\(command, timeoutMs\)/, "validated command runs on the Shizuku bridge");
  assert.match(mcp, /ShizukuBridge\.installApk\(file\)/, "install reuses ShizukuBridge.installApk");
  assert.match(mcp, /ShizukuShellCore\.normalizeSharedApkPath/, "install path restricted to shared storage");
  assert.match(mcp, /"pm uninstall \$pkg"/, "fresh mode uninstalls through the allowlist validator");
});

test("shizuku mcp: allowlist core names every grammar family and refusal", () => {
  const core = read("app/src/main/java/dev/phoneserver/ShizukuShellCore.kt");
  for (const family of ['"pm"', '"am"', '"logcat"', '"dumpsys"', '"uiautomator"', '"screencap"'])
    assert.match(core, new RegExp(family), `allowlist covers ${family}`);
  for (const reason of ["shell-metachar", "command-not-allowlisted", "logcat-requires-dump-flag",
                        "pm-install-path-not-shared-apk", "screencap-requires-png-path"])
    assert.match(core, new RegExp(`"${reason}"`), `named refusal ${reason}`);
  assert.match(core, /\/system\/bin\/sh/, "core documents the sh -c exec boundary");
});

test("shizuku mcp: scope matrix admits the shell set incl. both new tools", () => {
  const matrix = read("app/src/test/java/dev/phoneserver/McpScopeMatrixTest.kt");
  assert.match(matrix, /setOf\("run_command", "adb_shell", "install_apk", "shizuku_shell"\)/,
    "shell-scope write set updated with the new tools");
});

test("shizuku mcp: roadmap names the first-use device check as NOT VERIFIED", () => {
  const roadmap = read("docs/ROADMAP.md");
  const at = roadmap.indexOf("Generalized staged-APK install");
  assert.ok(at > 0, "staged-APK roadmap item present");
  const slice = roadmap.slice(at, at + 4000);
  assert.match(slice, /shizuku_shell/, "progress records the shell tool");
  assert.match(slice, /NOT VERIFIED/, "device check explicitly unverified");
});
