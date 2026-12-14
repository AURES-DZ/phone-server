# OpenCode on Phone Server

There are two ways to use OpenCode with Phone Server:

- **Run OpenCode on the phone** as a module. It gets a browser UI on port 4096 and works directly
  on the Phone Server projects. This is the simplest setup and needs no second computer.
- **Run OpenCode on another computer** and connect it to Phone Server's MCP endpoint, so the agent
  can read, edit and run commands on the phone from there.

Both can be used at the same time.

## 1. Run OpenCode on the phone

### Install the module

In the dashboard open **Modules → AI → OpenCode** and press **Install**. The module needs a 64-bit
phone (`arm64`) or the `x86_64` build; it is not available on 32-bit ARM. The download is about
230 MB and is checked against the SHA-512 integrity published by the npm registry before it is
unpacked.

The install also adds `git`, `bash` and `ripgrep`, so the agent can inspect and change a repository
and run its tests.

### Open the web UI

Press **Open** on the OpenCode card, or browse to:

```
http://<phone-ip>:4096
```

The username is `opencode`. The password is generated on first install and is never written to the
module log. Read it with **Connection details** on the OpenCode card, or from SSH:

```sh
cat /var/lib/opencode/password
```

Treat that password like an SSH key: anyone who has it can edit your projects and run commands on
the phone. Reach the UI over the LAN or Tailscale; do not publish port 4096 on the internet.

### Projects

OpenCode starts in `/mnt/homedroid/projects`, the same workspace used by SSH and MCP. Create a
project in the dashboard, or point **Settings → Developer workspace** at a shared folder such as
`/sdcard/Projects` so the agent sees the files you already edit on the phone.

### Connect a model

In OpenCode's settings add a provider key (OpenAI, Anthropic, OpenRouter, Groq and others), or use
the local **llama.cpp** server:

- Base URL: `http://127.0.0.1:8090/v1`
- API key: anything, or leave it empty
- Model: the model name shown in the AI page

Choose a model that supports tool calls. A model without tool support can chat, but it cannot edit
files or run commands.

### Updates and data

The Modules card reports when a newer npm release exists. **Update** downloads it, verifies the
hash and swaps the binary without touching `/var/lib/opencode`, where the settings and sessions
live. **Uninstall** removes the module but keeps your projects and that data folder.

## 2. Connect an external OpenCode over MCP

OpenCode can also run on your laptop while Phone Server provides the tools over MCP.

### Turn on the MCP endpoint

In Phone Server → **MCP**:

- turn on **MCP**,
- turn on **Allow write** (needed for file edits, `run_command` and `git`),
- copy the **token**.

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

Read-only by default:

- `list_projects`, `list_project_files`, `read_project_file`, `search_project`
- `list_modules`, `list_services`, `get_status`, `get_jobs`, `get_diagnostics`

With **Allow write**:

- `write_project_file`, `apply_patch` — edit code
- `run_command` — run builds/tests inside Alpine (install a toolchain module first)
- `git` — status/diff/log/add/commit/checkout/push/pull

## Troubleshooting

- **The page does not open:** the module is still starting, or the phone is not reachable on that
  network. Check the module card's log and the port.
- **Login fails:** read the password again with **Connection details**. If the data folder was
  cleared, reinstall the module to generate a new one.
- **The agent cannot edit files:** the selected model must support tool calls. Add a provider key
  in OpenCode settings first.
- **A command is missing:** install the matching toolchain module (Node, Python, Go, C/C++) and
  run the command again; OpenCode works inside the same Alpine installation as SSH.
