package dev.phoneserver

import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SupervisorCoreTest {
    @Test fun aLongRunResetsTheCrashStreak() {
        assertEquals(0, SupervisorCore.nextStreak(5, SupervisorCore.FAST_CRASH_MS))
        assertEquals(0, SupervisorCore.nextStreak(5, 60_000))
        assertEquals(3, SupervisorCore.nextStreak(2, 4_000))
    }

    @Test fun itGivesUpAfterTooManyQuickExits() {
        assertFalse(SupervisorCore.gaveUp(0))
        assertFalse(SupervisorCore.gaveUp(SupervisorCore.MAX_FAST_CRASHES - 1))
        assertTrue(SupervisorCore.gaveUp(SupervisorCore.MAX_FAST_CRASHES))
        assertTrue(SupervisorCore.gaveUp(SupervisorCore.MAX_FAST_CRASHES + 3))
    }
}
