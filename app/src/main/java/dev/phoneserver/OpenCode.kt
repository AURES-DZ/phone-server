package dev.phoneserver

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Base64
import java.util.concurrent.atomic.AtomicReference

/**
 * Minimal OpenCode agent-module runtime (Phase 2, REQ-20261228-006).
 * One contract: install/start/stop/status + provider key (vault only) + cached health probe.
 * Secrets live in CredentialVault and 0600 key files; they are never returned or logged.
 * The health probe is cached and re-probed on failure or config change only.
 */
object OpenCode {
    private const val MODULE = "opencode"
    private const val PORT = 4096
    private const val PROOT_LIB = "/var/lib/opencode"
    private const val PROOT_CONFIG = "$PROOT_LIB/.config/opencode"
    private const val PROOT_PASSWORD = "/var/lib/opencode-credentials/password"
    private const val PREFS = "opencode_v2"
    private const val KEY_META = "meta"

    private class ProbeCache(var ok: Boolean = false, var fingerprint: String = "", var source: String = "", var at: Long = 0L)
    private val probe = AtomicReference(ProbeCache())

    private fun alpineRoot(paths: Paths) = File(paths.root, "alpine")
    private fun configDir(paths: Paths) = File(alpineRoot(paths), PROOT_CONFIG.trimStart('/'))
    fun configFile(paths: Paths) = File(configDir(paths), "opencode.json")
    private fun passwordFile(paths: Paths) = File(alpineRoot(paths), PROOT_PASSWORD.trimStart('/'))
    private fun keyFile(paths: Paths, provider: String) = File(configDir(paths), "$provider.key")
    private fun installed(paths: Paths) = File(paths.root, "apps/$MODULE").exists() || File(alpineRoot(paths), "opt/opencode/bin/opencode").isFile
    private fun daemon() = ServerService.supervisor?.daemons?.firstOrNull { it.spec.name == MODULE }

    private fun lockDown(file: File) {
        runCatching {
            file.setReadable(false, false); file.setReadable(true, true)
            file.setWritable(false, false); file.setWritable(true, true)
        }
    }

    private fun readJson(file: File): JSONObject? = runCatching { if (file.isFile) JSONObject(file.readText()) else null }.getOrNull()

    private fun writeJson(file: File, json: JSONObject) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, "${file.name}.tmp")
        tmp.writeText(json.toString(2)); lockDown(tmp)
        if (!tmp.renameTo(file)) { file.writeText(json.toString(2)); tmp.delete(); lockDown(file) }
    }

    private fun meta(ctx: android.content.Context): JSONObject = runCatching {
        JSONObject(ctx.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE).getString(KEY_META, "") ?: "")
    }.getOrDefault(JSONObject())

    private fun saveMeta(ctx: android.content.Context, m: JSONObject) {
        ctx.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE).edit().putString(KEY_META, m.toString()).apply()
    }

    private fun providerMeta(ctx: android.content.Context): JSONObject = meta(ctx).optJSONObject("providers") ?: JSONObject()

    private fun patchProvider(ctx: android.content.Context, id: String, block: (JSONObject) -> Unit) {
        val root = meta(ctx)
        val providers = root.optJSONObject("providers") ?: JSONObject()
        val p = providers.optJSONObject(id) ?: JSONObject()
        block(p); providers.put(id, p); root.put("providers", providers); saveMeta(ctx, root)
    }

    private fun vaultProviders(ctx: android.content.Context): Map<String, String> {
        val vault = CredentialVault(ctx)
        val out = LinkedHashMap<String, String>()
        for (m in vault.entries()) {
            if (m.optString("module") != MODULE) continue
            val id = OpenCodeCore.providerId(m.optString("username").ifEmpty { m.optString("label") }) ?: continue
            vault.reveal(m.optString("id"))?.takeIf { it.isNotBlank() }?.let { out[id] = it }
        }
        return out
    }

    private fun configured(ctx: android.content.Context, paths: Paths): List<OpenCodeCore.Configured> {
        val vault = vaultProviders(ctx)
        for ((id, secret) in vault) { val f = keyFile(paths, id); f.parentFile?.mkdirs(); f.writeText(secret); lockDown(f) }
        val pm = providerMeta(ctx)
        val enabled = pm.keys().asSequence().filter { pm.optJSONObject(it)?.optBoolean("enabled", true) != false }.toSet()
        val ids = vault.keys + enabled
        return OpenCodeCore.configuredFromVault(ids).map { c ->
            val m = pm.optJSONObject(c.id)
            val models = m?.optJSONArray("models")?.let { a -> (0 until a.length()).map { a.optString(it) }.filter { it.isNotBlank() } }.orEmpty()
            c.copy(models = models.ifEmpty { c.models }, baseUrl = m?.optString("baseUrl")?.takeIf { it.isNotBlank() } ?: c.baseUrl)
        }.filter { !it.requiresKey || vault.containsKey(it.id) }
    }

    private fun ensurePassword(paths: Paths): String {
        val f = passwordFile(paths)
        if (f.isFile && f.readText().trim().isNotEmpty()) return f.readText().trim()
        f.parentFile?.mkdirs()
        val pass = java.util.UUID.randomUUID().toString().replace("-", "")
        f.writeText(pass); lockDown(f); return pass
    }

    fun password(paths: Paths): String? = passwordFile(paths).takeIf { it.isFile }?.readText()?.trim()?.takeIf { it.isNotEmpty() }

    private fun syncConfig(ctx: android.content.Context, paths: Paths): Pair<List<OpenCodeCore.Configured>, String?> {
        val cfg = configured(ctx, paths)
        val current = readJson(configFile(paths))?.optString("model")?.takeIf { it.isNotBlank() }
        val chosen = OpenCodeCore.chooseDefault(current, cfg)
        writeJson(configFile(paths), OpenCodeCore.buildConfig(cfg, chosen))
        return cfg to chosen
    }

    private fun httpOk(url: String, auth: String?, timeoutMs: Int = 2000): Boolean = runCatching {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = timeoutMs; c.readTimeout = timeoutMs; c.requestMethod = "GET"
        if (auth != null) c.setRequestProperty("Authorization", auth)
        c.instanceFollowRedirects = false
        val ok = c.responseCode in 200..299
        runCatching { (if (ok) c.inputStream else c.errorStream)?.use { _ -> } }
        ok
    }.getOrDefault(false)

    private fun basicAuth(paths: Paths): String? {
        val pw = password(paths) ?: return null
        return "Basic " + Base64.getEncoder().encodeToString("opencode:$pw".toByteArray())
    }

    private fun probeHealth(paths: Paths, force: Boolean, fingerprint: String): Boolean {
        val c = probe.get()
        if (OpenCodeCore.canReuseProbe(c.ok, c.fingerprint, fingerprint, force)) return true
        val ok = httpOk("http://127.0.0.1:$PORT/global/health", basicAuth(paths))
        probe.set(ProbeCache(ok = ok, fingerprint = if (ok) fingerprint else "", source = if (ok) "health" else "", at = System.currentTimeMillis()))
        return ok
    }

    fun status(ctx: android.content.Context, paths: Paths, cfg: Config, forceProbe: Boolean = false): JSONObject {
        val inst = installed(paths)
        val (configured, chosen) = runCatching { syncConfig(ctx, paths) }.getOrDefault(emptyList<OpenCodeCore.Configured>() to null)
        val fp = OpenCodeCore.fingerprint(configured.map { it.id }, configured.associate { it.id to it.models })
        val d = daemon()
        val busy = d?.state == Supervisor.State.STARTING
        val running = inst && probeHealth(paths, forceProbe, fp)
        val lifecycle = when {
            !inst -> if (busy) OpenCodeCore.Lifecycle.STARTING else OpenCodeCore.Lifecycle.STOPPED
            busy -> OpenCodeCore.Lifecycle.STARTING
            running -> OpenCodeCore.Lifecycle.RUNNING
            cfg.isDisabled(MODULE) -> OpenCodeCore.Lifecycle.STOPPED
            else -> OpenCodeCore.Lifecycle.FAILED
        }
        val reason = when {
            !inst -> if (busy) "installing" else "not-installed"
            configured.isEmpty() -> "no-provider"
            running -> ""
            cfg.isDisabled(MODULE) -> "stopped"
            else -> "not-running"
        }
        val st = OpenCodeCore.Status(lifecycle, reason, PORT, chosen, configured.map { it.id }, probe.get().source)
        return OpenCodeCore.statusJson(st, inst, busy).put("hasPassword", password(paths) != null)
    }

    /** Audited explicit Start: idempotent when already healthy; never restarts a running server. */
    fun start(ctx: android.content.Context, paths: Paths, cfg: Config): JSONObject {
        val inst = installed(paths)
        if (!inst) return JSONObject().put("ok", false).put("error", "not-installed")
        val (configured, _) = syncConfig(ctx, paths)
        if (configured.isEmpty()) return JSONObject().put("ok", false).put("error", "no-provider").put("message", "Configure a provider key first.")
        ensurePassword(paths)
        cfg.setDisabled(MODULE, false)
        cfg.servicesStopped = cfg.servicesStopped - MODULE
        val d = daemon()
        if (d == null || d.state != Supervisor.State.RUNNING) {
            if (d != null) runCatching { d.restart() } else runCatching { ServerService.restart(ctx) }
        }
        probe.set(ProbeCache())
        return status(ctx, paths, cfg, forceProbe = true).put("ok", true).put("audited", "start")
    }

    /** Audited explicit Stop: idempotent on an already stopped module. */
    fun stop(ctx: android.content.Context, paths: Paths, cfg: Config): JSONObject {
        cfg.setDisabled(MODULE, true)
        val d = daemon()
        if (d != null && d.state != Supervisor.State.STOPPED) runCatching { d.stopNow() }
        probe.set(ProbeCache())
        return status(ctx, paths, cfg, forceProbe = false).put("ok", true).put("audited", "stop")
    }

    fun saveProvider(ctx: android.content.Context, paths: Paths, cfg: Config, providerRaw: String, keyRaw: String, baseUrlRaw: String = ""): JSONObject {
        val id = OpenCodeCore.providerId(providerRaw) ?: return JSONObject().put("ok", false).put("error", "bad-provider")
        val spec = OpenCodeCore.DEFAULT_SPECS[id] ?: return JSONObject().put("ok", false).put("error", "unknown-provider")
        val key = keyRaw.trim()
        if (spec.requiresKey) {
            val err = OpenCodeCore.keyError(key)
            if (err != null) return JSONObject().put("ok", false).put("error", "bad-key").put("message", err)
        }
        val vault = CredentialVault(ctx)
        for (m in vault.entries()) {
            if (m.optString("module") == MODULE && OpenCodeCore.providerId(m.optString("username")) == id) vault.delete(m.optString("id"))
        }
        if (spec.requiresKey) vault.set("$MODULE-$id", MODULE, "OpenCode $id", id, key)
        patchProvider(ctx, id) { p ->
            p.put("enabled", true)
            if (baseUrlRaw.isNotBlank()) p.put("baseUrl", baseUrlRaw.trim()) else p.remove("baseUrl")
        }
        syncConfig(ctx, paths)
        probe.set(ProbeCache())
        return status(ctx, paths, cfg, forceProbe = false).put("ok", true).put("saved", id)
    }

    fun removeProvider(ctx: android.content.Context, paths: Paths, cfg: Config, providerRaw: String): JSONObject {
        val id = OpenCodeCore.providerId(providerRaw) ?: return JSONObject().put("ok", false).put("error", "bad-provider")
        val vault = CredentialVault(ctx)
        for (m in vault.entries()) {
            if (m.optString("module") == MODULE && OpenCodeCore.providerId(m.optString("username")) == id) vault.delete(m.optString("id"))
        }
        patchProvider(ctx, id) { p -> p.put("enabled", false) }
        runCatching { keyFile(paths, id).delete() }
        syncConfig(ctx, paths)
        probe.set(ProbeCache())
        return status(ctx, paths, cfg, forceProbe = false).put("ok", true).put("removed", id)
    }

    /** Public specs + which providers are configured; secrets are never included. */
    fun catalog(ctx: android.content.Context, paths: Paths, cfg: Config): JSONObject {
        val configuredIds = configured(ctx, paths).map { it.id }.toSet()
        val specs = JSONArray()
        for ((id, spec) in OpenCodeCore.DEFAULT_SPECS) {
            specs.put(JSONObject().put("id", id).put("name", spec.name).put("requiresKey", spec.requiresKey)
                .put("baseUrl", spec.baseUrl).put("models", JSONArray(spec.models)).put("configured", configuredIds.contains(id)))
        }
        return status(ctx, paths, cfg).put("specs", specs)
    }

    // ---- Phase 2 Slice 2: chat (REQ-20261228-006) ----

    private fun sessionsRoot(ctx: android.content.Context): JSONObject =
        meta(ctx).optJSONObject("oc_sessions") ?: JSONObject()

    private fun saveSessions(ctx: android.content.Context, root: JSONObject) {
        val m = meta(ctx); m.put("oc_sessions", root); saveMeta(ctx, m)
    }

    private fun newSessionId() = "s" + System.currentTimeMillis().toString(36) +
        java.util.UUID.randomUUID().toString().substring(0, 4)

    /** Models exposed to the chat picker: configured providers only, free-first by strength. */
    fun chatModelsInfo(ctx: android.content.Context, paths: Paths, cfg: Config): JSONObject {
        val configured = configured(ctx, paths)
        val refs = configured.flatMap { c -> c.models.map { "${c.id}/${it}" } }
        val sorted = AiModelsCore.sortRefs(refs)
        val models = JSONArray()
        for (ref in sorted) {
            val at = ref.indexOf('/')
            val provider = ref.substring(0, at)
            val model = ref.substring(at + 1)
            val spec = OpenCodeCore.DEFAULT_SPECS[provider]
            models.put(JSONObject().put("id", ref).put("provider", provider)
                .put("name", spec?.name ?: provider).put("free", AiModelsCore.isFreeModel(provider, model)))
        }
        return JSONObject().put("ok", true).put("models", models)
            .put("default", AiModelsCore.defaultRef(sorted) ?: null)
    }

    /** List conversations (newest first). */
    fun listSessions(ctx: android.content.Context, paths: Paths, cfg: Config): JSONObject {
        val root = sessionsRoot(ctx)
        val arr = root.keys().asSequence().mapNotNull { root.optJSONObject(it) }.toList()
            .sortedByDescending { it.optLong("at") }
        val out = JSONArray()
        for (o in arr) {
            out.put(JSONObject().put("id", o.optString("id")).put("title", o.optString("title"))
                .put("model", o.optString("model")).put("at", o.optLong("at"))
                .put("msgCount", o.optJSONArray("msgs")?.length() ?: 0))
        }
        return JSONObject().put("ok", true).put("sessions", out)
    }

    /** Create a conversation. */
    fun createSession(ctx: android.content.Context, paths: Paths, cfg: Config, b: JSONObject): JSONObject {
        val title = b.optString("title").takeIf { it.isNotBlank() } ?: txNewChat()
        val model = b.optString("model").takeIf { it.isNotBlank() }
        val id = newSessionId()
        val now = System.currentTimeMillis()
        val root = sessionsRoot(ctx)
        root.put(id, JSONObject().put("id", id).put("title", title).put("model", model ?: JSONObject.NULL)
            .put("at", now).put("msgs", JSONArray()))
        saveSessions(ctx, root)
        return JSONObject().put("ok", true).put("session", JSONObject()
            .put("id", id).put("title", title).put("model", model).put("at", now).put("msgs", JSONArray()))
    }

    /** Return one conversation's messages. */
    fun sessionMessages(ctx: android.content.Context, paths: Paths, cfg: Config, id: String): JSONObject {
        val o = sessionsRoot(ctx).optJSONObject(id)
        return if (o != null) JSONObject().put("ok", true).put("session", o)
        else JSONObject().put("ok", false).put("error", "not-found")
    }

    /** Stream a reply from the running OpenCode server (SSE proxy). Secrets never leave the phone. */
    fun streamChatMessage(ctx: android.content.Context, paths: Paths, cfg: Config, id: String, b: JSONObject): Response? {
        val pw = password(paths) ?: return Response.error(400, "no-password")
        val auth = "Basic " + Base64.getEncoder().encodeToString("opencode:$pw".toByteArray())
        val content = b.optString("content").takeIf { it.isNotBlank() }
            ?: return Response.error(400, "empty-message")
        val model = b.optString("model").takeIf { it.isNotBlank() }
        // Ensure the session exists and record the user message.
        val root = sessionsRoot(ctx)
        var sess = root.optJSONObject(id)
        if (sess == null) {
            val now = System.currentTimeMillis()
            sess = JSONObject().put("id", id).put("title", content.take(60))
                .put("model", model ?: JSONObject.NULL).put("at", now).put("msgs", JSONArray())
            root.put(id, sess)
        }
        val msgs = sess.optJSONArray("msgs") ?: JSONArray()
        msgs.put(JSONObject().put("role", "user").put("content", content)
            .put("at", System.currentTimeMillis()))
        sess.put("msgs", msgs).put("at", System.currentTimeMillis())
        saveSessions(ctx, root)
        // Upstream messages (roles/content only).
        val upstream = JSONArray()
        for (i in 0 until msgs.length()) {
            val m = msgs.getJSONObject(i)
            upstream.put(JSONObject().put("role", m.optString("role")).put("content", m.optString("content")))
        }
        val body = JSONObject().put("model", model ?: JSONObject.NULL).put("messages", upstream)
        return runCatching {
            val c = URL("http://127.0.0.1:$PORT/api/sessions/$id/messages/stream").openConnection() as HttpURLConnection
            c.doOutput = true; c.requestMethod = "POST"
            c.setRequestProperty("Authorization", auth)
            c.setRequestProperty("Content-Type", "application/json")
            c.setRequestProperty("Accept", "text/event-stream")
            c.connectTimeout = 5000; c.readTimeout = 90000; c.instanceFollowRedirects = false
            c.outputStream.use { it.write(body.toString().toByteArray()) }
            val code = c.responseCode
            if (code !in 200..299) {
                c.errorStream?.use { _ -> }
                Response.error(code, "OpenCode stream returned HTTP $code")
            } else {
                Response(200, byteArrayOf(), "text/event-stream",
                    headers = mapOf("Cache-Control" to "no-cache", "Connection" to "keep-alive"),
                    stream = { out ->
                        val input = c.inputStream
                        input.use { inn ->
                            val buf = ByteArray(8192)
                            while (true) {
                                val read = inn.read(buf)
                                if (read < 0) break
                                out.write(buf, 0, read); out.flush()
                            }
                        }
                    },
                    onClose = { c.disconnect() })
            }
        }.getOrElse { Response.error(502, "OpenCode stream unavailable") }
    }

    /** Mark a conversation aborted (client stops reading on its AbortController). */
    fun abortSession(ctx: android.content.Context, paths: Paths, cfg: Config, id: String): JSONObject {
        val o = sessionsRoot(ctx).optJSONObject(id)
        ?: return JSONObject().put("ok", false).put("error", "not-found")
        o.put("aborted", true).put("at", System.currentTimeMillis())
        saveSessions(ctx, sessionsRoot(ctx))
        return JSONObject().put("ok", true).put("aborted", true).put("id", id)
    }

    private fun txNewChat() = "New chat"
}
