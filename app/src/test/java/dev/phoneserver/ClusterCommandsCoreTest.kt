package dev.phoneserver

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ClusterCommandsCoreTest {

    @Test
    fun catalogIsUniqueAndWellFormed() {
        val ids = ClusterCommandsCore.ACTIONS.map { it.id }
        assertEquals(ids.size, ids.toSet().size, "action ids must be unique")
        for (a in ClusterCommandsCore.ACTIONS) {
            assertTrue(a.category in ClusterCommandsCore.CATEGORIES)
            assertTrue(a.risk in listOf(ClusterCommandsCore.RISK_LOW, ClusterCommandsCore.RISK_MEDIUM, ClusterCommandsCore.RISK_HIGH))
            assertTrue(a.path.startsWith("/api/") || a.shell != null)
            if (a.shell != null) assertTrue(a.elevated)
            assertTrue(a.timeoutMs in 1_000..120_000)
        }
    }

    @Test
    fun findResolvesKnownAndRejectsUnknown() {
        assertNotNull(ClusterCommandsCore.find("restart-server"))
        assertNull(ClusterCommandsCore.find("rm -rf /"))
        assertNull(ClusterCommandsCore.find(""))
        // An id must never smuggle a command: only exact catalog ids resolve.
        assertNull(ClusterCommandsCore.find("reboot; rm -rf /"))
    }

    @Test
    fun shellActionsAreFixedAllowlistedCommands() {
        val shell = ClusterCommandsCore.ACTIONS.filter { it.elevated }
        assertTrue(shell.isNotEmpty())
        for (a in shell) {
            assertNotNull(a.shell)
            assertEquals("", a.path, "elevated actions must not also carry an HTTP path")
            assertTrue(a.risk != ClusterCommandsCore.RISK_LOW, "shell actions are never low risk")
        }
        assertEquals("svc power reboot", ClusterCommandsCore.find("reboot")!!.shell)
    }

    @Test
    fun previewShowsTheExactCallForDryRun() {
        val reboot = ClusterCommandsCore.find("reboot")!!
        assertTrue(reboot.preview().contains("svc power reboot"))
        assertTrue(reboot.preview().contains("shizuku"))
        val upd = ClusterCommandsCore.find("check-app-updates")!!
        assertEquals("GET /api/update?refresh=1", upd.preview())
        val backup = ClusterCommandsCore.find("backup-now")!!
        assertTrue(backup.preview().startsWith("POST /api/backup/prepare"))
    }

    @Test
    fun onlyNonLowRiskRequiresConfirmation() {
        assertTrue(ClusterCommandsCore.requiresConfirm(ClusterCommandsCore.find("reboot")!!))
        assertTrue(ClusterCommandsCore.requiresConfirm(ClusterCommandsCore.find("restart-server")!!))
        assertFalse(ClusterCommandsCore.requiresConfirm(ClusterCommandsCore.find("status")!!))
    }

    @Test
    fun jsonCarriesEverythingTheUiNeeds() {
        val arr = ClusterCommandsCore.json()
        assertEquals(ClusterCommandsCore.ACTIONS.size, arr.length())
        val o = arr.getJSONObject(0)
        for (key in listOf("id", "category", "risk", "elevated", "dryRun", "method", "path", "timeoutMs")) {
            assertTrue("missing $key", o.has(key))
        }
        assertEquals(JSONObject.NULL, o.get("shell").let { if (o.isNull("shell")) JSONObject.NULL else it })
    }

    @Test
    fun categoriesGroupEveryAction() {
        val grouped = ClusterCommandsCore.categoriesWithActions()
        assertEquals(ClusterCommandsCore.ACTIONS.size, grouped.sumOf { it.second.size })
        assertTrue(grouped.all { it.first in ClusterCommandsCore.CATEGORIES })
    }
}
