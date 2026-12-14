# Missions — the standing work charters

This file is the entry point for every long-running mission the maintainer has issued for Phone
Server. It exists so the work lives **in the repository**, not in one chat session: any agent, on any
machine, can clone `my-main`, read this file plus [`HANDOFF.md`](HANDOFF.md), run
`node tools/handoff.mjs`, and continue without losing a requirement or repeating a finished task.

Four missions are active. Each has its own charter under [`missions/`](missions/), a fixed ID space,
tasks in [`EXECUTION-MASTER-LEDGER.md`](EXECUTION-MASTER-LEDGER.md), and acceptance gates. The
roadmap ([`ROADMAP.md`](ROADMAP.md)) keeps the feature list; this file and the ledger keep the
*programme*.

| Mission | Charter | Scope in one line | State |
|---|---|---|---|
| **MISSION-001** | [`missions/MISSION-001-runtime-integrity.md`](missions/MISSION-001-runtime-integrity.md) | Full-product runtime audit: find every fault, prove its root cause, fix it in source, ship it | ACTIVE |
| **MISSION-002** | [`missions/MISSION-002-execution-governance.md`](missions/MISSION-002-execution-governance.md) | Skill/tool/agent discovery, task contracts, anti-hallucination and completion discipline | ACTIVE |
| **MISSION-003** | [`missions/MISSION-003-domains-https-proxy.md`](missions/MISSION-003-domains-https-proxy.md) | Domains, HTTPS, one reverse proxy, private/public access policy, TLS and DNS management | PLANNED |
| **MISSION-004** | [`missions/MISSION-004-security-hardening.md`](missions/MISSION-004-security-hardening.md) | Security audit and code hardening across Android, Kotlin, Rust, JS, MCP, cluster, supply chain | ACTIVE |

## The rules that outrank every task

These come from the maintainer and apply to every agent, skill, tool, script and sub-agent. They are
repeated at the top of each charter and in the ledger because a violation here is worse than an
unfinished task.

1. **Never stop, restart, disable or reinstall a running service.** OpenCode has the highest
   protection: no `kill`/`pkill`/`killall`, no Restart or Stop from the dashboard, MCP or Android,
   no supervisor changes, no file replacement under `--` while it runs, no uninstall/update of the
   installed module, no deleting its sessions or `/var/lib/opencode` data.
2. **No fault-injection, stress, fuzz or failover tests against the live phone or cluster.** Prove
   behaviour in an isolated copy, the mock dashboard (`tests/dashboard-mock`) or JVM/Node tests.
3. **Read-only against production.** Logs, process state, ports, `/api/status|overview|modules|
   services|jobs` — GET only. No POST/PUT/DELETE while auditing.
4. **Development belongs to the repository, not the session.** Every requirement gets a stable ID,
   a task, a test and evidence; every state change updates the ledger in the same change.
5. **Do not claim what was not verified.** `NOT VERIFIED`, `INSUFFICIENT EVIDENCE` and
   `NEEDS DEVICE CHECK` are first-class states. A fix is `Fixed` only with a passing test that
   proves it; a defect is `CONFIRMED` only with timestamped, technical evidence.
6. **Never destroy user work.** No `git reset --hard`, `git clean -fd`, `git checkout -- .`, no
   dropping uncommitted changes, no pushing or releasing without explicit authorisation.

## How to resume

```sh
git clone git@github-phoneserver:mecheri-abdellatif-dz/phone-server.git
cd phone-server && git checkout my-main
node tools/handoff.mjs                 # prints counts, rewrites docs/status.json
# then, in order:
#   docs/HANDOFF.md            - narrative state of the product
#   docs/MISSIONS.md           - this file: the programme
#   docs/EXECUTION-MASTER-LEDGER.md - current phase, tasks, incidents, blockers
#   docs/missions/*.md         - the charter of the mission you are on
#   docs/ROADMAP.md            - feature backlog with status markers
#   docs/NOTES.md              - reported faults, newest first
```

The ledger is the single place that says **what is being done right now**. If a session ends
unexpectedly, the next one starts at its "Current checkpoint" block, not at the top of a backlog.

## Mission interaction

- MISSION-001 produces findings; MISSION-004 hardens the same code. A security finding that is also
  a runtime fault is tracked once, in the ledger, with both IDs (`FINDING-0xx` + `IR-0xx`).
- MISSION-003 changes routing and TLS; every route it adds must satisfy MISSION-004's exposure
  policy (`docs/SECURE-EXPOSURE-POLICY.md` when created).
- MISSION-002 governs how the other three are executed (skills, tools, agents, evidence format).
- No mission may break a service to prove a point. A deferred device test is a valid outcome; a dead
  phone is not.
