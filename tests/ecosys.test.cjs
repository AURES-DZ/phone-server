'use strict';
// ECOSYS-R1: curated inventory of MCP servers, skills, LSP servers and plugins with
// secret-free config validation and a default-deny allow/deny policy. Metadata only:
// nothing is auto-installed, launched or claimed verified here.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');

test('EcosystemCore defines the curated inventory, config gate and allow/deny policy', () => {
  const core = read('app/src/main/java/dev/phoneserver/EcosystemCore.kt');
  assert.match(core, /object EcosystemCore/);
  for (const kind of ['MCP', 'SKILL', 'LSP', 'PLUGIN']) assert.ok(core.includes(`"${kind}"`), kind);
  for (const fn of ['fun inventoryJson(', 'fun validateConfig(', 'fun allows(', 'fun enabledIds(']) assert.ok(core.includes(fn), fn);
  assert.match(core, /vault:/);
  assert.match(core, /file:/);
  assert.match(core, /default-deny|default deny|allowed/);
  // Known real ecosystem entries (metadata only).
  for (const id of ['mcp-filesystem', 'mcp-git', 'mcp-fetch', 'mcp-playwright', 'skill-security-hardening', 'lsp-kotlin', 'plugin-opencode-template'])
    assert.ok(core.includes(id), id);
  const jvm = read('app/src/test/java/dev/phoneserver/EcosystemCoreTest.kt');
  assert.match(jvm, /validateConfigRejectsPlaintextSecretsAndAcceptsRefs/);
  assert.match(jvm, /policyIsDefaultDenyAndDenyWins/);
});

test('ECOSYS-R1 catalog documents security policy and honest limits', () => {
  const doc = read('docs/ECOSYS-R1-CATALOG.md');
  assert.match(doc, /ECOSYS-R1/);
  assert.match(doc, /secret-free/i);
  assert.match(doc, /allow\/deny|allowlist/i);
  assert.match(doc, /default-deny|default deny/i);
  assert.match(doc, /NOT VERIFIED|not installed|metadata only/i);
  assert.match(doc, /mcp-filesystem/);
  assert.match(doc, /lsp-kotlin/);
  assert.match(doc, /plugin-opencode-template/);
  // No secrets and no executable install commands in the catalog.
  assert.doesNotMatch(doc, /sk-[A-Za-z0-9]{20,}|ghp_[A-Za-z0-9]{30,}/);
  assert.doesNotMatch(doc, /\b(?:curl|wget|npm install|pip install)\b/);
});

test('ECOSYS-R1 is tracked on the roadmap with the honest boundary', () => {
  const roadmap = read('docs/ROADMAP.md');
  assert.match(roadmap, /ECOSYS-R1/);
  assert.match(roadmap, /docs\/ECOSYS-R1-CATALOG\.md/);
});
