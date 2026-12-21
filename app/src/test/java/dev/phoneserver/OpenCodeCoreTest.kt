package dev.phoneserver

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenCodeCoreTest {
    private val vaultProvider = OpenCodeCore.Configured(
        "tokenharbor", "@ai-sdk/openai-compatible", "https://tokenharbor.ai/v1",
        listOf("deepseek-v4.1-flash:free", "mimo-v2.6-flash:free"),
        "/var/lib/opencode/.config/opencode/tokenharbor.key",
    )

    @Test fun rejectsBlankOrMalformedKeysWithoutEchoingThem() {
        assertTrue(OpenCodeCore.keyError("")?.contains("Enter") == true)
        assertTrue(OpenCodeCore.keyError("short")?.contains("too short") == true)
        assertTrue(OpenCodeCore.keyError("has space-in-key")?.contains("spaces") == true)
        assertNull(OpenCodeCore.keyError("th-0123456789abcdef"))
        assertEquals("tokenharbor", OpenCodeCore.providerId(" TokenHarbor "))
        assertNull(OpenCodeCore.providerId("../evil"))
    }

    @Test fun existingConfigWithReadableKeyFileStaysConfigured() {
        val existing = JSONObject("""{"provider":{"tokenharbor":{"npm":"@ai-sdk/openai-compatible","options":{"baseURL":"https://tokenharbor.ai/v1","apiKey":"{file:/var/lib/opencode/.config/opencode/tokenharbor.key}"},"models":{"deepseek-v4.1-flash:free":{"name":"DeepSeek"}}}}}""")
        val cfg = OpenCodeCore.configuredProviders(existing, emptySet(), { it.endsWith("tokenharbor.key") }) { "/x/$it.key" }
        assertEquals(listOf("tokenharbor"), cfg.map { it.id })
        assertEquals(listOf("deepseek-v4.1-flash:free"), cfg[0].models)
    }

    @Test fun vaultProviderBecomesConfiguredAndGetsDefaultModel() {
        val existing = JSONObject("""{"provider":{"nano-gpt":{"options":{"apiKey":"{file:/missing}"}},"tokenharbor":{}}}""")
        val cfg = OpenCodeCore.configuredProviders(existing, setOf("tokenharbor"), { false }) { "/var/lib/opencode/.config/opencode/$it.key" }
        assertEquals(listOf("tokenharbor"), cfg.map { it.id })
        val model = OpenCodeCore.chooseDefaultModel(cfg)
        assertEquals("tokenharbor/deepseek-v4.1-flash:free", model)
        val built = OpenCodeCore.buildConfig(existing, cfg, model)
        assertEquals("tokenharbor/deepseek-v4.1-flash:free", built.getString("model"))
        assertEquals("tokenharbor/deepseek-v4.1-flash:free", built.getString("small_model"))
        assertEquals(1, built.getJSONArray("enabled_providers").length())
        assertEquals("tokenharbor", built.getJSONArray("enabled_providers").getString(0))
        assertFalse(built.getJSONObject("provider").has("nano-gpt"))
        assertEquals(model, built.getJSONObject("agent").getJSONObject("title").getString("model"))
        assertEquals(model, built.getJSONObject("agent").getJSONObject("build").getString("model"))
        assertTrue(built.getJSONObject("provider").getJSONObject("tokenharbor").getJSONObject("options")
            .getString("apiKey").startsWith("{file:"))
    }

    @Test fun verifyReportsNeedsProviderWhenNoKeyIsConfigured() {
        val empty = JSONObject("""{"data":[{"id":"opencode"}]}""")
        val models = JSONObject("""{"data":[{"id":"m","providerID":"opencode"}]}""")
        val s = OpenCodeCore.verify(emptyList(), null, empty, models)
        assertEquals("needs-provider", s.state)
        assertTrue(s.message.contains("Connect a provider"))
    }

    @Test fun verifyRequiresProviderAndDefaultModelFromTheServer() {
        val providers = JSONObject("""{"data":[{"id":"opencode"}]}""")
        val models = JSONObject("""{"data":[{"id":"deepseek-v4.1-flash-free","providerID":"opencode"}]}""")
        val s = OpenCodeCore.verify(listOf(vaultProvider), "tokenharbor/deepseek-v4.1-flash:free", providers, models)
        assertEquals("error", s.state)
        assertEquals("default-model-missing", s.error)
        val okProviders = JSONObject("""{"data":[{"id":"tokenharbor"}]}""")
        val okModels = JSONObject("""{"data":[{"id":"deepseek-v4.1-flash:free","providerID":"tokenharbor"}]}""")
        val ok = OpenCodeCore.verify(listOf(vaultProvider), "tokenharbor/deepseek-v4.1-flash:free", okProviders, okModels)
        assertEquals("ready", ok.state)
        assertEquals(1, ok.models)
        assertEquals("tokenharbor/deepseek-v4.1-flash:free", ok.defaultModel)
    }
}
