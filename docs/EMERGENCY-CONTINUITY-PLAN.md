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

## 5. Resume sources — reconciled 26 December 2026 (REQ-20261223-155)

Resume from disk alone; no chat memory, no local builds/tests (RULE-031 CI-only):

- **git**: `git -C phone-work status --short` (must be clean), `git log --oneline -8`,
  `git rev-parse HEAD^{tree}`; branch is `my-main` only (never `main`, never force-push).
- **Remote proof**: GitHub API `GET /repos/AURES-DZ/phone-server/git/ref/heads/my-main`,
  then the commit/tree and `actions/workflows/build.yml/runs?branch=my-main` for the CI
  verdict (token only from `~/.gapgs/vault/github_token`, never echoed).
- **docs/HANDOFF.md**: narrative handoff, last updated 14 December 2026; treat it as
  historical context. The generated `docs/status.json` (run `node tools/handoff.mjs` only
  when regenerating docs; CI is the test verdict) is the current machine index.
- **docs/ROADMAP.md + docs/status.json**: roadmap counts, done/partial/open items and
  release/version state (`roadmap-count --check` is enforced by CI/preflight).
- **docs/NOTES.md**: fault ledger and device-check queue; open entries stay visible until
  fixed and device-verified.
- **docs/MISSIONS.md + docs/EXECUTION-MASTER-LEDGER.md**: mission charters and current
  checkpoint; `docs/AGENT-PROMPT.md` holds permissions/repo map.
- **GAPGS `docs/governance/ROADMAP_REBUILD.md`**: rebuild execution order (P0/P1/P2),
  current track/queue and acceptance gates.

## 6. Resume drill — 26 December 2026 (disk-only evidence)

- **Method**: fresh shell/agent resumed with no prior session memory; read repository files
  and GitHub API only; no local build/test/compile was executed (RULE-031).
- **Local state**: `git status --short` clean; HEAD `f67f208d4d643f6906332bc97ab44877840693a1`
  (RG-P9 guardian card), tree `b8080d20b0f1214799ab1227f11222645c04040a`.
- **Remote tip**: `my-main` = `8fdfa74bd098b50a5c3e5b559503c856eef5c563`, remote tree
  `b8080d20b0f1214799ab1227f11222645c04040a` — tree-equivalent to local HEAD (helper push
  squash hashes differ, trees match).
- **CI verdicts re-verified via API**: RG-P9 run `51944356777` **success**; AURORA-08
  `51942336062` **success**; AURORA-07 `51941995957` **success**; AURORA-06 `51939310005`
  **success**; AURORA-05 `51938862785` **success**; Phase 5 docs `51935793078` **success**;
  Phase 4/5 `51934361731` **success**; Phase 3 `51933902017` **success**; Phase 2
  `51932658140` **success**; Phase 1 `51930140690` **success**.
- **State derived from disk**: `docs/status.json` version `1.1.0`; roadmap 161 done /
  130 in progress / 74 open; release v1.1.0 published; `main` remains unsynced (recorded
  deviation, never modified here).
- **Blocked / NOT VERIFIED**: device-only and Chromium/Playwright acceptance — no Chromium
  browser binary, `require('playwright')` absent, adb absent, emulator/java not found, no
  device/JDK/Android SDK in the sandbox.
- **Limitations**: `docs/HANDOFF.md` content predates the 1.1.0 release and remains
  historical; status/roadmap/NOTES + git log + GitHub API are authoritative. Device-only
  checks stay BLOCKED until an owner device window exists.
