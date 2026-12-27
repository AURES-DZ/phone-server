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
        assertEquals("{file:tokenharbor.key}", built.getJSONObject("provider").getJSONObject("tokenharbor")
            .getJSONObject("options").getString("apiKey"))
    }

    @Test fun verifyReportsNeedsProviderWhenNoKeyIsConfigured() {
        val empty = JSONObject("""{"data":[{"id":"opencode"}]}""")
        val models = JSONObject("""{"data":[{"id":"m","providerID":"opencode"}]}""")
        val s = OpenCodeCore.verify(emptyList(), null, empty, models)
        assertEquals("needs-provider", s.state)
        assertTrue(s.message.contains("Connect a provider"))
    }

    @Test fun verifyStillErrorsWhenThereAreNoModels() {
        val providers = JSONObject("""{"data":[{"id":"tokenharbor"}]}""")
        val s = OpenCodeCore.verify(listOf(vaultProvider), "tokenharbor/x", providers, JSONObject("""{"data":[]}"""))
        assertEquals("error", s.state)
        assertEquals("models-empty", s.error)
    }

    @Test fun modelIdsMatchAcrossFreeAndLatestSuffixesAndCase() {
        assertEquals("tokenharbor/deepseek-v4.1-flash", OpenCodeCore.normalizeModel("tokenharbor/DeepSeek-V4.1-Flash:FREE"))
        assertEquals("tokenharbor/deepseek-v4.1-flash", OpenCodeCore.normalizeModel("tokenharbor/deepseek-v4.1-flash:latest"))
        assertEquals("tokenharbor/deepseek-v4.1-flash",
            OpenCodeCore.matchModel("TOKENHARBOR/DeepSeek-v4.1-flash:free", listOf("tokenharbor/deepseek-v4.1-flash")))
        assertNull(OpenCodeCore.normalizeModel("gpt-4o"))
        assertNull(OpenCodeCore.matchModel(null, listOf("a/b")))
    }

    @Test fun theDefaultComesFromTheLiveModelsAndIsNeverPinned() {
        val live = listOf("openai/gpt-4o-mini", "tokenharbor/mimo-v2.6")
        // A stale existing default falls to the first configured provider's live model.
        assertEquals("tokenharbor/mimo-v2.6",
            OpenCodeCore.chooseDefaultModel(listOf(vaultProvider), "tokenharbor/deepseek-v4.1-flash:free", null, live))
        // The owner's explicit choice wins while it is live.
        assertEquals("openai/gpt-4o-mini",
            OpenCodeCore.chooseDefaultModel(listOf(vaultProvider), "tokenharbor/mimo-v2.6", "openai/gpt-4o-mini", live))
        // A normalized match keeps the live spelling (no :free suffix is invented).
        assertEquals("tokenharbor/mimo-v2.6",
            OpenCodeCore.chooseDefaultModel(listOf(vaultProvider), "tokenharbor/mimo-v2.6:free", null, live))
        // No hardcoded pin: unrelated live models are used as they are.
        assertEquals("other/x", OpenCodeCore.chooseDefaultModel(listOf(vaultProvider), null, null, listOf("other/x")))
    }

    @Test fun verifyRepairsAStaleDefaultInsteadOfDisablingOpenCode() {        val providers = JSONObject("""{"data":[{"id":"tokenharbor"}]}""")
        val models = JSONObject("""{"data":[{"id":"mimo-v2.6","providerID":"tokenharbor"},{"id":"deepseek-v4.1-flash","providerID":"tokenharbor"}]}""")
        val s = OpenCodeCore.verify(listOf(vaultProvider), "tokenharbor/gone:free", providers, models)
        assertEquals("ready", s.state)
        assertNull(s.error)
        assertEquals("tokenharbor/deepseek-v4.1-flash", s.defaultModel)
        assertTrue(s.warning!!.contains("no longer offered"))
        // A live default is kept (normalized to the server's spelling) with no warning.
        val same = OpenCodeCore.verify(listOf(vaultProvider), "tokenharbor/deepseek-v4.1-flash:free", providers, models)
        assertEquals("ready", same.state)
        assertEquals("tokenharbor/deepseek-v4.1-flash", same.defaultModel)
        assertNull(same.warning)
    }

    @Test fun fallbackChainIsTriedInOrderAndPreferenceNarrowsIt() {
        val live = listOf("openai/gpt-4o-mini", "ollama/qwen2.5:0.5b", "tokenharbor/mimo-v2.6")
        // No usable saved default: the chain decides, in its own order.
        assertEquals("tokenharbor/mimo-v2.6",
            OpenCodeCore.chooseDefaultModel(listOf(vaultProvider), "gone/x", null, live, listOf("missing/y", "tokenharbor/mimo-v2.6")))
        // Prefer local narrows the repair pool to the phone's own models.
        assertEquals("ollama/qwen2.5:0.5b", OpenCodeCore.chooseDefaultModel(listOf(vaultProvider), "gone/x", null, live, emptyList(), "local"))
        // Prefer cloud excludes the local model, then prefers the configured provider over list order.
        assertEquals("tokenharbor/mimo-v2.6", OpenCodeCore.chooseDefaultModel(listOf(vaultProvider), "gone/x", null, live, emptyList(), "cloud"))
        // An explicit live choice still wins over the preference.
        assertEquals("openai/gpt-4o-mini", OpenCodeCore.chooseDefaultModel(listOf(vaultProvider), null, "openai/gpt-4o-mini", live, emptyList(), "local"))
        val attempts = OpenCodeCore.fallbackAttempts(listOf("tokenharbor/mimo-v2.6", "gone/x"), live)
        assertEquals(listOf(true, false), attempts.map { it.live })
        assertEquals("tokenharbor/mimo-v2.6", attempts[0].matched)
        assertTrue(OpenCodeCore.isLocalModel("ollama/qwen2.5:0.5b"))
        assertFalse(OpenCodeCore.isLocalModel("openai/gpt-4o-mini"))
    }

    @Test fun agentSlotsMergeOldConfigAndDropModelsThatAreGone() {
        val saved = JSONObject("""{"build":"tokenharbor/mimo-v2.6","reviewer":"tokenharbor/gone"}""")
        val live = listOf("tokenharbor/mimo-v2.6", "openai/gpt-4o-mini")
        val merged = OpenCodeCore.agentSlots(saved, JSONObject("""{"plan":"openai/gpt-4o-mini","reviewer":""}"""), live, "openai/gpt-4o-mini")
        assertEquals("tokenharbor/mimo-v2.6", merged.getString("build"))
        assertEquals("openai/gpt-4o-mini", merged.getString("plan"))
        assertFalse(merged.has("reviewer"))
        // An old config without slots still gets the four defaults.
        val fresh = OpenCodeCore.agentSlots(null, null, live, "openai/gpt-4o-mini")
        for (a in OpenCodeCore.AGENTS) assertEquals("openai/gpt-4o-mini", fresh.getString(a))
        // Nothing model-shaped (like an absolute key path) lands in a slot.
        assertFalse(OpenCodeCore.agentSlots(JSONObject("""{"x":"/var/lib/opencode/tokenharbor.key"}"""), null, emptyList(), null).has("x"))
        val built = OpenCodeCore.buildConfig(null, listOf(vaultProvider), "tokenharbor/mimo-v2.6",
            agentModels = mapOf("build" to "tokenharbor/mimo-v2.6", "reviewer" to "tokenharbor/mimo-v2.6"))
        assertEquals("tokenharbor/mimo-v2.6", built.getJSONObject("agent").getJSONObject("reviewer").getString("model"))
    }

    @Test fun aStaleDefaultIsNeverChosenOverTheLiveCatalog() {
        val cfg = listOf(vaultProvider) // static models: deepseek-v4.1-flash:free, mimo-v2.6-flash:free
        val live = listOf("tokenharbor/mimo-v2.6")
        // Existing and explicit ids are both stale: the live catalog wins over the static one.
        assertEquals("tokenharbor/mimo-v2.6",
            OpenCodeCore.chooseDefaultModel(cfg, "tokenharbor/deepseek-v4.1-flash:free", "tokenharbor/deepseek-v4.1-flash:free", live))
        // The live spelling is kept even when the saved id has a :free suffix.
        assertEquals("tokenharbor/mimo-v2.6", OpenCodeCore.chooseDefaultModel(cfg, "tokenharbor/mimo-v2.6:free", null, live))
        // An empty live catalog keeps the previous static behavior.
        assertEquals("tokenharbor/deepseek-v4.1-flash:free", OpenCodeCore.chooseDefaultModel(cfg, null, null, emptyList()))
    }

    @Test fun aLiveDefaultIsPreservedEvenWhenTheStaticCatalogIsEmpty() {
        val noModels = OpenCodeCore.Configured("tokenharbor", "@ai-sdk/openai-compatible", "https://tokenharbor.ai/v1",
            emptyList(), "tokenharbor.key")
        val live = listOf("tokenharbor/deepseek-v4.1-flash", "openai/gpt-4o-mini")
        assertEquals("tokenharbor/deepseek-v4.1-flash",
            OpenCodeCore.chooseDefaultModel(listOf(noModels), "tokenharbor/deepseek-v4.1-flash:free", null, live))
        val s = OpenCodeCore.verify(listOf(noModels), "tokenharbor/deepseek-v4.1-flash:free",
            JSONObject("""{"data":[{"id":"tokenharbor"}]}"""),
            JSONObject("""{"data":[{"id":"deepseek-v4.1-flash","providerID":"tokenharbor"},{"id":"gpt-4o-mini","providerID":"openai"}]}"""))
        assertEquals("ready", s.state)
        assertEquals("tokenharbor/deepseek-v4.1-flash", s.defaultModel)
        assertNull(s.warning)
    }

    @Test fun lifecycleStatusContractCoversEveryWireState() {
        assertEquals("stopped", OpenCodeCore.lifecycleStatus("stopped"))
        assertEquals("stopped", OpenCodeCore.lifecycleStatus("needs-provider"))
        assertEquals("starting", OpenCodeCore.lifecycleStatus("starting"))
        assertEquals("running", OpenCodeCore.lifecycleStatus("ready"))
        assertEquals("failed", OpenCodeCore.lifecycleStatus("config-error"))
        assertEquals("failed", OpenCodeCore.lifecycleStatus("error"))
        assertEquals("failed", OpenCodeCore.lifecycleStatus("not-installed"))
        assertEquals("failed", OpenCodeCore.lifecycleStatus("backoff"))
        assertEquals("stopped", OpenCodeCore.lifecycleStatus("unknown-wire"))
    }

    @Test fun exposedDefaultFallsThroughTheFreeLadder() {
        val live = listOf("opencode/deepseek-v4.1-flash-free", "tokenharbor/deepseek-v4.1-flash:free", "opencode/nemotron-3.5-lightning-free")
        // Stale saved default: walk the ladder in order (tokenharbor first when exposed).
        assertEquals("tokenharbor/deepseek-v4.1-flash:free",
            OpenCodeCore.chooseDefaultModel(listOf(vaultProvider), "gone/model", null, live))
        // Token Harbor absent -> opencode deepseek-free.
        assertEquals("opencode/deepseek-v4.1-flash-free",
            OpenCodeCore.chooseDefaultModel(listOf(vaultProvider), "gone/model", null, listOf("opencode/deepseek-v4.1-flash-free", "opencode/nemotron-3.5-lightning-free")))
        // Only lightning exposed -> lightning-free (never an error).
        assertEquals("opencode/nemotron-3.5-lightning-free",
            OpenCodeCore.chooseDefaultModel(listOf(vaultProvider), "gone/model", null, listOf("opencode/nemotron-3.5-lightning-free")))
    }

    @Test fun keyRefsAreRelativeBasenamesNeverAbsolute() {
        assertEquals("tokenharbor.key", OpenCodeCore.keyRef("/var/lib/opencode/.config/opencode/tokenharbor.key"))
        assertEquals("tokenharbor.key", OpenCodeCore.keyRef("tokenharbor.key"))
        val cfg = OpenCodeCore.Configured("openai", "@ai-sdk/openai", "https://api.openai.com/v1",
            listOf("gpt-4o-mini"), "/var/lib/opencode/.config/opencode/openai.key")
        val built = OpenCodeCore.buildConfig(null, listOf(cfg), "openai/gpt-4o-mini")
        val ref = built.getJSONObject("provider").getJSONObject("openai").getJSONObject("options").getString("apiKey")
        assertEquals("{file:openai.key}", ref)
        assertFalse(ref.contains("/"))
    }

    @Test fun existingAbsoluteKeyFileNormalizesToRelativeRef() {
        val existing = JSONObject("""{"provider":{"tokenharbor":{"npm":"@ai-sdk/openai-compatible","options":{"baseURL":"https://tokenharbor.ai/v1","apiKey":"{file:/var/lib/opencode/.config/opencode/tokenharbor.key}"},"models":{"deepseek-v4.1-flash:free":{"name":"DeepSeek"}}}}}""")
        val cfg = OpenCodeCore.configuredProviders(existing, emptySet(), { it.endsWith("tokenharbor.key") }) { "/x/$it.key" }
        val built = OpenCodeCore.buildConfig(existing, cfg, "tokenharbor/deepseek-v4.1-flash:free")
        assertEquals("{file:tokenharbor.key}", built.getJSONObject("provider").getJSONObject("tokenharbor")
            .getJSONObject("options").getString("apiKey"))
    }

    @Test fun catalogCoversEveryRequiredProviderAndBaseUrl() {
        val ids = OpenCodeCore.DEFAULT_SPECS.keys
        for (id in listOf("tokenharbor", "openai", "anthropic", "gemini", "openrouter", "groq", "mistral",
            "xai", "deepseek", "nvidia", "together", "fireworks", "ollama", "custom")) assertTrue(id in ids)
        assertTrue(OpenCodeCore.DEFAULT_SPECS.getValue("openai").baseUrl.startsWith("https://api.openai.com/"))
        assertTrue(OpenCodeCore.DEFAULT_SPECS.getValue("anthropic").baseUrl.startsWith("https://api.anthropic.com/"))
        assertTrue(OpenCodeCore.DEFAULT_SPECS.getValue("ollama").baseUrl.startsWith("http://127.0.0.1:11434"))
        assertFalse(OpenCodeCore.DEFAULT_SPECS.getValue("ollama").requiresKey)
        assertNull(OpenCodeCore.keyError("", requiresKey = false))
        assertEquals(14, OpenCodeCore.catalogJson().length())
    }

    @Test fun keylessLocalProviderBuildsWithoutAFileRef() {
        val local = OpenCodeCore.Configured("ollama", "@ai-sdk/openai-compatible", "http://127.0.0.1:11434/v1",
            listOf("qwen2.5:0.5b"), "ollama.key", requiresKey = false)
        val built = OpenCodeCore.buildConfig(null, listOf(local), "ollama/qwen2.5:0.5b")
        assertEquals("local", built.getJSONObject("provider").getJSONObject("ollama")
            .getJSONObject("options").getString("apiKey"))
    }

    @Test fun legacyProviderCatalogIsAuthoritativeAndModelsComeFromIt() {
        val legacy = JSONObject("""{"all":[{"id":"tokenharbor","models":{"deepseek-v4.1-flash:free":{},"mimo-v2.6-flash:free":{}}},{"id":"openai","models":{"gpt-4o-mini":{}}}],"connected":["tokenharbor","openai"],"default":{}}""")
        val cat = OpenCodeCore.parseLiveCatalog(legacy, null, setOf("tokenharbor"))
        assertEquals("legacy", cat.source)
        assertEquals(listOf("tokenharbor"), cat.providers)
        // JSONObject keys have no stable order: compare the set, and the parser sorts it.
        assertEquals(listOf("tokenharbor/deepseek-v4.1-flash:free", "tokenharbor/mimo-v2.6-flash:free"),
            cat.models.map { "${it.providerId}/${it.id}" }.sorted())
        assertTrue(cat.states.any { it.id == "tokenharbor" && it.state == "loaded" && it.models == 2 })
        // /api/model never overrides the legacy catalog that answered.
        val again = OpenCodeCore.parseLiveCatalog(legacy, JSONObject("""{"data":[{"id":"ghost","providerID":"other"}]}"""), setOf("tokenharbor"))
        assertEquals(2, again.models.size)
    }

    @Test fun unconfiguredProvidersAreNeverOfferedOrChosen() {
        val providers = JSONObject("""{"data":[{"id":"tokenharbor"}]}""")
        val models = JSONObject("""{"data":[{"id":"beam-free","providerID":"opencode"},{"id":"mimo-v2.6","providerID":"tokenharbor"}]}""")
        val cat = OpenCodeCore.parseLiveCatalog(providers, models, setOf("tokenharbor"))
        assertEquals(listOf("tokenharbor/mimo-v2.6"), cat.models.map { "${it.providerId}/${it.id}" })
        assertEquals("tokenharbor/mimo-v2.6", OpenCodeCore.chooseDefaultModel(listOf(vaultProvider),
            "opencode/beam-free", null, cat.models.map { "${it.providerId}/${it.id}" }))
    }

    @Test fun aSavedProviderMissingFromTheServerIsReportedNotLoaded() {
        val providers = JSONObject("""{"data":[{"id":"tokenharbor"}]}""")
        val models = JSONObject("""{"data":[{"id":"mimo-v2.6","providerID":"tokenharbor"}]}""")
        val cat = OpenCodeCore.parseLiveCatalog(providers, models, setOf("tokenharbor", "openai"))
        assertEquals("not-loaded", cat.states.first { it.id == "openai" }.state)
        val s = OpenCodeCore.verify(listOf(vaultProvider), "openai/gpt-4o", providers, models)
        assertEquals("ready", s.state)
        assertEquals("tokenharbor/mimo-v2.6", s.defaultModel)
        assertTrue(s.warning!!.contains("no longer offered"))
    }

    @Test fun anEmptyV2ProviderListIsHonestEvenWhenModelJsonIsFull() {
        val models = JSONObject("""{"data":[{"id":"gpt-4o-mini","providerID":"openai"}]}""")
        val s = OpenCodeCore.verify(listOf(vaultProvider), "openai/gpt-4o-mini", JSONObject("""{"data":[]}"""), models)
        assertEquals("error", s.state)
        assertEquals("models-empty", s.error)
        assertTrue(s.message.contains("tokenharbor"))
    }

    @Test fun chatModelsAreConfiguredFreeOnlyAndStrengthSorted() {
        val live = listOf(
            "openai/gpt-4o-mini",
            "tokenharbor/mimo-v2.6-flash:free",
            "opencode/deepseek-v4.1-flash-free",
            "tokenharbor/deepseek-v4-flash",
            "tokenharbor/deepseek-v4.1-flash:free",
        )
        // Saved provider only (opencode/* is unconfigured here), free routes only
        // (openai is paid, the unmarked tokenharbor variant is not a free route),
        // strongest first (the adopted free-route order wins over mere :free markers).
        assertEquals(
            listOf("tokenharbor/deepseek-v4.1-flash:free", "tokenharbor/mimo-v2.6-flash:free"),
            OpenCodeCore.chatModels(listOf(vaultProvider), live),
        )
        assertEquals(emptyList<String>(), OpenCodeCore.chatModels(emptyList(), live))
    }

    @Test fun chatValidationAndCatalogShapeAreBounded() {
        assertEquals("oc-abc_12", OpenCodeCore.validateSessionId(" oc-abc_12 "))
        assertNull(OpenCodeCore.validateSessionId(""))
        assertNull(OpenCodeCore.validateSessionId("../etc/passwd"))
        assertNull(OpenCodeCore.validateSessionId("a".repeat(129)))
        assertEquals("tokenharbor/deepseek-v4.1-flash:free", OpenCodeCore.validateModelId("tokenharbor/deepseek-v4.1-flash:free"))
        assertNull(OpenCodeCore.validateModelId("gpt-4o"))
        assertNull(OpenCodeCore.validateModelId("/model"))
        assertNull(OpenCodeCore.validateModelId("provider/"))
        assertEquals("legacy", OpenCodeCore.detectCatalogShape(JSONObject("""{"all":[],"connected":[]}""")))
        assertEquals("v2", OpenCodeCore.detectCatalogShape(JSONObject("""{"data":[]}""")))
        assertEquals("unknown", OpenCodeCore.detectCatalogShape(null))
        assertEquals("unknown", OpenCodeCore.detectCatalogShape(JSONObject("""{"other":1}""")))
    }

    @Test fun sseFramesCarryIdTypeAndProperties() {
        val frame = OpenCodeCore.sseFrame("oc-1", "message.delta", mapOf("text" to "hello"))
        assertTrue(frame.startsWith("id: oc-1\n"))
        assertTrue(frame.contains("\"type\":\"message.delta\""))
        assertTrue(frame.contains("\"text\":\"hello\""))
        assertTrue(frame.endsWith("\n\n"))
    }

    @Test fun parseModelIdsHandlesProviderShapes() {
        assertEquals(listOf("gpt-4o-mini", "gpt-4o"), OpenCodeCore.parseModelIds(
            JSONObject("""{"data":[{"id":"gpt-4o-mini"},{"id":"gpt-4o"}]}""")))
        assertEquals(listOf("gemini-2.0-flash"), OpenCodeCore.parseModelIds(
            JSONObject("""{"models":[{"name":"models/gemini-2.0-flash"}]}""")))
        assertEquals(listOf("qwen2.5:0.5b"), OpenCodeCore.parseModelIds(
            JSONObject("""{"models":[{"name":"qwen2.5:0.5b"}]}""")))
    }
}
