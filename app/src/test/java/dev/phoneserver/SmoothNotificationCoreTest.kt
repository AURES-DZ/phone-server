/**
 * JVM unit tests for NotificationEvent validation in SmoothNotificationCore.kt (protocol §5.8).
 * Zero Android imports; org.json only.
 */
package dev.phoneserver

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class SmoothNotificationCoreTest {

    private val base = Instant.parse("2026-12-26T14:01:09Z")

    private fun input(
        eventId: String = "evt_test_001",
        origin: String = "phone",
        source: String = "phone_relay",
        mode: String = "title_only",
        policy: String = "allowlist",
        redacted: Boolean = true,
        receiverOptIn: Boolean = true,
        secret: Boolean = false,
        dedupKey: String = "sha256:" + "a".repeat(64),
        link: String? = null,
        action: JSONObject? = null,
        expiresAt: Instant? = null,
        malformedTime: Boolean = false
    ): NotificationEventInput {
        val priv = JSONObject().put("mode", mode).put("policy", policy).put("redacted", redacted)
            .put("redaction_version", 1)
        if (secret) priv.put("secret", true)
        return NotificationEventInput(
            eventId = eventId,
            deviceId = "dev_test_001",
            origin = origin,
            hop = 1,
            maxHops = 2,
            source = source,
            privacy = priv,
            packageName = "com.example.chat",
            appName = "Example Chat",
            title = "Example Chat",
            body = "",
            priority = "normal",
            postedAt = base,
            dedupKey = dedupKey,
            link = link,
            action = action,
            redaction = null,
            receiverOptIn = receiverOptIn,
            expiresAt = expiresAt,
            malformedTime = malformedTime
        )
    }

    @Test fun titleOnlyAccepted() {
        val check = NotificationEventCore.check(input(), null, base)
        assertTrue(check.accepted)
        assertEquals("accepted", check.status)
    }

    @Test fun fullWithExplicitPolicyNoRedacted() {
        val priv = JSONObject().put("mode", "full").put("policy", "user_forward").put("redacted", false).put("redaction_version", 1)
        val manual = NotificationEventInput(
            eventId = "evt_full",
            deviceId = "dev_test_001",
            origin = "phone",
            hop = 1,
            maxHops = 2,
            source = "phone_relay",
            privacy = priv,
            packageName = "com.example.chat",
            appName = "Example Chat",
            title = "Title",
            body = "Body",
            priority = "normal",
            postedAt = base,
            dedupKey = "sha256:" + "b".repeat(64),
            link = null,
            action = null,
            redaction = null,
            receiverOptIn = true,
            expiresAt = null,
            malformedTime = false
        )
        val check = NotificationEventCore.check(manual, null, base)
        assertTrue(check.accepted)
    }

    @Test fun optOutRejected() {
        val check = NotificationEventCore.check(input(receiverOptIn = false), null, base)
        assertEquals(NotificationEventRejection.OPT_OUT, check.rejection)
    }

    @Test fun offModeRejected() {
        val check = NotificationEventCore.check(input(mode = "off"), null, base)
        assertEquals(NotificationEventRejection.INVALID_PRIVACY, check.rejection)
    }

    @Test fun notRedactedRejected() {
        val check = NotificationEventCore.check(input(redacted = false), null, base)
        assertEquals(NotificationEventRejection.INVALID_PRIVACY, check.rejection)
    }

    @Test fun badOriginRejected() {
        val c = NotificationEventCore.check(input(origin = "bogus"), null, base)
        assertEquals(NotificationEventRejection.INVALID_ORIGIN, c.rejection)
    }

    @Test fun badSourceRejected() {
        val c = NotificationEventCore.check(input(source = "bogus"), null, base)
        assertEquals(NotificationEventRejection.INVALID_SOURCE, c.rejection)
    }

    @Test fun expiredRejected() {
        val check = NotificationEventCore.check(input(expiresAt = base.minusSeconds(1)), null, base)
        assertEquals(NotificationEventRejection.EXPIRED, check.rejection)
    }

    @Test fun loopDetected() {
        val check = NotificationEventCore.check(input(origin = "phone"), "phone", base)
        assertEquals(NotificationEventRejection.LOOP_DETECTED, check.rejection)
    }

    @Test fun secretDropped() {
        val check = NotificationEventCore.check(input(secret = true), null, base)
        assertEquals(NotificationEventRejection.SECRET_DROPPED, check.rejection)
    }

    @Test fun badDedupKey() {
        val check = NotificationEventCore.check(input(dedupKey = "not-sha256"), null, base)
        assertEquals(NotificationEventRejection.INVALID_DEDUP, check.rejection)
    }

    @Test fun badLink() {
        val check = NotificationEventCore.check(input(link = "ms-app://x"), null, base)
        assertEquals(NotificationEventRejection.INVALID_LINK, check.rejection)
    }

    @Test fun badActionKind() {
        val action = JSONObject().put("kind", "run_shell")
        val c = NotificationEventCore.check(input(action = action), null, base)
        assertEquals(NotificationEventRejection.INVALID_ACTION, c.rejection)
    }

    @Test fun malformedTimeRejected() {
        val check = NotificationEventCore.check(input(malformedTime = true), null, base)
        assertEquals(NotificationEventRejection.INVALID_INPUT, check.rejection)
    }

    @Test fun blankIds() {
        val check = NotificationEventCore.check(input(eventId = ""), null, base)
        assertEquals(NotificationEventRejection.INVALID_INPUT, check.rejection)
    }

    @Test fun dedupRepeatedDropped() {
        val seen = mutableMapOf<String, Long>()
        val key = "sha256:" + "c".repeat(64)
        assertTrue(NotificationEventCore.acceptDedup(seen, key, base.toEpochMilli()))
        assertFalse(NotificationEventCore.acceptDedup(seen, key, base.toEpochMilli()))
    }
}
