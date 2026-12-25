package dev.phoneserver

import org.junit.Assert.*
import org.junit.Test

class EcosystemCoreTest {
    @Test fun validateConfigRejectsPlaintextSecretsAndAcceptsRefs() {
        assertNull(EcosystemCore.validateConfig(mapOf("endpoint" to "http://127.0.0.1:8090", "mode" to "read-only")))
        assertNull(EcosystemCore.validateConfig(mapOf("api_key" to "vault:github_token", "token" to "{file:provider.key}", "key" to "env:OPENAI_KEY")))
        assertNull(EcosystemCore.validateConfig(mapOf("api_key" to "")))
        assertNotNull(EcosystemCore.validateConfig(mapOf("api_key" to "sk-1234567890abcdefghijklmnop")))
        assertNotNull(EcosystemCore.validateConfig(mapOf("token" to "ghp_" + "a".repeat(36))))
        assertNotNull(EcosystemCore.validateConfig(mapOf("password" to "plain-password")))
        assertNotNull(EcosystemCore.validateConfig(mapOf("note" to "-----BEGIN PRIVATE KEY-----")))
        assertNotNull(EcosystemCore.validateConfig(mapOf("bad key" to "x")))
        assertNotNull(EcosystemCore.validateConfig(mapOf("x" to "line\nbreak")))
        // A non-secret key with a clean literal value is allowed.
        assertNull(EcosystemCore.validateConfig(mapOf("args" to "--read-only")))
        assertTrue(EcosystemCore.isSecretRef("vault:github_token"))
        assertFalse(EcosystemCore.isSecretRef("vault:has space"))
        assertFalse(EcosystemCore.isSecretRef("plain"))
    }

    @Test fun policyIsDefaultDenyAndDenyWins() {
        val allowed = setOf("mcp-filesystem", "mcp-git", "lsp-kotlin")
        val denied = setOf("mcp-git")
        assertFalse(EcosystemCore.allows("mcp-filesystem", emptySet(), emptySet()))
        assertTrue(EcosystemCore.allows("mcp-filesystem", allowed, denied))
        assertFalse(EcosystemCore.allows("mcp-git", allowed, denied), "explicit deny wins")
        assertFalse(EcosystemCore.allows("mcp-playwright", allowed, denied), "unlisted is denied")
        assertFalse(EcosystemCore.allows("unknown-id", setOf("unknown-id"), emptySet()), "unknown component refused")
        assertEquals(listOf("mcp-filesystem", "lsp-kotlin"), EcosystemCore.enabledIds(allowed, denied))
    }

    @Test fun inventoryCoversAllKindsAndIsNeverAutoEnabled() {
        val kinds = EcosystemCore.INVENTORY.map { it.kind }.toSet()
        assertEquals(setOf("MCP", "SKILL", "LSP", "PLUGIN"), kinds)
        val json = EcosystemCore.inventoryJson()
        assertEquals(EcosystemCore.INVENTORY.size, json.length())
        for (i in 0 until json.length()) {
            val o = json.getJSONObject(i)
            assertFalse(o.getBoolean("defaultAllow"))
            assertTrue(o.getString("id").isNotEmpty())
            assertTrue(o.getString("note").isNotEmpty())
        }
        // Default policy: nothing enabled without an explicit allowlist.
        assertTrue(EcosystemCore.enabledIds(emptySet(), emptySet()).isEmpty())
    }
}
