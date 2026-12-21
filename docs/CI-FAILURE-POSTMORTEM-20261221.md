# CI FAILURE POSTMORTEM — 2026-12-21 (REQ-20261221-013 / RULE-026 CI_FAILURE_PREVENT)

> **Mapped skills (CAPABILITY_POLICY, COMPLEX_PLANNING / Command):** `debugging-and-error-recovery` (log-first triage), `ci-cd-and-automation` (workflow audit), `documentation-and-adrs` (rule + postmortem), `context-engineering`.
> **Scope:** triage of the owner's unread GitHub failure notifications for `AURES-DZ/phone-server` (my-main) on 2026-12-21, the preventive rule RULE-026, and the workflow audit (`docs/CI-WORKFLOW-AUDIT.md`).
> **Rule registered:** `RULE-026` · `CI_FAILURE_PREVENT` · GLOBAL · source `REQ-20261221-013` — strict protocol mirrored in `phone-work/AGENTS.md` §"CI red protocol (strict, RULE-026)".

---

## 1. Notification triage

The owner reported **20 unread notifications**. Breakdown: **11 failed Build runs**, **4 cancelled Build runs**, **1 scheduled Visual failure on `main`**, **3 Dependabot review requests**, plus one duplicate/success notification of the same classes. Every failed run was verified from the Actions API (run → job → step → log line); commit, failing test and fix commit are recorded below.

### 1.1 Failed Builds on `my-main` (11)

| # | Run | Commit | Failing job / step | Root cause (from the log) | Fix commit | Guard that prevents recurrence |
|---|---|---|---|---|---|---|
| 1 | `50675506666` | `2fb72895` | checks / Dashboard and helper tests — `not ok 229 the generator and the index agree` | `docs/status.json` stale against `version.properties` / `docs/releases` | `44676f6705` (regenerate status index) | `tests/handoff.test.cjs` (generator-is-only-writer equality) + CI red protocol: run `node tools/handoff.mjs` before a docs push |
| 2 | `50739964381` | `44676f6705` | checks / Dashboard and helper tests — notes ledger test | `docs/NOTES.md` lost its `## 1.0.55` ledger header in the release edit | `4ef66cffc9` (restore ledger header) | `tests/notes.test.cjs` requires the `## <version>` section and Report/Cause/Fix/Status on every entry |
| 3 | `50773528013` | `97b6a18590` | checks / Dashboard and helper tests (`not ok 381 mock OpenCode reports a verified provider…`) **and** apk / Build APKs (`compileFullReleaseKotlin`, `compileLiteReleaseKotlin` FAILED) | new OpenCode code: schema-key escaping in the mock route + release compile errors | `eb2627d6f6` + `b3f8181344` | `tests/opencode.test.cjs`, `OpenCodeCoreTest`; the `apk` job compiles release Kotlin on every push |
| 4 | `50774368785` | `eb2627d6f6` | checks / Unit tests and lint — `compileFullDebugUnitTestKotlin FAILED` | nullable `keyError` assertions in `OpenCodeCoreTest` | `b3f8181344` | JVM test compilation in the checks job (`./gradlew testFullDebugUnitTest lintFullDebug`) |
| 5 | `50792331986` | `d4b5960575` | checks / Dashboard and helper tests — `not ok 377 every ledger entry names the report, cause, fix and status` | NOTES entry used `**Fix (start):**`; the test requires `**Fix:**` | `ee22745044` (and local `f1280e7`) | `tests/notes.test.cjs` requires the exact `- **Fix:**` field (caught it) |
| 6 | `50793390655` | `e51ee9bc2b` | checks / Dashboard and helper tests — same notes test | commit built on the still-unfixed NOTES entry (race with the sibling fix) | `ee22745044` | same notes guard + protocol: **fix the red head first; do not stack commits on a red tree** |
| 7 | `50809652904` | `ac5f37bc20` | checks / Dashboard and helper tests — `not ok 167 wave7: the deferred i18n catalogue self-inits…` (`Unexpected string`), `not ok 174 dashboard asset scripts compile`, `not ok 472 one shell: seven regular sections…` (`Cluster no longer hides inside a collapsed group`) | missing commas in `dashboard-i18n.js` from the device-control edit; the hidden Cluster shortcut contradicted the one-shell test | `5f4cb5b218` | `tests/dashboard-syntax.test.cjs`, `tests/i18n.test.cjs`, `tests/ui-shell.test.cjs` (each already failed the push) |
| 8 | `50811050954` | `5f4cb5b218` | checks / Unit tests and lint — `CallLogCoreTest > maskingNeverLeaksFullNumbersAndRestrictedHasNoDigits FAILED` (line 43), `PhoneCallCoreTest > shellDenylistBlocksCallPathsButAllowsOrdinaryCommands FAILED` (line 63); **2 of 1343 tests failed** | new device-control code: empty numbers not masked; dialer-component shell launch not denied | `60df5f6125` | `CallLogCoreTest`, `PhoneCallCoreTest` in the JVM test step |
| 9 | `50811777009` | `b14b2ffe31` | checks / Unit tests and lint — same two JVM tests | same as #8 (an intermediate docs commit sat on the red tree) | `60df5f6125` | same + protocol: red tree blocks further pushes |
| 10 | `50812099295` | `60df5f6125` | checks / Unit tests and lint — `lintFullDebug FAILED`: **4 errors**, first `AndroidManifest.xml:50 READ_SMS` without `<uses-feature android:name="android.hardware.telephony">` | new telephony permissions (`READ_SMS`, `SEND_SMS`/`CALL_PHONE`/`READ_CALL_LOG`) added without optional telephony hardware features | `73b30da7e2` | Android lint (`lintFullDebug`) runs in checks on every push |
| 11 | `50815881124` | `862cedc790` | checks / Dashboard and helper tests — `not ok 233 the generator and the index agree` | `docs/status.json` not regenerated after the Recent-activity fix | `15ac93ca47` (`docs(status): regenerate handoff index…`) | `tests/handoff.test.cjs` + protocol; CI workflow audit recommends a named preflight step (W-09) |

### 1.2 Cancelled runs (4) — rapid pushes, not failures

| Run | Commit | Cause | Action |
|---|---|---|---|
| `50791970657` | `3fb6e22d` | superseded by the next push seconds later (docs commits stacked) | none — batch docs commits |
| `50811109150` | `be1b2244` | superseded by the following docs push | none |
| `50811283933` | `328fc150` | superseded by the following docs push | none |
| `50811599966` | `cac18b5a` | superseded by the following docs push | none |

These are notification noise, not red builds: they emitted no failure and their successors ran. Rule: stack docs edits into one push (see AGENTS.md protocol).

### 1.3 Scheduled Visual failure on `main` — `50738787610` (branch `main`, head `6138ed3a52`, cron, 2026-12-21T05:54Z)

- **Job/step:** visual / "Run visual check" → `tests/dashboard-mock/visual-check.cjs:582` `assert.deepEqual(issues, [])`.
- **Actual issues collected:** `404 http://127.0.0.1:8799/api/vault` (the mock server has no `/api/vault` route; the comment at `visual-check.cjs:161` notes the section falls back to overview), mobile small-primary-target diagnostics (`updates` 8, `settings` 13, `camera` 5, `desktop` 2 at 360 / 320 dark — 20×20 inputs) and a `pollBudget` note (`jobFast still true before the poll-budget scenario`).
- **Ownership:** `main` is not modified by our sessions; the dashboard/mock work is on `my-main` and the visual baseline moves when `main` syncs. **Fix lands on main sync** (mock `/api/vault` + mobile target/baseline alignment). Artifact `visual-screens.zip` is retained by the workflow.

### 1.4 Dependabot review requests (3) — not failures

Three review requests (`AURES-DZ/phone-server`, `SANAD-DNS`) are Dependabot PR review prompts, not CI failures. Reviewed under the security patrol; `.github/dependabot.yml` scopes ecosystems (see `docs/CI-WORKFLOW-AUDIT.md` §3).


### 1.6 Website workflow failures on `main` — runs `50825418409` and `50825298564` (2026-12-21T14:43–14:44Z)

- **Verified:** both runs are the `Website` workflow on branch **`main`**, head **`6138ed3a52f7`** ("docs(face): new README + site structure + face phone-server branch"); job `build` failed at step **"Validate website content and links"** (`node tools/marketing/check-site.mjs`); `deploy` skipped. The two runs are duplicate triggers seconds apart (the Website workflow is dispatched after the v1.0.57 release publish at 14:44:06Z).
- **Log lines:** `README missing local target: docs/guides/remote-access.md` · `README missing local target: docs/modules.md` · `README missing local target: docs/guides/alpine-packages.md` → exit 1.
- **Root cause:** `main` is still at the old README/site structure (`6138ed3a52`). Its README links three guide files that do **not exist** on `main`; `my-main` has all three (verified via GitHub API: `main` MISSING / `my-main` OK for each). This is **branch drift**, not a validator bug.
- **Fix path:** **sync `main` with `my-main`** after review (fast-forward/merge), which brings the three guides **and** the updated site/README/check-site changes. No `main`-side setting change is needed. Until `main` is synced the Website deploy stays red on every post-release dispatch; do not treat it as a product failure.

### 1.7 Preflight gate and CI hardening — documented (commit `4256a196`)

- **Implementation:** commit **`269074dc26`** "feat(ci): preflight gate (generators, guards, version, native patches, quick subset), ta…" added `tools/preflight.mjs` (256 lines) and wired it into `.github/workflows/build.yml` as the named **"Preflight gate"** step (`node tools/preflight.mjs`, `PREFLIGHT_BASE_SHA` from push/PR base) before the Node tests and Gradle work. Checks: status.json/handoff drift, roadmap summaries, NOTES ledger, README owner/version/links, version consistency, native patches, changed-files quick test subset, workflow policy (SHA-pinned actions, tag-safe concurrency, failure logs).
- **Green record:** `4256a1962c70` "docs(notes): record green preflight CI run 50836048685" — **Build run `50836048685` = success** on `269074dc2634` (`checks`, `secrets`, `apk` all green).
- **Also landed in `build.yml` at the same time:** job timeouts (checks 25, secrets 10, apk 40), `permissions: contents: read`, `fetch-depth: 0` for preflight, `tee` logs to `.ci-logs/`, and an `Upload failure logs` artifact step (`if: failure()`, 7-day retention). `release.yml` now has the per-tag concurrency lock (`release-${{ tag }}`, cancel false) and a 60-min timeout. See `docs/CI-WORKFLOW-AUDIT.md` §2.1 for the remaining items.

### 1.5 Current state — green

- Latest `my-main` head: **`a227df28661f`** ("docs(1.0.57): final changelog and corrected Cluster/recent release notes").
- **Build run `50818603859` = success** — jobs `secrets`, `checks`, `apk` all completed successfully (2026-12-21T14:14:56Z). https://github.com/AURES-DZ/phone-server/actions/runs/50818603859

---

## 2. Failure-class analysis and guards

| Class | Occurrences | Permanent guard | Status |
|---|---|---|---|
| **A. Generated-index drift** (`docs/status.json` vs generator; roadmap counts) | ×2 (`50675506666`, `50815881124`) | `tests/handoff.test.cjs` / `tests/roadmap.test.cjs` + AGENTS "CI red protocol" (run `node tools/handoff.mjs` and `node tools/roadmap-count.mjs --write` before pushing docs); workflow audit W-09 preflight step | test exists; protocol added; preflight recommended (deferred CI hardening) |
| **B. NOTES ledger structure** (missing header / wrong Fix field) | ×3 (`50739964381`, `50792331986`, `50793390655`) | `tests/notes.test.cjs` (section + Report/Cause/Fix/Status) | guard already catches; protocol says read the log first |
| **C. New-code compile/test/lint regressions** (OpenCode, device-control, manifest) | ×6 (`50773528013`, `50774368785`, `50809652904`, `50811050954`, `50811777009`, `50812099295`) | existing Node/JVM suites + Android lint in checks; protocol: no stacking on a red tree | fixed; CI green |
| **D. Cancelled runs from rapid pushes** | ×4 | batch pushes (protocol) | no failures |
| **E. Scheduled visual on `main`** | ×1 | main sync + baseline alignment | pending main sync |

Pattern: every red Build was a real defect caught by an **existing** guard; none required a new test except the protocol/preflight. RULE-026's "same class twice → permanent guard" is satisfied by the existing handoff/notes/roadmap tests plus the new pre-push protocol and the workflow-audit preflight recommendation.

---

## 3. CI red protocol (mirrored in `phone-work/AGENTS.md`)

1. **Read the failing log first** — Actions → run → failing job → step; quote the real error line. Never re-push blindly.
2. **Name the root cause** in the commit message / NOTES / reply before changing code.
3. **Fix + regression guard** — add or extend a test/preflight so the same class cannot recur; run the failing suite before pushing.
4. **Never tag or release from a red Build**; while `my-main` is red, **no new feature is pushed** — fix the red first.
5. **Docs edits regenerate the indexes** before push: `node tools/handoff.mjs` (status.json) and `node tools/roadmap-count.mjs --write`; then `node tools/roadmap-count.mjs --check` and `node --test tests/*.test.cjs`.
6. **Notifications older than 24 h need a triage entry** (this document).
7. **Batch pushes** so docs commits do not cancel each other.

---

## 4. Evidence

- Actions API: runs `50675506666`, `50739964381`, `50773528013`, `50774368785`, `50792331986`, `50793390655`, `50809652904`, `50811050954`, `50811777009`, `50812099295`, `50815881124` — all `conclusion=failure` on `my-main`; failing steps/log lines quoted above.
- Cancelled runs: `50791970657`, `50811109150`, `50811283933`, `50811599966`.
- Visual: `50738787610` (`main`, `6138ed3a52`) — `visual-check.cjs:582`.
- Latest green: `50818603859` on `a227df28661f` (secrets/checks/apk success).
- Rule: `python3 -m gapgs.cli rules show RULE-026` (`CI_FAILURE_PREVENT`, GLOBAL, ACTIVE).
- Workflow audit: `docs/CI-WORKFLOW-AUDIT.md`.
- Website `main`: runs `50825418409`, `50825298564` (`main` `6138ed3a52`) — check-site README missing local targets; fixed by syncing `main` with `my-main`.
- Preflight: `tools/preflight.mjs` (269074dc26), green Build `50836048685` recorded in `4256a1962c70`.
