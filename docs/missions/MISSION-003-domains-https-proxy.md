# MISSION-003 — Domains, HTTPS, Reverse Proxy & Secure Connectivity

**State:** PLANNED (design + isolated validation only) · **Opened:** 14 December 2026
**Ledger:** [`../EXECUTION-MASTER-LEDGER.md`](../EXECUTION-MASTER-LEDGER.md)

## Objective

Give every Phone Server service a safe way to be reached — private by default, HTTPS where the
protocol allows it — with one reverse proxy, a central registry of services/routes, TLS and DNS
management, and a dashboard section that tells the truth about what is exposed. No root, no Docker,
no systemd, no unnecessary public ports.

## Absolute protection

Nothing in this mission may stop, restart or reconfigure a live service. No swapping the running
Tailscale, cloudflared or certificates; no opening public ports during discovery; no DNS changes
without credentials and explicit approval. Build and test the proxy on a high port (e.g. 8080/8443)
in an isolated copy, and let activation wait for the next release/restart cycle.

## Discovery first (GET-only)

Inventory every service from `apps.json`, Kotlin sources, `Alpine.kt` binds, dashboard endpoints,
the actual listening sockets on the phone and the installed module list. For each: id, display name,
category, installed/running, version, pid, bind address, port, protocol (HTTP, HTTPS, WS, SSE, gRPC,
raw TCP/UDP, DNS, SSH), auth, current access method, current exposure, TLS capability, upstream
health, dependencies.

Do not treat SSH/DNS/UDP as things to wrap in HTTPS; classify them and protect them appropriately.

## Architecture options to evaluate (then choose one per route)

- **Tailscale Serve** — default for private access inside the tailnet; MagicDNS names, per-device
  TLS, ACL/Grants, WS/SSE support.
- **Cloudflare Tunnel** — optional public access for explicitly chosen services; Access policy per
  hostname, no inbound ports.
- **Custom domain + direct TLS** — only if the network is not behind CGNAT and port forwarding is
  approved.
- **Tailscale Funnel** — limited/experimental public exposure only, with its constraints documented.
- **Hybrid** — Serve for internal, Tunnel for chosen public hosts, one internal proxy; never stack
  two proxies doing the same job.

## Reverse proxy comparison (pick one engine)

Compare Caddy 2.11.x, Nginx stable 1.30.x (mainline only with justification), and Traefik 3.8.x on:
binary size, RSS, CPU, start time, config complexity, ARM64 + Alpine/musl support, automatic TLS,
DNS-01 plugins, WS/SSE, reload, logging, maintenance and licence. Re-verify every version from the
official release page at execution time; pin exact versions and checksums; never use a floating
`latest` in runtime.

## Policy engine defaults

```
Public exposure:  DENY
Private exposure: DENY
Authentication:   REQUIRED
Direct upstream:  RESTRICTED
```

Administrative surfaces (dashboard, MCP, OpenCode, terminal/SSH, ADB/Shizuku/root, cluster admin,
databases, debug, metrics, backup, security settings) stay tailnet-only unless a written
authorisation and a dedicated authorisation design exist. A hostname nobody knows is not a control.

## Trust boundaries and headers

Terminate TLS once, document where it ends; validate `Host`, drop untrusted `Forwarded`/
`X-Forwarded-*` at the edge; set HSTS only after every HTTPS host works; add CSP, nosniff,
referrer-policy and frame protection; rate-limit and cap bodies; configure WS upgrade and SSE
buffering so MCP and OpenCode keep working unchanged.

## Deliverables

- `docs/NETWORK-ARCHITECTURE.md`, `docs/DOMAINS-AND-TLS.md`, `docs/REVERSE-PROXY.md`,
  `docs/TAILSCALE-CONNECTIVITY.md`, `docs/CLOUDFLARE-TUNNEL.md`,
  `docs/SECURE-EXPOSURE-POLICY.md`, `docs/CERTIFICATE-MANAGEMENT.md`,
  `docs/DOMAIN-TESTING.md`, `docs/DOMAIN-TROUBLESHOOTING.md` (create only what is missing; extend the
  existing network docs otherwise).
- A single route registry (host, upstream, port, protocol, policy, TLS, limits, health check) read by
  the dashboard, not scattered constants in HTML or shell scripts.
- Dashboard **Domains & Secure Connectivity** section: counts, per-service local/private/public
  endpoint, TLS state, health, proxy and tunnel state, certificate expiry, actions that really work.
- A light native Android view (existing components only, no Compose) for status, links and failures.
- TLS: ACME (HTTP-01/DNS-01), renewal, expiry alerts, revocation, key permissions, no global API key,
  no `insecure_skip_verify`.
- Monitoring that distinguishes DNS, TLS, certificate, proxy, tunnel, origin and auth failures; a
  reconnection loop may be retried independently, never by restarting origin services.
- Backup of the registry/proxy/tunnel/policy config, encrypted, restorable, validated.

## Tasks

`TASK-003-01` service inventory · `02` protocol classification · `03` proxy comparison ·
`04` architecture decision record · `05` route registry · `06` policy engine defaults ·
`07` TLS/certificate plan · `08` DNS/domain manager · `09` dashboard section · `10` Android view ·
`11` monitoring/failure attribution · `12` backup/restore of connectivity config ·
`13` isolated tests (DNS/TLS/proxy/WS/SSE/uploads) · `14` documentation set.

## Decision record (15 December 2026)

Design consolidated in [`../NETWORK-ARCHITECTURE.md`](../NETWORK-ARCHITECTURE.md): service/protocol
inventory from code, proxy comparison with **Caddy chosen as the one internal reverse proxy**
(already shipped as the `web` core module generating `Caddyfile.d/ps-domains.caddy`; nginx
optional only for raw-TCP routes), route-registry design on `ServiceNamesCore`/Domains,
DENY-by-default exposure policy, TLS/certificate plan, and testing/troubleshooting runbook.
Implementation continues under the roadmap's Unified ingress items; this mission stays
PLANNED until those land and are device-verified. No live port, tunnel or certificate change
was made by the design work.

## Acceptance

All services inventoried and classified; proxy chosen (or documented as unnecessary); private access
designed; optional public access designed and off by default; certificates managed safely;
administrative services protected; WS/SSE/MCP and OpenCode work through the chosen path without
changing their auth; dashboard and Android show real state; regression tests exist; a rollback plan
exists; proof that live services were untouched.
