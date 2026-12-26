package dev.phoneserver

import org.junit.Assert.*
import org.junit.Test

class AiModelsCoreTest {
    @Test fun freeRoutesFollowTheGapgsOrderExactly() {
        assertEquals(14, AiModelsCore.FREE_ROUTES.size)
        assertEquals("nvidia/nvidia/nemotron-3.5-super-vl-120b-a12b", AiModelsCore.FREE_ROUTES[0])
        assertEquals("opencode/deepseek-v4.1-flash-free", AiModelsCore.FREE_ROUTES[1])
        assertEquals("tokenharbor/deepseek-v4.1-flash:free", AiModelsCore.FREE_ROUTES[2])
        assertEquals("opencode/big-pickle", AiModelsCore.FREE_ROUTES[12])
        assertEquals("nvidia3/nvidia/nemotron-3-nano-omni-30b-a3b-reasoning", AiModelsCore.FREE_ROUTES[13])
    }

    @Test fun freeClassificationKeepsPaidAndUnusableOut() {
        assertTrue(AiModelsCore.isFreeModel("tokenharbor", "deepseek-v4.1-flash:free"))
        assertTrue(AiModelsCore.isFreeModel("tokenharbor", "DeepSeek-V4.1-Flash:FREE"))
        assertTrue(AiModelsCore.isFreeModel("nvidia", "nvidia/nemotron-3.5-super-vl-120b-a12b"))
        assertTrue(AiModelsCore.isFreeModel("opencode", "big-pickle"))
        assertTrue(AiModelsCore.isFreeModel("ollama", "llama3.1:8b"))
        assertTrue(AiModelsCore.isFreeModel("gemini", "gemini-2.0-flash", 0.0, 0.0))
        // Paid variants, unproven/unusable NVIDIA models and priced models are not free.
        assertFalse(AiModelsCore.isFreeModel("tokenharbor", "deepseek-v4.1-flash"))
        assertFalse(AiModelsCore.isFreeModel("nvidia", "meta/llama-3.1-8b-instruct"))
        assertFalse(AiModelsCore.isFreeModel("openai", "gpt-4o-mini", 0.0, 0.0))
        assertFalse(AiModelsCore.isFreeModel("openai", "gpt-4o-mini", 0.15, 0.6))
        assertFalse(AiModelsCore.isFreeModel("gemini", "gemini-2.5-pro", 1.25, 10.0))
        assertFalse(AiModelsCore.isFreeModel("nvidia", "nvidia/nemotron-3.5-super-vl-120b-a12b", 1.0, 2.0))
    }

    @Test fun sortingIsFreeFirstByStrengthThenPaid() {
        val refs = listOf(
            "openai/gpt-4o-mini",
            "ollama/qwen2.5:0.5b",
            "tokenharbor/deepseek-v4.1-flash:free",
            "openai/gpt-4.1",
            "nvidia/nvidia/nemotron-3.5-super-vl-120b-a12b",
            "gemini/gemini-2.0-flash",
        )
        val sorted = AiModelsCore.sortRefs(refs)
        assertEquals("nvidia/nvidia/nemotron-3.5-super-vl-120b-a12b", sorted[0])
        assertEquals("tokenharbor/deepseek-v4.1-flash:free", sorted[1])
        // Other free models come before every paid one; paid stays at the end.
        assertEquals(listOf("gemini/gemini-2.0-flash", "ollama/qwen2.5:0.5b"), sorted.subList(2, 4).sorted())
        assertEquals(listOf("openai/gpt-4.1", "openai/gpt-4o-mini"), sorted.subList(4, 6).sorted())
        assertTrue(sorted.take(4).none { it.startsWith("openai/") })
    }

    @Test fun defaultNeverPicksPaidWhenAFreeModelExists() {
        val refs = listOf("openai/gpt-4o-mini", "openai/gpt-4.1", "ollama/qwen2.5:0.5b")
        assertEquals("ollama/qwen2.5:0.5b", AiModelsCore.defaultRef(refs))
        val free = listOf("openai/gpt-4o-mini", "nvidia/nvidia/nemotron-3-nano-omni-30b-a3b-reasoning", "tokenharbor/deepseek-v4.1-flash:free")
        // GAPGS strength order: Token Harbor deepseek-v4.1-flash:free (rank 2) beats NVIDIA Nano (rank 5).
        assertEquals("tokenharbor/deepseek-v4.1-flash:free", AiModelsCore.defaultRef(free))
        // Only paid models left: return the first, never invent a free one; the UI labels it paid.
        assertEquals("openai/gpt-4o-mini", AiModelsCore.defaultRef(listOf("openai/gpt-4o-mini")))
        assertNull(AiModelsCore.defaultRef(emptyList()))
    }

    @Test fun modelRankingIsStableAndProviderAware() {
        assertEquals(0, AiModelsCore.rank("nvidia", "nvidia/nemotron-3.5-super-vl-120b-a12b"))
        assertEquals(2, AiModelsCore.rank("tokenharbor", "deepseek-v4.1-flash:free"))
        assertEquals(10000, AiModelsCore.rank("tokenharbor", "deepseek-v4.1-flash"))
        assertEquals(1000, AiModelsCore.rank("ollama", "qwen2.5:0.5b"))
        assertEquals(10000, AiModelsCore.rank("openai", "gpt-4o-mini"))
    }
}
