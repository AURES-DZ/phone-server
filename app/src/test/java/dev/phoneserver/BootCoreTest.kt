package dev.phoneserver

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BootCoreTest {
    @Test fun startsAfterEverySupportedBootActionWhenUnlocked() {
        for (action in BootCore.ACTIONS) {
            assertTrue(action, BootCore.shouldStart(action, autostart = true, userUnlocked = true, resumeAfterUpdate = false))
        }
    }

    @Test fun waitsForUnlock() {
        assertFalse(BootCore.shouldStart(BootCore.BOOT_COMPLETED, true, userUnlocked = false, resumeAfterUpdate = false))
        assertFalse(BootCore.shouldStart(BootCore.LOCKED_BOOT_COMPLETED, true, userUnlocked = false, resumeAfterUpdate = false))
    }

    @Test fun respectsAutostartAndTheUpdateResumeFlag() {
        assertFalse(BootCore.shouldStart(BootCore.BOOT_COMPLETED, autostart = false, userUnlocked = true, resumeAfterUpdate = false))
        assertTrue(BootCore.shouldStart(BootCore.PACKAGE_REPLACED, autostart = false, userUnlocked = true, resumeAfterUpdate = true))
        assertFalse(BootCore.shouldStart(BootCore.PACKAGE_REPLACED, autostart = false, userUnlocked = true, resumeAfterUpdate = false))
        assertTrue(BootCore.shouldStart(BootCore.PACKAGE_REPLACED, autostart = true, userUnlocked = true, resumeAfterUpdate = false))
    }

    @Test fun ignoresUnrelatedBroadcasts() {
        assertFalse(BootCore.isBootAction("android.intent.action.SCREEN_ON"))
        assertFalse(BootCore.shouldStart("android.intent.action.SCREEN_ON", true, true, true))
        assertFalse(BootCore.isBootAction(null))
    }

    @Test fun watchdogIsPersistedAndFrequentEnough() {
        assertTrue(BootCore.WATCHDOG_MINUTES in 15..60)
        assertTrue(BootCore.WATCHDOG_JOB_ID > 0)
    }
}
