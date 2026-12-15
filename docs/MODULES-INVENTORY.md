# Modules inventory — what can run on Phone Server

Research snapshot of modules that can run as supervised foreground processes in Phone Server's
Alpine/proot guest. It covers the 24 shipped modules, 19 candidates worth adding, and the ideas
that should not be added. This is input for `docs/ROADMAP.md`; it changes no code, catalog entry
or test. Each shipped app declares its `category` in `apps.json`, which is the single source of
truth for the dashboard headings, the category filter and the Android app library.

## How to read this

- **Target:** aarch64 Android, Alpine **3.24.2** (`Alpine.kt` pins branch 3.24). Packages were
  verified on `pkgs.alpinelinux.org` for **v3.24** (the gate), plus v3.25 (current stable),
  v3.21/v3.20 (both EOL; history only) and edge. Edge is **not** enabled on the phone.
- **Runtime model:** one foreground `run` process per module, no systemd/OpenRC, no Docker, no
  real root, no USB, no kernel modules. Alpine ships OpenRC units, but the supervisor ignores
  them and runs the binary in the foreground. SQLite/files are preferred over a database server.
- **Ports:** an app cannot bind below 1024 (see AdGuard's 1053 DNS note in `apps.json`). Every
  proposed port is high and checked against the shipped ports.
- **Drivers:** `apk` = Alpine package, updated with `apk version -l '<'`; `oci` = pinned OCI
  image run by the project's OCI path (not Docker); `stamp` = pinned upstream binary/tarball
  with SHA-256; `pypi` = uv venv; `manual` = always unknown.
- **Fit:** High = small, files/SQLite, high port, no extra service; Medium = config/auth or a
  moderate footprint; Low = duplicate role, storage-heavy, or unverified runtime flags.
- **Not verified** means the package exists but a flag/path was not confirmed upstream. Package
  names and versions *were* verified on 2026-12-05; runtime on a real phone was not tested here.
- **Status:** `shipped` = in `apps.json`; `proposed` = viable next module; `reject` = not suitable
  today.

## Shipped modules

| Module | Port | Packaging | Update | Real status |
|---|---:|---|---|---|
| jellyfin | 8096 | apk `jellyfin` + `jellyfin-web` | apk | shipped — heavy (~420 MB); transcoding via ffmpeg shim; experimental |
| qbittorrent | 8081 | apk `qbittorrent-nox` | apk | shipped — moderate (~60 MB); stable |
| aria2 | 6800 | apk `aria2` | apk | shipped — light (~5 MB); stable |
| prowlarr | 9696 | stamp (musl .NET tarball) | stamp | shipped — heavy (~230 MB); experimental |
| radarr | 7878 | stamp (musl .NET tarball) | stamp | shipped — heavy (~250 MB); experimental |
| sonarr | 8989 | stamp (v5 test build) | stamp | shipped — heavy (~260 MB); experimental |
| seerr | 5055 | OCI `ghcr.io/seerr-team/seerr` | oci | shipped — heavy (~400 MB); experimental |
| homeassistant | 8123 | pypi venv | pypi | shipped — heavy (~900 MB); experimental |
| mosquitto | 18830 | apk `mosquitto` | apk | shipped — light (~15 MB); stable |
| immich | 2283 | OCI (server + Postgres + Valkey) | oci | shipped — very heavy (~1.6 GB); experimental |
| adguard | 3000 | apk `adguardhome` | apk | shipped — light (~40 MB); DNS on 1053, not 53 |
| stalwart | 8825 | stamp (musl binary) | stamp | shipped — heavy (~230 MB); experimental |
| syncthing | 8384 | apk `syncthing` | apk | shipped — light (~35 MB); stable |
| vaultwarden | 8000 | apk `vaultwarden` | apk | shipped — moderate (~200 MB); stable |
| gitea | 13000 | apk `gitea` | apk | shipped — moderate (~120 MB); stable |
| forgejo | 13001 | apk `forgejo` | apk | shipped — moderate (~106 MB); Gitea fork, install one of the two |
| navidrome | 4533 | apk `navidrome` | apk | shipped — light (~60 MB); stable |
| minio | 9001 | apk `minio` | apk | shipped — moderate (~110 MB); stable |
| prometheus | 9090 | apk `prometheus` | apk | shipped — moderate (~60 MB); cap retention |
| grafana | 3001 | apk `grafana` | apk | shipped — moderate (~90 MB); stable |

"Stable" here means the packaging/run path is the simple one and the project already ships it,
not a support guarantee. No shipped module is validated on a physical phone by this document.

### Why the heavy/experimental ones are marked that way

- **OCI (`seerr`, `immich`):** no Docker involved; the project unpacks pinned OCI images and runs
  their processes. Immich is a multi-process graph (server + Postgres + Valkey), pulls GBs on
  first boot, and needs RAM and migration time. Seerr is a Node app with a first-run wizard.
  Keep both experimental.
- **stamp (`prowlarr`, `radarr`, `sonarr`, `stalwart`):** arm64 musl builds pinned by SHA-256.
  Updates only happen when the pin is bumped. Sonarr uses its v5 test build because v4 (.NET 6)
  fails CoreCLR in Android's sandbox. Stalwart has no Alpine 3.24 package; mail delivery, TLS and
  port choices remain the hard parts.
- **pypi (`homeassistant`):** ~900 MB venv and many native wheels; USB radios are unavailable in
  proot, so only network/cloud integrations are realistic.
- **`jellyfin`:** ~420 MB plus media; transcoding is CPU/thermal heavy even with the ffmpeg shim.
- **`prometheus` + `grafana`:** package sizes are modest, but the TSDB grows forever unless
  retention is capped; this is a storage risk, not an install-size risk.

## Proposed modules

All Alpine package versions below are the **v3.24 aarch64** versions; stamp rows show the pinned
upstream version instead. Sorted by value/feasibility. Every row is `proposed`; "note" carries the
overlap or caveat.

| Module | Alpine package (v3.24) | Port | Data path | Driver | Auth / setup | Fit and note | Status |
|---|---|---:|---|---|---|---|---|
| ntfy | `ntfy` 2.23.0-r2 (community) | 8080 | `/var/lib/phoneserver-ntfy` + `/var/cache/phoneserver-ntfy` | apk | enable `auth-file`; `ntfy user add --role=admin` | High — Alpine config already listens on `:8080`; ~70 MB; ROADMAP item | proposed |
| memos | none — stamp `memos_26.11.3_linux_arm64.tar.gz` | 5230 | `/var/lib/phoneserver-memos` | stamp | first account in the web UI | High — small Go/SQLite notes app; arm64 asset verified; new proposal | proposed |
| radicale | `radicale` 3.7.5-r0 (community) | 5232 | `/var/lib/phoneserver-radicale/collections` | apk | htpasswd + `py3-bcrypt` | High — tiny CalDAV/CardDAV; no database | proposed |
| gonic | `gonic` 0.21.0-r2 (community) | 4747 | `/var/lib/phoneserver-gonic` + `/media/Music` | apk | default `admin/admin`; change it | High — Navidrome alternative; ~17 MB; ROADMAP item | proposed |
| forgejo | `forgejo` 15.0.11-r0 (community) | 13001 | `/var/lib/phoneserver-forgejo` | apk | `app.ini`; root-safe flag; first admin | Medium — Gitea alternative only; 106 MB; port 3000 is AdGuard | shipped as optional (use one of Gitea/Forgejo) |
| prometheus-node-exporter | `prometheus-node-exporter` 1.11.1-r0 (community) | 9100 | none | apk | none | High — one scrape target for the shipped Prometheus; ~18 MB | proposed |
| caddy | `caddy` 2.11.9-r0 (community) | 8088 / 8443 (`--listen`) | `/var/lib/phoneserver-caddy` + `/etc/caddy` | apk | none; internal TLS optional | Medium — reverse proxy/static server; ~57 MB; replaces ad-hoc file servers | proposed |
| kiwix-tools | `kiwix-tools` 3.8.2-r0 (community) | 8083 | `/media/Kiwix` + `/var/lib/phoneserver-kiwix` | apk | none; user supplies ZIM files | Medium — offline Wikipedia; content is GBs; `kiwix-serve --port=8083` | proposed |
| dufs | `dufs` 0.46.0-r0 (community) | 5000 (`--port`) | served dir (`/media`) | apk | read-only by default; add `--auth`/write flags | Medium — 3 MB HTTP file server; no state | proposed |
| miniserve | `miniserve` 0.35.0-r0 (community) | 8089 (`-p`) | served dir | apk | optional basic auth | Medium — alternate to dufs; 6.5 MB; pick one | proposed |
| alertmanager | `alertmanager` 0.32.1-r3 (community) | 9093 | `/var/lib/phoneserver-alertmanager` | apk | config; webhook receiver | Medium — pairs with Prometheus; ~60 MB; can notify ntfy | proposed |
| glances | `glances` 4.5.4-r0 (community) | 61208 | none | apk | none; bind `0.0.0.0` explicitly | Medium — quick system view; overlaps Prometheus/Grafana | proposed |
| vnstat | `vnstat` 2.13-r1 (community) | none (JSON) | `/var/lib/vnstat` | apk | none | Medium — roadmap item; no HTTP UI (dashboard/MCP can read `vnstat --json`) | proposed |
| rclone | `rclone` 1.75.2-r0 (community) | 8082 | `/root/.config/rclone` + served dir | apk | remote config; WebDAV auth | Medium-low — 107 MB; WebDAV/cloud bridge; config holds credentials | proposed |
| loki | `loki` 3.7.2-r2 (community) | 3100 | `/var/lib/phoneserver-loki` | apk | config; cap retention | Low-medium — logs for Grafana; log volume is the risk | proposed |
| go2rtc | `go2rtc` 1.9.14-r6 (community) | 1984 | `/var/lib/phoneserver-go2rtc` + `/etc/go2rtc` | apk | none; camera URLs | Medium — camera streams; pairs with Home Assistant | proposed |
| rustypaste | `rustypaste` 0.17.0-r0 (community) | 8010 (`SERVER__ADDRESS`) | `/var/lib/phoneserver-rustypaste` | apk | `AUTH_TOKEN` | Low — pastebin; 5.5 MB; port 8000 is Vaultwarden | proposed |
| domoticz | `domoticz` 2024.7-r3 (community) | 8084 (`-www`) | `/var/lib/phoneserver-domoticz` | apk | set admin in Settings | Low — lighter HA alternative but duplicate role; 26 MB | proposed |
| homebox | none — stamp `homebox_Linux_arm64.tar.gz` | 7745 | `/var/lib/phoneserver-homebox` | stamp | first account | Low — home inventory; arm64 asset verified, run flags **not verified** | proposed |

## Recommended next 5

Ordered by value and low risk. All are foreground processes; no OpenRC/systemd unit is used.

**1. ntfy — notifications for every module (ROADMAP item).**

```sh
apk add --no-cache ntfy
mkdir -p /var/lib/phoneserver-ntfy /var/cache/phoneserver-ntfy
# /etc/ntfy/server.yml (Alpine package already sets listen-http: ":8080")
#   base-url:   "http://<phone>:8080"
#   cache-file: "/var/cache/phoneserver-ntfy/cache.db"
#   auth-file:  "/var/lib/phoneserver-ntfy/auth.db"
ntfy serve
ntfy user add --role=admin alice
```

**2. memos — lightweight notes, no database server (stamp).**

```sh
VER=26.11.3                     # arm64 builds start at 26.11.2
curl -fsSLO "https://github.com/usememos/memos/releases/download/$VER/memos_${VER}_linux_arm64.tar.gz"
# verify the SHA-256 published on the release page before continuing
mkdir -p /opt/memos /var/lib/phoneserver-memos
tar -xzf "memos_${VER}_linux_arm64.tar.gz" -C /opt/memos
install -m755 /opt/memos/memos /usr/local/bin/memos
memos --port 5230 --data /var/lib/phoneserver-memos
```

**3. radicale — calendar/contacts for Android and desktop clients.**

```sh
apk add --no-cache radicale apache2-utils py3-bcrypt
mkdir -p /var/lib/phoneserver-radicale/collections
# /etc/radicale/config:
#   [server]  hosts = 0.0.0.0:5232
#   [storage] filesystem_folder = /var/lib/phoneserver-radicale/collections
#   [auth]    type = htpasswd
#             htpasswd_filename = /var/lib/phoneserver-radicale/users
#             htpasswd_encryption = bcrypt
htpasswd -nbB alice 'change-me' > /var/lib/phoneserver-radicale/users
radicale --config /etc/radicale/config
```

**4. gonic — Subsonic music server, lighter than Navidrome (ROADMAP item).**

```sh
apk add --no-cache gonic
mkdir -p /var/lib/phoneserver-gonic/cache
gonic -music-path /media/Music \
      -db-path /var/lib/phoneserver-gonic/gonic.db \
      -cache-path /var/lib/phoneserver-gonic/cache \
      -listen-addr 0.0.0.0:4747
# first login is admin/admin; change it in the web UI
```

**5. vnstat — per-interface traffic counters (ROADMAP item).**

```sh
apk add --no-cache vnstat
mkdir -p /var/lib/vnstat
vnstatd --initdb                 # creates /var/lib/vnstat/vnstat.db, then exits
vnstatd --nodaemon --startempty  # foreground process for the supervisor
vnstat --json                    # dashboard/MCP can read this; no HTTP port
```

**Deliberately not in the next five:** `prometheus-node-exporter` is a two-line follow-up if you want
phone metrics in Prometheus now. Forgejo now ships as an optional module beside Gitea; the two are
the same code lineage, so install only one and expect two separate admin surfaces, data folders and
+106 MB. Gotify and Calibre-Web are absent from Alpine 3.24 (see rejects), so they cannot be next.

## Rejected / not suitable

| Module | Alpine 3.24 package | Reason |
|---|---|---|
| filebrowser | none (edge/testing only) | Upstream archived on 2026-09-01; no stable v3.24 package. |
| uptime-kuma | none | No Alpine package; Node app with browser-based checks; OCI image is heavy. Use Prometheus `up` + node-exporter. |
| miniflux | `miniflux` 2.3.1-r2 | PostgreSQL-only; adds a heavy database server. |
| shlink | none | No package; PHP + database/web-server stack. |
| actual | none | No package; Node build/toolchain; too heavy for a phone module. |
| code-server | none | No package; Node/glibc build, hundreds of MB. |
| node-red | none | No package; npm/Node runtime; Home Assistant already covers automations. |
| mealie | none | No package; large Python dependency set. |
| paperless-ngx | none | No package; PostgreSQL + Redis + OCR stack. |
| dozzle | none | Docker socket log viewer; Docker-only. |
| scrutiny | none (upstream binaries exist) | SMART needs root/block devices; a phone exposes no SMART disks. |
| netdata | `netdata` 1.47.5-r24 | Duplicates Prometheus/Grafana; high collector/CPU overhead on a phone. |
| traefik | `traefik` 3.7.1-r2 | Duplicates Caddy; no phone-specific value. |
| samba | `samba` 4.23.8-r0 | 445 is below 1024 and clients expect it; kernel oplocks/leases. |
| blocky / unbound / coredns / dnscrypt-proxy | all packaged | DNS on 53 is privileged; AdGuard already ships and is integrated. |
| zigbee2mqtt | `zigbee2mqtt` 2.11.0-r0 | Needs a USB Zigbee coordinator; proot has no USB passthrough. |
| grocy | `grocy` 4.7.1-r0 | ~262 MB PHP package plus PHP-FPM/web server; too heavy. |
| gotify | none in 3.24 (3.25+) | Not on the device branch; duplicates ntfy. |
| calibre-web | none in 3.24 (3.25+) | Not on the device branch; also needs an existing Calibre library. |
| freshrss / copyparty / cloudflared | none in 3.24 (edge/testing) | Not on the device branch; PHP-FPM or duplicate file/remote-access roles. |
| searxng | none | No package; Python app; upstream rate-limits and blocks. |
| audiobookshelf | none | No package; Node app; heavy for the value. |
| photoprism | none | No package; TensorFlow/ML stack is too large. |
| mail web UI (SnappyMail / Roundcube / Mailpit) | none | No Alpine package; PHP/Node stack. Stalwart exposes JMAP/IMAP, not a bundled webmail. |
| gatus | none | No package; latest release has no arm64 binary assets (container-only). |

Rejected here means "not suitable as a supervised phone module today". Several could return if
Alpine packages land on 3.24/3.25, or if the phone rootfs is upgraded and edge is enabled.

## Sources checked

- `pkgs.alpinelinux.org` package index, aarch64, branches v3.24 / v3.25 / v3.21 / v3.20 / edge
  (2026-12-05). Versions and repo names come from that index.
- Alpine `aports` `3.24-stable` APKBUILDs for packaged defaults (`ntfy` `:8080`, Forgejo
  `app.ini`, Radicale config/users, binary names).
- Upstream docs/releases for memos (26.11.3 arm64 asset), homebox (v0.10.3 Linux arm64),
  Radicale (5232/config keys), gonic (4747, admin/admin), vnstat (`--nodaemon`, `--initdb`),
  glances (61208), go2rtc (1984) and File Browser's archive notice.
- Project context: `app/src/main/assets/apps.json`, `media-stack.sh`, `Alpine.kt` (3.24.2) and
  `docs/ROADMAP.md` (vnStat, Ntfy, Forgejo, Gonic).
