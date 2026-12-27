# OpenCode on Phone Server

Use OpenCode on the phone itself, or connect an external OpenCode client to Phone Server over MCP.

There are two ways to use OpenCode with Phone Server:

- **Run OpenCode on the phone** as a module. It gets a browser UI on port 4096 and works directly
  on the Phone Server projects. This is the simplest setup and needs no second computer.
- **Run OpenCode on another computer** and connect it to Phone Server's MCP endpoint, so the agent
  can read, edit and run commands on the phone from there.

Both can be used at the same time.

## Before you start

- Use a 64-bit phone (`arm64`) or the `x86_64` build for the on-phone module. It is not available
  on 32-bit ARM.
- Choose a model that supports tool calls if you want the agent to edit files or run commands.

## 1. Run OpenCode on the phone

### Install the module

1. Open **Modules → AI → OpenCode** in the control panel.
2. Press **Install**.

The module download is about 230 MB and is checked against the SHA-512 integrity published by the
npm registry before it is unpacked. The install also adds `git`, `bash` and `ripgrep`, so the agent
can inspect and change a repository and run its tests.

### Open the web UI

1. Press **Open** on the OpenCode card. That link signs you in automatically; browsing to
   `http://<phone-ip>:4096` directly stops at a login prompt every time.

2. Only if the one-tap link is unavailable, read the password with **Connection details** on
   the OpenCode card, then sign in at `http://<phone-ip>:4096` with username `opencode` and
   that password.

The password is generated on first install and is never written to the module log.

> ⚠️ Warning: Treat that password like an SSH key: anyone who has it can edit your projects and run
> commands on the phone. Reach the UI over the LAN or Tailscale; do not publish port 4096 on the
> internet.

### Projects

OpenCode starts in `/mnt/phoneserver/projects`, the same workspace used by SSH and MCP. Create a
project in the control panel, or point **Settings → Developer workspace** at a shared folder such as
`/sdcard/Projects` so the agent sees the files you already edit on the phone.

### Connect a model (required before a session can answer)

OpenCode lists hundreds of models.dev providers even with no key, so a session used to open and
then produce no output. Phone Server now verifies the running server's live catalog and gates
OpenCode on a working provider. OpenCode 1.19 answers the legacy `/provider` endpoint (`all`
providers with their `models`, plus `connected`); newer builds use `/api/provider` and
`/api/model`. Phone Server reconciles both shapes, keeps only providers saved in the vault or
config, and shows each one as **loaded**, **no models** or **not loaded** instead of trusting a
models.dev list:

1. Open **AI → OpenCode** in the control panel. The card shows **Needs a provider** (or the exact
   error) and the **Connect a provider** form when no model is available; the **Open OpenCode**
   button and New session stay disabled behind an explicit explanation page until a provider is
   ready.
2. Pick a provider (for example **Token Harbor**) and paste its API key, then press
   **Save and verify**. The key is stored in the encrypted `CredentialVault`, written only to a
   `0600` key file under `/var/lib/opencode/.config/opencode/`, and never returned or logged.
   Phone Server writes a bounded `opencode.json`: only providers with a key are enabled,
   `model`/`small_model` and the build/plan/title/summary agents are pinned to a model the server
   actually exposes, then restarts and verifies OpenCode.
3. When the card reads **Ready** with a model count and default model, **Open OpenCode** works and
   new sessions answer. If the server still exposes no models or the default model is missing, the
   card shows that exact reason instead of a silent session.

Custom OpenAI-compatible endpoints can supply a base URL and model list in the same form. The
local **llama.cpp** server can be added the same way with base URL `http://127.0.0.1:8090/v1` and a
placeholder key.

> 💡 Tip: Choose a model that supports tool calls. A model without tool support can chat, but it
> cannot edit files or run commands.

### Provider setup (OpenCode 1.19+)

The **AI → OpenCode** card now lists the full provider catalog — TokenHarbor, OpenAI, Anthropic,
Google Gemini, OpenRouter, Groq, Mistral, xAI, DeepSeek, NVIDIA NIM, Together, Fireworks, local
Ollama/llama.cpp and a custom OpenAI-compatible endpoint. Choose one, paste the key (optional for
local models), optionally override the base URL, and press **Test connection**. The test performs
a real `GET /models` plus a one-token completion and reports latency, model count and the exact
error. **Save and verify** stays locked until that test passes; saving stores the key in
CredentialVault (0600 key file, written into `opencode.json` as a relative `{file:<provider>.key}`
reference so OpenCode resolves it inside its config directory), pins the discovered default,
title and small models, restarts OpenCode and verifies `/api/model` is non-empty. Saved providers
can be enabled/disabled and show their last test result.

OpenCode lifecycle is explicit: **Stopped**, **Starting**, **Ready**, **Configuration error** (with
the real log line, never an endless Starting), or **Needs a provider**. Press **Start OpenCode** if
the module is stopped. The default workspace `/mnt/phoneserver/projects` is linked into OpenCode's
home as `projects` so its project picker lists it and a new session can start immediately after a
fresh install.

### Updates and data

The Modules card reports when a newer npm release exists. **Update** downloads it, verifies the
hash and swaps the binary without touching `/var/lib/opencode`, where the settings and sessions
live. **Uninstall** removes the module but keeps your projects and that data folder.

## 2. Connect an external OpenCode over MCP

OpenCode can also run on your laptop while Phone Server provides the tools over MCP.

### Turn on the MCP endpoint

1. Open **MCP** in Phone Server.
2. Turn on **MCP**.
3. Turn on **Allow write** (needed for file edits, `run_command` and `git`).
4. Copy the **token**.

The endpoint is `http://127.0.0.1:8800/mcp` on the phone, or
`http://<phone-ip>:8800/mcp` over the LAN / `http://<phone>.ts.net:8800/mcp` over Tailscale.

For a project-scoped setup, create a **Project token** instead (**MCP → Project tokens**): it only
exposes the developer tools and only inside the chosen project. The MCP card's **opencode** tab
fills the address, the token and the exact snippet, and reports the last call from OpenCode so you
can confirm the connection.

### OpenCode config

Add a remote MCP server to `opencode.json`:

```json
{
  "$schema": "https://opencode.ai/config.json",
  "mcp": {
    "phone-server": {
      "type": "remote",
      "url": "http://127.0.0.1:8800/mcp",
      "enabled": true,
      "headers": { "Authorization": "Bearer <your-token>" }
    }
  }
}
```

If OpenCode runs outside the phone, replace `127.0.0.1` with the phone's LAN or Tailscale address.

### What the agent can do

| Access | Tools | Notes |
| ------ | ----- | ----- |
| Read-only by default | `list_projects`, `list_project_files`, `read_project_file`, `search_project` | |
| Read-only by default | `list_modules`, `list_services`, `get_status`, `get_jobs`, `get_diagnostics` | |
| With **Allow write** | `write_project_file`, `apply_patch` | Edit code |
| With **Allow write** | `run_command` | Run builds/tests inside Alpine (install a toolchain module first) |
| With **Allow write** | `git` | status/diff/log/add/commit/checkout/push/pull |

## Troubleshooting

- **The page does not open:** the module is still starting, or the phone is not reachable on that
  network. Check the module card's log and the port.
- **Login fails:** read the password again with **Connection details**. If the data folder was
  cleared, reinstall the module to generate a new one.
- **The agent cannot edit files:** the selected model must support tool calls. Add a provider key
  in OpenCode settings first.
- **A command is missing:** install the matching toolchain module (Node, Python, Go, C/C++) and
  run the command again; OpenCode works inside the same Alpine installation as SSH.

## Connect a provider (Phone Server 1.0.56+)

OpenCode exposes many models.dev providers even when no API key exists; picking one without a key
gives a silent session (HTTP 401/402/429) or no output. Phone Server now wraps the module:

1. Open **AI → OpenCode** in the dashboard (or open the module: the dashboard shows an explicit
   **Connect a provider** page instead of the OpenCode UI when no working model is verified).
2. Choose the provider (for example **Token Harbor**) and paste its API key. The key is stored in
   Phone Server's encrypted `CredentialVault` (`opencode.<provider>`) and written only to a `0600`
   key file; it is never returned or logged.
3. Phone Server writes `/var/lib/opencode/.config/opencode/opencode.json` with
   `enabled_providers` limited to providers that have a key, `model`/`small_model` and the
   `build`/`plan`/`title`/`summary` agents pinned to a working model (Token Harbor defaults to
   `tokenharbor/deepseek-v4.1-flash:free`), restarts OpenCode, and verifies the live catalog
   exposes it (`GET /provider` on OpenCode 1.19, or `GET /api/provider` + `GET /api/model` on
   newer builds). If not, the dashboard shows the explicit error and a per-provider state
   instead of opening a silent session.
4. A manual provider block with a readable `{file:...}` key (the earlier Token Harbor setup)
   keeps working: discovery treats it as configured, disables keyless providers, pins the
   default model and repairs the defaults on the next OpenCode start.

Status is available at `GET /api/opencode` (`state`: `ready`, `needs-provider`, `starting`,
`error`, `not-installed`); `POST /api/opencode/provider` saves and verifies a key; `POST
/api/opencode/check` re-verifies. `opencode login` device-code is not exposed from the headless
server; the vault path is the guarded setup path on the phone.

## Chat in the dashboard (OCUI-1)

The OpenCode card (**AI → OpenCode**) also hosts a ChatGPT-like chat: conversation list, **New
chat**, streaming replies, **Stop reply**, and a model picker limited to free models from saved
providers only, strongest first. Replies render as markdown/code with a copy button, in Arabic
RTL and at 360px without horizontal overflow. The dashboard talks only to Phone Server
(`GET/POST /api/opencode/sessions`, `.../messages`, `.../messages/stream`, `.../abort`); Phone
Server proxies the running module server with the password file and never returns or logs a
key. The catalog probe caches the answering shape (`GET /provider` on 1.19, else
`GET /api/provider` + `GET /api/model`) and re-probes only on failure. A real on-phone answer
still needs a device check.
