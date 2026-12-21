package dev.phoneserver

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationRelayCoreTest {
    private fun cfg(enabled: Boolean = true, allow: Map<String, String> = mapOf("com.app.chat" to "full")) =
        NotificationRelayCore.Config(enabled = enabled, allowlist = allow)

    @Test fun defaultDenyAndEmptyAllowlist() {
        val off = NotificationRelayCore.decide(NotificationRelayCore.Config(), "com.app.chat", "Title", "Body")
        assertFalse(off.send)
        assertEquals("disabled", off.reason)
        val empty = NotificationRelayCore.decide(NotificationRelayCore.Config(enabled = true), "com.app.chat", "Title", "Body")
        assertFalse(empty.send)
        assertEquals("not-allowed", empty.reason)
        val unknown = NotificationRelayCore.decide(cfg(), "com.other", "Title", "Body")
        assertFalse(unknown.send)
        assertEquals("not-allowed", unknown.reason)
    }

    @Test fun modesShapeThePayloadAndDefaultNewAppIsTitleOnly() {
        assertEquals("title_only", NotificationRelayCore.DEFAULT_NEW_APP_MODE)
        val full = NotificationRelayCore.decide(cfg(), "com.app.chat", "Title", "Body")
        assertTrue(full.send)
        assertEquals("Title", full.title)
        assertEquals("Body", full.text)
        val title = NotificationRelayCore.decide(cfg(allow = mapOf("com.app.chat" to "title_only")), "com.app.chat", "Title", "Body")
        assertEquals("Title", title.title)
        assertEquals("", title.text)
        val app = NotificationRelayCore.decide(cfg(allow = mapOf("com.app.chat" to "app_only")), "com.app.chat", "Title", "Body")
        assertEquals("", app.title)
        assertEquals("", app.text)
        assertEquals("com.app.chat", app.packageName)
        val off = NotificationRelayCore.decide(cfg(allow = mapOf("com.app.chat" to "off")), "com.app.chat", "Title", "Body")
        assertFalse(off.send)
    }

    @Test fun secretOngoingGroupAndRedaction() {
        val secret = NotificationRelayCore.decide(cfg(), "com.app.chat", "Title", "4111 1111 1111 1111", visibilitySecret = true)
        assertEquals("", secret.text)
        val ongoing = NotificationRelayCore.decide(cfg(), "com.app.chat", "Title", "Body", ongoing = true)
        assertFalse(ongoing.send)
        assertEquals("ongoing", ongoing.reason)
        val fgs = NotificationRelayCore.decide(cfg(), "com.app.chat", "Title", "Body", foregroundService = true)
        assertFalse(fgs.send)
        val group = NotificationRelayCore.decide(cfg(), "com.app.chat", "Title", "Body", groupSummary = true)
        assertFalse(group.send)
        assertEquals("group-summary", group.reason)
        val redacted = NotificationRelayCore.decide(cfg(allow = mapOf("com.app.chat" to "full")), "com.app.chat", "Code 123456", "OTP 654321")
        assertFalse(redacted.title.contains("123456"))
        assertFalse(redacted.text.contains("654321"))
    }

    @Test fun configParsesAndRoundTrips() {
        val parsed = NotificationRelayCore.parseConfig("""{"enabled":true,"destination":"cluster","allowlist":{"com.a.b":"full","com.c.d":"bogus"},"perPackagePerMinute":5}""")
        assertTrue(parsed.enabled)
        assertEquals("cluster", parsed.destination)
        assertEquals("full", parsed.allowlist["com.a.b"])
        assertEquals("off", parsed.allowlist["com.c.d"])
        assertEquals(5, parsed.perPackagePerMinute)
        val json = NotificationRelayCore.toJson(parsed)
        assertEquals("notification.relay", json.getString("eventId"))
        assertEquals("cluster", json.getString("destination"))
        val bad = NotificationRelayCore.parseConfig("not json")
        assertFalse(bad.enabled)
        assertTrue(bad.allowlist.isEmpty())
        assertEquals("inbox", NotificationRelayCore.normalizeDestination("bogus"))
    }

    @Test fun dedupTokenBucketAndReceiverGate() {
        val p = NotificationRelayCore.decide(cfg(), "com.app.chat", "Title", "Body")
        val seen = HashMap<String, Long>()
        assertTrue(NotificationRelayCore.acceptDedup(seen, p, 1_000L))
        assertFalse("same content inside window is duplicate", NotificationRelayCore.acceptDedup(seen, p, 2_000L))
        assertTrue("after window it is accepted again", NotificationRelayCore.acceptDedup(seen, p, 1_000L + NotificationRelayCore.DEDUP_WINDOW_MS + 1))
        val buckets = NotificationRelayCore.TokenBuckets(2)
        assertTrue(buckets.allow("com.app.chat", 1_000L))
        assertTrue(buckets.allow("com.app.chat", 2_000L))
        assertFalse(buckets.allow("com.app.chat", 3_000L))
        assertTrue("other package has its own bucket", buckets.allow("com.other", 3_000L))
        assertTrue(buckets.allow("com.app.chat", 70_000L))
    }

    @Test fun receiverIsDefaultOffAndOnlyClusterConditional() {
        assertFalse(NotificationRelayCore.receiverAccepts(false))
        assertTrue(NotificationRelayCore.receiverAccepts(true))
        assertFalse(NotificationRelayCore.destinationAllowsDelivery("cluster", false))
        assertTrue(NotificationRelayCore.destinationAllowsDelivery("cluster", true))
        assertFalse(NotificationRelayCore.destinationAllowsDelivery("inbox", true))
        assertTrue(NotificationRelayCore.destinationAllowsDelivery("bogus", false) == false)
    }

    @Test fun auditCarriesNoContent() {
        val a = NotificationRelayCore.audit("com.app.chat", "full", "ok", "inbox", 2)
        assertEquals("com.app.chat", a.getString("package"))
        assertEquals("full", a.getString("mode"))
        assertEquals("inbox", a.getString("destination"))
        assertEquals(2, a.getInt("count"))
        assertNull(if (a.has("title")) a.getString("title") else null)
        assertNull(if (a.has("body")) a.getString("body") else null)
    }
}
