# OpenCode agent module (Phase 2 re-integration)

REQ-20261228-006 removed the previous agent-module integration completely (Phase 1), then
re-introduced a minimal contract from first principles (Phase 2). All three slices are now
shipped and CI-green: server-side contract (Slice 1), ChatGPT-like dashboard chat (Slice 2),
and MCP lifecycle tools (Slice 3).

## One contract

`OpenCodeCore` (pure Kotlin, JVM-tested) defines one lifecycle across API, dashboard and MCP:

| Wire state | Meaning |
| --- | --- |
| `stopped` | Installed but off, or no provider configured. |
| `starting` | Module install/start in progress. |
| `running` | Health probe answered on port 4096. |
| `failed` | Reason given in `reason` (`not-installed`, `no-provider`, `not-running`). |

`OpenCode.status` always returns `status`, `reason`, `defaultModel`, `providers`, `port`,
`installed`, `busy`, `hasPassword` and `message`. Failure reasons are canonical strings, never
daemon log dumps or key material.

## Server-side endpoints

| Method | Path | Purpose |
| --- | --- | --- |
| GET | `/api/opencode`, `/api/opencode/status` | Cached lifecycle + configured provider ids. |
| GET | `/api/opencode/catalog` | Status plus official provider specs and which ones are configured. |
| POST | `/api/opencode/check` | Force a single health probe (re-probe on failure). |
| POST | `/api/opencode/start` | Audited explicit start; idempotent when already healthy. |
| POST | `/api/opencode/stop` | Audited explicit stop; idempotent when already stopped. |
| POST | `/api/opencode/provider` | Store a provider key in the encrypted vault; returns status only. |
| POST | `/api/opencode/provider/remove` | Delete the vault entry and disable the provider. |
| GET | `/api/opencode/chat-models` | Configured provider models available to the dashboard picker (free-first). |
| GET | `/api/opencode/sessions` | List saved conversations. |
| POST | `/api/opencode/sessions` | Create a new conversation. |
| GET | `/api/opencode/sessions/:id/messages` | Read the messages of one conversation. |
| POST | `/api/opencode/sessions/:id/messages` | Send a message and stream the reply as SSE. |
| POST | `/api/opencode/sessions/:id/abort` | Abort an in-flight streamed reply. |

## MCP tools

| Tool | Access | Calls |
| --- | --- | --- |
| `opencode_status` | read-only | `GET /api/opencode/status` |
| `opencode_catalog` | read-only | `GET /api/opencode/catalog` |
| `opencode_start` | write, audited | `POST /api/opencode/start` |
| `opencode_stop` | write, audited | `POST /api/opencode/stop` |

No MCP tool returns key material; start/stop go through the dashboard API so they inherit its checks and audit log.

## Dashboard chat

The OpenCode pane reuses the dashboard's existing AI renderer (`md()`, `copyBtn()`, SSE with `AbortController`): conversation list, new chat, streaming replies and stop, model picker limited to configured/free providers, markdown/code with copy, dark/light themes, Arabic RTL and 360px mobile-safe layout. Copy is localised in EN, AR and PT-BR (`opencode.*` keys in `dashboard-i18n.js`).

## Keys and catalog

- Keys are stored only in `CredentialVault` (encrypted under the device Keystore key) and
  materialised into `0600` `{provider}.key` files; `opencode.json` references `{file:<id>.key}`
  relative to the config directory. No key value is ever returned by an API, logged, or embedded
  in config.
- The model catalog is **configured providers only** — no built-in paid default list. The default
  model is chosen with `AiModelsCore` free-first strength ordering among configured models.
- The health probe uses one endpoint (`/global/health`) and is cached per configuration
  fingerprint: ordinary status reads never probe; a failed probe, a provider change, or an
  explicit `check` re-probes.

## Install and update

`apps.json` installs the pinned npm platform package (`opencode-linux-arm64-musl` or
`opencode-linux-x64-musl`) with SHA-512 integrity verification against the registry, writes
`/opt/opencode/version` only after the atomic swap, and uses the standard `npm` update driver.
The web UI listens on port 4096 with a generated password stored outside the module data folder.

## Verification status

Pure-core JVM tests (`OpenCodeCoreTest`) cover lifecycle, probe caching, fingerprinting, key
validation, configured-only catalog and default-model selection. Node mock tests
(`tests/opencode-phase2.test.cjs`, `tests/opencode-chat.test.cjs`) verify API/dashboard parity.
MCP tools (`opencode_status`/`opencode_catalog` read-only, `opencode_start`/`opencode_stop`
write+audited) are wired through `/api/opencode*`. CI Build/Visual gate every push. On-phone
install, provider connection, start/stop and web UI remain **NOT VERIFIED** on this host
(no device/browser); no screenshot or device result is claimed.
