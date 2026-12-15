# Connecting AI assistants (MCP)

**Video:** [Watch the setup on the Phone Server website](https://mecheri-abdellatif-dz.github.io/phone-server/guides/mcp/)

Connect an AI assistant to Phone Server over MCP so it can check the phone and, if you allow it,
manage it.

Phone Server has a built-in [Model Context Protocol](https://modelcontextprotocol.io) server, so
assistants such as Claude, Cursor and VS Code can check on the phone and, if you allow it,
manage it: status, services and their logs, modules, deployments, files, the network, and
Wake on LAN.

It is off by default.

## Before you start

- Have access to the Phone Server control panel so you can turn on MCP and copy the token.
- Have a client ready, such as Claude, Cursor, VS Code or OpenCode.
- For access from outside your home network, make the phone reachable with Tailscale Serve or a
  Cloudflare Tunnel hostname that points at port 8800.

## Turn it on

1. Open the control panel → Settings → MCP and turn the server on.
2. Copy the **MCP token**. It is separate from the control panel password, and only lets clients
   use the tools below.
3. Note the server address. On your home network that's `http://<phone-ip>:8800/mcp`; the
   control panel settings list the phone's addresses. From elsewhere, use Tailscale (with Serve on:
   `https://<name>.<your-tailnet>.ts.net/mcp`) or a Cloudflare Tunnel hostname that points at
   port 8800.

> 💡 Tip: Press **Regenerate** to lock out every client at once.

From a script, with the control panel password:

```sh
curl -H "Authorization: Bearer $PHONESERVER_PASSWORD" -H "Content-Type: application/json" \
     -H "X-PhoneServer-Request: 1" -d '{"enabled":true}' http://192.168.1.20:8800/api/mcp/settings
curl -H "Authorization: Bearer $PHONESERVER_PASSWORD" http://192.168.1.20:8800/api/mcp/token
```

## Client setup

Replace `192.168.1.20` with the phone's address and `ps_…` with your token.

### Claude Code

Run the following command:

```sh
claude mcp add --transport http phone-server http://192.168.1.20:8800/mcp \
  --header "Authorization: Bearer ps_…"
```

### Claude Desktop

1. For servers reachable over HTTPS (for example through Tailscale Serve or a Cloudflare Tunnel),
   use **Settings → Connectors → Add custom connector**.
2. For a server on your home network, add it to `claude_desktop_config.json` through the
   `mcp-remote` bridge:

```json
{
  "mcpServers": {
    "phone-server": {
      "command": "npx",
      "args": ["-y", "mcp-remote", "http://192.168.1.20:8800/mcp", "--allow-http",
               "--header", "Authorization: Bearer ${PHONE_SERVER_MCP_TOKEN}"],
      "env": { "PHONE_SERVER_MCP_TOKEN": "ps_…" }
    }
  }
}
```

### Cursor

Add Phone Server to `~/.cursor/mcp.json` (or `.cursor/mcp.json` in a project):

```json
{
  "mcpServers": {
    "phone-server": {
      "url": "http://192.168.1.20:8800/mcp",
      "headers": { "Authorization": "Bearer ps_…" }
    }
  }
}
```

### VS Code

Add Phone Server to `.vscode/mcp.json`:

```json
{
  "inputs": [
    { "type": "promptString", "id": "phone-server-token", "description": "Phone Server MCP token", "password": true }
  ],
  "servers": {
    "phone-server": {
      "type": "http",
      "url": "http://192.168.1.20:8800/mcp",
      "headers": { "Authorization": "Bearer ${input:phone-server-token}" }
    }
  }
}
```

### OpenCode

Add this to `opencode.json` (or `opencode.jsonc`) in your project or home folder, then restart
OpenCode:

```json
{
  "$schema": "https://opencode.ai/config.json",
  "mcp": {
    "phoneserver": {
      "type": "remote",
      "url": "http://192.168.1.20:8800/mcp",
      "enabled": true,
      "headers": { "Authorization": "Bearer ps_…" }
    }
  }
}
```

The MCP card shows this snippet with your address filled in. Its **opencode** tab reports the
last call from an OpenCode client, so you can see whether the config took effect.

### Older clients (HTTP + SSE)

Clients that only speak the 2024-11-05 transport connect to `http://<phone-ip>:8800/mcp/sse`
with the same `Authorization` header; the stream tells them where to post messages.

## Tools

| Tool | What it does | Needs "allow write" |
|------|--------------|:---:|
| `get_status` | Battery, temperature, memory, storage, CPU, uptime, addresses | |
| `network_info` | Network interfaces, Tailscale and Cloudflare Tunnel state | |
| `list_services` | Services and their state | |
| `get_service_logs` | Last lines of a service's log (`name`, `lines` up to 200) | |
| `list_modules` | Built-in modules and catalog apps | |
| `list_deployments` | Git deployments | |
| `list_files` | Locations, or a folder in one (`root`, `path`) | |
| `read_text_file` | Start of a text file (`root`, `path`, `maxBytes` up to 256 KB) | |
| `restart_service` | Restarts a service (`name`) | yes |
| `redeploy` | Pulls and rebuilds a deployment (`id`) | yes |
| `wake_on_lan` | Wakes a saved device (`device`: its name or id) | yes |
| `device_admin` | Device-administrator status, or `lock`, `password`, `wipe` (wipe needs `confirm=ERASE`) | yes |

The control panel's MCP card lists every tool the running build exposes, with a **Can change**
badge, so the list always matches the app. Tools that change things are only offered after you
turn on **Allow write** in the MCP settings. Files are limited to the file browser's locations,
with the same rules: nothing outside a location, including through `..` or symlinks. Note that
this includes the SSH home folder and, if you granted storage access, the phone's storage.

## Project tokens

A master token opens every tool. For an assistant that only needs to work in one project, create
a **project token** instead: MCP → **Project tokens** → name it (`laptop`) and pick the project.

- It only exposes the developer tools: `list_project_files`, `read_project_file`,
  `write_project_file`, `apply_patch`, `search_project`, `run_command` and `git`. Every call is
  pinned to that project, so the assistant cannot read or write another one.
- The pin is enforced on disk, not just by name: a project folder that is a symlink resolving
  outside the workspace is rejected, and `search_project` never follows a symlinked folder or
  reads a file whose real path is outside the project. The same guard covers the README the token
  can read as an MCP resource. `run_command` and `git` from a project token run **confined**: inside
  Alpine only that project folder is bound in, so the command cannot reach other projects or the
  phone's storage (the master token's commands keep the wide workspace binds).
- It cannot restart services, change settings, install modules or see the audit log.
- Like the master token it only gets write access when **Allow changes** is on; otherwise it is
  read-only.
- Tokens are stored as SHA-256 hashes; the control panel shows a short key prefix and the creation
  date. **Revoke** deletes one, and the client using it stops immediately.

The same actions are available over HTTP with the control panel password:

```sh
curl -H "Authorization: Bearer $PHONESERVER_PASSWORD" http://192.168.1.20:8800/api/mcp/tokens
curl -H "Authorization: Bearer $PHONESERVER_PASSWORD" -H "Content-Type: application/json" \
  -d '{"label":"laptop","project":"site"}' http://192.168.1.20:8800/api/mcp/tokens
curl -H "Authorization: Bearer $PHONESERVER_PASSWORD" -H "Content-Type: application/json" \
  -d '{"label":"laptop"}' http://192.168.1.20:8800/api/mcp/tokens/revoke
```

## Tool permissions, limits and the test console

MCP → **Tool permissions** is the matrix for the whole server. Switch a tool off and it disappears
from every client and from the control panel agent at the next request; read-only tools are safe to
keep on, while tools that change the phone still need **Allow changes**. The paragraph above the
matrix explains that distinction, and each tool keeps its **Read-only** or **Can change** badge so
you can tell them apart without guessing from the name.

Beside the matrix, **Requests per minute per client** caps how often one address may call the
server. `0` (the default) turns the limit off. A client that goes over gets HTTP 429 with a
`Retry-After` header and can try again after the window; the setting is validated to 0–600.

The **Test a tool** console lets you try a tool before you trust it:

- Pick a tool, edit the JSON arguments and press **Run**. A read-only tool really runs and its
  call appears in the audit log.
- A tool that changes the phone is not executed from the console. Its arguments are validated and
  the result says it was a dry run, so testing can never restart a service or wipe the phone by
  accident.
- The panel shows the JSON schema the tool accepts, so you can see required fields and limits.
- A tool that is switched off in the matrix cannot be tested either; the console answers HTTP 403.

## Security

- Clients need the MCP token; five wrong tokens from one address lock it out for 15 minutes.
- Requests from web pages on other sites are refused (the `Origin` header must match), which
  also stops DNS-rebinding attacks.
- Every tool call is logged to `files/logs/mcp-audit.jsonl` (time, client address, tool,
  arguments, result). The control panel shows it, and `GET /api/mcp/audit?limit=100` returns it.

> ⚠️ Warning: Plain `http://` on your home network is like the control panel itself: fine on a
> network you trust. From outside, use Tailscale or a Cloudflare Tunnel, which add HTTPS.

## The control panel agent

The control panel's AI chat can use the same tools with the models you set up in AI (on the phone
or a cloud service; the model must support tool calling). Read-only tools run right away;
anything that changes something waits for you to approve or reject it in the control panel.

## Troubleshooting

- **HTTP 403 in the test console:** a tool that is switched off in the matrix cannot be tested
  either; the console answers HTTP 403.
- **HTTP 429:** a client that goes over **Requests per minute per client** gets HTTP 429 with a
  `Retry-After` header and can try again after the window.
- **Token lockout:** five wrong tokens from one address lock it out for 15 minutes.
- **A request is refused because of `Origin`:** requests from web pages on other sites are refused
  because the `Origin` header must match, which also stops DNS-rebinding attacks.
