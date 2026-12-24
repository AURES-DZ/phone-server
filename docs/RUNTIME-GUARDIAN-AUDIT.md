# Runtime Guardian — P0 audit (REQ-20261223-083)

Full directive: `docs/governance/requests/REQ-20261223-083-runtime-guardian.md` (GAPGS).
This is the P0 deliverable: what exists, gaps, risks — mapped to real files.
No behaviour changed in this phase.

## What exists today (verified in code)

| Piece | File | State |
|---|---|---|
| Boot receiver (BOOT_COMPLETED + LOCKED_BOOT_COMPLETED) | `BootReceiver.kt`, manifest:205 | REAL — starts ServerService when autostart on |
| Boot watchdog alarm re-arm | `BootWatchdog.kt`, `BootCore.kt` | REAL — one-shot alarm re-armed every start; OEM kill still disarms it |
| Supervisor + crash-loop breaker | `Supervisor.kt`, `SupervisorCore.kt` | REAL — per-daemon restart caps |
| Tailscale dead-man rescue | `DeadManCore.kt` + remote-access resilience (IR-005) | REAL — LKG snapshot, 90 s rollback |
| Wake listener (signed UDP :8899) | `WakeListenerService.kt`, `WakeProtocolCore.kt`, `WakePathsCore.kt` | REAL — multi-path wake, replay guard |
| Wake targets (MAC/SMS per phone) | `WakeTargets.kt`, `/api/wake/targets` | REAL — validated, removed with member |
| Keep-alive / battery policy | `ServerPower`, `Power.kt`, `docs/BATTERY.md` | REAL — locks only while charging/job/Ultimate |
| Cluster liveness | `Cluster.presenceTick`, `ClusterNotifyCore` | REAL — offline/online alerts |
| Session guardian (GAPGS host side) | `scripts/session_guardian.py --loop 60` (host, not in repo) | PARTIAL — died with a host restart 24 Dec; manually restarted. Lives outside the phone: Android cannot host it (see Gaps) |

## Gaps (P1–P10 inputs)

1. **No single guardian view.** Boot, watchdog, supervisor, dead-man and wake
   state are scattered across endpoints; the dashboard has no one
   "will it come back?" surface. → P1: one `/api/guardian/status` projection.
2. **Force-stop is absolute** (by design — never defeated): after a force-stop
   nothing wakes the phone until the user opens the app. The UI must say so
   plainly wherever wake is offered. → P2 copy + status field.
3. **Watchdog alarm is one-shot**: an OEM kill between starts disarms it until
   the next app open. → P3: periodic re-arm audit line in the guardian status.
4. **Wake listener bind/auth audit**: protocol exists (signed, replay-guarded,
   rate-limited); the P4 gate re-verifies bind address + token handling and
   redacted logs before any new exposure.
5. **Host session guardian ≠ phone guardian**: `session_guardian.py` watches
   GAPGS sessions on the host; it died with the host restart because nothing
   starts it at boot (cron unavailable in that environment). Phone-side
   equivalent is BootReceiver+BootWatchdog above. → P5: document the exact
   limitation + a boot-time start where the host permits; never claim the
   phone can run the host script.
6. **No evidence loop**: wake scenarios are code-tested but device-verified
   only partially (see MISSION-001 device checks). → P6–P10 verification
   ladder with NOT VERIFIED where unrun.

## Hard rules honoured by every phase

Never defeat Android Force Stop; no hidden persistence; explicit user shutdown
wins; wake listener stays authenticated, replay-protected, rate-limited and
explicitly bound; logs redacted; a scenario without recorded evidence stays
NOT VERIFIED.

## Phase map (summary; roadmap section is canonical)

P0 audit (this doc) → P1 landed: GET /api/phone/guardian (server/supervisor/wake listener, wakeAfterForceStop=false) → P2 honest copy/force-stop states →
P3 watchdog re-arm audit → P4 wake-listener security re-verification →
P5 boot integration incl. host-guardian limitation → P6–P8 device scenarios →
P9 dashboard guardian surface → P10 release gate evidence.

## RG-P4 verdict (24 December 2026)

Re-verified in code (`WakeListenerService.handle`, `WakeProtocolCore`):
source scope (configured LAN networks + CGNAT 100.64/10) is checked **before**
any signature work; packets are capped at 8,192 bytes; accepted wakes need a
valid peer signature, a fresh expiry (60 s) and an unseen nonce (replay cache
with expiry pruning); audits carry only the result and a truncated sender
fingerprint — never packet bytes. One gap found and closed: accepted wakes had
no rate limit, so a paired peer could flood start+ack cycles; `wakeAllowed`
now enforces a 5 s cooldown (pure decision, `WakeRateLimitTest` +
`tests/wake-security.test.cjs`). The socket binds the wildcard port, which is
safe only because the scope check runs first — recorded honestly, not hidden.

## RG-P5 verdict (24 December 2026)

Boot/update integration already exists end-to-end and needed no new code:
`BootReceiver` is direct-boot aware; on LOCKED_BOOT_COMPLETED it only
schedules the watchdog (never reads credential-encrypted Config); on unlock
it starts the server when autostart is on; on MY_PACKAGE_REPLACED it resumes
only when the updater armed `resumeAfterUpdate` (set before install, consumed
once by the receiver). `tests/guardian-boot.test.cjs` pins the manifest
receiver, the locked-storage deferral and the resume lifecycle.

Host-side limitation (exact): the GAPGS `scripts/session_guardian.py --loop 60`
is a host process, not phone code. It died with the 24 Dec host restart
because that environment cannot start it from cron; it was restarted manually.
Android cannot host it, and this repo must not pretend otherwise — the phone
equivalent is BootReceiver + BootWatchdog above. Starting the host guardian at
host boot is a GAPGS host decision (P5 follow-up outside phone-work).
