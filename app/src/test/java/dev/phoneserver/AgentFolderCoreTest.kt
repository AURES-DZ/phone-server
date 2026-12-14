package dev.phoneserver

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The folder rules for the agent's `phone/` mount (no Android needed). */
class AgentFolderCoreTest {
    @Test
    fun `a saved folder wins over the default`() {
        assertEquals("/sdcard/Work", AgentFolderCore.projectsPath("/sdcard/Work", "/storage/emulated/0"))
        assertEquals("/sdcard/Work", AgentFolderCore.bind("/sdcard/Work", "/storage/emulated/0"))
    }

    @Test
    fun `blank choice falls back to Projects on the primary storage`() {
        assertEquals("/storage/emulated/0/Projects", AgentFolderCore.projectsPath("", "/storage/emulated/0"))
        assertEquals("/storage/emulated/0/Projects", AgentFolderCore.projectsPath("   ", "/storage/emulated/0"))
        assertEquals("/storage/emulated/0/Projects", AgentFolderCore.projectsPath(null, "/storage/emulated/0"))
    }

    @Test
    fun `bind without a choice uses the whole primary storage`() {
        assertEquals("/storage/emulated/0", AgentFolderCore.bind(null, "/storage/emulated/0"))
    }

    @Test
    fun `no storage means nothing to create or bind`() {
        assertNull(AgentFolderCore.projectsPath(null, null))
        assertNull(AgentFolderCore.bind(null, null))
        assertNull(AgentFolderCore.bind("  ", null))
    }

    @Test
    fun `saving trims the path and treats blank as cleared`() {
        assertEquals("/sdcard/A", AgentFolderCore.saved("  /sdcard/A  "))
        assertNull(AgentFolderCore.saved(""))
        assertNull(AgentFolderCore.saved(null))
    }

    @Test
    fun `the workspace name stays phone`() {
        assertEquals("phone", AgentFolderCore.GUEST_NAME)
        assertEquals("Projects", AgentFolderCore.PROJECTS)
    }
}