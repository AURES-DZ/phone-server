/**
 * JVM unit tests for EventAck validation in SmoothNotificationCore.kt (protocol §5.9).
 * Zero Android imports; org.json only.
 */
package dev.phoneserver

import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class SmoothEventAckCoreTest {

    private val base = Instant.parse("2026-12-26T14:01:09Z")

    private fun input(
        ackId: String = "ack_test_001",
        eventId: String? = "evt_test_001",
        status: String = "accepted",
        errorCode: String? = null,
        expiresAt: Instant? = null,
        malformedTime: Boolean = false
    ): EventAckInput {
        return EventAckInput(ackId, eventId, null, status, base, expiresAt, errorCode, malformedTime)
    }

    @Test fun acceptedOk() {
        val check = EventAckCore.record(input(), base)
        assertTrue(check.accepted)
        assertEquals("accepted", check.status)
    }

    @Test fun duplicateWithErrorCodeRejected() {
        val check = EventAckCore.record(input(status = "duplicate", errorCode = "schema_rejected"), base)
        assertEquals(EventAckRejection.INVALID_ERROR_CODE, check.rejection)
    }

    @Test fun rejectedMissingErrorCode() {
        val check = EventAckCore.record(input(status = "rejected"), base)
        assertEquals(EventAckRejection.MISSING_ERROR_CODE, check.rejection)
    }

    @Test fun rejectedWithValidErrorCode() {
        val check = EventAckCore.record(input(status = "rejected", errorCode = "dedup_rejected"), base)
        assertTrue(check.accepted)
        assertEquals("rejected", check.status)
    }

    @Test fun expiredMissingErrorCode() {
        val check = EventAckCore.record(input(status = "expired"), base)
        assertEquals(EventAckRejection.MISSING_ERROR_CODE, check.rejection)
    }

    @Test fun invalidStatus() {
        val check = EventAckCore.record(input(status = "bogus"), base)
        assertEquals(EventAckRejection.INVALID_STATUS, check.rejection)
    }

    @Test fun invalidErrorCode() {
        val check = EventAckCore.record(input(status = "rejected", errorCode = "nope"), base)
        assertEquals(EventAckRejection.INVALID_ERROR_CODE, check.rejection)
    }

    @Test fun expiresBeyondWindow() {
        val check = EventAckCore.record(input(expiresAt = base.plusSeconds(601)), base)
        assertEquals(EventAckRejection.INVALID_INPUT, check.rejection)
    }

    @Test fun expiredAck() {
        val check = EventAckCore.record(input(expiresAt = base.minusSeconds(1)), base)
        assertEquals(EventAckRejection.EXPIRED, check.rejection)
    }

    @Test fun blankAckId() {
        val check = EventAckCore.record(input(ackId = ""), base)
        assertEquals(EventAckRejection.INVALID_INPUT, check.rejection)
    }

    @Test fun recordIdempotent() {
        val first = EventAckCore.record(input(), base)
        assertTrue(first.accepted)
        val second = EventAckCore.record(input(ackId = "ack_test_001", status = "bogus"), base)
        assertEquals(first, second)
    }
}
