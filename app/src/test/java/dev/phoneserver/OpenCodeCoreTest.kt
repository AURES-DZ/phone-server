package dev.phoneserver

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure logic for the Phase 2 minimal OpenCode contract (REQ-20261228-006). */
class OpenCodeCoreTest {
    private val vault = listOf(
        OpenCodeCore.Configured("tokenharbor", "@ai-sdk/openai-compatible", "https://tokenharbor.com/api/v1",
            listOf("deepseek-v4-flash:free"), "tokenharbor.key"),
        OpenCodeCore.Configured("nvidia", "@ai-sdk/openai-compatible", "https://integrate.api.nvidia.com/v1",
            listOf("nvidia/nemotron-3-super-120b-a12b"), "nvidia.key"),
    )

    @Test fun lifecycleIsOneContractWithReason() {
        assertEquals(OpenCodeCore.Lifecycle.RUNNING, OpenCodeCore.lifecycle("ready"))
        assertEquals(OpenCodeCore.Lifecycle.RUNNING, OpenCodeCore.lifecycle("running"))
        assertEquals(OpenCodeCore.Lifecycle.STARTING, OpenCodeCore.lifecycle("starting"))
        assertEquals(OpenCodeCore.Lifecycle.STOPPED, OpenCodeCore.lifecycle("stopped"))
        assertEquals(OpenCodeCore.Lifecycle.STOPPED, OpenCodeCore.lifecycle("needs-provider"))
        assertEquals(OpenCodeCore.Lifecycle.STOPPED, OpenCodeCore.lifecycle(null))
        assertEquals(OpenCodeCore.Lifecycle.FAILED, OpenCodeCore.lifecycle("error"))
        assertEquals(OpenCodeCore.Lifecycle.FAILED, OpenCodeCore.lifecycle("backoff"))
        val s = OpenCodeCore.statusJson(OpenCodeCore.Status(OpenCodeCore.Lifecycle.FAILED, "not-running"), true)
        assertEquals("failed", s.getString("status"))
        assertEquals("not-running", s.getString("reason"))
    }

    @Test fun probeIsCachedUntilFailureOrConfigChange() {
        assertFalse(OpenCodeCore.canReuseProbe(false, "", "a", false))
        assertFalse(OpenCodeCore.canReuseProbe(true, "", "a", false))
        assertFalse(OpenCodeCore.canReuseProbe(true, "a", "b", false))
        assertTrue(OpenCodeCore.canReuseProbe(true, "a", "a", false))
        assertFalse(OpenCodeCore.canReuseProbe(true, "a", "a", true))
    }

    @Test fun fingerprintNeverDependsOnSecrets() {
        val a = OpenCodeCore.fingerprint(listOf("nvidia", "tokenharbor"), mapOf("nvidia" to listOf("m1")))
        val b = OpenCodeCore.fingerprint(listOf("tokenharbor", "nvidia"), mapOf("nvidia" to listOf("m1")))
        assertEquals(a, b)
        assertTrue(OpenCodeCore.fingerprint(emptyList(), emptyMap()).isEmpty())
    }

    @Test fun validatesProviderAndKeyWithoutEchoingSecret() {
        assertEquals("tokenharbor", OpenCodeCore.providerId(" TokenHarbor "))
        assertNull(OpenCodeCore.providerId("../evil"))
        assertNull(OpenCodeCore.providerId(""))
        val err = OpenCodeCore.keyError("abc")
        assertTrue(err!!.contains("too short"))
        assertFalse(err.contains("abc"))
        assertTrue(OpenCodeCore.keyError("bad key with spaces")!!.contains("spaces"))
        assertNull(OpenCodeCore.keyError("th-0123456789abcdef"))
    }

    @Test fun catalogContainsOnlyConfiguredProviders() {
        val cfg = OpenCodeCore.configuredFromVault(setOf("tokenharbor", "../evil", "nonexistent", "ollama"))
        assertEquals(listOf("tokenharbor", "ollama"), cfg.map { it.id })
        val built = OpenCodeCore.buildConfig(cfg, "tokenharbor/deepseek-v4-flash:free")
        assertEquals("tokenharbor/deepseek-v4-flash:free", built.getString("model"))
        assertEquals(2, built.getJSONArray("enabled_providers").length())
        assertEquals("{file:tokenharbor.key}", built.getJSONObject("provider").getJSONObject("tokenharbor")
            .getJSONObject("options").getString("apiKey"))
        assertFalse(built.getJSONObject("provider").has("openai"))
    }

    @Test fun defaultModelUsesFreeStrengthOrderAmongConfiguredOnly() {
        // Best *free* configured model wins; nvidia's model has no :free marker so it is not free.
        assertEquals("tokenharbor/deepseek-v4-flash:free", OpenCodeCore.chooseDefault(null, vault))
        assertEquals("tokenharbor/deepseek-v4-flash:free",
            OpenCodeCore.chooseDefault("tokenharbor/deepseek-v4-flash:free", vault))
        assertNull(OpenCodeCore.chooseDefault(null, emptyList()))
    }
}
