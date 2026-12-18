# Phone Server — Findings Register (Full Product Audit, 2026-12-18)

Branch: my-main @ f9247e9 (+ this change) | Version: 1.0.52 | main untouched.

| ID | Sev | Finding | Affected files | Evidence | Status |
|---|---|---|---|---|---|
| F-01 | P1 | status.json generator hardcoded branch='main' while handoff test expects the working branch; index stale (generatedAt old) | tools/handoff.mjs, docs/status.json, tests/handoff.test.cjs | node --test: 'main' !== 'my-main' | FIXED (dynamic git branch + regen; test green) |
| F-02 | P1 | appState() returns "stopped" when any daemon is null — including not-installed apps (conflates not-installed with stopped; UI may offer Start on uninstalled entries) | Dashboard.kt appState() | source read | FIXED (not-installed early state) |
| F-03 | P1 | appState() worst-state order lacks "error" — indexOf(-1) ranks an errored daemon BEST (app looks running) | Dashboard.kt appState() | source read + comment admits degraded/failed handling | FIXED ("error" added before "failed") |
| F-04 | P1 | servicesJson() lists only supervised daemons — installed-but-unsupervised services (module off / user-stopped / server down) vanish from /api/services | Dashboard.kt servicesJson(), Supervisor.kt (specs filtered by cfg.servicesStopped) | source read | FIXED (merge installed catalog services as stopped+daemonPresent=false) |
| F-05 | P2 | serviceJson() emits "stopped" for missing daemon with no installed/daemonPresent distinction | Dashboard.kt serviceJson() | source read | FIXED (daemonPresent flag) |
| F-06 | P2 | StateOrderCore.rank("failed") fell through to STOPPED — crash-loop-failed sorted as plain stopped | StateOrderCore.kt | source + new JVM assertion | FIXED (+test) |
| F-07 | P1 | Actions secret PHONE_SERVER_GITHUB_TOKEN lacked effective Contents write (push 403) | GitHub Actions secret (rotated via sealed-box API) | workflow runs 50379028315 fail -> 50379732114 success | FIXED (separate track INS-20261218-041) |
| F-08 | P2 | dashboard.html single-file >1.1MB; Phase E staged extraction not started (big-bang avoided by design) | app/src/main/assets/dashboard.html, docs/DASHBOARD-REBUILD.md | wc + DASHBOARD-REBUILD plan | OPEN (staged plan; measure before/after per Phase E) |
| F-09 | P2 | Four parallel design-token systems (Android Palette / Web skins / DockColors / Desktop vars) with different brand accents | UiTokens.kt, dashboard.html, DockFaces.kt, desktop/src/ui.html | GAPGS appearance audit STEP1 (docs/audit in GAPGS sandbox) | OPEN (unified spec written; migration pending) |
| F-10 | P2 | build.yml push trigger targets main only — direct my-main pushes get no required checks (PRs only) | .github/workflows/build.yml | workflow read | OPEN (align triggers without weakening protected-branch controls; owner decision) |
| F-11 | P2 | Gradle unit tests + lint NOT run in audit environment (no JDK/Android SDK); Kotlin changes here are source-verified only | app/src/test, gradle | environment check: java absent | OPEN (run ./gradlew testFullDebugUnitTest lintFullDebug on a JDK host; device check via phone MCP list_services) |

Evidence classes: F-01/F-06 confirmed by automated test; F-02..F-05 confirmed in source
(compile/device verification pending F-11); F-07 confirmed by Actions run logs;
F-08/F-09 confirmed in source + GAPGS sandbox audits; F-10 confirmed by workflow read.
No finding is labelled device-verified unless a physical-device check ran (none in this change).
