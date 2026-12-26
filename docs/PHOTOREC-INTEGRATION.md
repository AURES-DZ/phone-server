# PhotoRec integration — Phase A feasibility and design (REQ-20261223-160)

Date: 26 December 2026 · Scope: Phone Server (`my-main` only) · RULE-031 CI-only verification.
No recovery execution was performed on any real device in Phase A.

## 1. Source-driven package evidence (Alpine aarch64)

Official Alpine package index (`pkgs.alpinelinux.org`), queried 26 December 2026:

| Branch | Package | Version | Repository | Arch | License | Build date | Source URL |
|---|---|---|---|---|---|---|---|
| v3.20 | `testdisk` (upstream includes `photorec` and `testdisk`) | `7.2-r1` | main | aarch64 | GPL-2.0-or-later | 2024-05-12 | https://pkgs.alpinelinux.org/packages?name=testdisk&branch=v3.20&arch=aarch64 |
| v3.22 | `testdisk` | `7.2-r1` | main | aarch64 | GPL-2.0-or-later | 2024-05-12 | https://pkgs.alpinelinux.org/packages?name=testdisk&branch=v3.22&arch=aarch64 |
| edge | `testdisk` | `7.2-r4` | main | aarch64 | GPL-2.0-or-later | 2026-11-29 | https://pkgs.alpinelinux.org/packages?name=testdisk&branch=edge&arch=aarch64 |

- **Recommendation**: install on demand from Alpine `main` with `apk add --no-cache testdisk`
  (pinning/choosing the Alpine branch in the module install script; v3.20/v3.22 present
  `7.2-r1`, edge `7.2-r4`). The package is in `main` for aarch64, so no third-party repo is
  needed.
- **Alternative if the pinned Alpine image ever drops the package**: Termux `pkg install
  testdisk` (aarch64) or a pinned static upstream release binary, installed only with a
  verified SHA-256 checksum. Not chosen as primary because Phone Server already ships Alpine
  and an on-demand module pattern (OpenCode) with signed repositories.
- **Package-content caveat**: the index proves the `testdisk` package version/arch; upstream
  `testdisk` ships both `testdisk` and `photorec` binaries. Phase B must run `command -v
  photorec` after install and fail the module install visibly if absent.

## 2. CLI verification in the module environment — NOT VERIFIED in this sandbox

- Host shell evidence: `command -v photorec testdisk` → **not installed**; `proot` → **not found**;
  the orchestrator environment has no Alpine/proot root and no Android device.
- Therefore `photorec --version`, `--help`, `--list` output **could not be captured here** and
  is explicitly **NOT VERIFIED** (sandbox lacks the module environment/device). Phase B must
  capture those exact outputs inside the installed Alpine module before claiming support.
- No local compile/build/test was run (RULE-031); CI is the verification gate for code.

## 3. Block/USB visibility through the app root path

- Host shell: `ls /dev/block` → `Permission denied`; no device nodes are readable from this
  sandbox; no names/serials are reported.
- On Android inside Phone Server's Alpine/proot: `proot` provides a **userspace fake root**.
  It does **not** grant kernel access to `/dev/block/*` or USB block devices. Without root /
  privileged access, raw block reads fail with permission errors; Android's scoped storage
  and SELinux do not expose block devices to ordinary apps.
- What is visible without root: Safari/Android Storage Access Framework (SAF) picked **image
  files** (byte files the user explicitly selects), app-private storage files, and existing
  dashboard `Files` uploads. USB mass-storage volumes are exposed by Android as documents/SAF
  trees or `usb://` handles, not as `/dev/sd*`.
- Root level required for raw block paths: real `root` (or an explicitly privileged helper
  outside proot that SELinux permits; Shizuku/ADB shell is not guaranteed and must fail
  closed). **Never** assume proot root equals raw disk access.
- Device list: none visible/enumerated in this phase; no recovery attempted.

## 4. Design

### 4.1 Install-on-demand module
- New catalog entry `photorec` (edition `full`, category `files`/`other`, no port, `openable:
  false`), installed only on demand like OpenCode; `install`: `apk add --no-cache testdisk`
  plus `command -v photorec` verification; `uninstall`: `apk del testdisk` (or leave Alpine
  package manager state honest); `update`: `{kind: "apk", packages: ["testdisk"]}`; no fixed
  service daemon; runs only during an explicit job via Alpine.
- The module is a tool, not an always-on daemon; Jobs serializes runs and holds the wake lock
  only while a job runs.

### 4.2 Dashboard flow
1. **Mode picker**: `Image file (no root)` first and default; `Raw block device (root /
   privileged)` only shown when the guardian reports real privileged access and the user
   explicitly unlocks it (fail closed otherwise).
2. **Device picker**: image mode uses SAF/file picker to copy the chosen image into an
   app-private work dir (or references an existing app file); raw mode lists only enumerated
   block devices with names/sizes from a real privileged probe, never serials; internal
   system partitions are never selected by default and require an explicit separate
   confirmation.
3. **Scan options**: filesystem auto/ext2/ext3/ext4/fat/ntfs/exfat as supported by the
   installed PhotoRec; file-family toggles (default all); read-only option display.
4. **Output dir + free-space guard**: user picks/confirms app-private output folder; guard
   requires free space >= estimated recovery margin (default 1.2× source size, user can
   adjust) and refuses to start when insufficient; never writes to the source path.
5. **Job with progress/log + cancel**: `Jobs` job with live log tail and progress parsed from
   PhotoRec output; Cancel kills the proot process group cleanly and leaves recovered files
   until user clears them; one job at a time via existing installer executor.
6. **Results gallery**: list recovered files (type/size/preview where available), open/share
   through existing dashboard file/share routes; no secrets in logs/UI.

### 4.3 Safety rules (binding)
- **Read-only scans**: source device/image is never modified; PhotoRec invocation must not
  use repair/write modes.
- **Explicit confirmations**: starting a scan requires a confirm dialog naming exact
  source and output; raw block devices require a second typed confirmation and privilege
  evidence; enabling raw mode is opt-in.
- **Never default-scan internal system partitions** (`/dev/block/by-name/system`, `super`,
  `userdata` unless the user explicitly selects them after warnings); refuse automatic scans
  on app start/boot.
- **Image-file mode (no root)** is the fallback and preferred first release path.
- **Own-data-only disclaimer**: only scan media/images you own or are authorized to recover;
  recovery is best-effort, may return unrelated/partial files, and overwriting output is
  refused unless explicitly confirmed.
- **TestDisk partition repair is deferred** as a separate dangerous companion with its own
  confirmations/guards; not part of this module release.
- No root escalation from proot; fail closed on missing privilege/permission.

## 5. Go / no-go recommendation for Phase A

**GO — image-file mode first (no root) + install-on-demand `photorec` module; raw block mode
only as a later privileged opt-in after a real-device Phase B probe; TestDisk partition
repair deferred.**

Rationale: Alpine aarch64 package availability is proven from the official index (v3.20/v3.22
`7.2-r1`, edge `7.2-r4`), but raw block access is unavailable from proot/ordinary Android
apps and CLI execution could not be verified in this sandbox. Shipping the no-root image-file
workflow first is honest, safe and useful for disks/USB images the user can select, while the
module gives a path to verified CLI support. Phase B must capture `photorec --version/--help/
--list` inside the module environment and test only synthetic/isolated image files (never real
devices in this phase).

## 6. Phase A acceptance

- Feasibility/design doc committed and pushed on `my-main` (this file).
- Package evidence cited with version/arch/branch/source URL.
- Go/no-go: GO image-file mode + module, raw block deferred, TestDisk repair deferred.
- No recovery execution on real devices; CLI/module/device checks marked NOT VERIFIED with
  exact sandbox evidence.

## 7. Phase B skeleton slice (26 December 2026)

- `PhotoRecCore` (pure, Android-free) implements the safety guard skeleton: default
  `image-file` mode, `block` mode requires explicit privilege + confirmation, 1.2x free-space
  guard, same source/output refusal, file-family allowlist, and a read-only PhotoRec argv
  planner (`command()` only plans; no process execution in the core). `PhotoRecCoreTest`
  covers allowed/blocked paths; `tests/photorec-skeleton.test.cjs` guards the contract.
- Module catalog install-on-demand, dashboard job UI/progress/cancel/results gallery remain
  PHOTOREC-1 pending work; NOT VERIFIED on device; no recovery executed.
