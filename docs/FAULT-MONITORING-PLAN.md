# Phone Server — Fault Monitoring & Self-Correction Plan

**Version:** 1.0 | **Authority:** Full execution within fixed gates (signing/data deletion/secrets/cost = user decision only)

---

## 1. Monitoring Sources & Cadence

| Source | What It Catches | Check Frequency | Access Method |
|--------|-----------------|-----------------|---------------|
| **GitHub Actions (build.yml)** | Unit tests, lint, APK build, secrets scan | Every push/PR + workflow_dispatch | `gh run list --workflow=build` |
| **GitHub Actions (release.yml)** | Signed release artifacts, provenance | Tag push `v*` | `gh run list --workflow=release` |
| **GitHub Actions (verify-phase2.yml)** | Phase 2 verification gates | Every push/PR | `gh run list --workflow=verify-phase2` |
| **GitHub Actions (desktop.yml)** | Rust fmt/clippy/audit/test (Linux+Windows) | Every desktop/ change | `gh run list --workflow=desktop` |
| **Local Node Tests** | Dashboard logic, mock API, catalog validation | Pre-push + CI | `node --test tests/*.test.cjs` |
| **Local Gradle Tests** | JVM unit tests, Android lint | Pre-push + CI | `./gradlew testFullDebugUnitTest lintFullDebug` |
| **MCP Device Bridge** | Live device status, service logs, module health | Every 30 min (diagnostics cycle) | `get_status`, `get_service_logs`, `list_modules`, `get_diagnostics` |
| **Roadmap/Notes Guard** | Stale roadmap items, unaddressed notes | Every Node test run | `node tools/roadmap-count.mjs --check` + `tests/notes.test.cjs` |
| **Mission Ledger** | Phase/task drift, uncovered checkpoints | Every mission sync | `node tools/handoff.mjs` + `tests/missions.test.cjs` |

**Alert Threshold:** Any CI failure on `main` or `fix/*` branches → immediate investigation. Any device health regression (TLS 8443, ifb2, Quad9, MCP token) → immediate diagnostics cycle.

---

## 2. Self-Correction Protocol

### Phase A — Internal Research (always first)
1. **Reproduce locally**: Run failing test suite (`node --test` / `./gradlew test`)
2. **Read logs**: Full CI log via `gh run view <run-id> --log` or local output
3. **Trace to code**: `grep -r` failing assertion/error message in repo
4. **Check recent changes**: `git log --oneline -20` + `git diff HEAD~5..HEAD` on affected files
5. **Consult project docs**: `AGENTS.md`, `docs/HANDOFF.md`, `docs/MISSIONS.md`, `docs/ROADMAP.md`

### Phase B — External Research (only if internal inconclusive)
1. **Official docs first**: Android developer docs, Gradle docs, Node.js docs, Kotlin docs
2. **Context7 MCP**: Library/framework API references (AGP, Kotlin, Node, Rust)
3. **Web search**: Only for error messages not in official docs, restricted to official domains

### Phase C — Consultation Gate (mandatory for substantive fixes)
- **Research ↔ PhoneExec consultation**: Before any architectural change, API modification, or behavioral fix
- **Escalation to Monitor**: If Research + PhoneExec cannot agree on root cause or fix within 2 cycles
- **Fallback branch/session**: If deadlocked, spawn isolated `fix/<issue>-fallback` branch + session

### Phase D — Execution & Verification
1. **Minimal fix**: Smallest change that passes all tests
2. **Before/after test proof**: Run full test suite before and after fix
3. **Fingerprint artifact**: `sha256sum` of changed files + test output
4. **Document in NOTES.md**: Reporter words, cause, fix, status (Open/Fixed-needs-device/Fixed-verified)

---

## 3. Governance & Multi-Agent Rules

| Rule | Enforcement |
|------|-------------|
| **No silent waiting** | Blockers must be documented with tried alternatives immediately |
| **Isolate failed path** | Disable only the failing job/module; rest of pipeline continues |
| **Consult before substance** | Research ↔ PhoneExec sync required for: API changes, schema changes, behavioral fixes |
| **Escalate on deadlock** | Monitor session receives `blocker:<issue>:<tried-alternatives>` line |
| **Fallback branch ready** | `fix/<issue>-fallback` created at first sign of deadlock |
| **Every fix documented** | NOTES.md entry in same commit as fix |

---

## 4. Mandatory Gates (User Decision Only)

| Gate | Trigger | Required User Action |
|------|---------|---------------------|
| **Signing keys** | Release build | User provides/approves keystore |
| **Data deletion** | Factory reset, uninstall, purge | Explicit user confirmation |
| **Secrets** | New API keys, tokens | User provides via secure channel |
| **Cost-incurring** | Cloud deploy, paid API calls | User approves estimate |

---

## 5. Living Proof — Applied to Current CI Failure

**Investigation Target:** CI failure on v2 branch (fix/agent-workspace-confinement-v2)

**Status:** Research phase initiated — see `docs/CI-FAILURE-INVESTIGATION-2026-12-17.md`
