package dev.phoneserver

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.Charset
import java.util.Base64
import java.util.LinkedHashMap

/**
 * OAuth 2.0 / 2.1 authorization-server endpoints for the MCP endpoint, built exclusively from
 * the canonical [Config.publicBaseUrl] (never the local request scheme):
 *
 *   GET  /.well-known/oauth-protected-resource[/mcp]   protected-resource metadata
 *   GET  /.well-known/oauth-authorization-server        RFC 8414 authorization-server metadata
 *   GET/POST /authorize                                  owner pairing-code consent
 *   POST  /token                                         authorization_code + refresh_token
 *
 * Every URL is derived from [Config.publicBaseUrl]; when it is blank, discovery returns 404
 * and OAuth is effectively off, leaving the existing static Bearer model byte-identical.
 */
class McpOAuthRoutes(private val ctx: Context, private val cfg: Config) {
    private val cs = Charsets.UTF_8

    fun handle(r: Request): Response {
        return when {
            r.method == "GET" &&
                (r.path == "/.well-known/oauth-protected-resource" ||
                    r.path == "/.well-known/oauth-protected-resource/mcp") -> protectedResource()
            r.method == "GET" && r.path == "/.well-known/oauth-authorization-server" ->
                authorizationServer()
            r.method == "GET" && r.path == "/authorize" -> authorizeGet(r)
            r.method == "POST" && r.path == "/authorize" -> authorizePost(r)
            r.method == "POST" && r.path == "/token" -> tokenPost(r)
            else -> Response.error(404, "not found")
        }
    }

    // --- protected-resource metadata --------------------------------------------------------

    private fun protectedResource(): Response {
        val base = cfg.publicBaseUrl
        if (base.isEmpty()) return Response.error(404, "OAuth discovery is not configured")
        return Response.json(JSONObject()
            .put("resource", "$base/mcp")
            .put("authorization_servers", JSONArray(arrayOf(base)))
            .put("scopes_supported", JSONArray(McpOAuthCore.OAUTH_SCOPES)))
    }

    // --- RFC 8414 authorization-server metadata --------------------------------------------

    private fun authorizationServer(): Response {
        val base = cfg.publicBaseUrl
        if (base.isEmpty()) return Response.error(404, "OAuth discovery is not configured")
        return Response.json(JSONObject()
            .put("issuer", base)
            .put("authorization_endpoint", "$base/authorize")
            .put("token_endpoint", "$base/token")
            .put("response_types_supported", JSONArray(listOf("code")))
            .put("grant_types_supported", JSONArray(listOf("authorization_code", "refresh_token")))
            .put("code_challenge_methods_supported", JSONArray(listOf("S256")))
            .put("token_endpoint_auth_methods_supported",
                JSONArray(listOf("client_secret_basic", "client_secret_post")))
            .put("scopes_supported", JSONArray(McpOAuthCore.OAUTH_SCOPES)))
    }

    // --- /authorize -------------------------------------------------------------------------

    private fun authorizeGet(r: Request): Response {
        val q = r.query
        val clientId = q["client_id"] ?: return error400("missing client_id")
        val redirectUri = q["redirect_uri"] ?: return error400("missing redirect_uri")
        val responseType = q["response_type"] ?: return error400("missing response_type")
        val challenge = q["code_challenge"]
        val challengeMethod = q["code_challenge_method"]
        val state = q.getOrDefault("state", "")
        val scope = q.getOrDefault("scope", "")

        if (responseType != "code") return error400("unsupported response_type")
        val client = McpOAuthCore.clientFor(clientId, cfg.oauthClients)
            ?: return error400("unknown or disabled OAuth client")
        if (!McpOAuthCore.redirectUriAllowed(redirectUri, client)) {
            return error400("redirect_uri not allowed for this client")
        }
        if (challengeMethod != "S256" || !McpOAuthCore.validPkceChallenge(challenge)) {
            return error400("PKCE S256 code_challenge is required")
        }
        val granted = McpOAuthCore.normalizeScopes(scope.split(' ').filter(String::isNotEmpty))
            ?: return error400("invalid scope (must include read)")

        return Response(200, authorizeForm(clientId, client.name, redirectUri, challenge, state,
            scope, granted.joinToString(" ")).toByteArray(), "text/html; charset=utf-8")
    }

    private fun authorizePost(r: Request): Response {
        val form = parseForm(r.body)
        val clientId = form["client_id"] ?: return error400("missing client_id")
        val redirectUri = form["redirect_uri"] ?: return error400("missing redirect_uri")
        val challenge = form["code_challenge"] ?: return error400("missing code_challenge")
        val state = form.getOrDefault("state", "")
        val scope = form.getOrDefault("scope", "")
        val pairingCode = form["pairing_code"] ?: return error400("missing pairing_code")

        val client = McpOAuthCore.clientFor(clientId, cfg.oauthClients)
            ?: return error400("unknown or disabled OAuth client")
        if (!McpOAuthCore.redirectUriAllowed(redirectUri, client)) {
            return error400("redirect_uri not allowed for this client")
        }
        if (challenge.isEmpty() || !McpOAuthCore.validPkceChallenge(challenge)) {
            return error400("PKCE S256 code_challenge is required")
        }
        val granted = McpOAuthCore.normalizeScopes(scope.split(' ').filter(String::isNotEmpty))
            ?: return error400("invalid scope (must include read)")

        // Verify the one-time pairing code and learn which account the owner bound to it.
        val accountId = cfg.consumeOAuthPairingCode(pairingCode)
            ?: return error400("invalid or already-used pairing code")
        val account = AccountsCore.parseAccounts(cfg.accountsJson)
            .firstOrNull { it.id == accountId }
            ?: return error400("the paired account no longer exists")
        if (account.disabled) return error400("the paired account is disabled")

        // Effective scopes: account permissions ∩ client max scopes ∩ granted scopes.
        val effective = McpOAuthCore.intersectScopes(
            AccountsCore.roleScopes(account.role), client.maxScopes, granted)
            ?: return error400("no common scopes between the account, the client and the grant")

        // Single-use authorization code, bound to the effective scopes and the PKCE challenge.
        val (authCode, oauthCode) = McpOAuthCore.OAuthCode.Companion.issue(
            clientId, accountId, redirectUri, effective, challenge)
        cfg.addOAuthCode(oauthCode)

        return redirectTo(redirectUri, mapOf("code" to authCode, "state" to state))
    }

    // --- /token -----------------------------------------------------------------------------

    private fun tokenPost(r: Request): Response {
        val form = parseForm(r.body)
        val grantType = form["grant_type"] ?: return error400("missing grant_type")

        // Client authentication: client_secret_basic (Authorization header) or client_secret_post.
        val creds = clientCredentials(r, form) ?: return error401("client authentication required")
        val (clientId, clientSecret) = creds
        val client = McpOAuthCore.clientFor(clientId, cfg.oauthClients)
            ?: return error401("unknown or disabled OAuth client")
        if (!McpOAuthCore.secretMatches(clientSecret, client)) return error401("invalid client credentials")

        val resource = form.getOrDefault("resource", "")
        if (resource.isNotEmpty() && !McpOAuthCore.validateResource(resource, cfg.publicBaseUrl)) {
            return error400("unsupported resource")
        }

        return when (grantType) {
            "authorization_code" -> {
                val code = form["code"] ?: return error400("missing code")
                val redirectUri = form["redirect_uri"] ?: return error400("missing redirect_uri")
                val verifier = form["code_verifier"] ?: return error400("missing code_verifier")
                val verified = McpOAuthCore.verifyAuthCode(code, clientId, redirectUri, verifier,
                    cfg.oauthCodes)
                    ?: return error400("invalid or already-used authorization code")
                val (accountId, grantedScopes) = verified
                val account = AccountsCore.parseAccounts(cfg.accountsJson)
                    .firstOrNull { it.id == accountId }
                    ?: return error400("the authorized account no longer exists")
                if (account.disabled) return error400("the authorized account is disabled")
                // Recompute effective scopes on every request so permission edits take effect.
                val effective = McpOAuthCore.intersectScopes(
                    AccountsCore.roleScopes(account.role), client.maxScopes, grantedScopes)
                    ?: return error400("no common scopes between the account, the client and the grant")

                val codeHash = McpOAuthCore.tokenHash(code)
                if (!cfg.consumeOAuthCode(codeHash)) return error400("code already consumed")
                val (access, refresh, pair) =
                    McpOAuthCore.OAuthToken.Companion.issue(accountId, clientId, effective)
                cfg.addOAuthToken(pair)
                return tokenResponse(access, refresh, effective)
            }
            "refresh_token" -> {
                val refresh = form["refresh_token"] ?: return error400("missing refresh_token")
                val tokens = cfg.oauthTokens.toMutableList()
                val rotated = McpOAuthCore.rotateRefresh(refresh, tokens)
                    ?: return error400("invalid or revoked refresh token (family revoked on reuse)")
                val (access, newRefresh, pair) = rotated
                cfg.setOAuthTokens(tokens)  // persist rotation: old family revoked, new pair added
                return tokenResponse(access, newRefresh, pair.scopes)
            }
            else -> error400("unsupported grant_type")
        }
    }

    // --- helpers ----------------------------------------------------------------------------

    private fun tokenResponse(accessToken: String, refreshToken: String, scopes: List<String>): Response {
        val headers = mapOf("Cache-Control" to "no-store", "Pragma" to "no-cache")
        return Response.json(JSONObject()
            .put("access_token", accessToken)
            .put("token_type", "Bearer")
            .put("expires_in", McpOAuthCore.ACCESS_TOKEN_TTL_MS / 1000)
            .put("refresh_token", refreshToken)
            .put("scope", scopes.joinToString(" ")), 200, headers)
    }

    private fun clientCredentials(r: Request, form: Map<String, String>): Pair<String, String>? {
        // client_secret_basic: Authorization: Basic base64(client_id:client_secret)
        val auth = r.headers["authorization"]
        if (auth != null && auth.startsWith("Basic ", ignoreCase = true)) {
            val encoded = auth.substring(6).trim()
            val decoded = try {
                String(Base64.getDecoder().decode(encoded), cs)
            } catch (_: Exception) { null }
            val sep = decoded?.indexOf(':')
            if (sep != null && sep > 0) {
                return Pair(decoded.substring(0, sep), decoded.substring(sep + 1))
            }
        }
        // client_secret_post
        val id = form["client_id"]
        val secret = form["client_secret"]
        if (id != null && secret != null) return Pair(id, secret)
        return null
    }

    private fun parseForm(body: ByteArray): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        String(body, cs).split('&').forEach { pair ->
            val kv = pair.split('=', limit = 2)
            val key = URLDecoder.decode(kv[0], cs)
            val value = if (kv.size == 2) URLDecoder.decode(kv[1], cs) else ""
            out[key] = value
        }
        return out
    }

    private fun redirectTo(uri: String, params: Map<String, String>): Response {
        val qs = params.entries.joinToString("&") {
            "${URLEncoder.encode(it.key, cs)}=${URLEncoder.encode(it.value, cs)}"
        }
        val url = if (qs.isEmpty()) uri else "$uri?$qs"
        return Response(302, ByteArray(0), "text/plain", mapOf("Location" to url))
    }

    private fun error400(message: String): Response = Response(400,
        JSONObject().put("error", message).toString().toByteArray(cs),
        "application/json; charset=utf-8")

    private fun error401(message: String): Response = Response(401,
        JSONObject().put("error", message).toString().toByteArray(cs),
        "application/json; charset=utf-8")

    private fun escape(text: String): String = text
        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    private fun authorizeForm(clientId: String, clientName: String, redirectUri: String,
                              challenge: String, state: String, scope: String, granted: String): String {
        return """<!DOCTYPE html>
<html><head><meta charset="utf-8"><title>Authorize MCP access</title>
<style>
body{font-family:sans-serif;max-width:480px;margin:44px auto;padding:0 16px;color:#222}
h2{font-size:18px;margin:0 0 12px}
p{margin:0 0 14px;line-height:1.5}
form{margin:16px 0}
label{display:block;font-size:13px;margin:10px 0 4px;font-weight:600}
input[type=text]{width:100%;box-sizing:border-box;padding:8px;border:1px solid #bbb;border-radius:6px}
button{width:100%;box-sizing:border-box;padding:10px;background:#0a7;color:#fff;border:none;border-radius:6px;font-size:16px;margin-top:12px}
button:disabled{opacity:.6}
.hidden{display:none}
pre{background:#f4f4f4;padding:10px;border-radius:6px;overflow:auto;white-space:pre-wrap;word-break:break-all;font-size:12px}
</style></head>
<body>
<h2>Authorize MCP access</h2>
<p><b>${escape(clientName)}</b> (client <code>${escape(clientId)}</code>) is requesting access to your Phone Server MCP server.</p>
<p>Scopes: <code>${escape(granted.takeIf { it.isNotEmpty() } ?: "read")}</code></p>
<form method="post" action="/authorize">
  <input type="hidden" name="client_id" value="${escape(clientId)}">
  <input type="hidden" name="redirect_uri" value="${escape(redirectUri)}">
  <input type="hidden" name="code_challenge" value="${escape(challenge)}">
  <input type="hidden" name="state" value="${escape(state)}">
  <input type="hidden" name="scope" value="${escape(scope)}">
  <label>Pairing code</label>
  <p><code style="font-size:15px">Open Phone Server &rarr; Settings &rarr; MCP &rarr; Clients &rarr; &ldquo;New pairing code&rdquo; to create one.</code></p>
  <input type="text" name="pairing_code" placeholder="6-character pairing code" required maxlength="12" autocomplete="off">
  <button type="submit">Confirm and authorize</button>
</form>
<p><small>Pairing codes are single-use and expire after 5 minutes. Revoke the client anytime in the Phone Server MCP settings.</small></p>
</body></html>""".trimIndent()
    }
}
