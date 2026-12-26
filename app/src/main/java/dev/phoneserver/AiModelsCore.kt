package dev.phoneserver

/**
 * App-facing AI model/provider ordering (REQ-20261223-116): prune paid/unusable choices and
 * sort free-first by strength, following the adopted GAPGS FREE_MODEL_ROUTES.md order
 * (updated 25 December 2026). Pure Kotlin so JVM tests pin the exact order and the
 * free/paid classification; Ai and OpenCode use the same rules, and no caller silently
 * defaults to a paid model when a free one is available.
 */
object AiModelsCore {
    /** Adopted free routes in strength order (live-proven first, then size); never paid. */
    val FREE_ROUTES: List<String> = listOf(
        "nvidia/nvidia/nemotron-3.5-super-vl-120b-a12b",
        "opencode/deepseek-v4.1-flash-free",
        "tokenharbor/deepseek-v4.1-flash:free",
        "opencode/muse-ember-1.1-free",
        "opencode/nemotron-3.5-super-vl-free",
        "nvidia/nvidia/nemotron-3-nano-omni-30b-a3b-reasoning",
        "nvidia2/nvidia/nemotron-3-nano-omni-30b-a3b-reasoning",
        "opencode/nemotron-3.5-lightning-free",
        "opencode/mimo-v2.6-flash-free",
        "opencode/flint-v1.1-free",
        "opencode/iceman-free",
        "opencode/hy4-flash-free",
        "opencode/big-pickle",
        "nvidia3/nvidia/nemotron-3-nano-omni-30b-a3b-reasoning",
    )

    /** Services that bill per token (or have no free route); only free routes/free markers pass. */
    private val PAID_PROVIDERS = setOf("openai", "anthropic", "deepseek", "xai", "together", "fireworks")
    /** Providers whose API tier is free unless the user sets a price; tokenharbor/nvidia are per-model. */
    private val FREE_TIER_PROVIDERS = setOf("gemini", "groq", "mistral")
    private val LOCAL_PROVIDERS = setOf("ollama", "lmstudio", "custom", "omniroute", "local", "llama")

    private fun norm(s: String) = s.trim().lowercase().removeSuffix(":free").removeSuffix(":latest")

    /**
     * True when [id] (full provider/model or model-only) is one of the adopted free routes.
     * Matching is exact: a paid Token Harbor variant without the :free suffix must NOT match
     * the free route (REQ-116 paid pruning).
     */
    fun isKnownFree(id: String): Boolean {
        val n = id.trim().lowercase()
        if (n.isEmpty()) return false
        return FREE_ROUTES.any { route ->
            val full = route.trim().lowercase()
            full == n || full.substringAfter('/') == n
        }
    }

    /** Free means usable without paying: an adopted route, a :free/-free marker or local/free tier. */
    fun isFreeModel(providerId: String, model: String, priceIn: Double = 0.0, priceOut: Double = 0.0): Boolean {
        val prov = providerId.trim().lowercase()
        val m = model.trim().lowercase()
        if (prov.isEmpty() || m.isEmpty()) return false
        if (prov in LOCAL_PROVIDERS) return true
        // An explicit user-set price is authoritative: a priced model is paid for this user.
        if (priceIn > 0.0 || priceOut > 0.0) return false
        val full = "$prov/$m"
        if (isKnownFree(full) || isKnownFree(m)) return true
        if (m.endsWith(":free") || m.contains("-free") || m == "big-pickle") return true
        if (prov in PAID_PROVIDERS) return false
        if (prov in FREE_TIER_PROVIDERS) return true
        return false
    }

    /** Strength rank: adopted route index first, other free models next, paid/unverified last. */
    fun rank(providerId: String, model: String): Int {
        val prov = providerId.trim().lowercase()
        val m = model.trim().lowercase()
        val full = "$prov/$m"
        val idx = FREE_ROUTES.indexOfFirst { route ->
            val r = route.trim().lowercase()
            r == full || r.substringAfter('/') == full || r == m || r.substringAfter('/') == m
        }
        if (idx >= 0) return idx
        return if (isFreeModel(prov, m)) 1000 else 10000
    }

    /** A full provider/model reference: provider is the first segment, model may contain slashes. */
    fun isFreeRef(ref: String): Boolean {
        val at = ref.indexOf('/')
        if (at <= 0) return false
        return isFreeModel(ref.substring(0, at), ref.substring(at + 1))
    }

    fun rankRef(ref: String): Int {
        val at = ref.indexOf('/')
        if (at <= 0) return 10000
        return rank(ref.substring(0, at), ref.substring(at + 1))
    }

    /** Free-first by strength; ties alphabetical; duplicates removed. */
    fun sortRefs(refs: List<String>): List<String> =
        refs.distinct().sortedWith(compareBy({ rankRef(it) }, { it.lowercase() }))

    /** Best free model, or the first given model only when every choice is paid. */
    fun defaultRef(refs: List<String>): String? = sortRefs(refs).firstOrNull { isFreeRef(it) } ?: refs.firstOrNull()
}
