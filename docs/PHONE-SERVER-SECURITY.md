# Smooth × Phone Server — Security threat model (Phase 1)

Date: 2026-12-26 · Owner request: `REQ-20261223-163` · Scope:
`phoneserver-smooth/v1` (see `docs/PHONE-SERVER-PROTOCOL.md`) · **Spec only:
no networking/GUI implementation, no product code changes in Phase 1.**

## 1. Assets and trust boundaries

| Asset | Sensitivity | Owner |
|---|---|---|
| Phone Server master credential / dashboard session | Critical — never leaves phone/dashboard | Phone Server |
| Desktop device-scoped credential (issued per paired Smooth desktop) | High — revocable, scoped, stored locally | Smooth (DPAPI/Credential Manager) |
| Notification title/body/package (both directions) | High/private | User; phone `NotificationRelayCore` default-deny policy |
| Audit log (pairing, auth, commands, relay, MCP) | Medium/High integrity | Phone Server (append-only/hash chain), Smooth local log |
| Taskbar guard process / `taskbar.txt` restore state | Critical availability | Smooth local only |
| Windows notifications / clipboard / AI limits / windows on desktop | Private local data | User; no remote read in v1 except explicitly opted-in summaries |
| MCP tokens/account credentials/scopes | High | Phone Server; desktop gets only a scoped device credential, not master |

Trust boundaries:

1. **Desktop (untrusted network host, trusted local user)** ↔ **Phone Server**
   over TLS. Smooth initiates; no public inbound listener on Smooth.
2. **Phone dashboard user** ↔ **Phone Server** (existing authenticated session,
   explicit approval UI).
3. **Smooth local processes** (main shell, guard, tray host, workers): local
   Windows boundary; remote messages must never bypass local policy.
4. **Remote commands / MCP tools** → local actions: strict allowlist, scopes,
   confirmation, audit; never arbitrary code.

## 2. Threat model (STRIDE-oriented) and mitigations

| Threat | Example | Mitigation (v1 gate) |
|---|---|---|
| Spoofing desktop | Attacker connects claiming a paired desktop id | Device-scoped credential issued only after approval; credential stored in DPAPI/Credential Manager; TLS to pinned/validated Phone Server; no credential in QR/URLs/logs; wrong credential → `unauthenticated` + rate limit |
| Spoofing phone/server | Rogue endpoint or MITM captures credential/notifications | HTTPS only with certificate validation; Phase 2 decides pinning/cert details; reject non-TLS; never fall back to HTTP; `gh`/WinHTTP fallback only for app updates, not protocol auth |
| Pairing interception / replay | Stale QR copied or pairing request replayed | Short-lived **single-use** pairing code (TTL ≤ 5 min, bound to authenticated phone session/account, rate-limited, consumed atomically on approval/denial/timeout); fresh `client_nonce`; request expiry ≤ 5 min; explicit user confirmation showing desktop name/fingerprint/scopes; no auto-approval; failed attempts audited/rate-limited |
| Master token leak | Desktop gets dashboard password/MCP master token | Protocol never accepts/returns master token; `PairingApproval.credential.is_master_token=false`; `MCPIdentity.is_master_token=false`, `credential_kind=device_scoped`; desktop stores only device-scoped secret; phone-side scope reduction only |
| Privilege escalation | Desktop requests/uses broader scopes | Closed scope catalog (`status.read`, `notifications.receive`, `notifications.send`, `commands.execute`, `mcp.invoke.read`, `mcp.write`); approval must be subset of requested; server re-checks scope on every message; revocation checked per call; `mcp.write` also requires phone `mcpAllowWrite`; `commands.execute` allowlisted actions only with confirmation |
| Credential theft from disk | Malware/user reads config/logs | DPAPI-protected blob or Windows Credential Manager (`CredWriteW` generic credential, user scope), never plaintext `config.toml`; memory zeroing best effort; redaction in logs/audit/errors; no tokens in fixtures/URLs/query strings |
| Notification privacy leak | Body of private message sent to desktop or logged | Default-deny relay OFF on phone and receiver opt-in OFF on desktop; phone `NotificationRelayCore` modes `off/app_only/title_only/full`, default deny allowlist, secret visibility dropped before emit, redaction/length caps, dedup 60 s, rate limit default 10/min/package; audit has package/mode/count only, never title/body; desktop displays only in Smooth UI, no OS notification re-broadcast by default |
| Notification loop / storm | Phone→desktop→phone echoes same message | `origin` (`phone`/`desktop`) + `hop` (starts 1, increment on bridge, max_hops ≤ 4) + never forward back to origin + `dedup_key` 60 s + `expires_at` ≤ 10 min + per-package rate limits; drop and audit `notification.dropped` |
| Forged/malformed message | Unknown type/enum, oversized payload, duplicate keys | Strict validation: exact protocol/type, closed enums, unknown top-level fields rejected, duplicate keys rejected, depth/size limits (65,536-byte message, body ≤ 2,048 bytes), fail closed, no partial apply; error messages never echo secrets/content |
| Replay/duplicate command | Attacker resends `DesktopCommand` | Required `idempotency_key` + `command_id`, expiry 5–300 s, receiver caches outcomes ≥ 24 h, duplicate returns cached `CommandResult`, conflicting reuse → `conflict` |
| Malicious command / RCE | Phone sends arbitrary shell/taskbar hide | Closed action allowlist only (`status.get`, `notification.dismiss`, `notification.clear`, `media.transport`, `taskbar.restore`); no shell/arbitrary process execution; params schema bounded; `media.transport`/`taskbar.restore` require explicit confirmation; unknown action → `unsupported`; audit `command.denied/executed` |
| Taskbar left hidden / guard tampering | Remote command kills guard or hides taskbar | **Taskbar guard restoration remains intact and local-owned:** remote protocol has no hide/guard-kill command; only `taskbar.restore` (optional, audited) invokes the existing `--restore` path; guard process, `taskbar.txt` write-before-hide, crash/Explorer-down retry and startup `give_back` are not modified by remote input; Smooth `--try` still touches nothing |
| MITM of notification stream | Eavesdrop/tamper on event stream | TLS-only outbound from Smooth; auth credential required; events carry origin/hop/expiry/dedup/redaction; desktop rejects expired/opt-out/unknown-origin events; no cleartext stream |
| Audit tampering / repudiation | Delete command/relay record | Append-only audit log with hash chain (`prev_hash`/`record_hash`), `audit.verified` check; phone existing `verify_audit_log` semantics; records exclude sensitive content; local desktop audit of executed/denied commands |
| Abuse of resource | Flood/Huge JSON/CPU | Payload/depth/array caps; per-device rate limits; auth failure cooldown; bounded queues/replay cache; expired messages dropped |
| Local bridge exposure | Desktop bridge opens public port or accepts unauthenticated local calls | No public inbound port on Smooth; Phase 5 local bridge, if any, binds loopback only, opt-in, authenticated with per-install secret and origin checks, disabled by default, never exposes phone master token |

## 3. Pairing requirements (hard gates)

1. **QR/ticket:** QR encodes only discovery info (phone address/id, protocol
   version, short-lived single-use pairing code); **never** master token,
   dashboard password, or long-lived secret. Phone Server creates the code
   from an authenticated dashboard session, binds it to the phone account,
   TTL ≤ 5 min, stores hash/nonce, rate-limits creation/scans and invalidates
   on first use.
2. **Approval:** explicit owner confirmation in the authenticated phone
   dashboard showing desktop name, platform/fingerprint, requested scopes and
   notification-sharing defaults (all sharing OFF by default). No silent or
   auto approval; denial/timeout invalidates code.
3. **Credential issuance:** on approval only, phone mints a device-scoped
   revocable credential (`credential_id`, one-time `secret`, expiry ≤ 90
   days, rotation due ≤ expiry, `is_master_token=false`) and
   `DeviceRegistration`; dashboard has list/revoke/rotate for each desktop
   (Phase 2 UI).
4. **Storage:** Smooth stores the credential only through Windows DPAPI
   (current-user scope, e.g. protected blob under
   `%LOCALAPPDATA%\Smooth\phone\` with 0600-equivalent ACL) or Windows
   Credential Manager (`CredWriteW` generic credential). Never in
   `config.toml`, logs, crash dumps, clipboard, fixtures, screenshot render
   paths, tests, or command-line arguments. On `revoked_at` or rotation, wipe
   old credential immediately.
5. **Scope reduction:** server intersects credential scopes with current
   policy on every request (like existing MCP gateway behavior); revocation
   takes effect without restart; no offline "valid forever" cache.

## 4. Notification privacy requirements (aligned with `NotificationRelayCore`)

- **Default deny/off:** phone relay `enabled=false`, empty allowlist denies
  all; desktop receiver opt-in off; no `NotificationEvent` before both sides
  explicitly enable and the phone allowlist matches the package.
- **Modes:** closed `off`, `app_only`, `title_only` (default for newly allowed
  apps), `full`; unknown modes become `off`/rejected (`invalid_enum`).
- **Secret/drop rules:** `VISIBILITY_SECRET` and group/ongoing/foreground
  service notifications must be dropped before emission; never forward
  hidden/private content even in `full` mode.
- **Redaction and bounds:** phone core redacts title/text and applies length
  caps before leaving; audit records only package (redacted), mode, reason,
  destination, counts — never title/body; protocol enforces title ≤ 256 bytes
  / body ≤ 2,048 bytes / expires ≤ 10 min.
- **Receiver checks:** desktop verifies `receiver_opt_in`, scope, mode,
  redaction flags, package allowlist (where configured), expiry, origin/hop;
  failures → `EventAck` rejected/expired + audit `notification.dropped`.
- **Desktop → phone:** symmetric explicit opt-in, scope
  `notifications.send`, phone receiver policy/allowlist; no automatic
  re-forward/loop.
- **No new channel around MCP/dashboard auth:** relay uses paired desktop
  credential, not a parallel unauthenticated path.

## 5. Loop-prevention invariants

- `NotificationEvent.origin` is set by the first device class that creates the
  event and never changed by forwarders.
- `hop` starts at 1; each bridge increments by 1 before forwarding. Drop if
  `hop >= max_hops` (v1 default `max_hops=2`, allowed 1–4) or if target origin
  equals `origin`.
- Dedup key (`sha256` over policy-scoped key/title/text) stored ≥ 60 s per
  device/origin; duplicate → `EventAck duplicate`, no re-display.
- Events have `expires_at` ≤ 10 min and monotonic `created_at` checks; expired
  events are dropped, not queued indefinitely.
- Phone relay rate limit (default 10/min per package, 1–60 configurable) and
  desktop local rate limit apply; audit records count drops without content.

## 6. Audit requirements

- Both sides maintain append-only audit records using `AuditRecord` fixture
  format with `prev_hash`/`record_hash` chain; any local write must fsync/
  atomic append before acknowledging side effects where practical.
- Required audited events on phone: pairing request/approve/deny, device
  register/revoke/rotate, auth failures, notification forward/drop, command
  execute/deny/fail, MCP invocation (per existing MCP audit hash chain).
- Required audited events on desktop: command executed/denied/failed,
  notification accepted/rejected/dropped (counts/ids only), credential
  stored/rotated/wiped, pairing denial/timeout.
- **Never in audit/logs/errors:** tokens, pairing codes, credential secrets,
  notification title/body, clipboard content, raw AI-limit data, full window
  titles, QR payload secrets. Error text is generic and bounded (≤ 2,048
  bytes `details`).
- Audit chain verification must fail closed and surface `audit.verified`/
  integrity alert if broken; phone dashboard exposes audit view/verify
  (existing `/api/mcp/audit` pattern).

## 7. Taskbar guard and local safety (non-negotiable)

- Smooth's taskbar protection rules from `docs/DESIGN.md` stay authoritative:
  state written to `taskbar.txt` before hiding; detached guard `--guard`/
  `--watch` outside process tree; `--restore`; Explorer-down retry; startup
  `give_back` recovery.
- Phone/server/MCP remote messages must **never**: hide/show/configure the
  taskbar except via the existing safe `taskbar.restore` action, kill or
  pause the guard, modify `taskbar.txt`, inject into processes, write system
  files, spawn arbitrary commands, or bypass `--try`/`hands_off` behavior.
- `taskbar.restore` is confined to the existing local restore implementation
  and audited; failure/slow Explorer must not block the UI or guard.
- Panic/crash path still writes local `crash.txt` without secrets and guard
  restart rules remain unchanged; remote input must not enlarge the guard's
  privileges or enable hidden remote control.

## 8. Network exposure requirements

- Smooth makes **outbound TLS only** (WinHTTP or equivalent with certificate
  validation; no plain HTTP, no self-signed acceptance without explicit
  pinned trust); no public inbound TCP/UDP listener, no UPnP/port forwarding,
  no mDNS broadcast of credentials, no OS firewall rule opening a port.
- Phone Server must not add an unauthenticated desktop callback endpoint;
  existing dashboard/MCP auth and rate limits remain unchanged unless an
  additive, versioned, authenticated route is added in Phase 2.
- Phase 5 local MCP bridge (if implemented) binds `127.0.0.1` only, opt-in,
  uses per-install local auth + origin checks, does not reuse/lookup phone
  master token, and is not reachable from LAN. No local bridge in Phase 1.

## 9. Phase gates / acceptance before Phase 2

1. Both repositories commit `docs/PHONE-SERVER-PROTOCOL.md`, this security
   document, and byte-identical fixtures with matching `MANIFEST.sha256`;
   validators/tests pass on both sides.
2. Pairing ticket single-use/TTL/rate-limit + explicit dashboard approval +
   device registry/revocation/rotation design approved on phone side.
3. Credential storage mechanism (DPAPI vs Credential Manager) chosen and
   tested on Windows; no plaintext secrets in config/logs.
4. Notification privacy gates verified against `NotificationRelayCore` rules
   (default off/default deny/secret drop/redaction/dedup/rate/audit) and
   desktop receiver-opt-in UI defined (Phase 3).
5. Loop prevention, replay/idempotency, error schema and audit hash chain
   validated by shared golden fixtures.
6. Taskbar guard unchanged and `taskbar.restore`-only remote action reviewed;
   tests prove remote paths cannot hide/kill guard.
7. Windows build/CI/screenshots and real-device end-to-end pairing remain
   **NOT VERIFIED** until executed on Windows/Android hardware or CI runners;
   no simulation may be reported as verified.

## 10. Residual risks / explicit non-goals

- Metadata leakage (that a notification arrived, app package, counts) remains
  inherent to notification mirroring; user consent and audit surface it.
- Device compromise (malware with same-user access) can read DPAPI-protected
  credential while user logged in; OS user isolation and revocation are the
  boundary, not absolute malware resistance.
- No end-to-end verifiable encryption of notification payloads beyond TLS in
  v1 unless Phase 2 adds payload encryption; no remote wipe of desktop files;
  no command execution/shell; no screen capture/clipboard/window-title
  streaming; no taskbar hide/control; no automatic update installation via
  phone.
- Phone-side implementation details (HTTP paths, MCP transport, QR rendering,
  dashboard UI, `NotificationRelayCore` code already exists) are owned by the
  phone-server repository; this document defines only Smooth × Phone Server
  security contract constraints.
- Phase 1 made no product code changes; Windows build/tests and screenshots
  are NOT VERIFIED on this Linux host.
