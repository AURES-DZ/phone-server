# Execution master ledger

The single place that answers "what is happening now". Any session, on any machine, resumes here.
Every state change lands in the same commit as the work it describes.

**Last checkpoint:** 15 December 2026 · repo `my-main` (1.0.48 published with desktop bundle restored, 14 assets; 1.0.49 wave in progress: release gate, metrics/audit-verify, IR-005 rescue backend, Dependabot batch) · OpenCode module
`opencode-ai 1.19.6` on :4096 (running, 0 restarts, at last check)

## Current checkpoint

The block below is the resume point. A session that ends unexpectedly starts here, not at the top of
a backlog.

```
Current mission:   MISSION-001 (runtime integrity) + MISSION-004 (security) in parallel
Current phase:     1.0.48 published (14 assets incl. desktop re-run); 1.0.49 wave on my-main (CI green): fast boot/no-jump, mobile sidebar+responsive, MCP/AI tabs, honest permission tiers + root control, remembered sessions, release asset/signer gate, Prometheus metrics, audit verify, IR-005 rescue backend (LKG + dead-man + full cluster_status + socket rebind + key watchdog)
Current task:      Device verification of the 1.0.49 wave (NOTES 1.0.49 entries); TASK-001-10 OpenCode device check; TASK-001-24 verify rerun after the unsigned-APK glob fix
Current agent:     orchestrator
Current skill:     debugging, code-review, security-audit, web-frontend, performance
Current tools:     phone-server MCP (read-only) through a local stdio bridge, git (API pushes from the sandbox), node, gitleaks, OSV API, parallel subagents per section
Next task:         PR #24 rebase-or-close decision → permissions-tour Android shell → TASK-001-25 app-interface inventory (first step) → silent-install/adaptive-update transports
Remaining blockers: no local Android SDK; loopback fix needs on-device WebView verification; scoped run_command bind
Completion:        11 of 48 tasks accepted/advanced (001-01/15/16/17/18/19, 002-01/02, 004-03/06/10/12); see state column
```

## State vocabulary

`PENDING` · `DISCOVERING` · `SKILL_SEARCH` · `SKILL_READY` · `TOOL_SEARCH` · `TOOL_READY` ·
`ASSIGNED` · `PLANNED` · `IMPLEMENTING` · `VERIFYING` · `REVIEWING` · `TESTING` · `ACCEPTED` ·
`BLOCKED` · `DEFERRED` (needs the real phone)

## MISSION-001 — runtime integrity

| Task | What | State | Evidence |
|---|---|---|---|
| TASK-001-01 | Service/process inventory from the live phone (GET only) | ACCEPTED | `list_services` — adguard/opencode/sshd/tailscaled running, 0 restarts (14 Dec 07:18Z) |
| TASK-001-02 | Supervisor and crash-loop-breaker code review | PENDING | — |
| TASK-001-03 | Android lifecycle / foreground-service / battery constraints | PENDING | — |
| TASK-001-04 | Alpine/proot path, permission and bind review | PENDING | — |
| TASK-001-10 | **OpenCode incident: page opens and closes** | VERIFYING — one-tap Basic open + stable password pushed; needs device check | IR-001 |
| TASK-001-11 | OpenCode restart vs data-wipe mechanism | VERIFYING | IR-002 (restarts proven non-destructive in situ) |
| TASK-001-12 | Supervisor vs process: who ends the session | PENDING | — |
| TASK-001-13 | OpenCode version/compat vs `apps.json` run line | PENDING | module 1.19.6, run line uses `OPENCODE_SERVER_PASSWORD` |
| TASK-001-14 | Dashboard-reported state vs real process state | PENDING | — |
| TASK-001-15 | MCP client connectivity: automatic LAN → Tailscale fallback without an engine restart | ACCEPTED | stdio bridge `~/.config/opencode/mcp/phone-server-bridge.mjs`, token in 0600 file; tested: LAN init + 45 tools, LAN killed → Tailscale answered `get_status`, LAN restored → back on LAN; registered in `opencode.json` for the next natural start |
| TASK-001-16 | AdGuard Home "does not work" — dead Open link | ACCEPTED (fix + tests) | live: admin 302 on `https://…:8443`, DoT cert valid; code: catalog `port` 3000 vs `tls.enabled` → 8443; fixed by TASK-001-19 (`ModuleOpenCore` + catalog `open` block); `IR-003` / `FINDING-004` |
| TASK-001-17 | AdGuard stops naming devices (`127.x` instead of names); permanent TLS-aware fix | ACCEPTED (fix + tests) | live: `/control/clients` → `clients: null` while statistics list `127.72.53.126` / `127.109.146.1`; code: `AdGuardClients` posted to `http://127.0.0.1:3000`, TLS moved the API to `:8443`; `AdGuardEndpointCore` reads `AdGuardHome.yaml`, verifies the tailnet certificate, 7 JVM tests; `100.x → 127.x` is the patched tailscaled loopback mapping (by design) — `IR-004` / `FINDING-005` |
| TASK-001-18 | `my-main` build was red: `Mcp.kt` syntax error + 11 stale tests + JUnit 4 argument order | ACCEPTED | error was an extra `)` in the tokens branch; skins renamed `ps-*`, cross-realm assertions, mock scope drift, release asset contract; `ClusterCommandsCoreTest`/`McpScopedTokenTest` used JUnit 5 message position and failed `compileFullDebugUnitTestKotlin`, converted to JUnit 4 order; `jsonRoundTripsAllFields` fed the API view (no hash) to `fromJson` and NPE'd, now round-trips the stored shape and asserts the view hides the hash; Node suite 292 pass / 1 skipped; run `49251865637` found the round-trip test; `49254237525` on `e89781d` and `49259497903` on `9ee6904` are green (`checks` + `secrets` + `apk`), Desktop `49259497939` green (`check` + `check-windows`) |
| TASK-001-19 | Every module card opens its real admin URL (AdGuard HTTPS 8443) | ACCEPTED (fix + tests) | catalog `open` block (`scheme`/`port`/`host`/`config`); `ModuleOpenCore.effective` resolves `auto` through `AdGuardEndpointCore` (TLS on → https/8443, off → http/3000); `host: "tailnet"` picks MagicDNS for the certificate; dashboard `appUrl`, connection sheet and `AppsActivity` share it; `ModuleOpenCoreTest` 11 cases; run `49254237525` green; `FINDING-004` |
| TASK-001-20 | API route inventory + error-shape audit | PENDING | — |
| TASK-001-21 | Job runner consistency (success reported while work fails) | PENDING | — |
| TASK-001-22 | **Tailscale token-field safety (IR-005)**: blank = unchanged, no `--reset` while Running, dead-man rollback, core tests | VERIFYING | Token safety shipped 1.0.48 (`fb1cf0f`); rescue backend shipped in the 1.0.49 wave (LKG snapshot/restore, 90s dead-man, full cluster_status, socket rebind, key watchdog); device checks remain (blank-save while Running, tun delivery, key-expiry fields) |
| TASK-001-23 | Keep the resume index in step with docs commits (IR-006) | ACCEPTED | `2834f65` regenerates `docs/status.json` at `46621b7`; Build #113 `Dashboard and helper tests` green; handoff test + `roadmap-count --check` guard both indexes in CI since |
| TASK-001-24 | **Verify Phase 2 APK path (IR-007)**: glob the flavor dirs in verify-phase2.yml and the build.yml artifact | VERIFYING | fix pushed on `my-main`; re-run update-branch on #7/#4 and watch `verify` |
| TASK-001-25 | **App phones/services (yourPhones) interface overhaul**: in-app working controls with no control-panel redirect, radical card rebuild plus a dedicated control-panel card, clear divisions and hierarchy, remove app-interface duplication, service start/stop toggles, per-service password designation, app password/PIN lock, per-service alerts, realistic control of all phones in the cluster showing only really supported capabilities, silent background mode with no notifications, extended Arabic localization | PLANNED | Request recorded verbatim in `docs/NOTES.md` (1.0.48, 14 Dec 2026); new `docs/ROADMAP.md` section with 13 open items; implementation deferred to the development agent after a current-UI inventory — not started in the recording change; maintainer clarification 15 Dec 2026 recorded in docs/NOTES.md: service start/stop toggles are controls to ADD (the no-redirect rule does not replace them) |
| TASK-001-30 | Dashboard section-by-section control audit | PENDING | — |
| TASK-001-31 | Polling/timer/race review (incl. `waitForNewVersion`) | DISCOVERING | `dashboard.html` reload paths reviewed |
| TASK-001-40 | Android screens vs real capabilities | PENDING | — |
| TASK-001-50 | Cluster/HA displayed-vs-real state | PENDING | — |
| TASK-001-60 | Token/scope enforcement review | PENDING | — |
| TASK-001-90 | Independent review of IR-001/IR-002 | PENDING | — |

## MISSION-002 — governance

| Task | What | State |
|---|---|---|
| TASK-002-01 | Mission charters in-repo (`docs/MISSIONS.md`, `docs/missions/*`) | ACCEPTED |
| TASK-002-02 | Ledger + ID scheme + task contract | ACCEPTED |
| TASK-002-03 | Skill/tool inventory with versions | PENDING |
| TASK-002-04 | Coverage matrix wired to roadmap | IMPLEMENTING |
| TASK-002-05 | Release gate checklist referenced from `RELEASES.md` | PENDING |
| TASK-002-06 | Post-shipment upgrade research per completed batch (relayed from UPDATE PHONE SERVER, 15 Dec 2026): web-sourced best-practice upgrades recorded as 13 new roadmap items in their sections with per-item sources (attestations, audit checkpoints, happy-eyeballs, priming, CLS/INP budgets, WCAG target-size, RED/cardinality, SSE resumption, 3-2-1-1-0 backups, constraint scheduling, fuzz corpus, silent channels); execution session notified after push/CI; no code in the recording change | IMPLEMENTING — wave 6 shipped: URL subpaths, SSE EventSource+replay, CLS/INP budget gates + weekly visual CI, RED (≤144 series), Merkle checkpoints, Happy Eyeballs stagger, notification priming + channels, 3-2-1 sealed peer copy, nightly fuzz corpus; counts 117/86/52; device checks remain |
| TASK-002-07 | Multi-agent UX improvement plan (user request 15 Dec 2026; five specialized read-only agents: visual system, performance lite/full, UX simplification/IA, accessibility+Arabic RTL, Android native parity): 29 proposals deduplicated against the open UI-unification/yourPhones items (PageMaster/dialog, shell modes, one nav model, tokenize-density, granular redraw already covered — not repeated) and recorded as 20 new roadmap items (6 yourPhones: ServiceControlCore, card-face toggle+exit guard, feedback contract pending/revert/Undo, NotifyPolicyCore, capability-gated cluster, app-lock password-or-PIN+recovery; 14 UI unification: token parity gate incl shares/direct-share, Android Appearance Adapter, Lite IA mode+effectiveLite, parse-path shrink, stale-while-revalidate paint, polling coordinator, server cache, lite/full parity gate, language bootstrap, catalogue parity+Arabic plurals, attribute localization, RTL beyond shell CSS, WCAG target-size enforcement, focus/forced-colors); also relays UPDATE PHONE SERVER ack on 2bebd94 (fad7b8a restores the 13 items, counts 116/78/41 verified on a fresh tree; Build #168 pending at recording); execution session notified with commit after push/CI; no code in the recording change | PLANNED |
| TASK-002-08 | Wave-6 verification + next-item proposal (relayed from UPDATE PHONE SERVER, 15 Dec 2026): independently verified head 42b8ff7f, Build #174 (49469974064) green all jobs (intermediate #170-#173 failures match the announced fix chain), counts 117/86/52 via roadmap-count --check on a fresh tree, the 20 UX items merged via a597048a unclobbered, and the closed SSE-resumption acceptance criteria in code/tests (monotonic entry id, ?after=/Last-Event-ID replay, 15s keep-alive, EventSource primary + long-poll fallback; live reconnect remains a device check); 835-JVM count is exec-reported with green CI as the independent gate (heavy on GitHub only). Wave-7 scope confirmed to map onto the recorded UX items (Arabic bootstrap, target-size enforcement, ServiceControlCore, NotifyPolicyCore, token parity gate). Research added ONE next item (URL-as-state completion: settings pane + tour step) with vm/mock round-trip acceptance, sequenced after wave-7 dashboard items per the [~] freeze priority rule; exec notified with commit after push/CI; no code in the recording change | PLANNED |
| TASK-002-09 | Wave-7 verification + next-item proposal (relayed from Phone Server exec, 15 Dec 2026): independently verified head 6a66b256 child of 6a77589b (no clobber), Build #176 (49472273850) green all jobs, counts 120/89/47 via roadmap-count --check; closed items evidence-checked (tests/token-parity.test.cjs + documented ps-light/ps-dark identity in docs/BRANDING.md; early lang/dir script from ps.lang/hd.lang in dashboard.html head before first paint; WCAG 2.5.8 enforcement flipped with measured progress, visual numbers exec-reported with green CI as the independent gate and weekly visual.yml shots per the artifact note); cores honestly [~] (counted 20 ServiceControlCoreTest + 16 NotifyPolicyCoreTest @Test, wiring pending), HaWatchCore.resolve consumed in Ha.kt with FailoverWatch tests present; WCAG measurement parent now [~] (not closed on enforcement alone), Focus-appearance item still [ ] queued; Node 350 local is exec-reported. Research added ONE next item (Audit checkpoint export off-phone and anchoring verification) completing the Merkle item's explicit export tail, JVM-testable acceptance, sequenced after wave 8 per the freeze priority rule; exec notified with commit after push/CI; no code in the recording change | PLANNED |
| TASK-002-10 | Wave-8 verification + next-item proposal (relayed from Phone Server exec, 15 Dec 2026): independently verified head 792d54ca (fetched 5e495479 first, no clobber), Build #178 (49474327273) green all jobs first attempt, counts 121/90/46 via roadmap-count --check; URL-as-state completion [x] evidence-checked (named Wave-8 tests in dashboard-tour/mobile-dashboard suites for settings-pane + tour-step hash round-trips and stale fallbacks with inline notes, replaceState sync in dashboard.html); keeping both cores [~] endorsed as honest (ServiceControlCore referenced in AppsActivity+Dashboard but cluster-member/service-sheet sites remain and its card-face/feedback sub-items are still [ ]; NotifyPolicyCore referenced only in Notify.kt+UpdateNotifications.kt, corroborating ungated Cluster/Power/Camera notifiers); Accounts local tier [~] (PBKDF2 in Config, wired in Mcp, cluster replication + dashboard UI + break-glass remain); Node 362 local is exec-reported with green CI as the independent gate; Merkle-export item still [ ] heading wave 9, Focus item still [ ] in wave-9 scope, four device checks remain listed. Research added ONE next item (NotifyPolicyCore completion: editor UI, store writing, gating every notifier with grep-audit guard) sequenced after wave 9 ahead of the ServiceControlCore cluster-member site and Accounts cluster replication (1.2); exec notified with commit after push/CI; no code in the recording change | PLANNED |
| TASK-002-11 | Wave-9 verification + next-item proposal (relayed from Phone Server exec, 15 Dec 2026): independently verified head 0c47b046 (fetched 0c50651e first, no clobber; intermediate Build #180/#181 failures match the announced fix commits), Build #182 (49477830414) green all jobs, counts 121/93/44 via roadmap-count --check; Merkle export [~] evidence-checked (export/anchors/ingest routes in Mcp.kt, progress text names mTLS ingest + store-first verify, periodic export + anchors UI remain), priming in dashboard tour NOTIFICATIONS step, Focus/forced-colors [~] (one forced-colors block in dashboard.html, HC visual pass explicitly remaining), LocalAdbCore.kt + tests present (item progress states 18 JVM tests; our @Test line count is 26 — counting-method difference, green CI is the gate), db-test endpoint (Dashboard.kt dbTest) + dashboard button verified with external fill remaining in Smart preset item. Exec transparency on INP endorsed (208ms single sample of 13, p95=max at small n, gate not weakened, weekly visual.yml verdict pending; requested recorded in budgets progress); JVM 933 / Node 371 are exec-reported with green GitHub CI as the independent gate. Research added ONE next item (Local ADB transport wrapper: SPAKE2 pairing, adbd TLS, PhoneControl wiring) completing the Built-in local ADB item's shell tail with fail-closed/audit acceptance and an explicit on-device pairing check, sequenced after wave 10 under the 1.1 MCP priority; exec notified with commit after push/CI; no code in the recording change | PLANNED |
| TASK-002-12 | Wave-10 verification + flip judgments (relayed from Phone Server exec, 15 Dec 2026): independently verified head 726d57fc, Build #185 (49480582871) green all jobs (Build #184 first-attempt failure matches the ALL-expectation fix commit), counts 125/90/44 via roadmap-count --check with flip arithmetic consistent (+4 done, -3 partial, -1 open). JUDGMENT — NotifyPolicyCore parent+completion [x] ACCEPTED: NotifyPolicyCore referenced in 11 files covering all nine named shade notifiers, GET/PUT /api/notify-policies + Notify.setServicePolicy writing, tests/notify-guard.test.cjs present, startForeground exemption named in the completion text and restart round-trip retained as a device check in the parent header; recorded deviation (editor shipped as dashboard Settings card, not the app Manage-sheet/row venue in the parent bullet) accepted since edit+persist+gate landed on the primary surface, app-side mirror requested later, no reopen. JUDGMENT — Merkle parent+export [x] ACCEPTED, exec need not revert to [~]: PERIODIC_EXPORT 20h/1000 constants in Mcp.kt, dashboard anchors UI, 50-cap store + backup sidecar + named pure verdicts all in tree, live peer delivery retained as device check in both headers. Two docs caveats recorded for the next docs touch (not reopening grounds): stale 1.0.49 Progress tails in both flipped items still say the editor/periodic+UI remain (refresh bundled with the promised INP-sample append to the budgets item), and no standalone operator anchor-retention sentence found in audit docs (behavior shipped; add the sentence). ServiceControlCore [~] endorsed (member site wired in ClusterActivity; sheet bypass + feedback remain under their [ ] sub-items). ADB count corrected to 26 in item text matching our count; HC visual pass added as fifth device check; JVM 944 / Node 376 exec-reported with green CI as gate. No new roadmap item (all remaining tails already itemized; dedup discipline): wave-12 head designated as the existing U4 parse-path item. Exec notified with commit after push/CI; no code in the recording change | PLANNED |
| TASK-002-13 | Wave-11 verification + next-item proposal (relayed from Phone Server exec, 15 Dec 2026): independently verified head 5dfc1654 (fetched 69c9d9ba first), Build #187 (49483357548) green all jobs, counts 125/91/43 via roadmap-count --check (wrapper [ ]->[~] explains +1 partial/-1 open); both wave-10 doc caveats verified applied (stale Progress tails rewritten in Notify parent + Merkle export items, operator anchor-retention sentence present in export progress); Local ADB wrapper [~] honesty code-verified (LocalAdbBridge.kt comments state SPAKE2 unimplemented, ready() false, zero behavior change, shell exit never claimed ok; keypair/cert, discovery, TLS, CNXN stream, PhoneControl routing present); ServiceControlCore wave-11 progress verified in text (sheet through core fail-closed, pending/settle/Undo wired in AppsActivity) with sub-items card-face/feedback still [ ] (requested flip to [~] with named progress); Accounts dashboard UI [~] progress verified (MCP Clients card + mock parity, cluster replication remains); budgets progress verified updated with the 208ms/n=13 sample and unweakened gate, while clean 88/72ms diagnosis + p75 recommendation sit only in the exec NOTES entry (requested mirrored into budgets progress when p75 gate lands, p95/max kept as reported artifacts); app-side notify editor verified absent (no notify-policies refs in AppsActivity/MainActivity/MobileUi). Research added ONE next item (Mirror the notify-policy editor in the Android app) closing the wave-10 venue deviation through the same API/store, sequenced after wave 12; exec notified with commit after push/CI; no code in the recording change | PLANNED |
| TASK-002-14 | Wave-12 verification + next-item proposal (relayed from Phone Server exec, 15 Dec 2026): independently verified head 439e511d (fetched 221b2cea first), Build #190 (49486636593) green all jobs (Build #189 failure matches the HKDF-salt fix commit), counts 126/94/40 via roadmap-count --check with consistent flip arithmetic; U4 [x] accepted on evidence (LICENSES.txt absent from assets and present in docs/, i18nGzip lazy cache in Dashboard.kt, decreasing-only separate gzip/inline-script budgets in dashboard-syntax tests); polling coordinator [~] verified (zero setInterval in dashboard.html, single Polls coordinator, BATTERY.md updated with coordinator + visibility/edit gates and named exemptions; server ETag/304 + Playwright 60s gate remain, both in wave-13 scope); SPAKE2 pure core present (Spake2Core.kt per adbd spec) with bridge comments stating socket client + TLS exporter bytes unwired and ready() false — wrapper progress text still in wave-11 wording (refresh requested); p75 gate adoption endorsed (budgets progress now records wave-11 diagnosis clean 88/72ms contention cause + gate migrated to p75 at unchanged 200ms with p95/max still reported and weekly visual.yml as verdict; visual-check.cjs implements p75 per web.dev methodology); card-face and feedback sub-items flipped to [~] with named progress as requested (honest inventory / wired-vs-remaining incl. temporary Start-label reuse pending common_undo). Research added ONE next item (SPAKE2 pairing completion: TLS exporter binding and ready() gating) with pinned-vector + truth-table acceptance and an explicit device pairing check, sequenced after wave 13; exec notified with commit after push/CI; no code in the recording change | PLANNED |
| TASK-002-15 | Wave-13 verification + wave-15 head designation (relayed from Phone Server exec, 15 Dec 2026): independently verified head 938a44d4 (fetched 1dac4271 first), Build #193 (49490270873) green all jobs (Build #192 failure matches the dock vm-guard fix commit; the one pre-fix local Node failure was transparently reported and CI green is the gate), counts 126/95/40 via roadmap-count --check (mirror [ ]->[~] explains the move). Mirror editor [~] accepted and found broader in code than its progress text (Manage-sheet picker plus a bell row under each service switch showing the live effective policy from the same GET/PUT /api/notify-policies store, TalkBack content descriptions, en/ar/pt strings; restart round-trip + TalkBack traversal remain named device checks). ETag sequencing endorsed (settings/settings-all weak-hash 304 strictly after auth via shared helper, cluster proxy forwards both headers, per-node client If-None-Match cache; status/overview deliberately deferred with the reason in server comments — per-second volatile fields, validator to come as hash of cached bytes after the wave-14 3s cache). Playwright 60s gate verified in visual-check.cjs (60s window, per-poller budgets, hidden/editing zero phases in-browser) with the dock finding fixed by kiosk-gating the dock poll (dock surface itself is kiosk-only by CSS design). common_undo present in en/ar/pt and consumed in AppsActivity. Wrapper progress refresh verified (wave-12 SPAKE2 core credited, socket/exporter/ready() boundaries restated). No new checkbox (all tails already itemized): wave-15 head designated as the existing U8 lite/full parity gate item, to measure wave-14 U5/U7 outcomes on both flavors. Exec notified with commit after push/CI; no code in the recording change | PLANNED |
| TASK-002-16 | Cloud Backup Targets feature record (maintainer request relayed via monitoring, 15 Dec 2026): added ONE research roadmap item in the Automatic service failover (scheduled backups) section completing the scheduled-engine item's named off-phone-destinations tail and the 3-2-1-1-0 topology — rclone-style provider abstraction (Google Drive first with SecretStore-only OAuth token, then WebDAV/S3/MinIO), end-to-end AES-GCM encryption under a user-held key that never leaves the device with per-generation key versions and fail-closed tamper/wrong-key errors, per-destination GFS/keep-N retention that can never prune the last good copy, SHA-256 manifest verification on upload and drill, scheduled sandbox restore drills with visible verified/error counts, scheduler+backoff with per-destination health (auth-expired/unreachable/quota/checksum-mismatch) in audit log, dashboard backup card and notifications; JVM/Node acceptance guards and an explicit real-Drive/WebDAV-or-S3 device round-trip check; sequenced after wave 15 / 1.1 priorities under the freeze rule unless the maintainer reprioritizes. No code, wave 14 untouched; exec notified with commit after push/CI for a later batch | PLANNED |
| TASK-002-17 | Gray catalog readiness badge (maintainer request via monitoring, 15 Dec 2026): checked ROADMAP for close concepts first — capability-gated cluster actions (inline-reason disabling for remote member actions), remote-access readiness rows (setup-state report) and permissions-tour tiers exist with different scopes, so no duplicate catalog-readiness item exists; recorded in Modules & monitoring as a condition-based ModuleReadinessCore (privilege tier/ABI/prerequisite/storage-permission evaluated today, never hard-coded module ids — a badge clears when conditions change, e.g. Shizuku granted in the tour; note PostgreSQL currently ships running unprivileged since 1.0.26, so the badge must follow live conditions, not the example). Acceptance: JVM decision-table tests, gray badge with localized named reason on dashboard card + app row parity (incl. Arabic shots), no fake activation (primary action replaced by reason+remediation, installed-but-unrunnable data preserved and stated), i18n parity guard. Sequenced after wave 15, before hibernation. Docs only, no code | PLANNED |
| TASK-002-18 | Module hibernation research item (maintainer request via monitoring, 15 Dec 2026): checked ROADMAP and module code first — no hibernation/idle/wake-on-request item exists (zero hits); neighbours are materially different (StateOrderCore Stopped = explicit/daemon-down, never auto-wakes; ServerPowerCore = device CPU/Wi-Fi wake locks for charging/jobs; WakeOnLan relay wakes other LAN computers, not this phone's modules). Recorded ONE integrated item in Modules & monitoring: IdlePolicyCore per element type (proposed default 30m idle, range 5m-24h/Never), graceful state-preserved stop releasing port/memory (safe-stop-declaring modules eligible by default, stateful DBs explicit opt-in), wake-on-first-request via ingress wake proxy (single-flight, cold-boot target p95 <=5s light modules / 15s named cap, named failure + backoff, never a hang), non-network wake via schedule/job/app action, distinct Sleeping badge/state rank vs Stopped and vs gray Not-runnable, app settings (per-element enable, threshold, core-enforced never-sleep exceptions incl. DNS/HA-critical/dashboard itself, battery/thermal/active-job guards), audit-logged sleep/wake events and savings metrics (RAM-hours estimate, runtime minutes saved, wake latency histogram), BATTERY.md update, and an explicit real-device sleep/wake cycle check. Priority P2 after wave 15 + gray badge, before 1.2 Accounts cluster; opt-in default OFF until device check passes. Docs only, no code; exec notified at the usual station for a later batch | PLANNED |
| TASK-002-19 | Wave-14 verification + wave-16 head designation (relayed from Phone Server exec, 15 Dec 2026): independently verified head 9b2a07bd green Build #199 (49495474782) all jobs, counts 127/97/41 via roadmap-count --check, and restored-tree adoption (Cloud/gray/hibernation items + TASK-002-16/17/18 each present once; no-clobber lesson applied by exec). Build #198 on our docs commit 78bfddb4 explained: checks-only failure inherited from wave-14 code state at its base ca282100 (apk/secrets passed; local doc guards 11/11), superseded by green #199 on the same tree plus wave-14 fixes. SPAKE2 completion [~] accepted as honest (real pairing-socket client over manual SSLEngine, exporter via SSLEngines.exportKeyingMaterial gated API31+ fail-closed below, PeerInfo exchange device-unverified, pure readyDecision truth table JVM-tested, pairedAt persisted only post-success; first real-adbd pairing remains the named device check with exporter-label/PeerInfo risks stated, never claimed). SWR [~] accepted (secret-free node+edition keyed snapshot, 10min TTL, 64KB cap, settings whitelist never settings/all, fail-closed mismatch/expiry/oversize, vm ordering tests; warm Playwright gate remains in wave 15). Payload cache [~] accepted (single invalidate-on-any-write choke point in route() covering cluster/MCP entries, persistent icon content-hash ETags; ?v= busting remains named). Polling coordinator [x] endorsed (status/overview ETags over frozen bytes landed wave 14 atop wave-13 settings ETag + Playwright gate). adb_shell dispatched fail-closed in Mcp.kt behind pairing gates. New LAN DNS forwarding item reviewed and endorsed as well-formed (two-device DHCP client check, upstream-outage degradation, audit/rate-limit/no-self-recursion, honest status). No new checkbox (all tails itemized): wave-16 head designated as the existing hibernation item per its recorded sequencing. Node 388 exec-reported, green CI the gate. Exec notified with commit after push/CI; no code in the recording change | PLANNED |
| TASK-002-20 | DNS forwarding acceptance design (bounded monitoring ticket, 15 Dec 2026): new docs/DNS-FORWARDER-ACCEPTANCE.md comparing (a) privileged AdGuard-on-:53 vs (b) in-app forwarder core :53 -> 1053 -> AdGuard upstream chain from official sources (AOSP network-security listening-socket guidance; Google issue tracker privileged-port 'Won't fix (intended behavior)' with no reliance on Android 17 preview port openings, DNS :53 not among reported sets; RFC 5358/BCP 140 + CISA TA13-088A open-resolver limits; AdGuard KB upstream fallback behavior) and current module code (MODEM_HOME_NETWORK facts: DHCP hands 192.168.1.5 IP-only, AdGuard on 1053, :53 timeout; apps.json <1024 comment; Tailscale TS_LOCAL_PORT_MAP 53=1053 precedent; Doh loopback forwarder to 1053; PhoneControlCore ROOT su tier). One recommendation: forwarder core behind a thin root-tier listener only, honest not-bindable status without root, router-DNAT/manual-port fallbacks documented, never a fake :53 claim. Six literal acceptance criteria (real second LAN client via modem DHCP gets filtered answers on UDP+TCP :53; chain-down stale-or-SERVFAIL within budget with auto-recovery; open-resolver ACL/rate-limit/EDNS size caps; privilege-honest status gated on a real bind + LAN-IP self-test; self-recursion config rejection; JVM/Node guards with two-device checks named). Linked from the existing LAN DNS roadmap item (state/counts unchanged); gray/hibernation/cloud items untouched; exec notified after push/CI to align wave-15 work; no code in the recording change | PLANNED |
| TASK-002-21 | Wave-15 verification + next-item proposal (relayed from Phone Server exec, 15 Dec 2026): independently verified head cba65c9b, Build #204 (49500861536) green all jobs (#202/#203 failures match the orEmpty/JUnit-delta fix commits), counts 128/99/38 via roadmap-count --check with consistent flip arithmetic. U8 [~] accepted (parity gate in visual harness with declared numeric drift margins INP p75 lite <= fullx1.5+25ms / CLS <= full+0.05 / polls <= full+6, first run green lite 56ms vs full 104ms polls 26/26 exec-reported locally; lazy-init .kt tail remains named). SWR [~] restraint endorsed (progress explicitly flips only on weekly visual.yml confirmation, not local samples; warm gate green locally 106ms < 400ms budget with 800ms-delayed overview and exactly 1x status/overview, 0x settings/all). Payload cache [x] ACCEPTED on its recorded justification (progress text explicitly declines ?v=: persistent content-hash ETags + 304 revalidation make icon updates correct after max-age expiry; code serves icons max-age=86400 with content-hash ETag and 304 on match — bounded staleness window documented, not a silent weakening). Readiness [~] code-verified (ModuleReadinessCore decision order abi>prereq>privilege>storage, readiness{blocked,reason} per app with localized gray badges in dashboard.html and app rows incl. data-kept note; only ABI can block today for lack of catalog fields). DNS [~] aligned to the acceptance doc recommendation (DnsForwardCore pure with pinned Python vectors in JVM tests, DnsForwardBridge honest unavailable-unprivileged status, endpoint/boot-restore/two-device check remain wave-16 scope). Partial docs clobber found and restored in this change: DNS doc file + roadmap link survived wave 15 but its NOTES entry and TASK-002-20 ledger row were dropped by older-snapshot NOTES/LEDGER pushes — restored via apply-dns-doc.py before this entry. Research added ONE next item (Catalog requirement fields) so privilege/prereq/storage conditions can actually block, sequenced after wave 16. Exec notified with commit after push/CI; no code in the recording change | PLANNED |
| TASK-002-22 | Wave-16 verification + next-item proposal (relayed from Phone Server exec, 15 Dec 2026): independently verified head 62f6d848, Build #209 (49506913773) green all jobs (#206-#208 failures match the announced blob-drop incident + fix chain), counts 128/101/37 via roadmap-count --check; incident transparency endorsed and code-verified (wave files present at matching sizes in tree — IdlePolicyCore.kt, Supervisor.kt, CloudBackupCore.kt, DnsForwardCore/Bridge, DNS acceptance doc — and our Cloud/gray/hibernation/catalog-fields items + TASK-002-16..21 each present once; requested the per-file API size checklist explicitly include the four docs files + new docs, since both prior clobbers were docs-only). Hibernation [~] accepted as honestly bounded (IdlePolicyCore 30m default with 5m-24h/Never clamps + hard exemptions + conservative unknown-activity, Supervisor sleep substate with verified port release and STOPPED semantics preserved, single-flight wake at the Open choke point with 5s/15s budgets, opt-in default-off settings, distinct Sleeping badge in dashboard; direct-port/Caddy bypass, native-app rendering and per-row savings explicitly deferred in item progress). Cloud [~] core accepted (retention planner never deletes last complete verified copy with corrupt/incomplete quarantine, AES-256-GCM sealing PBKDF2-600k target-bound AAD with Python-pinned vectors, resumable chunk merge, health verdicts; transports/scheduler/drill remain). DNS [~] accepted aligned to acceptance doc option (b) (status/enable/config endpoints server-tier-only ROOT/UNROOTED, save-time chain validation incl. self-reference rejection, boot restore, BATTERY row; dashboard pane/mock parity/two-device check remain). Node 389/1/1 pre-fix transparency accepted with green CI as gate. Research added ONE next item (Hibernation wake for direct module access) closing the named direct-port + app-display tails, sequenced after wave 17. Exec notified with commit after push/CI; no code in the recording change | PLANNED |
| TASK-002-23 | Nearby-device cluster join discovery (maintainer request via monitoring, 15 Dec 2026): inspected existing mechanisms first — Cluster.kt Discovery already advertises/browses _phoneserver._tcp mDNS with a discovered list, /cluster/pair already provides mTLS fingerprint-bound pending requests with verification codes, target-side owner approval (visible pending + high-importance notification), approval polling to approved/rejected/expired, and /cluster/remove revocation; node roles are dynamic HA leader/quorum (HaCore), QR/6-digit invites belong to Direct Share not membership. Recorded ONE item in High availability building on that transport/trust root (no new crypto stack, no open join): default-OFF Discoverable (advertise only while on) and Accept-join-requests toggles, signed expiring anti-replay join requests (device-key signature over target/requester/nonce/expiry/protocol verified against the channel fingerprint before any pending entry), explicit target owner/admin approval before membership, existing pinned-cert mTLS as the encrypted exchange at approval, loud audit-logged rejections (unknown/expired/bad-signature/replayed nonce/duplicate/self/accept-disabled/rate-limited), and revocation that immediately clears pending+trust with re-join requiring fresh request+approval. Acceptance: pure-core JVM verification tests, dashboard vm/mock join+rejection flows, settings parity en/ar/pt, explicit two-phone device checks. Sequenced after wave 17, before 1.2 Accounts cluster replication. Docs only, no code; exec notified at the usual station for a later batch | PLANNED |
| TASK-002-24 | Trusted universal MCP gateway (maintainer request via monitoring, classified comprehensive cross-project, 15 Dec 2026): inventoried current phone MCP first (McpCore tool catalog incl. status/services/logs/restart, modules/deployments, files, diagnostics/settings/jobs, audit log+verify, module actions, HA/cluster tools; project prompts review_changes/fix_failing_tests and phoneserver:// resources; Bearer + scoped tokens + account:<name>:<password> PBKDF2 credentials via AccountsCore.roleScopes with disabled-tool matrix; Merkle-chained live audit + SSE; fail-closed adb_shell; ClusterIdentity mTLS fingerprint precedent — no CA issuing per-project client certificates exists). Recorded ONE independent item in MCP rework owning the cross-project standard: single phone CA (device-held key, never exported) issuing short-lived (<=30d default) per-project/session client certs with rotation overlap + revocation checked per handshake, L0 analyze/read default / L1 operate / L2 restricted-edit levels intersected with existing scopes, versioned structured analysis envelope {project, check, verdict, evidence refs, structured fault}, strict audited rejection (no-cert/expired/revoked/wrong-CA/insufficient-level/bearer-only-on-CA-profile), attempt rate limiting, exposure only via existing firewall/tailnet/serve profiles with mTLS mandatory. Expected consumer interfaces stated for the adapted Sanad (first binding use case: logs/results when its side is available) and AURES (deferred Phase 0.5) copies — client enrollment/renewal fail-closed, publish only via MCP tools/resources in the envelope, declared justified level defaulting L0, rotation/revocation handling — adaptations stay in those repos under their rules while this item owns CA/levels/schema/audit. Acceptance: JVM CA/level tests, dashboard cert-admin + security-negative tests, envelope contract fixtures, explicit external-client device checks (revocation <1min, rotation without outage). Priority P1 after wave 17, before Accounts cluster 1.2. Exec notified after push/CI; docs only, no code | PLANNED |
| TASK-002-25 | Emergency & restart recovery section (monitoring ticket, Phone-specific, 15 Dec 2026): added section 2a to docs/AGENT-PROMPT.md (<=60 lines, before section 3) binding the shared core after any interruption/restart — (1) immediate session/subagent inventory classified orphan/stuck/finished-unclaimed with unclaimed child reports collected or re-asked at once (WebDAV/DNS-pane lesson: finished-but-unreceived never waits forever) and missing PR/monitoring waits re-attached from the owner session with count verification; (2) literal git status/log vs remote head/PRs with every dirty/untracked file classified in writing and NO push on a mixed/diverged tree before classification, per-file remote match before declaring any batch (41-files lesson); (3) local service health via Phone MCP (gateway :8090, ai-llama, remaining services) with ordered owner-tool restarts only if needed (never OpenCode first); (4) CI verified only on the literal remote head run to completion, single batched push retained; (5) secrets by reference only, staged-diff credential scan; (6) blockers >30min without a moving owner escalated to monitoring as a specific timestamped ticket. Phone-specific bindings: core/monitoring scripts proven re-applied by marker/hash + live probe output, never assumed from file presence. Literal acceptance (a)-(h): inventory+classification complete, waits count matches owner, 100% dirty-file classification with named remote SHA, per-critical-service MCP health verdicts, script marker+probe proofs, recorded CI run id for literal head, secret-scan clean, escalations ticketed. Execution owns live steps at its station; research verifies via API/tree evidence. Docs only, no code; exec notified after push/CI | PLANNED |
| TASK-002-26 | Wave-17 verification + next-item proposal (relayed from Phone Server exec, 15 Dec 2026): independently verified head 302a812cf (Build #214 49514615326 green all jobs; #212/#213 failures match the wave-17 fix chain — #213 on our MCP-CA docs commit 745e4e39 failed checks only, inherited from wave-17 code at its 41e7e2e9 base while apk/secrets passed, superseded green by #214 on the same tree; our emergency-section commit 95f3d765 Build #215 still in progress at recording, local guards 11/11), tree counts 129/101/39 via roadmap-count --check (relay count 128/101/38 was taken at 41e7e2e9 pre-fix commits). U8 [x] endorsed (parity gate with declared drift margins + use-based lazy init for 13 route-only/gated subsystems with enabled-duty gates preserved; edition-based skipping deliberately not used so runtime Lite/Full flips stay safe — deviation recorded in item progress). Catalog fields [~] accepted as honest (optional schema minPrivilege/prerequisites/needsPhoneStorage with governance test and tolerant parsing wired into ModuleReadinessCore; proven audit result zero of 29 entries declares today so badges behave as wave 15; owner-tier parse gap named). Cloud WebDAV transport code-verified (WebDavCloudClient + scheduled-backup seal->upload->verify->retention-delete leg, SecretStore credentials); DNS dashboard pane + mock parity code-verified with two-device LAN check remaining; hibernation direct-port guard code-verified (REASON_DIRECT_PORT refuses auto-sleep for ungated direct ports until gateway wake lands — exactly the requested safety rule). API size verification after push (41 files incl. the four docs) endorsed as the no-clobber standard. Node 397/1/1 pre-fix transparency accepted with final green CI as gate. Research added ONE next item (Cloud Drive transport) sequenced after wave 18; exec notified with commit after push/CI; no code in the recording change | PLANNED |
| TASK-002-27 | Family Shield Phone-side items (maintainer request via monitoring, 15 Dec 2026; read FAMILY_SHIELD_PROPOSAL_NOTES.md secs 2,4,5,6.7-6.8,8,11,13 + wave-17 close): conflicts inventoried first — mDNS discovery + /cluster/pair owner-approved joining and HA leader/quorum lease already ship (mother standby must reuse HaCore lease, never dual-hub), AccountsCore admin/operator/viewer roles exist (family father/mother/child/technician must map onto them + MCP levels, no parallel identity), Mosquitto MQTT module already in catalog, Merkle AuditCore + SSE live audit exist, Recovery Vault = existing scheduled/cloud backup stack, AdGuard on 1053 + LAN DNS forwarding item/core/bridge/pane shipped waves 16-17 with acceptance doc and modem plan sec12 alternatives/rollback/steps, ai-llama local module verified, trusted MCP CA gateway item recorded last turn. Added FOUR gated [ ] items: (1) High availability — Family Hub hosting on Phone Server (father primary quick-setup, mother standby replica via cluster replication + HA lease, MQTT/Audit/Vault reuse, NAS/MiniPC explicitly future external design; role mapping + never-sleep exemptions + failover device check); (2) DNS & AdGuard — home DNS gateway integration with modem plan sec12 (hard gate: no DHCP handout until two-device LAN check passes, owner-run 12.4 steps when modem returns, no modem change now); (3) MCP rework — shield diagnostics consumer contract on the trusted gateway (versioned envelope, server-side role visibility: child own-only, technician delegated-only, audited queries; gated on gateway item); (4) MCP (AI control) — local smart assistant via ai module consuming the adopted provider matrix (local default, external only with per-role consent + redaction + source labeling, drafts-never-silent-apply, per-account context isolation). Sequencing: gateway -> shield diagnostics -> Hub hosting (P1 chain), DNS on its device/modem gate, assistant P2 after diagnostics; all before Accounts cluster replication. Exec notified after push/CI; docs only, no code | PLANNED |
| TASK-002-28 | Databases-section investigation (user-ordered, 15 Dec 2026): root cause code-verified on tree 728e6692 plus exec live MCP read-only facts — the Databases page has two disjoint zones and neither enumerates database servers: presets strip (GET /api/databases/presets requires installed marker + catalog connection block + ModuleConnection.password() readable (canonical in-Alpine-root path, 1..129B printable) + DatabasePresetCore knowing mariadb/postgres only) and files list (GET /api/db -> Databases.list() returns only files passing DbFiles.isSqlite SQLite-magic sniff). Catalog (29 entries) has no literal database/local-git ids: mariadb declares connection root + /var/lib/mariadb/.initial-password (port 3306), postgres declares postgres (5432, not installed on device), forgejo (13001)/gitea (13000) declare no connection block. Live: mariadb installed+running 3306 with real forgejo database (180.4M), Forgejo app.ini DB_TYPE=mysql HOST=127.0.0.1:3306 NAME=forgejo (external, no sqlite file by design), Gitea DB_TYPE=sqlite3 embedded with no .db/.sqlite found under its dirs (17.5K/21.5K) — so both zones are empty by construction while engines run. Refuted: MariaDB absent/down (installed+running), Forgejo databaseless (real mysql forgejo DB), missing catalog entries (present under real ids). The one unverified-on-device point is recorded as such: the presets strip most likely empties at the password() gate (initial-password file missing/rotated/not matching size/printable constraints) — research cannot read the phone file; the fix item therefore requires per-module skip diagnostics so the gate is self-explaining. Added ONE item (Databases section: register server-engine connections) with catalog connection descriptors, runtime app.ini-linked records for forgejo/gitea, visibility independent of password readability (DSN secret only when readable, named otherwise), idempotent backfill registration, JVM/Node acceptance and an explicit on-device section read-back check; sequenced as wave-21 head. Docs only, no device change; exec notified after push/CI | PLANNED |
| TASK-002-29 | Databases closure reaffirmation + wave-20/21 PR-decision verification (bounded monitoring ticket + exec relay, 15 Dec 2026): literal Build #226 verdict independently confirmed completed/success all jobs (49538992870) on docs commit 854a8e41; Databases item + TASK-002-28 verified present exactly once on current main tree 6e3cfde2 (counts 129/101/41 via roadmap-count --check) — no rework, investigation closed as previously recorded (two-zone root cause, password-gate hypothesis explicitly unverified on device). Wave-20/21 relay verified via API jobs: main 6e3cfde2 Build #233 (49557404379) success (intermediate #228-#232 failures match the fix chain), PR#37 original build 49536482628 success all jobs, rebuilt PR#24 build 49559312308 success all jobs. Main-tree spot checks: no PR-branch Watchdog feature files present (only pre-existing BootWatchdog.kt/BootCore/BootReceiver), and CredentialVault.kt on main still carries homedroid_vault_aes as the sole alias — i.e. the phoneserver_vault_aes-primary + homedroid-decrypt-fallback adoption rides the PR#24 branch as relayed and is NOT yet on main; endorsed as migrated on the branch, merge remains a later maintainer decision. Wave-21 product items (shield diagnostics, Cloud Drive transport, native Sleeping rendering, Accounts cluster replication) are still [ ]/[~] without flips in the current tree and are therefore NOT accepted as complete — they remain in-progress scope for the next closure relay. Ordering recommendation recorded: Databases fix heads wave 22 (small, user-visible; first step a read-only device check of the MariaDB initial-password file existence/size to name the actual presets gate). No new checkbox and no queue items opened (listener/aggregator/message-agent follow in their own tickets); exec notified after push/CI; docs only, no code | PLANNED |
| TASK-002-30 | Best-web-model integration item (limited-lift user order via monitoring, 15 Dec 2026; other projects remain stopped): read PROVIDERS_STUDY s26 in full plus s24.1 literal descent and s24.5 free-only chain; inventoried existing roadmap slices first (1.0.17 provider presets + /models discovery at line ~1151, 1.0.18 OmniRoute + ordered routing chain, 1.0.21 provider health endpoint at ~1207, local smart assistant role-separated item, separate llama.cpp Adreno GPU item). Added ONE unified [ ] item in MCP (AI control) after the assistant item: quality-gated selection (fastest >=70 BenchLM/AA summary, then latency/tools/JSON/context/free-via-linked-account) with DeepSeek V4.1 Flash as web/coding head via the already-linked device NVIDIA account (paid direct DeepSeek deleted per 24.5), GLM-5.3 Flash then in-app Muse descent per task slot, Gemma 4 E2B Q4_0 local emergency-light only (measured ~11 tok/s cold incl wake, 16.2 warm on this phone; GPU stays its separate item, no GPU claim before on-device re-measure); integration map s26.3 on shipped routing 1.0.18 + health 1.0.21 (+dashboard button remainder) + MCP permission matrix/assistant contract + literal 24.1 descent restricted to verified-free pools; acceptance gates (JVM/Node chain+health+parity tests incl Arabic, Models census + small completion probe per account before activation — Models 200 alone never counts as working, real-device check across web/local/failover tiers, disk/RAM re-measure before any new local download with delete rollback). No secret values anywhere; TokenHarbor linking explicitly pending its unfilled secret card (rotate -> probe -> link by reference per 24.4/25.2). Ran roadmap-count --write + roadmap test in the same single bundled docs push; exec + monitoring notified with commit and literal CI verdict after push. Docs only, no code, no provider linking in this recording change | PLANNED |
| TASK-002-31 | Urgent homedroid root sweep (radical maintainer order via monitoring, 15 Dec 2026; supersedes BRANDING deferral policy): inventoried current tree (measured 338 case-insensitive occurrences in 52 files incl. history; largest apps.json/BRANDING/ROADMAP/NOTES/MODULES-INVENTORY/tests/media-stack/release.yml HOMEDROID_* fallbacks) and updated docs/BRANDING.md with a dated radical-sweep inventory mapping preserved items 1-13 to in-wave migrations. Recorded ONE urgent wave item in Repository & public identity: zero homedroid (any case) and derived HD-/hdm_ tokens in code/UI/settings/scripts/workflows/tests including preserved identifiers migrated in-wave (module data folders moved with configs updated stopped, /mnt/homedroid bind removed, in-module .homedroid-* markers read-both then written new, vault/secret aliases decrypt+re-encrypt under phoneserver_* adopting the PR-branch scheme, shared-storage legacy rename code retired after in-wave migration, pairing salt changed with documented one-time re-pair, Direct Share channel version-bumped old/new non-mixing, archive magic new-write + old-read migration-only, Mosquitto default user migrated without lockout, native patch internals + dev/marketing scripts renamed). Legacy literals appear nowhere in the release tree (migrators discover/assemble legacy names dynamically, segments deleted next release). Only two exceptions shown literally to the user: (1) GitHub HOMEDROID_* secrets until owner creates PHONE_SERVER_* duplicates (clean-slate item owner gate); (2) historical published release-asset names in logs/tests/docs listed openly. Acceptance: CI grep guard zero outside exceptions, upgrade device checks (installed data intact, vault opens new alias, pairing re-established, MCP ps_ token works, pre-sweep backup opens via migration + new archives native, Direct Share isolation) + fresh-install check, documented rollback via pre-sweep backup. Exec + monitoring notified after push/CI; docs only, no code in the recording change | PLANNED |
| TASK-002-32 | Clean-slate release reset wave (maintainer order via monitoring, scheduled after the homedroid sweep, 15 Dec 2026): recorded the completed radical deletion (46 GitHub releases / 549 assets deleted by monitoring, remaining 0, metadata exported to /root/workspace/clean-slate-backup/releases-metadata-2026-12-15.json outside the repo as evidence pointer only, tags retained temporarily as rebuild anchor). Added ONE item in Identity & releases: new owner signing key with maintainer data (CN Mecheri Abdellatif, C=DZ, O=Phone Server replacing Homedroid, OU owner-approved) generated on the owner computer via keytool preferred (password in his password manager) or PKCS12 on-device via secret card he fills himself (device has no keytool today, openssl 3.0.13 present; no keystore/password/secret value ever in repo/chat/logs); owner creates PHONE_SERVER_KEYSTORE_B64/PASSWORD/ALIAS/KEY_PASSWORD in GitHub settings write-only (never via conversation) as the hard gate before any signing change; pinned fingerprint updated in release.yml + RELEASE-KEY.md in the same coordinated change; HOMEDROID_* fallback dropped only after first successful clean signed build; version numbering resets from zero (proposal: first clean release 1.0.0, owner confirms) with old tags deleted as a deliberate documented step only after that success; zero-homedroid target merged with the sweep item in one coordinated window; first clean release device check explicit (fresh install under new signature — update over old signature impossible by Android continuity — plus pre-reset backup restore, services healthy, MCP token/pairing re-established). No signing/tag code changes until key+secrets exist; exec + monitoring notified after push/CI; docs only | PLANNED |
| TASK-002-33 | Monitoring corrections to s26 + clean-slate items (15 Dec 2026): (1) TokenHarbor pending-card wording superseded by fact — linked directly per user order from JSON, Models+completion probes 200/200, linked in device config/catalog, active in routing engine, authorized :free models only; all other accounts remain pending their own secret cards/probes (24.4/25.2 gates unchanged). Amended the s26 item secrets bullet accordingly. (2) Clean-slate key step updated from planned generation to generated fact: master PKCS12 key already generated on-device via openssl (no keytool), subject C=DZ/CN=Mecheri Abdellatif/O=Mecheri Abdellatif (generalized, not O=Phone Server), SHA-256 fingerprint 63:CD:83:48:EE:07:B8:CF:03:90:95:EE:F2:A3:3A:B5:C0:F5:45:7E:66:0D:A7:FA:5B:A8:D3:C5:99:1B:5F:81, valid until 2056-12-07, held outside repo under /root/workspace/signing-keys/ with no password path ever recorded in repo/docs; owner transfers the keystore and sets the four PHONE_SERVER_* secrets himself as the gate before any signing switch; subject-field correction window open before first use. Amended clean-slate bullets 1-2 accordingly. No checkbox/count changes (129/101/44), status.json regenerated, guards green locally; exec + monitoring notified after push/CI (exec authorized for the s26 wave in order with its gates). Docs only | PLANNED |
| TASK-002-34 | Vault section orphaned fault (monitoring literal check + code verification, 15 Dec 2026): served dashboard.html has a working vault view (data-view=vault, renderVault, vaultReveal, backend deposit/restore of mecheri-signing-master verified by monitoring) but #vault always falls back to Overview — route() uses `t in POLL ? t : 'overview'` with the 13-page POLL literal lacking vault, no registerPage('vault',...) call exists anywhere (registrations end at shares), no data-tab=vault nav element, and no nav.vault i18n key in any catalogue. Recorded ONE fault item in UI unification: add vault:0 to POLL, registerPage('vault', renderVault, 0), System-group nav item after Settings with nav.vault in en/ar/pt; acceptance = hash-routing vm test (#vault shows vault section + nav highlight + Vault title, unknown hash still Overview), entries list renders a deposited entry, Reveal flow works in mock (password memory-only), i18n parity for nav.vault, existing route tests green. Sequenced urgent-head of next execution batch (escalated); exec notified after push/CI; docs only, no code in the recording change | PLANNED |
| TASK-002-35 | Clean-slate key/secrets status update (monitoring relay, 15 Dec 2026): recorded in the clean-slate item that the master signing key was actually transferred to GitHub — the four PHONE_SERVER_KEYSTORE_B64/PASSWORD/ALIAS (=mecheri-signing)/KEY_PASSWORD secrets placed via sealed-box API (HTTP 201 each), names verified in the repo secrets list (9 total incl. legacy HOMEDROID_* retained as backup); operative transferred cert fingerprint prefix 19:95:E5:71:... (full fingerprint taken from that cert at switch time, prefix mismatch = stop/escalate; earlier on-device generation 63:CD:...:81 kept as recorded history, no password path ever in repo/docs). Amended bullets: generated+transferred key facts (openssl PKCS12 on device, generalized subject C=DZ/CN=Mecheri Abdellatif/O=Mecheri Abdellatif, valid to 2056-12-07 for the earlier generation note, held outside repo), owner-secrets gate marked done by name/alias only, and the literal gate sentence that until the fingerprint switch lands release.yml still pins the old 5dde3d13... so any release attempt intentionally fails signing — launch nothing before the switch. Verified old pin present at release.yml:145 + RELEASE-KEY.md:20 on current tree. No secret values anywhere; no signing/tag code changes in this docs batch; exec + monitoring notified after push/CI | PLANNED |
| TASK-002-36 | Proxy execution steps 0-2 (user order via monitoring, 15 Dec 2026; exec sessions structurally dead, research session takes execution in binding order after loading the 7 execution skills atop its 5 research skills): (0) Wave21 dirty-tree classification preserved untouched — local /root/workspace/phone-server on my-main at 621ccb2 diverged from remote eb1a6dff with 22 dirty entries (17 modified incl. wave-21 exec code AccountsCore/AppsActivity/CloudBackupCore/Cluster/MainActivity/Mcp/McpCore/ServerService/StateOrderCore/WebDavCloudClient + strings x3 + StateOrderCoreTest + 3 generated logs; 5 untracked DriveCloudClient/ShieldDiagnosticsCore + 3 tests) — no mixed push: batches built on a clean remote-head tree only, dirty stack preserved in place for the original exec station. (1) Vault UI fix shipped: POLL vault:0, registerPage('vault', renderVault, 0), System-group nav item after Settings with i-key icon, BREADCRUMBS vault entry, nav.vault keys en/ar/pt, hash-routing test in mobile-dashboard suite (88/88 Node pass locally incl. new test); roadmap vault item flipped [x]. (2) s26.3 routing head shipped: AiRouting.defaultChain() NVIDIA DeepSeek V4.1 Flash (default/coding/chat/brief) + prior openai wildcard fallback, load() seeds on blank/corrupt config, execute() iterates matching steps in order skipping unconfigured providers (per-step model fallback preserved); provider health button/action verified already present in dashboard (no duplicate work); no embedded keys (TokenHarbor stays via app settings user entry, :free active per correction). New AiRoutingTest JVM tests (CI-run). Steps 3 (homedroid sweep) and 4 (clean-slate fingerprint/key switch + first clean release) NOT yet executed — sequenced next in order with their gates; no release launched. Monitoring notified at this station after push/CI | PLANNED |
| TASK-002-37 | Proxy execution step 3 — radical homedroid sweep shipped (user order via monitoring, 15 Dec 2026; exec sessions dead, research session executing by proxy after steps 0-2): mechanical rename across shipped code/assets/scripts/workflows/tests + operational docs (HomeDroid/Homedroid/homedroid/HOMEDROID_/HD_PASSWORD/hdm_/HD- -> PhoneServer variants, HD-1080p profile preserved) with in-wave migrations — CredentialVault primary alias phoneserver_vault_aes with assembled legacy-alias decrypt fallback and re-encryption on save; AppArchive PSMOVE1 writes with assembled legacy-magic migration read; ServerService boot-time rename of legacy /var/lib/homedroid-* dirs to phoneserver-* (assembled prefix, both-exist left intact+logged); Alpine legacy /mnt/homedroid binds removed (home + projects); Storage.folderOn legacy folder assembled-name migration; pairing salt phoneserver-pair-v2 (documented re-pair); Direct Share channel phoneserver-direct-share-v2; Mosquitto default user phoneserver (fresh installs; installed-broker migration via module settings); McpCore.migrateToken removed + Config call simplified; AuditCore keeps legacy hdm_ masking via assembled regex; dashboard boot hd.* legacy pref fallbacks dropped. Residual literal homedroid in shipped scopes: only the 4 release.yml HOMEDROID_* secret fallback lines (exception 1, dropped after first clean signed build per clean-slate item) plus historical asset-name fixtures (exception 2); new tests/rename-guard.test.cjs enforces zero outside exceptions in CI. Docs history (NOTES/ROADMAP/releases/BRANDING prose) retained as record and excluded from the guard scope. Roadmap sweep item flipped [~] with progress; device upgrade checks remain. Step 4 (clean-slate fingerprint switch + first clean release) not yet executed — gated on full fingerprint from the transferred cert at switch time. Monitoring notified after push/CI | PLANNED |
| TASK-002-38 | Proxy execution step 4 (pin switch, 15 Dec 2026): updated EXPECTED_APK_CERT_SHA256 in release.yml and the SHA-256 in docs/RELEASE-KEY.md from the legacy pin to the transferred master key certificate fingerprint 19:95:E5:71:E0:F5:88:19:BB:90:3F:86:00:84:97:4B:28:96:B4:99:DE:DA:E8:9B:7E:52:A8:36:28:C5:4B:1C, read from the public certificate PEM held outside the repo (subject C=DZ/CN=Mecheri Abdellatif/O=Mecheri Abdellatif, valid to 2056-12-07; prefix matches monitoring's transferred-key report exactly). RELEASE-KEY.md gained a clean-slate section documenting subject/fingerprint/validity and the PHONE_SERVER_* secret names with alias mecheri-signing — no secret values or password paths anywhere. Roadmap clean-slate item gained a progress note (pin switched; first clean v1.0.0 release pending tag dispatch after this build proves green, then HOMEDROID_* fallback drops and old tags are deleted as the documented final step). No release launched in this batch and no fallback removed yet — by design until the first clean signed build succeeds. Exec/monitoring notified after push/CI | PLANNED |
| TASK-002-39 | Proxy step-4 completion (fallback drop, 15 Dec 2026): first clean release v1.0.0 (Release #73 on ebfe15c8) completed success incl. Assert release completeness and signer — the transferred key in PHONE_SERVER_* secrets signed APKs matching the new pinned fingerprint 19:95:E5:71:...:4B:1C, proving the clean-slate switch end-to-end (main builds #244/#245 sweep green beforehand). Dropped the legacy PHONESERVER_*/HOMEDROID_* secret fallbacks from release.yml (PHONE_SERVER_* only remains) in this batch; old-tag deletion follows as the recorded final step and fresh-install + backup-restore device checks (incl. the deferred #vault device check) remain explicitly NOT VERIFIED for an owner device session. No secret values anywhere | PLANNED |

## MISSION-003 — domains, HTTPS, proxy

Not started. Design-only until MISSION-001 gives a stable release. Tasks `TASK-003-01 … 14` are
listed in its charter; all `PENDING`. First action when opened: GET-only service/protocol inventory
(no port changes, no tunnel changes, no certificate swaps).

## MISSION-004 — security

| Task | What | State |
|---|---|---|
| TASK-004-01 | Inventory + threat model | DISCOVERING |
| TASK-004-02 | Auth/session/authorization review (dashboard, app, API, MCP) | PENDING |
| TASK-004-03 | MCP scopes + project confinement (`Projects.kt` symlink path) | ACCEPTED (partial) | `dir()` rejects a project whose real path leaves its workspace, `search()` never descends/reads through a symlink, scoped README goes through `Projects.read`; `ProjectsCoreTest` covers escapes; remaining: scoped `run_command` proot bind |
| TASK-004-04 | Command/file/path safety (`run_command`, archive extract, file browser) | PENDING |
| TASK-004-05 | Crypto + backup protection | PENDING |
| TASK-004-06 | Secrets & privacy sweep (Gitleaks, redacted evidence) | ACCEPTED | Gitleaks 8.30.1 local scan: no leaks; CI `secrets` job + `.gitleaks.toml` (tests/mocks/vendor allowlisted) |
| TASK-004-07 | Android surface (manifest, WebView, Keystore, FileProvider) | PENDING |
| TASK-004-08 | Dashboard/web (XSS, CSP, cookies, origin) | PENDING |
| TASK-004-09 | Cluster trust (mTLS, pairing, replay, target scope) | PENDING |
| TASK-004-10 | Native/Rust review | ACCEPTED (partial) | `serde_json` 1.0.157 in `desktop/Cargo.lock` fixes RUSTSEC-2026-0649/0650/0659 (OSV API), `rustsec/audit-check` added; `pkg/sftp` v1.13.13 fixes GO-2026-7077; `native/README.md` documents the override |
| TASK-004-11 | Dependencies + SBOM (serde_json ≥1.0.157 is already a roadmap item) | PENDING |
| TASK-004-12 | CI/release hardening (branch trigger, SHA pins, workflow perms) | ACCEPTED (partial) | `my-main` added to `push` branches, Dependabot groups both gomod manifests (`cargo` excluded: its `windows` graph cannot resolve, `cargo audit` guards advisories instead); the first `rustsec/audit-check` run failed with "Resource not accessible by integration" (needs `checks: write`), replaced by a plain `cargo audit` step; remaining: action SHA pinning |
| TASK-004-13 | Isolated dynamic tests | DEFERRED (isolated env required) |
| TASK-004-14 | Regression tests per fix | PENDING |
| TASK-004-15 | Release security gate | PENDING |

## Findings opened

| ID | Title | Severity | Confidence | State |
|---|---|---|---|---|
| FINDING-001 | A module's web UI cannot be opened authenticated: the dashboard links `http://host:<port>` with no credentials, and the in-app WebView has no `onReceivedHttpAuthRequest`, so a Basic-auth module (OpenCode) prompts and the tab is dismissed | P1 (usability/availability) | HIGH | CONFIRMED (code) — fix planned |
| FINDING-002 | `GET /api/config` answers `200` with the SPA HTML instead of JSON; any client treating it as config silently mis-parses | P3 (contract) | HIGH | CONFIRMED (live) — needs a decision: implement or 404 |
| FINDING-003 | Module `update`/`clear data` deletes `/var/lib/opencode`, rotating the OpenCode password and all sessions; the UI does not warn that logins will break | P0 (data loss) | CONFIRMED (job log) | CONFIRMED — fix planned (see IR-002) |
| FINDING-004 | A module whose admin UI moved to TLS (AdGuard Home, `tls.enabled` → HTTPS 8443) still advertises its old plain port (`"port": 3000`), so the card's Open link is `http://host:3000` and fails; no module can declare its real scheme/port | P1 (usability/availability) | HIGH | CONFIRMED (live + code) — fix planned (see IR-003) |
| FINDING-005 | AdGuard's device naming stopped silently when TLS moved the admin API to HTTPS 8443: `AdGuardClients` kept calling the hard-coded plain `http://127.0.0.1:3000`, so no persistent client was registered and the log showed `127.x.y.z` (the patch's deliberate loopback derivation of the tailnet `100.x.y.z`) instead of names | P1 (usability) | CONFIRMED (live + code) | CONFIRMED — fix written, device check pending (see IR-004) |
| FINDING-006 | A project folder (or any file inside it) that is a symlink resolving outside the workspace escapes the project pin: `Projects.dir()` returned it as-is, `search()` followed symlinked dirs, and the scoped MCP README was read with a plain `File` | P1 (security) | HIGH | CONFIRMED (code) — fixed in 1.0.47 (`ProjectsCore.within`, `Projects.read`), tests added; `run_command` bind remains |
| FINDING-007 | Supply chain: `serde_json` 1.0.154 (below the 1.0.157 fix), no secret scan in CI, CI trigger named a branch that does not exist, and Go manifests diverge from the build-time pins | P2 (supply chain) | HIGH | CONFIRMED (OSV API + code) — fixed in 1.0.47 (lock bump, Gitleaks job, `my-main` trigger, `sftp` v1.13.13, `native/README.md`); SHA pinning remains |
| FINDING-008 | Clearing the native Settings auth-key field (or saving it empty) deletes `tailscale_authkey` and runs `tailscale up --reset` with no key, so the embedded node goes to interactive login and the phone drops off the tailnet; with no DDNS or subnet route the owner has no remote path back (vivo V2109 went offline this way) | P0 (availability) | CONFIRMED (code + live incident) | CONFIRMED — fix planned for 1.0.48 (see IR-005) |

## Incidents

### IR-001 — The OpenCode page "opens and closes several times"

```
Component:        OpenCode module (apps.json) + dashboard module card + Android WebView
Affected version: phone 1.0.45, OpenCode module 1.19.6, npm opencode-ai
First observed:   maintainer report (session of 14 Dec 2026); no timestamp captured on device
Severity/Impact:  P1 — the page cannot be used from the phone app; repeated retries
Observed:         opening OpenCode from Phone Server shows the page and it goes away, repeatedly
Expected:         the page opens once, stays, and is usable
Evidence:
  - live: http://<phone>:4096/ without credentials → 401 + WWW-Authenticate: Basic realm="Secure Area"
  - live: with the current /var/lib/opencode/password → 200; page stayed 30 s in Chromium at 412×915,
    1 main-frame navigation, 0 console errors, /api/session|provider|model|agent|command|skill 200
  - code: app/src/main/assets/dashboard.html:3576 — `<a target="_blank" href="${appUrl(port)}">`
  - code: DashboardActivity.kt:82-94 — shouldOverrideUrlLoading sends non-dashboard URLs to the
    system browser; no onReceivedHttpAuthRequest override anywhere in the app
  - live: /var/lib/opencode (password + opencode.db) was recreated 14 Dec 06:46Z after a
    "Clearing data of OpenCode / Deleting /var/lib/opencode" job line — any saved browser login is stale
  - live: app_usage (24 h) shows Phone Server 11 h, Files 3 min, Settings 3 min; no browser session
    of comparable length
  - live (14 Dec 11:00:10Z): /var/lib/opencode/password was written again while the data directory
    held only that file, so a browser credential saved before 11:00 is stale
  - live: `?auth_token=<password>` and `Authorization: Bearer <password>` both answer 401; only
    Basic (or userinfo in the URL) answers 200
  - browser: Chromium 1.19.6 at 390x844 with the correct credential -> one navigation request,
    0 x 401, performance.navigation.type=0; the two framenavigated events are SPA history
    navigations (history.length=2), not reloads
  - code: the bundle's only reload sites are settings.v3.newLayoutDesigns (layout migration) and
    platform.restart; a fresh profile performs two quick loads (~0.4 s apart) and then settles
Rejected hypotheses:
  - server crash loop: list_services restarts=0, no crash lines, /global/health healthy
  - page closes itself: no window.close() in the bundle; only 2 location.reload() sites, both tied to
    a settings toggle and an explicit reconnect
  - UI reload loop: 30 s test showed one navigation and no reload
Root cause:       PROBABLE — the Basic-auth prompt cannot be answered by the surface that opens the
                  page (no credential passing anywhere), and the stored credential in the browser is
                  stale after the module's data was cleared. Both produce "open → prompt → gone".
Contributing:     OpenCode 1.19.6's client runs a one-time layout-migration reload (settings.v3
                  newLayoutDesigns) on a fresh profile: two quick loads, then stable. In a private or
                  in-app browser that keeps no storage this repeats on every open.
Confidence:       PROBABLE (mechanism proven in code and live API; the phone-side visual sequence is not machine-observed)
Status:           OPEN — page verified stable for 30 s when authenticated and no reload in a clean
                  Chromium 1.19.6 profile; the opening path still needs a device check (14 Dec 11:24Z)
Reproduction:     tap Open on the OpenCode card; with a stale/absent credential the tab prompts and
                  is dismissed; repeat → the same cycle
Fix:              (a) catalog `open.auth: "basic"` + `GET /api/modules/<id>/open`: a 302 to the real
                  module URL with the `connection` account as URL userinfo, so the first request is
                  already Basic; the dashboard Open button uses it (other modules stay direct);
                  (b) the Android Open button does the same, and `DashboardActivity.onReceivedHttpAuthRequest`
                  answers from the catalog when a Basic page loads in the WebView;
                  (c) the sign-in password moved to `/var/lib/opencode-credentials/password`, outside
                  the wiped data folder, with install/run migration from `/var/lib/opencode/password`
                  so a module update or Clear data no longer rotates it
Tests:            `ModuleOpenCoreTest` (userinfo + `:@%` encoding), `AppsTest` (new path + migration),
                  `dashboard-redesign` (Basic module uses the redirect, others stay direct);
                  Node 292 pass / 1 skipped. Chromium: a 302 carrying userinfo reached a Basic target
                  with 200 from the first request
Status:           FIXED — needs device check (14 Dec): Build #115 on 9b4124b is green (checks,
                  secrets, apk). Open OpenCode from the dashboard and from the app, confirm it stays
                  after signing in, then Clear data and confirm a saved login survives
Deferred test:    read Connection details on the phone, open the page, confirm no prompt loop
Release target:   1.0.48
```

### IR-002 — "OpenCode loses all its data when the module is restarted"

```
Component:        OpenCode module install/update/clear-data path
Affected version: 1.0.45
Evidence:
  - restart ×2 on 14 Dec (07:20Z, 07:43Z): /var/lib/opencode kept password, opencode.db and a marker
    file; the password hash was unchanged before/after each restart
  - the job log contains "── Clearing data of OpenCode / Deleting /var/lib/opencode" immediately
    before an install/update of the same module
Root cause:       STRONGLY SUPPORTED — restarts are not destructive; the wipe comes from the explicit
                  clear-data/install path, which deletes /var/lib/opencode (password, DB, sessions)
Confidence:       STRONGLY SUPPORTED (no destructive restart was observed in two in-situ tests)
Fix (planned):    keep /var/lib/opencode across update; make clear-data a separate, confirmed action
                  that names what is lost (password, sessions, providers); never clear on update
Status:           CONFIRMED mechanism, fix not written
```

### IR-003 — "AdGuard Home does not work" (the page never opens)

```
Component:        AdGuard Home module (apps.json) + dashboard Open link + native AppsActivity
Affected version: phone 1.0.45, AdGuard Home v0.107.77
First observed:   maintainer report 14 Dec 2026; reproduced on the device the same day
Severity/Impact:  P1 — the AdGuard UI cannot be opened from the product; DNS keeps working, so the
                  failure looks worse than it is ("AdGuard is down")
Observed:         tapping Open on the AdGuard card shows nothing / connection refused
Expected:         the AdGuard admin page opens once, on its real address
Evidence:
  - process: adguardhome pid 8152 running, 14 threads, filters/1.txt and 2.txt open
  - service log: https server started; DNS udp+tcp 1053, TLS 8854; admin url
    https://phone-server-p.tail3d28bc.ts.net:8443
  - live: https://127.0.0.1:8443/ → 302 /login.html; https://127.0.0.1:8443/login.html → 200;
    https://phone-server-p.tail3d28bc.ts.net:8443/ → 302 (valid Let's Encrypt cert, verify 0)
  - live: TCP 3000 closed; http://127.0.0.1:3000/ → 000; http://10.113.28.166:3000/ → 000
  - live API: 567 queries, 55 blocked, avg processing 0.29 ms, upstream Cloudflare 298 answers —
    filtering works
  - code: app/src/main/assets/apps.json:448 writes tls.enabled: false / address 0.0.0.0:3000, but the
    TLS setup path turns tls on (port_https 8443), and the catalog keeps "port": 3000
  - code: dashboard.html:2405 appUrl() builds http://host:port; AppsActivity.kt:226 opens
    http://127.0.0.1:<port>; neither can express https or a second port
  - network: the phone moved to 10.113.28.166 (tailnet 100.109.146.1); 192.168.1.5 no longer answers
Rejected hypotheses:
  - AdGuard crashed/stopped: process alive, supervisor restarts=0, DNS answering
  - blocklists failed: both filters enabled and up to date, 204 147 + 6 540 rules
  - TLS broken: valid cert chain for the tailnet name, DoT handshake returns 0
  - DNS not used: query log and stats show live traffic
Root cause:       the catalog's open URL is a plain http port that stopped matching the service when
                  TLS moved the admin UI to 8443; the product has no way to declare scheme/port per
                  module, and the phone's LAN address also changed, so old links are doubly stale
Contributing:     certificate is valid for the tailnet name only; app WebView has no auth handling
                  (FINDING-001), so even the right URL still meets a login prompt
Confidence:       CONFIRMED (live + code)
Reproduction:     open http://<phone>:3000 (refused); open https://<tailnet-name>:8443 (works)
Fix (planned):    (a) module metadata for the real open URL (scheme, port, optional host) with
                  AdGuard = https 8443; (b) appUrl()/AppsActivity use it and fall back to today's
                  rule; (c) Connection details show the TLS host name and the working URL;
                  (d) dashboard + JVM tests
Workaround:       open https://phone-server-p.tail3d28bc.ts.net:8443 (verified 302 → login)
Release target:   1.0.47
```

### IR-004 — "AdGuard no longer shows device names" (`127.72.53.126` instead of the name)

```
Component:        AdGuardClients (naming sync) + AdGuardEndpointCore + patched tailscaled
Affected version: phone 1.0.45, AdGuard Home v0.107.77 (TLS on)
First observed:   maintainer report 14 Dec 2026: «كان سابقا يعمل و يجلب الاسماء الان اصبح لا يعمل»;
                  «العنوان من tailscale هو 100.72.53.126 وليس 127.72.53.126»
Severity/Impact:  P1 — the query log and "top clients" cannot be read per device; DNS keeps working
Observed:         top clients for 24 h: 127.72.53.126 and 127.109.146.1, with no device names
Expected:         each tailnet/LAN device appears by name; the loopback address is only its key
Evidence:
  - live: GET https://127.0.0.1:8443/control/clients → {"clients":null,...} — zero persistent clients
  - live: TCP 3000 closed; the old sync URL http://127.0.0.1:3000 fails for every control call
  - live: the numbers map exactly: 100.72.53.126 → 127.72.53.126, 100.109.146.1 → 127.109.146.1
  - code: native/patches/tailscale-local-port-map.patch `homedroidClientLoopback` dials the local
    listener from 127.<b1>.<b2>.<b3> for a client at 100.<b1>.<b2>.<b3>, because Android cannot
    bind 100.64/10 as a source address; the mapping is deliberate and the name is the label
  - code: AdGuardClients had WEB_PORT = 3000 and built http://127.0.0.1:3000 for list/add/update;
    after tls.enabled the API answers only on https://…:8443
  - code: the failure was swallowed by best-effort runCatching and the job line did not name the
    endpoint, so "no names" looked like "no devices"
Rejected hypotheses:
  - wrong Tailscale address: 100.72.53.126 is the real tailnet id; 127.72.53.126 is its loopback key
  - AdGuard dropped its clients: the list is empty because registration never succeeded
  - DNS not attributed: per-client loopback works (two devices get two different addresses)
Root cause:       the naming sync called a plain-http port that stopped existing when TLS was enabled;
                  with registration dead, only the raw loopback key remained visible
Confidence:       CONFIRMED (live + code)
Reproduction:     with TLS on, run the sync against http://127.0.0.1:3000 → refused;
                  GET /control/clients over https :8443 → clients:null
Fix (written):    AdGuardEndpointCore reads AdGuardHome.yaml (http.address, tls.enabled,
                  tls.port_https, tls.server_name); sync/publish use https:8443 when TLS is on and
                  verify the certificate against the configured tailnet name (verification is never
                  disabled); the job line reports the endpoint and add/update/failure counts;
                  AdGuardEndpointCoreTest covers plain, TLS, custom port, quoted name, half-written
                  config and comments
Deferred test:    install 1.0.47, wait for the 15-minute sync (or restart the server), then confirm
                  /control/clients lists the tailnet devices and the query log shows their names
Release target:   1.0.47
```

### IR-005 — Clearing the Tailscale auth key stranded the vivo phone off the tailnet

```
Component:        Android Settings -> Tailscale sheet (SettingsActivity.editTailscale) + Tailscale.apply()
Affected version: phone 1.0.46 on the vivo V2109 cluster member (embedded node phone-server-s)
First observed:   14 Dec 2026, owner away from home; roadmap record pushed 10:09:53Z
Severity/Impact:  P0 — the phone lost every remote path: cluster :8801, embedded tailnet node and
                  the official Tailscale app node were all unreachable; no DDNS, no subnet route
Observed:         the native auth-key field was saved empty; the embedded node left Running for
                  interactive login and never came back on its own
Expected:         an empty secret field means "keep the saved key"; only an explicit, confirmed
                  clear action may forget it, and losing remote access must self-revert
Evidence:
  - code: SettingsActivity.kt:441 — `cfg.tailscaleAuthKey = key.value.trim()` runs unconditionally,
    so a blank field overwrites the saved key with ""
  - code: Tailscale.kt:69-71 — an empty key deletes `tailscale_authkey` and the args always include
    `up --reset`; without a key the command starts an interactive login
  - code: Dashboard.kt:1561-1563 — the dashboard already keeps an empty key and only clears on
    `clearAuthKey: true`, proving the safe semantics exist on one surface only
  - live: the embedded node `phone-server-s` disappeared from the tailnet; LAN dashboard stayed up
Root cause:       CONFIRMED — two surfaces disagree on what an empty secret means, and the native
                  one applies it with `--reset`. There is no watchdog that restores the last working
                  network config when the new one cuts the only remote path.
Confidence:       HIGH (code path reproduced by inspection; the incident sequence was reported live)
Status:           OPEN — fix planned for 1.0.48
Reproduction:     save the Settings Tailscale sheet with the auth-key field blank while the node is
                  Running; the node drops to interactive login
Fix (planned):    (a) empty = unchanged in native settings and MCP, with an explicit clear action
                  and double confirmation; (b) use `tailscale set` for hostname/routes/tags while
                  Running and reserve `up --reset` for explicit re-login/logout; (c) dead-man
                  rollback: snapshot, apply, auto-revert after 90 s without a confirmed connection
                  (BootWatchdog alarm pattern); (d) extract the decision into a JVM-tested core
Deferred test:    blank the field on the phone and confirm the saved key survives; change the
                  hostname while Running and confirm `tailscale set`, not `--reset`
Release target:   1.0.48
```

### IR-006 — Build red after the 14 December roadmap revision (stale resume index)

```
Component:        repository tooling: tools/handoff.mjs, docs/status.json, tests/handoff.test.cjs
Affected version: my-main at 0e91bce..46621b7 (phone 1.0.47 unchanged)
First observed:   14 Dec 2026 10:51Z (Build #104); notifications at 10:56, 11:09, 11:13, 11:21, 11:25
Severity/Impact:  P1 (CI) — every docs push failed the only guard that keeps the resume index honest;
                  no APK or product code was affected
Observed:         Build #104-#108 and #110 red in "Dashboard and helper tests"; apk and secrets green
Expected:         the committed index equals the generator output for the same tree
Evidence:
  - live: runs 49269392857, 49271424709, 49271844702, 49273637391, 49274345485, 49274969929
  - live: every failure is "not ok 155 - the generator and the index agree"
  - code: tests/handoff.test.cjs:73 runs tools/handoff.mjs and deep-compares roadmap/notes/missions
  - live: 0e91bce (10:51) added a roadmap section without regenerating docs/status.json; the same
    pattern repeated in 3744e9a, ec05cd1, effc3cb, ea0073e, ed08e55, 63cedf0, 022720d, 46621b7
Root cause:       CONFIRMED — docs-only commits changed docs/ROADMAP.md without running the
                  generator; the guard is correct and caught real drift (19 open items indexed vs
                  68 in the tree)
Confidence:       CONFIRMED (live runs + code + local regeneration)
Status:           FIXED — 2834f65 regenerates docs/status.json at 46621b7; local handoff tests 6/6;
                  Build #113 passed "Dashboard and helper tests"
Reproduction:     edit ROADMAP.md and push without `node tools/handoff.mjs`; Build fails
Fix:              regenerated the index and cancelled the doomed #112 run so it would not add another
                  failure notification. The next docs commit must regenerate the index in the same
                  change; the guard stays as-is.
Deferred test:    watch the next docs-only push and confirm its Build is green
Release target:   repository tooling (no app release)
```

### IR-007 — Verify Phase 2 red on Dependabot PRs (APK glob misses the flavor directories)

```
Component:        CI: .github/workflows/verify-phase2.yml, .github/workflows/build.yml
Affected version: my-main at de7cb1d (phone 1.0.47 unchanged)
First observed:   14 Dec 2026 12:15Z (PR #7 head cc41e51, job 151630576357, run 49283062586; same on PR #4)
Severity/Impact:  P1 (CI) — the unsigned-release guard could never pass; only PRs touching
                  version.properties / app/build.gradle.kts / verify-phase2.yml trigger it
                  (#7 setup-java, #4 org.json), which is why it surfaced only now
Observed:         verify fails with "FAIL: unexpected" right after BUILD SUCCESSFUL; the log shows
                  `ls: cannot access 'app/build/outputs/apk/release/*.apk'` then apksigner
                  FileNotFoundException on the empty path
Expected:         apksigner verify on the unsigned release APK reports "DOES NOT VERIFY"
Evidence:
  - live: run 49283062586 job 151630576357 (PR #7) ends in FAIL: unexpected
  - code: app/build.gradle.kts productFlavors lite/full + abi splits, so outputs land in
    app/build/outputs/apk/<flavor>/release/ (release.yml:89 already documents and searches the tree)
  - code: verify-phase2.yml used the flat apk/release/ glob and build.yml uploaded the same flat
    path, so the phone-server-apks artifact was silently empty
Root cause:       CONFIRMED — stale flat path from before the flavor split; the APK was built fine,
                  the workflows just looked in the wrong directory
Confidence:       CONFIRMED (job log + build config + release.yml comment)
Status:           FIXED — needs CI check: this commit makes verify-phase2 search the whole
                  app/build/outputs/apk tree and fail loudly when no APK exists, and makes
                  build.yml glob the tree with if-no-files-found: error; re-run update-branch on
                  #7/#4 and confirm verify goes green
Reproduction:     open a PR that touches app/build.gradle.kts; verify fails with FAIL: unexpected
Fix:              verify-phase2.yml: find app/build/outputs/apk -name 'app-*-release.apk' plus an
                  empty-result guard, output-metadata.json under */release/; build.yml: path
                  app/build/outputs/apk/**/app-*-release.apk + if-no-files-found: error.
                  Step logic exercised locally (found and empty cases)
Deferred test:    verify green on #7 and #4 after update-branch; apk artifact non-empty on my-main
Release target:   repository tooling (no app release)
```

## Coverage matrix (requirement → task → test → evidence)

| Requirement | Mission | Tasks | Tests | State |
|---|---|---|---|---|
| Prove every reported fault's root cause | 001 | 001-10…18 | IR-001…IR-004 records | PARTIAL |
| No service disturbance during audit | 001/003/004 | all | runtime status in this ledger | ACCEPTED |
| Governance: skills/tools/agents/evidence | 002 | 002-01…05 | this ledger + charters | ACCEPTED |
| Roadmap carries every requirement with a marker | 002 | 002-04 | `tests/roadmap.test.cjs` | ACCEPTED |
| Machine-readable resume index | 002 | 002-04 | `tests/handoff.test.cjs`, `tools/handoff.mjs` | ACCEPTED |
| Domain/HTTPS/proxy programme | 003 | 003-01…14 | isolated proxy tests | PENDING |
| Security audit + hardening | 004 | 004-01…15 | findings + regression tests | PARTIAL |

## Deferred device tests

1. OpenCode from the phone: read **Connection details**, open the page, confirm it stays (IR-001).
2. After a module update (not a clear-data), confirm the password and sessions survive (IR-002).
3. AdGuard names: after installing 1.0.47, wait for the 15-minute sync or open AdGuard → Clients, confirm every device has its name and the query log shows names, not 127.x (IR-004).
4. Cluster Lite mode, HA rollback/witness — from earlier releases, still pending.
5. Read `/var/lib/opencode` before/after a real update to capture what the updater deletes.

## Blockers (real, not excuses)

- No screen capture or logcat from this environment; the phone's app data dir
  (`/data/data/dev.phoneserver`) is not visible from the proot shell the MCP runs.
- The dashboard password is keystore-encrypted, so an agent cannot log into :8800 to drive the UI
  unaided; module pages need the module password, which is on the phone.
- `app_usage` is 24 h and coarse; it cannot prove a single tab opening/closing.
- `get_config` ignores its `section` argument; `list_deployments` returns `[]` — both noted for
  MISSION-001 TASK-001-20.

## Runtime status (recorded, not assumed)

| Check | Result | When |
|---|---|---|
| services | adguard, opencode, sshd, tailscaled — all `running`, `restarts: 0` | 14 Dec 07:18Z |
| OpenCode | `:4096` healthy `1.19.6`; data dir intact; password restored to its pre-audit value | 14 Dec 07:43Z |
| phone | CPH2585, Android 14, 1.0.45, battery ~96 %, thermal normal | 14 Dec 07:36Z |
| MCP | LAN `http://192.168.1.5:8800/mcp` and Tailscale `https://phone-server-p.tail3d28bc.ts.net/mcp` both answer `initialize`; a client-side stdio bridge (LAN first, automatic Tailscale fallback, re-probing LAN every 60 s, bearer token in a 0600 file) is staged at `~/.config/opencode/mcp/phone-server-bridge.mjs` and registered in `opencode.json`; it takes effect at the next natural engine start — the running engine was not restarted | 14 Dec 07:36Z / bridge tested 07:56Z |

## Final report shape (use for every mission milestone)

`Runtime status` · `OpenCode status` · `Findings and incidents with confidence` · `Code fixes (branch,
files, tests)` · `Tests actually run (pass/fail)` · `Not tested / deferred, with steps` ·
`Release readiness` · `Next task`.
