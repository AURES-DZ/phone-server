package dev.phoneserver

import org.json.JSONArray
import org.json.JSONObject

/**
 * Pure logic for configuring and verifying the OpenCode module (REQ-20261221-006/007).
 *
 * OpenCode exposes hundreds of models.dev providers even when no key exists, and new sessions
 * default to an arbitrary provider (401/402/429 in silence). This core builds a bounded config:
 * only providers with a real key are enabled, the default/small/title models point at a model
 * that exists, and verification parses /api/provider and /api/model to report an explicit
 * needs-provider or error state instead of letting sessions open silently.
 */
object OpenCodeCore {
    data class ProviderSpec(
        val id: String,
        val npm: String,
        val baseUrl: String,
        val models: List<String>,
    )

    val DEFAULT_SPECS: Map<String, ProviderSpec> = mapOf(
        "tokenharbor" to ProviderSpec(
            id = "tokenharbor",
            npm = "@ai-sdk/openai-compatible",
            baseUrl = "https://tokenharbor.ai/v1",
            models = listOf(
                "deepseek-v4.1-flash:free", "mimo-v2.6-flash:free",
                "deepseek-v4-flash:free", "mimo-v2.5:free",
            ),
        ),
    )

    /** A configured provider entry read from config or supplied through the vault. */
    data class Configured(
        val id: String,
        val npm: String,
        val baseUrl: String,
        val models: List<String>,
        val keyFile: String,
    )

    data class Status(
        val state: String,
        val providers: List<String>,
        val models: Int,
        val defaultModel: String?,
        val message: String,
        val error: String? = null,
    )

    private val PROVIDER_OK = Regex("^[a-z0-9][a-z0-9_-]{0,63}$")

    fun providerId(raw: String): String? {
        val id = raw.trim().lowercase().replace(' ', '-').replace('.', '-')
        return id.takeIf { PROVIDER_OK.matches(it) }
    }

    /** API key shape check only; the value is never logged or returned. */
    fun keyError(raw: String?): String? {
        val key = raw?.trim().orEmpty()
        return when {
            key.isEmpty() -> "Enter the provider API key"
            key.length < 8 -> "The API key is too short"
            key.length > 512 -> "The API key is too long"
            key.any { it.isISOControl() || it.isWhitespace() } -> "The API key contains spaces or control characters"
            else -> null
        }
    }

    fun specFor(id: String, existing: JSONObject? = null): ProviderSpec {
        DEFAULT_SPECS[id]?.let { return it }
        val old = existing?.optJSONObject("provider")?.optJSONObject(id)
        val npm = old?.optString("npm").orEmpty().ifEmpty { "@ai-sdk/openai-compatible" }
        val base = old?.optJSONObject("options")?.optString("baseURL").orEmpty()
            .ifEmpty { "https://api.$id.com/v1" }
        val models = old?.optJSONObject("models")?.keys()?.asSequence()?.toList().orEmpty()
        return ProviderSpec(id, npm, base, models.ifEmpty { listOf("default") })
    }

    /**
     * Providers that have a key on disk: explicit vault entries win, then existing config
     * blocks whose `{file:...}` key path exists. Keeps manually configured TokenHarbor working.
     */
    fun configuredProviders(
        existing: JSONObject?,
        vaultIds: Set<String>,
        fileExists: (String) -> Boolean,
        keyFileFor: (String) -> String,
    ): List<Configured> {
        val out = LinkedHashMap<String, Configured>()
        val oldProviders = existing?.optJSONObject("provider")
        // Existing config providers with a readable key file.
        if (oldProviders != null) {
            for (id in oldProviders.keys()) {
                val p = oldProviders.optJSONObject(id) ?: continue
                val apiKey = p.optJSONObject("options")?.optString("apiKey").orEmpty()
                val file = apiKey.removePrefix("{file:").removeSuffix("}").takeIf { apiKey.startsWith("{file:") && apiKey.endsWith("}") }
                if (file != null && fileExists(file)) {
                    val spec = specFor(id, existing)
                    val models = p.optJSONObject("models")?.keys()?.asSequence()?.toList().orEmpty().ifEmpty { spec.models }
                    out[id] = Configured(id, spec.npm, spec.baseUrl, models, file)
                }
            }
        }
        // Vault providers always exist and get their key file written by the caller.
        for (id in vaultIds.mapNotNull(::providerId)) {
            val spec = specFor(id, existing)
            val oldModels = oldProviders?.optJSONObject(id)?.optJSONObject("models")?.keys()?.asSequence()?.toList().orEmpty()
            out[id] = Configured(id, spec.npm, spec.baseUrl, oldModels.ifEmpty { spec.models }, keyFileFor(id))
        }
        return out.values.sortedBy { it.id }
    }

    /** The default model must exist in a configured provider: prefer the free TokenHarbor model. */
    fun chooseDefaultModel(configured: List<Configured>, existingDefault: String? = null): String? {
        if (configured.isEmpty()) return null
        val all = configured.flatMap { c -> c.models.map { "${c.id}/$it" to c.id } }
        val ids = all.map { it.first }.toSet()
        existingDefault?.takeIf { it in ids }?.let { return it }
        val preferred = listOf("tokenharbor/deepseek-v4.1-flash:free", "tokenharbor/mimo-v2.6-flash:free")
        preferred.firstOrNull { it in ids }?.let { return it }
        configured.firstOrNull { it.id != "opencode" }?.let { c -> return "${c.id}/${c.models.first()}" }
        return all.firstOrNull()?.first
    }

    /**
     * Merges the pinned config into [existing]: only configured providers are enabled, their
     * key path is `{file:...}`, and model/small_model + build/plan/title/summary agents point at
     * the chosen existing model. Unconfigured provider entries are removed from `provider` so
     * the picker cannot select a keyless provider.
     */
    fun buildConfig(existing: JSONObject?, configured: List<Configured>, defaultModel: String?): JSONObject {
        val out = JSONObject(existing?.toString() ?: "{}")
        val providers = JSONObject()
        for (c in configured) {
            val p = JSONObject()
                .put("npm", c.npm)
                .put("name", if (c.id == "tokenharbor") "Token Harbor" else c.id)
            val opts = JSONObject().put("apiKey", "{file:${c.keyFile}}")
            if (c.baseUrl.isNotBlank()) opts.put("baseURL", c.baseUrl)
            p.put("options", opts)
            val models = JSONObject()
            for (m in c.models) models.put(m, JSONObject().put("name", if (c.id == "tokenharbor") m else m))
            p.put("models", models)
            providers.put(c.id, p)
        }
        out.put("provider", providers)
        out.put("enabled_providers", JSONArray(configured.map { it.id }))
        if (defaultModel != null) {
            out.put("model", defaultModel)
            out.put("small_model", defaultModel)
            val agents = out.optJSONObject("agent") ?: JSONObject()
            for (name in listOf("build", "plan", "title", "summary")) {
                val a = agents.optJSONObject(name) ?: JSONObject()
                a.put("model", defaultModel)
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

    fun defaultModelParts(defaultModel: String?): ModelRef? {
        val d = defaultModel?.trim().orEmpty()
        val at = d.indexOf('/')
        if (at <= 0 || at == d.length - 1) return null
        return ModelRef(d.substring(0, at), d.substring(at + 1))
    }

    /** Verification of the running server against the configured provider/default model. */
    fun verify(
        configured: List<Configured>,
        defaultModel: String?,
        providerJson: JSONObject?,
        modelJson: JSONObject?,
    ): Status {
        val providers = parseProviderIds(providerJson)
        val models = parseModels(modelJson)
        if (configured.isEmpty()) {
            return Status("needs-provider", emptyList(), 0, null,
                "Connect a provider (for example Token Harbor) before starting a session.")
        }
        if (providers.isEmpty() || models.isEmpty()) {
            return Status("error", providers, models.size, defaultModel,
                "OpenCode exposed no models; check the provider configuration.", "models-empty")
        }
        val expected = defaultModelParts(defaultModel)
        if (expected == null) {
            return Status("error", providers, models.size, null,
                "No default model could be selected from the configured providers.", "no-default-model")
        }
        if (expected.providerId !in providers || models.none { it.providerId == expected.providerId && it.id == expected.id }) {
            return Status("error", providers, models.size, defaultModel,
                "OpenCode did not expose the configured default model ${defaultModel}.",
                "default-model-missing")
        }
        return Status("ready", providers, models.size, defaultModel,
            "Ready: ${models.size} models from ${providers.joinToString(", ")}; default $defaultModel.")
    }
}
