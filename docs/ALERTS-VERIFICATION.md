# Alerts verification closure — REQ-20261223-087

Closure evidence for the outside-connection alerts slice (code `5950bbd` and follow-ups).
Run 26 December 2026:

- `node --test tests/alerts.test.cjs tests/connection-guard.test.cjs` → **pass 11 / fail 0**
  (11 tests).
- Classifier cases (`ConnectionGuardCore.kt` + `ConnectionGuardCoreTest`): every network kind
  covered — loopback, LAN, CGNAT, PUBLIC, UNKNOWN; allowed networks (loopback/LAN/CGNAT) never
  alert; outside attempts alert once per cooldown/dedup key (ip|port).
- Request path (`Alerts.fileConnection` called from `Dashboard.handle` for every request):
  files through the existing Alerts gate with ip/port/verdict only — no token, password,
  header or payload is included; cooldown persisted.
- Settings/UI: `connAlertsEnabled` defaults on, validated boolean via `/api/settings`, dashboard
  toggle `id="connAlerts"` wired, EN/AR/PT-BR labels guarded; mock round-trip covers on/off and
  rejects non-boolean.
- Related SECMON baseline (`docs/SECMON-R1-BASELINE.md`) records the same evidence; CI
  preflight/node tests keep these guards green.

## Honest limits

- **NOT VERIFIED on a real device:** an actual external connection attempt reaching the
  OnePlus phone from outside the LAN/CGNAT and producing the Android notification/alert entry
  has not been observed in this sandbox (no device/network exposure). The classifier and
  request-path behavior are verified by unit/mock tests only.
