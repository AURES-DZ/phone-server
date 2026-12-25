# Timed stop — existing-service audit (REQ-20261223-120)

Owner correction: the timed-stop service already exists but is incomplete and does not work —
this audit maps every existing piece (file:line) before completing it as **one** service built
from those pieces, with no parallel scheduler. No duplicate clock or executor is introduced.

## What exists today (verified in code on 25 December 2026)

| Piece | File:line | State |
|---|---|---|
| Clock tick for scheduled AI work (30 s) | `Routines.kt:44` (`scheduleWithFixedDelay(::tick, 30, 30, SECONDS)`) | REAL — routines only (briefs/summaries), has no stop action |
| Schedule rule (daily / weekdays / interval) | `RoutinesCore.kt:16-25` (`Schedule.next`) | REAL — pure and JVM-tested; not wired to any stop |
| Missed-run guard (skip runs missed by hours) | `Routines.kt:79` | REAL — pattern to reuse for missed one-shot stops |
| Boot watchdog JobScheduler + AlarmManager | `BootWatchdog.kt:16-67` (`setAndAllowWhileIdle`), `BootCore.kt:23` (`WATCHDOG_JOB_ID`) | REAL — restarts the server; does not stop it |
| Boot receiver re-arm | `BootReceiver.kt:9-35` (`BootWatchdog.schedule(ctx)`) | REAL — extends to re-arm timed stop |
| Canonical server stop | `ServerService.kt:128-130` (`ServerService.stop(ctx)` → `ctx.stopService`) | REAL — the only sanctioned stop path; **not reachable from any timer or UI schedule** |
| Canonical restart route | `DashboardModuleRoutes.kt:1064-1069` (audits `server.restart`, calls `ServerService.restart(ctx)`) | REAL — pattern for audit + canonical call |
| Restart control card | `app/src/main/assets/dashboard.html:885-890` (`serverRestartCard`) | REAL — UI pattern to extend for timed stop |
| Dashboard stop | `Dashboard.kt:158-184` | REAL — subsystem shutdown on service destroy |
| Backup schedule rule | `BackupScheduleCore.kt:26-27` (`due(lastRunAt, now, intervalHours, enabled)`) | REAL — pure pattern for `due`-style checks |
| Settings persistence section | `DashboardSettingsRoutes.kt:242-258` (`saveBackupSection`, real) vs `:224-232, :280-311` (`modules`, `deployments`, `notification`, `omniroute`, `autoUpdate`, `custom` — `// placeholder`, no-op `Response.ok()`) | **BROKEN** — timed stop had no persisted section at all; several neighbouring sections silently discard saves |
| Settings load/save (`/api/settings`) | `DashboardSettingsRoutes.kt:14-31` (`settings()`), `:33-111` (`saveSettings`), `:113-141` (`allSettings`), `:143-164` (`saveSection`) | REAL for legacy keys — extends with a real `timedStop` block |
| Exact-alarm capability check | `PhoneControl.kt:277-287` (`canScheduleExactAlarms` reflection), `:322-330` (`ACTION_REQUEST_SCHEDULE_EXACT_ALARM`) | REAL — reuse; manifest has no `SCHEDULE_EXACT_ALARM` (fallback must be inexact, never crash) |
| Alarm receiver precedent | `Tailscale.kt:503-528` (`scheduleDeadManAlarm`), `:602` (`TailscaleDeadManReceiver`), manifest `:233-237` | REAL — receiver + explicit intent pattern |
| Manifest receivers | `app/src/main/AndroidManifest.xml:200-265` | REAL — no timed-stop receiver declared |
| Dashboard mock parity | `tests/dashboard-mock/server.cjs:200` (`saveSettings`), `tests/dashboard-mock/fixtures.cjs:412` (`settings()`) | REAL — must mirror the new `timedStop` payload |

## Why it did not work

1. No persisted plan: there were no `timed_stop_*` prefs, no settings section, and `allSettings()`
   never reported any schedule.
2. No executor: the 30 s `Routines` tick only runs AI routines; `BootWatchdog` and the
   `Tailscale` dead-man alarm only restore/protect the server. Nothing ever called
   `ServerService.stop(ctx)` on a timer.
3. No audit or auto-resume: the only stop control was the app/notification path; there was no
   audit event before stopping and no optional restart.

## Completion plan (same change)

- **ONE pure planner** `TimedStopCore.kt`: modes `daily` (local `HH:mm`), `countdown`
  (1–1440 min), `once` (absolute future instant); optional auto-resume 0–1440 min; default
  OFF; explicit timezone (`ZoneId`); `build`, `nextAfter`, `decide` (fire / missed / not due,
  3 h grace matching `Routines.kt:79`), `runDue` (audit → stop order, resume offset).
- **ONE Android executor** `TimedStop.kt` + `TimedStopReceiver`: persists the plan in `Config`
  (`timed_stop_*`, enqueued with `apply()` like `Config.kt:155-181`), arms one `AlarmManager`
  alarm (`setExactAndAllowWhileIdle` when `canScheduleExactAlarms` is true, else
  `setAndAllowWhileIdle` like `BootWatchdog.kt:53-67`, never throwing), re-arms from
  `BootReceiver` and `ServerService.onCreate` (existing service — no new service), audits
  `server.timed_stop.fire` via `Mcp.auditEvent` + `Jobs.line`, then calls the canonical
  `ServerService.stop(ctx)`; optional auto-resume alarm calls `ServerService.start(ctx)`;
  daily plans roll to the next day, missed one-shots are skipped and logged.
- **Real persisted settings** (`timedStop` inside `/api/settings` + `allSettings`), enable
  requires explicit `confirm: true`, validation errors are 400s, cancel disarms both alarms.
- **Dashboard card** next to `serverRestartCard`, i18n en/ar/pt-BR, mock parity, JVM +
  Node tests including an in-process fake-clock fire-path test.
- **Honest limits**: Android Doze may delay inexact alarms; on-device fire timing is
  **NOT VERIFIED** in this sandbox (no Android runtime) and is reported as such.
