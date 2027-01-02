# Roadmap — every requested feature, one source of truth

This file exists so nothing the maintainer asks for is forgotten across sessions. **Update it in the
same change** that ships a feature: move the item to *Done* (with the version) or adjust its status.
`tests/roadmap.test.cjs` fails if an item loses its status marker or if the file is removed.

Status: `[x]` done, `[~]` partial, `[ ]` to do.

## Contents

Status legend: `[x]` done, `[~]` in progress, `[ ]` open. Counts and this list are generated from
the checkboxes by `node tools/roadmap-count.mjs --write`; run it in the same change that adds or
moves an item, and `node tools/roadmap-count.mjs --check` (run by `tests/roadmap.test.cjs`) fails
when they are stale.

- [Review 14 December 2026 — Roadmap content revision: consolidation, priorities, missing ideas](#review-14-december-2026--roadmap-content-revision-consolidation-priorities-missing-ideas) — done 5, in progress 5, open 4
- [Review 15 December 2026 — release & CI integrity, dependency hygiene, resume guard](#review-15-december-2026--release--ci-integrity-dependency-hygiene-resume-guard) — done 6, in progress 0, open 2
- [Requested 14 December 2026 — UI unification: one design system, ordered shell, component consolidation (comprehensive review)](#requested-14-december-2026--ui-unification-one-design-system-ordered-shell-component-consolidation-comprehensive-review) — done 9, in progress 10, open 9
- [Requested 14 December 2026 — App phones/services interface: in-app working controls, card rebuild, app lock, per-service alerts, silent mode](#requested-14-december-2026--app-phonesservices-interface-in-app-working-controls-card-rebuild-app-lock-per-service-alerts-silent-mode) — done 11, in progress 12, open 5
- [Requested 14 December 2026 — Silent install & silent update as first-class transports](#requested-14-december-2026--silent-install--silent-update-as-first-class-transports) — done 0, in progress 4, open 1
- [Requested 14 December 2026 — Permissions tour: guided first-run & post-update privilege walkthrough](#requested-14-december-2026--permissions-tour-guided-first-run--post-update-privilege-walkthrough) — done 0, in progress 8, open 0
- [Requested 14 December 2026 — Adaptive self-update: highest-privilege transport wins](#requested-14-december-2026--adaptive-self-update-highest-privilege-transport-wins) — done 0, in progress 7, open 1
- [Requested 14 December 2026 — Module storage access: developer projects folder & copyable database folders](#requested-14-december-2026--module-storage-access-developer-projects-folder--copyable-database-folders) — done 0, in progress 4, open 0
- [Requested 14 December 2026 — Automatic service failover: stable service address, per-service data policies, scheduled backups](#requested-14-december-2026--automatic-service-failover-stable-service-address-per-service-data-policies-scheduled-backups) — done 0, in progress 7, open 1
- [Requested 14 December 2026 — Unified ingress (Caddy first, nginx optional) and cluster keep-alive to the fastest live endpoint](#requested-14-december-2026--unified-ingress-caddy-first-nginx-optional-and-cluster-keep-alive-to-the-fastest-live-endpoint) — done 0, in progress 2, open 1
- [Requested 14 December 2026 — MCP rework: per-account permissions, live audit, firewall presets, built-in local ADB](#requested-14-december-2026--mcp-rework-per-account-permissions-live-audit-firewall-presets-built-in-local-adb) — done 1, in progress 7, open 2
- [Requested 14 December 2026 — Remote-access resilience: clearing the Tailscale token must never strand a phone (IR-005)](#requested-14-december-2026--remote-access-resilience-clearing-the-tailscale-token-must-never-strand-a-phone-ir-005) — done 1, in progress 2, open 0
- [Requested 13 December 2026 — AdGuard root fix, unified UI, cluster Lite mode, phone storage bridge](#requested-13-december-2026--adguard-root-fix-unified-ui-cluster-lite-mode-phone-storage-bridge) — done 6, in progress 0, open 0
- [First priority — rename the `homedroid` folder everywhere (requested 12 December 2026)](#first-priority--rename-the-homedroid-folder-everywhere-requested-12-december-2026) — done 0, in progress 0, open 1
- [Security fixes — defensive audit of 12 December 2026](#security-fixes--defensive-audit-of-12-december-2026) — done 8, in progress 0, open 0
- [1.1 → 1.2 — control, real HA, navigation (requested 8 December 2026)](#11--12--control-real-ha-navigation-requested-8-december-2026) — done 7, in progress 23, open 3
- [Next major release — radical identity and editions (requested 10 December 2026)](#next-major-release--radical-identity-and-editions-requested-10-december-2026) — done 2, in progress 3, open 2
- [Mission programme — runtime integrity, execution governance, connectivity, security (requested 14 December 2026)](#mission-programme--runtime-integrity-execution-governance-connectivity-security-requested-14-december-2026) — done 5, in progress 3, open 0
- [Identity & releases](#identity--releases) — done 5, in progress 0, open 1
- [Data & recovery](#data--recovery) — done 5, in progress 0, open 0
- [DNS & AdGuard](#dns--adguard) — done 5, in progress 1, open 1
- [MCP (AI control)](#mcp-ai-control) — done 9, in progress 4, open 5
- [Modules: databases, connected presets and full UI localization (requested 11 December 2026)](#modules-databases-connected-presets-and-full-ui-localization-requested-11-december-2026) — done 3, in progress 7, open 0
- [Phone control & security](#phone-control--security) — done 10, in progress 0, open 0
- [Modules & monitoring](#modules--monitoring) — done 14, in progress 6, open 0
- [High availability](#high-availability) — done 2, in progress 3, open 1
- [Requested 23 December 2026 — Aurora visual identity and next-generation interface](#requested-23-december-2026--aurora-visual-identity-and-next-generation-interface) — done 15, in progress 1, open 1
- [Requested 26 December 2026 — Living Control Surface (REQ-20261223-179)](#requested-26-december-2026--living-control-surface-req-20261223-179) — done 7, in progress 0, open 0
- [PhotoRec recovery integration (REQ-20261223-160)](#photorec-recovery-integration-req-20261223-160) — done 2, in progress 0, open 2
- [SMOOTH × Phone Server (REQ-20261223-163)](#smooth--phone-server-req-20261223-163) — done 2, in progress 1, open 2
- [RAG (REQ-20261223-170)](#rag-req-20261223-170) — done 3, in progress 0, open 1
- [Runtime Guardian & Always-On Availability](#runtime-guardian--always-on-availability) — done 8, in progress 0, open 3
- [Agent chat — removal & re-integration (REQ-20261228-006 / 086 / 084)](#agent-chat--removal--re-integration-req-20261228-006--086--084) — done 5, in progress 0, open 0
- [Immich ML opt-in (REQ-20261223-089)](#immich-ml-opt-in-req-20261223-089) — done 2, in progress 1, open 0
- [Interface & localisation](#interface--localisation) — done 24, in progress 4, open 0
- [Repository & public identity](#repository--public-identity) — done 2, in progress 1, open 0
- [Guides & explanation](#guides--explanation) — done 1, in progress 1, open 0
- [File Transfer hub (REQ-20261230-011) — release target 1.1](#file-transfer-hub-req-20261230-011--release-target-11) — done 4, in progress 1, open 0
- [Nginx path proxy (REQ-20261230-021) — release target 1.1](#nginx-path-proxy-req-20261230-021--release-target-11) — done 3, in progress 0, open 0
- [AdGuard custom block page (REQ-20261230-021) — release target 1.1](#adguard-custom-block-page-req-20261230-021--release-target-11) — done 2, in progress 0, open 1
- [Update experience](#update-experience) — done 6, in progress 0, open 0
- [Hard Android limits (design around, never hide)](#hard-android-limits-design-around-never-hide) — done 0, in progress 0, open 0
- [Rebuilds (requested 11 December 2026)](#rebuilds-requested-11-december-2026) — done 2, in progress 3, open 0
- [GAPGS incident verification (GH-INTEGRATION-WRITE-403)](#gapgs-incident-verification-gh-integration-write-403) — done 0, in progress 0, open 0
- [Product Experience & Feature Cohesion — proposed 1.2+ programme](#product-experience--feature-cohesion--proposed-12-programme) — done 0, in progress 0, open 18
- [On-device lightweight AI — vision, face, speech (proposed 1.2.x, spec-first)](#on-device-lightweight-ai--vision-face-speech-proposed-12x-spec-first) — done 0, in progress 0, open 7
- [Showcase v1.4 — native Android Modules hub + flagship AdGuard Home dashboard (requested 2027-01-02)](#showcase-v14--native-android-modules-hub--flagship-adguard-home-dashboard-requested-2027-01-02) — done 0, in progress 1, open 0
**Totals:** 202 done, 132 in progress, 75 open.

### Status snapshot

| Section | Done | In progress | Open |
| --- | ---: | ---: | ---: |
| Review 14 December 2026 — Roadmap content revision: consolidation, priorities, missing ideas | 5 | 5 | 4 |
| Review 15 December 2026 — release & CI integrity, dependency hygiene, resume guard | 6 | 0 | 2 |
| Requested 14 December 2026 — UI unification: one design system, ordered shell, component consolidation (comprehensive review) | 9 | 10 | 9 |
| Requested 14 December 2026 — App phones/services interface: in-app working controls, card rebuild, app lock, per-service alerts, silent mode | 11 | 12 | 5 |
| Requested 14 December 2026 — Silent install & silent update as first-class transports | 0 | 4 | 1 |
| Requested 14 December 2026 — Permissions tour: guided first-run & post-update privilege walkthrough | 0 | 8 | 0 |
| Requested 14 December 2026 — Adaptive self-update: highest-privilege transport wins | 0 | 7 | 1 |
| Requested 14 December 2026 — Module storage access: developer projects folder & copyable database folders | 0 | 4 | 0 |
| Requested 14 December 2026 — Automatic service failover: stable service address, per-service data policies, scheduled backups | 0 | 7 | 1 |
| Requested 14 December 2026 — Unified ingress (Caddy first, nginx optional) and cluster keep-alive to the fastest live endpoint | 0 | 2 | 1 |
| Requested 14 December 2026 — MCP rework: per-account permissions, live audit, firewall presets, built-in local ADB | 1 | 7 | 2 |
| Requested 14 December 2026 — Remote-access resilience: clearing the Tailscale token must never strand a phone (IR-005) | 1 | 2 | 0 |
| Requested 13 December 2026 — AdGuard root fix, unified UI, cluster Lite mode, phone storage bridge | 6 | 0 | 0 |
| First priority — rename the `homedroid` folder everywhere (requested 12 December 2026) | 0 | 0 | 1 |
| Security fixes — defensive audit of 12 December 2026 | 8 | 0 | 0 |
| 1.1 → 1.2 — control, real HA, navigation (requested 8 December 2026) | 7 | 23 | 3 |
| Next major release — radical identity and editions (requested 10 December 2026) | 2 | 3 | 2 |
| Mission programme — runtime integrity, execution governance, connectivity, security (requested 14 December 2026) | 5 | 3 | 0 |
| Identity & releases | 5 | 0 | 1 |
| Data & recovery | 5 | 0 | 0 |
| DNS & AdGuard | 5 | 1 | 1 |
| MCP (AI control) | 9 | 4 | 5 |
| Modules: databases, connected presets and full UI localization (requested 11 December 2026) | 3 | 7 | 0 |
| Phone control & security | 10 | 0 | 0 |
| Modules & monitoring | 14 | 6 | 0 |
| High availability | 2 | 3 | 1 |
| Requested 23 December 2026 — Aurora visual identity and next-generation interface | 15 | 1 | 1 |
| Requested 26 December 2026 — Living Control Surface (REQ-20261223-179) | 7 | 0 | 0 |
| PhotoRec recovery integration (REQ-20261223-160) | 2 | 0 | 2 |
| SMOOTH × Phone Server (REQ-20261223-163) | 2 | 1 | 2 |
| RAG (REQ-20261223-170) | 3 | 0 | 1 |
| Runtime Guardian & Always-On Availability | 8 | 0 | 3 |
| Agent chat — removal & re-integration (REQ-20261228-006 / 086 / 084) | 5 | 0 | 0 |
| Immich ML opt-in (REQ-20261223-089) | 2 | 1 | 0 |
| Interface & localisation | 24 | 4 | 0 |
| Repository & public identity | 2 | 1 | 0 |
| Guides & explanation | 1 | 1 | 0 |
| File Transfer hub (REQ-20261230-011) — release target 1.1 | 4 | 1 | 0 |
| Nginx path proxy (REQ-20261230-021) — release target 1.1 | 3 | 0 | 0 |
| AdGuard custom block page (REQ-20261230-021) — release target 1.1 | 2 | 0 | 1 |
| Update experience | 6 | 0 | 0 |
| Hard Android limits (design around, never hide) | 0 | 0 | 0 |
| Rebuilds (requested 11 December 2026) | 2 | 3 | 0 |
| GAPGS incident verification (GH-INTEGRATION-WRITE-403) | 0 | 0 | 0 |
| Product Experience & Feature Cohesion — proposed 1.2+ programme | 0 | 0 | 18 |
| On-device lightweight AI — vision, face, speech (proposed 1.2.x, spec-first) | 0 | 0 | 7 |
| Showcase v1.4 — native Android Modules hub + flagship AdGuard Home dashboard (requested 2027-01-02) | 0 | 1 | 0 |

### Release map

| Release | Sections |
| --- | --- |
| 1.0.48 — Safety | Remote-access resilience (IR-005), Security fixes |
| 1.0.49 — CI/release hardening | Review 15 December 2026 (asset gate, signature check, secret-name freeze, dependency batch) |
| 1.1 — Platform | MCP rework, Unified ingress + keep-alive, 1.1 → 1.2, Mission programme |
| 1.2 — HA & scale | Automatic service failover, High availability, Rebuilds, Modules: databases |
| Decision owed | First priority — rename `homedroid` (see its section) |
| Ongoing | Identity & releases, Data & recovery, DNS & AdGuard, MCP, Phone control & security, Modules & monitoring, Interface & localisation, Repository & public identity, Guides & explanation, Update experience, Hard Android limits |

## Review 14 December 2026 — Roadmap content revision: consolidation, priorities, missing ideas

Analysis of the full roadmap at review time (97 done / 37 in progress / 24 open).
Formatting (contents, snapshot, release map) is handled separately; this section
changes what is tracked and in what order. No item is dropped by this revision —
duplicates become pointers to one canonical thread.

- [x] Consolidate the HA thread into one canonical sequence: membership/liveness ->
  ownership/terms -> replication -> hot move -> stable endpoint -> scheduled backups.
  Today the same work is tracked in the 1.1 section, High availability, Rebuilds
  (cluster rebuild) and Automatic service failover above. Keep the ordered checklist
  in one place; turn the others into references and update only the canonical copy.
  **Done 15 December 2026:** canonical sequence recorded at the head of "Automatic service
  failover"; the 1.1/HA/Rebuilds items remain as its execution detail.
- [x] Consolidate guides/i18n the same way: unified guides (1.1), Arabic dashboard +
  guides (Interface), and Arabic guides (Guides & explanation) are one programme —
  one canonical item with sub-steps, the rest become references. **Done 15 December 2026:**
  canonical item is "Unified guides and onboarding" (1.1 → 1.2); the two Arabic-guide items
  carry pointers to it and remain the language/RTL execution detail.
- [x] Homedroid removal is one programme in three places (First priority folder
  rename, Rebuilds branding sweep, Next major identity): merge into a single
  checklist with the folder rename as its own release-gated step, and decide at the
  1.0.48 gate whether it ships there or is explicitly deferred to 1.2. **Consolidated
  15 December 2026:** the First priority item is the canonical release-gated checklist
  (deferred to 1.2, decision below); `docs/BRANDING.md` is the protected-identifier
  inventory every step must respect.
  **Decided 15 December 2026: deferred to 1.2** — 1.0.48 shipped without the folder rename, and the
  canonical checklist with the remaining migration steps is the Rebuilds item (see `docs/BRANDING.md`).
- [x] Priority order until 1.1 — freeze new 1.1 starts while more than 15 items are
  in progress: 1.0.48 safety (loopback trust closure, IR-005 token safety, CI action
  pinning by SHA) -> 1.1 platform (accounts local tier, MCP rebuild + live audit,
  unified ingress + keep-alive) -> 1.2 (HA completion, scheduled backups, cluster
  accounts, local ADB). **Adopted 15 December 2026 in `AGENTS.md`** (priority-order rule);
  1.0.48 safety shipped, so 1.1 platform items are next in this order.
- [~] Observability as a first-class item: Prometheus-compatible metrics endpoint
  (build/queue health, cluster liveness + RTT, replication lag, backup last-run)
  with Grafana module presets; structured error codes in cluster_status/readiness
  instead of free-text errors only. **Progress (1.0.49):** `GET /api/metrics` shipped
  (`MetricsCore`: build info, per-service up, cluster members online, backup age, job
  gauge); Grafana presets and structured error codes remain.
- [x] Tamper-evident audit: hash-chained append (each entry carries the previous
  entry hash) with a verify command in dashboard + MCP, so the live audit view can
  prove nothing was edited or dropped. Prerequisite for shipping the `shell` scope.
  **Shipped:** chain wired into the MCP audit log in 1.0.48 (`AuditCore`); verify command
  added in 1.0.49 (`GET /api/mcp/audit/verify`, MCP tool `verify_audit_log`, dashboard
  "Verify chain" button reporting the first broken entry).
- [~] Accessibility pass (WCAG 2.2 AA) for the dashboard shell: **Progress (1.0.49):** icon-button names audited (0 nameless, test-guarded), table header scopes, AI/MCP/SSH tab roving-tabindex + arrow keys, menu accessible names, 44px chip targets; secondary strips (depTabs/macropads) remain. the rebuilt sidebar
  is the reference pattern (real buttons, arrow-key navigation, visible focus,
  reduced motion); extend to dialogs, menus and tables; theme contrast already
  checked numerically in tests — add focus-order and target-size checks.
- [ ] Upgrade-path tests: install-over-previous-version drills in CI
  (data migration across 1.0.46 -> 1.0.48 -> 1.1), since 1.0.13 already forced one
  breaking package change. Backup/restore is the safety net, not the migration plan.
- [~] Isolated fuzzing in CI for parsers (manifests, cluster hello/heartbeat, backup
  archives, config import) with a seed corpus from existing fixtures — never against
  a live phone (MISSION-002 protection rules still outrank this). **Progress (1.0.49):**
  seed corpus committed as `ParserCorpusTest` plus a weekly nightly workflow
  (`.github/workflows/fuzz-nightly.yml`) running the corpus classes; a Jazzer-style
  mutating fuzzer remains (its dependency is CI-only by design, per the no-new-deps rule).
- [ ] Privacy & account lifecycle: per-account data export and deletion, retention
  settings for audit/query logs, and a visible "what leaves this phone" summary per
  module (feeds the MISSION-004 threat model).
- [ ] Hygiene rules for this file: any `[~]` item older than two releases is
  re-scoped, parked visibly, or split; items longer than ~120 words split into a
  parent checkbox with sub-bullets; every new section states its release target up
  front; the monthly review gate (Next major release section) runs this checklist.
  **Progress (15 December 2026):** rules adopted in `AGENTS.md`; the monthly review gate
  itself (Next major release section) remains open.

- [~] WCAG 2.2 target-size and focus-appearance measurement in the shots matrix: **Progress (1.0.49):** the visual harness now measures touch targets per view/viewport/theme (40px gate, primary offenders fail) and asserts focus-appearance rules statically in the stylesheet; focus-visibility sampling on a real browser pass remains.
  - Extend the accessibility pass already in progress (names/scopes/roving tabindex) with automated measurement: every pointer target at least 24x24 CSS px (AA minimum; 44px remains the app-shell touch goal) or a documented spacing/essential exception, listed per page and control.
  - Verify a visible focus appearance on every interactive element in the matrix (never `outline:none` without a replacement indicator meeting the minimum size/contrast).
  - Source: W3C WAI — SC 2.5.8 Target Size (Minimum) (https://www.w3.org/WAI/WCAG22/Understanding/target-size-minimum.html) and Focus Appearance (https://www.w3.org/WAI/WCAG22/Understanding/focus-appearance.html).

- [~] RED-method metrics with a cardinality budget: **Progress (1.0.49):** HTTP RED shipped — `phoneserver_http_requests_total{code,route}` + duration histogram from a single choke point in `Http.serve()`; routes clamped to 8 fixed classes and codes to 2xx/3xx/4xx/5xx, so emitted series are hard-capped at 144 regardless of traffic (`MetricsCore`, `HttpMetrics`; JVM tests pin the cap). Per-service series beyond the route families remain.
  - Cover each service with RED (rate, errors, duration histograms) plus USE for phone resources (utilization/saturation/errors), measured from user-visible behaviour first.
  - Hard label budget: only small fixed label sets (service, method, status class) — never user/request ids, URLs or paths; counters named `_total`, durations `_seconds`, sizes `_bytes`; a CI test caps the series count emitted by `/api/metrics` so cardinality cannot silently explode.
  - Source: Prometheus — The Zen of Prometheus: cardinality matters, counters rule, RED/USE and the golden signals (https://prometheus.io/docs/practices/the_zen/).

- [ ] Fuzz corpus hygiene: committed minimised seeds + nightly coverage-guided Jazzer runs:
  - Extends the existing isolated-fuzzing item: seed Jazzer `@FuzzTest` corpora from the ParserCorpusTest cases (manifests, cluster hello/heartbeat, backup archives) and run coverage-guided fuzzing in an isolated nightly CI job (never PR-blocking), retaining the corpus as a build artifact.
  - Promote every crash found to a minimised regression seed committed in-repo, with a corpus-growth budget so seeds stay reviewable.
  - Source: Jazzer — coverage-guided, in-process fuzzing for the JVM, seed corpora and generated-corpus directory (https://github.com/codeintelligencetesting/jazzer).

## Review 15 December 2026 — release & CI integrity, dependency hygiene, resume guard

Verification basis: repository inspection on 15 December at `08865ef` (v1.0.48) — 45 releases,
0 open issues, 10 open PRs, the published `v1.0.48` APK's certificate compared with `v1.0.29`
(`apksigner verify --print-certs`). Release target: 1.0.49 hardening, owner action where noted.

- [x] **v1.0.48 shipped without its desktop bundle**: 11 assets and no `desktop-*` file, while
  1.0.44/1.0.45/1.0.47 each have 14 with three desktop archives. The tag's `Release` run failed at
  **Build signed APKs** (20:30) so `Desktop → publish → Wait for the release` failed with it; the
  APKs were rebuilt later but Desktop was never re-run. Re-run `Desktop` for `v1.0.48` or ship 1.0.49
  (**needs repository write access** — the account used for the inspection is read-only).
  **Resolved 15 December 2026:** Desktop re-run (`49420849808`, workflow_dispatch on the tag)
  published the three desktop archives; `v1.0.48` now carries 14 assets.
- [x] **Release gate on asset completeness and signature**: after publishing, assert every expected
  family exists (flavour APKs, `llama-runtime-*`, desktop archives, `SHA256SUMS`) and that the APK
  certificate SHA-256 equals the pinned `5dde3d13…` via `apksigner verify --print-certs`; fail the
  workflow otherwise, so an asset gap cannot ship silently again. **Implemented 15 December 2026:**
  `Assert release completeness and signer` step in `release.yml` (dist-vs-assets exact names +
  `tools/apk-cert-sha256.py` pin `5dde3d131794e586c5502daa090a2ad9ca1c9b231a383de68350bddc3e2914c9`,
  openssl-verified on v1.0.47/v1.0.48) and `Assert desktop archives on release` in `desktop.yml`.
- [x] **Freeze the signing-secret names**: the branding sweep dropped the legacy `HOMEDROID_*`
  fallback and the v1.0.48 tag run died at **Build signed APKs**; `818119f` restored it. Renames must
  keep both names until the secrets are re-created, and `release.yml`/secret names are out of scope
  for any branding sweep. **Recorded in `docs/BRANDING.md` (item 13) and `docs/RELEASE-KEY.md`.**
- [ ] **Record where the release key lives and how to recover it**: the keystore exists only as a
  GitHub Actions secret (write-only, cannot be downloaded, and it was not found on the machine
  inspected on 15 December). Until an offline copy exists in a password manager, losing that secret
  means no further in-place updates over the installed device-admin app. Owner action; no automation.
  Runbook written in `docs/RELEASE-KEY.md` (location, fingerprint, recovery/loss procedure);
  the remaining step is the owner's offline export.
- [x] **Dependency hygiene in one batch**: 9 Dependabot PRs (checkout, download/upload-artifact,
  setup-java, setup-go, gradle-wrapper, AGP 9.5.3, org.json, go-jose) plus feature PR **#24**
  (opencode v2 / OmniRoute). Merge the low-risk action/SDK bumps behind a green `Build`, keep the two
  majors until a full run passes, and decide #24 on its own. **Done 15 December 2026:** merged
  #2 (checkout v7), #3 (download-artifact v8), #5 (setup-go v7), #8 (upload-artifact v7),
  #35 (gradle-wrapper 9.9.4), #36 (go-deps), #6 (AGP 9.5.3) and #4 (org.json 20260814) — each
  behind a green PR `Build`, then a green main `Build` on the merge commit; setup-java v6 applied
  directly on my-main (#7 closed as superseded after its branch conflicted with the merged bumps).
  **#24 decided separately:** deferred — its branch (68 files, OpenCode v2 + OmniRoute + platform
  roadmap) no longer updates cleanly onto current `my-main` (`update-branch` reports a merge
  conflict) and all checks fail on the stale base; it needs a dedicated rebase-and-fix workstream
  before it can merge, and stays open until then. **Wave 19:** instead of a literal rebase, a fresh-branch port began (assessment: 51/68 files both-changed over 154 main commits; not superseded — v2 migration + routing modes are not on main). Part 1 (OpenCode v2 entry + OmniRoute routing modes, Kotlin + dashboard, on the PR branch) landed for its CI verdict. **Wave 20 (maintainer decisions executed):** the watchdog/cleanup/Supervisor-health slice was split into its own PR #37 (branch `feat/adguard-watchdog-cleanup`, CI green) and PR #24's branch was rebuilt fresh from current main carrying only part 1 (CI green); the CredentialVault/SecretStore alias rename is adopted as ported, with the legacy-alias decrypt fallback kept working.
- [x] **Resume guard for a new session**: `git fetch` + `git merge --ff-only origin/my-main`, then
  `node tools/handoff.mjs`, then read `docs/EXECUTION-MASTER-LEDGER.md`. A stale checkout (1.0.36
  against remote 1.0.48) silently edits superseded files. **Implemented as `tools/resume-guard.sh`
  (dirty-tree refusal, fast-forward, index regeneration, checkpoint print).**
- [x] **Machine-checked roadmap counts**: `tools/roadmap-count.mjs --write` regenerates Contents, the
  Status snapshot table and Totals from the checkboxes, and `--check` (run by `tests/roadmap.test.cjs`)
  fails when one of them is stale, so the summary can no longer drift from the items.

- [ ] Release artifact attestations (SLSA provenance) beyond the signer pin:
  - Generate a GitHub artifact attestation for every published release asset in `release.yml` and verify builder + subject digest in the release gate; record the verification outcome in the release notes (an attestation proves build origin, not that the artifact is safe).
  - Keep the existing signer pin (`apk-cert-sha256`) as the in-app/supply check; attestations cover the build-provenance link the pin cannot.
  - Source: https://docs.github.com/en/actions/concepts/security/artifact-attestations — SLSA levels and verification (https://slsa.dev/).

## Requested 14 December 2026 — UI unification: one design system, ordered shell, component consolidation (comprehensive review)

Review basis: `dashboard.html` is still one 11,624-line file (~24 pages, 44 draw
functions, 8 dialogs) and the modular rebuild in `docs/DASHBOARD-REBUILD.md` has not
started (1.0.46 kept the single file, guarded by tests). Six layouts x 13 skins x
density/width/overview styles are driven by html attributes, which is powerful but a
combinatorial QA surface. Already landed from the earlier critique: grouped navigation,
command palette, tested modal mobile drawer, numeric AA theme checks, 44px mobile
targets. Still open from that critique: flat page hierarchy, scattered type/spacing
values, dialog accessible names + focus restore, blank/loading/error states, and
per-page pattern drift. The recovered sidebar rebuild (stranded local commit) lands
on the extracted shell, not back onto the monolith.

- [~] Radical UI Rebuild 2.0 (REQ-20261223-140): **Phase 0 baseline (26 December 2026)** recorded in `docs/EXPERIENCE-MASTER-PLAN-2.0.md` §16 with all 12 required items (literal branch/CI facts, 4 JVM-failure verdicts, 9 Android activities, 30 web views/401 actions/218 routes, duplicate surface matrix, theme precedence defect, module/service matrix, Android 5 destinations, Web 7-section architecture, 52 Open + 124 device-check NOTES, test/screenshot baseline, dependency plan, rollback strategy); guarded by `tests/ui-rebuild-2-phase0.test.cjs`. No UI code before this landed. Phases 1-5 follow in order. **Phase 1 component + appearance foundation (26 December 2026):** unified preference contract in `AppearanceCore` (`normalizeConfigAppearance`, `configMirror`, `syncMirror`, `prefsFromConfig`): `ui-prefs.json` canonical, `Config.appearance` normalized mirror/fallback, native Settings writes the dashboard theme via `UiPrefs.syncThemeFromConfig`, dashboard saves mirror into `Config.appearance`, and `MobileUi.look` mirrors on every resolve; web component primitives `.nx-stack/.nx-row/.nx-chip/.nx-state` use `--nx-*` tokens only with reduced-motion safety; guarded by `tests/appearance-contract.test.cjs` + three new JVM `AppearanceCoreTest` cases (JVM run is CI-only, NOT VERIFIED locally).
**Phase 2 Android structural rebuild (26 December 2026):** five-destination bottom navigation (Home, Devices, Apps, Activity, Settings) driven by pure `AndroidNavCore` (`AndroidNavCoreTest`); new localized `ActivityActivity` destination shows live Jobs and Supervisor log output; ClusterActivity is the Devices destination; contextual module primary action in AppsActivity derives from `ModuleActionCore` reusing `ServiceControlCore.switchOn` + `ModuleReadinessCore` (`ModuleActionCoreTest`); Settings duplicate entry points consolidated (cluster opens Devices, one Terminal destination, one Updates workflow, notification channels one editor); guarded by `tests/ui-rebuild-2-phase2.test.cjs`. JVM/emulator/device checks are CI-only, NOT VERIFIED locally.
**Phase 3 Web 7-section reconstruction (26 December 2026):** removed the duplicate `databases` view declaration (JS example commented a real view id; views now 29 unique), kept the seven-section shell and one nav entry per page, added the `NX` component registry (loading/empty/error/stale/offline/busy states, badge/table/dialog renderers, DOM state marking) inside the single-file dashboard without new markers inside tested slices; polling now restores query/filter/form field values alongside scroll and focus (password fields excluded) and marks the visible view busy -> ready or stale on failure (never stale as fresh); guarded by `tests/ui-rebuild-2-phase3.test.cjs`. Rendered Chromium/Playwright checks remain BLOCKED/NOT VERIFIED locally.
**Phase 4 defect elimination (26 December 2026):** `docs/UI-REBUILD-2-DEFECT-AUDIT.md` with 22 itemised report/cause/repro/fix/regression/CI/device/limitations/status records; `docs/NOTES.md` 1.1.0 entries REQ-140-UI-01..04; security gates unchanged; guarded by `tests/ui-rebuild-2-phase4.test.cjs`. **Phase 5 verification (26 December 2026):** `docs/EXPERIENCE-MASTER-PLAN-2.0.md` §16.13 records commit/CI/Node/preflight evidence; rendered Chromium/Playwright and Android emulator/device checks are BLOCKED / NOT VERIFIED (Chromium/Playwright absent, adb absent, no emulator/JDK/Android SDK locally).
- [ ] Master page pattern (one template for every page — the anti-scatter rule):
  - One PageMaster with fixed regions every page fills instead of inventing layout:
    breadcrumb/title/subtitle + primary & overflow actions (header), optional summary
    strip, toolbar (search/filter/view), content region, inspector region (split layout),
    and the standardized loading/empty/error trio.
  - Five archetypes only, all derived from the master: Dashboard (overview), List
    (modules/files/logs, virtualized), Detail (cluster/MCP with inspector), Settings
    (tabbed panes), Wizard (permissions tour / setup).
  - Hard rules, enforced by tests/lint: exactly one primary action per page; page
    padding and typography only from tokens; migrated pages carry no inline `style=`;
    actions live in the header or card footers, never as per-page floating inventions.
  - Migration order: shell + Overview as the reference implementation, then Modules,
    Files, Cluster, Settings. Each page keeps its data-view id, hash route, tests and
    i18n keys — only its layout composition changes.
- [ ] Foundation first — execute DASHBOARD-REBUILD phases 1-2 with zero behaviour change:
  extract `app.css` and `js/core.js` + `js/router.js` + `js/pages/*` + `js/actions.js`
  (deferred classic scripts, no bundler), lazy page init on first visit, keep every
  `// ---- section` marker and add the `tests/dashboard-src.cjs` assembly helper so all
  slicing tests keep working. Shell paints before deferred scripts run (first-paint win).
- [x] Design tokens from one source: spacing (4/8px), radii, elevations, type scale,
  motion, and semantic aliases (surface/text/border/accent/status) generated for all
  13 skins from a single token table; parity-checked against Android `UiTokens` in
  tests. Density (Comfortable/Compact) becomes token sets, not scattered media-query
  overrides. Lint budget in dashboard-syntax tests: no raw font-size/spacing literals
  on migrated pages. **Landed v1.1.0:** `tokens.json` `web` section -> `tools/design-tokens.cjs --write` -> `dashboard.css` DESIGN-TOKENS region; `tests/design-tokens-source.test.cjs` gates byte-for-byte regeneration, 13 skins, density sets and Android structural/Semantics parity; `tests/dashboard-syntax.test.cjs` caps raw font-size/spacing literals at the measured 28/513 baseline (decreasing-only, zero per migrated page).
- [~] One shell, modes instead of six layouts: sidebar expanded / rail-collapsed /
  mobile drawer are ONE component with responsive modes (the recovered sidebar rebuild);
  topbar becomes a horizontal variant of the same nav model/accordion logic (no separate
  hover-dropdown CSS universe); split = sidebar + inspector region; focus/kiosk =
  chrome-visibility flags. Prefs migration maps old layout values to the nearest mode
  (never silently resets user prefs); old values kept readable for one release.
  **Progress (25 December 2026):** `shellFlagsOf` derives `{mode, nav, inspector, chrome}`
  from the legacy values in the Layout prefs section (collapsed sidebar = rail mode, split =
  sidebar + inspector flag, focus/kiosk = chrome off); `sanitizePrefs` persists the derived
  `layout.mode` while keeping `layout.shell` readable, and unknown values fall back to the
  expanded sidebar without resetting other prefs. `applyAppearance` publishes
  `html[data-shell-mode]` alongside the legacy `data-layout`. One accordion model now drives
  expanded/split/topbar: `navAccordion`/`syncNavGroups` branch on the derived nav mode,
  `toggleNavGroup`/`openNavGroup` toggle `.open` for topbar and collapsed classes for the
  sidebar through the same entry points, and the topbar hover-only dropdown CSS rule is gone
  (`.open` + focus-within govern it). Guarded by `tests/shell-modes.test.cjs`. Still to do:
  fold the six `html[data-layout]` CSS blocks onto the shell-mode flags and remove the
  remaining per-layout branches (inspector poll, kiosk clocks, topbar keydown) so the legacy
  values can be dropped after one release.
- [~] One implementation per component, used by every page:
  - Buttons & card footers (1.0.45 grammar extended): one primary action per page,
    secondary Update/quiet destructive; identical rhythm in lists and grids.
  - Forms: one `.field` + segment + switch + select pattern; the migrated pages carry
    zero inline `style=` attributes (tracked count trending to zero, not a big-bang rewrite).
  - Dialogs & menus: one native `<dialog>` wrapper — accessible name, focus restore to
    trigger, Escape stacking (drawer < dialog < palette), Home/End in menus (critique P2).
  - Tables & lists: one sortable-table pattern (real buttons in `th`, `aria-sort`, sort
    scoped to its own table — the old first-table bug class stays impossible), one row
    pattern for modules/files/logs with status tokens.
  - Page template: breadcrumbs/title/subtitle/primary action, optional summary strip
    (health), toolbar, content, and uniform loading (skeletons) / empty (CTA) / error
    (persistent banner + Retry, last-good data retained) states per critique P1.
  **Progress (25 December 2026, tables):** the Files table now uses the database grid's
  sortable-header pattern — a real `<button class="th-sort">` inside each
  `<th data-sort>`, `aria-sort` on the th, the arrow drawn on the button text, and the
  click handler scoped to `#fBox .ftable thead`; the `tabindex` on th and the global
  Enter/Space interception for headers are gone (native button activation). Guarded by
  `tests/dashboard-components.test.cjs` (source guards + the exact header-sync lines run
  against fake headers). Still to do: buttons/card-footers rhythm audit, forms inline-style
  count toward zero on migrated pages, dialog focus-restore audit beyond the native
  `<dialog>` behaviour, and the page-template states.
- [~] Navigation IA order kept, one nav model everywhere: Overview (solo, pinned) ->
  Apps -> Storage -> Network -> Devices -> AI & automation -> System. Recent/Pinned/
  Quick-links become first-class sections INSIDE `<nav>` sharing the accordion/keyboard
  model (today Recent sits outside it). Sidebar, rail, topbar, mobile bottom bar and the
  command palette all render from the single `navPages()` source.
  **Progress (25 December 2026):** the static groups now follow the IA order (Overview solo,
  Apps, Storage, Network, Devices, AI & automation, System, Recent last inside `<nav>`);
  Quick links is a real `<button class="nav-group">` section (aria-expanded/aria-controls,
  chevron) sharing the accordion and sidebar keyboard model instead of a plain div head
  excluded from `navGroupHead`, and the Pinned/Quick-links heads are translated
  (`nav.pinned`/`nav.quickLinks` in EN/AR/PT-BR). `navPages()` is the deduped single source:
  Recent-section copies are excluded and ids deduped by first (home) occurrence; the command
  palette filters Recent copies the same way. Guarded by `tests/navigation-ia.test.cjs`.
  Still to do: render the sidebar itself from `navPages()` (today the markup is static and
  `navPages()` reads it back), and the mobile bottom bar/palette fully from that source.
- [~] i18n & RTL completion for the shell: logical properties audit (no physical
  left/right/margin left in shell CSS — the drawer direction fix is the reference),
  pseudo-localization (long-string expansion) in the shots matrix, guide bodies in
  Arabic via the existing guides items, parity gate extended from the dashboard
  catalogue to guide keys in CI.
  **Progress (25 December 2026):** logical-properties audit landed as a regression gate —
  zero physical margin/padding/border side properties or `text-align: left/right` in
  `dashboard.css`, and the only remaining `left:` values are 50% centering; the switch knob
  now anchors with `inset-inline-start` and travels directionally in RTL (replacing the
  whole-switch `scaleX(-1)` mirror) in both the base and density variants. Guide-key parity
  is now gated in CI: all 139 `guide.*` keys match exactly across EN/AR/PT-BR and every guide
  key used in the dashboard exists in English (guarded by `tests/shell-rtl.test.cjs`).
  Still to do: pseudo-localization (long-string expansion) in the shots matrix and Arabic
  guide bodies via the existing guides items.
- [~] Responsive & touch matrix: 360/390px visual shots for every migrated page;
  tables scroll inside their wrapper; node selector shrinks before brand; 44px targets
  and reduced-motion retained (critique P1/P2 list).
  **Progress (25 December 2026):** the visual harness now measures a 360px viewport
  (`mobile360`, screenshots on) alongside 390px, with overflow/CLS/target checks over every
  page at every viewport and screenshots for the migrated set (Overview, Modules, Files,
  Cluster, Settings, plus AI/SSH); the Files table sits in a `.tablewrap` overflow wrapper
  like the database grid's `.gridwrap`; the node selector yields width first
  (`max-width: min(60vw, 280px)`, `flex: 1`, `min-width: 0`, ellipsis) while the brand never
  shrinks (`flex-shrink: 0`, only its image drops at 480px); 44px+ touch floors (nav toggle,
  node select, density switch, 56px mobile bar, 48px file rows) and the global
  reduced-motion rules are pinned by `tests/responsive-matrix.test.cjs`. The browser verdict
  remains the weekly `visual.yml` run (no Chromium in the sandbox). Still to do: wider shot
  coverage beyond the representative set and any overflow the 360px CI matrix surfaces.
- [ ] Performance gates in CI (existing item, made measurable): first-paint and
  view-switch budgets measured by the mock shots harness, per-page lazy init verified
  (only shell+core+router+first view parse on open), virtualized long lists
  (modules/files/logs/audit), metrics tiles update independently of page redraws,
  APK growth budget checked in the release workflow.
- [ ] Visual regression matrix: shots.cjs extended to layouts x {light,dark} x {LTR,RTL}
  x {desktop,mobile} for the shell and each migrated page, thresholded diffs as CI
  artifacts (not committed binaries); a11y checks (focus order, names, contrast pairs)
  run on the same matrix.
- [ ] Migration slices with rollback: land in the order foundation -> tokens -> shell ->
  primitives -> page template -> per-page migration (Overview, Modules, Files, Cluster,
  Settings first). Each slice keeps old ids/classes/hashes working behind the existing
  tests and legacy hash redirects; a slice that regresses is reverted whole, not patched.

- [~] Dashboard performance budgets in CI: CLS and interaction responsiveness guardrails: **Progress (1.0.49):** the visual harness now measures CLS (budget < 0.1), INP p95 (< 200 ms) and 40px touch targets per view/viewport and a weekly `visual.yml` workflow runs it in CI with screenshot artifacts; measured CLS max 0.0124 locally, INP samples so far: 136 ms pass, 224 ms once (n≈16), then a deterministic local 208 ms single-sample (n=13, p95=max) across waves 9–10 with zero overflow/target/CLS issues — interaction-level diagnosis in wave 11 (clean idle runs 88/72 ms; the 208 was CPU-contention, per-interaction instrumentation now in the harness). Wave 12: the gate migrated to p75 per web.dev methodology (200 ms value unchanged; p95 and max still reported, never hidden) — clean local p75 samples 104–136 ms; the weekly `visual.yml` run remains the CI verdict for this item, not local clean samples. Remaining primary-target fixes and cold-render CLS (camera grid) are tracked in the harness report (`perf.coldCls`, `targets.primaryOffenders`).
  - Measure layout shift and interaction-to-next-paint in the mock shots harness for every migrated page and fail regressions beyond budget (good CLS is 0.1 or less); keep budgets as CI artifacts, not committed binaries.
  - Reserve explicit dimensions for cards, lists and media, and animate compositor-friendly properties only (no layout-property animations that shift content or jump scroll).
  - Source: web.dev — Cumulative Layout Shift (https://web.dev/articles/cls) and Interaction to Next Paint (https://web.dev/articles/inp).

- [x] Token parity gate for every web surface, with one documented default identity: `tests/token-parity.test.cjs` derives the core token set from the dashboard and asserts identical default values on dashboard/shares/direct-share (documented default identity `ps-light`/`ps-dark` in `docs/BRANDING.md`; Android teal stays with the Appearance Adapter item).
  - Extend "Design tokens from one source" above with an executable gate: a Node test compares the semantic roles (--bg/surface/text/accent/ok/warn/bad) across dashboard.html CSS, its JS SKINS table, Android UiTokens curated palettes, shares.html and direct-share.html (measured today: web indigo vs native teal, shares/direct-share on private tokens with no data-skin).
  - Record the identity decision in the token table: which palette is the default brand; dynamic color stays a per-device Android option mapped by role, never raw-hex drift; SKIN_ALIASES legacy names keep migrating instead of resetting prefs.
  - Acceptance: a new token-parity test fails on any hex drift between the five surfaces while dashboard-syntax/prefs tests stay green.

- [~] Android Appearance Adapter over UiTokens (native follows the chosen skin): **25 December 2026 appearance application:** `tools/design-tokens.cjs --write` now also generates `app/src/main/assets/tokens.css` (linked in dashboard.html before dashboard.css and served at `/tokens.css`), emits `--nx-*` aliases for every token plus `web.literals` tokens, and dashboard.css application rules were migrated to 929 `var(--nx-*)` usages with **0 raw hex outside the generated token definitions** (18 unique literals live in `tokens.json` `web.literals`); guarded by `tests/token-application.test.cjs`. The visual harness adds `runSurfaceMatrix` for overview/ai/printers at 360+412 x ar/en x light/dark screenshots (browser verdict NOT VERIFIED locally — no Chromium). **25 December 2026 (REQ-136):** pure `AppearanceCore.resolve` maps the dashboard `ui-prefs.json` theme (mode fixed/system, 13 skins + legacy aliases) onto the native palette decision (dark/oled/dynamicAllowed, nearest light/dark for custom skins, malformed prefs fall back to Config.appearance), and `MobileUi.look/dark/palette` use it so the chosen dashboard skin reaches native screens; visual matrix now has `runAppearanceMatrix` (skins x densities x 360/412, data-skin/data-density/overflow checks + screenshots) in CI artifacts; JVM `AppearanceCoreTest` + Node `tests/appearance-application.test.cjs`. Still to do: broader skin colour fidelity in UiTokens beyond dark/light/oled, and rendered appearance matrix verdict in CI (NOT VERIFIED locally).
  - A pure Kotlin function maps the UiPrefs theme skin (ps-light/ps-dark/oled first; the other skins to the nearest light/dark palette) onto the UiTokens Palette, shown by name in Settings; window styles in styles.xml keep matching only the default palette.
  - No new fonts, assets or dependencies (packed Int values), so the lite APK size is unaffected; parity stays a CI test, not runtime generation. Changing the skin in the dashboard or in native settings converges on the same identity decided by the token parity gate above.
  - Acceptance: JVM mapping test; liteDebug builds without notable APK growth; Main/Settings shots match the dashboard identity.

- [ ] Lite as an IA mode with one effective-edition rule everywhere:
  - EditionCore.effectiveLite(buildLite, runtime) as a pure rule is the single source for the native catalog, the web catalog and local-AI availability (measured today: the runtime Lite switch filters only the web catalog via Dashboard.catalogFor, while AppsActivity still lists the full native catalog — installed full apps vanish on web but stay visible natively, or the reverse in a lite build).
  - In Lite the heavy branches/pages shrink (local AI, heavy deployments) behind a Lite badge with the note that installed full apps are "hidden in Lite — still installed and working, not stopped"; hiding never stops anything and offers no new installs of hidden apps; a lite build never upgrades itself operationally to full.
  - Acceptance: EditionCoreTest over the build x runtime matrix; Lite shots in the shots matrix show no confusing empty pages and installed-full apps rendered as installed-but-hidden on both surfaces.

- [x] Shrink the single-file parse path without splitting the file: `module-icons/LICENSES.txt` (122,109 B, never served — route is .png-only) moved to `docs/` with attribution in THIRD_PARTY.md; dashboard-i18n.js gzip cached once like pageGzip (production previously served it raw); syntax tests now budget raw (1,150,000 B unchanged), gzip (307,244 B vs 301,219 measured) and inline-script (858,196 B vs 841,368 measured) separately, decreasing-only.
  - Tighten the size gate in the dashboard-syntax tests from raw total bytes to separate budgets: gzip bytes and inline-script bytes (measured 1,032,839 B raw / ~288 KB gzip / 805 KB inline script, ~90% of the current raw cap), each budget declared decreasing; the file stays single-file until the foundation item above lands.
  - Move module-icons/LICENSES.txt (122,109 B, measured never served — the route accepts .png only) out of assets into docs/; the attribution stays in THIRD_PARTY.md (frees the same bytes in lite and full APKs).
  - Cache the gzip of dashboard-i18n.js once in Dashboard like pageGzip instead of recompressing it on every request.
  - Acceptance: the syntax test fails when either budget is exceeded; APK assets shrink by the LICENSES size; served i18n bytes are stable across requests.

- [~] Paint before boot finishes: stale-while-revalidate first screen: **Progress (1.0.49):** a secret-free boot snapshot (node+edition keyed, 10-min TTL, 64KB-capped subset — overview summary + settings whitelist, never settings/all) paints the overview immediately and revalidates, reusing the single `/api/status` probe; node/edition mismatch, expiry and oversize all fail closed, guarded by vm ordering tests. Wave 15: the warm-profile Playwright gate ships and is green locally (snapshot paint 106ms < 400ms budget with the overview delayed 800ms; exactly 1× status, 1× overview, 0× settings/all) — this item flips when a weekly `visual.yml` CI run confirms it, not on local samples alone.
  - Persist the last non-sensitive overview/settings snapshot in localStorage keyed by node + edition with a short TTL and render it immediately instead of a blank shell until the boot fetch resolves (measured: __bootStatus starts in <head> but is consumed only after the whole 805 KB inline script has executed).
  - Reuse the __bootStatus result in the first refresh (no duplicate /api/status), then revalidate; full settings containing secrets are never stored locally, and switching node/cluster never paints another node's state.
  - Acceptance: a warm-profile shots run reaches first meaningful paint of the overview within the first-paint budget above; the first-load request count is measured and capped by the test.

- [x] One visibility-aware polling coordinator for every dashboard timer: coordinator + hidden/editing silence shipped wave 12, Playwright 60-second poll-budget gate wave 13, settings ETag wave 13 and status/overview ETags over frozen bytes wave 14 — acceptance met. **Progress (1.0.49):** all surface pollers folded into one `Polls` coordinator (hidden/editing silence, surface gates, named exemptions for job-fast/camera/audit/terminal, in-flight GET dedupe, clock visibility gating; zero `setInterval` remains) with vm 60-second simulation tests and BATTERY.md updated. Wave 13: settings/settings-all gained weak content-hash ETag/304 (status/overview deliberately wait for the 3s server-cache item — no cheap revision stamp), the dashboard client sends If-None-Match with a per-node in-memory cache, cluster proxy allowlists forward both headers, and the Playwright 60-second poll-budget gate ships (hidden/editing zero-request phases proven in-browser; its dock finding — fetches for a display:none strip — is fixed by kiosk-gating the dock poll). Wave 14: status/overview gained content-hash ETags over their 3-second frozen bytes, completing the conditional-GET set.
  - Fold the parallel timers measured today (inspector fetching the full /api/overview every 8s in split layout, cluster 30s, dock 10s, 1s clocks, logs/transfers/camera) into the single tab-aware scheduler: one fetch plan per visible surface, paused while document.hidden or while the user edits a field; the active-job 1.5s fast path and the camera are exempted explicitly.
  - settings/overview carry ETag/version so unchanged polls answer 304; the 1s clocks stop when no clock is visible.
  - Acceptance: a 60-second simulated run in the Node/Playwright harness counts requests per tab under a declared cap, with zero requests while hidden or editing.

- [x] Server payload and compression cache for status/overview/i18n/images: **Progress (1.0.49):** status/overview aggregates freeze for 3s behind one invalidate-on-any-write choke point (both HTTP and in-process route entries) with a JVM-tested `AggregateCache`; i18n gzip cached (wave 12); PNG icons carry persistent content-hash ETags with header-only revalidation. `?v=` busting is deliberately NOT added: persistent content-hash ETags with 304 revalidation already make icon updates correct after max-age expiry, so a version query would only churn URLs — recorded justification per coordination review; this item closes on the cache+ETag evidence.
  - One short (3s) server cache for the status/overview aggregates (status+modules+deploys+services, matching the existing modules/Metrics caches), invalidated immediately by any writing POST; status() stops rebuilding Device/package info on every request.
  - The i18n gzip is cached once (see the parse-path item above); PNG icons get a persistent ETag + ?v= instead of reading assets per request with max-age only.
  - Acceptance: a JVM test proves two calls inside the window return the same object/bytes and a writing POST invalidates the cache; no stale state is served after a write.

- [x] Lite/full performance parity gate and edition-aware lazy init: parity gate wave 15 (both editions measured, drift margins declared, first run green) + use-based lazy initialization wave 17 (13 route-only/gated subsystems deferred behind first-touch with enabled-duty gates preserved; edition-based skipping deliberately NOT used — runtime edition flips stay safe). **Progress (1.0.49):** the parity gate ships in the visual harness — identical budgets measured on both editions (150 checks each, CLS/INP p75/poll counts) with declared drift margins (INP p75 lite ≤ full×1.5+25ms, CLS ≤ full+0.05, poll total ≤ full+6); first run green (lite p75 56ms vs full 104ms, poll totals 26/26). Edition-aware lazy init of Dashboard subsystems (.kt) remains.
  - Defer Dashboard subsystems the current edition/use does not need (measured: start() launches AI/cluster/routines/ddns/notify immediately and the constructor initializes ~25 subsystems; only sharesApi/pages are lazy) without touching always-on duties the user enabled (ddns/notify/routines when enabled).
  - The same performance budgets (first-paint, view-switch and CLS/INP items above) are measured on BOTH lite and full flavors in CI — today both ship the identical dashboard and polling, so lite must not silently cost more on the weaker devices it targets; stripping full pages out of the lite build is explicitly not the mechanism (runtime edition switching in a cluster must keep working).
  - Acceptance: the CI report shows lite/full timings side by side and fails when either flavor exceeds budget or lite drifts from full beyond a declared margin; the per-ABI APK growth budget in the gates item applies to both flavors.

- [x] Dashboard language bootstrap: the saved Arabic applies on load: an early inline script now sets `lang`/`dir` from the saved preference before first paint (the deferred catalogue script could never run the old inline `init()` call), and the catalogue self-initialises on load; guarded by vm-executed bootstrap tests.
  - Fix the measured dead call: dashboard.html calls DashboardI18n.init() inline in <head> while dashboard-i18n.js loads with defer, so init() (defined only in dashboard-i18n.js) never runs, lang stays "en" and only a manual choice applies Arabic.
  - Call init() after the deferred script (before translatePage in showApp) and set lang/dir from an early inline snippet reading ps.lang/hd.lang, so the first paint already has the correct direction.
  - Acceptance: a vm test with ps.lang=ar asserts dir=rtl and Arabic text right after boot, keeping the existing i18n defer guard green.

- [ ] Full dashboard catalogue parity and Arabic plural guard:
  - Replace the sampled key check (dashboard-redesign test, English keys only) with a full Node guard over the en/ar/pt catalogues in dashboard-i18n.js: identical key sets, no duplicate keys (measured: vault.empty is duplicated in every catalogue), non-empty values, equal ${} placeholders; t() fallback misses become test-visible failures instead of silent English.
  - Add plural(key, n) via Intl.PluralRules('ar') with the six Arabic forms (zero/one/two/few/many/other), matching the native strings plurals that already enforce this; stop splitting sentences into fragmented keys that break Arabic word order.
  - Acceptance: deleting an Arabic key or duplicating vault.empty fails the test; Arabic plural fixtures render all six forms.

- [ ] Localize attribute strings: aria-label, title, placeholder:
  - Implement data-i18n-aria plus data-i18n-title/data-i18n-placeholder handling inside translatePage (measured: data-i18n-aria occurs once with no handler, so static nav titles and accessible names stay English beside Arabic text).
  - Migrate the static accessible names/titles/placeholders (nav entries and shell strings) to catalogue keys in all three languages.
  - Acceptance: a Node test requires every data-i18n-* key in all three catalogues; an Arabic vm shot shows localized aria-labels, not English.

- [ ] RTL completion beyond shell CSS: JS positions, shares page, Arabic typography:
  - Extends "i18n & RTL completion for the shell" above: replace the remaining physical positioning (switch knob to inset-inline-start, shares.html left/margin-left, JS-set railTip/menu positions that assume LTR, the row-reverse + rtl double-mirror risk) and retire redundant manual RTL overrides without breaking rail/topbar/kiosk layouts or mirrored-key icons (visual before/after check required).
  - Arabic typography: a [dir=rtl] letter-spacing reset (measured ~34 letter-spacing uses that break Arabic letter joins; site/styles.css already zeroes it for headings) and <bdi>/dir=auto for entered names/numbers.
  - Acceptance: a grep-allowlist guard in the mobile-dashboard tests (physical properties only for centering/JS-drag); Arabic RTL shots in the shots matrix for the shell and shares surfaces.

- [x] WCAG 2.5.8 target-size enforcement for the measured violations: every primary target measured under 40px in the visual matrix is fixed (checkbox hit boxes, `#updVersion`, MacroPad keys/tabs); the latest visual run reports zero small-primary-target issues across 150 checks.
  - Enforcement follow-up to the "WCAG 2.2 target-size and focus-appearance measurement" item (Review 14 December): minimum 24x24 CSS px on desktop and 44px for coarse pointers — fix the measured violations: desktop .btn at 34-36px, .switch 38x22, 16px checkbox, JS buttons at 26px, .swatch, and .mod-foot specificity defeating the mobile 44px rule; tie the 44px tier to @media (pointer:coarse) as well as viewport width.
  - Any essential/spacing exception is documented per control instead of failing silently.
  - Acceptance: an extended static CSS test in mobile-dashboard tests simulates cascade order/specificity and scans inline styles; 200%-zoom shots show no clipped Arabic labels.

- [~] Focus appearance, non-obscured focus and forced-colors support: **Progress (1.0.49):** `:focus-visible` ring hardened (scroll-margin so sticky chrome cannot obscure it, recorder ring fixed) and a forced-colors block maps selected/pressed/checked/badges/focus to system colors; statically asserted in tests — a Windows High Contrast visual pass remains.
  - Enforcement follow-up to the same WCAG measurement item: remove the measured outline:none spots (.menu, #langSelect with soft shadow only, .recorder with tabindex=0 and an invisible focus change) behind the one 2px focus indicator; add scroll-padding so focused elements are never hidden under the fixed bars/mobile bar (WCAG 2.4.11); add @media (forced-colors:active) with Highlight for the focus indicator.
  - Acceptance: the prefs test is extended to focus-indicator contrast (>=3:1) on all 13 skins; a grep guard against uncompensated outline:none; a TalkBack/WHCM device check is listed explicitly (Node cannot verify these).

- [x] Vault section orphaned: #vault route falls back to Overview (missing POLL/nav/registration): **Fixed (1.0.49):** `vault: 0` in the POLL literal, `registerPage('vault', renderVault, 0)`, System-group nav item after Settings with `nav.vault` in en/ar/pt, BREADCRUMBS entry; hash-routing test in the mobile-dashboard suite. Backend was never broken — wiring only.
  - Fault (monitoring literal check + code verification, 15 December 2026): the served dashboard.html contains the vault view (`data-view="vault"`), `renderVault()` and a working reveal flow, and the backend works (the `mecheri-signing-master` entry was deposited and its restore verified) — but the section is unreachable: `route()` selects the tab with `tab = t in POLL ? t : 'overview'` (dashboard.html), the POLL literal lists 13 pages with no `vault`, no `registerPage('vault', ...)` call exists anywhere (registrations end at shares), and no sidebar element carries `data-tab="vault"` (nor a `nav.vault` i18n key in any catalogue). Opening `#vault` therefore always lands on Overview.
  - Fix (structural wiring only, no backend change): add `vault: 0` to the POLL literal (load-on-demand like settings/files, no polling); add `registerPage('vault', renderVault, 0)` alongside the other page registrations; add the sidebar nav item `<a href="#vault" data-tab="vault">` in the System group after Settings with a `nav.vault` label; add the `nav.vault` key to all three dashboard catalogues (en/ar/pt).
  - Acceptance: a hash-routing test in the dashboard suite (vm: `#vault` selects the vault tab, the vault section becomes visible, the nav link gets aria-current, and the page title/breadcrumb read Vault — while an unknown hash still falls back to Overview); the entries list renders a deposited entry (mock `vault/entries` fixture); the Reveal flow works end-to-end in the mock (reveal confirm, password held in memory only); i18n parity guard covers `nav.vault` in en/ar/pt; existing route/nav tests stay green.
  - Sequencing (research record, 15 December 2026): urgent small fix at the head of the next execution batch (escalated to the user; execution at the execution session's fix or by the user's branch order), ahead of wave-21 product items unless the execution station reorders with a stated reason. No code in the recording change.

## Requested 14 December 2026 — App phones/services interface: in-app working controls, card rebuild, app lock, per-service alerts, silent mode

Maintainer request (14 December 2026, recorded verbatim in `docs/NOTES.md` under 1.0.48):
improve the content of the phones/services interface in the Android app so it allows greater
control and a better presentation, with service start/stop, clear divisions and branching, and
realistic cluster control. This section complements the UI unification section above; it is
recorded for later implementation by the development agent and is not implemented by the
change that records it. First execution step: inventory the current app interface (screens,
cards, actions, redirects to the control panel, duplicated areas, and what each phone/cluster
really supports) so no new dead controls are built.

- [~] YourPhones app interface overhaul: richer content, greater control and better presentation in the Android app itself:
  - The phones/services surface becomes a working management surface, not a landing page that forwards elsewhere.
  - Keep existing routes, ids, tests and i18n keys working; extend them rather than inventing parallel entry points.
- [~] Every visible element works in place — no control-panel redirect as the action:
  - An element shown in the app performs its task in the app, or states inline why it is unavailable on this phone/cluster.
  - Leaving the app for the control panel happens only from the explicit control-panel card/action.
- [~] Radical card rebuild so cards carry out the various tasks inside the app:
  - Rebuild the cards around tasks (service, phone/cluster and task cards) instead of bouncing the user between screens.
  - Each card shows real state and its actions where the task is presented, following the master page pattern above.
- [ ] A dedicated control-panel card:
  - One clear card provides the control-panel entry, alongside the rebuilt task cards — not as a substitute for them.
  - The card states plainly what it opens and on which phone/cluster it acts.
- [~] Clear divisions and clear branching (hierarchy) in the app interface: **Progress (1.0.49):** app module list is state-grouped (Running/Starting/Needs attention/Stopped, then categories) reusing `StateOrderCore`.
  - Separate phones, cluster, services, tasks and settings with one understandable hierarchy and section titles.
  - No flat pile of equivalent entry points; the same model as the grouped navigation above.
- [x] Remove duplication in the app interface:
  - Inventory the repeated screens, cards, buttons, status displays and entry points the maintainer reported.
  - Delete or merge each duplicate to a single source; guard the result so the duplicates do not return.
  - **Done (1.0.49):** full inventory compared every owned screen pair; the only proven duplicate
    (worst-daemon aggregate in AppsActivity) was folded into one `worstDaemon()` helper and the
    state-ranking now reuses the single `StateOrderCore` — remaining look-alikes carry different
    data/flows and are kept deliberately (documented in NOTES).
- [x] Service start/stop toggle switches:
  - Toggle controls start/stop services directly from the interface, with immediate state feedback.
  - A failed start/stop is reported on the card itself; no silent no-op and no forced page reload. **Shipped (1.0.49, verified):** per-service switch on every Services-widget row (aria-checked from
  live state, no optimistic flip, failure written into the row's own error span, protected services
  prompt once and retry with `X-Service-Password`), node-aware via `apiBase()` so cluster members'
  services toggle the same way; in-app Manage-sheet switches (wave 2) and per-member cluster
  toggles in the app (wave 5) complete the surface. Verified by node vm tests, the 150-check visual
  matrix and CI; a two-phone device round-trip remains as the device check.
- [~] Per-service password designation:
  - The user can designate which services require a password to be opened and/or controlled.
  - Protected actions ask once for that service; services not so designated stay one-tap. **Progress (1.0.49):** server designation store + hash + gated services endpoints and the in-app
  prompt shipped; dashboard-side designation UI remains.
- [x] App lock with password or PIN:
  - Optional lock prevents opening/using the app without the password or PIN.
  - Lock triggers (on background, idle timeout) are settings; provide a documented recovery path that never strands the phone.
- [ ] Per-service notifications/alerts:
  - Alerts are configured per service (which services notify, and for what), instead of one global behaviour.
  - Alert state is visible per service in the interface; the silent-mode item below can suppress them all.
- [~] Realistic cluster control over all phones in the cluster — show only what the cluster really supports: **Progress (1.0.49):** app member rows are honest status-only with the limitation labelled in strings; per-member capability catalog remains. **Progress (1.0.55):** cluster member connect/disconnect/degraded notifications shipped (`ClusterNotifyCore`, Item 16); REQ-20261220-004 cluster-wide device control (notifications/call log/messages/guarded calls and SMS) is in progress in the sandbox and is **not** part of 1.0.55.
  - Controls adapt to each phone's real capability (online, privilege tier, supported actions).
  - Unsupported actions are hidden or disabled with the reason shown; nothing dead is rendered as if it worked.
  - Start/stop and the other supported controls work across all phones in the cluster where supported.
- [~] Silent mode: background execution without showing any notification:
  - Global silent mode runs all tasks in the background without showing notifications or popups.
  - Results stay visible in the app's own status/log surfaces; the few cases that must interrupt (security, failure needing action) are defined explicitly.
- [~] Extended Arabic localization of the phones/services interface:
  - Complete Arabic strings for the rebuilt/new surfaces, with correct RTL layout.
  - Arabic labels for toggles, per-service alerts/passwords, app lock and cluster states, kept at parity with English in the i18n tests.

- [x] Live call state in the cluster (CLUSTERCALL-R1, REQ-20261222-044): each phone reports only
  `idle`/`ringing`/`offhook`/`unknown` (never a number, a contact or call content); the device
  cards and `ClusterActivity` show an "In a call" / "Ringing" text badge in en/ar/pt-BR.
  Device check: a real call between two paired phones.

- [x] Realistic cluster device cards with a per-device appearance editor (DEVICEUI-R1, REQ-20261222-046):
  a phone-shaped avatar with the device's icon/accent/state ring, its name, model, Android version and
  state/self/nearby/leader/call badges; quick actions grouped Open / Control / Phone; and a local editor
  for icon, accent, density and visible facts (saved per device id in this browser, never in the phone's
  real data). `ClusterActivity` rows carry the phone icon and the Android version.
  Device check: the card and editor on the phone in EN/AR/PT.

- [x] Grant camera and microphone access from the control panel (PERMWEB-R1, REQ-20261222-047):
  the IPCam and Desktop webcam pages show the live camera/microphone state from
  `GET phone/permissions` and a Grant action through `POST phone/permissions/request` (Android
  shows its own prompt on the phone; the page shows the pending state and a Check again
  action), plus a state badge and a Grant label in the Permissions matrix. Never granted
  automatically. Device check: allow the prompt on the phone and watch the page flip to Granted.

- [x] Devices & printers inventory with ESC/POS printing (PRINT-R1, REQ-20261222-048):
  pure `PrinterCore` (address/MAC validation, private-LAN-only hosts, discovery merge, bounded
  ESC/POS builder) with JVM tests; `Printers` probes private /24 hosts on 9100/631/515 with short
  timeouts, lists bonded Bluetooth devices and USB devices with Android permission requests; the
  Devices page card adds/discovers/tests/prints/removes printers and prints a text file. USB
  printing is deliberately not claimed, and real printer output stays NOT VERIFIED. **25 December 2026 picker polish:** Discover now renders real candidate cards from the existing `POST /api/printers/discover` route (kind badge, mono address:port, status, Saved/Candidate tags, Add printer action via existing add route) with loading, empty and error+retry states, EN/AR/PT-BR keys and no new endpoint; guarded by `tests/printer-picker.test.cjs`.

- [x] One-time approval for calls and messages (APPROVE-R1, REQ-20261222-049): `sensitiveApproval`
  (`ask` default / `approved`) is persisted, exposed in `/api/settings` and editable in Settings →
  Server; `ApprovalCore` decides per action kind and the direct path keeps every permission,
  placement and rate check and audits the result. `ApprovalCoreTest` + `tests/approval.test.cjs`.
  Device check: place a call and send an SMS in both modes.

- [x] Readable Messages with full capabilities (SMSUX-R1, REQ-20261222-050): full-content tier by
  default (remembered), translated OTP/metadata privacy modes, a conversation drill-down with
  every field and bilingual text direction, read/unread, export, guarded reply, and
  message/conversation deletion with the honest default-SMS-app limit (the system copy is never
  claimed deleted); bounded local overrides and audited routes. `SmsCoreTest` op matrix +
  `tests/sms-ux.test.cjs`. Device check: delete with and without being the default SMS app.

- [ ] Silent mode via notification channels (per-service importance):
  - Map per-service alerts to Android notification channels with per-service importance; silent mode suppresses all channels while status remains visible in the app's own surfaces (no notification is shown, per the maintainer's silent-mode requirement).
  - Request `POST_NOTIFICATIONS` only in context (permissions-tour alerts step, after the user sees the benefit), never cold at first launch; channel state is mirrored in the per-service alert settings.
  - Source: Android Developers — Notification runtime permission best practices (https://developer.android.com/develop/ui/compose/notifications/notification-permission).

- [~] Single service-control model (ServiceControlCore) for app, WebView and cluster: **Progress (1.0.49):** the pure decision core ships (`ServiceControlCore`: state/action/surface/tier parsers, fail-closed protection gate, transport choice, pending/revert/Undo feedback contract) with 20 JVM decision-table tests. Wave 8: wired server-side (`Dashboard.protectedServiceAction`, protection gate precedence unchanged) and in-app (`AppsActivity` switch dispatch + row state); Wave 10: cluster-member site wired (`ClusterActivity` dispatch + row state, mirror of the app site). Wave 11: MainActivity service-sheet restart now goes through the core (protected restarts fail closed instead of bypassing the password gate) and pending/settle feedback is wired in AppsActivity (row disabled in flight, Undo offered only for unprotected stops via the existing snackbar action, label reuses Start); card-face toggle and guarded control-panel exit remain under their sub-items.
  - One pure-Kotlin core decides the effective switch state and action from (user-disabled / app-off / daemon state / per-service password protection): direct startNow/stopNow where the process exists, the API path, whole-server restart only as a justified fallback with the reason shown, or unsupported with an inline reason — replacing the three divergent behaviours measured today (Restart-only rows in Main, Manage-sheet switches in Apps, Settings switches that restart the whole server).
  - The single service-row component (state / switch / password / alert) consumes this core in Main, Apps, Settings and the dashboard inspector; the duplicated protection-fetch logic in SettingsActivity/AppsActivity collapses into it, failing closed with a clear reason when protection memory has expired (never a silent disable).
  - Acceptance: ServiceControlCoreTest table over BACKOFF / daemon-absent / protected / protection-expired combinations; a guard that no screen re-derives switch state outside the core.
  - Completes the semantic side of "Every visible element works in place" and "Remove duplication" above; the five specialized UX agents of 15 December converged on this as the native-app keystone.

- [~] Service toggle on the app card face, one guarded control-panel exit (completes the tails above): **Progress (1.0.49):** inventory complete — no card-face switch or home-row switch exists today (switches live only in the Manage sheet; adding card switches is new layout work, deferred honestly); the guarded control-panel exit allowlist is untouched. MainActivity sheet restart now goes through the core with protected restarts failing closed (wave 11).
  - The Apps card face carries the service Start/Stop switch with live state and its own error text; the Manage sheet keeps logs/storage/danger only — operating a service never needs the second level.
  - Redirects to the web dashboard remain only from the single dedicated control-panel card (naming target phone/page) and working module Open actions; convert the redirect tiles and Trailing.External rows in Main/Settings/Apps that forward instead of working.
  - Acceptance: a guard test fails if DashboardActivity.open appears outside an allowlist (control-panel card + module Open); TalkBack and large-font check on the card faces in the visual matrix.

- [~] Material feedback contract for app toggles: pending, revert-on-failure, Undo: **Progress (1.0.49):** pending/settle wired in AppsActivity and the cluster-member site (row disabled in flight, revert honored on failure/cancel, Undo offered only for unprotected stops through the existing snackbar action — its label temporarily reuses the Start string pending a `common_undo` catalogue entry) and the MainActivity sheet (wave 11); confirmation-message unification across cluster/dashboard surfaces remains.
  - SwitchRow shows a pending state (disabled + in-progress text from strings) then settles or reverts with a long SnackBar carrying the reason; an optimistic flip alone is not feedback (measured: some paths revert on failure, others stay silent).
  - Reversible stops offer Undo within the SnackBar window (the SnackBar action support already exists); protected/destructive actions never offer Undo.
  - Cluster confirmations and DashboardActivity messages move onto the same design.confirm/snackbar pattern instead of platform AlertDialog/Toast one-offs.
  - Acceptance: JVM tests for the settle/revert/undo decisions in a pure core; device check that a failed protected start reverts the switch and leaves server state untouched.

- [x] NotifyPolicyCore: per-service alert policy and one silent decision for every notifier: policy core + wiring completed in waves 9–10 (see the completion item below); restart round-trip on a real phone remains a device check. **Progress (1.0.49):** the pure policy core ships (`NotifyPolicyCore`: per-service policy parser, category/channel/importance mapping, one silent decision with in-app visibility preserved) with 16 JVM tests. Wave 8: both notifiers now consult the one decision (silent gates replaced, behavior-preserving with no policies configured; per-service channels created); Wave 10: the editor card and durable store writing shipped and every notifier is gated behind the one decision (see the completion item below, closed).
  - A pure core maps service -> events/severity/notification-channel importance, edited from the Manage sheet and the per-service row (bell/switch on the row itself); builds on "Per-service notifications/alerts", "Silent mode" and "Silent mode via notification channels" above.
  - One silent decision is consulted by every notify() path (server, cluster, power, camera, updates) except an explicit critical list that stays visible in the in-app log instead of interrupting; a grep-audit guard proves no notifier bypasses the policy, and the cold first-launch POST_NOTIFICATIONS request is removed (asked in context only).
  - Acceptance: NotifyPolicyCoreTest over the service x silent x critical matrix; silencing one service leaves other services' alerts intact; global silent keeps state visible in-app with zero notifications shown.

- [ ] Capability-gated cluster actions from the per-member capability catalog:
  - Completes the remaining tail of "Realistic cluster control" above: one per-member capability catalog (online, privilege tier, supported actions, built on phone/capabilities) feeds both dashboard member cards and app member rows, for every member — not only self (measured today: the app is self-only while the dashboard offers actions on any member, even offline ones, with no per-member capability matrix).
  - An action renders enabled only when the member is online and the capability is available; otherwise it is hidden or disabled with the inline reason (offline / needs Shizuku-root / unsupported). Elevated actions (e.g. reboot) never appear available without verified capability.
  - Remote actions the catalog marks supported also work from the app (via /api/nodes/<id>/cluster/exec) under the same audit logging; anything unsupported states the limitation in the row.
  - Acceptance: dashboard-mock fixtures for an offline and an elevated member show no enabled Run and visible reasons; every remote exec is audit-logged.

- [ ] App lock completion: password-or-PIN choice with a never-stranding recovery:
  - Measured on the current tree the shipped lock is PIN-only (AppLock.kt / LockActivity: PIN hashing and backoff, no password mode), although "App lock with password or PIN" above is marked done: add the choice at activation (numeric PIN or password, same PBKDF2 hashing, the input mode swaps in LockActivity), keeping idle/background timeouts and the optional biometric.
  - A one-time recovery code shown once at activation, stored hashed and documented in the activation sheet — a forgotten PIN/password can never strand the phone (the recovery path the done item above already requires).
  - Acceptance: AppLockCoreTest for verify/backoff/recovery in both modes; manual check that the lock screen never exposes content (FLAG_SECURE) in either mode.

- [x] NotifyPolicyCore completion: policy editor, store writing, and gating every notifier: editor card in dashboard Settings (per-service All/Errors/Never via `PUT /api/notify-policies`, edge-validated), durable store writing via `Notify.setServicePolicy` (ALL removes the entry), and every shade notifier gated (Notify, UpdateNotifications, Cluster, Power, CameraService, Updater, ShizukuBridge, DockLauncher, AutomationCore) behind `Notify.decideFor` with a grep-guard test (`tests/notify-guard.test.cjs`) against ungated posts; foreground-service notifications remain ungated by Android design.
  - Completes "NotifyPolicyCore: per-service alert policy and one silent decision for every notifier" above (pure core ships; both main notifiers consult the one decision since wave 8): add the policy editor UI (Manage sheet + per-service row bell/switch) and writing the policy store, so user-set per-service events/severity/channel importance persist and take effect — today policies can be parsed and consulted but not edited or saved from the interface.
  - Gate the remaining notifiers (cluster, power, camera — measured on the wave-8 tree: NotifyPolicyCore is consulted only in Notify.kt and UpdateNotifications.kt) behind the same one silent decision, with the explicit critical list staying visible in the in-app log instead of interrupting; add the grep-audit guard that no notify() path bypasses the policy.
  - Acceptance: NotifyPolicyCoreTest extended over the service x silent x critical matrix for the newly gated notifiers; silencing one service leaves other services (including cluster/power/camera events) intact; global silent shows zero notifications while in-app log/status keeps updating; editor round-trip (set -> restart -> policy intact) covered by JVM/Node tests as applicable.
  - Sequencing (research proposal, 15 December 2026, after wave 9): finishing this started [~] item outranks the remaining ServiceControlCore cluster-member site and the Accounts cluster replication, which queue next in that order unless the execution station reorders with a stated reason (Accounts cluster tier stays 1.2 scope); heavy verification runs only in GitHub CI.

- [~] Mirror the notify-policy editor in the Android app (Manage sheet + service row): **Progress (1.0.49):** the Manage sheet now carries a per-service policy picker (All/Errors only/Never, TalkBack-labelled, pending during save) over the same GET/PUT `/api/notify-policies` store as the dashboard editor — no second store — with en/ar/pt strings — both entry points: the Manage-sheet picker and the per-service bell row under each service switch (labelled for TalkBack, shows the effective policy); the on-device restart round-trip and TalkBack traversal remain device checks.
  - Follows the accepted deviation recorded in "NotifyPolicyCore completion" above: policies are edited today only via the dashboard Settings editor card (`PUT /api/notify-policies`). Mirror the same per-service All/Errors/Never editor in the app — on the service row (bell/switch) and in the Manage sheet — writing through the identical API and store (`Notify.setServicePolicy`), so dashboard and app edits are one dataset, never two stores.
  - Row state comes from the ServiceControlCore/NotifyPolicyCore decisions (no second policy logic in the UI layer); an app-made change takes effect on the next notify() decision without restart, and global silent stays visible in-app with zero shade notifications (the foreground-service exemption is unchanged by Android design).
  - Acceptance: app-path round-trip (set policy in the app -> `GET /api/notify-policies` reflects it -> survives restart), localized labels (en/ar/pt) with TalkBack names on the row control, the dashboard editor reflecting an app-made change, and the existing notify-guard test staying green.
  - Sequencing (research proposal, 15 December 2026, after wave 12): a small UX completion of a closed item's recorded deviation; queue it after wave 12 (parse-path shrink, polling coordinator, SPAKE2, p75 gate) and alongside the card-face batch unless the execution station reorders with a stated reason.

## Requested 14 December 2026 — Silent install & silent update as first-class transports

Silent self-update already exists on one tier: `Updater` hands the staged APK to
`ShizukuBridge.installApk` (streams to /data/local/tmp, `pm install -r -d`) when Shizuku
is granted; otherwise the stock installer prompt is used. Make silent delivery the
default wherever the phone's privileges allow it — and say plainly where Android forbids it.

- [~] Tier completion for app updates (extends Adaptive self-update):
  - Device Owner: silent PackageInstaller session commit.
  - Local ADB (paired): same `pm install -r` (and `-d` for rollback) over the loopback
    adbd connection from the local-ADB item; reconnects automatically after reboot when
    wireless debugging stays enabled.
  - Shizuku: keep the current silent path; surface the active tier and result on the
    update card and in the audit log.
  - Accessibility automation stays the documented opt-in last resort (Adaptive section).
  - Stock fallback: `REQUEST_INSTALL_PACKAGES` prompt, with UI text stating silent is
    unavailable until a tier above is granted (permissions-tour steps unlock it).
  - **Progress (1.0.49):** `UpdateTransportCore` selects the tier live (device-owner/self-installer →
    PackageInstaller, Shizuku → `pm install -r -d`); root/ADB/accessibility tiers fall back to the
    current path until their backends land; `json()` reports `transport` +
    audit line on install.
- [~] Generalized staged-APK install (dashboard + MCP):
  - One `install_apk` capability reusing the Shizuku/ADB backends above: staged files only
    (updates directory or user-picked via Files), signature policy enforced (Phone Server
    updates must match the maintainer signer; arbitrary APKs additionally need the `shell`
    scope and an explicit confirmation), version/downgrade rules per tier, disk-space
    guard, post-install version readback, previous APK retained in staging for rollback.
  - **Progress (1.0.49):** validation core (`validateStagedApk`: package/signer/path/downgrade rules)
    shipped with tests; `install()` already rejects wrong package/signer — a generalized arbitrary-
    path endpoint is not yet built, so no new surface was invented.
  - **Progress (MCP endpoint, 15 December 2026):** `install_apk` MCP tool shipped over the Shizuku
    bridge (`write` + `shell` scopes): shared-storage `.apk` paths only (`ShizukuShellCore`
    normalization, `/sdcard/` → `/storage/emulated/0/`), `mode=replace` reuses
    `ShizukuBridge.installApk`, `mode=fresh` reads the package from the APK archive and uninstalls
    it first through the allowlist validator. Companion `shizuku_shell` tool (same scopes) runs a
    strict allowlist only — `pm install/uninstall/path/list`, `am start/force-stop`, filtered
    `logcat -d`, `dumpsys package/activity`, `uiautomator dump`, `screencap -p` — with named
    refusals (`shell-metachar`, `command-not-allowlisted`, per-grammar reasons) since the bridge
    execs via `sh -c`; every call is audit-recorded by the MCP layer. JVM tests for every grammar
    and refusal plus the scope-matrix set. **Device check NOT VERIFIED:** first real use (install
    Sanad fresh via `install_apk`, run it, filtered `logcat -d`, `screencap`) remains to be done on
    the phone and is never claimed from CI. Dashboard-side staged picker + explicit confirmation UX
    still remain open under this item.
- [ ] Silent-by-default everywhere else:
  - Module installs/updates and runtime downloads already run unattended (Alpine scripts);
    formalize as a catalog contract: install/update scripts must never prompt, failures
    surface in Jobs/audit with snapshot rollback.
  - Cluster rolling silent updates (followers first, leader last, HA apps paused around
    their member's restart) apply to `install_apk` exactly as to self-update.
- [~] First-provisioning path (in the permissions tour): Device Owner enrollment
  (QR or `dpm set-device-owner`, with the factory-reset warning) OR local ADB pairing —
  either one-time step unlocks silent installs for every future release. **Progress (1.0.49):** guidance shipped — tour DEVICE_OWNER step (detection + guidance) and the
  app Settings "Unlock silent installs" sheet (exact dpm command, factory-reset warning, ADB
  alternative); enrollment automation remains.
- [~] Tests & drills: transport-selection tests including wrong-signer, wrong-path and
  downgrade-without-permit refusals; device drills per tier (silent update over the
  previous version, rollback after a failed self-check, refusal on a wrong-signer APK).

## Requested 14 December 2026 — Permissions tour: guided first-run & post-update privilege walkthrough

Permissions are requested ad-hoc today (notifications at launch, camera/audio/repeater in
features, storage and battery screens in settings), and a fresh install — or a reinstall
after the 1.0.13 package change / a backup restore — silently loses them all, so modules
fail mysteriously later. Add one guided tour that brings the phone to full capability in
dependency order, maximising auto-grants through whatever privilege tier is already held.

- [~] Tour engine (pure core + Android shell): **25 December 2026 permissions declarations fix:** manifest now declares `SYSTEM_ALERT_WINDOW` and `PhoneAccessibilityService` (+ `accessibility_service_config.xml`, BIND_ACCESSIBILITY_SERVICE, localized label/description, `canRetrieveWindowContent="false"`), so Phone Server appears in Android Draw-over-other-apps and Accessibility lists; PermissionAuditCore catalog 36 entries, PermissionCenter checks/opens both screens, PermissionCore shows one overlay row; guarded by `tests/permissions-declarations.test.cjs` (on-device grants remain owner action).
  - `PermissionsTourCore`: ordered steps with detection inputs (granted / missing /
    unsupported / skipped) -> next action; JVM tests for ordering, skip rules and
    version-delta selection.
  - Each step shows why it matters (one plain sentence, EN/AR/PT), opens the exact
    Android or OEM settings screen (existing intent/OEM-screen helpers), and re-detects
    on return (`onResume`) — a step is never marked done because a button was tapped.
  - **Progress (1.0.49):** dashboard shell shipped in Phone → Permissions (tour card from the live
    snapshot, skip/delta persistence, verification sweep, auto-grant confirm); the Android native
    shell and onResume re-detection remain.
  - Progress persists per step (done/skipped + tourVersion), resumable after reboot or
    process death, and re-runnable anytime from Settings.
- [~] Step order — unlockers first, then let the highest tier grant the rest:
  1. Notifications + battery-optimization exemption + OEM autostart/background screens
     (existing vivo flow in Phone control).
  2. All-files access (MANAGE_EXTERNAL_STORAGE) — unlocks Files roots and module binds.
  3. Shizuku: installed? running? granted to Phone Server? (guided start via wireless
     debugging; existing shizuku tools already report state).
  4. Local ADB pairing (see local-ADB item): enable Wireless debugging guidance, pairing
     code entry, one trust approval, verify with a shell test command.
  5. Auto-grant sweep: once Shizuku/ADB is live, grant the remainder silently
     (`pm grant` WRITE_SECURE_SETTINGS to self, appops fixes, deviceidle whitelist) —
     no further settings screens for those items.
  6. Accessibility service (optional; for the adaptive-update tier): declare the service,
     deep-link its settings with Android 13+ restricted-settings guidance, verify enabled
     by reading back Secure settings.
  7. Device Owner (optional, advanced): current-owner detection + provisioning guidance
     with an explicit factory-reset warning; never presented as a casual step.
  8. Embedded Tailscale login + DDNS prompt (links into the readiness rows), then the
     verification sweep below.
- [~] Triggers: first install; major updates that introduce new permissions (tourVersion
  bumps — delta tour shows only new or revoked items); after backup restore (permissions
  do not survive reinstall); manual reopen from Settings and from readiness red rows. **Progress (1.0.49):** first-visit highlight + reopen button in the dashboard Permissions pane;
  Android-side triggers (install/update/restore detection) remain.
- [~] Verification sweep at tour end: capability self-tests (write a test file in
  projects/, shell echo via the highest tier, dashboard reachable by tailnet name,
  cluster hello) producing the readiness report; failures name the exact missing step. **Progress (1.0.49):** dashboard sweep runs the plan via existing endpoints only (files PUT/DELETE,
  shell echo, status, cluster) and names the missing step; unknown checks render "not available yet".
- [~] Safety & honesty rules: skipped stays visibly skipped (never green); restricted
  permissions are guided, never faked; every auto-grant is audited (per-account once
  accounts land); the tour never requests a permission the current build does not use.
- [~] Tests & drills: tour-core unit tests (ordering, delta, skip, resume); intent
  fallback tests per OEM screen; device drills on OnePlus + vivo from factory-reset
  state and from restored backup, recorded in the ledger.

- [~] Permission priming inside the tour (rationale before the system dialog): **Progress (1.0.49):** the cold first-launch notification request is gone; a rationale sheet (benefit, silent-mode note, Not now/Continue, deferred per app version) now precedes the system dialog, shown only after the app-lock gate. Per-category channels added (`updates_progress` LOW beside the existing ids) with a channel-settings deep link. Wave 9: the dashboard tour's NOTIFICATIONS step now primes in place (benefit, detected state, change-later/silent notes) before its action; the Android sheet remains the app-side entry. Device dialog checks remain.
  - Each tour step primes first (what the permission does, why this phone needs it, current detected state) and only then triggers the system prompt from the user's own tap; no permission is requested cold at first launch.
  - The notification permission is asked late and in context, after the user has seen the benefit (tour/alerts step), with the system rationale shown when the platform requires it; denial keeps the step visibly skipped/blocked with a recovery path.
  - Source: Android Developers — Notification runtime permission best practices / wait until the user is familiar with the app (https://developer.android.com/develop/ui/compose/notifications/notification-permission).

- [~] **Permissions Center + Grant-All wizard (PERM-R1):** one honest matrix of every manifest permission and special access with its real state, EN/AR purpose, exact grant path, Android applicability, mandatory/optional split and OEM autostart guidance; a wizard that opens the exact screen per step and only reports green after a fresh Android check, ending with an honest still-missing list; dashboard + Android parity, audited requests, no silent SMS/call-log requests. **Progress (1.0.60):** `PermissionCore` matrix (reusing the `PermissionAuditCore` catalog), `PermissionCenter` live checks + settings intents, dashboard center/wizard/OEM UI, Android Settings sheet, EN/AR/PT-BR strings, mock parity and pure-core tests shipped; device drills for each runtime group and special screen remain.

## Requested 14 December 2026 — Adaptive self-update: highest-privilege transport wins

Today an update is downloaded and then waits for a human tap in the stock installer.
The update should instead use the best transport the phone's current privileges allow,
detected at check time, with the stock prompt only as the last fallback:

- [~] Privilege ladder (detected live, shown on the update card):
  device-owner > paired local ADB > Shizuku shell > accessibility (opt-in only) > stock.
  The chosen tier and the reason are recorded in the update history/audit. **Progress (1.0.49):** `UpdateTransportCore.selectTransport` + `transport` field in update JSON;
  dashboard update-card display and history/audit surfacing remain.
- [~] Download stage (all tiers): automatic on unmetered Wi-Fi (policy: metered only on
  opt-in, battery floor, quiet hours — reuse the replication scheduler's battery rules),
  resumable, SHA-256 and same-signer verification before staging (existing SHA256SUMS +
  maintainer key), disk-space guard, staged APK retained for rollback. **Progress (1.0.49):** `shouldDownloadNow` wired into `afterCheck` (metered opt-in pref,
  battery-saver/low-battery deferral, charging override); quiet-hours reuse remains.
- [~] Install transports by tier:
  - Device owner: silent PackageInstaller commit (device-admin component already exists).
  - Local ADB (paired, see Module storage access section): `pm install -r` over the
    loopback adbd connection; `pm install -d` also unlocks rollback, which stock
    Android otherwise blocks (Hard Android limits).
  - Shizuku: new allowlisted action (catalog pattern, never free-form paths) that installs
    only the staged, signature-verified APK from the updates directory.
  - Accessibility (explicit opt-in, default OFF): automates installer confirmations only
    when the user already granted the service manually. Documented limits: Android 13+
    restricted settings for sideloaded apps and OEM variance make this the fragile,
    last-resort tier — never presented as guaranteed.
  - Stock fallback: the current system-installer prompt.
  - **Progress (1.0.49):** device-owner/self-installer and Shizuku tiers have real backends routed;
    ADB/accessibility tiers fall back honestly (no fake silent claim in `json()`).
- [~] Cluster-coordinated rollout: never update all members at once — followers first,
  verify version + heartbeat, leader/HA owner last (pause HA-owned apps around their
  member's restart). The leader announces the window through the existing cluster
  channel; members outside the window defer silently. **Progress (1.0.49):** `POST /api/cluster/update-rollout` shipped (followers-first order, leader
  last, sequential with per-member version polling, audited); HA pause-around-restart remains.
- [~] Post-install verification & rollback: version readback + self-check (dashboard and
  cluster hello answer), crash-loop detection restores the staged previous APK through
  the same tier (`pm install -d` where permitted; otherwise re-ship the rollback build
  as a higher version, per Hard Android limits). **Progress (1.0.49):** previous staged APK retained (`update-prev.apk`) before download overwrite,
    `shouldRollback` decision + `rollbackStaged` through the same transport shipped with tests;
    crash-loop auto-trigger on boot remains.
- [~] User controls: channel (stable/beta), per-tier auto-install toggles, defer/snooze,
  update history in the audit log, notifications through the existing routines. **Progress (1.0.49):** channel + metered opt-in exist; per-tier auto-install toggles and
  defer/snooze UI remain.
- [~] Tests: transport-selection decision as pure core logic (tier detection inputs ->
  chosen transport, downgrade rules); staged-install safety tests (wrong signer, wrong
  path, downgrade without permit are refused); device drills per tier (stock prompt,
  Shizuku silent, ADB silent, rollback) recorded in the ledger.

- [ ] Constraint-aware update/download scheduling (WorkManager model, no new dependency):
  - Evaluate pure constraint predicates (unmetered network, battery-not-low, charging, idle) before downloads and updates; defer with the reason shown on the update card and retry with backoff when conditions clear.
  - Keep the decision in a pure core module (same model as WorkManager `Constraints`) so it is unit-tested without adding the AndroidX WorkManager dependency.
  - Source: Android Developers — WorkManager work constraints: unmetered network, battery and charging (https://developer.android.com/develop/background-work/background-tasks/persistent/getting-started/define-work).

## Requested 14 December 2026 — Module storage access: developer projects folder & copyable database folders

Today every module already gets direct read/write binds to the phone's storage volumes
(`StorageCore.moduleBinds` -> Alpine `-b` pairs; primary volume always at PHONE_MOUNT), and
the developer workspace is the home `projects/` folder bound at `/mnt/phoneserver/projects`
(legacy `/mnt/homedroid/projects` kept for one release), visible in the dashboard file
browser under Home. What is missing is exposure and least privilege:

- [~] Expose module data folders in the dashboard file browser: **Progress (1.0.49):** per-module data roots (`mod-<id>-<n>`) in FileBrowser with writes/raw-pack refused while the module runs (409 naming the dump alternative); Files UI copy/export affordances remain.
  - Each installed module lists its data folder(s) (e.g. `/var/lib/mariadb`,
    `/var/lib/postgresql/data` after the phoneserver rename migration) with
    Copy/Export (archive download) and Import/restore actions.
  - Safety by construction: raw folder copy is offered only while the module is stopped;
    while running, export goes through the module's own consistent dump (mysqldump /
    pg_dump / sqlite `.backup`) — a raw copy of live database files can corrupt them, and
    the UI must say so instead of offering a footgun.
  - Developer projects (home/projects) are browsable under Home in Files, so folders
    created by the agent can be browsed, renamed/moved and linked elsewhere from the
    panel without SSH.
- [~] Per-module storage grants (least privilege instead of binds-for-all): **Progress (1.0.49):** `StorageCore.Grant` model + catalog `storageGrant` parsing (default PHONE_RW preserves today's binds) + grant-filtered bind generation with tests; per-daemon Alpine enforcement and card display remain.
  - Module specs declare storage needs: `none` / `own-data` / `projects` / `phone-ro` /
    `phone-rw` (with explicit subpaths), shown on the module card.
  - `moduleBinds` then binds only granted volumes/paths (the all-files-access Android
    permission stays the outer gate); grant changes apply on next start and are audited.
  - Default for existing catalog modules: `own-data` + `projects` where they already use
    them; anything writing to shared storage today keeps working via its declared grant.
- [~] Database folders first-class (with the scheduled-backup engine above):
  - MariaDB/Postgres/SQLite data folders listed on the module card with Export (dump),
    Copy folder (stopped only), Restore, and automatic inclusion in scheduled backups;
    connection presets keep pointing at the same folder after a restore. **Progress (1.0.49):** folders are browsable/exportable roots with stopped-only writes; card
  Export/Copy/Restore actions remain.
- [~] Tests: bind generation per grant (pure StorageCore logic), Files roots include
  exported module data, copy-while-running refused with a dump offered instead;
  device checks: the agent creates a folder in projects -> visible in Files -> move it ->
  relink as projects root; MariaDB export dump restored onto a spare profile.

## Requested 14 December 2026 — Automatic service failover: stable service address, per-service data policies, scheduled backups

The pieces exist (stable `ha-<app>.<cluster>.home.arpa` lease with 30s TTL in
HaEndpointCore; SHA-256 chunk store with delta sync, snapshots, retention and battery-aware
scheduling in HaReplicationCore; stable per-service names in ServiceNamesCore). This request
completes the path: the address moves automatically with the lease, the data strategy is
chosen per service, and backups run on schedules.

**Canonical HA sequence (Review 14 consolidation, 15 December 2026):** membership/liveness ->
ownership/terms -> replication -> hot move -> stable endpoint -> scheduled backups. This section is
the canonical checklist; the HA items in "1.1 → 1.2", "High availability" and "Rebuilds" are its
execution detail and keep their own checkboxes.

- [~] Automatic address failover (finish the Stable HA endpoint item):
  - Publish the lease automatically: AdGuard rewrites + mDNS advertised by the current owner**Progress (1.0.49):** term/leader changes now republish service names immediately (`Ha.watch`
    snapshot compare → `ServiceNames.publish`); kill-owner device drill remains. Wave 7: placement now goes through `FailoverPolicyCore.decideOwner` every `Ha.watch` tick via the pure `HaWatchCore.resolve` mapping (behavior-preserving; per-service policy storage remains).
    only, and the unified ingress (section below) switches its upstream on lease term change
    (retry idempotent requests; no client reconfiguration, same name on LAN and tailnet).
    Failover time = heartbeat detection budget + short TTL, measured and shown on the
    service page (RTO) alongside last-sync age (RPO).
  - Optional advanced mode, documented not default: a per-service Tailscale node (own
    MagicDNS name/IP) whose state directory moves with the service between phones. Record
    the trade-offs: node-key migration and expiry handling, one tailscaled per service,
    console approvals — versus the logical-name approach above which needs none of that.
  - Per-service page: logical name, owner + term, replica health, data class, exposure
    (LAN / tailnet / ingress route), measured RTO/RPO, drain and manual failover actions.
- [~] Per-service HA policies (complete the hot-migration policy list):
  - `stateless`: no data sync, instant move. `config+data`: existing chunk delta sync.
    `database`: snapshot-standby first (consistent snapshot via per-module quiesce hooks,
    restore on the standby — the honest RPO for a two-phone cluster); native MariaDB/Postgres
    primary-replica only as an experiment with quorum/witness and term fencing (replica
    refuses writes from a stale owner, rewind/rebuild on rejoin). `media`: file delta +
    manifest as today. `manual`: never auto-move. **Progress (1.0.49):** `FailoverPolicyCore` shipped (parse + quorum fence + manual hold +
    anti-flap/healthiest ordering, unit-tested); consuming it inside `Ha.watch` is the remaining step.
  - Placement per service: preferred node order, minimum replicas, quorum requirement,
    anti-affinity, battery/network constraints (reuse the replication scheduler), and a
    maintenance drain that moves the service before a phone is taken offline.
  - Automated move sequence: fence+demote old owner (term advance) -> final delta sync ->
    quiesce+verify on the new owner -> start -> advertise endpoint; rollback window reuses
    snapshot pinning. RTO and RPO are measured and recorded to the failover timeline.
- [~] Load balancing where it fits:
  - Stateless services may run N replicas behind the ingress (least-connections /
    round-robin weighted by the keep-alive liveness table, ejection on failed health). **Progress (1.0.49):** generation shipped — `IngressCore` weighted round-robin pools;
    live ejection/health wiring remains with the ingress rollout.
  - Stateful services stay single-owner in v1 (documented loudly); read-only DB replicas
    are a later step behind the same ingress weights. No active-active stateful writes.
- [~] Scheduled backup engine (extends the 1.0.26 include-selection): **Progress (1.0.49):**
  leader scheduler check hourly, interval + scope-preset settings (`BackupScheduleCore` due/GFS
  retention 7d+4w+3m, unit-tested), timestamped files under `files/backups` with retention pruning;
  remaining: off-phone destinations (cluster peer/LAN/WebDAV/S3), chunk-store dedupe, restore drills.
  - Profiles on the leader scheduler: daily / weekly / monthly (and custom cron), scope
    presets (full server / modules+data / settings only / per-module partial), GFS-style
    retention (e.g. 7 daily + 4 weekly + 3 monthly) over the same chunk store replication
    already uses (dedupe for free).
  - Destinations: a second cluster phone over the replication channel, LAN share, and
    WebDAV/S3-compatible endpoints; encryption at rest reuses the chunk-store AES-GCM.
  - Verification: manifest + hash check on create, periodic restore drill into a sandbox
    profile, and failure notifications through the existing notification routines.
- [~] Tests & drills: policy/placement decision tests (pure core), endpoint publish/switch
  tests, backup schedule/retention tests; device drills: kill the owner mid-service and
  watch the address move with data loss bounded by the measured RPO, partition the cluster
  and prove no dual owner (fencing), restore a scheduled backup onto a spare profile.

- [~] Backup topology to 3-2-1-1-0: one off-phone immutable copy + zero-error restore verification: **Progress (1.0.49):** scheduled backups are sealed (SHA-256 sidecar + read-only), copied to one online cluster peer over the mTLS channel with a hash-verified round-trip, and pruned by GFS retention (`backupPeerCopy` pref, default on); restore-drill error counting remains.
  - Extends the scheduled-backup item (GFS rotation + restore drill already recorded): keep at least one copy off the phone (second cluster phone or an exported file on other media), retention-locked/read-only until expiry so a compromised phone cannot rewrite history.
  - Every restore drill records verified/error counts (in audit and metrics); a drill with any recovery error fails visibly instead of passing silently.
  - Source: CISA — Back Up Business Data, the 3-2-1 rule (https://www.cisa.gov/audiences/small-and-medium-businesses/secure-your-business/back-up-business-data), extended by the immutable/air-gapped copy and zero-error verification of 3-2-1-1-0 (https://www.veeam.com/blog/321-backup-rule.html).

- [~] Cloud backup targets: scheduled encrypted off-phone copies (Drive, WebDAV/S3/MinIO): **Progress (1.0.49):** pure `CloudBackupCore` ships — target model/validation, manifest verdicts, retention planner that NEVER deletes the last complete verified copy (incomplete/corrupt objects quarantined), AES-256-GCM sealing with PBKDF2-600k user passphrase and target-bound AAD (Python-pinned vectors), resumable chunk merge, health verdicts. Wave 17: WebDAV transport shipped (`WebDavCloudClient` + sync leg in scheduled-backup finish: seal→upload→verify→retention deletes, SecretStore credentials, best-effort thread). Drive/S3 clients, chunked resume transport and the sandbox restore drill remain.
  - Completes the "off-phone destinations" remaining tail of "Scheduled backup engine" above (local sealed GFS backups and the cluster-peer copy from "Backup topology to 3-2-1-1-0" already ship): sealed scheduled backups — Forgejo/Gitea databases and repositories plus config files within the existing scope presets — upload to cloud destinations behind one rclone-style provider abstraction (pure core remote config per destination: Drive / WebDAV / S3 / MinIO, endpoint or bucket, schedule, retention generations), Google Drive first (OAuth token only in SecretStore, never logged), then WebDAV/S3/MinIO endpoints. A cloud copy is never the only copy: destination failure never loses the local sealed backup.
  - End-to-end encryption with the user's key: objects are encrypted before upload with the chunk-store AES-GCM under a key derived from a user-held secret that never leaves the device (the cloud stores ciphertext and manifest hashes only); each generation's manifest records its key version, a wrong key or tampered object fails restore closed with the named error, and rotating the key re-encrypts new generations only.
  - Retention, integrity and restore drill: per-destination GFS/keep-N retention prunes expired generations only and never the last good copy; a SHA-256 manifest per generation is verified on upload and on drill; the scheduled restore drill downloads the latest cloud generation to staging, decrypts it, checksum-verifies every object, and trial-restores databases/repositories/configs into a sandbox profile (never overwriting live data), recording verified/error counts per the 3-2-1-1-0 item — any recovery error fails the drill visibly.
  - Scheduling, log and failure detection: uploads ride the leader scheduler (respecting power/network constraints when the constraint-aware scheduling item lands) with backoff retries; every attempt lands in the audit log, and per-destination health (last success/failure and error class — auth-expired / unreachable / quota / checksum-mismatch) is shown on the dashboard backup card and routed through the existing notification routines, never a silent skip.
  - Acceptance: JVM core tests for encryption round-trip and tamper rejection, retention pruning that can never remove the last good generation, manifest mismatch detection, and provider-secret redaction in logs/audit; dashboard vm/mock states for ok / auth-expired / quota / checksum-failed destinations; a sandbox restore-drill test in the mock harness; heavy verification only in GitHub CI. Device check listed explicitly: a real Google Drive round-trip (and one WebDAV or S3 endpoint) plus a drill restore onto a spare profile/second phone — never claimed from CI or remotely.
  - Sequencing (research record, 15 December 2026, at the maintainer's request via the monitoring session): recorded now, executed in a later batch after wave 15 and the 1.1 platform priorities under the freeze rule (95 items in progress), unless the maintainer reprioritizes; completing this started backup line outranks new 1.2 starts.

- [ ] Cloud Drive transport: OAuth destinations with resumable sealed uploads:
  - Completes "Cloud backup targets" above (pure CloudBackupCore and the WebDAV transport shipped in waves 16-17 — seal -> upload -> verify -> retention deletes with SecretStore credentials; the Wave 19: the sandbox restore drill shipped (`CloudRestoreDrill` — seal→fake-store→fetch→open→hash-verify with a named verdict taxonomy, 12 JVM tests incl. retention-protects-drilled-copy). Next: add Google Drive as the next destination type behind the same target model, sealing, manifest and retention core — on-device OAuth consent (device flow), access/refresh tokens only in SecretStore and never logged or exported, and the connected account shown masked on the dashboard destination card. S3/MinIO client follows Drive under the same core (endpoint/bucket/prefix, keys in SecretStore), unless the execution station reorders providers with a stated reason.
  - Transport semantics identical to WebDAV's: chunked/resumable uploads (Drive resumable sessions; S3 multipart) with backoff and early-cancel safety, server-side manifest verification after upload before any retention delete, and per-destination health verdicts (auth-expired / quota / unreachable / checksum-mismatch) audit-logged and shown on the destination card — never a silent skip, and a failed destination never deletes the last good copy locally or remotely. The core's plain-http loopback-only rule for credentialed endpoints is unchanged.
  - Acceptance: CloudBackupCore JVM tests extended for Drive target validation, token-expiry verdict mapping, and the resumable-session state machine (protocol-determined vectors pinned where applicable); mock transport tests with fault injection (expired token mid-upload, quota exceeded, corrupt chunk -> named health verdict and no retention delete of the last good copy); dashboard destination-card states for Drive (connected / auth-expired / quota) including Arabic labels. Heavy verification only in GitHub CI. Device check listed explicitly: a real Google Drive round-trip (small generation seal -> upload -> verify -> sandbox drill restore) with the user's own account on a phone — never claimed from CI or remotely.
  - Sequencing (research proposal, 15 December 2026, after wave 18): the next provider slice of the cloud item, landing after the wave-18 restore drill proves the WebDAV path end-to-end; queue before the 1.2 Accounts cluster tier unless the execution station reorders with a stated reason. No code in the recording change.

## Requested 14 December 2026 — Unified ingress (Caddy first, nginx optional) and cluster keep-alive to the fastest live endpoint

Access today: Tailscale Serve/Funnel and the dashboard port publish each phone directly;
Domains already generates Caddy reverse-proxy config for modules (`ps-domains.caddy`), and
the cluster heartbeat exists (`Ha.watch` -> POST `/cluster/heartbeat`, `Cluster.heartbeat`)
but candidates are tried in stored order over a fresh TLS connection per call
(`PeerHttp.request`, ClusterCore.kt:218) with no RTT memory. Two upgrades:

- [~] Unified ingress — Caddy first, nginx optional: **Progress (1.0.49):** `IngressCore` route registry + Caddy generation (byte-identical delegate) and nginx TCP-only snippets shipped with tests; live routing unification remains.
  - Extend the existing Caddy Domains routing into the single entrypoint per phone:
    Tailscale Serve 443 -> Caddy (loopback, high port) -> dashboard :8800, MCP, and module
    upstreams, generated from the MISSION-003 route registry with per-route exposure
    (loopback / tailnet / public DENY by default), rate limits, security headers, and an
    access log that feeds the live audit (MCP rework section above).
  - Health-aware upstreaming for module routes and `/api/nodes` proxy paths: active health
    checks, passive failure ejection, retry on idempotent GETs, and keep-alive connection
    pooling to upstreams instead of a fresh connect per request.
  - Nginx only as an optional Alpine module for stream/TCP cases Caddy does not cover
    (TCP passthrough with upstream groups, geo/IP filtering) — never in front of cluster
    mTLS :8801 (pinned fingerprints stay end-to-end), high ports only (Android cannot bind
    <1024 unprivileged), fronted by Tailscale Serve --tcp like AdGuard DoT today. The direct
    tailnet path stays available with the proxy module off; a proxy hop on a low-power
    phone must earn its keep.
- [ ] Cluster keep-alive to the fastest live endpoint:
  - Extend the heartbeat payload with per-candidate RTT samples and the sender's current
    addresses; the leader keeps a liveness table (lastSeen, RTT EWMA, consecutive misses,
    current best candidate) beside the lease terms it already exchanges.
  - Candidate scoring in `peerJson`/probe paths: healthy first, then lowest RTT EWMA
    (tailnet-direct preferred over relayed/LAN), sticky to the current candidate unless it
    fails or another is ~2x faster (anti-flap); persist the best candidate per peer
    (extends `state.seen`).
  - Connection reuse: pool `PeerHttp` TLS connections per (host, port, pin) — idle 60s,
    max 2 per peer, socket keep-alive on — returning fully-consumed sockets to the pool
    instead of a fresh handshake per call; heartbeats ride the pool.
  - Detection budget: heartbeat every 15s on the scheduler, suspect after 3 misses,
    offline at the existing failAfter window; expose the table via MCP `cluster_status`
    and on dashboard cluster cards (age / RTT / candidate in use).
  - Tests: pure LivenessCore logic (EWMA, scoring, stickiness, miss thresholds) in JVM
    tests; device check: drop a member's network and watch demotion, then recovery onto
    its fastest candidate.

- [~] Happy-Eyeballs-style staggered peer connection attempts (RFC 8305): **Progress (1.0.49):** `peerJson`/`peerStream` race candidates staggered 250 ms apart (best-EWMA first, first success cancels losers, winner cached via the existing liveness ordering); the pure stagger schedule is unit-tested without sockets (`ClusterStaggerTest`). Device timing on a live cluster remains unverified.
  - In cluster peer calls, start the attempt to the best-EWMA endpoint first and stagger the next candidate after a short delay (~250 ms, bounded by measured RTT) instead of strictly sequential failover; first success cancels the rest and caches the winner for minutes (already aligned with LivenessCore anti-flap).
  - Keep the stagger and cancellation logic in the pure LivenessCore so the timing policy is unit-testable without network or Android.
  - Source: RFC 8305 Happy Eyeballs Version 2 — staggered connection attempts, cancel losers on first success (https://www.rfc-editor.org/info/rfc8305/).

## Requested 14 December 2026 — MCP rework: per-account permissions, live audit, firewall presets, built-in local ADB

MCP grows from one dashboard password + scoped tokens into accounts: every caller is an
account, every token belongs to an account, and the dashboard shows a live, filterable
audit of everything every account does. Builds on — and stays gated by — the IR-005
token-safety work and the open loopback-trust security item (no widening of trust).

- [~] Accounts & permissions model (1.1): **Progress (1.0.49):** phone-local tier wired — accounts stored as PBKDF2 hashes (`Config.accountsJson`), `account:<name>:<password>` Bearer credentials authenticate on MCP with `AccountsCore.roleScopes` through the existing scope gate (existing tokens unchanged), and admin routes list/create/disable accounts behind the same dashboard gate as token management; Wave 11: dashboard account admin UI shipped (MCP Clients & tokens card: list/create/disable with mock parity); cluster replication and break-glass enrolment remain.
  - Two-tier accounts: phone-local accounts (this device only) and cluster accounts (one
    identity everywhere). Cluster accounts are created on the leader and replicated to all
    members as signed, per-record-versioned entries (passwords and tokens only as hashes):
    the same credentials then work on every member dashboard + MCP, and disabling an account
    on the leader propagates to all members. Local accounts stay valid when the cluster
    partitions, and every phone always keeps a local break-glass admin so no replication
    failure can lock the owner out. While partitioned, followers verify cluster credentials
    from the replicated cache read-only (no account creation or role changes until the
    leader/quorum returns). Members reject unsigned account records (pinned cluster
    fingerprints already exist for the cluster channel).
  - Every `ScopedToken` gains an owner account and a validity scope (this phone / whole
    cluster); dashboard sessions are per-account; the audit actor is account + token label
    + source phone for dashboard, MCP and cluster-exec calls alike.
  - Scope matrix v3 on top of the shipped v2 (read/write + group scopes): dedicated scopes
    `shell` (local ADB/Shizuku exec), `firewall`, `tailscale`, `cluster`, `device-admin`
    (lock/erase stay separately confirmed). Enforced identically at `tools/list`, at run
    time, and in dashboard page visibility; project tokens stay project-confined. Cluster tokens are honored on all members (still subject
      to each tool's local capabilities, e.g. `shell` only where ADB is paired on that phone); local tokens never leave their phone.
  - Account & token administration (admin only): create/disable/reset accounts, issue/
    revoke/expire/rotate tokens with owner, scopes, project and last-used shown; other
    accounts manage only their own tokens.
- [~] MCP interface rebuild — supports everything:
  - One rebuilt MCP page on the design system: endpoints, my tokens (filtered by account),
    the tool matrix for the current account, test console, pending approvals. Every
    dashboard capability either maps to a tool or is explicitly listed as UI-only.
  - Gap tools: `cluster_status` (full membersJson + probe/recover trigger, from IR-005),
    `firewall_status`/`firewall_rules`/`firewall_preset_apply`, `tailscale_status`,
    `readiness_report`, `audit_list`. Mutating tools follow the scope matrix above.
  - Live audit dashboard: SSE stream (poll fallback while visible) of audit events —
    time, account/token, client, via, tool, redacted arguments, result, duration — with
    filters (account/tool/result/risk), pause/resume and export. The same events are
    available to agents via `audit_stream`.
- [~] Firewall presets (under the MISSION-003 exposure policy — public DENY by default):
  - Preset catalog with simulate-before-apply (FirewallCore.simulate exists): LAN only
    (default), Tailnet only, Tailnet + LAN, Maintenance (temporary broad access with
    auto-expire), Lockdown (deny all but loopback and cluster).
  - Apply/rollback from the dashboard Firewall page and via MCP under the `firewall`
    scope; every apply is audited and reuses the IR-005 dead-man rollback pattern.
  - **Progress (1.0.49):** backend shipped — `FirewallPresetCore` (lockdown/home/tailnet-only/
    home-tailnet/custom compiling to existing rules, default-deny proven by tests),
    `GET /api/firewall/presets` + `POST /api/firewall/presets/apply` through the same
    durable save + self-lockout 409 + Caddy rollback, audited; dashboard picker and MCP
    tool remain. The Maintenance preset awaits an auto-expire design.
- [~] Built-in local ADB — direct grant once, then automatic: **Progress (1.0.49):** the pure model ships (`LocalAdbCore`: pairing state machine with bounded backoff, `_adb-tls-connect` candidate parsing, keypair metadata/fingerprint rules, exec-transport routing ROOT>LOCAL_ADB>SHIZUKU with capability gates, shell quoting) with 26 JVM tests; the Android shell shipped in wave 11 behind the transport-wrapper item below. Wave 12: the SPAKE2 PAKE core itself is implemented spec-faithfully (Edwards25519/BoringSSL parameters, Python-verified vectors) — the pairing-socket client and TLS-exporter path remain there.
  - First pairing on the device, once: the app generates its own RSA keypair (private key
    in app-private storage), the user enables Wireless debugging, enters the pairing code
    in Phone Server, and approves the trust dialog. No PC needed afterwards.
  - Auto-connect: discover the adbd wireless port on-device (mDNS `_adb-tls-connect`) and
    connect via 127.0.0.1 with the stored key on demand/at service start; execute shell as
    uid shell (pm grant WRITE_SECURE_SETTINGS to self, appops, force-stop/start, svc,
    input, settings). Complements Shizuku behind the same exec backend as ShizukuBridge.
  - Safety: enablement only from the device-local UI; MCP `adb_shell` gated by the separate
    `shell` scope (default off) with full audit audit, timeout and output caps; optional
    trusted-SSID list (configured on-device) limits auto-connect to known networks.
    Honest limits documented in-guide: first pairing is always on-device, shell uid is not
    root, and revoking USB-debugging authorizations destroys the trust.
- [ ] Tests & gates: scope-matrix tests (listing == runtime), account-migration test
  (existing tokens keep working under the initial admin), audit-stream test, firewall
  preset simulate/apply/rollback tests, ADB decision-logic tests (no live pairing in CI);
  device checks: pairing, reconnect after reboot, preset apply from a second phone.

- [x] SSE audit stream resumption via Last-Event-ID replay: server replays from `?after=` or the `Last-Event-ID` header with 15 s keep-alive comments; the dashboard now uses `EventSource` as the primary transport (native reconnect + replay) and falls back to the long-poll loop when EventSource is missing, closed or repeatedly failing. Guarded by mock/vm tests; live reconnect on a real phone remains a device check.
  - Give every audit event a monotonic id; on reconnect the client sends `Last-Event-ID` and the server replays the missed range from a retained buffer, or sends an explicit resync/snapshot event when the gap is no longer retained.
  - Heartbeat comment frames keep the stream alive through proxies and cluster paths; disconnect/replay/gap behaviour is tested in the dashboard-mock harness.
  - Source: MDN — Using server-sent events, automatic reconnection and Last-Event-ID (https://developer.mozilla.org/en-US/docs/Web/API/Server-sent_events/Using_server-sent_events).

- [~] Local ADB transport wrapper: SPAKE2 pairing, adbd TLS, PhoneControl wiring: **Progress (1.0.49):** the Android shell ships (`LocalAdbBridge`: keypair+self-signed cert in app-private storage per the ClusterIdentity precedent, NsdManager `_adb-tls-connect` discovery feeding the core, client-cert TLS to loopback, ADB CNXN-gated shell stream with timeout/output caps, default-off pref + trusted-SSID gating) and `PhoneControl` routes ROOT>LOCAL_ADB>SHIZUKU through it. Honest boundary (updated wave 13): the SPAKE2 PAKE core is implemented and vector-tested (wave 12), but wave 14 wired the pairing-socket client + exporter gating behind the same default-off pref (`ready()` still requires a completed pairing) and shell exit status is never claimed ok; both land together before any phone can pair (see the SPAKE2 completion item). Device pairing checks remain.
  - Completes "Built-in local ADB" above (the pure LocalAdbCore model ships — pairing state machine with bounded backoff, `_adb-tls-connect` candidate parsing, keypair metadata/fingerprint rules, ROOT>LOCAL_ADB>SHIZUKU exec routing): implement the Android shell behind those decisions only — SPAKE2 pairing with the on-device wireless-debugging code, stored-key adbd TLS connection via 127.0.0.1, and `_adb-tls-connect` discovery (NsdManager) — with no pairing/transport state logic duplicated in the shell.
  - Wire PhoneControl exec through the existing transport routing (shell-uid operations: pm grant, appops, force-stop/start, svc, input, settings) behind the same capability gates as Shizuku; MCP `adb_shell` stays behind the separate default-off `shell` scope with full audit logging, timeout and output caps, enablement only from the device-local UI, and the optional trusted-SSID list honored on auto-connect.
  - Acceptance: LocalAdbCore JVM tests extended for pairing-state/backoff/candidate/keypair edge cases through the wrapper's decision points; negative paths fail closed and audit-logged (wrong pairing code, revoked authorization, untrusted SSID, pairing timeout); compile + unit green in GitHub CI, with the first-pairing on-device check listed explicitly as a device check (CI cannot pair a real adbd — never claim it verified remotely).
  - Sequencing (research proposal, 15 December 2026, after wave 10): part of the 1.1 MCP platform priority in AGENTS.md; queue it after wave 10 (NotifyPolicyCore completion, ServiceControlCore cluster-member site, Merkle periodic export) and before the 1.2 cluster accounts tier, unless the execution station reorders with a stated reason.

- [~] SPAKE2 pairing completion: TLS exporter binding and ready() gating: **Progress (1.0.49):** pairing-socket client implemented over a manual SSLEngine TLS channel to `_adb-tls-pairing` candidates (core-validated), exporter via `SSLEngines.exportKeyingMaterial` (API 31+ gate, fail-closed below, label from core constants), PeerInfo exchange (SPKI-DER, device-unverified), and `ready()` = enabled × paired × exporter-available truth table (JVM-tested); `pairedAt` persists only after a successful exchange+GUID. First pairing against a real adbd (exporter NUL-label semantics, PeerInfo key format) remains an explicit device check — never claimed here.
  - Completes "Local ADB transport wrapper" above (bridge ships with ready() false by design; the pure SPAKE2 core now conforms to the adbd specification — Edwards25519/BoringSSL with pinned Python test vectors, HKDF salt corrected in wave 12): bind the SPAKE2 session to the adbd TLS session via the TLS exporter (authkey derivation exactly as adbd expects, per the pinned vectors in Spake2Core) and finish the pairing-socket client so an entered pairing code can actually pair against adbd's pairing port.
  - ready() becomes true only when every gate holds together: SPAKE2 pairing completed and the key stored, the TLS exporter established for that session, trusted-SSID satisfied when configured, and the bridge enabled from the device-local UI; every failure path stays fail-closed and audit-logged (wrong code, timeout, revoked authorization, exporter mismatch, untrusted SSID), and shell exit status is still never reported ok without a real exit.
  - Acceptance: JVM core tests for exporter derivation against the pinned vectors including mismatch rejection; bridge truth-table tests for ready() (unpaired / exporter-failed / untrusted-SSID / disabled all false); compile + unit green in GitHub CI with the first-pairing check on a real device listed explicitly as a device check (pairing cannot be verified in CI or remotely, and no behavior changes before it passes).
  - Sequencing (research proposal, 15 December 2026, after wave 13): the final transport tail of the 1.1 local-ADB item, landing after wave 13's pairing-socket client; queue it before the 1.2 Accounts cluster tier unless the execution station reorders with a stated reason.

- [~] Trusted universal MCP gateway: single phone CA with per-project mTLS client certificates: **Progress (1.0.49):** first slice shipped — on-device CA (EC keypair + self-signed cert, app-private, never exported), CSR enrollment with admin-chosen level (L0 read-only default / L1 operate / L2 restricted-edit, intersected with existing scopes), ≤30-day certs, registry-backed revocation with immediate effect, pure `verifyClientCert` verdicts (malformed/revoked/wrong-CA/expired) and a dormant cert-auth branch in MCP (fires only when a TLS listener terminates mTLS — none exists yet, so Bearer/account paths are byte-identical; gateway default OFF). Wave 21: the mTLS listener terminated (dedicated port 8446, full chain verify in the trust manager before HTTP, registry binding + level-ceiling re-intersection at auth, per-fingerprint/IP handshake rate limits, audited lifecycle) and the dashboard cert-admin card shipped (status/issue/revoke/enable with mock parity). CA rotation ceremony and SSE-over-cert remain.
  - Builds on the shipped MCP surface (no replacement of it): the McpCore tool catalog (status/services/logs/restart, modules/deployments, files, diagnostics/settings/jobs, audit log + verify, module actions, HA/cluster tools), project prompts and `phoneserver://` resources, the Bearer/scoped-token and account (`account:<name>:<password>`, PBKDF2) auth paths with the scope/disabled-tool matrix, the live audit stream + Merkle-chained audit log, fail-closed `adb_shell`, and the cluster mTLS identity precedent (`ClusterIdentity` device certificate + pinned fingerprints in ClusterCore). This item adds the one missing trust layer in front of that endpoint: a single trusted channel for projects/apps outside this phone.
  - Single endpoint, single phone CA: a CA keypair generated on the device (private key in app-private storage/SecretStore, never exported) issues short-lived client certificates (default validity <= 30 days) per project/session, with rotation overlap and a revocation list checked on every handshake (revoked = immediate refusal) and a documented CA-rotation procedure (reissue all under a named overlap window, never a silent trust swap). The CA profile requires mTLS chaining to this CA; there is no bearer-only downgrade on that profile. The existing loopback/dashboard Bearer and account tiers are unchanged.
  - Permission levels on the certificate profile (set by the phone admin at issuance, never self-upgraded by the client): L0 Analyze/read (default for every new certificate — state, check results, logs, structured faults, diagnostics), L1 Operate (start/stop/restart/redeploy within the existing scope matrix), L2 Restricted edit (config/settings/preset edits and repairs only within authorized bounds, destructive actions dry-run/confirm per existing patterns). The tool gate enforces certificate level ∩ account/scopes ∩ disabled-tool matrix.
  - Structured analysis contract (the cross-project standard owned by this item; consuming projects adapt on their own side per their rules): every analysis result carries a schema version and an envelope {project/app id, check or tool name, verdict, evidence refs (log tails, job ids), structured fault {code, severity, component, remediation hint}}. Expected consumer interfaces (Sanad copy first, AURES copy deferred behind its Phase 0.5/freeze rules): (a) client-side keypair + certificate enrollment and renewal before expiry, failing closed on revocation; (b) state/results/logs/faults published only through MCP tools/resources in this envelope — no direct database or log-file bypass around the gateway; (c) a declared requested level (default L0) with justification recorded at issuance; (d) handling of rotation/revocation signals. Binding first use cases: analyzing Sanad app logs/results when the Sanad side is available, and diagnosing Phone Server services (both already expressible through today's read tools, now behind certificate identity).
  - Audit and strict rejection: every operation through this gateway is audit-logged into the existing Merkle-chained audit (certificate subject/project, level, tool, redacted argument hash, decision, result, duration). No certificate, expired, revoked, wrong-CA/self-signed, insufficient level, or bearer-only attempt on the CA profile is refused loudly with the named reason in audit and metrics — no anonymous or public fallback, connection-attempt rate limiting per fingerprint/IP, and exposure only through the existing firewall-preset/tailnet/serve profiles with mTLS still mandatory.
  - Acceptance: JVM CA-core tests (issue/verify chain, expiry, revocation, rotation overlap, level-to-scope mapping incl. L0 denied operate/edit calls, wrong-CA rejection); dashboard cert-admin tests (issue per project/session defaulting to L0, immediate revoke effect, rotation, audit list showing allowed and denied operations with reasons); security negatives in the mock harness (no-cert, expired, revoked, bearer-only-on-CA-profile, and level-downgrade attempts all refused and audited); a consumer-contract fixture test rendering Sanad-shaped logs/faults and a Phone diagnosis sample in the envelope. Heavy verification only in GitHub CI. Device checks listed explicitly: an external client device holding an issued certificate analyzes Phone service logs and Sanad results when available, revocation takes effect within a minute, and rotation completes without client outage — never claimed from CI or remotely.
  - Sequencing (research proposal, 15 December 2026, at the maintainer's request via the monitoring session; classified a comprehensive cross-project idea): P1, part of the 1.1 MCP platform priority — queue after wave 17 and ahead of the hibernation direct-access wake (P2 efficiency) and the 1.2 Accounts cluster replication (whose trust model should reuse this CA), unless the execution station reorders with a stated reason. Consumer adaptations land in the Sanad/AURES repos under their own rules; this phone item owns the CA, levels, envelope schema versioning, and audit contract. No code in the recording change.

- [ ] Family Shield diagnostics via the trusted MCP gateway (consumer contract):
  - Consumer side of "Trusted universal MCP gateway" above (that item owns the CA, levels, envelope schema versions and audit contract — not repeated here): Phone-side tools/resources through which shield clients/agents publish and parents query structured diagnostics — per-member protection status, policy-sync verdicts, check results, redacted log tails, structured faults {code, severity, component, remediation hint} and why-blocked explanations (proposal section 13, Explainable Protection) — all in the versioned envelope. Binding first use cases remain Sanad logs/results when its side is available and Phone service diagnosis; AURES consumption stays deferred behind its Phase 0.5/freeze rules with the standard unchanged.
  - Role-scoped visibility enforced server-side at the gateway: father/admin sees family-wide state; mother/operator sees supervised members and pending approvals; child/viewer sees only their own status and requests (never sibling or parent data); technician sees only the delegated subset and loses all access at delegation expiry. Reads default to L0; operate/edit only per certificate level intersected with existing scopes (gateway item), and every query is audit-logged with certificate subject and level.
  - Acceptance: mock shield-client fixtures rendering envelope status/why-blocked answers in the dashboard (parent and child views); role-visibility matrix tests (child -> sibling data denied, technician -> undelegated denied, expired delegation denied, each audited with its named reason); contract fixture test for the envelope as consumed from a Sanad-shaped client sample. Device check listed explicitly: a real shield client (Sanad first when available) publishes through the gateway and a parent reads the why-blocked answer end-to-end — never claimed from CI.
  - Sequencing (research proposal, 15 December 2026): immediately after the trusted MCP gateway item lands (P1 chain), before the Hub hosting item's external clients depend on it; adaptations live in the Sanad/AURES repos under their own rules, this item owns only the Phone-side consumption surface. No code in the recording change.

## Requested 14 December 2026 — Remote-access resilience: clearing the Tailscale token must never strand a phone (IR-005)

Incident (vivo V2109, cluster member): the native Settings auth-key field was saved empty (`SettingsActivity.kt:441` assigns
  `key.value.trim()` unconditionally) -> `Tailscale.apply()` deletes the authkey file and runs `tailscale up --reset` without a key
  (`Tailscale.kt:69-71`) -> interactive login pending -> embedded node `phone-server-s` offline. The app stayed up on LAN only; the leader
  could not reach it via cluster :8801, embedded tailnet, or the official Tailscale app node, no DDNS or subnet route existed, and the owner
  was away from home with no recovery path. The dashboard API already has safe semantics (empty keeps the saved key, explicit `clearAuthKey`
  forgets it — `Dashboard.kt:1561-1563`); native settings does not. Full incident record to register as IR-005 under MISSION-001.

- [x] Token-field safety (1.0.48): shipped in fb1cf0f (TailscaleCore blank-means-keep, no --reset while Running; regression tests) —
  - Empty means unchanged on every surface (native settings, dashboard, MCP): align `editTailscale()` and `editTunnel()` with the dashboard
    semantics; clearing a secret requires a separate explicit action with double confirmation naming the consequence.
  - No `--reset` when no key and BackendState is Running: change hostname/routes/tags via `tailscale set` only; `up --reset` only on
    explicit re-login or the existing `logout()` path.
  - Dead-man rollback for network-fatal settings (token clear, Tailscale off, hostname/serve change): snapshot prior config, apply,
    auto-revert after 90s unless a fresh network connection confirms (reuse the BootWatchdog alarm pattern).
  - Regression tests: blank native field preserves the saved key; apply-without-key while Running never invokes `--reset` (extract the
    decision into testable core logic).
- [~] Rescue paths (1.1; under MISSION-003 exposure policy — tailnet only, public DENY by default; must not widen the loopback-trust surface
  already flagged in Security fixes): **Progress (1.0.49, backend):** last-known-good
  snapshot/restore (`POST /api/tailscale/restore-last-good`), 90s dead-man rollback with
  alarm + auto-confirm on Running, full MCP `cluster_status` (live membersJson + per-peer
  lastSeen age/last error), and dashboard/cluster socket rebind on interface change
  (incl. VPN/tun). Remaining: on-device proof of tun delivery + subnet approval state UI.
  - Reachable via the official Tailscale app node: the dashboard is wildcard-bound (`Http.kt:139`) yet does not answer on the official app
    tunnel IP (verified live). Explicitly accept/listen on the official tun interface addresses (redetected on change) for dashboard :8800
    and cluster :8801, with normal password/session auth (never loopback trust by source interface). Then a live official node always leaves
    a path to the dashboard even when the embedded node is logged out.
  - One-tap home subnet advertisement: prefill the existing `tailscaleRoutes` from the current Wi-Fi subnet, apply `--advertise-routes`,
    deep-link the admin-console approval, and show advertised/approved/in-use state in the Tailscale card.
  - Remote-access readiness on Settings -> Services & connections (1.0.8): rows for embedded node state + key expiry, official node, DDNS
    last update + resolution check, subnet route state, official-IP bind, vivo battery/autostart — red rows carry the fix action. First-run
    wizard warns when no off-LAN path exists and offers DuckDNS setup in one tap (`Ddns.kt` exists).
  - MCP `cluster_status` tool: full `membersJson` (candidate addresses, last connection errors, lastSeen age) and trigger probe/recover like
    the dashboard page; `ha_status` is a probe-less snapshot (`Ha.kt:104`) that hid this diagnosis for hours.
- [~] Diagnostics & prevention (1.1+): **Progress (1.0.49):** node-key watchdog fields in
  tailscale status (`keyExpiryDays`, `keyWarning` <7d, `authWarning`, `duplicateNodes` —
  pure `TailscaleCore` parsing, null-safe when the daemon omits fields); GuideCore
  "Locked out remotely" scenario and the restore button in the Tailscale card remain.
  **Progress (1.0.55):** in-app Diagnostics wired to live `GET /api/diagnostics` (`DiagnosticsCore` tones, `Dashboard.diagnosticsJson` live sections, mock/dashboard tests; b5d8132, a994837).
  - Node-key watchdog: periodic local status check; warn before key expiry (<7 days) and on auth rejection; warn when a stale duplicate node
    exists (phone-server-s / -s-2) with a console delete link.
  - Restore last-known-good Tailscale/network settings: automatic snapshot before every network apply + one-tap restore in the Tailscale card.
  - GuideCore scenario "Locked out remotely" (AR first): decision tree — official node online? dashboard via official IP? DDNS resolves
    home? subnet approved? — with dashboard self-tests that name the next step.

> Review (14 Dec, after tagging 1.0.47): this section was pushed at 10:09:53Z, one second after the
> `v1.0.47` tag (10:09:52Z) that builds the release, so the token-safety fix is **not** in 1.0.47.
> It is registered as IR-005 in the ledger with TASK-001-22 and targets 1.0.48.

## Requested 13 December 2026 — AdGuard root fix, unified UI, cluster Lite mode, phone storage bridge

- [x] Comprehensive AdGuard Home analysis and fix (1.0.45): Alpine edge moved to AdGuard Home v1.0.0, whose `clients/add` answers HTTP 400
  when another persistent client uses the same name/IP; `AdGuardClients.sync` now plans add/skip/update per peer
  (`AdGuardClientsCore.planClientActions` + JVM tests) and names are sanitized, never blank. Accept: the job log registers names with no
  HTTP 400 and `/control/clients` has one entry per device — needs a device check.
- [x] Unified card buttons (1.0.45): every module card uses one button grammar — `btn primary sm` for the single main action
  (Install/Open/Update), `btn ghost sm` for the rest, `btn ghost sm danger` for Remove — with a uniform 32 px height in `.mod-foot`
  (dashboard.html).
- [x] Sidebar hardening (1.0.45): nav icons are always 20 px and fully opaque, the active page tints its icon, and the sticky footer keeps a
  single border (dashboard.html CSS).
- [x] Cluster-wide Lite mode, invisible to the host (1.0.45): `EditionCore` (pure, tested) + `Config.editionMode` + runtime catalog filter
  `Apps.catalogFor` + `GET/POST /api/cluster/edition` + mTLS `POST /cluster/edition` applied to every paired phone (`Cluster.setEdition`); a
  card on the dashboard Cluster page and a Full/Lite segmented control in the app's new Control & cluster section (EN/AR/PT-BR). Lite only
  hides `edition: "full"` catalog apps — nothing installed is stopped, DNS and the dashboard keep running, so the host notices nothing.
  Accept: switch to Lite from one phone and every member's `/api/modules` hides the full-only apps — needs a device check on two phones.
- [x] Phone storage bridge for modules (1.0.45): with all-files access, Alpine binds the primary volume at `/mnt/phone` and each extra
  volume at `/mnt/phones/<name>` (`StorageCore.moduleBinds` + `Alpine`), so any module can create folders and files directly on the phone;
  `StorageCoreTest` covers the binds.
- [x] Control & cluster section in the app (1.0.45): Settings gains a **Control & cluster** group — Phone control, Cluster, and the
  cluster-wide Edition switch — with EN/AR/PT-BR strings.

## First priority — rename the `homedroid` folder everywhere (requested 12 December 2026)

`homedroid` is still a real folder in three places, not only a label: the Alpine bind mount
`/mnt/homedroid` (the whole developer workspace lives at `/mnt/homedroid/projects`), the media-stack
tools at `/usr/local/lib/homedroid`, and the module data folders `/var/lib/homedroid-*`. Because
Agent sessions, shell profiles, Caddy snippets, aliases and installed module data already point at
the old paths, this is a migration with a one-release compatibility shim, not a search-and-replace.

- [ ] Rename the folder to `phoneserver` in one release and keep every existing install working: bind `${paths.home.path}` at
  `/mnt/phoneserver` and the linked folder at `/mnt/phoneserver/projects/${AgentFolderCore.GUEST_NAME}` in `Alpine.kt`, and also bind the
  same host folder once at the legacy `/mnt/homedroid` (or create `/mnt/homedroid -> /mnt/phoneserver` in the rootfs) so sessions, aliases
  and scripts that hard-code the old path keep running; update the `Projects.kt` workdir to `/mnt/phoneserver/projects/$id`,
  `DatabaseDump.kt` to `/mnt/phoneserver/dbdump`, and any agent module `run` script to `cd /mnt/phoneserver/projects`. Move
  `/usr/local/lib/homedroid` (the ffmpeg shim and `media-stack`) to `/usr/local/lib/phoneserver` with a `mv` + symlink on upgrade and update
  `Alpine.kt` `FFMPEG_SHIM`/`MEDIA_STACK`, `apps.json`, `assets/media-stack.sh`, `tools/bench.py` and `tests/media-stack.test.cjs`. Migrate
  `/var/lib/homedroid-*` (gitea, forgejo, mosquitto, minio, navidrome, grafana, prometheus, ntfy, memos, radicale, gonic) to
  `/var/lib/phoneserver-*` with a one-time `mv` + symlink in each install script and a read-fallback in `apps.json`. Update the user-visible
  copy: any agent guide in `dashboard.html`/`dashboard-i18n.js` (EN/AR/PT-BR) and the `Homedroid Gitea`/`Homedroid Forgejo` `APP_NAME`
  and the `homedroid` Mosquitto/MinIO users, which become `phoneserver`. Drop the legacy binds/symlinks the following release. Accept when a
  fresh install shows no `homedroid` inside Alpine, an upgraded install keeps its agent workspace, module data and media stack, `grep -rI
  homedroid` (excluding the documented fallback) returns nothing user-visible, and `node --test tests/*.test.cjs` plus
  `AppsTest`/`media-stack.test.cjs` pass. (Canonical homedroid-removal checklist — deferred to 1.2
  per the Review 14 decision; the protected-identifier inventory is `docs/BRANDING.md`.)

## Security fixes — defensive audit of 12 December 2026

Read-only audit of this repo (Gitleaks 8.30.1 over 310 commits, OSV-Scanner 2.7.1, a token-pattern
regex, manual review) plus harmless live checks through the phone's MCP. No real secrets were found;
the findings below are what needs fixing. Each item names its evidence.

- [x] **Loopback must not bypass the dashboard password.** shipped in fb1cf0f (Request.internal flag; loopback socket no longer trusted) — `Dashboard.kt:161` (`localRequest`), `:152` (`sessionValid`) and `:763`
  (`authorized`) trust any socket from `127.0.0.1`; verified live that `GET /api/status` on loopback returns 200 with no credentials (also
  with a `Cf-Connecting-Ip` header), while the Tailscale address returns 401. Any app on the phone can reach the dashboard this way, and a
  Cloudflare tunnel whose ingress points at `127.0.0.1:8800` would expose it to the internet once enabled (currently off). Fix: give the
  in-app WebView its session cookie (`Dashboard.sessionForPhone`, `:1897`) and require it for loopback too, or use a dedicated loopback-only
  port guarded by a per-launch token; verify the tunnel ingress is the LAN/Tailscale IP, not `127.0.0.1`. Accept when loopback without a
  session returns 401 and the in-app dashboard still opens without a password.
- [x] **Project-scoped MCP tokens must actually be confined to their project.** `Projects.kt:26-31` (`dir()`) never checks the project
  folder's canonical path (a symlinked project escapes), `Projects.kt:100-122` (`search()`) follows symlinked directories via `walkTopDown`,
  `Mcp.kt:121-129` (`scopedResources`) reads `README.md` directly without `resolve()`, and `Projects.kt:124-135` (`run_command`) runs a
  shell whose cwd is the project but whose proot binds cover the whole home folder and storage (`Alpine.kt:45,69,395`), contradicting
  `docs/guides/mcp.md`. Fix: canonical-prefix check in `dir()`, per-file canonical checks in `search()`, route the scoped README through
  `projects.read`, and run scoped `run_command` with only the project bound (or refuse it). Add JVM tests for the symlink cases and update
  the guide. **1.0.47:** `Projects.dir()` rejects a project folder whose real path is outside its workspace, `search()` no longer descends
  or reads through a symlink, the scoped README goes through `Projects.read()`, and `ProjectsCoreTest` covers both escape shapes. Remaining:
  a scoped `run_command` still gets the wide proot bind. **Closed 15 December 2026:** scoped
  `run_command`/`git` now run confined (`Alpine.command(confined = true)` skips the home/storage
  binds; only the project folder is bound in — `Projects.exec(confined)`), and `docs/guides/mcp.md`
  documents the confinement.
- [x] `serde_json` is at 1.0.157 in `desktop/Cargo.lock` (1.0.154 → 1.0.157; checksum from the crates.io index), and the desktop `check` job
  runs `rustsec/audit-check` so a regression fails the build. Both RUSTSEC-2026-0649/0650 and -0659 are fixed at this release (confirmed
  through the OSV API).
- [x] **CI hardening.** `build.yml` trigger now includes `my-main` (fixed; green Build + Desktop runs recorded); remaining:
  pin every action by commit SHA instead of mutable tags; extend Dependabot beyond `github-actions`/`gradle` to `cargo` and `gomod`.
  **1.0.47:** `my-main` is now a `push` branch (the old trigger only listed the nonexistent `main`), and Dependabot groups both `gomod`
  manifests. `cargo` is deliberately not watched: its `windows`/`windows-core` graph makes the updater fail ("failed to select a version for
  `windows`") and floods PRs, so `desktop.yml` runs `cargo audit` instead and the lock is refreshed by hand. **Closed 15 December
  2026:** every action in all seven workflows is pinned by commit SHA with a `# vX` version comment
  (Dependabot updates the comments), including `verify-phase2.yml`'s previously pinned-but-old SHAs.
- [x] Go manifests and the build override are consistent and documented: `native/sshd/go.mod` pins `github.com/pkg/sftp` v1.13.13 (the
  release that fixes GO-2026-7077, verified through the OSV API), and `native/README.md` explains `go-security-deps.txt`, `patchdeps()` and
  the `go-jose/v3` backport so an OSV hit on the pins is understood rather than silenced.
- [x] Gitleaks runs in CI: a `secrets` job on every push and pull request with `.gitleaks.toml` (default rules, test fixtures and the
  minified vendor bundle allowlisted by path, everything else still fails). Verified locally with Gitleaks 8.30.1 over the current history:
  *no leaks found*.

- [x] Audit log signed checkpoints with inclusion/consistency proofs (Merkle upgrade): RFC 6962-style tree + HMAC-signed checkpoints shipped wave 9, off-phone export/anchoring wave 9–10 (see export item); closes with that item. Live-cluster peer delivery remains a device check.
  - Add periodic signed checkpoints over the AuditCore chain (tree size + head hash + time, signed with the device key) and export each checkpoint off-phone (cluster peer or backup manifest) so regenerating the tail after a checkpoint is detectable, not just editing one entry.
  - Extend `verify_audit_log` with logarithmic inclusion proofs (was entry X logged?) and consistency proofs (is this history an append-only extension of that checkpoint?), pure Kotlin in AuditCore.
  - Source: RFC 6962 Certificate Transparency — Signed Tree Heads and Merkle consistency proofs (https://www.rfc-editor.org/info/rfc6962/).

- [x] Audit checkpoint export off-phone and anchoring verification: export (manual + periodic on scheduled-backup completion, 20h/1000-entry staleness gate), local 50-cap anchor store, backup sidecar, named pure verdicts, and a dashboard anchors view with verdicts — all shipped; peer delivery on a live cluster remains a device check. **Progress (1.0.49):** signed checkpoints now export to a cluster peer (mTLS ingest route, store-first verify-if-comparable) and persist locally (50-cap anchor store), latest anchor rides beside each sealed scheduled backup as a sidecar, and `verifyAnchorAgainstLog`/`verifyAnchorInclusion` name rollback/tamper/inclusion verdicts in the pure core (9 JVM tests). Wave 10: periodic export on scheduled-backup completion (20h/1000-entry staleness gate) and the dashboard anchors view shipped with this item closed. Operator note: anchors are kept in a 50-cap local store and the latest anchor rides beside each sealed scheduled backup, so anchor retention follows the backup retention policy — prune or keep backups accordingly.
  - Completes "Audit log signed checkpoints with inclusion/consistency proofs (Merkle upgrade)" above: the Merkle tree, inclusion/consistency proofs and HMAC-signed checkpoints ship (1.0.49 progress), but off-phone export/anchoring remains — periodically export each signed checkpoint (tree size + head hash + time + signature) to a cluster peer and/or into the backup manifest, so history at or below a checkpoint cannot be regenerated undetected on the phone alone.
  - Verification against the anchor: extend the pure AuditCore verify path (JVM-tested) so a presented log is checked against an exported checkpoint — a consistency proof that it is an append-only extension of that checkpoint and an inclusion proof for a sampled entry; a rolled-back or regenerated tail, or a tampered head hash, fails verification with the checkpoint named in the error.
  - Acceptance: JVM tests for export/import round-trip, consistency accept, rollback-reject and tamper-reject, and inclusion hit/miss against an exported checkpoint; an operator note in the audit docs that exported checkpoints follow backup retention (never deleted together with the phone log).
  - Sequencing (research proposal, 15 December 2026, after wave 8): finishing this started security item outranks new starts under the freeze rule (89 items in progress); all heavy verification runs only in GitHub CI.

## 1.1 → 1.2 — control, real HA, navigation (requested 8 December 2026)

Plan and current-code gap table: [`PLAN-1.1.md`](PLAN-1.1.md). 1.1 ships the interface and control
work; 1.2 ships the HA engine. Every item below is `[ ]` until it is implemented and tested.

- [x] Write the grounded 1.1/1.2 plan from the current code (`docs/PLAN-1.1.md`): per-area gap table, navigation map, design system, Direct
  Share 2.0 protocol, phone-action capability matrix, HA terms/leases/quorum/witness/replication/hot migration, AI/MCP, Dock 2.0, unified
  guides, work breakdown, risks and the decisions still open (8 December 2026).
- [x] Rebuild Direct Share from zero in the dashboard design system: three-step wizard (select → connect → transfer), files **and** folders,
  QR plus 6-digit invite, nearby device, per-file progress/resume/retry, SHA-256 verification, an explicit one-time-link fallback when P2P
  fails, and a room/signal API with TTL, size and rate limits (1.1: integrated into dashboard at `#shares`, WebRTC data channel with binary
  framing, IndexedDB resume, chunk-level SHA-256, fallback download endpoint).
- [~] Complete Phone control into one centre covering Overview, Apps, Permissions, Device and Automation: device settings (Wi-Fi, data,
  Bluetooth, hotspot, brightness, rotation, volume, DND, timeout, lock), per-app permissions/notifications/cache/disable/uninstall, bulk
  actions, and an honest capability matrix that hides nothing and explains every disabled action (Shizuku / Device Owner / system deep
  link). (1.1: PhoneControl.kt with full API surface; Dashboard endpoints wired; Shizuku bridge extended; PhoneAdmin lock/wipe/password
  integrated; 1.1 also adds the pure `PhoneControlCore.kt` capability matrix, bulk/package guards and device clamping with JVM tests, the
  dashboard Capabilities/Device/Bulk/Apps panels in three languages and the phone-control mock. On-device Shizuku round-trip and Device
  Owner checks still to do. 1.0.27 adds plain fallbacks when Shizuku is absent: volume via AudioManager, DND via notification-policy access,
  brightness/rotation/timeout via "Modify system settings", and the Wi-Fi/data/Bluetooth/hotspot/airplane/location panels, with the matrix
  marking them available in plain mode. 1.0.29 adds the **root** mechanism: when `su` works the matrix shows `root` for
  force-stop/disable/settings and the other device actions, and a **Shell** tab (`POST /api/phone/shell`) runs any command as root or
  through Shizuku, reporting which one it used.
- [~] Real HA membership and failure detection: a signed `POST /cluster/heartbeat` exchanges lease terms between members, member liveness
  comes from the heartbeat/status probe timestamps, the fail-after window is configurable from 15 to 300 seconds on the cluster page, and
  the cluster protocol moved to 2 so a mixed-version cluster cannot promote on stale data (1.1: terms, liveness and fencing are wired end to
  end; the suspect/draining/maintenance display and round-trip time are still to do).
- [~] Real HA ownership: per-app term and lease, fencing so a stale owner cannot act, quorum of healthy members, and an explicit witness
  mode — 3 nodes automatic, 2 nodes manual or witness, never a silent claim of automatic failover (1.1: `HaLeaseCore` and 17 JVM tests cover
  quorum, term movement, witness grants and fencing; `Ha` now persists the term and owner per app, exchanges terms over `/cluster/heartbeat`
  before every decision, and only hands an app back to a returning primary once that phone reports the current term — the actual data copy
  before a handover is still to come).
- [~] HA replication engine: content-addressed chunk store and per-app manifest, resumable full snapshot then delta sync on a configurable
  interval, quiesce/resume/verify hooks in `apps.json`, retention and pinning, battery-aware scheduling, encryption at rest and mutual TLS
  in transit. 1.1 (merged): `HaReplicationCore.kt` gives a SHA-256 content-addressed chunk store with atomic writes and tamper rejection,
  AES-256-GCM at rest, v3 + legacy manifest parsing, delta diff/plan/apply with path-traversal guards and hash verification, resumable
  snapshots (torn-tail truncation), retention/pinning and a battery-aware interval policy; `HaEndpointCore.kt` adds the
  `ha-<app>.<cluster>.home.arpa` 30 s TTL lease with term no-regress rules; the cluster exposes mTLS `GET /cluster/ha/manifest|chunk` and
  `/api/ha/replication|replicate|pin|endpoint|reconnect`, and a follower pulls and applies on demand. 25 + 8 JVM tests. Still to do: the
  automatic follower pull loop and owner push, the mDNS/AdGuard DNS update on lease change, the dashboard reconnect button, one owned app
  per interval instead of a single global `lastSync`, and the `apps.json` quiesce/resume/verify hook entries.
- [~] Hot migration per app: the existing **Move** action already stops the source, streams its archive, restores it on the target and
  starts it there; moving an HA app now also hands the lease over (this phone becomes the primary, the term moves forward and every member
  is told), so the source cannot reclaim the app on its next watch (1.1). Still to do: live pre-sync and final delta, per-app quiesce/verify
  hooks, explicit policies (stateless, config+data, database snapshot, media path, manual), the rollback window and measured RTO/RPO.
- [~] Stable HA endpoint and reconnect: advertise the current owner (AdGuard/mDNS plus the tailnet name), update DNS/reverse proxy with the
  lease, short TTL, redirect hint and a dashboard reconnect action, so clients return to the primary once it is back and the data is
  refreshed. 1.1 (merged): `HaEndpointCore.kt`/`HaEndpoint.kt` give the stable `ha-<app>.<cluster>.home.arpa` lease with a 30 s TTL and term
  no-regress rules, `/api/ha/endpoint` and a reconnect action. Still to do: publish the lease through AdGuard/mDNS automatically and add the
  dashboard reconnect button.
- [~] HA UI and guides: the cluster page now shows the failover mode, the majority it needs, the per-app term and a visible warning while a
  majority is missing, and lets the user switch between automatic (three or more phones) and manual (two phones) and set the fail-after
  window; member health detail, RPO/RTO, snapshot size, Sync now / Migrate / Fail over / Test failover / Rollback / Maintenance and the
  guided stepper are still to do.
- [x] Sort services and modules by status so what runs is at the top (requested 11 December 2026: «اريد اضافة ترتيب حسب الحالة حتى يظهر
  services أو المودل المشغل في الاعلى») (1.0.36): one order in `StateOrderCore.kt` (running, starting, backoff/error, stopped, not
  installed) used by `GET /api/services`, `GET /api/modules` and the Overview services list; the Modules page groups **Running → Needs
  attention → Updates → Stopped** and offers **Sort: Status (running first) / Name / Category**. JVM test `StateOrderCoreTest` and dashboard
  test `tests/module-sort.test.cjs`. The native Apps list still groups by category — sorting it the same way is the next step.
- [x] Radical navigation rebuild: seven destinations (Home, Apps, Data, Network, Devices, AI, System) with nested tabs instead of 24 flat
  pages, one primary action per page, breadcrumbs, pinned and recent pages, a `Ctrl/⌘+K` command palette, a mobile bottom bar plus drawer,
  and redirects for every old hash (1.1: all 7 groups in sidebar, Terminal/SSH as tabs, command palette, breadcrumbs, recent pages in
  sidebar, mobile bottom bar, legacy hash redirects).
- [ ] Design system and identity: 4/8 px spacing, three radii, two elevations, one type scale and icon family, mandatory interaction states,
  Comfortable/Compact density, reduced motion and high contrast; six professional themes (Light, Dark, OLED, Midnight, Forest, Paper) plus
  high-contrast, `homedroid-*` ids kept as aliases, and the official Phone Server name with Mecheri Abdellatif credited as maintainer
  everywhere.
- [~] Burn-in protection for the always-on server screen (BURNIN-R1): the standby clock protects the panel by moving, dimming or both, with an interval, intensity and standby delay, visible in the app Settings and in the dashboard Phone control and persisted in `Config`. **Progress (1.0.60):** modes, interval and intensity are applied by the standby clock (`BurnIn` core + tests), the app Settings has the rows and the dashboard card has an accelerated live preview, EN/AR/PT-BR strings and mock parity; a real-phone visual check of each mode remains.

- [~] Notification Intelligence, built on the ntfy and Telegram settings routines already use instead of a second notification server: a
  severity-aware event catalogue (server online, job finished or failed, updates waiting, low battery, low storage, a stopped module), quiet
  hours that never silence critical alerts, per-event cooldowns, a test button, and a history with the result per channel. Shipped in 1.0.17
  with the dashboard card, `/api/notify` endpoints, JVM rules tests and a step-by-step ntfy/Telegram guide in three languages; 1.0.21 adds
  the `disk.low` and `module.down` events, per-event channel routing, and a **webhook** (`notify/settings` `webhook`, validated as http(s)
  and POSTed as a JSON event) and a **daily digest** (`notify/settings` `digest` as HH:mm: one summary a day of the last day's events,
  `NotifyCore.digestDue` tested). Still to do: the dashboard fields for routing, webhook and digest.

- [~] Alerts & notifications service on the phone: central signed alert inbox with routed delivery:
  - Builds on the shipped notification stack (no parallel system): NotifyCore (quiet hours, cooldowns, event enablement, daily digest due logic), NotifyPolicyCore (per-service All/Errors/Never policies persisted and consulted by every notifier, silent decision, per-service channel importance), Android notification channels, ntfy/Telegram/webhook transports, and the wave-10 policy editor card. Remaining gaps this item closes: the dashboard routing/webhook/digest fields are still incomplete (item above), and there is no central inbox for alerts originating outside this phone.
  - v1 ingest: `POST /api/alerts` authenticated (dashboard token/session or MCP token, behind the existing API auth gates) carrying a signed source from the allowlist {monitor, phone, sanad, aures, wasl, modem, ci} and fields {source, severity info|warning|critical, title, body, dedupKey}. External sources authenticate with HMAC-SHA256 over the canonical string `v1|source|timestamp|severity|dedupKey|sha256(title + "\n" + body)` (amended 15 December 2026 during implementation: hashing title+body binds both fields without separator-ambiguity) using a per-source secret held only in device SecretStore (provisioned/shown once from the dashboard, never in repo/logs; 5-minute timestamp window, replay rejected); locally authenticated dashboard/MCP posts may use source `phone` without the HMAC. Unknown source, bad signature, expired timestamp, unknown fields, oversize or secret-shaped payloads are rejected loudly and audit-logged.
  - **Progress (v1 implemented by proxy execution, 15 December 2026):** `AlertCore` (parse allowlist + secret-shape/size refusals, HMAC sign/verify with ±5 min window, routing decision composing NotifyPolicyCore's silent/policy gate literally before NotifyCore's enabled/min-severity/critical-bypasses-quiet/quiet/cooldown order, bounded prune 500/30d), `Alerts` service (signed `POST /api/alerts` bypassing the session gate like `/hooks/` with every attempt audit-logged, per-source secrets provisioned from the dashboard shown once, inbox list/ack/clear, delivery via `Notify.externalAlert` — policy service keyed by source — with per-channel results patched into the filed entry, cooldown repeats bump one entry instead of re-notifying), dashboard inbox card in the Notifications section (sources, test alert, ack/clear) with en/ar/pt keys + mock parity; the routing/webhook/digest settings fields were verified already round-tripping (load/save) and needed no rebuild. JVM `AlertCoreTest` + Node `tests/alerts.test.cjs`. **Device check NOT VERIFIED:** a real signed POST from an external source arriving as an Android notification on the OnePlus phone and as an ntfy delivery (plus quiet-hours info suppressed / critical passing, acked from the inbox) has not occurred yet and is never claimed from CI. Severity/source inbox filters remain a dashboard follow-up under this item.
  - Routing reuses NotifyPolicyCore/NotifyCore decisions literally: total silent suppresses every channel (the alert is still filed in the inbox as suppressed and audited, never sent); quiet hours suppress info while critical passes (warning follows the existing NotifyCore quiet semantics unchanged); cooldown is per dedupKey (repeats inside the window count as one notification, suppressed attempts counted); minimum-severity and per-event enablement settings apply as today. Delivery goes to the existing channels by severity/source — Android notification (per-service channels/importance), ntfy, Telegram, webhook JSON — each attempt audit-logged with its result, a failed channel never blocks the others.
  - Dashboard inbox: an alerts inbox card (newest first, severity/source filters, ack and clear actions) backed by a bounded store (cap 500 alerts, 30-day retention) recording source/severity/title/body/dedupKey/outcome/timestamps with no secret values; every ingest, decision, delivery, ack and clear is audit-logged. Complete the missing dashboard fields for routing (per-event/source routing), webhook URL and daily digest time, wired load/save round-trip to the existing notify/settings backend with current defaults preserved. Add a Test alert button (source=phone, severity=warning, unique dedupKey per tap).
  - Acceptance: JVM core tests (unauthorized/bad-signature/expired source rejected and audited; same dedupKey inside cooldown yields exactly one notification; silenced source stored-suppressed with no send; critical passes quiet hours while info is suppressed; warning follows existing quiet semantics); Node/vm tests (inbox render/ack/clear wiring, settings fields load/save round-trip, test-alert button posts the documented shape); full CI green literal verdict required. Device check listed explicitly: a real POST /api/alerts from an external source arrives as an Android notification on the OnePlus phone and as an ntfy delivery, is acked from the inbox, and a quiet-hours info alert is suppressed while a critical one passes — never claimed before it occurs.
  - Sequencing (research record, 15 December 2026, at the maintainer's request via monitoring): record now; design + implement v1 after the Aggregator P2 gate passes (its ingest/summary patterns are reused for alert metrics), without interrupting that gate; dashboard fields completion ships in the same batch. No code in the recording change.
- [~] AI and MCP control: provider presets and model discovery shipped in 1.0.17 — OpenAI, Gemini, OpenRouter, Groq, DeepSeek, Mistral, xAI,
  Together, Fireworks, Ollama, LM Studio and a custom OpenAI-compatible endpoint, each with a key link and `/models` discovery; multiple
  providers can be connected at once, the chat picker filters out models the user hides per provider, and sessions can be created, renamed,
  deleted and migrated from the old single chat (1.0.17). 1.0.18 adds the OmniRoute preset, an ordered routing chain per task (`default`,
  `chat`, `brief`, `coding`: requested model first, then the chain, then the single fallback), a usage/cost/latency view with optional
  per-provider prices in USD per million tokens (cost only appears for providers whose price the user set), and a model manager that lists
  downloads with Use and Delete. 1.0.18 also adds an MCP tool permission matrix, a tool test console that runs read-only tools, a per-client
  request limit and copy-ready configs for five clients; project tokens still narrow a client to one project's developer tools. **25 December 2026 (REQ-20261223-116):** app-facing provider/model lists are free-first — `AiModelsCore` pins the GAPGS `FREE_MODEL_ROUTES.md` order (14 adopted routes), Phone Server AI presets offer only free/free-tier/local providers (NVIDIA NIM and Token Harbor `:free`/`-free` routes first, paid OpenAI/DeepSeek/xAI/Together/Fireworks removed from the offered list), `/api/ai` models carry `free`/`paid` flags and sort local/free before paid, the chat picker/fallback/chain label paid models and never default to paid when a free model exists; OpenCode catalog marks paid providers, sorts free first and hides paid providers from the default setup list while saved paid providers remain manageable. Mock parity updated; tests `ai-models-prune.test.cjs` + `AiModelsCoreTest`. Paid model availability/strength claims for non-adopted routes remain NOT VERIFIED (free routes are the live-proven GAPGS list). **AIUX-R2 (25 December 2026):** the remaining JS-rendered AI copy is localized through the catalogue — off notice/turn-on, local status labels, install/update/from-file notices, engine line/threads, benchmark/logs/GPU hints, download progress/failure, and catalog recommended/download/added-by-you labels (46 keys in EN/AR/PT-BR), with `tests/ai-ux.test.cjs` guarding the calls and key parity. **25 December 2026:** added the optional `qwen35-4b-heretic` Q4_K_M entry (Apache-2.0, uncensored Qwen3.5-4B distill, not original DeepSeek; 2783449152 bytes, sha256 pinned) as opt-in only — never auto-recommended (`AiCore.advise`), download requires `confirm: true` (`AiCore.downloadGate`), dashboard badge + confirm dialog in EN/AR/PT-BR, mock parity; mmproj/vision not bundled (NOT VERIFIED); tests `ai-heretic.test.cjs` + `AiCoreTest`. Still to do:
  per-token tool scopes and a destructive-action confirmation policy.
- [~] Dock 2.0: Clock/Dashboard/Media/Photo modes, a tile library (weather, CPU/RAM/storage, updates, HA owner, cameras, now playing, quick
  actions, clock/battery/network, photo frame), 1×1/2×2/3×3 layouts with drag reorder and live preview, burn-in shift, dim schedule,
  face/proximity wake, RTL, and no network calls from the dock. 1.0.21 adds the pure `Dock20Core.kt` (modes, tile catalogue, layout/order
  normalisation, drag/drop maths, preview placement, burn-in serpentine, dim windows, wake source, RTL mirroring, the network-free
  invariant, JSON load/save) with 17 JVM tests and the `Dock2.kt` adapter. **1.0.33 adds what Dock 2.0 was missing in the live screen**: two
  new tiles — **AI model** (whether `ai-llama` answers, and which model) and **Updates** (modules + Phone Server from the last completed
  check, never a network call from the dock) — plus localised tile names and content in EN/AR/PT (the sheet's tile rows and the two new
  tiles) and a regression test for the tile behaviour. Still to do: the Clock/Dashboard/Media/Photo board with 1×1/2×2/3×3 drag reorder and
  live preview, and localising the rest of the sheet's prose.
- [ ] Unified guides and onboarding: one `GuideCore` JSON schema with why/requires/steps/action/check/troubleshoot, automatic step checks,
  saved progress, the same component in the dashboard and Android, a first-run wizard from zero to a configured server, and one guide source
  for the site.
- [~] Performance gates for the shell: ≤300 ms first paint on LAN, ≤100 ms view switch, ≤50 ms main-thread task, polling only while the tab
  is visible, virtualized long lists, lazy sections, and a 2 % APK growth budget. The dashboard page already gzips on the phone (251 KB on
  the wire for an 894 KB page, verified on the device); 1.0.21 extends gzip to every other text response (`HttpCompressionTest`). The first
  open is dominated by parsing the ~715 KB inline script in the WebView. Still to do: split that script or lazy-load sections, measure and
  enforce the gates, and virtualize the long lists.

- [x] New Phone Server icon from `docs/logo/phone-server-mark.svg` (a phone that serves a home: signal arcs, roof and two server units,
  green on dark): the adaptive launcher vector `ic_launcher_fg.xml`, a monochrome `ic_launcher_mono.xml` for Android 13 themed icons, the
  `launcher_bg` colour, the dashboard `/favicon.svg`, and `site/img/icon-192.png`, `icon-512.png`, `apple-touch-icon.png` and
  `favicon-32.png` (1.0.16; it replaces the earlier MA monogram so the app and the site share one mark).
- [~] Retake every GitHub/site capture from the current build: the dashboard pages were recaptured at 1440×900, the social card was
  regenerated with the Phone Server 1.0.16 copy and the new mark, and the site icons/social preview were replaced (1.0.16). Still to do: the
  Android phone screens and the Desktop app windows, which need a real device/desktop capture session (requested 8 December 2026).
- [x] IPCam media management: the gallery shows photo thumbnails with preview/download per capture and a **Delete** button on every item
  with a typed confirmation (`camera/delete` endpoint on the phone, the mock confirms removal, and `tests/camera-delete.test.cjs` covers it
  in en, ar and pt-BR). 1.0.21 adds selection checkboxes, a **Select all** / **Delete selected** toolbar with one confirmation, the used and
  free bytes from `GET /api/camera` (`storage.freeBytes`), and the empty-state copy (requested 8 December 2026).
- [ ] **Announce volume control**: the IPCam Announce form gains a volume control (slider/percentage 0–100% or discrete levels); default when unselected = current behaviour (no change). API accepts optional `volume` parameter with range validation (0–100), applied to media stream (AudioManager STREAM_MUSIC) before TTS playback via the same output device; after speech finishes the previous volume is restored (documented default) with option to keep at chosen level. Acceptance: dashboard Announce form includes volume control with i18n EN/AR/PT-BR from first change; API validates range, applies to STREAM_MUSIC, restores previous volume post-TTS; JVM/Node tests for parameter validation and volume restore logic; device check on physical phone (never claimed from simulation).
- [~] High availability only for the apps the user picks, never for everything: the cluster page already toggles HA per app; 1.1 adds a
  per-app replication policy (stateless, config+data, database, media path, manual) and per-app failover settings so nothing becomes highly
  available by default.
- [~] A professional HA cluster dashboard: member cards with heartbeat age, round-trip time, version and health, the quorum and witness
  state, per-app owner/term/sync/RPO, a live timeline of leases and failovers, one-click Sync/Migrate/Fail over/Rollback, and the cluster
  network tools (ping, traceroute, speed test, reachability) on the same page (requested 8 December 2026). 1.0.21 ships all of this on the
  cluster page: enhanced member cards, the quorum/witness/leader panel, per-app sync state and RPO, a live lease/failover timeline, a
  Rollback action, the network tools, the read-only `/api/ha` fields behind them (`Ha.kt`) and 9 new tests. Still to do: persisted
  static-witness config (it is shown as dynamic/none) and the real replication engine behind the numbers.
- [~] Phone Server Desktop is part of every release, not an afterthought: the dashboard and the site offer the desktop installer for the
  user's platform as an **offline download** for each published version, with SHA-256 checksums and the desktop version shown beside the
  phone version — Windows x86_64, Linux x86_64 and Linux aarch64 only; macOS is not built or offered for now (requested 8 December 2026;
  platform scope confirmed 10 December 2026). The README and the site already give a per-version desktop archive table with the shared
  `SHA256SUMS` and a `--version` check; still to do: the in-dashboard offline download button that picks the visitor's platform.
- [~] Keep serving with the screen off on vivo and other OEM skins (1.1): the watchdog now also arms a `setAndAllowWhileIdle` alarm that
  fires in Doze, `BootReceiver` answers the new `KEEPALIVE` broadcast and the service re-arms it on every start; Phone control has a **Keep
  the server running** card with Android's battery-exemption request and only the OEM screens the phone really resolves (vivo, MIUI,
  ColorOS, OnePlus, EMUI, Samsung), each delivered as a notification tap, in three languages. Still to verify on the vivo phone.
- [~] OmniRoute and OpenRouter provider presets with `/v1/models` discovery and a health check, so the user only pastes a base URL and key
  (1.1; the OpenRouter preset and `/models` discovery for all twelve presets shipped in 1.0.17, the OmniRoute preset shipped in 1.0.18, and
  1.0.21 adds `POST /api/ai/providers/<id>/health` — it probes `/models`, returns `ok`, latency in ms, the model count and the error, and is
  covered by the mock and an endpoint test; the dashboard button for it is still to add).

- [~] A complete, easy naming scheme for every service and component (1.1): `ServiceNamesCore` gives each installed module, each deployment
  and each camera, plus the phone's own tools, a stable `<name>.home.arpa` plus a URL, and the Domains page lists them with Copy and Open
  and a **Publish to AdGuard** button that writes one rewrite per address (Tailscale first) without overwriting names the user set by hand.
  1.0.21 publishes on a user-set interval from the Domains page (hourly by default, 0 turns the periodic pass off), republishes immediately
  when AdGuard Home is (re)started — so a delete and reinstall gets every name back without waiting — and names every camera. `GET
  /api/domains/services?check=1` flags a name whose port is not listening. Still to do: publish the check on the site's name list
  automatically.
- [~] AdGuard Home DHCP guidance and control: show the DHCP settings (range, gateway, DNS handed to clients), let the user enable it from
  the dashboard, and say plainly when the phone cannot bind the privileged port 67 without root, with the working alternative of keeping the
  router as DHCP and AdGuard as DNS (requested 8 December 2026; the DHCP server must actually answer before it is called working). 1.0.21
  adds the honest guidance to the AdGuard setup guide: DHCP must answer on UDP port 67, which Android forbids below 1024 without root, so
  the switch is left off on purpose; the guide gives the working router-DHCP + AdGuard-DNS alternative. Still to do (only on a rooted
  phone): a real DHCP server, which is what "working" would require.
- [~] LAN DNS forwarding on port 53 (router-DHCP clients must reach AdGuard): **Progress (1.0.49):** pure `DnsForwardCore` (DNS wire parse/validate, upstream chain with failover, per-IP rate bucket, bind-plan privilege matrix — Python-prototype vectors pinned in JVM tests) + `DnsForwardBridge` UDP/TCP listener shell (default-off prefs, honest `unavailable-unprivileged` status, never a silent high-port claim). Wave 16: dashboard endpoint wired (`GET status`, `POST enable/config` with server-side tier only, save-time chain validation incl. self-reference rejection, audited writes) + boot restore when enabled; Wave 17: dashboard settings pane (status/enable/config with honest unavailable copy) and mock parity shipped. The two-device LAN acceptance check remains.
  - Fact (15 December 2026, `docs/MODEM_HOME_NETWORK.md`): the home router's DHCP now hands `192.168.1.5` (this phone) as DNS, but AdGuard listens on 1053 — unrooted Android cannot bind <1024, and a standard LAN client queries `<DNS-IP>:53`, where nothing answers. Deliver either (a) a local DNS listener on 53 for the LAN with proper privilege (root tier only, honestly gated), or (b) a forwarding proxy in Phone Server that accepts LAN queries on the reachable path and forwards to the AdGuard chain (1053 → upstream), so router-DHCP clients resolve without router-side port tricks.
  - Acceptance: a real second LAN client using the DHCP-assigned DNS gets answers (device check, two devices); upstream/AdGuard outage degrades to the next chain link instead of breaking resolution; the forwarder is audited, rate-limited, and never recurses into itself; status shows listen address/port, upstream chain and last-error honestly (no fake "DNS running" when :53 is unreachable unrooted).
  - Acceptance design (research, 15 December 2026): `docs/DNS-FORWARDER-ACCEPTANCE.md` compares the privileged AdGuard-on-53 option against the in-app forwarder core (53 -> 1053 -> AdGuard upstream chain) from official sources and current module code, recommends the forwarder core behind a thin root-tier listener only (never a :53 claim without root), and fixes literal criteria: a real second LAN client on the modem-DHCP DNS (192.168.1.5) gets filtered answers, chain-down SERVFAIL/stale behavior within budget, and open-resolver ACL/rate/size limits.

- [~] URL-as-state deep links: shareable, back-button-safe dashboard state: **Progress (1.0.49):** hash subpaths now carry the tab strips — `#phone/<pane>`, `#ai/<tab>`, `#mcp/<tab>`, `#ssh/<terminal|ssh>` — synced via `history.replaceState` (no hashchange loop, no scroll jump) with validated in-memory/localStorage fallbacks for stale state, guarded by dashboard tests. Settings-pane and tour-step encoding shipped via the URL-as-state completion item below.
  - Encode every card/page state (phone, tab, module, settings pane, tour step) in the hash route so browser back/forward restores it and a copied link opens the same view (building on the deep card links already shipped).
  - Unknown or stale state falls back to Overview with an inline note instead of a blank page; route/state round-trips are covered by dashboard tests.
  - Source: MDN — History API / URL state with pushState and popstate (https://developer.mozilla.org/en-US/docs/Web/API/History_API).

- [x] URL-as-state completion: settings pane and tour step in the hash route: `#settings/<pane>` syncs on every pane switch (absent keeps memory, invalid falls back to Server with an inline note) and `#phone/permissions/tour[/<STEP>]` round-trips the permissions tour (open/step/close, stale step resolves to the snapshot next step with a note) — all via replaceState, guarded by vm/mock tests. Legacy `#settings-<pane>` redirects now re-route instead of stopping.
  - Completes the remaining tail of "URL-as-state deep links" above (phone/ai/mcp/ssh hash subpaths shipped in 1.0.49 via replaceState): encode the active Settings pane (and its sub-tabs) and the permissions-tour step in the hash route with the same sync discipline — no hashchange loop, no scroll jump, no focus loss.
  - Browser back/forward and a copied link restore the exact pane/step; an unknown or stale settings/tour value falls back to the section default with the inline note, never a blank page (the same fallback contract as the shipped subpaths).
  - Acceptance: dashboard vm/mock tests round-trip every settings pane and tour step (write hash -> reload -> same view, focus retained), stale-value cases show the fallback plus note, and the existing phone/ai/mcp/ssh route tests stay green.
  - Sequencing (research proposal, 15 December 2026): land after wave 7's dashboard items (Arabic bootstrap, target-size enforcement) so the route change rides the same dashboard test pass; finishing this started item outranks new starts while the in-progress count is above the freeze threshold (AGENTS priority rule).

## Next major release — radical identity and editions (requested 10 December 2026)

The maintainer asked for the next release to change the product identity radically and to ship it as
many editions/variants (global/universal, per-ABI, and the other builds the old HomeDroid published).
Every item below is `[ ]` until it ships; the whole roadmap must be reviewed in the same release so
no earlier request is silently dropped.

- [x] Identity resolved with the maintainer (1.0.19): the name stays **Phone Server** (the "Cellar" proposal was declined) and the mark was
  refined into a clean icon — a phone with a subtle green gradient frame whose screen holds a house (a roof over two server units with
  status LEDs) under two signal arcs — across the Android app, the launcher icon, the dashboard, the website and the desktop companion. The
  package id, the protocol ids, the repo and asset names and the GPL-3.0 licence are unchanged, so upgrades and existing clients keep
  working.
- [x] A full edition matrix for every release: one tag (`v1.0.17`) published the universal APK plus per-ABI APKs (`arm64-v8a`,
  `armeabi-v7a`, `x86_64`), the on-phone llama.cpp runtimes (`arm64-v8a`, `x86_64`), the desktop archives for Windows x86_64, Linux x86_64
  and Linux aarch64 (no macOS build for now) and a `SHA256SUMS` file, all signed where applicable and uploaded to the same GitHub release.
  1.0.18 adds the **Lite/Full** split the maintainer named: an `edition` product flavor, `"edition": "full"` marks in `apps.json` and a
  `BuildConfig.LITE` flag, with Lite shipping the core (dashboard, files/NAS, SSH, Direct Share, MCP, cloud AI) and only the core catalog
  apps.
- [~] Explain the editions on the site, README and release page: the README download table, the site's Android paragraph and the release
  page name the ABIs and the desktop targets, and the `SHA256SUMS` file lets a download be checked. 1.0.18 adds a Lite/Full comparison
  table. Still to do: one table covering every ABI and desktop target with install/upgrade order.
- [~] Automate the matrix in CI so one tag builds every edition and publishes it: pushing a `v*` tag starts the Release and Desktop
  workflows, which build every APK (both editions) and the llama runtimes; the Release workflow now fails loudly when the Full arm64-v8a APK
  or any Lite APK is missing, and `release-docs.yml` refuses to move the docs until the release has its files. Still to do: extend the
  documented release contract (`release-docs` expected assets) to the Lite files.
- [ ] Review every open `[ ]`/`[~]` item in this roadmap before the next release and either ship it, re-scope it with the maintainer, or
  keep it visibly open — never drop one.
- [~] AI Platform directive (REQ-20270101-002) — smart router, OmniRoute external gateway (gRPC+JSON-RPC 2.0/HTTP2), resilience engine, central provider/key management, AI Control Center dashboard, MCP+API+OpenCode integration, 7 routing modes, candidate scoring 0–1, circuit breaker, privacy modes, trilingual UI. See SPEC: `docs/specs/SPEC-ai-platform-directive.md`, Plan: `docs/plans/AI-PLATFORM-PLAN.md`, ADR: `docs/adr/ADR-ai-platform-omniroute.md`. Targets v1.4.0 (beyond current v1.3 scope).
- [ ] v1.3.1 candidate bundle (design locked 2027-01-01, OWNER-DEC-20270101-004): MCP OAuth 2.0/2.1 for the Gemini remote connector (REQ-20270101-012, SPEC: `docs/specs/SPEC-mcp-oauth.md`) + Reasoning Effort multi-level control off/low/medium/high/max with provider capability mapping (REQ-20270101-014, SPEC: `docs/specs/SPEC-reasoning-effort.md`, partially satisfies REQ-20261231-009). Both ship together as v1.3.1 after the v1.3.0 release.

## Mission programme — runtime integrity, execution governance, connectivity, security (requested 14 December 2026)

The maintainer asked that long-running work live **in the repository, not in one chat session**, so
development can resume from any machine or agent without losing a requirement. The four missions,
their charters, the ledger and the resume procedure are in [`MISSIONS.md`](MISSIONS.md); the live
state is [`EXECUTION-MASTER-LEDGER.md`](EXECUTION-MASTER-LEDGER.md). These items track the programme
itself; the feature they touch keeps its item further up this file.

- [x] Mission charters in the repository (`docs/MISSIONS.md`, `docs/missions/MISSION-001…004`) with objective, absolute protection, scope,
  workstreams, evidence format, stop conditions and acceptance (14 December 2026).
- [x] Execution master ledger (`docs/EXECUTION-MASTER-LEDGER.md`): current mission/phase/task/agent, per-task states, findings, incidents,
  coverage matrix, deferred device tests, blockers, runtime status and the final-report shape; it is the resume point after any session
  ends.
- [x] Stable ID scheme and task contract (`MISSION-00x`, `REQ-0xx`, `TASK-00x-yy`, `IR-0xx`, `FINDING-0xx`, `TEST-0xx`, `SKILL-0xx`,
  `TOOL-00x`) with the 11-stage pipeline discover → skill → tool → assign → plan → implement → verify → review → regression → accept →
  checkpoint (`MISSION-002`).
- [x] Protection rules that outrank every task: never stop/restart/disable/reinstall a running service (any running module first), never fault-inject
  or fuzz the live phone or cluster, GET-only auditing, never destroy uncommitted work, never claim what was not verified (14 December
  2026).
- [~] `MISSION-001` runtime integrity: service/process inventory done; every reported fault needs an incident record with root cause,
  evidence, confidence, regression test and release target (`IR-001`, `IR-002` opened). Remaining: supervisor/crash-loop review, Android
  lifecycle, Alpine/proot paths, API/job/dashboard/Android/cluster workstreams, independent review.
- [~] `MISSION-004` security hardening: threat model and audit opened; `FINDING-001` (module page cannot be opened authenticated),
  `FINDING-002` (`/api/config` returns the SPA HTML), `FINDING-003` (module update/clear-data deletes `/var/lib/opencode`) recorded. **IR-002 P0 warning (25 December 2026):** dashboard `clearMod` and Android `confirmClear` now name `/var/lib/opencode` (password, sessions, projects, configuration), are localized EN/AR/PT-BR and require an acknowledgement checkbox before the clear call; guarded by `tests/opencode-clear-warning.test.cjs` (device wording check NOT VERIFIED).
  Remaining: auth/session, MCP scope confinement, command/path safety, crypto/backup, secrets, Android surface, dashboard/web, cluster
  trust, native, dependencies/SBOM, CI, isolated tests, release gate.
- [~] `MISSION-003` domains, HTTPS and reverse proxy: PLANNED design-only — service/protocol inventory, proxy comparison, route registry,
  exposure policy (public DENY by default), TLS/DNS management, dashboard and Android views, isolated tests. No live port, tunnel or
  certificate change until approved. **Design recorded 15 December 2026** in `docs/NETWORK-ARCHITECTURE.md` (inventory from code,
  Caddy-first ADR, route-registry design, DENY-default policy, TLS plan, testing/troubleshooting); implementation continues under the
  Unified ingress items above.
- [x] Wire the coverage matrix to this roadmap automatically so a requirement without an `IR`/`FINDING`/`TASK` row fails a test
  (`TASK-002-04`), and reference the release security gate from `RELEASES.md` (`TASK-002-05`). **Coverage test shipped in
  `tests/missions.test.cjs`** (every ledger `IR`/`FINDING` id recorded in NOTES, unique TASK rows, roadmap TASK refs resolve);
  release gate referenced in `docs/RELEASE-KEY.md` + `release.yml` pin step.

## Identity & releases
- [x] Sign with the maintainer key `CN=Mecheri Abdellatif` (from 0.9.9.x).
- [x] Merge upstream and keep module updates coming from their source.
- [x] Rename Homedroid → Phone Server (display, dashboard, site, README, repo `AURES-DZ/phone-server`).
- [x] Batch-release policy and anti-suspension rules (docs/RELEASES.md).
- [x] Package id changed to `dev.phoneserver` (1.0.13). In-place upgrades from ≤1.0.12 not supported — users must backup → uninstall →
  install → restore.

- [ ] Clean-slate release reset: new owner signing key, PHONE_SERVER_* secrets, version restart: **Progress (1.0.49):** pin switched — release.yml + RELEASE-KEY.md now pin the transferred cert `19:95:E5:71:…:4B:1C` (full fingerprint read from the public certificate at switch time); first clean release (v1.0.0) pending tag dispatch after this build proves green, then HOMEDROID_* fallbacks drop and old tags are deleted as the documented final step. **Progress update:** v1.0.0 first clean release assert-signer green under the new key; legacy `HOMEDROID_*`/`PHONESERVER_*` workflow fallbacks dropped in this batch; old-tag deletion follows as the recorded final step; fresh-install + backup-restore device checks remain.
  - Fact recorded 15 December 2026: all published GitHub releases were deleted by monitoring at the user's radical order (46 releases / 549 assets, remaining 0; metadata exported to `/root/workspace/clean-slate-backup/releases-metadata-2026-12-15.json` outside the repo, referenced here as evidence pointer only). Git tags remain temporarily as a rebuild anchor until the deliberate deletion step below. Update-over-old-signature is impossible under Android signing continuity, so the first clean release is a fresh install + backup restore (device check below), never an in-place update.
  - Signing key GENERATED + TRANSFERRED (status update, 15 December 2026): the operative master signing key now sits in GitHub secrets (below), generated on this device via openssl PKCS#12 (no keytool): subject C=`DZ`, CN=`Mecheri Abdellatif`, O=`Mecheri Abdellatif` (generalized — deliberately NOT O=Phone Server in the generated certificate), fingerprint prefix `19:95:E5:71:…` (the full fingerprint is taken from that certificate itself at switch time and pinned then — never typed from chat; if the prefix does not match, stop and escalate the discrepancy). An earlier on-device generation was also recorded (fingerprint `63:CD:…:81`, valid until 2056-12-07, held outside the repo under `/root/workspace/signing-keys/`, no password path ever recorded in repo or docs); the transferred GitHub key above is the operative one for the switch. A subject-fields correction window remains open before first use if the owner decides O should change.
  - Owner action DONE for secrets (gate satisfied, switch still pending): the four `PHONE_SERVER_KEYSTORE_B64`, `PHONE_SERVER_KEYSTORE_PASSWORD`, `PHONE_SERVER_KEY_ALIAS` (= `mecheri-signing`) and `PHONE_SERVER_KEY_PASSWORD` secrets were placed via sealed-box API (HTTP 201 each) and their names verified in the repository secrets list (9 total including the legacy `HOMEDROID_*` secrets retained as backup). No secret values in repo, chat, logs or docs — names and alias only. Coordinated with the homedroid sweep item's exception (1) so release signing never breaks.
  - Same coordinated window: update the pinned certificate fingerprint in `.github/workflows/release.yml` and `docs/RELEASE-KEY.md` to the new certificate in the change that first uses it; drop the `HOMEDROID_*` fallback only after the first successful clean signed build proves the new secrets; merge the sweep item's zero-homedroid target so the first clean release tree already passes its grep guard outside the two named exceptions. Version numbering resets from zero — proposal: first clean release is `1.0.0` (owner confirms); old tags are deleted as a deliberate documented step only after that first clean release succeeds (their metadata export pointer above is the record). Until that switch lands, the pinned fingerprint in release.yml remains the old `5dde3d13…` and any release attempt intentionally FAILS the signing gate — launch nothing before the switch.
  - Acceptance: release workflow green signing with the new key and fingerprint match in the verify step; fallbacks removed in a follow-up commit only after that proof; grep guard from the sweep item green outside the two exceptions; device check listed explicitly — fresh install of the clean release (new signature cannot update over the old), restore of a pre-reset backup onto it, services healthy and MCP token/pairing re-established or their documented re-do steps completed. No signing or tag-deletion code changes until the key and secrets exist.
  - Sequencing (research record, 15 December 2026): one coordinated clean-slate wave with the homedroid sweep — sweep first or key first is the coordinator's choice, but neither step lands before the owner's secret duplicates exist; old-tag deletion is last, after the first clean signed release. No code in the recording change.

## Data & recovery
- [x] Restore the maintainer's data (prefs, Tailscale, Home Assistant, Gitea, AdGuard).
- [x] One-file whole-server backup with a manifest; restore reinstalls missing modules and restarts.
- [x] Per-app Export/Import data.
- [x] Emergency & recovery (safe mode, reset panel layout, pre-update settings snapshot, update-to-latest) — dashboard + MCP.
- [x] Whole-server restore UI polish and a clearer export/import experience with a choose-where-to-save dialog (1.0.6).

## DNS & AdGuard
- [x] Per-client DNS attribution fixed (rebuilt patched tailscaled).
- [x] AdGuard encrypted DNS: HTTPS admin + DoH + DoT 853. 1.0.9 reuses the certificate tailscaled caches for HTTPS Serve (Android builds
  have no LocalAPI cert route); 1.0.10 moves AdGuard's DoT to 8854 so it no longer collides with the app's own DoH listener on 8853.
  Verified on the phone: DoH answered a real query and DoT served the `.ts.net` certificate over TLS 1.3.
- [x] Automatic naming: tailnet devices keep `<name>.home.arpa` rewrites, and named LAN devices are published the same way through the
  15-minute AdGuard sync (1.0.14).
- [~] Automatic naming survives AdGuard TLS (reported 14 December 2026: «لم يتم تمرير اسم الجهاز الذي قام بالاستعلام … 127.72.53.126»). When
  TLS was enabled the admin API moved to HTTPS 8443, but the sync kept calling the hard-coded `http://127.0.0.1:3000`, so every call failed
  and the client list stayed empty; the dashboard then showed the loopback addresses the patched tailscaled deliberately derives from
  tailnet IPs (`100.a.b.c` → `127.a.b.c`). The endpoint is now read from `AdGuardHome.yaml` (`http.address`, `tls.enabled`,
  `tls.port_https`, `tls.server_name`), TLS is verified against the tailnet name, and the job line reports the endpoint and failures
  (`AdGuardEndpointCore`, `AdGuardEndpointCoreTest`, `IR-004`, `FINDING-005`). Still to do: install 1.0.47 and confirm names appear in the
  query log after the next sync.
- [x] LAN/gateway device discovery and naming: the default gateway is discovered and reverse-resolved, names survive a rescan in the
  `network` prefs, and the dashboard shows the gateway hostname (1.0.14).
- [x] AdGuard Home filtering self-heal (1.0.53): canonical schema (top-level `filtering:` flags, root `filters:`),
  pure line-based idempotent repair with backup before write, supervisor restart with no API-password dependency,
  monitoring `/api/adguard/status|repair|verify` with live DNS verification of `doubleclick.net`, and dashboard repair/verify actions.
  1.0.55 adds the `/control/filtering/status` self-check (`AdGuardFilteringCore.parseFilteringStatus`), template `filtering:` block with migration guard for existing installs, and honest `apiHealthy` reporting (73f5a44).
  1.0.56 fixes the actual phone path: AdGuard persistent clients created with filtering off are repaired in place (`AdGuardClientsCore`), and `TS_LOCAL_DNS_UPSTREAM` gates on the real AdGuard module state with tailscaled env refresh/reconcile (`TailscaleDnsCore`, `TailscaleCore`, ServerService watchdog); device acceptance pending.

- [ ] Home DNS gateway integration with the modem plan (no modem change now):
  - Integration item linking the shipped "LAN DNS forwarding" item and `docs/DNS-FORWARDER-ACCEPTANCE.md` (recommendation: forwarder core behind a root-tier listener only) to the modem plan in `docs/MODEM_HOME_NETWORK.md` section 12 (Family server fit confirmed against the official source, 53<-1053 alternatives ranked by engineering honesty for this modem+phone, rollback values 12.3, literal execution steps when the modem returns 12.4, no-model monitor 12.5). Family-gateway role per the proposal (sections 2, 6.7-6.8): whole-home DNS through the AdGuard chain for router-DHCP clients including TV/console-class devices by router DNS only, with no per-app monitoring promises. No modem or DHCP change is made by this item — the modem is currently disconnected and its plan exists; the section-12.4 steps remain owner-run at the modem session when it returns.
  - Hard gate: the household DHCP DNS handout must not be pointed at this phone until the LAN DNS item's two-device acceptance passes on the real phone (privileged listener proven by successful bind + LAN-IP self-test, then a second client answered). Until then status stays honest (unavailable-unprivileged / not-yet-proven) with the secondary DHCP slot as fallback, and the open-resolver constraints of the acceptance doc apply verbatim (LAN-subnet-only recursion, rate limits, EDNS size caps, non-LAN sources dropped and counted).
  - Acceptance: the two-device modem-DHCP check itself (second LAN client via 192.168.1.5 gets filtered answers, chain-down stale/SERVFAIL behavior per the acceptance doc, recovery without restart) recorded as device evidence; rollback rehearsed in mock (hand DHCP DNS back to the fallback slot, listener off, clients resolve via secondary); gateway enable/disable and outage degradation audit-logged with honest listen/upstream/last-error status. Modem-side steps are executed by their owner session only; research never claims remote modem changes.
  - Sequencing (research proposal, 15 December 2026): design/linkage now; execution gated on the LAN DNS item's device check and the modem's return (12.4 steps), after wave 18. No code or modem change in the recording change.

## MCP (AI control)

- [~] ECOSYS-R1 ecosystem inventory and security gates (MCP servers, skills, LSP, plugins):
  pure `EcosystemCore` inventory (15 curated entries across MCP/SKILL/LSP/PLUGIN with source,
  license, secret requirement and risk), secret-free config validation (literal secrets
  rejected; `vault:`/`{file:`/`env:` refs accepted), default-deny allow/deny with deny winning
  and unknown ids refused, read-only `inventoryJson` (never auto-enabled). Documented in
  `docs/ECOSYS-R1-CATALOG.md`; JVM `EcosystemCoreTest` + Node `tests/ecosys.test.cjs`.
  Metadata only: nothing is installed, launched or claimed verified (NOT VERIFIED); no
  install button or fake setup. Still to do: allowlist UI/API and live process supervision.

- [ ] Voice AI Studio (VOICEAI, REQ-20261222-036): a fully local, privacy-first voice subsystem in Phone Server - TTS, ASR, consent-gated voice cloning/design, Audiobook Studio and video dubbing - behind an isolated gateway with a model manager, hardware detection, resource limits, MCP tools and a Studio UI. Plan: `docs/VOICE-AI-STUDIO-PLAN.md`.
  - [ ] VOICEAI-R0 Phase 0: repository/reuse audit, AGPL-3.0 licensing ADR (VoiceStudio), roadmap integration, resource plan.
  - [ ] VOICEAI-R1 Phase 1: Voice AI Gateway, persistent job queue, Model Manager, hardware detection, resource governor.
  - [ ] VOICEAI-R2 Phase 2: verified lightweight local TTS + ASR (Android/ARM64), model install/remove.
  - [ ] VOICEAI-R3 Phase 3: consent-gated voice cloning/design and Audiobook Studio.
  - [ ] VOICEAI-R4 Phase 4: video dubbing pipeline.
  - [ ] VOICEAI-R5 Phase 5: MCP/API/automation and the premium Studio UI.
  - [ ] VOICEAI-R6 Phase 6: security, Android compatibility, Playwright evidence, documentation and release.
- [~] TinyASR AR/EN/FR (REQ-20261230-005): local speech-to-text TinyASR (Apache-2.0) behind Voice AI Gateway; AR/EN/FR packs (placeholders until real AArch64 build + real model SHA-256), `/api/ai/voice/*`, dashboard Voice tab (press-to-talk/send WAV, auto-send to chat, RTL/i18n en/ar/pt-BR), mock parity. Real on-device transcription / NDK build / model hashes / phone visual = NOT VERIFIED.
  - [x] T1 Model pack + engine skeleton (commit `3e1ec4d`/`4ab3745`, CI `52912427485` success).
  - [x] T2 Gateway wrapper + `/api/ai/voice/transcribe` + OpenCode task routing (code `31a01fa`, CI compile fix `9714c58`, CI `52948719668` success on `my-main`; SFTP audit unchanged).
  - [x] T3 Dashboard voice UI (press-to-talk, model select, transcript, send-to-chat, RTL/i18n AR/EN/FR+pt-BR, mock/render/action parity) — this change; CI pending.
  - [ ] T4 Optional Telegram Bot long-polling + Chat ID allowlist + voice notes → same path.
  - [ ] T5 Docs/usage guide + final ROADMAP/NOTES/status closure.
- [x] Agent-module live-driven model selection (OPENCODE-R3): selection reads the cached live catalog before writing config, so a healed live default can never be rewritten as a stale saved id. **Progress (1.0.60):** `lastLiveModels` cached after every successful `/api/model` read, passed into selection by default, live read reused after the config write, title/small matched live, pure-core tests for stale/live/empty inputs; a real-phone check remains. **Removed in Phase 1 (REQ-20261228-006, 28 December 2026)** — clean slate; smart re-integration is tracked in the agent-chat section below.
- [ ] TinyASR local speech recognition (REQ-20261230-005) — release target 1.1: optional local ASR packs Arabic (`ar`) + English (`en`) + French (`fr`), Apache-2.0, downloaded on first use after SHA-256 verification, not embedded in the APK. Pure core `TinyAsrCore.kt` + 12 JVM tests: pack definitions, license, SHA-256 verification (rejects placeholder/mismatch), install with engine-busy guard, remove with in-use guard, JSON shape. i18n EN/AR/PT-BR keys (`tinyasr.*`).
  - [x] T1 Model pack + license + SHA-256 verification core: `TinyAsrCore.kt` + `TinyAsrCoreTest.kt` (12 JVM tests pass), docs/TINYASR.md, i18n keys. Rust/NDK `libtinyasr` binding, real download and transcription NOT implemented — documented NOT VERIFIED.
  - [ ] T2 Gateway wrapper + `/api/ai/voice/transcribe` + OpenCode task routing: `VoiceGateway.kt` wiring, NDK/cargo-ndk build prep or documented alternative, JVM + Node tests.
  - [ ] T3 Dashboard UI (press-to-talk/send recording) + i18n AR/EN/FR + RTL.
  - [ ] T4 (optional) Telegram Bot long-polling + Chat ID allowlist + voice notes → same path.
  - [ ] T5 Docs + ROADMAP/NOTES/status closure + CI green + usage guide; real-phone model download/transcription NOT VERIFIED unless run on device.

- [~] AI section simplification (AIUX-R1, REQ-20261222-012): one clear hierarchy for Phone Server AI vs OpenCode, advanced routing behind a disclosure, and a real model hand-off between them. **Progress (1.0.60):** explainer cards with cross-links, advanced disclosures, **Use in OpenCode** through the real default route with honest refusal, Android "AI & OpenCode" settings row, EN/AR/PT-BR strings and tests; real-phone verification of the hand-off remains. **Phase 1 update (28 December 2026):** the separate agent-module card and model hand-off are removed (REQ-20261228-006); the single-system AI page and its advanced disclosures remain, and real-phone verification is still open.
- [x] Core tools (status, services, modules, deploys, files, diagnostics, settings, jobs, audit, updates, module_action, restart_server, emergency).
- [x] OpenCode module (1.0.18): npm `opencode-ai` installed from the musl platform package with SHA-512 verification, a generated password,
  a browser UI on port 4096, and the developer workspace mounted at `/mnt/homedroid/projects`; the reusable `npm` update driver reads
  `/opt/opencode/version` and checks `registry.npmjs.org`, with JVM and schema tests. On-phone install and a real model/tool call still need
  a check. **Removed in Phase 1 (REQ-20261228-006, 28 December 2026).**
- [x] Developer workspace: list/read/write/patch/search, `run_command` in Alpine, `git`; optional shared projects folder.
- [x] MCP card shows the real Tailscale `.ts.net` address (direct HTTP port when Serve is off) instead of a `<your-tailnet>` placeholder;
  `run_command` defaults to `scratch` and accepts `timeout` (1.0.11).
- [x] Resources + prompts (projects, README, services, modules; review_changes, fix_failing_tests).
- [x] Write settings and update preferences (`set_settings`, `set_update_prefs`).
- [x] Separate developer token scope / per-project tokens: a token is bound to one project and only exposes the developer tools
  (`list_files`, `read_text_file`, `write_text_file`, `search_files`, `run_command`, `git`), stored as a SHA-256 hash, creatable and
  revocable from the dashboard or MCP (1.0.14).
- [x] `opencode` shown in the MCP card with a copy-paste `opencode.json` config and a connection status read from the audit log (1.0.14). **Removed in Phase 1 (REQ-20261228-006).**

- [ ] Explicit AI model resource governor (REQ-20261231-XXX): user-facing control in Phone Server dashboard for the on-device AI model with a clear **on/off toggle**, a **resource consumption ratio slider** (CPU %, RAM limit, max concurrent tokens, battery profile), and **per-model limits** (Gemma, Qwen, Llama.cpp CPU/GPU paths). The governor enforces hard caps via `ServerPower`/`ServerPowerCore` (wake locks, CPU affinity, memory cgroups where available) and exposes real-time telemetry (tokens/s, CPU%, RAM, battery drain) in the AI card. Acceptance: dashboard AI card shows toggle + slider + live telemetry; `ServerPower` acquires/releases locks per profile; model start fails closed when limits exceeded; EN/AR/PT-BR strings; Node + JVM tests for governor logic; device check listed explicitly — real model run on phone with governor active, telemetry verified.
- [~] Configurable maximum CPU temperature ceiling during AI model runs (O-031 Part B, REQ-20270102-001): `ThermalGovernorCore.kt` parses `/sys/class/thermal/thermal_zone*/temp`, default ceiling 80 °C (owner-editable in the AI governor card), 5 °C hysteresis, pauses the local model at the ceiling and resumes only after cooling below the band; JVM tests `ThermalGovernorCoreTest.kt` + Node/mock guards; en/ar/pt UI. Device verification with a real model run on the phone remains pending.

- [ ] Local smart assistant via ai module (provider-matrix, role-separated):
  - Assistant surface over the existing on-device ai-llama module consuming the adopted provider matrix (exec-station v3 plan) without redefining it: answers about family/device state (why is this blocked, schedule conflicts, policy drafts per proposal section 10) are composed from role-scoped MCP data only, cite their sources (device state / policy refs), and prepare actions as drafts with diffs for human approval — never silent policy application. Default inference is on-device; external providers from the matrix are used only when the caller's role consents per provider, payloads are minimized and secret/PII-redacted, and the answer is labeled with provider and data class sent.
  - Role separation is a hard rule, not a prompt instruction: assistant context = caller certificate level (gateway item) intersected with account scopes, enforced server-side on every data access (child queries can never surface sibling/parent data; technician only within delegation and not after expiry); no cross-account conversation memory (per-account context isolation, cleared on logout/account switch); every assistant data access audit-logged like any MCP operation; assistant-originated actions remain drafts until an authorized human approves them through the normal audited paths.
  - Acceptance: role-matrix tests in JVM/Node mocks (child prompt probing sibling data denied and audited; external-provider payload redaction fixtures proving no child-identifying data leaves; local-only mode with providers disabled still answers from local state; draft -> diff -> approve -> audit flow); dashboard assistant card parity including Arabic/RTL surface and TalkBack names for approval controls. Device check listed explicitly: a real ai-llama answer on the phone for a why-blocked question plus a holiday-draft approval cycle — never claimed from CI.
  - Sequencing (research proposal, 15 December 2026): P2 after the shield-diagnostics item (it needs the role-scoped MCP data surface) and after wave 18; provider-matrix consumption rules follow the exec station's adopted v3 plan, this item owns only the role-separation and approval contract on the phone. No code in the recording change.

- [ ] Best small/fast web model integration: routed provider chain with local emergency fallback: **Progress (1.0.49):** routing head shipped — `AiRouting.defaultChain()` (NVIDIA DeepSeek V4.1 Flash for default/coding/chat/brief, prior openai wildcard retained), `load()` seeds it on blank/corrupt config, and `execute()` now iterates matching steps in order (unconfigured providers skipped, per-step model fallback preserved); the dashboard provider health button/action already existed (verified). Models census + completion probe per account, real-device tier checks and disk/RAM re-measure remain.
  - Selection criteria (PROVIDERS_STUDY sections 26.2/24.5, free-only chain): quality gate first (fastest model scoring >= 70 in the BenchLM/Artificial Analysis summary), then first-token latency/throughput, tool-use and reliable JSON, context size, and free availability through an already-linked account with no new paid key. Winner for the web/coding head: DeepSeek V4.1 Flash taken via the device's already-linked NVIDIA account (active by probe) — explicitly NOT paid direct DeepSeek, which is deleted from the automatic chain (24.5). Faster-but-weak models below the quality gate (gpt-oss-120b class, ungraded speed leaders) are rejected for agent work.
  - Integration map on shipped tech (study 26.3, no parallel system): (1) the shipped 1.0.18 routing chain (requested model -> ordered chain -> single fallback per task slot default/chat/brief/coding) with DeepSeek V4.1 Flash as coding/default head, plus the shipped 1.0.21 health endpoint (`POST /api/ai/providers/<id>/health`) and its remaining dashboard button; (2) shipped MCP permission matrix + read-only test console + per-client limits and the Local smart assistant contract above (role-separated, drafts need approval, never silent apply) as the consumption norms; (3) the literal automatic descent of 24.1 consumed by that chain — same model -> other account -> other provider -> lesser model in the task slot -> local emergency -> hard stop — restricted to verified-free pools only (24.5: in-app free tiers, device NVIDIA account, TokenHarbor :free once rotated and linked), with paid/subscription-gated providers deleted from the automatic chain; (4) Gemma 4 E2B Q4_0 via ai-llama as the local emergency-light default (measured on this phone ~11 tok/s cold including wake, 16.2 tok/s warm decode), with the GPU path kept as its separate existing item (llama.cpp Adreno crash) and no GPU claim before re-measurement on this device.
  - Acceptance gates: JVM/Node tests for chain order, health-driven descent, dashboard health-button parity including Arabic; a Models census plus one small completion probe per account before activation (Models 200 alone never counts as working — accounts failing the probe stay out of their pools, recorded; study 24.2/24.4) covering hit count + completion per account; a real-device check (web-model chat through the preset on the phone, local Gemma answer with the network path disabled, and a descent exercise by blocking the head account in a test profile) — never claimed from CI; disk/RAM re-measurement before any new local download (the phone was 96-97% full at study time and the 3.35 GB Gemma model is already present, so no new download without free-space proof and a delete rollback).
  - Secrets and scope: no secret values in code, docs, or logs — references only; TokenHarbor was linked directly per user order from the JSON (Models+completion probes 200/200, linked in device config and catalog, active in the routing engine, authorized for :free models only); every other account remains pending its own secret card and probes before entering any pool; paid-per-token providers stay out of the automatic chain (24.5). Sequencing (research proposal, 15 December 2026): execute in later waves after wave 21's product items at the execution station's ordering; the presets/routing/health slices already shipped (1.0.17/1.0.18/1.0.21) are inputs, this item is the unified selection + descent integration slice. No code in the recording change.

## Modules: databases, connected presets and full UI localization (requested 11 December 2026)
- [~] A database module family: **MariaDB** ships (1.0.26) installed like any other module — `apk add mariadb`, `mariadb-install-db` with a
  generated root password, `mariadbd --user=root` on `127.0.0.1:3306`, a data folder under `/var/lib/mariadb`, an `apk` update driver and
  **Connection details** (host, port, user `root`, generated password). PostgreSQL is deliberately not used: `initdb` refuses to run as
  root, which proot always is, so it cannot initialize without a real privileged user. **Needs a device check** (install and connect). The
  presets endpoint `GET /api/databases/presets` returns each installed database's host, port, user, password, database and DSN, read from
  what is installed and never guessed (`DatabasePresetCore` + test). Still to do: a one-click fill in each app's own configuration page
  (Gitea/Forgejo, Grafana, Immich, Memos) and the honest guide line that apps with their own embedded store (AdGuard Home's SQLite query
  log) keep it. **PostgreSQL** also ships (1.0.26): `initdb` and `postgres` refuse root, so the install runs them as the unprivileged
  `postgres` user through `su-exec` (proot fakes setuid); it needs a device check that the fake identity is honored, otherwise MariaDB
  remains the working database.
- [~] Smart preset wiring between modules: when a database module is installed, offer one-click presets that fill another module's
  connection settings with the values that actually exist (host `127.0.0.1`, port, user, password, database name) and **test the connection
  before saving** — Gitea/Forgejo, Grafana, Immich, Memos, Radicale and every module whose guide today asks the user to type a database URL
  by hand. Presets are read from what is installed, never guessed, and a module without a database keeps working on its bundled SQLite. **Progress (1.0.49):** presets surface in the dashboard (Databases page copy-connection-string and
  deployment env-form fill); per-module external config pages keep their own forms. Wave 9: test-connection shipped — `POST /api/modules/<id>/db-test` (MariaDB/PostgreSQL client ping via the module's own credentials, TCP-only honest fallback, passwords never accepted) with a Test button on dashboard preset rows; one-click fill in external pages remains.
- [x] Every module with a login page offers **Connection details**: generated credentials where the install creates them (AdGuard Home,
  MinIO), and a plain note where it does not (Memos, Immich and Home Assistant create their first account in the web UI; Gonic
  starts as `admin`/`admin`, change it in the UI) (1.0.23).
- [x] Full localization of the module install UI: the memory/CPU notes in `assets/resources.json` carry `i18n` (EN/AR/PT-BR) rendered on the
  card, every card button and the storage labels come from the catalogue, and the Mosquitto one-off is gone (1.0.23).
- [~] The **ntfy** module's install works end to end (reported failing 11 December 2026). 1.0.24 fixes the cause found in the phone log —
  `flag provided but not defined: -config`: ntfy takes `--config` only as a root flag, so the install now runs `ntfy --config
  "$data/server.yml" user add --role=admin admin`. Still to do: verify the install, the login shown in **Connection details** and the setup
  guide on a real phone.
- [~] A **VPN server / VPN service** module, free and open source (requested 11 December 2026). Unrooted Android forbids opening
  `/dev/net/tun` from the Alpine side, so a kernel-tun daemon (OpenVPN, ocserv) cannot run. The honest options are (a) **Tailscale exit
  node** (userspace WireGuard, already installed — the phone is an exit node today) as the real VPN service, and (b) a userspace proxy.
  1.0.26 ships a **Shadowsocks-rust** module: `apk add shadowsocks-rust`, a generated password, `ssserver` on `0.0.0.0:8388` (AEAD
  `aes-256-gcm`), an `apk` update driver and **Connection details**. Still to do: a client step in the guide through it on the phone, and
  stating plainly that a tun-based VPN needs root.
- [~] Give **the agent access to the phone's local files** (requested 11 December 2026). `Alpine` binds each storage volume at its Android
  path when all-files access is granted, and 1.0.26 binds the **linked folder** (`Config.sharedProjectsDir`, or the phone's primary storage
  when none is set) at `phone/` inside the agent workspace on every start, so the link survives a reinstall. **1.0.32 fixes the
  part that was never created**: `/mnt/homedroid/projects` is created even before file access is granted, the default
  `/storage/emulated/0/Projects` is **created and saved at every server start** (`Storage.ensureAgentFolder`), `GET /api/developer/folder`
  reports the resolved folder, whether it exists and the `phone/` guest name, `POST` creates the folder (blank = default) or refuses with a
  clear message when access is missing, and the MCP page gained **Create the folder** plus a live status line. The whole phone storage stays
  reachable at its real `/storage/emulated/0` path. Still to do: verify on the phone that the agent lists and edits a real `/sdcard` file.
- [x] llama.cpp's GPU path crashes on Adreno and falls back to the CPU (requested 11 December 2026: «Adreno (TM) 740 crashed llama.cpp in
  the benchmark, so models run on the CPU · Benchmark of qwen2.5-0.5b-instruct-q4_k_m.gguf: CPU 55.5 words/s (reads 8/s), QUALCOMM
  Adreno(TM) 8.3 words/s (reads 92/s)»). **Fixed in 1.2.3:** added `LlamaRuntime.filterAdrenoOpenCL()` — when a Vulkan device for Adreno is present, the OpenCL device for the same Adreno GPU is filtered out at device-discovery time. This prevents the crash during benchmark (the OpenCL path is never tried) while keeping the working Vulkan path (92 reads/s vs 8 on CPU). Added JVM tests for the filtering logic.
- [~] Choose what a backup includes and make restore failure-safe (requested 11 December 2026: «أريد أن تعاين وتحقق وتحسن النسخ الاحتياطي
  والاستعادة في حالة حدوث خلل، مع إمكانية الاختيار ماذا يضمّن… تطبيقات وبيانات خاصة بالمودلات»). 1.0.26 records the selection in the
  manifest (`settings`, `modules`, `media`, `databases`) and filters `Backup.roots`/`manifest`; `GET /api/backup?include=…` selects it, and
  an older manifest without the field still restores everything. The dashboard checkboxes and a restore guard now ship: a restore refuses a
  file that is not a valid backup (`Backup.verifyBackup`) and snapshots the current settings to `pre-restore.psbackup` first, so a bad
  restore can be undone (`Backup.snapshotBeforeRestore`/`restoreBeforeRestore`). The **SQL import** now ships as its own step (1.0.34):
  `POST /api/backup/sql-import` waits for MariaDB/PostgreSQL to run, then loads `dbdump/<module>.sql` back (`DatabaseDump.after`) and
  reports the lines in the job log; the dashboard has **Import the SQL dumps** next to **Restore from a file**, so nothing is imported on
  top of a restored data folder by surprise. Still to do: a full rollback of module data (not just settings). The **database dump** now
  ships: `DatabaseDump.before` writes `mariadb-dump`/`pg_dumpall` to `/mnt/homedroid/dbdump` and the `databases` category archives it
  (`DatabaseDumpCore` + test).

- [~] Databases section: register server-engine connections alongside SQLite files: **Progress (1.0.49):** catalog connection descriptors for mariadb/postgres plus linked-database descriptors for forgejo/gitea (runtime-resolved from their own app.ini, password keys never read); `/api/db` now returns server/linked records alongside SQLite files with named skip diagnostics (`not-installed/no-descriptor/unknown-engine/descriptor-invalid/config-missing/config-invalid/password-unreadable`) and `/api/databases/presets` gained linked records — all password-independent (records appear even when the password file is unreadable, named honestly). On the maintainer's phone this shows MariaDB (3306, databases: [forgejo]) and Forgejo's linked MySQL record; Gitea shows as embedded SQLite with its absent file named. Device visual confirmation remains the check.
  - Root cause (research, 15 December 2026, code-verified): the Databases page has two disjoint zones and neither enumerates database servers. The presets strip (`GET /api/databases/presets`, Dashboard.kt) only includes an installed module when it declares a `connection` block, `ModuleConnection.password()` can read its password file (canonical path inside the Alpine root, 1..129 bytes printable), and `DatabasePresetCore.preset()` knows its id (`mariadb`/`postgres` only). The files list (`GET /api/db`, Databases.list()) only returns files whose header passes `DbFiles.isSqlite` (SQLite format 3 magic, DatabasesCore). On the maintainer's phone MariaDB is installed and running on 3306 with a real `forgejo` database that Forgejo uses (DB_TYPE=mysql), yet no `.db`/`.sqlite` file exists under the forgejo/gitea data dirs — so the files zone is empty by construction and the presets strip depends on the password-file gate alone.
  - Fix: declare connection descriptors for the database-family catalog entries (engine kind, host/port defaults, database-name source, password-file reference by name — never the value — and health probe) for mariadb/postgres, plus linked-database descriptors for forgejo/gitea resolved at runtime from their own config (Forgejo app.ini DB_TYPE/HOST/NAME -> external MySQL record; Gitea -> embedded SQLite record with its file path when present, else a named embedded state). Records are built from descriptors for installed modules and registered automatically on install/enable through the existing installed-marker provisioning, with an idempotent backfill scan on upgrade keyed by module id; uninstall removes the record while stating data is kept. There are no catalog ids literally named `database` or `local-git` — the database module is `mariadb` and local git hosting is `forgejo`/`gitea`; records must use those real ids.
  - Visibility must not depend on password readability: a record shows engine/host/port/database/owner-module/health whether or not the password file is currently readable (the DSN copy uses the password only when readable and otherwise says unavailable by name — secret values stay out of logs and page markup beyond today's in-memory DSN behavior, Cache-Control no-store retained). The records endpoint also returns per-module skip diagnostics (not installed / no descriptor / password unavailable / descriptor invalid) so an empty section is self-explaining next time instead of silent.
  - Acceptance: JVM core tests (descriptor validation, app.ini parse variants for mysql/sqlite/postgres, registry backfill idempotence, health-verdict mapping, password-unavailable still yields a record without a secret DSN); Node/vm page fixtures (MariaDB card 127.0.0.1:3306 healthy, Forgejo linked to the mysql `forgejo` database, Gitea embedded record, PostgreSQL absent shown nowhere as running, SQLite files zone unchanged); catalog schema tests for the new descriptor fields. Device check listed explicitly: the phone's Databases section read back with mariadb + forgejo + gitea live exactly as the 15 December live facts — never claimed from CI or remotely.
  - Sequencing (research proposal, 15 December 2026): head of wave 21 (small, user-visible confusion) ahead of the PR-merge decisions and Hub gate ordering, unless the execution station reorders with a stated reason. No code in the investigation change.

## Phone control & security
- [x] App consumption control: four power profiles, UsageStats app list, screen time, standby buckets, force-stop and app-info actions (1.0.8).
- [x] Comprehensive battery-consumption audit with an integrated fix: the permanent CPU/Wi-Fi locks became charging/job/Ultimate-scoped
  (`ServerPower` + `ServerPowerCore`), `/proc` metrics are cached 2 s, network addresses 15 s, AdGuard sync 15 min and conditional, the
  desktop acknowledgement sweep 1 s, and `docs/BATTERY.md` records every loop, the Doze trade-off and the remaining physical-phone
  `batterystats` trace (1.0.13).
- [x] Device Admin (lock/wipe/password) plus the optional Device Owner check: policies in `res/xml/device_admin.xml`, the system's own
  activation dialog from Settings or `phoneserver://admin`, typed `ERASE` confirmation and a confirmation dialog per action; `device_admin`
  MCP tool and a Phone control card (1.0.14). Activation and `active: true` / `owner: false` status were verified on the OnePlus; the three
  actions still need an on-device run, and Device Owner needs a factory-reset phone.
- [x] Dedicated **Phone control** page under Devices: power profiles, app use and Shizuku moved out of Settings; Settings keeps server
  preferences and Services & connections (1.0.11).
- [x] Shizuku (optional `dev.rikka.shizuku:api` 13.1.5): status/permission card, shell actions, silent install with fallback; untested on a
  physical phone (1.0.8).
- [x] MCP audit log and a write-token gate.
- [x] MCP power, app-use, Shizuku and backup tools (`power_status`, `set_power_profile`, `app_usage`, `app_control`, `shizuku_status`,
  `shizuku_grant`, `backup_status`, `backup_make`).
- [x] Reliable automatic server/module recovery after reboot and process death: direct-boot-aware receiver for
  `BOOT_COMPLETED`/`LOCKED_BOOT_COMPLETED`/`USER_UNLOCKED`/OEM quick boot/`MY_PACKAGE_REPLACED`, plus a persisted 15-minute JobScheduler
  watchdog that restarts the server only when autostart is on and it is not running; the watchdog follows the setting from Android and the
  dashboard (1.0.15; physical reboot sign-off pending).
- [x] Working IPCam startup with real permission/service/error state and recovery actions rather than the generic `needs phone setup`:
  camera-only permission, microphone checked at use time, enable arms the service, and the dashboard shows the specific reason (1.0.15;
  on-phone camera sign-off pending).
- [x] One organised phone-application control surface: one Phone control page lists every launchable app with Open/Limit/Stop/Info, search
  and All/Recently-used chips, keeps power profiles beside it and removes the duplicate guide/usage buttons; launching uses Shizuku `monkey`
  with an honest Android-10+ fallback (1.0.15; the usage list and `/api/phone/apps` were verified on the OnePlus, launching still needs a
  check).

## Modules & monitoring
- [x] Every module card opens its real admin URL (1.0.47). A catalog entry may carry an `open` block (`scheme`, `port`, `host`, `config`);
  `ModuleOpenCore` resolves `scheme: "auto"` from the module own config — AdGuard with `tls.enabled` opens `https://<MagicDNS>:8443`,
  without TLS it stays on `http :3000` — and `host: "tailnet"` picks the MagicDNS name so the certificate matches. The dashboard, the
  connection sheet and `AppsActivity` all use it; `ModuleOpenCoreTest` covers TLS on/off, the tailnet sentinel, IPv6 brackets and bad ports.
- [x] Gitea, Navidrome, MinIO.
- [x] Prometheus and Grafana.
- [x] vnStat, Ntfy and Gonic with install/run/data/update rules and tests (1.0.8).
- [x] Memos as a pinned arm64 stamp (1.0.8).
- [x] Forgejo as an optional module beside Gitea: `apk` driver, port 13001, its own `app.ini`/data folder and a note that both are one code
  lineage, so install one of the two (1.0.14).
- [x] Strict per-module update drivers with schema tests.
- [x] Module inventory and reject list in `docs/MODULES-INVENTORY.md` (1.0.8).
- [x] Grafana 12.4 startup fixed (`/etc/grafana.ini`, not `/etc/grafana/grafana.ini`); install succeeded after one transient apk extraction
  retry and the corrected command starts the server on the phone (1.0.8).
- [x] Network tools re-check their Alpine binary before every run and reinstall the single missing package (`curl`, `dig`, `nmap`, `ping`,
  `whois`, `traceroute`, `iperf3`), so a stripped proot root no longer leaves the internet speed test failing with `env: can't execute
  'curl'` (exit 127); the speed test also gets 120 s (1.0.13).
- [x] The Wi-Fi repeater's **Join with a camera** QR card is the first card under the page header, and a header button opens it in a dialog
  with the network name and a copy-passphrase action; the new labels are translated (1.0.13).
- [x] Direct Share keeps a visible **Dashboard** link and its own language picker (English, Português, العربية), follows the shared
  `hd.lang` choice, switches in place and is fully translated to Arabic (1.0.13).
- [x] The Android app no longer shows double-encoded text (`Â°C`, `â†‘`/`â†“` with a cross-like †, `â€”`, four-dash job logs): every
  mojibake run in the Kotlin sources is decoded, `Jobs` keeps its `──` prefix, and `tests/encoding.test.cjs` rejects a repeat (1.0.13).
- [x] `docs/NOTES.md` is the fault-and-notes ledger: every report keeps the reporter's words, cause, fix and status, is required by
  `AGENTS.md` and is guarded by `tests/notes.test.cjs` (1.0.13).

- [~] Catalog readiness badge: gray "Not runnable here" with the named reason: **Progress (1.0.49):** `ModuleReadinessCore` (condition-based decision order abi>prereq>privilege>storage, never hard-coded ids) + per-app `readiness{blocked,reason}` in `/api/modules` (23 JVM tests) and gray dashed badges with localized named reasons on dashboard cards and Android catalog rows (actions disabled, installed data kept). Only the ABI condition can block against today's catalog (no privilege/prereq/storage requirement fields exist in apps.json yet — the core reads them when declared); device screenshots remain.
  - Extends the honesty pattern of "Capability-gated cluster actions" above (disabled with the inline reason, nothing dead rendered as if it worked) and the readiness rows (remote-access readiness is setup-state, distinct again) to the module catalog: a pure core (ModuleReadinessCore) evaluates per catalog entry whether it is runnable under today's conditions — privilege tier missing (module requires root/Shizuku this phone does not have), unsupported ABI/architecture, unmet prerequisite module/service, or unmet storage/permission condition. Condition-based only, never a hard-coded module-id list: the same entry clears its badge without an app update when conditions change (e.g. the user grants Shizuku in the permissions tour).
  - Presentation: a gray badge with the named reason (localized en/ar/pt keys) on the dashboard module card and the AppsActivity catalog row alike, visually distinct from Sleeping (hibernation item below), Stopped and Not installed. No fake activation: the primary action is replaced by the reason plus a remediation hint (e.g. "Needs root/Shizuku — open the permissions tour"), never an Install tap that fails late or a Start for an unrunnable installed module; an installed module that becomes unrunnable keeps its data and says so, and is never auto-removed. StateOrderCore ordering for runnable modules is unchanged.
  - Acceptance: ModuleReadinessCore JVM decision-table tests (privilege-tier x requirements matrix, ABI, prerequisites, and condition-clears flips the badge); dashboard + app shots of the gray card/row including Arabic reason text; i18n parity guard for every reason key; existing module-state tests stay green.
  - Sequencing (research record, 15 December 2026, at the maintainer's request via the monitoring session): honesty/UX batch after wave 15 (U8 parity gate), ahead of hibernation below; the permissions-tour tiers supply the privilege inputs.

- [~] Module hibernation: idle sleep with wake-on-first-request: **Progress (1.0.49):** `IdlePolicyCore` (30m default, 5m–24h/Never clamps, hard exemptions, conservative unknown-activity rule; 27 JVM tests) + Supervisor sleep substate (graceful stop, port-release verified, data untouched, STOPPED semantics preserved) + single-flight wake gate at the module-Open choke point with named budgets (5s target/15s cap) and explicit wake/sleep actions + settings (opt-in, default off) + a distinct Sleeping badge. Deferred honestly: direct-port/Caddy ingress wake bypass (needs a wake proxy outside Dashboard), native-app Sleeping rendering, per-row savings display. Wave 17 safety rule (coordination): catalog network daemons are direct-port-unreachable-gated, so the core now refuses auto-sleep for them (`direct-port`) until the gateway wake item lands — only background jobs (no port) can auto-sleep today. Real sleep→wake device cycle remains the check.
  - Definition (distinct from today's states): a sleeping element is process-stopped by policy after an idle window, state preserved on disk, auto-woken on first use — unlike Stopped (explicit/user or daemon down, StateOrderCore rank STOPPED, never auto-wakes), ServerPower wake-locks (device CPU/Wi-Fi power while jobs run, not per-module lifecycle), and the WakeOnLan relay (wakes other LAN computers, not this phone's modules). A pure core (IdlePolicyCore) decides sleep-eligibility per element type (network module daemon / background module job) from last activity (successful client request, health success, or job progress): proposed default threshold 30 minutes idle, configurable per element within 5 minutes–24 hours (plus Never), changes audit-logged.
  - Hibernate action: graceful Supervisor stop (TERM, grace period, then KILL) with the port-release verified and memory freed, on-disk data untouched and runtime state persisted where the module declares a state-preserved stop; only modules declaring safe-stop support are eligible by default — stateful database modules (Forgejo/Gitea/PostgreSQL) stay opt-in explicitly. Sleeping becomes a distinct StateOrderCore rank (healthy idle, after Starting, before Failing) with its own badge.
  - Wake on first request: networked sleeping modules wake through the ingress wake proxy — the first request starts the element single-flight (concurrent requests join the same wake, no thundering herd) inside a bounded wait (target cold-boot p95 <= 5 s on LAN for declared-light modules, hard cap 15 s with a named timeout error); non-networked elements wake on schedule/job trigger or app action. Wake failure returns a named error (never a silent hang), is audit-logged and metered, backs off before retry, and leaves the element Sleeping with the failure reason shown — never a Failing loop.
  - Badge and settings UI: a distinct "Sleeping" badge (icon + word, localized en/ar/pt) on dashboard cards and app rows, visually different from the gray Not-runnable badge, Stopped and Failing. App settings per element: hibernation on/off, idle-threshold preset/value within the range, and permanent exceptions enforced in the core (DNS/AdGuard, cluster-quorum/HA-critical services, the dashboard/MCP itself, and user-pinned never-sleep elements can never sleep whatever the threshold); battery/thermal guards (never hibernate during an active job/backup/update; on battery-saver or low battery, non-critical wakes defer with the named reason instead of starting; thermal throttling delays wake retries).
  - Audit and savings metrics: every sleep/wake/wake-failed event audit-logged with idle duration and reason; per-element and total savings metered and metric-exported — RAM-hours saved (sampled resident size x slept duration, labeled an estimate), runtime minutes saved against the always-on counterfactual, wake count and cold-boot latency histogram — shown on the module card/inspector.
  - Acceptance: IdlePolicyCore JVM tests (default/range clamping, threshold boundaries per element type, exception override, active-job guard, battery/thermal guards); Supervisor mock integration tests (port released, data intact, state-restored restart, single-flight concurrent wakes); dashboard-mock gateway test (sleeping module -> first request -> wake -> response within budget, wake failure -> named error) with Sleeping/Stopped/Not-runnable badge parity shots; BATTERY.md updated (sleeping elements hold no wake locks and power_status.server stays truthful, per the polling/power rule). Device check listed explicitly: a real module sleep -> first-request wake cycle on a phone with measured cold-boot latency and RAM before/after — never claimed from CI or remotely.
  - Sequencing (research record, 15 December 2026, at the maintainer's request via the monitoring session): P2 efficiency, opt-in default OFF until the device check passes on one light module; queue after wave 15 and the gray readiness badge above, before the 1.2 Accounts cluster tier, unless the execution station reorders with a stated reason. No code in the recording change.

- [~] Catalog requirement fields: declared conditions for readiness evaluation: **Progress (1.0.49):** optional schema shipped (`minPrivilege` root|shizuku, `prerequisites` ids, `needsPhoneStorage`) with tolerant AppDef parsing, Dashboard wiring into the existing core, and a governance test (known values, existing ids, acyclic). Honest audit result: ZERO of 29 catalog entries provably needs any condition today, so no entry declares a field yet and badges behave as wave 15; the core's owner tier gap is named (parsePrivilege has no owner tier).
  - Completes "Catalog readiness badge" above (ModuleReadinessCore + gray badges shipped in wave 15, but only the ABI condition can block today because apps.json declares no privilege/prerequisite/storage requirements yet): declare per-module requirement fields in the catalog schema — minimum privilege tier (plain / shizuku / owner / root, as applicable), supported ABI list, prerequisite module ids, and minimum free storage where relevant. Every field optional (absent = no condition, never a hard-coded module-id list in the core); the existing decision order abi > prereq > privilege > storage is unchanged.
  - Schema governance: the apps.json schema tests validate the new fields (known tiers, ABI values from the build targets, prerequisite ids that exist in the catalog, no cycles in the prerequisite graph); declare fields first only for modules whose install/run scripts genuinely require them today (audited from the scripts, not guessed), and update docs/MODULES-INVENTORY.md per entry as fields land.
  - Acceptance: ModuleReadinessCore JVM decision-table tests extended per new condition type (missing privilege blocks with the named reason, missing prerequisite blocks, and clearing the condition flips the badge live without an app update); dashboard + app shots of privilege/prerequisite gray badges including Arabic reason text; catalog schema tests green in CI; installed-but-blocked modules keep their data stated (existing behavior retained).
  - Sequencing (research proposal, 15 December 2026, after wave 16): a small schema + core batch that makes the shipped gray badge meaningful beyond ABI; queue after hibernation (wave-16 head) and before the 1.2 Accounts cluster tier unless the execution station reorders with a stated reason. No code in the recording change.

- [~] Hibernation wake for direct module access (gateway path): **Progress (1.0.49):** `ModuleWakeGateway` ships — per-port listener registered after verified sleep, single-flight wake composed with the dashboard flight, listener freed before the daemon binds, byte splice with half-close+caps, named audited failures with no retry loop (real-loopback JVM tests). Eligibility rewired: gateway-held/proven ports clear `direct-port`; manual sleep is the bootstrap that first proves a direct module. Direct clients arriving during the switch window are refused briefly (documented). Real direct-client device wake remains the check.
  - Completes "Module hibernation" above (IdlePolicyCore + Supervisor sleep substate + single-flight wake at the module-Open choke point + distinct Sleeping badge shipped in wave 16, with direct-port/Caddy ingress wake bypass and native-app Sleeping rendering deferred honestly there): requests arriving directly on a sleeping module's own port — LAN/tailnet clients that never pass through dashboard Open — must wake it through the ingress path (Caddy route hold / wake proxy in front of direct module ports) under the same single-flight discipline and cold-boot budgets (target p95 <= 5 s for declared-light modules, named 15 s hard cap), so direct clients neither hang nor fail spuriously while the module wakes.
  - Eligibility safety, before and after: until a module's direct ports sit behind the wake gateway, IdlePolicyCore treats it as not sleep-eligible (the conservative unknown-activity rule extended to reachability), so enabling hibernation can never strand direct clients; hard exemptions (DNS/AdGuard-class, HA-critical, dashboard/MCP itself, user-pinned) are unchanged. The native app renders the Sleeping state and badge on service rows with parity to the dashboard (distinct from gray Not-runnable and from Stopped), and per-row savings display where the dashboard shows them.
  - Acceptance: dashboard-mock gateway test (direct-port request to a sleeping module -> single wake -> response within budget; concurrent direct requests join one wake; wake failure -> named error plus audit record, element stays Sleeping with the reason shown, never a Failing loop); IdlePolicyCore JVM eligibility tests (direct-only module never sleeps, gateway-fronted module may); dashboard/app Sleeping parity shots including Arabic labels; existing hibernation tests stay green. Device check listed explicitly: a real direct client (e.g. a DNS query or tailnet hit on the module's own port) wakes it on a phone within the measured cold-boot budget — never claimed from CI or remotely.
  - Sequencing (research proposal, 15 December 2026, after wave 17): completes the hibernation item's named deferred tail; queue after wave 17 (catalog requirement fields, Cloud WebDAV client, DNS dashboard UI, Dashboard lazy init) and before the 1.2 Accounts cluster tier unless the execution station reorders with a stated reason. No code in the recording change.

- [~] Bottleneck report aggregator (central, metadata-only): schema v1 + dedup + summary delivery: **Progress (1.0.49):** first slice shipped — signed ingest via the `telemetry_report` MCP tool (schema-v1 allowlist validation in TelemetryCore), fingerprint dedup + 1-minute buckets, bounded SQLite snapshot store with retention pruning, v1 thresholds with 30-minute alert anti-flood, and summary/fingerprint/alerts endpoints for monitoring; dashboard pane and the 24h device resource soak remain. **Progress (client table, 15 December 2026):** `docs/TELEMETRY-AGGREGATOR.md` now carries the literal client-facing v1 table for WASL REP-3 / Sanad §21 alignment (fields, fixed enums, windows, caps, skew), confirmed against code and tightened where the doc had promised more than the parser enforced: `taskType` is now the fixed enum {build,test,deploy,runtime,sync,other} in core + MCP schema, future `startedAt` beyond the 300000 ms skew tolerance is refused at ingest (`skew:startedAt-future`), and the 4096-char payload cap is enforced at the ingest boundary (`payload-too-large`). The on-device end-to-end proof (signed report → duplicate resend → summary → monitoring wake path) remains NOT VERIFIED: the installed app (1.0.48) predates `telemetry_report` (main only, 658fe093), so the literal blocker is the pending app update on the device, named in TASK-002-47. **Progress (dashboard pane, 15 December 2026):** the pane remainder is built — a Bottleneck telemetry card in the Modules view (status filter open/critical/closed-candidate, window/total counts, p95, queue max, per-fingerprint detail toggle, 24 h alert count) with en/ar/pt keys and mock parity; the 24 h device resource soak remains the only named remainder of this item besides the TASK-002-47 proof.
  - Design standard: `docs/TELEMETRY-AGGREGATOR.md` (adopted 15 December 2026, inherited automatically by future projects). Lightweight reporters inside each project/tool (per-tool on/off switch) send metadata ONLY — task type, durations, error codes/signatures, queue depths, version — never file contents or secrets — to the central aggregator on this phone. Existing substrate reused, not duplicated: AuditCore Merkle-chained audit + SSE live stream, MetricsCore Prometheus RED exposition (same cardinality budget), ModuleReadinessCore admission patterns, cluster presence/Mosquitto module where relevant.
  - Schema v1 (allowlist, anything else rejected): {v, toolId, projectId, sessionId, taskType, startedAt, durationMs, outcome, errorCode, errorSignature, queueDepth, version, seq}. Fingerprint = SHA-256(toolId|taskType|errorCode|errorSignature|version-major.minor); 1-minute buckets (counts, failure rate, p50/p95/max, queue max) retained 7d, raw events 24h/50k cap, summaries 30d in local SQLite, disk-guard drops oldest buckets before summaries. Critical thresholds (v1 defaults): failures >= 20 AND rate >= 25% in 10 min, or p95 >= 2000 ms with >= 20 samples, or queue depth >= 100 in any minute; closed-candidate after two consecutive sub-threshold windows, owner-confirmed.
  - Transport (compared in the design doc; v1 recommendation): ingest rides the trusted MCP gateway (per-tool CA certificate identity = ACL + instant revocation, no new listener); Mosquitto retained-message profile is an optional local-LAN later slice (second trust stack, replay care); a dedicated signed endpoint is deferred (new surface). A disabled tool emits nothing (client switch mirrored server-side); a revoked tool is refused and audited.
  - Monitoring delivery + anti-flood: summary API (`GET /api/telemetry/fingerprints?status=open`, `GET /api/telemetry/fingerprint/<id>` with counts/p95/failure-rate/trend, `GET /api/telemetry/alerts?since=`) for the no-model monitor wait script; at most one alert per fingerprint per 30 min plus an hourly digest; lifecycle received -> deduped -> aggregated -> summarized/filtered -> delivered -> referred to owner session -> verified-closed by fingerprint drop. Automation boundary (binding): triage/referral may be automatic, but no merge/deploy/fix lands from a report alone — repairs go through each project's own gates.
  - Acceptance: flood test (1000 duplicate reports -> exactly one summary + one alert), disabled-tool silence test, revoked-tool rejection test, schema-rejection tests (payload/secret-shaped fields, oversize), threshold/wake anti-flood tests, closure-on-drop test — JVM/Node in CI; resource soak on device (ingest < 1% CPU idle, < 30 MB RAM attributable, 24h) before flip. Priority P2; queue after wave 21 product items unless reordered with reason. No code in the recording change.

- [~] Light emergency agent: pre-approved deterministic actions incl. message commands:
  - Concept (strict): an always-on very light agent on Phone Server whose ONLY job is emergency execution of pre-authored, pre-studied deterministic templates — it does not think, generate solutions, deploy, push code, or invent actions. Per scenario: pre-decided detection -> pre-decided ready-code action -> post-verification -> rollback or escalate to monitoring/user. Inventory first (no duplication): monitor_resources.py dry scripts are monitoring-side only (not in this repo — phone runtime must not depend on them); BootWatchdog/alarms, ModuleWakeGateway, ServerService foreground lifecycle, MCP routine triggers and IdlePolicyCore already cover neighboring ground — this agent composes those seams with its own scenario templates and kill switch.
  - Runtime choice (compared with measured budgets in design): alarm-scheduled shell/python scripts vs a small Kotlin core inside ServerService vs a separate component. Recommended: pure-Kotlin EmergencyPolicyCore + Supervisor/PhoneControl execution seams ticked by AlarmManager (15-min class cadence, Doze-aware), because scheduling/lifecycle are Android-native and testable; separate process rejected (same kill fate, more RAM), shell/python rejected (interpreter scheduling unreliable under Doze/battery). Budget to prove on device: RAM <= 15 MB attributable, idle CPU < 0.5%, wakeups <= 4/hour idle, battery < 1%/day — measured 24h soak before flip; Android limits stated plainly (background kill, battery saver, reboot, force-stop identical to the listener item's table; force-stop = agent dead until user opens app, never promised otherwise).
  - Scenario template matrix (each: detection signal, action, verification, rollback, attempt cap, kill switch): disk full (check -> owner-scoped safe clean of temp/log classes only -> re-measure; never project data/databases/backups), memory/CPU pressure (check -> stop eligible non-critical modules per IdlePolicy exemptions -> re-measure), fallen service (bounded restart attempts <= 3/hour then escalate), gateway/AI down (port+log check -> ordered restart of that service only), database down (port+log check only, never touch data), network/modem cut (record + wait + periodic recheck, no config changes), critical battery (reduce periodicity, defer non-critical wakes). Every template ships dry-run/mock-proven first (no-effect drills) before live enablement.
  - Message-command expansion (binding example): the user messages natural commands and the agent executes ONLY pre-authored templates — e.g. "start the server on my wife's phone" results in a signed wake to her paired device via the cluster listener path, starting Phone Server there, and a brief status reply with the actual state. Channels compared with evidence: (primary) existing secure cluster messaging over paired mTLS (authenticated fingerprints, no new surface); (secondary) authenticated dashboard chat on this phone; (rejected as primary) SMS — Android restricts SMS receive/send to the default SMS app role and runtime permissions that a non-default app cannot rely on, with whitelist senders still requiring those grants. No open external channel is introduced.
  - Command language + security: deterministic grammar verb+object+device (start/stop/restart service, status, safe-clean, toggle module) parsed by a pure core — free-form or unparseable commands are refused politely, audit-logged, and never executed; no free execution, no code generation. Sender identity is authenticated by the existing pairing stack (cluster certificates / user key), per-device ACL (owner may command only their authorized devices; the wife's device accepts commands only from owner fingerprints explicitly allowed on it), signature + nonce + <=5 min expiry against replay, second confirmation required for dangerous verbs (stop/delete-class), full AuditCore logging, and an instant per-device + global kill switch operable from any owner device.
  - Acceptance: scenario drills in mock (each template: detect -> act -> verify -> rollback path, attempt caps, kill-switch effect immediate); message-command tests (wife-server example end-to-end in two-node mock or documented simulation: signed command -> wake -> service start -> brief status reply; unauthorized sender refused, replayed command refused, free-form text refused, expired command refused, offline queue delivers once on reconnect and drops+audits after expiry); resource soak measurement on device; zero destructive/deploy/push verbs exist in the template catalog (allowlist asserted by test). Device checks listed explicitly: real message-to-second-phone start cycle, real disk-full safe-clean with before/after df, fallen-service bounded restart — never claimed from CI. Priority P2, queued after the listener item (it reuses its wake path) unless reordered with reason. No code in the recording change.
  - **Progress (policy core slice, 15 December 2026):** `EmergencyPolicyCore` shipped pure — the seven-scenario matrix (disk safe-clean of temp/log classes only, memory pressure stopping only IdlePolicyCore-eligible modules, fallen-service bounded restart with escalation, gateway/AI single-service restart, database log-only, network record-and-recheck, critical-battery wake deferral), attempt caps with rolling-hour windows, an immediate kill switch, dry-run default, and the deterministic verb+object+device message grammar (six verbs only — no deploy/push/destroy exists in the catalog — dangerous verbs flagged for confirmation, free-form and unknown-device refusals named). JVM tests cover every scenario/cap/refusal. Remaining before `[x]`: the execution shell (ServerService tick + Supervisor/PhoneControl seams), message transport over the cluster listener path with sender authentication, mock scenario drills end-to-end, and the named device checks (real message-to-second-phone start cycle, real disk-full safe-clean with before/after df, fallen-service bounded restart) plus the 24 h resource soak — all NOT VERIFIED until they occur.

## High availability
- [x] Cluster reachability across networks: phones advertise every local IPv4 (Tailscale first), members persist alternate addresses,
  requests try them in order, and a member whose saved address died is recovered by probing pinned tailnet peers on port 8801 (1.0.13; fixes
  the OnePlus/vivo pair after a Wi-Fi change).
- [~] Choose what is HA per cluster node: leader election and promotion (automatic failover to the next online node, dashboard + MCP), plus
  an opt-in **single-active** mode that stops each follower's copy and starts it again when the node becomes leader, single-active is turned
  off, or the cluster goes away (1.0.14). The two-phone run still needs the phones to validate failover and the short outage.
- [x] Real per-app HA placement: each HA app stores a chosen primary phone on every member (synced over `/api/ha`), `HaCore.owner` keeps it
  on the primary while that phone answered within 90 seconds and otherwise falls back to the smallest online id, the primary reclaims it
  when it returns, and the cluster page lets the user pick the phone per app (1.0.15; two-phone acceptance remains). Cluster leave now tells
  every member before clearing local state and reports `told`/`failed`, and per-peer `lastSeen` keeps keepalive from trusting a silent phone
  (1.0.15).

- [~] Nearby-device cluster join: private discovery with owner-approved signed requests: **Progress (1.0.49):** both privacy gates default OFF (discoverable advertises only while on; accept-joins refuses loudly/audited with no pending entry while off; paired members unaffected), signed expiring anti-replay join requests verified before any pending (ECDSA over canonical bytes, channel-fingerprint binding, nonce single-use, rate limit — `JoinGate` pure + 14 JVM tests), owner approval flow unchanged, revocation wipes pending+trust. Dashboard Nearby-devices card (toggles persisted via `POST /api/cluster/nearby`, discovered list, refusal banner) shipped. Two-phone discovery→approval→join and revoke device checks remain.
  - Builds on the mechanisms already shipped (no new transport or trust root): mDNS discovery (`Discovery` in Cluster.kt advertises `_phoneserver._tcp` and browses it on demand, the dashboard already lists discovered phones), the `/cluster/pair` flow (mTLS channel identity pinned by certificate fingerprint, verification code derived from both fingerprints, pending request visible on the target with a high-importance notification, approval there, polling to approved/rejected/expired, and `/cluster/remove` revocation), and manual host/port pairing, which stays unchanged. Discovery alone never joins anything.
  - Privacy gates, both default OFF: "Discoverable on this network" (advertise() registers only while on; off unregisters both service types so the phone is invisible to browsers) and "Accept join requests" (while off, pair requests are refused loudly with the accept-disabled reason, no pending entry is created, and the refusal is audit-logged). Already-paired members are unaffected by either toggle (heartbeat/replication continue; hiding stops only new discovery and requests).
  - Signed, expiring, anti-replay join request: the requester signs {target identity, requester fingerprint, nonce, expiry (<= 5 min), protocol} with its device identity key and presents it over the existing mTLS channel; the target verifies the signature against the channel-authenticated fingerprint, the expiry, a single-use nonce cache, and protocol match before any pending entry exists. Membership still requires explicit approval by the cluster owner/admin on the target device (pending list + verification-code comparison, as today) — there is no open or public join path, and the encrypted key exchange remains the existing pinned-certificate mTLS established at approval.
  - Lifecycle, safe rejection and revocation: pending requests expire server-side; every outcome is audit-logged with its named reason — unknown device, expired request, bad signature, replayed nonce, duplicate membership, self-pairing, accept-disabled, hidden, rate-limited — and shown in the pending/rejected list on the target until dismissed. Revocation through the existing remove flow immediately clears that fingerprint's pending requests and discovery trust and is audit-logged; re-joining after revocation requires a fresh signed request and fresh approval, never a silent restore.
  - Acceptance: pure-core JVM tests for request verification (valid signature, bad signature, expiry boundary, nonce replay, duplicate membership, toggles off, self-pairing); dashboard vm/mock tests (discovered device -> signed request -> pending -> approve -> member; hidden / accept-disabled / expired / bad-signature / duplicate rejections visible with reasons; revoke -> rejoin denied without new approval); dashboard + app settings parity for both toggles with localized labels (en/ar/pt). Heavy verification only in GitHub CI. Device checks listed explicitly: two real phones on one LAN run discover -> request -> approve -> join, hidden-mode invisibility, and a revoke/rejoin cycle — never claimed from CI or remotely.
  - Sequencing (research proposal, 15 December 2026, at the maintainer's request via the monitoring session): after wave 17, as the membership-trust foundation before the 1.2 Accounts cluster replication (signed phone-local accounts already ship; cluster replication must not precede trustworthy membership); queue before hibernation's direct-access wake unless the execution station reorders with a stated reason. No code in the recording change.

- [ ] Family Hub hosting on Phone Server (father primary, mother standby replica):
  - Phone-side hosting design for the Family Shield proposal (sections 2, 8, 11 of FAMILY_SHIELD_PROPOSAL_NOTES.md), adapted to this device only: the Phone Server hosts the family hub bundle — policy store, device/member registry, family sync over the existing cluster replication channel (mTLS peer copy), telemetry/sync over the existing Mosquitto MQTT module, audit through the existing Merkle-chained AuditCore + live audit stream, and vault state (hub policies, recovery key escrow) through the existing scheduled + cloud backups. Father's phone is the Primary hub (fast first-setup), mother's phone is the Standby replica elevated only through the existing HA lease/quorum (never a dual hub; standby-active semantics per proposal 3.4). A NAS/MiniPC hub host remains a future external design (proposal 6.8/11) and is explicitly out of scope for this device until a later item.
  - Roles map onto the existing account system without a parallel identity: father = admin, mother = operator with standby elevation only while HA lease holder, child = restricted own-status view, technician = delegated, expiring scoped access (AccountsCore roles admin/operator/viewer + MCP levels from the trusted-gateway item). Hub-critical components (DNS/AdGuard chain, MQTT broker, audit, hub itself) join the IdlePolicyCore never-sleep exemptions; hub exposure follows firewall presets only (LAN/Tailnet by default, public DENY).
  - Acceptance: in-repo hosting design recorded (topology, replica lag/failover semantics, vault escrow encrypted per the Cloud item, offline policy continuity with no Internet); JVM/mock tests for the role-mapping matrix including standby elevation only under HA lease and replica divergence detection; dashboard + app Hub card parity (Primary / Standby / Active / down states distinct, Arabic included); a vault-restore-to-spare-profile drill in the mock harness. Device check listed explicitly: a real father<->mother failover cycle on two phones (standby promotes with banner, policies intact, demotes on father return with no dual leaders) — never claimed from CI or remotely.
  - Sequencing (research proposal, 15 December 2026, at the maintainer's request via the monitoring session): after wave 18 (cluster-join trust) and the trusted MCP gateway item, before Accounts cluster replication (hub roles are its first consumer); NAS/MiniPC hosting is a separate later design item. No code in the recording change.

- [~] Permanent lightweight wake listener for cluster-triggered app start:
  - Inventory first (no duplication): ModuleWakeGateway already wakes sleeping MODULES through the dashboard Open choke point and direct ports (gateway listener per sleeping port); WakeOnLan only wakes other LAN computers; ServerService is the foreground service whose lifecycle follows UI close/process kill/force-stop; BootWatchdog + BootReceiver + periodic alarms exist for keepalive/boot; cluster presence today is mDNS discovery (_phoneserver._tcp) + HA lease/heartbeat + Mosquitto module. This item is materially different: a minimal always-listening component that survives the Phone Server UI/process being closed so cluster peers can wake the whole app — not module sleep, not LAN-PC wake.
  - Design: a dedicated-port lightweight listener (no collision with existing ports 8090/8091/8800/8801/1053 — exact port chosen in design review and recorded in BRANDING/ports inventory) running the smallest feasible component (separate lightweight process/service surface minimized to socket + verifier + starter, all DNS/business logic stays in ServerService), with automatic periodic re-arm (system alarm/worker re-checks listener liveness and revives it whenever Android permits). Wake protocol is small and signed: paired-cluster identity (existing device certificates), nonce + <=60 s expiry, source-scope check (LAN/tailnet only per firewall preset), replay cache — no open wake for arbitrary senders.
  - Honest Android limits table (recorded in BRANDING/design before build): UI closed but process alive = works; process killed by swipe/LMK = listener dies with the app, re-arm via alarm/worker gives minutes-scale revival, not instant; Force-Stop = everything stops until the user opens the app (impossible, stated plainly with battery-exemption/autostart guidance per OEM); reboot = deferred start via boot receiver/alarm subject to Android 12+ foreground-start restrictions; battery saver/Doze may defer alarms (inexact windows) — no false promises, and the dashboard shows the current reachability honestly.
  - Resource budget (measured, acceptance): listener RAM <= 8 MB, idle CPU < 0.5%, battery < 1%/day attributable, measured on device over 24h (dumpsys meminfo + batterystats) before flip; UI states Alive / Stopped / Needs-permission (battery exemption or OEM autostart) with remediation hints; every wake attempt audit-logged (sender fingerprint, nonce outcome, result) into AuditCore.
  - Acceptance: JVM core tests for the wake-protocol verifier (valid, expired, replayed nonce, wrong signer, out-of-scope source all named refusals); listener lifecycle tests in mock (start/re-arm after simulated kill, port-conflict refusal); dashboard/app listener-state parity shots incl. Arabic; device checks listed explicitly per limits-table row (UI-closed wake, killed-process re-arm latency, force-stop honesty check, reboot path) — never claimed from CI. Sequencing: after the aggregator item; before Accounts cluster replication only if the execution station reorders with a stated reason. No code in the recording change.
  - Progress (receiver slice shipped by proxy execution, 15 December 2026): `WakeProtocolCore` (signed UDP protocol on the dedicated clear port 8899, SHA256withECDSA over the paired device key, 60 s expiry, single-use nonce cache, LAN/CGNAT source scope, signed ack; named refusals `unknown-device`/`expired`/`replay`/`bad-signature`/`cert-mismatch`/`unsupported-action`), `WakeListenerService` (separate `:wake` process, `specialUse` foreground service mirroring ServerService, heartbeat status file, port-conflict surfaces `bind-failed` instead of a crash loop, every attempt audit-logged via `Mcp.auditEvent` + Jobs line), re-arm from `ServerService.onCreate` (`WakeListenerService.ensure`, no-op unless enabled and a peer is paired), `GET/POST /api/wake-listener`, cluster-page wake card with en/ar/pt keys + mock parity, `WakeProtocolCoreTest` (valid/expired/replay/wrong-signer/unknown/cert-mismatch/scope/ack/state words) + `tests/wake-listener.test.cjs`. Remaining before `[x]`: sender-side trigger (paired phone sends the wake + verifies the ack), native-app state parity, lifecycle mock for kill/re-arm latency, and the device checks named above incl. the 24 h resource soak (RAM <= 8 MB, CPU < 0.5%, battery < 1%/day) — all NOT VERIFIED on device.
  - Progress (sender slice + kill/re-arm mock, 15 December 2026): `WakeClient` sends the signed wake to a paired phone by member id (tries every known peer address, 4 s ack budget each) and accepts the ack only when its certificate fingerprint-pins to that peer, the nonce echoes, and the signature verifies (`WakeProtocolCore.parseAck`; the listener ack now carries the receiver cert for pinning); `POST /api/wake/send` behind the dashboard session with audit, cluster member-card **Wake** button (en/ar/pt), mock `wake/send` + a mock lifecycle test (alive → stopped → re-armed alive, verified ack, unknown-peer refusal) exercising the dashboard-visible states. Still NOT VERIFIED on device: an actual cross-phone wake (sleeping phone woken by a paired phone), real kill → re-arm latency, native-app state parity, and the 24 h resource soak — the item stays `[~]` until that evidence exists. CI gate closed literally: Build #261 (run 49648604497 on `c1a7233020`) completed/success all jobs, monitoring-verified 15 December 2026; the mock lifecycle (alive → stopped → re-armed alive) is simulated only — real kill/re-arm latency and the 24 h soak remain the named device remainders. Native-app parity shipped 15 December 2026: the Android cluster screen's self card now shows the same wake-listener state word (alive / stopped / needs-permission with the battery-exemption remediation) from the same heartbeat status source, with en/ar/pt resources; on-device rendering remains NOT VERIFIED until the update installs.
  - Progress (offline multi-path wake, WAKE-OFFLINE, 22 December 2026): `WakePathsCore`/`WakeClient`/`WakeSmsCore`/`WakeNonceStore`/`WakeSmsReceiver`/`WakeTargets` add signed UDP → Wake-on-LAN magic packet (saved MAC) → signed SMS (saved number, sender certificate pinned, expiry + persisted replay guard) → optional local ADB (`am start`) in that order, with `prefer` override, honest `verified`/`sent`/`failed` attempt log, named next step and the force-stop limitation; peer certs are learned at pairing/authenticated cluster requests only when their DER fingerprint matches; `GET/POST/DELETE /api/wake/targets` store validated per-phone settings (removed with the member); dashboard and native cluster offline Wake stay enabled with progress/result details in EN/AR/PT; `WakePathsCoreTest` + `tests/wake-multipath.test.cjs` guard the rules (Node suite green locally). Device acceptance still owed: real UDP/WOL/SMS receive/FGS-start/ADB/force-stop checks and the 24 h soak.

## Requested 23 December 2026 — Aurora visual identity and next-generation interface

Programme: Aurora Adaptive (REQ-20261222-066). Source of truth for the baseline:
`docs/AURORA-BASELINE.md` (measured 24 December 2026). This extends the EXP2 /
Signal Console shell work - no duplicate entries; Aurora adds the token, motion
and living-state layers on top of the same shell, nav model and parity gates.

- [~] AURORA-00 Phase 0 baseline: inventory (28 web views, 9 Android activities,
  desktop surface), measured sizes (html 324,443 B gzip, inline script 997,004 B),
  duplication and risks recorded. Screenshots NOT VERIFIED (no browser run here).
- [x] AURORA-01 Token audit + parity extension: every skin token in one table,
  token-parity gate extended; acceptance: gate green, no new raw hex outside tokens.
- [x] AURORA-02 Motion tokens + reduced-motion: durations/easings as tokens,
  prefers-reduced-motion disables non-essential animation; acceptance: a11y test. **25 December 2026:** heartbeat animation uses `var(--nx-duration-normal)` and is disabled by `@media (prefers-reduced-motion: reduce)`; guarded by `tests/aurora-living.test.cjs`.
- [x] AURORA-03 Heartbeat: a living pulse driven only by real poll state; stopped
  services render flat. Acceptance: vm test proves no fake telemetry. **25 December 2026:** `paintAuroraCore` toggles `.flat` when `status.running === false` and uses only `d.status`/`d.services`; VM test proves flat stopped state and real metrics, no fake telemetry; rendered browser check NOT VERIFIED locally.
- [x] AURORA-04 Server Core visual: one status surface from /api/overview only. **25 December 2026:** Overview `#auroraCore` card renders status, services active/total, CPU, memory, storage, battery and uptime from `/api/overview` only (paintOverview -> paintAuroraCore); guarded by `tests/aurora-living.test.cjs`.
- [x] AURORA-05 Network viz from real discovery data (never invented nodes). **26 December 2026:** Network page card `#auroraNetCard`/`#auroraNetViz` rendered by `paintAuroraNetViz(d)` from `/api/network` only (`discovery.devices`, interfaces, ssid, gateway): real nodes with IP/name/sources/ports, gateway marker from real gateway IP, found=false devices marked stale with dashed link (no animation), honest empty/scanning states with zero invented nodes, cap 12 drawn nodes + "N more discovered" count, static text list alongside the SVG, token-only CSS with reduced-motion disabling flow animation, EN/AR/PT-BR copy; guarded by `tests/aurora-netviz.test.cjs` (VM empty/scanning/real/stale/cap tests); perf budgets re-measured. Rendered Chromium screenshot NOT VERIFIED locally.
- [x] AURORA-06 Living service cards: state ring from real daemon state (DEVICEUI pattern). **26 December 2026:** `moduleRingState(x)` maps real module fields only (installed/enabled/readiness/state → absent/off/blocked/running/starting/sleeping/error/stopped/unknown); `modCard` exposes it as `data-state` on the card; token-only CSS rings the decorative avatar (DEVICEUI pattern, text badges remain accessible state) with breathing only for running and reduced-motion disabling it; guarded by `tests/aurora-service-cards.test.cjs` (pure VM mapping + ring selectors/tokens/reduced motion). Rendered Chromium check NOT VERIFIED locally.
- [x] AURORA-07 Telemetry strip: RED metrics already exposed, rendered honestly. **26 December 2026:** Diagnostics card `#auroraRedCard`/`#auroraRedStrip` fetches `/api/metrics` (`apiBase() + metrics`) and parses the existing `phoneserver_http_requests_total` + `phoneserver_http_request_duration_seconds` histogram families via pure `parseRedMetrics(text)` and `redStripHtml(m, error)`: total requests, 5xx server errors + ratio, per-route rows, p95 shown as bucket upper bound (`≤` ms/s or honest `over 10 s` when +Inf, never interpolated), avg from sum/count; empty and unavailable states honest; token-only CSS; EN/AR/PT-BR copy; guarded by `tests/aurora-red-telemetry.test.cjs` (VM parser/renderer + wiring tests). Perf budgets re-measured. Rendered Chromium check NOT VERIFIED locally.
- [x] AURORA-08 Wake-Up Listener viz linked to Runtime Guardian (REQ-083). **26 December 2026:** wake card gains `#auroraWakeViz` rendered by pure `wakeVizHtml(w, g)` from the existing real endpoints `/api/wake-listener` and `/api/phone/guardian` (same wakePaint): listener state (alive/needs-permission/stopped/bind-failed), real UDP port (never invented when absent), battery-exemption flag, paired peers, last wake/path/refusal, Runtime Guardian server + watchdog state and guardian wakeListener state; unavailable state honest; token-only CSS ring with reduced-motion guard; EN/AR/PT-BR copy; guards `tests/aurora-wake-viz.test.cjs` + existing guardian/wake suites. Rendered Chromium check NOT VERIFIED locally.
- [x] AURORA-09 Dashboard shell polish within existing budgets. **26 December 2026:** token-only polish for the seven-section shell: thin/stable sidebar nav scrolling with overscroll containment and scroll-margin on anchors, consistent var(--nx-accent) focus-visible rings on top/sidebar/mobile-bar controls, 44px minimum nav touch targets, balanced page-head wrapping, reduced-motion transition off; no HTML/JS churn or budget growth (CSS-only). Guarded by `tests/aurora-shell-polish.test.cjs`. Rendered Chromium screenshot matrix for shell states remains NOT VERIFIED / BLOCKED locally (no Chromium/Playwright browser binary; visual.yml weekly gate).
- [x] AURORA-10 Modules surface polish. **27 December 2026:** per-surface gaps on top of LIVING-5 —
  `.card.mod` shrink-safe (`min-width: 0`), `.mod-head` wraps, module buttons get the token
  focus ring; guarded by `tests/aurora-surfaces.test.cjs`. Rendered QA NOT VERIFIED (no browser here).
- [x] AURORA-11 Files surface. **27 December 2026:** `.file-list .btn` joins the 44px touch-target
  rule; guarded by `tests/aurora-surfaces.test.cjs`. Rendered QA NOT VERIFIED.
- [x] AURORA-12 Devices & Communications surface (with MSC-R1). **27 December 2026:** `#commsList` /
  `#commsDevices` shrink-safe with wrapped names, 44px actions and token focus rings (links
  included); guarded by `tests/aurora-surfaces.test.cjs`. Rendered QA NOT VERIFIED.
- [x] AURORA-13 Settings surface. **27 December 2026:** `.settings-pane` shrink-safe with 44px
  actions and token focus ring, completing the LIVING-5 settings sweep; guarded by
  `tests/aurora-surfaces.test.cjs`. Rendered QA NOT VERIFIED.
- [x] AURORA-14 Android token parity (UiTokens follows the web identity). **27 December 2026:**
  pure `SkinPaletteCore` maps the resolved `AppearanceCore` skin to the documented web identity
  roles (ps-light/ps-dark/oled exact; other skins to the nearest light/dark palette; unknown
  falls back by dark flag), and `Palette.create(..., skin)` applies background/accent/text over
  the curated base before the optional dynamic mapping (dynamic colour still wins per-device).
  `MobileUi.palette` passes the resolved skin. Guards: JVM `SkinPaletteCoreTest`. Acceptance
  caveat: Main/Settings rendered shots NOT VERIFIED (no device on this host); liteDebug verified
  by CI. `docs/BRANDING.md` identity section updated in the same change.
- [x] AURORA-15 Desktop surface polish (DESKTOP2 link). **27 December 2026:** Desktop app About & updates surface present (`desktop/src/ui.html` `#about` + `#aboutVersion`, publisher, manual-only update notice, "Check for updates on GitHub" releases link) with `tests/desktop-about.test.cjs` guard green. Device/Windows visual QA NOT VERIFIED on this host.
- [ ] AURORA-16 Perf gate: screenshot matrix (360/412, EN/AR, light/dark) + budgets
  stay green; evidence committed, never claimed without a run.
  **27 December 2026 (CI gate):** Visual workflow green on my-main HEAD `557439c`
  (Build `52287555302` success, Visual `52287647825` success) after AURORA-16
  touch-target fixes (`4153572`, `557439c`). This confirms the automated visual
  gate/budgets pass in CI for that commit; screenshot artifacts are uploaded by
  the workflow run, but human screenshot-matrix review (360/412, EN/AR, light/dark)
  and device/Chromium visual QA remain NOT VERIFIED / BLOCKED on this host.

## Requested 26 December 2026 — Living Control Surface (REQ-20261223-179)

Owner mission phases 1–7; audit/plan/evidence in `docs/LIVING-CONTROL-SURFACE-AUDIT.md` and
`docs/LIVING-CONTROL-SURFACE.md`. Extends Aurora/EXP2/CP-R2, no parallel dashboard.

- [x] LIVING-1 Phase 1 Audit (26 December 2026): measured web/Android/desktop inventory, token/nav/
  duplication audit, recorded gaps and phase acceptance gates; visual QA (Chromium/Playwright and
  Android device) remains BLOCKED / NOT VERIFIED on this Linux host. Guarded by
  `tests/living-surface.test.cjs`.
- [x] LIVING-2 Phase 2 Design Foundation (26 December 2026): canonical `tokens.json` extended
  with semantic `--state-*` aliases (idle/loading/active/inactive/stopped/starting/stopping/
  degraded/failed/unavailable/disconnected), `--focus-ring`, motion/easing aliases, elevation
  0–5, typography aliases, complete spacing 1–12 + content/section/component gaps; generated
  `dashboard.css`/`tokens.css` regenerated (`tools/design-tokens.cjs --write`) and
  `docs/LIVING-CONTROL-SURFACE.md` style guide + `tests/living-surface.test.cjs` drift guard;
  AURORA-TOKENS counts updated. No raw literals added to components.
- [x] LIVING-3 Phase 3 Core Shell (26 December 2026, for v1.3.0): canonical seven-section
  navigation/toolbar/dialog shell audited unchanged (REQ-140 shell, shell modes, RTL logical
  properties); added the Living Surface (`#livingSurface`) at the top of Overview — read-only
  cards for connected devices (cluster poll), pending notifications (`alerts/inbox` unread),
  AI model state (`ai`) and pending jobs (overview payload), each painting an honest NX stale
  state on failure and never invented values; token-only CSS (`--nx-*`, one column at 360px,
  RTL-safe); EN/AR/PT-BR `living.*` keys guarded by `tests/living-surface.test.cjs`. Rendered
  Chromium navigation screenshots remain BLOCKED / NOT VERIFIED on this host.
- [x] LIVING-4 Phase 4 Overview (27 December 2026, for v1.3.0): Living Surface extended with a
  live activity card (derived only from real overview services/job state — no invented events, honest
  calm/empty state) and quick-operations navigation (Modules/Devices/Updates/Settings) using existing
  dashboard actions; no new endpoints, token-only CSS, EN/AR/PT-BR keys. Visual/Chromium screenshots
  remain BLOCKED / NOT VERIFIED on this host.
- [x] LIVING-5 Phase 5 Feature Screens (27 December 2026, for v1.3.0): token-only polish slice for
  Modules/Files/Devices/Settings (focus rings via `--nx-focus-ring`, 44px touch targets, token
  spacing, RTL logical properties, `overflow-wrap: anywhere` for long names, reduced-motion
  transition off) with no DOM/action changes; guarded by `tests/living-phase5-polish.test.cjs`.
  Rendered Chromium/Android visual QA remains BLOCKED / NOT VERIFIED on this host.
- [x] LIVING-6 Phase 6 Motion & Feedback (27 December 2026, for v1.3.0): token-driven transitions
  on badges/notices/toasts/buttons using `--nx-motion-fast` + `--nx-easing-standard`, semantic
  state feedback preserved, and `prefers-reduced-motion: reduce` disables all of them plus the
  pending-pulse and toast pop; guarded by `tests/living-phase6-motion.test.cjs`. Rendered motion
  QA remains BLOCKED / NOT VERIFIED on this host.
- [x] LIVING-7 Phase 7 QA & Refinement (27 December 2026, for v1.3.0): QA guard
  `tests/living-phase7-qa.test.cjs` ties all LIVING phases together — roadmap/notes parity,
  token-only CSS (no raw hex), RTL logical properties, reduced-motion guards, a11y focus-ring
  tokens. Build CI green (run 52084258212 for b9c27eb) and Desktop CI green (run 52078084621).
  Rendered Chromium/Android screenshots remain BLOCKED / NOT VERIFIED on this host (no
  browser/device); visual-QA limitation recorded honestly per REQ-179 phase gates.

## PhotoRec recovery integration (REQ-20261223-160)

- [x] PHOTOREC-0 Phase A feasibility + design (26 December 2026): `docs/PHOTOREC-INTEGRATION.md`
  cites official Alpine aarch64 `testdisk` package evidence (v3.20/v3.22 `7.2-r1` main
  aarch64, edge `7.2-r4` main aarch64, GPL-2.0-or-later, source URLs), records CLI execution
  and `/dev/block` enumeration as NOT VERIFIED in the sandbox (no proot/Alpine/device; host
  `/dev/block` Permission denied; host lacks photorec/testdisk), and recommends GO with
  image-file mode first (no root) + install-on-demand module, raw block mode as a later
  privileged opt-in, TestDisk repair deferred as a separate dangerous companion; safety
  rules read-only/explicit confirmation/no default internal partition scans/own-data-only
  disclaimer. Guarded by `tests/photorec-design.test.cjs`. No recovery executed on real devices.
- [x] PHOTOREC-1 Install-on-demand `photorec` module + no-root image-file scan flow. **27 December 2026:** complete — pure `PhotoRecCore` planner (image-file default; block mode requires explicit privilege+confirmation; 1.2x free-space guard; same-path/family guards; read-only argv planner, no process execution) + `PhotoRecCoreTest`; catalog `photorec` entry (toolOnly, pinned apk `testdisk`, install/uninstall on demand); `DashboardPhotoRecRoutes.kt` (`GET /api/photorec` real installed check, `POST /api/photorec/scan` dry-run read-only plan with confirmation/free-space/family guards, raw-block 403 deferral, `photorec.plan` audit + Jobs log); Files page `#photorecBox` form (mode/source/output/size/free space/families/confirmation/status/log); mock parity + tests 5/5 (`photorec-design`, `photorec-skeleton`, `photorec-ui`). Actual recovery execution and results gallery remain pending (dry-run only; no recovery on real devices; device check NOT VERIFIED).
  (device picker -> scan options -> output dir + free-space guard -> job with progress/log +
  cancel -> results gallery open/share), synthetic image test + mock parity.
  **26 December 2026 skeleton slice:** pure `PhotoRecCore` (default image-file mode, block mode
  requires explicit privilege + confirmation, 1.2x free-space guard, same-path/family guards,
  read-only argv planner with no process execution) + `PhotoRecCoreTest` + Node guard.
  **26 December 2026 implementation slice:** catalog `photorec` entry (`toolOnly`, pinned apk
  `testdisk`, install/uninstall on demand; Services skips daemons for toolOnly), resources/
  README/site entry; `GET /api/photorec` + `POST /api/photorec/scan` dry-run read-only plan with
  real installed check, confirmation/free-space/family guards, raw-block 403 deferral, audit
  `photorec.plan` and Jobs log; Files page `#photorecBox` form with mode/source/output/size/free
  space/families/confirmation and status/log; mock parity + tests. Actual recovery execution and
  results gallery of recovered files remain pending (dry-run only; no recovery on real devices;
  device check NOT VERIFIED).
- [ ] PHOTOREC-2 Privileged raw block-device mode (real root/privileged probe; fail closed;
  explicit double confirmation; never default-scan internal system partitions), device test
  separately labelled NOT VERIFIED until real evidence.
- [ ] PHOTOREC-3 TestDisk partition repair companion — deferred separate dangerous item.

## SMOOTH × Phone Server (REQ-20261223-163)

- [x] SMOOTH-P0 Phone-side Phase 0 audit (26 December 2026): `docs/SMOOTH-PHASE0-AUDIT.md`
  pins current baseline (local `62de641` / remote `12c0432`, tree `b940c192…`, CI Build
  `51955873804` success; spec baseline `1d3d934` superseded), verifies the spec files
  (Mcp/McpCore, NotificationInbox/NotificationRelayCore, Notify/NotifyCore,
  DashboardNotifyRoutes, Cluster, Http, guides/mcp+notifications, governance docs), records
  actual HTTP routes/auth model, MCP transport/tools/scopes, notification privacy core, and
  missing `phoneserver-smooth/v1` capabilities (QR pairing bootstrap, paired-desktop registry,
  versioned contract/capabilities, desktop live event stream, scoped taskbar actions, UI/i18n,
  Smooth-side integration). Audit only: no product code changes; device/Windows/QR checks
  NOT VERIFIED. Guarded by `tests/smooth-phase0-audit.test.cjs`.
- [x] SMOOTH mirror Phase 1 (REQ-20261229-006 Priority 1): contract docs
  (`PHONE-SERVER-PROTOCOL.md`, `PHONE-SERVER-SECURITY.md`,
  `PHONE-SERVER-PHASE1-ACCEPTANCE.md`, `PHONE-SERVER-PHASE1-TEST-PLAN.md`),
  `scripts/validate_contract_fixtures.py`, and the full
  `docs/fixtures/phoneserver-smooth/v1/` (32 JSON + README + `MANIFEST.sha256`)
  copied byte-for-byte from `AURES-DZ/smooth@001aa147` into `my-main`; verified
  `sha256sum -c MANIFEST.sha256` → 32/32 OK, fixture-set digest
  `f0d082f1f942424e52d73eadb0f75c682aa9262270e4f2270e90e7745fe3c6bf`,
  validator `719 checks, 0 failure(s)`; phone-side shared test
  `tests/smooth-phase1-fixture.test.cjs` 10/10 pass; pairing/registry design
  notes `docs/SMOOTH-PHASE1-PAIRING-DESIGN.md` added. Committed on `my-main`.
- [~] SMOOTH-1 `phoneserver-smooth/v1` QR pairing ticket + paired-desktop registry/scoped
  credential (reuse dashboard session + explicit confirmation + revocable scopes).
  Phase-1 mirror + design notes done. Phone-side SMOOTH-1 slice delivered (29 Dec 2026,
  `f220e3c` follow-up): `SmoothCore.kt` + `SmoothCoreTest.kt` (closed scope catalog,
  single-use ticket TTL≤5min/rate-limited/session-bound, scope intersection,
  registry revoke/rotate), `DashboardSmoothRoutes.kt` wired in `Dashboard.kt`
  (`GET/POST /api/smooth/pairing-ticket*`, `/api/smooth/registrations*`) gated by
  `authorized(r)`; audit ids/scopes only via `mcp.auditEvent` (no pairing code/secret).
  Mock parity in `tests/dashboard-mock/server.cjs` + `tests/smooth-routes.test.cjs` (4 pass).
  Connection/heartbeat slice (30 Dec 2026): `ConnectionStatus`/`ConnectionState`/`Heartbeat`
  + `PairingCore.recordConnection/getConnection/getConnectionByDevice/getActiveConnections/
  heartbeat` in `SmoothCore.kt` (5-min TTL, registration-gated, bounded 50-heartbeat history,
  no content in logs/audit); `POST /api/smooth/connection`, `GET /api/smooth/connection/{dev_*}`,
  `GET /api/smooth/connections`, `POST /api/smooth/heartbeat` in `DashboardSmoothRoutes.kt`
  with audit ids only; 4 JVM tests in `SmoothCoreTest.kt`, mock parity + `tests/smooth-routes.test.cjs`
  (5 pass); full Node suite 838 tests / 837 pass / 0 fail / 1 skip.
  DesktopCommand slice (30 Dec 2026): `SmoothCommandCore.kt` + `SmoothCommandCoreTest.kt`
  (closed five-action table `status.get|notification.dismiss|notification.clear|
  media.transport|taskbar.restore`, required_scope/device-scope/params/confirmation/
  expiry validation, `CommandCore` command_id idempotency), `POST /api/smooth/commands`
  in `DashboardSmoothRoutes.kt` with audit ids/status only; mock parity + command test
  in `tests/smooth-routes.test.cjs` (6 pass); full Node suite 839 / 838 pass / 0 fail / 1 skip.
  CommandResult slice (30 Dec 2026): `CommandResultInput`/`DesktopCommandResultCore`/`CommandResultCore`
  + 14 JVM tests, `POST /api/smooth/command-result` (audit `command.executed/denied/result`,
  ids/status only), mock+Node (7 pass); full Node 840/839/0/1.
  NotificationEvent/EventAck slice (30 Dec 2026): `SmoothNotificationCore.kt` (closed §5.8
  privacy/opt-in/redaction/dedup/loop/link/action + 60s dedup; §5.9 ack status/error_code/
  idempotency) + JVM tests, `POST /api/smooth/notification` + `POST /api/smooth/ack` (audit
  ids/modes/policy/priority/status only, never content), mock+Node (8 pass); full Node 841/840/0/1.
  CI-red fix (30 Dec 2026, run 52676201373): `StandardCharsets` import, secret drop in privacy,
  missing vs invalid ack error_code, unique ack_id per JVM test; standalone kotlinc + JUnit 27/0.
  Still pending: QR/UI flow, one-time credential vault issuance/storage, audit-chain endpoint,
  Windows/device end-to-end (NOT VERIFIED).
  CommandResult slice (30 Dec 2026): `CommandResultInput`/`DesktopCommandResultCore`/
  `CommandResultCore` in `SmoothCommandCore.kt` (closed status enum
  `ok|denied|failed|expired|unsupported`, error required when status != ok and forbidden
  when ok, bounded <=8 KiB result object, `expires_at` <= `completed_at`+600s, expired
  results rejected, known command/device mismatch rejected, `result_id` idempotent
  cache), `POST /api/smooth/command-result` in `DashboardSmoothRoutes.kt` (accepted
  ok audits `command.executed`, denied audits `command.denied`, ids/status only);
  14 JVM tests in `SmoothCommandResultCoreTest.kt`, mock parity + intake test in
  `tests/smooth-routes.test.cjs` (7 pass); full Node suite 840 / 839 pass / 0 fail / 1 skip.
  NOT VERIFIED on real device/browser/Windows/QR. Still pending: QR/UI flow, one-time
  credential issuance/storage in vault, notification/audit-chain protocol
  endpoints, end-to-end pairing with Smooth.
- [ ] SMOOTH-2 Desktop event/notification stream with privacy-core redaction, receiver-off
  default, replay/ack; mock parity + contract tests.
- [ ] SMOOTH-3 Smooth-repo integration (separate repository; not changed here in Phase 0).

## RAG (REQ-20261223-170)

- [x] RAG-0 Phase 1 study only (26 December 2026): `docs/RAG-STUDY.md` audits current fit
  (Mcp/McpCore, Http/Dashboard, Jobs, AiCore local chat models, Databases SQLite, project search,
  NotificationRelayCore/SensitiveDataCore redaction), verifies no existing embedding/vector/FTS
  code, recommends **GO: SQLite FTS5/BM25 baseline** with chunking+retrieval+rerank skeleton and
  citations, optional opt-in embeddings later (no heavy vector DB/cloud default), defines REST
  `/api/rag/ingest|query|sources|status|delete` and MCP `rag_*` tools, privacy/redaction rules,
  and next slice RAG-1. No product code changes; guarded by `tests/rag-study.test.cjs`.
- [x] RAG-1 Pure `RagCore` chunking/query/citation + app-private SQLite FTS5 (FTS4/LIKE fallback)
  index + `/api/rag/*` routes + MCP tools + mock parity/tests (no cloud/embeddings).
  **26 December 2026 (1.1.0):** `RagCore.kt` (deterministic chunking with heading/overlap/ids,
  secret-redacting normalizeQuery, safe FTS5/LIKE builders with escaping, citation + bounded topK)
  + `RagCoreTest`; `RagStore.kt` app-private SQLite index (FTS5/BM25 → FTS4 → LIKE fallback,
  explicit text-only ingest, redaction before storage, per-doc delete/clear, capability status);
  `DashboardRagRoutes.kt` `/api/rag/status|sources|ingest|query|delete|clear` with confirm gates
  and audit; MCP `rag_status/rag_sources/rag_query/rag_ingest/rag_delete` tools; mock parity in
  `tests/dashboard-mock` and `tests/rag-routes.test.cjs`. Explicit text ingest only in this slice
  (`path` is a metadata label; no filesystem crawl or root allowlist yet), extractive snippets
  only (no LLM/answer generation), embeddings reported unavailable; device/Chromium NOT VERIFIED.
- [x] RAG-2 Dashboard AI/RAG card (index status, confirmations, query with citations, delete/clear).
  **26 December 2026 (1.1.0):** AI → Local RAG tab (`#ragBox`) with capability status badge
  (`FTS5/FTS4/LIKE`, docs/chunks, embeddings unavailable), confirmed text ingest (`rag/ingest`),
  query with escaped citation cards and explicit `insufficientEvidence`, indexed sources with
  confirmed per-doc delete and confirmed clear-all; EN/AR/PT-BR catalogue keys; `tests/rag-ui.test.cjs`
  source/vm guards. No LLM/cloud calls; device/Chromium rendering NOT VERIFIED.
- [ ] RAG-3 Optional opt-in local/embedding path with real capability probe and device measurements
  (NOT VERIFIED until device evidence).

## Runtime Guardian & Always-On Availability

Owner directive REQ-20261223-083. Audit: `docs/RUNTIME-GUARDIAN-AUDIT.md` (P0, real files).
Hard rules: never defeat Force Stop, no hidden persistence, explicit user shutdown wins,
wake stays authenticated/replay-protected/rate-limited/redacted, unproven = NOT VERIFIED.

- [x] RG-P0 Audit of service/listeners/receivers/recovery (this section + audit doc).
  Note (24 Dec 2026): the GAPGS host session guardian (scripts/session_guardian.py --loop 60)
  died with a host restart and was manually restarted; cron cannot start it there. P5 owns
  the boot-integration decision and the exact limitation wording.
- [x] RG-P1 One guardian status projection (/api/guardian/status): boot, watchdog,
  supervisor, dead-man, wake listener - one honest JSON; tests green.
- [x] RG-P2 Honest states in UI: force-stop means nothing wakes the phone; every wake
  surface says so. Acceptance: copy tests en/ar/pt.
- [x] RG-P3 Watchdog re-arm audit: one-shot alarm re-armed on schedule; status shows
  armed/disarmed + last re-arm. Device check listed.
- [x] RG-P4 Wake-listener security re-verification: bind address, token, replay,
  rate limit, redacted logs - evidence before any change.
- [x] RG-P5 Boot/update integration: start guardians at boot where Android permits;
  document the host session-guardian limitation exactly (no fake claim).
- [ ] RG-P6 Device scenario: reboot -> server back (autostart on), evidence recorded.
- [ ] RG-P7 Device scenario: app kill (not force-stop) -> watchdog/wake recovery.
- [ ] RG-P8 Device scenario: force-stop -> stays down until opened (honest).
- [x] RG-P9 Dashboard guardian surface (Living UI link): one calm status card. **26 December 2026:** Overview card `#auroraGuardianCard`/`#auroraGuardianBody` rendered by pure `guardianCardHtml(g)` from the real local `/api/phone/guardian` projection (`api('phone/guardian', {local: true})`): Protected / Watchdog off / Server down badge, start-on-boot, watchdog armed/off, wakeListener state and the honest force-stop sentence; unavailable state honest; token-only CSS; EN/AR/PT-BR copy; guarded by `tests/guardian-card.test.cjs` + existing guardian suite. Rendered Chromium check NOT VERIFIED locally.
- [x] RG-P10 Release gate: all scenarios evidenced or NOT VERIFIED with reasons. **26 December 2026:** `docs/RG-P10-RELEASE-GATE.md` records RG-P6..P8 device scenarios as NOT VERIFIED with exact missing evidence (no device/adb/emulator), RG-P9 code CI-green (`f67f208` -> remote `8fdfa74bd098`, Build `51944356777` success; Chromium check NOT VERIFIED), and the honest gate closure; guarded by `tests/rg-p10-gate.test.cjs`.

## Agent chat — removal & re-integration (REQ-20261228-006 / 086 / 084)

- [x] Phase 1 radical removal (REQ-20261228-006, 28 December 2026): the previous agent-module integration (module catalog and resource entries, provider/lifecycle/chat routes and module-open/start-stop special cases, dashboard provider card and chat, MCP client snippet, dedicated guide and mocks) is deleted from the build/test tree; the items below are superseded history of that removed integration.
- [x] Phase 2 smart re-integration (REQ-20261228-006): one server-side contract (install/start/stop/status/health, default model, configured-provider-only catalog, keys only in the encrypted vault and never logged or displayed), a ChatGPT-like dashboard chat reusing the existing AI renderer (conversation list, new chat, streaming replies, stop, model picker limited to configured/free providers, markdown/code with copy, dark/light, Arabic RTL, 360px mobile-safe), one lifecycle contract across dashboard/MCP/API (`stopped/starting/running/failed` + reason) with audited start/stop actions and failure-only re-probe, a rewritten guide, and Node mock + JVM pure-core tests; device/browser verification stays NOT VERIFIED until a device run exists. **28 December 2026, Slice 1:** pure `OpenCodeCore` (one lifecycle, cached failure-only probe, configured-provider-only catalog, vault-key validation and free-first default) + minimal `OpenCode` runtime, `/api/opencode*` status/start/stop/provider routes, catalog/resource/README/site entries and JVM `OpenCodeCoreTest` landed. **28 December 2026, Slice 2:** OpenCode chat endpoints (`/api/opencode/sessions*`, `/api/opencode/chat-models`, SSE stream proxy, abort), dashboard OpenCode pane reusing the AI renderer (conversation list, new chat, streaming + stop, free-first configured model picker, markdown/code with copy, RTL, 360px), i18n keys `opencode.*` EN/AR/PT-BR, mock parity + `tests/opencode-chat.test.cjs` landed. **28 December 2026, Slice 3:** OpenCode lifecycle exposed through MCP (`opencode_status`/`opencode_catalog` read-only, `opencode_start`/`opencode_stop` write+audited) wired to `/api/opencode*`; MCP tool declarations in `McpCore.kt` + handling in `Mcp.kt`. All slices CI-green (Build + Visual via GitHub Actions API on pushed commits `0306439`, `4dcec8f`, `48b10a4`); device/browser verification remains NOT VERIFIED (no device/browser on this host).

- [x] OCUI-R1 OpenCode radical re-integration (REQ-20261223-086/129): **complete (27 December 2026):** one lifecycle contract — `OpenCodeCore.lifecycleStatus` maps wire states to `stopped/starting/running/failed`; `OpenCode.status` emits canonical `status` + `reason` + `defaultModel` on every response; idempotent `OpenCode.start`/`OpenCode.stop`; `POST /api/opencode/stop` and audited `POST /api/modules/opencode/start|stop` (moduleAction emits `opencode.start`/`opencode.stop`); MCP `module_action` accepts start/stop; exposed-default guarantee walks `FREE_LADDER`; session proxy (`listSessions`/`createSession`/`sessionMessages`/`sendChatMessage`/`abortSession`) behind `DashboardAiRoutes` chat/session/SSE routes. Tests: `tests/opencode-lifecycle.test.cjs` + `tests/opencode-chat.test.cjs` (8/8). Rendered/device QA remains NOT VERIFIED (no browser/device on this host). — `OpenCodeCore.lifecycleStatus` maps wire states to `stopped/starting/running/failed` and `OpenCode.status` adds canonical `status` + `reason` on every response (raw state/fields kept for compatibility); idempotent `OpenCode.start` and new `OpenCode.stop`; dashboard `POST /api/opencode/stop` and audited `POST /api/modules/opencode/start|stop` (moduleAction emits `opencode.start`/`opencode.stop`), MCP `module_action` schema accepts start/stop; exposed-default guarantee walks `FREE_LADDER` (tokenharbor deepseek:free -> opencode deepseek-free -> lightning-free) before generic free fallback, and UI shows canonical status + Stop OpenCode action. Tests: `tests/opencode-lifecycle.test.cjs` (mock idempotent start/stop), JVM `OpenCodeCoreTest` lifecycle/free-ladder. ChatGPT-like conversation/session UI slice landed 27 December 2026 (OCUI-1 below); full rendered/device review still open.

- [x] OCUI-0 Simplification audit (this section + `docs/OPENCODE-SIMPLIFICATION-AUDIT.md`):
  one catalog path (cache the working shape, re-probe on failure), no new chat engine.
  **27 December 2026:** `OpenCode.cachedFetchProviders` remembers the answering catalog
  path (`/provider` legacy vs `/api/provider` v2, via pure `OpenCodeCore.detectCatalogShape`)
  and re-probes both only when the cached path fails; the exact `fetchProviders` probe line
  and the status read-before-write ordering are unchanged. Guards: `tests/opencode-chat.test.cjs`,
  JVM `OpenCodeCoreTest` shape tests.
- [x] OCUI-1 ChatGPT-like OpenCode surface in the dashboard: conversation list, streaming
  replies, stop, new chat, model picker limited to configured providers, markdown/code
  with copy, dark/light, Arabic RTL, 360px. Acceptance: mock-backed node tests prove
  exclusion of unconfigured providers and no key in logs/responses; device answer
  NOT VERIFIED until tried on the phone. **27 December 2026:** session proxy in
  `OpenCode.kt` (`listSessions`/`createSession`/`sessionMessages`/`sendChatMessage`/
  `abortSession`, ready-only, Basic auth from the password file, model pinned to
  `OpenCodeCore.chatModels` = configured + free-only + strength-sorted) behind
  `DashboardAiRoutes` (`chat-models`, `sessions`, `messages`, `messages/stream` SSE, `abort`);
  dashboard `#openCodeBox` chat card reuses `md`/`esc`/`copyBtn` with EN/AR/PT-BR keys and
  360px/RTL CSS; mock parity in `tests/dashboard-mock/extras.cjs`; guards:
  `tests/opencode-chat.test.cjs` + JVM chat-helper tests. Real OpenCode answer and rendered
  visual QA remain NOT VERIFIED until a device/browser run (no device on this host).

## Immich ML opt-in (REQ-20261223-089)

- [x] IMML-0 Feasibility audit: `docs/IMMICH-ML-AUDIT.md` - ML is a separate service
  (server env already `IMMICH_MACHINE_LEARNING_ENABLED=false`), heavy on phone CPU;
  catalog services are unconditional, so the honest slice is a separate `immich-ml`
  entry + toggle. Default stays OFF. **26 December 2026:** implementation landed in IMML-1.
- [x] IMML-1 `immich-ml` companion entry (pinned image, oci driver) + card toggle with
  CPU/RAM/battery/heat warning; on = env true + ML URL + restart, off = restored default.
  Acceptance: catalog tests, mock round-trip, i18n parity; idle CPU/RAM measured on a
  device or marked NOT VERIFIED. **26 December 2026:** `immich-ml` catalog entry
  (`ghcr.io/immich-app/immich-machine-learning:v3.2.4`, oci, port 3003, openable false),
  resources/README/site entry; pure `ImmichMlCore` (default OFF, companion guard, env
  override true + `http://127.0.0.1:3003`, warning keys) + `ImmichMlCoreTest`; Config
  `immichMlEnabled` default false; Services applies env override only when companion +
  Immich are installed; `GET/POST /api/modules/immich/ml` with 409 guard, audit and
  Immich restart; Immich card toggle with heavy-resource warning; mock route + guards
  `tests/immich-ml.test.cjs`; EN/AR/PT-BR copy. Device idle CPU/RAM/battery/heat
  measurement remains NOT VERIFIED (no device/JDK; CI-only RULE-031).

- [~] Timed stop of the server (REQ-20261223-120): one unified service built from the existing pieces (Routines schedule rules/missed guard, BootWatchdog/AlarmManager pattern, BootReceiver, canonical `ServerService.stop/start`, DashboardSettingsRoutes, BackupScheduleCore due rule) with no parallel scheduler. **Progress (25 December 2026):** audit table `docs/TIMED-STOP-AUDIT.md`; pure `TimedStopCore` (daily/countdown/once, auto-resume 0–1440 min, 3 h missed-fire grace, audit-before-stop with fake-clock fire path) and single `TimedStop` executor + non-exported `TimedStopReceiver`; persisted Config defaults OFF, confirm-to-enable + validation + audit on `/api/settings` and `saveSection`, cancel disarms both alarms; re-arm from `BootReceiver` and `ServerService.onCreate`; exact-alarm-when-allowed else Doze-tolerant inexact fallback; dashboard card beside restart with lockout warning, EN/AR/PT-BR copy, mock parity; JVM `TimedStopCoreTest` + Node `tests/timed-stop.test.cjs`. Still to do: real-phone check that a scheduled stop fires, optional auto-resume restarts the service and a missed one-shot is skipped — timing on device is NOT VERIFIED.

## Interface & localisation
- [x] Poll renders update in place (POLLUX-R1, REQ-20261222-045): every `Polls.register`
  callback runs inside `keepScroll`, which restores the viewport and re-focuses the replaced
  element with `preventScroll`, so a background refresh never sends the reader back to the top;
  no poll re-routes or replaces the whole page. Device check: a long page left scrolled during a
  5 s refresh.
- [x] Owner signature and publisher metadata (SIGN-R1, REQ-20261222-053): the Windows exe embeds a
  version resource (CompanyName/Publisher "Mecheri Abdellatif", ProductName "Phone Server Desktop",
  LegalCopyright with the name and year) via build.rs and windows/version.rc; Authenticode runs in
  desktop.yml only when WINDOWS_SIGN_PFX_BASE64/WINDOWS_SIGN_PASSWORD exist (timestamped, temp pfx
  deleted, never faked, no certificate committed); credits name the publisher in the desktop UI,
  Android About and dashboard About. NOT VERIFIED until a Windows CI build is inspected.

- [~] Unified Communications section (MSC-R1, REQ-20261223-078, P0): one smart section for the
  cluster's calls, messages, notifications and devices (S1 Inbox · S2 Messages · S3 Calls ·
  S4 Notifications · S5 Devices · S6 Settings & Approvals), real data only, per-device
  attribution, stale never shown as live, RTL/360/412px, guarded+audited actions.
  **Phase 0 (24 December 2026):** audit committed in `docs/MSC-R1-PHASE0-AUDIT.md` - every
  capability mapped to its real file/route/permission/test (REAL/PARTIAL/MISSING), the
  normalized item contract and the Playwright evidence plan; `tests/msc-phase0.test.cjs`
  pins the map. P1 landed: pure `CommsCore` + `CommsCoreTest`
  (normalize/merge/stale/redaction, no route reads it yet); P2a landed: `GET /api/phone/comms` normalized merge over this phone (mock + guards);
  P2b landed: cluster merge route with stale marking and honest offline peers. P2c landed: Communications section (#comms) with the unified Inbox over the cluster route. P4 landed: sub-navigation to the real panes + listener-disabled banner. P5 landed: aggregate + retention header. **25 December 2026 (S1):** Inbox filters completed — server-side `direction` filter on both comms routes (Missed), Missed/Alerts options in spec order, the kind filter now carries its own `comms.kind` label (was the SMS minimization key), and search is debounced on input; mock parity updated (`tests/msc-comms.test.cjs`). **S6 retention (25 December 2026):** `NotificationInboxCore.retentionConfig` validates days (1–365), stored cap (50–2000) and per-app cap (5–500, ≤ total); `NotificationInbox.retention/saveRetention` persist it in prefs and capture/prune use the persisted config; `GET/POST /api/phone/comms/retention` (audited `comms.retention.set`) and the Communications retention card in EN/AR/PT-BR with mock parity; JVM `NotificationInboxCoreTest.retentionConfigValidatesBoundsAndKeepsBase`. Still to do: call-log/SMS retention and approval shortcuts/audit list in S6. **S5 devices (25 December 2026):** Communications shows a card per cluster phone (from the comms device list + live cluster payload) with online/offline badge, model version, battery, last seen, call state, per-device unread and missed counts, and actions This phone only / Device details / Refresh; honest empty state; EN/AR/PT-BR keys; source + mock checks pinned in `tests/msc-comms.test.cjs`. Still to do: wake action and per-device capability/permission badges in the card (needs comms-scoped capability route). **Honest residual acceptance check in `docs/MSC-R1-RESIDUAL.md` (all 15 spec criteria with MET/PARTIAL/NOT VERIFIED + evidence; **REQ-078 stays [~]**, not closed until device check and rendered matrix are green). **Playwright comms matrix (25 December 2026):** `visual-check.cjs` now runs `runCommsMatrix` after the SWR gate — 360/412px x ar/en (RTL direction asserted) x light/dark x six comms screens (inbox, messages, calls, notifications, devices, settings), checking horizontal overflow, visible view, broken `undefined`/`[object Object]` text, console/page errors and failed requests per cell; screenshots saved as `comms-<screen>-<w>-<lang>-<theme>.png` CI artifacts and failures join the browser-report issues gate. Source guards in `tests/msc-comms.test.cjs`; the browser verdict is the weekly `visual.yml` run (no Chromium locally — rendered matrix NOT VERIFIED until CI runs).
- [x] IPCam speaker and listening volume (IPCAVOL-R1, REQ-20261222-058): pure `VolumeCore`
  (named streams, 0-100), a validating volume route with readback, IPCam sliders for the phone
  speaker (with mute) and the browser's own listening gain (persisted), and an optional
  per-announcement volume that restores afterwards. NOT VERIFIED on a real speaker.
- [~] SECMON-R1 security monitoring baseline (REQ-20261223-079): reproducible baseline
  `tools/secmon-baseline.mjs` (secret patterns, manifest exported/permission inventory, Gradle
  dependencies, workflow SHA pins + gitleaks gate) and findings register
  `docs/SECMON-R1-BASELINE.md` (SEC-001..SEC-007 with severity, evidence, remediation, status;
  Arabic summary; standing rule; honest limits: no local gitleaks binary, advisory DB scan
  NOT RUN locally). CI guard added: `build.yml` checks job runs `tools/secmon-baseline.mjs` and the periodic report is `docs/SECMON-R1-REPORT-20261225.md` (Arabic summary, decisions needed, honest limits). Guarded by `tests/secmon-baseline.test.cjs`. Still to do: CI advisory
  scan + Gradle verification metadata (SEC-004), cleartext-network-config review (SEC-001)
  and periodic report schedule.
- [x] Outside-connection alerts (REQ-20261223-087, SECMON-R1 first slice): pure
  `ConnectionGuardCore` classifier (loopback/LAN/CGNAT allowed; public/unknown alert),
  ip|port dedupe + 1 h cooldown through the existing Alerts gate, `connAlertsEnabled`
  toggle in Settings. External-attempt device test NOT VERIFIED. Verification closure evidence recorded in `docs/ALERTS-VERIFICATION.md` (classifier/route/UI checks, 11/11 tests).
- [~] View-only mirror cast (REQ-20261223-076): history re-verified 24 December 2026 -
  `MediaProjection` exists only in docs across all commits, never in code, so this is a
  new 1.1.0 feature, not a re-merge. Landed: pure `MirrorCastCore` consent state machine
  + `MirrorCastCoreTest`. **Blocked:** the Android capture service (consent -> FGS ->
  VirtualDisplay -> encoder -> stream) needs a real device to verify; input control
  stays deferred to 2.0.x per RELEASE-1.1.0-PLAN.
- [x] Desktop parity audit (DESKTOP2-R0, REQ-20261222-054): `docs/DESKTOP-PARITY-AUDIT.md`
  maps the desktop build (webcam, MacroPads, pairing) against every phone/dashboard
  capability with gaps, priorities and the DESKTOP2-R1..R4 plan. Read-only; no app code
  changed. `tests/desktop-parity.test.cjs` pins it.
  **R2 progress (26 December 2026):** connection details card, multi-phone cluster picker and
  read-only desktop Files card/API (`/desktop/v1/files`, `/desktop/v1/files/download`, local
  `/api/files` + `/api/file`) landed with `tests/desktop-cluster.test.cjs`,
  `tests/desktop-connection.test.cjs` and `tests/desktop-files.test.cjs`. Talk controls, phone
  settings read-only view and AUDIOQ display remain; desktop Rust is verified only by CI
  (Linux/Windows checks), rendered UI NOT VERIFIED on this host.
- [x] Phone-friendly tables (MOBILEUI-R2, REQ-20261222-059): at ≤640px one scroller with a sticky
  first column, a scroll fade affordance, wrapped text, end-aligned numbers and 44px targets;
  semantic tables kept, desktop layout unchanged. Rendered widths NOT VERIFIED (no browser run).
- [x] IPCam push-to-talk to the phone speaker (IPCTALK-R1, REQ-20261222-063): explicit-press
  capture only (mono 16 kHz, echo-cancelled), bounded sequenced chunks over the authenticated
  camera route, AudioTrack playback from a drop-oldest jitter buffer, everything released on
  let-go. Two-way audio NOT VERIFIED on a real phone. **25 December 2026 regression fix:** hoisted `talkRate`/`talkBitrate` out of the `if (talkBtnEl)` block (ReferenceError on every press) and replaced the invalid `createScriptProcessor(1600)` with the power-of-two 1024-sample buffer; VM regression in `tests/ipcam-talk.test.cjs` (NOTES entry added).
- [x] Talk audio quality and transport control (AUDIOQ-R1, REQ-20261222-064): pure
  `AudioQualityCore` (profiles, clamped custom rates/bitrate, AAC only when reported,
  guarantee always selects the reliable transport, checksum framing) plus IPCam selectors
  with live drop stats. Real loss/quality NOT VERIFIED on a phone.
- [x] Arabic for the Android app with Latin digits.
- [~] Arabic for the web dashboard, the website **and every guide page** (in-dashboard setup guides and the public guides), with a full
  RTL/phone-fit pass (open; English remains the base catalogue). 1.0.13 shipped the dashboard sidebar and signature in Arabic; 1.0.14 adds
  the Device administrator, project-token, single-active HA and network-naming copy in English, Arabic and Portuguese; 1.0.21 adds Arabic
  website routes (`site/ar/`, index and FAQ, RTL) with the language selector, `hreflang` and sitemap updated. Still to do: guide page bodies
  and the in-dashboard guide copy. (Canonical guides/i18n programme: "Unified guides and
  onboarding" in 1.1 → 1.2; this item is its language/RTL execution detail.)
  **Progress (23 December 2026):** every static English literal in `dashboard.html` that is user
  copy now carries a catalogue key in en/ar/pt-BR (the shell, all 24 page bodies, dialogs and
  forms; ~270 new keys, existing keys reused instead of duplicated), and `translatePage` also
  localizes `data-i18n-placeholder`; the JS-rendered copy (cards, tables, toasts built in template
  literals) is the remaining sweep.
- [x] Cloudflare Solver card fits phones; update card shows what's new.
- [x] Module catalog sorted by category with a category filter and search (1.0.8).
- [x] Module categories are declared once in `apps.json`: the dashboard, the module filter and the Android app library group the same way,
  with category headings that hide when a search or filter empties them (1.0.12).
- [x] Sidebar/split navigation uses one remembered accordion group; Settings was split into five tabs in 1.0.12, and 1.0.13 gives
  **Updates** its own System page so update links no longer detour through Settings (Settings keeps Server, Appearance, Backup and
  Recovery).
- [x] The maintainer signature is visible in the sidebar footer, the dock strip, the Android home screen and **Settings → Server → About**,
  labelled "Maintained by" so it never reads like the signed-in user (1.0.13).
- [x] A labelled language picker (English, العربية, Português) in the dashboard sidebar; changing it retranslates the sidebar entries and
  signature and applies RTL immediately (1.0.13).
- [x] Toggling a module on or off redraws its card without moving the page scroll or dropping keyboard focus (1.0.13).
- [x] Installed modules lead the Apps list in an **Installed** group next to **Update all**; categories group the remaining catalogue and
  filtered results sort installed first (1.0.13).
- [x] Direct Share page: Phone Server brand, one custom **Choose files** control, selection summary, visible one-time-invitation fallback
  when discovery is unavailable, informational LAN-only note, and same-tab opening in the Android WebView (1.0.12).
- [x] Dock status strip: blinking orange when an update is waiting, green when current, red on failure, plus app/tool download and backup
  progress, cluster size and HA leader state (1.0.8).
- [x] Settings → Services & connections: dashboard/SSH/web/Tailscale/tunnel/MCP/cluster/DNS/backup addresses, state dots, copy buttons (1.0.8).
- [x] Safe module connection details: no credentials in polled notices or routine logs (`SensitiveDataCore.redactLog`); one explicit
  no-store reveal per module with a label and resolved username, English/Arabic/Portuguese copy, and coverage for AdGuard, Stalwart,
  Syncthing, Ntfy, Radicale, MinIO, Grafana, Mosquitto, Vaultwarden, qBittorrent and aria2 (1.0.15; real generated-password check pending on
  a phone with those modules installed).
- [x] Unified module guides and card actions: Start/Pause (`modRunBtn`) and one `modGuideBtn` per card, persistent start/stop, installed
  modules grouped into Updates/Running/Stopped with update state in every group, and `i18n.ar.description` on all 25 `apps.json` entries
  rendered per the selected dashboard language (1.0.15; on-device visual pass pending).
- [x] Repair sidebar icon/footer rendering, Android Settings → Updates routing and dock cluster/peer status: the nav scrolls under a sticky
  footer without the doubled border, the collapse chevron rotates, `DashboardActivity.pages` includes `updates`, and the dock cluster tile
  shows peer reachability and leader state from a 30 s cached `membersJson()` (1.0.15; Android/dock appearance pending).
- [x] Firewall redesign with coverage/exposure explanation, safe guided baselines and rule simulation: `FirewallCore` gains scopes, presets
  and `simulate`, allow-only presets keep deny precedence, module ports are listed with exposure, the page shows cover cards and an
  unsaved-changes verdict, and unrooted Android enforcement limits stay explicit (1.0.15; on-phone reachability pending).

## Repository & public identity
- [x] GitHub repo page rebuild (REQ-20261229-020, 30 December 2026): `README.md` rebuilt on `my-main` around the Aurora palette with dark/light hero, Release 1.2.1 / Build / Visual / GPL-3.0 / Android / No-root badges, 1.2.1 notes (stale 1.2.0 claim removed), OpenCode + SMOOTH-1 (in progress, honest) sections, curated real screenshots from `docs/screenshots/` and `docs/audit/`, architecture SVG, quickstart, ports, all 41 footprint rows from `resources.json`, docs index, security and Arabic summary; repo description refreshed and topics expanded 3 → 20 via GitHub API (homepage kept at `https://aures-dz.github.io/phone-server/`); canonical GPL-3.0 `LICENSE` on `my-main` diagnosed against default `main` (still old README + 709-byte proprietary LICENSE / `NOASSERTION`). Still open: owner-approved `my-main` → `main` sync so the default branch shows GPL-3.0 and the new README; social preview upload is manual (Settings → Social preview, `docs/logo/phone-server-social-preview-v2.png`); device/browser/QR NOT VERIFIED.
- [x] Audit the complete README/site/screenshots against the current Phone Server app: dashboard and phone stills were recaptured from the
  current mock, identity and author credit were corrected (built and maintained by Mecheri Abdellatif), stale 0.9.x copy is gone, the
  desktop companion, issue templates, guides, site and `llms.txt`/`llms-full.txt` carry the Phone Server name, and `.gitattributes` marks
  docs/site as documentation and native/vendor trees as vendored so GitHub language stats stay truthful (1.0.16; published in `v1.0.16` with
  the APK, llama runtimes and desktop archives).

- [~] Urgent homedroid root sweep: zero homedroid/HD/hdm outside two named exceptions: **Progress (1.0.49):** shipped-tree sweep executed — code/assets/scripts/workflows/tests renamed (guard test `tests/rename-guard.test.cjs` green locally), in-wave migrations landed (data folders renamed at boot when target absent, vault primary alias switched with assembled decrypt fallback, pairing salt v2 with documented re-pair, Direct Share channel v2, archive new-magic write with legacy-magic migration read, Mosquitto default user renamed, legacy guest bind removed); `HOMEDROID_*` workflow fallbacks remain until the first clean signed build (clean-slate item); device upgrade checks remain.
  - Radical user order (15 December 2026) superseding the old deferral-to-later-release policy in BRANDING item list 1-13: remove every `homedroid`/`HomeDroid` occurrence (any case) and derived `HD-`/`hdm_` tokens from code, UI, settings, scripts, workflows and tests, with migrations executed inside this wave (inventory in BRANDING, "Radical sweep inventory"). No blind replacement: each preserved identifier migrates safely in-wave — module data folders `/var/lib/homedroid-*` moved stopped with configs updated; `/mnt/homedroid` bind removed; `.homedroid-*` in-module markers read both then written new; vault/secret aliases decrypted and re-encrypted under `phoneserver_*` (adopting the PR-branch alias migration, no second scheme); shared-storage legacy folder legacy-rename code retired after in-wave migration; cluster pairing salt changed with a documented one-time re-pair; Direct Share channel version-bumped so old/new builds never mix; archive magic written under the new name with old-format read only as a one-time migration; Mosquitto default user renamed with installed-broker credential migration (no lockout); native patch internals and dev/marketing scripts renamed.
  - Legacy literals appear nowhere in the release tree: one-time migrators discover/assemble legacy names dynamically (filesystem scan / assembled segments, no literal in shipped code) and their segments are deleted in the following release. The only two exceptions shown literally to the user are: (1) GitHub `HOMEDROID_*` secrets until the maintainer creates `PHONE_SERVER_*` duplicates in repository settings (owner action tracked in the clean-slate item — signing must never break); (2) historical published release-asset names in logs/tests/docs, listed openly in BRANDING, never hidden.
  - Acceptance: a scripted grep guard in CI (tests) fails on any `homedroid` (case-insensitive) or derived `HD-`/`hdm_` token outside the two named exceptions; device checks on upgrade (installed module data intact and services start after folder moves, vault opens under the new alias, cluster re-pairing documented and working, MCP `ps_` token works, pre-sweep backup opens through the one-time migration and new backups open natively, Direct Share old/new isolation verified) plus a fresh-install check. Rollback is restore of the pre-sweep backup, documented in the wave notes.
  - Sequencing (research record, 15 December 2026, urgent by user order): executes immediately after the section-26 provider item in its own wave, coordinated with the clean-slate item below (owner secret duplicates first, then sweep + key swap in the same window); before 1.2 features. No code in the recording change.

## Guides & explanation
- [x] English in-dashboard step-by-step guides for the 1.0.8–1.0.11 additions: phone control, Shizuku (what it unlocks, safety, fallback),
  backup save-where and progress, dock strip colours, module categories, encrypted DNS (HTTPS/DoH/DoT, certificate steps, limits, DoT 8854),
  HA and MCP. Each says what it does, when to use it, what it needs and how to check it. `docs/guides/new-features.md` matches them
  (1.0.11), covers the 1.0.12 navigation groups, `apps.json` categories and Direct Share invitation fallback, and now also the 1.0.13
  standalone Updates page, About credit and installed-first module list.
- [~] Arabic for every in-dashboard guide and the public guide pages, with RTL/phone-fit; the Android app is translated, 1.0.21 adds the
  Arabic website index and FAQ (RTL), and the guide bodies remain English (requested 6 December 2026).
  (Canonical programme: "Unified guides and onboarding" in 1.1 → 1.2.)

## File Transfer hub (REQ-20261230-011) — release target 1.1
- [x] T1 File Transfer hub core: settings validation, sandboxed root mapping, PBKDF2 verifier generation, connection URLs and audit shaping (`FileTransferCore.kt` + 14 JVM tests, CI green `06af84c`).
- [x] T2 Go daemon (`native/filetransfer`): FTPS/FTP/WebDAV spec + service wiring, `gofmt`/`go vet` clean, `go test` 9/9, Build green (`8ca21fe`).
- [~] T3 API + dashboard UI + i18n: `GET/POST/DELETE /api/filetransfer/*` under `authorized(r)`, settings merge+restart, user create/rotate/delete with a one-time generated password (`Cache-Control: no-store`), bounded secret-free audit; dashboard module card + settings dialog; EN/AR/PT-BR strings; mock parity. API done, UI/i18n/mock in progress.
- [x] T4 SFTP audit + SMB decision: SFTP audited as public-key-only via existing sshd (host key `paths.sshHostKey`, logs `/api/logs?name=sshd`, no password DB); read-only SFTP not implemented (documented). SMB decision: not shipped (port 445 privileged on unrooted Android, no maintained unprivileged Go SMB server; WebDAV/FTPS cover mounts). Documented in `docs/FILE-TRANSFER.md`.
- [x] T5 docs/roadmap/status closure: ROADMAP/NOTES/status updated this change; handoff + roadmap-count --write/--check rerun; CI proof pending for fix commit (see NOTES). Device/real-client NOT VERIFIED. (v1.1.0)

## Nginx path proxy (REQ-20261230-021) — release target 1.1
- [x] T1 Pure policy core `NginxProxyCore.kt` + 12 JVM tests: route validation, longest-prefix selection, deterministic nginx config generation, reserved-port rejection, injection-safe prefixes, settings merge, route JSON round-trip.
- [x] T2 API + dashboard UI + i18n: `GET/POST/DELETE /api/nginx-proxy/{status,settings,routes}`, settings/route dialog, EN/AR/PT-BR keys (`nginxproxy.*`), mock parity in `tests/dashboard-mock/server.cjs` + `tests/dashboard-mock.test.cjs`, route snapshot refreshed (242 entries). Process supervision / starting the nginx binary on device is NOT wired (default off, `running` reports false until a binary exists) — NOT VERIFIED on device.
- [x] T3 docs/roadmap/status closure: NOTES entry, status.json, route snapshot (241 entries); CI Build 52890212697 green on `9b517c7`. Device process supervision / real nginx binary NOT VERIFIED. (v1.1.0)

## AdGuard custom block page (REQ-20261230-021) — release target 1.1
- [x] T1 Self-contained static block page `app/src/main/assets/blockpage/index.html`: calm shield identity, reassurance copy in EN/AR/PT-BR with RTL, auto dark/light + manual toggle, WCAG AA contrast and visible focus, `prefers-reduced-motion`, safe `textContent` domain display, no external URLs/CDNs/tracking, no JS required for core copy. `tests/blockpage.test.cjs` (4 tests) verifies self-containment, copy, escaping and catch-all serving on arbitrary hosts/paths.
- [x] T2 Nginx listener + settings + i18n: `NginxProxySettings.blockPageEnabled/blockPagePort/blockPageBind` (default off, high port 8088, reserved/privileged/collision rejection), catch-all `server` block with `root`/`try_files /index.html =404`, `Config.kt` prefs, `Paths.kt` `blockPageRoot`, dashboard controls + EN/AR/PT-BR keys, mock parity. AdGuard `AdGuardHome.yaml` `filtering.blocking_mode: custom_ip` safe patch is NOT wired yet; port 80 on unrooted Android remains unavailable.
- [ ] T3 docs/roadmap/status closure, AdGuard YAML integration, and real-browser/device verification: ROADMAP/NOTES/status updated here; Playwright screenshots and real phone NOT VERIFIED.

## Update experience
- [x] Update center: notifications, auto-download, download-then-install, triggers, MCP `list_updates`.
- [x] v1.0.8 release assets verified (APK, llama runtimes, desktop bundles, SHA256SUMS); the phone updater resolves 1.0.8 and downloads the
  signed APK (1.0.8).
- [x] Update card/notes always show a human summary of what the new build carries (including prose release bodies, 1.0.6).
- [x] The Updates page lists every installed module with its own Update button, always shows What's new (including the installed version),
  and says "newer than the latest release" when the installed build is ahead of the public one (1.0.13).
- [x] The Android app library shows the same five update states and buttons for installed modules as the dashboard (1.0.13).
- [x] Choose-where-to-save for backups and per-app exports (File System Access API with a download fallback, 1.0.6).

## Hard Android limits (design around, never hide)
- Downgrade without root/ADB is blocked (`INSTALL_FAILED_VERSION_DOWNGRADE`); “rollback” = re-ship old code as a higher version.
- Device Owner requires a factory-reset phone; Device Admin works without it for lock/wipe/password only.

## Rebuilds (requested 11 December 2026)
- [~] Full modular dashboard rebuild: extract the styles and the inline script into deferred app.css + js/* modules, render a page on first
  visit, add a design system and perf-budget gates. Plan: docs/DASHBOARD-REBUILD.md. **1.0.46:** the single-file dashboard stays (guarded by
  tests/dashboard-syntax.test.cjs and dashboard-redesign.test.cjs), and every section is now inventoried in docs/INVENTORY.md; the Cluster
  page gained a real control center and the MCP page a scoped-token manager.
- [~] Cluster rebuild for real HA: keepalive, automatic recovery (follower pull loop + owner push, per-app cursor), a safe failover sequence
  with quorum and rollback, and the moved-DNS publication on owner change. Plan: docs/CLUSTER-REBUILD.md. **1.0.46:** real rollback (restore
  newest verified snapshot via HaReplication.restoreLatest), witness mode wired into HaLeaseCore (witnessTerm), a cluster control center
  with an allowlisted quick-action catalog (ClusterCommandsCore + /api/cluster/commands + /api/cluster/exec, audited, peer-reachable via
  /api/nodes/<id>/cluster/exec) and a native ClusterActivity; quorum-based failover and moved-DNS publication remain open.
- [x] MCP token scopes, expiry and audit (requested 14 December 2026): scoped tokens v2 — scope groups enforced at listing and run time
  (McpCore.toolAllowed), expiry, last-used, tokens/update endpoint, empty project = server-wide token, token.* audit events, and refusals
  that name the missing scope (1.0.46; McpScopedTokenTest + mock parity).
- [x] Central inventory of every section, read from the current code: docs/INVENTORY.md (1.0.46).
- [~] Remove the remaining **`homedroid`** branding everywhere (requested 11 December 2026: «كلمة homedroid ما زالت تظهر في العديد من
  الأماكن… مثلا api key الخاص بـ server ai يعتمد HD بدل PS» ثم «مازالت هناك أسماء توحي إلى homedroid مثلا توكن mcp باسم hdm يجب تغييره و
  ابحث أكثر عن اي دلالة لتغييرها»). The full inventory and the reason each remaining name stays is [`docs/BRANDING.md`](BRANDING.md).
  **1.0.34:** MCP tokens are `ps_…` (stored `hdm_` tokens migrated, same secret), the session cookie is `ps_session` (old cookie still
  read), theme ids are `ps-dark`/`ps-light` (old ids mapped), mDNS is `_phoneserver._tcp` with the old type still advertised and browsed,
  the SSH banner/terminal prefix are `SSH-2.0-PhoneServer`/`phone-server:`, the terminal token env is `PHONE_SERVER_TERMINAL_TOKEN` (sshd
  reads both), Caddy snippets/firewall matchers/verify path are `ps-*`/`/.well-known/phoneserver-verify/`, deploy folders are `.ps` (old
  pipeline/metadata still read), OCI files are `.phoneserver-image*.json` (old read as fallback), and the Gradle name, dev scripts,
  wake-lock tags, MCP realm, shell history helpers, comments root id and fake kernel string are clean. **Remaining, each with a migration
  plan in `BRANDING.md`:** module data folders `/var/lib/homedroid-*`, the guest mount `/mnt/homedroid`, `.homedroid-*` module markers, the
  Keystore aliases, the visible `Homedroid/` storage folder, the cluster pairing salt, the Direct Share channel name, Mosquitto's default
  user, and `HDMOVE1` (a file format, kept on purpose).


## GAPGS incident verification (GH-INTEGRATION-WRITE-403)

Controlled write test by GAPGS orchestrator on branch my-main (this update). No merge to main. See docs/governance/GITHUB_INTEGRATION_FIX.md in GAPGS workspace.

## Product Experience & Feature Cohesion — proposed 1.2+ programme

GAPGS/owner programme to make Phone Server feel like one product instead of
assembled modules: shared interaction contract, one Activity Center, evidence-
backed quality gates. **Release target: 1.2 foundation, then incremental 1.2.x
delivery** (each item below lands in its own 1.2.x patch/minor with the
release-per-change rule: version bump, changelog, rollback note).

- [ ] **1. Product map and end-to-end journeys** — Publish one canonical map of surfaces (Dashboard web, Android app, desktop, cluster) and the top journeys (install module, recover service, share files, change settings). Acceptance: every journey documented with entry point, steps, success state, and failure/empty states; zero orphan screens (each screen reachable within 3 taps from Home); map reviewed against the live navigation (no dead links).
- [ ] **2. Home Command Center** — One home surface answering "is everything OK, what needs me?" Acceptance: health summary (services, updates, jobs, storage, battery) visible without scrolling on mobile; top-3 attention items ranked; zero duplicate status cards between Home and module pages (single source components).
- [ ] **3. Complete module lifecycle** — install, configure, start/stop, update, backup, remove, recover as one consistent lifecycle for every module. Acceptance: every core/catalog module supports the same six lifecycle actions or explicitly documents why not; destructive actions require confirm + undo/restore path; lifecycle state persisted across restarts (verified on device).
- [ ] **4. Unified Activity Center** — One feed for jobs, deploys, updates, backups, warnings, and agent actions. Acceptance: every long-running operation appears exactly once with progress, duration, and outcome; filter by kind and read/unread; entries survive reboot; no operation completes silently (feedback rule, item 14).
- [ ] **5. Phone and cluster workbench** — Single-device and cluster views share one component model (node cards, leader/HA state, failover). Acceptance: changing a node/setting from the cluster view and from the phone view produces identical resulting state; degraded/offline node rendering is explicit (never stale data shown as live); HA promote/failover actions confirm + audit-logged.
- [ ] **6. Settings and Trust Center** — All settings (ports, autostart, DNS, updates, security) behind one searchable settings surface with risk labelling. Acceptance: every setting reachable in <=2 taps from Settings search; dangerous settings grouped and labelled; changes show old -> new diff and apply/rollback buttons; secrets never displayed (masked, redaction rule below).
- [ ] **7. Guided diagnostics and safe recovery** — One diagnostics flow (checks -> cause -> safe fix) reusing get_diagnostics patterns. Acceptance: diagnostics cover services, storage, network/Tailscale, updates, permissions; each finding links to its guided fix; recovery actions are reversible or explicitly marked irreversible before running; results exportable as a redacted report.
- [ ] **8. Personal workspace and workflow shortcuts** — Saved views, pinned modules, and one-tap shortcuts for repeated workflows. Acceptance:(pin/unpin on every module and project), shortcuts persist per user, keyboard + touch parity, zero layout shift when pinning.
- [ ] **9. One interaction contract across product surfaces** — Shared tokens, spacing, typography, dialogs, toasts, loading/empty/error states across Android, web dashboard, and desktop. Acceptance: zero hard-coded colors/spacing outside the token system in new/changed code (lint-checked); identical component behaviour matrix documented; token changes land in one place and propagate.
- [ ] **10. End-to-end experience acceptance matrix** — A maintained matrix: journey x surface x state (loading/empty/success/error/offline). Acceptance: 100% of top journeys have a row; each cell has evidence link (screenshot or test); matrix regenerated/checked in CI docs build when sections change.
- [ ] **11. Evidence-backed visual quality gate** — Visual regression via Playwright screenshots (desktop/mobile, dark/light, Arabic RTL + English LTR). Acceptance: baseline screenshots for every matrix row; diffs beyond threshold fail CI; traces kept for failures; zero console errors and zero failed network requests in captured runs.
- [ ] **12. Performance and resilience budgets** — Measurable budgets: dashboard first paint, tap-to-feedback, module start time, memory on the device class. Acceptance: budgets recorded per surface in this roadmap's evidence; regressions >10% block release; offline/degraded modes remain usable (cached shell + queued actions with clear pending states).
- [ ] **13. Design-system governance** — One owner-reviewed token/component source; contributions follow it. Acceptance: single token file generates Android/Web/Desktop values; duplicate token systems deleted (see appearance audit); new components require token + a11y review; versioned with the app.
- [ ] **14. Trustworthy notifications and action feedback** — Every action confirms, every failure explains and offers next step; notifications consistent (in-app, push where available). Acceptance: zero silent completions/failures in audited flows; destructive actions confirm with consequences spelled out; notification history searchable in Activity Center; no secret values in any notification text.
- [ ] **15. User-controlled onboarding and help** — First-run tour + contextual help that the user can skip, resume, or replay; guides use the fixed guide system (no broken buttons). Acceptance: every guide id referenced in UI resolves (automated check); help available in Arabic and English; onboarding completion is resumable after interruption; guide progress deep-linkable.
- [ ] **16. Privacy-preserving product analytics** — Local-only, opt-in, metadata-only telemetry (task types/durations/error classes), never content or secrets. Acceptance: telemetry schema published in docs; zero payload content, file names with secrets, or credentials in reports; user can view, export, and wipe locally stored telemetry; offline-first (queue + flush on reconnect).
- [ ] **17. Release readiness and migration UX** — Update flow shows changelog, data-migration notes, backup prompt, and rollback path BEFORE applying. Acceptance: every update offers full backup first; failure mid-update restores previous version automatically or via one-tap rollback; release notes generated from the roadmap diff; version displayed consistently (app, dashboard, API).
- [ ] **18. Acceptance ownership and prioritisation** — Each item has an owner role, evidence type, and release slot (1.2 foundation vs 1.2.x). Acceptance: this section's items move to done only with linked evidence (screenshot/test/device run); prioritisation reviewed monthly against the acceptance matrix; no item closes on simulated evidence alone where real-device verification is required (see framework).

### Cross-cutting acceptance framework (applies to every item above)

- **Explicit Android limitations:** no root assumed; Shizuku-gated capabilities degrade gracefully with an explanation when Shizuku is absent; scoped storage limits file access to browser locations; background CPU/battery restrictions may defer jobs (shown as pending, never lost); Android 14 behaviour is the verification baseline.
- **Stale/offline/degraded states:** every live surface shows data age ("updated Xs ago"); offline shows cached state labelled stale; degraded dependencies show partial state instead of blank screens; reconnect revalidates before enabling actions.
- **Secret redaction:** tokens, keys, and credential values are never rendered, logged, screenshotted, or exported; redaction applies to UI, logs, telemetry, notifications, support bundles, and screenshots (CI scans captures for secret patterns).
- **Rollback requirements:** every release and every destructive action has a recorded rollback path (previous version, backup restore, or settings revert); rollback is tested per release, not just documented.
- **Arabic RTL and English LTR:** full parity — mirrored layout, logical CSS properties, translated strings via i18n keys (zero hard-coded UI strings in new code), pseudo-RTL spot checks; numbers/dates localized.
- **Accessibility:** WCAG 2.2 AA targets — contrast >= 4.5:1 for text, visible focus, labelled controls, >= 48dp touch targets, screen-reader announcements for async outcomes.
- **Playwright evidence:** screenshots + traces for web surfaces per matrix row; console errors and failed network requests captured and attached; artifacts retained per release.
- **Real-device verification distinctions:** simulation/emulator/synthetic snapshots are labelled as such and never count as device verification; release gating requires at least one real-device pass for device-affecting items (installs, services, Shizuku, networking).


## On-device lightweight AI — vision, face, speech (proposed 1.2.x, spec-first)

Spec: docs/AI-LIGHTWEIGHT-MODELS.md (INS-20261219-013). Integration is later by owner
decision; nothing here is implemented yet. Privacy hard rule for all items: face
embeddings and call audio stay on-device; enrollment is consent-based with one-tap wipe.

- [ ] **AI-L1. On-device provider surface** — Add an OnDeviceAiProvider behind the existing AiProviders abstraction with a capability registry (vision/face/speech). Acceptance: capability list queryable from Android/Web/MCP identically; cloud providers unchanged; unit tests for registry fallbacks when a pack is absent.
- [ ] **AI-L2. Face detection pack (MediaPipe)** — ~260KB w8a8 model as an optional downloadable pack. Acceptance: detection runs on-device at <100ms/frame budget measured on the physical device; no face data leaves the device; pack download SHA256-verified with rollback (disable pack).
- [ ] **AI-L3. Face enrollment and matching (MobileFaceNet)** — On-device embeddings, consent-based enrollment, visible enrolled-faces manager, one-tap wipe. Acceptance: match threshold measured on consented sample set (precision/recall recorded); wipe provably deletes embeddings+images; emulator results never labelled device proof.
- [ ] **AI-L4. Image analysis pack (license-decided)** — NanoDet/EfficientDet-Lite class detector (Apache) preferred; YOLO only with explicit AGPL license decision recorded. Acceptance: pack size and per-image latency within budget on device; results feed module actions only through existing approval gates.
- [ ] **AI-L5. Call activity detection (Silero VAD)** — Gate ASR compute on speech activity. Acceptance: segment detection on device calls correlates with human-labelled segments (recorded precision/recall); silent segments cost ~zero CPU (budget measured).
- [ ] **AI-L6. Call transcription pack (whisper-tiny)** — Local transcription store, Arabic accuracy evaluated before any larger-model escalation. Acceptance: word-error measured on consented Arabic+English call samples; transcripts redacted in exports/logs; user can delete history per call.
- [ ] **AI-L7. Model-pack manager** — Download, verify (SHA256), enable/disable, delete, rollback per pack; storage budget shown. Acceptance: corrupt pack rejected before activation; rollback to previous pack tested; total AI storage visible in Settings/Trust Center.

## Showcase v1.4 — native Android Modules hub + flagship AdGuard Home dashboard (requested 2027-01-02)

- [~] Native Android Modules hub and flagship AdGuard Home dashboard (O-037, REQ-20270102-011): `AdGuardDashboardCore.kt` + `AdGuardApi.kt` + native `/api/adguard/*` routes, `ModulesHubActivity` with live installed-module status/search, `AdGuardHomeActivity` with protection toggle, stats tiles, query activity, top domains/blocked/clients/upstreams, query log filters/search/detail sheet, filters/whitelist/user rules, clients/auto clients/rewrites, DNS/cache/DHCP/blocked services/system and en/ar/pt strings; JVM tests in CI Build, device verification pending.
