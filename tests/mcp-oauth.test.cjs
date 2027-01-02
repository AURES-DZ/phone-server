'use strict';
// O-020 / REQ-20270101-012: MCP OAuth 2.0/2.1 on the /mcp endpoint.
// Pins the pure OAuth core, the discovery/token/authorize routes, the principal wiring in Mcp,
// and the Dashboard routing. Kotlin itself is compiled+tested by the Gradle JVM job in CI.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');

test('mcp oauth: pure core has tokens, PKCE S256, codes, refresh rotation, scope intersection', () => {
  const core = read('app/src/main/java/dev/phoneserver/McpOAuthCore.kt');
  assert.ok(!/import android\./.test(core), 'OAuth core stays Android-free (JVM-testable)');
  for (const fn of ['fun newOpaqueToken', 'fun tokenHash', 'fun pkceChallenge', 'fun verifyAuthCode',
    'fun rotateRefresh', 'fun intersectScopes', 'fun normalizeScopes', 'fun validateResource',
    'fun secretMatches', 'fun redirectUriAllowed', 'fun consumePairingCode',
    'fun oAuthClientsFromJson', 'fun oAuthCodesFromJson', 'fun oAuthTokensFromJson',
    'fun oAuthPairingCodesFromJson'])
    assert.ok(core.includes(fn), `core function ${fn}`);
  for (const cls of ['data class OAuthClient', 'data class OAuthCode', 'data class OAuthToken',
    'data class OAuthPairingCode'])
    assert.ok(core.includes(cls), `core data class ${cls}`);
  // 256-bit opaque tokens, never JWTs, PKCE S256 mandatory.
  assert.match(core, /256 bits? of entropy|ByteArray\(32\)/);
  assert.match(core, /S256/);
  assert.match(core, /pkceChallenge\(verifier\) == it\.codeChallenge/, 'verifier bound to stored challenge');
  // Refresh rotation revokes the whole family on reuse.
  assert.match(core, /familyId/);
  assert.match(core, /revoked.*family|family.*revoked/, 'family revocation on reuse');
});

test('mcp oauth: clients store hashed secrets, exact-match redirect URIs, max scopes', () => {
  const core = read('app/src/main/java/dev/phoneserver/McpOAuthCore.kt');
  assert.match(core, /tokenHash\(secret\)/);
  assert.match(core, /redirectUris/);
  assert.match(core, /maxScopes/);
  assert.match(core, /sha256:/);
  assert.match(core, /redirectUri in client.redirectUris/, 'exact-match allowlist, no wildcards');
});

test('mcp oauth: routes expose discovery, authorize and token endpoints', () => {
  const routes = read('app/src/main/java/dev/phoneserver/McpOAuthRoutes.kt');
  for (const ep of ['/.well-known/oauth-protected-resource', '/.well-known/oauth-authorization-server',
    '/authorize', '/token'])
    assert.ok(routes.includes(ep), `endpoint ${ep}`);
  assert.match(routes, /authorization_servers/);
  assert.match(routes, /resource/);
  assert.match(routes, /scopes_supported/);
  assert.match(routes, /grant_types_supported/);
  assert.match(routes, /code_challenge_methods_supported/);
  assert.match(routes, /client_secret_basic/);
  assert.match(routes, /client_secret_post/);
  assert.match(routes, /refresh_token/);
  assert.match(routes, /authorization_code/);
  assert.match(routes, /Cache-Control[\s\S]*no-store|no-store[\s\S]*Cache-Control/, 'token responses are no-store');
});

test('mcp oauth: Mcp wires resource_metadata 401, OAuth principal and SSE session binding', () => {
  const mcp = read('app/src/main/java/dev/phoneserver/Mcp.kt');
  assert.match(mcp, /resource_metadata=\\"/, '401 advertises protected-resource metadata');
  assert.match(mcp, /publicBaseUrl/);
  assert.match(mcp, /McpOAuthCore\.accessTokenFor/, 'OAuth bearer resolves to a principal');
  assert.match(mcp, /oauthToken.*clientId|clientId.*oauthToken/, 'client id carried on OAuth principal');
  assert.match(mcp, /bearerPrincipal/, 'principal resolution for session binding');
  assert.match(mcp, /Session\(token, accountId, clientId\)/, 'session carries account + client');
  assert.match(mcp, /bearerPrincipal\(session\.token\) == Pair\(session\.accountId, session\.clientId\)/,
    'stream ends when the bound principal stops authorizing');
  assert.match(mcp, /bearerPrincipal\(given\) != Pair\(s\.accountId, s\.clientId\)/,
    'cross-account / cross-client session reuse rejected');
});

test('mcp oauth: Dashboard routes /.well-known, /authorize, /token to OAuth routes', () => {
  const dash = read('app/src/main/java/dev/phoneserver/Dashboard.kt');
  assert.match(dash, /oauth by lazy \{ McpOAuthRoutes/);
  assert.match(dash, /r\.path == "\/mcp" \|\| r\.path\.startsWith\("\/mcp\/"\)/, 'existing /mcp route unchanged');
  assert.match(dash, /r\.path\.startsWith\("\/\.well-known\/"\) \|\| r\.path == "\/authorize" \|\| r\.path == "\/token"/,
    'OAuth routes are public (no session gate)');
});

test('mcp oauth: existing static Bearer model untouched', () => {
  const mcp = read('app/src/main/java/dev/phoneserver/Mcp.kt');
  assert.match(mcp, /McpCore\.scopedMatch\(given, cfg\.scopedTokens\)/, 'static scoped tokens still verified');
  assert.match(mcp, /McpCore\.tokenMatches\(given, cfg\.mcpToken\)/, 'main bearer token still verified');
  assert.match(mcp, /WWW-Authenticate[\s\S]*Bearer realm=\\"phone-server-mcp\\"/, 'Bearer realm preserved');
  const cfg = read('app/src/main/java/dev/phoneserver/Config.kt');
  assert.match(cfg, /mcpToken/, 'main bearer token storage preserved');
  assert.match(cfg, /scopedTokens/, 'scoped token storage preserved');
  assert.match(cfg, /accountsJson/, 'multi-account storage preserved');
});
