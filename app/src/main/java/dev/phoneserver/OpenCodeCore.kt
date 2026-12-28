package dev.phoneserver

import org.json.JSONObject

/**
 * Pure contract for the OpenCode agent module (Phase 2, REQ-20261228-006).
 * Keeps one lifecycle (`stopped|starting|running|failed` + reason), validates provider
 * config, selects a default model from configured free routes only, and decides when a
 * cached health probe may be reused (re-probe on failure only). No I/O, no secrets.
 */
object OpenCodeCore {
    enum class Lifecycle(val wire: String) { STOPPED("stopped"), STARTING("starting"), RUNNING("running"), FAILED("failed") }

    data class Status(
        val lifecycle: Lifecycle,
        val reason: String = "",
        val port: Int = 4096,
        val defaultModel: String? = null,
        val providers: List<String> = emptyList(),
        val catalogSource: String = "",
    )

    fun lifecycle(wire: String?): Lifecycle = when (wire?.trim()?.lowercase()) {
        "running", "ready" -> Lifecycle.RUNNING
        "starting", "booting" -> Lifecycle.STARTING
        "failed", "error", "not-installed", "config-error", "backoff" -> Lifecycle.FAILED
        else -> Lifecycle.STOPPED
    }

    /** A probe may be reused only when the last probe was healthy for the same config fingerprint. */
    fun canReuseProbe(lastOk: Boolean, lastFingerprint: String, fingerprint: String, force: Boolean): Boolean =
        !force && lastOk && lastFingerprint.isNotEmpty() && lastFingerprint == fingerprint

    /** Fingerprint the configured-provider shape (ids + model lists) but never secrets. */
    fun fingerprint(providerIds: List<String>, modelsByProvider: Map<String, List<String>>): String =
        providerIds.sorted().joinToString("|") { id ->
            val models = (modelsByProvider[id] ?: emptyList()).joinToString(",")
            "$id=$models"
        }

    private val PROVIDER_ID = Regex("^[a-z0-9][a-z0-9_-]{0,63}$")
    fun providerId(raw: String): String? {
        val id = raw.trim().lowercase()
        return if (PROVIDER_ID.matches(id)) id else null
    }

    fun keyError(raw: String): String? {
        val k = raw.trim()
        if (k.isEmpty()) return "Enter an API key."
        if (k.length < 10) return "The API key is too short."
        if (k.any { it.isWhitespace() }) return "The API key must not contain spaces."
        return null
    }

    data class ProviderSpec(
        val id: String,
        val name: String,
        val npm: String,
        val baseUrl: String,
        val models: List<String>,
        val requiresKey: Boolean = true,
    )

    val DEFAULT_SPECS: Map<String, ProviderSpec> = linkedMapOf(
        "nvidia" to ProviderSpec("nvidia", "NVIDIA NIM", "@ai-sdk/openai-compatible", "https://integrate.api.nvidia.com/v1",
            listOf("nvidia/nemotron-3-super-120b-a12b", "nvidia/nemotron-3-nano-30b-a3b")),
        "tokenharbor" to ProviderSpec("tokenharbor", "Token Harbor", "@ai-sdk/openai-compatible", "https://tokenharbor.com/api/v1",
            listOf("deepseek-v4-flash:free", "deepseek-v3.2:free")),
        "groq" to ProviderSpec("groq", "Groq", "@ai-sdk/openai-compatible", "https://api.groq.com/openai/v1",
            listOf("llama-3.1-8b-instant", "llama-3.3-70b-versatile")),
        "mistral" to ProviderSpec("mistral", "Mistral", "@ai-sdk/openai-compatible", "https://api.mistral.ai/v1",
            listOf("mistral-small-latest")),
        "gemini" to ProviderSpec("gemini", "Google Gemini", "@ai-sdk/google", "https://generativelanguage.googleapis.com/v1beta",
            listOf("gemini-2.0-flash")),
        "ollama" to ProviderSpec("ollama", "Ollama / local", "@ai-sdk/openai-compatible", "http://127.0.0.1:11434/v1",
            listOf("qwen2.5:0.5b"), requiresKey = false),
        "custom" to ProviderSpec("custom", "Custom OpenAI-compatible", "@ai-sdk/openai-compatible", "", listOf("default")),
    )

    data class Configured(val id: String, val npm: String, val baseUrl: String, val models: List<String>, val keyFile: String, val requiresKey: Boolean = true)

    /** Build config from configured providers only; keys referenced as relative file names (never embedded). */
    fun buildConfig(configured: List<Configured>, defaultModel: String?): JSONObject {
        val root = JSONObject()
        defaultModel?.let { root.put("model", it); root.put("small_model", it) }
        root.put("enabled_providers", org.json.JSONArray().apply { configured.forEach { put(it.id) } })
        val providers = JSONObject()
        for (c in configured) {
            val opts = JSONObject().put("baseURL", c.baseUrl)
            if (c.requiresKey) opts.put("apiKey", "{file:${c.id}.key}")
            val models = JSONObject()
            for (m in c.models) models.put(m, JSONObject().put("name", m))
            providers.put(c.id, JSONObject().put("npm", c.npm).put("name", c.id).put("options", opts).put("models", models))
        }
        root.put("provider", providers)
        return root
    }

    /** Pick a default model: keep current if still configured+free, else best free configured, else first configured. */
    fun chooseDefault(current: String?, configured: List<Configured>): String? {
        val refs = configured.flatMap { c -> c.models.map { "${c.id}/$it" } }
        if (refs.isEmpty()) return null
        val cur = current?.trim()?.takeIf { it in refs }
        if (cur != null && AiModelsCore.isFreeRef(cur)) return cur
        return AiModelsCore.defaultRef(refs)
    }

    fun configuredFromVault(vaultIds: Set<String>, specs: Map<String, ProviderSpec> = DEFAULT_SPECS): List<Configured> =
        vaultIds.mapNotNull { providerId(it) }.distinct().mapNotNull { id ->
            val spec = specs[id] ?: return@mapNotNull null
            Configured(id, spec.npm, spec.baseUrl, spec.models, "$id.key", spec.requiresKey)
        }

    fun statusJson(s: Status, installed: Boolean, busy: Boolean = false): JSONObject = JSONObject()
        .put("ok", s.lifecycle != Lifecycle.FAILED || s.reason.isNotEmpty())
        .put("installed", installed)
        .put("busy", busy)
        .put("status", s.lifecycle.wire)
        .put("reason", s.reason)
        .put("port", s.port)
        .put("defaultModel", s.defaultModel ?: JSONObject.NULL)
        .put("providers", org.json.JSONArray().apply { s.providers.forEach { put(it) } })
        .put("catalogSource", s.catalogSource)
        .put("message", when (s.lifecycle) {
            Lifecycle.RUNNING -> "Running"
            Lifecycle.STARTING -> "Starting"
            Lifecycle.STOPPED -> if (!installed) "Not installed" else "Stopped"
            Lifecycle.FAILED -> s.reason.ifEmpty { "Failed" }
        })
}
