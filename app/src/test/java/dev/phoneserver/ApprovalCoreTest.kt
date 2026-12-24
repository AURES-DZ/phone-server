package dev.phoneserver

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** APPROVE-R1: the one-time approval never skips a permission and defaults to asking. */
class ApprovalCoreTest {
    @Test fun onlyTheExactApprovedValueTurnsTheConfirmationOff() {
        assertEquals(ApprovalCore.APPROVED, ApprovalCore.normalize("approved"))
        assertEquals(ApprovalCore.APPROVED, ApprovalCore.normalize(" APPROVED "))
        assertEquals(ApprovalCore.ASK, ApprovalCore.normalize("ask"))
        assertEquals(ApprovalCore.ASK, ApprovalCore.normalize("yes"))
        assertEquals(ApprovalCore.ASK, ApprovalCore.normalize(""))
        assertEquals(ApprovalCore.ASK, ApprovalCore.normalize(null))
        assertTrue(ApprovalCore.direct("approved"))
        assertFalse(ApprovalCore.direct("ask"))
        assertFalse(ApprovalCore.direct(null))
    }

    @Test fun askAlwaysKeepsTheConfirmation() {
        for (kind in ApprovalCore.Kind.entries) {
            for (permission in listOf(true, false)) {
                for (placement in listOf(true, false)) {
                    val d = ApprovalCore.decide("ask", kind, permission, placement)
                    assertEquals("$kind $permission $placement", ApprovalCore.Route.CONFIRM, d.route)
                    assertEquals("ask", d.reason)
                }
            }
        }
    }

    @Test fun approvedDialsDirectly() {
        assertEquals(ApprovalCore.Route.DIRECT, ApprovalCore.decide("approved", ApprovalCore.Kind.DIAL, false, false).route)
    }

    @Test fun approvedCallStillNeedsPlacementAndPermission() {
        assertEquals(ApprovalCore.Route.BLOCKED, ApprovalCore.decide("approved", ApprovalCore.Kind.CALL, true, false).route)
        assertEquals("placement-off", ApprovalCore.decide("approved", ApprovalCore.Kind.CALL, true, false).reason)
        assertEquals(ApprovalCore.Route.BLOCKED, ApprovalCore.decide("approved", ApprovalCore.Kind.CALL, false, true).route)
        assertEquals("need-call-permission", ApprovalCore.decide("approved", ApprovalCore.Kind.CALL, false, true).reason)
        assertEquals(ApprovalCore.Route.DIRECT, ApprovalCore.decide("approved", ApprovalCore.Kind.CALL, true, true).route)
    }

    @Test fun approvedSmsStillNeedsSendPermission() {
        assertEquals(ApprovalCore.Route.BLOCKED, ApprovalCore.decide("approved", ApprovalCore.Kind.SMS, false, true).route)
        assertEquals("need-send-permission", ApprovalCore.decide("approved", ApprovalCore.Kind.SMS, false, true).reason)
        assertEquals(ApprovalCore.Route.DIRECT, ApprovalCore.decide("approved", ApprovalCore.Kind.SMS, true, false).route)
    }
}
