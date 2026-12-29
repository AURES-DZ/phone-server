# Phase 1 shared contract test plan — `phoneserver-smooth/v1`

Date: 2026-12-26 · Owner request: `REQ-20261223-163` / `REQ-20261223-178` ·
Scope: **specification only (no product code, no networking before Phase-2
gates).**

Both repositories (`AURES-DZ/smooth` and `AURES-DZ/phone-server`) must
implement the same fixture-driven contract tests against
`docs/fixtures/phoneserver-smooth/v1/` before Phase 2 begins. The fixture
files are the single source of truth; tests must load them from disk, not
inline copies.

## 1. Mirror verification tests

1. Copy all fixture files + `README.md` + `MANIFEST.sha256` byte-for-byte.
2. Run `sha256sum -c MANIFEST.sha256` in the fixture directory; all 32 JSON
   entries must report `OK`.
3. Compare fixture directory hashes between repos (same file list, same
   hashes) in CI or a documented check.
4. Fail if any fixture contains a real-looking secret/token (only
   `*_EXAMPLE_ONLY_*` placeholders allowed) or personal data.

### Cross-repo mirror commands

Run from the `AURES-DZ/phone-server` checkout (`my-main`) after copying the
three docs (`PHONE-SERVER-PROTOCOL.md`, `PHONE-SERVER-SECURITY.md`,
`PHONE-SERVER-PHASE1-ACCEPTANCE.md`, `PHONE-SERVER-PHASE1-TEST-PLAN.md`) and
the fixture directory:

```bash
cd docs/fixtures/phoneserver-smooth/v1
sha256sum -c MANIFEST.sha256            # expect 32 OK lines, exit 0
test "$(ls *.json | wc -l)" -eq 32
sort MANIFEST.sha256 | sha256sum        # compare this digest on both repos
```

The Smooth side records the same digest from its own fixture directory; the
two digests must match exactly. Any mismatch blocks Phase 2.

### Shared validator (reference implementation)

`scripts/validate_contract_fixtures.py` (stdlib-only, in this repo) is the
reference implementation of this test plan: copy it byte-for-byte to the same
path in `AURES-DZ/phone-server` and run from repo root:

```bash
python3 scripts/validate_contract_fixtures.py
```

Expected output on this commit set: `719 checks, 0 failure(s)` plus
`ALL FIXTURES VALID (32/32 manifest OK, ...)`. Exit code must be 0 on both
repos. It validates manifest hashes, the common envelope, every per-type
payload (15 validators), the audit-record hash chain, and the negative cases
in §4. It does **not** implement transports, credentials or any product
behavior — Phase 2 code must not start from it.

## 2. Envelope validation tests (all 32 fixtures)

For every fixture:

- `protocol == "phoneserver-smooth/v1"`.
- `type` is in the closed 15-type enum and matches the fixture's payload
  schema.
- `message_id` and `correlation_id` match the prefixed UUIDv4 pattern.
- `sent_at` is RFC 3339 UTC ending in `Z`; no numeric offset/local time.
- `idempotency_key` matches `^[A-Za-z0-9][A-Za-z0-9._:-]{7,127}$`.
- Unknown top-level fields are rejected as `invalid_schema` (test with an
  extra top-level key).
- Unknown payload fields are ignored (test with an extra payload key); but
  unknown closed-enum values are rejected as `invalid_enum`.
- Duplicate JSON keys are rejected as `invalid_schema`.
- Whole message > 65,536 bytes → `payload_too_large`.
- Nesting depth > 16 → `invalid_schema`.

## 3. Per-type positive tests (32 fixtures)

| Fixture(s) | Assertions |
|---|---|
| `pairing_request.json` | `pairing_code`/`client_nonce` present, TTL ≤ 300 s, `desktop.platform=windows`, requested scopes in closed catalog |
| `pairing_approval.json` | approved scopes ⊆ requested; `credential.is_master_token=false`; device id present |
| `pairing_denied.json` | `decision=denied`; no device id; no credential; empty scopes |
| `device_registration.json` | non-secret record; scopes are `AuthorizationScope` objects; `revoked_at=null` |
| `device_registration_revoked.json` | `revoked_at` non-null → desktop must wipe credential and stop |
| `heartbeat.json` | sequence ≥ 0, interval/expiry bounds, state `connected` |
| `heartbeat_degraded.json` | state `degraded` accepted; stale/expiry semantics preserved |
| `connection_status.json` | transport in `sse`/`websocket`/`long_poll`; `endpoint_hint` is a path with no secret/query token; stale_after ≥ 2× interval |
| `desktop_snapshot.json` | `redaction.notification_bodies_included=false`; counts only, no titles/bodies; `taskbar` booleans only |
| `phone_snapshot.json` | relay default `enabled=false`/`mode=off`; `redaction.relay_audit_has_content=false`; nullable metrics remain null not invented |
| `notification_event.json` | `origin=phone`, `hop=1`, `max_hops=2`, `mode=title_only`, `body=""`, `receiver_opt_in=true`, `expires_at` ≤ created+600 s, dedup `sha256:` |
| `notification_event_desktop.json` | `origin=desktop`, `source=smooth_windows`, `mode=app_only`, title/body removed, no re-forward to origin |
| `notification_event_full.json` | `mode=full`, `policy=user_forward`, `redacted=false` only with explicit policy; no secret visibility |
| `event_ack.json` | status `accepted`, matching `event_id`/`ref_message_id`, expiry ≤ received+600 s |
| `event_ack_duplicate.json` | status `duplicate`, no re-display/re-execution |
| `event_ack_rejected.json` | status `expired` requires `error_code=expired` |
| `desktop_command.json` | action `notification.dismiss`, scope `notifications.receive`, params bounded, confirmation null allowed |
| `desktop_command_status_get.json` | read-only action, scope `status.read`, params `{}` |
| `desktop_command_clear.json` | action `notification.clear`, scope `notifications.receive` |
| `desktop_command_media_transport.json` | confirmation present with dashboard/mcp channel + timestamp; action enum valid |
| `desktop_command_taskbar_restore.json` | confirmation present; only safe restore action, never hide/guard-kill |
| `command_result.json` | `status=ok`, result object, error null, duration ≥ 0 |
| `command_result_denied.json` | `status=denied`, result null, error code present; audit `command.denied` expected |
| `command_result_unsupported.json` | `status=unsupported`, result null, error present |
| `mcp_identity.json` | `is_master_token=false`, `credential_kind=device_scoped`, `write_allowed=false`, scopes nested objects, credential secret absent |
| `authorization_scope.json` | scope name in closed catalog, risk/constraints allowed keys, `revoked_at=null` |
| `authorization_scope_revoked.json` | `revoked_at` non-null → scope must deny |
| `audit_record.json` | genesis `prev_hash=null`; `record_hash` matches canonical SHA-256; no title/body/token fields |
| `audit_record_chained.json` | `prev_hash` equals `audit_record.json` `record_hash`; `record_hash` matches canonical SHA-256 |
| `error.json` | `code=scope_denied`, bounded `details`, `field` present |
| `error_unsupported_protocol.json` | `code=unsupported_protocol`, `retryable=false` |
| `error_replay_detected.json` | `code=replay_detected`, bounded details |

## 4. Negative/security tests (must pass before Phase 2)

- **Protocol/type:** wrong `protocol` → `unsupported_protocol`; unknown
  `type` → `unsupported_type`.
- **Enums:** unknown scope/mode/action/error code → `invalid_enum`.
- **Expiry/clock:** expired pairing code/command/event → `expired`; future
  `sent_at` > 60 s → `invalid_request`.
- **Idempotency/replay:** duplicate command with same key → cached result,
  no re-execute; same key with different payload → `conflict`; replay beyond
  cache window → `replay_detected`.
- **Pairing:** reuse consumed pairing code → `expired`/`unauthenticated`;
  deny/timeout creates no device/credential; approved scopes must be subset
  of requested; no master token accepted/returned.
- **Scope/revocation:** missing/revoked scope → `scope_denied`; revoked device
  registration → credential wipe and connection stop.
- **Notification privacy:** default relay off/default deny; empty allowlist
  denies all; secret visibility dropped before emission; `app_only` has empty
  title/body; `title_only` empty body; rate/dedup enforced; audit has no
  title/body.
- **Loop prevention:** never forward back to origin; `hop` increment; drop at
  `hop >= max_hops` or `hop > max_hops`; duplicate `dedup_key` within 60 s
  returns `duplicate`.
- **Command safety:** unknown action/params → `unsupported`/`invalid_schema`;
  missing confirmation for media/taskbar → `denied`; expired command → no
  execution; taskbar restore only safe local path; no hide/guard-kill/shell.
- **Limits:** oversized message/body/title/params → `payload_too_large`;
  invalid UTF-8/duplicate keys → `invalid_schema`; no partial apply.
- **Audit chain:** tampered record hash/prev_hash → verification fails
  closed; no sensitive content in metadata/error messages.
- **Windows-only gates:** real DPAPI/Credential Manager storage, taskbar guard
  kill-safety, notification listener behavior, build/clippy/tests and
  screenshots are **NOT VERIFIED** on the Linux audit host; they must be run
  on Windows CI/hardware before Phase 2 is declared verified.

## 5. Exit criteria for Phase 1

- [ ] Both repos mirror docs + 32 fixtures + manifest with matching hashes.
- [ ] Positive + negative contract tests pass on both sides.
- [ ] Phase 2 entry gates in `docs/PHONE-SERVER-PHASE1-ACCEPTANCE.md` checked.
- [ ] No product code/network implementation merged before these gates.
