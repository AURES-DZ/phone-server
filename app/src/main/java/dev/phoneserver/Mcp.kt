package dev.phoneserver

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.BindException
import java.net.Inet6Address
import java.net.NetworkInterface
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * The built-in MCP server, so AI assistants (Claude, Cursor, VS Code…) can check on and manage
 * the phone; see docs/guides/mcp.md. Served by the dashboard's HTTP server:
 *
 * - Streamable HTTP: JSON-RPC POSTed to /mcp, answered as application/json.
 * - The older HTTP+SSE transport: GET /mcp/sse opens an event stream whose first event names
 *   /mcp/messages?sessionId=…, where the client POSTs; answers come back on the stream.
 *
 * Off by default. Clients use their own token ("Authorization: Bearer"), not the dashboard
 * password. Tools that change things are offered only with "allow write". Every call goes to
 * files/logs/mcp-audit.jsonl. Tools run through the dashboard's own API ([api]), so they get
 * its checks.
 *
 * Also the dashboard's agent: a chat with the AI module's models that can use the same tools,
 * running read-only ones at once and holding write ones until the user approves them.
 */
class Mcp(
    private val ctx: Context,
    private val cfg: Config,
    private val files: FileBrowser,
    private val ai: Ai,
    private val api: (Request) -> Response,
) {
    // Wrong tokens count like wrong passwords: a cooldown per address.
    private val guard = AuthSecurity()
    private val audit = File(Paths(ctx).logs, "mcp-audit.jsonl")
    private val sessions = ConcurrentHashMap<String, Session>()
    /** Serializes account read-modify-write cycles, so a create cannot overwrite a disable. */
    private val accountsLock = Any()
    /** Serializes audit-anchor store read-modify-write cycles (see [storeAnchor]). */
    private val anchorsLock = Any()
    private val pending = LinkedHashMap<String, Pending>()
    private val rnd = SecureRandom()
    private val projects by lazy { Projects(ctx, Paths(ctx)) }
    /** Request timestamps per client for the optional per-minute limit. */
    private val hits = ConcurrentHashMap<String, MutableList<Long>>()
    /** The phone CA and its issued-certificate registry (see [PhoneCa]); nothing is generated until first issuance. */
    private val phoneCa by lazy { PhoneCa(File(ctx.filesDir, "phone-ca")) }

    // --- trusted gateway listener state (wave 21) -------------------------------------------
    // The mTLS listener is a second [Http] over the phone-CA SSLContext, bound only while the
    // gateway and MCP are both on (default off: no socket, no CA files, plain MCP unchanged).
    // Dashboard owns this instance lazily and has no Mcp stop hook, so the lifecycle hooks are
    // construction (here), the settings endpoint, CA issuance, and replacement in [init]: a
    // superseding Mcp stops the previous instance's listener before starting its own.
    private val gatewayListenerLock = Any()
    @Volatile private var gatewayHttp: Http? = null
    /** Named start failure (PORT_IN_USE, NO_CA, BAD_PORT, FAILED), or null while running/off. */
    @Volatile private var gatewayListenerError: String? = null
    /** Handshake attempt budgets, charged in the trust manager before certificate verification. */
    private val gatewayFpLimiter = GatewayHandshakeRateLimiter(PhoneCa.GATEWAY_FINGERPRINT_ATTEMPTS_PER_MINUTE)
    private val gatewayIpLimiter = GatewayHandshakeRateLimiter(PhoneCa.GATEWAY_IP_ATTEMPTS_PER_MINUTE)

    init {
        val previous = instance
        instance = this
        runCatching { previous?.stopGatewayListener() }
        if (cfg.mcpGatewayEnabled && cfg.mcpEnabled) runCatching { startGatewayListener() }
    }

    private class Session(val token: String, val accountId: String = "", val clientId: String? = null) {
        val queue = LinkedBlockingQueue<String>(64)
    }

    private class Pending(val id: String, val tool: McpCore.Tool, val args: JSONObject, val created: Long = System.currentTimeMillis()) {
        fun json(): JSONObject = JSONObject().put("id", id).put("name", tool.name).put("title", tool.title)
            .put("args", args).put("created", created)
    }

    // --- the MCP endpoints ------------------------------------------------------------------

    fun handle(r: Request): Response {
        if (!cfg.mcpEnabled) return Response.error(404, "The MCP server is off; turn it on in the dashboard")
        // The origin checks alone (GET needs no custom header): stops DNS rebinding and other sites.
        if (!AuthSecurity.browserAllowed("GET", r.headers)) return Response.error(403, "Cross-origin requests are not allowed")
        // Trusted-gateway certificates (see PhoneCa): the fingerprint is Request.peer, which
        // Http sets only from a completed TLS handshake's presented client certificate. On the
        // plain dashboard port it is always null and the Bearer path below is unchanged. On the
        // gateway's mTLS port the trust manager has already run PhoneCa.verifyClientCert for
        // this handshake (chain, validity window, revocation list read fresh); what remains for
        // this branch is the registry binding — a chain-valid certificate the phone never
        // issued is refused as UNKNOWN, and a certificate revoked/expired between handshake and
        // request is refused by its registry name. A presented certificate is never downgraded
        // to Bearer; no header is trusted here.
        var certScoped: McpCore.ScopedToken? = null
        if (cfg.mcpGatewayEnabled) {
            val fingerprint = gatewayCertFingerprint(r)
            val verdict = certRegistryVerdict(fingerprint)
            when (McpCore.gatewayDecision(true, fingerprint, verdict)) {
                McpCore.GatewayAuth.CERT_OK -> {
                    val token = certScopedToken(fingerprint!!)
                    if (token == null) {
                        record(r.client, "mcp-gateway", "cert-auth", JSONObject(), "certificate refused: UNKNOWN")
                        return Response.error(403, "Certificate refused (UNKNOWN); renewal or reissue on the phone is required")
                    }
                    certScoped = token
                }
                McpCore.GatewayAuth.BEARER -> {}
                else -> {
                    record(r.client, "mcp-gateway", "cert-auth", JSONObject(), "certificate refused: $verdict")
                    return Response.error(403, "Certificate refused ($verdict); renewal or reissue on the phone is required")
                }
            }
        }
        val given = if (certScoped != null) "" else AuthSecurity.bearer(r.headers)
            ?: return unauthorized("Send the MCP token as: Authorization: Bearer <token>")
        // Account credentials (account:<name>:<password>) have a distinct prefix and never
        // fall through to scoped/main tokens. PBKDF2 runs inside the guard lambda, so an
        // address in cooldown is refused without paying for password hashing.
        val isAccount = certScoped == null && given.startsWith(AccountsCore.ACCOUNT_PREFIX)
        var accountScoped: McpCore.ScopedToken? = null
        // Expired tokens never authenticate (they stay listed in the dashboard for revocation).
        val scoped = if (isAccount) null else McpCore.scopedMatch(given, cfg.scopedTokens)
        // OAuth bearer token: resolves to (account_id, client_id, scopes) where scopes are the
        // per-request intersection account ∩ client ∩ grant; runTool re-checks them on every call.
        val oauthToken = if (isAccount || scoped != null) null else McpOAuthCore.accessTokenFor(
            McpCore.tokenHash(given), cfg.oauthTokens)
        val oauthScoped = oauthToken?.let { t ->
            McpCore.ScopedToken(label = "oauth:${t.clientId}", project = "", hash = "", created = t.created,
                scopes = t.scopes, ownerAccountId = t.accountId)
        }
        // Main/scoped token compares are cheap constant-time hash checks, so they verify
        // FIRST: a correct token must never be locked out by other clients' failures
        // sharing this address (the guard's pre-verify cooldown did exactly that on
        // 2026-12-15 — one stale bridge token's retries locked out every seat).
        // Only account credentials (PBKDF2) keep guard-before-verify DoS protection.
        // A certificate already proved possession of its private key in the TLS handshake,
        // so it goes through the guard only for its cooldown bookkeeping ({ true } never
        // counts a failure); the rate limit further down applies to it like any client.
        val cheapOk = certScoped != null ||
            (!isAccount && (scoped != null || oauthScoped != null || McpCore.tokenMatches(given, cfg.mcpToken)))
        val result = when {
            cheapOk -> {
                if (certScoped == null) guard.noteSuccess(r.client)
                AuthSecurity.Result(true)
            }
            isAccount -> guard.password(r.client) {
                accountScoped = accountScopedToken(given)
                accountScoped != null
            }
            else -> guard.password(r.client) { false }
        }
        if (!result.accepted) {
            return if (result.retrySeconds > 0) Response.json(JSONObject().put("error", "Too many wrong tokens; try again in ${result.retrySeconds} seconds"),
                429, mapOf("Retry-After" to result.retrySeconds.toString()))
            else unauthorized("Wrong MCP token")
        }
        // The synthesized account token (if any) takes the scoped-token path below unchanged;
        // only stored scoped tokens get a last-used stamp (accounts have none).
        val effectiveScoped = certScoped ?: accountScoped ?: oauthScoped ?: scoped
        if (accountScoped == null) scoped?.let { touchScoped(it.label) }
        // SSE streams bind strictly to the principal that opened them (account_id, client_id).
        val sessionAccountId = effectiveScoped?.ownerAccountId ?: ""
        val sessionClientId = oauthToken?.clientId
        val limit = cfg.mcpRateLimit
        if (limit > 0) {
            val now = System.currentTimeMillis()
            val over = synchronized(hits) {
                if (hits.size > 512) hits.clear()
                val list = hits.getOrPut(r.client) { mutableListOf() }
                list.removeAll { it <= now - 60_000 }
                if (McpCore.overLimit(list, now, limit)) true else { list.add(now); false }
            }
            if (over) return Response.json(JSONObject().put("error", "Too many MCP requests from this address; try again in a minute"),
                429, mapOf("Retry-After" to "60"))
        }
        r.headers["mcp-protocol-version"]?.let { if (it !in McpCore.VERSIONS) return Response.error(400, "Unsupported MCP protocol version $it") }
        return when {
            r.path == "/mcp" && r.method == "POST" -> reply(server(r.client, effectiveScoped).handle(String(r.body, Charsets.UTF_8)))
            r.path == "/mcp" -> Response(405, ByteArray(0), headers = mapOf("Allow" to "POST"))
            r.path == "/mcp/sse" && r.method == "GET" ->
                if (certScoped != null) Response.error(403, "Certificates use POST /mcp; the SSE transport needs a bearer session")
                else openStream(given, sessionAccountId, sessionClientId)
            r.path == "/mcp/messages" && r.method == "POST" -> {
                val s = sessions[r.query["sessionId"].orEmpty()] ?: return Response.error(404, "No such session; open /mcp/sse again")
                // Bind the stream strictly to the principal that opened it: reject cross-account
                // and cross-client reuse of an mcp-session-id.
                if (bearerPrincipal(given) != Pair(s.accountId, s.clientId)) {
                    return Response.error(404, "No such session; open /mcp/sse again")
                }
                server(r.client, effectiveScoped).handle(String(r.body, Charsets.UTF_8))?.let {
                    if (!s.queue.offer(it, 5, TimeUnit.SECONDS)) return Response.error(503, "The event stream isn't being read")
                }
                Response(202, ByteArray(0), "text/plain")
            }
            else -> Response.error(404, "Use POST /mcp, or GET /mcp/sse for the older SSE transport")
        }
    }

    private fun unauthorized(message: String) = Response.json(
        JSONObject().put("error", message), 401,
        mapOf("WWW-Authenticate" to wwwAuthenticateHeader()))

    /** RFC 6750 challenge: advertises OAuth protected-resource metadata when a public base URL is set;
     *  otherwise the plain Bearer realm clients already know. Existing static-Bearer clients send a
     *  token and never see this 401, so nothing changes for them. */
    private fun wwwAuthenticateHeader(): String {
        val base = cfg.publicBaseUrl
        return if (base.isEmpty()) "Bearer realm=\"phone-server-mcp\""
        else "Bearer realm=\"phone-server-mcp\", resource_metadata=\"${base}/.well-known/oauth-protected-resource\""
    }

    private fun reply(text: String?) = if (text == null) Response(202, ByteArray(0), "text/plain") else Response(200, text.toByteArray())

    /**
     * The scoped-token view of an authenticated account credential, or null when it is
     * malformed or the account is unknown, disabled or the password is wrong (all refused
     * with the same 401 as a wrong token). Synthesized per request — never persisted and
     * never part of the stored scoped tokens — with server-wide project ("") and scopes
     * from [AccountsCore.roleScopes], so the existing gate in [server] and [runTool]
     * applies unchanged. The hash stays empty: stored tokens are only ever compared via
     * [McpCore.scopedMatch] against [Config.scopedTokens], which never contains this.
     */
    private fun accountScopedToken(given: String): McpCore.ScopedToken? {
        val (name, password) = AccountsCore.parseAccountCredential(given) ?: return null
        val account = AccountsCore.authenticate(AccountsCore.parseAccounts(cfg.accountsJson), name, password)
            ?: return null
        return McpCore.ScopedToken(
            label = "account:${account.name}",
            project = "",
            hash = "",
            created = account.created,
            scopes = AccountsCore.roleScopes(account.role),
            ownerAccountId = account.id,
        )
    }

    /** Re-checks an SSE session's account credential (full PBKDF2 verify, as at open). */
    private fun accountStillValid(token: String): Boolean {
        val (name, password) = AccountsCore.parseAccountCredential(token) ?: return false
        return AccountsCore.authenticate(AccountsCore.parseAccounts(cfg.accountsJson), name, password) != null
    }

    /**
     * Resolves the bearer principal for [token]: (account_id, client_id). Used to bind an SSE
     * stream to the principal that opened it and to reject cross-account/session reuse. Returns
     * ("", null) for the legacy main bearer token. Fail closed: unknown tokens yield no account.
     */
    private fun bearerPrincipal(token: String): Pair<String, String?> {
        val isAccount = token.startsWith(AccountsCore.ACCOUNT_PREFIX)
        if (isAccount) {
            val (name, password) = AccountsCore.parseAccountCredential(token) ?: return "" to null
            val account = AccountsCore.authenticate(AccountsCore.parseAccounts(cfg.accountsJson), name, password)
            return if (account != null) account.id to null else "" to null
        }
        val scoped = McpCore.scopedMatch(token, cfg.scopedTokens)
        if (scoped != null) return scoped.ownerAccountId to null
        if (McpCore.tokenMatches(token, cfg.mcpToken)) return "" to null
        val oauth = McpOAuthCore.accessTokenFor(McpCore.tokenHash(token), cfg.oauthTokens)
        return if (oauth != null) oauth.accountId to oauth.clientId else "" to null
    }

    // --- trusted gateway (PhoneCa): certificate seam helpers + CA admin -----------------------
    //
    // The fingerprint here is Request.peer, which Http sets only from a completed TLS
    // handshake's presented client certificate (plain port: always null). The gateway
    // listener's trust manager (PhoneCa.serverSslContextFor) chain-verifies the leaf with
    // PhoneCa.verifyClientCert before a fingerprint may reach this code — a header is never
    // accepted as proof, by design. This section is the listener lifecycle plus the registry
    // half of the seam; the audit naming is shared: denials from either half are recorded as
    // via "mcp-gateway", tool "cert-auth", error "certificate refused: <NAME>".

    private fun gatewayCertFingerprint(r: Request): String? = r.peer?.takeIf { it.isNotEmpty() }

    /** Registry verdict for a presented fingerprint: OK, REVOKED, EXPIRED or UNKNOWN ([McpCore.gatewayDecision]). */
    private fun certRegistryVerdict(fingerprint: String?): String {
        if (fingerprint.isNullOrEmpty()) return "UNKNOWN"
        val rec = runCatching { phoneCa.findByFingerprint(fingerprint) }.getOrNull() ?: return "UNKNOWN"
        return when {
            rec.revoked -> "REVOKED"
            rec.expired() -> "EXPIRED"
            else -> "OK"
        }
    }

    /**
     * The scoped-token view of an issued certificate: recorded project, with scopes re-intersected
     * with the CURRENT level ceiling at auth time ([McpCore.certScopesFor]). The registry row is
     * admin/file data, so a widened row or a forged level there still caps at the level ceiling,
     * and a row that would drop "read" is refused (null) instead of widened.
     */
    private fun certScopedToken(fingerprint: String): McpCore.ScopedToken? {
        val rec = runCatching { phoneCa.findByFingerprint(fingerprint) }.getOrNull() ?: return null
        if (rec.revoked || rec.expired()) return null
        val scopes = McpCore.certScopesFor(rec.level, rec.scopes) ?: return null
        return McpCore.ScopedToken(label = "cert:${rec.project}", project = rec.project, hash = "",
            created = rec.created, scopes = scopes)
    }

    private fun caStatus(): JSONObject {
        // Fail loud on a half-present/corrupt CA rather than reporting an empty registry.
        val fingerprint = phoneCa.peekFingerprint()
        val issued = if (fingerprint != null) phoneCa.issued() else emptyList()
        return JSONObject()
            .put("enabled", cfg.mcpGatewayEnabled)
            .put("gatewayPort", cfg.mcpGatewayPort)
            .put("gatewayListener", gatewayListenerStatus())
            .put("caFingerprint", fingerprint ?: JSONObject.NULL)
            .put("issued", JSONArray().apply { issued.forEach { put(it.json()) } })
    }

    /**
     * Issues a certificate for a client CSR: the admin (dashboard session, never a peer phone)
     * names the project and level (default L0) with a justification recorded in the registry
     * and the audit log; the client keeps its private key and receives only the signed PEM.
     * Rotation overlap needs no ceremony — issue the replacement while the old one is valid.
     */
    private fun caIssue(r: Request, body: JSONObject): Response {
        if (!cfg.mcpGatewayEnabled) return Response.error(403, "The trusted MCP gateway is off; enable it in the MCP settings first")
        val project = body.optString("project").trim()
        if (!Regex("^[A-Za-z0-9._-]{1,64}$").matches(project))
            return Response.error(400, "Give the certificate a short project name (letters, digits, . _ -)")
        val level = McpCore.normalizeCertLevel(body.optString("level"))
            ?: return Response.error(400, "level must be one of: ${McpCore.CERT_LEVELS.joinToString()}")
        val requested = if (body.has("scopes")) {
            val arr = body.optJSONArray("scopes") ?: return Response.error(400, "scopes must be a list of scope names")
            (0 until arr.length()).map { arr.optString(it) }
        } else null
        val scopes = McpCore.certScopesFor(level, requested)
            ?: return Response.error(400, "scopes must include \"read\" and stay within level $level (${McpCore.certLevelScopes(level).sorted().joinToString()})")
        val csrText = body.optString("csrB64").ifBlank { body.optString("csr") }
        if (csrText.isBlank())
            return Response.error(400, "csrB64 (the client's base64 DER CSR) is required; the client generates its keypair, the phone never sees the private key")
        val csrDer = try { PhoneCa.decodeCsrB64(csrText) }
        catch (e: IllegalArgumentException) { return Response.error(400, e.message ?: "bad CSR") }
        val days = McpCore.certValidityDays(body.optInt("validityDays", 0))
        val justification = body.optString("justification").take(200)
        return try {
            val (certDer, rec) = phoneCa.issue(csrDer, project, level, scopes, justification, days)
            // The first issuance creates the CA a NO_CA gateway listener was waiting for; a
            // listener failure here is audited in reconcile and never fails the issuance.
            runCatching { reconcileGatewayListener() }
            auditEvent(r.client, "dashboard", "ca.issue", JSONObject().put("project", project)
                .put("level", level).put("scopes", JSONArray(scopes)).put("fingerprint", rec.fingerprint)
                .put("expiresAt", rec.expiresAt).put("justification", justification), null)
            Response.json(JSONObject().put("project", rec.project).put("level", rec.level)
                .put("fingerprint", rec.fingerprint).put("expiresAt", rec.expiresAt)
                .put("certPem", PhoneCa.pemOf(certDer)).put("caFingerprint", phoneCa.caFingerprint))
        } catch (e: IllegalArgumentException) {
            Response.error(400, e.message ?: "bad CSR")
        } catch (_: Exception) {
            Response.error(500, "The phone CA is unavailable")
        }
    }

    // --- trusted gateway listener lifecycle (wave 21) ---------------------------------------
    //
    // A dedicated mTLS port (cfg.mcpGatewayPort, default 8446) served by a second Http over
    // PhoneCa.serverSslContextFor — the same shape as the cluster listener: Http.start binds an
    // SSLServerSocket and applies ClusterTls.configureServer (client-auth REQUIRED, TLSv1.3/1.2
    // only), Http.serve completes the handshake (trust manager: rate budget, then
    // PhoneCa.verifyClientCert against the revocation list read fresh) and sets Request.peer,
    // and handle() above does the registry half. The listener is a CA-profile endpoint only:
    // no certificate, no HTTP — so no bearer-only downgrade here, while the plain dashboard
    // port keeps its Bearer/account paths byte-identical.

    /**
     * Starts the gateway mTLS listener when the gateway and MCP are both on; returns the named
     * status ([gatewayListenerStartStatus]). Idempotent while running. Every failure is named
     * ([gatewayListenerError]), audited as mcp-gateway/listener, and leaves plain MCP serving:
     * a taken port surfaces as PORT_IN_USE here rather than as a dead MCP server. Starting
     * never generates a CA: with none issued yet the status is NO_CA until the first issuance
     * (caIssue reconciles again afterwards).
     */
    fun startGatewayListener(): String = synchronized(gatewayListenerLock) {
        if (gatewayHttp != null) return "RUNNING"
        val port = cfg.mcpGatewayPort
        val pair = try {
            phoneCa.peekKeyPair()
        } catch (_: Exception) {
            gatewayListenerError = "FAILED"
            record("gateway", "mcp-gateway", "listener", JSONObject().put("port", port),
                "gateway listener failed (FAILED): the phone CA is unreadable")
            return "FAILED"
        }
        val pre = gatewayListenerStartStatus(cfg.mcpGatewayEnabled, cfg.mcpEnabled, pair != null,
            PhoneCa.validGatewayPort(port, cfg.sshPort), null)
        if (pre != "RUNNING") {
            gatewayListenerError = if (pre == "DISABLED") null else pre
            if (pre == "BAD_PORT" || pre == "NO_CA") {
                record("gateway", "mcp-gateway", "listener", JSONObject().put("port", port),
                    "gateway listener not started ($pre)")
            }
            return pre
        }
        val serverContext = PhoneCa.serverSslContextFor(
            pair!!.first, pair.second,
            revokedFingerprints = { phoneCa.revokedFingerprints() },
            rateAllow = { fingerprint, ip ->
                (fingerprint == null || gatewayFpLimiter.allow("fp:$fingerprint")) &&
                    (ip == null || gatewayIpLimiter.allow("ip:$ip"))
            },
            onDenied = { verdict, fingerprint, client ->
                record(client, "mcp-gateway", "cert-auth",
                    JSONObject().put("fingerprint", fingerprint ?: JSONObject.NULL).put("verdict", verdict),
                    "certificate refused: $verdict")
            },
        )
        val http = Http(port, serverContext, 8, handler = ::handle)
        try {
            http.start()
        } catch (_: BindException) {
            val status = gatewayListenerStartStatus(true, true, true, true, "PORT_IN_USE")
            gatewayListenerError = status
            record("gateway", "mcp-gateway", "listener", JSONObject().put("port", port),
                "gateway listener failed (PORT_IN_USE) on port $port; plain MCP unaffected")
            return status
        } catch (_: Exception) {
            gatewayListenerError = "FAILED"
            record("gateway", "mcp-gateway", "listener", JSONObject().put("port", port),
                "gateway listener failed (FAILED); plain MCP unaffected")
            return "FAILED"
        }
        gatewayHttp = http
        gatewayListenerError = null
        record("gateway", "mcp-gateway", "listener", JSONObject().put("port", port), null)
        "RUNNING"
    }

    /** Stops the gateway mTLS listener if it is running; a no-op otherwise. Plain MCP is unaffected. */
    fun stopGatewayListener() {
        val http = synchronized(gatewayListenerLock) {
            val current = gatewayHttp
            gatewayHttp = null
            current
        } ?: return
        val port = http.localPort
        http.stop()
        record("gateway", "mcp-gateway", "listener", JSONObject().put("port", port), null)
    }

    /**
     * Brings the listener in line with the current prefs: start when gateway+MCP are on
     * (restarting first when the configured port changed under a running listener), stop
     * otherwise. Called from the settings endpoint after a change and after CA issuance (the
     * first issuance creates the CA a NO_CA listener was waiting for).
     */
    /** Applies native-settings toggles (enable/gateway) to the live listener, like the dashboard settings POST. */
    fun applySettingsFromNative() {
        runCatching { reconcileGatewayListener() }
    }

    private fun reconcileGatewayListener() {
        if (cfg.mcpGatewayEnabled && cfg.mcpEnabled) {
            val running = gatewayHttp
            if (running != null && running.localPort != cfg.mcpGatewayPort) stopGatewayListener()
            startGatewayListener()
        } else {
            stopGatewayListener()
        }
    }

    /** The listener's live state for settings/CA status: running flag, configured port, named error. */
    private fun gatewayListenerStatus(): JSONObject = JSONObject()
        .put("running", gatewayHttp != null)
        .put("port", cfg.mcpGatewayPort)
        .put("error", gatewayListenerError ?: JSONObject.NULL)

    private fun server(client: String, scoped: McpCore.ScopedToken? = null) = McpCore.Server(
        version(),
        tools = {
            if (scoped == null) McpCore.tools(cfg.mcpAllowWrite, null, cfg.mcpDisabledTools)
            else McpCore.toolsFor(scoped.scopes.toSet(), scoped.project.ifEmpty { null }, cfg.mcpDisabledTools)
        },
        run = { tool, args ->
            val label = if (scoped == null) client else "$client (token ${scoped.label})"
            runTool(tool, args, label, "mcp", scoped)
        },
        rejected = { name, args, why -> record(client, "mcp", name, args, why) },
        resources = { if (scoped == null) mcpResources() else scopedResources(scoped) },
        readResource = { uri -> if (scoped == null) mcpReadResource(uri) else null },
        prompts = { if (scoped == null) mcpPrompts() else JSONArray() },
        getPrompt = { name, args -> if (scoped == null) mcpGetPrompt(name, args) else null },
    )

    /**
     * A scoped client sees its project's README and file list, not the rest of the phone.
     * Reading goes through [Projects.read], so the canonical guard applies here too: a scoped
     * token cannot follow a symlinked README out of its project.
     */
    private fun scopedResources(token: McpCore.ScopedToken): JSONArray {
        val out = JSONArray()
        for (name in listOf("README.md", "readme.md")) {
            val doc = runCatching { projects.read(token.project, name, 0, 64_000) }.getOrNull() ?: continue
            out.put(resource("phoneserver://projects/${token.project}/$name", "text/markdown",
                doc.optString("content")))
            break
        }
        return out
    }

    // --- MCP resources and prompts (read-only context for agents) ------------

    private fun mcpResources(): JSONArray {
        val out = JSONArray()
        val list = runCatching { projects.list() }.getOrDefault(JSONArray())
        for (i in 0 until list.length()) {
            val name = list.getJSONObject(i).optString("name")
            if (name.isEmpty()) continue
            out.put(JSONObject().put("uri", "phoneserver://projects/$name").put("name", "$name (project)").put("mimeType", "application/json"))
            if (runCatching { projects.read(name, "README.md", 0, 512) }.isSuccess) {
                out.put(JSONObject().put("uri", "phoneserver://projects/$name/README.md").put("name", "$name README").put("mimeType", "text/markdown"))
            }
            if (out.length() >= 48) break
        }
        out.put(JSONObject().put("uri", "phoneserver://services").put("name", "Services").put("mimeType", "application/json"))
        out.put(JSONObject().put("uri", "phoneserver://modules").put("name", "Modules").put("mimeType", "application/json"))
        return out
    }

    private fun mcpReadResource(uri: String): JSONObject? {
        if (!uri.startsWith("phoneserver://")) return null
        val rest = uri.removePrefix("phoneserver://")
        return when {
            rest == "services" -> resource(uri, "application/json", runCatching { call("GET", "/api/services") }.getOrDefault("{}"))
            rest == "modules" -> resource(uri, "application/json", runCatching { call("GET", "/api/modules") }.getOrDefault("{}"))
            rest.startsWith("projects/") -> {
                val parts = rest.removePrefix("projects/").split('/', limit = 2)
                val name = parts.getOrNull(0).orEmpty()
                if (!ProjectsCore.safeProject(name)) null
                else if (parts.size == 1) resource(uri, "application/json", projects.listDir(name, "").toString())
                else resource(uri, mimeFor(parts[1]), projects.read(name, parts[1], 0, 131072).optString("content"))
            }
            else -> null
        }
    }

    private fun resource(uri: String, mime: String, text: String) =
        JSONObject().put("uri", uri).put("mimeType", mime).put("text", text)

    private fun mimeFor(path: String): String = when (path.substringAfterLast('.', "").lowercase()) {
        "md" -> "text/markdown"; "json" -> "application/json"; "html" -> "text/html"; "kt", "kts", "java" -> "text/plain"
        "ts", "tsx", "js", "mjs", "cjs" -> "text/plain"; "py" -> "text/x-python"; "sh", "bash" -> "text/x-sh"; "yaml", "yml" -> "text/yaml"
        else -> "text/plain"
    }

    private fun mcpPrompts(): JSONArray = JSONArray()
        .put(JSONObject().put("name", "review_changes").put("title", "Review changes").put("description", "Review the current changes in a project for bugs, security and missing tests.")
            .put("arguments", JSONArray().put(JSONObject().put("name", "project").put("description", "Project name").put("required", true))))
        .put(JSONObject().put("name", "fix_failing_tests").put("title", "Fix failing tests").put("description", "Run a project's tests and fix what fails.")
            .put("arguments", JSONArray().put(JSONObject().put("name", "project").put("required", true)).put(JSONObject().put("name", "command").put("description", "Test command; defaults to the project's"))))

    private fun mcpGetPrompt(name: String, args: JSONObject): JSONObject? {
        val project = args.optString("project").ifBlank { "<project>" }
        val text = when (name) {
            "review_changes" -> "Review the current changes in project '$project'. Use git with action 'diff' and 'status', read the affected files, then report bugs, security issues and missing tests. Do not edit files unless asked."
            "fix_failing_tests" -> buildString {
                append("In project '$project', run the tests")
                args.optString("command").takeIf { it.isNotBlank() }?.let { append(" with: $it") } ?: append(" (use the project's test command)")
                append(", then fix the failures with apply_patch and re-run until they pass.")
            }
            else -> return null
        }
        return JSONObject().put("description", "Phone Server prompt")
            .put("messages", JSONArray().put(JSONObject().put("role", "user")
                .put("content", JSONObject().put("type", "text").put("text", text))))
    }

    /** The legacy SSE stream: an "endpoint" event, then answers as "message" events, with keep-alives. */
    private fun openStream(token: String, accountId: String, clientId: String?): Response {
        if (sessions.size >= MAX_STREAMS) return Response.error(429, "Too many open MCP streams")
        val id = ByteArray(16).also(rnd::nextBytes).joinToString("") { "%02x".format(it) }
        val session = Session(token, accountId, clientId)
        sessions[id] = session
        return Response(200, ByteArray(0), "text/event-stream", mapOf("Cache-Control" to "no-cache", "X-Accel-Buffering" to "no"), stream = { out ->
            try {
                out.write("event: endpoint\ndata: /mcp/messages?sessionId=$id\n\n".toByteArray())
                out.flush()
                // Ends when the client goes away (a write fails), MCP is turned off, or the bound
                // principal stops authorizing (token revoked, account disabled, scopes removed).
                while (cfg.mcpEnabled && bearerPrincipal(session.token) == Pair(session.accountId, session.clientId)) {
                    val message = session.queue.poll(15, TimeUnit.SECONDS)
                    out.write((if (message != null) "event: message\ndata: $message\n\n" else ": keep-alive\n\n").toByteArray())
                    out.flush()
                }
            } finally { sessions.remove(id) }
        })
    }

    private fun version() = try { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "" } catch (_: Exception) { "" }

    // --- the dashboard's API: /api/mcp/… ------------------------------------------------------

    fun api(r: Request, seg: List<String>, fromPeer: Boolean): Response {
        val body by lazy { if (r.method == "POST") r.json() else JSONObject() }
        return when {
            seg == listOf("settings") && r.method == "GET" -> Response.json(settings())
            seg == listOf("settings") && r.method == "POST" -> {
                for (k in listOf("enabled", "allowWrite", "gatewayEnabled")) if (body.has(k) && body.opt(k) !is Boolean) return Response.error(400, "$k must be true or false")
                if (body.has("enabled")) cfg.mcpEnabled = body.getBoolean("enabled")
                if (body.has("allowWrite")) cfg.mcpAllowWrite = body.getBoolean("allowWrite")
                if (body.has("gatewayEnabled")) cfg.mcpGatewayEnabled = body.getBoolean("gatewayEnabled")
                if (body.has("disabled")) {
                    val arr = body.optJSONArray("disabled") ?: return Response.error(400, "disabled must be a list of tool names")
                    val known = McpCore.TOOLS.map { it.name }.toSet()
                    cfg.mcpDisabledTools = (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { name -> name in known } }.toSet()
                }
                if (body.has("rateLimit")) {
                    val n = body.optInt("rateLimit", -1)
                    if (n !in 0..600) return Response.error(400, "Requests per minute must be between 0 and 600")
                    cfg.mcpRateLimit = n
                }
                if (body.has("gatewayPort")) {
                    val n = body.optInt("gatewayPort", -1)
                    if (!PhoneCa.validGatewayPort(n, cfg.sshPort))
                        return Response.error(400, "The gateway port must be between 1024 and 65535 and not 8800, 8801, 8080 or the SSH port")
                    cfg.mcpGatewayPort = n
                }
                // Listener follows the prefs just applied (enabled/port toggles take effect
                // without a restart); a bind failure is named in settings, never a 500 here.
                runCatching { reconcileGatewayListener() }
                Response.json(settings())
            }
            // The token is for this dashboard's user, not for other phones in the cluster.
            seg == listOf("token") && fromPeer -> Response.error(403, "Only this phone's dashboard can see its MCP token")
            seg == listOf("token") && r.method == "GET" -> Response.json(JSONObject().put("token", cfg.mcpToken))
            seg == listOf("token") && r.method == "POST" -> {
                cfg.mcpToken = McpCore.newToken()
                Response.json(JSONObject().put("token", cfg.mcpToken))
            }
            seg == listOf("tokens") && fromPeer -> Response.error(403, "Only this phone's dashboard can manage tokens")
            seg == listOf("tokens") && r.method == "GET" -> Response.json(JSONObject()
                .put("tokens", JSONArray().apply { cfg.scopedTokens.forEach { put(it.json()) } })
                .put("scopes", JSONArray(McpCore.SCOPES)))
            seg == listOf("tokens") && r.method == "POST" -> {
                val label = body.optString("label").trim()
                val project = body.optString("project").trim() // empty = server-wide token
                if (!Regex("^[A-Za-z0-9._-]{1,32}$").matches(label)) return Response.error(400, "Give the token a short name (letters, digits, . _ -)")
                if (project.isNotEmpty()) {
                    if (!ProjectsCore.safeProject(project)) return Response.error(400, "Pick a project from the developer workspace")
                    if (!Projects(ctx, Paths(ctx)).dir(project).isDirectory) return Response.error(404, "There is no project called $project yet")
                }
                val scopes = McpCore.normalizeScopes(body.optJSONArray("scopes"))
                    ?: return Response.error(400, "Scopes must include \"read\" and only known scopes: ${McpCore.SCOPES.joinToString()}")
                if (cfg.scopedTokens.size >= 20) return Response.error(400, "Revoke an old token first (20 at most)")
                val expiresDays = body.optInt("expiresDays", 0).coerceIn(0, 365)
                val expiresAt = if (expiresDays > 0) System.currentTimeMillis() + expiresDays * 86_400_000L else null
                val token = McpCore.newToken()
                if (!cfg.addScopedToken(McpCore.ScopedToken.issue(label, project, token, System.currentTimeMillis(), scopes, expiresAt)))
                    return Response.error(409, "A token with that name already exists")
                auditEvent(r.client, "dashboard", "token.create",
                    JSONObject().put("label", label).put("project", project).put("scopes", JSONArray(scopes)), null)
                Response.json(JSONObject().put("token", token).put("label", label).put("project", project)
                    .put("scopes", JSONArray(scopes)).put("expiresAt", expiresAt ?: JSONObject.NULL))
            }
            // Edit a token's scopes / project / expiry without rotating the secret.
            seg == listOf("tokens", "update") && r.method == "POST" -> {
                val label = body.optString("label").trim()
                val scopes = if (body.has("scopes")) McpCore.normalizeScopes(body.optJSONArray("scopes"))
                    ?: return Response.error(400, "Scopes must include \"read\" and only known scopes: ${McpCore.SCOPES.joinToString()}") else null
                val project = if (body.has("project")) {
                    val p = body.optString("project").trim()
                    if (p.isNotEmpty() && (!ProjectsCore.safeProject(p) || !Projects(ctx, Paths(ctx)).dir(p).isDirectory))
                        return Response.error(400, "Pick an existing project from the developer workspace")
                    p
                } else null
                val clearExpiry = body.optBoolean("clearExpiry", false)
                val expiresAt = if (body.has("expiresDays")) {
                    val d = body.optInt("expiresDays", 0).coerceIn(0, 365)
                    if (d > 0) System.currentTimeMillis() + d * 86_400_000L else null
                } else null
                if (!cfg.updateScopedToken(label, scopes, project, expiresAt, clearExpiry))
                    return Response.error(404, "No such token")
                auditEvent(r.client, "dashboard", "token.update", JSONObject().put("label", label)
                    .put("scopes", scopes?.let { JSONArray(it) } ?: JSONObject.NULL).put("project", project ?: JSONObject.NULL), null)
                Response.json(cfg.scopedTokens.first { it.label == label }.json())
            }
            seg == listOf("tokens", "revoke") && r.method == "POST" -> {
                val label = body.optString("label")
                if (!cfg.removeScopedToken(label)) return Response.error(404, "No such token")
                auditEvent(r.client, "dashboard", "token.revoke", JSONObject().put("label", label), null)
                Response.ok()
            }
            // MCP accounts: same gate as tokens (Dashboard's authorized() session check, plus
            // the fromPeer refusal here). Passwords are hashed by AccountsCore and never
            // stored, returned or audited in plaintext.
            seg == listOf("accounts") && fromPeer -> Response.error(403, "Only this phone's dashboard can manage accounts")
            seg == listOf("accounts", "disable") && fromPeer -> Response.error(403, "Only this phone's dashboard can manage accounts")
            seg == listOf("accounts") && r.method == "GET" -> Response.json(JSONObject()
                .put("accounts", JSONArray().apply { AccountsCore.parseAccounts(cfg.accountsJson).forEach { put(it.json()) } })
                .put("roles", JSONArray(AccountsCore.ROLES)))
            seg == listOf("accounts") && r.method == "POST" -> {
                val name = body.optString("name").trim()
                val role = body.optString("role").trim()
                val password = body.optString("password")
                if (!Regex("^[A-Za-z0-9._-]{1,32}$").matches(name)) return Response.error(400, "Give the account a short name (letters, digits, . _ -)")
                if (role !in AccountsCore.ROLES) return Response.error(400, "Role must be one of: ${AccountsCore.ROLES.joinToString()}")
                if (password.length !in 12..128 || password.any { it.isISOControl() })
                    return Response.error(400, "Use 12–128 characters without control characters")
                // The bearer cap (AuthSecurity.bearer) is 128 characters for the whole credential.
                if ((AccountsCore.ACCOUNT_PREFIX + name + ":" + password).length > 128)
                    return Response.error(400, "That name and password are too long for an MCP bearer token (128 characters at most)")
                synchronized(accountsLock) {
                    val accounts = AccountsCore.parseAccounts(cfg.accountsJson)
                    if (accounts.any { it.name.equals(name, ignoreCase = true) })
                        Response.error(400, "An account with that name already exists")
                    else {
                        var id = "acct-" + ByteArray(16).also(rnd::nextBytes).joinToString("") { "%02x".format(it) }
                        while (accounts.any { it.id == id })
                            id = "acct-" + ByteArray(16).also(rnd::nextBytes).joinToString("") { "%02x".format(it) }
                        val account = AccountsCore.newAccount(id, name, password, role)
                        cfg.accountsJson = AccountsCore.accountsToJson(accounts + account)
                        auditEvent(r.client, "dashboard", "account.create",
                            JSONObject().put("name", account.name).put("role", account.role).put("id", account.id), null)
                        Response.json(account.json())
                    }
                }
            }
            seg == listOf("accounts", "disable") && r.method == "POST" -> {
                val name = body.optString("name").trim()
                synchronized(accountsLock) {
                    val accounts = AccountsCore.parseAccounts(cfg.accountsJson)
                    val idx = accounts.indexOfFirst { it.name.equals(name, ignoreCase = true) }
                    if (idx < 0) Response.error(404, "No such account")
                    else {
                        val updated = accounts[idx].copy(disabled = true, version = accounts[idx].version + 1)
                        cfg.accountsJson = AccountsCore.accountsToJson(
                            accounts.toMutableList().also { it[idx] = updated })
                        auditEvent(r.client, "dashboard", "account.disable",
                            JSONObject().put("name", updated.name), null)
                        Response.json(updated.json())
                    }
                }
            }
            // Phone CA administration (see PhoneCa): same gate as tokens/accounts — this
            // phone's dashboard session only, never a cluster peer. The CA key never leaves
            // the phone; issuance returns only the signed certificate.
            seg == listOf("ca", "status") && fromPeer -> Response.error(403, "Only this phone's dashboard can see its CA status")
            seg == listOf("ca", "issue") && fromPeer -> Response.error(403, "Only this phone's dashboard can issue certificates")
            seg == listOf("ca", "revoke") && fromPeer -> Response.error(403, "Only this phone's dashboard can revoke certificates")
            seg == listOf("ca", "status") && r.method == "GET" -> Response.json(caStatus())
            seg == listOf("ca", "issue") && r.method == "POST" -> caIssue(r, body)
            seg == listOf("ca", "revoke") && r.method == "POST" -> {
                val fingerprint = body.optString("fingerprint").trim()
                if (fingerprint.isEmpty()) return Response.error(400, "fingerprint is required")
                if (!phoneCa.revoke(fingerprint)) return Response.error(404, "No issued certificate with that fingerprint")
                auditEvent(r.client, "dashboard", "ca.revoke", JSONObject().put("fingerprint", fingerprint), null)
                Response.json(caStatus())
            }
            seg == listOf("audit") && r.method == "GET" ->
                Response.json(JSONObject().put("entries", auditTail((r.query["limit"]?.toIntOrNull() ?: 100).coerceIn(1, 1000))))
            seg == listOf("audit", "verify") && r.method == "GET" -> Response.json(verifyAudit())
            seg == listOf("audit", "checkpoint") && r.method == "GET" -> auditCheckpoint(r, append = false, fromPeer = fromPeer)
            seg == listOf("audit", "checkpoint") && r.method == "POST" -> auditCheckpoint(r, append = true, fromPeer = fromPeer)
            seg == listOf("audit", "checkpoint", "export") && r.method == "POST" -> auditCheckpointExport(r, body, fromPeer = fromPeer)
            seg == listOf("audit", "checkpoint", "anchors") && r.method == "GET" -> auditCheckpointAnchors()
            seg == listOf("audit", "checkpoint", "anchor") && r.method == "POST" -> auditCheckpointAnchor(r, body, fromPeer = fromPeer)
            seg == listOf("audit", "stream") && r.method == "GET" -> auditStream(r)
            // The dashboard's test console: read-only tools really run; changing tools are only validated.
            seg == listOf("test") && r.method == "POST" -> {
                if (fromPeer) return Response.error(403, "Only this phone's dashboard can test tools")
                val name = body.optString("name")
                val tool = McpCore.TOOLS.firstOrNull { it.name == name } ?: return Response.error(404, "No such tool")
                if (tool.name in cfg.mcpDisabledTools) return Response.error(403, "That tool is switched off in the permission matrix")
                val args = body.optJSONObject("args") ?: JSONObject()
                McpCore.validate(tool.schema, args)?.let { return Response.error(400, it) }
                if (tool.write) return Response.json(JSONObject().put("ok", true).put("dryRun", true)
                    .put("result", "The arguments are valid. Tools that change the phone are not run from the test console; approve them in the agent or call them from a client."))
                try { Response.json(JSONObject().put("ok", true).put("result", runTool(tool, args, r.client, "test"))) }
                catch (e: Exception) { Response.json(JSONObject().put("ok", false).put("error", e.message ?: "The tool failed")) }
            }
            seg == listOf("agent") && r.method == "POST" -> agent(body, r.client)
            seg == listOf("agent", "pending") && r.method == "GET" ->
                Response.json(JSONObject().put("pending", JSONArray().apply { pendingList().forEach { put(it.json()) } }))
            seg == listOf("agent", "approve") && r.method == "POST" -> {
                val p = takePending(body.optString("id")) ?: return Response.error(404, "That action is gone; ask the agent again")
                try {
                    Response.json(JSONObject().put("ok", true).put("id", p.id).put("name", p.tool.name)
                        .put("result", runTool(p.tool, p.args, r.client, "agent (approved)")))
                } catch (e: Exception) {
                    Response.json(JSONObject().put("ok", false).put("id", p.id).put("name", p.tool.name).put("error", e.message ?: "Failed"))
                }
            }
            seg == listOf("agent", "reject") && r.method == "POST" -> {
                val p = takePending(body.optString("id")) ?: return Response.error(404, "That action is gone")
                record(r.client, "agent", p.tool.name, p.args, "rejected by the user")
                Response.ok()
            }
            else -> Response.error(404, "No such MCP endpoint")
        }
    }

    private fun settings(): JSONObject {
        val port = cfg.dashboardPort
        val hosts = Device(ctx).ips.map { if (':' in it) "[$it]" else it }
        val dns = if (cfg.tailscaleEnabled) {
            runCatching { Tailscale(Paths(ctx), cfg).status().optString("dnsName") }.getOrDefault("")
        } else ""
        val tailscaleUrl = McpCore.tailscaleUrl(dns, cfg.tailscaleServe, port)
        return JSONObject()
            .put("enabled", cfg.mcpEnabled)
            .put("allowWrite", cfg.mcpAllowWrite)
            .put("gatewayEnabled", cfg.mcpGatewayEnabled)
            .put("gatewayPort", cfg.mcpGatewayPort)
            .put("gatewayListener", gatewayListenerStatus())
            .put("caFingerprint", runCatching { phoneCa.peekFingerprint() }.getOrNull() ?: JSONObject.NULL)
            .put("versions", JSONArray(McpCore.VERSIONS))
            .put("urls", JSONArray(hosts.map { "http://$it:$port/mcp" }))
            .put("sseUrls", JSONArray(hosts.map { "http://$it:$port/mcp/sse" }))
            .put("tailscaleUrl", tailscaleUrl ?: JSONObject.NULL)
            .put("projectTokens", JSONArray().apply { cfg.scopedTokens.forEach { put(it.json()) } })
            .put("scopes", JSONArray(McpCore.SCOPES))
            .put("disabled", JSONArray(cfg.mcpDisabledTools.toList()))
            .put("rateLimit", cfg.mcpRateLimit)
            .put("tools", JSONArray().apply { McpCore.TOOLS.forEach { put(JSONObject().put("name", it.name).put("title", it.title)
                .put("description", it.description).put("write", it.write).put("enabled", it.name !in cfg.mcpDisabledTools)
                .put("schema", it.schema)) } })
    }

    // --- tools ------------------------------------------------------------------------------

    /** Runs [tool] and writes the audit line; throws when it fails. */
    fun runTool(tool: McpCore.Tool, args: JSONObject, client: String, via: String, scoped: McpCore.ScopedToken? = null): String = try {
        if (tool.name in cfg.mcpDisabledTools) throw McpCore.ToolError("This tool is switched off in the MCP permissions")
        val project = scoped?.project?.ifEmpty { null }
        if (scoped != null && !McpCore.toolAllowed(tool, scoped.scopes.toSet(), project)) {
            val missing = McpCore.missingScope(tool, scoped.scopes.toSet())
            record(client, via, tool.name, args, "denied: token \"${scoped.label}\" lacks scope \"$missing\"")
            throw McpCore.ToolError("This token can't use ${tool.name} (it needs the \"$missing\" scope)")
        }
        if (project != null) args.put("project", project)
        exec(tool, args, confined = scoped != null).also { record(client, via, tool.name, args, null) }
    } catch (e: Exception) {
        record(client, via, tool.name, args, e.message ?: e.javaClass.simpleName)
        throw e
    }

    private fun exec(tool: McpCore.Tool, a: JSONObject, confined: Boolean = false): String = when (tool.name) {
        "get_status" -> call("GET", "/api/status")
        "list_services" -> call("GET", "/api/services")
        "get_service_logs" -> {
            val o = JSONObject(call("GET", "/api/services/${a.getString("name")}/logs"))
            val lines = o.optJSONArray("lines") ?: JSONArray()
            val n = a.optInt("lines", 50)
            (maxOf(0, lines.length() - n) until lines.length()).joinToString("\n") { lines.getString(it) }.ifEmpty { "(no output yet)" }
        }
        "restart_service" -> call("POST", "/api/services/${a.getString("name")}/restart").let { "Restarted ${a.getString("name")}" }
        "list_modules" -> {
            val o = JSONObject(call("GET", "/api/modules"))
            JSONArray().apply {
                for (group in listOf("core", "apps")) o.optJSONArray(group)?.let { list ->
                    for (i in 0 until list.length()) {
                        val m = list.getJSONObject(i)
                        put(JSONObject().put("id", m.optString("id")).put("name", m.optString("name")).put("kind", m.optString("kind"))
                            .put("installed", m.optBoolean("installed")).put("enabled", m.optBoolean("enabled"))
                            .put("state", m.optString("state")).put("port", m.optInt("port")))
                    }
                }
            }.toString()
        }
        "list_deployments" -> call("GET", "/api/deploys")
        "redeploy" -> call("POST", "/api/deploys/${a.getString("id")}/redeploy").let { "Redeploying ${a.getString("id")}; check list_deployments for progress" }
        "list_files" -> {
            val root = a.optString("root")
            if (root.isEmpty()) call("GET", "/api/files") else call("GET", "/api/files/$root", mapOf("path" to a.optString("path")))
        }
        "read_text_file" -> readText(a.getString("root"), a.getString("path"), a.optInt("maxBytes", 65536))
        "wake_on_lan" -> wake(a.getString("device"))
        "network_info" -> networkInfo().toString()
        "get_diagnostics" -> diagnostics()
        "get_settings" -> call("GET", "/api/settings")
        "get_jobs" -> call("GET", "/api/job")
        "get_audit_log" -> call("GET", "/api/mcp/audit", mapOf("limit" to a.optInt("limit", 50).toString()))
        "verify_audit_log" -> call("GET", "/api/mcp/audit/verify")
        "telemetry_report" -> TelemetryService.reportJson(ctx, a)
        "list_updates" -> {
            val app = JSONObject(call("GET", "/api/update", mapOf("refresh" to "1")))
            val mods = JSONObject(call("GET", "/api/modules"))
            val outdated = JSONArray()
            mods.optJSONArray("apps")?.let { list ->
                for (i in 0 until list.length()) {
                    val m = list.getJSONObject(i)
                    val u = m.optJSONObject("update") ?: continue
                    if (u.optString("status") == "outdated") {
                        outdated.put(JSONObject().put("id", m.optString("id")).put("name", m.optString("name"))
                            .put("installed", u.optString("installedVersion")).put("available", u.optString("availableVersion")))
                    }
                }
            }
            JSONObject()
                .put("app", JSONObject().put("installed", app.optString("version")).put("available", app.optBoolean("available"))
                    .put("latest", app.optJSONObject("latest")?.optString("version") ?: JSONObject.NULL))
                .put("modules", outdated)
                .toString()
        }
        "module_action" -> {
            val id = a.getString("id")
            val action = a.getString("action")
            call("POST", "/api/modules/$id/$action")
            "$action requested for $id; jobs run one at a time, watch list_modules for the result"
        }
        // Phase 2 Slice 3: OpenCode lifecycle through MCP (REQ-20261228-006).
        "opencode_status" -> call("GET", "/api/opencode/status")
        "opencode_catalog" -> call("GET", "/api/opencode/catalog")
        "opencode_start" -> { call("POST", "/api/opencode/start"); "OpenCode start requested (audited); watch opencode_status for the result" }
        "opencode_stop" -> { call("POST", "/api/opencode/stop"); "OpenCode stop requested (audited); watch opencode_status for the result" }
        "restart_server" -> { call("POST", "/api/server/restart"); "Server restarting; services come back in a few seconds" }
        "encrypted_dns" -> when (val action = a.getString("action")) {
            "status" -> call("GET", "/api/adguard/tls")
            "enable" -> call("POST", "/api/adguard/tls/enable")
            "disable" -> call("POST", "/api/adguard/tls/disable")
            else -> throw McpCore.ToolError("Unknown action $action")
        }
        "set_settings" -> {
            val body = JSONObject()
            for (k in listOf("autostart", "sshPort", "appsDns")) if (a.has(k)) body.put(k, a.get(k))
            call("POST", "/api/settings", body = body)
            "Settings saved"
        }
        "set_update_prefs" -> {
            val body = JSONObject()
            for (k in listOf("channel", "checkEveryHours", "notify", "autoDownload", "autoInstall", "checkOnStart", "checkOnWifi", "wifiOnly", "keepApk", "sound"))
                if (a.has(k)) body.put(k, a.get(k))
            call("POST", "/api/update/prefs", body = body)
            "Update preferences saved"
        }
        "get_config" -> call("GET", "/api/settings")
        "set_config" -> {
            val body = JSONObject()
            val sections = listOf("dashboard", "updates", "network", "ha", "modules", "deployments", "shizuku", "backup", "security", "notification", "omniroute", "autoUpdate", "custom")
            for (section in sections) {
                val sec = a.optJSONObject(section)
                if (sec != null) body.put(section, sec)
            }
            call("POST", "/api/settings", body = body)
            "Configuration updated"
        }
        "ha_status" -> call("GET", "/api/ha")
        // Full membersJson (live probe, candidate addresses, lastSeen age, last errors) —
        // the same payload the dashboard cluster page shows, not a probe-less snapshot.
        "cluster_status" -> call("GET", "/api/cluster")
        "ha_analyze" -> call("GET", "/api/ha/analyze")
        "ha_recommend" -> call("GET", "/api/ha/recommend", mapOf("focus" to a.optString("focus", "all")))
        "set_ha" -> {
            call("POST", "/api/ha", body = JSONObject().put("id", a.getString("id")).put("on", a.optBoolean("on", true)))
            "High availability " + (if (a.optBoolean("on", true)) "enabled" else "disabled") + " for ${a.getString("id")}"
        }
        "set_ha_single_active" -> {
            call("POST", "/api/ha", body = JSONObject().put("singleActive", a.getBoolean("on")))
            "Single-active failover " + (if (a.getBoolean("on")) "on" else "off")
        }
        "power_status" -> call("GET", "/api/power")
        "set_power_profile" -> {
            call("POST", "/api/power/apply", body = JSONObject().put("profile", a.getString("profile")))
            "Power profile set to ${a.getString("profile")}"
        }
        "app_usage" -> call("GET", "/api/power/apps")
        "app_control" -> {
            call("POST", "/api/power/app", body = JSONObject().put("package", a.getString("package")).put("action", a.getString("action")))
            "${a.getString("action")} requested for ${a.getString("package")}; check app_usage for the result"
        }
        "shizuku_status" -> call("GET", "/api/shizuku")
        "shizuku_grant" -> {
            call("POST", "/api/shizuku/grant")
            "Shizuku permission dialog requested on the phone"
        }
        "install_apk" -> installApkTool(a)
        "shizuku_shell" -> shizukuShellTool(a)
        "adb_shell" -> adbShell(a)
        "device_admin" -> {
            val action = a.getString("action")
            if (action == "status") call("GET", "/api/phone/admin")
            else {
                val body = JSONObject().put("action", action)
                if (a.has("password")) body.put("password", a.getString("password"))
                if (a.has("confirm")) body.put("confirm", a.getString("confirm"))
                call("POST", "/api/phone/admin", body = body)
            }
        }
        "backup_status" -> call("GET", "/api/backup/status")
        "backup_make" -> {
            call("POST", "/api/backup/prepare")
            "Backup started; poll backup_status for its percentage"
        }
        "emergency" -> {
            val action = a.getString("action")
            val path = if (action == "status") "/api/emergency"
            else if (action == "exit-safe-mode") "/api/emergency/safe-mode/exit"
            else "/api/emergency/$action"
            call(if (action == "status") "GET" else "POST", path)
        }
        "rag_status" -> call("GET", "/api/rag/status")
        "rag_sources" -> call("GET", "/api/rag/sources")
        "rag_query" -> call("POST", "/api/rag/query", body = a)
        "rag_ingest" -> call("POST", "/api/rag/ingest", body = a)
        "rag_delete" -> call("POST", "/api/rag/delete", body = a)
        // Voice Gateway (TinyASR / VOICEAI)
        "voice_transcribe" -> call("POST", "/api/ai/voice/transcribe", body = a)
        "voice_gateway_status" -> call("GET", "/api/ai/voice/status")
        "voice_models" -> call("GET", "/api/ai/voice/packs")
        "ai_governor_status" -> call("GET", "/api/ai/governor")
        "ai_governor_configure" -> call("POST", "/api/ai/governor/settings", body = JSONObject().put("settings", a))
        "list_projects" -> projects.list().toString()
        "list_project_files" -> projects.listDir(a.getString("project"), a.optString("path")).toString()
        "read_project_file" -> projects.read(
            a.getString("project"), a.getString("path"), a.optLong("offset", 0), a.optInt("maxBytes", 65536),
        ).toString()
        "write_project_file" -> projects.write(
            a.getString("project"), a.getString("path"), a.getString("content"), a.optBoolean("append", false),
        ).toString()
        "apply_patch" -> projects.patch(
            a.getString("project"), a.getString("path"), a.getString("oldText"), a.getString("newText"),
        ).toString()
        "search_project" -> projects.search(a.getString("project"), a.getString("query"), a.optInt("maxResults", 100)).toString()
        "run_command" -> projects.exec(
            a.optString("project").ifBlank { "scratch" }, a.getString("command"),
            if (a.has("timeoutSec")) a.optLong("timeoutSec", 120) else a.optLong("timeout", 120), confined,
        ).toString()
        "git" -> projects.git(
            a.getString("project"), a.getString("action"), a.optString("args"), confined = confined,
        ).toString()
        else -> throw McpCore.ToolError("Unknown tool ${tool.name}")
    }

    /**
     * install_apk: the generalized staged-APK endpoint over Shizuku. The path must be a
     * shared-storage `.apk` ([ShizukuShellCore.normalizeSharedApkPath]); mode=fresh reads
     * the package from the APK archive itself and uninstalls it (through the allowlist
     * validator) before reinstalling, so a stale install with leftover state cannot shadow
     * the new build. Scope (write+shell) is enforced by runTool before dispatch, and the
     * call is audit-recorded there like every tool.
     */
    private fun installApkTool(a: JSONObject): String {
        val path = ShizukuShellCore.normalizeSharedApkPath(a.optString("path"))
            ?: throw McpCore.ToolError("path must be an absolute .apk in shared storage (/sdcard/... or /storage/emulated/0/...)")
        val mode = a.optString("mode", "replace")
        if (mode !in setOf("replace", "fresh")) throw McpCore.ToolError("mode must be replace or fresh")
        val file = java.io.File(path)
        if (!file.isFile) throw McpCore.ToolError("No APK file at $path")
        if (!ShizukuBridge.ready()) {
            return JSONObject().put("ok", false).put("ready", false)
                .put("error", "Shizuku isn't connected or not granted; install Shizuku, start it, and grant Phone Server permission")
                .toString()
        }
        var pkg: String? = null
        if (mode == "fresh") {
            pkg = runCatching { ctx.packageManager.getPackageArchiveInfo(path, 0)?.packageName }.getOrNull()
                ?.takeIf { ShizukuShellCore.isPackage(it) }
                ?: throw McpCore.ToolError("Could not read a package name from $path; refusing a fresh install")
            val uninstall = ShizukuShellCore.validate("pm uninstall $pkg")
            val r = ShizukuBridge.exec(uninstall.command!!)
            if (r != null && !r.ok && !r.output.contains("not installed", ignoreCase = true)) {
                return JSONObject().put("ok", false).put("ready", true).put("mode", mode).put("package", pkg)
                    .put("error", "fresh uninstall failed: ${r.output.take(300)}").toString()
            }
        }
        val error = ShizukuBridge.installApk(file)
        return JSONObject().put("ok", error == null).put("ready", true).put("mode", mode)
            .apply { pkg?.let { put("package", it) } }
            .apply { error?.let { put("error", it) } }
            .toString()
    }

    /**
     * shizuku_shell: one allowlisted command as the Shizuku shell user. Validation is
     * [ShizukuShellCore] (the exec path is `sh -c`, so the allowlist is the boundary);
     * anything outside it throws ToolError, which runTool audit-records with the reason.
     * Output is capped at 64 KiB like adb_shell.
     */
    private fun shizukuShellTool(a: JSONObject): String {
        val verdict = ShizukuShellCore.validate(a.optString("command"))
        if (!verdict.ok) {
            throw McpCore.ToolError("refused (${verdict.reason}): command is outside the Shizuku allowlist")
        }
        val command = verdict.command!!
        if (!ShizukuBridge.ready()) {
            return JSONObject().put("ok", false).put("ready", false).put("command", command)
                .put("error", "Shizuku isn't connected or not granted; install Shizuku, start it, and grant Phone Server permission")
                .toString()
        }
        val timeoutMs = a.optLong("timeoutMs", McpCore.ADB_SHELL_DEFAULT_TIMEOUT_MS).coerceIn(1_000, McpCore.ADB_SHELL_MAX_TIMEOUT_MS)
        val result = ShizukuBridge.exec(command, timeoutMs)
            ?: return JSONObject().put("ok", false).put("ready", true).put("command", command)
                .put("error", "Shizuku stopped between the readiness check and the run; the command did not run")
                .toString()
        val output = result.output.take(McpCore.ADB_SHELL_MAX_OUTPUT_CHARS)
        return JSONObject().put("ok", result.ok).put("ready", true).put("exit", result.exit)
            .put("command", command).put("output", output)
            .put("truncated", result.output.length > output.length)
            .toString()
    }

    /**
     * adb_shell: one shell command over the paired local ADB connection, fail-closed and
     * honest about what the bridge can claim today (see LocalAdbBridge): not ready (the
     * device-local enable pref off, or not paired) runs nothing and says so, ready but a
     * null bridge result (disconnected/backing off) says so too, and a returned result's
     * ok is the bridge's own — exit is unknown (-1) over the shell-v1 stream, so ok is
     * false and exitKnown is false until exit semantics land with pairing. Enablement is
     * device-local only: [LocalAdbBridge.ready] reads the on-phone pref + stored pairing,
     * nothing remote can set it. Audit: flows through [runTool]'s record() exactly like
     * run_command — the command is logged summarized (at most 80 chars per value, 300
     * total, AuditCore.redact); no new field is written here.
     */
    private fun adbShell(a: JSONObject): String {
        val command = a.optString("command")
        McpCore.adbShellCommandError(command)?.let { throw McpCore.ToolError(it) }
        val timeoutMs = McpCore.adbShellTimeoutMs(
            a.optLong("timeoutMs", McpCore.ADB_SHELL_DEFAULT_TIMEOUT_MS))
        if (!LocalAdbBridge.ready(ctx)) {
            return JSONObject()
                .put("ok", false)
                .put("ready", false)
                .put("error", "Local ADB is not paired/enabled on this phone")
                .toString()
        }
        val result = LocalAdbBridge.exec(ctx, command, timeoutMs)
            ?: return JSONObject()
                .put("ok", false)
                .put("ready", true)
                .put("exitKnown", false)
                .put("error", "Local ADB is paired and enabled but not connected right now; the command did not run")
                .toString()
        return McpCore.adbShellResult(result.ok, result.exit, result.output).toString()
    }

    /** The native binaries and the exact tailscaled command/env, for debugging a regression. */
    private fun diagnostics(): String {
        val paths = Paths(ctx)
        val lib = java.io.File(paths.libDir, "libtailscaled.so")
        val marker = try {
            val bytes = lib.inputStream().use { it.readBytes() }
            val needle = "TS_LOCAL_PORT_MAP".toByteArray()
            if (bytes.size < needle.size) false
            else (0..(bytes.size - needle.size)).any { i -> needle.indices.all { bytes[i + it] == needle[it] } }
        } catch (_: Exception) { false }
        val spec = ServerService.supervisor?.daemons?.firstOrNull { it.spec.name == "tailscaled" }?.spec
        return JSONObject()
            .put("version", runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "")
            .put("lib", lib.path).put("libBytes", lib.length()).put("patched", marker)
            .put("dnsPort", Tailscale.DNS_PORT)
            .put("command", JSONArray(spec?.command ?: emptyList<String>()))
            .put("env", JSONObject(spec?.env ?: emptyMap<String, String>()))
            .toString()
    }

    /** A request to the dashboard's API, as the logged-in user would make it. */
    private fun call(method: String, path: String, query: Map<String, String> = emptyMap(), body: JSONObject? = null): String {
        val bytes = body?.toString()?.toByteArray() ?: ByteArray(0)
        val res = api(Request(method, path, query, mapOf("host" to "localhost"), ByteArrayInputStream(bytes), bytes.size.toLong(), "mcp", internal = true))
        val text = res.stream?.let { s -> ByteArrayOutputStream().also(s).toString("UTF-8") } ?: String(res.body, Charsets.UTF_8)
        if (res.status >= 400) throw McpCore.ToolError(try { JSONObject(text).optString("error") } catch (_: Exception) { "" }.ifEmpty { "Failed (HTTP ${res.status})" })
        return text
    }

    /** The start of a text file, with the file browser's rules for what is inside a location. */
    private fun readText(rootId: String, path: String, max: Int): String {
        val root = files.roots().firstOrNull { it.id == rootId } ?: throw McpCore.ToolError("No location $rootId; see list_files")
        val f = files.resolve(root, path, follow = true) ?: throw McpCore.ToolError("That path is outside ${root.label}")
        if (!f.isFile) throw McpCore.ToolError("No file $path")
        val bytes = f.inputStream().use { input ->
            val buf = ByteArray(minOf(max.toLong(), f.length()).toInt())
            var n = 0
            while (n < buf.size) { val k = input.read(buf, n, buf.size - n); if (k < 0) break; n += k }
            buf.copyOf(n)
        }
        if (bytes.contains(0)) throw McpCore.ToolError("$path looks like a binary file")
        val text = String(bytes, Charsets.UTF_8)
        return if (f.length() > bytes.size) "$text\n[showing the first ${bytes.size} of ${f.length()} bytes]" else text
    }

    private fun wake(device: String): String {
        if (!cfg.wolEnabled) throw McpCore.ToolError("Wake on LAN is off; turn it on in Modules")
        val list = try { JSONArray(File(ctx.filesDir, "wol.json").readText()) } catch (_: Exception) { JSONArray() }
        val d = (0 until list.length()).map { list.getJSONObject(it) }
            .firstOrNull { it.optString("id") == device || it.optString("name").equals(device.trim(), ignoreCase = true) }
            ?: throw McpCore.ToolError("No saved device called $device")
        call("POST", "/api/wol/wake", body = JSONObject().put("id", d.getString("id")))
        return "Sent the wake packet to ${d.optString("name")} (${d.optString("mac")})"
    }

    private fun networkInfo(): JSONObject {
        val interfaces = JSONArray()
        try {
            NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }.forEach { n ->
                val addrs = n.inetAddresses.toList().filter { !(it is Inet6Address && it.isLinkLocalAddress) }.mapNotNull { it.hostAddress?.substringBefore('%') }
                if (addrs.isNotEmpty()) interfaces.put(JSONObject().put("name", n.name).put("addresses", JSONArray(addrs)))
            }
        } catch (_: Exception) {}
        return JSONObject()
            .put("interfaces", interfaces)
            .put("ips", JSONArray(Device(ctx).ips))
            .put("dashboardPort", cfg.dashboardPort).put("sshPort", cfg.sshPort).put("webPort", cfg.webPort)
            .put("tailscale", JSONObject().put("enabled", cfg.tailscaleEnabled).put("hostname", cfg.tailscaleHostname).put("serve", cfg.tailscaleServe))
            .put("cloudflareTunnel", cfg.tunnelToken.isNotEmpty() && !cfg.isDisabled("tunnel"))
    }

    // --- the audit log ----------------------------------------------------------------------

    /** One audit line, also used by the dashboard for non-MCP security events (token lifecycle, cluster exec). */
    fun auditEvent(client: String, via: String, tool: String, args: JSONObject, error: String? = null) =
        record(client, via, tool, args, error)

    /** Last-used stamps are persisted at most once a minute per token. */
    private val lastUsedPersist = ConcurrentHashMap<String, Long>()

    private fun touchScoped(label: String) {
        val now = System.currentTimeMillis()
        if (now - (lastUsedPersist[label] ?: 0L) >= 60_000) {
            lastUsedPersist[label] = now
            cfg.updateScopedToken(label, lastUsed = now)
        }
    }

    // Hash-chain state for AuditCore (see record): last chained hash + next id, recovered
    // from the log's tail on first use so the chain survives process restarts.
    private var auditPrevHash: String? = null
    private var auditNextId = 1L
    private var auditChainReady = false

    /** Cached checkpoint signing key (see [checkpointKeyBytes]); filled under the audit lock. */
    @Volatile private var checkpointKey: ByteArray? = null

    /** Recovers [auditPrevHash]/[auditNextId] from the last chained line already in the log. */
    private fun initAuditChain() {
        if (auditChainReady) return
        auditChainReady = true
        try {
            val lines = audit.readLines()
            for (i in lines.indices.reversed()) {
                val o = try { JSONObject(lines[i]) } catch (_: Exception) { null } ?: continue
                val hash = o.optString("hash")
                if (hash.isNotEmpty()) {
                    auditPrevHash = hash
                    auditNextId = o.optLong("id", 0L) + 1L
                    return
                }
            }
        } catch (_: Exception) {}
    }

    @Synchronized private fun record(client: String, via: String, tool: String, args: JSONObject, error: String?) {
        try {
            audit.parentFile?.mkdirs()
            if (audit.length() > AUDIT_BYTES) {
                audit.renameTo(File(audit.path + ".1"))
                // The rotated file starts a fresh chain (GENESIS/id 1) so this file verifies alone.
                auditPrevHash = null; auditNextId = 1L; auditChainReady = true
            }
            initAuditChain()
            val now = System.currentTimeMillis()
            val argsText = AuditCore.redact(McpCore.summarize(args))
            val errorText = error?.let { AuditCore.redact(it.take(300)) }
            val detail = if (errorText != null) "$argsText ERROR: $errorText" else argsText
            val prevHash = auditPrevHash ?: AuditCore.GENESIS
            val id = auditNextId
            val hash = AuditCore.hashOf(prevHash, now, client, tool, via, detail)
            // Legacy fields (time/client/via/tool/args/ok/error) stay for the dashboard and
            // get_audit_log consumers; AuditCore fields (id/at/actor/action/target/detail/
            // prevHash/hash) are added so the line is part of a tamper-evident chain.
            val line = JSONObject().put("time", now).put("client", client).put("via", via).put("tool", tool)
                .put("args", argsText).put("ok", error == null)
                .put("id", id).put("at", now).put("actor", client).put("action", tool).put("target", via)
                .put("detail", detail).put("prevHash", prevHash).put("hash", hash)
                .apply { errorText?.let { put("error", it) } }
            audit.appendText(line.toString() + "\n")
            auditPrevHash = hash; auditNextId = id + 1L
        } catch (_: Exception) {}
    }

    /**
     * Recomputes the audit hash chain from the log file. Returns `{ok, entries, brokenAt,
     * entriesChecked}`: `ok` only when every non-blank line parses as a chained entry and
     * [AuditCore.verify] passes; `brokenAt` is the id of the first entry that breaks the chain
     * (for a malformed line, its id if readable else the next expected id), or -1 when intact;
     * `entries` is the number of chained entries parsed; `entriesChecked` is how many were
     * examined up to the first break (all of them when intact).
     */
    @Synchronized fun verifyAudit(): JSONObject {
        val lines = try { audit.readLines() } catch (_: Exception) { emptyList() }
        val v = AuditCore.verifyLines(lines)
        return JSONObject().put("ok", v.ok).put("entries", v.entries)
            .put("brokenAt", v.brokenAt)
            .put("entriesChecked", v.entriesChecked)
            .put("legacySkipped", v.legacySkipped)
    }

    /** The chained [AuditCore.Entry]s in the current log file, in order; pre-chain legacy lines are skipped. */
    @Synchronized private fun auditEntries(): List<AuditCore.Entry> {
        val lines = try { audit.readLines() } catch (_: Exception) { emptyList() }
        val out = mutableListOf<AuditCore.Entry>()
        for (line in lines) {
            if (line.isBlank()) continue
            val obj = try { JSONObject(line) } catch (_: Exception) { null } ?: continue
            if (!obj.has("hash")) continue
            val entry = try { AuditCore.fromJson(obj) } catch (_: Exception) { null } ?: continue
            out += entry
        }
        return out
    }

    /** The current chained-entry count, for ServerService's periodic-export staleness gate. */
    internal fun auditEntryCount(): Int = auditEntries().size

    /**
     * The device key signing audit checkpoints: 32 random bytes generated once and kept in a
     * [SecretStore] (AndroidKeyStore-encrypted at rest, the same storage Config uses for the
     * dashboard password and tokens). Null when the secret cannot be read or created (keystore
     * unreadable): checkpoints then ship unsigned (`signed:false`) rather than falling back to
     * plaintext storage. Only called under the audit lock, so generation is serialized. The
     * key never leaves the phone: a signature proves a checkpoint was produced with this
     * device's key, it is not verifiable by a third party without the key, and rotating or
     * deleting the stored secret invalidates signatures made with the old key.
     */
    private fun checkpointKeyBytes(): ByteArray? {
        checkpointKey?.let { return it }
        return try {
            val prefs = ctx.getSharedPreferences("config", Context.MODE_PRIVATE)
            val store = SecretStore(prefs)
            if (store.unreadable(AUDIT_CHECKPOINT_KEY)) return null
            val stored = store.get(AUDIT_CHECKPOINT_KEY)
            // SecretStore falls back to plaintext when the keystore cannot seal; a signing key
            // must never rest in plaintext, so refuse (and drop any plaintext copy) instead.
            if (prefs.getString(AUDIT_CHECKPOINT_KEY, null) != null) {
                store.remove(AUDIT_CHECKPOINT_KEY)
                return null
            }
            val existing = stored
                ?.takeIf { it.length == 64 && it.all { c -> c in '0'..'9' || c in 'a'..'f' || c in 'A'..'F' } }
                ?.let { hex -> ByteArray(32) { i ->
                    ((Character.digit(hex[2 * i], 16) shl 4) + Character.digit(hex[2 * i + 1], 16)).toByte()
                } }
            val key = existing ?: ByteArray(32).also { rnd.nextBytes(it) }
            if (existing == null) {
                store.put(AUDIT_CHECKPOINT_KEY, key.joinToString("") { "%02x".format(it) })
                if (prefs.getString("$AUDIT_CHECKPOINT_KEY.enc", null) == null) {
                    store.remove(AUDIT_CHECKPOINT_KEY)
                    return null
                }
            }
            checkpointKey = key
            key
        } catch (_: Exception) { null }
    }

    /**
     * The signed checkpoint anchor over [entries] at [at]: root/head/signature shared by
     * [auditCheckpoint] and the off-phone export ([auditCheckpointExport]), so both commit
     * to exactly the same checkpoint. Runs under the audit lock (see [checkpointKeyBytes]).
     */
    @Synchronized private fun checkpointAnchor(entries: List<AuditCore.Entry>, at: Long = System.currentTimeMillis()): AuditCore.Anchor =
        AuditCore.anchorOf(entries, at, checkpointKeyBytes(), AuditCore.ANCHOR_SOURCE_LOCAL)

    /**
     * `GET|POST /api/mcp/audit/checkpoint`: a signed checkpoint over the audit chain —
     * `{entries, root, head, at, signed, signature, signing, index, entryId, leafHash,
     * inclusionProof}`, where root is the RFC 6962-style [AuditCore.merkleRoot] over the
     * chained entries currently in the log file and head is the last entry's hash ([AuditCore.GENESIS]
     * when empty). The inclusion proof covers the entry at `?index=` (0-based, default the last).
     * POST first computes the same checkpoint, then appends it to the log as an
     * `audit_checkpoint` entry whose detail carries that root + count + head — so the
     * checkpoint entry itself extends the chain, the returned root covers only entries before
     * it, and the next GET returns a different root that includes the checkpoint entry; the
     * response adds `checkpointEntryId` for the appended entry. Signing is HMAC-SHA256 over
     * `root|count|head` with the device key from [checkpointKeyBytes] (`signed:false`,
     * `signature:null` when no key is available). Covers the current log file only: after the
     * log rotates to a fresh chain (see [record]) earlier entries are no longer under the root,
     * so checkpoints must be exported off-phone before rotation to anchor them (roadmap item).
     */
    @Synchronized private fun auditCheckpoint(r: Request, append: Boolean, fromPeer: Boolean): Response {
        val entries = auditEntries()
        val requested = r.query["index"]
        val index = if (requested == null) entries.lastIndex else requested.toIntOrNull()
            ?: return Response.error(400, "index must be a whole number")
        if (entries.isEmpty() && requested != null) return Response.error(400, "the audit log is empty")
        if (entries.isNotEmpty() && index !in entries.indices) return Response.error(400, "index is outside the audit log")
        val anchor = checkpointAnchor(entries)
        val root = anchor.root
        val head = anchor.head
        val signature = anchor.signature
        val out = JSONObject()
            .put("entries", anchor.entries)
            .put("root", root)
            .put("head", head)
            .put("at", anchor.at)
            .put("signed", anchor.signed)
            .put("signature", signature ?: JSONObject.NULL)
            .put("signing", anchor.signing)
        if (entries.isEmpty()) {
            out.put("index", -1).put("entryId", JSONObject.NULL)
                .put("leafHash", JSONObject.NULL).put("inclusionProof", JSONArray())
        } else {
            val entry = entries[index]
            out.put("index", index)
                .put("entryId", entry.id)
                .put("leafHash", AuditCore.leafHash(entry))
                .put("inclusionProof", JSONArray(AuditCore.inclusionProof(entries, index)))
        }
        if (append) {
            record(r.client, if (fromPeer) "cluster" else "dashboard", "audit_checkpoint",
                JSONObject().put("root", root).put("entries", entries.size).put("head", head), null)
            val written = auditEntries().lastOrNull()
            out.put("checkpointEntryId",
                if (written != null && written.action == "audit_checkpoint") written.id else JSONObject.NULL)
        }
        return Response.json(out)
    }

    // --- audit checkpoint anchors: off-phone export, local store, peer ingest -------------
    //
    // An anchor is one signed checkpoint (see AuditCore.Anchor) copied off this phone so
    // history at or below it cannot be regenerated undetected on this phone alone: the
    // origin phone verifies its own anchors against its log (OK_EXTENSION / ROLLBACK /
    // TAMPERED), and a peer keeping an origin anchor can later compare it against a
    // checkpoint the origin presents. Anchors live in the "audit_anchors" preferences as a
    // JSON array (AuditCore.ANCHOR_PREFS), capped at AuditCore.MAX_ANCHORS by root+entries
    // dedupe (AuditCore.mergeAnchors); ServerService copies the latest into backup dirs.

    private fun anchorStorePrefs() = ctx.getSharedPreferences(AuditCore.ANCHOR_PREFS, Context.MODE_PRIVATE)

    /** The stored anchors, oldest first; an unreadable store reads as empty, never throws. */
    private fun storedAnchors(): List<AuditCore.Anchor> = synchronized(anchorsLock) { storedAnchorsLocked() }

    private fun storedAnchorsLocked(): List<AuditCore.Anchor> {
        val raw = try { anchorStorePrefs().getString(AuditCore.ANCHOR_PREFS_KEY, null) } catch (_: Exception) { null }
        return AuditCore.anchorsFromJsonText(raw)
    }

    /** Adds [anchor] to the store (deduped by root+entries, capped); true when it persisted. */
    private fun storeAnchor(anchor: AuditCore.Anchor): Boolean = synchronized(anchorsLock) {
        try {
            val merged = AuditCore.mergeAnchors(storedAnchorsLocked(), anchor, AuditCore.MAX_ANCHORS)
            anchorStorePrefs().edit()
                .putString(AuditCore.ANCHOR_PREFS_KEY, AuditCore.anchorsToJson(merged).toString())
                .commit()
        } catch (_: Exception) { false }
    }

    /**
     * `POST /api/mcp/audit/checkpoint/export {peerId?}`: delegates to [exportCheckpoint]
     * and answers with its result. Only this phone's dashboard may export ([fromPeer]
     * cluster calls are refused, like token management); the anchor itself carries only
     * public checkpoint fields.
     */
    private fun auditCheckpointExport(r: Request, body: JSONObject, fromPeer: Boolean): Response {
        if (fromPeer) return Response.error(403, "Only this phone's dashboard can export audit checkpoints")
        return Response.json(exportCheckpoint(body.optString("peerId"), r.client))
    }

    /**
     * Computes the current signed checkpoint ([checkpointAnchor], the same one
     * GET/POST checkpoint returns), stores it locally, then best-effort sends it to a
     * cluster peer's anchor-ingest route over the authenticated mTLS channel
     * ([Cluster.peerJson]) — the peer named by [peerIdHint] (by id or name) when given,
     * else the most recently seen peer. The local store is the anchor of record: a peer
     * that is offline or refuses is reported in `peerErrors` and never fails the export
     * (the same best-effort style as scheduled-backup peer copies). The export action is
     * recorded in the audit log after the anchor is taken, so the stored anchor covers
     * the log up to (not including) that entry. Returns
     * `{exportedTo, peerErrors, stored, retained, anchor}` — the exact shape the export
     * endpoint answers. Also called by ServerService's periodic export after a scheduled
     * backup (see ServerService.maybeExportAuditCheckpoint), with [client]/[via] naming
     * the scheduler instead of the dashboard.
     */
    internal fun exportCheckpoint(peerIdHint: String?, client: String, via: String = "dashboard"): JSONObject {
        val anchor = checkpointAnchor(auditEntries())
        val stored = storeAnchor(anchor)
        val exportedTo = JSONArray()
        val peerErrors = JSONObject()
        val cluster = Cluster.instance
        val peers = cluster?.state?.peers() ?: emptyList()
        val peerId = peerIdHint?.trim().orEmpty()
        var target: Peer? = null
        if (peerId.isNotEmpty()) {
            target = peers.firstOrNull { it.id == peerId || it.name.equals(peerId, ignoreCase = true) }
            if (target == null) peerErrors.put(peerId, "No cluster peer called $peerId")
        } else {
            target = peers.filter { it.lastSeen > 0 }.maxByOrNull { it.lastSeen }
        }
        if (target != null && cluster != null) {
            // The origin name travels with the anchor so the receiving phone can label it;
            // transport trust comes from the mTLS peer channel, not from this string.
            val origin = Peer.cleanName(cluster.name).ifEmpty { "peer" }
            val payload = AuditCore.anchorToJson(anchor).put("origin", origin)
            try {
                val (status, reply) = cluster.peerJson(target, "POST", "/api/mcp/audit/checkpoint/anchor",
                    payload, readTimeoutMs = 10_000)
                if (status in 200..299) exportedTo.put(target.name)
                else peerErrors.put(target.name, reply.optString("error").ifBlank { "HTTP $status" })
            } catch (e: Exception) {
                peerErrors.put(target.name, e.message ?: "peer unreachable")
            }
        }
        record(client, via, "audit_checkpoint_export",
            JSONObject().put("root", anchor.root).put("entries", anchor.entries).put("head", anchor.head)
                .put("exported", exportedTo.length()).put("stored", stored), null)
        return JSONObject()
            .put("exportedTo", exportedTo)
            .put("peerErrors", peerErrors)
            .put("stored", stored)
            .put("retained", storedAnchors().size)
            .put("anchor", AuditCore.anchorToJson(anchor))
    }

    /**
     * `GET /api/mcp/audit/checkpoint/anchors`: the stored anchors (oldest first), the latest
     * one, its verification verdict against the current log (signed anchors are checked
     * with this phone's checkpoint key; a peer-origin latest is checked with no key, which
     * reports UNRELATED while this phone's log is a different lineage), and how many are
     * retained. Read-only like GET checkpoint, so an authenticated cluster peer may call it.
     */
    private fun auditCheckpointAnchors(): Response {
        val anchors = storedAnchors()
        val latest = anchors.lastOrNull()
        val verdict = latest?.let { a ->
            synchronized(this) {
                val key = if (a.source.isBlank() || a.source == AuditCore.ANCHOR_SOURCE_LOCAL) checkpointKeyBytes() else null
                AuditCore.verifyAnchorAgainstLog(a, auditEntries(), key)
            }
        }
        return Response.json(JSONObject()
            .put("anchors", AuditCore.anchorsToJson(anchors))
            .put("latest", latest?.let { AuditCore.anchorToJson(it) } ?: JSONObject.NULL)
            .put("latestVerdict", verdict?.json() ?: JSONObject.NULL)
            .put("retained", anchors.size))
    }

    /**
     * `POST /api/mcp/audit/checkpoint/anchor`: ingest one exported anchor. Authorized
     * exactly like the neighboring audit routes: an authenticated cluster peer
     * ([fromPeer], already verified over mTLS by the cluster channel) or this phone's
     * logged-in dashboard — no wider trust than auditCheckpoint. Semantics are
     * store-first, verify-if-comparable: the shape is validated tolerantly (root/head/
     * entries required, everything else defaults), the anchor is stored labelled with its
     * origin (`origin` in the payload, else its `source`, else the transport's label),
     * and the verdict is its verification against THIS phone's log when comparable. A peer
     * phone's log legitimately differs, so a peer anchor usually verdicts UNRELATED here;
     * it is kept so that phone can later detect this origin rolling back when the origin
     * presents a shorter/different checkpoint — anchoring is judged on the origin phone.
     * Answers `{stored, verdict, anchor, retained}`; a malformed shape is a 400.
     */
    private fun auditCheckpointAnchor(r: Request, body: JSONObject, fromPeer: Boolean): Response {
        val parsed = AuditCore.anchorFromJson(body)
            ?: return Response.error(400, "Send an audit anchor with root, head and entries (see POST /api/mcp/audit/checkpoint/export)")
        val origin = Peer.cleanName(body.optString("origin")).ifEmpty { Peer.cleanName(parsed.source) }
            .ifEmpty { if (fromPeer) "cluster peer" else AuditCore.ANCHOR_SOURCE_LOCAL }
        val anchor = parsed.copy(source = origin)
        val verdict = synchronized(this) {
            // A local-lineage anchor is checked with this phone's key; a peer anchor was
            // signed with the peer's key, which this phone cannot check (see AuditCore).
            val key = if (origin == AuditCore.ANCHOR_SOURCE_LOCAL) checkpointKeyBytes() else null
            AuditCore.verifyAnchorAgainstLog(anchor, auditEntries(), key)
        }
        val stored = storeAnchor(anchor)
        record(r.client, if (fromPeer) "cluster" else "dashboard", "audit_checkpoint_anchor",
            JSONObject().put("root", anchor.root).put("entries", anchor.entries).put("head", anchor.head)
                .put("source", anchor.source).put("verdict", verdict.code), null)
        return Response.json(JSONObject()
            .put("stored", stored)
            .put("verdict", verdict.json())
            .put("anchor", AuditCore.anchorToJson(anchor))
            .put("retained", storedAnchors().size))
    }

    @Synchronized private fun auditTail(limit: Int): JSONArray = JSONArray().apply {
        val lines = try { audit.readLines() } catch (_: Exception) { emptyList() }
        lines.takeLast(limit).forEach { l -> try { put(JSONObject(l)) } catch (_: Exception) {} }
    }

    /** A consistent snapshot of the audit file lines, taken under the same lock as [record]. */
    @Synchronized private fun auditSnapshot(): List<String> =
        try { audit.readLines() } catch (_: Exception) { emptyList() }

    /** Open audit streams, capped so a held-open stream cannot exhaust the HTTP thread pool. */
    private val auditStreams = AtomicInteger(0)

    /**
     * The live audit stream behind the same dashboard authorized() check as /api/mcp/audit
     * (this runs inside [api], after that check). The HTTP stack genuinely streams —
     * [Response.stream] is what /mcp/sse already uses — so this is a real text/event-stream:
     * each event carries the audit id as its SSE id and the full audit line as data, starting
     * with a replay of entries after ?after=<id> (or the Last-Event-ID header; with neither,
     * the newest ?limit entries), then new entries as they are written, with a keep-alive
     * comment every 15s idle. Clients that cannot hold a stream open can long-poll instead:
     * ?after=<id>&wait=<seconds, up to 25> answers JSON ({entries, after, next}) as soon as a
     * new entry lands or the wait expires.
     */
    private fun auditStream(r: Request): Response {
        val limit = (r.query["limit"]?.toIntOrNull() ?: 100).coerceIn(1, 1000)
        val afterId = (r.query["after"]?.toLongOrNull()
            ?: r.headers["last-event-id"]?.toLongOrNull() ?: 0L).coerceAtLeast(0L)
        val wait = r.query["wait"]?.toIntOrNull()?.coerceIn(0, 25)
        if (wait != null) return auditLongPoll(afterId, limit, wait)
        if (auditStreams.get() >= MAX_AUDIT_STREAMS) return Response.error(429, "Too many open audit streams")
        auditStreams.incrementAndGet()
        return Response(200, ByteArray(0), "text/event-stream",
            mapOf("Cache-Control" to "no-cache", "X-Accel-Buffering" to "no"),
            stream = { out ->
                var lastSent = afterId
                var lastWrite = System.currentTimeMillis()
                try {
                    for (e in auditEntriesAfter(auditSnapshot(), afterId, limit)) {
                        out.write(auditSse(e)); out.flush()
                        lastSent = e.optLong("id", lastSent); lastWrite = System.currentTimeMillis()
                    }
                    while (true) {
                        val fresh = auditEntriesAfter(auditSnapshot(), lastSent, 1000)
                        if (fresh.isNotEmpty()) {
                            for (e in fresh) {
                                out.write(auditSse(e)); out.flush()
                                lastSent = e.optLong("id", lastSent); lastWrite = System.currentTimeMillis()
                            }
                        } else {
                            val now = System.currentTimeMillis()
                            if (now - lastWrite >= 15_000) {
                                out.write(": keep-alive\n\n".toByteArray()); out.flush(); lastWrite = now
                            }
                            try { Thread.sleep(250) } catch (e: InterruptedException) {
                                Thread.currentThread().interrupt(); break
                            }
                        }
                    }
                } catch (_: java.io.IOException) {
                    // The client went away; the stream simply ends.
                }
            },
            onClose = { auditStreams.decrementAndGet() })
    }

    /** One audit entry as an SSE event: the entry id is the event id, the full line is the data. */
    private fun auditSse(e: JSONObject): ByteArray =
        "id: ${e.optLong("id")}\ndata: ${e.toString()}\n\n".toByteArray(Charsets.UTF_8)

    /** Long-poll form of [auditStream] for clients that cannot hold an event stream open. */
    private fun auditLongPoll(afterId: Long, limit: Int, waitSec: Int): Response {
        val deadline = System.currentTimeMillis() + waitSec * 1000L
        var entries = auditEntriesAfter(auditSnapshot(), afterId, limit)
        while (entries.isEmpty() && System.currentTimeMillis() < deadline) {
            try { Thread.sleep(200) } catch (e: InterruptedException) {
                Thread.currentThread().interrupt(); break
            }
            entries = auditEntriesAfter(auditSnapshot(), afterId, limit)
        }
        val next = entries.lastOrNull()?.optLong("id", afterId) ?: afterId
        return Response.json(JSONObject().put("entries", JSONArray(entries))
            .put("after", afterId).put("next", next))
    }

    // --- the agent --------------------------------------------------------------------------

    private fun agent(body: JSONObject, remote: String): Response {
        val message = body.optString("message").trim()
        if (message.isEmpty() || message.length > 8000) return Response.error(400, "Write a message (up to 8000 characters)")
        val models = ai.models()
        val model = body.optString("model").ifEmpty { if (models.length() > 0) models.getJSONObject(0).getString("id") else "" }
        if (model.isEmpty()) return Response.error(409, "Set up a model in AI first: one on this phone or a cloud service")
        val target = try { ai.target(model) } catch (e: IllegalArgumentException) {
            return Response.error(404, e.message ?: "Unknown model")
        } catch (e: IllegalStateException) { return Response.error(503, e.message ?: "The model isn't available") }
        val messages = JSONArray().put(JSONObject().put("role", "system").put("content", AGENT_PROMPT))
        body.optJSONArray("history")?.let { h ->
            for (i in maxOf(0, h.length() - 20) until h.length()) {
                val m = h.optJSONObject(i) ?: continue
                val role = m.optString("role")
                val content = m.opt("content") as? String ?: continue
                if (role in setOf("user", "assistant")) messages.put(JSONObject().put("role", role).put("content", content.take(4000)))
            }
        }
        messages.put(JSONObject().put("role", "user").put("content", message))
        val tools = McpCore.TOOLS.filter { it.name !in cfg.mcpDisabledTools }
        val out = try {
            McpCore.agent(messages, tools,
                complete = { msgs ->
                    ai.complete(target, JSONObject().put("messages", msgs).put("tools", McpCore.openAiTools(tools))
                        .put("tool_choice", "auto").put("stream", false).put("max_tokens", 800).put("temperature", 0.2))
                },
                execute = { tool, args -> runTool(tool, args, remote, "agent") },
                queue = { tool, args -> addPending(tool, args) },
            )
        } catch (e: Exception) {
            return Response.error(502, e.message ?: "The model failed")
        }
        return Response.json(out.put("model", target.id).put("where", if (target.local) "local" else "cloud")
            .put("pending", JSONArray().apply { pendingList().forEach { put(it.json()) } }))
    }

    private fun addPending(tool: McpCore.Tool, args: JSONObject): String = synchronized(pending) {
        prune()
        while (pending.size >= MAX_PENDING) pending.remove(pending.keys.first())
        val id = ByteArray(8).also(rnd::nextBytes).joinToString("") { "%02x".format(it) }
        pending[id] = Pending(id, tool, args)
        id
    }

    private fun takePending(id: String): Pending? = synchronized(pending) { prune(); pending.remove(id) }

    private fun pendingList(): List<Pending> = synchronized(pending) { prune(); pending.values.toList() }

    private fun prune() {
        val cutoff = System.currentTimeMillis() - PENDING_MS
        pending.values.filter { it.created < cutoff }.forEach { pending.remove(it.id) }
    }

    companion object {
        /**
         * The one live Mcp, owned by Dashboard; ServerService reaches it through here for
         * the periodic audit-checkpoint export after a scheduled backup — the same
         * self-registered-instance pattern as Cluster.instance, since Dashboard owns the
         * instance and there is no other handle. Set at construction (see the init block),
         * so a service restart's new Dashboard replaces it. Constructing a second Mcp
         * instead would split the audit chain state, which this avoids.
         */
        @android.annotation.SuppressLint("StaticFieldLeak")
        @Volatile var instance: Mcp? = null
            private set

        /** How old the latest stored anchor may get before a scheduled backup re-exports (20h). */
        const val PERIODIC_EXPORT_MAX_AGE_MS = 72_000_000L

        /** Audit entries the log may grow by since the latest anchor before re-exporting. */
        const val PERIODIC_EXPORT_MIN_GROWTH = 1000

        /**
         * Whether a scheduled backup should trigger a periodic audit-checkpoint export:
         * never exported (no stored anchor), the latest anchor is at least
         * [PERIODIC_EXPORT_MAX_AGE_MS] old, or the log grew by at least
         * [PERIODIC_EXPORT_MIN_GROWTH] chained entries since it. Pure policy, kept here
         * (not AuditCore, outside the periodic-export change's scope) so it is
         * unit-testable without Android. An anchor exactly 20h old counts as due; growth
         * is measured against the anchor's entry count, so a rotated (shorter) log cannot
         * be due on growth alone — the age clause still fires within 20h — and a
         * future-dated anchor (clock skew) can only be due on growth.
         */
        fun periodicExportDue(anchorAt: Long?, anchorEntries: Int?, now: Long, currentEntries: Int): Boolean {
            if (anchorAt == null || anchorEntries == null) return true
            if (now - anchorAt >= PERIODIC_EXPORT_MAX_AGE_MS) return true
            return currentEntries - anchorEntries >= PERIODIC_EXPORT_MIN_GROWTH
        }

        /**
         * The chained entries in [lines] a stream client still needs: with [after] <= 0 the
         * newest [limit]; otherwise the oldest [limit] entries with id > [after] (so a client
         * catching up walks forward poll by poll). Lines without an id are not chained entries
         * and are skipped. When the log has rotated (ids restarted below [after]) the fresh
         * tail is handed back once instead of stalling the client forever.
         */
        fun auditEntriesAfter(lines: List<String>, after: Long, limit: Int): List<JSONObject> {
            val parsed = lines.mapNotNull { line ->
                if (line.isBlank()) null else try {
                    JSONObject(line).takeIf { it.has("id") }
                } catch (_: Exception) { null }
            }
            if (after <= 0L) return parsed.takeLast(limit)
            val newer = parsed.filter { it.optLong("id", 0L) > after }
            if (newer.isNotEmpty()) return newer.take(limit)
            val maxId = parsed.maxOfOrNull { it.optLong("id", 0L) } ?: 0L
            return if (parsed.isNotEmpty() && maxId < after) parsed.takeLast(limit) else emptyList()
        }

        /**
         * The trusted-gateway listener start outcome (wave 21), pure policy for tests: DISABLED
         * unless gateway and MCP are both on; then BAD_PORT before NO_CA (a port the admin can
         * fix in settings is reported ahead of a missing CA); then the bind result —
         * [bindError] when the bind was attempted and failed (PORT_IN_USE for a taken port,
         * FAILED otherwise), RUNNING when it has not been attempted or succeeded. Plain MCP
         * keeps serving in every non-RUNNING outcome.
         */
        fun gatewayListenerStartStatus(
            gatewayEnabled: Boolean, mcpEnabled: Boolean, hasCa: Boolean, portValid: Boolean,
            bindError: String?,
        ): String {
            if (!gatewayEnabled || !mcpEnabled) return "DISABLED"
            if (!portValid) return "BAD_PORT"
            if (!hasCa) return "NO_CA"
            return bindError ?: "RUNNING"
        }

        private const val MAX_AUDIT_STREAMS = 8
        /** SecretStore name of the audit-checkpoint HMAC key (see checkpointKeyBytes). */
        private const val AUDIT_CHECKPOINT_KEY = "audit_checkpoint_hmac_key"
        private const val MAX_STREAMS = 4
        private const val MAX_PENDING = 20
        private const val PENDING_MS = 3600_000L
        private const val AUDIT_BYTES = 512 * 1024L
        private const val AGENT_PROMPT = "You are the assistant of Phone Server, a home server running on an Android phone. " +
            "Use the tools to look things up instead of guessing, and keep answers short. Tools that change something " +
            "(restarts, redeploys, wake on LAN) only run after the user approves them in the dashboard: say what you queued."
    }
}


