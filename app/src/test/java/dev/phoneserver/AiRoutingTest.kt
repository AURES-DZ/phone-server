package dev.phoneserver

import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class AiRoutingTest {
    @After fun reset() {
        AiRouting.setChain(emptyList())
    }

    @Test fun defaultChainHeadsWithNvidiaDeepSeek() {
        val chain = AiRouting.defaultChain()
        assertEquals("nvidia", chain[0].providerId)
        assertEquals("deepseek-v4.1-flash", chain[0].model)
        assertTrue(chain[0].tasks.containsAll(listOf("default", "coding", "chat", "brief")))
        assertEquals("openai", chain[1].providerId)
        assertTrue(chain[1].tasks.contains("*"))
    }

    @Test fun getStepForTaskPrefersDefaultHead() {
        AiRouting.setChain(AiRouting.defaultChain())
        assertEquals("nvidia", AiRouting.getStepForTask("coding")?.providerId)
        assertEquals("nvidia", AiRouting.getStepForTask("default")?.providerId)
        assertEquals("nvidia", AiRouting.getStepForTask("chat")?.providerId)
        assertEquals("openai", AiRouting.getStepForTask("vision")?.providerId)
    }
}
