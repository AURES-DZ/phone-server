package dev.phoneserver

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SmsCoreTest {
    private fun msg(id: Long, body: String, address: String = "+213555123456", time: Long = 10_000L) =
        SmsCore.Message(id, address, body, time, 1, true)

    @Test fun tiersClampAndDefaultToFullContent() {
        assertEquals("full", SmsCore.tier(null))
        assertEquals("full", SmsCore.tier("unknown"))
        assertEquals("full", SmsCore.tier(" FULL "))
        assertEquals(1, SmsCore.clampLimit(0))
        assertEquals(50, SmsCore.clampLimit(999))
        assertEquals(0, SmsCore.clampOffset(-5))
    }

    @Test fun otpExtractionReadsKeywordAndExpiry() {
        val now = 1_000_000L
        val otp = SmsCore.extractOtp("Your verification code is 482913. Valid for 5 minutes.", now)
        assertNotNull(otp)
        assertEquals("482913", otp!!.code)
        assertEquals(5, otp.expiresInMinutes)
        assertEquals(now + 5 * 60_000L, otp.expiresAt)
        val plain = SmsCore.extractOtp("Hello 123456 world", now)
        assertEquals("123456", plain?.code)
        assertNull(plain?.expiresAt)
        assertNull(SmsCore.extractOtp("No digits this time", now))
        assertNull(SmsCore.extractOtp("", now))
    }

    @Test fun addressValidationAndBlocking() {
        assertTrue(SmsCore.validAddress("+213555123456"))
        assertTrue(SmsCore.validAddress("0555 123 456"))
        assertFalse(SmsCore.validAddress(""))
        assertFalse(SmsCore.validAddress("abc123"))
        assertFalse(SmsCore.validAddress("+213;555"))
        assertNull(SmsCore.blockedReason("+213555123456"))
        assertEquals("phone.sms.reason.shortCode", SmsCore.blockedReason("12345"))
        assertEquals("phone.sms.reason.premium", SmsCore.blockedReason("+19005551234"))
        assertEquals("phone.sms.reason.premium", SmsCore.blockedReason("0900123456"))
        assertEquals("phone.sms.reason.invalid", SmsCore.blockedReason("bad!"))
    }

    @Test fun rateCapPerMinuteAndPerDay() {
        val now = 1_000_000_000L
        assertTrue(SmsCore.rateAllowed(emptyList(), now))
        assertTrue(SmsCore.rateAllowed(listOf(now - 1000), now))
        assertFalse(SmsCore.rateAllowed(listOf(now - 1000, now - 2000), now))
        val day = (0 until SmsCore.MAX_SEND_PER_DAY).map { now - 3_600_000L - it * 1_000L }
        assertFalse(SmsCore.rateAllowed(day, now))
    }

    @Test fun bodyValidation() {
        assertTrue(SmsCore.validBody("hello"))
        assertFalse(SmsCore.validBody("  "))
        assertFalse(SmsCore.validBody("x".repeat(1601)))
    }

    @Test fun projectionMinimizesByTier() {
        val now = 1_000_000L
        val otp = msg(1, "Your code is 654321. Expires in 10 minutes.")
        val chat = msg(2, "See you tomorrow at 8", time = 20_000L)
        val full = SmsCore.project(chat, "full", now)!!
        assertEquals("See you tomorrow at 8", full.getString("body"))
        val metadata = SmsCore.project(chat, "metadata", now)!!
        assertEquals("+213 ••• •• 56", metadata.getString("address"))
        assertFalse(metadata.has("body"))
        val otpOut = SmsCore.project(otp, "otp", now)!!
        assertEquals("654321", otpOut.getString("code"))
        assertFalse(otpOut.has("body"))
        assertNull(SmsCore.project(chat, "otp", now))
    }

    @Test fun queryPagesAndNotesRcsAbsence() {
        val now = 1_000_000L
        val messages = listOf(
            msg(1, "Your code is 111222", time = 1_000L),
            msg(2, "Your code is 333444", time = 2_000L),
            msg(3, "Your code is 555666", time = 3_000L),
        )
        val page = SmsCore.query(messages, "otp", null, 2, 0, now)
        assertEquals(2, page.getJSONArray("messages").length())
        assertEquals(3, page.getInt("total"))
        assertTrue(page.getBoolean("hasMore"))
        assertEquals("phone.sms.rcsNote", page.getString("rcsAbsentNote"))
        val second = SmsCore.query(messages, "otp", null, 2, 2, now)
        assertEquals(1, second.getJSONArray("messages").length())
        assertFalse(second.getBoolean("hasMore"))
        val search = SmsCore.query(listOf(msg(1, "hello world")), "full", "hello", 10, 0, now)
        assertEquals(1, search.getJSONArray("messages").length())
    }

    @Test fun auditNeverCarriesBodies() {
        val full = SmsCore.audit("full", 3)
        assertTrue(full.getBoolean("bodiesIncluded"))
        assertEquals(3, full.getInt("count"))
        assertFalse(full.toString().contains("body"))
        val otp = SmsCore.audit("otp", 2)
        assertFalse(otp.getBoolean("bodiesIncluded"))
        assertEquals(16, SmsCore.hash("secret").length)
    }

    @Test fun inboxOperationsFollowTheDefaultSmsAppRule() {
        // As the default SMS app, operations act on the system provider.
        assertEquals(SmsCore.OpRoute.SYSTEM, SmsCore.opPlan(true, SmsCore.OpTarget.MESSAGE, 12).route)
        assertEquals(SmsCore.OpRoute.SYSTEM, SmsCore.opPlan(true, SmsCore.OpTarget.CONVERSATION).route)
        assertFalse(SmsCore.opPlan(true, SmsCore.OpTarget.MESSAGE, 12).systemCopyStays)
        // Otherwise they act on the Phone Server copy and say the system copy stays.
        assertEquals(SmsCore.OpRoute.LOCAL, SmsCore.opPlan(false, SmsCore.OpTarget.MESSAGE, 12).route)
        assertEquals(SmsCore.OpRoute.LOCAL, SmsCore.opPlan(false, SmsCore.OpTarget.CONVERSATION).route)
        assertTrue(SmsCore.opPlan(false, SmsCore.OpTarget.CONVERSATION).systemCopyStays)
        // A message without a real id is refused either way.
        assertEquals(SmsCore.OpRoute.REFUSED, SmsCore.opPlan(true, SmsCore.OpTarget.MESSAGE, null).route)
        assertEquals(SmsCore.OpRoute.REFUSED, SmsCore.opPlan(false, SmsCore.OpTarget.MESSAGE, 0).route)
    }
}
