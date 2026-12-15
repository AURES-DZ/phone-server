# Agent prompt — continuing Phone Server

**Purpose.** This is the complete brief for an AI coding agent (or a human) taking over Phone
Server. It says what the project is, what permissions you need **before** touching anything, how the
code is organised, exactly how work has been done here (stages, tests, releases), which MCP tools
and skills exist, what is already shipped, where the last session stopped, and what to do next.

Companion files: [`HANDOFF.md`](HANDOFF.md) (state + features/faults narrative),
[`status.json`](status.json) (generated index of open items, regenerate with
`node tools/handoff.mjs`), [`ROADMAP.md`](ROADMAP.md) (requested features), [`NOTES.md`](NOTES.md)
(reported faults, cause + fix + status), [`releases/`](releases/) (per-release notes).

---

## 0. Copy-paste prompt

> You are taking over **Phone Server** (`mecheri-abdellatif-dz/phone-server`, branch `my-main`), an
> Android app that turns a phone into a home server: a foreground service, an Alpine `proot`
> environment, a single-file web dashboard and a large module catalog.
>
> Read, in order: `docs/AGENT-PROMPT.md` (this file), `docs/HANDOFF.md`, then
> `node tools/handoff.mjs` and `docs/status.json`. `docs/ROADMAP.md` is every requested feature and
> `docs/NOTES.md` is every reported fault with its cause, fix and status — **both must be updated in
> the same change that ships a feature or fixes a fault** (tests guard them).
>
> Rules that are never traded away: reply in Arabic to the maintainer; run `git commit` and
> `git push` as separate single commands; keep the GPL-3.0 `LICENSE`; no user-visible
> HomeDroid/"phoneserver"/HD branding (internal identifiers only with a read-fallback); every new
> user-visible string in **EN + AR + PT-BR** (Android `values*/strings.xml`, `dashboard-i18n.js`,
> site catalogues); pure logic in `*Core.kt` (zero Android imports) with JVM tests; no per-app
> `if (app.id == ...)` branches; never report `current`/`Up to date` without verifying the installed
> version; zero telemetry; no permanent wake locks; `GET /api/modules` and `GET /api/overview` must
> never do network I/O synchronously.
>
> Start by telling me (1) the version in `version.properties`, (2) what the phone reports at
> `http://127.0.0.1:8800/api/status` over `adb`, (3) the open items in `docs/status.json`. Then do
> real work: reproduce the fault, fix it with tests, run the checks, release in a batch, verify on
> the phone if it is connected, and update the ledgers. Never claim something works if you did not
> verify it — say "needs a device check" instead.

---

## 1. Sixty-second state (11 December 2026)

| Item | Value |
|---|---|
| Version in `version.properties` | `1.0.32` / code `10032` |
| Published releases | `v1.0.29`, `v1.0.30` (14 assets each) |
| Building when this was written | `v1.0.31` (ntfy), `v1.0.32` (MariaDB + agent folder) — tags pushed, CI builds from the tag |
| Phone | OnePlus `CPH2585` (12R), Android 14, arm64; app **1.0.29** installed |
| Phone privileges | **`root=false`** (no working `su`), Shizuku installed but **stopped**, **all-files access granted**, app is a **device administrator** and release-signed |
| Verified on the phone | MariaDB *installs*, Shadowsocks *installs and runs*, one `ai-llama` daemon, AdGuard client names registered by hand, all-files access granted |
| Not yet verified on the phone | MariaDB *start* (1.0.32), ntfy install (1.0.31), PostgreSQL retry, the OpenCode phone folder, the 1.0.30 AI page + Settings rows |

---

## 2. Permissions and prerequisites — do these first

Nothing below can be validated without them; check each one before starting.

1. **Repository access.** `origin` is `git@github-phoneserver:mecheri-abdellatif-dz/phone-server.git`
   (branch `my-main`) and uses a **dedicated SSH deploy key** configured in `~/.ssh/config` as the
   host alias `github-phoneserver`. Without it, `git pull`/`push` fail; fall back to asking the
   maintainer. Verify with `git ls-remote origin my-main` (or `git fetch`).
2. **GitHub CLI.** `gh auth status` must be green; releases and CI are inspected with
   `gh release view`, `gh run list`, `gh run watch`.
3. **JDK + Android SDK.** Either run `source tools/dev.sh` (bash) / `. .\tools\dev.ps1`
   (PowerShell) after `tools/setup-dev.sh`, or set `JAVA_HOME` to **JDK 17** (this session used
   `C:\Program Files\Eclipse Adoptium\jdk-17.0.12+7`) with an Android SDK providing
   `platform-tools/adb`. Gradle is the wrapper in the repo.
4. **Node.js** (built-ins only; no third-party test framework) for `node --test tests/*.test.cjs`
   and `node tools/marketing/check-site.mjs`.
5. **ADB to the phone.** Wireless debugging drops often: `adb reconnect offline`, then re-pair from
   Developer options if needed. Device id in this session was
   `adb-26e5948a-1wwA8H._adb-tls-connect._tcp`; the port changes. `adb devices` must show `device`.
6. **Phone-side permissions** (state them to the maintainer; you cannot always grant them yourself):
   - **All files access** (`MANAGE_EXTERNAL_STORAGE`) — required for the agent's phone folder and
     visible module folders. Status: `GET /api/developer/folder` → `"access": true|false`;
     the dashboard button is `POST /api/developer/access`.
   - **Notification permission** — for server events.
   - **Battery optimisation off** — otherwise the foreground service is killed.
   - **Shizuku** (optional) — start the Shizuku app and grant Phone Server; **root** (optional) — a
     working `su`; the capability matrix then shows `root` instead of `shizuku`.
   - **Device administrator** — the app holds it, so a locally built debug APK **cannot** replace the
     installed (release-signed) app. Install only a CI release APK, or use the app's own
     **Update Phone Server** row.
7. **Do not** kill the maintainer's own processes (a `winfr`/`SZ_RECOVERY` recovery job has been
   running), and **do not** schedule a machine shutdown.
8. **Long builds**: run `gh run watch <id> --exit-status --interval 90` in the background and keep
   working; never poll a background command in a loop.

---

## 2a. Emergency & restart recovery — طوارئ واستعادة (adopted 15 December 2026)

Run this after any interruption or restart before resuming task work. The
owner (execution) station runs the operational steps at its station; the
research station verifies by API/tree evidence only. No step is assumed
done because a file exists.

1. **Inventory first (<= 10 min):** list sessions and subagents; classify
   every child as running / orphan / stuck / finished-unclaimed. A finished
   child whose report the parent never received must be collected (or
   re-asked once) immediately — never wait eternally (WebDAV/DNS-pane
   lesson). Re-attach any missing PR/monitoring waits from the owner
   session and verify the wait count matches the owner's waits.
2. **Literal local state:** `git status` + `git log` against the literal
   remote head and PR heads. Classify every modified/untracked file
   (mine / theirs / generated) in a written list. No push on a mixed or
   diverged tree before that classification; verify files against the
   remote literally (per-file size/content via contents API) before
   declaring any batch complete (41-files lesson).
3. **Local service health, ordered restart if needed:** health-check
   modules/services through Phone Server's own MCP (gateway :8090,
   ai-llama, and the remaining services) and record healthy/degraded per
   service with named reasons. Restart only in dependency order with the
   owner station's tools if needed — and never stop/restart/disable
   OpenCode first (hard rule, AGENTS.md).
4. **CI truth:** verify only the literal remote-head run to completion and
   keep the one batched push; no speculative partial pushes to "see CI".
5. **Secrets by reference only:** reports and logs name secret/env
   references, never literal values; scan the staged diff for credential
   patterns before any push.
6. **Scripts actually re-applied, not assumed:** verify core/monitoring
   scripts by marker/hash plus one live probe output each (wait firing,
   health response, scheduled job firing) — file presence is not proof.
7. **Escalation:** any blocker older than 30 minutes with no moving owner
   is escalated to monitoring as a specific ticket (what / where / last
   evidence / next ask), timestamped. Never stall silently.

Acceptance — all must hold before normal work resumes: (a) inventory
table exists with every subagent classified and unclaimed reports
collected or re-asked; (b) re-attached waits count equals the owner
session's waits; (c) git classification covers 100% of dirty/untracked
files and names the literal remote-head SHA; (d) MCP health verdicts
recorded per critical service (8090 gateway, ai-llama, AdGuard/DNS,
dashboard, MCP itself) — healthy or named-degraded, never blank;
(e) script reapplication proven by marker + probe output; (f) CI run id
for the literal remote head recorded, single batched push only;
(g) secret-scan of the staged diff clean; (h) escalations, if any,
ticketed with timestamps. Execution owns the live steps at its station;
research verifies from API/tree evidence and records the verdict.

## 3. Repository map (files and their headings)

### Android app — `app/src/main/java/dev/phoneserver/`
Pure, Android-free `*Core.kt` helpers paired with JVM tests in `app/src/test/java/dev/phoneserver/`:

| Core file | Responsibility |
|---|---|
| `PhoneControlCore.kt` | capability matrix (`plain`/`shizuku`/`owner`/**`root`**), action planning |
| `AppUpdatesCore.kt` | update drivers (`apk`/`oci`/`stamp`/`pypi`/`npm`/`manual`), status + batch summary |
| `StorageCore.kt`, `AgentFolderCore.kt` | volume discovery rules; the agent's `phone/` folder rules |
| `BackupCore.kt`, `DatabaseDumpCore.kt`, `DatabasePresetCore.kt` | backup selection, SQL dump/import lines, DB presets |
| `SupervisorCore.kt` | crash-loop breaker (6 quick exits → stopped) |
| `Oci.kt`, `Jobs.kt`, `Apps.kt` (`companion parse`) | OCI metadata, job registry, catalog parsing |
| `ProjectsCore.kt`, `McpCore.kt` | developer workspace paths, MCP tool definitions + validation |
| `Storage.kt` (Android) | `volumes()`, `hasAccess()`, `ensureAgentFolder()`, `folderOn()` |

Android-coupled but the main integration points: `Dashboard.kt` (all `/api` routes), `ServerService.kt`
(`launch()`, jobs, single-threaded `installer` executor), `Supervisor.kt` (`Daemon`, backoff,
`paths.logs/<name>.log`), `Alpine.kt` (`Alpine.command(...)` builds the whole `proot` argv incl.
`-b` binds), `Services.kt` (`Services.enabled` = the daemon specs), `Apps.kt`, `Config.kt`
(`ps.*` prefs), `Notify.kt`, `Updater.kt`, `Root.kt`, `ShizukuBridge.kt`, `Ha.kt`, `Cluster.kt`,
`Backup.kt`, `Terminal.kt`, `Mcp.kt`, `Projects.kt`.

### Dashboard (single file, no build step)
- `app/src/main/assets/dashboard.html` (~9500 lines): static markup, then one inline `<script>`.
  It is sliced by tests, so **`// ---- section ----` markers are load-bearing**. Current sections:
  Utilities, Dialogs and menus, Layout, Preferences: schema/defaults/migration, Navigation, Widget
  layout, OLED burn-in care, Display units, Workspace shortcuts, Mobile sidebar, Navigation
  accordion, Routing and polling, Overview, Modules, Tailscale, Setup guides, Wake on LAN,
  Deployments, Logs, Files, Terminal & SSH, Cluster, AI, Notification Intelligence,
  Actions (one delegated listener for every button), Appearance, Applying the look,
  Navigation: hide/reorder/pin, Split layout, Clocks, OLED care, Customize panel, Widgets,
  Drawing the grid, Edit mode, Dialogs, Actions for the customization UI, Network, …
- Two boundaries tests depend on: `ACT.updateMod` ends right before `\n  retry:`;
  `ACT.checkModUpdates`–`ACT.updateAllMods` end right before `\n  toggleMod,`
  (`tests/dashboard-redesign.test.cjs`).
- `app/src/main/assets/dashboard-i18n.js`: catalogues `en`, `ar`, `pt-BR` + `window.DashboardI18n.t`;
  `dashboard.html` reads them through `tx(key, fallback)` / `dt(key, fallback)`
  (no built-in interpolation — build strings by concatenation).
- `app/src/main/assets/apps.json`: the module catalog; each app needs an `"update"` driver
  (`apk` default, `oci`, `stamp`, `pypi`, `npm`, `manual`) with its schema enforced by
  `tests/apps-update.test.cjs`.
- `app/src/main/assets/resources.json`: per-module RAM/CPU notes (with `ar`/`pt-BR`).

### Tests — `tests/*.test.cjs` (Node built-ins only)
`roadmap.test.cjs` and `notes.test.cjs` guard the ledgers (the newest `## X.Y.Z` heading in
`NOTES.md` must match `version.properties`); `i18n.test.cjs` guards catalogue parity and routes;
`dashboard-syntax`, `dashboard-mock*` (mock API under `tests/dashboard-mock/`), `dashboard-redesign`
(two `node:vm` suites, lines 1–2380 and after), `apps-update`, `resources`, `handoff` (guards
`docs/status.json`), plus feature suites. **`tests/media-stack.test.cjs` hangs on Windows** — exclude
it there.

### Docs
`HANDOFF.md`, `AGENT-PROMPT.md` (this), `status.json` + `tools/handoff.mjs`, `ROADMAP.md`,
`NOTES.md`, `RELEASES.md` (batch-release policy and how to publish without Actions), `i18n.md`
(strategy, keys, plurals, fallback, acceptance criteria), `BATTERY.md` (power/wake-lock contract),
`DASHBOARD-REBUILD.md`, `CLUSTER-REBUILD.md`, `HA-TESTING.md`, `MODULES-INVENTORY.md`,
`PLAN-1.1.md`, `SECURITY-REVIEW-*.md`, `guides/*.md` (per-feature guides incl. `mcp.md`,
`opencode.md`), `design/*`.

---

## 4. How development is done here (the stages)

1. **Orient.** Read the ledgers; `node tools/handoff.mjs`; check `version.properties`; query the
   phone (`GET /api/status`, `/api/overview`, `/api/modules`).
2. **Reproduce before fixing.** Get the real error: the running job log lives in
   `GET /api/overview` → `job.log`; a service's own log is `GET /api/services/<name>/logs` (persisted
   at `paths.logs/<name>.log`). Quote the exact line in the ledger entry.
3. **Fix at the right layer.** Parsing/validation/version/path/state logic goes into a `*Core.kt`
   with a JVM test (success, malformed, legacy, boundary). Android-only effects stay thin. Never add
   a per-app branch to `AppUpdates.kt` / `Dashboard.kt` / `ServerService.kt` — add a reusable driver
   or a data field instead.
4. **Keep the four contracts honest:** no false `current` status; zero telemetry; no permanent wake
   locks (update `docs/BATTERY.md` if you touch polling); `GET /api/modules` + `/api/overview` stay
   non-blocking (serve cache, trigger checks explicitly).
5. **Localisation in the same change.** Android strings in `values/` **and** `values-pt-rBR/`
   (English is the base), web copy in all three catalogues, site pages in their locale catalogue and
   route. Never leave a literal "to translate later".
6. **Run the checks** (section 6). Report honestly which ones ran and what they cover.
7. **Release in a batch** (section 5) — never ship every commit.
8. **Verify on the phone** when ADB is up: install the CI APK, exercise the feature through the real
   API, and only then move the ledger entry to `Fixed — verified`.
9. **Update the ledgers in the same change**: `ROADMAP.md` item → `[x]` with version (or `[~]`),
   `NOTES.md` entry with report/cause/fix/status, `CHANGELOG.md`, `docs/releases/vX.Y.Z.md`, then
   `node tools/handoff.mjs`. Tests guard all of it.

---

## 5. Release checklist (exact order)

```sh
# 1. version
#    version.properties -> VERSION_CODE=10033 / VERSION_NAME=1.0.33
# 2. notes
#    docs/releases/v1.0.33.md      (new file: what changed, what needs a device check, what it carries)
#    CHANGELOG.md                  (new "## 1.0.33" section at the top)
#    docs/NOTES.md                 (move the newest "## X.Y.Z" heading to 1.0.33 and add entries)
#    docs/ROADMAP.md               (tick/annotate the items this release ships)
# 3. checks
node --test tests/i18n.test.cjs tests/notes.test.cjs tests/roadmap.test.cjs tests/handoff.test.cjs
node tools/marketing/check-site.mjs
source tools/dev.sh && ./gradlew testFullDebugUnitTest lintFullDebug
node tools/handoff.mjs
# 4. ship as separate commands
git add -A
git commit -m "fix(...): ... ; release 1.0.33"
git push origin my-main
git tag v1.0.33
git push origin v1.0.33
# 5. watch in the background
gh run watch <run-id> --exit-status --interval 90
gh release view v1.0.33 --json tagName,assets
```

Workflows on a tag: `release.yml` (Release, all APKs + `phone-server-<v>-arm64-v8a.apk`),
`desktop.yml`, `llama.yml` (llama.cpp runtime), `release-docs.yml`, `pages.yml`, `build.yml`,
`verify-phase2.yml`. **Batch releases**: one tag builds every asset; the GitHub account was suspended
once for churn (`docs/RELEASES.md`).

---

## 6. Verification recipes

```sh
# phone state (needs no root; the API requires the request header)
adb shell "curl -s -H 'X-PhoneServer-Request: 1' http://127.0.0.1:8800/api/status"
adb shell "curl -s -H 'X-PhoneServer-Request: 1' http://127.0.0.1:8800/api/overview"   # job + log
adb shell "curl -s -H 'X-PhoneServer-Request: 1' http://127.0.0.1:8800/api/services/<name>/logs"
adb shell "curl -s -X POST -H 'X-PhoneServer-Request: 1' http://127.0.0.1:8800/api/modules/<id>/start"
# module table, read in Node to avoid PowerShell JSON pain
adb shell "curl -s -H 'X-PhoneServer-Request: 1' http://127.0.0.1:8800/api/modules" > mods.json
node -e "const j=require('./mods.json'); for (const a of j.apps) console.log(a.id, a.installed, a.state)"
```

**Install a release build on the phone:**
```sh
gh release download vX.Y.Z --pattern "phone-server-X.Y.Z-arm64-v8a.apk" --dir $env:TEMP\ps --clobber
adb -s <device> install -r "$env:TEMP\ps\phone-server-X.Y.Z-arm64-v8a.apk"
```
The dashboard caches its HTML per app version — after installing, close and reopen the app if a page
looks stale.

**Debugging playbook (faults already met and what they meant):**

| Symptom | Real cause | Where to look |
|---|---|---|
| `{"error":"<name> is not running"}` from start/restart/logs | the daemon spec is not in the supervisor because the module is **disabled** (`pref disabled.<id>`) or in `servicesStopped` | `GET /api/modules` → `enabled`; re-enable via `POST /api/modules/<id>/enable`, which restarts the server |
| service `state: backoff/stopped`, `restarts: 5` | crash loop; the breaker gave up after 6 quick exits | `GET /api/services/<name>/logs` |
| `Can't start server : Bind on unix socket: No such file or directory` (MariaDB) | proot has no init to create `/run/mysqld` | fix: create the dir in the install **and** before every start (1.0.32) |
| `flag provided but not defined: -config` (ntfy) | ntfy reads `/etc/ntfy/server.yml`; there is no `--config` | fixed in 1.0.31 |
| `initdb: directory not empty` (PostgreSQL) | `initdb` wants an empty folder; proot is always root so `postgres` runs via `su-exec` | data under `/var/lib/postgres/data` (1.0.28) |
| Raw `${icon(plus)}` in the UI | an **older installed build**; the fix is in the source since 1.0.25 | `git tag --contains b368250` |
| Module installed but nothing on the phone storage | all-files access was granted *after* the install and the folder was never created | `GET /api/developer/folder`; 1.0.32 creates it at every start |

---

## 7. Tools available to the agent

### 7a. Phone Server's own MCP server (45 tools; `/api/mcp`, `docs/guides/mcp.md`)
Enable with `POST /api/mcp/settings {"enabled":true,"allowWrite":true}`; the token is
`GET /api/mcp/token`; the test console is `POST /api/mcp/test` (read-only tools really run, write
tools are only validated). Read-only: `get_status`, `list_services`, `get_service_logs`,
`list_modules`, `list_deployments`, `list_files`, `read_text_file`, `network_info`, `list_updates`,
`get_diagnostics`, `get_settings`, `get_jobs`, `get_audit_log`, `ha_status`, `ha_analyze`,
`ha_recommend`, `power_status`, `app_usage`, `shizuku_status`, `device_admin`, `backup_status`,
`get_config`, `list_projects`, `list_project_files`, `read_project_file`, `search_project`.
Write (need `allowWrite`): `restart_service`, `redeploy`, `wake_on_lan`, `module_action`,
`restart_server`, `encrypted_dns`, `set_settings`, `set_ha`, `set_ha_single_active`,
`set_power_profile`, `app_control`, `shizuku_grant`, `backup_make`, `set_update_prefs`, `set_config`,
`write_project_file`, `apply_patch`, `run_command`, `git`.
`run_command`/`git`/project tools run **inside Alpine**, which is how you can inspect and repair the
guest environment (create directories, read configs) without root — the maintainer's dashboard
approves write tools.

### 7b. Harness tools used in this session
- **`rea`** — reverse-engineering suite for local artifacts/binaries when you must inspect the APK,
  native libs or a captured payload instead of guessing.
- **`browser`** — open the dashboard/website, read console + network logs, screenshot a page when a
  CSS/layout complaint cannot be reasoned about from source.
- **`automation`** — schedule a one-off or recurring job (cron/timer) when something must be
  re-checked later (e.g. "watch the release and install it when ADB is back").
- **`subagent`** (`explore`, `general`) — parallel codebase exploration or an independent long task;
  ask for a short summary, not a transcript.

### 7c. Skills worth loading
`opencode` (questions about the harness itself), `security-auditor` / `penetration-tester` (auth,
device-owner, cluster trust), `accessibility-tester` and `anti-ui-slop-reviewer` (dashboard/UI
changes), `documentation-engineer` / `readme-generator` (docs that must match reality),
`test-automator` (new suites), `android`-adjacent work leans on the repo's own rules above.
Load a skill only when the task matches it; the repo's `AGENTS.md` and this file win over generic
advice.

---

## 8. Where the last session stopped

**Shipped and verified earlier:** 1.0.22 → 1.0.29 (AdGuard/OpenCode/root, phone control centre,
high availability, `PS-` keys, MariaDB/PostgreSQL/Shadowsocks modules, the agent workspace, shaped
backups with SQL dumps, DB presets, `ps.*` prefs, one `ai-llama` daemon, plain phone-control
fallbacks, root mode + Shell runner, calmer navigation).

**Written but not yet device-verified (1.0.30–1.0.32):**
1. **1.0.30** — Notifications collapsed, history capped at 6 + *Show all*, flattened model manager,
   ≤600 px AI layout; Settings rows *Phones in the cluster* / *Update Phone Server*.
2. **1.0.31** — ntfy install reads `/etc/ntfy/server.yml`, admin created with `NTFY_AUTH_FILE=…`.
3. **1.0.32** — MariaDB `mkdir -p /run/mysqld` (install **and** every start);
   `Storage.ensureAgentFolder` creates and saves `/storage/emulated/0/Projects` at **every server
   start**, `Alpine` always creates `projects/`, the folder endpoint returns `resolved`/`exists`/
   `guest`, and the MCP page has **Create the folder** + a live status line.
   Phone-side facts at that moment: `access=true`, `path=null`, and **neither**
   `/sdcard/Projects` nor `/storage/emulated/0/Projects` existed — which is exactly what 1.0.32 fixes.

**Open, prioritised:**
1. Verify 1.0.32 on the phone (MariaDB start, ntfy install, PostgreSQL retry, `ai-llama` count, AI
   page, Settings rows, `phone/` visible in OpenCode).
2. SQL **import** on restore (`DatabaseDump.after` after the restore restart).
3. One-click **DB preset** fill inside Gitea/Grafana/Immich/Memos config pages.
4. **Dashboard modular rebuild** for first-paint speed (`docs/DASHBOARD-REBUILD.md`): Phase 1 moves
   the inline script to deferred `js/*` and adapts the test slicing.
5. **Cluster rebuild**: keepalive, automatic pull, moved DNS (`docs/CLUSTER-REBUILD.md`).
6. **Adreno GPU** in llama.cpp (OpenCL works, Vulkan crashes; "auto" = CPU).
7. Finish the `phoneserver` identifiers (`.phoneserver/` paths, `_phoneserver._tcp`, MinIO's user,
   `Storage.folderOn`'s `Phone Server/` folder — needs a data migration, hence still open).
8. Dock 2.0 / design system / unified guides / editions table.

**Known environment gotchas:** ADB wireless is flaky; the app is a device administrator so debug
APKs cannot replace it; proot is always root and has no init; the dashboard is one file with
load-bearing section markers; `media-stack.test.cjs` hangs on Windows; batch releases only.

---

## 9. Definition of done for any task

- The fault is reproduced with its real log line, and the fix removes the cause, not the symptom.
- Pure logic has JVM tests (success + malformed/legacy/boundary); dashboard/API changes have Node
  tests and mock-API parity; ledgers have their entries.
- Every new visible string exists in EN, AR and PT-BR (and the site, if it has copy).
- `./gradlew testFullDebugUnitTest lintFullDebug`, the Node suites you touched, and
  `node tools/marketing/check-site.mjs` pass; `node tools/handoff.mjs` is regenerated.
- On the phone: installed from a CI release, exercised through the real API — or the ledger says
  **`Fixed — needs device check`**, never `verified`.
