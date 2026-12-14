# Inventory — every section of Phone Server, discovered from the code

Central inventory for the 1.0.46 rebuild cycle (14 December 2026). Everything below was read from
the current source on `my-main`, not from docs: file counts are live `find`/`grep` output, and each
section names the files that own it. Use this file to navigate; the per-release detail stays in
[`ROADMAP.md`](ROADMAP.md), faults in [`NOTES.md`](NOTES.md), machine index in
[`status.json`](status.json).

| Section | Size | Owned by |
|---|---|---|
| Android app (`app/`) | 171 Kotlin files, 23 manifest components, 5 `res/values*` locales dirs | `app/src/main/java/dev/phoneserver/` |
| Pure logic (`*Core.kt`, zero Android imports, JVM-tested) | 57 of 58 Core files | same dir, `app/src/test/java/dev/phoneserver/` (86 test files) |
| Web dashboard | `dashboard.html` 11.6 k lines (single file, 2 inline scripts) + 4 asset JS | `app/src/main/assets/` |
| Module catalog | `apps.json`, 29 entries (25 `edition: "full"`) | `app/src/main/assets/apps.json` |
| Dashboard mock (parity for every endpoint) | `tests/dashboard-mock/` (server, extras, fixtures, direct-share) | `tests/` |
| Node test suite | 30 `tests/*.test.cjs` | `tests/` |
| Desktop companion (Rust) | 15 `.rs` files | `desktop/` |
| Public site | 175 files | `site/` |
| Docs | 75 Markdown files | `docs/`, root `*.md` |
| CI | 7 workflows | `.github/workflows/` |

## Android app (`app/`)

- **Activities (manifest components):** `MainActivity` (home tiles), `AppsActivity`, `SettingsActivity`,
  `DashboardActivity` (WebView over the local dashboard with `Dashboard.sessionForPhone()` cookie),
  `ClusterActivity` (native cluster screen: members, edition, allowlisted quick actions — 1.0.46),
  `MacroPadActivity`, `DockActivity`, `LockActivity`, `AdminActivity`, `SaveFileActivity`, plus services.
- **Pure cores** (`*Core.kt`, no `import android`, unit-tested on the JVM): `McpCore` (tools, scoped
  tokens, scope model — 1.0.46), `ClusterCommandsCore` (allowlisted quick-action catalog — 1.0.46),
  `HaLeaseCore`/`HaReplicationCore`/`HaEndpointCore`, `StorageCore` (`/mnt/phone` bridge),
  `EditionCore` (Full/Lite), `AdGuardClientsCore`, `FirewallCore`, `StateOrderCore`, `ProjectsCore`,
  `AuthSecurity`, `TerminalCore`, and ~45 more.
- **Server side of the app:** `Dashboard.kt` (HTTP API + single-file dashboard host, ~2.1 k lines),
  `Mcp.kt` (MCP server: master token + scoped tokens v2, audit log — 1.0.46), `Cluster.kt` (mTLS peer
  port 8801, proxy `/api/nodes/<id>/…`, pairing, peer gate), `Ha.kt` + `HaReplication.kt` (leases,
  snapshots, real rollback — 1.0.46), `ShizukuBridge.kt`, `Alpine.kt`, `BackupJob`, `Updater`, etc.
- **Locales:** `values`, `values-ar`, `values-pt-rBR` (+ night/v31 variants); every new user-visible
  string lands in all three in the same change (guarded by `tests/i18n.test.cjs`).

## Web dashboard (`app/src/main/assets/dashboard.html`)

- One file, two inline `<script>` blocks, `// ---- Section` markers; guarded by
  `tests/dashboard-syntax.test.cjs` (every `$('#id')` exists, both scripts compile) and
  `tests/dashboard-redesign.test.cjs` (test-guarded boundaries, e.g. `ACT.updateMod` ends before
  `\n  retry:`).
- Sections (`data-view`): overview, apps/modules, storage, network, domains, ddns, firewall, repeater,
  wol, logs, phone control, camera(s), cluster (1.0.46: **Control center** card), desktop/macropads,
  mail, ai, **mcp** (1.0.46: scoped-token manager), ssh, updates, settings, files, databases,
  documents, share.
- `/api/modules` and `/api/overview` never do synchronous I/O; zero telemetry; no secrets in logs.
- i18n: `dashboard-i18n.js`, catalogues `en` / `ar` / `pt-BR` — every key in all three
  (`tests/dashboard-redesign.test.cjs` checks literal keys used by the HTML exist in English).

## Backend / API (runs on the phone)

- Port 8800 (dashboard + `/mcp`), port 8801 (cluster mTLS, fingerprint auth). `Request`/`Response`
  in `Http.kt`. Auth: dashboard password session cookie, MCP bearer (master `ps_…` or scoped token),
  loopback is trusted only for the app's own WebView/native screens.
- **1.0.46 API additions:** `GET /api/cluster/commands`, `POST /api/cluster/exec` (allowlisted,
  audited; reachable from peers via `/api/nodes/<id>/cluster/exec`), `GET /api/mcp/tokens` now
  returns `scopes`, `POST /api/mcp/tokens` takes `scopes` + `expiresDays` + optional `project`
  (empty = server-wide), new `POST /api/mcp/tokens/update`; `POST /api/ha` handles real `rollback`
  and the `witness`/`witnessPhone` controls.
- Audit log `files/logs/mcp-audit.jsonl` (512 KB rotation) now also records dashboard/cluster
  security events (`Mcp.auditEvent`: token.create/update/revoke, ha.rollback, quick:<id>).

## Cluster & HA

- Pairing over mDNS (`_phoneserver._tcp`) + mTLS with pinned fingerprints; `/api/nodes/<id>/<rest>`
  proxy blocks `nodes/cluster/login/logout` between phones (1.0.46: exactly `cluster/commands` and
  `cluster/exec` are allowed through, both audited on the target).
- HA: per-app primary choice, lease terms, witness mode (1.0.46: `haWitnessPhone`'s reported term
  actually feeds `HaLeaseCore.Input.witnessTerm`), replication snapshots (AES-GCM via Keystore),
  and real rollback (1.0.46: `HaReplication.restoreLatest` restores the newest verified snapshot).

## Hidden / security-relevant components

- `ShizukuBridge`: Shizuku/root shell. 1.0.46: only fixed allowlisted commands from
  `ClusterCommandsCore` are ever run through it (`svc power reboot`), each with a timeout, gated on
  `granted()`, and audited; no free-form command reaches it from the cluster API.
- `AuthSecurity`: password guard (rate limit), constant-time token compare, browser-only checks.
- `SensitiveDataCore.redactLog`: secrets never reach notices/routine logs.
- Deploy hooks (`/hooks/`) authenticated by their own token/signature, not a session.

## Desktop companion & site

- `desktop/`: Rust (15 `.rs`), MacroPads + pairing + webcam; CI builds signed/unsigned archives.
- `site/`: static site (175 files), version stamped from `version.properties` by
  `tools/release-docs.mjs` on the `docs/release-<tag>` branch.

## Tests & CI

- 86 JVM test files (`app/src/test`) run by `./gradlew testFullDebugUnitTest`; 30 Node suites
  (`node --test tests/`) including the dashboard mock parity suite; 7 GitHub workflows —
  **Release** builds signed APKs (keystore `CN=Mecheri Abdellatif`) from a `v*` tag, runs the tests,
  and publishes with `docs/releases/<tag>.md` + SHA256SUMS.
