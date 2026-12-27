package dev.phoneserver

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Base64

/**
 * Wrapper around the OpenCode module (REQ-20261221-018): multi-provider catalog, real
 * connection tests (models + minimal completion), model discovery, relative key-file refs
 * (`{file:provider.key}`), explicit lifecycle states and verification of the running
 * server's /api/provider and /api/model. Secrets stay in CredentialVault and 0600 key files;
 * values are never returned or logged.
 */
object OpenCode {
    private const val MODULE = "opencode"
    private const val PORT = 4096
    private const val PROOT_LIB = "/var/lib/opencode"
    private const val PROOT_CONFIG = "$PROOT_LIB/.config/opencode"
    private const val PROOT_PASSWORD = "/var/lib/opencode-credentials/password"
    private const val PREFS = "opencode_providers"
    private const val KEY_META = "meta"

    private fun alpineRoot(paths: Paths) = File(paths.root, "alpine")
    private fun configDir(paths: Paths) = File(alpineRoot(paths), PROOT_CONFIG.trimStart('/'))
    fun configFile(paths: Paths) = File(configDir(paths), "opencode.json")
    private fun passwordFile(paths: Paths) = File(alpineRoot(paths), PROOT_PASSWORD.trimStart('/'))
    private fun keyFile(paths: Paths, provider: String) = File(configDir(paths), "$provider.key")
    private fun installed(paths: Paths) = File(paths.root, "apps/$MODULE").exists() || File(alpineRoot(paths), "opt/opencode/bin/opencode").isFile

    /** Resolve a proot path or a config-relative key basename to the host file. */
    private fun hostFor(prootPath: String, paths: Paths): File = when {
        prootPath.startsWith("$PROOT_LIB/") || prootPath.startsWith("/opt/opencode") ->
            File(alpineRoot(paths), prootPath.trimStart('/'))
        prootPath.startsWith("/") -> File(prootPath)
        else -> File(configDir(paths), prootPath)
    }

    private fun readJson(file: File): JSONObject? = runCatching {
        if (!file.isFile) null else JSONObject(file.readText())
    }.getOrNull()

    private fun lockDown(file: File) {
        runCatching {
            file.setReadable(false, false); file.setReadable(true, true)
            file.setWritable(false, false); file.setWritable(true, true)
        }
    }

    private fun writeJson(file: File, json: JSONObject) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, "${file.name}.tmp")
        tmp.writeText(json.toString(2))
        lockDown(tmp)
        if (!tmp.renameTo(file)) { file.writeText(json.toString(2)); tmp.delete(); lockDown(file) }
    }

    /** Vault entries for OpenCode: provider id -> (encrypted) secret. */
    private fun vaultProviders(ctx: Context): Map<String, String> {
        val vault = CredentialVault(ctx)
        val out = LinkedHashMap<String, String>()
        for (meta in vault.entries()) {
            if (meta.optString("module") != MODULE) continue
            val id = OpenCodeCore.providerId(meta.optString("username").ifEmpty { meta.optString("label") }) ?: continue
            vault.reveal(meta.optString("id"))?.takeIf { it.isNotBlank() }?.let { out[id] = it }
        }
        return out
    }

    private fun meta(ctx: Context): JSONObject = runCatching {
        JSONObject(ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_META, "") ?: "")
    }.getOrDefault(JSONObject())

    private fun saveMeta(ctx: Context, m: JSONObject) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_META, m.toString()).apply()
    }

    private fun providerMeta(ctx: Context): JSONObject = meta(ctx).optJSONObject("providers") ?: JSONObject()

    private fun patchProvider(ctx: Context, id: String, block: (JSONObject) -> Unit) {
        val root = meta(ctx)
        val providers = root.optJSONObject("providers") ?: JSONObject()
        val p = providers.optJSONObject(id) ?: JSONObject()
        block(p)
        providers.put(id, p)
        root.put("providers", providers)
        saveMeta(ctx, root)
    }

    /** Materialise vault secrets into 0600 key files and build the bounded provider list. */
    private fun configured(ctx: Context, paths: Paths, existing: JSONObject?): List<OpenCodeCore.Configured> {
        val vault = vaultProviders(ctx)
        for ((id, secret) in vault) {
            val f = keyFile(paths, id)
            f.parentFile?.mkdirs()
            f.writeText(secret)
            lockDown(f)
        }
        val pm = providerMeta(ctx)
        val enabledIds = pm.keys().asSequence().filter { pm.optJSONObject(it)?.optBoolean("enabled", true) != false }.toSet()
        val ids = (vault.keys + enabledIds).toSet()
        return OpenCodeCore.configuredProviders(
            existing = existing,
            vaultIds = ids,
            fileExists = { p -> hostFor(p, paths).isFile },
            keyFileFor = { id -> "$id.key" },
            baseUrlFor = { id -> pm.optJSONObject(id)?.optString("baseUrl")?.takeIf { it.isNotBlank() } },
        ).map { c ->
            val m = pm.optJSONObject(c.id)
            val metaModels = m?.optJSONArray("models")?.let { arr -> (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() } }.orEmpty()
            c.copy(
                models = metaModels.ifEmpty { c.models },
                baseUrl = m?.optString("baseUrl")?.takeIf { it.isNotBlank() } ?: c.baseUrl,
            )
        }
    }

    private fun selection(ctx: Context, configured: List<OpenCodeCore.Configured>, existingDefault: String?,
                          liveModels: List<String> = lastLiveModels(ctx)): Triple<String?, String?, String?> {
        val root = meta(ctx)
        // A catalog entry only counts while its provider is still saved: an unconfigured
        // provider (for example a leftover opencode/beam-free) can never be selected.
        val allowed = if (configured.isEmpty()) liveModels
            else liveModels.filter { m -> configured.any { c -> m.startsWith("${c.id}/") } }
        val all = (if (allowed.isNotEmpty()) allowed
            else configured.flatMap { c -> c.models.map { "${c.id}/$it" } }).distinct()
        val default = OpenCodeCore.chooseDefaultModel(configured, existingDefault, root.optString("defaultModel").takeIf { it.isNotBlank() },
            allowed, fallback = fallbackChain(ctx), prefer = preference(ctx))
        val title = OpenCodeCore.matchModel(root.optString("titleModel"), all) ?: default
        val small = OpenCodeCore.matchModel(root.optString("smallModel"), all) ?: default
        return Triple(default, title, small)
    }

    /** The ordered models tried when the default is no longer offered. */
    private fun fallbackChain(ctx: Context): List<String> = meta(ctx).optJSONArray("fallbackChain")
        ?.let { a -> (0 until a.length()).map { a.optString(it) }.filter { it.isNotBlank() } }.orEmpty()

    /** "auto", "local" or "cloud": which side the repaired default prefers. */
    private fun preference(ctx: Context): String =
        meta(ctx).optString("preference").takeIf { it in setOf("auto", "local", "cloud") } ?: "auto"

    /** The last catalog the running server exposed; selection uses it so it can never move backwards. */
    private fun lastLiveModels(ctx: Context): List<String> = meta(ctx).optJSONArray("lastLiveModels")
        ?.let { a -> (0 until a.length()).map { a.optString(it) }.filter { it.isNotBlank() } }.orEmpty()

    /** Remembers a successful /api/model read (never an empty or failed one) for the next write. */
    private fun rememberLiveModels(ctx: Context, models: List<String>) {
        if (models.isEmpty()) return
        val root = meta(ctx)
        val next = JSONArray(models.distinct())
        if (root.optJSONArray("lastLiveModels")?.toString() == next.toString()) return
        root.put("lastLiveModels", next)
        saveMeta(ctx, root)
    }

    /** Agent model slots from metadata, matched against the live list when it is known. */
    private fun agentSlots(ctx: Context, live: List<String>, defaultModel: String?): JSONObject =
        OpenCodeCore.agentSlots(meta(ctx).optJSONObject("agents"), null, live, defaultModel)

    private fun slotsMap(slots: JSONObject): Map<String, String> =
        slots.keys().asSequence().associateWith { slots.optString(it) }.filterValues { it.isNotBlank() }

    /** Writes the pinned config when it differs from disk; returns true when it changed. */
    fun syncConfig(ctx: Context, paths: Paths, cfg: Config, liveModels: List<String> = lastLiveModels(ctx)): Pair<Boolean, List<OpenCodeCore.Configured>> {
        val file = configFile(paths)
        val existing = readJson(file)
        val configured = configured(ctx, paths, existing)
        val (defaultModel, title, small) = selection(ctx, configured, existing?.optString("model"), liveModels)
        val built = OpenCodeCore.buildConfig(existing, configured, defaultModel, title, small,
            slotsMap(agentSlots(ctx, emptyList(), defaultModel)))
        val before = existing?.toString() ?: ""
        val after = built.toString()
        val changed = before != after
        if (changed) writeJson(file, built)
        return changed to configured
    }

    private fun password(paths: Paths): String? =
        passwordFile(paths).takeIf { it.isFile }?.readText()?.trim()?.takeIf { it.isNotEmpty() }

    private fun localGet(path: String, pass: String): JSONObject? = runCatching {
        val c = URL("http://127.0.0.1:$PORT$path").openConnection() as HttpURLConnection
        c.connectTimeout = 1200; c.readTimeout = 1800
        c.setRequestProperty("Authorization", "Basic " + Base64.getEncoder().encodeToString("opencode:$pass".toByteArray()))
        try {
            if (c.responseCode != 200) null else JSONObject(c.inputStream.readBytes().toString(Charsets.UTF_8))
        } finally { c.disconnect() }
    }.getOrNull()

    private fun daemon() = ServerService.supervisor?.daemons?.firstOrNull { it.spec.name == MODULE }

    private fun waitForApi(paths: Paths, attempts: Int = 25): Boolean {
        val pass = password(paths) ?: return false
        repeat(attempts) {
            // Legacy /provider is what OpenCode 1.19 answers; /api/provider covers newer builds.
            if (cachedFetchProviders(pass) != null) return true
            Thread.sleep(400)
        }
        return false
    }

    /** The running server's provider catalog: legacy /provider first, then the v2 /api/provider. */
    private fun fetchProviders(pass: String): JSONObject? = localGet("/provider", pass) ?: localGet("/api/provider", pass)

    /** OCUI-0: the catalog path/shape that last answered, remembered until it fails. */
    @Volatile private var cachedCatalogPath: String? = null

    /**
     * Cached catalog fetch: tries only the last working path first and re-probes both
     * endpoints only when that path stops answering (a server upgrade may move shapes).
     */
    private fun cachedFetchProviders(pass: String): JSONObject? {
        val path = cachedCatalogPath
        if (path != null) {
            val hit = localGet(path, pass)
            if (hit != null) return hit
            cachedCatalogPath = null // stale shape: fall through to a full probe below
        }
        val probed = fetchProviders(pass) ?: return null
        cachedCatalogPath = when (OpenCodeCore.detectCatalogShape(probed)) {
            "legacy" -> "/provider"
            "v2" -> "/api/provider"
            else -> null
        }
        return probed
    }

    /** /api/model only exists in the v2 shape; the legacy /provider carries its models itself. */
    private fun fetchModels(pass: String, providers: JSONObject?): JSONObject? =
        if (providers == null || providers.optJSONArray("all") != null) null else localGet("/api/model", pass)

    /** The models of saved providers only, never a models.dev list of unconfigured ones. */
    private fun modelsFrom(configured: List<OpenCodeCore.Configured>, providers: JSONObject?, models: JSONObject?): List<String> =
        OpenCodeCore.parseLiveCatalog(providers, models, configured.map { it.id }.toSet())
            .models.map { "${it.providerId}/${it.id}" }.sorted()

    fun restart(ctx: Context, paths: Paths): Boolean {
        val d = daemon()
        if (d != null) { d.restart(); return waitForApi(paths) }
        return runCatching { ServerService.restart(ctx); waitForApi(paths) }.getOrDefault(false)
    }

    /** Explicit idempotent Start action (already running + answering -> no restart). */
    fun start(ctx: Context, paths: Paths, cfg: Config): JSONObject {
        val d = daemon()
        if (d != null && d.state == Supervisor.State.RUNNING && waitForApi(paths, attempts = 2)) {
            return status(ctx, paths, cfg, restartIfChanged = false)
        }
        if (d != null) runCatching { d.restart() } else runCatching { ServerService.restart(ctx) }
        waitForApi(paths)
        return status(ctx, paths, cfg, restartIfChanged = false)
    }

    /** Explicit idempotent Stop action; calling it on an already stopped module is a no-op. */
    fun stop(ctx: Context, paths: Paths, cfg: Config): JSONObject {
        val d = daemon()
        if (d != null && d.state != Supervisor.State.STOPPED) runCatching { d.stopNow() }
        return status(ctx, paths, cfg, restartIfChanged = false)
    }

    private fun logError(d: Supervisor.Daemon): String {
        val lines = d.log.tail(30)
        val hit = lines.lastOrNull { Regex("bad file reference|Configuration is invalid|error|failed|crash", RegexOption.IGNORE_CASE).containsMatchIn(it) }
            ?: lines.lastOrNull()
        return hit.orEmpty().replace(Regex("(?i)(sk-|key=|token=)[A-Za-z0-9_\\-]+"), "$1[REDACTED]").take(240)
    }

    /** Canonical lifecycle view: stopped/starting/running/failed + reason on every response. */
    fun status(ctx: Context, paths: Paths, cfg: Config, restartIfChanged: Boolean = true): JSONObject {
        val out = statusRaw(ctx, paths, cfg, restartIfChanged)
        val status = OpenCodeCore.lifecycleStatus(out.optString("state"))
        val reason = if (status == "failed" || (status == "stopped" && out.optString("state") == "needs-provider")) {
            out.optString("error").takeIf { it.isNotBlank() && it != "null" }
                ?: out.optString("message").takeIf { it.isNotBlank() }
                ?: out.optString("state").takeIf { it.isNotBlank() }
                ?: status
        } else ""
        return out.put("status", OpenCodeCore.lifecycleStatus(out.optString("state"))).put("reason", reason)
    }

    /** Current OpenCode state for the dashboard and module-open gate; never includes secrets. */
    private fun statusRaw(ctx: Context, paths: Paths, cfg: Config, restartIfChanged: Boolean = true): JSONObject {
        val out = JSONObject().put("installed", installed(paths)).put("catalog", OpenCodeCore.catalogJson())
            .put("freeRoutes", JSONArray(AiModelsCore.FREE_ROUTES))
            .put("providersMeta", providerMeta(ctx))
        if (!installed(paths)) return out.put("state", "not-installed").put("models", 0)
            .put("message", "OpenCode is not installed.").put("providers", JSONArray())
        // Read the live catalog BEFORE writing config, so selection can never move backwards
        // from a healed live default to a stale saved id.
        val earlyDaemon = daemon()
        val earlyPass = password(paths)
        val earlyRunning = earlyDaemon?.state == Supervisor.State.RUNNING && earlyPass != null
        var liveProviders = if (earlyRunning) fetchProviders(earlyPass!!) else null
        var liveModels = if (earlyRunning) fetchModels(earlyPass!!, liveProviders) else null
        // OpenCode's real catalog feeds selection; it is filtered to saved providers inside
        // selection(), then remembered only for those providers.
        val earlyLive = OpenCodeCore.parseLiveCatalog(liveProviders, liveModels).models.map { "${it.providerId}/${it.id}" }
        val (changed, configured) = runCatching { syncConfig(ctx, paths, cfg, earlyLive) }.getOrElse {
            return out.put("state", "config-error").put("models", 0).put("error", "config-write-failed")
                .put("message", "Could not write the OpenCode configuration: ${it.message?.take(160) ?: "unknown error"}")
        }
        out.put("configuredProviders", JSONArray(configured.map { it.id }))
        out.put("configChanged", changed)
        val earlyLoaded = modelsFrom(configured, liveProviders, liveModels)
        if (earlyLoaded.isNotEmpty()) rememberLiveModels(ctx, earlyLoaded)
        if (configured.isEmpty()) {
            return out.put("state", "needs-provider").put("models", 0)
                .put("providers", JSONArray()).put("defaultModel", JSONObject.NULL)
                .put("availableModels", JSONArray())
                .put("message", "Connect a provider (for example Token Harbor) and press Test connection before saving.")
        }
        val (defaultModel, title, small) = selection(ctx, configured, readJson(configFile(paths))?.optString("model"))
        out.put("defaultModel", defaultModel ?: JSONObject.NULL)
            .put("titleModel", title ?: JSONObject.NULL).put("smallModel", small ?: JSONObject.NULL)
        val d = daemon()
        if (d == null || d.state == Supervisor.State.STOPPED) {
            return out.put("state", "stopped").put("models", 0).put("providers", JSONArray())
                .put("message", "OpenCode is stopped. Press Start to launch the module.")
        }
        if (d.state == Supervisor.State.BACKOFF || d.restarts > 2) {
            return out.put("state", "config-error").put("models", 0).put("providers", JSONArray())
                .put("error", "module-crash-loop")
                .put("message", "OpenCode could not stay running: ${logError(d).ifBlank { "crash loop (${d.restarts} restarts)" }}")
        }
        if (d.state == Supervisor.State.STARTING) {
            return out.put("state", "starting").put("models", 0).put("providers", JSONArray())
                .put("message", "OpenCode is starting; waiting for its API and models…")
        }
        if (changed && restartIfChanged) {
            restart(ctx, paths)
            liveProviders = null; liveModels = null // the restart may expose a different catalog
            daemon()?.let { fresh ->
                if (fresh.state == Supervisor.State.BACKOFF) {
                    return out.put("state", "config-error").put("models", 0).put("providers", JSONArray())
                        .put("error", "module-crash-loop")
                        .put("message", "OpenCode rejected its configuration: ${logError(fresh).ifBlank { "bad file reference" }}")
                }
            }
        }
        val pass = password(paths) ?: return out.put("state", "config-error").put("models", 0)
            .put("providers", JSONArray()).put("error", "no-password")
            .put("message", "OpenCode has no sign-in password file yet.")
        val providers = liveProviders ?: fetchProviders(pass)
        val models = liveModels ?: fetchModels(pass, providers)
        if (providers == null || (providers.optJSONArray("all") == null && models == null)) {
            val tailErr = daemon()?.let { logError(it) }.orEmpty()
            val badConfig = Regex("bad file reference|Configuration is invalid", RegexOption.IGNORE_CASE).containsMatchIn(tailErr)
            return out.put("state", if (badConfig) "config-error" else "error").put("models", 0).put("providers", JSONArray())
                .put("error", if (badConfig) "config-invalid" else "api-unreachable")
                .put("message", if (tailErr.isNotBlank()) "OpenCode did not answer on port $PORT: $tailErr"
                    else "OpenCode did not answer its API on port $PORT; check its logs or restart the module.")
        }
        val st = OpenCodeCore.verify(configured, defaultModel, providers, models, fallbackChain(ctx), preference(ctx))
        rememberLiveModels(ctx, st.available)
        val healed = st.defaultModel
        if (st.state == "ready" && healed != null && healed != defaultModel) {
            // Self-heal: the configured default is no longer offered. Keep the live replacement
            // in the config and the metadata so the next start uses it, without a restart.
            val root = meta(ctx)
            val title = OpenCodeCore.matchModel(root.optString("titleModel"), st.available) ?: healed
            val small = OpenCodeCore.matchModel(root.optString("smallModel"), st.available) ?: healed
            root.put("defaultModel", healed)
            if (title != root.optString("titleModel")) root.put("titleModel", title)
            if (small != root.optString("smallModel")) root.put("smallModel", small)
            saveMeta(ctx, root)
            runCatching {
                val slots = agentSlots(ctx, st.available, healed)
                writeJson(configFile(paths), OpenCodeCore.buildConfig(readJson(configFile(paths)), configured, healed, title, small, slotsMap(slots)))
            }
        }
        val state = if (st.state == "error") "config-error" else st.state
        out.put("state", state).put("providers", JSONArray(st.providers)).put("models", st.models)
            .put("defaultModel", st.defaultModel ?: JSONObject.NULL)
            .put("availableModels", JSONArray(st.available))
            .put("chatModels", JSONArray(OpenCodeCore.chatModels(configured, st.available)))
            .put("message", st.message).put("error", st.error ?: JSONObject.NULL)
            .put("warning", st.warning ?: JSONObject.NULL)
            .put("catalogSource", st.catalogSource)
            .put("providerStates", JSONArray().apply {
                st.providerStates.forEach { p -> put(JSONObject().put("id", p.id).put("state", p.state)
                    .put("models", p.models).put("reason", p.reason)) }
            })
        val root = meta(ctx)
        out.put("preference", preference(ctx)).put("fallbackChain", JSONArray(fallbackChain(ctx)))
            .put("fallbackAttempts", JSONArray().apply {
                st.attempts.forEach { a -> put(JSONObject().put("model", a.model).put("live", a.live).put("matched", a.matched ?: JSONObject.NULL)) }
            })
            .put("agents", agentSlots(ctx, st.available, st.defaultModel))
            .put("sessions", root.optJSONObject("sessions") ?: JSONObject())
            .put("defaultLocal", OpenCodeCore.isLocalModel(st.defaultModel))
            .put("localModels", st.available.count { OpenCodeCore.isLocalModel(it) })
            .put("cloudModels", st.available.count { !OpenCodeCore.isLocalModel(it) })
        return out
    }

    private fun headers(spec: OpenCodeCore.ProviderSpec, key: String): Map<String, String> {
        val h = LinkedHashMap<String, String>()
        h["Content-Type"] = "application/json"
        h["Accept"] = "application/json"
        when (spec.id) {
            "anthropic" -> { if (key.isNotBlank()) h["x-api-key"] = key; h["anthropic-version"] = "2023-06-01" }
            "gemini" -> if (key.isNotBlank()) h["x-goog-api-key"] = key
            else -> if (key.isNotBlank()) h["Authorization"] = "Bearer $key"
        }
        return h
    }

    private fun http(url: String, method: String, headers: Map<String, String>, body: JSONObject?, timeoutMs: Int = 20_000): Pair<Int, JSONObject?> {
        val c = URL(url).openConnection() as HttpURLConnection
        c.requestMethod = method
        c.connectTimeout = 8_000; c.readTimeout = timeoutMs
        c.instanceFollowRedirects = false
        for ((k, v) in headers) c.setRequestProperty(k, v)
        try {
            if (body != null) {
                c.doOutput = true
                c.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            }
            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            val text = stream?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
            val json = runCatching { JSONObject(text) }.getOrNull()
            return code to json
        } finally { c.disconnect() }
    }

    private fun errorText(json: JSONObject?, fallback: String): String {
        val e = json?.optJSONObject("error")?.optString("message")?.takeIf { it.isNotBlank() }
            ?: json?.optString("error")?.takeIf { it.isNotBlank() && it != "null" }
            ?: json?.optString("message")?.takeIf { it.isNotBlank() }
            ?: fallback
        return e.take(240)
    }

    /** Real Test connection: provider /models plus one minimal completion; reports latency/count/error. */
    fun testProvider(
        ctx: Context, paths: Paths, cfg: Config,
        rawProvider: String, rawKey: String, baseUrl: String = "", defaultModel: String = "",
    ): JSONObject {
        val provider = OpenCodeCore.providerId(rawProvider)
            ?: return JSONObject().put("ok", false).put("error", "Unknown provider id").put("testedAt", System.currentTimeMillis())
        val existing = readJson(configFile(paths))
        val normalizedBase = baseUrl.trim().trimEnd('/').ifEmpty { null }
        val spec = OpenCodeCore.specFor(provider, existing, normalizedBase)
        val key = rawKey.trim()
        val kErr = OpenCodeCore.keyError(key, spec.requiresKey)
        if (kErr != null) return JSONObject().put("ok", false).put("provider", provider).put("error", kErr).put("testedAt", System.currentTimeMillis())
        if (spec.baseUrl.isBlank()) return JSONObject().put("ok", false).put("provider", provider)
            .put("error", "Enter the provider base URL (for example https://host/v1)").put("testedAt", System.currentTimeMillis())
        val base = spec.baseUrl.trimEnd('/')
        val h = headers(spec, key)
        val started = System.currentTimeMillis()
        var models: List<String> = emptyList()
        var error: String? = null
        val modelsUrl = when (provider) {
            "gemini" -> "$base/models"
            else -> "$base/models"
        }
        try {
            val (code, json) = http(modelsUrl, "GET", h, null)
            if (code in 200..299) {
                models = OpenCodeCore.parseModelIds(json)
                if (models.isEmpty()) error = "The provider returned an empty model list"
            } else error = "Models check failed (HTTP $code): ${errorText(json, "no details")}"
        } catch (e: Exception) {
            error = "Models check failed: ${e.message?.take(120) ?: e.javaClass.simpleName}"
        }
        val picked = OpenCodeCore.matchModel(defaultModel.trim().removePrefix("$provider/"), models)
            ?: models.firstOrNull() ?: spec.models.firstOrNull() ?: "default"
        var completionOk = false
        if (error == null) {
            try {
                val (code, json) = when (provider) {
                    "anthropic" -> http("$base/messages", "POST", h,
                        JSONObject().put("model", picked).put("max_tokens", 1)
                            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", "ping"))))
                    "gemini" -> http("$base/models/${picked.removePrefix("models/")}:generateContent", "POST", h,
                        JSONObject().put("contents", JSONArray().put(JSONObject().put("parts", JSONArray().put(JSONObject().put("text", "ping")))))
                            .put("generationConfig", JSONObject().put("maxOutputTokens", 1)))
                    else -> http("$base/chat/completions", "POST", h,
                        JSONObject().put("model", picked).put("max_tokens", 1).put("stream", false)
                            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", "ping"))))
                }
                if (code in 200..299) completionOk = true
                else error = "Completion check failed (HTTP $code): ${errorText(json, "no details")}"
            } catch (e: Exception) {
                error = "Completion check failed: ${e.message?.take(120) ?: e.javaClass.simpleName}"
            }
        }
        val latency = System.currentTimeMillis() - started
        val ok = error == null && models.isNotEmpty() && completionOk
        val result = JSONObject().put("ok", ok).put("provider", provider).put("latencyMs", latency)
            .put("models", JSONArray(models)).put("modelCount", models.size).put("model", picked)
            .put("error", error ?: JSONObject.NULL).put("testedAt", System.currentTimeMillis())
        patchProvider(ctx, provider) {
            it.put("lastTestedAt", System.currentTimeMillis()).put("lastTestOk", ok)
                .put("lastTestError", error ?: "").put("lastTestLatencyMs", latency)
                .put("lastModels", JSONArray(models))
            if (normalizedBase != null) it.put("baseUrl", normalizedBase)
        }
        return result
    }

    /** Test connection then save through the vault, pin discovered models, restart and verify. */
    fun configureProvider(
        ctx: Context, paths: Paths, cfg: Config,
        rawProvider: String, rawKey: String, baseUrl: String = "", models: String = "",
        defaultModel: String = "", titleModel: String = "", smallModel: String = "",
        verified: Boolean = false,
    ): JSONObject {
        val provider = OpenCodeCore.providerId(rawProvider)
            ?: return JSONObject().put("ok", false).put("error", "Unknown provider id").put("state", "config-error")
        val test = testProvider(ctx, paths, cfg, provider, rawKey, baseUrl, defaultModel)
        if (!test.optBoolean("ok")) {
            return test.put("state", "config-error").apply {
                put("error", test.optString("error", "Connection test failed"))
                put("message", "Connection test failed: ${test.optString("error", "unknown error")}. Nothing was saved.")
            }
        }
        val discovered = test.optJSONArray("models")?.let { a -> (0 until a.length()).map { a.optString(it) }.filter { it.isNotBlank() } }.orEmpty()
        val csv = models.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        val chosenModels = discovered.ifEmpty { csv }.ifEmpty { OpenCodeCore.specFor(provider, readJson(configFile(paths)), baseUrl).models }
        val key = rawKey.trim()
        if (key.isNotEmpty()) {
            val vault = CredentialVault(ctx)
            vault.set("opencode.$provider", MODULE, "$provider API key", provider, key)
        } else if (OpenCodeCore.specFor(provider, readJson(configFile(paths)), baseUrl).requiresKey) {
            return JSONObject().put("ok", false).put("error", "Enter the provider API key").put("state", "config-error")
        }
        val pickedDefault = OpenCodeCore.matchModel(defaultModel.trim().removePrefix("$provider/"), chosenModels)
            ?: OpenCodeCore.matchModel(test.optString("model"), chosenModels) ?: chosenModels.firstOrNull()
        val pickedTitle = OpenCodeCore.matchModel(titleModel.trim().removePrefix("$provider/"), chosenModels) ?: pickedDefault
        val pickedSmall = OpenCodeCore.matchModel(smallModel.trim().removePrefix("$provider/"), chosenModels) ?: pickedDefault
        patchProvider(ctx, provider) {
            it.put("enabled", true).put("baseUrl", baseUrl.trim()).put("models", JSONArray(chosenModels))
                .put("lastTestedAt", test.optLong("testedAt")).put("lastTestOk", true).put("lastTestError", "")
        }
        val root = meta(ctx)
        val qualifiedDefault = pickedDefault?.let { "$provider/$it" }
        if (qualifiedDefault != null) root.put("defaultModel", qualifiedDefault)
        if (pickedTitle != null) root.put("titleModel", "$provider/$pickedTitle")
        if (pickedSmall != null) root.put("smallModel", "$provider/$pickedSmall")
        saveMeta(ctx, root)
        val (_, _) = syncConfig(ctx, paths, cfg)
        val restarted = restart(ctx, paths)
        val status = status(ctx, paths, cfg, restartIfChanged = false)
        val ready = status.optString("state") == "ready"
        return status.put("ok", ready).put("provider", provider).put("restarted", restarted)
            .put("test", test)
            .apply {
                if (!ready) {
                    if (!has("error") || opt("error") == JSONObject.NULL) put("error", "provider-not-exposed")
                    put("message", "Saved and tested $provider, but OpenCode is not ready: ${status.optString("message")}")
                }
            }
    }

    /** Enable/disable a saved provider (disabled providers are excluded from opencode.json). */
    fun setProviderEnabled(ctx: Context, paths: Paths, cfg: Config, rawProvider: String, enabled: Boolean): JSONObject {
        val provider = OpenCodeCore.providerId(rawProvider)
            ?: return JSONObject().put("ok", false).put("error", "Unknown provider id")
        patchProvider(ctx, provider) { it.put("enabled", enabled) }
        val (_, _) = syncConfig(ctx, paths, cfg)
        if (enabled) restart(ctx, paths)
        return status(ctx, paths, cfg, restartIfChanged = false).put("ok", true).put("provider", provider)
    }

    /**
     * Edits the model routing kept in metadata: per-agent slots, a per-session model (the
     * chosen one becomes the live default now and is remembered for that session), the ordered
     * fallback chain and the local/cloud preference. Backward compatible; keys are never read
     * or written here.
     */
    fun updateModels(ctx: Context, paths: Paths, cfg: Config, body: JSONObject): JSONObject {
        val current = status(ctx, paths, cfg, restartIfChanged = false)
        val live = current.optJSONArray("availableModels")?.let { a -> (0 until a.length()).map { a.optString(it) }.filter { it.isNotBlank() } }.orEmpty()
        val root = meta(ctx)
        var changed = false
        body.optJSONObject("agents")?.let { overrides ->
            root.put("agents", OpenCodeCore.agentSlots(root.optJSONObject("agents"), overrides, live, current.optString("defaultModel").takeIf { it.isNotBlank() }))
            changed = true
        }
        if (body.has("session") && body.has("model")) {
            val sessions = root.optJSONObject("sessions") ?: JSONObject()
            val sid = body.optString("session").trim().ifEmpty { "default" }
            val raw = body.optString("model").trim()
            if (raw.isEmpty()) {
                sessions.remove(sid)
            } else {
                val picked = OpenCodeCore.matchModel(raw, live)
                    ?: raw.takeIf { live.isEmpty() && OpenCodeCore.defaultModelParts(it) != null }
                    ?: return current.put("ok", false).put("error", "Pick a model from the list")
                sessions.put(sid, picked)
                root.put("defaultModel", picked).put("titleModel", picked).put("smallModel", picked)
            }
            root.put("sessions", sessions)
            changed = true
        }
        body.optJSONArray("fallback")?.let { arr ->
            val raw = (0 until arr.length()).mapNotNull { arr.optString(it).trim().takeIf(String::isNotEmpty) }
            val clean = if (live.isNotEmpty()) raw.mapNotNull { OpenCodeCore.matchModel(it, live) } else raw
            root.put("fallbackChain", JSONArray(clean.distinct()))
            changed = true
        }
        body.optString("preference").takeIf { it in setOf("auto", "local", "cloud") }?.let { root.put("preference", it); changed = true }
        if (!changed) return current.put("ok", false).put("error", "Nothing to change")
        saveMeta(ctx, root)
        syncConfig(ctx, paths, cfg)
        return status(ctx, paths, cfg, restartIfChanged = false).put("ok", true)
    }

    /**
     * Sets the default/title/small model from the full live list (the dashboard's all-models
     * picker and the Repair action). Any exposed model id is accepted, qualified or bare.
     */
    fun setDefaultModel(ctx: Context, paths: Paths, cfg: Config, rawModel: String): JSONObject {
        val current = status(ctx, paths, cfg, restartIfChanged = false)
        val live = current.optJSONArray("availableModels")?.let { a -> (0 until a.length()).map { a.optString(it) }.filter { it.isNotBlank() } }.orEmpty()
        val existing = readJson(configFile(paths))
        val configured = configured(ctx, paths, existing)
        val picked = OpenCodeCore.matchModel(rawModel, live)
            ?: rawModel.trim().takeIf { live.isEmpty() && OpenCodeCore.defaultModelParts(it) != null }
            ?: return current.put("ok", false).put("error", "Pick a model from the list")
        val pickedProvider = OpenCodeCore.defaultModelParts(picked)?.providerId
        if (pickedProvider == null || configured.none { it.id == pickedProvider }) {
            return current.put("ok", false).put("error", "That model's provider is not saved")
        }
        val root = meta(ctx)
        root.put("defaultModel", picked).put("titleModel", picked).put("smallModel", picked)
        saveMeta(ctx, root)
        runCatching { writeJson(configFile(paths), OpenCodeCore.buildConfig(existing, configured, picked, picked, picked)) }
        return status(ctx, paths, cfg, restartIfChanged = false).put("ok", true).put("defaultModel", picked)
    }


    // ---- OCUI-1 chat proxy: sessions, messages, abort over the running OpenCode server ----

    private fun ocHeaders(pass: String): Map<String, String> = mapOf(
        "Authorization" to "Basic " + Base64.getEncoder().encodeToString("opencode:$pass".toByteArray()),
        "Content-Type" to "application/json",
        "Accept" to "application/json")

    /** Honest not-ready answer shared by every chat route; no password or key ever leaves here. */
    private fun chatNotReady(st: JSONObject): JSONObject = JSONObject()
        .put("ok", false).put("state", st.optString("state")).put("status", st.optString("status"))
        .put("error", "opencode-not-ready")
        .put("message", st.optString("message").ifBlank { "OpenCode is not ready." })
        .put("sessions", JSONArray()).put("messages", JSONArray()).put("models", JSONArray())

    private fun chatPass(paths: Paths, st: JSONObject): Pair<String?, JSONObject?> {
        if (st.optString("state") != "ready") return null to chatNotReady(st)
        val pass = password(paths)
            ?: return null to JSONObject().put("ok", false).put("state", "config-error")
                .put("error", "no-password").put("message", "OpenCode has no sign-in password file yet.")
        return pass to null
    }

    private fun localArray(path: String, pass: String): JSONArray? = runCatching {
        val c = URL("http://127.0.0.1:$PORT$path").openConnection() as HttpURLConnection
        c.connectTimeout = 1200; c.readTimeout = 5000
        c.setRequestProperty("Authorization", "Basic " + Base64.getEncoder().encodeToString("opencode:$pass".toByteArray()))
        try {
            if (c.responseCode !in 200..299) null else {
                val text = c.inputStream.readBytes().toString(Charsets.UTF_8)
                runCatching { JSONArray(text) }.getOrNull() ?: JSONObject(text).optJSONArray("data")
            }
        } finally { c.disconnect() }
    }.getOrNull()

    /** Free-only, configured-provider chat models (strength-sorted) plus the lifecycle state. */
    fun chatModelsInfo(ctx: Context, paths: Paths, cfg: Config): JSONObject {
        val st = status(ctx, paths, cfg, restartIfChanged = false)
        val live = st.optJSONArray("availableModels")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList()
        val configuredIds = st.optJSONArray("configuredProviders")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList()
        val configured = configuredIds.map { OpenCodeCore.Configured(it, "", "", emptyList(), "") }
        val models = OpenCodeCore.chatModels(configured, live)
        val wanted = st.optString("defaultModel").takeIf { it.isNotBlank() }
        val picked = OpenCodeCore.matchModel(wanted, models) ?: models.firstOrNull()
        return JSONObject().put("ok", st.optString("state") == "ready")
            .put("state", st.optString("state")).put("status", st.optString("status"))
            .put("models", JSONArray(models)).put("defaultModel", picked ?: JSONObject.NULL)
            .put("configuredProviders", JSONArray(configuredIds))
            .put("catalogSource", st.optString("catalogSource"))
            .put("message", st.optString("message"))
    }

    /** Conversation list from the running OpenCode server (legacy /session, then /api/session). */
    fun listSessions(ctx: Context, paths: Paths, cfg: Config): JSONObject {
        val st = status(ctx, paths, cfg, restartIfChanged = false)
        val (pass, err) = chatPass(paths, st); if (err != null) return err
        val arr = localArray("/session", pass!!) ?: localArray("/api/session", pass)
            ?: return JSONObject().put("ok", false).put("error", "api-unreachable")
                .put("message", "OpenCode did not answer its sessions API.").put("sessions", JSONArray())
        val sessions = JSONArray()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = OpenCodeCore.validateSessionId(o.optString("id")) ?: continue
            sessions.put(JSONObject().put("id", id)
                .put("title", o.optString("title").ifBlank { o.optString("name").ifBlank { id } })
                .put("updated", o.opt("updated")?.toString() ?: o.opt("timeUpdated")?.toString() ?: ""))
        }
        return JSONObject().put("ok", true).put("state", "ready").put("status", "running").put("sessions", sessions)
    }

    /** New OpenCode conversation; returns its id. */
    fun createSession(ctx: Context, paths: Paths, cfg: Config, title: String): JSONObject {
        val st = status(ctx, paths, cfg, restartIfChanged = false)
        val (pass, err) = chatPass(paths, st); if (err != null) return err
        val body = JSONObject()
        title.trim().takeIf { it.isNotEmpty() }?.let { body.put("title", it.take(200)) }
        val (code, json) = http("http://127.0.0.1:$PORT/session", "POST", ocHeaders(pass!!), body)
        if (code !in 200..299 || json == null) {
            val (code2, json2) = http("http://127.0.0.1:$PORT/api/session", "POST", ocHeaders(pass), body)
            val id2 = json2?.optString("id")?.let { OpenCodeCore.validateSessionId(it) }
            if (code2 in 200..299 && id2 != null) return JSONObject().put("ok", true).put("sessionId", id2)
                .put("session", JSONObject().put("id", id2).put("title", json2.optString("title")))
            return JSONObject().put("ok", false).put("error", "session-create-failed")
                .put("message", errorText(json2 ?: json, "OpenCode rejected the new session (HTTP $code2)."))
        }
        val id = OpenCodeCore.validateSessionId(json.optString("id"))
            ?: return JSONObject().put("ok", false).put("error", "session-create-failed")
                .put("message", "OpenCode answered without a session id.")
        return JSONObject().put("ok", true).put("sessionId", id)
            .put("session", JSONObject().put("id", id).put("title", json.optString("title").ifBlank { id }))
    }

    private fun partsText(parts: JSONArray?): String {
        if (parts == null) return ""
        val out = StringBuilder()
        for (i in 0 until parts.length()) {
            val part = parts.optJSONObject(i) ?: continue
            if (part.optString("type") == "text") out.append(part.optString("text"))
        }
        return out.toString()
    }

    /** One session's messages as plain role/content pairs (provider reasoning/tool parts dropped). */
    fun sessionMessages(ctx: Context, paths: Paths, cfg: Config, rawId: String): JSONObject {
        val id = OpenCodeCore.validateSessionId(rawId)
            ?: return JSONObject().put("ok", false).put("error", "bad-session-id").put("message", "No such session.")
        val st = status(ctx, paths, cfg, restartIfChanged = false)
        val (pass, err) = chatPass(paths, st); if (err != null) return err
        val arr = localArray("/session/$id/message", pass!!) ?: localArray("/api/session/$id/message", pass)
            ?: return JSONObject().put("ok", false).put("error", "api-unreachable")
                .put("message", "OpenCode did not answer its messages API.").put("messages", JSONArray())
        val messages = JSONArray()
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val info = item.optJSONObject("info")
            val role = info?.optString("role")?.ifBlank { null } ?: item.optString("role").ifBlank { continue }
            val content = partsText(item.optJSONArray("parts"))
            if (content.isBlank()) continue
            messages.put(JSONObject().put("role", role).put("content", content))
        }
        return JSONObject().put("ok", true).put("state", "ready").put("status", "running")
            .put("sessionId", id).put("messages", messages)
    }

    /**
     * Sends one chat message through OpenCode and returns the assistant text. The model must
     * come from [OpenCodeCore.chatModels] (saved provider + free route), never from a bare id.
     */
    fun sendChatMessage(ctx: Context, paths: Paths, cfg: Config, rawId: String, rawModel: String, rawText: String): JSONObject {
        val id = OpenCodeCore.validateSessionId(rawId)
            ?: return JSONObject().put("ok", false).put("error", "bad-session-id").put("message", "No such session.")
        val text = rawText.trim()
        if (text.isEmpty() || text.length > 8000) return JSONObject().put("ok", false)
            .put("error", "bad-message").put("message", "Write a message first (up to 8000 characters).")
        val st = status(ctx, paths, cfg, restartIfChanged = false)
        val (pass, err) = chatPass(paths, st); if (err != null) return err
        val info = chatModelsInfo(ctx, paths, cfg)
        val models = info.optJSONArray("models")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList()
        val picked = OpenCodeCore.matchModel(rawModel.trim().ifEmpty { info.optString("defaultModel") }, models)
            ?: return JSONObject().put("ok", false).put("error", "model-not-available")
                .put("message", "Pick a free model from a saved provider.").put("models", JSONArray(models))
        val ref = OpenCodeCore.defaultModelParts(picked)
            ?: return JSONObject().put("ok", false).put("error", "model-not-available")
        val body = JSONObject()
            .put("parts", JSONArray().put(JSONObject().put("type", "text").put("text", text)))
            .put("model", JSONObject().put("providerID", ref.providerId).put("modelID", ref.id))
        val (code, json) = http("http://127.0.0.1:$PORT/session/$id/message", "POST", ocHeaders(pass!!), body, timeoutMs = 120_000)
        if (code !in 200..299 || json == null) return JSONObject().put("ok", false)
            .put("error", "message-failed").put("message", errorText(json, "OpenCode did not answer (HTTP $code)."))
        val content = partsText(json.optJSONArray("parts")).ifBlank { partsText(json.optJSONObject("info")?.optJSONArray("parts")) }
        if (content.isBlank()) return JSONObject().put("ok", false).put("error", "empty-reply")
            .put("message", "OpenCode answered without text.")
        return JSONObject().put("ok", true).put("sessionId", id).put("model", picked)
            .put("message", JSONObject().put("role", "assistant").put("content", content))
    }

    /** Stops the in-flight reply of one session (OpenCode abort); idempotent on idle sessions. */
    fun abortSession(ctx: Context, paths: Paths, cfg: Config, rawId: String): JSONObject {
        val id = OpenCodeCore.validateSessionId(rawId)
            ?: return JSONObject().put("ok", false).put("error", "bad-session-id").put("message", "No such session.")
        val st = status(ctx, paths, cfg, restartIfChanged = false)
        val (pass, err) = chatPass(paths, st); if (err != null) return err
        val (code, json) = http("http://127.0.0.1:$PORT/session/$id/abort", "POST", ocHeaders(pass!!), JSONObject())
        if (code in 200..299) return JSONObject().put("ok", true).put("sessionId", id).put("aborted", true)
        return JSONObject().put("ok", false).put("sessionId", id).put("error", "abort-failed")
            .put("message", errorText(json, "OpenCode could not stop the reply (HTTP $code)."))
    }

    /** HTML page shown instead of the OpenCode UI when no working provider/model is available. */
    fun blockedPage(status: JSONObject): String {
        val state = status.optString("state")
        val msg = status.optString("message").ifBlank { "OpenCode has no working model." }
            .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        val action = if (state == "stopped") "Press <b>Start</b> in Phone Server → AI → OpenCode." else
            "Open <a href='/#ai'>AI → OpenCode</a> in Phone Server, choose a provider, press <b>Test connection</b>, then save."
        return "<!doctype html><meta charset=utf-8><meta name=viewport content='width=device-width,initial-scale=1'>" +
            "<title>OpenCode is not ready</title><body style='font-family:system-ui;margin:2rem;max-width:40rem'>" +
            "<h1>OpenCode is not ready (${state.ifBlank { "unavailable" }})</h1><p>$msg</p>" +
            "<p>$action Keys are stored in the encrypted vault and never shown in logs.</p></body>"
    }
}
