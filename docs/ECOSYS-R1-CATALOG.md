# ECOSYS-R1 — Ecosystem inventory and security gates (MCP servers, skills, LSP, plugins)

Goal: curate the ecosystem components Phone Server/OpenCode can adopt, with **secret-free
config**, **default-deny allow/deny**, a read-only inventory and honest limits. Pure
`EcosystemCore.kt` + `EcosystemCoreTest.kt`; guarded by `tests/ecosys.test.cjs`.

## Security rules (enforced in `EcosystemCore`)

- **Secret-free config (`validateConfig`)**: literal secret-like values (`sk-…`, `ghp_…`,
  `github_pat_…`, AWS access keys, PEM private keys) and secret-named keys (`token`,
  `password`, `secret`, `api_key`, `private_key`, …) are rejected unless the value is a
  reference: `vault:<name>`, `{file:<path>}` or `env:<VAR>`. Keys must be simple names;
  control characters are rejected.
- **Allow/deny (`allows`, `enabledIds`)**: default-deny. A component is enabled only when it
  is explicitly in the allowlist and not in the denylist; explicit deny always wins; unknown
  ids are refused. Nothing in the inventory is `defaultAllow`.
- **Inventory (`inventoryJson`)**: id, name, kind, upstream source, license, whether a secret
  is required, risk weight and a note; no credentials, no executable install commands.

## Inventory (metadata only)

| id | kind | source / license | risk | note |
|---|---|---|---|---|
| `mcp-filesystem` | MCP | modelcontextprotocol/servers (filesystem) · MIT | medium | Workspace file access: grant one project folder and allowlist explicitly |
| `mcp-git` | MCP | modelcontextprotocol/servers (git) · MIT | medium | Repository read/history; review before allowing writes |
| `mcp-fetch` | MCP | modelcontextprotocol/servers (fetch) · MIT | medium | Outbound HTTP; network policy and allowlist required |
| `mcp-playwright` | MCP | microsoft/playwright-mcp · Apache-2.0 | high | Browser automation can click/type; explicit allow only |
| `mcp-memory` | MCP | modelcontextprotocol/servers (memory) · MIT | low | Local note store for agent context; no credentials inside |
| `skill-security-hardening` | SKILL | local skills catalogue · see source | low | Review checklist guidance only, no runtime |
| `skill-test-driven-development` | SKILL | local skills catalogue · see source | low | Red-green-refactor guidance only, no runtime |
| `skill-frontend-ui-engineering` | SKILL | local skills catalogue · see source | low | UI quality guidance only, no runtime |
| `skill-debugging-error-recovery` | SKILL | local skills catalogue · see source | low | Root-cause debugging guidance only, no runtime |
| `lsp-kotlin` | LSP | fwcd/kotlin-language-server · MIT | low | Kotlin diagnostics/completion; index stays on device |
| `lsp-typescript` | LSP | typescript-language-server · Apache-2.0 | low | JS/TS diagnostics; index stays on device |
| `lsp-pyright` | LSP | basedpyright · MIT | low | Python diagnostics/type check; index stays on device |
| `lsp-rust` | LSP | rust-lang/rust-analyzer · MIT OR Apache-2.0 | low | Rust diagnostics; index stays on device |
| `lsp-yaml` | LSP | redhat-developer/yaml-language-server · MIT | low | YAML schema validation; index stays on device |
| `plugin-opencode-template` | PLUGIN | opencode.ai/docs/plugins · see source | high | Plugins execute code inside OpenCode; review source and allowlist explicitly |

## Honest limits

- This slice is an **inventory and policy core only**: no component is downloaded, installed,
  configured, launched or enabled by it. Metadata only — external availability, current
  versions and licenses are **NOT VERIFIED** in the sandbox and must be re-checked at adoption.
- No fake setup: there is no installer button and no claim that a server/LSP/plugin is running.
- Wiring an explicit allowlist UI or live MCP/LSP process supervision is a later slice; until
  then `enabledIds` returns only what an explicit allowlist passes.

## Tests

- `EcosystemCoreTest`: secret-free config gate (literal secrets rejected, `vault:`/`{file:`/
  `env:` refs accepted, bad keys/control chars rejected), default-deny allow/deny with deny
  winning, all four kinds present, inventory JSON never auto-enabled.
- `tests/ecosys.test.cjs`: source guards, catalog honesty (no secrets, no install commands)
  and roadmap linkage.
