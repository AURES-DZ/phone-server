# MSC-R1 Phase 0 — audit: existing routes, models and permissions

Owner request `REQ-20261223-078` (P0). Spec: `docs/governance/MSC-R1-SPEC.md` (GAPGS).
This document is the Phase 0 gate deliverable (§6 mapping table + §7 contract + §14/§15
plan). It maps **real code only**; anything not found is marked MISSING, never filled
with an invented endpoint. No behaviour changes in this phase.

## 1. What exists today

There is no Communications section. The same facts are spread over three surfaces:

| Surface | Where | Deep links |
|---|---|---|
| Phone page (9 panes: Overview, Notifications, Call log, Messages, Apps, Permissions, Device, Automation, Advanced) | `dashboard.html` `data-view="phone"`, `registerPage('phone', …)`, `phoneSubTab` | `#phone/<pane>` |
| Devices page (cluster cards, printers) | `data-view="devices"`, `renderDevices()` | `#devices` |
| AI notifications card (push rules, alerts inbox, history) | `data-view="ai"` → `#notifyCard`, `renderNotify()` | `#ai` |

Android has no native Messages/Calls screens: `ClusterActivity` shows presence, live
bits (incl. call state) and expandable services; telephony confirmations use
`PhoneConfirmActivity`. The dashboard is the only full comms UI today.

## 2. Mapping table: capability → file/route → permission → test

Status: **REAL** = works end-to-end (mock + unit tests). **PARTIAL** = real but scoped
to one device/page or missing a spec element. **MISSING** = no route/model yet.

| # | Capability (spec screen) | File / route | Permission | Test | Status |
|---|---|---|---|---|---|
| 1 | Call log read (S3) | `GET /api/phone/calllog` (`DashboardCallsMessagesRoutes.kt:186`) → `PhoneTelephony.readCallLog` → `CallLogCore` | `READ_CALL_LOG` | `CallLogCoreTest`, `tests/callsux.test.cjs` | REAL |
| 2 | Messages read, tiers (S2) | `GET /api/phone/messages` (`:198`) → `PhoneTelephony.readSms` → `SmsCore` (full default since SMSUX-R1) | `READ_SMS`+`RECEIVE_SMS` | `SmsCoreTest`, `tests/sms-ux.test.cjs` | REAL |
| 3 | Message read-state toggle (S2) | `POST /api/phone/messages/read` (`:208`) → `setSmsRead` | `READ_SMS` (system route) | `SmsCoreTest` op matrix, `tests/sms-ux.test.cjs` | REAL |
| 4 | Message/conversation delete (S2) | `POST /api/phone/messages/delete` (`:212`) → `deleteSms`, `SmsCore.opPlan` | `READ_SMS`; system delete only as default SMS app | `SmsCoreTest` matrix, mock | REAL (honest local fallback) |
| 5 | Guarded send SMS (S2) | `POST /api/phone/sms` (`:225`) → `requestSms` → `PhoneCallCore`/`SmsCore` + one-time approval | `SEND_SMS` | `ApprovalCoreTest`, `tests/approval.test.cjs` | REAL |
| 6 | Dial / call back (S3) | `POST /api/phone/call` (`:221`) → `requestCall` (`place` = ACTION_CALL) | dial: none; call: `CALL_PHONE` + placement | `ApprovalCoreTest`, mock | REAL |
| 7 | Active call state (S3) | `/api/status.telephonyCallState` (`DashboardOverviewRoutes.kt:43`) + `CallState`/`CallStateCore`; cluster `callState` per member (`Cluster.kt:772`) | `READ_PHONE_STATE` (degrades to `unknown`) | `ClusterCoreTest`, `tests/cluster-call.test.cjs` | PARTIAL — state + badges only; no active-call banner/actions (platform limits apply) |
| 8 | Notifications inbox (S4) | `GET /api/notifications/list`, `POST /api/notifications/dismiss` (`NotificationInbox.handle`, `DashboardNotifyRoutes.kt:18`) | Notification-listener access (special) | `tests/notification-control.test.cjs`, `tests/callsux.test.cjs` | REAL |
| 9 | Notification push rules (S4/S6) | `GET/PUT /api/notify-policies`, `GET/POST /api/notify/settings` (`DashboardNotifyRoutes.kt:28`) | — | `NotifyPolicyCoreTest`, `tests/notify-guard.test.cjs` | REAL |
| 10 | Cluster devices/presence (S5) | `GET /api/cluster` → `Cluster.membersJson()` (`Cluster.kt:742`): id, name, model, android, online, lastSeenAgeMs, callState, status | — (paired mTLS) | `ClusterTest`, `tests/cluster-dashboard.test.cjs`, `tests/device-look.test.cjs` | REAL |
| 11 | Device capabilities (S5) | `GET /api/phone/capabilities`, `GET /api/phone/overview`, `GET /api/phone/device` (`PhoneControl`) | varies per capability | `tests/phone-control.test.cjs` | PARTIAL — per selected node only; no comms-scoped aggregate |
| 12 | Permissions centre + Grant (S3/S6) | `GET /api/phone/permissions`, `POST …/request` (`DashboardCallsMessagesRoutes.kt:292/307`) → `PermissionCenter`/`PermissionCore`; dashboard PERMWEB box | runtime prompts on phone | `tests/permission-web.test.cjs`, `tests/permission-center.test.cjs` | REAL |
| 13 | Audit of comms actions (S6) | `PhoneAudit` (telephony jsonl) + `GET /api/phone/telephony/audit`; MCP audit events | — | `tests/sms-ux.test.cjs`, `tests/approval.test.cjs` | PARTIAL — two trails (phone jsonl + MCP); S6 needs one view |
| 14 | One-time approval (S6) | `Config.sensitiveApproval`, `ApprovalCore`, `/api/settings` | — | `ApprovalCoreTest`, `tests/approval.test.cjs` | REAL |
| 15 | Per-device attribution on comms rows (S1/S2/S3) | — (phone routes read the *selected* node only) | — | — | **MISSING** — the core P1 gap |
| 16 | Unified inbox timeline (S1) | — | — | — | **MISSING** |
| 17 | Retention per data type (S6) | `NotificationInboxCore.Config` (30 d/500 cap) only | — | `NotificationInboxCoreTest` | PARTIAL — no settings UI, no call-log/SMS retention |
| 18 | MMS / attachments (S2) | — | — | — | **MISSING** — spec: honest placeholder |
| 19 | Call-log entry delete (S3) | — (no route) | `READ_CALL_LOG` (+ default dialer for system delete) | — | **MISSING** |
| 20 | Export messages (S2) | client-side CSV in `renderSmsInbox` (`commsExport`) | — | `tests/callsux.test.cjs` | REAL (client-side, loaded rows only) |

## 3. Normalized item contract (P1 target, from spec §7)

One item shape for S1–S4, produced by a pure core (`CommsCore`, Android-free):

```json
{
  "id": "message:<deviceId>:<providerId>", "kind": "message",
  "deviceId": "stable cluster id", "deviceName": "display name",
  "direction": "in | out | missed | none",
  "appOrContact": "string", "address": "string (masked in cluster/shared views)",
  "title": "string", "body": "string (absent in metadata/otp tiers)",
  "timestamp": 1735689600000, "read": true,
  "state": "live | stale | unavailable",
  "actions": ["open", "call", "reply", "delete"],
  "sourceRef": "sms provider _id / calllog _id / notification key"
}
```

Rules (P1 tests must prove): stable id across refreshes; merge key
`kind|deviceId|sourceRef` dedupes reconnects; deterministic order (timestamp desc,
then id); `stale` when the device heartbeat age exceeds the cluster window — never
rendered live; redaction by tier (metadata → masked address, no body; otp → code only)
exactly as `SmsCore`/`CallLogCore` already project today. All three existing shapes
(`CallLogCore.Entry`, `SmsCore.Message`, `NotificationInboxCore.Entry`) already carry
the fields this contract needs, so P1 is a projection, not a new provider.

## 4. Gaps to close (in spec phase order)

- **P1 data core:** rows 15/16 — per-device fetch through the existing cluster proxy
  (`/api/nodes/<id>/…` already used by `Cluster.peerStatus`), `CommsCore`
  normalize/merge/stale/redact + unit tests. No new provider routes.
- **P2 Inbox + Messages:** one sidebar entry `#comms/inbox|messages`; conversation
  view already exists in the Phone pane (SMSUX-R1) and is re-homed, not rewritten.
  MMS stays an honest placeholder (row 18).
- **P3 Calls:** active-call banner from row 7; call-log delete (row 19) only with the
  same default-app honesty as SMS delete.
- **P4 Notifications:** re-home the inbox (row 8) under `#comms/notifications`;
  listener-disabled banner from `hasNotificationAccess`.
- **P5 Devices + Settings:** device picker = existing `clusterDeviceList`; retention
  (row 17) becomes a real setting; one audit view over row 13's two trails.
- **P6:** Playwright matrix (below) + device check.

## 5. Test & evidence plan (spec §14)

- Kotlin: `CommsCoreTest` (normalize, merge/dedup across two devices, redaction per
  tier, stale boundary, retention clamp) — P1 gate.
- Node: route contract for any new `/api/phone/comms…` read (auth, empty-data shapes,
  no 500), dashboard source guards (one entry, deep links, no duplicate nav).
- Playwright (mock server, clearly labelled fixtures): 360/412 px × ar/en ×
  light/dark × {inbox, messages, thread, calls, notifications, devices, settings} ×
  {populated, empty, offline/stale, permission-missing}; zero console errors and zero
  failed requests; screenshots under `tests/dashboard-mock/shots/` (existing harness).
  Until P2 lands the matrix is NOT VERIFIED — harness exists, screens do not.
- Device: real cluster call + SMS + notification with screenshots/logs (P6).

## 6. Gate

P2a landed (24 December 2026): `GET /api/phone/comms` merges this phone's call log, SMS
(full tier) and notification inbox through `CommsCore` with kind filter, search,
pagination and counts. P2b landed: `GET /api/phone/comms/cluster` additionally fetches
every peer's own comms over the existing mTLS peer transport, marks data stale past
the heartbeat window, and lists offline peers with their error. P4 landed (25 December 2026): section sub-navigation deep-links to the existing Phone panes
(Messages/Calls/Notifications), Devices and Settings, plus a listener-disabled banner
driven by the real telephony status. Section UI (P2c) landed 24 December 2026: one Communications nav entry in the Devices group, `#comms` deep link, Inbox over `/api/phone/comms/cluster` with kind/device/search/unread filters and stale badges; Open deep-links into the existing Phone panes.

Phase 0 = this document + `tests/msc-phase0.test.cjs` (pins every file/route named
above so the map cannot silently rot). Next slice by the owner's queue order:
IPCAVOL-R1, then MOBILEUI-R2, then P1. MSC code changes start only at P1.
