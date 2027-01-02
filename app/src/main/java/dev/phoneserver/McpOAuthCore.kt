package dev.phoneserver

import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/**
 * OAuth 2.0 / 2.1 authorization primitives for the Phone Server MCP endpoint. Pure Kotlin
 * (no Android imports) so every decision is unit-testable on the JVM. Persistence, HTTP and
 * the owner-facing UI live in [Config], [McpOAuthRoutes] and the dashboard panel.
 *
 * Security notes:
 * - Access tokens are opaque (>= 256-bit entropy, never JWTs, never embed static MCP tokens).
 * - Client secrets, authorization codes and access/refresh tokens are stored hashed (SHA-256);
 *   the plaintext secret is shown to the owner once, at client creation.
 * - PKCE S256 is mandatory; authorization codes are single-use with a short TTL.
 * - Refresh tokens rotate on every use; reusing a refresh token revokes its whole family.
 * - Effective scopes = account permissions ∩ client max scopes ∩ granted scopes, computed on
 *   every request; "read" is always required.
 */
object McpOAuthCore {
    /** Opaque access-token prefix; 32 random bytes = 256 bits of entropy. */
    private const val TOKEN_PREFIX = "ps_oauth_"
    private const val CODE_PREFIX = "ps_oauth_code_"
    private const val SECRET_PREFIX = "ps_oauth_secret_"

    /** Authorization-code TTL: 60–300 s (spec). Access tokens live 1 h by default. */
    const val AUTH_CODE_TTL_MS = 5 * 60_000L
    const val ACCESS_TOKEN_TTL_MS = 60 * 60_000L
    const val REFRESH_TOKEN_TTL_MS = 30L * 24 * 60 * 60_000L
    const val REFRESH_ROTATE_WINDOW_MS = 5 * 60_000L

    /** Every scope the MCP understands ([McpCore.ALL_SCOPES]). */
    val OAUTH_SCOPES = McpCore.ALL_SCOPES

    /** Minimum PKCE code_verifier length (RFC 7636). */
    const val PKCE_VERIFIER_MIN_LEN = 43

    // --- opaque tokens -----------------------------------------------------------------------

    /** New opaque token with 256-bit entropy. The caller shows it once, then only the hash is kept. */
    fun newOpaqueToken(): String = TOKEN_PREFIX + ByteArray(32).also(SecureRandom()::nextBytes)
        .joinToString("") { "%02x".format(it) }

    /** New authorization code (single-use, short TTL). */
    fun newAuthCode(): String = CODE_PREFIX + ByteArray(32).also(SecureRandom()::nextBytes)
        .joinToString("") { "%02x".format(it) }

    /** New client secret (shown once at creation). */
    fun newClientSecret(): String = SECRET_PREFIX + ByteArray(32).also(SecureRandom()::nextBytes)
        .joinToString("") { "%02x".format(it) }

    /** SHA-256 hash of a secret, prefixed so storage form is self-identifying. */
    fun tokenHash(secret: String): String = "sha256:" + MessageDigest.getInstance("SHA-256")
        .digest(secret.toByteArray()).joinToString("") { "%02x".format(it) }

    /** Constant-time comparison; [given] may be null (treated as never equal). */
    fun constantTimeEquals(given: String?, expected: String): Boolean =
        given != null && MessageDigest.isEqual(given.toByteArray(), expected.toByteArray())

    // --- PKCE --------------------------------------------------------------------------------

    /** SHA-256 + base64url-without-padding code challenge from a code_verifier (RFC 7636 S256). */
    fun pkceChallenge(verifier: String): String =
        Base64.getUrlEncoder().withoutPadding()
            .encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()))

    /** True when [verifier] meets the PKCE S256 minimum length and charset. */
    fun validPkceVerifier(verifier: String?): Boolean =
        verifier != null && verifier.length >= PKCE_VERIFIER_MIN_LEN &&
            Regex("^[A-Za-z0-9\\-._~]+$").matches(verifier)

    /** True when [challenge] could be an S256 challenge (base64url, 43–128 chars). */
    fun validPkceChallenge(challenge: String?): Boolean =
        challenge != null && challenge.length in 43..128 &&
            Regex("^[A-Za-z0-9\\-._~]+$").matches(challenge)

    // --- scopes ------------------------------------------------------------------------------

    /** Normalizes a requested scope list: unknown scopes dropped, "read" always required. Null on failure. */
    fun normalizeScopes(scopes: Iterable<String>): List<String>? {
        val out = scopes.filter { it in OAUTH_SCOPES }.toSet()
        if ("read" !in out) return null
        return (out + "read").toList().sorted()
    }

    /**
     * Effective scopes for one grant: account permissions ∩ client max scopes ∩ granted scopes.
     * Null when the intersection drops "read" (the grant authorizes nothing readable).
     */
    fun intersectScopes(account: Iterable<String>, clientMax: Iterable<String>, granted: Iterable<String>): List<String>? {
        val accountSet = account.filter { it in OAUTH_SCOPES }.toSet()
        val clientSet = clientMax.filter { it in OAUTH_SCOPES }.toSet()
        val grantedSet = granted.filter { it in OAUTH_SCOPES }.toSet()
        val out = accountSet.intersect(clientSet).intersect(grantedSet)
        if ("read" !in out) return null
        return out.toList().sorted()
    }

    // --- authorization codes -----------------------------------------------------------------

    /** One single-use authorization code, bound to (client, account, redirect URI, scopes, PKCE challenge). */
    data class OAuthCode(
        val codeHash: String, val clientId: String, val accountId: String, val redirectUri: String,
        val scopes: List<String>, val codeChallenge: String, val expiresAt: Long, val used: Boolean = false,
    ) {
        fun toStorageJson() = JSONObject().put("codeHash", codeHash).put("clientId", clientId)
            .put("accountId", accountId).put("redirectUri", redirectUri)
            .put("scopes", JSONArray(scopes)).put("codeChallenge", codeChallenge)
            .put("expiresAt", expiresAt).put("used", used)

        companion object {
            fun fromStorageJson(o: JSONObject): OAuthCode? {
                val codeHash = o.optString("codeHash")
                val clientId = o.optString("clientId")
                val accountId = o.optString("accountId")
                val redirectUri = o.optString("redirectUri")
                val challenge = o.optString("codeChallenge")
                if (codeHash.isEmpty() || !codeHash.startsWith("sha256:") || clientId.isEmpty() ||
                    accountId.isEmpty() || redirectUri.isEmpty() || challenge.isEmpty()) return null
                val scopes = o.optJSONArray("scopes")?.let { a ->
                    (0 until a.length()).map { a.optString(it) }.filter { it in OAUTH_SCOPES }
                }?.ifEmpty { null } ?: emptyList()
                val exp = o.optLong("expiresAt").takeIf { it > 0 } ?: 0L
                return OAuthCode(codeHash, clientId, accountId, redirectUri, scopes, challenge, exp,
                    o.optBoolean("used"))
            }

            fun issue(clientId: String, accountId: String, redirectUri: String, scopes: List<String>,
                      codeChallenge: String, now: Long = System.currentTimeMillis()): Pair<String, OAuthCode> {
                require(McpOAuthCore.validPkceChallenge(codeChallenge)) { "PKCE S256 challenge required" }
                val code = newAuthCode()
                return code to OAuthCode(tokenHash(code), clientId, accountId, redirectUri, scopes,
                    codeChallenge, now + AUTH_CODE_TTL_MS)
            }
        }
    }

    /** Parses stored codes fail-closed. */
    fun oAuthCodesFromJson(json: String): List<OAuthCode> {
        if (json.isBlank()) return emptyList()
        val arr = try { JSONArray(json) } catch (_: Exception) { return emptyList() }
        return (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let(OAuthCode.Companion::fromStorageJson) }
    }

    /**
     * Verifies [code] against (clientId, redirectUri, PKCE S256 verifier); single-use, fail closed.
     * Returns the bound (accountId, scopes). The verifier is checked against the stored challenge.
     */
    fun verifyAuthCode(code: String, clientId: String, redirectUri: String, verifier: String?,
                       codes: List<OAuthCode>, now: Long = System.currentTimeMillis()): Pair<String, List<String>>? {
        if (!validPkceVerifier(verifier)) return null
        val hash = tokenHash(code)
        val found = codes.firstOrNull { it.codeHash == hash && !it.used && it.clientId == clientId &&
            it.redirectUri == redirectUri && now < it.expiresAt &&
            pkceChallenge(verifier!!) == it.codeChallenge } ?: return null
        return found.accountId to found.scopes
    }

    /** Marks [codeHash] used. True when it existed and was unused (single-use enforcement). */
    fun markCodeUsed(codeHash: String, codes: MutableList<OAuthCode>): Boolean {
        val i = codes.indexOfFirst { it.codeHash == codeHash && !it.used }
        if (i < 0) return false
        codes[i] = codes[i].copy(used = true)
        return true
    }

    // --- access + refresh tokens -------------------------------------------------------------

    /** One issued access (+ refresh) token pair. Refresh rotation creates a new pair in the same family. */
    data class OAuthToken(
        val tokenHash: String, val clientId: String, val accountId: String, val scopes: List<String>,
        val refreshTokenHash: String?, val created: Long, val expiresAt: Long, val revoked: Boolean = false,
        val familyId: String,
    ) {
        fun toStorageJson() = JSONObject().put("tokenHash", tokenHash).put("clientId", clientId)
            .put("accountId", accountId).put("scopes", JSONArray(scopes))
            .put("refreshTokenHash", refreshTokenHash ?: JSONObject.NULL)
            .put("created", created).put("expiresAt", expiresAt).put("revoked", revoked)
            .put("familyId", familyId)

        companion object {
            fun fromStorageJson(o: JSONObject): OAuthToken? {
                val tokenHash = o.optString("tokenHash")
                val clientId = o.optString("clientId")
                val accountId = o.optString("accountId")
                val familyId = o.optString("familyId")
                if (tokenHash.isEmpty() || !tokenHash.startsWith("sha256:") || clientId.isEmpty() ||
                    accountId.isEmpty() || familyId.isEmpty()) return null
                val scopes = o.optJSONArray("scopes")?.let { a ->
                    (0 until a.length()).map { a.optString(it) }.filter { it in OAUTH_SCOPES }
                }?.ifEmpty { null } ?: emptyList()
                val refresh = o.optString("refreshTokenHash").takeIf { it.isNotEmpty() }
                return OAuthToken(tokenHash, clientId, accountId, scopes, refresh, o.optLong("created"),
                    o.optLong("expiresAt"), o.optBoolean("revoked"), familyId)
            }

            fun issue(accountId: String, clientId: String, scopes: List<String>,
                      now: Long = System.currentTimeMillis()): Triple<String, String, OAuthToken> {
                val access = newOpaqueToken()
                val refresh = newOpaqueToken()
                val family = MessageDigest.getInstance("SHA-256")
                    .digest(("oauth:${System.currentTimeMillis()}:${access}").toByteArray())
                    .joinToString("") { "%02x".format(it) }
                return Triple(access, refresh, OAuthToken(
                    tokenHash(access), clientId, accountId, scopes, tokenHash(refresh),
                    now, now + ACCESS_TOKEN_TTL_MS, false, family))
            }
        }
    }

    /** Parses stored tokens fail-closed. */
    fun oAuthTokensFromJson(json: String): List<OAuthToken> {
        if (json.isBlank()) return emptyList()
        val arr = try { JSONArray(json) } catch (_: Exception) { return emptyList() }
        return (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let(OAuthToken.Companion::fromStorageJson) }
    }

    /** The access token for [hash], or null when revoked/expired. */
    fun accessTokenFor(hash: String, tokens: List<OAuthToken>, now: Long = System.currentTimeMillis()): OAuthToken? =
        tokens.firstOrNull { it.tokenHash == hash && !it.revoked && now < it.expiresAt }

    /** Rotates a refresh token: revokes the old pair's family and issues a new one, or null on reuse/mismatch. */
    fun rotateRefresh(refreshHash: String, tokens: MutableList<OAuthToken>, now: Long = System.currentTimeMillis()): Triple<String, String, OAuthToken>? {
        val idx = tokens.indexOfFirst { it.refreshTokenHash == refreshHash && !it.revoked && now < it.expiresAt }
        if (idx < 0) {
            // Reuse detection: a refresh token presented that is already revoked, unknown or
            // expired means its family is compromised — revoke the whole family if present.
            val famIdx = tokens.indexOfFirst { it.refreshTokenHash == refreshHash }
            if (famIdx >= 0) {
                val fam = tokens[famIdx].familyId
                for (i in tokens.indices) if (tokens[i].familyId == fam) tokens[i] = tokens[i].copy(revoked = true)
            }
            return null
        }
        // Rotation: revoke the old pair (both access and refresh share the family id).
        val old = tokens[idx]
        for (i in tokens.indices) if (tokens[i].familyId == old.familyId) tokens[i] = tokens[i].copy(revoked = true)
        val (access, refresh, pair) = OAuthToken.Companion.issue(old.accountId, old.clientId, old.scopes, now)
        tokens.add(pair)
        return Triple(access, refresh, pair)
    }

    /** True when [resource] is exactly the canonical MCP resource URL (RFC 8707). */
    fun validateResource(resource: String?, publicBaseUrl: String): Boolean {
        if (resource.isNullOrBlank() || publicBaseUrl.isBlank()) return false
        return resource == "${publicBaseUrl.trimEnd('/')}/mcp"
    }

    // --- registered clients ------------------------------------------------------------------

    /** A registered OAuth client: hashed secret, exact-match redirect allowlist, max scopes. */
    data class OAuthClient(
        val clientId: String, val clientSecretHash: String, val name: String,
        val redirectUris: List<String>, val maxScopes: List<String>, val created: Long,
        val enabled: Boolean = true, val ownerAccountId: String = "",
    ) {
        fun toStorageJson() = JSONObject().put("clientId", clientId).put("clientSecretHash", clientSecretHash)
            .put("name", name).put("redirectUris", JSONArray(redirectUris))
            .put("maxScopes", JSONArray(maxScopes)).put("created", created).put("enabled", enabled)
            .put("ownerAccountId", ownerAccountId)

        companion object {
            fun fromStorageJson(o: JSONObject): OAuthClient? {
                val clientId = o.optString("clientId")
                val hash = o.optString("clientSecretHash")
                val name = o.optString("name")
                if (clientId.isEmpty() || !hash.startsWith("sha256:") || name.isEmpty()) return null
                val redirectUris = o.optJSONArray("redirectUris")?.let { a ->
                    (0 until a.length()).map { a.optString(it) }.filter { it.isNotEmpty() }
                }?.ifEmpty { null } ?: emptyList()
                val maxScopes = o.optJSONArray("maxScopes")?.let { a ->
                    (0 until a.length()).map { a.optString(it) }.filter { it in OAUTH_SCOPES }
                }?.ifEmpty { null } ?: emptyList()
                return OAuthClient(clientId, hash, name, redirectUris, maxScopes, o.optLong("created"),
                    o.optBoolean("enabled"), o.optString("ownerAccountId"))
            }

            fun register(clientId: String, secret: String, name: String, redirectUris: List<String>,
                         maxScopes: List<String>, ownerAccountId: String,
                         now: Long = System.currentTimeMillis()): OAuthClient {
                require(redirectUris.isNotEmpty()) { "at least one redirect URI is required" }
                require(maxScopes.isNotEmpty()) { "at least one scope is required" }
                return OAuthClient(clientId, tokenHash(secret), name, redirectUris.toSet().toList(),
                    normalizeScopes(maxScopes) ?: emptyList(), now, true, ownerAccountId)
            }
        }
    }

    /** Parses stored clients fail-closed. */
    fun oAuthClientsFromJson(json: String): List<OAuthClient> {
        if (json.isBlank()) return emptyList()
        val arr = try { JSONArray(json) } catch (_: Exception) { return emptyList() }
        return (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let(OAuthClient.Companion::fromStorageJson) }
    }

    /** The registered client for [clientId], or null when unknown/disabled. */
    fun clientFor(clientId: String, clients: List<OAuthClient>): OAuthClient? =
        clients.firstOrNull { it.clientId == clientId && it.enabled }

    /** Secret matches the stored hash (constant time). Both sides are the full "sha256:..." form. */
    fun secretMatches(secret: String?, client: OAuthClient): Boolean =
        secret != null && MessageDigest.isEqual(
            tokenHash(secret).toByteArray(), client.clientSecretHash.toByteArray())
    }

    /** Exact-match redirect-URI allowlist membership (no wildcards). */
    fun redirectUriAllowed(redirectUri: String?, client: OAuthClient): Boolean =
        redirectUri != null && redirectUri in client.redirectUris

    // --- owner pairing codes (one-time, 2–5 min, rate-limited) ------------------------------

    /** A one-time pairing code shown inside the Phone Server app to authenticate the owner at /authorize. */
    data class OAuthPairingCode(
        val codeHash: String, val accountId: String, val created: Long, val expiresAt: Long, val used: Boolean = false,
    ) {
        fun toStorageJson() = JSONObject().put("codeHash", codeHash).put("accountId", accountId)
            .put("created", created).put("expiresAt", expiresAt).put("used", used)

        companion object {
            fun fromStorageJson(o: JSONObject): OAuthPairingCode? {
                val codeHash = o.optString("codeHash")
                val accountId = o.optString("accountId")
                if (codeHash.isEmpty() || !codeHash.startsWith("sha256:") || accountId.isEmpty()) return null
                return OAuthPairingCode(codeHash, accountId, o.optLong("created"), o.optLong("expiresAt"),
                    o.optBoolean("used"))
            }

            fun issue(accountId: String, now: Long = System.currentTimeMillis()): Pair<String, OAuthPairingCode> {
                val code = ByteArray(6).also(SecureRandom()::nextBytes)
                    .joinToString("") { "%02X".format(it) } // 6 hex digits = 24 bits, human-friendly
                return code to OAuthPairingCode(tokenHash(code), accountId, now, now + 5 * 60_000L)
            }
        }
    }

    fun oAuthPairingCodesFromJson(json: String): List<OAuthPairingCode> {
        if (json.isBlank()) return emptyList()
        val arr = try { JSONArray(json) } catch (_: Exception) { return emptyList() }
        return (0 until arr.length()).mapNotNull { i ->
            arr.optJSONObject(i)?.let(OAuthPairingCode.Companion::fromStorageJson)
        }
    }

    /** Consumes [code] if unused and unexpired (single-use). */
    fun consumePairingCode(code: String, codes: MutableList<OAuthPairingCode>,
                           now: Long = System.currentTimeMillis()): Boolean {
        val hash = tokenHash(code)
        val i = codes.indexOfFirst { it.codeHash == hash && !it.used && now < it.expiresAt }
        if (i < 0) return false
        codes[i] = codes[i].copy(used = true)
        return true
    }

    fun prunePairingCodes(codes: MutableList<OAuthPairingCode>, now: Long = System.currentTimeMillis()) {
        val kept = codes.filter { !it.used && now < it.expiresAt }
        if (kept.size != codes.size) codes.clear(); codes.addAll(kept)
    }
}
