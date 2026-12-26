# DESKTOP2-R0 — desktop parity audit (read-only)

Owner request `REQ-20261222-054`: the desktop program's icon was outdated and it is
not up to date with every app feature (the icon itself is already fixed and guarded
by `tests/desktop-icon.test.cjs`). This audit compares `desktop/` with the current
phone/dashboard capabilities. **No app code changed in this task.**

## What the desktop app is today

One static Rust binary (~3.4k lines incl. the single-page UI) at `desktop/`:
commands `ui|run|webcam|pair|status|unpair` (`desktop/src/main.rs`), a small local
web UI (`ui.html`: Camera card + pairing + MacroPads log), a virtual-camera/MJPEG
webcam path (`camera.rs`, `platform/{windows,linux,macos}.rs`, `vcam-win`), MacroPads
action execution (`actions.rs`), and publisher credits + a signed-build path from
SIGN-R1. It connects **to the phone** over plain HTTP (dashboard port).

## Capability matrix

| Capability | Desktop today | Phone / dashboard today | Gap | Priority | Proposal |
|---|---|---|---|---|---|
| Webcam / desktop camera | REAL — preview, presets, virtual cam (Win11 beta), MJPEG :8891 | Desktop page, PERMWEB grant box, IPCAVOL/IPCTALK | Desktop-side quality/transport controls absent | P1 | R1: surface AUDIOQ profiles + talk state in desktop UI |
| MacroPads | REAL — keys, decks from phone, dry-run | Full deck editor in dashboard | Editor is dashboard-only (fine) | P3 | R3: deck status/read-only mirror in desktop UI |
| Pairing / connection | REAL — code pairing, status, unpair | `dkPair` flow, tokens | No cluster/multi-phone picker | P2 | R2: list paired phones from `/api/cluster`, pick the webcam source |
| Files | MISSING | Full Files page + transfers | Cannot browse/download from desktop | P2 | R2: read-only file list + download via existing API |
| Notifications | MISSING (log only) | Inbox, policies, alerts (MSC S4) | No desktop surface | P3 | R3: mirror unread counts + inbox list |
| Updates (app update) | MISSING | Updates page, silent install | Desktop never checks for its own update | P1 | R1: check the existing release asset SHA256SUMS, prompt, never auto-install |
| Settings | PARTIAL — local options only | Full Settings + prefs | Two settings worlds | P2 | R2: show paired-phone settings server-side (read-only) |
| Logs | PARTIAL — MacroPads action log | Service/module logs, audit | No phone logs | P3 | R3: link/show recent audit entries |
| Cluster devices | MISSING | Devices page + call state | Cannot see other phones | P2 | R2: device list from `/api/cluster` (reuse, no new route) |
| AI chat | MISSING | AI page + OpenCode card | None | P4 | R4 only if demand; reuse the dashboard, do not fork a chat engine |
| Printers | MISSING | PRINT-R1 devices & printers | Cannot print from desktop | P3 | R3: print text to a saved printer via `/api/printers/print` |
| Phone control (battery/apps) | MISSING | Phone page | None | P4 | Out of scope unless R1–R3 prove demand |
| Talk / volume | MISSING | IPCTALK + IPCAVOL + AUDIOQ | Desktop mic/speaker not wired | P2 | R2: Talk button reusing `camera/talk` chunks |

## Phased plan (no rebuild in this task)

- **DESKTOP2-R1 — freshness (partial, 24 December 2026; about polish 26 December 2026):** the desktop UI shows its running version (from /api/status), a manual "Check for updates" link to the releases page, and an About & updates card naming the publisher and explicitly stating that update checks are manual only with no auto-download/install (the desktop has no TLS stack to check releases itself - stated honestly). Guarded by `tests/desktop-parity.test.cjs` + `tests/desktop-about.test.cjs`. **R2 connection progress (26 December 2026):** added a read-only Connection details card in the desktop UI showing real `/api/status` fields (connection state, paired phone, address, computer ID, remote-commands gate) with safe empty dashes when unpaired; **R2 multi-phone picker slice (26 December 2026):** phone exposes `GET /desktop/v1/cluster` (pairing-token authenticated, read-only self+members summary); desktop Rust proxies it as local `/api/cluster`; UI card lists real cluster phones (name/model/online, safe unpaired/unavailable states) as a read-only picker. **R2 read-only Files slice (26 December 2026):** phone exposes read-only `GET /desktop/v1/files` (roots/listing) and `GET /desktop/v1/files/download` through `FileBrowser`'s allowlisted roots and path/symlink checks (no write/upload/delete endpoints); desktop Rust proxies local `/api/files` and streams `/api/file`, and the UI adds a read-only Files card with root picker, folder navigation and download links. The prior rustfmt failure (Desktop run 51963986262) was fixed and verified green by run 51970705560. Changing the webcam source, Talk controls, phone settings read-only view, AUDIOQ profile display and certificate checks remain. Cargo cannot run in this sandbox (qroot crash), so desktop Rust changes are NOT VERIFIED locally; the Linux and Windows Desktop CI checks are the verifiers, and rendered UI remains NOT VERIFIED on this host.
- **DESKTOP2-R1 — freshness:** self-update check against the release assets,
  publisher/about surface polish, AUDIOQ profile display. Gate: node guards +
  Windows CI build inspected (resource/signature).
- **DESKTOP2-R2 — connection:** multi-phone picker from `/api/cluster`, read-only
  Files, Talk button, phone settings read-only view.
- **DESKTOP2-R3 — mirror:** notifications mirror, audit/log tail, MacroPads deck
  status, print-to-saved-printer.
- **DESKTOP2-R4 — evaluate:** AI chat reuse decision (embed dashboard vs none);
  only with measured demand.

## Risks

- The binary must stay small/static (no framework creep); every addition reuses the
  existing phone API, never a second server or credential store.
- Windows virtual camera is beta; any desktop change needs a Windows CI run and a
  real-machine check (NOT VERIFIED here).
- Signing depends on the owner's certificate secret (SIGN-R1); unsigned builds must
  stay honestly labelled.
- Feature parity can become an infinite catch-up loop — R1–R3 are capped lists;
  new items enter through the roadmap, not by accretion in the UI.

## Evidence

Inventory basis: `desktop/src/{main,app,camera,actions,config,controls,http,ui}.rs`,
`desktop/src/ui.html` (Camera + pairing + MacroPads cards only),
`desktop/Cargo.toml`, `desktop/README.md`. Guard: `tests/desktop-parity.test.cjs`.
