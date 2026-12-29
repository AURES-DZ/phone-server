# Smooth Phase 1 — Phone-side Pairing & Paired-Device Registry Design Notes

Date: 2026-12-29 · Owner order: `REQ-20261229-006` Priority 1 ·
Refs: `docs/PHONE-SERVER-SECURITY.md` §3 (pairing hard gates), §8 (network), §9 (gates);
`docs/PHONE-SERVER-PROTOCOL.md` §5.1–5.3 (pairing/request/approval/registration),
§6.1 (pairing lifecycle), §5.13 (`AuthorizationScope`), §5.14 (`AuditRecord`);
`docs/PHONE-SERVER-PHASE1-TEST-PLAN.md` §3 pairing rules.

**Status: design notes only. No networking, QR rendering, GUI or product code
changes here.** Implementation of SMOOTH-1 (`/api/smooth/*` endpoints, pairing
ticket store, device registry, scoped credential lifecycle) happens in Priority
2, gated by this design + the Phase-1 acceptance checklist in
`docs/PHONE-SERVER-PHASE1-ACCEPTANCE.md`.

## 1. Goals (phone side)

- QR pairing bootstrap without a master token in the QR payload.
- A single-use pairing ticket bound to an authenticated dashboard session/account.
- TTL ≤ 5 minutes, rate-limited creation/scan, invalidated on first use.
- Explicit owner approval in the authenticated phone dashboard showing desktop
  name/fingerprint/requested scopes; denial/timeout invalidates the code.
- On approval only: issue a device-scoped, revocable credential
  (`is_master_token=false`) + `DeviceRegistration`.
- Dashboard surfaces paired-device list with revoke and rotate per desktop.
- Reuse existing dashboard auth/session primitives (`AuthSecurity`, `DashboardAuthRoutes`)
  and MCP-style audit; no parallel unauthenticated channel.
- `mcpEnabled` default OFF, `mcpAllowWrite` default false unchanged until
  additive Smooth routes are versioned and reviewed.

## 2. Existing primitives reused (no new auth model)

| Primitive | File | Use in this design |
|---|---|---|
| `AuthSecurity` (password budget, sessions, cooldown, `noteSuccess`) | `AuthSecurity.kt` | Gate pairing ticket creation + approve/revoke/rotate routes to authenticated dashboard sessions |
| `DashboardAuthRoutes` (`/api/dashboard/auth*` login/session/logout) | `DashboardAuthRoutes.kt` | Existing authenticated dashboard session used to bind pairing tickets |
| `CredentialVault` (0600 key materialization) | `CredentialVault.kt` | Secrets at rest for issued device-scoped credentials (if stored phone-side) |
| `McpCore` scoped-token matching + `SCOPES` closed catalog | `McpCore.kt` | Scope names modeled on closed catalog; intersection/re-intersection per request |
| `AuditCore` / `mcp-audit.jsonl` append-only audit hash chain | `AuditCore.kt` | Pairing request/approve/deny, register/revoke/rotate, auth failures audited |
| `Dashboard.kt` session cookie (`Authorization: Bearer <password>` / `HttpOnly; SameSite=Strict`) | `Dashboard.kt` | Pairing routes served under the existing dashboard session gate |

## 3. Scope catalog (closed, phone-side allowlist)

Modeled on `McpCore.SCOPES` + protocol §6 closed catalog. Only these names may
ever appear in `requested_scopes` / `approved_scopes` / `DeviceRegistration`:

- `status.read` — read-only phone/desktop status (default least privilege)
- `notifications.receive` — receive redacted notification events
- `notifications.send` — desktop → phone notification (opt-in, default deny)
- `commands.execute` — allowlisted desktop commands only (`status.get`,
  `notification.dismiss`, `notification.clear`, `media.transport`,
  `taskbar.restore`); requires explicit confirmation per command
- `mcp.invoke.read` — MCP read invocations through device-scoped credential
- `mcp.write` — MCP write; additionally gated by phone `mcpAllowWrite` (default
  false)

Rules:
- Approval must be a **subset** of requested scopes; never broader.
- Server re-intersects scopes with current policy on every request; revocation
  takes effect without restart (no offline forever-valid cache).
- Scopes are metadata-only in `DeviceRegistration`/`MCPIdentity`; no secret in
  registration records.

## 4. Pairing ticket lifecycle (single-use, TTL ≤ 5 min, rate-limited)

States: `pending` → (`approved` | `denied` | `expired` | `consumed`).

Fields (phone-side store, not in QR):

| Field | Rule |
|---|---|
| `ticket_id` | `pr_` prefixed ID (mirrors `PairingRequest.pairing_request_id`) |
| `pairing_code` | Opaque single-use code, 16–128 base64url chars; TTL ≤ 5 min |
| `session_id` | Bound to authenticated dashboard session/account |
| `client_nonce` | Random ≥ 16 bytes base64url; binds approval to this desktop attempt |
| `desktop_name`, `platform`, `device_fingerprint` | From QR/dashboard discovery info |
| `requested_scopes` | Closed catalog; default least privilege |
| `expires_at` | `sent_at + 300 s` max |
| `consumed_at` | Null until first use; invalidation atomic on approve/deny/timeout |
| `attempts` | Rate-limited creation/scan per peer + account |

Gate rules:
- Ticket created only from an authenticated dashboard session (session cookie).
- Creation/scan rate-limited per peer and per account (reuse `AuthSecurity`
  cooldown budget semantics).
- Pairing code is never logged, never returned after issuance, never in URLs/
  query strings, never in fixtures/audit/error details.
- Consumed atomically on first use (approve/deny/timeout) — replay →
  `expired`/`unauthenticated`.
- Denied/timeout: no device/credential created; ticket marked denied/expired.

## 5. QR payload (discovery info only)

The QR encodes only:
- Phone Server address/id, protocol version `phoneserver-smooth/v1`
- Short-lived single-use pairing code (opaque)
- Desktop app id / version (optional discovery)

Never: master token, dashboard password, long-lived secret, or any
credential.

## 6. Approval ceremony (authenticated dashboard UI)

Triggered when the desktop submits `PairingRequest`; phone dashboard shows:

- Desktop name, platform, `device_fingerprint` (`sha256:` + 64 hex)
- Requested scopes (closed catalog names)
- Notification-sharing defaults (all OFF by default)
- Explicit **Approve / Deny** buttons; no auto-approval; ceremony expiry ≤ 5 min

On approve:
1. Verify ticket pending, unexpired, session-bound; mark consumed.
2. Mint device-scoped credential: `credential_id` (`cred_`), one-time `secret`
   (returned once), `expires_at` ≤ 90 days, `rotation_due_at` ≤ `expires_at`,
   `is_master_token=false`.
3. Write `DeviceRegistration` (scopes = intersection of requested ∩ policy;
   `credential_id` metadata only, no secret).
4. Emit `PairingApproval` (`decision=approved`, `approved_scopes`, `device_id`,
   `credential` once) to desktop over the authenticated path.
5. Audit: `pairing.approve` + credential issued (ids only, no secret).

On deny:
1. Ticket marked denied; no device/credential/registration created.
2. Emit `PairingApproval` (`decision=denied`, `device_id=null`, `credential=null`,
   `approved_scopes=[]`) per `pairing_denied.json` fixture.
3. Audit: `pairing.deny`.

On timeout: ticket expired; desktop must re-scan/re-request.

## 7. Paired-device registry (dashboard list / revoke / rotate)

Dashboard surfaces (read-only list + actions per desktop):

| Action | Behavior |
|---|---|
| List | Paired devices: `device_id`, `name`, `fingerprint`, scopes, `registered_at`, `credential_expires_at`, `revoked_at` (null/active), state `connected/degraded/disconnected/revoked` |
| Revoke | `DeviceRegistration.revoked_at` set; credential wiped immediately on receipt; desktop stops connecting; audit `device.revoke` |
| Rotate | New `credential_id` + one-time `secret` returned once; `rotation_due_at` updated; old credential wiped on receipt; audit `device.rotate` |

No secret is ever displayed after issuance; rotation re-issues a one-time
secret through the same authenticated session.

## 8. Credential storage (phone-side, if any)

- Issued device-scoped credentials stored via `CredentialVault` (0600-equivalent
  protected material), never plaintext in config/logs/crash dumps/cli args.
- On `revoked_at` or rotation: wipe old credential immediately.
- Desktop-side storage (DPAPI / Credential Manager) is Smooth's concern per
  `docs/PHONE-SERVER-SECURITY.md` §3.4 — documented here as a non-goal for
  phone code.

## 9. Audit (required events, phone side)

Audited with the existing append-only `AuditRecord` hash chain
(`prev_hash`/`record_hash`; fixtures `audit_record.json`,
`audit_record_chained.json`):

- `pairing.request` (ticket created, ids/scopes only — no code)
- `pairing.approve` / `pairing.deny` / `pairing.timeout`
- `device.register` / `device.revoke` / `device.rotate`
- `auth.failure` (wrong session/rate-limit cooldown)
- `notification.forward` / `notification.drop` (package/mode/count only, no title/body)
- `command.execute` / `command.deny` / `command.fail`
- MCP invocation per existing MCP audit hash chain

Never in audit/logs/errors: tokens, pairing codes, credential secrets,
notification title/body, clipboard content, QR payload secrets. Error text
generic, bounded ≤ 2,048 bytes `details`.

## 10. Phase-1 gate checklist (from `PHASE1-ACCEPTANCE.md`)

- [x] Contract docs + fixtures mirrored byte-for-byte (this change)
- [x] Shared fixture validation tests green locally (`tests/smooth-phase1-fixture.test.cjs` 10/10; validator 719/0)
- [x] Pairing ticket design accepted: single-use, TTL ≤ 5 min, bound to
      authenticated dashboard session/account, rate-limited (this doc)
- [ ] Device-scoped credential design accepted (this doc); storage choice
      documented; Windows test plan defined (Smooth-side)
- [ ] Notification privacy gates mapped to `NotificationRelayCore`
  (Phase 2/3, not this change)
- [ ] Windows build/CI/screenshots plan — NOT VERIFIED on this Linux host

## 11. Honest status

- Verified here: design doc added; roadmap/NOTES/status indexes regenerated;
  full Node suite green; tests committed and pushed.
- NOT VERIFIED here: real device/browser/Windows pairing, QR render, DPAPI/
  Credential Manager behavior, end-to-end pairing flow — remain NOT VERIFIED
  until executed on Android/Windows hardware or CI runners.
