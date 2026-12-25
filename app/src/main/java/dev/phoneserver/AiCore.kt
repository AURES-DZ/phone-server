package dev.phoneserver

import org.json.JSONArray
import org.json.JSONObject

/** A cloud AI service the user connected: OpenAI, Google Gemini, or any OpenAI-compatible API. */
class Provider(
    val id: String,
    /** "openai", "gemini" or "compatible". */
    val type: String,
    val name: String,
    val baseUrl: String,
    val apiKey: String,
    /** Chat models it offers, as last listed. */
    val models: List<String>,
    /**
     * Models the user chose to hide. Empty means every listed model is shown. A service with
     * hundreds of models would otherwise flood the chat picker and the fallback list.
     */
    val hidden: List<String> = emptyList(),
    /** Dollars per million input tokens, 0 when the user did not set a price. */
    val priceIn: Double = 0.0,
    /** Dollars per million output tokens, 0 when the user did not set a price. */
    val priceOut: Double = 0.0,
    /** The last health check, kept across restarts; null until one ran (old stored configs). */
    val health: Health? = null,
) {
    /** One /health probe: whether the service answered, how fast, how many models and why not. */
    class Health(val ok: Boolean, val latencyMs: Long, val models: Int, val error: String?, val checkedAt: Long) {
        fun json(): JSONObject = JSONObject().put("ok", ok).put("ms", latencyMs).put("models", models)
            .put("error", error ?: JSONObject.NULL).put("checkedAt", checkedAt)
        companion object {
            fun from(o: JSONObject?): Health? = o?.takeIf { it.has("ok") }?.let {
                Health(it.optBoolean("ok"), it.optLong("ms"), it.optInt("models"),
                    it.optString("error").takeIf { s -> s.isNotEmpty() && s != "null" }, it.optLong("checkedAt"))
            }
        }
    }

    /** For the dashboard: never the key itself. */
    fun toPublic(): JSONObject = JSONObject().put("id", id).put("type", type).put("name", name).put("baseUrl", baseUrl)
        .put("hasKey", apiKey.isNotEmpty()).put("models", JSONArray(models)).put("hidden", JSONArray(hidden))
        .put("priceIn", priceIn).put("priceOut", priceOut).put("health", health?.json() ?: JSONObject.NULL)

    fun toStored(): JSONObject = toPublic().put("apiKey", apiKey).apply { remove("hasKey") }

    /** Keeps the hidden names even when a model disappears for a while; it stays hidden if it returns. */
    fun withModels(m: List<String>) = Provider(id, type, name, baseUrl, apiKey, m, hidden, priceIn, priceOut, health)

    /** Hides [h]; any name that is not in [models] is ignored. */
    fun withHidden(h: Collection<String>) = Provider(id, type, name, baseUrl, apiKey, models, models.filter { it in h }, priceIn, priceOut, health)

    /** Stores the prices used to estimate the cost of new requests. */
    fun withPrices(input: Double, output: Double) = Provider(id, type, name, baseUrl, apiKey, models, hidden, input, output, health)

    /** Stores the last health check, so the dashboard keeps its colour after a reload. */
    fun withHealth(h: Health?) = Provider(id, type, name, baseUrl, apiKey, models, hidden, priceIn, priceOut, h)

    /** The models this service should show: the full list minus the hidden ones. */
    val visibleModels get() = AiCore.visibleModels(models, hidden)

    companion object {
        fun from(o: JSONObject) = Provider(
            o.getString("id"), o.getString("type"), o.optString("name"), o.getString("baseUrl"), o.optString("apiKey"),
            o.optJSONArray("models")?.let { a -> (0 until a.length()).map(a::getString) }.orEmpty(),
            o.optJSONArray("hidden")?.let { a -> (0 until a.length()).map(a::getString) }.orEmpty(),
            o.optDouble("priceIn", 0.0), o.optDouble("priceOut", 0.0), Health.from(o.optJSONObject("health")),
        )
    }
}

/**
 * A cloud service the dashboard offers to connect in one tap. [type] follows [Provider];
 * [baseUrl] is prefilled for OpenAI-compatible services and left empty when the type fixes it.
 */
class AiPreset(
    val id: String,
    val name: String,
    val type: String,
    val baseUrl: String,
    val hint: String,
    val keyUrl: String,
    val needsKey: Boolean = true,
) {
    fun json(): JSONObject = JSONObject().put("id", id).put("name", name).put("type", type).put("baseUrl", baseUrl)
        .put("hint", hint).put("keyUrl", keyUrl).put("needsKey", needsKey)
}

/** A model the dashboard offers to download and run on the phone. */
/**
 * [activeBytes] is the part of the weights each token actually runs through. It is all of them
 * for most models; Gemma 4's per-layer embeddings are only looked up, so its E models write
 * and use memory like a model a fraction of their file size.
 */
class LocalModel(val id: String, val name: String, val url: String, val bytes: Long, val sha256: String, val note: String,
                 val activeBytes: Long = bytes, val license: String = "", val optIn: Boolean = false) {
    val file get() = url.substringAfterLast('/')

    /** Rough memory needed to run it with a 4k context: weights plus cache and runtime. */
    val ramMb get() = activeBytes / 1048576 * 13 / 10 + 400
}

/**
 * Where an AI request goes. Model ids carry their origin: "local/<name>" runs on this phone
 * (llama.cpp's server on [LOCAL_PORT]), "<provider id>/<model>" goes to that cloud service.
 * Every service speaks the OpenAI chat API, Gemini through Google's compatibility endpoint.
 */
object AiCore {
    const val PORT = 8090
    const val LOCAL_PORT = 8091

    private const val HF = "https://huggingface.co"
    val CATALOG = listOf(
        LocalModel("qwen2.5-0.5b", "Qwen2.5 0.5B Instruct", "$HF/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/qwen2.5-0.5b-instruct-q4_k_m.gguf",
            491400032, "74a4da8c9fdbcd15bd1f6d01d621410d31c6fc00986f5eb687824e7b93d7a9db", "Fastest; fine for short summaries"),
        LocalModel("qwen2.5-1.5b", "Qwen2.5 1.5B Instruct", "$HF/Qwen/Qwen2.5-1.5B-Instruct-GGUF/resolve/main/qwen2.5-1.5b-instruct-q4_k_m.gguf",
            1117320736, "6a1a2eb6d15622bf3c96857206351ba97e1af16c30d7a74ee38970e434e9407e", "Good balance for most phones"),
        LocalModel("qwen2.5-3b", "Qwen2.5 3B Instruct", "$HF/Qwen/Qwen2.5-3B-Instruct-GGUF/resolve/main/qwen2.5-3b-instruct-q4_k_m.gguf",
            2104932768, "626b4a6678b86442240e33df819e00132d3ba7dddfe1cdc4fbb18e0a9615c62d", "Better answers; needs 6 GB of RAM or more"),
        LocalModel("llama3.2-1b", "Llama 3.2 1B Instruct", "$HF/bartowski/Llama-3.2-1B-Instruct-GGUF/resolve/main/Llama-3.2-1B-Instruct-Q4_K_M.gguf",
            807694464, "6f85a640a97cf2bf5b8e764087b1e83da0fdb51d7c9fab7d0fece9385611df83", "Small and quick"),
        LocalModel("llama3.2-3b", "Llama 3.2 3B Instruct", "$HF/bartowski/Llama-3.2-3B-Instruct-GGUF/resolve/main/Llama-3.2-3B-Instruct-Q4_K_M.gguf",
            2019377696, "6c1a2b41161032677be168d354123594c0e6e67d2b9227c84f296ad037c728ff", "Good writing; needs 6 GB of RAM or more"),
        LocalModel("gemma3-1b", "Gemma 3 1B", "$HF/ggml-org/gemma-3-1b-it-GGUF/resolve/main/gemma-3-1b-it-Q4_K_M.gguf",
            806058240, "8ccc5cd1f1b3602548715ae25a66ed73fd5dc68a210412eea643eb20eb75a135", "Small, multilingual"),
        // Google's quantization-aware 4-bit build: close to full quality at a quarter of the size.
        LocalModel("gemma4-e2b", "Gemma 4 E2B", "$HF/google/gemma-4-E2B-it-qat-q4_0-gguf/resolve/main/gemma-4-E2B_q4_0-it.gguf",
            3349516256, "fa401b55b07ee70a54c6dae3903c783a6e65064312529ea57175cb5f8dec6634",
            "Newest Gemma: smart for its speed, multilingual; runs like a 2B model", activeBytes = 1_450_000_000),
        LocalModel("gemma3-4b", "Gemma 3 4B", "$HF/ggml-org/gemma-3-4b-it-GGUF/resolve/main/gemma-3-4b-it-Q4_K_M.gguf",
            2489757856, "882e8d2db44dc554fb0ea5077cb7e4bc49e7342a1f0da57901c0802ea21a0863", "Best quality here; needs 8 GB of RAM"),
        // REQ-118: optional uncensored distill; opt-in download only, never auto-recommended.
        LocalModel("qwen35-4b-heretic", "Qwen3.5 4B Heretic (uncensored)", "$HF/mradermacher/DeepSeek-V4-Pro-Qwen3.5-4B-UNCENSORED-heretic-GGUF/resolve/main/DeepSeek-V4-Pro-Qwen3.5-4B-UNCENSORED-heretic.Q4_K_M.gguf",
            2783449152, "1f4fc7260a536f3fbbb9bf23fe85f6fe7e544b7a858bedb6fc7f7000e7622b81",
            "Apache-2.0; uncensored Qwen3.5-4B distill (not original DeepSeek); optional download, not auto-recommended; text-only (mmproj/vision not bundled, NOT VERIFIED)",
            license = "Apache-2.0", optIn = true),
    )

    /** How a catalog model suits this phone; see [advise]. */
    class Advice(val fit: String, val recommended: Boolean, val wordsPerSecond: Double?, val reason: String)

    /** Below this an answer feels stuck; a model must reach it to be recommended. */
    const val USABLE_SPEED = 5.0

    /**
     * Advice for each catalog model on a phone with [ramTotalMb] of memory, [freeBytes] free
     * where models are kept and [cores] CPU cores. With a benchmark ([benchTg] tokens/s
     * writing with a model of [benchBytes]), speeds are estimated from it: writing speed is
     * bound by memory bandwidth, so it scales inversely with model size.
     *
     * The recommendation is the largest (best) model that fits comfortably in memory and
     * storage and, when speed can be estimated, still reaches [USABLE_SPEED]. Without a
     * benchmark, phones with fewer than 8 cores aren't recommended models over 1.2 GB.
     */
    fun advise(catalog: List<LocalModel>, ramTotalMb: Long, freeBytes: Long, cores: Int, benchTg: Double?, benchBytes: Long?): Map<String, Advice> {
        fun speed(m: LocalModel) = if (benchTg != null && benchTg > 0 && benchBytes != null && benchBytes > 0) benchTg * benchBytes / m.activeBytes else null
        fun fit(m: LocalModel) = when {
            m.bytes > freeBytes - (512L shl 20) -> "no-space"
            m.ramMb < ramTotalMb * 0.55 -> "fits"
            m.ramMb < ramTotalMb * 0.75 -> "tight"
            else -> "too-big"
        }
        val usable = catalog.filter { m ->
            !m.optIn && fit(m) == "fits" && (speed(m)?.let { it >= USABLE_SPEED } ?: (cores >= 8 || m.activeBytes <= 1_200_000_000L))
        }
        val best = usable.maxByOrNull { it.bytes }
        return catalog.associate { m ->
            val s = speed(m)
            val f = fit(m)
            m.id to Advice(f, m === best, s, when {
                m.optIn -> "Optional model: download only if you choose; never recommended automatically"
                m === best -> if (s != null) "The best model that answers quickly here (about %.0f words/s)".format(s)
                    else "The best model that fits this phone's memory; run the benchmark to check its speed"
                f == "no-space" -> "Not enough free space where models are kept"
                f == "too-big" -> "Needs more memory than this phone has"
                f == "tight" -> "Fits, but leaves little memory for your other apps"
                s != null && s < USABLE_SPEED -> "Fits, but slow here (about %.1f words/s)".format(s)
                s != null -> "About %.0f words/s here".format(s)
                else -> ""
            })
        }
    }

    /**
     * Services worth offering when someone connects AI. The first two have their own API shape;
     * the rest speak the OpenAI protocol, so one code path covers them. Addresses are the ones
     * each service documents for its OpenAI-compatible endpoint.
     */
    val PRESETS = listOf(
        AiPreset("openai", "OpenAI", "openai", "", "GPT and reasoning models", "https://platform.openai.com/api-keys"),
        AiPreset("gemini", "Google Gemini", "gemini", "", "Gemini models; a free API key is available", "https://aistudio.google.com/apikey"),
        AiPreset("openrouter", "OpenRouter", "compatible", "https://openrouter.ai/api/v1",
            "One key for hundreds of models from many companies", "https://openrouter.ai/keys"),
        AiPreset("groq", "Groq", "compatible", "https://api.groq.com/openai/v1",
            "Very fast open models", "https://console.groq.com/keys"),
        AiPreset("deepseek", "DeepSeek", "compatible", "https://api.deepseek.com/v1",
            "Strong coding and reasoning models", "https://platform.deepseek.com/api_keys"),
        AiPreset("mistral", "Mistral AI", "compatible", "https://api.mistral.ai/v1",
            "European models with a free tier", "https://console.mistral.ai/api-keys"),
        AiPreset("nvidia", "NVIDIA NIM", "compatible", "https://integrate.api.nvidia.com/v1",
            "NVIDIA-hosted open models (NIM) with a free API tier; e.g. mistral-large-4", "https://build.nvidia.com/settings/api-keys"),
        AiPreset("xai", "xAI Grok", "compatible", "https://api.x.ai/v1",
            "Grok models", "https://console.x.ai/"),
        AiPreset("together", "Together AI", "compatible", "https://api.together.xyz/v1",
            "Open models hosted for you", "https://api.together.ai/settings/api-keys"),
        AiPreset("fireworks", "Fireworks AI", "compatible", "https://api.fireworks.ai/inference/v1",
            "Fast open models", "https://fireworks.ai/account/api-keys"),
        AiPreset("ollama", "Ollama on your network", "compatible", "http://192.168.1.10:11434/v1",
            "A PC, NAS or another phone running Ollama; no key", "", needsKey = false),
        AiPreset("lmstudio", "LM Studio on your network", "compatible", "http://192.168.1.10:1234/v1",
            "A computer running LM Studio's local server; no key", "", needsKey = false),
        AiPreset("custom", "Other OpenAI-compatible service", "compatible", "",
            "vLLM, LocalAI, llama.cpp, a gateway or any other OpenAI API", "", needsKey = false),
        AiPreset("omniroute", "OmniRoute gateway", "compatible", "http://192.168.1.10:20128/v1",
            "Self-hosted router that falls back across many providers; use the key from its dashboard", "https://github.com/cheaper-inference/OmniRoute"),
    )

    fun preset(id: String): AiPreset? = PRESETS.firstOrNull { it.id == id }

    /** [models] without the names the user hid. Hidden names that no longer exist are ignored. */
    fun visibleModels(models: List<String>, hidden: Collection<String>): List<String> =
        if (hidden.isEmpty()) models else models.filterNot { it in hidden }

    /**
     * Why an optional (opt-in) catalog model cannot start downloading yet, or null when
     * the request may proceed. Custom URLs have no catalog entry and are not gated here.
     */
    fun downloadGate(m: LocalModel?, confirm: Boolean): String? =
        if (m != null && m.optIn && !confirm) "This optional uncensored model needs explicit confirmation (confirm: true)" else null

    /** The API root for a provider [type]; only "compatible" uses the address the user gave. */
    fun baseUrl(type: String, given: String): String = when (type) {
        "openai" -> "https://api.openai.com/v1"
        "gemini" -> "https://generativelanguage.googleapis.com/v1beta/openai"
        else -> given.trim().trimEnd('/')
    }

    fun validBaseUrl(s: String) = Regex("""https?://[A-Za-z0-9.\-\[\]:]+(:\d{1,5})?(/[A-Za-z0-9._~\-/]*)?""").matches(s)

    /** A short id for a provider from its name, unique among [taken]. */
    fun slug(name: String, taken: Collection<String>): String {
        val base = name.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(24).ifEmpty { "ai" }
        if (base != "local" && base !in taken) return base
        return generateSequence(2) { it + 1 }.map { "$base-$it" }.first { it !in taken }
    }

    /** Chat models from a provider's /models list; OpenAI also lists speech, image and embedding models. */
    fun chatModels(type: String, ids: List<String>): List<String> {
        val clean = ids.map { it.removePrefix("models/") }.distinct()
        return when (type) {
            "openai" -> clean.filter { Regex("^(gpt-|o\\d|chatgpt-)").containsMatchIn(it) &&
                !Regex("audio|realtime|tts|transcribe|image|embedding|search|instruct|moderation").containsMatchIn(it) }
            "gemini" -> clean.filter { it.startsWith("gemini") && !Regex("embedding|image|tts|live|aqa").containsMatchIn(it) }
            else -> clean
        }.sorted()
    }

    class Target(
        /** The chat completions URL. */
        val url: String,
        val key: String,
        /** The model name the service knows. */
        val model: String,
        val local: Boolean,
        /** "On this phone" or the service's name, for labels and logs. */
        val label: String,
        /** Why a fallback was used, if it was. */
        val note: String? = null,
        /** The full id that was used. */
        val id: String = "",
    )

    /**
     * Picks where [model] runs. A local model that isn't running, or a phone that is too [hot],
     * uses [fallback] when one is set. Throws IllegalArgumentException for an unknown model and
     * IllegalStateException when nothing can answer.
     */
    fun resolve(model: String, providers: List<Provider>, localAlias: String?, localUp: Boolean, hot: Boolean, fallback: String): Target {
        fun pick(m: String): Target? {
            if (m.startsWith("local/")) {
                if (localAlias == null || m != "local/$localAlias") return null
                return Target("http://127.0.0.1:$LOCAL_PORT/v1/chat/completions", "", localAlias, true, "On this phone", id = m)
            }
            val p = providers.firstOrNull { m.startsWith(it.id + "/") && m.length > it.id.length + 1 } ?: return null
            return Target("${p.baseUrl}/chat/completions", p.apiKey, m.removePrefix(p.id + "/"), false, p.name, id = m)
        }
        val t = pick(model) ?: throw IllegalArgumentException("Unknown model $model")
        if (!t.local || localUp && !hot) return t
        val fb = fallback.takeIf { it.isNotEmpty() && it != model }?.let(::pick)?.takeIf { !it.local }
        if (fb != null) {
            val why = if (!localUp) "the on-phone model isn't running" else "the phone is too hot"
            return Target(fb.url, fb.key, fb.model, false, fb.label, "Used ${fb.label} because $why", fb.id)
        }
        if (!localUp) throw IllegalStateException("The on-phone model isn't running yet. Pick a model in AI → On this phone, or choose a cloud model.")
        return t
    }

    /** The text of a non-streaming chat completion. */
    fun content(response: JSONObject): String =
        response.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")?.optString("content")?.trim().orEmpty()

    /** A provider's error message from its JSON body, in either common shape. */
    fun errorMessage(body: String): String = try {
        val o = JSONObject(body)
        o.optJSONObject("error")?.optString("message")?.takeIf { it.isNotEmpty() } ?: o.optString("error").ifEmpty { body.take(300) }
    } catch (_: Exception) { body.take(300) }

    /**
     * A provider error as it may be stored and shown: no API key, no Authorization/Bearer
     * token, one line, at most 300 characters. Null when there is nothing to report.
     */
    fun safeHealthError(message: String?, apiKey: String? = null): String? {
        var s = message?.replace(Regex("\\s+"), " ")?.trim().orEmpty()
        if (s.isEmpty() || s == "null") return null
        if (!apiKey.isNullOrEmpty()) s = s.replace(apiKey, "[redacted]")
        s = s.replace(Regex("(?i)(authorization\\s*[:=]\\s*)(bearer\\s+)?\\S+")) { m -> m.groupValues[1] + "[redacted]" }
        s = s.replace(Regex("(?i)\\bbearer\\s+[A-Za-z0-9._~+/=-]{8,}"), "Bearer [redacted]")
        return s.take(300)
    }
}

