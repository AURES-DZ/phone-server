# Execution master ledger

The single place that answers "what is happening now". Any session, on any machine, resumes here.
Every state change lands in the same commit as the work it describes.

**Last checkpoint:** 14 December 2026 · repo `my-main` @ `7857de7` · phone `1.0.45` · OpenCode module
`opencode-ai 1.19.6` on :4096 (running, 0 restarts)

## Current checkpoint

The block below is the resume point. A session that ends unexpectedly starts here, not at the top of
a backlog.

```
Current mission:   MISSION-001 (runtime integrity) + MISSION-004 (security) in parallel
Current phase:     discovery / evidence collection (read-only)
Current task:      TASK-001-10 (OpenCode incident) — blocked on device-side observation
Current agent:     orchestrator
Current skill:     debugging, code-review
Current tools:     phone-server MCP (read-only) through a local stdio bridge, git, node, playwright, repo grep
Next task:         TASK-001-11 (restart/data-loss evidence) → TASK-004-02 (auth review)
Remaining blockers: see "Blockers" below
Completion:        0 of 42 tasks accepted (charters written, evidence collected)
```

## State vocabulary

`PENDING` · `DISCOVERING` · `SKILL_SEARCH` · `SKILL_READY` · `TOOL_SEARCH` · `TOOL_READY` ·
`ASSIGNED` · `PLANNED` · `IMPLEMENTING` · `VERIFYING` · `REVIEWING` · `TESTING` · `ACCEPTED` ·
`BLOCKED` · `DEFERRED` (needs the real phone)

## MISSION-001 — runtime integrity

| Task | What | State | Evidence |
|---|---|---|---|
| TASK-001-01 | Service/process inventory from the live phone (GET only) | ACCEPTED | `list_services` — adguard/opencode/sshd/tailscaled running, 0 restarts (14 Dec 07:18Z) |
| TASK-001-02 | Supervisor and crash-loop-breaker code review | PENDING | — |
| TASK-001-03 | Android lifecycle / foreground-service / battery constraints | PENDING | — |
| TASK-001-04 | Alpine/proot path, permission and bind review | PENDING | — |
| TASK-001-10 | **OpenCode incident: page opens and closes** | BLOCKED → needs device observation | IR-001 |
| TASK-001-11 | OpenCode restart vs data-wipe mechanism | VERIFYING | IR-002 (restarts proven non-destructive in situ) |
| TASK-001-12 | Supervisor vs process: who ends the session | PENDING | — |
| TASK-001-13 | OpenCode version/compat vs `apps.json` run line | PENDING | module 1.19.6, run line uses `OPENCODE_SERVER_PASSWORD` |
| TASK-001-14 | Dashboard-reported state vs real process state | PENDING | — |
| TASK-001-15 | MCP client connectivity: automatic LAN → Tailscale fallback without an engine restart | ACCEPTED | stdio bridge `~/.config/opencode/mcp/phone-server-bridge.mjs`, token in 0600 file; tested: LAN init + 45 tools, LAN killed → Tailscale answered `get_status`, LAN restored → back on LAN; registered in `opencode.json` for the next natural start |
| TASK-001-20 | API route inventory + error-shape audit | PENDING | — |
| TASK-001-21 | Job runner consistency (success reported while work fails) | PENDING | — |
| TASK-001-30 | Dashboard section-by-section control audit | PENDING | — |
| TASK-001-31 | Polling/timer/race review (incl. `waitForNewVersion`) | DISCOVERING | `dashboard.html` reload paths reviewed |
| TASK-001-40 | Android screens vs real capabilities | PENDING | — |
| TASK-001-50 | Cluster/HA displayed-vs-real state | PENDING | — |
| TASK-001-60 | Token/scope enforcement review | PENDING | — |
| TASK-001-90 | Independent review of IR-001/IR-002 | PENDING | — |

## MISSION-002 — governance

| Task | What | State |
|---|---|---|
| TASK-002-01 | Mission charters in-repo (`docs/MISSIONS.md`, `docs/missions/*`) | ACCEPTED |
| TASK-002-02 | Ledger + ID scheme + task contract | ACCEPTED |
| TASK-002-03 | Skill/tool inventory with versions | PENDING |
| TASK-002-04 | Coverage matrix wired to roadmap | IMPLEMENTING |
| TASK-002-05 | Release gate checklist referenced from `RELEASES.md` | PENDING |

## MISSION-003 — domains, HTTPS, proxy

Not started. Design-only until MISSION-001 gives a stable release. Tasks `TASK-003-01 … 14` are
listed in its charter; all `PENDING`. First action when opened: GET-only service/protocol inventory
(no port changes, no tunnel changes, no certificate swaps).

## MISSION-004 — security

| Task | What | State |
|---|---|---|
| TASK-004-01 | Inventory + threat model | DISCOVERING |
| TASK-004-02 | Auth/session/authorization review (dashboard, app, API, MCP) | PENDING |
| TASK-004-03 | MCP scopes + project confinement (`Projects.kt` symlink path) | PENDING |
| TASK-004-04 | Command/file/path safety (`run_command`, archive extract, file browser) | PENDING |
| TASK-004-05 | Crypto + backup protection | PENDING |
| TASK-004-06 | Secrets & privacy sweep (Gitleaks, redacted evidence) | PENDING |
| TASK-004-07 | Android surface (manifest, WebView, Keystore, FileProvider) | PENDING |
| TASK-004-08 | Dashboard/web (XSS, CSP, cookies, origin) | PENDING |
| TASK-004-09 | Cluster trust (mTLS, pairing, replay, target scope) | PENDING |
| TASK-004-10 | Native/Rust review | PENDING |
| TASK-004-11 | Dependencies + SBOM (serde_json ≥1.0.157 is already a roadmap item) | PENDING |
| TASK-004-12 | CI/release hardening (branch trigger, SHA pins, workflow perms) | PENDING |
| TASK-004-13 | Isolated dynamic tests | DEFERRED (isolated env required) |
| TASK-004-14 | Regression tests per fix | PENDING |
| TASK-004-15 | Release security gate | PENDING |

## Findings opened

| ID | Title | Severity | Confidence | State |
|---|---|---|---|---|
| FINDING-001 | A module's web UI cannot be opened authenticated: the dashboard links `http://host:<port>` with no credentials, and the in-app WebView has no `onReceivedHttpAuthRequest`, so a Basic-auth module (OpenCode) prompts and the tab is dismissed | P1 (usability/availability) | HIGH | CONFIRMED (code) — fix planned |
| FINDING-002 | `GET /api/config` answers `200` with the SPA HTML instead of JSON; any client treating it as config silently mis-parses | P3 (contract) | HIGH | CONFIRMED (live) — needs a decision: implement or 404 |
| FINDING-003 | Module `update`/`clear data` deletes `/var/lib/opencode`, rotating the OpenCode password and all sessions; the UI does not warn that logins will break | P0 (data loss) | CONFIRMED (job log) | CONFIRMED — fix planned (see IR-002) |

## Incidents

### IR-001 — The OpenCode page "opens and closes several times"

```
Component:        OpenCode module (apps.json) + dashboard module card + Android WebView
Affected version: phone 1.0.45, OpenCode module 1.19.6, npm opencode-ai
First observed:   maintainer report (session of 14 Dec 2026); no timestamp captured on device
Severity/Impact:  P1 — the page cannot be used from the phone app; repeated retries
Observed:         opening OpenCode from Phone Server shows the page and it goes away, repeatedly
Expected:         the page opens once, stays, and is usable
Evidence:
  - live: http://<phone>:4096/ without credentials → 401 + WWW-Authenticate: Basic realm="Secure Area"
  - live: with the current /var/lib/opencode/password → 200; page stayed 30 s in Chromium at 412×915,
    1 main-frame navigation, 0 console errors, /api/session|provider|model|agent|command|skill 200
  - code: app/src/main/assets/dashboard.html:3576 — `<a target="_blank" href="${appUrl(port)}">`
  - code: DashboardActivity.kt:82-94 — shouldOverrideUrlLoading sends non-dashboard URLs to the
    system browser; no onReceivedHttpAuthRequest override anywhere in the app
  - live: /var/lib/opencode (password + opencode.db) was recreated 14 Dec 06:46Z after a
    "Clearing data of OpenCode / Deleting /var/lib/opencode" job line — any saved browser login is stale
  - live: app_usage (24 h) shows Phone Server 11 h, Files 3 min, Settings 3 min; no browser session
    of comparable length
Rejected hypotheses:
  - server crash loop: list_services restarts=0, no crash lines, /global/health healthy
  - page closes itself: no window.close() in the bundle; only 2 location.reload() sites, both tied to
    a settings toggle and an explicit reconnect
  - UI reload loop: 30 s test showed one navigation and no reload
Root cause:       PROBABLE — the Basic-auth prompt cannot be answered by the surface that opens the
                  page (no credential passing anywhere), and the stored credential in the browser is
                  stale after the module's data was cleared. Both produce "open → prompt → gone".
Confidence:       PROBABLE (mechanism proven in code and live API; the phone-side visual sequence is not machine-observed)
Status:           OPEN — page verified stable for 30 s when authenticated; the opening path still needs a device check
Reproduction:     tap Open on the OpenCode card; with a stale/absent credential the tab prompts and
                  is dismissed; repeat → the same cycle
Fix (planned):    (a) one-tap open — dashboard endpoint that mints a short-lived, single-use URL for a
                  module with a `connection` block (or a same-origin proxy path), audited; (b) the app
                  WebView answers `onReceivedHttpAuthRequest` from the same loopback endpoint;
                  (c) tests for both, then a device check
Deferred test:    read Connection details on the phone, open the page, confirm no prompt loop
Release target:   1.0.47
```

### IR-002 — "OpenCode loses all its data when the module is restarted"

```
Component:        OpenCode module install/update/clear-data path
Affected version: 1.0.45
Evidence:
  - restart ×2 on 14 Dec (07:20Z, 07:43Z): /var/lib/opencode kept password, opencode.db and a marker
    file; the password hash was unchanged before/after each restart
  - the job log contains "── Clearing data of OpenCode / Deleting /var/lib/opencode" immediately
    before an install/update of the same module
Root cause:       STRONGLY SUPPORTED — restarts are not destructive; the wipe comes from the explicit
                  clear-data/install path, which deletes /var/lib/opencode (password, DB, sessions)
Confidence:       STRONGLY SUPPORTED (no destructive restart was observed in two in-situ tests)
Fix (planned):    keep /var/lib/opencode across update; make clear-data a separate, confirmed action
                  that names what is lost (password, sessions, providers); never clear on update
Status:           CONFIRMED mechanism, fix not written
```

## Coverage matrix (requirement → task → test → evidence)

| Requirement | Mission | Tasks | Tests | State |
|---|---|---|---|---|
| Prove every reported fault's root cause | 001 | 001-10…14 | IR-001/IR-002 records | PARTIAL |
| No service disturbance during audit | 001/003/004 | all | runtime status in this ledger | ACCEPTED |
| Governance: skills/tools/agents/evidence | 002 | 002-01…05 | this ledger + charters | ACCEPTED |
| Roadmap carries every requirement with a marker | 002 | 002-04 | `tests/roadmap.test.cjs` | ACCEPTED |
| Machine-readable resume index | 002 | 002-04 | `tests/handoff.test.cjs`, `tools/handoff.mjs` | ACCEPTED |
| Domain/HTTPS/proxy programme | 003 | 003-01…14 | isolated proxy tests | PENDING |
| Security audit + hardening | 004 | 004-01…15 | findings + regression tests | PARTIAL |

## Deferred device tests

1. OpenCode from the phone: read **Connection details**, open the page, confirm it stays (IR-001).
2. After a module update (not a clear-data), confirm the password and sessions survive (IR-002).
3. AdGuard names, cluster Lite mode, HA rollback/witness — from earlier releases, still pending.
4. Read `/var/lib/opencode` before/after a real update to capture what the updater deletes.

## Blockers (real, not excuses)

- No screen capture or logcat from this environment; the phone's app data dir
  (`/data/data/dev.phoneserver`) is not visible from the proot shell the MCP runs.
- The dashboard password is keystore-encrypted, so an agent cannot log into :8800 to drive the UI
  unaided; module pages need the module password, which is on the phone.
- `app_usage` is 24 h and coarse; it cannot prove a single tab opening/closing.
- `get_config` ignores its `section` argument; `list_deployments` returns `[]` — both noted for
  MISSION-001 TASK-001-20.

## Runtime status (recorded, not assumed)

| Check | Result | When |
|---|---|---|
| services | adguard, opencode, sshd, tailscaled — all `running`, `restarts: 0` | 14 Dec 07:18Z |
| OpenCode | `:4096` healthy `1.19.6`; data dir intact; password restored to its pre-audit value | 14 Dec 07:43Z |
| phone | CPH2585, Android 14, 1.0.45, battery ~96 %, thermal normal | 14 Dec 07:36Z |
| MCP | LAN `http://192.168.1.5:8800/mcp` and Tailscale `https://phone-server-p.tail3d28bc.ts.net/mcp` both answer `initialize`; a client-side stdio bridge (LAN first, automatic Tailscale fallback, re-probing LAN every 60 s, bearer token in a 0600 file) is staged at `~/.config/opencode/mcp/phone-server-bridge.mjs` and registered in `opencode.json`; it takes effect at the next natural engine start — the running engine was not restarted | 14 Dec 07:36Z / bridge tested 07:56Z |

## Final report shape (use for every mission milestone)

`Runtime status` · `OpenCode status` · `Findings and incidents with confidence` · `Code fixes (branch,
files, tests)` · `Tests actually run (pass/fail)` · `Not tested / deferred, with steps` ·
`Release readiness` · `Next task`.
