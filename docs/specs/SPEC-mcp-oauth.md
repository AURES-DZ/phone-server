# SPEC — MCP OAuth 2.0/2.1 Authorization (PhoneServer)

**Status:** DESIGN ONLY — implementation scheduled **v1.3.1** (after the v1.3.0 R-wave ships)
**Requested:** 2027-01-01 · owner order **O-020 / REQ-20270101-012** (P1, owner_chat)
**Source:** owner-pasted directive, captured verbatim below (originally `/tmp/opencode/openchamber/c4efeb832898f167/pasted-context-1.txt`, 4654 B)
**Target:** PhoneServer MCP endpoint (`/mcp`) served by Dashboard (port 8800), public via Tailscale Funnel HTTPS (`https://phone-server-p.tail3d28bc.ts.net`).
**Constraint:** preserve the existing multi-account, limited-permission static Bearer-token model — no breaking changes.

---

## Owner directive (verbatim)

Task: Add OAuth 2.0 / 2.1 authorization support to PhoneServer's MCP endpoint so it works directly as a custom remote MCP connector in Gemini (https://gemini.google.com/customize/connectors) over our public HTTPS Tailscale Funnel URL, while preserving our existing multi-account limited-permission Bearer-token model.

Constraints & Security Goals:
1. Dual auth, no breaking changes:
   - Keep existing static per-account Bearer tokens working on /mcp for Tailscale/OpenCode clients.
   - Add OAuth 2.0 opaque access tokens (minimum 256-bit entropy, NOT JWTs, never embedding static MCP tokens).
   - Resolve every authenticated request (static or OAuth) to the exact same internal principal: (account_id, client_id?, granted_scopes).

2. Multi-account least-privilege mapping:
   - Let the owner create dedicated OAuth Clients per existing MCP account inside PhoneServer's local UI (generate client_id + client_secret, show secret once, store hashed).
   - Store an explicit exact-match allowlist for allowed_redirect_uris per client (no wildcards). Never hardcode a guessed redirect URI.
   - Compute effective permissions dynamically on EVERY request as:
     account_permissions INTERSECT client_max_scopes INTERSECT granted_scopes.
   - Filter tools/list to ONLY show tools permitted for that account/grant, AND enforce permission checks again on every tools/call. Return structured MCP error (isError: true) on denial without leaking secrets.
   - Editing permissions, disabling, or deleting an account must take effect immediately on the next request.
   - If Streamable HTTP sessions (mcp-session-id) are used, bind each session strictly to (account_id, client_id) and reject cross-account reuse.

3. Public OAuth discovery & endpoints (build ALL URLs from configured canonical PUBLIC_BASE_URL, e.g. https://phone-server-p.tail3d28bc.ts.net, never from local http://127.0.0.1 request scheme):
   - Unauthenticated /mcp returns 401 with:
     WWW-Authenticate: Bearer resource_metadata="<PUBLIC_BASE_URL>/.well-known/oauth-protected-resource"
   - GET /.well-known/oauth-protected-resource (and /.well-known/oauth-protected-resource/mcp):
     Return { resource: "<PUBLIC_BASE_URL>/mcp", authorization_servers: ["<PUBLIC_BASE_URL>"], scopes_supported: [...] }.
   - GET /.well-known/oauth-authorization-server (RFC 8414):
     Return issuer, authorization_endpoint, token_endpoint, response_types_supported: ["code"], grant_types_supported: ["authorization_code", "refresh_token"], code_challenge_methods_supported: ["S256"], token_endpoint_auth_methods_supported: ["client_secret_basic", "client_secret_post"].
   - GET/POST /authorize:
     * Validate client_id, exact redirect_uri, response_type=code, and PKCE S256 code_challenge (require PKCE S256).
     * Do NOT display account names or permissions before the phone owner authenticates.
     * Authenticate the owner via a short-lived one-time pairing code shown inside the PhoneServer app (2-5 min TTL, single-use, rate-limited) OR a dedicated salted/hashed owner password (never the MCP token).
     * Once authenticated, let the owner confirm the bound account (and optionally narrow scopes further), then issue a single-use short-lived authorization code (60-300s TTL, stored hashed) and redirect back preserving `state`.
   - POST /token:
     * Support both client_secret_basic and client_secret_post (constant-time comparisons).
     * Support authorization_code (verify code, client_id, redirect_uri, PKCE S256 code_verifier) and refresh_token (rotate on every use with reuse detection that revokes the entire token family).
     * Validate optional RFC 8707 `resource` parameter against canonical <PUBLIC_BASE_URL>/mcp.
     * Return Cache-Control: no-store and Pragma: no-cache.
   - Optional: POST /revoke for immediate token/family revocation, and keep any Dynamic Client Registration (POST /register) OFF by default behind an explicit temporary pairing toggle.

4. Android persistence, routing & observability:
   - Persist OAuth clients, hashed auth codes, hashed access/refresh tokens, and expiry timestamps in encrypted persistent local storage (Android Keystore-backed / Encrypted DB), NOT in memory only.
   - Expose ONLY /mcp, /.well-known/*, /authorize, and /token on the public Funnel path/listener. Keep admin UI, account management, pairing-code generation, and token creation strictly local/private.
   - Default Gemini's new OAuth connector to a read-only/low-privilege account (exclude high-risk Shizuku/ADB actions unless explicitly granted).
   - Maintain a local redacted audit log: timestamp, oauth_client_name, account_id, tool_name, result (allowed/denied).

---

## Implementation sketch (v1.3.1)

**Layering:** pure Kotlin core first (JVM-testable, no Android-framework imports), then dashboard HTTP routes, then encrypted persistence, then the local client-management UI. Same *Core.kt + JVM test pattern used across W1–W7.

1. **OAuth core (`McpOAuthCore.kt`, pure):** opaque access-token generation (≥256-bit, `SecureRandom`), SHA-256 hashing of client secrets / auth codes / access+refresh tokens, PKCE S256 challenge↔verifier, authorization-code issue+verify (single-use, 60–300 s TTL), refresh-token rotation with family reuse-detection (reuse ⇒ revoke whole family), scope intersection `account_permissions ∩ client_max_scopes ∩ granted_scopes`, constant-time comparisons. JVM unit test per branch.
2. **Discovery + auth routes (new `McpOAuthRoutes.kt`):** `401` + `WWW-Authenticate: Bearer resource_metadata=…` on unauthenticated `/mcp`; `/.well-known/oauth-protected-resource`; `/.well-known/oauth-authorization-server` (RFC 8414); `/authorize` (PKCE S256 required, owner pairing-code auth, account confirm, `state` preserved); `/token` (`authorization_code` + `refresh_token`, `client_secret_basic`/`client_secret_post`, RFC 8707 `resource` validation, `Cache-Control: no-store`). Every URL built from canonical `PUBLIC_BASE_URL`, never the local request scheme.
3. **Principal resolution:** every `/mcp` request (static Bearer or OAuth) resolves to `(account_id, client_id?, granted_scopes)`; `tools/list` filtered to permitted tools only; `tools/call` re-checks permissions and returns `isError:true` on denial without leaking secrets; Streamable-HTTP session bound to `(account_id, client_id)`, cross-account reuse rejected; permission/account edits effective on the next request.
4. **Persistence:** encrypted local store (Android Keystore / EncryptedDB) for OAuth clients (hashed secrets), hashed auth/access/refresh tokens and expiry timestamps. Never memory-only, never plaintext, never in the static-MCP-token vault.
5. **Local client UI (dashboard panel, private):** create an OAuth client per MCP account (client_id + secret shown once, stored hashed), exact-match `allowed_redirect_uris` allowlist (no wildcards), enable/disable, optional scope narrowing. Strictly local — never reachable on the Funnel path.
6. **Public surface:** expose ONLY `/mcp`, `/.well-known/*`, `/authorize`, `/token` on the Tailscale Funnel listener; admin UI, account management, pairing-code generation and token creation stay private. Default the Gemini connector to a read-only/low-privilege account (exclude Shizuku/ADB unless explicitly granted).
7. **Audit:** local redacted log — timestamp, oauth_client_name, account_id, tool_name, result (allowed/denied).

**Gates:** JVM core tests + Node dashboard route tests green → `node tools/preflight.mjs` 8/8 → `node tools/handoff.mjs` → `node tools/roadmap-count.mjs --check`; manual Gemini connector handshake against the Funnel URL; zero regression for existing static-Bearer (Tailscale/OpenCode) clients.

**Out of scope (v1.3.1):** Dynamic Client Registration (`POST /register`) stays OFF behind an explicit temporary pairing toggle; no JWTs; never embed the static MCP token in an OAuth token.

---

## Cross-references

- ROADMAP / V1.3-LEDGER cross-link: to be added when O-020 implementation starts (v1.3.1), per owner sequencing (release v1.3.0 first).
- Related: `docs/specs/SPEC-ai-resource-governor.md`, MCP endpoint (`Mcp.kt`, `/mcp`), vault `/root/.gapgs/vault/phone_mcp.json` (static Bearer token, masked `ps_78e62…`).