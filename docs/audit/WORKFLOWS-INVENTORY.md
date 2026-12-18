# GitHub Actions Workflows Inventory (2026-12-18, branch my-main @ d9c1d0f)

All third-party actions are pinned by full commit SHA. Secrets are referenced,
never valued. Latest runs via API at audit time.

| Workflow | Purpose | Triggers | Permissions | Secrets | Jobs | Actions (pinned) | Latest run |
|---|---|---|---|---|---|---|---|
| build.yml | Node tests, Gradle unit+lint, secret scan, release APK build | push[main] (+my-main after fix), pull_request, dispatch | default (GITHUB_TOKEN not used by secret-scan job) | GITHUB_TOKEN (implicit, gitleaks step env only) | checks, secrets, apk | checkout, setup-java/node/go, setup-gradle, cache, upload-artifact | PR success f3bd7eaf 2026-12-17; last failure 95d7db33 same day |
| desktop.yml | Rust desktop build/publish | push[**]+tags v*, paths desktop/**; PR paths; dispatch(tag) | contents:write | — (release publish via GITHUB_TOKEN) | check, check-windows, build, publish | checkout, rust-toolchain, rust-cache, upload/download-artifact | push success 7fc9bbb3 2026-12-17 |
| fuzz-nightly.yml | Nightly fuzz corpus | schedule Mon 04:00 UTC, dispatch | contents:read | — | corpus | checkout, setup-java, setup-gradle | NO RUNS recorded |
| llama.yml | llama.cpp native runtime build | push paths native/build-llama.sh + workflow file; dispatch | default | — | build | checkout, cache, upload-artifact | push success 7fc9bbb3 |
| pages.yml | Website build+deploy (GitHub Pages) | push[main] paths site/** etc; dispatch | contents:read, pages:write, id-token:write | — | build, deploy | checkout, configure-pages, setup-node, upload-pages-artifact, deploy-pages | dispatch FAILURE 6138ed3a (validate step: 3 missing README local targets — FIXED in this change) |
| release-docs.yml | Point README/site at a release tag | dispatch(tag required) | contents:write | — | docs | checkout, setup-node | dispatch success 6138ed3a 2026-12-17 |
| release.yml | Tagged release build+publish | push tags v*, dispatch(tag) | contents:write, actions:write | PHONE_SERVER_KEYSTORE_B64/PASSWORD/KEY_ALIAS/KEY_PASSWORD | release | checkout, setup-java/go/node, setup-gradle, upload-artifact | tag push success 7fc9bbb3 |
| roadmap-write-test.yml | PAT write verification (GAPGS) | push[my-main] path=itself; dispatch | default (uses secret PAT) | PHONE_SERVER_GITHUB_TOKEN | verify | none (gh CLI preinstalled) | success f9247e91 (50379732114) |
| verify-phase2.yml | Phase-2 build verification | pull_request[main] paths version.properties/build.gradle/workflow | contents:read | — | verify | checkout, setup-java, setup-gradle | PR success a3cbc505 2026-12-15 |
| visual.yml | Visual screenshot regression | schedule Mon 05:00 UTC; dispatch | contents:read | — | visual | checkout, setup-node, cache, upload-artifact | NO RUNS recorded |

Notes: fuzz-nightly and visual have never run (scheduled/manual only) — enabled
in config but unproven; treat first scheduled run as verification debt.
Duration/resource class: build+apk heavy (NDK/Gradle, cached native after first
run); desktop heavy (Rust matrix); all others light. Failure handling: jobs fail
loudly (if-no-files-found: error on APK artifact); concurrency in build.yml
cancels only PR runs (main/my-main runs preserved).
