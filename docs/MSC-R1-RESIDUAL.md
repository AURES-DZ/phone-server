# MSC-R1 residual acceptance check — REQ-20261223-078

Honest status of the 15 acceptance criteria in `docs/governance/MSC-R1-SPEC.md` as of
25 December 2026. **REQ-20261223-078 remains [~] (stays open):** the item is not closed until
real-device checks and the rendered Playwright matrix are genuinely green. Evidence below is
limited to what was actually run in the sandbox; device/browser items are marked NOT VERIFIED.

| # | Criterion | Status | Evidence |
|---|---|---|---|
| 1 | One Communications sidebar entry, no duplicate/dead route | MET | `tests/msc-comms.test.cjs` counts one `href="#comms" data-tab="comms"` and section view |
| 2 | Six screens reachable and deep-linkable | PARTIAL | Sub-nav links `#comms`, `#phone/messages`, `#phone/calllog`, `#phone/notifications`, `#devices`, `#settings/server` pinned; back-navigation behavior NOT VERIFIED on device |
| 3 | Every row real provider or explicit empty/unavailable state | MET | `CommsCore.merge` + `localCommsItems` route tests; mock fixtures marked test-only; live provider rows NOT VERIFIED on device |
| 4 | Cluster merge two devices without duplicates, attributed | MET | `CommsCoreTest` merge/dedup + `tests/msc-comms.test.cjs` cluster route (offline peer listed); real cluster transport NOT VERIFIED |
| 5 | Offline device visibly stale, actions disabled with reason | PARTIAL | Offline/stale badges + device card online/offline and error reason; wake action not yet in the S5 card |
| 6 | Missing permission names permission + Grant, no crash | PARTIAL | PermissionCore/Center matrix + deep links, `tests/permissions-declarations.test.cjs`; on-device grant NOT VERIFIED |
| 7 | Messages list -> thread -> guarded send -> delete confirm+audit | PARTIAL | Existing SMS UX + `tests/sms-ux.test.cjs`/`callsux.test.cjs`; MMS/attachments explicitly MISSING; device send NOT VERIFIED |
| 8 | Calls log, missed filter, guarded call-back, active-call state | PARTIAL | `tests/callsux.test.cjs`, missed direction filter + call banner in `tests/msc-comms.test.cjs`; device call-back NOT VERIFIED |
| 9 | Notifications per-app grouping, supported actions, listener banner | PARTIAL | `tests/callsux.test.cjs` grouping/policy/dismiss/bulk clear + `commsListenerBanner`; original notification actions not exposed |
| 10 | Arabic RTL + English LTR at 360/412, zero overflow, screenshots | NOT VERIFIED | Matrix cells configured in `tests/dashboard-mock/visual-check.cjs` (`runCommsMatrix`); no Chromium in sandbox, CI `visual.yml` verdict pending |
| 11 | Playwright matrix green (2 widths x 2 langs x 2 themes x 6 screens) | NOT VERIFIED | `visual.yml` runs `runCommsMatrix`; rendered matrix has not run locally (honest limit) |
| 12 | a11y checks (labels, contrast, focus) per screen | PARTIAL | Static guards in `mobile-dashboard`/`msc-comms`; rendered a11y matrix NOT VERIFIED |
| 13 | No secret in artifacts/logs; gitleaks clean | PARTIAL | `tools/secmon-baseline.mjs` local clean (0 real hits); pinned gitleaks v8.24.2 CI gate configured, CI verdict pending |
| 14 | Unit/route tests for new endpoints and merge logic | MET | `CommsCoreTest`, `NotificationInboxCoreTest`, `tests/msc-comms.test.cjs` (11 checks incl. real mock round-trips); JVM verdict is CI's |
| 15 | User guide + developer notes + release notes entry | PARTIAL | `docs/MSC-R1-PHASE0-AUDIT.md`, ROADMAP progress and this residual doc; release-notes entry still to add at release time |

## Remaining work before closing REQ-078

1. Run the rendered Playwright comms matrix (`visual.yml` / `runCommsMatrix`) and fix any
   overflow/console/request issues it surfaces.
2. Real-device check: at least one incoming call, one SMS and one notification across two
   cluster phones, including offline/stale and permission-missing states.
3. Fill the identified functional gaps: S5 wake action + capability badges, S6 call-log/SMS
   retention and approval shortcuts/audit list, S4 supported notification actions, MMS honest
   placeholder where platform data is unreadable.
4. Update release notes when the above are verified; only then move REQ-20261223-078 to done.

Related evidence: `docs/MSC-R1-PHASE0-AUDIT.md`, `tests/msc-comms.test.cjs`,
`tests/msc-core.test.cjs`, `tests/callsux.test.cjs`, `tests/sms-ux.test.cjs`,
`tests/dashboard-mock/visual-check.cjs`.
