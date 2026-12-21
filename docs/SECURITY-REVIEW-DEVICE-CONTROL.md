# Security review — device control (REQ-040 phase 2 · tsk_1ad4e59)

Date: 2026-12-21 · Scope: `NotificationInbox*`, `NotificationRelayCore`, `PhoneTelephony`,
`CallLogCore`, `SmsCore`, `PhoneCallCore`, `PhoneControl*` telephony routes, dashboard Phone
control tabs, Android manifest permissions/activities, cluster node proxy.
Gate: **CONDITIONAL PASS — code + CI side clear; device grant checks remain owed** (Android 14/15
runtime/hard-restricted permissions and the on-phone confirmation cards cannot be proven by CI).

## Trust boundaries and assets

| Boundary | Untrusted input | Assets at risk | Controls |
|---|---|---|---|
| Dashboard HTTP API (`/api/notifications/*`, `/api/phone/*`) | Session/bearer client, JSON bodies, query strings | Notifications, call log, SMS, call/SMS actions | Session/bearer gate before route (DASH-R2), firewall allow-list, `AuthSecurity.browserAllowed`; package/phone/body validation; `PhoneCallCore` denylist for shell paths |
| Cluster node proxy (`/api/nodes/<id>/phone/*`) | Peer phone requests | Per-device telephony data | Pinned mTLS peer identity + `sessionValid` check; actions execute only on the owning node; no local fallback |
| Notification listener (`NotificationInboxListenerService`) | Notifications posted by other apps | Notification content, relay data | Bound with `BIND_NOTIFICATION_LISTENER_SERVICE`; own package skipped; ongoing/no-clear skipped; redaction before storage; encrypted prefs via CredentialVault (fail-closed); per-app mute checked before capture/relay |
| Telephony provider reads | Call log/SMS provider rows | Numbers, message bodies, OTPs | Masked by default (`CallLogCore.maskNumber`, restricted → `•••`); reveal is separate; names withheld unless reveal; audit stores counts/classes only; SMS minimization tiers (`otp` default); no bodies in logs/audit |
| Call/SMS actions | Number, recipient, body | Premium calls, spoofed SMS, abuse | E.164-ish validation; injection chars rejected; short codes/premium prefixes refused; rate caps (2/min, 10/day); 1 pending per device; 60 s expiry; on-phone confirmation Activity/notification is the only executor; `ACTION_DIAL` first, placement opt-in + `CALL_PHONE`; masked audit with no body |
| Per-app notification control | Package + mode from dashboard | Inbox/relay privacy | `NotificationInboxCore.validPackage` allowlist shape; modes only allow/mute; stored as muted overrides; change audited (`notification.policy`, package/mode only) |

## STRIDE summary

- **Spoofing:** HTTP requires a valid session/bearer; cluster calls require pinned peer identity;
  Android confirmation activity is non-exported and the pending request is bound to the device
  prefs with TTL.
- **Tampering:** provider data is read-only; config/policy writes are validated and persisted in
  app-private prefs; inbox storage is encrypted (fail-closed on Keystore error, no plaintext
  overwrite); audit is append-only via `PhoneAudit`.
- **Repudiation:** call/SMS requests and outcomes write masked audit entries; per-app policy
  changes write `notification.policy` audit entries; relay writes `notification.relay` audit
  with mode/reason only.
- **Information disclosure:** masked numbers by default; restricted numbers never reveal;
  notification bodies redacted (`NotificationInboxCore.redact`) and no content in logs/audit/relay
  status; vault secrets are not used by telephony; dashboard JSON never returns API keys.
- **Denial of service:** call/SMS rate + daily caps, single pending request, relay per-package
  token bucket + dedup window, inbox bounded 500 entries / 50 per package / 30-day purge,
  paging capped at 50 rows and 90-day window; route handlers wrap parsing errors into JSON 400.
- **Elevation of privilege:** telephony permissions are runtime-granted explicitly; placement is
  default OFF and needs `CALL_PHONE`; generic shell paths refuse telecom patterns
  (`am start ... CALL`, `service call telecom`, `cmd telecom`, `input keyevent 5/CALL`, dialer
  components); destructive phone-admin actions remain confirmation-gated.

## Review findings / verification

| Check | Result |
|---|---|
| Session/bearer auth on all new Dashboard routes | Pass (route table under `handle()` auth gate; snapshot test green) |
| No plaintext secrets/content in logs or audit | Pass (redaction + masked audit; `tests/device-control.test.cjs`, `NotificationRelayCoreTest`, `CallLogCoreTest`) |
| Restricted numbers never reveal | Pass (`CallLogCoreTest.maskingNeverLeaksFullNumbersAndRestrictedHasNoDigits`) |
| Phone/shell injection blocked | Pass (`PhoneCallCoreTest.shellDenylistBlocksCallPathsButAllowsOrdinaryCommands`) |
| Premium/short-code + injection refused | Pass (`PhoneCallCoreTest`, `SmsCoreTest`) |
| One pending request, TTL, rate caps | Pass (`PhoneCallCoreTest`) |
| Listener bound with provider permission | Pass (manifest service + `tests/notification-control.test.cjs`) |
| Per-app mute enforced before capture/relay | Pass (listener guard + `shouldCapture`; `NotificationInboxCoreTest`) |
| Inbox encrypted fail-closed | Pass (`NotificationInbox.save/load` v1 marker; Keystore failure keeps previous blob) |
| Relay default-deny/allowlist/redaction | Pass (`NotificationRelayCoreTest`) |
| Existing tests + preflight | Pass locally/CI (see evidence below) |

## Residual risks / device checks owed

- Runtime grants/getting `READ_CALL_LOG`, `READ_SMS`, `RECEIVE_SMS`, `SEND_SMS`, `CALL_PHONE`,
  `READ_PHONE_STATE` on Android 14/15 sideloads (some may be refused/limited).
- Real on-phone confirmation cards for call/SMS, actual dial/placement/SMS behavior, and the
  notification listener permission screen.
- Screenshot preview/retrieval (3.1) remains a separate REQ-040 phase-1 gap: capture exists via
  Shizuku to `/sdcard/Screenshot_*.png`; no retriever/preview/toggle surface yet.
- Mirror cast (3.6) is not implemented by design (MediaProjection consent flow remains 1.1).
- Device-side verification of per-app mute on a live notification, and TalkBack/RTL pass.

## Evidence

- `tests/notification-control.test.cjs`, `tests/device-control.test.cjs`,
  `tests/opencode.test.cjs`, `tests/ui-overflow.test.cjs`; JVM `NotificationInboxCoreTest`,
  `NotificationRelayCoreTest`, `CallLogCoreTest`, `SmsCoreTest`, `PhoneCallCoreTest`,
  `PermissionAuditCoreTest`.
- `node tools/preflight.mjs` and GitHub Actions Build (see `docs/NOTES.md` entry).
