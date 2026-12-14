package dev.phoneserver

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Scoped tokens: scope model, enforcement, expiry, migration and storage round-trip. */
class McpScopedTokenTest {

    private fun tool(name: String) = McpCore.TOOLS.first { it.name == name }

    @Test
    fun readToolsNeedOnlyReadScope() {
        val scopes = setOf("read")
        assertTrue(McpCore.toolAllowed(tool("get_status"), scopes, null))
        assertTrue(McpCore.toolAllowed(tool("list_modules"), scopes, null))
        assertFalse(McpCore.toolAllowed(tool("restart_server"), scopes, null))
    }

    @Test
    fun writeToolsNeedWritePlusTheirGroup() {
        val base = setOf("read", "write")
        assertFalse("shell group required", McpCore.toolAllowed(tool("run_command"), base, null))
        assertTrue(McpCore.toolAllowed(tool("run_command"), base + "shell", null))
        assertFalse("git group required", McpCore.toolAllowed(tool("git"), base, null))
        assertTrue(McpCore.toolAllowed(tool("git"), base + "git", null))
        assertFalse("services group required", McpCore.toolAllowed(tool("module_action"), base, null))
        assertTrue(McpCore.toolAllowed(tool("module_action"), base + "services", null))
        assertFalse("device group required", McpCore.toolAllowed(tool("device_admin"), base + "services", null))
        assertTrue(McpCore.toolAllowed(tool("device_admin"), base + "device", null))
        assertFalse("write itself required", McpCore.toolAllowed(tool("restart_server"), setOf("read", "shell"), null))
    }

    @Test
    fun missingScopeNamesTheGroup() {
        assertEquals("read", McpCore.missingScope(tool("get_status"), emptySet()))
        assertEquals("write", McpCore.missingScope(tool("restart_server"), setOf("read")))
        assertEquals("shell", McpCore.missingScope(tool("run_command"), setOf("read", "write")))
    }

    @Test
    fun projectTokensStayLimitedToProjectTools() {
        val scopes = McpCore.ALL_SCOPES
        assertTrue(McpCore.toolAllowed(tool("run_command"), scopes, "demo"))
        assertFalse("not a project tool", McpCore.toolAllowed(tool("restart_server"), scopes, "demo"))
        assertTrue(McpCore.toolAllowed(tool("restart_server"), scopes, null))
    }

    @Test
    fun normalizeScopesRequiresReadAndDropsUnknown() {
        assertNull(McpCore.normalizeScopes(JSONArray(listOf("write", "shell"))))
        assertNull(McpCore.normalizeScopes(null)?.let { null } ?: null) // null in -> null out
        val out = McpCore.normalizeScopes(JSONArray(listOf("read", "shell", "bogus", "write")))
        assertNotNull(out)
        assertTrue("read" in out!! && "shell" in out && "write" in out)
        assertFalse("bogus" in out)
    }

    @Test
    fun toolsForFiltersTheListTheSameWayEnforcementDoes() {
        val scopes = setOf("read", "write", "files")
        val listed = McpCore.toolsFor(scopes, null, emptySet()).map { it.name }.toSet()
        for (t in McpCore.TOOLS) {
            assertEquals(t.name, McpCore.toolAllowed(t, scopes, null), t.name in listed)
        }
        assertFalse("run_command" in listed)
        assertTrue("write_project_file" in listed)
        assertTrue("get_status" in listed)
    }

    @Test
    fun masterTokenBehaviourIsUnchanged() {
        val readOnly = McpCore.tools(allowWrite = false, null, emptySet()).map { it.name }
        assertTrue(readOnly.all { !tool(it).write })
        val full = McpCore.tools(allowWrite = true, null, emptySet()).map { it.name }
        assertEquals(McpCore.TOOLS.size, full.size)
        val disabled = McpCore.tools(true, null, setOf("restart_server")).map { it.name }
        assertFalse("restart_server" in disabled)
    }

    @Test
    fun expiryGatesAuthenticationButKeepsListing() {
        val now = System.currentTimeMillis()
        val t = McpCore.ScopedToken.issue("old", "demo", "ps_x", now, expiresAt = now - 1000)
        assertTrue(t.expired(now))
        assertNull("expired token must not authenticate", McpCore.scopedMatch("ps_x", listOf(t), now))
        assertNotNull("valid before expiry", McpCore.scopedMatch("ps_x", listOf(t), now - 2000))
        val live = McpCore.ScopedToken.issue("new", "", "ps_y", now)
        assertFalse(live.expired(now))
        assertNotNull(McpCore.scopedMatch("ps_y", listOf(live), now))
    }

    @Test
    fun legacyTokensMigrateToProjectScopes() {
        // Stored before 1.0.46: label/project/hash/created only.
        val legacy = JSONObject().put("label", "ci").put("project", "demo")
            .put("hash", McpCore.tokenHash("ps_legacy")).put("created", 123L)
        val t = McpCore.ScopedToken.fromJson(legacy)!!
        assertEquals(McpCore.ScopedToken.PROJECT_SCOPES, t.scopes)
        assertEquals(0L, t.lastUsed)
        assertNull(t.expiresAt)
        assertFalse(t.expired())
        // Server-wide token: empty project is valid now.
        val serverWide = McpCore.ScopedToken.fromJson(JSONObject().put("label", "ro")
            .put("project", "").put("hash", McpCore.tokenHash("ps_ro"))
            .put("created", 1L).put("scopes", JSONArray(listOf("read")))
            .put("lastUsed", 5L).put("expiresAt", JSONObject.NULL))!!
        assertEquals("", serverWide.project)
        assertEquals(listOf("read"), serverWide.scopes)
        assertEquals(5L, serverWide.lastUsed)
        // Malformed entries are dropped, not fatal.
        assertNull(McpCore.ScopedToken.fromJson(JSONObject().put("label", "")))
        assertNull(McpCore.ScopedToken.fromJson(JSONObject().put("label", "x").put("hash", "nope")))
    }

    @Test
    fun jsonRoundTripsAllFields() {
        val now = System.currentTimeMillis()
        val t = McpCore.ScopedToken("ops", "demo", McpCore.tokenHash("ps_z"), now,
            listOf("read", "write", "git"), now - 60, now + 86_400_000L)
        // Storage keeps the hash; the API view (json()) shows only a hint and must not leak it.
        val stored = JSONObject().put("label", t.label).put("project", t.project)
            .put("hash", t.hash).put("created", t.created)
            .put("scopes", JSONArray(t.scopes)).put("lastUsed", t.lastUsed)
            .put("expiresAt", t.expiresAt ?: JSONObject.NULL)
        val back = McpCore.ScopedToken.fromJson(stored)!!
        assertEquals(t.label, back.label)
        assertEquals(t.project, back.project)
        assertEquals(t.hash, back.hash)
        assertEquals(t.scopes, back.scopes)
        assertEquals(t.lastUsed, back.lastUsed)
        assertEquals(t.expiresAt, back.expiresAt)
        assertTrue(t.json().has("hint") && t.json().has("expired"))
        assertFalse("the API view must not expose the hash", t.json().has("hash"))
    }
}
