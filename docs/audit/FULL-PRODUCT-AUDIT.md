# Phone Server — Full Product Audit (2026-12-18, branch my-main)

Execution log: Phase A reconciliation done; Phase B state contract FIXED (F-02..F-06);
Phase C partially revalidated (secret rotation F-07 done in INS-20261218-041; module
auth/TLS/MCP scope items remain OPEN in FINDINGS-REGISTER follow-ups); Phase D/E/F/G/H
audited and planned (F-08..F-11) — dashboard split and token unification are staged
programmes already tracked in ROADMAP section "Product Experience & Feature Cohesion"
(items 9/13), not big-bang rewrites in this change.

## What was found
See FINDINGS-REGISTER.md (F-01..F-11). Headlines: generated-index branch lie (F-01);
three lifecycle-state conflations in Dashboard.kt (F-02/F-03/F-04) that could show
Start on uninstalled apps, rank errored apps as healthiest, and hide installed-stopped
services; secret without write permission (F-07, fixed); four token systems (F-09).

## What was fixed in this change
- tools/handoff.mjs: branch derived from git (fallback main); docs/status.json regenerated.
- Dashboard.kt: appState() not-installed early state + "error" in worst-order;
  serviceJson() daemonPresent; servicesJson() merges installed-but-unsupervised
  services as stopped with installed/daemonPresent flags.
- StateOrderCore: "failed" ranks FAILING; JVM assertion added.
- Node suite: 449 pass / 0 fail / 1 skipped (was 447/2/1). Roadmap count check PASS.
- Deliberately NOT changed: dashboard.html structure (Phase E staged), token systems
  (F-09 migration pending), workflow triggers (F-10 owner decision), any source beyond
  the contract files above, main branch (untouched), secrets (rotated separately).

## Tests executed (exact)
- node --test tests/*.test.cjs -> 449 pass, 0 fail, 1 skipped.
- node tools/roadmap-count.mjs --write && --check -> PASS (34 sections).
- JVM/Gradle tests + lint: NOT RUN (no JDK/Android SDK in audit environment) — required
  on a JDK host before release; Kotlin edits are minimal and syntax-preserved.
- Playwright (mock server on :8799, simulation only): desktop + mobile screenshots
  captured (docs/audit/shot-desktop.png, shot-mobile.png); page title rendered;
  pre-login 401 console entry expected without session. Simulation evidence only —
  never device verification.

## Physical-device checks still required
- Gradle unit tests + lint on JDK host; install resulting APK on device; verify
  Installed/Stopped visibility, Start/Stop actions per state, and multi-service
  partial-failure rendering in both Android app and Web dashboard (same contract);
  reboot persistence; storage-removal case.

## Remaining risks
- Kotlin compile risk until gradle runs (changes are additive/flag-only, low risk).
- main/my-main divergence (ahead 8 / behind 7 at audit start) unresolved by design.
- Token-system migration (F-09) and dashboard split (F-08) are multi-release programmes.

## Current task / next task
Done: Phase A + Phase B contract fixes + index regeneration.
Next: Phase C deep revalidation (OpenCode update data-preservation, Tailscale key
removal semantics, module auth/TLS endpoints, MCP scope/expiry) with device checks
via phone MCP; then Phase E staged dashboard extraction with before/after metrics.
