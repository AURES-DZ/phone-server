package dev.phoneserver

import org.json.JSONArray
import org.json.JSONObject

/**
 * Pure logic for the OpenCode module (REQ-20261221-018): provider catalog, bounded config,
 * relative key refs (`{file:provider.key}` — OpenCode resolves file refs relative to the
 * config directory), model discovery, default/title/small selection and verification of the
 * running server against /api/provider and /api/model.
 */
object OpenCodeCore {
    data class ProviderSpec(
        val id: String,
        val name: String,
        val npm: String,
        val baseUrl: String,
        val models: List<String>,
        val requiresKey: Boolean = true,
    )

    /** All providers the setup form offers; base URLs are official API roots. */
    val DEFAULT_SPECS: Map<String, ProviderSpec> = linkedMapOf(
        "tokenharbor" to ProviderSpec("tokenharbor", "Token Harbor", "@ai-sdk/openai-compatible", "https://tokenharbor.ai/v1",
            listOf("deepseek-v4.1-flash:free", "mimo-v2.6-flash:free", "deepseek-v4-flash:free", "mimo-v2.5:free")),
        "openai" to ProviderSpec("openai", "OpenAI", "@ai-sdk/openai", "https://api.openai.com/v1",
            listOf("gpt-4o-mini", "gpt-4o", "gpt-4.1-mini")),
        "anthropic" to ProviderSpec("anthropic", "Anthropic", "@ai-sdk/anthropic", "https://api.anthropic.com/v1",
            listOf("claude-3-5-haiku-latest", "claude-3-5-sonnet-latest")),
        "gemini" to ProviderSpec("gemini", "Google Gemini", "@ai-sdk/google", "https://generativelanguage.googleapis.com/v1beta",
            listOf("gemini-2.0-flash", "gemini-1.5-flash")),
        "openrouter" to ProviderSpec("openrouter", "OpenRouter", "@ai-sdk/openai-compatible", "https://openrouter.ai/api/v1",
            listOf("openrouter/auto")),
        "groq" to ProviderSpec("groq", "Groq", "@ai-sdk/openai-compatible", "https://api.groq.com/openai/v1",
            listOf("llama-3.1-8b-instant", "llama-3.3-70b-versatile")),
        "mistral" to ProviderSpec("mistral", "Mistral", "@ai-sdk/openai-compatible", "https://api.mistral.ai/v1",
            listOf("mistral-small-latest", "mistral-large-latest")),
        "xai" to ProviderSpec("xai", "xAI", "@ai-sdk/openai-compatible", "https://api.x.ai/v1",
            listOf("grok-2-latest", "grok-beta")),
        "deepseek" to ProviderSpec("deepseek", "DeepSeek", "@ai-sdk/openai-compatible", "https://api.deepseek.com/v1",
            listOf("deepseek-chat", "deepseek-reasoner")),
        "nvidia" to ProviderSpec("nvidia", "NVIDIA NIM", "@ai-sdk/openai-compatible", "https://integrate.api.nvidia.com/v1",
            listOf("meta/llama-3.1-8b-instruct")),
        "together" to ProviderSpec("together", "Together", "@ai-sdk/openai-compatible", "https://api.together.xyz/v1",
            listOf("meta-llama/Meta-Llama-3.1-8B-Instruct-Turbo")),
        "fireworks" to ProviderSpec("fireworks", "Fireworks", "@ai-sdk/openai-compatible", "https://api.fireworks.ai/inference/v1",
            listOf("accounts/fireworks/models/llama-v3p1-8b-instruct")),
        "ollama" to ProviderSpec("ollama", "Ollama / local llama.cpp", "@ai-sdk/openai-compatible", "http://127.0.0.1:11434/v1",
            listOf("qwen2.5:0.5b", "llama3.2:1b"), requiresKey = false),
        "custom" to ProviderSpec("custom", "Custom OpenAI-compatible", "@ai-sdk/openai-compatible", "",
            listOf("default")),
    )

    /** A configured provider entry read from config or supplied through the vault. */
    data class Configured(
        val id: String,
        val npm: String,
        val baseUrl: String,
        val models: List<String>,
        val keyFile: String,
        val name: String = "",
        val requiresKey: Boolean = true,
    )

    data class Status(
        val state: String,
        val providers: List<String>,
        val models: Int,
        val defaultModel: String?,
        val message: String,
        val error: String? = null,
        val available: List<String> = emptyList(),
        /** An honest note when the default model was repaired, never a failure. */
        val warning: String? = null,
        /** The fallback chain entries and whether the live server offered each one. */
        val attempts: List<ModelAttempt> = emptyList(),
    )

    private val PROVIDER_OK = Regex("^[a-z0-9][a-z0-9_-]{0,63}$")

    fun providerId(raw: String): String? {
        val id = raw.trim().lowercase().replace(' ', '-').replace('.', '-')
        return id.takeIf { PROVIDER_OK.matches(it) }
    }

    /** API key shape check only; the value is never logged or returned. */
    fun keyError(raw: String?, requiresKey: Boolean = true): String? {
        val key = raw?.trim().orEmpty()
        if (key.isEmpty()) return if (requiresKey) "Enter the provider API key" else null
        return when {
            key.length < 8 -> "The API key is too short"
            key.length > 512 -> "The API key is too long"
            key.any { it.isISOControl() || it.isWhitespace() } -> "The API key contains spaces or control characters"
            else -> null
        }
    }

    /** Relative key-file reference as OpenCode expects: always a basename inside the config dir. */
    fun keyRef(path: String): String = path.trim().substringAfterLast('/').substringAfterLast('\\')

    fun specFor(id: String, existing: JSONObject? = null, baseUrlOverride: String? = null): ProviderSpec {
        val base = DEFAULT_SPECS[id] ?: ProviderSpec(id, id.replaceFirstChar { it.uppercase() }, "@ai-sdk/openai-compatible", "", listOf("default"))
        val old = existing?.optJSONObject("provider")?.optJSONObject(id)
        val oldBase = old?.optJSONObject("options")?.optString("baseURL").orEmpty()
        val oldModels = old?.optJSONObject("models")?.keys()?.asSequence()?.toList().orEmpty()
        val url = baseUrlOverride?.trim()?.takeIf { it.isNotEmpty() } ?: oldBase.ifEmpty { base.baseUrl }
        return base.copy(
            baseUrl = url,
            models = oldModels.ifEmpty { base.models },
            requiresKey = if (id == "custom") (keyRequiredForCustom(url)) else base.requiresKey,
        )
    }

    private fun keyRequiredForCustom(url: String): Boolean =
        !(url.startsWith("http://127.0.0.1") || url.startsWith("http://localhost") || url.startsWith("http://10.0.2.2"))

    fun catalogJson(): JSONArray = JSONArray().apply {
        for (s in DEFAULT_SPECS.values) put(JSONObject()
            .put("id", s.id).put("name", s.name).put("npm", s.npm)
            .put("baseUrl", s.baseUrl).put("models", JSONArray(s.models)).put("requiresKey", s.requiresKey))
    }

    /**
     * Providers that have a key on disk: explicit vault entries win, then existing config
     * blocks whose key file exists. Key refs are normalized to a basename relative to the
     * OpenCode config directory.
     */
    fun configuredProviders(
        existing: JSONObject?,
        vaultIds: Set<String>,
        fileExists: (String) -> Boolean,
        baseUrlFor: (String) -> String? = { null },
        keyFileFor: (String) -> String,
    ): List<Configured> {
        val out = LinkedHashMap<String, Configured>()
        val oldProviders = existing?.optJSONObject("provider")
        if (oldProviders != null) {
            for (id in oldProviders.keys()) {
                val p = oldProviders.optJSONObject(id) ?: continue
                val apiKey = p.optJSONObject("options")?.optString("apiKey").orEmpty()
                val raw = apiKey.removePrefix("{file:").removeSuffix("}")
                    .takeIf { apiKey.startsWith("{file:") && apiKey.endsWith("}") } ?: continue
                if (fileExists(raw)) {
                    val spec = specFor(id, existing, baseUrlFor(id))
                    val models = p.optJSONObject("models")?.keys()?.asSequence()?.toList().orEmpty().ifEmpty { spec.models }
                    out[id] = Configured(id, spec.npm, spec.baseUrl, models, keyRef(raw), spec.name, spec.requiresKey)
                }
            }
        }
        for (id in vaultIds.mapNotNull(::providerId)) {
            val spec = specFor(id, existing, baseUrlFor(id))
            val oldModels = oldProviders?.optJSONObject(id)?.optJSONObject("models")?.keys()?.asSequence()?.toList().orEmpty()
            out[id] = Configured(id, spec.npm, spec.baseUrl, oldModels.ifEmpty { spec.models }, keyRef(keyFileFor(id)), spec.name, spec.requiresKey)
        }
        return out.values.sortedBy { it.id }
    }

    /**
     * The default model, always from the models the server really exposes when [liveModels] is
     * given. The owner's explicit choice wins while it is still live, then the existing default,
     * then the [fallback] chain in order, then the first configured provider (never "opencode"),
     * then the first live model. [prefer] ("auto", "local" or "cloud") narrows the repair pool:
     * local models come from the on-phone providers (ollama/llama.cpp). There is no pinned
     * model id: any provider/model works.
     */
    fun chooseDefaultModel(configured: List<Configured>, existingDefault: String? = null, preferredDefault: String? = null, liveModels: List<String> = emptyList(), fallback: List<String> = emptyList(), prefer: String = "auto"): String? {
        val static = configured.flatMap { c -> c.models.map { "${c.id}/$it" } }
        val pool = (if (liveModels.isNotEmpty()) liveModels else static).distinct()
        if (pool.isEmpty()) return null
        val preferred = when (prefer) {
            "local" -> pool.filter { isLocalModel(it) }.ifEmpty { pool }
            "cloud" -> pool.filter { !isLocalModel(it) }.ifEmpty { pool }
            else -> pool
        }
        matchModel(preferredDefault, pool)?.let { return it }
        matchModel(existingDefault, pool)?.let { return it }
        for (f in fallback) matchModel(f, preferred)?.let { return it }
        val first = configured.firstOrNull { it.id != "opencode" && it.models.isNotEmpty() }
            ?: configured.firstOrNull { it.models.isNotEmpty() }
        first?.let { c -> preferred.firstOrNull { defaultModelParts(it)?.providerId == c.id }?.let { return it } }
        return preferred.first()
    }

    /** Providers that run on this phone (llama.cpp through the Ollama-compatible server). */
    private val LOCAL_PROVIDERS = setOf("ollama", "local", "llama")

    fun isLocalModel(model: String?): Boolean {
        val provider = defaultModelParts(model)?.providerId?.lowercase() ?: return false
        return provider in LOCAL_PROVIDERS
    }

    /** One fallback entry and whether the running server offers it. */
    data class ModelAttempt(val model: String, val live: Boolean, val matched: String?)

    /** The fallback chain tried in order, each entry honestly marked live or not. */
    fun fallbackAttempts(fallback: List<String>, live: List<String>): List<ModelAttempt> =
        fallback.map { ModelAttempt(it, isLiveModel(it, live), matchModel(it, live)) }

    /**
     * Agent model slots (build/plan/title/summary plus custom agents), merged from [saved] and
     * [overrides]. Values are matched against [live] when it is known; a blank override removes
     * a slot. Old configs without slots fall back to [defaultModel].
     */
    fun agentSlots(saved: JSONObject?, overrides: JSONObject? = null, live: List<String> = emptyList(), defaultModel: String? = null): JSONObject {
        val out = JSONObject()
        fun put(name: String, raw: String?) {
            val v = raw?.trim().orEmpty()
            if (v.isEmpty()) return
            val matched = if (live.isNotEmpty()) matchModel(v, live) else v.takeIf { defaultModelParts(it) != null }
            if (matched != null) out.put(name, matched)
        }
        val savedSlots = saved ?: JSONObject()
        for (name in savedSlots.keys()) put(name, savedSlots.optString(name))
        val changed = overrides ?: JSONObject()
        for (name in changed.keys()) {
            if (changed.optString(name).isBlank()) out.remove(name) else put(name, changed.optString(name))
        }
        defaultModel?.let { d -> for (a in AGENTS) if (!out.has(a)) out.put(a, d) }
        return out
    }

    /** The built-in OpenCode agents; custom agents are saved next to them. */
    val AGENTS = listOf("build", "plan", "title", "summary")

    /**
     * Merges the pinned config into [existing]. Only configured providers are enabled, key
     * refs are RELATIVE basenames (`{file:tokenharbor.key}`), and model/small_model plus
     * build/plan/title/summary agents point at discovered/existing models.
     */
    fun buildConfig(
        existing: JSONObject?,
        configured: List<Configured>,
        defaultModel: String?,
        titleModel: String? = defaultModel,
        smallModel: String? = defaultModel,
        agentModels: Map<String, String> = emptyMap(),
    ): JSONObject {
        val out = JSONObject(existing?.toString() ?: "{}")
        val providers = JSONObject()
        for (c in configured) {
            val spec = specFor(c.id, existing, c.baseUrl)
            val p = JSONObject()
                .put("npm", c.npm.ifEmpty { spec.npm })
                .put("name", c.name.ifEmpty { spec.name })
            val opts = JSONObject().put("apiKey",
                if (c.requiresKey && c.keyFile.isNotBlank()) "{file:${keyRef(c.keyFile)}}" else "local")
            if (c.baseUrl.isNotBlank()) opts.put("baseURL", c.baseUrl)
            p.put("options", opts)
            val models = JSONObject()
            for (m in c.models) models.put(m, JSONObject().put("name", m))
            p.put("models", models)
            providers.put(c.id, p)
        }
        out.put("provider", providers)
        out.put("enabled_providers", JSONArray(configured.map { it.id }))
        if (defaultModel != null) {
            out.put("model", defaultModel)
            out.put("small_model", smallModel ?: defaultModel)
            val agents = out.optJSONObject("agent") ?: JSONObject()
            for (name in AGENTS + agentModels.keys.filter { it !in AGENTS }) {
                val a = agents.optJSONObject(name) ?: JSONObject()
                val m = agentModels[name] ?: when (name) {
                    "title" -> titleModel ?: defaultModel
                    "summary" -> smallModel ?: defaultModel
                    else -> defaultModel
                }
                if (m != null) a.put("model", m)
                agents.put(name, a)
            }
            out.put("agent", agents)
        } else {
            out.remove("model"); out.remove("small_model")
        }
        out.put("\$schema", "https://opencode.ai/config.json")
        return out
    }

    fun parseProviderIds(providerJson: JSONObject?): List<String> {
        val arr = providerJson?.optJSONArray("data") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            o.optString("id").takeIf { it.isNotEmpty() }
        }
    }

    data class ModelRef(val providerId: String, val id: String)

    fun parseModels(modelJson: JSONObject?): List<ModelRef> {
        val arr = modelJson?.optJSONArray("data") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val id = o.optString("id")
            val provider = o.optString("providerID")
            if (id.isNotEmpty() && provider.isNotEmpty()) ModelRef(provider, id) else null
        }
    }

    /** Parses discovered model ids from provider /models responses (OpenAI, Anthropic, Gemini, Ollama). */
    fun parseModelIds(response: JSONObject?): List<String> {
        if (response == null) return emptyList()
        val out = LinkedHashSet<String>()
        response.optJSONArray("data")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id").ifEmpty { o.optString("name") }.ifEmpty { o.optString("model") }
                if (id.isNotEmpty()) out += id
            }
        }
        response.optJSONArray("models")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id").ifEmpty { o.optString("name") }.removePrefix("models/")
                if (id.isNotEmpty()) out += id
            }
        }
        response.optJSONArray("tags")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("name").ifEmpty { o.optString("model") }
                if (id.isNotEmpty()) out += id
            }
        }
        return out.toList()
    }

    fun defaultModelParts(defaultModel: String?): ModelRef? {
        val d = defaultModel?.trim().orEmpty()
        val at = d.indexOf('/')
        if (at <= 0 || at == d.length - 1) return null
        return ModelRef(d.substring(0, at), d.substring(at + 1))
    }

    /**
     * A model id normalized for matching: provider/model in lower case, without a trailing
     * `:free` or `:latest`. So `tokenharbor/DeepSeek-V4.1-Flash:FREE` matches
     * `tokenharbor/deepseek-v4.1-flash`.
     */
    fun normalizeModel(raw: String?): String? {
        val ref = defaultModelParts(raw) ?: return null
        fun clean(s: String) = s.trim().lowercase().removeSuffix(":free").removeSuffix(":latest")
        val id = clean(ref.id)
        if (id.isEmpty()) return null
        return "${clean(ref.providerId)}/$id"
    }

    /** The entry of [pool] that is [want] (exact spelling first, then normalized); the pool's spelling wins. */
    fun matchModel(want: String?, pool: List<String>): String? {
        val w = want?.trim().orEmpty()
        if (w.isEmpty()) return null
        pool.firstOrNull { it == w }?.let { return it }
        val n = normalizeModel(w) ?: return null
        return pool.firstOrNull { normalizeModel(it) == n }
    }

    fun isLiveModel(want: String?, live: List<String>): Boolean = matchModel(want, live) != null

    /**
     * Verification of the running server against the configured provider/default model.
     * A default that is no longer offered is repaired from the live list and reported as
     * [Status.state] "ready" with a [Status.warning]; only real configuration failures
     * (no provider, no models, no usable model) stay errors.
     */
    fun verify(
        configured: List<Configured>,
        defaultModel: String?,
        providerJson: JSONObject?,
        modelJson: JSONObject?,
        fallback: List<String> = emptyList(),
        prefer: String = "auto",
    ): Status {
        val providers = parseProviderIds(providerJson)
        val models = parseModels(modelJson)
        val available = models.map { "${it.providerId}/${it.id}" }.sorted()
        val attempts = fallbackAttempts(fallback, available)
        if (configured.isEmpty()) {
            return Status("needs-provider", emptyList(), 0, null,
                "Connect a provider (for example Token Harbor) before starting a session.", available = available)
        }
        if (providers.isEmpty() || models.isEmpty()) {
            return Status("error", providers, models.size, defaultModel,
                "OpenCode exposed no models; check the provider configuration.", "models-empty", available, attempts = attempts)
        }
        val chosen = chooseDefaultModel(configured, defaultModel, null, available, fallback, prefer) ?: return Status("error",
            providers, models.size, null, "No default model could be selected from the models OpenCode exposes.", "no-default-model", available, attempts = attempts)
        val matched = matchModel(defaultModel, available)
        if (matched == null) {
            val warning = if (defaultModel.isNullOrBlank()) "Default set to $chosen from the models the server exposes."
                else "Default changed from $defaultModel to $chosen because $defaultModel is no longer offered."
            return Status("ready", providers, models.size, chosen,
                "Ready: ${models.size} models from ${providers.joinToString(", ")}; default $chosen. $warning",
                warning = warning, available = available, attempts = attempts)
        }
        return Status("ready", providers, models.size, matched,
            "Ready: ${models.size} models from ${providers.joinToString(", ")}; default $matched.",
            available = available, attempts = attempts)
    }
}
