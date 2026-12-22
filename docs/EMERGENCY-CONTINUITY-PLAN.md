# Phone Server — emergency and continuity plan

Scope: the Phone Server app on the Android phone, its dashboard, modules and cluster.
The orchestration-plane plan is in GAPGS `docs/governance/EMERGENCY-CONTINUITY-MASTER.md`;
NEXUS POS has its own separate plan and is never mixed in here.

## 1. Recovery targets
| Asset | RPO | RTO |
|---|---|---|
| App settings / databases | last backup or export | 30 min |
| Module data (per app folder) | last backup | 1 h |
| Dashboard configuration | last export | 10 min |
| Release artifacts | immutable on GitHub | 15 min |
| Phone availability | n/a | owner-only (physical) |

## 2. Scenarios
| # | Event | Detect | Action | Recovery |
|---|---|---|---|---|
| 1 | Phone unreachable | dashboard/API timeout | do not loop restarts | owner: check network/power; reboot the phone; the server starts on boot |
| 2 | App crash loop | Build/daemon log backoff | read the log tail first | disable the crashing module, reinstall from a signed update, restore backup |
| 3 | OpenCode config-error | AI → OpenCode card | verify the live catalog (`/provider` then `/api/provider`); never trust models.dev | repair the default from live models, restart |
| 4 | Corrupt SQLite database | integrity check error | stop writes | restore the previous DB file from backup; run `PRAGMA integrity_check` |
| 5 | Lost dashboard password | 401 on every request | n/a | owner: reset via app data/backup path; no secret is echoed |
| 6 | Failed update | module update error | keep the old version | reinstall the last signed APK; updates never delete data |
| 7 | Battery drain | power profile / battery stats | check wake locks | switch profile, stop the runaway module, keep the power status truthful |
| 8 | Cluster split / peer offline | devices page shows offline | no destructive action | re-pair or wait for reconnect; each node keeps its own data |
| 9 | Secret leak suspicion | audit log | revoke the token/credential | rotate in the vault, never paste it in a project file |
| 10 | Storage full | write errors | stop downloads/jobs | delete models/logs/old releases, keep databases |
| 11 | Wrong release / bad push | remote head mismatch | stop | publish a revert commit on `my-main`; never rewrite `main` |
| 12 | CI red | Actions failure | fix red first (RULE-026) | log → root cause → fix → guard → green build |

## 3. Emergency entry points in the product
- The in-app emergency/recovery screen (Settings) and `/api/emergency` status.
- Safe mode and the recovery snapshot exposed by the app.
- Dashboard Diagnostics page, module logs, and the Connection details for each service.
- Backups: app backup, module data backups and the dashboard export.

## 4. Rules
- Never stop, restart or reinstall a running service as a "diagnostic".
- Never run fault injection against the live phone.
- Never modify `main`; releases only from a fully green Build with 14 assets + `SHA256SUMS`.
- Record every real failure in `docs/NOTES.md` and, if it classed with an earlier one, in
  `SOL-###` with a permanent guard.
