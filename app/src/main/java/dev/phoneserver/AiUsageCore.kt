package dev.phoneserver

import org.json.JSONArray
import org.json.JSONObject

/**
 * AI usage accounting: how many requests ran, how many tokens they used, what they cost and how
 * long they took. Kept on the phone and read by the dashboard's Usage & Cost card.
 *
 * The store is one JSON object in the AI preferences:
 * `{"total": {...}, "rows": {"<provider>|<model>": {"provider": "...", ...}}}`.
 * Cost is computed when a request is recorded, from the prices set at that time, so changing a
 * provider's price later does not rewrite history.
 */
object AiUsageCore {
    /** Enough to show every model someone actually uses; older, rarer rows are dropped first. */
    const val MAX_ROWS = 40

    fun empty(): JSONObject = JSONObject().put("total", counters()).put("rows", JSONObject())

    /** Reads a stored value, tolerating missing or damaged JSON. */
    fun parse(text: String?): JSONObject = try {
        val o = JSONObject(text ?: "")
        if (o.has("total") && o.optJSONObject("rows") != null) o else empty()
    } catch (_: Exception) {
        empty()
    }

    private fun counters() = JSONObject()
        .put("requests", 0L).put("prompt", 0L).put("completion", 0L)
        .put("cost", 0.0).put("latency", 0L).put("errors", 0L)

    /** USD for [prompt] and [completion] tokens at [priceIn]/[priceOut] dollars per million. */
    fun cost(prompt: Long, completion: Long, priceIn: Double, priceOut: Double): Double =
        if (priceIn <= 0.0 && priceOut <= 0.0) 0.0
        else prompt / 1_000_000.0 * priceIn.coerceAtLeast(0.0) + completion / 1_000_000.0 * priceOut.coerceAtLeast(0.0)

    /**
     * Tokens from an OpenAI-compatible answer: `usage.prompt_tokens` / `completion_tokens`, or
     * `input_tokens` / `output_tokens` from the Responses API. Null when the answer reports none.
     */
    fun usage(response: JSONObject): Pair<Long, Long>? {
        val u = response.optJSONObject("usage") ?: return null
        val prompt = u.optLong("prompt_tokens", u.optLong("input_tokens", -1))
        val completion = u.optLong("completion_tokens", u.optLong("output_tokens", -1))
        if (prompt < 0 && completion < 0) return null
        return prompt.coerceAtLeast(0) to completion.coerceAtLeast(0)
    }

    /** Tokens from one server-sent-events line, when it carries a usage object. */
    fun sseUsage(line: String): Pair<Long, Long>? {
        val text = line.trim().removePrefix("data:").trim()
        if (!text.startsWith("{") || !text.contains("\"usage\"")) return null
        return try { usage(JSONObject(text)) } catch (_: Exception) { null }
    }

    /**
     * Adds one request to [store] and returns it. [ok] keeps failed requests in the counts and the
     * error column; their tokens are zero because a failure usually reports none.
     */
    fun record(store: JSONObject, provider: String, model: String, promptTokens: Long, completionTokens: Long,
               latencyMs: Long, ok: Boolean, cost: Double): JSONObject {
        val prompt = promptTokens.coerceAtLeast(0)
        val completion = completionTokens.coerceAtLeast(0)
        addTo(store.optJSONObject("total") ?: counters(), prompt, completion, latencyMs, ok, cost)
        val rows = store.optJSONObject("rows") ?: JSONObject().also { store.put("rows", it) }
        val key = "$provider|$model"
        val row = rows.optJSONObject(key) ?: JSONObject().put("provider", provider).put("model", model).also { rows.put(key, it) }
        addTo(row, prompt, completion, latencyMs, ok, cost)
        if (rows.length() > MAX_ROWS) {
            // Drop the least-used row, not the newest: a model used once is the safest to forget.
            val victim = rows.keys().asSequence().minByOrNull { rows.optJSONObject(it)?.optLong("requests") ?: 0L }
            if (victim != null) rows.remove(victim)
        }
        store.put("updated", System.currentTimeMillis() / 1000)
        return store
    }

    private fun addTo(c: JSONObject, prompt: Long, completion: Long, latencyMs: Long, ok: Boolean, cost: Double) {
        c.put("requests", c.optLong("requests") + 1)
        c.put("prompt", c.optLong("prompt") + prompt)
        c.put("completion", c.optLong("completion") + completion)
        // A failed request's time is a timeout or an error page, not the model's answer time.
        if (ok) c.put("latency", c.optLong("latency") + latencyMs.coerceAtLeast(0))
        c.put("cost", c.optDouble("cost", 0.0) + cost.coerceAtLeast(0.0))
        if (!ok) c.put("errors", c.optLong("errors") + 1)
    }

    private fun avgLatency(c: JSONObject): Long {
        val done = (c.optLong("requests") - c.optLong("errors")).coerceAtLeast(0)
        return if (done == 0L) 0L else c.optLong("latency") / done
    }

    /**
     * The dashboard shape: totals, an average latency over successful requests, and one row per
     * provider and model with `inputTokens` / `outputTokens` / `avgLatencyMs` already filled in.
     */
    fun summary(store: JSONObject): JSONObject {
        val total = store.optJSONObject("total") ?: counters()
        val rows = JSONArray()
        val by = JSONObject()
        val entries = store.optJSONObject("rows") ?: JSONObject()
        for (key in entries.keys()) {
            val c = entries.optJSONObject(key) ?: continue
            val provider = c.optString("provider", key.substringBefore('|'))
            val model = c.optString("model", key.substringAfter('|', ""))
            by.put("$provider · $model", JSONObject()
                .put("provider", provider).put("model", model)
                .put("requests", c.optLong("requests"))
                .put("inputTokens", c.optLong("prompt"))
                .put("outputTokens", c.optLong("completion"))
                .put("cost", c.optDouble("cost", 0.0))
                .put("avgLatencyMs", avgLatency(c))
                .put("errors", c.optLong("errors")))
            rows.put(c)
        }
        return JSONObject()
            .put("totalRequests", total.optLong("requests"))
            .put("totalTokens", total.optLong("prompt") + total.optLong("completion"))
            .put("inputTokens", total.optLong("prompt"))
            .put("outputTokens", total.optLong("completion"))
            .put("totalCost", total.optDouble("cost", 0.0))
            .put("avgLatencyMs", avgLatency(total))
            .put("errors", total.optLong("errors"))
            .put("byProvider", by)
            .put("updated", store.optLong("updated"))
    }

    /** The chain of models to try, from the stored routing object for [task]. */
    fun chainFor(stored: JSONObject?, task: String): List<String> {
        val o = stored ?: return emptyList()
        fun read(name: String): List<String> = o.optJSONArray(name)?.let { a ->
            (0 until a.length()).mapNotNull { a.optString(it).takeIf(String::isNotEmpty) }
        }.orEmpty()
        return read(task).ifEmpty { read("default") }
    }

    /**
     * The order a chat request tries: the model it asked for, then the routing chain, then the
     * single fallback model. Duplicates are removed; a local model is kept even when it is not
     * running because [AiCore.resolve] reports that reason and the next entry can answer.
     */
    fun chainOrder(requested: String, chain: List<String>, fallback: String = "", max: Int = 4): List<String> =
        (listOf(requested) + chain + listOf(fallback)).filter { it.isNotBlank() }.distinct().take(max.coerceAtLeast(1))

    /**
     * Sends the requested upstream model through [targetProvider] without duplicating its prefix.
     * Model ids are "<provider>/<model>"; the model part itself may contain slashes.
     */
    fun throughProvider(requested: String, targetProvider: String, knownProviders: List<String>): String {
        if (requested.startsWith("$targetProvider/")) return requested
        val source = knownProviders.firstOrNull { requested.startsWith("$it/") }
        val model = if (source != null) requested.removePrefix("$source/") else requested.removePrefix("local/")
        return if (model.isBlank()) "" else "$targetProvider/$model"
    }

    /** Tasks the routing chain can override, in the order the dashboard offers them. */
    val TASKS = listOf("default", "chat", "brief", "coding")
}
