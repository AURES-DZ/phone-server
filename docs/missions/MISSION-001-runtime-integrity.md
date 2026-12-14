# MISSION-001 — Runtime Integrity & Root Cause Audit

**State:** ACTIVE · **Owner:** orchestrating agent · **Opened:** 14 December 2026
**Ledger:** [`../EXECUTION-MASTER-LEDGER.md`](../EXECUTION-MASTER-LEDGER.md)

## Objective

Audit every component of Phone Server, prove the root cause of every fault reported or observed,
fix it in source, and prepare it for the next release — **without touching the running phone**. The
deliverable is evidence, not opinions: an incident record per fault, timestamped logs, code
references, a regression test and a stated confidence.

## Absolute protection (read before any command)

- Never stop, restart, disable, reinstall or update a running service. OpenCode is the most
  protected: no `kill`/`pkill`/`killall`, no dashboard/MCP/Android Restart or Stop, no supervisor
  changes, no replacing files it is executing, no uninstall/update, no deleting its sessions or
  `/var/lib/opencode`.
- No reboot, no `adb shell am force-stop`, no `docker stop`, no stress/fault-injection/failover
  tests on live services.
- Auditing is GET-only against the live API. A probe that would change state is not run; it is
  written down as a deferred test with its preconditions.
- If a diagnosis seems to need a restart, stop and find another proof.

## Scope

Android app and lifecycle, `ServerService`, `Supervisor`, daemons, proot/Alpine, every module in
`apps.json` (OpenCode first), the dashboard and its JavaScript, the HTTP API, jobs, MCP, cluster/HA,
networking, storage, backup/restore, AI runtime, desktop, site, build scripts, CI and docs.

## Workstreams and tasks

Tasks are tracked in the ledger; this is the charter-level view.

| Workstream | Agent role | Tasks |
|---|---|---|
| Android runtime, foreground service, supervisor, crash-loop breaker, memory/background limits | Agent A — Android & Runtime | TASK-001-01 … 04 |
| **OpenCode incident** (restarts, data loss, page/login, supervisor vs process) | Agent B — OpenCode (priority) | TASK-001-10 … 19 |
| API routes, auth, validation, jobs, concurrency, error shapes | Agent C — Backend & API | TASK-001-20 … 23 |
| Dashboard sections, JS errors, dead controls, polling/races, RTL | Agent D — Dashboard & Frontend | TASK-001-30 … 34 |
| Android screens, dialogs, permissions, Shizuku/root/Device Owner truthfulness | Agent E — Android UI & Device Control | TASK-001-40 … 43 |
| Cluster, pairing, mTLS, heartbeats, replication, failover display, DNS/Tailscale | Agent F — Cluster, HA & Networking | TASK-001-50 … 54 |
| Tokens, scopes, sessions, audit, SSH, backup protection, path traversal, rate limits | Agent G — Security & Permissions | TASK-001-60 … 64 |
| Independent review of every critical finding and fix | Agent H — Reviewer | TASK-001-90 … 92 |

## Incident record (mandatory shape)

```
Incident ID:      IR-0xx
Component:        file(s) + subsystem
Affected version: version.properties / published APK
First observed:   timestamp + source (log line, API, report)
Frequency:        n times in window
Severity:         P0..P3
Impact:           user-visible effect
Observed / Expected behaviour
Evidence:         logs with timestamps, process state, API responses, code refs (file:line)
Root cause:       mechanism, not symptom
Contributing factors / Rejected hypotheses
Confidence:       CONFIRMED | STRONGLY SUPPORTED | PROBABLE | UNCONFIRMED | INSUFFICIENT EVIDENCE
Reproduction:     method, or why it cannot be reproduced without the phone
Proposed fix / Affected components / Regression risk / Tests / Rollback / Release target
```

A hypothesis stays a hypothesis. "OpenCode crashed" is never a root cause.

## OpenCode specifics

Check, with evidence: how many real restarts happened and when, the interval between them, exit
codes and signals, stdout/stderr, whether `SupervisorCore` restarted it or it exited by itself,
backoff and crash-loop-breaker behaviour, RAM/CPU pressure, Alpine/proot behaviour, paths and
permissions, `HOME`/`XDG_*`, `opencode serve`, the password, and version compatibility between the
module's `opencode-ai` pin and how Phone Server runs it. Also: does the dashboard's reported state
match the real process?

Never reinstall the module or clear its data to "test" any of this.

## Stop conditions

Stop the action, not the mission, when it would stop/restart a service, kill a process, change live
state, erase data, change live permissions, or risk stability. Record the deferred test and continue
with independent work.

## Acceptance

- Full component inventory and a fault list with an incident record each.
- Root cause with evidence for the critical ones; explicit `INSUFFICIENT EVIDENCE` for the rest.
- Source fixes with regression tests, committed on a branch, not pushed.
- A list of what needs a real-device check, with the exact steps.
- Runtime status and OpenCode status reported honestly (§ final report shape in the ledger).
