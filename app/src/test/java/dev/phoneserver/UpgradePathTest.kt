package dev.phoneserver

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.security.MessageDigest

/**
 * Install-over-previous-version drills at the data layer (Review 14 December:
 * upgrade-path tests). These simulate state written by an older build and assert the
 * new build keeps working from it — sessions survive, unknown fields are tolerated,
 * corrupt state resets safely instead of wedging auth.
 */
class UpgradePathTest {
    private fun sha256Hex(s: String): String =
        MessageDigest.getInstance("SHA-256").digest(s.toByteArray())
            .joinToString("") { "%02x".format(it) }

    @Test fun sessionIssuedByPreviousVersionStillValidates() {
        var now = 1_700_000_000_000L
        // State as an older build persisted it: hashed session expiring in 12 hours,
        // plus fields this version does not know.
        val token = "a".repeat(64)
        val saved = JSONObject()
            .put("sessions", JSONObject().put(sha256Hex(token), now + 12 * 3_600_000L))
            .put("futureFieldFromNewerBuild", JSONObject().put("x", 1))
            .toString()
        val auth = AuthSecurity(saved, clock = { now })
        assertTrue(auth.session(token))
        now += 12 * 3_600_000L + 1
        assertFalse(auth.session(token))
    }

    @Test fun corruptOrLegacyShapedStateResetsSafely() {
        for (saved in listOf("", "not json at all", "[]", "{\"sessions\":42}", "{\"sessions\":{\"x\":\"soon\"}}")) {
            var now = 5_000L
            val auth = AuthSecurity(saved, clock = { now })
            val token = auth.newSession()
            assertTrue("fresh session works after corrupt state <$saved>", auth.session(token))
            now += 1
            assertTrue(auth.session(token))
        }
    }

    @Test fun rememberedSessionFromUpgradeOutlivesDefault() {
        var now = 1_700_000_000_000L
        val auth = AuthSecurity(clock = { now })
        val week = auth.newSession(7 * 24 * 3_600_000L)
        now += AuthSecurity.SESSION_MS + 1
        assertTrue(auth.session(week))
    }
}
