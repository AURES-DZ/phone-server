<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/logo/phone-server-logo-dark.svg">
    <img src="docs/logo/phone-server-logo-light.svg" alt="Phone Server — turn an old Android phone into a home server" width="520">
  </picture>
</p>

<p align="center">
  <a href="https://github.com/AURES-DZ/phone-server/releases/latest"><img src="https://img.shields.io/github/v/release/AURES-DZ/phone-server?include_prereleases&label=release&color=2ea043" alt="Latest release"></a>
  <a href="https://github.com/AURES-DZ/phone-server/actions/workflows/build.yml"><img src="https://img.shields.io/github/actions/workflow/status/AURES-DZ/phone-server/build.yml?branch=my-main&label=Build" alt="Build workflow status"></a>
  <a href="https://github.com/AURES-DZ/phone-server/actions/workflows/visual.yml"><img src="https://img.shields.io/github/actions/workflow/status/AURES-DZ/phone-server/visual.yml?branch=my-main&label=Visual" alt="Visual workflow status"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-GPL--3.0-34d399" alt="License GPL-3.0"></a>
  <img src="https://img.shields.io/badge/Android-10%2B-34d399" alt="Android 10 or newer">
  <img src="https://img.shields.io/badge/root-not%20needed-0f7a54" alt="No root needed">
</p>

<p align="center">
  <b><a href="https://aures-dz.github.io/phone-server/">Website</a></b> ·
  <a href="https://aures-dz.github.io/phone-server/guides/">Guides</a> ·
  <a href="https://github.com/AURES-DZ/phone-server/releases/latest">Latest release</a> ·
  <a href="#download-and-quickstart">Download</a> ·
  <a href="#phone-server-desktop">Desktop companion</a> ·
  <a href="#documentation">Docs</a> ·
  <a href="https://github.com/AURES-DZ/phone-server/issues/new/choose">Feedback</a>
</p>

---

**Phone Server turns an old Android phone into a self-hosted home server.** One APK, no root, no
Termux: start the server, open the web dashboard, and run Jellyfin, Immich, a NAS for USB drives
and microSD cards, DNS filtering, Git hosting, local AI, MCP for assistants, and more. The same
phone can sit on your desk as a clock, a MacroPads button deck, or a wireless webcam through the
Desktop companion.

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/screenshots/dashboard-overview-dark.png">
    <img src="docs/screenshots/dashboard-overview-light.png" width="920" alt="Phone Server web dashboard overview with server vitals, sidebar navigation and module cards">
  </picture>
</p>

*Real dashboard rendered with mock API data (dark and light). Phone stills come from an emulator.
They are product views, not hardware benchmarks.*

## At a glance

| | |
|---|---|
| **Phone app** | Material 3 UI with wallpaper colours, dark and OLED themes, clock mode, PIN/biometric lock |
| **Modules** | 30+ installable apps from `apps.json` plus built-in services (SSH, Caddy, AI, MCP, network tools) |
| **Dashboard** | Aurora design system, live vitals, files, terminal, updates, guides, English / Arabic / Português |
| **Assistant tools** | MCP server with its own token and audit log; local llama.cpp and cloud AI providers; OpenCode module |
| **Remote access** | Tailscale and Cloudflare Tunnel; Wi-Fi repeater and proxy; no router port forwarding needed |
| **Desktop companion** | Small Rust binary for Windows, Linux x86_64 and Linux ARM64 — dock strip, MacroPads, IPCam, command opt-in |

## Current release: 1.3.0

[`1.3.0`](docs/releases/v1.3.0.md) is a platform infrastructure release on the `my-main` line adding
File Transfer hub, Nginx path proxy, AdGuard block page, TinyASR model packs, and SMOOTH protocol endpoints.
the 1.2.0 **Living Control Surface** work. It restores the control panel by fixing two top-level
runtime errors in `dashboard.html` (the PhotoRec/RAG `ACT` assignment ordering and the AURORA-08
wake listener), and marks the early `/api/status` boot probe rejection as handled so an
unauthenticated `401` no longer logs an unhandled error. Regression guards live in
`tests/dashboard-syntax.test.cjs`; the mock dashboard was checked in Chromium with zero page
errors.

Highlights carried from 1.2.0 include merged calls, messages and notifications, **Runtime
Guardian**, outside-connection alerts, **Devices & printers** with bounded ESC/POS printing,
push-to-talk and volume control on IPCam, one-time approval for calls and messages, readable
Messages, camera/microphone grants in the control panel, and a signed-ready Windows desktop build.
Hardware-dependent items still need a device check.

See the [changelog](CHANGELOG.md) for every release and the
[new features guide](docs/guides/new-features.md) for what each feature does and how to check it.

## What runs on the phone

### Media

- **Jellyfin** with phone hardware encoding through MediaCodec and an FFmpeg shim.
- **Immich** photo and video backup, with machine learning off by default and an optional
  **Immich ML** companion for face and object recognition.
- **Radarr / Sonarr / Prowlarr / Seerr** (Jellyseerr) for finding, requesting and filing media;
  **qBittorrent** and **aria2** download into the shared `Media` folder.
- **Gonic** (Subsonic) and **Navidrome** for music; **Home Assistant** for the smart home.
- The **Cloudflare solver** passes browser checks for Prowlarr indexers using the phone's WebView.

### Files, NAS and the web

- **Caddy** serves `~/www` and hosted sites; **SSH & SFTP** give public-key shell and file access.
- USB drives and SD cards appear as shared storage; **Syncthing** syncs folders peer to peer;
  **MinIO** adds S3-compatible storage.
- **Memos** journal, **Radicale** CalDAV/CardDAV, **PhotoRec** install-on-demand read-only scan
  planner, and a browser **Direct Share 2.0** page with resumable transfers and SHA-256 checks.

### Network, privacy and communications

- **AdGuard Home** DNS filtering with blocklists, query logs, DoH/DoT and per-device client IPs
  over Tailscale.
- **Vaultwarden** password manager, **Eclipse Mosquitto** MQTT broker, **Ntfy** push
  notifications with Telegram and ntfy delivery.
- **Tailscale**, **Cloudflare Tunnel**, a Wi-Fi repeater with HTTP/SOCKS5/PAC proxies, Wake on LAN
  and built-in network tools (discovery, ping, traceroute, DNS, nmap, HTTP checks, whois, speed
  tests).
- **Stalwart** mail server for your own domain: SMTP, IMAP, JMAP and web admin.

### Developer tools and automation

- **Gitea** and **Forgejo** Git hosting, **MariaDB** and **PostgreSQL** databases, **Prometheus**
  and **Grafana** monitoring, **vnStat** traffic counters.
- **Hosting and deploying from GitHub**: deploy hooks, build from a repository, and service
  management from the dashboard.
- **Cluster**: pair phones with mutual TLS on port 8801, control one dashboard or move apps and
  files between them.
- **Phone control**: launchable apps, screen time, power profiles, optional Shizuku and device
  administrator actions, with a typed `ERASE` confirmation.

### Local AI, MCP and OpenCode

- **Local AI** runs llama.cpp with downloaded GGUF models, chat, routines and an
  OpenAI-compatible API at `/v1`.
- **Cloud AI providers** with presets, per-provider model visibility, usage tracking and cost
  history; keys live in the encrypted vault.
- **MCP server** (off by default, separate token, call audit log) exposes assistant tools for
  projects, services, modules, settings, updates, HA and phone control. See the
  [MCP guide](docs/guides/mcp.md).
- **OpenCode module** is live again on the Phase 2 contract: one lifecycle
  (`stopped / starting / running / failed` with canonical reasons), a ChatGPT-style dashboard chat
  reusing the AI renderer, streaming with stop, configured-provider-only model picker, EN/AR/PT-BR
  strings, and MCP lifecycle tools `opencode_status`, `opencode_catalog`, `opencode_start`,
  `opencode_stop`. Server routes live under `/api/opencode/*`. Read the
  [OpenCode guide](docs/guides/opencode.md). Device/browser verification is still pending.

### SMOOTH-1 (in progress)

SMOOTH-1 is the phone side of the `phoneserver-smooth/v1` protocol between Phone Server and the
Smooth desktop. **This is work in progress, not a finished user feature.** What exists now:

- The contract mirror is in place: [protocol](docs/PHONE-SERVER-PROTOCOL.md),
  [phase 1 test plan](docs/PHONE-SERVER-PHASE1-TEST-PLAN.md),
  [phase 1 acceptance](docs/PHONE-SERVER-PHASE1-ACCEPTANCE.md),
  [pairing design](docs/SMOOTH-PHASE1-PAIRING-DESIGN.md), and
  [32 fixtures with a manifest](docs/fixtures/phoneserver-smooth/v1/README.md) validated by
  [`scripts/validate_contract_fixtures.py`](scripts/validate_contract_fixtures.py).
- The phone-side slice adds `/api/smooth/*` pairing-ticket and paired-desktop registry routes
  backed by pure `SmoothCore.kt` with JVM unit tests.

Pending: QR display and UI flow, the full protocol endpoints, and an end-to-end device check with
the desktop app.

## Phone app, dock and Desktop companion

<p>
  <img src="docs/screenshots/phone-main.png" width="180" alt="Phone Server phone overview with server vitals">
  <img src="docs/screenshots/phone-apps.png" width="180" alt="Phone Server app library with install and update controls">
  <img src="docs/screenshots/phone-settings.png" width="180" alt="Phone Server settings in the OLED black theme">
  <img src="docs/screenshots/phone-dock.png" width="180" alt="Phone Server dock clock mode">
  <img src="docs/screenshots/phone-macropads.png" width="180" alt="Phone Server MacroPads button deck editor">
</p>

- The phone app follows your wallpaper colours on Android 12+, or uses light, dark and OLED black
  themes. An idle Overview can become a dim, drifting clock. App lock protects the phone UI with a
  PIN or biometrics.
- **Dock mode** turns the phone into a standby strip for your computer.
- **MacroPads** are custom buttons for your computer; see the
  [MacroPads guide](docs/guides/macropads.md).
- **Phone Server Desktop** is a small Rust binary with a local control page at
  `http://127.0.0.1:8891`, dock strip, MacroPads, wireless webcam (IPCam) and opt-in command
  execution. Read [Desktop setup and permissions](desktop/README.md) and the
  [desktop protocol](docs/desktop-protocol.md).

<a id="screens"></a>
## Tour: real screens

Dashboard surfaces (actual dashboard, mock API data):

| | |
|---|---|
| ![Modules page](docs/screenshots/dashboard-modules-dark.png) **Modules** — installed, running and stopped groups with update state | ![Files page](docs/screenshots/dashboard-files-dark.png) **Files & NAS** — shared storage and USB/SD browsing |
| ![Terminal page](docs/screenshots/dashboard-terminal-dark.png) **Terminal** — password-protected web terminal | ![MCP page](docs/screenshots/dashboard-mcp-dark.png) **MCP** — token, client config and tool catalog |
| ![AI page](docs/screenshots/dashboard-ai-dark.png) **AI** — models, chat, usage and cost | ![Databases page](docs/screenshots/dashboard-databases-dark.png) **Databases** — MariaDB and PostgreSQL management |
| ![Deploys page](docs/screenshots/dashboard-deploys-dark.png) **Deploys** — hosting and GitHub deploy hooks | ![Domains page](docs/screenshots/dashboard-domains-dark.png) **Domains** — DNS and domain records |
| ![Mail page](docs/screenshots/dashboard-mail-dark.png) **Mail** — Stalwart mail administration | ![Cluster page](docs/screenshots/dashboard-cluster-dark.png) **Cluster** — paired phones and services |
| ![Desktop page](docs/screenshots/dashboard-desktop-dark.png) **Desktop** — companion pairing and controls | ![Customize page](docs/screenshots/dashboard-customize.png) **Customize** — appearance and layout |

Responsive and audit captures:

| | |
|---|---|
| ![Desktop audit shot](docs/audit/shot-desktop.png) **Desktop audit capture** (780×493) | ![Mobile audit shot](docs/audit/shot-mobile.png) **Mobile audit capture** (390×844) |

More captures and the audit findings live in the [full product audit](docs/audit/FULL-PRODUCT-AUDIT.md)
and the [screenshot indexes](docs/screenshots/2026-12-16-v2/INDEX.md).

<a id="architecture"></a>
## How it works

<img src="docs/architecture.svg" width="900" alt="Phone Server architecture: Android app, native services, Alpine apps under proot and the web dashboard">

Android refuses downloaded executables from app storage, so Phone Server's native servers ship as
`lib*.so` files that Android extracts to the executable native-library path. Linux apps run in
Alpine under proot; container images are unpacked and run under proot (there is no Docker daemon).
A foreground service supervises enabled processes, restarts failures with backoff and keeps logs.
For Jellyfin, an FFmpeg shim redirects hardware encoding to an Android-built FFmpeg using
MediaCodec. Patches and build scripts live in [`native/`](native/).

<a id="download-and-quickstart"></a>
## Download and quickstart

Phone Server is **1.3.0**. Android 10+ is required. Use the ARM64 APK for modern phones; Immich
and local llama.cpp need 64-bit. The APK is about 52 MB; apps and AI models download separately.

[**Download the latest release**](https://github.com/AURES-DZ/phone-server/releases/latest) — the
release page lists every asset for the current version; `<version>` below is that version.

| Phone | APK |
|---|---|
| Most phones, 64-bit ARM | [Download the latest release](https://github.com/AURES-DZ/phone-server/releases/latest) — `phone-server-<version>-arm64-v8a.apk` |

Older 32-bit ARM and x86_64 builds are published by the release workflow when they are needed;
see [all releases](https://github.com/AURES-DZ/phone-server/releases). Verify every download
against [SHA256SUMS](https://github.com/AURES-DZ/phone-server/releases/latest/download/SHA256SUMS).
Signed releases install over earlier signed releases and keep your apps and data.

### Lite or Full?

Two editions share the same package name and version, so switching edition replaces the app and
keeps your data:

| | Lite | Full |
|---|:--:|:--:|
| Dashboard, files/NAS, SSH, Direct Share, MCP, cloud AI | ✅ | ✅ |
| Core catalog apps (Syncthing, MinIO, Memos, Radicale) | ✅ | ✅ |
| Media stack (Jellyfin, Immich, the *arr apps) | — | ✅ |
| On-device llama.cpp runtime and local models | — | ✅ |
| Other optional modules (Home Assistant, Vaultwarden, Gitea and more) | — | ✅ |

**Full** is the default download. **Lite** files are named
`phone-server-<version>-lite-<abi>.apk` on the releases page.

### Which file to download?

| Your device | File |
|---|---|
| Most phones (64-bit ARM) | `phone-server-<version>-arm64-v8a.apk` — add `-lite-` for the Lite edition |
| Older 32-bit ARM phones | `phone-server-<version>-armeabi-v7a.apk` |
| x86_64 Android (emulator, some tablets) | `phone-server-<version>-x86_64.apk` |
| Unsure which ABI, or sideloading once | `phone-server-<version>-universal.apk` (largest) |
| Windows x86_64, Linux x86_64, Linux ARM64 | the desktop companion table below |

Install the phone APK first, then the desktop companion. To upgrade, install the newer APK over
the old one — the same signing key keeps your apps and data. Install from your file manager, or:

```sh
adb install phone-server-<version>-arm64-v8a.apk
```

**Updating Phone Server:** dashboard → Settings → Updates. Android may ask for confirmation on
the phone. **Updating installed server apps:** use their Update button in Apps or Modules.
Installed `apk` apps share one background `apk update && apk version -l '<'` check; container
images are compared by pinned tag or digest; `stamp`, `pypi` and `npm` apps verify their own
stamps and checksums, and anything unverifiable is marked `manual` instead of claiming to be
current.

<a id="phone-server-desktop"></a>
### Phone Server Desktop downloads

The companion is a small Rust binary, about 1 MB on Linux, with no separate runtime. Unpack it and
run `phone-server-desktop` (`phone-server-desktop.exe` on Windows). With no arguments it opens a
local control page at `http://127.0.0.1:8891`.

| Computer | Download |
|---|---|
| Windows x86_64 | [Latest release](https://github.com/AURES-DZ/phone-server/releases/latest) — `phone-server-desktop-v<version>-windows-x86_64.zip` |
| Linux x86_64 | [Latest release](https://github.com/AURES-DZ/phone-server/releases/latest) — `phone-server-desktop-v<version>-linux-x86_64.tar.gz` |
| Linux ARM64 | [Latest release](https://github.com/AURES-DZ/phone-server/releases/latest) — `phone-server-desktop-v<version>-linux-aarch64.tar.gz` |

The same `SHA256SUMS` file lists both the APKs and the desktop archives; check the version with
`phone-server-desktop --version`.

### First run

1. Install the APK and open Phone Server.
2. Tap **Start server**. Copy the dashboard address, such as `http://192.168.1.20:8800`.
   **Dashboard login** shows the password.
3. Let it run in the background: **Settings → Battery settings → allow**. On Samsung, add Phone
   Server to *Never sleeping apps*. Follow the app's Android 12+ process-limit guidance.
4. Open that address from a browser on the same trusted network, or tap **Open control panel** on
   the phone. Install the modules you want.
5. For SSH, add your public key (`~/.ssh/id_ed25519.pub`) under **Settings → SSH public keys**.
6. Keep the phone ventilated. Use a manufacturer charge limit if available. Do not leave a
   damaged or swollen battery in service.

```sh
ssh -p 8022 <phone-ip>                     # shell; `alpine` enters Alpine Linux
sftp -P 8022 <phone-ip>                    # files; put a website in www/
ssh -p 8022 <phone-ip> torrent 'magnet:?…' # download into Media/Downloads
ssh -p 8022 <phone-ip> torrent list        # progress
```

To run Linux tools beyond the built-in modules, see the
[Alpine package guide](https://aures-dz.github.io/phone-server/guides/alpine-packages/). For
remote access, enable **Tailscale** and follow its login link, or set up a **Cloudflare Tunnel**
with a hostname pointing to the service's local port. Both work behind CGNAT without router port
forwarding. The direct LAN address is HTTP; use a trusted network or an encrypted tunnel. Each
module includes a setup guide.

## Service ports

| Service | What it does | Default port |
|---|---|---|
| Dashboard | Live vitals, modules, files, terminal, settings and updates | 8800 |
| SSH & SFTP | Public-key login, file transfer and SSH port forwarding | 8022, configurable |
| Caddy | Serves `~/www` and hosted sites | 8080 |
| Jellyfin | Media library with phone hardware encoding through MediaCodec | 8096 |
| Immich | Photo/video backup; machine learning disabled | 2283 |
| qBittorrent | Downloads into Jellyfin's shared Media folder | 8081 |
| aria2 | Lightweight torrent client for the same folder, driven by Radarr/Sonarr over RPC | 6800 |
| Prowlarr | Torrent indexers in one place, synced to Radarr and Sonarr | 9696 |
| Cloudflare solver | Passes Cloudflare browser checks for Prowlarr indexers with the phone's WebView (FlareSolverr-compatible); this phone only | 8191 |
| Radarr / Sonarr | Find, download and file movies / TV shows | 7878 / 8989 |
| Jellyseerr (Seerr) | Search and request page that feeds Radarr and Sonarr | 5055 |
| Home Assistant | Network and cloud integrations | 8123 |
| IPCam | Live camera, photos, motion clips, microphone and spoken announcements | 8800 |
| Local AI | llama.cpp, chat, routines, OpenAI-compatible API at `/v1` | 8090 |
| AdGuard Home | DNS filtering, blocklists and query logs | UI 3000, DNS 1053 |
| Eclipse Mosquitto | Password-protected MQTT broker for Home Assistant and other devices | 18830 |
| Network tools | Discovery, ping, traceroute, DNS, nmap, HTTP checks, whois, speed tests | 8800 |
| Wake on LAN | Magic packets for saved computers | 8800 |
| Cluster | Paired phones, service management and file/app moves over mutual TLS | 8801 |
| MCP server | Assistant tools, separate token, off by default | 8800, `/mcp` |
| Mail (Stalwart) | SMTP, IMAP and JMAP for your own domain; web admin | 2525, 2587, 4650, 9930, 8825 |
| Syncthing | Peer-to-peer folder sync with your computers and phones, no cloud account | UI 8384, sync 22000, discovery 21027 |
| Vaultwarden | Self-hosted Bitwarden password manager ([guide](docs/guides/vaultwarden.md)) | 8000 |
| Gitea | Git hosting, issues and pull requests for your projects | 13000 |
| Forgejo | Community-run Git forge (Gitea fork), same features and a separate release cadence | 13001 |
| Memos | Private notes and journal, one SQLite file, first account is admin | 5230 |
| Ntfy | Push notifications for scripts and modules, with an admin account | 8085 |
| Radicale | CalDAV/CardDAV calendar and contacts | 5232 |
| Gonic | Light Subsonic music server for `Media/Music` | 4747 |
| vnStat | Per-interface traffic counters, read with `vnstat` in the terminal | — |
| Wi-Fi repeater | Wi-Fi Direct network with HTTP, SOCKS5 and PAC proxies | 8282, 8283, 8284 |
| Tailscale / Cloudflare Tunnel | Private / public remote access | Service-dependent |
| OpenCode | Agent server on port 4096, proxy under `/api/opencode/*` | 4096 |

Nothing you turn off needs to keep running. A foreground service supervises enabled processes,
restarts failures with backoff, and keeps logs. Start-on-boot is optional.

<a id="footprint"></a>
## Memory and CPU footprint

Typical figures, so you can tell what fits on your phone. Memory is what a module keeps in RAM
while running; idle figures were measured on an emulator, the rest come from the projects' own
guidance. CPU is what to expect while the module is busy; almost everything is close to idle the
rest of the time. Modules you turn off use nothing. The dashboard and the phone app show the same
figures from `resources.json`.

| Module | Memory | CPU | When it works hardest |
|---|---|---|---|
| SSH & SFTP | about 10 MB | low | A little more while copying files over SFTP. |
| File Transfer | 5–20 MB | low | Idle until a client connects; copies run over the network. |
| Web hosting (Caddy) | 40–60 MB | low | Grows with traffic to your sites. |
| Cloudflare Tunnel | 30–60 MB | low | Grows with the traffic it carries. |
| Tailscale | 40–80 MB | medium | Encrypts traffic in software, so large transfers keep a core busy. |
| IPCam | 50–120 MB | medium | Only while streaming or recording. Uses more battery and warms the phone. |
| Local AI (llama.cpp) | model size + 0.3–1 GB | high | Every core while it answers, nothing in between. A 1.5B model needs about 1.5 GB in all, a 3B model about 2.5 GB. |
| OpenCode | 120–260 MB | medium | The agent server idles low; reading a large project and running a build raises it while a task is active. |
| Wake on LAN | under 1 MB | low | Runs only while sending a wake-up packet. |
| Wi-Fi repeater | 10–30 MB | medium | Grows with the traffic of the devices on its network. |
| Network tools | about 5 MB | low | Scans and speed tests run only when you start them. |
| Jellyfin | 200–450 MB | high | Light when your devices play files as they are. Converting video decodes it in software and can use every core. |
| qBittorrent | 40–150 MB | medium | Grows with the number of active torrents. Checking a finished download is busy for a moment. |
| aria2 | 10–30 MB | low | Grows with the number of active torrents; no web page of its own to keep in memory. |
| Prowlarr | 150–200 MB | low | Busy for a few seconds during each search. |
| Cloudflare solver | 20–40 MB idle, 100–250 MB while checking | medium | Opens a page in this phone's WebView only while Prowlarr needs a Cloudflare check passed. |
| Radarr | 180–300 MB | low | Busier while importing downloads or rescanning a large library. |
| Sonarr | 200–300 MB | low | Busier while importing downloads or rescanning a large library. |
| Jellyseerr (Seerr) | 190–300 MB | low | Mostly idle; looks up movies and shows when you browse. |
| Home Assistant | 300–500 MB | medium | Depends on your integrations; low for most homes. |
| Immich | 0.8–1.5 GB | high | Thumbnails and video conversion after uploads use every core, then it settles. Face and object recognition stay off. |
| Immich ML (opt-in) | 0.4–0.9 GB | high | Runs face and object recognition only when enabled from Immich; heavy on CPU/RAM, battery and heat, slow on a phone. |
| PhotoRec (opt-in) | under 10 MB | low | Installs only on demand; idle uses no CPU and a run is bounded to the explicit read-only scan plan. |
| AdGuard Home | 40–100 MB | low | Bigger blocklists use more memory. |
| Eclipse Mosquitto | 5–15 MB | low | Memory use grows with connected devices and queued messages. |
| Shadowsocks | 5-15 MB | low | A small userspace proxy; memory grows with the connections it carries. |
| Gitea | 60-150 MB | low | Grows with repositories, issues and web traffic; indexing a large repository is briefly busier. |
| Forgejo | 70-170 MB | low | Same footprint model as Gitea; it is a fork with its own release cadence, so install only one of the two. |
| Navidrome | 40-120 MB | medium | Grows with the library size; scanning tags and transcoding keep a core busy for a while. |
| MinIO | 100-300 MB | low | Keeps object metadata in memory; uploading large backups or photos uses more. |
| MariaDB | 80-200 MB | low | Grows with the number and size of the databases; a query over a big table is briefly busier. |
| PostgreSQL | 80-200 MB | low | Grows with the databases and connections; a large query or a vacuum is briefly busier. |
| Prometheus | 80-200 MB | medium | Grows with the number of metrics and how long they are kept; scraping this phone is light. |
| Grafana | 120-350 MB | medium | Grows with the number of dashboards and the panels loading at once. |
| Ntfy | 40-100 MB | low | Keeps a small message cache; busy only while delivering a notification. |
| Memos | 40-90 MB | low | One SQLite database and a small Go server; searching a large journal is briefly busier. |
| Radicale | 30-70 MB | low | Python CalDAV/CardDAV server; calendar and contact syncs use a little more while they run. |
| Gonic | 40-120 MB | medium | Grows with the library size; scanning tags and transcoding keep a core busy for a while. |
| vnStat | 5-15 MB | low | A tiny background counter; the database grows slowly with traffic history. |
| Mail (Stalwart) | 80–200 MB | low | Spam checks add a little for each message. |
| Syncthing | 40–150 MB | medium | Grows with the number of files it keeps in sync. Scanning and hashing new or changed files keeps a core busy for a while. |
| Vaultwarden | 30–90 MB | low | About 32 MB idle; rises briefly during Argon2 logins or vault sync. |

Phone Server itself takes about 75 MB. As a rule of thumb, a phone with 3 GB of RAM runs the file
server, Jellyfin, qBittorrent and a few small services comfortably. Add the whole media automation
set and you want 4 GB; Immich or a local AI model want 6 GB or more. Android closes background
apps when memory runs low, so leave some headroom.

<a id="documentation"></a>
## Documentation

| Start here | What it covers |
|---|---|
| [Website](https://aures-dz.github.io/phone-server/) | Product tour, guides and comparisons |
| [New features guide](docs/guides/new-features.md) | Every recent feature: what it does, when to use it, how to check it |
| [MCP guide](docs/guides/mcp.md) | Tools, projects, tokens, clients and audit log |
| [OpenCode guide](docs/guides/opencode.md) | Phase 2 contract, lifecycle, chat and MCP tools |
| [Media automation](docs/guides/media-automation.md) | Jellyfin, Immich, *arr apps and the solver |
| [Mail](docs/guides/mail.md) · [Vaultwarden](docs/guides/vaultwarden.md) · [Vault](docs/guides/vault.md) | Stalwart mail, password manager and encrypted storage |
| [Remote access](docs/guides/remote-access.md) · [Wi-Fi repeater](docs/guides/wifi-repeater.md) | Tailscale, Cloudflare Tunnel and repeater proxies |
| [Notifications](docs/guides/notifications.md) · [Updates](docs/guides/updates.md) | Push delivery, app update drivers and the update center |
| [Deploy hooks](docs/guides/deploy-hooks.md) · [MacroPads](docs/guides/macropads.md) · [Permissions](docs/guides/permissions.md) | GitHub deploys, button deck and Android permissions |
| [Alpine packages](docs/guides/alpine-packages.md) | Running Linux tools beyond the built-in modules |
| [Phone Server Desktop](desktop/README.md) | Companion setup, permissions, security notes |
| [Protocol docs](docs/PHONE-SERVER-PROTOCOL.md) | `phoneserver-smooth/v1` contract, fixtures and pairing design |
| [Agent prompt](docs/AGENT-PROMPT.md) · [Handoff](docs/HANDOFF.md) · [Status](docs/status.json) | Repository map, staged workflow and machine-readable state |
| [Roadmap](docs/ROADMAP.md) · [Notes](docs/NOTES.md) · [Changelog](CHANGELOG.md) | Planned work, tracked faults and every release |
| [Architecture SVG](docs/architecture.svg) · [Desktop protocol](docs/desktop-protocol.md) | Diagrams and wire contract |

<a id="security"></a>
## Security

**No telemetry.** Phone Server has no analytics, tracking, crash reporting or accounts, and sends
nothing about you, your phone or your files anywhere. It connects to the internet only for
features you use: downloading apps and AI models, your own tunnel, Tailscale or dynamic DNS,
notifications you set up, and checking GitHub's public release list for updates (a plain request
with no identifier). It turns off the usage reporting of Radarr, Sonarr, Prowlarr and Syncthing.

SSH accepts public keys only. The dashboard has a generated password and expiring
HttpOnly/SameSite sessions. That password also opens the web terminal, so treat it like an SSH
key. Authentication attempts are rate-limited; changing the password revokes sessions.
PIN/biometric app lock protects the phone UI, and Android Keystore encrypts stored secrets. MCP
has its own token and call audit log. Desktop command execution requires local opt-in. Pair only
computers and cluster phones you trust. Other Android apps can reach localhost; qBittorrent's
localhost authentication exception exists for the `torrent` helper and for Radarr, Sonarr and
Prowlarr. Set their login on first visit.

Read the [0.8.5 security review](docs/SECURITY-REVIEW-0.8.5.md),
[0.9.0 security review](docs/SECURITY-REVIEW-0.9.0.md), and
[Desktop security notes](desktop/README.md#security-notes).

<a id="limitations"></a>
## Requirements and limitations

- Android 10+; a 64-bit phone is recommended. Allow space for apps as well as media: Jellyfin
  roughly 420 MB (2 GB free recommended), Immich roughly 1.6 GB and Home Assistant roughly 900 MB.
  Sizes vary as upstream packages change.
- Linux apps use proot. System-call-heavy work, such as package installation and databases, has
  overhead. This is not a replacement for full Linux hardware access.
- Dashboard CPU is the load of Phone Server's processes. Temperature is battery temperature and
  thermal status, plus CPU temperature where the phone exposes it.
- Battery savers can stop servers. Follow setup guidance, watch heat under load, and use a healthy
  battery. Phone Server cannot add charge limiting without root.
- Local HTTP is unencrypted. Use Tailscale or Cloudflare Tunnel for remote access.
- A phone is useful for files, media and small services. A Raspberry Pi is a better fit for GPIO,
  USB radios and an unrestricted Linux system. See
  [Old phone vs Raspberry Pi](https://aures-dz.github.io/phone-server/compare/).

## Build, test and feedback

Needs JDK 17+, Go 1.23+ and the Android SDK with NDK r27+. Linux/macOS setup helpers install
project-local tools (currently JDK 21, SDK 36 and NDK 30):

```sh
tools/setup-dev.sh --ndk --go
source tools/dev.sh
native/build-all.sh
./gradlew assembleRelease
adb install app/build/outputs/apk/release/app-arm64-v8a-release.apk
```

On Windows, `tools/dev.ps1` selects already-installed project-local tools. Native build scripts
accept ABI arguments, for example `native/build-ffmpeg.sh arm64-v8a`. To sign with your own key,
copy `keystore.properties.example` to `keystore.properties`; otherwise local builds use the debug
key and cannot update an official signed release.

```sh
./gradlew testFullDebugUnitTest
node --test tests/*.test.cjs
cd desktop && cargo build --release && cargo test
```

Releases follow a strict order: run `node tools/release-docs.mjs <version> --app`, write the
release notes and changelog, push the tag, let the Release and Desktop workflows upload every
asset and `SHA256SUMS`, then merge the generated `docs/release-v<version>` branch so download
links move only when the files exist. The marketing site is static HTML/CSS/JS in [`site/`](site/),
published by [GitHub Pages](.github/workflows/pages.yml) at
<https://aures-dz.github.io/phone-server/>; validation and media capture are described in
[tools/marketing/README.md](tools/marketing/README.md).

The most useful contribution is trying it on a phone and reporting what happened. Include the
model, Android version and service log. [`tools/bench.py`](tools/bench.py) measures your device;
emulator throughput is not evidence of real Wi-Fi performance.

- 🐛 [Report a bug](https://github.com/AURES-DZ/phone-server/issues/new?template=bug_report.yml)
- 📱 [Share your phone](https://github.com/AURES-DZ/phone-server/issues/new?template=phone_report.yml)
- 💡 [Suggest an app or feature](https://github.com/AURES-DZ/phone-server/issues/new?template=feature_request.yml)
- 🛠️ Add apps to [`apps.json`](app/src/main/assets/apps.json), fix a bug or improve the docs.
  Start with [CONTRIBUTING.md](CONTRIBUTING.md).

## الخادم المنزلي على هاتف أندرويد قديم

يحوّل **Phone Server** هاتف أندرويد قديماً إلى خادم منزلي خاص بملف APK واحد، **دون روت أو
Termux**: شغّل الخادم، افتح لوحة التحكم من المتصفح، ثم ثبّت ما تحتاجه. يشغّل Jellyfin وImmich
وخادم ملفات لعصا USB وبطاقات microSD، وAdGuard Home لتصفية DNS، وTailscale أو Cloudflare Tunnel
للوصول عن بُعد، وGitea وVaultwarden وMariaDB وPostgreSQL، ونماذج ذكاء اصطناعي محلياً عبر
llama.cpp، وخادم MCP لأدوات المساعدين، ووحدة OpenCode بواجهة محادثة عربية.

- يدعم التطبيق والواجهة **العربية** واتجاه RTL، مع الإنجليزية والبرتغالية.
- **بلا قياسات أو تتبّع**: لا حسابات ولا إحصاءات ولا إرسال لبياناتك إلى أي خدمة.
- التطبيق يتطلب **Android 10 أو أحدث**؛ يُفضّل هاتف 64-bit ومساحة حرة للتطبيقات والوسائط.
- **SMOOTH-1** قيد العمل: عقد الاتصال والاختبارات والجانب الخاص بالهاتف (`/api/smooth/*`) موجودة،
  بينما شاشة QR وباقي نقاط النهاية والتحقق على جهاز حقيقي لم تكتمل بعد.
- راجع [دليل الميزات](docs/guides/new-features.md) و[قائمة الوثائق](#documentation) و
  [الإصدار الأخير](https://github.com/AURES-DZ/phone-server/releases/latest). الترخيص
  [GPL-3.0](LICENSE).

## Credits and license

Built and maintained by **Mecheri Abdellatif** and contributors. Phone Server and Phone Server
Desktop are free software under the [GNU General Public License v3.0](LICENSE). Copyright notices
and the provenance of bundled components are preserved in [`LICENSE`](LICENSE) and
[`THIRD_PARTY.md`](THIRD_PARTY.md). The earlier media walkthrough uses Blender Foundation open
movies (*Sintel*, *Big Buck Bunny*, *Elephants Dream*, *Tears of Steel*), © Blender Foundation,
[CC BY](https://creativecommons.org/licenses/by/3.0/).
