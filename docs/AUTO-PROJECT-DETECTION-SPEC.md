# Automatic Project Detection for Phone Server Notifications

**Status:** Specification (research phase) — no implementation yet
**Target:** 1.1 platform cycle (after MCP rework + unified ingress)
**Owner:** Monitoring agent (this document is the monitoring artifact)
**Date:** 17 December 2026

---

## 1. What Is a "Project" in Phone Server

A **project** is a developer workspace folder that lives under one of two roots:

| Root | Path | Purpose |
|------|------|---------|
| **Managed** | `files/home/projects/` (bound to `/mnt/phoneserver/projects` in Alpine) | Default safe workspace; every MCP token can be scoped to one project |
| **Shared (optional)** | User-configured folder (e.g., `/sdcard/Projects`) | Lets other apps on the phone (OpenCode, editors) see the same files |

### Project Identity
- **Name**: 1–64 chars, `[A-Za-z0-9._-]`, never `.` or `..` (validated by `ProjectsCore.safeProject`)
- **Isolation**: A project folder is accepted only when its canonical path stays inside the base it was found in (`ProjectsCore.within`) — symlinks escaping the workspace are rejected
- **Discovery**: `Projects.list()` returns all directories under both roots that pass `safeProject`, deduplicated by name (shared wins)

### Project Types (inferred, not declared)
| Type | Detection Heuristics | Example |
|------|---------------------|---------|
| **Git repo** | `.git/` directory exists | User's source code |
| **Deployed app** | Referenced by a `Deploy` record (`Deploys.all()`) | Static site, Node app |
| **MCP-scoped** | Has a project-scoped MCP token (`Mcpx.projectTokens` with `project` field) | Agent workspace |
| **Service data** | A supervised daemon binds `@data/<project>` or `@storage` into its container | Database, config |
| **Plain folder** | None of the above | Unstructured files |

---

## 2. Automatic Discovery on Device (Zero User Intervention)

### 2.1 Scan Sources (all read-only, descriptive only)
| Source | What It Yields | Frequency |
|--------|----------------|-----------|
| `Projects.list()` | All project names + `shared` boolean | On demand / periodic |
| `Projects.listDir(id, "")` | Top-level entries (dir/file, size) | On demand |
| `Deploys.all()` | Deployment records with `projectPath` | On demand |
| `Services.enabled(...)` | Running daemons with `workdir` or binds pointing into a project | On demand |
| `Mcpx.projectTokens` | Tokens scoped to a project name | On demand |
| Git status (via `Projects.exec` confined) | `git status --porcelain`, `rev-list --count @{u}..HEAD` | On demand, opt-in |

### 2.2 Discovery Algorithm (pure, unit-testable)
```
DISCOVER():
  projects ← Projects.list()                          // all known projects
  for each project p:
    p.type ← classify(p)                              // Git / Deploy / MCP / Service / Plain
    p.git ← gitSnapshot(p) if p.type == Git else null
    p.services ← servicesInProject(p)                 // from Services + Deploys
    p.storageBytes ← storageUsed(p)                   // recursive size, capped
    p.lastScan ← now()
  return projects

CLASSIFY(p):
  if hasGitDir(p)          → "git"
  else if hasDeploy(p)     → "deploy"
  else if hasMcpToken(p)   → "mcp"
  else if hasService(p)    → "service"
  else                     → "plain"
```

### 2.3 On-Device Constraints
- **No secrets read**: Never read `.env`, `config.json`, SSH keys, git remotes with auth
- **No content scanning**: Only metadata (names, sizes, timestamps, directory structure)
- **CPU budget**: Single-threaded, `nice`d, max 30 s per full scan
- **Storage budget**: Recursive `du` capped at 500 MB per project; larger reports `>500 MB`
- **Network**: Zero network I/O during discovery (git remote checks are opt-in explicit)

---

## 3. Notification-Worthy Events

| Event ID | Category | Severity | Trigger | Dedup Key |
|----------|----------|----------|---------|-----------|
| `project.new` | SERVICE | INFO | New project folder appears in either root | `project.new:<name>` |
| `project.removed` | SERVICE | WARNING | Project folder disappears (was tracked) | `project.removed:<name>` |
| `project.service.started` | SERVICE | INFO | Daemon with project bind starts | `project.service.started:<name>:<svc>` |
| `project.service.stopped` | SERVICE | WARNING | Daemon with project bind stops unexpectedly | `project.service.stopped:<name>:<svc>` |
| `project.service.failed` | SERVICE | CRITICAL | Daemon with project bind exits non-zero | `project.service.failed:<name>:<svc>` |
| `project.port.conflict` | SERVICE | WARNING | Two projects' services claim same port | `project.port.conflict:<port>` |
| `project.storage.high` | SERVICE | WARNING | Project storage > 80% of allocated/quota | `project.storage.high:<name>` |
| `project.storage.critical` | SERVICE | CRITICAL | Project storage > 95% | `project.storage.critical:<name>` |
| `project.git.dirty` | SERVICE | INFO | Uncommitted changes detected (opt-in) | `project.git.dirty:<name>` |
| `project.git.behind` | SERVICE | INFO | Local branch behind remote (opt-in) | `project.git.behind:<name>` |
| `project.deploy.failed` | SERVICE | CRITICAL | Deployment for this project fails | `project.deploy.failed:<name>` |

> **Privacy rule**: Event payloads carry only `projectName`, `projectType`, `path` (relative to projects root), `bytes`, `serviceName`, `port`. **Never** file contents, secrets, git diffs, env vars.

---

## 4. NotifyPolicy Integration (Deduplication, Classification, Quiet/Cooldown)

### 4.1 Category & Severity Mapping (extends `NotifyPolicyCore.categoryOf`)
```kotlin
// In NotifyPolicyCore.kt — add to categoryOf():
id.startsWith("project.") -> Category.SERVICE
```

### 4.2 Per-Project Policy (stored in SharedPreferences `notify_policies`)
| Policy | Wire Name | Meaning |
|--------|-----------|---------|
| `ALL` | `all` | Every project event notifies (default) |
| `ERRORS_ONLY` | `errors` | Only WARNING/CRITICAL notify |
| `NEVER` | `never` | Silent — events only in in-app inbox |

**Resolution order** (first match wins):
1. Exact project name match (case-insensitive)
2. Project type match (`git`, `deploy`, `mcp`, `service`, `plain`)
3. Global default (`ALL`)

### 4.3 Quiet Hours & Cooldown (reuses `NotifyCore.Settings`)
- **Quiet hours**: Global setting (default 22:00–07:00) — CRITICAL bypasses
- **Cooldown**: Per-dedupKey, default 30 min (configurable per category)
- **Deduplication key**: `project.<event>:<projectName>[:<serviceName>]` (matches `AlertCore.DEDUP` regex)

### 4.4 Decision Flow (composes existing gates in order)
```
DECIDE(projectEvent):
  // 1. Global silent mode (NotifyPolicyCore)
  if silentMode: return SUPPRESS_SILENT (reason: silent-mode / silent-critical)

  // 2. Per-project policy (NotifyPolicyCore)
  policy ← resolvePolicy(projectEvent.projectName, projectEvent.projectType)
  if policy == NEVER: return SUPPRESS_POLICY (reason: policy-never)
  if policy == ERRORS_ONLY && severity == INFO: return SUPPRESS_POLICY (reason: policy-errors-only)

  // 3. NotifyCore gates (enabled, minSeverity, quiet, cooldown)
  settings ← NotifyCore.alertSettings()
  if !settings.enabled: return disabled
  if severity < settings.minSeverity: return severity
  if severity == CRITICAL: return ok
  if settings.quiet && inQuietHours(now): return quiet
  if lastSent[dedupKey] within cooldown: return cooldown

  return ok
```

---

## 5. Central Alerts Integration (POST /api/alerts + NotifyCore)

### 5.1 Alert Source Registration
Add `"phone-projects"` to `AlertCore.SOURCES` (line 25 in `AlertCore.kt`):
```kotlin
val SOURCES = setOf("monitor", "phone", "sanad", "aures", "wasl", "modem", "ci", "phone-projects")
```

### 5.2 Alert Payload (sent by on-device scanner via signed POST)
```json
{
  "source": "phone-projects",
  "severity": "warning",
  "title": "Project “site” storage high",
  "body": "Project “site” (git) uses 4.2 GB of 5 GB (84%). Consider cleaning build artifacts.",
  "dedupKey": "project.storage.high:site"
}
```

### 5.3 Signing (HMAC-SHA256 per source)
- Secret provisioned once via `POST /api/alerts/sources` (dashboard) → stored in `SecretStore` as `alert_phone-projects`
- Headers: `X-PS-Source: phone-projects`, `X-PS-Timestamp: <epoch-ms>`, `X-PS-Signature: <hex-hmac>`
- Verified by `AlertCore.verify()` (±5 min window)

### 5.4 Routing Through Existing Pipeline
```
Scanner (periodic job) 
  → builds AlertCore.Alert 
  → POST /api/alerts (signed) 
  → Alerts.ingest() 
  → AlertCore.parse() + AlertCore.verify() 
  → Alerts.fileViaGate() 
  → Notify.decideFor() (NotifyPolicyCore) 
  → AlertCore.decide() (NotifyCore gates) 
  → Notify.externalAlert() (ntfy/Telegram) 
  → Inbox entry (always filed, reason = decision.reason)
```

### 5.5 Inbox Entry (extends current schema)
```json
{
  "id": "abc123-1xyz",
  "at": 1766000000000,
  "source": "phone-projects",
  "severity": "warning",
  "title": "Project “site” storage high",
  "body": "Project “site” (git) uses 4.2 GB of 5 GB (84%)…",
  "dedupKey": "project.storage.high:site",
  "decision": "notified",
  "reason": "ok",
  "read": false,
  "repeats": 0,
  "project": { "name": "site", "type": "git", "path": "projects/site" }
}
```

---

## 6. Data Model (ProjectDiscovery + ProjectEvent)

### 6.1 ProjectDiscovery (pure Kotlin, JVM-testable)
```kotlin
// New file: ProjectDiscoveryCore.kt (zero Android imports)
data class ProjectDiscovery(
    val name: String,
    val shared: Boolean,
    val type: ProjectType,           // GIT, DEPLOY, MCP, SERVICE, PLAIN
    val path: String,                // relative to projects root, e.g. "site"
    val storageBytes: Long,          // capped at 500_000_000
    val lastScan: Long,              // epoch ms
    val git: GitSnapshot? = null,    // only for GIT type
    val services: List<ProjectService> = emptyList(),
    val deployments: List<String> = emptyList(),  // deployment names
    val mcpTokens: List<String> = emptyList()     // token labels
)

enum class ProjectType { GIT, DEPLOY, MCP, SERVICE, PLAIN }

data class GitSnapshot(
    val branch: String,
    val clean: Boolean,
    val ahead: Int,
    val behind: Int,
    val remoteUrl: String?        // sanitized (no credentials)
)

data class ProjectService(
    val name: String,             // e.g. "jellyfin", "nginx-site"
    val status: ServiceStatus,    // RUNNING, STOPPED, FAILED
    val ports: List<Int>,
    val workdir: String           // project-relative
)

enum class ServiceStatus { RUNNING, STOPPED, FAILED }
```

### 6.2 ProjectEvent (for alerts)
```kotlin
data class ProjectEvent(
    val eventId: String,          // e.g. "project.storage.high"
    val projectName: String,
    val projectType: ProjectType,
    val projectPath: String,
    val severity: NotifyCore.Severity,
    val title: String,
    val body: String,
    val dedupKey: String,
    val metadata: Map<String, String> = emptyMap()  // e.g. { "bytes": "4200000000", "quota": "5000000000" }
)
```

---

## 7. Scan Cadence & Device Impact

| Scan Type | Trigger | Max Duration | Battery Impact |
|-----------|---------|--------------|----------------|
| **Full discovery** | Boot, `POST /api/projects/scan`, daily 03:00 | 30 s | Low (CPU, no wake lock) |
| **Incremental** | File observer (`inotify` on projects root) | 5 s | Negligible |
| **Git status** | Opt-in, per-project, max every 15 min | 10 s | Low (confined exec) |
| **Service sync** | On service state change (Supervisor callback) | 1 s | Negligible |

**Power profile** (follows `ServerPowerCore`):
- Scan runs only while charging OR under Ultimate profile
- On battery (Balanced/Saver): scans deferred, only incremental via inotify
- Never acquires wake lock; uses `JobScheduler` / `WorkManager` with `requiresCharging = true` for full scans

---

## 8. MCP / Unit Interfaces

### 8.1 MCP Tools (added to MCP server)
| Tool | Description | Parameters |
|------|-------------|------------|
| `projects.discover` | Run full discovery, return `ProjectDiscovery[]` | `{ force?: boolean }` |
| `projects.get` | Get single project detail (including git snapshot) | `{ name: string }` |
| `projects.setPolicy` | Set per-project/type notification policy | `{ target: "name"\|"type", value: string, policy: "all"\|"errors"\|"never" }` |
| `projects.getPolicies` | List current policies | `{}` |
| `projects.scanGit` | Trigger git status for one project (opt-in) | `{ name: string }` |

### 8.2 HTTP Endpoints (dashboard API)
| Method | Path | Auth | Description |
|--------|------|------|-------------|
| `GET` | `/api/projects` | Session | List `ProjectDiscovery[]` |
| `GET` | `/api/projects/<name>` | Session | Single project detail |
| `POST` | `/api/projects/scan` | Session | Trigger full discovery |
| `GET` | `/api/projects/policies` | Session | Current per-project/type policies |
| `POST` | `/api/projects/policies` | Session | Set policy (body: `{ target, value, policy }`) |

### 8.3 Android Unit (Notify integration)
```kotlin
// New class: ProjectScanner.kt (Android-coupled, thin)
class ProjectScanner(ctx: Context, paths: Paths, projects: Projects, deploys: Deploys, supervisor: Supervisor) {
    fun discover(): List<ProjectDiscovery> = ProjectDiscoveryCore.discover(/* deps */)
    fun scanAndAlert(): List<ProjectEvent> = discover().flatMap { toEvents(it) }
    private fun toEvents(d: ProjectDiscovery): List<ProjectEvent> = /* threshold checks */
}
```

### 8.4 Pure Core (JVM unit tests)
```
ProjectDiscoveryCoreTest
  - classify() → type inference
  - storageUsed() → capped recursive size
  - gitSnapshot() → parses `git status --porcelain`, `rev-list`
  - toEvents() → emits ProjectEvent when thresholds crossed
  - dedupKey() → matches AlertCore.DEDUP regex
```

---

## 9. Acceptance Tests (Automated, No Device Required)

### 9.1 JVM Unit Tests (`ProjectDiscoveryCoreTest.kt`)
| Test | Scenario |
|------|----------|
| `classify_gitRepo_returnsGit` | Folder with `.git/` → GIT |
| `classify_hasDeploy_returnsDeploy` | Folder referenced by Deploy → DEPLOY |
| `classify_hasMcpToken_returnsMcp` | Folder has scoped MCP token → MCP |
| `classify_hasServiceBind_returnsService` | Folder bound by running daemon → SERVICE |
| `classify_plainFolder_returnsPlain` | None of above → PLAIN |
| `storageUsed_capsAt500MB` | 1 GB folder → reports 500_000_000 |
| `gitSnapshot_parsesStatus` | `git status --porcelain` output → clean/dirty, ahead/behind |
| `toEvents_storageHigh_emitsWarning` | 80% quota → `project.storage.high` WARNING |
| `toEvents_storageCritical_emitsCritical` | 95% quota → `project.storage.critical` CRITICAL |
| `toEvents_newProject_emitsInfo` | New folder in roots → `project.new` INFO |
| `dedupKey_matchesRegex` | All generated keys pass `^[A-Za-z0-9._-]{1,128}$` |

### 9.2 Node Tests (`tests/project-discovery.test.cjs`)
| Test | Scenario |
|------|----------|
| `dashboard /api/projects returns array` | Mock `Projects.list()` → 200 + JSON array |
| `dashboard /api/projects/:name returns detail` | Mock `Projects.listDir()` → 200 + detail |
| `POST /api/projects/scan triggers scan` | Mock scanner → 202 accepted |
| `policy CRUD via /api/projects/policies` | Set/get per-project/type policy |
| `AlertCore parse + verify for phone-projects` | Signed payload → ParseResult.ok + verify.null |
| `AlertCore decide composes gates correctly` | Silent mode / policy / quiet / cooldown matrix |

### 9.3 Integration Test Matrix (mock dashboard)
```javascript
// tests/dashboard-mock/project-discovery.cjs
export const fixtures = {
  "GET /api/projects": { projects: [/* ProjectDiscovery[] */] },
  "GET /api/projects/site": { /* detail */ },
  "POST /api/projects/scan": { ok: true },
  "GET /api/projects/policies": { policies: { "site": "errors", "git": "all" } },
  "POST /api/projects/policies": { ok: true },
  "POST /api/alerts": { /* signed ingest from phone-projects */ }
}
```

### 9.4 Acceptance Criteria (Definition of Done)
1. All JVM unit tests pass (`./gradlew testFullDebugUnitTest --tests ProjectDiscoveryCoreTest`)
2. All Node tests pass (`node --test tests/project-discovery.test.cjs tests/dashboard-mock.test.cjs`)
3. `AlertCore.SOURCES` includes `"phone-projects"` and `tests/alerts.test.cjs` covers it
4. `NotifyPolicyCore.categoryOf("project.storage.high") == Category.SERVICE`
5. Per-project policy resolution works (name > type > default)
6. Deduplication keys match `AlertCore.DEDUP` regex
7. No secrets/file contents in any event payload (grep check in tests)
8. Scan respects power profile (unit test with mocked `ServerPowerCore`)

---

## 10. Implementation Phases (for Execution Agent)

| Phase | Scope | Files to Create/Modify |
|-------|-------|------------------------|
| **1. Core Model** | `ProjectDiscoveryCore.kt`, `ProjectEvent`, `ProjectType`, `GitSnapshot`, `ProjectService` | New: `app/src/main/java/dev/phoneserver/ProjectDiscoveryCore.kt`<br>Test: `app/src/test/java/dev/phoneserver/ProjectDiscoveryCoreTest.kt` |
| **2. Alert Source** | Add `"phone-projects"` to `AlertCore.SOURCES`, extend `AlertCore.parse` if needed | Edit: `AlertCore.kt`<br>Test: `AlertCoreTest.kt` |
| **3. Policy Extension** | Per-project/type policy storage + resolution in `NotifyPolicyCore` | Edit: `NotifyPolicyCore.kt` (add `policyForProject`, `policyForType`)<br>Test: `NotifyPolicyCoreTest.kt` |
| **4. Scanner** | `ProjectScanner.kt` (Android-coupled, uses Projects/Deploys/Supervisor) | New: `app/src/main/java/dev/phoneserver/ProjectScanner.kt` |
| **5. Scheduler** | Periodic scan job (WorkManager, charging-only for full scan) | Edit: `ServerService.kt` (add `projectScanner` job) |
| **6. MCP Tools** | `projects.discover`, `projects.get`, `projects.setPolicy`, `projects.getPolicies`, `projects.scanGit` | Edit: `Mcp.kt` / `McpTools.kt` |
| **7. Dashboard API** | `/api/projects*`, `/api/projects/policies*` | Edit: `Dashboard.kt` (handle routes) |
| **8. Dashboard UI** | Projects page in dashboard (list, detail, policy editor) | Edit: `dashboard.html` (new view + i18n keys) |
| **9. i18n** | English + PT-BR + AR strings for all new UI copy | Edit: `app/src/main/res/values/strings.xml`, `values-pt-rBR/strings.xml`, `values-ar/strings.xml`<br>Edit: `dashboard-i18n.js` (en/ar/pt catalogues) |
| **10. Tests** | All unit + mock + integration tests | New: `tests/project-discovery.test.cjs`, `tests/dashboard-mock/project-discovery.cjs` |

---

## 11. Risks & Mitigations

| Risk | Likelihood | Impact | Mitigation |
|------|------------|--------|------------|
| Scan causes UI jank on low-end phones | Medium | Medium | Run in `WorkManager` with `setRequiresCharging(true)` for full scans; incremental via inotify only |
| Git exec in confined Alpine leaks paths | Low | High | Use `Projects.exec(confined=true)` — binds only project folder; validate output length |
| False positive port conflicts (ephemeral ports) | Medium | Low | Only track well-known service ports (from `apps.json` + `Deploys`); ignore `0`/ephemeral |
| Policy explosion (hundreds of projects) | Low | Medium | Cap policies at 100 entries; LRU eviction; type-based fallback |
| Inotify not available on some Android versions | Low | High | Fallback to daily scheduled scan; inotify is best-effort |
| User expects file-content alerts (secrets, TODOs) | Medium | Medium | Document clearly: **descriptive metadata only**; no content scanning ever |

---

## 12. Privacy & Security Checklist

- [ ] No file contents read (enforced by `ProjectsCore.safeRelative` + confined exec)
- [ ] No secrets in git remotes, env files, config files (never parsed)
- [ ] No network I/O during discovery (git remote checks opt-in only)
- [ ] All event payloads reviewed for PII/secrets (automated grep in CI)
- [ ] Per-project policy defaults to `ALL` (opt-out, not opt-in)
- [ ] Shared folder projects visible only if user explicitly configured it
- [ ] MCP project tokens respected (scoped tokens see only their project)
- [ ] Audit log entry for every alert ingested (already in `Alerts.audit`)

---

## 13. Related Documents

| Document | Relation |
|----------|----------|
| `docs/ROADMAP.md` | Tracks this as "Automatic project detection for notifications" (1.1 platform) |
| `docs/NOTES.md` | Faults/complaints about notification noise → motivates per-project policy |
| `app/src/main/java/dev/phoneserver/ProjectsCore.kt` | Pure path/project validation (already tested) |
| `app/src/main/java/dev/phoneserver/Projects.kt` | Android project filesystem access |
| `app/src/main/java/dev/phoneserver/NotifyPolicyCore.kt` | Per-service policy + silent decision (extends to projects) |
| `app/src/main/java/dev/phoneserver/NotifyCore.kt` | Quiet hours, cooldown, severity, channels |
| `app/src/main/java/dev/phoneserver/AlertCore.kt` | Signed ingest, validation, routing decision |
| `app/src/main/java/dev/phoneserver/Alerts.kt` | Inbox, gate, delivery via `Notify.externalAlert` |
| `app/src/main/java/dev/phoneserver/Services.kt` | Supervised daemons with project binds |
| `app/src/main/java/dev/phoneserver/Deploys.kt` | Deployment records referencing project paths |
| `app/src/main/assets/dashboard.html` | UI for project list, detail, policies |
| `app/src/main/assets/dashboard-i18n.js` | Catalogue keys for new strings |

---

## 14. Open Questions (for Maintainer Decision)

1. **Default policy for new projects**: `ALL` (notify everything) or `ERRORS_ONLY` (reduce noise)?
2. **Git status opt-in**: Per-project toggle in UI, or global "Enable git scanning" switch?
3. **Storage quota source**: Per-project quota from where? (Apps' `storage` config? User-set? Fixed 5 GB default?)
4. **Port conflict detection scope**: Only `apps.json` declared ports, or any listening port in project's services?
5. **Shared folder projects**: Should they have different default policy (e.g., `ERRORS_ONLY` since user may not control them)?

---

**End of Specification** — This document is the monitoring artifact. Implementation will proceed in CI/CD; no builds or tests run on the phone device per policy.