# Phase 1 acceptance checklist — `phoneserver-smooth/v1` contract

Date: 2026-12-26 · Owner request: `REQ-20261223-163` / `REQ-20261223-178` ·
Scope: **docs + fixtures only; no networking or GUI implementation before
Phase-2 gates.**

This checklist is the gate between Phase 1 (contract) and Phase 2
(pairing/connection). It references `docs/PHONE-SERVER-PROTOCOL.md`,
`docs/PHONE-SERVER-SECURITY.md`,
`docs/PHONE-SERVER-PHASE1-TEST-PLAN.md`, and the normative fixtures under
`docs/fixtures/phoneserver-smooth/v1/`.

Fixture mirror digest on the Smooth side (CHECK with `sort MANIFEST.sha256 |
sha256sum` in the fixture directory):
`f0d082f1f942424e52d73eadb0f75c682aa9262270e4f2270e90e7745fe3c6bf`.

## 1. Contract artifacts (Smooth side — done)

| Artifact | State | Evidence |
|---|---|---|
| `docs/PHONE-SERVER-PROTOCOL.md` | present | envelope + 15 message types, limits, enums, errors, state machines |
| `docs/PHONE-SERVER-SECURITY.md` | present | threat model, pairing/credential/privacy/loop/audit/guard/no-inbound-port gates |
| Golden fixtures (32 JSON) | present | 15 representative + 17 edge-case/command/audit fixtures, all envelope `type`s covered |
| `MANIFEST.sha256` | present | `sha256sum -c` = 32/32 OK |
| Fixture README + mirror contract | present | byte-for-byte mirror requirement to phone-server repo |

No product code, network listener, QR implementation, DPAPI code or Windows
UI was added in Phase 1.

## 2. Phone-side mirror (pending, owned by phone session/repo)

Required before Phase 2 implementation starts:

1. Copy `docs/PHONE-SERVER-PROTOCOL.md`, `docs/PHONE-SERVER-SECURITY.md`,
   `docs/PHONE-SERVER-PHASE1-ACCEPTANCE.md`, `docs/PHONE-SERVER-PHASE1-TEST-PLAN.md`,
   `scripts/validate_contract_fixtures.py` and the **entire**
   `docs/fixtures/phoneserver-smooth/v1/` directory byte-for-byte into
   `AURES-DZ/phone-server` (`my-main`), preserving `MANIFEST.sha256`; verify
   with `sha256sum -c MANIFEST.sha256` and
   `python3 scripts/validate_contract_fixtures.py` (expect 719 checks, 0
   failures).
2. Add shared fixture validation tests on both sides that load every
   `*.json` fixture, assert the envelope fields, IDs, UTC timestamps, closed
   enums, limits and `record_hash` canonicalization, and assert failure on
   tampered/missing fields.
3. Keep `mcpEnabled` default OFF, `mcpAllowWrite` default false and existing
   MCP/SSE/audit behavior unchanged until additive Smooth routes are
   versioned and reviewed.
4. Add phone dashboard pairing/approval/device-list/revoke/rotate design
   notes (routes, session auth, rate limits, single-use TTL ≤ 5 min,
   QR payload without master token) as the Phase 2 prerequisite.

## 3. Phase 2 entry gates (must be checked before any networking code)

- [ ] Contract docs + fixtures mirrored and hash-verified on both repos.
- [ ] Shared validation tests green on both repos (when code tests exist).
- [ ] Pairing ticket design accepted: single-use, TTL ≤ 5 min, bound to
      authenticated dashboard session/account, rate-limited, explicit user
      approval showing desktop name/fingerprint/scopes, denial/timeout
      invalidates code.
- [ ] Device-scoped credential design accepted: not master token, revocable
      from dashboard, rotation, scoped intersection per request; storage
      choice documented (DPAPI or Credential Manager) and Windows test plan
      defined.
- [ ] Notification privacy gates mapped one-to-one to `NotificationRelayCore`
      (default off/default deny, modes, secret drop, redaction, dedup 60 s,
      rate default 10/min/package, audit without content); desktop receiver
      opt-in default off.
- [ ] Loop-prevention/expiry/replay rules validated against edge-case
      fixtures (`pairing_denied`, `device_registration_revoked`,
      `heartbeat_degraded`, `notification_event_desktop`,
      `desktop_command_taskbar_restore`, `command_result_denied`,
      `event_ack_rejected`, `error_unsupported_protocol`).
- [ ] Command allowlist/confirmation reviewed; `taskbar.restore` only safe
      path, no remote hide/guard-kill/shell; guard restore mechanism unchanged.
- [ ] No public inbound port on Smooth; local bridge (Phase 5) loopback-only
      and opt-in; TLS validation/no cleartext.
- [ ] Windows build/CI/screenshot plan exists; until executed on Windows they
      remain **NOT VERIFIED** on this Linux host.

## 4. Open Phase-2 design decisions (not blocking Phase 1 docs)

1. Concrete HTTP routes/headers/status mapping and SSE/WebSocket/long-poll
   framing.
2. Exact QR payload format/discovery info and dashboard approval UI text.
3. Credential transport/rotation ceremony details and DPAPI vs Credential
   Manager implementation choice.
4. Replay/idempotency cache storage and size bounds on phone and desktop.
5. Desktop command delivery path (piggyback on event stream vs separate
   authenticated poll) and confirmation UX.
6. MCP local bridge transport/authentication (Phase 5; loopback only).

## 5. Honest verification status

- **Verified here:** repository/tree provenance, docs and fixtures committed
  to fork branch, fixture JSON parse/ID/timestamp checks, manifest hashes,
  remote ref via GitHub API.
- **NOT VERIFIED here:** Windows build/clippy/tests, real Windows screenshots,
  GitHub Actions run IDs on fork, runtime notification/pairing/command flows,
  DPAPI/Credential Manager behavior, phone-side mirror/tests (not yet done),
  transitive dependency licences before release.
