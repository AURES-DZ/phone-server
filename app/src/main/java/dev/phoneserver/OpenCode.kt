package dev.phoneserver

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Base64

/**
 * Wrapper around the OpenCode module (REQ-20261221-006/007): writes a bounded config that
 * enables only providers with a real key (vault-backed or an existing readable key file),
 * pins model/small_model and the build/plan/title/summary agents to a model that exists, and
 * verifies the running server's /api/provider and /api/model. Secrets stay in CredentialVault
 * and a 0600 key file; values are never returned or logged.
 */
object OpenCode {
    private const val MODULE = "opencode"
    private const val PORT = 4096
    private const val PROOT_LIB = "/var/lib/opencode"
    private const val PROOT_CONFIG = "$PROOT_LIB/.config/opencode"
    private const val PROOT_PASSWORD = "/var/lib/opencode-credentials/password"

    private fun alpineRoot(paths: Paths) = File(paths.root, "alpine")
    private fun libDir(paths: Paths) = File(alpineRoot(paths), PROOT_LIB.trimStart('/'))
    private fun configDir(paths: Paths) = File(alpineRoot(paths), PROOT_CONFIG.trimStart('/'))
    fun configFile(paths: Paths) = File(configDir(paths), "opencode.json")
    private fun passwordFile(paths: Paths) = File(alpineRoot(paths), PROOT_PASSWORD.trimStart('/'))
    private fun keyFile(paths: Paths, provider: String) = File(configDir(paths), "$provider.key")

    private fun installed(paths: Paths) = File(paths.root, "apps/$MODULE").exists() || File(alpineRoot(paths), "opt/opencode/bin/opencode").isFile

    private fun hostFor(prootPath: String, paths: Paths): File =
        if (prootPath.startsWith("$PROOT_LIB/") || prootPath.startsWith("/opt/opencode"))
            File(alpineRoot(paths), prootPath.trimStart('/')) else File(prootPath)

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

    /** Vault entries for the OpenCode module: provider id -> (encrypted) secret. */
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

    /** Materialise vault secrets into 0600 key files and build the bounded provider list. */
    private fun configured(ctx: Context, paths: Paths, existing: JSONObject?): List<OpenCodeCore.Configured> {
        val vault = vaultProviders(ctx)
        for ((id, secret) in vault) {
            val f = keyFile(paths, id)
            f.parentFile?.mkdirs()
            f.writeText(secret)
            lockDown(f)
        }
        return OpenCodeCore.configuredProviders(
            existing = existing,
            vaultIds = vault.keys,
            fileExists = { p -> hostFor(p, paths).isFile },
            keyFileFor = { id -> "$PROOT_CONFIG/$id.key" },
        )
    }

    /** Writes the pinned config when it differs from disk; returns true when it changed. */
    fun syncConfig(ctx: Context, paths: Paths, cfg: Config): Pair<Boolean, List<OpenCodeCore.Configured>> {
        val file = configFile(paths)
        val existing = readJson(file)
        val configured = configured(ctx, paths, existing)
        val defaultModel = OpenCodeCore.chooseDefaultModel(configured, existing?.optString("model"))
        val built = OpenCodeCore.buildConfig(existing, configured, defaultModel)
        val before = existing?.toString() ?: ""
        val after = built.toString()
        val changed = before != after
        if (changed) writeJson(file, built)
        return changed to configured
    }

    private fun password(paths: Paths): String? =
        passwordFile(paths).takeIf { it.isFile }?.readText()?.trim()?.takeIf { it.isNotEmpty() }

    private fun get(port: Int, path: String, pass: String): JSONObject? = runCatching {
        val c = URL("http://127.0.0.1:$port$path").openConnection() as HttpURLConnection
        c.connectTimeout = 1200; c.readTimeout = 1800
        c.setRequestProperty("Authorization", "Basic " + Base64.getEncoder().encodeToString("opencode:$pass".toByteArray()))
        try {
            if (c.responseCode != 200) null else JSONObject(c.inputStream.readBytes().toString(Charsets.UTF_8))
        } finally { c.disconnect() }
    }.getOrNull()

    private fun daemon() = ServerService.supervisor?.daemons?.firstOrNull { it.spec.name == MODULE }

    private fun waitForApi(paths: Paths, attempts: Int = 20): Boolean {
        val pass = password(paths) ?: return false
        repeat(attempts) {
            if (get(PORT, "/api/provider", pass) != null) return true
            Thread.sleep(400)
        }
        return false
    }

    fun restart(ctx: Context, paths: Paths): Boolean {
        val d = daemon()
        if (d != null) { d.restart(); return waitForApi(paths) }
        // The daemon may not be in the supervisor yet during first start: try the dashboard helper.
        return runCatching { ServerService.restart(ctx); waitForApi(paths) }.getOrDefault(false)
    }

    /** Current OpenCode state for the dashboard and module-open gate; never includes secrets. */
    fun status(ctx: Context, paths: Paths, cfg: Config, restartIfChanged: Boolean = true): JSONObject {
        val out = JSONObject().put("installed", installed(paths))
        if (!installed(paths)) return out.put("state", "not-installed").put("models", 0)
            .put("message", "OpenCode is not installed.").put("providers", org.json.JSONArray())
        val (changed, configured) = runCatching { syncConfig(ctx, paths, cfg) }.getOrElse {
            return out.put("state", "error").put("models", 0).put("error", "config-write-failed")
                .put("message", "Could not write the OpenCode configuration: ${it.message?.take(120) ?: "unknown error"}")
        }
        out.put("configuredProviders", org.json.JSONArray(configured.map { it.id }))
        out.put("configChanged", changed)
        if (configured.isEmpty()) {
            return out.put("state", "needs-provider").put("models", 0)
                .put("providers", org.json.JSONArray()).put("defaultModel", JSONObject.NULL)
                .put("message", "Connect a provider (for example Token Harbor) before starting an OpenCode session.")
        }
        val defaultModel = OpenCodeCore.chooseDefaultModel(configured, readJson(configFile(paths))?.optString("model"))
        out.put("defaultModel", defaultModel ?: JSONObject.NULL)
        if (changed && restartIfChanged) restart(ctx, paths)
        val d = daemon()
        if (d == null || d.state != Supervisor.State.RUNNING) {
            return out.put("state", "starting").put("models", 0).put("providers", org.json.JSONArray())
                .put("message", "OpenCode is starting; models are not verified yet.")
        }
        val pass = password(paths) ?: return out.put("state", "error").put("models", 0)
            .put("providers", org.json.JSONArray()).put("error", "no-password")
            .put("message", "OpenCode has no sign-in password file yet.")
        if (changed && restartIfChanged) waitForApi(paths)
        val providers = get(PORT, "/api/provider", pass)
        val models = get(PORT, "/api/model", pass)
        if (providers == null || models == null) {
            return out.put("state", "error").put("models", 0).put("providers", org.json.JSONArray())
                .put("error", "api-unreachable")
                .put("message", "OpenCode did not answer its API on port $PORT; check its logs or restart the module.")
        }
        val st = OpenCodeCore.verify(configured, defaultModel, providers, models)
        out.put("state", st.state).put("providers", org.json.JSONArray(st.providers)).put("models", st.models)
            .put("defaultModel", st.defaultModel ?: JSONObject.NULL).put("message", st.message)
            .put("error", st.error ?: JSONObject.NULL)
        return out
    }

    /** Store an owner-supplied key in CredentialVault and pin/verify the provider config. */
    fun configureProvider(ctx: Context, paths: Paths, cfg: Config, rawProvider: String, rawKey: String, baseUrl: String = "", models: String = ""): JSONObject {
        val provider = OpenCodeCore.providerId(rawProvider)
            ?: return JSONObject().put("ok", false).put("error", "Unknown provider id").put("state", "error")
        OpenCodeCore.keyError(rawKey)?.let { return JSONObject().put("ok", false).put("error", it).put("state", "error") }
        val key = rawKey.trim()
        val existing = readJson(configFile(paths))
        // Optional custom provider fields (only for providers without a built-in spec).
        if (baseUrl.isNotBlank() || models.isNotBlank()) {
            val p = existing?.optJSONObject("provider")?.optJSONObject(provider) ?: JSONObject()
            val opts = p.optJSONObject("options") ?: JSONObject()
            if (baseUrl.isNotBlank()) opts.put("baseURL", baseUrl.trim())
            if (models.isNotBlank()) {
                val map = JSONObject()
                for (m in models.split(',').map { it.trim() }.filter { it.isNotEmpty() }) {
                    map.put(m, JSONObject().put("name", m))
                }
                if (map.length() > 0) p.put("models", map)
            }
            p.put("options", opts)
            val providers = existing?.optJSONObject("provider") ?: JSONObject()
            providers.put(provider, p)
            existing?.put("provider", providers)
        }
        val vault = CredentialVault(ctx)
        vault.set("opencode.$provider", MODULE, "$provider API key", provider, key)
        val (_, _) = syncConfig(ctx, paths, cfg)
        val restarted = restart(ctx, paths)
        val status = status(ctx, paths, cfg, restartIfChanged = false)
        val ready = status.optString("state") == "ready"
        return status.put("ok", ready).put("provider", provider).put("restarted", restarted)
            .apply {
                if (!ready && !has("error")) put("error", "provider-not-exposed")
                if (!ready) put("message", "The OpenCode server did not expose $provider with its default model after restart. " +
                    (status.optString("message")))
            }
    }

    /** HTML page shown instead of the OpenCode UI when no working provider/model is available. */
    fun blockedPage(status: JSONObject): String {
        val msg = status.optString("message").ifBlank { "OpenCode has no working model." }
            .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        return "<!doctype html><meta charset=utf-8><meta name=viewport content='width=device-width,initial-scale=1'>" +
            "<title>OpenCode needs a provider</title><body style='font-family:system-ui;margin:2rem;max-width:40rem'>" +
            "<h1>OpenCode needs a provider</h1><p>$msg</p>" +
            "<p>Open <a href='/#ai'>AI → OpenCode</a> in Phone Server and connect a provider key; it is stored in the encrypted vault and never shown in logs.</p></body>"
    }
}
