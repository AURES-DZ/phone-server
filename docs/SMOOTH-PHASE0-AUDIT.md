# SMOOTH × Phone Server — Phase 0 phone-side audit (REQ-20261223-163)

Date: 26 December 2026 · Scope: Phone Server (`my-main` only) · **Audit only: no product code changes.**
Spec baseline `1d3d934d8be6e5342a9b8d098c412bcb8abdc01b` is superseded as a working pin:
current audited baseline is local `62de641188f623ce98659b055c24906d42f99817` / remote `my-main`
`12c0432b505fa608e5344dde94ad098ac890cf4d` (tree `b940c1929b340bb05a91dd18c0817e5c1f3e6e52`,
CI Build `51955873804` success at audit capture).

## 1. Verified files at current HEAD

| File | Lines | Verified content |
|---|---|---|
| `app/src/main/java/dev/phoneserver/Mcp.kt` | 1740 | MCP server, token/account/certificate auth, streamable HTTP + legacy SSE, audit log |
| `app/src/main/java/dev/phoneserver/McpCore.kt` | 703 | Pure protocol helpers, protocol versions, tool catalog, scopes, gateway decisions |
| `app/src/main/java/dev/phoneserver/NotificationInbox.kt` | 447 | Notification inbox routes/access/policies/relay and listener service |
| `app/src/main/java/dev/phoneserver/NotificationRelayCore.kt` | 197 | Pure privacy relay rules (default deny, modes, redaction, dedup, rate, audit) |
| `app/src/main/java/dev/phoneserver/Notify.kt` | 651 | ntfy/Telegram/webhook delivery, history, quiet/cooldown routing |
| `app/src/main/java/dev/phoneserver/NotifyCore.kt` | 179 | Pure event catalog, severity, quiet hours, channels and digest rules |
| `app/src/main/java/dev/phoneserver/DashboardNotifyRoutes.kt` | 32 | notify/alerts/notifications/telemetry/provider route wiring |
| `app/src/main/java/dev/phoneserver/Cluster.kt` | 1197 | mTLS cluster identity, pairing, heartbeat, HA replication, `/cluster/*` handling |
| `app/src/main/java/dev/phoneserver/Http.kt` | 470 | One shared HTTP listener/compositor + `HttpMetrics` RED registry |
| `docs/guides/mcp.md`, `docs/guides/notifications.md` | present | User-facing MCP transport/auth/tools and ntfy/Telegram privacy/limits |
| `AGENTS.md`, `docs/AGENT-PROMPT.md`, `docs/EXECUTION-MASTER-LEDGER.md`, `docs/EXPERIENCE-MASTER-PLAN-2.0.md`, `docs/NOTES.md`, `docs/ROADMAP.md` | present | Governance/repo rules, resume ledger, UI plan, fault ledger and roadmap |

## 2. Actual HTTP routes and auth model

- **Dashboard HTTP (`Http` on `cfg.dashboardPort`, default 8800):** dashboard pages/assets and
  `/api/*` are served by `Dashboard.handle`; normal API uses the logged-in dashboard session
  cookie (or dashboard password Bearer where documented), with login/logout and rate limits.
  `/api/alerts` POST ingest is the explicit HMAC-gated exception; management stays session-gated.
- **Notifications/notify routes (`DashboardNotifyRoutes.kt`):**
  - `/api/notify/*` → `Notify.api` (event settings, history, send/test).
  - `/api/alerts/*` → `Alerts.api` (inbox/read/settings; ingest is HMAC per source).
  - `/api/notifications/*` → `NotificationInbox.handle`:
    GET `""`/`list`, `summary`, `access`, `policies`, `relay`, `relay/audit`;
    POST `dismiss`, `dismiss-all`, `open-access`, `policies`, `relay`.
  - GET `/api/telemetry/alerts`; POST `/api/phone/apps/notifications` (open notification settings);
    GET/PUT `/api/services-protection`; GET/PUT `/api/notify-policies`.
- **MCP routes (separate auth, off by default `cfg.mcpEnabled`):**
  - POST `/mcp` = Streamable HTTP JSON-RPC; GET `/mcp/sse` + POST `/mcp/messages` = older
    HTTP+SSE transport (SSE rejects certificate auth; needs Bearer session).
  - Auth accepts configured MCP main/scoped token `Authorization: Bearer`, account credential
    path, or — only when `mcpGatewayEnabled` and on the dedicated mTLS gateway port (default
    8446) — certificate fingerprint verdict (`CERT_OK`) with scopes re-intersected with the
    current level ceiling. Unsupported `mcp-protocol-version` returns 400 (allowed set in
    `McpCore.VERSIONS`); wrong tokens have per-address cooldown; rate limits and scoped-token
    last-used tracking apply.
  - MCP is audit-logged to `files/logs/mcp-audit.jsonl` (client, tool, args, result) and exposed
    through `GET /api/mcp/audit`; `verify_audit_log` checks the hash chain.
- **Cluster (`Cluster.kt`, mTLS port `ClusterState.PORT`):** mutual-TLS peer certificate
  required; paired fingerprints only; `/cluster/hello`, `/cluster/pair`, `/cluster/heartbeat`,
  `/cluster/ha/manifest`, `/cluster/ha/chunk`, `/cluster/members`, `/cluster/remove`,
  `/cluster/edition`, plus proxied `/api/cluster/...` control-center allowlist. Pairing/join
  review has discoverable/accept-joins toggles; paired phone has logged-in browser control.
- **Other listeners:** DoH loopback listener (`Doh.PORT`, loopback only); camera/media
  services have their own scoped routes. `HttpMetrics` records only fixed route/status classes
  (RED cardinality budget).

## 3. MCP transport and tool catalog

- **Transport:** Streamable HTTP (`POST /mcp`) and legacy HTTP+SSE (`GET /mcp/sse`,
  `POST /mcp/messages`); protocol versions are validated against `McpCore.VERSIONS`; sessions
  use a session id + token continuity check.
- **Tools (verified in `McpCore`):** status/services (`get_status`, `list_services`,
  `get_service_logs`, `restart_service`, `restart_server`), modules (`list_modules`,
  `module_action`, `install_apk`), deployments (`list_deployments`, `redeploy`), files/projects
  (`list_files`, `read_text_file`, `list_projects`, `list_project_files`, `read_project_file`,
  `write_project_file`, `apply_patch`, `search_project`, `run_command`), network/wake
  (`wake_on_lan`, `network_info`), updates/diagnostics/settings/jobs/audit
  (`list_updates`, `get_diagnostics`, `get_settings`, `set_settings`, `get_config`,
  `set_config`, `get_jobs`, `get_audit_log`, `verify_audit_log`), telemetry
  (`telemetry_report`), HA (`ha_status`, `cluster_status`, `set_ha`, `set_ha_single_active`,
  `ha_analyze`, `ha_recommend`), power/device (`power_status`, `set_power_profile`,
  `app_usage`, `app_control`, `shizuku_status`, `shizuku_grant`, `shizuku_shell`,
  `device_admin`), backups/update prefs (`backup_status`, `backup_make`, `set_update_prefs`),
  encrypted DNS. Write tools require `mcpAllowWrite` and/or scopes; unknown/unauthorised calls
  fail closed and are audited.

## 4. Notification privacy core (verified rules)

- **Relay (`NotificationRelayCore`)** is default OFF (`enabled=false`), empty allowlist means
  default-deny, unknown modes become OFF; modes `off`, `app_only`, `title_only` (default for
  newly allowed apps), `full`; `VISIBILITY_SECRET` drops body; group summaries/ongoing/
  foreground-service notifications are skipped; title/text pass `NotificationInboxCore.redact`
  and length caps before leaving the phone.
- **Privacy/transport:** dedup by key-hash + text-hash in 60 s window; per-package token bucket
  default 10/min (1–60); destinations `inbox`/`cluster`/`push`; receiver-side
  `acceptNotificationRelay` default OFF and `DEST_CLUSTER` only when accepted; audit record
  carries only package (redacted), mode, reason, destination, count — never title/body content.
- **Push (`NotifyCore`/`Notify`):** ntfy/Telegram channels; event catalog with severities
  (critical never silenced by quiet/cooldown); quiet hours; per-event channel routes; cooldown;
  digest; history limit 100 retained on the phone; webhook URL must be http(s) and bounded.
- **Inbox:** notification listener stores redacted entries with access/policy controls and
  pagination/summary routes; guides document limits (`docs/guides/notifications.md`).

## 5. Missing capabilities for `phoneserver-smooth/v1`

The registered SMOOTH brief (`REQ-20261223-163`: Smooth Windows taskbar fork + MCP + Phone
Server control via QR scan) requires a cross-device contract that does not exist yet:

1. **QR bootstrap / pairing endpoint** for a desktop Smooth client: no short-lived QR pairing
   ticket, no explicit user confirmation flow, no token bootstrap/rotation endpoint dedicated
   to Smooth (existing MCP tokens are manual copy; cluster pairing is Android mTLS only).
2. **`phoneserver-smooth/v1` protocol/contract**: no versioned JSON schema/capability manifest
   for desktop↔phone commands/events (status, notifications, modules, media/taskbar controls);
   no generated client contract or mock parity for Smooth.
3. **Desktop device registry/identity**: no paired-desktop record with name/icon/scopes/revocation
   separate from MCP tokens and Android cluster peers; no per-device audit/revoke UI.
4. **Outbound/live event delivery to desktop**: notifications currently go to Android inbox,
   ntfy/Telegram or cluster phones; no authenticated SSE/WebSocket/stream subscription for a
   Windows Smooth client with replay/ack and redaction enforcement.
5. **Granular scopes for Smooth actions**: MCP scopes are coarse read/write/project-oriented;
   no scoped allowlist for taskbar/control actions (e.g. status, restart service, notifications,
   media controls) or QR-session confirmation for sensitive actions.
6. **Smooth-specific dashboard/UI surface**: no Settings/Devices entry to view/revoke Smooth
   pairings, show QR code, connection health or capability status; no i18n strings for it.
7. **Desktop-side integration**: Smooth repository has no MCP client, phone pairing QR scanner,
   taskbar phone-server controls, or notification relay receiver yet (separate repo; no code
   changes made here in Phase 0).

## 6. Compatibility notes / constraints

- Reuse existing auth primitives; do not create a parallel unauthenticated channel. Smooth QR
  pairing should exchange a short-lived single-use ticket over an authenticated dashboard
  session + explicit owner confirmation, mint a scoped MCP/desktop credential, and remain
  revocable from the dashboard/MCP token UI.
- Keep MCP default OFF, `mcpAllowWrite` gate, Bearer/account/gateway-certificate precedence,
  protocol-version validation, rate limits, audit hash chain and legacy SSE compatibility
  unchanged unless a versioned additive extension is proven.
- Keep notification relay default-deny/redaction/receiver-off rules as the only path for
  desktop notification mirroring; never expose notification bodies in logs/audit or to
  unpaired clients. QR pairing must show what is shared before enabling relay.
- Phone-only boundaries stay: `my-main` only for Phone Server; Smooth upstream fork/signing
  belongs to the separate repository; no Phone Server code changes in Phase 0.
- Device/Windows/Chromium/QR end-to-end verification remains **BLOCKED / NOT VERIFIED** in this
  sandbox (no Windows Smooth runtime, no Android device/adb/emulator, no Chromium browser binary,
  no local builds/tests under RULE-031; CI is the gate).

## 7. Recommendation

Proceed to a bounded `phoneserver-smooth/v1` design/implementation phase in the phone repo
with: (a) QR ticket/pairing endpoints + paired-desktop registry migrated under existing
dashboard session auth; (b) scoped Smooth credential limited to explicit capabilities;
(c) notification/event stream with existing privacy core and receiver-off default;
(d) contract tests + mock parity + i18n; desktop Smooth client implementation stays in its own
repository. Phase 0 made **no product code changes**.
