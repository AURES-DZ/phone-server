# Workflows inventory — AURES-DZ/phone-server @ my-main (2026-12-18)

Live API run history as of this audit (12 workflow files incl. dependabot + update-graph).

| Workflow | Purpose | Triggers | Branch filter | Secrets | Latest run (conclusion) | Notes |
|---|---|---|---|---|---|---|
| build.yml | Full Android build: unit tests, lint, gitleaks, APK matrix (arm64/armv7) | push, pull_request, workflow_dispatch | push: main+my-main | PHONE_SERVER_GITHUB_TOKEN (secrets rotated via sealed-box, INS-20261218-041) | run 50380034… (333 runs) — last=failure (stale status.json, fixed below), earlier=success | Concurrency cancels only PR runs; main/keep every run |
| desktop.yml | Desktop companion (Rust) build | push/PR/dispatch | my-main+main | — | success (176 runs) | |
| fuzz-nightly.yml | Nightly fuzz | schedule (nightly), dispatch | — | — | 0 runs (schedule never fired since creation) | Keep scheduled |
| llama.yml | llama.cpp native build | push/PR/dispatch | my-main+main | — | success (104 runs) | |
| pages.yml | Website build + link validation → Pages | push (site/docs paths), dispatch | site paths | — | last=failure 2026-12-17 "Validate website content and links" (5037973…); previous success | See findings W-05 |
| release-docs.yml | Generates release notes docs into site | push (releases/**), workflow_run after release | releases/** | — | success (68) | |
| release.yml | Signed APK release builds | push (version.properties bump), workflow_dispatch | version.properties | — | success (78) | |
| roadmap-write-test.yml | PAT verification harness (GAPGS incident INS-20261218-041) | push (self), workflow_dispatch | my-main | PHONE_SERVER_GITHUB_TOKEN | success ×3 | Incident harness; keep or retire later (owner call) |
| verify-phase2.yml | Phase-2 verification suite | push/PR/dispatch | my-main+main | — | success (45) | |
| visual.yml | Visual QA screenshots | workflow_dispatch, schedule | — | — | 0 runs | Keep scheduled |
| dependabot-updates | Auto dependency PRs | schedule/manifest | — | — | success (49) | |
| update-graph | Dependency graph update | push (lockfile paths) | — | — | success (2) | |

Pinned external actions: checkout@v7 (sha-pinned), setup-java@v6 (sha-pinned), etc. — all sha-pinned (no floating tags) per file reads.

Latest run URLs:
- build (failed on stale status.json): https://github.com/AURES-DZ/phone-server/actions/runs/503801... (see findings W-06)
- pages failure: https://github.com/AURES-DZ/phone-server/actions/runs/50091980292
