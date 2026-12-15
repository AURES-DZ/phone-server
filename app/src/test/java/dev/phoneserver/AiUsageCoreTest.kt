package dev.phoneserver

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AiUsageCoreTest {
    @Test fun costUsesMillionsAndIgnoresMissingPrices() {
        assertEquals(0.0, AiUsageCore.cost(1_000_000, 1_000_000, 0.0, 0.0), 0.0)
        assertEquals(3.0, AiUsageCore.cost(1_000_000, 1_000_000, 1.0, 2.0), 1e-9)
        assertEquals(0.0015, AiUsageCore.cost(1_000, 500, 1.0, 1.0), 1e-12)
        // A negative price is a bad setting, not a discount.
        assertEquals(0.0, AiUsageCore.cost(1_000_000, 0, -5.0, 0.0), 0.0)
    }

    @Test fun usageReadsBothOpenAiShapes() {
        assertEquals(10L to 4L, AiUsageCore.usage(JSONObject("""{"usage":{"prompt_tokens":10,"completion_tokens":4}}""")))
        assertEquals(9L to 3L, AiUsageCore.usage(JSONObject("""{"usage":{"input_tokens":9,"output_tokens":3}}""")))
        assertNull(AiUsageCore.usage(JSONObject("""{"choices":[]}""")))
        assertNull(AiUsageCore.usage(JSONObject("""{"usage":{}}""")))
    }

    @Test fun sseUsageReadsOnlyUsageEvents() {
        assertEquals(7L to 2L, AiUsageCore.sseUsage("""data: {"id":"x","usage":{"prompt_tokens":7,"completion_tokens":2}}"""))
        assertNull(AiUsageCore.sseUsage("data: [DONE]"))
        assertNull(AiUsageCore.sseUsage("""data: {"choices":[{"delta":{"content":"hi"}}]}"""))
        assertNull(AiUsageCore.sseUsage("""data: {broken"""))
        // A whole non-streamed body is parsed the same way.
        assertEquals(3L to 1L, AiUsageCore.sseUsage("""{"usage":{"prompt_tokens":3,"completion_tokens":1}}"""))
    }

    @Test fun recordsTotalsRowsAndErrors() {
        var store = AiUsageCore.empty()
        store = AiUsageCore.record(store, "OpenAI", "gpt-4o-mini", 1000, 500, 800, true, 0.0015)
        store = AiUsageCore.record(store, "OpenAI", "gpt-4o-mini", 2000, 1000, 1200, true, 0.003)
        store = AiUsageCore.record(store, "OpenAI", "gpt-4o-mini", 0, 0, 3000, false, 0.0)
        val sum = AiUsageCore.summary(store)
        assertEquals(3, sum.getLong("totalRequests"))
        assertEquals(4500, sum.getLong("totalTokens"))
        assertEquals(0.0045, sum.getDouble("totalCost"), 1e-12)
        // 2000 ms over the two successful requests; the failed request's 3000 ms is ignored.
        assertEquals(1000, sum.getLong("avgLatencyMs"))
        assertEquals(1, sum.getLong("errors"))
        val row = sum.getJSONObject("byProvider").getJSONObject("OpenAI · gpt-4o-mini")
        assertEquals(3000, row.getLong("inputTokens"))
        assertEquals(1500, row.getLong("outputTokens"))
        assertEquals(1, row.getLong("errors"))
    }

    @Test fun keepsTheMostUsedRowsWhenTheStoreGrows() {
        var store = AiUsageCore.empty()
        for (i in 0 until AiUsageCore.MAX_ROWS + 5) store = AiUsageCore.record(store, "P", "m$i", 1, 1, 10, true, 0.0)
        // Give the oldest row three more requests so it is not the least used.
        for (i in 0 until 3) store = AiUsageCore.record(store, "P", "m0", 1, 1, 10, true, 0.0)
        val rows = store.getJSONObject("rows")
        assertEquals(AiUsageCore.MAX_ROWS, rows.length())
        assertTrue(rows.has("P|m0"))
    }

    @Test fun damagedStoresAreEmptyNotCrashes() {
        assertEquals(0, AiUsageCore.summary(AiUsageCore.parse("not json")).getLong("totalRequests"))
        assertEquals(0, AiUsageCore.summary(AiUsageCore.parse(null)).getLong("totalRequests"))
        assertEquals(0, AiUsageCore.summary(AiUsageCore.parse("""{"total":1}""")).getLong("totalRequests"))
    }

    @Test fun chainForPrefersTheTaskThenTheDefault() {
        val stored = JSONObject("""{"default":["p/a","p/b"],"coding":["p/c"],"chat":[]}""")
        assertEquals(listOf("p/c"), AiUsageCore.chainFor(stored, "coding"))
        assertEquals(listOf("p/a", "p/b"), AiUsageCore.chainFor(stored, "brief"))
        assertEquals(listOf("p/a", "p/b"), AiUsageCore.chainFor(stored, "chat"))
        assertEquals(emptyList<String>(), AiUsageCore.chainFor(null, "chat"))
        assertEquals(emptyList<String>(), AiUsageCore.chainFor(JSONObject("{}"), "chat"))
    }

    @Test fun chainOrderPutsTheRequestFirstAndDeduplicates() {
        assertEquals(listOf("a", "b", "c"), AiUsageCore.chainOrder("a", listOf("b", "a", "c"), "c"))
        assertEquals(listOf("b", "a"), AiUsageCore.chainOrder("", listOf("b", "a"), ""))
        assertEquals(listOf("a", "b", "c", "d"), AiUsageCore.chainOrder("a", listOf("b", "c", "d"), "", max = 4))
        assertEquals(listOf("a", "b"), AiUsageCore.chainOrder("a", listOf("b", "c"), "", max = 2))
        assertEquals(listOf("a"), AiUsageCore.chainOrder("a", emptyList(), ""))
    }

    @Test fun throughProviderKeepsTheUpstreamModelWithoutDuplicatingPrefixes() {
        val providers = listOf("omniroute", "openrouter", "local")
        assertEquals("omniroute/auto", AiUsageCore.throughProvider("omniroute/auto", "omniroute", providers))
        assertEquals("omniroute/openai/gpt-4o", AiUsageCore.throughProvider("openrouter/openai/gpt-4o", "omniroute", providers))
        assertEquals("omniroute/qwen-local", AiUsageCore.throughProvider("local/qwen-local", "omniroute", providers))
        assertEquals("", AiUsageCore.throughProvider("", "omniroute", providers))
    }

    @Test fun omniRouteFirstCanPrecedeTheWholeManualChain() {
        val providers = listOf("omniroute", "openrouter")
        val requested = "openrouter/openai/gpt-4o"
        val routed = AiUsageCore.throughProvider(requested, "omniroute", providers)
        assertEquals(
            listOf("omniroute/openai/gpt-4o", requested, "local/qwen", "openrouter/fallback"),
            AiUsageCore.chainOrder(routed, listOf(requested, "local/qwen"), "openrouter/fallback"),
        )
    }
}
