package dev.phoneserver

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerPowerCoreTest {
    @Test fun chargingOrAJobHoldsTheLocks() {
        assertTrue(ServerPowerCore.holdServerLocks(charging = true, jobRunning = false))
        assertTrue(ServerPowerCore.holdServerLocks(charging = false, jobRunning = true))
        assertTrue(ServerPowerCore.holdServerLocks(charging = false, jobRunning = false, backupRunning = true))
        assertTrue(ServerPowerCore.holdServerLocks(charging = true, jobRunning = true))
        assertTrue(ServerPowerCore.holdServerLocks(charging = false, jobRunning = false, ultimateProfile = true))
    }

    @Test fun batteryAndNoJobReleasesTheLocksEvenWithTheScreenOn() {
        assertFalse(ServerPowerCore.holdServerLocks(charging = false, jobRunning = false))
        assertFalse(ServerPowerCore.holdServerLocks(charging = false, jobRunning = false, backupRunning = false))
    }

    @Test fun reasonExplainsTheState() {
        assertEquals("charging and a job is running", ServerPowerCore.reason(true, true, true))
        assertEquals("charging", ServerPowerCore.reason(true, false, false))
        assertEquals("a job is running", ServerPowerCore.reason(false, true, false))
        assertEquals("a job is running", ServerPowerCore.reason(false, false, false, true))
        assertEquals(
            "the Ultimate profile keeps everything awake",
            ServerPowerCore.reason(false, false, false, false, true),
        )
        assertEquals("screen on, on battery", ServerPowerCore.reason(false, false, true))
        assertEquals("on battery, idle", ServerPowerCore.reason(false, false, false))
    }
}
