# Phone Server 1.1 Implementation Plan

## Current State Summary

**COMPLETED:**
- HA core logic (analyze/recommend endpoints, lease/quorum/fencing/witness)
- Service naming (DNS via AdGuard)
- CredentialVault with biometric auth (AES-GCM + Keystore)
- Direct Share 2.0 UI skeleton (3-step wizard, QR, invite code, fallback) and API endpoints
- Java runtime detection (gradle/maven)
- Auto-update via Shizuku
- Phone background persistence (alarm + JobScheduler)
- MA icon + "Phone Server" branding
- i18n keys for EN/AR/PT-BR
- Navigation structure: 7 groups - very close to target
- Design system tokens and 13 themes

**PARTIAL:**
- HA membership/failure detection: terms/liveness/fencing wired; suspect/draining/maintenance display and RTT to do
- HA ownership: per-app term/lease, fencing, quorum, witness mode wired; data copy before handover to come
- Hot migration: Move action + lease handover wired; live pre-sync, delta, quiesce/verify, rollback window to do
- HA UI: cluster page shows failover mode, majority, per-app term; member health detail, RPO/RTO, Sync/Migrate/Failover buttons, guided stepper to do

**NOT STARTED:**
1. Direct Share 2.0 integration & real transfer
2. Phone Control Center
3. HA replication engine
4. Stable HA endpoint
5. Navigation rebuild (command palette, breadcrumbs, pinned/recent, mobile bottom bar)
6. Design system (density, interaction states, 6 professional themes)
7. AI/MCP control
8. Dock 2.0
9. Unified guides
10. Arabic for web guides

---

## Prioritized Task Breakdown

### Phase 0: Security Hardening (Critical — Must Complete First)

| Task ID | Title | Description | Dependencies | Complexity | Files |
|---------|-------|-------------|--------------|------------|-------|
| SEC-1 | Harden pairing authentication | Replace 6-char code with device fingerprint + user approval; add rate limiting (5 attempts/15min), exponential backoff, code TTL (5 min), audit log | - | L | PairingApi.kt, dashboard.html, pairing.js |
| SEC-2 | Secure AI model downloads | Allowlist approved model sources (Hugging Face, llama.cpp releases); block arbitrary URLs; verify cosign/slsa signatures; scan GGUF for malware | - | L | AiModels.kt, AiProviders.kt, dashboard.html |
| SEC-3 | Rotate & secure all API keys | Rotate exposed keys (PS-5685..., NVIDIA, Gemini); store in CredentialVault with StrongBox/TEE; per-request token scoping; audit log | - | M | CredentialVault.kt, AiProviders.kt, dashboard.html |
| SEC-4 | Bind llama.cpp to Unix socket | Move port 8091 from localhost TCP to abstract Unix socket; enforce SELinux/AppArmor profile | - | M | AiRuntime.kt, llama.cpp config |
| SEC-5 | Rate limiting on all auth endpoints | Implement token bucket (10 req/s burst, 2 req/s sustained) on /api/ai/*, /api/modules/*, /api/cluster/*, /api/pair; per-IP + per-pairing-code | - | M | RateLimiter.kt, all *Api.kt |
| SEC-6 | Implement Direct Share SHA-256 verification | Verify chunk hashes on receive, final file hash on complete (DS-3); reject mismatched chunks | DS-1 | M | shares.js, SharesApi.kt |
| SEC-7 | Enforce StrongBox/TEE for CredentialVault | Require hardware-backed keystore (StrongBox/TEE) for all keys; fallback deny if unavailable | - | M | CredentialVault.kt, ShizukuBridge.kt |
| SEC-8 | Sign & verify Shizuku auto-updates | Cosign/signature verification for all APK/module updates via Shizuku; reject unsigned | - | L | ShizukuBridge.kt, ModuleManager.kt |
| SEC-9 | Split-horizon DNS for Tailscale | Internal names (phone-server-p.tail3d28bc.ts.net) only resolve on tailnet; public DNS returns NXDOMAIN | - | M | ServiceNames.kt, AdGuardHome config |
| SEC-10 | Supply-chain verification for GGUF models | Require cosign/slsa provenance for all downloaded models; implement SBOM generation | SEC-2 | L | AiModels.kt, build.gradle.kts |

### Phase 1: Navigation & Design System Foundation (Critical Path)

| Task ID | Title | Description | Dependencies | Complexity | Files |
|---------|-------|-------------|--------------|------------|-------|
| NAV-1 | Integrate Direct Share into dashboard | Move from external `/share/` to internal `#shares` view; add to Data group nav | - | M | dashboard.html, shares.html, shares.js |
| NAV-2 | Terminal & SSH as tabs | Combine into one page with sub-tabs | - | S | dashboard.html |
| NAV-3 | Command Palette (Ctrl+K) | Implement searchable command palette for pages, modules, actions | - | M | dashboard.html, new command-palette.js |
| NAV-4 | Breadcrumbs | Add breadcrumb navigation to all pages | NAV-3 | S | dashboard.html |
| NAV-5 | Pinned/Recent pages in rail | User-draggable pinned pages, auto-track recent | NAV-3 | M | dashboard.html |
| NAV-6 | Mobile bottom bar + drawer | Bottom bar (Home, Apps, Data, Devices, More) with drawer for all | - | M | dashboard.html |
| NAV-7 | Deep link redirects | Map old `#hash` routes to new structure | - | S | dashboard.html |

### Phase 2: Direct Share 2.0 Real Implementation

| Task ID | Title | Description | Dependencies | Complexity | Files |
|---------|-------|-------------|--------------|------------|-------|
| DS-1 | Real WebRTC chunk transfer | Implement actual chunk sending over data channel with framing | NAV-1 | L | shares.js, SharesApi.kt |
| DS-2 | Resume capability | IndexedDB (browser) + temp file (phone) for partial state | DS-1 | L | shares.js, SharesApi.kt |
| DS-3 | SHA-256 verification | Verify chunk hashes on receive, file hash on complete | DS-1 | M | shares.js |
| DS-4 | Fallback download endpoint | GET /api/shares/download/{roomId}/{token} | DS-1 | M | SharesApi.kt |
| DS-5 | Rate limits & room TTL | Enforce 2GB/file, 10GB/room, 4 rooms, 10min TTL | - | M | SharesApi.kt |

### Phase 3: Phone Control Center

| Task ID | Title | Description | Dependencies | Complexity | Files |
|---------|-------|-------------|--------------|------------|-------|
| PC-1 | Apps management | List, search, filter; Open, Stop, Clear cache, Disable/Enable, Permissions, Notifications, Battery, Storage, Uninstall, App info | - | XL | PhoneControl.kt, dashboard.html, Power.kt |
| PC-2 | Permissions center | Usage access, notification access, Shizuku, Device Admin/Owner, camera/mic, overlay, exact alarm, battery exemption | PC-1 | L | PhoneControl.kt, ShizukuBridge.kt |
| PC-3 | Device settings | Wi-Fi, mobile data, Bluetooth, hotspot, airplane, location, brightness, rotation, volume, DND, timeout, lock, screenshot | - | L | PhoneControl.kt, Power.kt |
| PC-4 | Automation | Rules, triggers, actions (Tasker-like) | PC-1, PC-2, PC-3 | XL | PhoneControl.kt |

### Phase 4: HA Replication & Migration

| Task ID | Title | Description | Dependencies | Complexity | Files |
|---------|-------|-------------|--------------|------------|-------|
| HA-1 | Chunk store & manifest | Content-addressed chunk store, per-app manifest | - | XL | HaReplication.kt, apps.json |
| HA-2 | Delta sync | Resumable full snapshot → delta sync on interval | HA-1 | XL | HaReplication.kt |
| HA-3 | Quiesce/verify hooks | Pre-sync quiesce, post-sync verify per app | HA-2 | L | HaReplication.kt, apps.json |
| HA-4 | Retention & pinning | Configurable retention, manual pinning | HA-2 | M | HaReplication.kt |
| HA-5 | Battery-aware scheduling | Schedule sync based on power profile | HA-2 | M | HaReplication.kt, ServerPower.kt |
| HA-6 | Encryption & mTLS | Encryption at rest, mutual TLS in transit | HA-1 | L | HaReplication.kt, Cluster.kt |
| HA-7 | Live pre-sync & final delta | Pre-sync while running, final delta on stop | HA-2, HA-3 | XL | HaReplication.kt |
| HA-8 | Migration policies | Stateless, config+data, database snapshot, media path, manual | HA-7 | L | HaReplication.kt, apps.json |
| HA-9 | Rollback window & RTO/RPO | Measured rollback, RTO/RPO tracking | HA-7 | M | HaReplication.kt |

### Phase 5: Stable HA Endpoint

| Task ID | Title | Description | Dependencies | Complexity | Files |
|---------|-------|-------------|--------------|------------|-------|
| HA-10 | AdGuard/mDNS advertisement | Advertise current owner | - | M | ServiceNames.kt, Cluster.kt |
| HA-11 | DNS/reverse proxy update | Update DNS with lease, short TTL | HA-10 | M | ServiceNames.kt |
| HA-12 | Redirect hint & reconnect | Dashboard reconnect action | HA-11 | M | dashboard.html, Ha.kt |

### Phase 6: AI/MCP Control

| Task ID | Title | Description | Dependencies | Complexity | Files |
|---------|-------|-------------|--------------|------------|-------|
| AI-1 | Provider presets | OpenAI, Gemini, OpenRouter, OmniRoute, OpenAI-compat | - | L | AiProviders.kt, dashboard.html |
| AI-2 | Model discovery & health | Auto-discover models, health checks | AI-1 | M | AiProviders.kt |
| AI-3 | Routing chain | Ordered routing with per-task overrides | AI-1 | L | AiRouting.kt |
| AI-4 | Usage/cost/latency view | Dashboard for AI usage metrics | AI-1 | M | dashboard.html, AiProviders.kt |
| AI-5 | Model download manager | Download GGUF models, manage storage | - | L | AiModels.kt |
| AI-6 | MCP permission matrix | Tool permissions, test console, per-client limits | - | L | McpCore.kt, dashboard.html |

### Phase 7: Dock 2.0

| Task ID | Title | Description | Dependencies | Complexity | Files |
|---------|-------|-------------|--------------|------------|-------|
| DK-1 | Tile library | Weather, CPU/RAM/storage, updates, HA owner, cameras, now playing, quick actions | - | M | DockFaces.kt, dashboard.html |
| DK-2 | Layouts & drag reorder | 1×1/2×2/3×3 with drag reorder, live preview | DK-1 | M | DockFaces.kt, dashboard.html |
| DK-3 | Burn-in shift & dim schedule | OLED pixel shift, dim schedule | - | S | DockFaces.kt |
| DK-4 | Face/proximity wake | Wake on face detection/proximity | - | M | DockFaces.kt |
| DK-5 | RTL support | Full RTL for dock | - | S | DockFaces.kt |

### Phase 8: Unified Guides & Onboarding

| Task ID | Title | Description | Dependencies | Complexity | Files |
|---------|-------|-------------|--------------|------------|-------|
| GU-1 | Guide schema & renderer | Single schema for all guides, progress tracking | - | M | guides.js, dashboard.html |
| GU-2 | In-dashboard guides | Step-by-step for all major features | GU-1 | L | guides.js, dashboard.html |
| GU-3 | Onboarding flow | First-run setup wizard | GU-1 | M | onboarding.js, dashboard.html |

### Phase 9: Arabic Localization

| Task ID | Title | Description | Dependencies | Complexity | Files |
|---------|-------|-------------|--------------|------------|-------|
| AR-1 | Web guides in Arabic | Translate all dashboard guides to Arabic | GU-2 | M | dashboard-i18n.js, guides |
| AR-2 | RTL verification | Verify all pages work RTL | AR-1 | M | dashboard.html, CSS |

---

## Critical Path

```
SEC-1 → SEC-2 → SEC-3 → SEC-4 → SEC-5 → SEC-6 → SEC-7 → SEC-8 → SEC-9 → SEC-10
    ↓
NAV-1 → NAV-2 → NAV-3 → NAV-4 → NAV-5 → NAV-6 → NAV-7
                                    ↓
                              DS-1 → DS-2 → DS-3 → DS-4 → DS-5
                                    ↓
                              PC-1 → PC-2 → PC-3 → PC-4
                                    ↓
                              HA-1 → HA-2 → HA-3 → HA-4 → HA-5 → HA-6
                                                      ↓
                                                    HA-7 → HA-8 → HA-9
                                                      ↓
                                                    HA-10 → HA-11 → HA-12
                                                      ↓
                              AI-1 → AI-2 → AI-3 → AI-4 → AI-5 → AI-6
                                                      ↓
                                                    DK-1 → DK-2 → DK-3 → DK-4 → DK-5
                                                      ↓
                                                    GU-1 → GU-2 → GU-3
                                                      ↓
                                                    AR-1 → AR-2
```

**Phase 0 (SEC-1 through SEC-10) blocks ALL subsequent phases.** No feature work proceeds until security hardening is complete.

---

## Next Immediate Actions

### Phase 0 — Security Hardening (DO FIRST)

1. **SEC-1**: Harden pairing authentication (device fingerprint + approval, rate limiting, TTL, audit log)
2. **SEC-2**: Secure AI model downloads (allowlist sources, block arbitrary URLs, cosign verification)
3. **SEC-3**: Rotate & secure all API keys (PS-5685..., NVIDIA, Gemini → CredentialVault + StrongBox)
4. **SEC-4**: Bind llama.cpp to Unix socket (remove localhost:8091 TCP exposure)
5. **SEC-5**: Rate limiting on all auth endpoints (token bucket, per-IP + per-code)
6. **SEC-6**: Direct Share SHA-256 verification (chunk + final file hash)
7. **SEC-7**: Enforce StrongBox/TEE for CredentialVault
8. **SEC-8**: Sign & verify Shizuku auto-updates (cosign)
9. **SEC-9**: Split-horizon DNS for Tailscale (internal names only on tailnet)
10. **SEC-10**: Supply-chain verification for GGUF models (cosign/slsa, SBOM)

---

### Phase 1+ (Only After Phase 0 Complete)

1. **NAV-1**: Integrate Direct Share into dashboard
2. **NAV-2**: Terminal & SSH as tabs
3. **NAV-3**: Command Palette (Ctrl+K)
4. **DS-1**: Real WebRTC chunk transfer

**Start with SEC-1.** No feature work proceeds until all SEC-1 through SEC-10 are complete.
