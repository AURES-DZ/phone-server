<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/logo/phone-server-logo-dark.svg">
    <img src="docs/logo/phone-server-logo-light.svg" alt="Phone Server: turn an old Android phone into a home server" width="520">
  </picture>
</p>

# Phone Server

> **Turn an old Android phone into a self-hosted home server** — runs Jellyfin, NAS, photo backup, web apps, local AI and home automation from one APK. No root, no Termux.

[![Release](https://img.shields.io/github/v/release/AURES-DZ/phone-server?include_prereleases&label=release&color=2ea043)](https://github.com/AURES-DZ/phone-server/releases/latest)
[![Build](https://img.shields.io/github/actions/workflow/status/AURES-DZ/phone-server/build.yml?branch=main)](https://github.com/AURES-DZ/phone-server/actions/workflows/build.yml)
[![License](https://img.shields.io/badge/license-GPL--3.0-3ddc84)](LICENSE)
![Android 10+](https://img.shields.io/badge/Android-10%2B-3ddc84)
![No root](https://img.shields.io/badge/root-not%20needed-00e5ff)

**[Website](https://aures-dz.github.io/phone-server/) · [Guides](https://aures-dz.github.io/phone-server/guides/) · [Download 1.0.45](https://github.com/AURES-DZ/phone-server/releases/tag/v1.0.45) · [Desktop companion](#phone-server-desktop) · [Feedback](https://github.com/AURES-DZ/phone-server/issues/new/choose)**

<img src="docs/screenshots/dashboard-overview-dark.png" width="1000" alt="Phone Server web dashboard: server health, modules, files, and live vitals">

*Dashboard screenshot uses the actual dashboard with mock API data. Last updated: 17 December 2026.*

---

## Requirements

- Android 10+ (API 29)
- 64-bit ARM phone recommended (ARM64 APK)
- 3 GB RAM minimum for file server + Jellyfin; 6 GB for Immich or local AI
- Space for apps, media, and models (Jellyfin ~420 MB, Immich ~1.6 GB, llama.cpp model + 0.3–1 GB)

---

## Installation

```sh
# Download and install the latest ARM64 APK (most phones)
adb install phone-server-<version>-arm64-v8a.apk
```

Or open the APK from the browser/file manager after downloading from [v1.0.45](https://github.com/AURES-DZ/phone-server/releases/tag/v1.0.45) — direct APK: [phone-server-1.0.45-arm64-v8a.apk](https://github.com/AURES-DZ/phone-server/releases/download/v1.0.45/phone-server-1.0.45-arm64-v8a.apk) — [SHA256SUMS](https://github.com/AURES-DZ/phone-server/releases/download/v1.0.45/SHA256SUMS). Verify every download against the `SHA256SUMS` file on the release page.

**Editions:** Full (default) includes media stack, local AI, and optional modules. Lite excludes heavy modules. Both share the same package name — switching replaces the app and keeps your data. Lite files are named `phone-server-<version>-lite-<abi>.apk`.

---

## Configuration

1. Open Phone Server and tap **Start server**. Copy the dashboard address (e.g. `http://192.168.1.20:8800`).
2. **Dashboard login** shows the generated password — treat it like an SSH key.
3. **Battery settings → allow** background activity. On Samsung: add Phone Server to *Never sleeping apps*.
4. **SSH public keys** (`~/.ssh/id_ed25519.pub`) under Settings → SSH public keys for shell/SFTP access.

For remote access: enable **Tailscale** or **Cloudflare Tunnel** (both work behind CGNAT). See [Remote access guide](docs/guides/remote-access.md).

---

## Quick start

```sh
ssh -p 8022 <phone-ip>                     # shell; 'alpine' enters Alpine Linux
sftp -P 8022 <phone-ip>                    # files; put a website in www/
ssh -p 8022 <phone-ip> torrent 'magnet:?…' # download into Media/Downloads
```

Open the dashboard address in a browser, install modules (Jellyfin, Immich, AdGuard Home, etc.), and configure them from their module cards.

---

## What runs on the phone

| Service | Purpose | Default port |
|---------|---------|--------------|
| Dashboard | Live vitals, modules, files, terminal, settings, updates | 8800 |
| SSH & SFTP | Public-key login, file transfer, port forwarding | 8022 |
| Caddy | Serves `~/www` and hosted sites | 8080 |
| Jellyfin | Media library, hardware encoding via MediaCodec | 8096 |
| Immich | Photo/video backup (ML disabled) | 2283 |
| qBittorrent / aria2 / Prowlarr / Radarr / Sonarr / Jellyseerr | Media automation stack | 8081 / 6800 / 9696 / 7878 / 8989 / 5055 |
| AdGuard Home | DNS filtering, DoH/DoT, query logs | UI 3000, DNS 1053 |
| Local AI (llama.cpp) | Chat, routines, OpenAI-compatible API at `/v1` | 8090 |
| OpenCode | AI coding agent with browser UI | 4096 |
| Home Assistant | Network/cloud integrations | 8123 |
| Cluster | Paired phones, service moves, mutual TLS | 8801 |
| MCP server | Assistant tools, separate token, off by default | 8800 `/mcp` |
| …and 15 more | Syncthing, Vaultwarden, Gitea/Forgejo, Memos, Ntfy, Radicale, Gonic, vnStat, Mail, Wi-Fi repeater, Tailscale, Cloudflare Tunnel | — |

Full module table with memory/CPU figures: [docs/modules.md](docs/modules.md).

---

## Module resources

Typical memory and CPU use at idle (measured on an emulator where possible). CPU is low, medium or high: what to expect while the module is busy.

| Module | Memory | CPU | Note |
|--------|--------|-----|------|
| ssh | about 10 MB | low | A little more while copying files over SFTP. |
| web | 40–60 MB | low | Grows with traffic to your sites. |
| tunnel | 30–60 MB | low | Grows with the traffic it carries. |
| tailscale | 40–80 MB | medium | Encrypts traffic in software, so large transfers keep a core busy. |
| camera | 50–120 MB | medium | Only while streaming or recording. Uses more battery and warms the phone. |
| ai | model size + 0.3–1 GB | high | Every core while it answers, nothing in between. |
| opencode | 120–260 MB | medium | The agent server idles low; reading a large project and running a build raises it while a task is active. |
| wol | under 1 MB | low | Runs only while sending a wake-up packet. |
| repeater | 10–30 MB | medium | Grows with the traffic of the devices on its network. |
| network | about 5 MB | low | Scans and speed tests run only when you start them. |
| jellyfin | 200–450 MB | high | Light when devices play files as they are. Converting video decodes in software and can use every core. |
| qbittorrent | 40–150 MB | medium | Grows with the number of active torrents. |
| aria2 | 10–30 MB | low | Grows with the number of active torrents; no web page of its own. |
| prowlarr | 150–200 MB | low | Busy for a few seconds during each search. |
| solver | 20–40 MB idle, 100–250 MB while checking | medium | Opens a page in WebView only while Prowlarr needs a Cloudflare check. |
| radarr | 180–300 MB | low | Busier while importing downloads or rescanning a large library. |
| sonarr | 200–300 MB | low | Busier while importing downloads or rescanning a large library. |
| seerr | 190–300 MB | low | Mostly idle; looks up movies and shows when you browse. |
| homeassistant | 300–500 MB | medium | Depends on your integrations; low for most homes. |
| mosquitto | 5–15 MB | low | Memory use grows with connected devices and queued messages. |
| shadowsocks | 5-15 MB | low | A small userspace proxy; memory grows with the connections it carries. |
| immich | 0.8–1.5 GB | high | Thumbnails and video conversion after uploads use every core, then it settles. |
| adguard | 40–100 MB | low | Bigger blocklists use more memory. |
| stalwart | 80–200 MB | low | Spam checks add a little for each message. |
| syncthing | 40–150 MB | medium | Grows with the number of files it keeps in sync. |
| vaultwarden | 30–90 MB | low | About 32 MB idle; rises briefly during Argon2 logins or vault sync. |
| gitea | 60-150 MB | low | Grows with repositories, issues and web traffic. |
| forgejo | 70-170 MB | low | Same footprint model as Gitea; install only one of the two. |
| navidrome | 40-120 MB | medium | Grows with the library size; scanning tags and transcoding keep a core busy. |
| minio | 100-300 MB | low | Keeps object metadata in memory; uploading large backups or photos uses more. |
| mariadb | 80-200 MB | low | Grows with the number and size of the databases. |
| postgres | 80-200 MB | low | Grows with the databases and connections. |
| prometheus | 80-200 MB | medium | Grows with the number of metrics and how long they are kept. |
| grafana | 120-350 MB | medium | Grows with the number of dashboards and panels loading at once. |
| ntfy | 40-100 MB | low | Keeps a small message cache; busy only while delivering a notification. |
| memos | 40-90 MB | low | One SQLite database and a small Go server. |
| radicale | 30-70 MB | low | Python CalDAV/CardDAV server. |
| gonic | 40-120 MB | medium | Grows with the library size; scanning tags and transcoding keep a core busy. |
| vnstat | 5-15 MB | low | A tiny background counter; the database grows slowly with traffic history. |

---

## Phone Server Desktop

The companion is a small Rust binary (~1 MB on Linux). Unpack and run:

```sh
phone-server-desktop pair 192.168.1.20 123456
phone-server-desktop webcam --camera back --size 1280x720 --fps 30
phone-server-desktop run       # MacroPads without webcam
```

**Downloads** (match phone version, verify with same [SHA256SUMS](https://github.com/AURES-DZ/phone-server/releases/download/v1.0.45/SHA256SUMS)):  
Windows x86_64 · Linux x86_64 · Linux ARM64 — see [v1.0.45](https://github.com/AURES-DZ/phone-server/releases/tag/v1.0.45) and [desktop/README.md](desktop/README.md).

- **Linux:** v4l2loopback for webcam; XTEST (X11) or uinput (Wayland) for MacroPads.
- **Windows 11:** virtual camera (beta), run `install-camera` once as admin.
- **macOS:** not built/shipped.

---

## Documentation

- **Guides:** [Media automation](docs/guides/media-automation.md) · [Alpine packages](docs/guides/alpine-packages.md) · [MCP](docs/guides/mcp.md) · [Mail](docs/guides/mail.md) · [Wi-Fi repeater](docs/guides/wifi-repeater.md) · [MacroPads](docs/guides/macropads.md) · [Deploy hooks](docs/guides/deploy-hooks.md) · [Vaultwarden](docs/guides/vaultwarden.md) · [New features](docs/guides/new-features.md)
- **Architecture:** [docs/architecture.svg](docs/architecture.svg) · [BATTERY.md](docs/BATTERY.md) · [i18n.md](docs/i18n.md)
- **Releases:** [CHANGELOG.md](CHANGELOG.md) · [docs/releases/](docs/releases/)
- **Security:** [SECURITY-REVIEW-0.8.5.md](docs/SECURITY-REVIEW-0.8.5.md) · [SECURITY-REVIEW-0.9.0.md](docs/SECURITY-REVIEW-0.9.0.md)

---

## Testing

```sh
# Node tests (dashboard, catalog, mock API, i18n)
node --test tests/*.test.cjs

# JVM unit tests + lint
./gradlew testFullDebugUnitTest lintFullDebug

# Desktop (Rust)
cd desktop && cargo test
```

CI runs these on every push/PR: [build.yml](.github/workflows/build.yml) · [verify-phase2.yml](.github/workflows/verify-phase2.yml) · [desktop.yml](.github/workflows/desktop.yml).

---

## Contributing

Start with [CONTRIBUTING.md](CONTRIBUTING.md) and [AGENT-PROMPT.md](docs/AGENT-PROMPT.md). The most useful contribution is trying it on a phone and reporting: model, Android version, service log. Use [bench.py](tools/bench.py) to measure your device.

- 🐛 [Bug report](https://github.com/AURES-DZ/phone-server/issues/new?template=bug_report.yml)
- 📱 [Phone report](https://github.com/AURES-DZ/phone-server/issues/new?template=phone_report.yml)
- 💡 [Feature/app request](https://github.com/AURES-DZ/phone-server/issues/new?template=feature_request.yml)

---

## License

Phone Server and Phone Server Desktop are free software under the **GNU General Public License v3.0** — see [LICENSE](LICENSE). Copyright notices and bundled component provenance are preserved in [LICENSE](LICENSE) and [THIRD_PARTY.md](THIRD_PARTY.md).

**Maintained by AURES-DZ and contributors.**