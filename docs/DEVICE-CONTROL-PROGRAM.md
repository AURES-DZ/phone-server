# Device-control program — ordered study and re-integration plan (2026-12-15)

Owner order (via monitoring): the phone previously offered screenshot
capture, screen mirroring/casting, call log, placing calls, messages and
notifications with full permissions across the cluster, then lost them.
This document is the mandated first deliverable — a per-capability
study (history, requirements, competitors, design, risks) and a
proposed integration order for the owner's adoption. **No code in this
document is implemented yet**; each capability later ships feature by
feature behind its own gate (study → acceptance → code+CI → named
device check).

## Headline archaeology verdict (all six capabilities)

The premise "existed, then was removed" is **not supported by the
record** for five of the six, and half-true for the sixth:

| Capability | Historical truth (CODE FACT) |
|---|---|
| Screenshot (still) | **Exists today** — capture core `PhoneControl.takeScreenshot()` (`PhoneControl.kt:530`), Shizuku `screencap -p`, dashboard `POST /api/phone/device/screenshot`, automation action, MCP `shizuku_shell` grammar. Born 2026-12-09 (`e014965edb`). What never existed: image retrieval/preview (endpoint returns JSON only) and MediaProjection (a comment in the first commit, rewritten 2026-12-14, `04a80ff417`). |
| Mirror cast (live) | **Never implemented.** Zero MediaProjection/VirtualDisplay/scrcpy code in any commit; only a planning-table row and camera look-alikes (`CameraService`, `DesktopWebcamService`). WebRTC exists only for file transfer (`SharesApi`). |
| Call log | **Never implemented.** Zero `CallLog`/`READ_CALL_LOG` in tree, manifest history (21 commits sampled), or docs. |
| Placing calls | **Never implemented.** `PhoneControl.kt` has 6 commits, all telephony-free except a permission-group label (`PhoneControlCore.kt:170`). No removal commit exists. |
| Messages (SMS) | **Never implemented.** Only stubs: dead `TRIGGER_SMS/TRIGGER_CALL` schema constants (`AutomationCore.kt:41`) with no receiver/evaluator case, and the same permission-group label. No removal. |
| Notifications (read others') | **Never implemented** as a listener. Today's system pushes only this app's own events (`Notify.kt`, ntfy/Telegram/webhook). A dangling `notificationAccess` settings deep-link exists with no listener service behind it. |

Corrigendum for the record: there are no removal commits to revert.
This is a *build* programme, not a restoration — with one exception:
screenshot retrieval is completion work on living code.

Cross-cutting facts used by every section below:

- App posture: `minSdk=29`, `targetSdk=36`; sole third-party dependency
  Shizuku (distribution builds are sideloaded; Play policy is guidance,
  not a technical gate, except where noted).
- Auth today: dashboard session/bearer gates every socket (loopback is
  **not** trusted, `Dashboard.kt`); MCP tokens are scoped
  (`McpCore` groups: read/write + files/shell/git/services/network/
  device/cluster/firewall/tailscale/device-admin/telemetry); cluster
  peers authenticate by pinned mTLS certificate fingerprint and already
  hold dashboard-equivalent trust — every new capability must therefore
  carry **its own revocable scope and per-action audit**, because
  "paired" alone must not silently mean "may read my call log".
- Audit substrate exists: `AuditCore` hash-chained log with redaction;
  every design below logs *classes/outcomes*, never bodies or numbers.
- Shizuku on the owner's phone is alive/granted (uid 2000, verified via
  MCP `shizuku_status` 2026-12-15) — but this session's bridge
  credential is currently refused by the phone (HTTP 401→429 loop;
  token file unchanged since 2026-12-14 while calls worked that
  morning; monitoring seat unaffected). Re-provisioning that credential
  (secret card) is a prerequisite for any device verification below.

## 1. Screenshot capture — finish the half-built substrate (first)

**History.** Capture shipped 2026-12-09 and never left: privileged
ladder root → local-ADB → Shizuku (`PhoneControl.privilegedRun`),
`ShizukuBridge.screenshot()` (`screencap -p /sdcard/Screenshot_<ts>.png`),
dashboard endpoint returning `{ok,message}` only, automation action,
dock tile. MediaProjection was comment-only and was never code.

**Requirements.** The Shizuku/root path needs **zero new
permissions/manifest** today. MediaProjection (the no-Shizuku fallback)
needs per-capture consent (single-use token, Android 14+), a
`mediaProjection` foreground-service type declared before use, and an
on-phone consent Activity — it cannot be driven headlessly.

**Competitors.** adb `screencap` (file-mediated, instant — copy
exactly); scrcpy has no stills mode (open requests) — for stills
everyone falls back to adb; Phone Link pattern = capture on phone →
instant preview + copy/share on the receiver.

**Design.** Keep the capture core; add retrieval: private
`filesDir/screenshots/` store (quota ≈3 files / 10 min TTL precedent:
camera captures), `GET /api/phone/screenshot/<id>` binary endpoint
(`Cache-Control: no-store`, strict id validation), response metadata
`{id,bytes,width,height,mime,via,expiresAt}` — no base64 in dashboard
JSON. Dashboard preview card (Download / Copy / Share / Delete /
Retake) reusing the existing button. New pure `ScreenshotCore`
(format/width clamps, PNG-magic validation, TTL/quota decisions).
MCP: dedicated `take_screenshot` tool, `write`+`device` scope
(least privilege — deliberately not `shell`), metadata by default,
optional capped thumbnail for agents. Owner toggle
(`phoneScreenshotEnabled`, default on-device opt-in state decided at
adoption) gating `takeScreenshot`, with the documented caveat that
raw `shizuku_shell` screencap and automation bypass it unless also
gated — decide explicitly, never claim airtightness.

**Risks.** Sensitive screen content incl. lock-screen previews;
`/sdcard` gallery leakage in today's default path (fixed by the
private store); unattended capture via automation; `FLAG_SECURE`
windows render blank (must be reported as such, never as "the screen").
Privacy indicator: post-action notification per capture (screencap has
no system chip).

**Gate order rationale.** Cheapest complete value: substrate, endpoint,
UI and matrix entries already exist; only retrieval + gating are new.
Zero new Android permissions.

## 2. Call log (read-only) — cheapest phone-data slice

**History.** Never shipped (see table). Nearest surface:
`PhoneControl` app-permissions listing and its capability matrix.

**Requirements.** `READ_CALL_LOG` is a **dangerous runtime permission**
(own CALL_LOG group since Android 9) — but **hard-restricted**: grants
require installer allowlisting at install time
(`PackageInstaller.SessionParams.setWhitelistedRestrictedPermissions`;
GitHub-sideload/system installer start allowlist-all, Play removes).
Our self-update session must set the whitelist explicitly (one line in
`Updater.kt` session params) and the grant must be device-verified on
Android 14/15 before any claim. No `QUERY_ALL_CALLS` exists. Provider
paging must use `LIMIT_PARAM_KEY/OFFSET_PARAM_KEY`; sensitive columns
(`POST_DIAL_DIGITS`, `TRANSCRIPTION`, `VOICEMAIL_URI`, geocode, photo
URIs) are never projected. Play distribution would require
default-phone-handler status — blocker only if Play is ever targeted.

**Competitors.** Phone Link (90-day read-only history, click-to-callback
— copy the shape, with masking stricter); KDE Connect (live
ringing/missed events only, no history — leaves users wanting more);
AirDroid Personal (no browsable history).

**Design.** `GET /api/phone/calllog` keyset-paged (≤50/page, ≤90-day
window, type filter), numbers **masked by default** (`+213 ••• •• 42`;
restricted presentation → no digits), unmask only via explicit
`reveal=1` + separate scope. New pure `CallLogCore` (projection, caps,
cursor) + JVM tests. **New scopes** `calllog` / `calllog-reveal`
(excluded from generic read and from certificate ceilings by default).
Audit-of-reads: one hash-chained entry per page
`{actor, window, type, count, reveal}` — never numbers/names per row.
Query-on-request only; nothing is synced or cached off-device.
Point-of-use permission UX with honest states (granted / denied /
not-allowlisted indistinguishable-from-dialog-absent state named
plainly). Tap-to-call-back later via `ACTION_DIAL` handoff (§5 tier 1).

**Risks.** Call metadata reveals the owner's social graph of third
parties who never consented — masking, no-retention, audit-of-reads
and owner-visible grant state are the mitigations; no stealth mode,
ever.

## 3. Notifications (read-only relay) — listener grant, privacy-first

**History.** Never shipped. Today's `Notify*` stack pushes only this
app's own events; a dead `notificationAccess` deep-link points at
Settings where no component exists to grant.

**Requirements.** `NotificationListenerService` with
`BIND_NOTIFICATION_LISTENER_SERVICE` (signature-level binding
permission) + a **Settings-only user grant** (no runtime dialog —
OEM Settings burying is a named usability risk to device-check).
Listener sees title/text/actions of others' notifications; visibility
flags are advisory to a trusted listener — redaction is ours.
Android 15 redacts OTP bodies for untrusted listeners (this app
included) — design must not depend on full bodies.

**Competitors.** KDE Connect (per-app filters, block-contents/images,
dismiss sync, reply via RemoteInput — copy the shape); Phone Link
(per-app feed/banner/off, sensitive content hidden); AirDroid
(per-app mirror toggles on either end).

**Design.** Pure `NotificationRelayCore` + thin listener service.
**Default-deny**: empty relay allowlist; per-app modes
FULL | TITLE_ONLY (default for newly allowed apps) | APP_ONLY | OFF;
`VISIBILITY_SECRET` → body dropped; group summaries and ongoing/FGS
skipped. Gate composition reuses literally: per-app policy →
`Notify.decideFor` (silent/policy) → `NotifyCore.shouldSend` for a new
`notification.relay` event (WARNING-capped, off by default, never
quiet-bypassing). Cluster contract: existing pinned-mTLS peer channel,
receiver-side `acceptNotificationRelay` default OFF, destination is
exclusive (cluster **or** push **or** inbox-only), no bodies in audit
or receiver logs, dedup by key-hash + text-hash, per-package token
buckets. Actions/reply (dismiss, RemoteInput) are a later, separate
scope (`notifications.act`) — v1 is read-only.

**Risks.** OTP/2FA and banking content leakage (mitigated by
default-deny, TITLE_ONLY, digit redaction, platform OTP redaction);
stalkerware optics — mitigated only by owner-visible listener state,
one-tap revoke deep-link, and no-body audit from day one (a fake
"post-launch status card" would fail the design review).

## 4. Messages (SMS) — read mirror first; takeover rejected

**History.** Never shipped; two dead stubs (`TRIGGER_SMS` schema enum,
permission-group label). The repo's own roadmap already rejected SMS
as a *command channel* (§26/emergency design) — that rejection stands
and does not preclude a user-facing read mirror.

**Requirements (the crux, corrected).** Default-SMS-role exclusivity
covers *writing the provider and receiving `SMS_DELIVER`* — **reading
the provider and sending via `SmsManager` do not require the role**
(both need the dangerous, hard-restricted `SEND_SMS`/`READ_SMS`
grants; installer allowlisting as in §2, device-verify owed on
Android 15 sideloads). Taking the role would make Phone Server the
messenger, kill RCS via the displaced default app, and fragment
history — **rejected with rationale**. RCS has no API; RCS-only
threads stay absent and the UI must say so.

**Competitors.** KDE Connect (observer model: `SMS_RECEIVED` wake +
provider reads + `SmsManager` sends — copy); Phone Link (single pane,
codes inline); AirDroid (granular per-feature grants — copy the
separation).

**Design.** (i) Read mirror: `READ_SMS`+`RECEIVE_SMS`, fetch-through
paged reads, never stored server-side beyond the fetch; minimization
tiers full / metadata-only / **on-device OTP extraction** (only
code+sender+expiry leave the phone — the headline convenience, and
the reason bodies never enter logs); separate read-only capability
token; phone-side read toast. (ii) Guarded send second: `SEND_SMS`,
per-send on-phone confirmation card, premium/short-code block,
rate limits, `createForSubscriptionId`. Wiring the dead `TRIGGER_SMS`
automation stub is part of (i). Shizuku `service call isms` sending is
**UNVERIFIED** per-version hidden-Binder folklore — experiment only
behind the capability matrix's honesty labels, never a claimed path.

**Risks.** A read token that can see OTPs is an account-takeover
token — extraction-by-default, revocable scopes, audit shepard's
crook: every read batch audit-logged, bodies never logged.

## 5. Calling — dial handoff first, true placement opt-in last

**History.** Never shipped (§ table). The generic privileged shell
(`POST /api/phone/shell`, no allowlist) is adjacent surface that any
design must explicitly fence.

**Requirements.** `ACTION_DIAL` needs **zero permissions** (system
dialer owns SIM choice, audio, emergency handling, call log).
`ACTION_CALL`/`TelecomManager.placeCall` needs `CALL_PHONE`
(dangerous — and it *also* authorizes silent carrier MMI/USSD), and
even then the platform downgrades emergency and MMI calls by
non-default apps to a confirmation UI. `ROLE_DIALER` is all-or-nothing
(full `InCallService` phone app) — rejected. Background activity
starts are blocked (Android 10+): a dashboard tap cannot open the
dialer directly; the sanctioned path is notification
`PendingIntent` → on-phone confirmation.

**Competitors.** KDE Connect (notification + mute only; manual unlock
+ tap to dial — the honest LAN norm); Phone Link (true placement +
PC audio over Bluetooth — vendor pairing, not portable); AirDroid
(true placement, audio stays on handset; auto-dial lists exist in
premium tiers — deliberately **not** copied); Tasker (both modes,
owner-authored on-device).

**Design.** Tier 1 (ship first): `dial` handoff — request lands as a
pending-confirmation with on-phone activity showing number+origin;
owner taps Dial → `ACTION_DIAL`. Zero new permissions. Tier 2 (opt-in,
default OFF): true placement behind on-device enablement +
`CALL_PHONE` + the same confirmation tap (a stolen token alone must
never place a call), pure `PhoneCallCore` validator (E.164-ish shape;
`**rejects `*#;,` MMI/pause injection and short codes**; premium-prefix
blocklist heuristic labelled non-exhaustive), 60 s request expiry,
1 pending/device, rate + daily caps, masked-number audit via
`AuditCore`. New `phone` token group distinct from `device`/`shell`.
The existing generic shell paths gain a tested denylist for
`ACTION_CALL`/`service call telecom` patterns as defense-in-depth
(labelled imperfect; the real fence is scope separation).

**Risks.** Toll fraud and harassment are the design drivers: default-off
enablement + per-call on-device confirmation + validator + caps +
masked audit are one conjunction — removing the confirmation tap for
convenience reintroduces both vectors on the owner's bill.

## 6. Mirror cast (live screen) — last, consent-bound

**Verification (24 December 2026, REQ-20261223-076).** Re-checked directly:
`git log --all -S MediaProjection` and `git grep MediaProjection` over the rev-list
hit only documentation (`DEVICE-CONTROL-PROGRAM.md`, `PLAN-1.1.md`,
`SECURITY-REVIEW-DEVICE-CONTROL.md`, `dev26-command.md`); there is no
MediaProjection/VirtualDisplay/scrcpy code in any commit, and none in the current
tree. The owner's memory of a cast feature therefore cannot refer to shipped code
in this repository - it was planned (this section, RELEASE-1.1.0-PLAN view-only
1.1.0) but never implemented. Claiming otherwise would be false.

**State machine landed; capture service pending.** `MirrorCastCore` (pure,
`MirrorCastCoreTest`) now owns the session rules: casting is reachable only via
per-session consent, every stop path (user, server stop, revoked) clears the size
and lands stopped, and sizes are bounded before consent. The Android capture
service (consent intent -> mediaProjection FGS -> VirtualDisplay -> encoder ->
existing authenticated stream) is NOT implemented and NOT VERIFIED: it needs a
real device to prove the consent flow, the FGS type at targetSdk 36 and rotation
handling, so it is recorded as blocked on device verification rather than faked.

**History.** Never implemented (§ table). What exists: still capture
(§1), camera-sensor streaming (`CameraService`,
`DesktopWebcamService`), WebRTC for files only, and a reusable
hardware H.264 encoder seed (`MotionRecorder`).

**Requirements.** MediaProjection: **per-session user consent**
(single-use token on Android 14+; cannot be pre-granted, persisted or
completed headlessly), mandatory order (consent intent → FGS
`mediaProjection` → `getMediaProjection()` → `createVirtualDisplay`),
`mediaProjection` foreground-service type at target 36, `onStop`
callback mandatory, single-app/full-display choice (14+), status-bar
chip + lock-stop (15), `FLAG_SECURE` windows blank, audio is a
separate consent+permission stack (v1 video-only avoids it), no stock
input injection (control needs root/Shizuku).

**Competitors.** scrcpy (ADB-privilege bypasses consent — not
adoptable under our trust model; copy its caps/latency tuning);
AirDroid Cast (view free, control paid — copy the view/input split);
Phone Link (windowed receiver + reserved keys); KDE Connect has **no**
shipped screen share (WIP MR only — even mature FLOSS hasn't shipped
this under pairing trust).

**Design.** H.264 Annex-B over the existing dashboard WebSocket
(8800; reuses auth/origin gates and the cluster WS relay; no new
listener), extracted `ScreenEncoderCore` from the `MotionRecorder`
pattern, profiles 480p15/720p30/1080p15, MJPEG-WS 5 fps fallback for
receivers without WebCodecs. WebRTC deferred (native SDK violates the
minimal-dependency rule; needs explicit maintainer exception).
Session API: create (audited, → awaiting-consent) → phone notification
→ consent Activity → FGS → stream; scoped single-viewer token
(≤ session TTL, hashed storage); persistent indicator with Stop;
auto-stop on lock/viewer-loss ~10 s/thermal/hard cap (15 min default).
Input control: separate later gate, default OFF, root/Shizuku only,
allowlisted `input` verbs with coordinate bounds.

**Risks.** Credential/2FA shoulder-surfing by design (mitigate:
single-app sharing advice, viewer identity shown on phone, session
expiry); token+input = takeover (mitigate: view-only default,
input gated as §5's shell). Battery/thermal budget (≈5–10%/h at
720p30 estimate) is **NOT VERIFIED** — measure before shipping and
record in `docs/BATTERY.md`.

## Proposed integration order

1. **Screenshot completion** (§1) — substrate exists; zero new
   permissions; retrieval/preview/toggle are the gaps.
2. **Call log read** (§2) — one runtime grant, masked/audited; proves
   the sensitive-read pattern (scopes, audit-of-reads, hard-restricted
   allowlist line in the updater session).
3. **Notifications relay read-only** (§3) — Settings grant only;
   reuses the shipped notify policy gates literally; actions later.
4. **SMS read mirror + OTP extraction** (§4) — after the §2 grant
   machinery is proven; send guarded second.
5. **Dial handoff, then opt-in placement** (§5) — handoff needs no
   grant and proves the confirmation pipeline; placement spends the
   owner's money and lands last among telephony.
6. **Mirror cast view-only** (§6), then input control as its own gate.

Each step: pure core + JVM tests → shell wiring → dashboard/MCP parity
(mock + i18n en/ar/pt from day one) → CI literal verdict → named device
check (never claimed from CI). Roadmap/NOTES updated in the same change
per repo rules; the item this document tracks stays `[~]` until its
device evidence exists.

## Blockers named plainly

- **This session's phone MCP credential is refused (401→429)** —
  device verification for every item above is blocked until it is
  re-provisioned (secret-card path) *and* the owner installs the
  updated app via `docs/CLEAN-UPDATE-TRIAL.md`. Studies above are
  tree/API/docs evidence, not device evidence.
- Hard-restricted grants (`READ_CALL_LOG`, `READ_SMS`/`SEND_SMS`) may
  refuse on Android 15 sideloads — device test owed before promising
  §2/§4; installer-allowlist line in our own updater session mitigates.
- MediaProjection consent cannot be pre-granted or remote-completed —
  §6 start is always an on-phone act.
- Emergency/MMI silent placement is platform-impossible for this app
  class — §5 never promises it.
- Play distribution (not current) would re-gate §2/§3/§4 behind
  default-handler status — noted, not applicable to sideload today.

*Sources are cited inline per section in the commissioned studies
(developer.android.com, AOSP, vendor docs); histories are GitHub API
commit/patch evidence at HEAD `6eee5df3` unless labelled otherwise.
Unverified items are labelled NOT VERIFIED wherever they appear.*

## Implementation status at 1.0.57 (2026-12-21)

| Phase | State | Evidence |
|---|---|---|
| A — per-node data plane | **IMPLEMENTED, device check pending** | `PhoneTelephony` (call log masked keyset pages/90-day window/type filter; SMS tiers + on-device OTP; guarded `ACTION_DIAL` and opt-in `ACTION_CALL`; guarded SMS with premium/short-code refusal; runtime permission activity; confirmation activity; audited with masked numbers/addresses only), pure `CallLogCore`/`SmsCore`/`PhoneCallCore` + JVM tests; manifest permissions and `PhonePermissionActivity`/`PhoneConfirmActivity` |
| B — authenticated cluster aggregation | **IMPLEMENTED via the pinned node proxy** | `GET /api/nodes/<id>/phone/{calllog,messages,telephony/status,telephony/audit}` and the existing `GET /api/cluster` identity payload (name + short id + certificate fingerprint); pagination/filter/cursor; actions (`POST phone/call`, `phone/sms`) execute only through the owning node; `/api/phone/telephony/status` reports grants and honest reasons |
| C — dashboard/app surfaces | **IMPLEMENTED, device check pending** | Web Phone control tabs Notifications · Call log · Messages with confirm-on-phone copy, masked numbers, reveal action and audit endpoint; the canonical Devices cards route actions to the owning node; Android `ClusterActivity` now shows live fields (presence/last seen/version/CPU/modules/job/notifications/stale) and a Full control group opening the Phone control tabs; 1.0.57 release notes |
| §3 notifications relay | **READ-ONLY RELAY WIP** | `NotificationRelayCore` + `NotificationInbox.relayFromListener`/relay config/audit; default off, allowlist, policy gate, dedup/token buckets |
| §6 mirror cast | **NOT STARTED** | remains blocked on MediaProjection consent design |

Device evidence is still owed: grants (`READ_CALL_LOG`, `READ_SMS`, `RECEIVE_SMS`, `SEND_SMS`, `CALL_PHONE`), confirmation cards, real call/SMS behaviour and the Android screen on the phone. Nothing above is a device claim.


---

## REQ-040 phase 2 acceptance 3.1–3.6 status (2026-12-21, tsk_1ad4e59)

| # | Spec | State | Evidence / gap |
|---|---|---|---|
| 3.1 | Screenshot completion | **PARTIAL — capture only** | `PhoneControl.takeScreenshot()` + Shizuku `screencap -p /sdcard/Screenshot_*.png`; retrieval/preview/toggle endpoint remains open (honest gap, not claimed) |
| 3.2 | Call log read-only | **IMPLEMENTED (v1.0.57 + this phase), device grant pending** | `CallLogCore` masked keyset/90-day pages, restricted numbers `•••`, reveal separate, audit counts only; `GET /api/phone/calllog`; Phone control tab; `CallLogCoreTest` + `tests/device-control.test.cjs` |
| 3.3 | Notifications relay read-only + per-app control | **IMPLEMENTED, device listener check pending** | Bound `NotificationInboxListenerService` + encrypted inbox + access state (`/api/notifications/access`, open-access); read-only relay `NotificationRelayCore` default-deny/allowlist/modes/redaction; **per-app allow/mute** (`NotificationInboxCore` + `/api/notifications/policies` + dashboards buttons + audit `notification.policy`, enforced before capture/relay); `NotificationInboxCoreTest` + `tests/notification-control.test.cjs` |
| 3.4 | SMS mirror/OTP + guarded send | **IMPLEMENTED, device grant pending** | `SmsCore` minimization tiers (`otp` default), on-device OTP extraction, guarded `SEND_SMS` with confirmation, premium/short-code refusal, masked audit; `SmsCoreTest` + `tests/device-control.test.cjs` |
| 3.5 | Dial handoff → opt-in placement | **IMPLEMENTED, device check pending** | `PhoneCallCore` `ACTION_DIAL` fallback, opt-in `ACTION_CALL` + `CALL_PHONE`, confirm activity, TTL/rate/daily caps, shell denylist; `PhoneCallCoreTest` |
| 3.6 | Mirror cast view-only → input | **NOT IMPLEMENTED (honest)** | Blocked on MediaProjection consent design (1.1); no fake control shipped |

**Security review gate:** `docs/SECURITY-REVIEW-DEVICE-CONTROL.md` — CONDITIONAL PASS on code/CI;
device grant + confirmation-card checks remain owed. Tests/builds run on GitHub Actions only.
