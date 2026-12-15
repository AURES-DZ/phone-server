# Network architecture — domains, HTTPS, reverse proxy (MISSION-003 design)

Status: **design record, 15 December 2026.** This consolidates the MISSION-003
deliverables (`docs/missions/MISSION-003-domains-https-proxy.md`) into one document:
inventory, proxy decision, route registry, exposure policy, TLS/certificate plan,
testing and troubleshooting. Implementation items live in `docs/ROADMAP.md`
("Unified ingress" and "Automatic service failover" sections); nothing here changes
live routing by itself (MISSION-003 absolute protection: no reconfiguration of a
running service without a release/restart cycle).

## 1. Service & protocol inventory (from code, 15 December 2026)

| Surface | Port | Protocol | Auth | Exposure today |
| --- | --- | --- | --- | --- |
| Dashboard + MCP + API | 8800 (`cfg.dashboardPort`) | HTTP (HTTPS via Tailscale Serve or Caddy in front) | Dashboard password session / Bearer token | LAN + tailnet; firewall-gated |
| Cluster API | 8801 (`ClusterState.PORT`) | HTTP over mutual TLS (pinned certs) | Pairing certificates | LAN + tailnet candidates |
| SSH/SFTP | 8022 (`cfg.sshPort`) | Raw TCP (SSH) | Public key only | LAN + tailnet |
| Web hosting (Caddy core) | 8080 | HTTP | Per-site (Domains page) | LAN + tailnet (+ tunnel if published) |
| OpenCode module | 4096 | HTTP + Basic | Catalog account | LAN + tailnet |
| AdGuard Home | 3000 HTTP / 8443 HTTPS (TLS), 53 DNS | HTTP(S) + DNS/DoT | Its own admin | LAN + tailnet |
| DNS-over-HTTPS (built-in DoH) | loopback only | HTTPS | Loopback-bound by design | Device-local |
| Databases (MariaDB/PostgreSQL) | module ports | TCP wire protocols | Module credentials | Loopback/LAN per module config |
| Catalog modules (Jellyfin, Immich, Grafana, …) | per `apps.json` `port` | HTTP(S) | Per-module | LAN + tailnet via unified ingress (target) |
| Tailscale (embedded) | — (tun) | WireGuard | Tailnet identity | Tailnet only |
| Cloudflare Tunnel | outbound only | QUIC/HTTP2 to edge | Tunnel token | Public only for explicitly published hosts |

Raw TCP/UDP/DNS/SSH are **not** wrapped in HTTPS; they are protected by bind scope,
key auth and the firewall, exactly as the charter requires.

## 2. Proxy decision (ADR, 15 December 2026)

**Decision: Caddy is the one internal reverse proxy; nginx remains an optional
alternative only for raw-TCP routes Caddy cannot terminate.**

- Caddy already ships as the `web` core module; `Domains.kt` generates
  `Caddyfile.d/ps-domains.caddy` (imported by the user's Caddyfile) with per-site
  upstreams, firewall rules (`FirewallCore.caddyRules`) and an access log. Reusing it
  avoids a second proxy doing the same job (charter: never stack two proxies).
- Automatic HTTPS (ACME HTTP-01/DNS-01), WebSocket/SSE passthrough, tiny config and
  reload-in-place fit Android/Alpine/musl; verified versions are pinned in the module
  definition at implementation time (never `latest`).
- Tailscale Serve stays the default for **private** tailnet access (MagicDNS + per-device
  certificates, no inbound ports). Cloudflare Tunnel stays the **only** public path,
  off unless a hostname is explicitly published. Tailscale Funnel is not used for
  administrative surfaces.
- Traefik was rejected for this form factor: larger footprint and config surface than
  Caddy for the same route set, with no capability the modules need.

## 3. Route registry (target design; current state noted)

One registry — `ServiceNamesCore` + the Domains page today, `IngressCore` when the
ingress work lands — where every route is one row:

```
host (or *.name) · upstream host:port · protocol · exposure (private|public|none)
auth (session|basic|token|mtls|none-by-design) · TLS (off|serve|acme) · limits · health check
```

Rules: (1) the dashboard renders its Domains section **from the registry only** —
no scattered constants in HTML or shell scripts; (2) administrative surfaces
(dashboard, MCP, OpenCode, terminal/SSH, cluster admin, databases, metrics, backup,
security settings) are `private` forever unless a written authorisation exists;
(3) `public` requires an explicit per-host toggle and shows a warning naming the
consequence; (4) health is probed per upstream, and failure attribution distinguishes
DNS / TLS / certificate / proxy / tunnel / origin / auth (the diagnostics item in the
failover roadmap section).

## 4. Secure exposure policy (defaults, enforced by Firewall + Domains)

```
Public exposure:  DENY
Private exposure: DENY
Authentication:   REQUIRED
Direct upstream:  RESTRICTED
```

- Default-deny dashboard firewall (`FirewallCore.allows` runs before auth; loopback
  is the device itself, never a tenant). A hostname nobody knows is not a control.
- TLS terminates once (Serve edge or Caddy); `Host` is validated, untrusted
  `Forwarded`/`X-Forwarded-*` are dropped at the edge, HSTS only after every HTTPS
  host works, CSP/nosniff/referrer/frame headers set by the proxy, body caps and
  rate limits on public routes, WS upgrade + SSE buffering preserved so MCP and
  OpenCode keep working unchanged.
- Official Tailscale-app tun reachability: listeners are wildcard-bound and re-bound
  on interface change (VPN transport included, 1.0.49); auth is never widened — a
  tun-IP request still needs a password/session. Device verification of tun delivery
  remains (see IR-005 rescue-path progress in the roadmap).

## 5. TLS & certificate management

- Tailnet HTTPS: Tailscale Serve provides MagicDNS certificates per device — no key
  material on the phone to rotate.
- Custom domains: ACME via Caddy (HTTP-01 when publicly reachable, DNS-01 otherwise),
  stored under the Caddy data dir with 0600 keys, renewal automatic, expiry surfaced
  in the Domains page and the node-key watchdog fields (`keyExpiryDays` in tailscale
  status, 1.0.49). No global API key: DNS credentials stay in the CredentialVault.
- AdGuard/DNS TLS is module-local (its own certificate, verified against the tailnet
  name by `AdGuardEndpointCore`) and is not terminated by the proxy.
- `insecure_skip_verify` is forbidden; upstream TLS verification is pinned to the
  expected name (the AdGuard TLS fix is the reference implementation).

## 6. Testing & troubleshooting

- Isolated tests only (MISSION-002 protection rules): config generation is pure
  (`DomainsCore.caddyConfig`, `FirewallCore.caddyRules`) and unit-tested; live probes
  are GET-only. The `verify` CI job and dashboard mock cover shape regressions.
- Failure attribution order when a host stops answering: DNS resolves? → TLS valid
  (name + expiry)? → proxy route exists and upstream healthy? → tunnel/Serve state?
  → origin up? → auth realm correct? Each step maps to a visible state in the
  Domains section and to `cluster_status`/`ha_status` errors — never fix by
  restarting origin services (charter).
- Structured rollout: build and validate on a high port in an isolated copy,
  activate at a release/restart cycle, keep the previous Caddyfile as the rollback
  (Domains already keeps the managed file separate from the user's Caddyfile).

## 7. Open implementation items (tracked in ROADMAP, not here)

Unified ingress generation from the registry (Caddy first, nginx optional for raw
TCP), official-tun delivery verification on device, subnet advertisement state in the
Tailscale card, and the GuideCore "Locked out remotely" scenario. This document is
the design record those items implement against.
