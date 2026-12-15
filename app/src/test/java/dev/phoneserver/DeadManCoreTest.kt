package dev.phoneserver

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeadManCoreTest {
    private val pending = DeadManCore.pending(takenAtMs = 100_000)

    @Test fun windowIsNinetySeconds() {
        assertEquals(90_000L, DeadManCore.WINDOW_MS)
        assertEquals(190_000L, pending.deadlineMs)
    }

    @Test fun waitsBeforeTheDeadline() {
        assertEquals(DeadManCore.Decision.WAIT, DeadManCore.decide(100_000, pending, confirmed = false, healthy = false))
        assertEquals(DeadManCore.Decision.WAIT, DeadManCore.decide(189_999, pending, confirmed = false, healthy = false))
    }

    @Test fun revertsAfterTheDeadlineWhenUnconfirmedAndUnhealthy() {
        assertEquals(DeadManCore.Decision.REVERT, DeadManCore.decide(190_000, pending, confirmed = false, healthy = false))
        assertEquals(DeadManCore.Decision.REVERT, DeadManCore.decide(999_999, pending, confirmed = false, healthy = false))
    }

    @Test fun neverRevertsAHealthyConfig() {
        assertEquals(DeadManCore.Decision.KEEP_HEALTHY, DeadManCore.decide(190_000, pending, confirmed = false, healthy = true))
        assertEquals(DeadManCore.Decision.KEEP_HEALTHY, DeadManCore.decide(999_999, pending, confirmed = false, healthy = true))
    }

    @Test fun confirmationWinsEvenWhenUnhealthyNow() {
        assertEquals(DeadManCore.Decision.CONFIRMED_KEEP, DeadManCore.decide(190_000, pending, confirmed = true, healthy = false))
        assertEquals(DeadManCore.Decision.CONFIRMED_KEEP, DeadManCore.decide(100_000, pending, confirmed = true, healthy = false))
    }

    @Test fun onlyRunningWithoutErrorConfirms() {
        assertTrue(DeadManCore.isConfirmed("Running", null))
        assertTrue(DeadManCore.isConfirmed("Running", ""))
        assertFalse(DeadManCore.isConfirmed("Running", "tailscale set failed"))
        assertFalse(DeadManCore.isConfirmed("NeedsLogin", null))
        assertFalse(DeadManCore.isConfirmed("Stopped", null))
        assertFalse(DeadManCore.isConfirmed(null, null))
        assertFalse(DeadManCore.isConfirmed("", null))
    }
}
