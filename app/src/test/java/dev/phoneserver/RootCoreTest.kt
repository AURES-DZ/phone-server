package dev.phoneserver

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RootCoreTest {
    @Test fun detectsRootFromSuIdOutput() {
        assertTrue(RootCore.isRoot("uid=0(root) gid=0(root) groups=0(root)"))
        assertTrue(RootCore.isRoot("uid=0"))
        assertFalse(RootCore.isRoot("uid=2000(shell) gid=2000(shell)"))
        assertFalse(RootCore.isRoot(""))
        assertFalse(RootCore.isRoot(null))
    }

    @Test fun wrapsCommandsAndRejectsBlankOrOversizedOnes() {
        assertEquals(listOf("su", "-c", "id"), RootCore.suCommand("id"))
        assertEquals(listOf("su", "-c", "ip link show wlan0"), RootCore.suCommand("  ip link show wlan0 "))
        assertNull(RootCore.suCommand("   "))
        assertNull(RootCore.suCommand(""))
        assertNull(RootCore.suCommand("x".repeat(9000)))
    }

    @Test fun listsWhatRootUnlocks() {
        val caps = RootCore.capabilities()
        assertTrue(caps.any { it.contains("DHCP") })
        assertTrue(caps.any { it.contains("1024") })
    }
}
