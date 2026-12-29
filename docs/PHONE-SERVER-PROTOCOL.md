# `phoneserver-smooth/v1` — Protocol contract (Phase 1)

Date: 2026-12-26 · Owner request: `REQ-20261223-163` · Repos: Smooth
(`AURES-DZ/smooth`, `integration/phone-server`) and Phone Server
(`AURES-DZ/phone-server`, `my-main`) · **Phase 1 is spec + fixtures only: no
networking or GUI implementation, no product code changes.**

Status: **DRAFT contract for review; not yet implemented.** Phase 2 may not
start until this contract, its golden fixtures and the security gates in
`docs/PHONE-SERVER-SECURITY.md` are accepted on both sides.

## 1. Scope and transport neutrality

`phoneserver-smooth/v1` defines the JSON message contract between a paired
Windows Smooth desktop and Phone Server. It covers pairing, device
registration, heartbeat/connection status, desktop/phone snapshots,
notifications (both directions), acknowledgements, desktop commands/results,
MCP identity/scopes and audit records.

The contract is **transport-neutral at the message layer**. Transport binding
is intentionally limited in v1:

- Smooth is the only initiator: outbound HTTPS/TLS to Phone Server, or an
  authenticated event stream carried over that TLS connection (SSE/WebSocket
  or long-poll chosen in Phase 2). Smooth listens on **no public network port**.
- Phone Server must not expose an unauthenticated callback to Smooth. Any
  future local bridge on Windows is loopback-only, opt-in and separately
  authenticated (Phase 5; not defined by a network listener here).
- Each message is one UTF-8 JSON object. Batch arrays are not used in v1;
  implementations may pipeline multiple messages over a stream.
- This document defines message semantics and validation. HTTP paths, SSE/
  WebSocket framing, header names and retry timers are Phase 2 additions and
  must not change any field defined here.

## 2. Golden fixtures (normative, mirrored across repos)

Normative example messages live in `docs/fixtures/phoneserver-smooth/v1/`
in this repository. The **same files, byte-for-byte**, must be copied to the
phone-server repository at the same relative path
(`docs/fixtures/phoneserver-smooth/v1/`) in its Phase 1 docs commit. Both
repositories' test suites must load these fixtures as shared contract tests
(eventually generated/validated identically on both sides).

- `MANIFEST.sha256` lists SHA-256 of every fixture; mirrors must match it.
- Fixtures are illustrative, synthetic data. They contain **no real token,
  secret, notification content or personal data**.
- The 15 core fixtures map one-to-one to the closed message types (§5);
  additional edge-case fixtures cover denial/revocation/degraded/desktop
  origin/confirmation/error paths and are listed in the fixture README.
- Phase-1 acceptance and mirror checklist: `docs/PHONE-SERVER-PHASE1-ACCEPTANCE.md`.
- A fixture is valid only if it validates against the rules in this document
  and matches the schema/validator implemented by both sides.

## 3. Common envelope

Every message has this top-level object (no other top-level keys are allowed
in v1; unknown top-level fields are rejected as `invalid_schema`):

```json
{
  "protocol": "phoneserver-smooth/v1",
  "type": "PairingRequest",
  "message_id": "msg_...",
  "sent_at": "2026-12-26T14:00:00Z",
  "correlation_id": "msg_...",
  "idempotency_key": "idem_...",
  "payload": {}
}
```

| Field | Type | Rules |
|---|---|---|
| `protocol` | string | Exact `phoneserver-smooth/v1`. Other values → `unsupported_protocol`. |
| `type` | enum | One of the 15 closed types in §5. Unknown → `unsupported_type`. |
| `message_id` | string | Stable prefixed UUIDv4, pattern in §4. Unique per message, never reused. |
| `sent_at` | string | ISO 8601 / RFC 3339 UTC, ends in `Z`, no numeric offset (§4). |
| `correlation_id` | string | Prefixed UUIDv4 message id of the causal message. For an initial unsolicited message it equals `message_id`; replies, acks and command results set it to the triggering `message_id`. |
| `idempotency_key` | string | `^[A-Za-z0-9][A-Za-z0-9._:-]{7,127}$`. Sender-generated and stable across retries of the same logical operation. Receivers keep a replay window of at least 24 h or the message `expires_at`, whichever is longer. |
| `payload` | object | Type-specific, non-null. Must satisfy the limits and closed enums in §4/§5. |

### 3.1 Ordering, retries and replay

- Retried messages **must** reuse `message_id`, `idempotency_key` and payload.
- A receiver that has already processed an `(idempotency_key, type)` pair
  returns the original outcome (or `duplicate` in an `EventAck`) and must not
  re-execute a command or re-deliver a notification.
- Same `idempotency_key` with a different payload/type → `conflict`.
- A message whose `sent_at` is in the future by more than 60 s, or whose
  `expires_at` is in the past, is rejected (`invalid_request` / `expired`).
- Out-of-order delivery is not assumed; each message carries enough
  correlation/sequence data to be handled independently.

## 4. Data types, IDs, time, limits and validation

### 4.1 Prefixed stable IDs

All entity identifiers are lowercase prefixed UUIDv4:

```
^(msg|pr|pa|reg|dev|hb|cs|snap|evt|ack|cmd|res|mcp|scp|aud|cred|err)_[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$
```

Prefixes: `msg` message, `pr` pairing request, `pa` pairing approval,
`reg` device registration, `dev` device/desktop identity, `hb` heartbeat,
`cs` connection status, `snap` snapshot, `evt` notification event, `ack`
event ack, `cmd` desktop command, `res` command result, `mcp` MCP identity,
`scp` authorization scope, `aud` audit record, `cred` credential metadata,
`err` error. IDs are opaque; never parse meaning from the UUID part.

Other identifiers: `pairing_code` and credential secrets are opaque
base64url strings (`^[A-Za-z0-9_-]{16,128}$`) that never appear in logs,
audit metadata, URLs or fixtures from real runs.

### 4.2 Time and expiry

- All timestamps are RFC 3339 UTC with a literal trailing `Z`, second or
  millisecond precision: `^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(\.\d{1,3})?Z$`.
  Local time, numeric offsets and non-UTC timestamps are rejected.
- Required expiry fields: `expires_at` on pairing requests/approvals,
  credentials, heartbeats, connection status, snapshots, notification events,
  desktop commands and command results (`CommandResult.expires_at` may be
  null only for terminal cached results? v1 requires a concrete expiry window
  for every message payload; see §5).
- Expired messages are rejected with `expired` and never executed/applied.
- Clocks: receiver allows at most 60 s skew for `sent_at`; expiry is judged by
  the receiver's clock.

### 4.3 Limits

Hard limits enforced before acting on a message:

| Item | Limit |
|---|---|
| Whole JSON message (UTF-8 bytes) | **65,536 bytes** max |
| JSON nesting depth | 16 max |
| Strings | 512 UTF-8 bytes unless a narrower field limit is specified; IDs ≤ 128 bytes |
| `NotificationEvent.title` | 256 UTF-8 bytes; `body` ≤ 2,048 UTF-8 bytes (empty allowed for `app_only`/`title_only`) |
| `NotificationEvent.link` | null or `https://` URL ≤ 2,048 bytes; never `javascript:`, `file:`, `data:` or `ms-` schemes from remote input |
| Snapshot arrays | `islands` ≤ 64; `allowed_packages` ≤ 256; `capabilities` ≤ 64; `scopes` ≤ 16 |
| Command `params` | ≤ 8,192 UTF-8 bytes; `CommandResult.result` ≤ 16,384 bytes |
| Audit `metadata` | ≤ 2,048 UTF-8 bytes; never notification bodies/tokens |
| Replay/idempotency cache | at least 24 h or message expiry; bounded per device |

Rejections: payload too large → `payload_too_large`; depth/parse failure →
`invalid_schema`; duplicate JSON keys → `invalid_schema`; NaN/Infinity is not
valid JSON and is rejected.

### 4.4 Enum validation and unknown-field policy

- **Closed enums** (protocol, type, modes, priorities, statuses, command
  actions, scope names, error codes, audit actions): an unknown value is
  rejected with `invalid_enum`; never coerced or ignored.
- **Unknown fields:** top-level envelope fields → rejected as
  `invalid_schema`. Unknown fields inside `payload` are **ignored** (not
  stored, logged or echoed) for additive forward compatibility within v1,
  **except** inside closed-enum values and `AuthorizationScope.name`, where an
  unknown value is `invalid_enum`. A future incompatible change requires a new
  protocol version.
- **Missing required fields** → `invalid_schema`. Null is allowed only where
  explicitly documented.
- **Duplicate keys** in JSON objects → `invalid_schema` (reject, do not take
  the last value).
- Receivers must fail closed on validation errors and must not partially
  apply a message.

### 4.5 Error schema

Any message of `type: "Error"` has payload:

```json
{
  "error_id": "err_...",
  "code": "scope_denied",
  "message": "Human-readable, no secrets or notification content",
  "retryable": false,
  "field": null,
  "details": {}
}
```

`code` is a closed enum:

`invalid_request`, `invalid_schema`, `invalid_enum`, `unsupported_protocol`,
`unsupported_type`, `unauthenticated`, `forbidden`, `scope_denied`,
`not_found`, `expired`, `replay_detected`, `conflict`, `rate_limited`,
`payload_too_large`, `unavailable`, `internal_error`.

`retryable` is a boolean hint; `details` is a bounded object (≤ 2,048 bytes)
and must never contain tokens, pairing codes, notification bodies or
credentials. Transport-level HTTP status mapping is Phase 2 but must not leak
the same sensitive data.

## 5. Message catalog (15 types)

Every message below uses the §3 envelope. Payload field tables are normative;
the fixture in `docs/fixtures/phoneserver-smooth/v1/` is the golden example.

### 5.1 `PairingRequest` (desktop → phone)

Initiates pairing after the user scans the Phone Server pairing QR/code. The
QR contains only a short-lived single-use pairing code and discovery info,
**never** a master token.

Payload:

| Field | Type | Rules |
|---|---|---|
| `pairing_request_id` | ID (`pr_`) | Stable request id |
| `pairing_code` | string | Opaque single-use code from QR/dashboard; 16–128 base64url chars; TTL ≤ 5 min on phone side; never logged |
| `client_nonce` | string | Random ≥ 16 bytes base64url; binds approval to this desktop attempt |
| `desktop` | object | `name` (≤ 64), `platform` = `windows`, `os_version` (≤ 128), `app_version` (≤ 32), `app_id` (≤ 128), `device_fingerprint` (`sha256:` + 64 hex) |
| `requested_scopes` | array of scope names | Closed scope catalog (§6); default least privilege; no duplicates |
| `expires_at` | timestamp | ≤ `sent_at` + 300 s |

No credential or master token is accepted in this message.

### 5.2 `PairingApproval` (phone → desktop)

Phone's explicit user decision. It must be requested from the authenticated
dashboard session and show desktop name/fingerprint and requested scopes to
the user.

Payload:

| Field | Type | Rules |
|---|---|---|
| `pairing_request_id` | ID (`pr_`) | Must match the pending request |
| `pairing_approval_id` | ID (`pa_`) | Stable approval id |
| `decision` | enum | `approved` or `denied` |
| `approved_scopes` | array of scope names | Subset of requested scopes; empty if denied; never imply broader scopes |
| `device_id` | ID (`dev_`) or null | Required when approved; null when denied |
| `credential` | object or null | Required when approved: `credential_id` (`cred_`), `secret` (one-time opaque string, returned once, stored via DPAPI/Credential Manager by desktop, never logged), `expires_at` (≤ 90 days from approval), `rotation_due_at` (≤ `expires_at`), `is_master_token` = false |
| `expires_at` | timestamp | ≤ `sent_at` + 300 s; approval ceremony expiry |

A denied approval must not create a device registration or credential.

### 5.3 `DeviceRegistration` (phone → desktop)

Authoritative non-secret registration record after approval, confirming the
desktop identity and scopes. Sent after `PairingApproval` and again on
registration metadata changes (scope change, rotation reminder, revocation
notice uses this type with `revoked_at` set).

Payload:

| Field | Type | Rules |
|---|---|---|
| `device_registration_id` | ID (`reg_`) | Stable registration record id |
| `device_id` | ID (`dev_`) | Stable desktop identity |
| `desktop` | object | `name`, `platform` = `windows`, `device_fingerprint` (same fields as request) |
| `phone` | object | `name`, `server_version`, `instance_id` (non-secret) |
| `scopes` | array of `AuthorizationScope` objects | Closed catalog (§6), with ids/grant expiry/revocation |
| `credential_id` | ID (`cred_`) | Metadata only; no secret |
| `credential_expires_at` | timestamp | Same as credential |
| `registered_at` | timestamp | |
| `revoked_at` | timestamp or null | Non-null means desktop must wipe credential on receipt and stop connecting |
| `expires_at` | timestamp | Registration freshness/read expiry; desktop re-requests status when expired |

### 5.4 `Heartbeat` (bidirectional)

Liveness and clock/sequence marker; interval 30 s (Phase 2 may tune within
10–60 s). Missed 3 intervals → `stale`/`disconnected`.

Payload:

| Field | Type | Rules |
|---|---|---|
| `heartbeat_id` | ID (`hb_`) | Stable id |
| `device_id` | ID (`dev_`) | Sender's paired desktop id |
| `sequence` | integer ≥ 0 | Monotonic per sender connection; resets only with new `connection_id` |
| `connection_id` | ID (`cs_`) | Current connection/session marker |
| `state` | enum | `connected`, `degraded`, `reconnecting` |
| `smooth_version` | string | Sender app version (desktop heartbeat; phone uses server version) — optional? required string ≤ 32, empty allowed if unknown |
| `last_event_ack_id` | ID (`ack_`) or null | Latest ack sent/received on this connection |
| `expires_at` | timestamp | `sent_at` + 90 s max |

No metrics are fabricated; optional numeric fields absent rather than invented.

### 5.5 `ConnectionStatus` (phone → desktop, and desktop → phone for local view)

Describes the active pairing connection health and stream hints without
secrets.

Payload:

| Field | Type | Rules |
|---|---|---|
| `status_id` | ID (`cs_`) | Stable status id |
| `device_id` | ID (`dev_`) | Paired desktop id |
| `state` | enum | `connected`, `degraded`, `disconnected`, `revoked` |
| `since` | timestamp | When this state began |
| `last_heartbeat_at` | timestamp or null | Last heartbeat seen |
| `heartbeat_interval_seconds` | integer | 10–60 |
| `stale_after_seconds` | integer | Must be ≥ 2 × interval, ≤ 180 |
| `stream` | object | `transport` enum `sse`/`websocket`/`long_poll`, `endpoint_hint` string (`/` path only, no token/query secret), `replay_supported` boolean, `last_event_id` ID (`evt_`) or null |
| `phone` | object or null | Non-sensitive summary: `name`, `server_version`, `online` boolean |
| `expires_at` | timestamp | ≤ `sent_at` + 90 s |

### 5.6 `DesktopSnapshot` (desktop → phone)

Bounded, non-secret summary for the phone dashboard/island. Never includes
notification titles/bodies, clipboard content, token, or raw window titles
unless a future explicitly scoped extension adds them.

Payload:

| Field | Type | Rules |
|---|---|---|
| `snapshot_id` | ID (`snap_`) | Stable snapshot id |
| `device_id` | ID (`dev_`) | |
| `captured_at` | timestamp | |
| `expires_at` | timestamp | ≤ `captured_at` + 60 s; consumers show stale honestly |
| `stale_after_seconds` | integer | 5–120 |
| `app_version` | string | Smooth version |
| `os` | object | `name` = `Windows 11` (or detected), `build` string, `arch` enum `x64`/`arm64`/`unknown` |
| `taskbar` | object | `guard_active` boolean, `hidden` boolean, `restore_available` boolean (never includes hide command semantics) |
| `notifications` | object | `permission` enum `allowed`/`denied`/`unknown`, `total` integer ≥ 0, `unread` integer ≥ 0 (counts only) |
| `agents` | object | `t3_present` boolean, `waiting`/`working`/`failed` counts ≥ 0; null if unavailable |
| `media` | object or null | `playing` boolean, optional `title`/`artist` only when configured to share; omit/null when unavailable |
| `islands` | array | ≤ 64 `{id, enabled}` where `id` is Smooth island id or `phone`; no metrics invented |
| `capabilities` | array of strings | Closed capability list advertised for this desktop; unknown names are ignored for display but cannot grant scopes |
| `redaction` | object | `profile` enum `default`/`minimal`, `notification_bodies_included` = false (must be false in v1) |

### 5.7 `PhoneSnapshot` (phone → desktop)

Bounded non-secret summary for Smooth's phone island/panel. Consumers must
honor `expires_at` and show stale/offline state rather than fake live numbers.

Payload:

| Field | Type | Rules |
|---|---|---|
| `snapshot_id` | ID (`snap_`) | |
| `device_id` | ID (`dev_`) | |
| `captured_at` | timestamp | |
| `expires_at` | timestamp | ≤ `captured_at` + 60 s |
| `stale_after_seconds` | integer | 5–120 |
| `phone` | object | `name`, `android_version` (string or null), `server_version` |
| `connectivity` | object | `state` enum `online`/`degraded`/`offline`, `transport` enum `sse`/`websocket`/`long_poll`, `wifi` boolean or null, `battery_percent` integer 0–100 or null |
| `notifications` | object | `inbox_unread` integer ≥ 0, `relay_enabled` boolean (default false), `relay_mode` enum `off`/`app_only`/`title_only`/`full`, `allowed_packages` array of app package strings ≤ 256 |
| `services` | object or null | `running`/`failed`/`degraded` integer ≥ 0 only when actually measured; omit/null otherwise |
| `mcp` | object | `enabled` boolean (default false), `protocol_versions` array of strings, `write_allowed` boolean (default false) |
| `capabilities` | array of strings | Closed capability list; display only, never grants scopes |
| `redaction` | object | `relay_audit_has_content` = false (must be false in v1) |

### 5.8 `NotificationEvent` (bidirectional; default deny)

Carries a redacted notification across devices under the receiver opt-in and
phone relay privacy policy. Origin/hop markers prevent loops.

Payload:

| Field | Type | Rules |
|---|---|---|
| `event_id` | ID (`evt_`) | Stable event id; also `correlation_id` target for ack |
| `device_id` | ID (`dev_`) | Sender's paired desktop id |
| `origin` | enum | `phone` or `desktop` (device class that first created the event) |
| `hop` | integer | Starts at 1; incremented on each forwarding; **never** re-emit an event to its origin or when `hop > max_hops` |
| `max_hops` | integer | 1–4 (v1 default 2) |
| `source` | enum | `phone_relay`, `smooth_windows`, `test` |
| `created_at` | timestamp | |
| `expires_at` | timestamp | ≤ `created_at` + 600 s; expired events are dropped, not displayed |
| `privacy` | object | `mode` enum `off`/`app_only`/`title_only`/`full`; `mode` must not be `off` for an emitted event; `policy` enum `allowlist`/`user_forward`/`test`; `redacted` boolean (must be true unless mode=full with explicit policy); `redaction_version` integer ≥ 1; `receiver_opt_in` must be true |
| `package` | string | Phone package name or desktop app id/AUMID; ≤ 256 bytes; never hidden from allowlist check |
| `app_name` | string | Display name ≤ 128 bytes |
| `title` | string | ≤ 256 bytes; empty allowed for `app_only`; must be redacted per mode |
| `body` | string | ≤ 2,048 bytes; empty for `app_only`/`title_only`; secret notifications must be dropped before emission |
| `priority` | enum | `low`, `normal`, `high`, `critical` |
| `posted_at` | timestamp | Original notification time |
| `dedup_key` | string | `sha256:` + 64 hex over policy-scoped key/title/text; dedup window 60 s |
| `link` | string or null | Only `https://`; never `ms-`, `file:`, `javascript:` |
| `action` | object | `{ "kind": "none" | "open_app" | "open_link", "target": string|null }`; `target` must be null for `none`, or `link` for `open_link`; no arbitrary command target |
| `redaction` | object | `mode` (same as privacy), `fields_removed` array of enum `body`/`title`/`sender`/`link`, `dropped` boolean (must be false if emitted) |

Secret/private notifications (`VISIBILITY_SECRET`) are **never** emitted, even
with `mode=full`. Rate limits, allowlist and audit are enforced by Phone
Server's `NotificationRelayCore`.

### 5.9 `EventAck` (receiver → sender)

Acknowledgement for an event, command-status query or snapshot receipt.

Payload:

| Field | Type | Rules |
|---|---|---|
| `ack_id` | ID (`ack_`) | Stable ack id |
| `event_id` | ID (`evt_`) or null | Required when acking `NotificationEvent` |
| `ref_message_id` | ID (`msg_`) | `message_id` of the acknowledged message |
| `status` | enum | `accepted`, `duplicate`, `rejected`, `expired` |
| `received_at` | timestamp | |
| `expires_at` | timestamp | ≤ `received_at` + 600 s |
| `error_code` | error enum or null | Required when `rejected`/`expired`; one of §4.5 codes |

### 5.10 `DesktopCommand` (phone → desktop)

A bounded, allowlisted action targeted at a paired desktop. Remote commands
must not be enabled before Phase 2 security gates; unknown actions are
rejected, never interpreted.

Payload:

| Field | Type | Rules |
|---|---|---|
| `command_id` | ID (`cmd_`) | Stable id; also idempotency key scope |
| `device_id` | ID (`dev_`) | Target paired desktop |
| `issued_at` | timestamp | |
| `expires_at` | timestamp | `issued_at` + 5–300 s max; expired commands never execute |
| `action` | enum | `status.get`, `notification.dismiss`, `notification.clear`, `media.transport`, `taskbar.restore` |
| `required_scope` | scope name | Must be declared in action table below and present on device |
| `params` | object | Action-specific; ≤ 8 KiB; unknown keys for the action rejected as `invalid_schema` |
| `origin` | enum | `phone_dashboard`, `phone_mcp`, `phone_automation` |
| `confirmation` | object or null | Required for `media.transport` and `taskbar.restore`: `{ "confirmed_by": string, "channel": "dashboard" | "mcp", "confirmed_at": timestamp }`; `taskbar.restore` only triggers existing local restore, never hide or guard changes |

Action table (closed):

| Action | Required scope | Params | Result |
|---|---|---|---|
| `status.get` | `status.read` | `{}` | `DesktopSnapshot` summary or status object |
| `notification.dismiss` | `notifications.receive` | `{ "local_note_id": string (≤128) }` dismisses only Smooth's mirrored entry, never arbitrary Windows IDs | `{ "dismissed": boolean }` |
| `notification.clear` | `notifications.receive` | `{}` clears Smooth's mirrored list only | `{ "cleared": integer ≥ 0 }` |
| `media.transport` | `commands.execute` | `{ "action": "play_pause" | "next" | "previous" }` | `{ "performed": boolean, "player": string|null }` |
| `taskbar.restore` | `commands.execute` | `{}` invokes the existing `--restore` safety path; never hides taskbar, never alters/kills guard | `{ "restore_available": boolean, "guard_active": boolean }` |

### 5.11 `CommandResult` (desktop → phone)

Payload:

| Field | Type | Rules |
|---|---|---|
| `result_id` | ID (`res_`) | Stable result id |
| `command_id` | ID (`cmd_`) | Correlates to the command |
| `device_id` | ID (`dev_`) | Executing desktop |
| `started_at` | timestamp | |
| `completed_at` | timestamp | |
| `expires_at` | timestamp | ≤ `completed_at` + 600 s |
| `status` | enum | `ok`, `denied`, `failed`, `expired`, `unsupported` |
| `result` | object or null | Action-specific bounded object; null when failed/denied |
| `error` | error object or null | `{ "code": error enum, "message": string }`; required when status != `ok`; no secrets |
| `duration_ms` | integer ≥ 0 | Execution duration; never fabricated |

`denied` requires an audit record (`command.denied`); `ok` writes
`command.executed`. Duplicate `command_id` returns the cached result with the
same `result_id`, never re-executes.

### 5.12 `MCPIdentity` (phone → desktop / registration metadata)

Metadata for the desktop's scoped MCP identity used by the Phase 5 local
bridge. It never contains a bearer token or master token; real credentials live
only in Windows credential storage. `is_master_token` must be `false`.

Payload:

| Field | Type | Rules |
|---|---|---|
| `identity_id` | ID (`mcp_`) | Stable identity id |
| `device_id` | ID (`dev_`) | Bound desktop identity |
| `subject` | string | `desktop:<device_id>` |
| `issuer` | string | `phoneserver` |
| `audience` | string | `phoneserver-mcp` |
| `credential_id` | ID (`cred_`) | Metadata reference only; secret never sent here |
| `credential_kind` | enum | `device_scoped` only in v1 |
| `is_master_token` | boolean | Must be `false` |
| `scopes` | array of `AuthorizationScope` | Nested scope objects |
| `protocol_versions` | array of strings | Supported MCP protocol versions |
| `write_allowed` | boolean | Defaults false; requires phone `mcpAllowWrite` and `mcp.write` scope |
| `issued_at` | timestamp | |
| `expires_at` | timestamp | ≤ `issued_at` + 90 days |
| `revoked_at` | timestamp or null | Non-null → desktop must discard identity/credential |

### 5.13 `AuthorizationScope`

Reusable scope object (also nested in `DeviceRegistration` and `MCPIdentity`):

| Field | Type | Rules |
|---|---|---|
| `scope_id` | ID (`scp_`) | Stable grant record id |
| `name` | enum | Closed catalog below |
| `risk` | enum | `read`, `write`, `sensitive` |
| `constraints` | object | Bounded (≤ 1 KiB); allowed keys by scope: `packages` array ≤ 256, `rate_per_minute` integer 1–60, `max_hops` 1–4, `allowed_actions` array for `commands.execute`; unknown constraint keys rejected |
| `granted_at` | timestamp | |
| `expires_at` | timestamp | ≤ `granted_at` + 90 days |
| `revoked_at` | timestamp or null | Revoked scopes are ignored/deny |

Closed scope catalog:

| Scope name | Risk | Meaning / default |
|---|---|---|
| `status.read` | read | Read connection status/snapshots/status command; least privilege |
| `notifications.receive` | read | Receive `NotificationEvent` and dismiss/clear Smooth mirrors; still requires phone relay allowlist + desktop receiver opt-in (default off) |
| `notifications.send` | read | Forward Smooth Windows notifications to phone inbox; requires explicit local opt-in (default off) |
| `commands.execute` | sensitive | Execute allowlisted `DesktopCommand` actions; per-action confirmation; never shell/arbitrary code |
| `mcp.invoke.read` | read | Invoke phone MCP read tools through local bridge (Phase 5) |
| `mcp.write` | sensitive | Invoke phone MCP write tools; requires phone `mcpAllowWrite` + local confirmation; never master token |

Unknown scope names in `requested_scopes` are rejected (`invalid_enum`).
Approval can only reduce, never expand, the requested set.

### 5.14 `AuditRecord`

Tamper-evident audit entry. Must never contain notification title/body,
clipboard content, tokens, pairing codes or credential secrets.

Payload:

| Field | Type | Rules |
|---|---|---|
| `audit_id` | ID (`aud_`) | Stable id |
| `occurred_at` | timestamp | |
| `actor` | object | `{ "type": "desktop" | "phone_user" | "mcp" | "system", "id": string (≤128) }` |
| `action` | enum | `pairing.requested`, `pairing.approved`, `pairing.denied`, `device.registered`, `device.revoked`, `credential.rotated`, `auth.failed`, `notification.forwarded`, `notification.dropped`, `notification.acknowledged`, `command.executed`, `command.denied`, `command.failed`, `mcp.invoked`, `audit.verified` |
| `outcome` | enum | `allowed`, `denied`, `failed` |
| `device_id` | ID (`dev_`) or null | |
| `correlation_id` | ID (`msg_`) or null | |
| `target_id` | string or null | Command/event/identity/scope id (no content) |
| `metadata` | object | Bounded ≤ 2 KiB; only non-sensitive fields such as scope name, reason code, mode, count |
| `prev_hash` | string or null | `sha256:` + 64 hex of previous record (null for genesis) |
| `record_hash` | string | `sha256:` + 64 hex of canonical record excluding `record_hash` |

`record_hash` canonicalization: UTF-8 JSON of the `AuditRecord` payload
excluding `record_hash`, keys sorted lexicographically, no whitespace
(`separators=(",", ":")`), then `sha256:`. Hash chain verification algorithm
is defined in the security document; both sides must treat audit log writes as
append-only and verify chain on read.

### 5.15 `Error`

Payload as in §4.5; used for protocol/auth/validation errors. `Error` is
never used to carry notification content or command results.

## 6. State machines and lifecycle (Phase 1 contract)

### 6.1 Pairing

1. User opens Phone Server dashboard (authenticated session) and requests a
   Smooth pairing QR. Phone Server creates a short-lived single-use pairing
   code (TTL ≤ 5 min, rate-limited, bound to the phone account/session).
2. Desktop scans/copies code, generates a fresh `client_nonce`, and sends
   `PairingRequest` over pinned/validated TLS.
3. Phone Server validates code (unused, unexpired, not revoked), desktop
   fingerprint and requested scopes, and displays an explicit approval prompt
   in the authenticated dashboard. No auto-approval in v1.
4. On `approved`, Phone Server atomically consumes the code, creates
   `device_id` + scoped credential (never master token), returns
   `PairingApproval`, then emits `DeviceRegistration`. Desktop verifies
   `client_nonce`/`pairing_request_id`, stores credential via DPAPI/Credential
   Manager, discards any plaintext copies, and connects with the device-scoped
   credential only.
5. On `denied`/timeout, Phone Server consumes/invalidates the code and issues
   no credential. Desktop shows denial; no retry with same code.
6. Any pairing attempt failure is rate-limited and audited (`auth.failed` /
   `pairing.*`).

### 6.2 Connection and heartbeat

1. Desktop opens outbound TLS connection using device-scoped credential;
   never sends master token.
2. Both sides send `Heartbeat` every 30 s; missed 3 → `ConnectionStatus`
   `degraded`/`disconnected`; `expired` snapshots are shown stale.
3. Reconnect uses credential until `revoked_at` or `credential.expires_at`;
   revoked → desktop deletes credential and stops. Rotation issues a new
   credential id/secret via authenticated channel, revoking old id.

### 6.3 Notifications

1. Default state: relay default OFF on phone, desktop receiver opt-in OFF;
   no `NotificationEvent` flows until both sides explicitly enable and phone
   allowlist matches package.
2. Phone relay applies `NotificationRelayCore` privacy rules (mode, default
   deny, secret drop, redaction, dedup 60 s, rate 10/min/packages bucket
   default) and emits `NotificationEvent` with `hop=1`, `origin=phone`.
3. Desktop validates expiry/privacy/redaction/allowlist/receiver opt-in,
   displays locally (pill/home only, respect DND/focus/mute), returns
   `EventAck` (`accepted`/`duplicate`/`rejected`/`expired`).
4. Desktop → phone uses the same `NotificationEvent` type with
   `origin=desktop`, local explicit opt-in, and `notifications.send` scope;
   phone receiver policy/allowlist applies symmetrically.
5. Loop prevention: never forward an event back to its `origin`; increment
   `hop` on any bridge; drop when `hop > max_hops`; dedup by `dedup_key` for
   at least 60 s; event expires ≤ 10 min.

### 6.4 Commands and MCP

1. `DesktopCommand` is delivered only after Phase 2 security gates; action
   must be in allowlist, scope present, not revoked/expired, confirmation
   present where required, `idempotency_key` unique.
2. Desktop executes only allowlisted action locally, returns `CommandResult`
   and writes audit record. Unknown action/param → reject (`unsupported`/
   `invalid_schema`) and audit `command.denied`.
3. MCP tools are invoked only on phone side through existing MCP auth/scopes;
   desktop bridge holds device-scoped credential (`MCPIdentity`,
   `is_master_token=false`) and never relays arbitrary shell commands.
   `mcp.write` requires phone `mcpAllowWrite` + local confirmation.

## 7. Backward/forward compatibility

- `phoneserver-smooth/v1` is exact; no silent v2 fallback. Unknown `type` or
  `protocol` rejected.
- Additive optional fields inside payloads are ignored by old receivers; a
  new closed-enum value is not additive and requires a new protocol version.
- Fixtures are versioned with the contract; changing a fixture field is a
  contract change requiring review and a coordinated update in both repos and
  `MANIFEST.sha256`.
- Both repos must run identical fixture validation tests before Phase 2 goes
  live. Until then, Phase 2 implementation must remain behind a disabled flag
  and no remote commands may be executed.

## 8. Phase 1 non-goals / open items for Phase 2

- Concrete HTTP endpoints/headers/status codes, SSE/WebSocket framing,
  message signing vs bearer credential transport, TLS pinning/cert details,
  exact QR payload format and QR expiry UI, rotation ceremony details, replay
  cache storage, Windows DPAPI/Credential Manager API calls, local bridge
  transport and phone-side schema implementation.
- No product code, no Windows build, no screenshots, no network listener in
  Phase 1; Windows build/screenshots and live pairing remain **NOT VERIFIED**
  on the Linux audit host.
