# Research Cycle 43 - 2026-12-17T21:30:00
Project: phone-server

## Rapid Scan (Networking/Transport/Protocol focus - deeper)
- HTTP/3 QUIC (Caddy, msquic, ngtcp2, 0-RTT, Datagrams, H3)
- TLS 1.3 0-RTT (Anti-replay, PSK, Early Data, BoringSSL, ECH)
- DoQ (DNS over QUIC, AdGuard 0.108, Privacy, Latency, ECH)
- gRPC-Web/Connect (Browser gRPC, Unary/Streaming, Protobuf, Connect)
- WebTransport (Bidirectional, Datagrams, Streams, HTTP/3, Pools)
- WebRTC Insertable Streams (E2E Encryption, Processing, WHIP/WHEP)
- QUIC Multipath (Migration, Redundancy, 5G/WiFi Handover, MP-QUIC)
- Masque (HTTP Proxy over QUIC, IP Proxy, UDP Proxy, Connect-UDP)

## Discovered Features
1. **HTTP/3 QUIC** - Multiplexed, 0-RTT, connection migration, datagrams, H3
2. **TLS 1.3 0-RTT** - Resume with early data, anti-replay, PSK, ECH
3. **DoQ** - DNS over QUIC, privacy, lower latency than DoH/DoT, ECH
4. **gRPC-Web/Connect** - gRPC in browsers, unary/streaming, protobuf, Connect
5. **WebTransport** - Bidirectional streams/datagrams over HTTP/3, pools
6. **WebRTC Insertable** - E2E encryption in browser, WHIP/WHEP ingest
7. **QUIC Multipath** - Simultaneous paths, seamless handover, MP-QUIC
8. **Masque** - HTTP/QUIC proxy, IP/UDP proxy, censorship resistance

## Assessment
| Feature | What it Solves | Integration Cost | Risk | Decision |
|---------|---------------|------------------|------|----------|
| HTTP/3 QUIC | Modern transport, migration | Low (Caddy) | None | ADOPT - Caddy config |
| TLS 1.3 0-RTT | Faster resumption | Low (config) | Low | ADOPT - with anti-replay |
| DoQ | Private DNS, low latency | Low (AdGuard) | None | ADOPT - v0.108+ |
| gRPC-Web/Connect | Browser RPC | Medium (proxy) | Low | ADOPT - for dashboard API |
| WebTransport | Real-time bidirectional | Medium (browser) | Medium | DEFER - 1.2 |
| WebRTC Insertable | E2E media encryption | High (complex) | High | ARCHIVED - not needed |
| QUIC Multipath | 5G/WiFi handover | High (kernel) | Medium | DEFER - 1.2 |
| Masque | Censorship-resistant proxy | Medium (server) | Low | ADOPT - for restricted nets |

## Adopted (5): HTTP/3 QUIC, TLS 1.3 0-RTT, DoQ, gRPC-Web/Connect, Masque
## Deferred (2): WebTransport (1.2), QUIC Multipath (1.2)
## Archived (1): WebRTC Insertable (not needed)

## Specs for Implementation
- HTTP/3 QUIC Caddy: specs/http3-quic-caddy.md
- TLS 1.3 0-RTT: specs/tls13-0rtt.md
- DoQ AdGuard: specs/doq-adguard.md
- gRPC-Web Connect: specs/grpc-web-connect.md
- Masque proxy: specs/masque-proxy.md
