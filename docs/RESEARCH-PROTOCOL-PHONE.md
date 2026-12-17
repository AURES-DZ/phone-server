# Phone Server — Internal/External Research Protocol for Faults

**Version:** 1.0 | **Applied to:** CI failure investigation 2026-12-17

---

## Protocol: Internal Research First (Mandatory)

### Step 1: Reproduce Locally
```bash
# Node tests (dashboard, catalog, mock API, i18n)
node --test tests/*.test.cjs

# JVM unit tests + lint
./gradlew testFullDebugUnitTest lintFullDebug

# Specific test file if failure is isolated
node --test tests/<specific>.test.cjs
./gradlew :app:testFullDebugUnitTest --tests "<TestClass>"
```

### Step 2: Read Full Logs
- CI logs: `gh run view <run-id> --log` (when gh available)
- Local logs: Full console output + `build/reports/problems/problems-report.html`
- Gradle daemon logs: `.tools/gradle/daemon/<version>/daemon-*.out.log`

### Step 3: Trace to Code
```bash
# Search error message in repo
grep -r "error message" --include="*.kt" --include="*.xml" --include="*.gradle*" --include="*.js"

# Check recent changes on affected files
git log --oneline -20 -- <affected-files>
git diff HEAD~5..HEAD -- <affected-files>
```

### Step 4: Consult Project Knowledge
- `AGENTS.md` — Architecture, constraints, testing standards
- `docs/HANDOFF.md` — Current state, permissions, release steps
- `docs/MISSIONS.md` + `docs/EXECUTION-MASTER-LEDGER.md` — Active missions
- `docs/ROADMAP.md` — Feature status, priorities
- `docs/NOTES.md` — Known faults, fixes, device verification status

---

## Protocol: External Research (Only If Internal Inconclusive)

### Priority Order
1. **Official Documentation** (always first)
   - Android Developer: developer.android.com
   - Gradle: docs.gradle.org
   - Kotlin: kotlinlang.org/docs
   - NDK: developer.android.com/ndk

2. **Context7 MCP** (library/framework APIs)
   - AGP (Android Gradle Plugin)
   - Kotlin stdlib/coroutines
   - Node.js built-ins
   - Rust std/crates

3. **Web Search** (restricted)
   - Only for error messages not in official docs
   - Domains: stackoverflow.com, github.com (issues), official vendor sites
   - Query format: `"exact error message" site:developer.android.com OR site:docs.gradle.org`

### External Research Gates
- **Never** search before completing internal Steps 1-4
- **Never** use external code snippets without verifying against project patterns
- **Always** cite source (URL + section) in investigation doc

---

## Severity Classification

| Severity | Criteria | Response Time | Escalation |
|----------|----------|---------------|------------|
| **P0 — Release Blocker** | CI fail on main, device boot loop, data loss | Immediate | Monitor + PhoneExec sync |
| **P1 — Feature Blocker** | Module install fails, API broken, test regression | < 30 min | PhoneExec consultation |
| **P2 — Degraded** | Performance regression, non-critical test flaky | Next cycle | Research log only |
| **P3 — Cosmetic** | UI typo, doc inconsistency, warning | Next research cycle | Doc only |

---

## Consultation Gate (Mandatory for P0/P1)

### Research ↔ PhoneExec Sync Required Before:
- API/schema changes
- Behavioral fixes (not just test updates)
- Manifest/permission changes
- Build configuration changes
- Security-sensitive modifications

### Sync Format:
```
Research presents: Root cause + 2-3 fix options + risk assessment
PhoneExec responds: Preferred option + deployment constraints + test gates
Joint decision: Single fix path with before/after verification plan
```

### Deadlock Resolution:
1. Spawn `fix/<issue>-fallback` branch
2. Each agent implements their preferred fix in isolation
3. Compare test results + resource impact
4. Escalate to Monitor with both results if still tied

---

## Anti-Stall Rules (Enforced)

| Violation | Penalty |
|-----------|---------|
| Silent wait > 5 min | Document blocker + tried alternatives immediately |
| No fallback tried | Isolate failed path, try alternative, log both |
| Fix without test proof | Revert, add before/after test, re-apply |
| Fix without NOTES.md entry | Block merge until documented |

---

## Living Proof — CI Failure 2026-12-17 Application

### Internal Research Completed (Steps 1-4)
✅ **Reproduced locally**: `./gradlew testFullDebugUnitTest` fails at `processFullDebugResources`
✅ **Read logs**: AAPT error "failed to load XML file: No such file or directory" + SDK license warning
✅ **Traced to code**: Manifest exists at source; failure in build intermediates
✅ **Recent changes**: WakeListenerService added to manifest (f6cdc7d + ancestors)
✅ **Project docs**: AGENTS.md testing standards, BATTERY.md power constraints

### Differential Test Running
🔄 **my-main build**: In progress (will isolate branch vs environment)

### Hypothesis (Severity: P0 — Release Blocker)
**Primary**: Android SDK Platform-Tools license not accepted → aapt2 unavailable
**Secondary**: Gradle daemon crash corrupted build cache
**Tertiary**: WakeListenerService manifest addition triggers new code path

### External Research Prepared (If Needed)
- AGP 8.x aapt2 behavior changes
- Gradle 9.9 daemon crash recovery
- Android SDK license automation in CI

### Consultation Ready
- Awaiting my-main result to present to PhoneExec
- Fix options prepared for both root cause scenarios

---

## Evidence Artifacts
- `docs/CI-FAILURE-INVESTIGATION-2026-12-17.md` — Full investigation log
- `docs/FAULT-MONITORING-PLAN.md` — Project-wide monitoring plan
- `docs/RESEARCH-PROTOCOL-PHONE.md` — This protocol (self-referential)
