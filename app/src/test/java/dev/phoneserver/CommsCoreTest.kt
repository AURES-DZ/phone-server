package dev.phoneserver

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** MSC-R1 P1: normalization, cross-device merge, stale rule and redaction. */
class CommsCoreTest {
    private fun call(id: Long, type: Int = 1, time: Long = 1_000L, restricted: Boolean = false) =
        CallLogCore.Entry(id, "+213555123456", "Mounir", type, time, 42, restricted)

    private fun msg(id: Long, time: Long = 2_000L, read: Boolean = false) =
        SmsCore.Message(id, "+213555123456", "hello", time, 1, read)

    private fun notif(time: Long = 3_000L) =
        NotificationInboxCore.Entry("com.chat|7|1", "com.chat", "Hi", "secret body", time, "message")

    @Test fun normalizesEachSourceIntoTheOneContract() {
        val c = CommsCore.fromCall(call(9, type = 3), "dev-a", "Phone A", CommsCore.State.LIVE)
        assertEquals("call:dev-a:9", c.id)
        assertEquals(CommsCore.Kind.CALL, c.kind)
        assertEquals("missed", c.direction)
        assertEquals("Mounir", c.title)
        assertEquals("9", c.sourceRef)
        assertFalse(c.read)
        assertTrue(c.actions.contains("call"))

        val m = CommsCore.fromMessage(msg(7), "dev-a", "Phone A", CommsCore.State.LIVE)
        assertEquals("message:dev-a:7", m.id)
        assertEquals("in", m.direction)
        assertEquals("hello", m.body)
        assertFalse(m.read)

        val n = CommsCore.fromNotification(notif(), "dev-b", "Phone B", CommsCore.State.STALE)
        assertEquals(CommsCore.Kind.NOTIFICATION, n.kind)
        assertEquals("com.chat", n.appOrContact)
        assertEquals("com.chat|7|1", n.sourceRef)
        assertEquals(CommsCore.State.STALE, n.state)
    }

    @Test fun restrictedNumbersAreMaskedAtNormalization() {
        val c = CommsCore.fromCall(call(3, restricted = true).copy(cachedName = ""), "dev-a", "A", CommsCore.State.LIVE)
        assertFalse(c.address.contains("555123456"))
        assertFalse(c.title.contains("555123456"))
    }

    @Test fun mergeDedupesReconnectsAndOrdersNewestFirst() {
        val a = CommsCore.fromMessage(msg(1, time = 100L), "dev-a", "A", CommsCore.State.LIVE)
        val aAgain = a.copy(timestamp = 100L)
        val b = CommsCore.fromCall(call(2, time = 300L), "dev-b", "B", CommsCore.State.LIVE)
        val c = CommsCore.fromNotification(notif(time = 200L), "dev-a", "A", CommsCore.State.LIVE)
        val merged = CommsCore.merge(listOf(a, c, aAgain, b))
        assertEquals(3, merged.size)
        assertEquals(listOf(b.id, c.id, a.id), merged.map { it.id })
        // Same provider row on two devices is two items (device is part of the identity).
        val sameRowOtherDevice = CommsCore.fromMessage(msg(1, time = 100L), "dev-b", "B", CommsCore.State.LIVE)
        assertEquals(2, CommsCore.merge(listOf(a, sameRowOtherDevice)).size)
    }

    @Test fun mergeKeepsTheNewestCopyOfOneRow() {
        val old = CommsCore.fromMessage(msg(5, time = 100L), "dev-a", "A", CommsCore.State.STALE).copy(body = "old")
        val newer = old.copy(timestamp = 200L, body = "newer", state = CommsCore.State.LIVE)
        val merged = CommsCore.merge(listOf(newer, old))
        assertEquals(1, merged.size)
        assertEquals("newer", merged[0].body)
        assertEquals(CommsCore.State.LIVE, merged[0].state)
    }

    @Test fun staleIsDeterminedByPresenceAndHeartbeatAge() {
        assertEquals(CommsCore.State.LIVE, CommsCore.stateFor(true, 30_000L))
        assertEquals(CommsCore.State.LIVE, CommsCore.stateFor(true, CommsCore.LIVE_WINDOW_MS))
        assertEquals(CommsCore.State.STALE, CommsCore.stateFor(true, CommsCore.LIVE_WINDOW_MS + 1))
        assertEquals(CommsCore.State.STALE, CommsCore.stateFor(false, 0L))
        assertEquals(CommsCore.State.LIVE, CommsCore.stateFor(true, null))
    }

    @Test fun redactionRemovesDigitsAndContentForSharedViews() {
        val m = CommsCore.fromMessage(msg(1), "dev-a", "A", CommsCore.State.LIVE)
        val r = m.redacted()
        assertEquals("", r.body)
        assertFalse(r.address.contains("555123456"))
        assertFalse(r.appOrContact.contains("555123456"))
        // The owner's own view is untouched.
        assertEquals("hello", m.body)
        val n = CommsCore.fromNotification(notif(), "dev-a", "A", CommsCore.State.LIVE).redacted()
        assertEquals("com.chat", n.appOrContact)
        assertEquals("", n.body)
    }

    @Test fun jsonRoundTripsAndRejectsJunk() {
        val item = CommsCore.fromMessage(msg(4), "dev-a", "A", CommsCore.State.LIVE)
        assertEquals(item, CommsCore.fromJson(item.json()))
        assertEquals(null, CommsCore.fromJson(null))
        assertEquals(null, CommsCore.fromJson(org.json.JSONObject().put("kind", "warp").put("id", "x")))
        assertEquals(null, CommsCore.fromJson(org.json.JSONObject().put("kind", "call")))
    }

    @Test fun countsAggregatePerKindUnreadAndMissed() {
        val items = CommsCore.merge(listOf(
            CommsCore.fromCall(call(1, type = 3), "dev-a", "A", CommsCore.State.LIVE),
            CommsCore.fromCall(call(2, type = 1), "dev-a", "A", CommsCore.State.LIVE),
            CommsCore.fromMessage(msg(3, read = false), "dev-b", "B", CommsCore.State.LIVE),
            CommsCore.fromNotification(notif(), "dev-b", "B", CommsCore.State.LIVE),
        ))
        val c = CommsCore.counts(items)
        assertEquals(4, c.getInt("total"))
        assertEquals(2, c.getInt("calls"))
        assertEquals(1, c.getInt("missed"))
        assertEquals(1, c.getInt("messages"))
        assertEquals(1, c.getInt("notifications"))
        assertEquals(3, c.getInt("unread"))
    }
}
