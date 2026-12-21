# DASHBOARD REFACTOR — REQ-20261221-012 · Phase DASH-R1: study & target design (docs only)

> **Mapped skills (CAPABILITY_POLICY, COMPLEX_PLANNING / Command):** `spec-driven-development` (target contracts + acceptance), `planning-and-task-breakdown` (DASH-R2..R4), `code-review-and-quality` (route/duplication audit), `api-and-interface-design` (route table + error/auth contracts), `documentation-and-adrs` (this study), `context-engineering` (resume from disk).
> **Mission:** `REQ-20261221-012` — Dashboard.kt has heavy duplication and inaccuracy; the owner wants a radical, studied refactor into a requirement-complete dashboard with more control ("big plan studied then executed").
> **Base:** `my-main` @ `7d802ee15cb8` (`feat(ui): finish UI0-D live cluster fields…`). **Sandbox HEAD:** `93d9066` (same message, different hash); the tree matches the base for `Dashboard.kt` **except** the shared working tree carries **+45 uncommitted sibling lines** (UI0-D WIP), so the owner-cited **3,983 lines** is the working-tree file while the committed base is **3,938 lines**. Line references below are the **base** (`7d802ee`); working-tree lines after the UI0-D insert shift by +45.
> **Measured:** Kotlin project total **65,622 lines**; `Dashboard.kt` **3,938 lines = 6.0 %** of the Kotlin source. Docs only; no code changed.

---

## 0. Executive summary

`Dashboard.kt` is a 3.9k-line god object: it constructs ~30 subsystems, serves static assets, authenticates, dispatches ~200 API branches through one 600-line `when`, builds every JSON aggregate (`status`, `overview`, `modules`, `diagnostics`, settings, hibernation, backup, cluster, HA rollout), and embeds seven inline sub-routers (`clusterRoute`, `cameraRoute`, `vaultRoute`, `tailscaleRoute`, `emergencyRoute`, `adguardHandle`, `dnsForward`). The refactor target is a thin server core (assembly + auth gate + one declarative router) with domain route modules and shared helpers, keeping every path and response contract byte-compatible in R2 and only then removing the duplicated builders in R3.

**Headline numbers**

| Metric | Value |
|---|---|
| `Dashboard.kt` lines (base / working tree) | 3,938 / 3,983 |
| `fun` definitions | 134 |
| Branches in `route()` `when` | **149** |
| Inline sub-router branches (cluster 16, camera 9, vault 6, tailscale 10, emergency 8, adguard 4, dns-forward 4) | **57** |
| `seg == listOf(...)` conditions | 142 |
| `seg.size == …` conditions | 20 |
| `seg.firstOrNull()` delegation checks | 23 |
| `r.json()` parse sites | 66 |
| `Response.error(...)` | 184 |
| `Response.json(...)` / `Response.ok()` | 151 / 47 |
| `JSONObject()` constructions / `.put(...)` calls | 180 / 701 |
| `synchronized(auth)` blocks | 19 |
| `runCatching` / `try` / `catch (e:` | 49 / 21 / 11 |
| `optString(` / `getString(` / `optInt(` | 99 / 17 / 21 |
| Largest functions (base lines) | `route()` 600 · `buildModules()` 130 · `moduleAction()` 116 · `diagnosticsJson()` 97 · `cameraRoute()` 80 · `wakeSleepingNow()` 76 · `protectedServiceAction()` 68 · `clusterRoute()` 64 · `allSettings()` 58 · `handle()` 57 |

---

## 1. Full route inventory

### 1.1 Pre-router gate — `handle()` (lines 236–292)

Every socket request passes these checks in order; each is a place where auth or response shape can diverge:

| Line | Check | Outcome | Auth |
|---|---|---|---|
| 241 | non-GET | `invalidateAggregates()` | — |
| 243 | `!firewall.allows(r)` | `403 {"error"}` | firewall |
| 245 | `/api/direct-share*` | `directShare.handle(r){authorized(r)}` | session (delegate) |
| 248 | `/api/shares/*` | `sharesApi.handle(r)` | own session check inside SharesApi |
| 251 | `GET /share`, `/share/app.js` | HTML/JS page | **public** (by design) |
| 254 | `GET /` or `/index.html` | dashboard page | public shell (login screen) |
| 255 | `GET /favicon.svg`, 259 `/dashboard.css` | static bytes, 1-day cache | public |
| 265 | `GET /dashboard-i18n.js` | JS with ETag/gzip | public |
| 266 | `GET /vendor/*` | `vendor()` | public |
| 267 | `GET /guides/*`, 268 `/module-icons/*` | `pngAsset()` | public |
| 271 | `/desktop/v1/*` | `DesktopLink.handle` | own token |
| 273 | `/mcp*` | `mcp.handle` | MCP token |
| 275 | `/hooks/*` | `deployApi.hook` | deploy token/signature |
| 278 | `POST /api/alerts` | `alerts.ingest` | per-source HMAC |
| 280 | non-`/api/` paths | `404 {"error":"not found"}` | — |
| 281 | `AuthSecurity.browserAllowed(...)` | `403 "Use the dashboard from its own address"` | browser-shape |
| 284 | `POST /api/login` | `login()` | password + rate limit |
| 285 | `authorized(r)` | `401/429` or continue | **session/bearer gate** |
| 287 | `/api/nodes/<id>/…` | `cluster.proxy(…){sessionValid(r)}` | session forwarded |
| 288 | `/api/cluster/…` | `clusterRoute()` | session (peer-restricted inside) |
| 289 | everything else | `route()` | session already proven |

### 1.2 `route()` branches (line 780, `when` at 791, 149 branches)

Auth column: **S** = session/bearer proven in `handle()`; **S/P** = session, with peer-only sub-rules; **I** = also reachable in-process (MCP dispatch / cluster peer, flagged `r.internal`, no socket session). Response column: J = `JSONObject`, JE = JSON+ETag, BE = bytes+ETag, T = text, F = file/stream, R = redirect.

#### Core status, settings, modules, backup, updates

| Line | Method | Path | Handler | Auth | Resp |
|---|---|---|---|---|---|
| 833 | GET | `/api/status` | `cachedStatusBytes()` (3 s cache) | S/I | BE |
| 835 | GET | `/api/metrics` | `prometheusMetrics()` | S | T |
| 837 | GET | `/api/overview` | `cachedOverviewBytes()` (status+modules+deploys+services, 3 s) | S/I | BE |
| 838/839 | GET/POST | `/api/settings` | `settings()` / `saveSettings()` | S | JE/J |
| 840/841 | GET/POST | `/api/settings/all` · `/api/settings/section` | `allSettings()` / `saveSection()` | S | JE/J |
| 842 | GET | `/api/modules` | `modules()` (+ optional async `?check=1`) | S/I | J |
| 846/847 | POST | `/api/modules/check-updates` · `/api/modules/update-all` | `checkModuleUpdates()` / `updateAllModules()` | S | J |
| 850–859 | GET/POST | `/api/backup`, `/backup/prepare`, `/backup/status`, `/backup/file`, `/backup/save`, `/backup/restore`, `/backup/sql-import` | backup job + stream | S | J/F |
| 1213–1218 | GET/POST/DELETE | `/api/job`, `/api/services`, `/api/deploys`, `/api/deploys/<id>/<action>`, `/api/deploys/<id>` | `job()`, `servicesJson()`, `deploysJson()`, `deployAction()`, `deleteDeploy()` | S | J |
| 1202–1207 | GET/POST | `/api/services/<name>/{logs,restart,start,stop}` | `logs()`, `protectedServiceAction()` (protected-service guard) | S | J/F |
| 1209 | POST | `/api/server/restart` | `ServerService.restart` (no confirmation/audit) | S | J |
| 1196–1201 | GET/PUT | `/api/services-protection`, `/api/notify-policies`, `/api/hibernation` | builders/savers | S | J |
| 1222 | GET | `/api/terminal` | `Terminal.open` (ws) | S | WS |
| 1227–1244 | GET/POST | `/api/update`, `/update/install`, `/update/install/shizuku`, `/update/apply`, `/update/upload`, `/update/prefs` | `Updater.*` | S | J |
| 1219–1221 | ANY | `/api/db/**`, `/api/docs/**`, `/api/files/**` | delegated (Databases/FileBrowser) | S | J/F |
| 1225 | ANY | `/api/ssh/**` | `SshAdmin.handle` | S | J/WS |
| 1226 | ANY | `/api/tailscale/**` | `tailscaleRoute` | S | J |

#### Phone, power, device, admin

| Line | Method | Path | Handler | Auth | Resp |
|---|---|---|---|---|---|
| 860/862 | GET/POST | `/api/phone/shell` | shell status / run command | S | J |
| 866–869 | GET/POST | `/api/power`, `/power/apply`, `/power/apps`, `/phone/apps`, `/power/usage`, `/power/app` | `Power.*` | S | J |
| 870/876 | GET/POST | `/api/phone/battery` | OEM battery screens | S | J |
| 945/975 | GET/POST | `/api/phone/admin` | `PhoneAdmin.*` (lock/erase confirmations) | S | J |
| 947/957/966 | GET/POST | `/api/developer/folder`, `/developer/access` | agent workspace | S | J |
| 1008–1011 | GET/POST | `/api/shizuku`, `/shizuku/grant`, `/shizuku/open` | `ShizukuBridge.*` | S | J |
| 1014–1016 | GET | `/api/phone/overview`, `/phone/capabilities`, `/phone/device` | `PhoneControl.*` | S | J |
| 1017–1093 | POST/GET | `/api/phone/apps/{bulk,limit,open,stop,clear-cache,enable,disable,info,notifications,battery,storage,uninstall,permissions}` | `PhoneControl.*` (17 branches) | S | J |
| 1093–1104 | GET/POST | `/api/phone/permissions`, `/phone/permissions/request` | permission tour | S | J |
| 1119–1170 | POST | `/api/phone/device/{wifi,mobile-data,bluetooth,hotspot,airplane,location,brightness,auto-brightness,rotation,volume,dnd,screen-timeout,lock,screenshot}` | `PhoneControl.*` (14 branches) | S | J |
| 928/930 | GET/POST | `/api/wake-listener` | status / enable (audited) | S | J |
| 936 | POST | `/api/wake/send` | `WakeClient.send` | S | J |
| 922–926 | GET | `/api/telemetry/fingerprints`, `/telemetry/fingerprint/<id>`, `/telemetry/alerts` | `TelemetryService` | S | J |

#### Modules & deployments detail

| Line | Method | Path | Handler | Auth | Resp |
|---|---|---|---|---|---|
| 848/849 | GET/POST | `/api/modules/<id>/export`, `/modules/<id>/import` | `exportApp`/`importApp` | S/P (peer) | J/F |
| 1176/1177 | GET/POST | `/api/modules/<id>/connection`, `/db-test` | `moduleConnection`/`dbTest` | S | J |
| 1187 | GET | `/api/modules/<id>/open` | `moduleOpen` (302 or explanation) | S | R/J |
| 1188 | POST | `/api/modules/<id>/move`, `/deploys/<id>/move` | `startMove` | S | J |
| 1189 | ANY | `/api/deploys/<id>/<action>` | `deployApi.handle` (allowlist actions) | S/P | J |
| 1190 | GET | `/api/deploys/<id>/config` | full config, **peer only** | S/P | J |
| 1195 | POST | `/api/modules/<id>/<action>` | `moduleAction` (install/update/remove/clear/enable/disable/sleep/wake) | S | J |

#### Camera / IPCam (inline sub-router, 9 branches)

| Line | Method | Path | Handler | Auth | Resp |
|---|---|---|---|---|---|
| 3621 | GET | `/api/camera` | state + permissions + storage + files | S | J |
| 3642 | GET | `/api/camera/audio` | audio frames since `after` | S | J |
| 3646/3653 | GET/DELETE | `/api/camera/files/<name>` | validated file stream / delete | S | F/J |
| 3664 | GET | `/api/camera/live/frame` | JPEG (204 when no frame) | S | Binary |
| 3669/3678 | POST | `/api/camera/settings`, `/camera/storage` | validated prefs | S | J |
| 3690 | POST | `/api/camera/{photo,record,stop,torch,live/*,microphone/*,announce,monitor/*}` | forwarded to `CameraService` | S | J |

#### Cluster / HA (inline sub-router, 16 branches + rollout helpers)

| Line | Method | Path | Handler | Auth | Resp |
|---|---|---|---|---|---|
| 330 | GET | `/api/cluster` | `clusterJson()` (self status+modules) | S/P | J |
| 331/339 | GET/POST | `/api/cluster/edition` | edition mode switch | S | J |
| 335 | GET | `/api/cluster/commands` | `ClusterCommandsCore` catalog (15 actions) | S/P | J |
| 344/353/354/361 | POST | `/api/cluster/nearby`, `/discover`, `/pair`, `/pair/cancel` | join flow | S | J |
| 362/365 | POST | `/api/cluster/requests/<id>/{approve,reject}`, `/members/<id>/remove` | membership | S | J |
| 367/368 | POST | `/api/cluster/leave`, `/cluster/name` | leave / rename self | S | J |
| 376 | POST | `/api/cluster/exec` | `clusterExec` (allowlisted quick action, audited) | S/P (peer) | J |
| 377 | POST | `/api/cluster/update-rollout` | `clusterUpdateRollout` + `runClusterRollout` (466) | S | J |
| 1249–1258, 1366–1367 | GET/POST | `/api/ha`, `/ha/endpoint`, `/ha/replication`, `/ha/analyze`, `/ha/recommend` | `Ha`/`HaEndpoint`/`HaReplication` | S | J |
| 293 | ANY | `/api/nodes/<id>/**` | `cluster.proxy(…){sessionValid}` | S/P | forwarded |

#### Notifications, AI, MCP, security, emergency

| Line | Method | Path | Handler | Auth | Resp |
|---|---|---|---|---|---|
| 797/798 | ANY | `/api/ai/**` | `routines.handle` / `ai.handle` | S | J |
| 1180–1186 | GET/POST | `/api/opencode`, `/opencode/status`, `/opencode/provider`, `/opencode/check` | `OpenCode.*` | S | J |
| 799/800 | ANY | `/api/notify/**`, `/api/alerts/**` | `Notify.api`, `Alerts.api` | S | J |
| 809 | ANY | `/api/notifications/**` | `NotificationInbox.handle` | S | J |
| 804 | ANY | `/api/mcp/**` | `Mcp.api` (peer flag) | S/P | J |
| 827, 3697 | ANY | `/api/vault/**` (entries, count, reveal; branch lines 3698–3721) | `vaultRoute` | S | J |
| 810, 3884 | GET/POST | `/api/adguard/{status,repair,verify}` | `adguardHandle` | S | J |
| 1368 | GET/POST | `/api/adguard/tls`, `/tls/{enable,disable}` | `AdGuardTls` | S | J |
| 1248, 2986 | ANY | `/api/emergency/**` (safe-mode, reset-ui, snapshot, restore, update-latest) | `emergencyRoute` | S | J |
| 796 | ANY | `/api/camera/**` | `cameraRoute` | S | J |
| 801–803 | ANY | `/api/wol/**`, `/api/mail/**`, `/api/repeater/**` | subsystem handlers | S | J |
| 806–808 | ANY | `/api/network/**`, `/api/ddns/**`, `/api/dns-forward/**` | handlers + `dnsForward` | S | J |
| 811/813/816 | GET/POST | `/api/domains/services`, `/domains/services/every` | `ServiceNames` | S | J |
| 824/825 | ANY | `/api/domains/**`, `/api/firewall/**` | `Domains`, `Firewall` | S | J |
| 826 | ANY | `/api/ui/prefs/**` | `UiPrefs` | S | J |
| 1226, 3225 | ANY | `/api/tailscale/**` (login/logout/confirm/restore/doh-test) | `tailscaleRoute` | S | J |
| 1374 | — | fallback | `404 {"error":"no such endpoint"}` | S | J |

### 1.3 Delegated subsystems (route code lives outside Dashboard.kt)

`Cluster.handle` (peer listener), `DeployApi` (deploy actions + `/hooks/*`), `Domains`, `Firewall`, `NetworkTools`, `Databases` (+ docs), `FileBrowser`, `SshAdmin`, `Mcp`, `Notify`, `Alerts`, `NotificationInbox`, `Ai`, `Routines`, `Wol`, `Mail`, `WifiRepeater`, `OpenCode`, `SharesApi`, `DesktopLink`, `MacroPads`, `DirectShare`, `Terminal`. The refactor must not move their contracts, only the dispatch/wiring.

### 1.4 Dead / duplicate / inconsistent entries found

| ID | Entry | Finding |
|---|---|---|
| D-1 | `/api/cluster` dispatched in **both** `handle()` (294) and `route()` (805) | Not dead, but two dispatchers; peer calls take route(), sockets take handle(). Any change must update both. |
| D-2 | `/mcp` in `handle()` (278) and `seg.firstOrNull()=="mcp"` in route() (804) | Same dual path for in-process callers. |
| D-3 | `POST /api/modules/<id>/<action>` (1195) is a catch-all after specific sub-paths | An unknown action such as `open` (GET exists at 1187) reaches `moduleAction` and answers 400 instead of 405/404. Method/path contract is ambiguous. |
| D-4 | `GET /api/settings` (legacy subset) vs `GET /api/settings/all` (full) | Two shapes for the same resource; clients must know which. |
| D-5 | `DELETE /api/vault/entries` with a JSON body (3712) vs `DELETE /api/deploys/<id>` path id (1218) | Inconsistent delete contract; DELETE bodies are dropped by some proxies. |
| D-6 | `POST /api/update/install` accepts `?version=` **or** body (1228, 1231) | Query/body ambiguity; everything else is body-only. |
| D-7 | `GET /api/modules?check=1` calls `AppUpdates.maybeCheckAsync(force=false)` (842) | A request that asks for a check may be skipped by the internal cooldown — the flag's name promises more than it does. |
| D-8 | `GET /api/ha/replication` with `?app=` (1251) and `POST /api/ha` (1258) both return `Ha.state` shapes | Read/write pair split across verbs; fine but undocumented. |
| D-9 | `POST /api/phone/apps/*` uses `body.getString("package")` (1042–1090) | Missing field throws `JSONException`, which the HTTP layer maps to **`400 invalid JSON`** (Http.kt:221) — wrong reason for a schema error. |
| D-10 | `POST /api/cluster/name` (368) renames **self** only; per-device naming has no endpoint | Owner's device control request needs peer rename/identity, not present. |
| D-11 | `/api/phone/apps` one handler (869) — the old duplicate was removed in v1.0.54; `tests/dashboard-routes.test.cjs` pins it | Verified intact; keep the guard. |
| D-12 | `route()` constructs `PhoneControl(ctx)` on **every** request (789) | Per-request allocation; move to a lazy field. |

---

## 2. Duplication catalogue (with line references, base `7d802ee`)

| ID | Category | Evidence | Duplicate sites / pattern | Cost |
|---|---|---|---|---|
| C-1 | **Auth/session** | `synchronized(auth)` ×19; cookie pair read in `sessionValid` (293), `authorized` (1403), `login` (1380), `logout` (792) | Three independent readers of `COOKIE`/`LEGACY_COOKIE`; `localRequest` policy re-explained in 3 comments | one change point lost; audit risk |
| C-2 | **JSON body parsing** | `r.json()` ×66; `optString` ×99, `getString` ×17, `optInt` ×21 | No typed accessor layer; required-field checks repeated (`takeIf{isNotBlank()}` in vault 3702/3712/3718; `getString("package")` ×10; `getInt`/`require` ranges reimplemented in camera 3672/3681–3682) | 400 vs 500 drift, copy-paste bugs |
| C-3 | **Error creation** | `Response.error(...)` ×184; `Response.ok()` ×47; manual `JSONObject().put("ok", …)` | Some handlers return `200 {ok:false}` (`Power.act`, phone actions) while siblings return 409; `409` reused for "disabled", "busy", "not ready" | clients cannot branch reliably |
| C-4 | **Status aggregation** | `status()` 1575–1611 (37), `moduleSummary()` 1612–1633 (22), `modules()` 2237, `buildModules()` 2250–2379 (130), `cachedOverviewBytes()` 2224–2235, `diagnosticsJson()` 1478–1574 (97) | `status()` recomputes modules/job/notifications; `overview` re-calls status+modules; diagnostics re-reads services/tailscale/storage/updater/permissions | duplicated probes, 3 different caches/ETags |
| C-5 | **Hibernation** | `hibernationJsonFor()` 1821, `hibernationJson()` 2134, `hibElement()` 1792, `sleepApp()` 1893, `wakeSleepingNow()` 2058 | Same policy fields assembled twice; wake/sleep side effects in 5 functions | inconsistency risk (idle policy) |
| C-6 | **Settings** | `settings()` 3307, `allSettings()` 3367–3424 (58), `saveSettings()` 3321–3366 (46), `saveSection()` 3425–3447, 14 `save*Section()` 3448–3594 | Legacy `POST /api/settings` and section-based save both re-parse the same keys; each section repeats validation | drift between GET shapes and POST validation |
| C-7 | **Cluster assembly** | `clusterJson()` 310, `clusterRoute` 323–386, `clusterExec` 387–428, `clusterUpdateRollout` 429–465, `runClusterRollout` 466–516, rollout helpers 517–572 | Self status injected at 314; exec re-dispatches `route(it)` (386); rollout embeds version comparison + member args | one bug class (rollout) spread over 6 functions |
| C-8 | **Static/asset serving** | `page()` 573, `jsonWithEtag()` 593, `bytesWithEtag()` 609, `vendor()` 621, `pngAsset()` 645, `i18nScriptResponse()` 672, handle()'s share/favicon/css (251–267), `backupFile()` 3019, `files.download` in camera 3640 | `ctx.assets.open(...).use{readBytes()}` repeated; gzip/ETag logic duplicated between page and i18n; three download paths | caching divergence |
| C-9 | **Proxy / forwarding** | `cluster.proxy` (handle 293; used for `/api/nodes/<id>/*`), `DesktopLink` (276, 783), `MacroPads` (784), `SharesApi` (248), `mcp` (278, 804), `hooks` (281), `directShare` (245), cluster peer `route(r, peer)` | Each layer carries its own auth and its own error shape | auth confusion, debug difficulty |
| C-10 | **Query parsing / flag spelling** | `r.query["check"]=="1"` 843, `refresh=="1"` 1227, `r.query["version"]` 1228/1231, `r.query["app"]` 1251, `r.query["focus"]` 1367, `r.query["package"]` 1093, `r.query["after"]` 3633/3647 | Exact-string `"1"` comparisons; `toLongOrNull`; `getOrDefault`; no shared `bool/int` parser | silent misses (e.g. `check=true` ignored) |
| C-11 | **Cookie/session response headers** | `newSession()` 1393–1402, logout 792–795 | `Set-Cookie` built in two places with different Max-Age handling | session bugs |
| C-12 | **Audit of destructive actions** | `mcp.auditEvent` in firewall preset (89), dns-forward (730), wake-listener (932), cluster exec (387) | **Missing** for server restart (1209), module remove/clear (2904/2913), settings saves, backup restore | governance gap |

---

## 3. Correctness bugs / contract deviations (verified in code)

| ID | Bug | Evidence | Contract |
|---|---|---|---|
| B-1 | Missing required field answers `400 invalid JSON` | `Http.kt:221` catches `JSONException` → `Response.error(400,"invalid JSON")`; phone routes call `getString("package")` (1042) | should be `400 "package is required"` |
| B-2 | `?check=1` may not check | `AppUpdates.maybeCheckAsync(ctx, force = false)` (843) | the UI's "Check for updates" expects a check |
| B-3 | Cache invalidation on unauthenticated writes | `handle()` invalidates aggregates **before** auth (241) | unauthenticated POST can force rebuilds (minor DoS) |
| B-4 | In-process `route()` has no auth or error boundary | `Mcp(...) { route(it) }`, `Cluster` callback `{ route(it) }` (56, 87) | a handler exception escapes to MCP/cluster; no `{"error"}` mapping |
| B-5 | Duplicate settings resources | 838/840 and 839/841 | clients must know legacy vs section |
| B-6 | `DELETE` with body | vault 3712; deploys 1218 | proxy-fragile |
| B-7 | Method/path ambiguity for module actions | 1187 (GET open) vs 1195 (POST <action>) | 405 vs 400 |
| B-8 | `409` conflates states | e.g. 849? moduleAction "another install is running" 2893; camera "Enable IPCam" 3618; tailscale "Turn on…" 3249 | needs distinct codes or a typed error enum |
| B-9 | Status/overview caching is only in-memory & process-local | 3,000 ms `AGGREGATE_CACHE_WINDOW_MS` (3825); caches at 2208–2209 | cluster peers each rebuild; requested per-device live view needs a documented freshness contract |
| B-10 | No pagination/limits on several list endpoints | `/api/modules`, `/api/services`, `/api/deploys`, `/api/notifications` (bounded internally only) | large installs degrade; owner wants "professional" completeness |
| B-11 | `overview` returns `status` without `job`/`notifications`? | `status()` includes both (1592–1601) but `overview` is cached separately | shape drift between `/api/status` and `/api/overview.status` |
| B-12 | `handle()` browser-shape gate before login | 288 | API scripts with odd headers get 403 before a 401; document or relax for token clients |

---

## 4. Missing controls vs owner requests

| Owner request | Today | Missing |
|---|---|---|
| **Module lifecycle** (install/configure/start/stop/update/backup/remove/recover) | `moduleAction` supports install/update/remove/clear/enable/disable/sleep/wake (2885–2935); services restart/start/stop (1203–1207); backup/restore (850–859) | per-module **health**, **restart-only**, **update history**, **bulk per-device update**, **recover** state machine; export/import exist but no progress stream |
| **Cluster full control per device** (notifications, messages, calls, call-log, place calls) | Only `ClusterCommandsCore` (15 fixed actions) + `/api/nodes/<id>/*` proxy | **no endpoints at all** for notification read/act, SMS read/send, call log, dial/place, per-device grants — REQ-20261220-004 WIP (stashed) |
| **Live devices** (presence, last-seen, CPU/RAM/storage, jobs, notifications, stale) | `status()` carries job/notification summary (1592); `clusterJson()` injects self status (314); UI0-D started | per-device aggregation endpoint (one call for N devices), stale/etag contract, CPU sparkline history, per-device job **cancel** |
| **Updates** | server update install/apply/upload/prefs (1227–1244); module update one/all (846–847) | per-device update orchestration/rollout status is behind cluster rollout only; no cancel; no channel management endpoint |
| **Diagnostics** | `diagnosticsJson()` (1478) with 5 sections, runCatching isolation | export as file; per-device diagnostics; scheduled check results history |
| **Notifications UX** (icons/actions/smart) | notify APIs + inbox; policies | per-event test send, icon set management, action buttons contract |
| **Settings control** | two save paths, 14 sections | one typed settings schema, validation shared with the UI |
| **Device rename / identity** | `POST /api/cluster/name` (self) | rename peer, assign alias per device |
| **Announce volume** | camera announce forwards to service | no volume parameter (roadmap item) |

---

## 5. Target modular architecture (thin core + domain routes + shared helpers)

### 5.1 Shape

```
app/src/main/java/dev/phoneserver/
  Dashboard.kt                  # ≤450 lines: construction graph, start/stop, Http wiring,
                                # auth gate, router call, no domain logic
  route/
    Route.kt                    # data class Route(method, path: List<Pattern>, auth: AuthMode,
                                #   handler: (Ctx, Req, Seg) -> Response), AuthMode enum
    Router.kt                   # match(seg) -> Route?; 404 JSON; uniform error boundary
    RouteTable.kt               # builds List<Route> from the domain modules (single source for the generated inventory)
  domain/
    StatusRoutes.kt             # /status /overview /metrics /job /services /deploys(read)
    SettingsRoutes.kt           # /settings, /settings/all, /settings/section (+ section registry)
    ModuleRoutes.kt             # /modules*, actions, connection/open/export/import/move
    DeployRoutes.kt             # /deploys*, config, hooks (delegation to DeployApi)
    PhoneRoutes.kt              # /phone/*, /power/*, /shizuku, /developer/*, /wake*
    ClusterRoutes.kt            # /cluster/*, /ha/*, /nodes proxy, rollout, exec
    HaRoutes.kt                 # /ha (status/endpoint/replication/analyze/recommend)
    MediaRoutes.kt              # /camera/* (cameraRoute moved, unchanged responses)
    NotifyRoutes.kt             # /notify*, /alerts*, /notifications*, /notify-policies
    SecurityRoutes.kt           # /vault*, /phone/admin, /emergency*
    UpdateRoutes.kt             # /update*
    NetworkRoutes.kt            # /network, /ddns, /dns-forward, /tailscale, /domains/services, /firewall passthrough
    AiRoutes.kt                 # /ai*, /opencode*, /mcp passthrough
    BackupRoutes.kt             # /backup*, restore, sql-import
    DiagnosticsRoutes.kt        # /diagnostics, /telemetry*
  support/
    JsonReading.kt              # requireString/requireInt/requireBool/enum + 400 mapping
    ApiErrors.kt                # ErrorKind → status + message (one table)
    AuthGate.kt                 # session/bearer/local policy, cookie helpers, browserAllowed
    AssetServer.kt              # page/vendor/png/i18n/gzip/ETag + share pages + downloads
    Aggregates.kt               # one StatusBuilder (status/overview/modules) + one cache/ETag rule
    Audit.kt                    # auditEvery(destructive) helper
```

### 5.2 Rules the refactor must keep

1. **No path changes.** The 200+ paths and their bodies stay; only their declaration moves. The route-table test is the guard.
2. **One auth model.** `AuthMode` = `SESSION`, `PEER` (session + peer-only sub-rules), `INTERNAL` (in-process), `PUBLIC` (documented asset/share allowlist). Every `/api/**` route declares one; `Router` enforces.
3. **One JSON reader and one error table.** Handlers receive typed accessors; missing/invalid fields map to 400 with a field name; state conflicts map to 409 with a stable code.
4. **One aggregate builder.** `StatusBuilder` owns `status`, `overview`, `modules`, caching and ETags; diagnostics reuses it instead of re-probing.
5. **One settings schema.** Section registry (name → read/write/validate) replaces the two save paths and the 14 ad-hoc savers.
6. **Destructive actions audited.** A single `auditEvery` wrapper for restart/remove/clear/restore/settings.
7. **Asset serving out of the router.** Static pages/vendor/png/i18n live in `AssetServer`; the router only returns 404 JSON for `/api/**`.

### 5.3 File/size plan

| File | Target lines | Contents |
|---|---|---|
| `Dashboard.kt` | ≤450 | fields, lazy graph, `start/stop`, `handle` (gate only), `route()` → `Router.dispatch`, watchdog/interfaces |
| `route/Router.kt` | ≤150 | match, 404, error boundary |
| `route/RouteTable.kt` | ≤200 | declarations (generated-reviewable) |
| `domain/*Routes.kt` | 200–500 each | moved handlers, unchanged logic in R2 |
| `support/*` | 80–250 each | helpers |
| **Total** | same or less | no new behavior in R2 |

---

## 6. Measurable acceptance (DASH-R4 gate)

| ID | Metric | Target | Test |
|---|---|---|---|
| A-1 | `Dashboard.kt` size | **≤450 lines** (from 3,938; −88 %) and **no** domain handler | `tests/dashboard-size.test.cjs` |
| A-2 | Duplicate `(method, path)` | **0** across Dashboard.kt + all `domain/*Routes.kt` | extended `tests/dashboard-routes.test.cjs` parses the route table |
| A-3 | Auth coverage | **100 %** of `/api/**` routes declare `AuthMode`; only the documented public list is `PUBLIC` | `tests/dashboard-auth-coverage.test.cjs` |
| A-4 | JSON-only errors | every error answer is `{"error": …}`; no HTML/text under `/api/**` | existing `dashboard-routes` + a response-shape test |
| A-5 | Generated route inventory | `RouteTable` exported as JSON (method/path/auth/handler file) and committed; CI fails when stale | `node tools/dashboard-routes.mjs --check` |
| A-6 | Max function length | ≤80 lines (except generated data) | `dashboard-size` test |
| A-7 | Single parse/error/aggregate helpers | `r.json()` only in `support/JsonReading.kt`; `Response.error` only in `support/ApiErrors.kt` + router | grep test |
| A-8 | No behavior change in R2 | full Node + JVM suites green; `dashboard-mock` parity; every path in the snapshot | CI |
| A-9 | Contract snapshots | `status`, `overview`, `modules`, `settings`, `diagnostics`, `cluster` shapes pinned | `dashboard-contract.test.cjs` |
| A-10 | Required controls present | endpoints for REQ-20261220-004/012 exist (per-device notifications/SMS/calls/call-log, live device stats, module lifecycle gaps) with auth + audit | `dashboard-controls.test.cjs` |

---

## 7. Phases, risk and rollback

| Phase | Scope | Risk | Rollback |
|---|---|---|---|
| **DASH-R1** (this) | study, inventory, target design, acceptance | none (docs) | — |
| **DASH-R2** mechanical split | extract `AssetServer`, `AuthGate`, `Router`; move each domain's branches into `domain/*Routes.kt` with identical bodies; generate route table; keep `route()` delegating until the table is complete | low: no logic change | revert per-domain commits; snapshot shows identical paths |
| **DASH-R3** de-duplication | typed JSON reader, error table, single `StatusBuilder`/cache, settings registry, audit wrapper, cluster assembly split | medium: subtle response diffs | per-domain revert; contract snapshots + mock parity catch drift before merge |
| **DASH-R4** completeness | add missing controls (per-device cluster control, live device aggregate, module lifecycle gaps, diagnostics export), enforce A-1..A-10 | higher: new endpoints & permissions | ship behind existing auth modes; feature flag per control; revert the route entry |

**Cross-cutting guards:** no path renames; one domain per commit; route-table snapshot committed with each phase; `tests/dashboard-routes.test.cjs` grows into the generated-inventory check; device checks for anything with new controls.

---

## 8. Evidence appendix

- Base file `/tmp/opencode/Dashboard-7d802ee.kt` (230,052 bytes, 3,938 lines) fetched from `my-main` `7d802ee` via GitHub API.
- Counts produced with `grep -c`/Python regex over the base file: 142 `seg == listOf`, 20 `seg.size ==`, 23 `firstOrNull`, 66 `r.json()`, 184 `Response.error(`, 151 `Response.json(`, 47 `Response.ok()`, 180 `JSONObject()`, 701 `.put(`, 19 `synchronized(auth)`, 49 `runCatching`, 21 `try`, 11 `catch (e:`.
- Kotlin total `find app/src/main/java -name '*.kt' | xargs cat | wc -l` = **65,622**.
- Line references in §1–§4 are base `7d802ee`; the shared working tree has +45 UI0-D lines (owner's 3,983).
- Existing guards: `tests/dashboard-routes.test.cjs` (duplicate route conditions, backup/phone-apps once, JSON 404, uniform `{"error"}`), `tests/dashboard-syntax.test.cjs`, `tests/dashboard-mock.test.cjs`, `tests/dashboard-redesign.test.cjs`.

**Status:** DASH-R1 COMPLETE — inventory, duplication/bug catalogue, target architecture, acceptance and phases delivered. No code changed.

---

## 9. DASH-R2 delivery status (2026-12-21)

- **Baseline guard first:** `tools/dashboard-routes.mjs --write` generated `docs/dashboard-routes.json`
  (190 method/path/status/shape entries, 0 duplicates) from the pre-split tree; commit `fe399f2`
  (Build `50841046389` green) added the snapshot test before any code moved.
- **Structural split:** commit `defcb73` (Build `50843011566` green) moved the handlers and dispatch
  branches verbatim into `Dashboard*Routes.kt` domain modules plus `DashboardAssetServer.kt` and
  `DashboardSupport.kt`; `Dashboard.kt` is the thin HTTP core (483 lines after orphan-comment
  cleanup) whose `route()` calls the domain modules in a fixed order and returns the same 404.
- **Proof:** `node tools/dashboard-routes.mjs --check` reports 190 entries / 0 duplicates and the
  committed snapshot is byte-identical before and after; full Node suite 498 tests / 0 fail;
  preflight 8/8; no UI files changed. Existing source guards now read the combined Dashboard
  surface via `tests/helpers/dashboard-source.cjs`.
- **Remaining for R3/R4 (not claimed here):** typed JSON/error table, single aggregate builder,
  settings schema, audit wrapper, control expansion and the final ≤450-line/80-line-function gates.
