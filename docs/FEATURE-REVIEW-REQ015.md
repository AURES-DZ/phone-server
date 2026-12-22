# FEATURE REVIEW — REQ-20261221-015 · REV-R1 (study, docs only)

> **Applied skills (CAPABILITY_POLICY, COMPLEX_PLANNING / Command):** `spec-driven-development` (acceptance per proposal), `code-review-and-quality` (source review), `performance-optimization` (budgets), `security-and-hardening` (auth/secrets/guards), `frontend-design-review` (UX gaps), `accessibility-engineering` (WCAG 2.2 AA, touch/keyboard), `documentation-and-adrs` (this review), `context-engineering`.
> **Mission:** `REQ-20261221-015` / `tsk_2761e18e` — review every shipped capability and improve/fix it: current behavior, defects, UX gaps, missing controls, performance/security risks, a concrete proposal with acceptance, and a prioritized P0/P1 backlog for **1.1.0**.
> **Baseline:** `my-main` **`91725dc`** (v1.0.58 / `10058`); latest published release v1.0.57 (14 assets); v1.0.58 cut on the branch. Sources: `Dashboard*.kt` route modules + 15 core/route files, `dashboard.html`, `docs/RELEASES`, `docs/NOTES.md` (52 open entries), `docs/CONTROL-PANEL-REBUILD-REQ014.md`, `docs/DASHBOARD-REFACTOR-REQ012.md`, `docs/dashboard-routes.json` (190 entries). Docs only; no code changed.

---

## 0. Summary

v1.0.58 is a substantial, mostly well-guarded release: DASH-R2 split the 3.9k-line god object into a 483-line core + 15 route modules; CP-R2/R3/R4 shipped the Signal Console shell, feature index (43 rows) and the six previously hidden controls; device control (calls/SMS/call log/per-app notification control) is implemented with masks, rate caps, audit and on-phone confirmation. The remaining risk is concentrated in **four P0 areas** — Direct Share's unauthenticated signaling + 501 fallback, cluster presence alerts' silent-mode/identity gaps, plaintext secrets for AI/DDNS, and verification/auth-coverage debt (device checks + route snapshot auth field) — plus a set of P1 performance/persistence gaps.

**Counts:** P0 = 5, P1 = 13, P2 = 9. Backlog batches at §16.

---

## 1. Modules lifecycle

**Current:** `DashboardModuleRoutes.kt` (1,083 lines) owns `/modules`, `<id>/<action>` (install/update/remove/clear/enable/disable/sleep/wake/move), connection/db-test/export/import/open; installs serialize on `Jobs` (`409` when busy); `remove`/`clear` require typed confirmation (`LibraryDeleteCore`); hibernation sleep/wake with wake gateway; updates via drivers (`apk/oci/stamp/pypi/npm/manual`).

**Defects / risks**
- **D-M1 (P1, governance):** destructive module actions (`install`, `update`, `remove`, `clear`) are **not audited** — audit covers hibernation/services/notify only (`DashboardModuleRoutes.kt` auditEvent list: hibernation.sleep/wake, services.protection_set, notify.policies_set, service.*, db.test).
- **D-M2 (P1, perf):** hibernation wake path uses `Thread.sleep(HIBERNATION_WAKE_POLL_MS)` loops and gateway polls (`DashboardModuleRoutes.kt:281`) — ensure every call is on a background executor; if reachable from a route, the dashboard request blocks up to the poll budget.
- **D-M3 (P2):** `moduleAction` remains a large branch; unknown actions answer 400 while GET `<id>/open` exists → method semantics ambiguous.

**UX gaps:** no per-module update history; export/import progress not streamed; "sleep/wake" terminology differs from Start/Stop in the card.
**Missing control:** module-level **restart only** and **rollback to previous version** (only app/server rollback exists).
**Proposal:** wrap install/update/remove/clear in `auditEvery`; move wake polling to a worker; add restart + previous-version action.
**Acceptance:** audit entries appear for each action (audit JSONL test); wake returns within 2 s with job progress; JVM/Node green; request latency unchanged.
**Priority: P1.**

## 2. Cluster live / control

**Current:** merged Live cluster page (`#devices`, one `#devicesList`), presence tracker with 3-miss offline, 5-min anti-flap cooldown, 12 s observation gap; control center (15 allowlisted actions, audited), pair/approve/reject/rename/leave, HA status, wake listener/send, CP-R3 rollout with confirm+audit; peers via pinned mTLS.

**Defects / risks**
- **D-C1 (P0, reliability/security):** presence alerts call `Notify.decideFor(...)` **without `critical = true`** and without `setVisibility` (`Cluster.kt:789-810`) → silent mode suppresses the offline alert; member names show on lock screen; title/body use peer-supplied `name` (no fingerprint) → identity spoofable (governance D-1/D-3 residuals). Runtime `POST_NOTIFICATIONS` request in this path is unverified (D-4).
- **D-C2 (P1):** `presenceTick()` swallows all errors — `runCatching { membersJson() }` with no log/throttle (`Cluster.kt:773-776`) → detection can silently stop while the UI shows stale "online".
- **D-C3 (P1, perf):** live page fans out `/api/status` to every member every 5 s with no jitter/backoff on failure; on a phone this is N× network + JSON work.
- **D-C4 (P2):** rollout has confirm+audit but no progress/cancel UI once started.

**Proposal:** `critical=true` for offline, `VISIBILITY_PRIVATE`, fingerprint suffix in body, request POST_NOTIFICATIONS on first alert; log presence failures at most once/minute; per-member exponential backoff and jittered poll; rollout status/cancel.
**Acceptance:** JVM tests for critical + visibility + identity; device test with silent mode ON (alert still arrives); fallback to 30 s poll when 2 members unreachable; rollout shows progress.
**Priority: P0.**

## 3. Notifications per-app + inbox

**Current:** `NotificationListenerService` captures with per-app ALLOW/MUTE (`NotificationInboxCore.AppMode`), persists encrypted (Keystore), redacts titles/bodies, bounds 500 entries / 50 per package, relay token buckets, per-app policy mapped to `NotifyPolicyCore`; `GET/POST /api/notifications/*`; per-app control in Phone control.

**Defects / risks**
- **D-N1 (P1, privacy):** default policy is **ALLOW for every package** — OTP/banking notifications are captured by default (redacted but stored). Recommend opt-in categories or default capture only for user-chosen apps.
- **D-N2 (P1):** listener disconnect state is not surfaced prominently; a killed listener silently stops capture.
- **D-N3 (P2):** redaction patterns need Arabic/English OTP fixtures (tests exist for structure, extend fixtures).
- **D-N4 (P2):** history list is capped but has no per-app grouping/filters in UI beyond search.

**Proposal:** default capture OFF with a one-tap "capture from these apps" wizard; listener health chip on Notifications page + Overview; fixture tests; grouping.
**Acceptance:** default-no-capture test; health chip reflects listener binding; redaction fixtures pass.
**Priority: P1.**

## 4. Calls / messages / call log (device control)

**Current:** call log read (masked, 90-day window, keyset pages ≤50, reveal gated by MCP scope), guarded dial + opt-in placement (`CALL_PHONE`, on-phone confirmation card, 60 s expiry), SMS minimization tiers (OTP default), guarded send (2/min, 10/day, premium/short-code blocks, confirmation card), masked append-only audit (`PhoneTelephony.kt` 636, `CallLogCore` 152, `PhoneCallCore` 104, `SmsCore` 166); per-app notification control shipped.

**Defects / risks**
- **D-T1 (P0, verification):** security review is **CONDITIONAL PASS**; device grants (READ_CALL_LOG/READ_SMS/SEND_SMS/CALL_PHONE), confirmation cards, live listener mute and real calls/SMS remain **owed** — cannot be claimed verified (release notes).
- **D-T2 (P1, perf):** `ContentResolver` queries run inline in the route handler (bounded but synchronous) — on slow providers can block the HTTP thread; move to an executor with a 2 s cap.
- **D-T3 (P2):** call-log reveal toggle UI exists (`telReveal`); audit is append-only but **no UI viewer for the audit** beyond the CP-R3 viewer — ensure it shows masked entries only.
- **D-T4 (P2):** acceptance 3.1 partial (capture only, no retrieval/preview) and 3.6 mirror cast not implemented.

**Proposal:** device verification run (with named phone + grant log), provider queries off-thread, finish 3.1 screenshot retrieval and 3.6 view-only cast in 1.1.0, review → PASS.
**Acceptance:** device checklist signed; p95 call-log page < 500 ms; screenshot preview works; cast consent flow recorded.
**Priority: P0 (verification) / P1 (3.1/3.6).**

## 5. Diagnostics

**Current:** `/api/diagnostics` (services, Tailscale, storage, updater, permissions tour, notifications, telemetry) with `runCatching` per probe and tone rules (`DiagnosticsCore`); page shows sections + refresh; telemetry (bottleneck fingerprints) moved here in CP-R3.

**Defects / risks**
- **D-G1 (P1, perf):** `diagnosticsJson()` walks the **entire app storage** (`paths.root.walkTopDown().sumOf { length }`, `DashboardDiagnosticsRoutes.kt:95-97`) on every request with **no cache** → IO/CPU spike on a phone with media; page polls.
- **D-G2 (P1, accuracy):** no per-probe timeout; a hanging probe stalls the whole page; partial data may look complete.
- **D-G3 (P2):** no export of the redacted report (CP-R1 asked for it).

**Proposal:** 3 s aggregate cache + per-probe 2 s timeout + storage size cached 60 s; add "Export report" (redacted JSON) button.
**Acceptance:** diagnostics p95 < 300 ms warm; hanging probe shows "timeout" not a stalled page; export test.
**Priority: P1.**

## 6. AdGuard / DNS / firewall / DDNS

**Current:** AdGuard self-check (`parseFilteringStatus`, honest endpoint states), template/migration guard, TLS 8853/8854 separation, `/api/adguard/status|repair|verify`; LAN DNS forward bridge (1053) + Tailscale DNS path fix (100.100.100.100 through AdGuard, v1.0.56); firewall v4/v6 rules, deny-wins, loopback allow, presets and simulation; DDNS DuckDNS/Cloudflare with masked tokens.

**Defects / risks**
- **D-A1 (P1, correctness):** AdGuard filtering verification is still **device-pending** (owner notes: "Fixed — needs device check" ×4); no periodic self-verification surfaced on Overview, so a regression is silent until the owner checks.
- **D-A2 (P2):** DNS forward endpoint reports "listening state only" — no self-query (`dnsForwardStatusWithNote`); add optional query test.
- **D-A3 (P1, security):** DDNS provider tokens are stored in app-private JSON (`Ddns.kt:44-48`) and sent in DuckDNS URLs; move to Keystore-backed `SecretStore` with migration; keep masking.
- **D-A4 (P2, perf):** firewall `allows()` evaluates rules per request; with large rule sets consider a parsed cache.

**Proposal:** scheduled AdGuard verify (1 h) with Overview chip + one alert on failure; optional DNS query test; DDNS token migration; rule cache.
**Acceptance:** simulated blocking regression shows chip + notify; DNS test returns the real answer; token at rest encrypted (test).
**Priority: P1.**

## 7. Files / shares

**Current:** `FileBrowser` (roots incl. module/app roots, canonical path checks, symlink policy, upload/mkdir/move/delete, transfers), `SharesApi` (Direct Share rooms + WebRTC signaling), share page; Files/Share in Storage.

**Defects / risks**
- **D-F1 (P0, security):** `SharesApi.signalRoom()` accepts any POST to an existing room id **without guest/host token**; room ids are 8 hex chars (32-bit) and there is no rate limit (`SharesApi.kt:43-55, 90-99`) → a LAN attacker can inject signaling messages and hijack a transfer.
- **D-F2 (P1, broken feature):** fallback download returns **501** (`SharesApi.kt:117-125`) while the UI offers it; `fallbackRoom` returns a URL that can never serve; note "Direct Share is unusable and has to be rebuilt" is still open.
- **D-F3 (P1, perf):** file listing builds the whole directory JSON (name/size/mtime) with no pagination; a folder with thousands of files is slow and heavy.
- **D-F4 (P2):** no quota/usage per root in UI.

**Proposal:** require guest/host token + rate-limit signaling; implement the fallback download or hide it until 2.0.x; paginate listing (200/page); show per-root usage.
**Acceptance:** token-less signal → 403 (test); 401/403 fallback test; listing page size bounded; no UI dead end.
**Priority: P0 (F1/F2).**

## 8. MCP

**Current:** main/scoped tokens (hashed, constant-time), per-client rate limit, accounts + cert issuance (CSR, scopes, expiry/revocation), trusted gateway listener, tool permission matrix, audit JSONL with anchors, `/mcp` endpoint, MCP 1740 lines.

**Defects / risks**
- **D-MCP1 (P2):** gateway request body/timeout caps not verified in the route; add explicit max body + per-request timeout.
- **D-MCP2 (P2):** 1,740-line `Mcp.kt`; split into core/routes/certs later (DASH-style).
- **D-MCP3 (P2):** no UI surfacing of per-token last-used/expiry in a single table (tokens page has rows; verify sorting/filter).

**Proposal:** body/timeout limits + tests; split file; tokens table polish.
**Acceptance:** oversize body → 413; timeout → 504 JSON; split compiles with identical tests.
**Priority: P2.**

## 9. AI / OpenCode

**Current:** AI providers (presets, models, health check, usage/cost), routing chain (4 task slots), local llama runtime + model manager, routines/briefs, OpenCode guarded setup with provider verification and vault-stored keys, model catalog, restart/wait.

**Defects / risks**
- **D-AI1 (P0, security):** provider API keys for the **AI stack** are held in `AiProviders.apiKeys` and persisted via config (`setApiKey`, `getApiKey`, save/load) — app-private but **not Keystore-encrypted**, while OpenCode keys use the vault. Unify on `SecretStore`/vault with migration.
- **D-AI2 (P1, security):** some providers pass the key in the **URL query** (`AiProviders.kt:279, 305, 342, 404`) — leaks to logs/proxies; use headers (`x-goog-api-key`, `Authorization`) where supported and redact errors.
- **D-AI3 (P1, correctness):** OpenCode data loss on module restart remains an open note; state dirs/persistence need a test.
- **D-AI4 (P1, scope):** routing has 4 task slots (default/chat/brief/coding); REQ-028 wants 13 types.
- **D-AI5 (P2):** local llama GPU path crashes on Adreno → CPU only; document/auto-fallback.

**Proposal:** vault migration + header auth; OpenCode persistence test + fix; 13-type matrix; GPU fallback badge.
**Acceptance:** no plaintext keys (test); provider calls carry no key in URL; OpenCode survives restart with data; 13 types routed and tested.
**Priority: P0 (keys) / P1 (rest).**

## 10. Updates

**Current:** release list from GitHub, epoch check before download, download/apply/upload/install, prefs (channel/auto/Wi-Fi), 14-asset signing fingerprint assertion in the Release workflow, module updates separate.

**Defects / risks**
- **D-U1 (P1, supply chain):** downloaded APK is not verified against the release's `SHA256SUMS` before install (Android verifies signature on install, but an early mismatch check would fail fast and match the documented user procedure).
- **D-U2 (P2):** no download size cap; a huge asset can fill cache.
- **D-U3 (P2):** auto-check cadence can contact GitHub while the dashboard polls; ensure single-flight.

**Proposal:** fetch `SHA256SUMS` and compare before apply; cap download at e.g. 300 MB; single-flight check.
**Acceptance:** corrupted APK rejected with clear error; oversize rejected; one network check per interval (test).
**Priority: P1.**

## 11. Backup / HA

**Current:** backup manifest + includes (settings/modules/media/databases), vault migration payload, restore snapshots settings first, SQL import, HA status/replication (AES-GCM chunks, v3 manifests, lease), scheduled/cloud backup cores exist.

**Defects / risks**
- **D-H1 (P1, correctness):** HA acceptance is still an open note ("HA must be real: monitoring, keepalive, failover, copies and hot migration"); no recorded failover drill.
- **D-H2 (P2):** cloud backup target UI/credential storage needs the secrets migration (same as D-AI1).
- **D-H3 (P2):** backup size/progress UI exists; add integrity verify action (compare manifest hashes).

**Proposal:** HA drill script + evidence; cloud credentials via vault; verify-backup button.
**Acceptance:** documented failover drill with timings; restore verification passes; credentials encrypted.
**Priority: P1.**

## 12. Vault

**Current:** entries encrypted with Android Keystore AES-GCM (alias), metadata list, add/reveal/delete, backup migration payload, reveal requires session (dashboard/app lock).

**Defects / risks**
- **D-V1 (P1, security/UX):** reveal is not user-auth gated per action (guide states the Keystore key is not user-auth-required; app lock is the perimeter). Add an optional biometric/PIN gate per reveal (and audit reveal events).
- **D-V2 (P2):** the old note "الخزنة لا تُفتح (#vault returns Overview)" appears stale — nav + `registerPage('vault')` now exist; mark the note Fixed/verify.

**Proposal:** optional per-reveal auth + audit; close stale note with verification.
**Acceptance:** with the gate on, reveal asks for auth; audit records reveal; note closed with evidence.
**Priority: P1.**

## 13. Auth / security (platform)

**Current:** dashboard password (constant-time compare), session cookies (HttpOnly/SameSite=Strict, Secure when https), bearer tokens, per-peer + global rate limits (5/15 min, 50/15 min cooldown), session cap 20, max TTL 30 days, browser-shape gate (`sec-fetch-site`, Origin, custom header), firewall, loopback not trusted, MCP own auth.

**Defects / risks**
- **D-S1 (P0, coverage):** `docs/dashboard-routes.json` records method/path/status/shape but **no auth mode** (all 190 entries have no auth field) — DASH-R1 acceptance A-3 (100 % auth coverage) cannot be machine-checked.
- **D-S2 (P2):** duplicate condition in `browserAllowed` (`AuthSecurity.kt:103`: `x-phoneserver-request` checked twice).
- **D-S3 (P2):** GET triggers with side effects (`/api/modules?check=1`, `/api/update?refresh=1`) — move to POST for CSRF hygiene.

**Proposal:** add `auth` to the snapshot + test that every `/api/**` has an explicit mode; tidy duplicate; POST triggers.
**Acceptance:** snapshot auth coverage 100 %; route test fails on missing auth; GET triggers return 405.
**Priority: P0 (S1) / P2 (rest).**

## 14. Control panel / feature index / performance

**Current:** Signal Console 7 sections, merged Live cluster, bounded Pinned+Recent, visible Enable tags, feature index `#features` (43 rows), palette (pages/tabs/feature rows/top actions), breadcrumbs/deep links, 360/412 RTL screenshots; dashboard.html ~12k lines/1 MB gzip-served.

**Defects / risks**
- **D-P1 (P1, coverage):** feature index has 43 rows while the CP-R1 census listed ~56 groups; ensure every route group from `docs/dashboard-routes.json` maps to a row (test).
- **D-P2 (P2, perf):** 1 MB single-file dashboard blocks first paint on low-end phones; consider splitting static JS or precompressing (gzip already), measure LCP on device.
- **D-P3 (P2, UX):** palette indexes "top actions" only — extend or document the limit.

**Proposal:** generated feature-index coverage test; measure/paint budget; palette coverage.
**Acceptance:** every route group maps to a feature row (fail test otherwise); LCP budget recorded on 360 px device.
**Priority: P1 (P1).**

---

## 15. Prioritized P0/P1 backlog for 1.1.0

### P0 (blocks 1.1.0; security/verification)
1. **Direct Share auth + fallback** (D-F1/D-F2) — token-gated signaling, rate limit, implement or hide fallback; tests.
2. **Cluster presence alerts** (D-C1) — critical offline, lock-screen visibility, fingerprint identity, runtime POST_NOTIFICATIONS; tests + device check.
3. **Secrets at rest** (D-AI1/D-A3) — AI keys + DDNS tokens to vault/Keystore with migration; no plaintext at rest test.
4. **Route auth coverage** (D-S1) — snapshot `auth` field + 100 % `/api/**` test.
5. **Device-control verification + security PASS** (D-T1) — device grants, confirmation cards, live mute, real calls/SMS; review → PASS.

### P1 (1.1.0 flagship quality)
6. Diagnostics cache + per-probe timeout (D-G1/G2).
7. `presenceTick` failure logging/backoff (D-C2/C3).
8. OpenCode persistence on restart (D-AI3).
9. Vault per-reveal auth gate (D-V1).
10. Module destructive-action audit (D-M1).
11. HA acceptance drill + evidence (D-H1).
12. AI provider keys in headers, no URL query (D-AI2).
13. Feature-index coverage test + palette coverage (D-P1).
14. Update SHA256SUMS verification + download cap (D-U1/U2).
15. AdGuard periodic verify + Overview chip (D-A1).
16. Files listing pagination (D-F3).
17. Telephony provider queries off-thread (D-T2).
18. Notification default capture opt-in + listener health chip (D-N1/N2).

### P2 (2.0.x / polish)
Module restart/rollback (D-M3), rollout progress/cancel (D-C4), diagnostics export (D-G3), DNS self-query (D-A2), firewall rule cache (D-A4), file quotas (D-F4), MCP body/timeout + split (D-MCP1/2), GPU fallback badge (D-AI5), backup verify button (D-H3), duplicate header (D-S2), GET triggers → POST (D-S3), dashboard bundle size (D-P2).

---

## 16. Suggested 1.1.0 batches (feeds REL2-R1a…j)

| Batch | Items | Owner |
|---|---|---|
| **B1 security/auth** | P0-1, P0-3, P0-4, S2/S3 | EXEC + GOVERNANCE |
| **B2 device verification** | P0-5, P1-17, 3.1/3.6 | EXEC + ASSURANCE |
| **B3 cluster + notifications** | P0-2, P1-7, P1-18 | EXEC |
| **B4 diagnostics/UI/perf** | P1-6, P1-13, P1-16 | EXEC + ASSURANCE |
| **B5 AI/OpenCode** | P0-3 (AI), P1-8, P1-12, 13-type routing | EXEC |
| **B6 HA/backup/vault/updates** | P1-9, P1-10, P1-11, P1-14, P1-15 | EXEC + GOVERNANCE |

---

## 17. Evidence

- Source: `Dashboard.kt` (483-line core) + `Dashboard*Routes.kt` (15 modules; `DashboardModuleRoutes.kt` 1,083) + `DashboardSupport/AssetServer`; `Cluster.kt` (1,176), `SharesApi.kt` (133), `NotificationInbox*` (421/334), `PhoneTelephony.kt` (636), `CallLogCore` (152), `SmsCore` (166), `PhoneCallCore` (104), `PermissionAuditCore` (203), `Mcp.kt` (1,740), `AiProviders.kt`, `OpenCode.kt` (218), `Updater.kt` (684), `BackupCore.kt` (94), `Ha.kt` (632), `CredentialVault.kt` (171), `AuthSecurity.kt` (116), `Ddns.kt` (248), `Firewall.kt` (432), `AdGuardTls.kt` (430), `DnsForwardBridge.kt` (586), `FileBrowser.kt` (370).
- `docs/dashboard-routes.json`: 190 entries, fields method/path/status/shape — **no auth field**.
- `dashboard.html`: 7 sections + Recent, 27 page entries, 43 feature-index rows, 337 `data-act` names.
- `docs/NOTES.md`: 52 open entries (several AdGuard/OpenCode/device items marked "needs device check").
- v1.0.58 release notes; `docs/CONTROL-PANEL-REBUILD-REQ014.md`; `docs/DASHBOARD-REFACTOR-REQ012.md`.

**Status:** REV-R1 COMPLETE — 5 P0, 13 P1, 9 P2 findings with evidence and acceptance, mapped into 6 batches feeding REL2-R1a…j. No code changed.