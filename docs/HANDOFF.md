# Handoff — Phone Server: features, faults and remaining work

Last updated: 14 December 2026 (release **1.0.46** in build; v1.0.45 tag moved to include the
storage-test fix and its Release run is rebuilding). Central section inventory:
[`INVENTORY.md`](INVENTORY.md).

**Resume from any machine:** read [`AGENT-PROMPT.md`](AGENT-PROMPT.md) first — the full brief
(permissions to obtain first, repo map, stages, release steps, MCP tools, where the last session
stopped) — then the programme charters in [`MISSIONS.md`](MISSIONS.md) and the live resume point in
[`EXECUTION-MASTER-LEDGER.md`](EXECUTION-MASTER-LEDGER.md) (current mission, phase, task, agent,
findings, incidents, blockers, deferred device tests). Then clone the repo and run
`node tools/handoff.mjs` to regenerate
[`status.json`](status.json), a machine-readable index of what is open, what is partial, which
reported faults still need a device check, the mission states, the checkpoint, the findings and
incidents, and the newest release notes. The full detail lives in
[`ROADMAP.md`](ROADMAP.md) (features), [`NOTES.md`](NOTES.md) (reported faults, newest first) and
[`releases/`](releases/).

```sh
git clone git@github-phoneserver:mecheri-abdellatif-dz/phone-server.git
cd phone-server && git checkout my-main
node tools/handoff.mjs      # prints the current counts + writes docs/status.json
```

## State at handoff

| | |
|---|---|
| Published | up to `v1.0.44` upstream; `v1.0.45` tag moved to the storage-fix commit, Release run rebuilding |
| Building | **`v1.0.46`** on `my-main`: cluster control center (allowlisted quick actions), MCP scoped tokens v2, HA rollback/witness fixes, native `ClusterActivity`, `docs/INVENTORY.md` |
| Phone | reachable via MCP at `http://192.168.1.5:8800/mcp`, runs **1.0.44**; `list_updates` will show 1.0.45/1.0.46 once their releases publish |
| Verified on the phone | MariaDB **installs** (`installed=true`); Shadowsocks **installs and runs**; one `ai-llama` daemon; AdGuard names registered by hand; all-files access granted |
| Pending device verification | MariaDB **start** (fixed in 1.0.32), ntfy (1.0.31), PostgreSQL retry, the phone folder for OpenCode, the 1.0.30 AI page and Settings rows |

## How to continue

```sh
git pull                          # branch my-main, remote origin (SSH deploy key)
source tools/dev.sh && ./gradlew testFullDebugUnitTest lintFullDebug
node --test tests/specific.test.cjs        # media-stack.test.cjs hangs on Windows; skip it
node tools/marketing/check-site.mjs
```

Release: bump `version.properties`, add `docs/releases/vX.Y.Z.md`, a CHANGELOG section, and move the
`## X.Y.Z` heading in `docs/NOTES.md` to the new version (a test requires the newest heading to match
`version.properties`). Then `git tag vX.Y.Z` and push the tag; CI builds every APK plus the desktop
and llama bundles. Device: `adb connect <ip:port>`, install the `-arm64-v8a.apk`, and read state with
`adb shell curl -s -H 'X-PhoneServer-Request: 1' http://127.0.0.1:8800/api/status`.

### Monitoring from anywhere

- **Phone**: `GET /api/status` (version, root, uptime), `GET /api/overview` (services, modules, the
  current job and its log), `GET /api/services/<name>/logs`. They are the same data the dashboard
  polls every 5 s.
- **CI/Releases**: `gh run list --limit 5` and `gh release view vX.Y.Z --json assets`.
- **Repo**: `docs/status.json` is the generated index; `docs/HANDOFF.md` is this page.

## Features requested — status

| Feature | Status | Notes |
|---|---|---|
| Phone control centre (Overview/Apps/Permissions/Device/Automation) | Done | `PhoneControlCore`, endpoints, dashboard, EN/AR/PT. |
| More control with ADB/Shizuku **and root** | Done | Matrix has `plain`/`shizuku`/`owner`/**`root`**; `POST /api/phone/shell` runs root-first then Shizuku. |
| Phone control without Shizuku | Done (1.0.27) | Volume, DND, brightness/rotation/timeout, network panels. |
| Cluster control in the **app interface** | Done (1.0.30) | Settings → **Phones in the cluster**; Home has a **Phones** tile. |
| Update button **without the control panel** | Done (1.0.30) | Settings → **Update Phone Server** (`Updater.installLatest`). |
| Phone folders + storage for OpenCode | Done (1.0.32) | `/storage/emulated/0/Projects` is created and saved at **every server start**; it appears as `phone/` in the workspace and survives reinstall; whole storage reachable at `/storage/emulated/0`; MCP page shows the resolved folder and has **Create the folder**. |
| Database modules | Partial | **MariaDB** installs; its start failed on a missing `/run/mysqld` — fixed in **1.0.32**. **PostgreSQL** fixed in 1.0.28 (`initdb` needs an empty folder) — needs a retry. |
| Smart DB presets for Gitea/Grafana/Immich/Memos | Partial | `GET /api/databases/presets` returns host/port/user/password/database/DSN (`DatabasePresetCore`). One-click fill inside each app's config page still open. |
| VPN service (free, open source) | Partial | **Shadowsocks-rust** runs (verified). Tun-based VPN needs root; Tailscale exit node is the real VPN. |
| Backup: choose contents, safe restore, DB dumps | Done / partial | `?include=settings,modules,media,databases`, restore guard + `pre-restore.psbackup`, SQL dumps. **SQL import on restore still open.** |
| Full modular dashboard rebuild (speed) | Open | Plan in [`DASHBOARD-REBUILD.md`](DASHBOARD-REBUILD.md). |
| Cluster rebuild (keepalive, automatic pull, moved DNS) | Open | Plan in [`CLUSTER-REBUILD.md`](CLUSTER-REBUILD.md). |
| GPU on Adreno in llama.cpp | Open | **OpenCL works**, **Vulkan crashes** on Adreno 740; "auto" keeps the CPU for chat. |
| Remove the `phoneserver` name everywhere | Partial | Keys `PS-…`, `DIRECT-ps-…`, headers `X-PhoneServer-*`, prefs `ps.*`. Open: `.phoneserver/` paths, `_phoneserver._tcp`, MinIO's user, `Storage.folderOn`'s `Phone Server/` folder, some docs. |
| Dock 2.0 UI, design system, unified guides, editions table | Open | Tracked in ROADMAP. |

## Faults reported — status

Full cause/fix in [`NOTES.md`](NOTES.md); this is the short list, newest first.

- **MariaDB had a fault** (1.0.32) — `mariadbd` exited with `Can't start server : Bind on unix
  socket: No such file or directory`; proot has no init to make `/run/mysqld`. The install and the
  service command now create it. Needs a device check.
- **The phone folder for OpenCode was never created** (1.0.32) — the workspace and mount only
  appeared when access had been granted before the install; the default folder was never made and
  the page showed nothing. Now created and saved at every start, with a live status and a **Create
  the folder** button. Needs a device check.
- **ntfy install failed** (1.0.31) — `flag provided but not defined: -config`; ntfy reads
  `/etc/ntfy/server.yml`. Fixed; needs a device check.
- **Many modules failed** — the broken ones were ntfy (1.0.31) and PostgreSQL (1.0.28); MariaDB
  installed but could not start (1.0.32). Shadowsocks works.
- **AI page** (1.0.30) — Notifications is a collapsed section, history capped at 6 + **Show all**,
  model manager flattened, ≤600 px layout.
- **Raw `${icon(plus)}` on the AI buttons** — fixed since 1.0.25 (`b368250`); an older installed
  build still showed it.
- **Two `ai-llama` daemons** (1.0.27) — `Services.enabled` added `Ai.spec` twice.
- **llama.cpp restarted forever** (1.0.27) — the supervisor gives up after 6 quick crashes.
- **AdGuard showed IP addresses** (1.0.23) — `post()` never read the status; clients were also
  registered by hand on the phone.
- **OpenCode lost data / ran unsecured** (1.0.24/1.0.25) — `OPENCODE_SERVER_PASSWORD`, pinned `XDG_*`.
- **Uninstall protection** (1.0.24) — gated by the dashboard password.
- **AI could not pick a model for an external URL+token** (1.0.25) — manual **Model** field.

## Concrete next steps

1. Install **1.0.32** (Updates, or ADB) and verify: **MariaDB starts** (connect from Connection
   details), **ntfy** installs, **PostgreSQL** retries, **one `ai-llama`**, the **AI** page on the
   phone, Settings → cluster/update rows, and the **phone folder** (`phone/` lists `/sdcard` or the
   Projects folder in OpenCode).
2. Wire the **SQL import** on restore (`DatabaseDump.after` after the restore restart).
3. Add the **one-click DB preset** fill inside Gitea/Grafana/Immich/Memos.
4. Start the **dashboard modular rebuild** ([`DASHBOARD-REBUILD.md`](DASHBOARD-REBUILD.md)); Phase 1
   extracts the inline script into deferred `js/*` and adapts the test slicing.
5. Rebuild the **cluster** keepalive/pull/DNS ([`CLUSTER-REBUILD.md`](CLUSTER-REBUILD.md)).
6. Finish the **`phoneserver`** identifiers (including `Storage.folderOn`) and the Adreno GPU work.

## Gotchas

- **ADB wireless drops often**; reconnect from Developer options. The app is a **device
  administrator** and is release-signed, so a local debug APK cannot replace it — install from CI.
- **proot is always root**: PostgreSQL needs `su-exec postgres`; `initdb` also needs an empty folder.
- **No init inside proot**: anything that expects `/run/...` or a service manager must create its own
  directories (this is what broke MariaDB).
- **Single-file dashboard**: preserve the `// ---- section` markers — tests slice them.
- **All-files access is required** for the phone folder; without it the workspace still exists but
  `phone/` is not mounted and the page says so.
- **Batch releases**: one tag builds every asset; avoid churn (the account was suspended once).