# AdGuard custom block page (REQ-20261230-021)

## Design rationale

AdGuard Home has no built-in HTML block page. Its documented custom-IP blocking mode
(`filtering.blocking_mode: custom_ip`, `blocking_ipv4` / `blocking_ipv6`) makes the DNS
resolver return a chosen IP for blocked domains; a separate HTTP server on that IP must
answer the browser's request for the original host and path with a reassurance page.

Sources consulted in the owner request:
- https://adguard-dns.io/kb/adguard-home/faq/ (custom block page section)
- https://github.com/AdguardTeam/AdGuardHome/discussions/5411
- Inspiration only (no copied code or brand assets): Foxly AdGuard Blockpage, Pi-hole custom blocked-page examples.

The page at `app/src/main/assets/blockpage/index.html` is original, self-contained
(inline CSS/SVG/JS only, no external URLs, fonts, CDNs or tracking), and designed as a
calm "network protection" notice: a single shield emblem, generous whitespace, clear
reassurance copy, the blocked domain shown via `textContent` only (never `innerHTML`),
and collapsible technical details. It ships in English, Arabic (RTL) and Portuguese
(Brazil), selected from `navigator.language`, with auto dark/light via
`prefers-color-scheme` plus a locally persisted manual toggle, visible focus rings,
WCAG AA contrast and `prefers-reduced-motion`. Core content renders without JavaScript.

## Managed nginx listener

`NginxProxySettings` carries `blockPageEnabled` (default `false`), `blockPagePort`
(default `8088`) and `blockPageBind` (default `127.0.0.1`). Validation rejects privileged
ports, reserved Phone Server ports, and any collision with the proxy's own listen port.
When enabled, `NginxProxyCore.generateConfig` emits a dedicated `server` block on
`blockPageBind:blockPagePort` with `root <blockPageRoot>` and
`location / { try_files /index.html =404; }` so any host or deep path receives the page.

API: `GET/POST /api/nginx-proxy/{status,settings}` (under `authorized(r)`) expose and
persist the block-page fields; no secrets are returned. Dashboard settings dialog adds
the corresponding controls with EN/AR/PT-BR strings.

## Honest limitations

- **Unrooted Android cannot bind port 80/443.** Default and only tested listener is the
  high port 8088. LAN browsers requesting `http://blocked.example` on port 80 will not
  reach this listener until port 80 can be routed/privileged (root tier or explicit
  port-forward). Do not claim port 80 works on unrooted Android.
- **HTTPS certificate warnings are inherent** to custom-IP DNS blocking: the block IP
  cannot present a valid certificate for arbitrary blocked domains. The page documents
  this instead of hiding it.
- **AdGuard `AdGuardHome.yaml` `custom_ip` patch is not wired yet** in this slice. No
  filtering or protection settings are modified. When added it must back up the YAML,
  edit `filtering.blocking_mode` / `blocking_ipv4` idempotently for schema >= 26, and
  leave `protection_enabled` / `filtering_enabled` true.
- **Process supervision / starting the nginx binary on device is not wired.** `running`
  reports `false` until a managed nginx binary exists.
- **Real phone / real browser to an arbitrary blocked domain: NOT VERIFIED.** Local
  verification is limited to `tests/blockpage.test.cjs` (static asset + local HTTP
  catch-all fixture), `NginxProxyCoreTest.kt` (JVM policy/config), mock API round-trip
  and full Node suite.
