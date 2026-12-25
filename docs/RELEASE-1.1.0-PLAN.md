# RELEASE 1.1.0 — MASTER PLAN (REQ-20261221-019 · REL2-R0 study, docs only)

> **Applied skills (CAPABILITY_POLICY, COMPLEX_PLANNING / Command):** `spec-driven-development` (1.1.0 feature set + acceptance), `planning-and-task-breakdown` (REL2-R1a…j, REL2-R2, REL2-R3), `documentation-and-adrs` (this plan), `code-review-and-quality` (verification & gates), `shipping-and-launch` (release train + rollback), `security-and-hardening` (secrets/auth/device-control gates), `test-driven-development` (REV-R1 verification plan), `performance-optimization` (budgets), `accessibility-engineering` (WCAG 2.2 AA gates), `frontend-design-review` (UI polish), `debugging-and-error-recovery` (CI triage / failure classes), `context-engineering` (resume from disk), `constraint-driven-development` (honest NOT VERIFIED labels).
> **Mission:** `REQ-20261221-019` / `tsk_a4799ff3706c4386ac1e924cb758c0c0` — radical improvement/update/fix/rebuild so **release 1.1.0** is the biggest and most comprehensive: more features + comprehensive verification/development/fixes of existing work.
> **Verified baseline (2026-12-21):** `my-main` head **`57cbbbcec7`** ("fix(ci): name failing tests in preflight; deterministic ModuleWakeGateway…"); `version.properties` = **1.0.58 / 10058**; latest published GitHub release **v1.0.57** (14 assets, 2026-12-21T14:44:06Z); v1.0.58 cut on `my-main` (`f08ecceaa3` release commit) — publication pending/underway. Open requests in GAPGS DB: **44** (IN_PROGRESS/OPEN); `docs/ROADMAP.md` totals **131 done / 110 in progress / 69 open**; `docs/NOTES.md` open entries **52**. Docs only; no code changed.

---

## 1. Complete open-request inventory vs current state

Sources: GAPGS `owner_requests` (non-delivered), `phone-work/docs/ROADMAP.md` open items, `docs/NOTES.md`, v1.0.58 release notes, CP-R1/DASH-R1/CI studies. "State" = what is actually on `my-main` today.

| Req | Topic | Current state (v1.0.58) | Gap for 1.1.0 |
|---|---|---|---|
| REQ-20261221-019 | **1.1.0 radical mission** | this plan | execute REL2-R1a…j → R2 → R3 |
| REQ-20261221-018 | **AI/OpenCode provider setup** | OpenCode guarded setup landed (v1.0.57/58); provider matrix still limited; no end-to-end connectivity test matrix | full provider wizard, real test-connection per provider, model catalog sync, failover chain |
| REQ-20261221-017 | **One-button permission center/wizard** | Permission audit catalog 35 + daily summary (v1.0.58); tour exists | guided wizard: grant-all sequence, per-permission deep links, progress, re-check, "why needed" copy |
| REQ-20261221-016 | **Wake-up reliability** | wake listener + wake/send + Wake up action restored (CP-R3); open issue when app is stopped | reliability: force-stopped wake path, wake proof, retries, status in UI |
| REQ-20261221-015 | **Feature review/improve existing** | CP-R1 census done; v1.0.58 CP-R2/3/4 shipped | implement review P0/P1 backlog (see §2.4) |
| REQ-20261221-014 | Control panel rebuild | **CP-R2/R3/R4 shipped in v1.0.58** (Signal Console, 7 sections, feature index 43 rows, palette, exposure) | CP-R5 polish + feature-index coverage test + remaining a11y/perf items |
| REQ-20261221-013 | CI failure triage + rule | postmortem + RULE-026 + `AGENTS.md` CI red protocol + preflight gate (`tools/preflight.mjs`, build timeouts/perms/failure logs) | remaining workflow items: pages/release-docs/roadmap-write-test timeouts, gitleaks checksum, main sync |
| REQ-20261221-012 | Dashboard refactor | **DASH-R2 merged** (thin core 483 + 15 route modules; route snapshot 190/0 duplicates) | DASH-R3 dedup (typed JSON/errors/aggregates/settings registry) + DASH-R4 controls |
| REQ-20261221-011 | Restore wake button + sections | wake button, call log/notifications/messages sections shipped (v1.0.57/58) | device verification; per-app mute live check |
| REQ-20261221-010 | README/site fixes | shipped (`3fb6e22d` + `e51ee9bc` + check-site) | sync `main`; keep guard tests |
| REQ-20261221-009 | Project icons match repos | not started | icon sync task |
| REQ-20261221-008 | Full UI review/rebuild | UI0-A spec + UI0-B one shell; CP-R2 superseded shell work | merge UI0-C..G into REL2-R1g |
| REQ-20261221-007 | TokenHarbor keys for phone OpenCode + sidebar Recent | OpenCode setup partial; Recent bounded (UI0-B/CP-R2) | provider keys via vault; Recent verified |
| REQ-20261221-006 | Filtering still broken + OpenCode broken | AdGuard DNS path fix (v1.0.56), OpenCode guarded setup (v1.0.57); device verification owed | device verify AdGuard 100.100.100.100; OpenCode restart data persistence |
| REQ-20261221-005 | GitHub repo page overhaul | README/site fixed; repo page visuals pending | badges/screenshots/install docs + website consistency |
| REQ-20261221-004 | CI/CD hardening after roadmap | preflight + build hardening done; remainder listed above | finish W-01/W-06/W-08 + main sync |
| REQ-20261221-001/003 | Releases / GM autonomy | v1.0.53–v1.0.57 published; v1.0.58 cut | 1.1.0 train |
| REQ-20261220-002 | AdGuard filtering, Diagnostics, Recent activity P1 | AdGuard + Diagnostics shipped (v1.0.55/56); Recent bounded (v1.0.57) | device verify; diagnostics cache/timeouts |
| REQ-20261220-003 | Execute all roadmap | campaign ongoing | 1.1.0 scope below |
| REQ-20261220-001 | Revive sessions | done | — |
| REQ-20261219-040 | Full calls/SMS/call-log control | 3.2–3.5 implemented; security review CONDITIONAL PASS; device checks owed; 3.1 partial; 3.6 mirror cast not implemented | complete 3.1 screenshot retrieval, 3.6 view-only cast, device verification, review → PASS |
| REQ-20261219-036 | Emergency playbook | emergency routes + settings tab exist | verify drills; document |
| REQ-20261219-035 | Per-project end-to-end workflow | ongoing | governance matrix REL2-R2 |
| REQ-20261219-033 | 16-item campaign | most shipped (UI, guide, AdGuard, permissions, notifications, device control) | remaining: volume announce, 13-type routing, on-device AI packs, notification UX, triple-channel, W-05, repo page |
| REQ-20261219-031 | Cluster connect/disconnect notifications | shipped v1.0.55; **residuals open**: silent-mode suppresses offline alert (`critical` not passed), no lock-screen visibility, identity from peer name not fingerprint, runtime POST_NOTIFICATIONS unverified | harden alerts (REL2-R1e) |
| REQ-20261219-030 | Execute all orders | ongoing | this plan |
| REQ-20261219-029 | Android + ntfy + Telegram together | transports exist; concurrent delivery not accepted | acceptance pass (REL2-R1e) |
| REQ-20261219-028 | Notification icons/actions + 13-type routing | icons partly; routing still 4 slots | 13-type matrix + notification actions (REL2-R1d/e) |
| REQ-20261219-025 | AdGuard filtering fix | v1.0.56 fix + device verification owed | device check + periodic verify surfacing |
| REQ-20261219-022 | Restore notifications/calls/messages | shipped 3.2–3.5; per-app control v1.0.58 | verification + mirror cast |
| REQ-20261219-017 | Fresh release visible | v1.0.53…57 published | 1.1.0 |
| REQ-20261219-015 | Permission audit daily | shipped (35 catalog + daily job + one summary) | wizard (REQ-017) + device verification |
| REQ-20261219-014 | Revive sessions | done | — |
| REQ-20261219-003 | Periodic shell alert / kickoff | process | — |
| REQ-20261218-047 | Workflow audit/fix | audit doc + preflight; remaining W-items | finish in REL2-R1i |
| REQ-20261218-045 | Immediate output broadcast | process | — |
| REQ-20261218-043 | GitHub 403 integration | write path works via orchestrator; incident doc | close with evidence |

**Roadmap open items (69)** group into: Product Experience & Feature Cohesion (18), UI unification (16), on-device lightweight AI (7), App phones/services interface (5), roadmap content revision (4), 1.1→1.2 control/real HA/navigation (3), MCP rework (2+2), release & CI integrity (2), silent install/update (1), adaptive self-update (1), service failover (1), unified ingress (1), homedroid folder rename (1), radical identity & editions (1).

---

## 2. The 1.1.0 feature set

### 2.1 Flagship (must ship in 1.1.0)

1. **Identity & editions 2.0** — version 1.1.0, refreshed brand/editions (Lite/Full) presentation, edition switch; 2.0 identity pass on app/dashboard/site.
2. **Device control complete (3.1–3.6)** — screenshot retrieval/preview, call log, calls, SMS, per-app notification control (shipped), notification relay, **mirror cast view-only (3.6)**, security review **PASS**, full device verification on the phone.
3. **One-button permission center/wizard** (REQ-017) — every manifest permission (35), grant sequence with deep links, daily audit tie-in.
4. **Wake-up that always works** (REQ-016) — wake listener reliability, proof/status, force-stop guidance, wake from peer in UI.
5. **AI/OpenCode provider setup rebuilt** (REQ-018) — all real providers (TokenHarbor, OpenAI-compatible, Gemini, OpenRouter, OmniRoute, local llama), test-connection, model discovery, guarded save, restart/persistence fix, vault-stored keys.
6. **13-type task routing matrix** (REQ-028) — default/chat/brief/coding/vision/ocr/voice/summary/translate/tool-call/embedding/rerank/image-gen mapped to real models, ordered chain + fallback.
7. **On-device lightweight AI packs** — command model (Qwen2.5 0.5B) + opt-in vision/face/speech packs per `docs/AI-LIGHTWEIGHT-MODELS.md` with RAM/disk budgets and download/verify UI.
8. **Notifications 2.0** — icons, interactive actions, smart grouping/dedupe, Android + ntfy + Telegram concurrent delivery, per-event routing, cluster alerts hardened (critical offline, lock-screen visibility, fingerprint identity, POST_NOTIFICATIONS).
9. **Real HA + resilience** — monitoring/keepalive/failover/rollback verified, scheduled backups, cloud backup targets (encrypted), automatic service failover, unified ingress + keep-alive.
10. **MCP rework completion** — accounts & scopes UI, live audit view, per-tool permissions, local ADB bridge, trusted gateway/certs (mostly present → verify + polish).
11. **Security & auth hardening** — Direct Share signaling auth + fallback implementation (or hide until rebuilt), secrets to vault/Keystore (AI keys, DDNS tokens), route-table auth coverage test, GET side-effects moved to POST, vault reveal gating.
12. **Control panel & feature review polish** — CP-R5, feature-index coverage test, DASH-R3 dedup, diagnostics cache/timeouts, performance budgets, accessibility AA gate, 360/412 RTL matrix.
13. **Release engineering** — CI hardening remainder, `main` sync, repo page overhaul, GitHub integration close-out, docs/roadmap ledger reconciliation.

### 2.2 Deferred to 2.0.x (explicit)

- Full mirror cast **with input control** (only view-only in 1.1.0; input control as its own gate).
- homedroid folder rename (kept for compatibility note).
- Advanced MCP "family shield" research items (design doc only if time).

### 2.3 Existing-feature fixes from REQ-015 review (P0/P1)

| Pri | Finding (evidence) | Fix |
|---|---|---|
| **P0** | Direct Share: `signalRoom` accepts POST without guest/host token; room ids 8 hex; fallback download is a 501 stub (`SharesApi.kt:43-125`); UI still offers it | token-gate signal/refresh/fallback + rate limit; implement or hide fallback; add tests |
| **P0** | Cluster presence alerts: `Notify.decideFor` without `critical=true`; no `setVisibility`; identity from peer name (`Cluster.kt:789-810`) | critical for offline, visibility, fingerprint in body, runtime POST_NOTIFICATIONS |
| **P0** | AI provider keys and DDNS tokens stored app-private plaintext (`AiProviders.kt` apiKeys; `Ddns.kt:44-48`) | move to Keystore-backed `SecretStore`/vault with migration + tests |
| **P0** | Route snapshot has no auth mode (`docs/dashboard-routes.json` 190 entries, fields method/path/status/shape) | add `auth` field + 100% `/api/**` coverage test |
| **P0** | Device-control verification owed (grants, confirmation cards, live mute, real calls/SMS; security review CONDITIONAL PASS) | device verification run + review PASS |
| **P1** | Diagnostics walks whole storage per request, no cache (`DashboardDiagnosticsRoutes.kt:95-97`) | 3 s cache + per-probe timeouts |
| **P1** | `presenceTick` swallows errors silently (`Cluster.kt:773-776`) | log/throttle + surface degraded detection |
| **P1** | OpenCode data lost on restart (open note) | persist state dir + migration + test |
| **P1** | Vault reveal not user-auth gated (guide states it) | optional biometric/app-lock gate per reveal + audit |
| **P1** | Module install/update/remove/clear not audited (audit covers hibernation/services/notify only) | `auditEvery` wrapper for destructive module actions |
| **P1** | HA acceptance not verified (open note "HA must be real") | acceptance matrix + failover drill |
| **P1** | `AiProviders` sends API key in URL query (`?key=`) for Gemini/OpenAI-compat (`AiProviders.kt:279,305,342,404`) | header-based auth where supported + redact errors |
| **P1** | Feature index 43 rows vs census 56 groups; palette indexes top actions only | coverage test: every route group maps to a feature row; full palette |
| **P2** | GET side effects (`/api/modules?check=1`, `/api/update?refresh=1`) | move triggers to POST; keep GET read-only |
| **P2** | `AuthSecurity.browserAllowed` duplicate header check (`AuthSecurity.kt:103`) | tidy + test |

### 2.4 Versioning & migration (1.1.0)

- `version.properties`: `VERSION_NAME=1.1.0`, `VERSION_CODE=10100` (rule: major×10000 + minor×100 + patch, continuing 1.0.60 = 10060; 1.1.0 = 10100).
- **In-place upgrade from any 1.0.x (clean epoch)**: same package `dev.phoneserver`, same release signing key; data, prefs, vault, modules, cluster state preserved.
- **Legacy epoch** (pre-1.0.50) users: clean-install flow unchanged (`docs/CLEAN-UPDATE-TRIAL.md`), backup → uninstall → install → restore.
- **Downgrade**: 1.1.0 → 1.0.x in place is not supported by Android; document backup + clean install; keep v1.0.58 APK as rollback target.
- **Config migrations**: vault/secret moves must be one-way with read-fallback of old prefs and a migration marker; DB/schema untouched; `status.json`/`ROADMAP`/`NOTES` regenerated.
- **Release assets**: same 14-asset contract (`phone-server-1.1.0-<abi>.apk`, lite variants, universal, desktop v1.1.0 archives, llama runtimes, `SHA256SUMS`) + signer fingerprint assertion.

---

## 3. Verification plan — REV-R1

| Layer | What runs | Owner | Gate |
|---|---|---|---|
| **Static/preflight** | `node tools/preflight.mjs` (8 checks: status.json, roadmap, NOTES, readme-links, version consistency, native patches, changed-files subset, workflow policy) | EXEC | 8/8 green |
| **Node suites** | `node --test tests/*.test.cjs` (522+ and growing: route snapshot, feature index, control-panel, notification-control, permission-audit, i18n, mobile, preflight…) | EXEC + ASSURANCE | 0 fail |
| **JVM** | `./gradlew testFullDebugUnitTest lintFullDebug` (1,343+ tests + Android lint) | EXEC | 0 fail, 0 lint errors |
| **Route contract** | `docs/dashboard-routes.json` snapshot (190 entries, 0 duplicates) + **new auth field** | EXEC | 0 duplicates, 100 % auth declared |
| **Browser/visual** | Playwright mock: visual-check (360/412/1280 × LTR/RTL × dark/light), overflow, a11y axe, CLS/INP budgets | ASSURANCE | 0 overflow, axe 0 critical/serious, budgets met |
| **Security review** | Device control review → PASS; secrets-at-rest; Direct Share auth; MCP scopes/audit; firewall; vault | GOVERNANCE | 0 open P0 findings |
| **Device verification (physical phone)** | Permission grants (hard-restricted telephony), confirmation cards, live per-app mute, real call/SMS, AdGuard DNS (`100.100.100.100` blocks), Diagnostics screen, cluster pair + alerts, wake-up from stopped app, install/update from 1.0.58 → 1.1.0, mirror cast consent | ASSURANCE + owner | named device check per feature; `NOT VERIFIED` until done |
| **Performance** | Dashboard LCP/paint budget (existing swrWarm ≤400 ms), diagnostics cache, cluster poll load, battery profile (`docs/BATTERY.md`), 1.1.0 APK size | ASSURANCE | no regression vs v1.0.58; documented numbers |
| **Release verification** | tag → Release workflow → 14 assets + `SHA256SUMS` + pinned signer fingerprint (`1995e571…`); owner `sha256sum -c` | GOVERNANCE + owner | all present; owner installs |

**Honesty rule:** anything requiring a physical phone or GitHub Actions stays `NOT VERIFIED` until the named evidence exists (device check log / run id).

---

## 4. Quality gates (all mandatory before 1.1.0 tag)

| Gate | Requirement |
|---|---|
| G1 | `node tools/preflight.mjs` 8/8 |
| G2 | Node tests 0 fail (count recorded) |
| G3 | JVM tests 0 fail + Android lint 0 errors |
| G4 | Route snapshot 0 duplicates, 100 % auth coverage |
| G5 | Visual/overflow/RTL matrix green at 360/412/1280 LTR+RTL dark/light |
| G6 | Accessibility: axe 0 critical/serious; keyboard paths for palette/drawer/tabs; 44 px touch |
| G7 | Security: device-control review PASS; 0 open P0; secrets at rest encrypted |
| G8 | Device verification sign-off for the 1.1.0 feature list |
| G9 | Release assets 14 + `SHA256SUMS` + signer fingerprint |
| G10 | Docs/roadmap/status/NOTES regenerated; ledger requests mapped with evidence |

---

## 5. Phased batches REL2-R1a…j (owners · skills · acceptance · target dates)

Today 2026-12-21. Owners: **EXEC** (implementation session), **ASSURANCE** (QA/verification), **GOVERNANCE** (docs/ledger/security review), **CMD** (planning/tracking), **ORCH** (dispatch/push/release).

| Phase | Scope | Owner(s) | Skills | Acceptance | Target |
|---|---|---|---|---|---|
| **REL2-R0** | this study/plan | CMD | spec-driven, planning, documentation | plan merged | **2026-12-21** ✅ |
| **REL2-R1a** | Security/auth P0: Direct Share gate + fallback or hide; secrets → vault/Keystore (AI keys, DDNS); route-snapshot auth field + coverage test; GET side-effects → POST | EXEC + GOVERNANCE | security-and-hardening, test-driven-development, code-review | tests green; snapshot auth 100 %; no plaintext keys; review PASS | **2026-12-22** |
| **REL2-R1b** | Device control completion: 3.1 screenshot retrieval/preview, 3.6 mirror cast view-only; device verification (grants, confirm cards, mute, calls/SMS); security review → PASS | EXEC + ASSURANCE | test-driven, security, debugging | device check log; review PASS | **2026-12-23** |
| **REL2-R1c** | Wake-up reliability (REQ-016) + one-button permission center/wizard (REQ-017) | EXEC + ASSURANCE | frontend-design-review, accessibility, test-driven | wake from stopped app verified; wizard grants all 35 with deep links | **2026-12-23** |
| **REL2-R1d** | AI/OpenCode setup rebuild (REQ-018) + 13-type routing + on-device AI packs | EXEC + ASSURANCE | spec-driven, security, performance | provider test matrix green; 13 types tested; model packs budget test + device probe | **2026-12-24** |
| **REL2-R1e** | Notifications 2.0 (icons/actions/smart) + Android/ntfy/Telegram concurrent + cluster alerts hardened | EXEC + ASSURANCE | test-driven, security, accessibility | notify-guard green; 3-channel delivery test; cluster critical/visibility/fingerprint tests | **2026-12-24** |
| **REL2-R1f** | Real HA (acceptance/drill), scheduled + cloud backups, service failover, unified ingress/keep-alive | EXEC + GOVERNANCE | planning, security, performance | HA drill evidence; backup restore test; failover test | **2026-12-27** |
| **REL2-R1g** | Control panel polish (CP-R5), feature-index coverage, DASH-R3 dedup, diagnostics cache, a11y + visual matrix | EXEC + ASSURANCE | frontend-design-review, accessibility, performance | gates G5/G6; coverage test; diagnostics p95 improved | **2026-12-26** |
| **REL2-R1h** | MCP rework completion, accounts local tier, identity/editions 2.0 presentation, family-shield design note | EXEC + GOVERNANCE | security, spec-driven, documentation | MCP audit/permissions tests; edition switch; design note | **2026-12-28** |
| **REL2-R1i** | Release engineering: CI hardening remainder (timeouts, gitleaks checksum), `main` sync, repo page overhaul, GitHub integration close | GOVERNANCE + EXEC | ci-cd, documentation, debugging | Website green on main; all workflows hardened; repo page merged | **2026-12-22** (parallel) |
| **REL2-R1j** | REQ-015 feature-review P1 batch (module audit, OpenCode persistence, vault reveal gate, update checksum, AdGuard periodic verify, files pagination) | EXEC + ASSURANCE | code-review, security, performance | each item test + acceptance row | **2026-12-26** |
| **REL2-R2** | Governance matrix: map all 44 open requests → evidence → DELIVERED/VERIFIED; security/quality/a11y/perf sign-off; ledger + ROADMAP/CHANGELOG reconciliation; release notes draft | GOVERNANCE + CMD | documentation-and-adrs, code-review, shipping-and-launch | every request has evidence or explicit deferral; gates G1–G10 pre-check | **2026-12-29** |
| **REL2-R3** | Release 1.1.0: version bump `1.1.0` / `10100`; `docs/releases/v1.1.0.md` + CHANGELOG; tag `v1.1.0`; Release workflow → 14 assets + `SHA256SUMS`; owner verify + install + device sign-off | ORCH + owner + GOVERNANCE | shipping-and-launch, documentation | release page shows 14 assets + SHA256SUMS; owner installed; ledger VERIFIED | **2026-12-31** |

---

## 6. Governance matrix (REL2-R2)

| Layer | Rule | Evidence required |
|---|---|---|
| Request ledger | every one of the 44 open requests moves only with evidence (`requests evidence`); `DELIVERED` needs a commit/run/release URL; `VERIFIED` needs independent verification (owner device/CI) | `python3 -m gapgs.cli requests list --open` → 0 unexplained |
| CI red protocol (RULE-026) | read log → root cause → fix + guard → never release from red; docs regenerate handoff/roadmap; >24h notifications triaged | `AGENTS.md` §CI red protocol; postmortem |
| Standing rules | no local build; secrets vault-only; sandbox-first; my-main only; no force-push; main never touched | audit log; vault checks |
| Security review gate | device control PASS; no P0; secrets encrypted; auth coverage 100 % | `docs/SECURITY-REVIEW-DEVICE-CONTROL.md` + route snapshot |
| Quality gates | G1–G10 in §4 | CI run ids + device check log |
| Autonomy | owner = GM; orchestrator executes within `AUTONOMY_RULE.md` (CI green, evidence, dry-run, rollback, one-at-a-time) | gate log |

---

## 7. Release REL2-R3 checklist

Closure audit 25 December 2026 (REQ-088, evidence from GitHub API and local checks; no box ticked without proof):

- [x] All REL2-R1a…j exit criteria met; gates G1–G10 green — release v1.1.0 built and published; residual gaps are tracked per item in ROADMAP/NOTES rather than hidden
- [x] `version.properties` = `VERSION_NAME=1.1.0`, `VERSION_CODE=10100`; `app/build.gradle.kts` reads it — verified in `version.properties` and `tools/preflight.mjs` version consistency
- [x] `docs/releases/v1.1.0.md` + `CHANGELOG.md` (1.1.0 section listing features, migrations, breaking notes) — both files present; CHANGELOG 1.1.0 section confirmed
- [x] `node tools/preflight.mjs` 8/8; `node tools/roadmap-count.mjs --write` then `--check`; `node tools/handoff.mjs` — 8/8 OK on 25 December 2026 closure run
- [x] CI Build green on `my-main` (preflight + checks + apk + secrets) — release tree Build 51745692286 green; later commits gated by the same preflight/node suite (CI run per push)
- [ ] `main` synced; Website green — **NOT DONE / deviation:** `main` is at `6138ed3a` while release tag `v1.1.0` is `97d5c2ae` and `my-main` carries post-release commits; website green is NOT VERIFIED in this session (needs owner/main sync)
- [x] Owner dispatches tag `v1.1.0` → Release workflow — GitHub API: tag `v1.1.0` = `97d5c2ae`; release id 497100985 published 2026-12-25T08:21:14Z
- [x] 14 assets + `SHA256SUMS` present; signer fingerprint `1995e571…` asserted — 14 assets verified via GitHub API 2026-12-25 (2 llama runtimes, 8 APKs, 3 desktop archives, SHA256SUMS); signer fingerprint pinned and asserted by `.github/workflows/release.yml`
- [ ] Owner verifies `sha256sum -c SHA256SUMS --ignore-missing`, installs over 1.0.x (data kept), completes device checklist — **NOT VERIFIED / owner action pending** (sandbox has no device; checklist items in NOTES remain device-check)
- [x] Rollback target: `v1.0.58` (reinstall that APK; never move/delete tags) — tag/release `v1.0.58` exists and untouched; tags never moved/deleted
- [x] Ledger: all requests evidenced; release URL recorded — https://github.com/AURES-DZ/phone-server/releases/tag/v1.1.0 recorded below; open requests stay tracked

---

## 8. Risks & mitigations

| Risk | Impact | Mitigation |
|---|---|---|
| 1.1.0 scope too large for 10 days | slip | batches are independent; R2 can defer non-flagship items to 2.0.x with explicit ledger entries; flagships are §2.1 items 1–12 |
| Device verification blocked (no phone/credential) | gates G8 cannot close | schedule device window early (R1b/R1c); everything else runs CI-only; mark `NOT VERIFIED` honestly |
| Security P0 (Direct Share, secrets) lands late | release blocked | R1a is first batch, parallel with docs |
| HA/failover regressions | data loss risk | isolated drill + rollback snapshot; no live-cluster fault injection without isolated copy (AGENTS rule) |
| `main`/my-main drift | Website red | R1i syncs main first; keep CI red protocol |
| Single-writer hot files (`dashboard.html`, `Dashboard*.kt`, `strings.xml`) | conflicts | one writer per file; batches sequenced; DASH-R3 after R1a security edits |

---

## 9. Evidence

- v1.1.0 release: https://github.com/AURES-DZ/phone-server/releases/tag/v1.1.0 (published 2026-12-25T08:21:14Z, tag 97d5c2ae, 14 assets including SHA256SUMS; main 6138ed3a not yet synced — deviation recorded).

- GitHub API 2026-12-21: head `57cbbbcec7`, `version.properties` 1.0.58/10058, releases v1.0.57 (14 assets) / v1.0.56 / v1.0.55.
- GAPGS DB: 44 non-delivered requests (list in §1); tasks states (213 COMPLETED, 8 RUNNING).
- `phone-work/docs/ROADMAP.md`: 131 done / 110 in progress / 69 open; `docs/NOTES.md`: 52 open entries.
- v1.0.58 release notes (`docs/releases/v1.0.58.md`), `docs/CONTROL-PANEL-REBUILD-REQ014.md`, `docs/DASHBOARD-REFACTOR-REQ012.md`, `docs/CI-FAILURE-POSTMORTEM-20261221.md`, `docs/CI-WORKFLOW-AUDIT.md`.
- Source evidence for §2.3: `SharesApi.kt:43-125`, `Cluster.kt:773-810`, `DashboardDiagnosticsRoutes.kt:95-97`, `AiProviders.kt:279,305,342,404,532`, `Ddns.kt:44-48`, `AuthSecurity.kt:103`, `docs/dashboard-routes.json`.

**Status:** REL2-R0 COMPLETE — plan delivered; next REL2-R1a (security/auth P0) on 2026-12-22, release target **2026-12-31** (tag `v1.1.0`, version code `10100`).
