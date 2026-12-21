# CI WORKFLOW AUDIT — 2026-12-21 (REQ-20261221-004 hardening · part of tsk_e04d85f9)

> **Mapped skills (CAPABILITY_POLICY, COMPLEX_PLANNING / Command):** `ci-cd-and-automation`, `security-and-hardening`, `code-review-and-quality`, `documentation-and-adrs`.
> **Scope:** all workflows in `.github/workflows/` (10) and `.github/dependabot.yml`, read at `my-main` `a227df2`/working tree.
> **Purpose:** the audit half of the deferred CI/CD hardening (REQ-20261221-004, tasks `tsk_e04d85f9627e4524ae682aa825ac1919` audit + `tsk_ecea361c9ef44a62b7f81376a7595e97` implementation). **Findings only — no workflow changed here** (deferred by the owner's sequencing rule). Companion: `docs/CI-FAILURE-POSTMORTEM-20261221.md`.

---

## 1. Workflow inventory

| Workflow | Triggers | Concurrency | Permissions | Timeouts | Cache | SHA pins | Artifacts |
|---|---|---|---|---|---|---|---|
| **build.yml** (Build) | `push` `main` + `my-main`, `pull_request`, `workflow_dispatch` | `build-${{ github.ref }}`; cancel only for PR | **missing** (default token) | **missing** | native binaries keyed by ABIS+NDK+Go+`hashFiles(native/build*.sh, native/patches/**, native/sshd/**, native/go-security-deps.txt)`; native sources keyed by `native/*.sh`+Go files; Gradle via `setup-gradle` | all pinned | APKs (`if-no-files-found: error`); **no failure artifacts** |
| **desktop.yml** (Desktop) | `push` any branch + tags `v*` with `paths: desktop/**`; PR paths; `workflow_dispatch` (tag input) | none | `contents: write` | **missing** | `Swatinem/rust-cache` | all pinned | binaries artifact; uploads to release |
| **release.yml** (Release) | `push` tags `v*`; `workflow_dispatch` (tag input) | **none** (no per-tag lock) | `contents: write`, `actions: write` | **missing** | Gradle via `setup-gradle` | all pinned | asserts release assets + `SHA256SUMS` + signer fingerprint before declaring complete |
| **llama.yml** (llama.cpp runtime) | `push` paths `native/build-llama.sh`, workflow; dispatch | none | **missing** | **missing** | `actions/cache` sources | all pinned | runtime tarballs |
| **pages.yml** (Website) | `push` `main` paths `site/**`, `tools/marketing/**`, workflow; dispatch | `pages`, cancel-in-progress | `contents: read`, `pages: write`, `id-token: write` | **missing** | none needed | all pinned | Pages artifact |
| **release-docs.yml** (Release docs) | `workflow_dispatch` only | `release-docs`, cancel false | `contents: write` | **missing** | none | pinned | pushes `docs/release-<tag>` branch |
| **visual.yml** (Visual) | `schedule` (Mon 05:00 UTC), dispatch | none | `contents: read` | 20 min | Playwright cache | pinned | `visual-screens` (always) |
| **fuzz-nightly.yml** (Fuzz corpus) | `schedule`, dispatch | none | declared | 25 min | Gradle | pinned | — |
| **verify-phase2.yml** (Verify Phase 2) | PR to `main` paths `version.properties`, `app/build.gradle.kts`, workflow | none | `contents: read` | 15 min | Gradle | pinned | — |
| **roadmap-write-test.yml** | `push` `my-main` path = own workflow; dispatch | none | **missing** | **missing** | none | no `uses` | — |

**Dependabot** (`.github/dependabot.yml`): `github-actions` weekly; `gradle` weekly (limit 5); `gomod` `native/sshd` (limit 3, grouped `go-deps`); `gomod` `native/go-jose-v3-patched` (limit 3, grouped). Desktop Rust intentionally excluded (windows-core graph cannot resolve Dependabot bumps; `cargo audit` in desktop.yml guards advisories). Documented in the file.

---

## 2. Findings (W-01 … W-13)

| ID | Severity | Finding | Evidence | Recommendation |
|---|---|---|---|---|
| **W-01** | High | **No `timeout-minutes` on build, desktop, release, llama, pages, release-docs, roadmap-write-test** | only visual (20), fuzz (25), verify-phase2 (15) set one; GitHub default is 360 min per job | add: checks 20, apk 35, secrets 10, release 45, desktop 25, pages 10, release-docs 10, llama 20. A hung job then fails fast instead of stalling every later push and spamming notifications |
| **W-02** | High | **No top-level `permissions:` on build.yml, llama.yml, roadmap-write-test.yml** | default `GITHUB_TOKEN` is broad (read/write on many scopes) | add `permissions: contents: read` at workflow level; keep job-level additions only where needed (`release.yml` already writes contents/actions) |
| **W-03** | High | **Release has no per-tag concurrency lock** | `release.yml` has no `concurrency:`; two dispatches for the same tag can race `gh release upload --clobber` and the completeness assertion | add `concurrency: group: release-${{ github.event.inputs.tag || github.ref_name }}`, `cancel-in-progress: false` |
| **W-04** | Medium | **Rapid pushes create cancelled/queued runs** | postmortem §1.2: 4 cancelled runs from stacked docs pushes; build.yml keeps every branch push (`cancel-in-progress` only PR) | keep `my-main` every-run semantics for auditability, but batch pushes (protocol) and optionally skip `apk` for docs-only paths (`paths-ignore: ['docs/**', '*.md']` on the apk job is not per-job; consider a `paths` filter or a `changes` gate) |
| **W-05** | High | **No failure artifacts** (no logs/test reports uploaded on failure) | build.yml only uploads APKs on success; visual uploads `visual-screens` always | add `if: failure()` steps uploading `app/build/reports/tests/**`, `app/build/reports/lint-results-*.sarif` and a captured Node test log (`node --test tests/*.test.cjs > /tmp/node-tests.txt 2>&1`), retention 7 days. This is what made triage require downloading logs via API |
| **W-06** | Medium | **Gitleaks tarball not checksum-verified** | `curl -sSfL .../gitleaks_8.24.2_linux_x64.tar.gz \| tar -xz gitleaks` (build.yml secrets job) | pin and verify `sha256sum` of the tarball before extraction |
| **W-07** | Low | **Node test step output not diff-friendly by default** | `node --test tests/*.test.cjs` prints TAP; a failure is only visible in the raw log | use `--test-reporter=spec` (or keep TAP and upload it as an artifact per W-05); optionally split `tests/handoff|roadmap|notes|readme-links` into a named `preflight` step before the full suite (W-09) |
| **W-08** | Low | **`roadmap-write-test.yml` runs on every change to its own workflow file only** | triggers path = workflow file; uses `PHONE_SERVER_GITHUB_TOKEN`, no timeout/permissions | add `permissions: contents: read` + timeout 10; keep manual dispatch for the write test |
| **W-09** | Medium | **No single "preflight" gate for generated files** | postmortem class A failed twice (status.json drift) despite `tests/handoff.test.cjs` | add a `preflight` job (or first checks step) running the generated-file checks explicitly: `node tools/handoff.mjs --check` (add a `--check` mode), `node tools/roadmap-count.mjs --check`, `node --test tests/handoff.test.cjs tests/roadmap.test.cjs tests/notes.test.cjs tests/readme-links.test.cjs`, and `native patch --check` where applicable. Named failure beats a generic "Dashboard and helper tests" red |
| **W-10** | Medium | **`pages.yml` builds from `main` only; `visual.yml` schedules on `main`** | main is behind `my-main`; visual `50738787610` failed on main-only drift | after `main` syncs with `my-main`, re-run Visual and refresh the baseline; keep the schedule but add a `workflow_dispatch` note in the sync procedure |
| **W-11** | Low | **`build.yml` has no `concurrency` on `my-main` pushes** | same group `build-${ref}` but cancel only PR: 4 queued/cancelled runs observed | covered by W-04 batching; if notification noise persists, add a lightweight `docs` workflow for `docs/**` with `paths` filters and leave `Build` for code |
| **W-12** | Info | **Caching is mostly good** | native cache key already includes `native/patches/**` (owner requirement), Go module cache deliberately `cache: false`, Gradle via `setup-gradle` (writes from main only), rust-cache, Playwright cache | no change; keep the patch-hash term whenever native inputs change |
| **W-13** | Info | **All `uses:` are pinned to 40-hex SHAs; Dependabot keeps them fresh** | verified across all 10 workflows (0 non-SHA pins) | keep; review Dependabot `github-actions` PRs with CI green before merge (3 review requests today are not failures) |

---


---

## 2.1 Implementation status (updated 2026-12-21 after `269074dc` / `4256a196`)

| Finding | Status now | Evidence |
|---|---|---|
| W-01 timeouts | **Partially implemented** — build 25/10/40, desktop 25/25, llama 25, fuzz 25, verify-phase2 15, visual 20, release 60; **still missing** on pages, release-docs, roadmap-write-test | workflow grep at `my-main` head |
| W-02 permissions | **Implemented** for build, llama, fuzz, descriptor workflows (`contents: read`); release/desktop keep write as needed | `build.yml` `permissions: contents: read` |
| W-03 release per-tag lock | **Implemented** — `concurrency: group: release-${{ github.event.inputs.tag || github.ref_name }}`, cancel-in-progress false | `release.yml` |
| W-04 rapid-push cancellations | Protocol in `AGENTS.md` (batch docs pushes); build keeps branch runs | postmortem §1.2, `AGENTS.md` CI red protocol |
| W-05 failure artifacts | **Implemented for build checks** — `Upload failure logs` (`if: failure()`, `.ci-logs/`, test reports, lint SARIF) | `build.yml` |
| W-06 gitleaks checksum | **Open** — still `curl … | tar -xz` without sha256 verification | `build.yml` secrets job |
| W-07 test output | **Implemented** — `set -o pipefail` + `tee .ci-logs/node-tests.txt` and gradle log | `build.yml` |
| W-08 roadmap-write-test perms/timeout | **Open** — still no permissions/timeout | workflow grep |
| W-09 preflight gate | **Implemented** — `tools/preflight.mjs` named "Preflight gate" step; green Build `50836048685` recorded in `4256a196` | `269074dc26`, `4256a1962c70` |
| W-10 main sync + visual | **Pending** — `main` at `6138ed3a52`; Website runs `50825418409`/`50825298564` red on `check-site` README local targets until main syncs | postmortem §1.6 |
| W-12 caching | good (native cache includes `native/patches/**`) | `build.yml` |
| W-13 SHA pins | all pinned; Dependabot keeps them fresh | workflow grep |

Remaining for `tsk_ecea361c9ef44a62b7f81376a7595e97`: timeouts for pages/release-docs/roadmap-write-test (W-01 remainder), gitleaks tarball checksum (W-06), roadmap-write-test permissions (W-08), and `main` sync (W-10).

## 3. Dependabot configuration check

- Ecosystems: `github-actions` (weekly), `gradle` (weekly, limit 5), `gomod` ×2 (limit 3 each, grouped `go-deps`).
- Deliberate exclusion: desktop Rust (documented; `cargo audit` + `desktop.yml` covers advisories, manual `cargo update`).
- No `pip`/`docker` ecosystems are used by this repository.
- Recommendation: keep limits; add `groups` for `github-actions` only if PR volume becomes noisy.

---

## 4. Implementation order (for `tsk_ecea361c9ef44a62b7f81376a7595e97`, when REQ-20261221-004 is unblocked)

1. **W-01 timeouts + W-02 permissions** (one small PR, low risk).
2. **W-03 release lock + W-06 gitleaks checksum**.
3. **W-05 failure artifacts + W-07 spec reporter**.
4. **W-09 preflight gate** (with `handoff.mjs --check` / `roadmap-count --check`) + AGENTS.md alignment.
5. **W-04/W-11 push batching or docs workflow filter** (after measuring notification noise).
6. **W-10 main sync + Visual re-run**.

Every step keeps the current green `my-main` (`a227df2` / Build `50818603859`) as the regression baseline and is validated by the same Build workflow.

---

## 5. Evidence

- `.github/workflows/build.yml`, `desktop.yml`, `release.yml`, `llama.yml`, `pages.yml`, `release-docs.yml`, `visual.yml`, `fuzz-nightly.yml`, `verify-phase2.yml`, `roadmap-write-test.yml`; `.github/dependabot.yml`.
- Postmortem: `docs/CI-FAILURE-POSTMORTEM-20261221.md` (triage, root causes, fix commits, guards).
- Latest green: `a227df28661f` — Build `50818603859` success.
