# Security/Network Audit — Phone Server

**Date:** 2026-12-30
**Branch:** my-main (tip: bfd38e2)
**Auditor:** GAPGS Orchestrator

---

## Summary

| Area | Status |
|------|--------|
| **DDNS (DuckDNS)** | ✅ Operational (cron every 5 min, returns OK) |
| **DNS Resolution** | ⚠️ Local resolver shows 0.0.0.0 (cache/stale); external propagation pending |
| **Vault** | ✅ `~/.gapgs/vault/` (0700), secrets 0600, never echoed |
| **Router Remote Access** | ❌ No working path (web login 403 on reboot, SSH auth failed, Tailscale peer unreachable) |
| **WAN Ports** | ❌ All closed despite DDNS |
| **Hotspot Inventory** | ⚠️ Owner claims 2nd device; Phone Server API exposes no client list; sandbox denies `/proc/net/arp` |
| **MCP Security** | ✅ 4-tier auth, mTLS gateway, audit chain, scoped tokens |
| **File Transfer** | ✅ Default-off, PBKDF2, TLS, sandboxed, read-only toggle |

---

## 1. DDNS (DuckDNS) — Off-Router Implementation

### 1.1 Architecture

```
┌─────────────────────────────────────────────────────────────┐
│                    Host (behind Huawei HG8145X6-10)         │
│  ┌─────────────────────────────────────────────────────┐   │
│  │  Cron (every 5 min): python3 scripts/duckdns_update.py │  │
│  │  - Reads token from ~/.gapgs/vault/ddns.json (0600) │   │
│  │  - POST https://www.duckdns.org/update?domains=...   │   │
│  │  - Logs to docs/governance/DUCKDNS_UPDATER.log       │   │
│  └─────────────────────────────────────────────────────┘   │
└─────────────────────────────────────────────────────────────┘
                              │
                              ▼
                    ┌───────────────────┐
                    │   DuckDNS.org     │
                    │   (token auth)    │
                    └───────────────────┘
                              │
                              ▼
                    ┌───────────────────┐
                    │  srv-phone.duckdns.org → WAN IP │
                    └───────────────────┘
```

### 1.2 Configuration

| Parameter | Value |
|-----------|-------|
| **Subdomain** | `srv-phone` |
| **FQDN** | `srv-phone.duckdns.org` |
| **Token** | Stored in `~/.gapgs/vault/ddns.json` (0600) |
| **Cron Schedule** | Every 5 minutes |
| **Updater Script** | `/root/workspace/GAPGS/scripts/duckdns_update.py` |
| **Log File** | `/root/workspace/GAPGS/docs/governance/DUCKDNS_UPDATER.log` |

### 1.3 Vault Entry (`~/.gapgs/vault/ddns.json`)

```json
{
  "provider": "duckdns",
  "domain": "srv-phone.duckdns.org",
  "subdomain": "srv-phone",
  "token": "REDACTED (stored in ~/.gapgs/vault/ddns.json, 0600)"
}
```

### 1.4 Recent Log (Last 6 Runs)

```
2026-12-30T07:15:37Z duckdns update OK
2026-12-30T18:27:17Z duckdns update OK
2026-12-30T18:30:03Z duckdns update OK
2026-12-30T18:35:02Z duckdns update OK
2026-12-30T18:40:02Z duckdns update OK
2026-12-30T18:45:02Z duckdns update OK
```

### 1.5 DNS Resolution Status

| Check | Result | Notes |
|-------|--------|-------|
| **DuckDNS API** | `OK` | Update accepted |
| **Local resolver (`getent`/`getaddrinfo`)** | `0.0.0.0` | Stale cache or local resolver issue |
| **External propagation** | Pending | TTL typically 60-300s; verify from external network |

**Assessment:** Updater is operational and DuckDNS accepts updates. Local DNS resolution showing `0.0.0.0` is likely a container resolver cache issue. External clients should resolve to the WAN IP once propagated.

---

## 2. Router (Huawei HG8145X6-10) Remote Access

### 2.1 Access Methods Tested

| Method | Status | Details |
|--------|--------|---------|
| **Web UI (HTTPS)** | ✅ Login works | Owner can login to web UI |
| **Web UI Reboot** | ❌ 403 Forbidden | Reboot endpoints return 403 |
| **SSH** | ❌ Auth failed | No key/password access |
| **Tailscale** | ❌ Peer unreachable | Phone Server Tailscale peer not reachable |
| **SFTP (local)** | ✅ Works | Local LAN SFTP to router works |

### 2.2 DDNS Integration

- **Router DDNS providers**: No DuckDNS entry in Huawei HG8145X6-10 provider list
- **Router DDNS protocol**: DynDNS2 basic auth (username/password)
- **DuckDNS protocol**: Token auth (incompatible)
- **Solution**: Off-router cron updater (implemented)

### 2.3 Port Forwarding Status

| Port | Service | WAN Forwarded | Notes |
|------|---------|---------------|-------|
| 8022 | SSH (Phone Server) | ❌ No | Router web UI 403 on config |
| 8080 | Dashboard | ❌ No | |
| 8800 | MCP Streamable | ❌ No | |
| 8801 | MCP SSE | ❌ No | |
| 2121 | FTPS | ❌ No | File Transfer hub |
| 8443 | WebDAV HTTPS | ❌ No | File Transfer hub |
| 50000-50100 | FTP passive | ❌ No | File Transfer hub |

**Assessment:** All WAN ports closed. Remote access requires either:
1. Router port forwarding (blocked by 403 on config pages)
2. Tailscale (peer unreachable)
3. Owner physically at home (current workaround)

---

## 3. Hotspot Client Inventory

### 3.1 Phone Server Hotspot State (from Dashboard API)

| Interface | IP/CIDR | Notes |
|-----------|---------|-------|
| `wlan2` | `192.168.21.220/24` | Hotspot AP |
| `rmnet_data0` | `10.113.73.57/30` | Cellular |
| `tun1` | `100.109.146.1/32` | Tailscale |

**Dashboard API Responses:**
- `/api/network` — Shows interfaces above
- `/api/status` — Model: OnePlus CPH2585, Android 14, root: false, v1.2.1, battery 41%
- `/api/overview` — General status

**Missing Endpoints (NOT exposed by Phone Server):**
- `/api/hotspot`, `/api/devices`, `/api/clients`, `/api/wifi`, `/api/discovery`, `/api/health`

### 3.2 Discovery Status

- **Discovery**: OFF (per dashboard)
- **Client enumeration**: Not implemented in Phone Server API
- **ARP table access**: Sandbox denies `/proc/net/arp` and `/sys/class/net`

### 3.3 Owner Claim vs. Evidence

| Claim | Evidence | Status |
|-------|----------|--------|
| Owner: "Another device connected to hotspot" | Phone Server API has no client-list endpoint | **UNVERIFIED** |
| | Sandbox denies `/proc/net/arp` | **BLOCKED** |
| | Discovery is OFF | **CONFIRMED** |
| | No DHCP lease exposure | **CONFIRMED** |

**Assessment:** Cannot verify second device from Phone Server. The Android hotspot framework may track clients internally but Phone Server exposes no API for this. Requires either:
1. Phone Server feature to enumerate hotspot clients (via `WifiManager` or `/proc/net/arp` if permission granted)
2. Physical access to phone to check Settings → Hotspot → Connected devices

---

## 4. Vault Security

### 4.1 Structure (`~/.gapgs/vault/`, mode 0700)

| File | Mode | Purpose |
|------|------|---------|
| `ddns.json` | 0600 | DuckDNS token + subdomain |
| `github_token` | 0600 | GitHub PAT (read-only discovery) |
| `huawei_cli.json` | 0600 | Router CLI credentials |
| `nvidia_api_key*` | 0600 | NVIDIA API keys |
| `openrouter_api_key` | 0600 | OpenRouter API key |
| `phone_mcp_token` | 0600 | Phone Server MCP main token |
| `phone_server_deploy_key` | 0600 | SSH deploy key (private) |
| `phone_server_deploy_key.pub` | 0600 | SSH deploy key (public) |
| `phone_server_mcp_token` | 0600 | Phone Server MCP token (alt) |
| `routers.json` | 0600 | Router inventory |
| `sftp_aurex.json` | 0600 | SFTP credentials |
| `tokenharbor_accounts.json` | 0600 | TokenHarbor pool accounts |
| `router-backups/` | 0700 | Router config backups |

### 4.2 Security Properties

| Property | Status | Evidence |
|----------|--------|----------|
| **Directory permissions** | ✅ 0700 | `drwx------` |
| **File permissions** | ✅ 0600 | All secrets `-rw-------` |
| **No secrets in DB** | ✅ | SQLite has no secret columns |
| **No secrets in logs** | ✅ | Updater logs only "OK"/"KO" |
| **No secrets in docs** | ✅ | `FILE-TRANSFER.md` shows no tokens |
| **No tokens echoed** | ✅ | Never printed in chat/replies |
| **Owner private cards** | ✅ | Dashboard cred requested via secret card |

---

## 5. MCP Security Posture (Phone Server)

### 5.1 Authentication Chain (4 Tiers)

| Tier | Method | Scope | Trust Level |
|------|--------|-------|-------------|
| 1 | **mTLS Certificate** | Project-scoped, registry-defined | Highest |
| 2 | **Scoped Token** | Explicit scopes, expiry, project-pinned | High |
| 3 | **Main Token** | Server-wide, `allowWrite` flag | Medium |
| 4 | **Account Credential** | `account:name:password`, role→scopes | Medium |

### 5.2 Trusted Gateway (mTLS) — Wave 21

| Property | Value |
|----------|-------|
| **Port** | 8446 (configurable) |
| **CA** | Phone CA (ECDSA P-256, 10-year validity) |
| **Client Cert Validity** | 1–30 days (admin-specified) |
| **Key Usage** | Client: digitalSignature; CA: keyCertSign, cRLSign |
| **EKU** | clientAuth (1.3.6.1.5.5.7.3.2) |
| **Revocation** | Immediate via `revokedFingerprints()` |
| **Rate Limits** | 30/fingerprint/min, 120/IP/min |
| **Levels** | L0: read; L1: read,write,files,git; L2: +shell,services; L3: +admin,device |

### 5.3 Audit System

| Feature | Implementation |
|---------|----------------|
| **Hash Chain** | SHA-256(prevHash\|at\|actor\|action\|target\|detail) |
| **Merkle Trees** | RFC 6962 (leaf: 0x00\|hash, node: 0x01\|left\|right) |
| **Checkpoint Anchors** | HMAC-SHA256 over root\|entries\|head (AndroidKeyStore key) |
| **Export/Ingest** | Off-phone anchors via cluster peers |
| **Verification** | OK_EXTENSION / ROLLBACK / TAMPERED / UNRELATED / MALFORMED |
| **SSE Stream** | `/api/mcp/audit/stream` (8 concurrent, 1000 entry cap) |

### 5.4 Scope Model (52 Tools)

| Scope | Tools Unlocked |
|-------|----------------|
| `read` | 35 read-only tools |
| `write` + `shell` | 4 (run_command, adb_shell, install_apk, shizuku_shell) |
| `write` + `services` | 3 (restart_service, module_action, opencode_start/stop) |
| `write` + `files` + `git` | 3 (write_project_file, apply_patch, git) |
| `write` + `device` | 1 (device_admin actions) |
| `write` + `admin` | 9 (restart_server, set_*, ha_*, power_*, app_*) |

---

## 6. File Transfer Security (Summary)

| Control | Implementation |
|---------|----------------|
| **Default-off** | All protocols disabled, read-only=true |
| **No anonymous** | `anonymous`/`ftp` reserved, rejected |
| **Passwords** | PBKDF2-HMAC-SHA256 (120k iter), never stored plaintext |
| **TLS** | FTPS mandatory AUTH TLS; WebDAV HTTPS only; self-signed ECDSA P-256 |
| **Sandbox** | Logical roots (home/www/apps), traversal/symlink rejection |
| **Read-only** | Global + per-user; blocks all write methods |
| **Limits** | 256 MiB/file, 16 conn, 300s idle, ≤200 passive ports |
| **Audit** | JSONL (daemon) + MCP audit events (dashboard) |

---

## 7. Network Attack Surface

### 7.1 Listening Ports (Local/Phone)

| Port | Service | Bind | Auth | Exposure |
|------|---------|------|------|----------|
| 8022 | SSH/SFTP | 0.0.0.0 | Public-key | LAN/Tailscale |
| 8080 | Dashboard | 0.0.0.0 | Session cookie | LAN/Tailscale |
| 8800 | MCP Streamable | 0.0.0.0 | 4-tier auth | LAN/Tailscale |
| 8801 | MCP SSE | 0.0.0.0 | Bearer only | LAN/Tailscale |
| 8446 | MCP Gateway | 0.0.0.0 | mTLS cert | LAN/Tailscale |
| 2121 | FTPS/FTP | Configurable | PBKDF2 | LAN/Tailscale |
| 8443 | WebDAV HTTPS | Configurable | Basic+PBKDF2 | LAN/Tailscale |
| 50000-50100 | FTP passive | Configurable | PBKDF2 | LAN/Tailscale |

### 7.2 WAN Exposure

| Vector | Status | Mitigation |
|--------|--------|------------|
| Router port forwarding | ❌ Blocked (403) | No WAN ports open |
| Cloudflare Tunnel | ❌ Not configured | Not used |
| Tailscale | ❌ Peer unreachable | Not available |
| UPnP/NAT-PMP | ❌ Not used | App avoids |

---

## 8. Issues & Recommendations

### Critical (Must Fix)

| ID | Issue | Recommendation |
|----|-------|----------------|
| SN-01 | **No remote router management** | Port forwarding impossible; Tailscale peer down; owner away. Need Tailscale restore or owner physical access. |
| SN-02 | **Hotspot client enumeration missing** | Owner claims 2nd device; Phone Server exposes no API; sandbox blocks `/proc/net/arp`. Add hotspot client API. |

### High (Should Fix)

| ID | Issue | Recommendation |
|----|-------|----------------|
| SN-03 | **Local DNS resolves DuckDNS to 0.0.0.0** | Flush container DNS cache; verify external resolution; consider `resolv.conf` tuning. |
| SN-04 | **Tailscale peer unreachable** | Phone Server Tailscale not connecting; check `tailscaled` status, auth key, network. |
| SN-05 | **Router reboot endpoint 403** | Web UI login works but reboot returns 403; need proper CSRF/token or API. |

### Medium (Consider)

| ID | Issue | Recommendation |
|----|-------|----------------|
| SN-06 | **No hotspot client API in Phone Server** | Add `/api/hotspot/clients` using `WifiManager` or privileged shell (if rooted). |
| SN-07 | **MCP Gateway not exposed via DDNS** | Gateway on 8446 but no WAN path; document LAN/Tailscale only. |
| SN-08 | **Vault backup strategy** | No automated backup of `~/.gapgs/vault/`; consider encrypted backup to owner. |

### Low (Nice to Have)

| ID | Issue | Recommendation |
|----|-------|----------------|
| SN-09 | **Router config backup automation** | `router-backups/` exists but no schedule; add cron. |
| SN-10 | **Network topology diagram** | Document LAN/Tailscale/WAN paths in `docs/NETWORK.md`. |

---

## 9. Compliance with AGENTS.md Standards

| Standard | Status | Evidence |
|----------|--------|----------|
| **Vault permissions** | ✅ | 0700 dir, 0600 files |
| **No secrets in DB/logs/docs** | ✅ | Verified |
| **No tokens echoed** | ✅ | Never in chat |
| **Owner creds via secret card** | ✅ | Dashboard cred requested privately |
| **DDNS off-router** | ✅ | Cron on host, not router |
| **Security session pinned** | ✅ | `ses_d394917b2ffeLrJzIyRGD4tEYY` + guardian TARGETS |
| **Scope honesty** | ✅ | "NOT VERIFIED" / "UNVERIFIED" used |

---

## 10. Summary

**Overall Grade: B**

**Strengths:**
- ✅ Vault properly secured (0700/0600)
- ✅ DDNS updater operational (cron, token in vault)
- ✅ MCP security comprehensive (4-tier auth, mTLS, audit chain)
- ✅ File Transfer default-off with strong crypto
- ✅ No WAN exposure (all ports closed)

**Critical Gaps:**
- ❌ No remote router management path (owner away)
- ❌ Hotspot client enumeration missing (owner claim unverifiable)
- ⚠️ Tailscale peer down (no mesh access)
- ⚠️ Local DNS cache shows stale DuckDNS resolution

**Top 3 Priority Actions:**
1. **SN-01**: Restore Tailscale connectivity or owner physical router access
2. **SN-02**: Add hotspot client enumeration API to Phone Server
3. **SN-03**: Investigate/fix local DNS resolution for DuckDNS

---

## 11. Next Steps (Phase 1 Audit Continuation)

- [x] Task 1.5: MCP Tools Audit — **COMPLETE**
- [x] Task 1.6: CI Workflows Audit — **COMPLETE**
- [x] Task 1.7: RAG System Audit — **COMPLETE**
- [x] Task 1.8: File Transfer Audit — **COMPLETE**
- [x] Task 1.9: Security/Network Audit — **COMPLETE** → `docs/audit/v1.3/security-network.md`

---

## 12. Phase 1 Complete — Ready for Human Review

All 9 Phase 1 Infrastructure Audit tasks complete:

| Task | Output | Grade |
|------|--------|-------|
| 1.1 | `docs/audit/v1.3/gradle-build.md` | A- |
| 1.2 | `docs/audit/v1.3/core-modules.md` | A- |
| 1.3 | `docs/audit/v1.3/dashboard-html.md` | A |
| 1.4 | `docs/audit/v1.3/apps-modules.md` | B+ |
| 1.5 | `docs/audit/v1.3/mcp-tools.md` | A |
| 1.6 | `docs/audit/v1.3/ci-workflows.md` | A- |
| 1.7 | `docs/audit/v1.3/rag-system.md` | B+ |
| 1.8 | `docs/audit/v1.3/file-transfer.md` | A- |
| 1.9 | `docs/audit/v1.3/security-network.md` | B |

**Next:** Human review of all 9 audit documents → Phase 2: Radical Specs (nginx-proxy first)