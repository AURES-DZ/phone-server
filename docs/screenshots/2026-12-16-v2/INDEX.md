# Visual batch V2a — layout floors, modals, polls gate, updates covenant (2026-12-16)

Base: remote `9698a873e1c678a5acfa6ea6fbea9ae9b5ab95c2` (after the v1.0.49
release fix). Method: dashboard mock server (`tests/dashboard-mock/`,
login `demo`, recent seeded) + headless Chromium (already-installed
local binary, no downloads). Lab renders on the remote base — device
appearance stays NOT VERIFIED until the owner installs a build with
this batch and retakes shots on the phone (clean-update trial).

## Roots fixed

| # | Root | Fix |
|---|---|---|
| R1 | `.item` never wrapped and `.grow` (`flex:1`, `min-width:0`) collapsed to 0 beside the non-shrinking `.acts` cluster: service names rendered one letter per line (`paintServices`) | Phone floors: `.item` wraps, `.grow` gets `flex:1 1 170px; min-width:min(170px,100%)`, `.acts` wraps; the duplicate module switch (`toggleSvcMod`) is hidden on phones (`svc-modswitch`, desktop keeps it) so services show one switch plus an actions row below |
| R2 | `updateBreadcrumbs()` injected the breadcrumb nav as the first flex item inside `.page-head`, squeezing the title block to its longest word (Phone control title/description in a ~22px column) | Breadcrumbs render as their own row above `.page-head`; `.page-head > .grow` also gets a 220px phone floor |
| R3 | Module card descriptions silently clamped to 3 lines ≤640px (`-webkit-line-clamp:3`) | Clamp rule removed; descriptions wrap in full at every width |
| R4 | Sign-in/connection dialogs: `dl` had no CSS (stacked block, ragged values), backdrop only 45% opaque, no header close button | `dl` becomes a label/value grid, backdrop 62% opaque, dialog explicitly centred, header ✕ close wired in both connection dialogs; the first-account explanation already in the sign-in dialog is unchanged (Forgejo 13001/Gitea 13000 with `hasConnection=false` is first-account creation by design, not a broken connection) |
| R5 | `api()` bounced to the login screen on ANY 401, including peer-node responses during polls — a healthy session could be yanked mid-poll / loop | Only a local-node 401 bounces (`localReq` gate); peer-node 401s surface as request errors the pollers already absorb quietly |
| R6 | Updates panel hid the signing state: `epoch`/`latestEpoch` existed in the status payload but were never displayed, and the clean-install state offered no package download (green button correctly absent cross-epoch) | Panel hint shows `Signing epoch: <epoch> → <latestEpoch>`; clean-required state gains a primary download of the latest `phone-server-<version>-arm64-v8a.apk` |

Item (5) release side: the published `v1.0.49` arm64 APK's certificate
SHA-256 computed from the downloaded asset is
`1995e571e0f58819bb903f860084974b2896b499dedae89b7e52a83628c54b1c`,
identical to the clean pin — the release assets ARE clean-signed; a
device reporting `cleanInstallRequired:true` at the same version has
not installed this asset (its own cert differs), which the new panel
epoch display now makes visible. `release.yml`'s assert step now also
prints a machine-readable `release-cert-sha256=<fp>` line and still
fails on any pin mismatch.

## Measurements (CSS px, mock render)

| Surface | Before | After |
|---|---|---|
| Overview services 360 en (first `.item .grow`) | w0 (collapsed), item h189 | w266, item h122 (actions wrapped below), `toggleSvcMod` hidden |
| Overview services 412 ar | grow w32 | grow w318, one switch visible |
| Phone control head 360 en | h1/sub w21.7 (word column), head h523 | h1/sub w225.5, head h126, breadcrumbs own row |
| Module description 360 en | `-webkit-line-clamp:3` | clamp `none`, full wrap |
| Sign-in dialog 360 en / 412 ar | dl `block`, backdrop rgba .45, no close | dl `grid` (label/value columns), backdrop .62, header close present |

## Shots (this directory, 16 files + this index)

Before/after pairs, same script and states:

- `before|after-overview-360-en.png`, `before|after-overview-412-ar.png`
- `before|after-phone-360-en.png`, `before|after-phoneapps-360-en.png`
- `before|after-modules-360-en.png`
- `before|after-signin-360-en.png`, `before|after-signin-412-ar.png`
- `before|after-updates-360-en.png` (mock fixture state, not cleanReq)

Pins: `tests/ui-overflow.test.cjs` (floors, crumbs placement,
description clamp, dialog grid/backdrop/close, epoch/download i18n)
and a new VM test in `tests/mobile-dashboard.test.cjs` (peer-node 401
never bounces a healthy local session; local 401 still does).

## Named deferrals (not in this batch, no claims)

- Backup-scope decision (`.psbackup` inclusion of sessions/vault/
  AdGuard config/module connections) and the session-length handling
  that depends on it: next backend batch with round-trip tests.
- OpenCode module open-data root (research live diagnosis) and Polls
  beyond the 401 gate; AI model cards (live payload is empty:
  models=0/providers=0 — lab mock data only, named as such).
- RAM inventory (`ai` on 8090 running without a loaded model):
  operational note from research, no code change here.
- Device WebView rendering of everything above: NOT VERIFIED until
  the owner installs a clean-signed build from this line and retakes
  shots through the clean-update trial.
