<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/logo/phone-server-logo-dark.svg">
    <img src="docs/logo/phone-server-logo-light.svg" alt="Phone Server: turn an old Android phone into a home server" width="520">
  </picture>
</p>

# Phone Server: turn an old Android phone into a home server

> **Built and maintained by [Mecheri Abdellatif](https://github.com/beta700).** Signed releases are
> published here; the Android app adds per-device DNS client IPs over Tailscale, DNS-over-HTTPS,
> a full update center and Arabic support.

[![Release](https://img.shields.io/github/v/release/AURES-DZ/phone-server?include_prereleases&label=release&color=2ea043)](https://github.com/AURES-DZ/phone-server/releases)
[![Build](https://img.shields.io/github/actions/workflow/status/AURES-DZ/phone-server/build.yml?branch=my-main)](https://github.com/AURES-DZ/phone-server/actions/workflows/build.yml)
[![GPL-3.0](https://img.shields.io/badge/license-GPL--3.0-3ddc84)](LICENSE)
![Android 10+](https://img.shields.io/badge/Android-10%2B-3ddc84)
![No root](https://img.shields.io/badge/root-not%20needed-00e5ff)

**[Website](https://aures-dz.github.io/phone-server/) · [Video guides](https://aures-dz.github.io/phone-server/guides/) · [Latest release](https://github.com/AURES-DZ/phone-server/releases/latest) · [Desktop companion](#phone-server-desktop-downloads) · [Send feedback](https://github.com/AURES-DZ/phone-server/issues/new/choose)**

That phone in your drawer still has a CPU, a camera, Wi-Fi and storage. It can do more than
hold a charge badly. **Phone Server turns an old Android phone into a self-hosted home server**:
Jellyfin, a NAS for USB drives and microSD cards, photo backup, web apps, local AI and home
automation. Install one APK, start the server, open the web dashboard. **No root or Termux.**

It also earns its place on the desk: a standby clock, a MacroPads button
deck and a wireless webcam through Phone Server Desktop. Free software, built and maintained by
Mecheri Abdellatif.

<img src="docs/screenshots/dashboard-overview-dark.png" width="1000" alt="Phone Server web dashboard: an old Android phone home server, sidebar layout, server health and live vitals">

*Phone screenshots are from an emulator. Dashboard screenshots use the actual dashboard with
mock API data, not hardware benchmarks. Last updated: 22 December 2026.*

## What’s new

**1.2.0** is the current release: the Living Control Surface built on the existing Aurora/EXP2 design-token system, with no second UI stack, no fake data, and no architectural rewrite.
(calls, messages and notifications merged honestly), a **Runtime Guardian** status,
**outside-connection alerts**, **Devices & printers** with bounded ESC/POS printing,
**push-to-talk** and volume control on IPCam, **one-time approval** for calls and
messages, readable **Messages** with honest deletion, **camera/microphone grants**
from the control panel, and a **signed-ready Windows desktop** named for its publisher.
Device acceptance on real hardware is still pending for hardware-dependent items.

[1.2.0 release notes](docs/releases/v1.2.0.md) and the [changelog](CHANGELOG.md) for every
change. ([1.0.61 release notes](docs/releases/v1.0.61.md) stay as history.)

**1.0.32** fixes MariaDB, which installed but never started: `mariadbd` aborted on
`Bind on unix socket: No such file or directory` because proot has no init to create `/run/mysqld`,
so the install and every start now create it. It also gives **OpenCode a real folder on the phone**:
`/storage/emulated/0/Projects` is created and saved at every server start and appears inside the
agent's workspace as `phone/` (the rest of the storage stays reachable at `/storage/emulated/0`), and
the MCP page shows the resolved folder with a **Create the folder** button and a live status.
Carries 1.0.30 (tidier, phone-friendly AI page; cluster and update rows in the app's Settings) and
1.0.31 (the ntfy install fix).

**1.0.17** is a hotfix and a step forward for AI. **Android 14+ no longer stops the server at
launch**: the foreground service asked for a `dataSync` type the manifest didn't declare, so it
now asks only for the declared `specialUse` type. **Notification intelligence** sends server
events (online, job finished or failed, updates available, low battery) through the ntfy topic or
Telegram bot you already run, with severity, quiet hours, cooldowns, per-event toggles and a
history — no second notification server. **AI providers and sessions** add presets with key
links, per-provider model visibility and browser-local chat sessions you can rename or delete.

**1.0.16** is a release about control and polish. The dashboard has a rebuilt navigation with seven
groups, breadcrumbs, a command palette (Ctrl K), recent pages, a mobile tab bar and redirects for
old links. **Direct Share 2.0** sends files browser-to-browser with binary framing, resumable
transfers through IndexedDB, SHA-256 verification and a fallback link. **Phone control** now has
its own page for launchable apps, screen time, power, Shizuku and device administration.

**1.0.16** also adds **AI usage and cost tracking** with per-provider latency and a **model
manager** for downloaded GGUF files. **HA** replication encrypts every chunk at rest with
AES-256-GCM and keeps delta sync. The rebrand is complete: the phone app, dashboard, desktop
companion, site and docs use the Phone Server name, and the dashboard screenshots are recaptured
from the current build.

**1.0.15** makes the phone dependable and easier to run. The server comes back after a reboot,
quick-boot or update and a 15-minute watchdog restarts it if the system stops it. **Phone
control** now lists every launchable app in one place with Open, Limit, Stop and Info, plus
24-hour screen time after you allow Usage access. **HA** keeps each app on the phone you chose,
moves it to another online member when that phone stops answering for 90 seconds, and moves it
back when the chosen phone returns; leaving a cluster now tells every member first.

**1.0.15** also cleans up the screens. Installed modules sit in Updates, Running and Stopped
groups with update state in every group, Start/Pause and the guide share one row, and module
descriptions follow the dashboard language including Arabic. The firewall explains each scope,
offers safe allow-only presets, lists module exposure and simulates a verdict before you save,
while stating what an unrooted Android app cannot filter. Dashboard and phone screenshots,
author credit and the website were aligned with the current app.

**1.0.14** adds the pieces that were left open. An optional **device administrator** can lock the
phone, erase it or reset its lock-screen password from **Phone control** or MCP, with a typed
`ERASE` confirmation. **MCP project tokens** open the developer tools for one project only, and
the MCP card now has an **opencode** tab with the exact config. Device discovery includes the
router, keeps the names you give devices and publishes them as `<name>.home.arpa` in AdGuard Home.
**Only one active copy** is an opt-in HA mode that stops the followers' copies and starts them
again on promotion. Forgejo joins the catalog as an optional module beside Gitea.

**1.0.14** fixes placement and reachability. **Updates** is now its own page under System, so the
update pills open it directly instead of detouring through Settings. Installed modules lead the
Apps list in an **Installed** group next to **Update all**, the maintainer credit moved to
**Settings → Server → About**, and the cluster remembers every address a paired phone was seen at
and recovers it through pinned Tailscale probing when it changes networks.

**1.0.12** makes the dashboard easier to scan. The sidebar opens one group at a time and remembers
it, Settings is split into Server, Appearance, Updates, Backup and Recovery, and module categories
come from `apps.json` so the web dashboard and the Android app library group apps the same way.
Direct Share gets its Phone Server title, one clear file picker, a selection summary and a visible
**Create invitation** fallback when the other browser is not listed.

**1.0.11** puts phone features where they belong. Power profiles, app use and Shizuku now have a
**Phone control** page under Devices instead of sitting at the bottom of Settings. The Shizuku card
fits phone widths and adds **Open Shizuku**, **Grant permission**, **Check again** and a setup
guide; when Android blocks a background activity start, Open posts a notification whose tap opens
Shizuku. Eight in-dashboard guides explain phone control, Shizuku, backups, module categories, HA,
MCP, the dock strip and encrypted DNS. MCP now shows the phone's real Tailscale `.ts.net` address
instead of a `<your-tailnet>` placeholder, and `run_command` defaults to `scratch` and accepts
`timeout`.

**1.0.10** fixed the last encrypted-DNS blocker. AdGuard's DoT listener and the app's own DoH
listener both used port 8853, so AdGuard exited with "address already in use" even though its
certificate was valid. DoT now uses 8854, and the status card requires both the HTTPS and DoT
listeners. Verified on the phone with a real DoH query and a TLS 1.3 DoT handshake.

**1.0.9** fixed encrypted DNS on the phone. Android builds of tailscaled compile the LocalAPI
certificate route out, so `tailscale cert` always answered 404. Encrypted DNS now reuses the
certificate tailscaled caches for HTTPS Serve, briefly configuring Serve when needed and checking
that the key matches the certificate before AdGuard starts.

**1.0.8** makes the phone easier to live with and to control: four power profiles with an app
usage list, optional Shizuku for shell-level actions and silent updates, backup progress with a
save-where-you-want dialog, a dock status strip (update dot, download and backup percent, cluster
and HA state), module categories, and five new modules: Ntfy, Memos, Radicale, Gonic and vnStat.
Grafana now starts with Alpine's real config path, and encrypted DNS can fetch its certificate
through the Tailscale LocalAPI when the CLI returns 404. MCP gains power, app-use, Shizuku and
backup tools.

**1.0.7** adds high availability across the cluster: leader election, automatic promotion when a
node goes offline, a cluster picker, and MCP `ha_status` / `set_ha`. **1.0.6** shows prose release
notes in the update card, adds choose-where-to-save for backups and exports, and moves encrypted
DNS into the AdGuard card. **1.0.5** adds AdGuard encrypted DNS (DoH + DoT), MCP resources and
prompts, settings and update preferences over MCP, and Prometheus + Grafana. See the
**[changelog](CHANGELOG.md)** for every release. For a plain-language explanation of every new
feature — what it does, when to use it and how to check it — read the
**[new features guide](docs/guides/new-features.md)**.

## Download

Phone Server is **1.2.0**. Android 10+ is required. Use the ARM64 APK for modern phones; Immich
and local llama.cpp need 64-bit. The APK is about 52 MB; apps and AI models download separately.

[**Download the latest release**](https://github.com/AURES-DZ/phone-server/releases/latest) — the
release page lists every asset for the current version; `<version>` below is that version.

| Phone | APK |
|---|---|
| Most phones, 64-bit ARM | [Download the latest release](https://github.com/AURES-DZ/phone-server/releases/latest) — `phone-server-<version>-arm64-v8a.apk` |

Older 32-bit ARM and x86_64 builds are published by the release workflow when they are needed;
see [all releases](https://github.com/AURES-DZ/phone-server/releases).

### Lite or Full?

Two editions share the same package name and version, so switching edition replaces the app and
keeps your data:

| | Lite | Full |
|---|:--:|:--:|
| Dashboard, files/NAS, SSH, Direct Share, MCP, cloud AI | ✅ | ✅ |
| Core catalog apps (Syncthing, MinIO, Memos, Radicale) | ✅ | ✅ |
| Media stack (Jellyfin, Immich, the *arr apps) | — | ✅ |
| On-device llama.cpp runtime and local models | — | ✅ |
| Other optional modules (Home Assistant, Vaultwarden, Gitea, OpenCode and more) | — | ✅ |

**Full** is the default download above. **Lite** files are named
`phone-server-<version>-lite-<abi>.apk` on the releases page: pick it for a minimal files-and-AI
server with none of the heavy media or local-model code.

### Which file to download?

| Your device | File |
|---|---|
| Most phones (64-bit ARM) | `phone-server-<version>-arm64-v8a.apk` — add `-lite-` for the Lite edition |
| Older 32-bit ARM phones | `phone-server-<version>-armeabi-v7a.apk` |
| x86_64 Android (emulator, some tablets) | `phone-server-<version>-x86_64.apk` |
| Unsure which ABI, or sideloading once | `phone-server-<version>-universal.apk` (largest) |
| Windows x86_64, Linux x86_64, Linux ARM64 | the desktop companion table below |

Install and upgrade order:

1. Install the phone APK first, then the desktop companion on the computer.
2. To upgrade, install the newer APK over the old one — the same signing key keeps your apps and
   data. To switch edition, install the other edition's APK the same way.
3. Verify every download against `SHA256SUMS` on the release page.

Open the APK on the phone and allow installation from your browser or file manager, or run:

```sh
adb install phone-server-<version>-arm64-v8a.apk
```

Check APK downloads against [SHA256SUMS](https://github.com/AURES-DZ/phone-server/releases/latest/download/SHA256SUMS).
Signed releases install over earlier signed releases and keep your apps and data.
**Updating Phone Server:** dashboard → Settings → Updates. Android may ask for confirmation
on the phone. **Updating installed server apps:** use their Update button in Apps or Modules.

### Phone Server Desktop downloads

The companion is a small Rust binary, about 1 MB on Linux, with no separate language runtime.
Unpack it and run `phone-server-desktop` (`phone-server-desktop.exe` on Windows). With no
arguments, it opens a local control page at `http://127.0.0.1:8891`.

Each published version has its own archives, so the desktop companion can be downloaded offline
and matched to the phone's version. Verify the desktop archive with the same `SHA256SUMS` file as
the APKs (it lists both), and check the version with `phone-server-desktop --version`.

| Computer | Download |
|---|---|
| Windows x86_64 | [Latest release](https://github.com/AURES-DZ/phone-server/releases/latest) — `phone-server-desktop-v<version>-windows-x86_64.zip` |
| Linux x86_64 | [Latest release](https://github.com/AURES-DZ/phone-server/releases/latest) — `phone-server-desktop-v<version>-linux-x86_64.tar.gz` |
| Linux ARM64 | [Latest release](https://github.com/AURES-DZ/phone-server/releases/latest) — `phone-server-desktop-v<version>-linux-aarch64.tar.gz` |

[All releases](https://github.com/AURES-DZ/phone-server/releases) ·
[Desktop setup and permissions](desktop/README.md) ·
[Desktop protocol](docs/desktop-protocol.md)

## Getting started

1. Install the APK and open Phone Server.
2. Tap **Start server**. Copy the dashboard address, such as `http://192.168.1.20:8800`.
   **Dashboard login** shows the password.
3. Let it run in the background: **Settings → Battery settings → allow**. On Samsung, add
   Phone Server to *Never sleeping apps*. Follow the app’s Android 12+ process-limit guidance.
4. Open that address from a browser on the same trusted network, or tap **Open control panel**
   on the phone. Install the modules you want.
5. For SSH, add your public key (`~/.ssh/id_ed25519.pub`) under **Settings → SSH public keys**.
6. Keep the phone ventilated. Use a manufacturer charge limit if available. Do not leave a
   damaged or swollen battery in service.

```sh
ssh -p 8022 <phone-ip>                     # shell; `alpine` enters Alpine Linux
sftp -P 8022 <phone-ip>                    # files; put a website in www/
ssh -p 8022 <phone-ip> torrent 'magnet:?…' # download into Media/Downloads
ssh -p 8022 <phone-ip> torrent list        # progress
```

To run Linux tools beyond the built-in modules, see the [Alpine package guide](https://aures-dz.github.io/phone-server/guides/alpine-packages/).

For remote access, enable **Tailscale** and follow its login link, or set up a **Cloudflare
Tunnel** with a hostname pointing to the service’s local port. Both work behind CGNAT without
router port forwarding. Each module includes a setup guide. The direct LAN address is HTTP;
use a trusted network or an encrypted tunnel.

## What runs on the phone

| Service | What it does | Default port |
|---|---|---|
| Dashboard | Live vitals, modules, files, terminal, settings and updates | 8800 |
| SSH & SFTP | Public-key login, file transfer and SSH port forwarding | 8022, configurable |
| Caddy | Serves `~/www` and hosted sites | 8080 |
| Jellyfin | Media library with phone hardware encoding through MediaCodec | 8096 |
| Immich | Photo/video backup; machine learning disabled | 2283 |
| qBittorrent | Downloads into Jellyfin’s shared Media folder | 8081 |
| aria2 | Lightweight torrent client for the same folder, driven by Radarr/Sonarr over RPC | 6800 |
| Prowlarr | Torrent indexers in one place, synced to Radarr and Sonarr | 9696 |
| Cloudflare solver | Passes Cloudflare browser checks for Prowlarr indexers with the phone's WebView (FlareSolverr-compatible); this phone only | 8191 |
| Radarr / Sonarr | Find, download and file movies / TV shows | 7878 / 8989 |
| Jellyseerr (Seerr) | Search and request page that feeds Radarr and Sonarr | 5055 |
| Home Assistant | Network and cloud integrations | 8123 |
| IPCam | Live camera, photos, motion clips, microphone and spoken announcements | 8800 |
| Local AI | llama.cpp, chat, routines, OpenAI-compatible API at `/v1` | 8090 |
| OpenCode | AI coding agent with a browser UI, working on the developer workspace | 4096 |
| AdGuard Home | DNS filtering, blocklists and query logs | UI 3000, DNS 1053 |
| Eclipse Mosquitto | Password-protected MQTT broker for Home Assistant and other smart home devices | 18830 |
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

Nothing you turn off needs to keep running. A foreground service supervises enabled processes,
restarts failures with backoff, and keeps logs. Start-on-boot is optional.

## How much memory and CPU each module needs

Typical figures, so you can tell what fits on your phone. Memory is what a module keeps in RAM
while running; idle figures were measured on an emulator, the rest come from the projects' own
guidance. CPU is what to expect while the module is busy; almost everything is close to idle
the rest of the time. Modules you turn off use nothing. The dashboard shows the same figures on
each module card, and the phone app on each app.

| Module | Memory | CPU | When it works hardest |
|---|---|---|---|
| SSH & SFTP | about 10 MB | low | A little more while copying files over SFTP. |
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
| Immich ML (opt-in) | 0.4–0.9 GB | high | Optional companion for face and object recognition; heavy on CPU/RAM, battery and heat, slow on a phone. Off by default. |
| PhotoRec (opt-in) | under 10 MB | low | Install-on-demand read-only recovery planner for image files; dry-run planning only in this slice. |
| AdGuard Home | 40–100 MB | low | Bigger blocklists use more memory. |
| Eclipse Mosquitto | 5–15 MB (estimate) | low | Depends on connected devices and queued messages. |
| Gitea | 60-150 MB | low | Grows with repositories, issues and web traffic; indexing a large repository is briefly busier. |
| Forgejo | 70-170 MB | low | Same footprint model as Gitea; it is a fork with its own release cadence, so install only one of the two. |
| Navidrome | 40-120 MB | medium | Grows with the library size; scanning tags and transcoding keep a core busy for a while. |
| MinIO | 100-300 MB | low | Keeps object metadata in memory; uploading large backups or photos uses more. |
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
server, Jellyfin, qBittorrent and a few small services comfortably. Add the whole media
automation set and you want 4 GB; Immich or a local AI model want 6 GB or more. Android closes
background apps when memory runs low, so leave some headroom.

## The phone app and dashboard

<p>
  <img src="docs/screenshots/phone-main.png" width="210" alt="Phone Server Material 3 phone overview with server vitals">
  <img src="docs/screenshots/phone-apps.png" width="210" alt="Phone Server app library with install and update controls">
  <img src="docs/screenshots/phone-settings.png" width="210" alt="Phone Server settings in the OLED black theme">
</p>

The phone app follows your wallpaper colours on Android 12+, or uses light, dark and OLED
black themes. An idle Overview can become a dim, drifting clock. App lock protects the phone
interface with a PIN or biometrics.

**Languages.** The phone app starts in English. Its Overview, Settings and app-lock screens are
also available in Brazilian Portuguese; choose **Settings → Language** to switch language or follow
the phone. English is the source catalogue and fallback. Direct Share and module search follow
the browser language in English and Brazilian Portuguese. The rest of the dashboard,
widget-generated content, app library and in-app help remain English.
The website homepage and FAQ have English and PT-BR routes with a
visible language selector.
Coverage and the translation rules are in [docs/i18n.md](docs/i18n.md).

Battery behaviour, the wake-lock policy and the remaining on-device measurement are in
[docs/BATTERY.md](docs/BATTERY.md).

The dashboard ships inside the APK, so it works on your LAN without internet access. Pick
sidebar, rail, top bar, split, focus or kiosk mode; choose a theme and arrange overview widgets.
Use Ctrl/Cmd+K to jump between pages. The sidebar opens one group at a time, Settings is split
into Server, Appearance, Backup and Recovery tabs, Updates is its own page, and module cards
follow the category declared in `apps.json`.

### Direct Share

Open **Storage → Direct Share** or go straight to `http://<phone-ip>:8800/share/` on each
device. The page lists other browsers that have it open on the same LAN. Choose a device, choose
your files, and let the recipient accept them. The LAN device list needs no dashboard password.

If the other browser is not listed, choose **Create invitation** and open the one-time link on
that device. Creating an invitation needs a dashboard login and a secure HTTPS address; opening
the invitation does not. Over Tailscale, discovery is unavailable by design, so use the
invitation.

The phone exchanges connection setup messages. WebRTC sends file data directly between the
browsers on an encrypted, reliable channel. On a plain HTTP address, the browser cannot verify
the sharing page or the other device’s identity. Use HTTP on a network you trust. You can also
open the page over a trusted HTTPS reverse proxy to protect the page and pairing messages.
Browsers with a native save picker can stream files to disk. Other browsers can receive up to
128 MiB per file as a download.

<p>
  <img src="docs/screenshots/dashboard-overview-light.png" width="440" alt="Phone Server web dashboard with top bar layout and light theme">
  <img src="docs/screenshots/dashboard-customize.png" width="440" alt="Dashboard customization panel for themes, fonts and layouts">
</p>

The dashboard has pages for Domains, Databases, MCP, Mail and Desktop & MacroPads:

<p>
  <img src="docs/screenshots/dashboard-domains-dark.png" width="440" alt="Phone Server Domains page for custom domains with verification">
  <img src="docs/screenshots/dashboard-desktop-dark.png" width="440" alt="Phone Server Desktop and MacroPads page with the deck editor">
</p>

[Watch the current short phone and dashboard recordings](https://aures-dz.github.io/phone-server/#tour).

## Dock mode

<img src="docs/screenshots/phone-dock.png" width="900" alt="Phone Server Dock mode: Android standby clock with server, battery, CPU and memory tiles">

The server phone can be a clock while it charges. Pick one of five faces and add tiles for
server status, battery, CPU, memory, storage, network, uptime, Tailscale or the next alarm.
Use the red night mode at the bedside, open it when charging, or set it as Android’s screen saver.

OLED care includes pixel shifts, clock/tile swaps, dimming and screen-off hours. It reduces
static exposure; it is not a guarantee against burn-in. The redesigned status widget has four
sizes, and a separate clock widget opens Dock mode.
[Dock mode and battery care](https://aures-dz.github.io/phone-server/dock/).

## MacroPads: custom buttons for your computer

<img src="docs/screenshots/phone-macropads.png" width="240" alt="MacroPads Android stream deck alternative with custom media keys and shortcuts">

Open **Tools → MacroPads**. Long-press a button to set a hotkey, media key, text, app, URL,
mouse action or command. Make profiles and pages, change icons and colours, or chain desktop
actions into sequences. Grids range from 2×2 to 6×8. Import/export JSON backs up your deck. Restyle the deck with a
background colour, gradient or photo, your own font, key corners and glow, and 88 icons or your own images.

Tap the computer icon to pair Phone Server Desktop with a six-digit code. Codes last five minutes;
you can pair up to eight computers. The companion stays connected and acknowledges each action.
**Commands are refused until Allow commands is enabled on the computer.** Phone-side HTTP
buttons can call Home Assistant webhooks; the example is disabled until configured.

A toggle button’s colour is local feedback, not the computer’s measured mute/playback state.
The starter shortcuts may need changing for your OS and apps.
[MacroPads editing, pairing and action guide](docs/guides/macropads.md).

## Phone Server Desktop

Use the old Android phone as a wireless webcam and run MacroPads actions from the same companion.
The computer connects to the phone’s port 8800. Pair on a trusted LAN or use Tailscale; plain
HTTP does not encrypt tokens or video.

```sh
phone-server-desktop pair 192.168.1.20 123456
phone-server-desktop webcam --camera back --size 1280x720 --fps 30
phone-server-desktop run       # MacroPads without webcam
phone-server-desktop status
```

- **Linux:** v4l2loopback exposes the webcam to desktop apps. Without the module, preview and
  the network stream still work. MacroPads uses XTEST on X11 or uinput on Wayland; uinput needs
  device permissions.
- **Windows 11:** virtual camera (beta). Keep the DLL beside the executable and run
  `phone-server-desktop.exe install-camera` once as administrator. "Phone Server Camera" then appears
  to Windows apps, offering NV12, YUY2 and RGB32 at 1280x720 and 30 fps. Tested on Windows 11
  through WinRT, Media Foundation and DirectShow; not yet tried in Teams or Zoom themselves.
- **Windows 10:** add `http://127.0.0.1:8891/stream` to OBS and start OBS Virtual Camera.
- **macOS:** not built or shipped for now; Windows and Linux are the supported desktop platforms.

Enable Desktop webcam access on the phone first. There is one stream per phone; stop IPCam
before starting the webcam because they reserve the camera exclusively. The camera picks a
nearby supported resolution and frame rate.
The Camera panel sets zoom, torch, focus (tap the preview to focus), exposure, white balance, rotation
and mirroring, shows only what your phone supports, and saves presets.
[Download table](#phone-server-desktop-downloads) · [Full Desktop instructions](desktop/README.md).

## USB drives and SD cards as a NAS

Connect a USB OTG drive or insert a microSD card. **Files** shows it beside the phone’s storage:
upload folders, stream media, preview pictures/PDFs and download folders as ZIP. SFTP exposes
accessible volumes under `/storage/<volume-id>` for sshfs, rclone, WinSCP or Cyberduck.

Choose a storage location per app. Media can go on removable storage; settings and databases
stay internal because removable drives are often FAT32 or exFAT. On Android 11+, granting
All files access allows a visible `Phone Server/<name>` folder. On Android 10, app-owned folders
on removable storage are deleted when Phone Server is uninstalled. The picker explains the limit.
FAT32 cannot hold files over 4 GB. If a drive disappears, apps wait for it instead of writing
somewhere unexpected.

Install **Syncthing** from Modules to sync folders directly between the phone and your computers
or other phones over encrypted peer-to-peer connections, with no cloud account. Open its web UI
on port 8384 with the generated login shown on the Syncthing card and pair devices via
**Actions → Show ID**. New folders default to **Synced folders** (which can be moved to an SD
card or USB drive, with permissions ignored for FAT32/exFAT); sync traffic uses port 22000 and
local discovery uses UDP 21027.

## Jellyfin, Immich and home automation

Jellyfin and qBittorrent share the Media folder. Completed downloads appear in Jellyfin’s
Downloads library. Add **Prowlarr, Radarr, Sonarr and Jellyseerr** and the phone runs the whole
*arr stack: request a movie or show, and it is found, downloaded, renamed and filed in a Movies
or Shows library in Jellyfin. Phone Server connects the apps to each other and to qBittorrent and
Jellyfin for you. See the [media automation guide](docs/guides/media-automation.md). Indexers
that sit behind a Cloudflare check are covered [below](#indexers-behind-a-cloudflare-check).

**Hardware transcoding is encode-side:** H.264 and HEVC use the phone’s
MediaCodec encoder where supported. Decoding, scaling, subtitle burn-in and HDR tone mapping
still use software. Check your phone with your actual videos before promising it movie night.

Immich backs up photos and videos, with machine learning (faces and smart search) disabled.
Home Assistant supports network and cloud integrations; the Linux app cannot access USB
Zigbee/Z-Wave radios or Bluetooth. IPCam offers live view, captures and motion-triggered clips.
Camera/microphone access must be enabled from the phone, including again after a reboot.

Install **Eclipse Mosquitto** from Modules for smart home messaging. Open **Connection details**
on its card or **Manage** in the phone app to get the username and generated password. In Home
Assistant's MQTT integration or another MQTT client, use the phone's LAN or Tailscale address and
port `18830`. The broker requires authentication and keeps retained messages across restarts.
The default MQTT listener uses plain TCP, so use it on your trusted LAN or encrypted tailnet.

### Indexers behind a Cloudflare check

Some indexers show a Cloudflare "checking your browser" page. Turn on **Cloudflare solver** in Modules:
it passes the check with the phone's own WebView and is connected to Prowlarr for you as a FlareSolverr
proxy.

- Phone Server gives every Prowlarr indexer the `flaresolverr` tag, once, because Prowlarr only uses the
  proxy for tagged indexers, and then only when a site actually shows a check.
- An indexer you add later is tagged within about 15 seconds. One whose tag you remove stays as it is.

> [!IMPORTANT]
> **Adding a new indexer that sits behind a Cloudflare check?** Prowlarr tests it before Phone Server can
> tag it, so the first **Save** is refused with "blocked by CloudFlare Protection". Either:
> 1. press **Save** a second time without changing anything (it then saves), wait about 15 seconds and
>    press **Test**; or
> 2. type `flaresolverr` into the form's **Tags** field before the first Save, and the first test passes.

Checks that need a click, and sites that block outright, still fail. More in the
[media automation guide](docs/guides/media-automation.md#cloudflare-solver-indexers-behind-a-cloudflare-check).

## Hosting and deploying from GitHub

<img src="docs/screenshots/dashboard-deploys-dark.png" width="900" alt="Phone Server deployments dashboard with a build pipeline and its recent runs">

Give Phone Server a repository URL, branch and port. Set build/start commands and environment
variables as needed; apps receive `$PORT`. A failed build keeps the previous version running.
Auto-deploy checks the branch every five minutes. The runtime backend supports Node.js,
Python, Go, PHP, Bun, Deno and static sites.

The dashboard also has pages for verified domains and path routes, DuckDNS/Cloudflare dynamic
DNS, firewall rules and request logs. Deploy from ZIP/tar archives or CI with per-deployment tokens. Hooks
work with GitHub Actions, GitLab and CircleCI; GitHub push webhooks use signature verification.
A `.phoneserver/pipeline.json` lists steps after the build and before startup. A failed step
stops the deploy. Rolling deployment and load balancing target paired cluster phones. Each
deployment has a Pipelines tab with run history and per-step timings.

[Deploy hooks, archive uploads and pipeline examples](docs/guides/deploy-hooks.md).
Load balancing has emulator verification, not verification across two physical phones.

## Local AI, MCP and databases

**Local AI:** install llama.cpp and a GGUF model on a 64-bit phone. Benchmark CPU and GPU to
pick the faster; GPU support depends on drivers. Chat locally or expose the keyed,
OpenAI-compatible API at `http://<phone-ip>:8090/v1`. Optional cloud providers and scheduled
routines can summarize feeds, email and server health. Local inference stays on the phone;
cloud requests go to the provider you choose.

**MCP:** assistants such as Claude, Cursor and VS Code can read status, logs, deployments and
files. A separate token protects `/mcp`; it is off by default. Write tools require Allow write.
The dashboard-agent backend uses the same tools and holds changes for approval.
The dashboard's **MCP** page has the switches, server addresses, token and an audit log. The
[MCP guide](docs/guides/mcp.md) includes client configurations.

**Databases:** the **Databases** page lists the SQLite files your apps keep, draws the schema
with its foreign keys, shows rows and has a SQL console. Reads are the default; writes need
explicit confirmation and are refused while the owning app is running. A JSON document store
sits next to it under **Documents**.

<p>
  <img src="docs/screenshots/dashboard-databases-dark.png" width="440" alt="Phone Server Databases page with a SQLite schema diagram of tables and foreign keys">
  <img src="docs/screenshots/dashboard-mcp-dark.png" width="440" alt="Phone Server MCP page with server addresses, token and write-access switch for AI assistants">
</p>

## Your own mail server

<img src="docs/screenshots/dashboard-mail-dark.png" width="900" alt="Phone Server Mail page for a Stalwart mail server on an old Android phone, with DNS records to copy">

Install **Mail server (Stalwart)** from Modules, then open **Mail** in the dashboard. A wizard
asks for your domain, hostname and how mail reaches the phone. After that you get the DNS
records (MX, SPF, DKIM, DMARC) with copy buttons, health checks, mailboxes and the IMAP/SMTP
settings for your phone and computer mail apps. Phones with 2 GB of RAM or less may struggle; Stalwart wants
more memory than most apps here.

Running mail at home often does not work, and the phone cannot change why. Most home
providers block port 25. Many have no public address at all (CGNAT), and Gmail and Outlook
want reverse DNS that only your provider can set. The wizard offers three routes: direct,
send through a relay such as Mailgun or Amazon SES, or receive through a small VPS. A relay is
the dependable choice for sending. The checks run from the phone, so send a real message from
another provider to confirm.
[Mail server guide](docs/guides/mail.md).

## Wi-Fi repeater

The phone can share its connection through its own Wi-Fi network, without root. It creates a
Wi-Fi Direct group and runs an HTTP/HTTPS proxy on port 8282, a SOCKS5 proxy on 8284 and a PAC
file on 8283. Join the network by scanning the QR code, then point the device's proxy setting
at the phone, normally `192.168.49.1`.

This is a proxy, not a hotspot. Browsers and most apps built on the system networking work.
Games, calls, VPN clients and anything that ignores the proxy setting will not. Speed is a
fraction of your line speed because one radio serves both connections. Turn it on under
**Settings → Services & connections → Wi-Fi repeater** or from **Modules** in the dashboard.
[Wi-Fi repeater guide](docs/guides/wifi-repeater.md).

## Network services and phone clusters

**AdGuard Home** answers on **1053** because unrooted Android apps cannot bind port 53.
Phone Server’s Tailscale forwards tailnet DNS port 53 to it. Set the phone as a custom nameserver
and enable Override DNS servers in Tailscale, or use a router that supports an upstream DNS
port. AdGuard’s UI is on 3000.

**Wake on LAN** sends magic packets to saved computers from wherever you can reach the
dashboard. **Network tools** run on the phone: discovery, ping, traceroute, DNS, nmap, HTTP
checks, whois and iperf3/internet speed tests. Packet capture needs root and is not included.

**Cluster → Add a phone** pairs devices with a matching code. Switch phones in one dashboard,
move apps with their data, copy files directly between phones and view every camera together.
Cluster traffic uses mutual TLS on 8801. Paired phones can control one another, so protect
every dashboard. General app failover is not automatic.

<a id="known-limitations"></a>

## Requirements and limitations

- Android 10+; a 64-bit phone is recommended. Allow space for apps as well as media:
  Jellyfin roughly 420 MB (2 GB free recommended), Immich roughly 1.6 GB and Home Assistant
  roughly 900 MB. Sizes vary as upstream packages change.
- Linux apps use proot. System-call-heavy work, such as package installation and databases,
  has overhead. This is not a replacement for full Linux hardware access.
- Dashboard CPU is the load of Phone Server’s processes. Temperature is battery temperature and
  thermal status, plus CPU temperature where the phone exposes it.
- Battery savers can stop servers. Follow setup guidance, watch heat under load, and use a
  healthy battery. Phone Server cannot add charge limiting without root.
- Local HTTP is unencrypted. Use Tailscale or Cloudflare Tunnel for remote access.

A phone is useful for files, media and small services. A Raspberry Pi is a better fit for
GPIO, USB radios and an unrestricted Linux system.
[Old phone vs Raspberry Pi](https://aures-dz.github.io/phone-server/compare/).

## How it works

Android will not run downloaded executables from app storage. Phone Server’s native servers are
packaged as `lib*.so` files so Android extracts them into the executable native-library path.
Linux apps run in Alpine under proot. Container images are unpacked and their processes run
under proot; there is no Docker daemon.

For Jellyfin, an FFmpeg shim redirects hardware encoding to an Android-built FFmpeg using
MediaCodec. The rest goes to Jellyfin’s own FFmpeg. Patches and build scripts live in
[`native/`](native/). The supervisor handles process groups so stopping proot does not leave
its child servers behind.

<img src="docs/architecture.svg" width="900" alt="Phone Server architecture: Android app, native services, Alpine apps and web dashboard">

## Security

**No telemetry.** Phone Server has no analytics, tracking, crash reporting or accounts, and sends
nothing about you, your phone or your files anywhere. It connects to the internet only for
features you use: downloading apps and AI models, your own tunnel, Tailscale or dynamic DNS,
notifications you set up, and checking GitHub's public release list for updates (a plain
request with no identifier). It turns off the usage reporting of Radarr, Sonarr, Prowlarr and Syncthing.

SSH accepts public keys only. The dashboard has a generated password and expiring
HttpOnly/SameSite sessions. That password also opens the web terminal, so treat it like an
SSH key. Authentication attempts are rate-limited; changing the password revokes sessions.

PIN/biometric app lock protects the phone UI, and Android Keystore encrypts stored secrets.
MCP has its own token and call audit log. Desktop command execution requires local opt-in.
Pair only computers and cluster phones you trust. Other Android apps can reach localhost;
qBittorrent’s localhost authentication exception exists for the `torrent` helper and for
Radarr, Sonarr and Prowlarr. Those three ask for a login on the first visit: set it right away.

See the [0.8.5 security review](docs/SECURITY-REVIEW-0.8.5.md),
[0.9.0 security review](docs/SECURITY-REVIEW-0.9.0.md), and [Desktop security notes](desktop/README.md#security-notes).

## Building

Needs JDK 17+, Go 1.23+ and the Android SDK with NDK r27+. Linux/macOS setup helpers install
project-local tools (currently JDK 21, SDK 36 and NDK 30):

```sh
tools/setup-dev.sh --ndk --go
source tools/dev.sh
native/build-all.sh
./gradlew assembleRelease
adb install app/build/outputs/apk/release/app-arm64-v8a-release.apk
```

On Windows, `tools/dev.ps1` selects already-installed project-local tools. Native build scripts accept ABI
arguments, for example `native/build-ffmpeg.sh arm64-v8a`. To sign with your own key, copy
`keystore.properties.example` to `keystore.properties`; otherwise local builds use the debug
key and cannot update an official signed release. CI tags such as `v0.9.8.1-beta` publish signed
APKs and runtime archives; the Desktop workflow publishes the companion archives.

**Releasing:** download links must never point at files that don't exist yet, so the docs move
to a release only after it is complete (four APKs, `SHA256SUMS` and the four desktop archives).

1. In the release PR, run `node tools/release-docs.mjs 0.9.6.6-beta --app`. It changes only the
   app version, not a single download link. Write `docs/releases/v0.9.6.6-beta.md`, the
   changelog entry and the README's "What's new" (the README's download section still shows the
   previous release). Merge, then push the tag `v0.9.6.6-beta`.
2. The Release and Desktop workflows build and upload the files. Each starts the Website and
   Release docs workflows when it is done; the website then links to the newest release that
   has all its files (`release-docs.mjs --releases ... --any` on the copy it deploys, nothing
   committed), and stays on the previous release until then.
3. When the last file is uploaded, Release docs pushes the branch `docs/release-v0.9.6.6-beta`
   and prints a link to open its pull request (see the run's summary). Review and merge it: it
   moves the README's and the website's links, labels and dates. A workflow can't open that pull
   request or push to `main` itself. Locally, `node tools/release-docs.mjs 0.9.6.6-beta` does the
   same; it refuses (exit code 3) and changes nothing while GitHub's release is incomplete.

```sh
./gradlew testFullDebugUnitTest
node --test tests/*.test.cjs
cd desktop
cargo build --release
cargo test
```

The marketing site is static HTML/CSS/JS in [`site/`](site/), published by
[GitHub Pages](.github/workflows/pages.yml) at <https://aures-dz.github.io/phone-server/>.
[Site validation and media capture](tools/marketing/README.md) needs no npm dependencies.

## Contributing and feedback

Resuming development from another machine starts with [`docs/AGENT-PROMPT.md`](docs/AGENT-PROMPT.md):
the permissions to obtain first, the repo map, how work is staged, the release checklist, the MCP
tools, and exactly where the last session stopped. [`docs/HANDOFF.md`](docs/HANDOFF.md) is the state
and ledger narrative; `node tools/handoff.mjs` regenerates [`docs/status.json`](docs/status.json),
the machine-readable index of open items, faults still awaiting a device check and the newest release.

The most useful contribution is trying it on a phone and reporting what happened. Include the
model, Android version and service log. [`tools/bench.py`](tools/bench.py) measures your device;
emulator throughput is not evidence of real Wi-Fi performance.

- 🐛 [Report a bug](https://github.com/AURES-DZ/phone-server/issues/new?template=bug_report.yml).
- 📱 [Share your phone](https://github.com/AURES-DZ/phone-server/issues/new?template=phone_report.yml).
- 💡 [Suggest an app or feature](https://github.com/AURES-DZ/phone-server/issues/new?template=feature_request.yml).
- 🛠️ Add apps to [`apps.json`](app/src/main/assets/apps.json), fix a bug or improve the docs.
  Start with [CONTRIBUTING.md](CONTRIBUTING.md).

## Credits and license

Built and maintained by **Mecheri Abdellatif** and contributors. Phone Server and Phone Server Desktop
are free software under the [GNU General Public License v3.0](LICENSE). Copyright notices and the
provenance of bundled components are preserved in [`LICENSE`](LICENSE) and
[`THIRD_PARTY.md`](THIRD_PARTY.md). The earlier media walkthrough uses Blender
Foundation open movies (*Sintel*, *Big Buck Bunny*, *Elephants Dream*, *Tears of Steel*),
© Blender Foundation, [CC BY](https://creativecommons.org/licenses/by/3.0/).
