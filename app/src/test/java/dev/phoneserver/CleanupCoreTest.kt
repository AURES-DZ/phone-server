package dev.phoneserver

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CleanupCoreTest {
    @Test fun tempLeftoversAreOwnFilesAndOldEnough() {
        assertTrue(CleanupCore.isTempLeftover("update.apk", 2 * 60 * 60_000L, 60 * 60_000L))
        assertTrue(CleanupCore.isTempLeftover("import123.bin", 3 * 60 * 60_000L, 60 * 60_000L))
        assertTrue(CleanupCore.isTempLeftover("upload.transfer", 90 * 60_000L, 60 * 60_000L))
        assertTrue(CleanupCore.isTempLeftover("phone-server-backup.psbackup", 10 * 60_000L, 60 * 60_000L) == false)
        // Fresh files are never planned: an update writing right now keeps its APK.
        assertFalse(CleanupCore.isTempLeftover("update.apk", 5 * 60_000L, 60 * 60_000L))
        // Anything else in the cache is not ours to delete.
        assertFalse(CleanupCore.isTempLeftover("webview.db", 99L * 60 * 60_000L, 60 * 60_000L))
        assertFalse(CleanupCore.isTempLeftover("fonts", 99L * 60 * 60_000L, 60 * 60_000L))
    }

    @Test fun onlyRotatedAndOversizedLogsArePlanned() {
        assertTrue(CleanupCore.isRotatedLog("adguard.log.1"))
        assertFalse(CleanupCore.isRotatedLog("adguard.log"))
        assertFalse(CleanupCore.isRotatedLog("ssh-sessions.jsonl"))
        assertTrue(CleanupCore.isOversizedLog("caddy-access.log", 3L * 1024 * 1024, 2 * 60 * 60_000L, 2L * 1024 * 1024, 60 * 60_000L))
        assertFalse(CleanupCore.isOversizedLog("caddy-access.log", 1024L, 2 * 60 * 60_000L, 2L * 1024 * 1024, 60 * 60_000L))
        assertFalse(CleanupCore.isOversizedLog("caddy-access.log", 3L * 1024 * 1024, 10 * 60_000L, 2L * 1024 * 1024, 60 * 60_000L))
        assertFalse(CleanupCore.isOversizedLog("adguard.log", 9L * 1024 * 1024, 9L * 60 * 60_000L, 2L * 1024 * 1024, 60 * 60_000L))
    }

    @Test fun alpineTmpNeedsToBeOld() {
        assertTrue(CleanupCore.isAlpineTmpLeftover(7L * 60 * 60_000, 6L * 60 * 60_000))
        assertFalse(CleanupCore.isAlpineTmpLeftover(60 * 60_000L, 6L * 60 * 60_000))
    }

    @Test fun deadDaemonsAreBackoffDegradedFailed() {
        for (s in listOf("BACKOFF", "DEGRADED", "FAILED")) assertTrue(s, CleanupCore.isDeadDaemon(s))
        for (s in listOf("RUNNING", "STARTING", "STOPPED")) assertFalse(s, CleanupCore.isDeadDaemon(s))
    }

    @Test fun itemIdsAreStablePerPath() {
        assertEquals(CleanupCore.itemId("logs", "/a/b.log.1"), CleanupCore.itemId("logs", "/a/b.log.1"))
        assertTrue(CleanupCore.itemId("logs", "/a/b.log.1") != CleanupCore.itemId("temp", "/a/b.log.1"))
    }

    @Test fun applyActsOnlyOnScannedIds() {
        val scanned = listOf(
            CleanupCore.Item(CleanupCore.itemId("logs", "/l/a.log.1"), "logs", "a.log.1", "/l/a.log.1", 10, "file"),
            CleanupCore.Item(CleanupCore.itemId("processes", "adguard"), "processes", "adguard", "adguard", 0, "daemon"),
        )
        val todo = CleanupCore.applicable(listOf(scanned[0].id, "logs:deadbeef", scanned[1].id), scanned)
        assertEquals(2, todo.size)
        assertEquals(10L, CleanupCore.reclaimable(todo))
    }
}
