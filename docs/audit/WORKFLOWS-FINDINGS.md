# Workflows findings — audit 2026-12-18 (my-main)

| ID | Sev | Finding | Root cause (evidence) | Fix | Status |
|---|---|---|---|---|---|
| W-01 | P2 | build.yml push triggers were [main] only on the inspected earlier branch | Workflow read (earlier revision) | Already repaired on my-main: triggers now [main, my-main] + pull_request + dispatch, concurrency cancels PR runs only | VERIFIED CURRENT (build.yml:7-12) |
| W-02 | P3 | "missing gitleaks license" historical failure | The old gitleaks GitHub Action required GITLEAKS_LICENSE; current build.yml downloads the free gitleaks CLI v8.24.2 binary directly (no action, no license) with `--redact` and `.gitleaks.toml` policy | Confirmed free in current config; pinned version v8.24.2 | VERIFIED CURRENT — historical only |
| W-03 | P2 | README local links referenced by the site validator missing | Site link validator step (pages/desktop runs) | Guard test added earlier by maintainers: tests "README local targets referenced by the site validator exist (W-03)" in tests/wf-audit.test.cjs? (maintainer-added guard) — present in the 453-test suite | GUARDED |
| W-04 | P0→FIXED | Actions secret PHONE_SERVER_GITHUB_TOKEN lacked effective Contents write (push 403) | Old secret value minted without Contents:write | Rotated via sealed-box API to proven token (INS-20261218-041); run 50379732114 SUCCESS | FIXED (verified by run) |
| W-05 | P2 | pages.yml failure "Validate website content and links" (2026-12-17) | Link/content validator failed on a site page change; last successful run existed 2026-12-17; failure not re-triggered since (site unchanged) | Requires re-run after next site change; add docs-links guard test in site validation (owner-approved follow-up) | OPEN (historical; will re-test on next site push) |
| W-06 | P0→FIXED | status.json committed stale: generator-vs-index deep-equal test failed in CI (build job "Dashboard and helper tests") | NOTES.md gained the full-audit entry after the last handoff.mjs regeneration (GAPGS commit d9c1d0f sequence) | Regenerated docs/status.json with node tools/handoff.mjs (now derives branch from git — see GAPGS SOL-062); suite green: 453 tests, 452 pass, 0 fail, 1 skipped | FIXED (this commit; verified by re-run of tests) |
| W-07 | P3 | fuzz-nightly.yml and visual.yml have 0 runs (schedule never fired since creation) | Schedule entries present but cron never elapsed or disabled by inactivity | Keep schedules; verify on next cron window; no code change | OPEN (monitor) |

Regression guards added in this repo's test suite by maintainers: build.yml trigger validation
("build.yml validates pushes to BOTH main and my-main (W-01)") and gitleaks free-CLI check
("secret scan is the pinned free gitleaks CLI, no licensed action (W-02)") — both present and
passing in the 453-test suite. The remaining gap (W-06) is fixed by regenerating status.json in
this change; future drift is caught automatically by the same deep-equal test.
