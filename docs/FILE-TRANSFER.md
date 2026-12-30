# File Transfer hub (REQ-20261230-011)

One default-off module that brings the phone's file-transfer protocols together: the existing
public-key **SFTP** service, plus new **FTPS/FTP** and **WebDAV over HTTPS** daemons. The dashboard
shows each protocol's state, ports and copy-ready addresses, manages users without ever storing a
plaintext password, and records an audit trail without file contents or secrets.

## Architecture

| Piece | File | Role |
|---|---|---|
| Policy core (pure Kotlin) | `app/src/main/java/dev/phoneserver/FileTransferCore.kt` | Settings validation, sandbox root/path rules, PBKDF2-HMAC-SHA256 verifiers, password generation, endpoint URLs, audit shaping. JVM tests in `FileTransferCoreTest.kt`. |
| Android hub + API | `app/src/main/java/dev/phoneserver/FileTransfer.kt`, `DashboardFileTransferRoutes.kt` | Persists settings in `Config`, writes `etc/filetransfer-users.json` (0600, verifiers only), reads the TLS certificate fingerprint, serves `/api/filetransfer/*`, audits ids/actions only. Wired in `Dashboard.kt` under `authorized(r)`. |
| Native daemon (Go) | `native/filetransfer/` → `libfiletransfer.so` | FTPS explicit (`AUTH TLS`, mandatory by default), optional plaintext FTP, WebDAV over HTTPS (Basic auth + self-signed TLS), sandboxed filesystem, audit JSONL. Built by `native/build.sh` for every ABI. |
| Existing SFTP | `native/sshd/` (`github.com/pkg/sftp`) | Unchanged. File Transfer shows its enabled state, SSH port and authorized-key count; SFTP stays **public-key only** (no password auth, no SFTP read-only switch — not implemented and not claimed). |
| Dashboard UI | `app/src/main/assets/dashboard.html`, `dashboard-i18n.js` | File Transfer view: status cards, endpoints, settings, plaintext-FTP warning, users (create/rotate/delete), audit tail. EN/AR/PT-BR catalogues. |

### Processes and ports

- Unrooted Android cannot bind ports below 1024, so nothing uses 21, 445 or 990. Defaults:
  **FTPS 2121**, **WebDAV 8443**, passive data range **50000–50100** (configurable, >= 1024).
- Reserved ports Phone Server already uses (8080, 8800, 8801, 8022) are rejected.
- The daemon binds `bindHost` (default `127.0.0.1`; `0.0.0.0`, a LAN IP or a Tailscale hostname are
  explicit choices). It never opens a WAN port, never edits UPnP or Cloudflare Tunnel routes.
- One `filetransfer` process runs when the hub is enabled and at least one of FTPS/plain FTP/WebDAV
  is on; each listener is passed independently, so a single-protocol setup only starts that listener.
- Default-off: `filetransfer_enabled=false`, `filetransfer_ftp=false`, `filetransfer_ftp_plain=false`,
  `filetransfer_webdav=false` in `Config`.

### Firewall reality (unrooted Android)

Like SSH, the app cannot filter ports owned by other processes and has no root firewall. Protection
relies on binding loopback/LAN/Tailscale addresses, strong generated passwords, TLS and the
read-only toggle. Do not expose these ports through Cloudflare Tunnel or port forwarding unless the
network path itself is trusted. The `0.0.0.0` bind and plaintext FTP are labelled as warnings in the
dashboard.

## Security rules enforced

- **No anonymous login.** FTP, FTPS and WebDAV reject missing or empty credentials. `anonymous` and
  `ftp` are reserved usernames and cannot be created.
- **Secrets never persist in plaintext.** Creating or rotating a user generates a 24-character
  unambiguous password returned exactly once with `Cache-Control: no-store`; the daemon receives
  only a salted PBKDF2-HMAC-SHA256 verifier (120,000 iterations) in `etc/filetransfer-users.json`
  (mode 0600). `GET` endpoints never return passwords, salts or hashes; audit entries never contain
  passwords or file contents.
- **TLS.** FTPS requires `AUTH TLS` before login unless plaintext FTP is explicitly acknowledged;
  WebDAV is HTTPS-only. The daemon generates a self-signed ECDSA P-256 certificate on first start
  (`etc/filetransfer-tls.crt`/`.key`, 0600) and the dashboard shows its SHA-256 fingerprint so the
  first connection can be verified. `Verify` failures on a client are expected for a self-signed
  certificate until the fingerprint is trusted.
- **Sandbox.** Every client path is resolved with `os.Root` under the allowed roots (`home`, `www`,
  `apps` inside the app's files dir). `..`, NUL bytes, absolute escapes and symlinks that leave the
  root are rejected. A single root is exposed at `/`; multiple roots appear as top-level folders.
- **Read-only toggle.** Global (and per-user) read-only refuses uploads, deletes, renames, mkdir and
  WebDAV write methods (`PUT`, `MKCOL`, `DELETE`, `MOVE`, `COPY`, `PROPPATCH`, `LOCK`) with 403.
  Before creating the daemon, read-only is on by default.
- **Limits.** Max file size 256 MiB (rejected before/while writing), max 16 concurrent FTP
  connections, FTP idle timeout 300 s, bounded passive port range (<= 200 ports), bounded audit tail.
- **Rotation.** User verifier files are re-read on every login/request, so a rotated or deleted user
  is refused immediately; existing FTP control sessions close when the daemon restarts.

## Protocol notes

- **SFTP** — existing `sshd` module (`ssh -p <port>`), public-key login only. The File Transfer API
  exposes `sftp: {enabled, port, keys}` read from the existing configuration; it does not enable
  password auth or a read-only subsystem (documented limitation).
  **T4 audit (2026-12-30):** SFTP is served by the existing SSH daemon (`native/sshd`, pkg/sftp).
  Authentication is public-key only (`authorized_keys`), never password; the host identity is the
  SSH host key (`paths.sshHostKey`, shown/fingerprint-auditable via SSH settings). Access is
  observable through the SSH service log (`/api/logs?name=sshd`) and the dashboard service state;
  there is no separate File Transfer password DB for SFTP. Read-only SFTP is **NOT IMPLEMENTED**
  (and not claimed) — SFTP inherits the SSH user's filesystem permissions inside the proot sandbox.
  Real client/device audit is NOT VERIFIED on this host.
- **FTPS / FTP** — `github.com/fclairamb/ftpserverlib` with a sandboxed `afero.Fs`. Explicit FTPS
  (`AUTH TLS`) on port 2121 by default. Plain FTP is off and needs `acknowledgePlaintext=true` in the
  settings request; the UI shows a confirmation warning because the password is sent unencrypted.
  Passive mode with the configurable port range; active mode is disabled to avoid FTP bounce.
- **WebDAV over HTTPS** — `golang.org/x/net/webdav` handler + `webdav.NewMemLS()` lock system behind
  a Basic-auth middleware (no built-in auth in x/net/webdav). Default port 8443. Mountable as a
  network drive on Windows/macOS/Linux/Android WebDAV clients. File size limits and read-only
  enforced per request.
- **SMB/CIFS** — **not implemented**; see the timeboxed feasibility decision below.

## SMB/CIFS feasibility decision (timeboxed, T4)

The previous inventory already rejected Samba on unrooted Android (`docs/MODULES-INVENTORY.md`).
A timeboxed review confirmed no practical path in this slice:

1. Port 445 is privileged (< 1024); unrooted Android cannot bind it, so standard SMB clients would
   need a custom port that Windows/macOS SMB clients do not support for normal mounts.
2. A pure-Go user-space SMB server (e.g. `go-smb2` server / `samba` cross-build) either needs
   port 445 or lacks stable, maintained server support with Kerberos/NTLM and locking parity.
3. Shipping Samba in Alpine would add a heavy package and requires root/namespace tricks the app
   avoids.

Decision: **do not ship SMB**; offer WebDAV over HTTPS (mountable on every desktop/mobile OS) and
FTPS instead. Revisit only if a maintained unprivileged Go SMB server with non-445 support becomes
practical. This is recorded here and in `docs/MODULES-INVENTORY.md`.

## API summary (`/api/filetransfer/*`, session-gated)

- `GET /api/filetransfer/status` — hub settings, per-protocol state, ports, endpoints, TLS
  fingerprint, SFTP info, users (names/read-only/created only), audit tail, warnings. Never secrets.
- `POST /api/filetransfer/settings` — `{enabled?, ftpEnabled?, ftpPlainEnabled?, webdavEnabled?,
  ftpPort?, webdavPort?, bindHost?, passiveMin?, passiveMax?, readOnly?, roots?,
  acknowledgePlaintext?}` validated by `FileTransferCore.validate`; audited.
- `POST /api/filetransfer/users` `{name, readOnly?}` — creates a user; returns the generated password
  once (`Cache-Control: no-store`).
- `POST /api/filetransfer/users/{name}/rotate` — new password once; old verifier replaced.
- `DELETE /api/filetransfer/users/{name}` — removes the verifier.
- `GET /api/filetransfer/audit` — bounded recent audit entries (no passwords or file contents).

All state-changing calls audit via `mcp.auditEvent` with ids/flags/ports only.

## Usage guide (brief)

1. In the dashboard open **File Transfer**, enable the hub and pick **FTPS** and/or **WebDAV HTTPS**
   (keep plaintext FTP off unless a client cannot do TLS).
2. Set bind host (use the phone's LAN IP or Tailscale address to reach it from other devices), keep
   the default ports or choose other high ports, and decide on read-only.
3. Create a user; copy the generated password immediately (shown once).
4. Connect: FTP client `ftps://<host>:2121` (explicit TLS) or WebDAV client
   `https://<host>:8443` — accept/verify the SHA-256 fingerprint shown in the dashboard.
5. Over Tailscale, use the Tailscale hostname printed in the endpoints list. Do not port-forward
   these ports on the router.

## Verification scope

Kotlin policy tests (`FileTransferCoreTest.kt`), Go daemon tests (`native/filetransfer/*_test.go`)
and Node/mock tests cover validation, auth, traversal, read-only, TLS handshake and WebDAV methods.
Real client mounts on Windows/macOS/Linux/Android, real phone daemon execution and device visual
checks are **NOT VERIFIED** on this host (CI only).
