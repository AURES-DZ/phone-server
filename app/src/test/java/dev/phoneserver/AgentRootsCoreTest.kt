package dev.phoneserver

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentRootsCoreTest {
    @Test fun cleanSplitsAndDeduplicates() {
        assertEquals(
            listOf("/storage/emulated/0/Projects", "/sdcard/Android/data"),
            AgentRootsCore.clean("/storage/emulated/0/Projects, /sdcard/Android/data\n/storage/emulated/0/Projects"),
        )
        assertTrue(AgentRootsCore.clean(null).isEmpty())
        assertTrue(AgentRootsCore.clean("  , ; ").isEmpty())
    }

    @Test fun normalizeAcceptsOnlyRealAbsolutePaths() {
        assertEquals("/storage/emulated/0/Projects", AgentRootsCore.normalize("/storage/emulated/0/Projects/"))
        assertEquals("/a/b", AgentRootsCore.normalize("//a//b"))
        assertNull(AgentRootsCore.normalize("/"))
        assertNull(AgentRootsCore.normalize("relative/path"))
        assertNull(AgentRootsCore.normalize("/a/../b"))
        assertNull(AgentRootsCore.normalize("/a/./b"))
        assertNull(AgentRootsCore.normalize("/a\u0000/b"))
        assertNull(AgentRootsCore.normalize(""))
        assertNull(AgentRootsCore.normalize(null))
    }

    @Test fun systemPartitionsAreDenied() {
        for (p in listOf("/proc", "/proc/1", "/sys", "/dev", "/system", "/system/bin", "/vendor", "/product", "/system_ext", "/apex", "/odm")) {
            assertNull("$p must be refused", AgentRootsCore.normalize(p))
        }
        // A path merely containing the word is fine.
        assertEquals("/storage/emulated/0/system-backup", AgentRootsCore.normalize("/storage/emulated/0/system-backup"))
    }

    @Test fun rootIdsAreStableSluggedAndUnique() {
        assertEquals("sys-storage-emulated-0-projects", AgentRootsCore.rootId("/storage/emulated/0/Projects"))
        assertEquals(AgentRootsCore.rootId("/storage/emulated/0/Projects"), AgentRootsCore.rootId("/storage/emulated/0/Projects/"))
        assertTrue(AgentRootsCore.rootId("/sdcard/Download").startsWith("sys-"))
        assertTrue(AgentRootsCore.rootId("/sdcard/Download").length <= 40)
        assertTrue(AgentRootsCore.rootId("/sdcard/Download").matches(Regex("^[a-z0-9-]{1,40}$")))
    }

    @Test fun maxRootsIsRespected() {
        val many = (1..30).joinToString("\n") { "/storage/emulated/0/dir$it" }
        assertEquals(AgentRootsCore.MAX_ROOTS, AgentRootsCore.clean(many).size)
    }
}
