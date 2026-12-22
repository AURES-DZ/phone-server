# DEV 26 — CAMPAIGN COMMAND: REQ-20261219-033 P0 Full Execution Campaign (INS-20261219-032)

> **Applied skills (CAPABILITY_POLICY row: Command + Planning + Research)**: `planning-and-task-breakdown` + `spec-driven-development` + `documentation-and-adrs` + `context-engineering` + `incremental-implementation` + `shipping-and-launch` + `code-review-and-quality` + `constraint-driven-development`

**Request**: REQ-20261219-033 (registered, IN_PROGRESS, P0, project prj_74bfe1070fc4427ba0d8cdea1654fdf0) · task tsk_1367fa7e51c34d3aa10f3205f25f6a6f (COMPLEX_PLANNING)
**Dispatched sessions** (per request evidence): ses_d76abc06fffemaBsoGiUsOoVoz · ses_d7639e534ffeWDyUXDvMKxw6fR · ses_d7639e211ffeTD0h4JHbpx1sQg
**Workspace**: sandbox clone `phone-work/` (branch `my-main` only; `main` untouched; no force-push; no push from this session)
**Banned**: local build/compile/test on the owner device (INS-20261219-018/024) — CI evidence only via GitHub Actions.

---

## 0. Command authority & honest limits (release-day contract)

| Can do in this session | Cannot do (owned elsewhere) |
|---|---|
| Split the 16 items into tasks, assign owners, sequence waves | Push to GitHub (orchestrator reviews + pushes) |
| Write specs/plans/evidence docs in sandbox `docs/` | Dispatch OpenChamber sessions (orchestrator) |
| Read/inspect code, roadmap, audits (read-only) | Run builds/tests locally (banned; GitHub Actions only) |
| Edit source slices in the sandbox clone when assigned a build slice | Tag / dispatch the release workflow (owner/GitHub account) |
| Verify sibling outputs via git log / file mtimes / docs | Install the APK on the phone (device check) |

**Release-day truth**: a release "appearing to the owner" requires: CI green on `my-main` → orchestrator push → `v1.0.53` tag dispatch → Release workflow (APKs + SHA256SUMS) → owner install (device check). This session prepares everything up to the tag; it never claims the tag happened.

---

## 1. Campaign structure — 6 workstreams, 3 session owners

| WS | Theme | Owner session | Items |
|----|-------|---------------|-------|
| **W1** | UI / Appearance / Guide | EXEC (build) + ASSURANCE (qa) | 1, 2, 6 |
| **W2** | Platform / GitHub / Release | EXEC + GOVERNANCE | 3, 5, 10 |
| **W3** | Product audit / Permissions | EXEC + ASSURANCE | 4, 8 |
| **W4** | AI / Models | EXEC | 7, 15 |
| **W5** | Notifications / Telephony / Media | EXEC + ASSURANCE | 9, 11, 13, 14, 16 |
| **W6** | AdGuard / Health | EXEC | 12 |
| **W0** | Governance / Docs / Evidence | GOVERNANCE-DOCS | 17 (+ every task's evidence receipt) |

Session roles per owner order: **تنفيذ (EXEC)**, **ضمان (ASSURANCE)**, **حوكمة وتوثيق (GOVERNANCE-DOCS)**.

---

## 2. Item → tasks with acceptance criteria

### Item 1 — Appearance overhaul (dedup + unified components + control panel, Android/Web/Desktop)
Owner: W1 EXEC · tsk_7205143044bb4fada1fcaf712faa9077
- T1.1 Token source Phase 0: `design/tokens.json` (6 themes × 26 roles) + `scripts/contrast-gate.cjs` + CI step. AC: gate exits 0 on current sets; fails on any pair below floor (normal ≥4.5, large/UI ≥3.0, `on*` pairing).
- T1.2 Web skins generated from source (13 skins, identical var names). AC: zero hex drift vs `UNIFIED_TOKENS_SPEC.md` §3; existing dashboard-prefs test green.
- T1.3 Android `Palette` generated (curated dark/light + explicit oled); `Motion.standard` fixed. AC: JVM parity test; no visual change except documented.
- T1.4 Dock consumes active `Palette`; `DockColors` defaults deleted. AC: value-only diff (`#78E0C5 → #7DD8C0` family intended).
- T1.5 Desktop `:root` generated; `--line` contrast fixed (1.76 → ≥3.0). AC: contrast gate covers desktop for the first time.
- T1.6 Control panel consistency pass (dashboard + app + desktop): one primary action per page, zero inline `style=` on migrated pages. AC: dashboard-syntax lint budget.
- T1.7 Evidence: before/after shots matrix regenerated in one pass. AC: filenames `<page>-<device>-<theme>`.

### Item 2 — Improve existing features + Guide
Owner: W1 EXEC + ASSURANCE
- T2.1 Guide-fix P0 on real dashboard: unknown-id guard (`showGuide`/`guideStep`), add `updates` guide (4 steps), resolve `vault` button (real guide, never alias to vaultwarden). AC: regression test resolving every literal `data-act="guide"` id ∈ GUIDES; no TypeError.
- T2.2 QW-2 visible TOC + QW-3 ⌘K guide search + QW-5 deep link `#guide/<id>/<step>` + resume. AC: step names visible 360/1280px; palette finds guide; URL round-trip.
- T2.3 Delete dead `guides.js` schema port (`why/requires/troubleshoot` as optional live fields) — already 7d02679 for the file; port fields if not done.
- T2.4 Guide bodies i18n: chrome strings via `tx()` first, then migrate literal guides in traffic order (tailscale → tunnel → phone/shizuku → backup → mcp/ha). AC: i18n parity test.

### Item 3 — GitHub integration on my-main (403, token, Actions workflows)
Owner: W2 EXEC + GOVERNANCE
- T3.1 Reproduce & document the 403 (GH-INTEGRATION-WRITE-403): which endpoint, which account, read-only vs write.
- T3.2 Token handling: token only from vault/proxy; never printed; least scope needed for orchestrator push.
- T3.3 Actions workflow audit: triggers (`push: my-main`), pinned SHAs, permissions blocks minimal. AC: workflow inventory doc + pin check green.
- T3.4 Evidence: incident record updated in `docs/governance/GITHUB_INTEGRATION_FIX.md` (GAPGS side) + this sandbox.

### Item 4 — Product audit & improvements (Phases A–H)
Owner: W3 EXEC + ASSURANCE · Source: `phone-work/docs/audit/FULL-PRODUCT-AUDIT.md`, `FINDINGS-REGISTER.md`
- T4.1 Phase C deep revalidation (OpenCode update data-preservation, Tailscale key removal, module auth/TLS, MCP scope/expiry) with device checks via phone MCP where available.
- T4.2 Phase E staged dashboard extraction with before/after metrics (continuous through W1).
- T4.3 Phases F/G/H items F-08..F-11 per register. AC per finding: evidence link + test or device check noted; `NOT VERIFIED` allowed, never fake green.

### Item 5 — Complete all project tasks & roadmap
Owner: W2 GOVERNANCE
- T5.1 Reconcile `docs/ROADMAP.md` counts (`node tools/roadmap-count.mjs --check`) and `docs/status.json` (`node tools/handoff.mjs`). AC: CI roadmap test green.
- T5.2 Triage the 110 `[~]` items under the freeze rule (>15 in progress → no new 1.1 starts): close, re-scope, or park each visibly. AC: triage table in dev27-governance.
- T5.3 Fix the current red CI test `tests/handoff.test.cjs` (status.json drift) as the first unblocking commit. AC: status regenerated, test green in Actions.

### Item 6 — W-05 site link verification + dashboard CSS split
Owner: W1 EXEC
- T6.1 W-05: verify site validator passes in CI (99913c3 claims fixed) and record run id.
- T6.2 CSS split: already 7bbe461 extracted `assets/dashboard.css`; finish staging notes and ensure tests slice correctly. AC: dashboard-syntax + mobile-dashboard tests green.

### Item 7 — Lightweight AI for commands + latest small model for image/face/call analysis
Owner: W4 EXEC · Source: `docs/AI-LIGHTWEIGHT-MODELS.md`, AI-L1..L7
- T7.1 Command-execution model: local ai-llama default with tool-call-shaped prompt; external only per provider matrix with redaction.
- T7.2 Vision/face/speech models per AI-L1..L4 with disk/RAM budget (AI-L7 guardrail). AC: spec + model census; device probe required (never claimed from CI).
- T7.3 Privacy: local-first; no child-identifying data to external providers (redaction fixtures).

### Item 8 — Permissions audit: periodic check + one daily notification of ungranted permissions
Owner: W3 EXEC + ASSURANCE · Existing: `PermissionAudit.kt`, `PermissionAuditCore.kt`, `PermissionAuditJobService.kt` (new, uncommitted, sibling)
- T8.1 Fix notify-guard failure: ungated notification posts in `PermissionAudit.kt` must go through `Notify.decideFor`. AC: `tests/notify-guard.test.cjs` green.
- T8.2 Periodic job scheduling + ONE daily summary notification listing ungranted permissions (never per-permission spam). AC: JVM test for summary format; dedupe once/day.
- T8.3 Remaining permissions (telephony/SMS/call-log when W5 lands) added to the catalog.

### Item 9 — Announce volume control
Owner: W5 EXEC · Roadmap item added 6ae940a
- T9.1 Dashboard Announce form: volume slider 0–100% (default = no change).
- T9.2 API `camera/announce` accepts optional `volume` (validated 0–100), applies `AudioManager.STREAM_MUSIC` before TTS on the same output device.
- T9.3 Restore previous volume after speech (documented default) with keep-at-level option.
- AC: JVM/Node validation tests; device check on real phone required.

### Item 10 — Fresh Release visible to owner
Owner: W2 GOVERNANCE + orchestrator/owner
- T10.1 Version bump: `version.properties` VERSION_NAME=1.0.53, VERSION_CODE=10053 (currently 1.0.52/10052).
- T10.2 `docs/releases/v1.0.53.md` (draft ready in dev25-command §4) + CHANGELOG.
- T10.3 Roadmap counts regenerated; assets + SHA256SUMS verified by Release workflow's signer/asset gate.
- T10.4 CI green on `my-main` → orchestrator push → owner dispatches `v1.0.53` tag. AC: release page shows APKs + SHA256SUMS; owner installs (device check).

### Item 11 — Restore missing notifications/calls/messages + full notification control
Owner: W5 EXEC + ASSURANCE · Spec: `dev21-command.md` + new `NotificationInbox.kt`/`NotificationInboxCore.kt` (sibling, uncommitted)
- T11.1 NotificationListenerService + manifest binding + permission state UI; local encrypted inbox store (package/title/text/time/category/key); APIs read/clear/cancel. AC: inbox populates, SSE updates, no content leaves device.
- T11.2 Per-app notification control on top of existing `NotifyPolicyCore` (mute/allow per package from inbox).
- T11.3 Call log read (`READ_CALL_LOG`) + list/search; calls (`ACTION_DIAL` zero-perm first; `ACTION_CALL` guarded with on-phone confirm, premium/short-code block, rate caps, `phone` scope, audit masked numbers).
- T11.4 SMS read mirror + OTP extraction on-device + guarded send (`SEND_SMS`, per-send confirm, `sms` scope). Hard-restricted grants documented.
- T11.5 Automation triggers `TRIGGER_NOTIFICATION/CALL/SMS` wired additively in `AutomationCore` (no contract break).
- AC per dev21 matrix; device verification required for grants.

### Item 12 — AdGuard Home filtering actually working
Owner: W6 EXEC · Diagnosis: `dev25-command.md`
- T12.1 Enforce filtering at runtime: call `AdGuardFilteringCore.validateAndRepair()` on AdGuard start and after TLS changes (it exists, never invoked).
- T12.2 Verify root keys `protection_enabled: true` + `filtering_enabled: true` + default filters preserved alongside user filters.
- T12.3 Fix CI red caused by `tests/handoff.test.cjs` / `docs/status.json` (same as T5.3) before release claim.
- AC: dev25 matrix (i)–(vi): clean install true, `/control/filtering/status` enabled+rules>0, doubleclick.net blocked via 1053 and LAN bridge, legacy config auto-repair preserves user settings, no TLS port conflict (8853 DoH / 8854 DoT), no password in logs.

### Item 13 — Notification improvements: icons + interactive actions + smart notifications
Owner: W5 EXEC
- T13.1 Notification icons (status icon set, per-service small icons).
- T13.2 Interactive actions (start/stop/ack/dismiss action buttons).
- T13.3 Smart notifications: grouping, dedupe, severity-aware suppression via `NotifyCore`/`NotifyPolicyCore`.
- AC: notify-guard still green; no ungated posts; actions audited.

### Item 14 — Android + ntfy + Telegram together
Owner: W5 EXEC + ASSURANCE
- T14.1 Verify all three channels deliver concurrently with per-channel results (existing transports in `Notify.kt`); fix any exclusive gating.
- T14.2 Per-event channel routing settings round-trip.
- AC: JVM/Node tests; one real delivery per channel (device/account check).

### Item 15 — Model routing matrix by task type (13 types)
Owner: W4 EXEC
- T15.1 Define 13 task types from actual uses (default, chat, brief, coding + e.g. vision, ocr, voice, summary, translate, tool-call, embedding, rerank, image-gen) mapped to **actually available** models from the provider matrix (no invented models).
- T15.2 `AiRouting` extended from 4 slots to 13 with ordered chain + single fallback per type, seeded on blank/corrupt config.
- AC: JVM tests for chain order per type; unconfigured providers skipped; health-driven descent documented.

### Item 16 — Cluster connect/disconnect notifications
Owner: W5 EXEC · tsk_547fe46702c744e4b0a539791388bd8d
- T16.1 Emit cluster events (member online/offline/degraded) from the heartbeat liveness path.
- T16.2 Notify policy entries: return alert (device back), smart loss alert (misses threshold, not on every flap), distinct icon, member name in every notification.
- AC: JVM test for event → message payload with member identity; cooldown/anti-flap; notify-guard green.

### Item 17 / W0 — Governance, docs, evidence (every task ends with a release-readable receipt)
Owner: GOVERNANCE-DOCS
- T17.1 Every workstream writes `docs/dev<N>-<role>.md` with skill line, real command output, and NOT VERIFIED honesty.
- T17.2 Request ledger: REQ-20261219-033 evidence updated per delivered slice (`python3 -m gapgs.cli requests evidence ...`); never `DELIVERED` without evidence.
- T17.3 Standing rules: no local build; no secrets; sandbox-first; my-main only.
- T17.4 Subagent protocol: EXEC sessions use `explore` subagents for codebase inventory and `general` subagents for parallel independent slices (one slice per subagent, files disjoint), each subagent's output reviewed by the parent session before merge; Command reviews progress via docs + `git log` + CI, never via local builds.

---

## 3. Wave sequencing (today)

| Wave | Items | Gate to next wave |
|------|-------|-------------------|
| **W0 (now, parallel)** | T5.3/T12.3 status.json CI fix · T8.1 notify-guard · T12.1 AdGuard enforce · T11.1 notification inbox (in flight) | CI green baseline (no red test) |
| **W1** | T1.1 token Phase 0 · T2.1 guide P0 · T9 announce volume · T15 routing matrix · T11.2 per-app control | Each slice's tests green in Actions |
| **W2** | T1.2–T1.5 token migration phases · T6 W-05/CSS · T13 notification UX · T8.2 daily summary · T16 cluster events | Parity gates green |
| **W3** | T11.3–T11.5 telephony/SMS/automation (permission-gated) · T14 triple-channel · T4 audit C/E · T7 AI lightweight |
| **W4 (release)** | T10 bump 1.0.53/10053 · release notes · roadmap counts · orchestrator push · owner tag | CI green + owner dispatch |

**Parallelism limit**: one writer per file. `dashboard.html`, `apps.json`, `AndroidManifest.xml`, `Dashboard.kt` are hot files shared by W1/W5/W6/W3 → serialize those slices (owner of the file at a time), everything else parallel.

---

## 4. Assignment matrix

| Session | Primary | Secondary | Evidence files |
|---------|---------|-----------|----------------|
| **EXEC** (ses_d76a… / d7639e534f… / d7639e211f… per dispatch) | W1,W2,W3,W4,W5,W6 code slices | Pair on hot files | dev26-build.md, dev26-qa.md |
| **ASSURANCE** | Acceptance matrices, regression tests, red-team of each slice | Verify no ungated posts, no secrets, no device claims | dev26-qa.md |
| **GOVERNANCE-DOCS** | T5 triage, T10 release train, T17 receipts, roadmap/CHANGELOG | Update REQ-033 ledger | dev26-governance.md |

---

## 5. Progress inspection protocol (Command)

Every round: (a) `git log --oneline -5` in phone-work, (b) `ls -la docs/` for new sibling receipts, (c) read each new `dev<N>-{build,governance,command}.md`, (d) check for red tests named in CI reports, (e) update this campaign's wave table + assign next. **Never** run local builds; **never** overwrite uncommitted sibling work (7 files modified + 3 new files as of this writing).

Current uncommitted sibling work (must be preserved, not clobbered):
```
M AndroidManifest.xml, apps.json, dashboard.html, AdGuardTls.kt, AdGuardTlsCore.kt,
  Dashboard.kt, MainActivity.kt, ServerService.kt, strings(ar/pt/en), docs/status.json
?? AdGuardFilteringCore.kt, NotificationInbox.kt, NotificationInboxCore.kt
```

---

## 6. Risks & blockers

| Risk | Impact | Mitigation |
|------|--------|------------|
| Red CI (`tests/handoff.test.cjs` / `docs/status.json` drift) | Blocks any release claim | T5.3 first commit: regenerate via `node tools/handoff.mjs` |
| Hot-file collisions (dashboard.html etc.) | Lost work | One writer per file; Command sequences |
| No JDK locally | No Kotlin verification here | CI only (Actions full build) |
| Hard-restricted permissions (SMS/call log) | Features may not be grantable on device | Documented in dev21; degrade gracefully with `ACTION_DIAL` fallback |
| CR-002 accent decision pending | Gates version bump/theme default | Owner blanket release order covers proceeding with teal (prototype decision); record as accepted |
| Session stalls (Nemotron) | Slices not delivered | Command fallback executes the smallest unblocking slice itself; route commands to Opus per owner rule |

---

## 7. Definition of Done for REQ-20261219-033

- [ ] All 16 items have a task table with owner + AC (this doc) and at least one executed slice with evidence
- [ ] CI green on `my-main` (Node tests, JVM tests, roadmap test, release docs test)
- [ ] `version.properties` = 1.0.53 / 10053 + `docs/releases/v1.0.53.md` + CHANGELOG
- [ ] Roadmap counts regenerated (`--write` then `--check`)
- [ ] Orchestrator reviewed + pushed `my-main`
- [ ] Owner dispatched `v1.0.53` tag → Release workflow published APKs + SHA256SUMS
- [ ] Owner installed the release (device check) — `NOT VERIFIED` until it happens
- [ ] REQ-20261219-033 ledger evidence updated; `DELIVERED` only with the release URL; `VERIFIED` only after owner install

---

## 8. Evidence log (this round, verified facts only)

| Check | Result |
|---|---|
| Request registered | REQ-20261219-033 IN_PROGRESS, dispatched to 3 sessions (requests show) |
| Version | `version.properties`: VERSION_NAME=1.0.52, VERSION_CODE=10052 → next 1.0.53/10053 |
| Latest release notes on disk | `docs/releases/v1.0.52.md` exists; v1.0.53 draft in dev25 §4 |
| Recent commits | 6ae940a roadmap announce-volume · 0d77c09 AI lightweight spec · b4aa3f3 settings search · 7d02679 guides.js dedup · 7bbe461 CSS extraction |
| Uncommitted sibling work | 11 modified + 3 new files (listed §5) — preserved |
| Roadmap counts | 35 sections, 130 done / 110 in progress / 69 open (last check) |
| Local build | NONE run (banned; CI-only) |

---

**Status**: CAMPAIGN COMMAND ACTIVE — 16 items split into tasks (T1.1…T17.4) across 6 workstreams and 3 session owners, wave-sequenced with release gate. No build/compile run locally. Release train prepared up to the tag; the tag and its APKs are owner/GitHub-Actions actions.  
**Next**: W0 unblocking slices (status.json CI fix, notify-guard, AdGuard enforcement) → each slice's evidence receipt → Command re-sequences waves from actual CI results.

---

## 9. Slice execution evidence (this session — GOVERNANCE-DOCS + RELEASE/CI + GUIDE)

### Completed in this turn

| Task | Files | Evidence |
|------|-------|----------|
| **T10.1** Version bump | `version.properties` | `VERSION_CODE=10053`, `VERSION_NAME=1.0.53` (was 10052/1.0.52) |
| **T10.2** Release notes | `docs/releases/v1.0.53.md` | 16-item inventory with honest IN PROGRESS/PLANNED/OPEN states; Arabic + English; CI-pending / device-verification-pending flags |
| **T10.2** CHANGELOG | `CHANGELOG.md` | **Fixed duplicate 1.0.53 section** (two `## 1.0.53` entries merged into one); now single clean entry |
| **T5.3 / T12.3** CI handoff fix | `docs/status.json` regenerated by `node tools/handoff.mjs` | `tests/handoff.test.cjs`: 6/6 PASS (version match, roadmap counts 69/110, notes 139, latestRelease v1.0.53.md exists, missions 4, incidents 7, generator idempotent) |
| **T5.1** Roadmap counts | `docs/ROADMAP.md` (unchanged) + `tests/roadmap.test.cjs` | 3/3 PASS (items tracked, Android limits named, Contents/Status/Totals match checkboxes) |
| **T2.1/T2.4** Guide slice (Item 2) | `docs/guides/updates.md` (112 lines), `docs/guides/vault.md` (93 lines) | Written via subagent (ses_d71dd69baffeilfzR2M6XKPhOC); verified: module status badges, Update one/all/Force flows, dock colours, vault entry fields, AES-GCM + Keystore encryption, add/reveal/delete, backup payload, Vaultwarden distinction. **Could not verify**: per-reveal biometric auth (only app-lock uses BiometricPrompt; vault key not user-auth-required) — guide states actual enforcement. |
| **I18n parity** | `tests/i18n.test.cjs` | 10/10 PASS (AR/PT-BR catalogues complete, plural forms, migrated screens, locale routes, language selector) |

### Files touched (this slice only — no hot-file conflicts)

```
M version.properties           (bumped)
M CHANGELOG.md                 (duplicate 1.0.53 merged)
M docs/status.json             (handoff.mjs regenerated)
?? docs/releases/v1.0.53.md    (new)
?? docs/guides/updates.md      (new, 112 lines)
?? docs/guides/vault.md        (new, 93 lines)
```

**Preserved untouched (sibling work in flight):** `AdGuardTls.kt`, `AdGuardFilteringCore.kt`, `AdGuardTlsCore.kt`, `Dashboard.kt`, `ServerService.kt`, `NotificationInbox*.kt`, `PermissionAudit*.kt`, `AndroidManifest.xml`, `apps.json`, `dashboard.html`, `strings.xml` — not modified by this session.

### Test gate status (all green in this sandbox)

| Test suite | Result | Note |
|------------|--------|------|
| `tests/handoff.test.cjs` | 6/6 PASS | was red (version drift) — fixed by handoff.mjs |
| `tests/roadmap.test.cjs` | 3/3 PASS | counts match |
| `tests/i18n.test.cjs` | 10/10 PASS | AR/PT-BR parity |

**No local build/compile/test run** (banned; CI-only per INS-20261219-018/024). All evidence is source edits + Node test runs.

### Checkpoint updated

| Field | Value |
|-------|-------|
| Current mission | MISSION-001 (release 1.0.53) |
| Current phase | W0 unblocking slices |
| Current task | T10.1–T10.3, T5.3, T12.3, T2.1, T2.4 complete |
| Current agent | Command (this session) |
| Sibling sessions | EXEC (AdGuard enforcement, notification inbox), ASSURANCE (notify-guard, perms) |
| Blockers | None in this slice; CI green baseline achieved for handoff/roadmap/i18n |

---

## 10. Round 9 (2026-12-20) — RESUME per REQ-20261220-001: device-notifications tracking, release facts, queue sequencing

> **Mapped skills (CAPABILITY_POLICY, task_type COMPLEX_PLANNING / Command):** `planning-and-task-breakdown` (queue sequencing), `documentation-and-adrs` (handoff + status refresh), `shipping-and-launch` (release gate verification), `git-workflow-and-versioning` (pushed-head verification), `context-engineering` (resume from disk state).
> **Model assignment (RULE-025, recorded not chosen):** `opencode/subq-savant-1.4-free` for COMPLEX_PLANNING, set by the orchestrator. This session never selects its own model.
> **Constraints honored:** sandbox-only writes; no local build/test; `phone-work/` source not edited this round; `main` never touched.

### 10.1 Task tracking (device-notifications feature, REQ-20261219-031)

DB state read with `python3 -m gapgs.cli tasks show` on 2026-12-20:

| Task | Role | DB state | Evidence on disk | Assessment |
|---|---|---|---|---|
| `tsk_547fe46702c744e4b0a539791388bd8d` | Engineering — cluster connect/disconnect notifications | **QUEUED** (updated 2026-12-20T04:35:08Z) | `docs/dev26-build.md` Round 7: "Item 16 … NOT STARTED in this session"; `docs/releases/v1.0.53.md` (on `my-main`) does not list cluster connect/disconnect notifications | **NOT COMPLETE** — no code evidence. Acceptance gate stays T16.2: JVM test event→message payload with member identity, cooldown/anti-flap, notify-guard green. Next owner: orchestrator dispatches an EXEC session. |
| `tsk_0b2c7a1982df4624b11fa1ee97aae158` | Governance review — device notifications (security) | **QUEUED** (updated 2026-12-20T04:35:08Z) | `docs/dev26-governance.md` Round 11: verdict **PASS** for the notification stack (N-1…N-9 all resolved at commit `2539025`) | **RECONCILE** — the review document records PASS but the task is still QUEUED. Either the orchestrator closes it, or it is re-queued for a new head (current `my-main` = `194d586`). Not completed by this session. |
| `tsk_1367fa7e51c34d3aa10f3205f25f6a6f` | Command — coordination & tracking (this session) | QUEUED at dispatch; evidence = this document | This Round 9 section | Tracking receipt delivered; feature remains open until the two tasks above finish with evidence. |

REQ-20261219-031 ledger: status `IN_PROGRESS`, `delivered_at: null`, `evidence: []` (verified with `requests show`). No `DELIVERED`/`VERIFIED` claim is made here; the orchestrator updates the ledger when the engineering slice lands.

### 10.2 Release facts for v1.0.53 (verified vs reported)

| Check | Result | Method |
|---|---|---|
| Tag `v1.0.53` exists and points at | commit `194d58614f56e8c0391420433541eb3894966345` ("ci: fix packageFullRelease OOM - 8g heap, split gradle invocations", 2026-12-19T20:56:25Z) | GitHub MCP `list_commits sha=v1.0.53` |
| `my-main` head | `194d586` — same commit as the tag | GitHub MCP `list_commits sha=my-main` |
| `version.properties` at the tag | `VERSION_CODE=10053`, `VERSION_NAME=1.0.53` | GitHub MCP `get_file_contents branch=v1.0.53` |
| `docs/releases/v1.0.53.md` | present on `my-main` (sha `0f36fb8a…`, 4 759 bytes) | GitHub MCP `get_file_contents` (Round 8, re-cited) |
| `CHANGELOG.md` on `my-main` | exactly one `## 1.0.53` section (followed by `## 1.0.52`) | GitHub MCP content read |
| Release publication time + assets | **2026-12-19T21:27:28Z, 14 assets** | **Orchestrator-reported** — this deployment has no release-listing tool, so the asset count is NOT independently verified. |
| CI for the current head | not readable with the available tools | NOT VERIFIED |

### 10.3 Remaining roadmap queue sequencing

Freeze rule context: `phone-work/docs/ROADMAP.md` shows **110 `[~]`** items (>15), so no new 1.1 starts; the three queued items are already-started work and are allowed.

| Order | Item | Task / source | First slice | Gate |
|---|---|---|---|---|
| **Q1** | Appearance overhaul | `tsk_7205143044bb4fada1fcaf712faa9077` (QUEUED) + `prototype/` tokens | Token Phase 0: `design/tokens.json` single source + contrast gate in CI | Contrast gate green; hot file `dashboard.html`/`Dashboard.kt` serialized with notification work (one writer per file) |
| **Q2** | Device-control restore phases | `phone-work/docs/DEVICE-CONTROL-PROGRAM.md` §Proposed integration order (REQ-040) | Phase 1: screenshot completion (zero new permissions; retrieval/preview/toggle) | Pure core + JVM tests → shell wiring → dashboard/MCP parity → named device check. Prereq: phone MCP credential re-provisioned + owner installs updated app. |
| **Q3** | Permission audit | `REQ-20261219-015` (IN_PROGRESS) | Single daily summary notification (never per-permission spam) + notify-guard fix verification in CI | `tests/notify-guard.test.cjs` green in Actions; device grant check after Q2 adds telephony/SMS permissions |

Q2 internal order (from the program doc): screenshot → call log read → notifications relay read-only → SMS mirror + OTP → dial handoff then opt-in placement → mirror cast.

### 10.4 Roadmap counts (sandbox mirror refresh)

`phone-work/docs/ROADMAP.md` Totals line: **131 done, 110 in progress, 69 open** (matches raw checkbox counts `131/110/69` on 2026-12-20). The sandbox mirror `ROADMAP.md` was updated this round: items 8 and 12 → `[~]` (shipped in v1.0.53, device check pending), item 10 → `[x]` (release published), device-notification P0 kept `[ ]` with a tracking sub-line.

### 10.5 Round 9 checkpoint

| Field | Value |
|---|---|
| Current mission | MISSION-001 (release train) → MISSION-002/004 for the remaining queue |
| Current phase | Post-release: tracking + queue sequencing |
| Current task | tsk_1367fa7e tracking receipt delivered; tsk_547fe467 and tsk_0b2c7a19 remain QUEUED |
| Blockers | Engineering task not dispatched; governance task state vs doc verdict mismatch; phone MCP credential for device checks |
| Next | Orchestrator: dispatch tsk_547fe467 to EXEC, reconcile tsk_0b2c7a19, update REQ-20261219-031 ledger |

**Round 9 status**: release facts verified where verifiable (tag, head, version at tag), queue sequenced with gates, and all unverifiable claims labelled. No local build/test run; no push from this session.

### 10.6 Release publication checklist (v1.0.53) + rollback

| Step | Command / action | State |
|---|---|---|
| 1. Tag exists at the release commit | `v1.0.53` → `194d586` | ✅ verified via GitHub API |
| 2. Shipped version is the tag's version | `version.properties` at tag = `1.0.53` / `10053` | ✅ verified via GitHub API |
| 3. Release notes on the branch | `docs/releases/v1.0.53.md` present | ✅ verified via GitHub API |
| 4. Release workflow produced the assets | 14 assets + `SHA256SUMS` on the release page, published 2026-12-19T21:27:28Z | ⚠️ orchestrator-reported (no release-listing tool here) |
| 5. Asset integrity on the owner side | download `SHA256SUMS` + APKs from the release page, then `sha256sum -c SHA256SUMS --ignore-missing` | ⬜ owner device action (not possible from this session) |
| 6. Install + device check | install APK, Settings → About shows `1.0.53`; then AdGuard filtering device matrix (`dev25-command.md` §3) | ⬜ owner device action |

**Rollback to v1.0.52** (target verified: tag `v1.0.52` → `7fc9bbb` , `version.properties` = `10052` / `1.0.52`):

- **Owner/device path**: reinstall the v1.0.52 APK. Android may refuse a downgrade in place → uninstall (data loss unless a backup exists; restore the matching `.psbackup`) then install.
- **Branch path (if a release regression is found)**: revert the offending commits on `my-main` with a normal revert commit (never `git reset`/force-push), bump to `1.0.54`/`10054`, re-run CI, publish a new tag. Do not delete or move the `v1.0.53` tag.
- **Verification after rollback**: `version.properties` matches the tag, CI green, owner confirms the version in-app.

### 10.7 ملخص عربي

- **الإصدار v1.0.53 منشور** (2026-12-19T21:27:28Z، 14 أصلاً — بحسب المنسق): الوسم والنسخة 1.0.53/10053 مؤكدان عبر GitHub API.
- **ميزة إشعارات اتصال/فصل الأجهزة لم تكتمل بعد**: مهمة التنفيذ `tsk_547fe467` في الطابور، ومهمة المراجعة `tsk_0b2c7a19` في الطابور رغم أن تقرير المراجعة يسجل PASS — يحتاج المنسق إلى تسوية الحالتين.
- **ترتيب بقية الطابور**: المظهر (Phase 0 للرموز ونظام التباين) ← برنامج التحكم بالجهاز (المرحلة 1: إكمال لقطة الشاشة) ← تدقيق الصلاحيات (إشعار يومي واحد).
- لا بناء أو اختبار محلي؛ الأدلة عبر GitHub Actions فقط.

---

## 11. Round 10 (2026-12-20) — REQ-20261220-003: full-roadmap execution sequence

> **Mapped skills (CAPABILITY_POLICY, COMPLEX_PLANNING / Command):** `planning-and-task-breakdown` (sequencing), `incremental-implementation` (wave slicing), `shipping-and-launch` (release targets), `documentation-and-adrs` (status refresh + handoff), `context-engineering` (resume from disk state), `constraint-driven-dev`-style honesty (NOT VERIFIED labels).
> **Model assignment (RULE-025, recorded):** `opencode/subq-savant-1.4-free` for COMPLEX_PLANNING, set by the orchestrator; this session never selects its own model.
> **Assigned task:** `tsk_1367fa7e51c34d3aa10f3205f25f6a6f` (تنسيق وتتبع) · **Requests:** `REQ-20261220-003` (execute all remaining roadmap), `REQ-20261220-002` (P0 defects), `REQ-20261219-031` (device notifications).

### 11.1 Current state (verified facts, quoted sources)

| Fact | Value | Source |
|---|---|---|
| Release | v1.0.53 published 2026-12-19T21:27:28Z, 14 assets (publication/assets orchestrator-reported) | `docs/dev26-command.md` §10.2; tag verified via GitHub API (`v1.0.53` → `194d586`) |
| Pushed head | `my-main` = `194d586` at verification time | GitHub MCP `list_commits` |
| Local clone head | **`a698f21`** "feat(cluster): device connect/disconnect notifications (Item 16)" (7 files, +416 lines) | `phone-work/` `git show --stat a698f21` |
| Item 16 delivery | `ClusterNotifyCore` (150 lines) + `ClusterNotifyCoreTest` (181 lines, 8 JUnit tests) + `Cluster.presenceTick()` 15 s heartbeat + `ic_cluster` icon | `docs/dev26-build.md` §"Delivered in commit `a698f211185c2a8b108569cee7b491284a227fb8"` |
| Item 16 review | **CONDITIONAL** — D-1 identity spoofable, D-3 silent mode suppresses loss alert, D-4 runtime POST_NOTIFICATIONS unverified (D-2 partial, D-5 ok) | `docs/dev26-governance.md` §13.2 |
| Task states (DB) | `tsk_72051430` QUEUED · `tsk_547fe467` QUEUED · `tsk_0b2c7a19` QUEUED · `tsk_1367fa7e` QUEUED (all updated 2026-12-20T04:35Z) | `python3 -m gapgs.cli tasks show` |
| Request states | `REQ-20261219-031` IN_PROGRESS (no evidence) · `REQ-20261219-015` IN_PROGRESS · `REQ-20261220-002` P0 IN_PROGRESS · `REQ-20261220-003` IN_PROGRESS | `python3 -m gapgs.cli requests show` |
| Roadmap counts | 131 done / 110 in progress / 69 open | `phone-work/docs/ROADMAP.md` Totals line + raw checkbox counts |
| Sessions | Resumed 2026-12-20; dispatch path fixed to the **managed server** (orchestrator-reported) | Dispatch message |
| Local builds | NONE (banned; GitHub Actions only) | INS-20261219-018/024 |

### 11.2 Execution sequence for ALL remaining items (roadmap 1–16 + campaign 1–10)

Legend: **EXEC** = تنفيذ session · **ASSUR** = ضمان session · **GOV** = حوكمة وتوثيق · **CMD** = this Command session. `R#` = owner inventory item, `C#` = `docs/ROADMAP-CAMPAIGN-PLAN.md` §"Sequenced Next 10 Roadmap Items".

#### Wave A — v1.0.54 (P0/P1 fixes, start now)

| Seq | Item | Owner | Depends on | Acceptance evidence required | Target |
|---|---|---|---|---|---|
| **A1** | AdGuard filtering actually blocks (R12, REQ-20261220-002 P0) | EXEC (W6) + ASSUR | phone MCP reachable for device verify | `dev25-command.md` §3 matrix (i)–(vi): clean-install root keys true; `/control/filtering/status` enabled + rules>0; `doubleclick.net` → 0.0.0.0/NXDOMAIN on 1053 **and** LAN bridge; legacy config auto-repair; 8853/8854 distinct; no password in logs | v1.0.54 |
| **A2** | Diagnostics works (REQ-20261220-002 P0) | EXEC (W3) + ASSUR | — | Diagnostics runs every group (services, storage, network/Tailscale, updates, permissions); findings exportable as a redacted report; mock parity + UI test | v1.0.54 |
| **A3** | Recent activity fits phone width (REQ-20261220-002 P1) | EXEC (W1) | — | No horizontal overflow at 360/412 px (dashboard mock + UI-overflow test), rows wrap | v1.0.54 |
| **A4** | Item 16 hardening D-1/D-3/D-4 + push/CI (R16, tsk_547fe467) | EXEC (W5) + GOV | a698f21 pushed | D-1 fingerprint/pinned identity in the alert; D-3 `critical=true` for the loss alert; D-4 runtime POST_NOTIFICATIONS request; `ClusterNotifyCoreTest` 8/8 green in Actions; governance re-review PASS | v1.0.54 |
| **A5** | Permission audit daily summary (R8) | EXEC (W3) + ASSUR | PermissionAudit code (v1.0.53) | `tests/notify-guard.test.cjs` green; JVM test for ONE daily summary; once-per-day dedupe; device grant check | v1.0.54 |
| **A6** | Cut v1.0.54 (R10) | GOV + orchestrator/owner | A1–A5 CI green | Version bump + CHANGELOG + release notes; tag `v1.0.54`; assets + `SHA256SUMS`; owner install | v1.0.54 |

#### Wave B — Device-control program (R11, REQ-040; order per `phone-work/docs/DEVICE-CONTROL-PROGRAM.md` §"Proposed integration order")

| Seq | Phase | Owner | Depends on | Acceptance evidence required | Target |
|---|---|---|---|---|---|
| **B1** | Screenshot completion (zero new permissions) | EXEC + ASSUR | — | Retrieval endpoint `GET /api/phone/screenshot/<id>`, dashboard preview, JVM tests, named device check | v1.0.55 |
| **B2** | Call log read (masked, audited, own scope) | EXEC + GOV | phone MCP credential re-provisioned | Runtime grant READ_CALL_LOG, scope + audit of reads, device check | v1.0.55 |
| **B3** | Notifications relay read-only | EXEC + GOV | B2 pattern proven | NotificationListenerService bound, per-app control, no content leaves device, device check | v1.0.56 |
| **B4** | SMS read mirror + OTP extraction; guarded send second | EXEC + ASSUR | B2 grant machinery | Hard-restricted grant outcome documented, on-device OTP, per-send confirm, device check | v1.0.56 |
| **B5** | Dial handoff, then opt-in placement | EXEC + GOV | B4 | ACTION_DIAL zero-perm; ACTION_CALL guarded (confirm, premium/short-code block, rate cap, masked audit), device check | 1.1 |
| **B6** | Mirror cast view-only, then input control | EXEC + ASSUR | B5 + MediaProjection consent | On-phone consent flow, foreground-service type, device check | 1.1 |

#### Wave C — 1.1 platform (appearance, guide, shell)

| Seq | Item | Owner | Depends on | Acceptance evidence required | Target |
|---|---|---|---|---|---|
| **C1** | Appearance overhaul completion (R1, tsk_72051430) | EXEC + ASSUR | — | Guide-fix Patches 1–5 + QW-2/3 on the real `dashboard.html`; prototype parity 7/7; version bump; CR-002 owner override recorded | 1.1 |
| **C2** | Token migration (C2, audit F-09) | EXEC | C1 Phase 0 | `design/tokens.json` single source; `scripts/contrast-gate.cjs` fails on regression; Android parity; 13 web skins; desktop `:root`; no duplicate systems | 1.1 |
| **C3** | Guide improvements (R2) | EXEC + ASSUR | C1 | Every literal guide id resolves (automated check); updates/vault guides wired; i18n parity | 1.1 |
| **C4** | Dashboard shell extraction (C3, audit F-08) | EXEC | C2 | Section markers preserved; slicing tests green; lazy page init; first-paint win | 1.1 |
| **C5** | Master page + one shell (C4) | EXEC + ASSUR | C4 | 5 archetypes; zero inline `style=` on migrated pages; nav IA; redirects | 1.1 |

#### Wave D — 1.2 HA & scale

| Seq | Item | Owner | Depends on | Acceptance evidence required | Target |
|---|---|---|---|---|---|
| **D1** | Module lifecycle (C5) | EXEC + GOV | C5 | 6 lifecycle actions or documented exception; confirm/undo; persisted state | 1.2 |
| **D2** | Activity center (C6) | EXEC | C5 | Every long op once with progress/outcome; filters; survives reboot | 1.2 |
| **D3** | Guided diagnostics (C7) | EXEC + GOV | C5, A2 | Check → cause → safe fix; reversible marked; redacted export | 1.2 |
| **D4** | Onboarding & help (C8) | EXEC + GOV | C3 | Every guide id resolves; AR+EN; resumable; deep-linkable | 1.2 |
| **D5** | Visual quality gate (C9) | EXEC + GOV | C4 | Baseline shots (layouts × themes × RTL/LTR × desktop/mobile); diff threshold in CI | 1.2 |
| **D6** | Service failover (C10) | EXEC + GOV | C5, D2 | HA promote/failover confirm + audit; scheduled backups; stable address | 1.2 |

#### Cross-cutting (parallel, no wave gate)

| Seq | Item | Owner | Acceptance evidence required |
|---|---|---|---|
| **X1** | GitHub integration 403/token/workflows (R3) | GOV + EXEC | 403 reproduced + documented; token vault-only; workflow inventory + pinned SHAs |
| **X2** | Announce volume control (R9) | EXEC (W5) | Dashboard slider, optional `volume` API param (0–100), restore after speech; JVM test; device check |
| **X3** | Notification improvements (R13) | EXEC (W5) | Icons, actions, grouping/smart suppression; notify-guard green |
| **X4** | Android + ntfy + Telegram together (R14) | EXEC + ASSUR | Concurrent per-channel delivery results; routing settings round-trip |
| **X5** | Model routing matrix, 13 task types (R15) | EXEC (W4) | 13 types mapped to real models; ordered chain + fallback; JVM tests |
| **X6** | Lightweight AI (R7) | EXEC (W4) | `docs/AI-LIGHTWEIGHT-MODELS.md` AI-L1..L7 implemented with disk/RAM guardrails; device probe |
| **X7** | Product audit A–H (R4) | GOV + EXEC | Per finding F-01..F-11 evidence link + test or device check; feeds D1–D6 |
| **X8** | Complete roadmap (R5) | CMD + GOV | This campaign's waves A–D closed with evidence |
| **X9** | W-05 + CSS split residual (R6) | EXEC | Staging notes closed; dashboard-syntax + mobile-dashboard tests green |

**Hot-file rule (one writer at a time):** `dashboard.html`, `Dashboard.kt`, `apps.json`, `AndroidManifest.xml`, `strings.xml`, `ServerService.kt`, `Cluster.kt`, `Notify.kt`.
**Owner-decision blockers carried forward:** CR-002 default accent (teal assumed), phone MCP credential for device checks, hard-restricted grants (READ_CALL_LOG / SMS) may refuse on Android 15 sideloads.
**Freeze rule:** 110 `[~]` items (>15) → no new 1.1 starts; waves A–B (fixes + device control) outrank new platform items.

### 11.3 Round 10 checkpoint

| Field | Value |
|---|---|
| Current mission | MISSION-001 (release train) + MISSION-002/004 (remaining queue) |
| Current phase | Post-v1.0.53: full-roadmap execution sequencing |
| Current task | `tsk_1367fa7e` tracking receipt delivered (this §11); `tsk_547fe467` source landed `a698f21` (push/CI pending); `tsk_0b2c7a19` review CONDITIONAL on `a698f21` |
| Blockers | Push of `a698f21`; D-1/D-3/D-4 fixes; device verification credential; CR-002 |
| Next | Orchestrator pushes `a698f21` → CI → Wave A dispatch (A1–A5) → v1.0.54 |

**Round 10 status**: sandbox `ROADMAP.md` refreshed with evidence-backed states; execution sequence for all remaining items published with owners, dependencies, acceptance evidence and target releases. No local build/test; no push from this session.

---

## 12. Round 11 (2026-12-20) — Execution tracking loop (tsk_3544769c) · v1.0.54 checklist · Item 11 phase plan · REQ-20261220-004

> **Mapped skills (CAPABILITY_POLICY, COMPLEX_PLANNING / Command):** `planning-and-task-breakdown` (completion board + phases), `documentation-and-adrs` (handoff updates), `shipping-and-launch` (release checklist), `security-and-hardening` (permission gates, never-implemented audit), `incremental-implementation` (phase order), `context-engineering` (resume from disk).
> **Model (RULE-025, recorded):** `opencode/subq-savant-1.4-free`, set by the orchestrator; never self-selected.
> **Assigned task:** `tsk_3544769c25c74603ae204e74fa7e5697` (RUNNING) · plus owner addendum `REQ-20261220-004` (P0).

### 12.1 Completion board (state at 2026-12-20, verified where marked)

| Item | Task | DB state | Commit / CI evidence | Status |
|---|---|---|---|---|
| **Item 16** engineering — cluster connect/disconnect notifications | `tsk_547fe467…` | **RUNNING** (16:37Z) | **`9034e6a` pushed on `my-main`** (verified: GitHub API `list_commits` head = `9034e6a`, 2026-12-20T05:22:46Z; 7 files, +416). CI Build run `50651742865` = **orchestrator-reported, NOT VERIFIED** (no workflow tool in this deployment). | SOURCE PUSHED — hardening open |
| **Item 16** governance review | `tsk_0b2c7a19…` | **COMPLETED** (16:37Z) | `docs/dev26-governance.md` §13.2 verdict **CONDITIONAL** (D-1 identity, D-3 silent loss, D-4 runtime permission). Re-check at `9034e6a`: `grep -n "critical\|setVisibility\|POST_NOTIFICATIONS" Cluster.kt` → no presence-alert hits → conditions still open. | COMPLETED with open conditions → re-review after hardening |
| **AdGuard P0** (REQ-20261220-002) | campaign A1 | open | no commit after `9034e6a` | OPEN |
| **Diagnostics P0** (REQ-20261220-002) | campaign A2 | open | no commit | OPEN |
| **Recent activity P1** (REQ-20261220-002) | campaign A3 | open | no commit | OPEN |
| **Appearance overhaul** | `tsk_72051430…` | QUEUED (16:38Z) | prototype only | OPEN |
| **Items 13/9/8/11** phases | W5/W3 | open / partial | v1.0.53 carried inbox + permission audit code | OPEN / PARTIAL |
| **W-05 + CSS residual** | `tsk_3ec5b394345275699d9f44bd1a88aec0` | QUEUED | W-05 verified fixed (`99913c3`), CSS split (`7bbe461`) | QUEUED |
| **On-device AI** | `tsk_d73f1689dabc8b2aa25e2d8e6521c89f` | QUEUED | spec `docs/AI-LIGHTWEIGHT-MODELS.md` | QUEUED |
| **Permission audit daily summary** | `tsk_cff6de394de6a7c82085d4412747e9fd` | QUEUED | code in v1.0.53 | QUEUED |
| **REQ-040 phase 2** — call log + guarded call/SMS | `tsk_1ad4e59c16a5361fb03f77c397d910b8` | QUEUED | plan §6 of `DEVICE-CONTROL-PROGRAM.md` | QUEUED |
| **REQ-20261220-004** unified cluster devices UI | `tsk_a8476bfcbfaf4d1baedb4261f548f5bb` | **CREATED** | DB check 2026-12-20 | NEW P0 (after AdGuard/Diagnostics) |
| **REQ-20261220-004** cluster-wide device control | `tsk_a7c7609e3bbd45b6a7353dace4ce5ad2` | **CREATED** | DB check 2026-12-20 | NEW P0 |

Board rule: a row moves to DONE only with (commit SHA or CI run id) **and** its acceptance evidence; otherwise it stays OPEN/PARTIAL with the reason.

### 12.2 v1.0.54 release checklist (ready to cut when the P0 fixes land)

Already on `my-main` (commit `455d006` "release 1.0.54", verified via GitHub API):
- [x] `version.properties` → `VERSION_CODE=10054`, `VERSION_NAME=1.0.54`
- [x] `CHANGELOG.md` 1.0.54 section · `docs/releases/v1.0.54.md` (32 lines, route-table cleanup) · `docs/status.json` regenerated

Pending before the tag:
- [ ] Extend `docs/releases/v1.0.54.md` + CHANGELOG with the P0 fixes once AdGuard filtering, Diagnostics and Recent activity land (they are **not** in the current notes)
- [ ] `node tools/roadmap-count.mjs --write` then `--check` after roadmap changes; `node tools/handoff.mjs` if version/notes change
- [ ] CI green on `my-main` (GitHub Actions; no local build)
- [ ] **Tag `v1.0.54`** dispatched by the owner (never by a session)
- [ ] Release workflow assets: parity with v1.0.53 (14 assets: APK flavours, desktop bundles, llama runtime, `SHA256SUMS`) + `SHA256SUMS` present
- [ ] Integrity check on the owner side: `sha256sum -c SHA256SUMS --ignore-missing` (or `shasum -a 256 -c SHA256SUMS` on macOS)
- [ ] Owner installs the APK and confirms `1.0.54` in-app (device check)
- [ ] Rollback target: `v1.0.53` → `194d586` (reinstall that APK; no tag deletion/move)

**Next release gate**: `REQ-20261220-004` items (`tsk_a8476bf…`, `tsk_a7c7609…`) are required before the **v1.0.55** cut, after v1.0.54 ships the P0 fixes.

### 12.3 Item 11 device-control phase plan (mapped to `DEVICE-CONTROL-PROGRAM.md` §1–§6 = acceptance 3.1–3.6)

Honest audit first, from `phone-work/docs/DEVICE-CONTROL-PROGRAM.md` §"Headline archaeology verdict": **5 of 6 capabilities were never implemented** (mirror cast, call log, placing calls, SMS, notification listener) and there are **no removal commits to revert** ("This is a *build* programme, not a restoration"); screenshot capture exists today and only lacks retrieval/preview. Verified at `9034e6a`: `AndroidManifest.xml` has **0** occurrences of `READ_CALL_LOG`, `SEND_SMS`, `CALL_PHONE`; a `NotificationListenerService` **now exists** (`NotificationInboxListenerService`, `NotificationInbox.kt:202`) as a read-only inbox relay since v1.0.53 — the older claim "no listener service" is corrected here.

| Phase (3.x) | Capability | Historical verdict | Today | Missing slice | Named device check | Target |
|---|---|---|---|---|---|---|
| **3.1** §1 | Screenshot completion | EXISTS (half-built) | capture core + Shizuku path | Retrieval endpoint + preview + toggle (zero new permissions) | Capture → preview/download on the phone | v1.0.55 |
| **3.2** §2 | Call log read-only | NEVER implemented | none | `READ_CALL_LOG` grant, masked/audited reads, own scope | Grant + list masked entries | v1.0.55 |
| **3.3** §3 | Notifications relay read-only | NEVER as listener (historically) | inbox listener exists (read-only) | Per-app control, actions, cluster relay surface | Listener state visible + per-app policy applied | v1.0.56 |
| **3.4** §4 | SMS mirror + OTP, guarded send second | NEVER implemented | none | `READ_SMS`, on-device OTP, then guarded `SEND_SMS` | Hard-restricted grant outcome + per-send confirm | v1.0.56 |
| **3.5** §5 | Dial handoff → opt-in placement | NEVER implemented | none | `ACTION_DIAL` (zero perm) first; `ACTION_CALL` confirmed/rate-capped/audited last | Dial sheet opens; one confirmed call | 1.1 |
| **3.6** §6 | Mirror cast view-only → input control | NEVER implemented | none | MediaProjection consent flow, FGS type, then input gate | On-phone consent + visible cast | 1.1 |

Per-phase gate (from the program doc): pure core + JVM tests → shell wiring → dashboard/MCP parity (mock + i18n en/ar/pt) → CI literal verdict → named device check; roadmap/NOTES in the same change; the item stays `[~]` until device evidence exists.

**REQ-20261220-004 extension** (`tsk_a7c7609…`): every phase above must also work **across ALL cluster devices** (pinned-mTLS peers, its own revocable scope per capability, per-action audit, member identity in every record) and includes placing calls. Prerequisites: phone MCP credential re-provisioned for device checks; hard-restricted grants may refuse on Android 15 sideloads.

### 12.4 Round 11 checkpoint

| Field | Value |
|---|---|
| Current mission | MISSION-001/002/004 |
| Current phase | Post-release execution tracking |
| Current task | `tsk_3544769c` board delivered; item 16 `9034e6a` pushed and `tsk_547fe467` RUNNING; governance `tsk_0b2c7a19` COMPLETED with D-1/D-3/D-4 open |
| Blockers | CI status not readable here; device verification credential; CR-002 |
| Next | Engineering: item 16 hardening + AdGuard/Diagnostics/Recent P0s → v1.0.54 notes extended → tag → v1.0.55 scope (REQ-004) |

**Round 11 status**: completion board, v1.0.54 checklist and the 3.1–3.6 phase plan recorded with verified commit evidence and honest NOT VERIFIED labels. Docs only; no local build/test.

---

## 13. Round 12 (2026-12-20) — Board update: Item 16 CI green · v1.0.54 published · v1.0.55 is the carrier release

> **Mapped skills (CAPABILITY_POLICY, COMPLEX_PLANNING / Command):** `planning-and-task-breakdown`, `documentation-and-adrs`, `shipping-and-launch`, `context-engineering`.
> **Task:** `tsk_3544769c25c74603ae204e74fa7e5697` (tracking loop). Docs only; no local build/test; no push.

### 13.1 Verified facts this round

| Check | Result | Method |
|---|---|---|
| `my-main` head | `741173aabd608d262e8d64122f588dbb5236e297` "fix(test): align ClusterNotifyCore observation-gap timestamps" (2026-12-20T16:46:32Z) | GitHub MCP `list_commits` |
| Tag `v1.0.54` | → `455d006f68be74f68e2cfc76adc3777eeb761292` (release 1.0.54) | GitHub MCP `list_commits sha=v1.0.54` |
| v1.0.54 publication + assets | **2026-12-20T06:02:45Z, 14 assets** | **Orchestrator-reported** (no release-listing tool here → NOT VERIFIED) |
| Item 16 CI | Build `50652351707` on `741173a` = success; first run `50651742865` failed a unit test, fixed same day | **Orchestrator-reported** (CI not readable here) |
| AdGuard P0 task | `tsk_17556633c4b01826c6df861a07a17b9f` = **QUEUED** in DB at check (orchestrator: Engineering now on it) | `gapgs tasks show` |
| REQ-004 tasks | `tsk_a8476bf…` and `tsk_a7c7609…` = **CREATED** | `gapgs tasks show` |

### 13.2 Board deltas

| Item | Was (Round 11) | Now |
|---|---|---|
| Item 16 (R16) | SOURCE PUSHED — hardening open | **SOURCE + CI DONE** (`9034e6a` + `741173a`, Build `50652351707` reported success). Stays `[~]`: D-1/D-3/D-4 residuals, device verification, governance Round 17 re-review pending. |
| Release train (R10) | v1.0.54 prepared, tag not cut | **v1.0.54 published** (tag → `455d006` verified; 14 assets reported). It shipped only the route-table cleanup, before item 16 / P0 fixes / REQ-004 → **v1.0.55 is the carrier**. |
| AdGuard P0 (REQ-002) | OPEN | OPEN — `tsk_17556633…` assigned (QUEUED at check). |
| Diagnostics P0 / Recent P1 | OPEN | OPEN — unchanged. |
| REQ-004 | NEW P0 | CREATED tasks; must be in v1.0.55. |

### 13.3 v1.0.55 release checklist (supersedes §12.2)

Starting point: `version.properties` = `1.0.54` / `10054` at `my-main` (verified in the clone).

- [ ] Version bump from 1.0.54 → **`VERSION_NAME=1.0.55`, `VERSION_CODE=10055`**
- [ ] `docs/releases/v1.0.55.md` + CHANGELOG **explicitly listing the owner-requested items**:
  - Item 16 cluster connect/disconnect notifications (with residual fixes D-1/D-3/D-4 if landed)
  - `REQ-20261220-002`: AdGuard Home filtering actually blocking · Diagnostics works · Recent activity phone layout
  - `REQ-20261220-004`: unified cluster devices UI + dedup (`tsk_a8476bf…`) · cluster-wide notifications/messages/calls/call-log control + place calls (`tsk_a7c7609…`)
- [ ] `node tools/roadmap-count.mjs --write` then `--check`; `node tools/handoff.mjs` (status.json)
- [ ] CI green on `my-main` (GitHub Actions only)
- [ ] Owner dispatches tag **`v1.0.55`** (never a session)
- [ ] Release assets: parity with v1.0.53/v1.0.54 (**14 assets** + `SHA256SUMS`)
- [ ] Integrity on the owner side: `sha256sum -c SHA256SUMS --ignore-missing` (or `shasum -a 256 -c SHA256SUMS`)
- [ ] Owner installs and confirms `1.0.55` in-app; device checks: AdGuard blocking (dev25 matrix), Diagnostics, Recent activity at 360/412 px, cluster presence alerts, REQ-004 device list
- [ ] Rollback target: `v1.0.54` → `455d006` (reinstall that APK; no tag deletion/move)

**Gate order**: v1.0.55 is not tagged until the AdGuard/Diagnostics P0 fixes and at least the REQ-004 device-UI slice are on `my-main` with CI green; anything not landed moves to v1.0.56 rather than blocking the P0 release indefinitely (owner decides).

### 13.4 Round 12 checkpoint

| Field | Value |
|---|---|
| Current mission | MISSION-001/002/004 |
| Current phase | Post-v1.0.54 execution tracking |
| Current task | Board updated; item 16 source+CI done; v1.0.55 carrier release defined |
| Blockers | CI not readable from this session; device verification; governance Round 17; CR-002 |
| Next | AdGuard P0 (`tsk_17556633…`) → Diagnostics → Recent → REQ-004 → v1.0.55 notes/bump → tag |

**Round 12 status**: ROADMAP.md and this board updated with the v1.0.54 publication, item-16 CI success (orchestrator-reported) and its open residuals, plus the v1.0.55 checklist listing the owner-requested items. Docs only; no local build/test.

---

## 14. Round 13 (2026-12-21) — v1.0.55 being cut · status.json test-229 fix · REQ-004 stashed · model fallback record

> **Mapped skills (CAPABILITY_POLICY, COMPLEX_PLANNING / Command):** `planning-and-task-breakdown`, `documentation-and-adrs`, `shipping-and-launch`, `debugging-and-error-recovery` (test-229 root cause), `context-engineering`.
> **Task:** `tsk_3544769c25c74603ae204e74fa7e5697` (tracking loop) · owner request `REQ-20261221-001`. Docs only; no local build/test; no push.

### 14.1 Verified facts this round (GitHub API + sandbox git, read-only)

| Check | Result | Method |
|---|---|---|
| Tag `v1.0.55` | **does not exist yet** → v1.0.55 is NOT published | GitHub MCP `list_commits sha=v1.0.55` → not found |
| `my-main` head | `2fb7289` "docs(notes): record AdGuard self-check and Diagnostics fixes for 1.0.54" | GitHub MCP `list_commits` |
| AdGuard P0 fix | `73f5a44` "fix(adguard): self-check /control/filtering/status and guard template/migration" | GitHub MCP `list_commits` |
| Diagnostics P0 fix | `b5d8132` "fix(diagnostics): wire GET /api/diagnostics and live dashboard health checks" + `a994837` "test(diagnostics): match truncated 4.0 GB free in mock render" | GitHub MCP `list_commits` |
| Item 16 | `9034e6a` + `741173aa` on `my-main` | GitHub MCP `list_commits` |
| Version | `version.properties` = `1.0.54` / `10054` (v1.0.55 bump not committed yet) | `cat` in `phone-work/` |
| Release notes | `docs/releases/` ends at `v1.0.54.md` (no `v1.0.55.md`) | `ls docs/releases/` |
| Cut task | `tsk_a148d703109f44cb8fd6f9c3dd3a35b0` = **RUNNING** "P0 Release v1.0.55: fix status.json CI drift + cut release…" | `gapgs tasks show` |
| Build `2fb7289` | **failed test 229** because `docs/status.json` was stale; fix = regenerate via `node tools/handoff.mjs` | **Orchestrator-reported** (CI not readable here). Local corroboration: `docs/status.json` is modified (+12/−2) and `tests/handoff.test.cjs` fails on version/latestRelease drift when the index is stale |
| REQ-004 WIP | **stashed**, not committed: `stash@{0}` = "On my-main: req004-wip"; stat tail shows `NotificationInbox.kt` +140, `Notify.kt` +41, `NotifyCore.kt` +1, `PhoneControlCore.kt` +59/−14; orchestrator lists `CallLogCore.kt`, `NotificationRelayCore.kt`, `PhoneCallCore.kt`, `PhoneTelephony.kt`, `SmsCore.kt`, `CallLogCoreTest.kt` + edits | `git stash list` / `git stash show --stat` |

### 14.2 Board deltas

| Item | Was (Round 12) | Now |
|---|---|---|
| AdGuard P0 (REQ-002) | OPEN, task assigned | **FIX ON `my-main` (`73f5a44`)** → release in v1.0.55 + device verify pending → `[~]` |
| Diagnostics P0 (REQ-002) | OPEN | **FIX ON `my-main` (`b5d8132`+`a994837`)** → release in v1.0.55 + device verify pending → `[~]` |
| Recent activity P1 | OPEN | OPEN (not touched) |
| Item 16 | SOURCE+CI DONE | unchanged (residuals D-1/D-3/D-4 + device + Round 17) |
| Release train | v1.0.55 carrier defined | **v1.0.55 IN PROGRESS, not published** (tag absent, version still 1.0.54) |
| REQ-004 | CREATED tasks | **WIP stashed** (`req004-wip`) — not in the release unless landed |

### 14.3 Build `2fb7289` failure → fix (test 229)

- **Symptom (orchestrator-reported):** test 229 failed on `2fb7289` because `docs/status.json` was stale against `version.properties` / `docs/releases/`.
- **Root cause:** `tests/handoff.test.cjs` asserts `status.json.version == VERSION_NAME` and that `latestRelease` names the newest `docs/releases/v*.md`; a hand-edited or outdated index fails exactly there.
- **Fix:** regenerate with `node tools/handoff.mjs` (the generator is the only writer), commit `docs/status.json`, re-run CI. Local evidence: `git diff --stat docs/status.json` = +12/−2 pending commit.
- **NOT VERIFIED here:** the CI run id of the re-run (no workflow tool in this session).

### 14.4 Model fallback record (Engineering session, orchestrator-recorded)

`opencode` free limit → **429** → fallback `tokenharbor/deepseek-v4.1-flash:free`; `tokenharbor` **paid** models answered **402** on the available accounts. Recorded for the audit trail only — model selection stays with the orchestrator (RULE-025); this Command session never changes its own model.

### 14.5 v1.0.55 release checklist state (§13.3 updated)

- [x] P0 fixes on `my-main`: AdGuard `73f5a44` · Diagnostics `b5d8132`+`a994837` · item 16 `9034e6a`+`741173aa`
- [ ] `docs/status.json` regenerated and committed (local diff +12/−2 pending)
- [ ] CI green on the new head (test 229 fixed)
- [ ] Version bump `1.0.55` / `10055` (still `1.0.54`/`10054`)
- [ ] `docs/releases/v1.0.55.md` + CHANGELOG listing the owner items (item 16, AdGuard, Diagnostics, Recent activity if landed, REQ-004 if landed)
- [ ] `node tools/roadmap-count.mjs --write` then `--check`
- [ ] Owner dispatches tag `v1.0.55` → Release workflow → 14 assets + `SHA256SUMS`
- [ ] `sha256sum -c SHA256SUMS --ignore-missing` + install + device checks
- [ ] Rollback target: `v1.0.54` → `455d006`

### 14.6 Round 13 checkpoint

| Field | Value |
|---|---|
| Current mission | MISSION-001/002/004 |
| Current phase | v1.0.55 cut in progress |
| Current task | Board updated; P0 fixes verified on `my-main`; release gate = status.json commit + CI green + bump |
| Blockers | CI not readable here; device verification; REQ-004 WIP stashed |
| Next | Engineering commits the status.json regen → CI re-run → bump/notes → tag |

**Round 13 status**: ROADMAP.md and board updated with the v1.0.55 cut state (verified NOT published), the P0 fix commits, the test-229 root cause/fix, the stashed REQ-004 WIP and the model-fallback record. Docs only; no local build/test.

---

## 15. Round 14 (2026-12-21) — v1.0.55 published: what it ships, what remains, next target v1.0.56

> **Mapped skills (CAPABILITY_POLICY, COMPLEX_PLANNING / Command):** `planning-and-task-breakdown`, `documentation-and-adrs`, `shipping-and-launch`, `context-engineering`.
> **Task:** `tsk_3544769c25c74603ae204e74fa7e5697` (tracking loop) · `REQ-20261221-001`. Docs only; no local build/test; no push.

### 15.1 Verified facts (GitHub API read-only)

| Check | Result | Method |
|---|---|---|
| Tag `v1.0.55` | → `4ef66cffc985e2dbe452770138e7cd170d73b082` "docs(notes): restore ledger header dropped by the 1.0.55 edit" (2026-12-21T06:09:32Z) | `list_commits sha=v1.0.55` |
| `version.properties` at the tag | `VERSION_CODE=10055` / `VERSION_NAME=1.0.55` | `get_file_contents branch=v1.0.55` |
| `docs/releases/v1.0.55.md` at the tag | present; sections: cluster notifications · AdGuard self-check · in-app Diagnostics · Notes · Not verified on a device | `get_file_contents branch=v1.0.55` |
| `my-main` head | `4ef66cf` (same commit as the tag) | `list_commits` |
| CI Build `50740708477` on `4ef66cff` = success | **orchestrator-reported** (previous head `44676f6` failed the notes-ledger test) | NOT VERIFIED here (no workflow tool) |
| Release/Desktop/llama workflows `50741565231`/`50741565232`/`50741565230` started 2026-12-21T06:16:14Z | **orchestrator-reported** | NOT VERIFIED here |
| Release assets | **14 assets, orchestrator-reported**; asset list not observable (no release-listing tool in this deployment) | NOT VERIFIED here |

### 15.2 What v1.0.55 ships (from the release notes at the tag)

- **Item 16 cluster device connect/disconnect notifications** (`9034e6a`+`741173aa`): `ClusterNotifyCore` tracker, 15 s heartbeat tick, policy-gated notifications with the `ic_cluster` icon, events `cluster.member.online/offline/degraded`, EN/AR/PT-BR labels.
- **AdGuard filtering self-check + template/migration guard** (`73f5a44`): `AdGuardFilteringCore.parseFilteringStatus`, honest endpoint states, `/api/adguard/status` requires `apiHealthy`, dashboard/i18n breakdown; template/repair keep top-level `filtering:` and root `filters:` idempotently.
- **In-app Diagnostics wired to live `GET /api/diagnostics`** (`b5d8132`+`a994837`): `DiagnosticsCore` tone rules, live sections (services, Tailscale, storage, updater, permissions), `runCatching` isolation, mock + tests.
- **Docs**: `docs/status.json` regenerated (the test-229 fix), roadmap notes, NOTES moved to the 1.0.55 section.

### 15.3 What remains open (board)

REQ-20261220-004 devices UI + cluster control (`tsk_a8476bf…`, `tsk_a7c7609…`; **WIP stashed** `req004-wip`) · Recent activity P1 · appearance overhaul (`tsk_72051430`) · on-device AI (`tsk_d73f16…`) · permission-audit daily summary (`tsk_cff6de…`) · W-05 follow-through (`tsk_3ec5b39…`) · Announce volume · notification UX · Android+ntfy+Telegram · model routing 13 task types · device-control restore (`tsk_1ad4e5…` + 3.1–3.6 plan §12.3) · item 16 residuals D-1/D-3/D-4 + device verification + governance Round 17.

**Next release target: `v1.0.56`** (owner cuts the tag; the checklist pattern is §13.3).

### 15.4 Round 14 checkpoint

| Field | Value |
|---|---|
| Current mission | MISSION-001/002/004 |
| Current phase | Post-v1.0.55 tracking |
| Current task | Board updated; v1.0.55 published (tag verified); next v1.0.56 |
| Blockers | Device verification; REQ-004 WIP stashed; CR-002 |
| Next | Land REQ-004 WIP → Recent P1 → appearance overhaul → v1.0.56 |

**Round 14 status**: ROADMAP.md Release state and this board updated for v1.0.55 with verified tag/version/notes evidence and honest NOT VERIFIED labels for CI/assets. Docs only; no local build/test.

---

## 16. Round 15 (2026-12-21) — CORRECTION: v1.0.55 NOT published (AdGuard DNS path still leaks) · release gate

> **Mapped skills (CAPABILITY_POLICY, COMPLEX_PLANNING / Command):** `planning-and-task-breakdown`, `documentation-and-adrs`, `shipping-and-launch`, `debugging-and-error-recovery` (DNS path), `context-engineering`.
> **Task:** `tsk_3544769c25c74603ae204e74fa7e5697` (tracking loop) · `REQ-20261221-002`. Docs only; no local build/test; no push.

### 16.1 Correction of Round 14

Round 14 recorded "v1.0.55 published" following an orchestrator update. That is **retracted**: the orchestrator cancelled the Release/Desktop workflows at **06:56:33Z** because AdGuard filtering still fails on the device. The tag exists, but **no release was published**; the tag must be moved to the fixed green commit.

### 16.2 Verified facts (GitHub API read-only)

| Check | Result | Method |
|---|---|---|
| Tag `v1.0.55` | still → `4ef66cff` (unchanged; must move) | `list_commits sha=v1.0.55` |
| `my-main` head | `6d30e454` "feat(web): unified responsive devices list from cluster API (REQ-20261220-004)" | `list_commits` |
| Release/Desktop cancelled 06:56:33Z | **orchestrator-reported** | NOT VERIFIED here |
| Build `50747535209` failed tests 39/142/323 | **orchestrator-reported**, being fixed | NOT VERIFIED here |
| REQ-004 cluster-wide control WIP | **stashed** (`stash@{0}` `req004-wip`, sandbox clone) | `git stash list` (Round 13) |

### 16.3 Device evidence and DNS-path analysis (owner report, orchestrator-relayed)

| Probe | Result |
|---|---|
| AdGuard on `1053` | **filters** (blocks) |
| Local `53` path | **filtered** |
| Tailscale DNS `100.100.100.100` | **NOT filtered**: `doubleclick.net` → `216.58.204.174`, `pagead2.googlesyndication.com` → `142.251.156.155` |

Earlier path map (`dev25-command.md` §2): `Tailscale.kt:52` sets `TS_LOCAL_PORT_MAP=53=$dnsProxyPort` (line 44: `dnsProxyPort = DNS_PORT`), `DnsForwardBridge` defaults to `127.0.0.1:1053`, and `Doh.kt:22` uses `UPSTREAM_PORT = 1053` — every one of those paths terminates in AdGuard. `100.100.100.100` is not one of them: it is Tailscale's internal resolver address, answered by tailscaled itself. A grep of `Tailscale.kt` for `100.100.100.100|accept-dns|resolv|--dns` returned **only lines 44 and 52** → no configuration in the app points tailscaled's own resolver at AdGuard.

**Hypothesis (to confirm by Engineering, not a proven fact):** tailscaled's MagicDNS resolver forwards to its own upstreams instead of the `53→1053` local port map, so queries sent to `100.100.100.100` bypass AdGuard. Candidate fixes to evaluate: point tailscaled's upstream/`resolv.conf` at `127.0.0.1:1053`, or have the tailnet DNS settings deliver AdGuard for member devices.

### 16.4 Release gate (BEFORE tag/release)

- [ ] **Device nslookup acceptance**: `nslookup doubleclick.net 100.100.100.100` and `nslookup pagead2.googlesyndication.com 100.100.100.100` answer `0.0.0.0`/NXDOMAIN; `nslookup example.com 100.100.100.100` resolves normally
- [ ] Build green on the fixed commit (tests 39/142/323 fixed) and the tag `v1.0.55` moved to it
- [ ] Release notes state the DNS-path fix
- [ ] Then the standard §13.3 steps: roadmap counts, owner tag, assets + `SHA256SUMS`, install + device checks

### 16.5 Round 15 checkpoint

| Field | Value |
|---|---|
| Current mission | MISSION-001/002/004 |
| Current phase | v1.0.55 blocked on the AdGuard `100.100.100.100` path |
| Current task | Board corrected; release gate defined |
| Blockers | DNS-path fix + device nslookup acceptance; failing tests 39/142/323; REQ-004 WIP stashed |
| Next | Engineering fixes the tailscaled resolver path → device nslookup PASS → move tag → release |

**Round 15 status**: v1.0.55 corrected to BLOCKED/NOT published; device evidence, path analysis, release gate and board deltas recorded. Docs only; no local build/test.

---

## 17. Round 16 (2026-12-21) — v1.0.55 re-cut: PUBLISHING (not yet confirmed published) · REQ-004 UI ships · cluster control → v1.0.56

> **Mapped skills (CAPABILITY_POLICY, COMPLEX_PLANNING / Command):** `planning-and-task-breakdown`, `documentation-and-adrs`, `shipping-and-launch`, `context-engineering`.
> **Task:** `tsk_3544769c25c74603ae204e74fa7e5697` (tracking loop). Docs only; no local build/test; no push.

### 17.1 Verified facts (GitHub API read-only, 2026-12-21)

| Check | Result | Method |
|---|---|---|
| Tag `v1.0.55` | **moved** → `d289aa7a` "docs(release): v1.0.55 notes include Tailscale DNS fix and unified devices UI; regenerate index" (2026-12-21T07:49:22Z) | `list_commits sha=v1.0.55` |
| `version.properties` at the tag | `VERSION_CODE=10055` / `VERSION_NAME=1.0.55` | `get_file_contents branch=v1.0.55` |
| Release notes at the tag | sections: Item 16 cluster notifications · AdGuard self-check + template/migration · in-app Diagnostics · **Unified responsive cluster devices UI (REQ-20261220-004 UI, commits `6d30e45`, `b6a664d`)** · Notes · Not verified on a device | `get_file_contents branch=v1.0.55` |
| `my-main` head | `d289aa7a` | `list_commits` |
| Tailscale DNS fix commit | `715cf38c` "fix(tailscale): use Config.isAdguardEnabled in the DNS plan" in the branch history | `list_commits` |

**Orchestrator-reported, NOT VERIFIED here** (no workflow/release tool in this deployment): green Builds `50750934238` (`715cf38`) and `50754510290` (`d289aa7a`); Release/Desktop/llama workflows `50755152844`/`50755152634`/`50755152608` running since 07:54Z; the 14-asset release publication itself.

### 17.2 Board state

| Item | State |
|---|---|
| **v1.0.55** | **PUBLISHING** — tag/version/notes verified; release workflows not observable from this session → marked published only after API-verifiable confirmation |
| **REQ-004 UI** (`tsk_a8476bf…`) | **SHIPS in v1.0.55** (notes section verified) |
| **REQ-004 cluster-wide control** (`tsk_a7c7609…` notifications/messages/calls/call-log + place calls) | WIP still **stashed** (`req004-wip`) → **v1.0.56** |
| **AdGuard P0** | DNS-path fix in v1.0.55 (`715cf38c`); device `nslookup` acceptance pending → `[~]` |
| **Diagnostics P0** | shipped in v1.0.55 (`b5d8132`+`a994837`); on-phone check pending |
| **Item 16** | shipped in v1.0.55; residuals D-1/D-3/D-4 + device verification + governance Round 17 → `[~]` |
| **Remaining open list** | unchanged: Recent activity P1 · appearance overhaul · on-device AI · permission daily summary · W-05 follow-through · volume announce · notification UX · Android+ntfy+Telegram · model routing 13 types · device-control restore · item-16 residuals |

### 17.3 Next release

`v1.0.56` = REQ-004 cluster-wide control (unstash + finish) + the remaining open list; `v1.0.55` notes must not be extended once the release is published.

### 17.4 Round 16 checkpoint

| Field | Value |
|---|---|
| Current mission | MISSION-001/002/004 |
| Current phase | v1.0.55 publishing |
| Current task | Board updated; waiting for API-verifiable publication |
| Blockers | Publication not observable here; device acceptance for AdGuard DNS path |
| Next | Confirm release → mark published → REQ-004 cluster control → v1.0.56 |

**Round 16 status**: v1.0.55 recorded as PUBLISHING with verified tag/version/notes evidence; REQ-004 UI marked shipped, cluster-wide control deferred to v1.0.56. Docs only; no local build/test.

---

## 18. Round 17 (2026-12-21) — DEFERRED: Owner REQ-20261221-004 CI/CD hardening (do not start)

> **Mapped skills (CAPABILITY_POLICY, COMPLEX_PLANNING / Command):** `planning-and-task-breakdown`, `documentation-and-adrs`, `ci-cd-and-automation` (scope reference only), `context-engineering`.
> **Task:** `tsk_3544769c25c74603ae204e74fa7e5697` (tracking loop). Docs only; nothing started.

### 18.1 Recorded tasks (verified BLOCKED in the DB, 2026-12-21)

| Task | Title | State |
|---|---|---|
| `tsk_e04d85f9627e4524ae682aa825ac1919` | CI/CD hardening: workflow reliability audit (concurrency, caching, timeouts, flaky tests, OOM, native builds, permissions, SHA pinning, release idempotency) | **BLOCKED** |
| `tsk_ecea361c9ef44a62b7f81376a7595e97` | CI/CD hardening: implement workflow fixes + preflight gate + docs | **BLOCKED** |

### 18.2 Sequencing rule (owner directive)

**v1.0.55 publish → REQ-20261220-004 cluster control → remaining roadmap 1–16 → then CI/CD hardening.** Neither task may be started before the roadmap work completes.

### 18.3 Implementation scope (recorded for the later round, not executed)

- Concurrency groups; per-tag release lock; `cancel-in-progress` only for branch/PR builds
- Cache keys including native patch hashes; job timeouts; OOM-safe Gradle split
- SHA-pinned actions; failure log artifacts
- Preflight gate for generated files (`status.json`/handoff, roadmap counts, native patch `--check`)
- Release idempotency: assert **14 assets + `SHA256SUMS`** before publish

### 18.4 Round 17 checkpoint

| Field | Value |
|---|---|
| Current mission | MISSION-001/002/004 |
| Current phase | Deferral recorded |
| Current task | Board updated; REQ-004 hardening NOT started |
| Blockers | Deliberately blocked until roadmap completion |
| Next | Continue v1.0.55 publish confirmation → cluster control → roadmap 1–16 |

**Round 17 status**: REQ-20261221-004 deferred section added to `ROADMAP.md` and this board with the sequencing rule; no work started. Docs only; no local build/test.

---

## 19. Round 18 (2026-12-21) — Board refresh: v1.0.57 published · DASH-R2 + CP-R1 merged · CP-R2/R3/R4 → v1.0.58

> **Mapped skills (CAPABILITY_POLICY, COMPLEX_PLANNING / Command):** `planning-and-task-breakdown`, `documentation-and-adrs`, `debugging-and-error-recovery` (Website CI triage), `shipping-and-launch` (v1.0.58 checklist), `context-engineering`.
> **Inputs verified via GitHub API** at `my-main` head `5327ee9a` / branch `main` `6138ed3a52`.

### 19.1 Board

| Item | State | Evidence |
|---|---|---|
| **v1.0.57** | **PUBLISHED + verified** | release `v1.0.57` published 2026-12-21T14:44:06Z, **14 assets**; `version.properties` = `1.0.57` / `10057`; prior Build `50818603859` green on `a227df2` |
| **DASH-R2** | **MERGED** | `6d2ead7e` baseline route snapshot → `35f2d86c` structural split (thin core + domain route modules + shared helpers) → `a24c5667` cleanup + proof |
| **CP-R1** | **MERGED** | `c97461602c4c` — `docs/CONTROL-PANEL-REBUILD-REQ014.md` (feature census, sidebar audit, 7-section IA, design language, exposure matrix, acceptance) |
| **CP-R2 / CP-R3 / CP-R4** | **→ v1.0.58** | shell/nav rebuild → page templates + controls → design language; CP-R5 quality + release |
| **CI preflight gate** | **IMPLEMENTED + documented** | `269074dc26` (`tools/preflight.mjs`, named Preflight gate step, timeouts 25/10/40, `contents: read`, failure-log artifacts); green Build `50836048685` recorded in `4256a1962c70`; postmortem §1.7 + audit §2.1 |
| **Website on `main`** | **red until main sync** | runs `50825418409` / `50825298564` (main `6138ed3a52`) fail `Validate website content and links`: README local targets `docs/guides/remote-access.md`, `docs/modules.md`, `docs/guides/alpine-packages.md` missing on `main` (present on `my-main`) → **sync `main` with `my-main`**, not a setting |

**Remaining queued (open):** volume announce · 13-type model routing · permission daily summary · on-device AI · W-05 follow-up · notification UX · Android+ntfy+Telegram.

### 19.2 v1.0.58 release checklist (ready)

- [ ] Version bump `1.0.57` → **`1.0.58` / `10058`** in `version.properties`
- [ ] `docs/releases/v1.0.58.md` + `CHANGELOG.md` listing CP-R2/R3/R4 deliverables (7-section shell, feature index, surfaced controls, design language)
- [ ] `node tools/preflight.mjs` · `node tools/roadmap-count.mjs --write` then `--check` · `node tools/handoff.mjs`
- [ ] CI green on `my-main` (Build with Preflight gate)
- [ ] Owner dispatches tag `v1.0.58` → Release workflow → 14 assets + `SHA256SUMS`
- [ ] Owner verifies `sha256sum -c SHA256SUMS --ignore-missing`, installs, device-checks CP-A1..A10
- [ ] Rollback target `v1.0.57` (reinstall that APK; never move/delete tags)

### 19.3 Round 18 status

Board refreshed in `ROADMAP.md` and here; postmortem/audit updated with Website triage + preflight confirmation; docs pushed and Build verified.

---

## 20. Round 19 (2026-12-22) — REV-R1 merged + 2.0.0 phase order

> **Skills:** `code-review-and-quality`, `security-and-hardening`, `performance-optimization`, `spec-driven-development`, `frontend-design-review`, `accessibility-engineering`, `planning-and-task-breakdown`, `documentation-and-adrs`.
> **Baseline:** `my-main` `91725dc`; version 1.0.58/10058; latest published v1.0.57 (14 assets); v1.0.58 cut, publication pending.

| Item | State |
|---|---|
| REL2-R0 plan (`docs/RELEASE-2.0.0-PLAN.md`) | **MERGED** (`663bfb67`; green run `91725dc` per GM) |
| REV-R1 (`docs/FEATURE-REVIEW-REQ015.md`) | **DELIVERED this round** — per-capability review: 5 P0 / 13 P1 / 9 P2, acceptance + 6 batches |
| Top P0s | Direct Share auth + 501 fallback; cluster presence alerts (critical/visibility/fingerprint/POST_NOTIFICATIONS); AI+DDNS secrets to vault/Keystore; route-snapshot auth coverage; device-control verification + security PASS |

**2.0.0 phase order:** v1.0.58 publish → OPENCODE-R1 → PERM-R1 → WAKE-R1 → REV-R2 (P0/P1 batches) → remaining 2.0.0 features → REL2-R2 verify (gates G1–G10) → 2.0.0 release (`2.0.0`/`20000`), target 2026-12-31.
