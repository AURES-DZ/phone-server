package dev.phoneserver

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneCallCoreTest {
    @Test fun validateAcceptsLocalAndInternationalNumbers() {
        val local = PhoneCallCore.validate("0555 123 456")
        assertTrue(local.ok)
        assertEquals("0555123456", local.normalized)
        assertNull(local.reasonKey)
        val intl = PhoneCallCore.validate("+213 (555) 123-456")
        assertTrue(intl.ok)
        assertEquals("+213555123456", intl.normalized)
    }

    @Test fun validateRejectsInjectionShortCodesAndPremium() {
        assertEquals("phone.call.reason.empty", PhoneCallCore.validate("  ").reasonKey)
        assertEquals("phone.call.reason.tooLong", PhoneCallCore.validate("1".repeat(33)).reasonKey)
        assertEquals("phone.call.reason.injection", PhoneCallCore.validate("*#06#").reasonKey)
        assertEquals("phone.call.reason.injection", PhoneCallCore.validate("123;456").reasonKey)
        assertEquals("phone.call.reason.injection", PhoneCallCore.validate("123,456").reasonKey)
        assertEquals("phone.call.reason.injection", PhoneCallCore.validate("abc123").reasonKey)
        assertEquals("phone.call.reason.shape", PhoneCallCore.validate("++213555").reasonKey)
        assertEquals("phone.call.reason.shortCode", PhoneCallCore.validate("12345").reasonKey)
        assertEquals("phone.call.reason.premium", PhoneCallCore.validate("+19005551234").reasonKey)
        assertEquals("phone.call.reason.premium", PhoneCallCore.validate("0900123456").reasonKey)
        assertFalse(PhoneCallCore.validate("123").ok)
    }

    @Test fun expiryPendingAndRateRules() {
        assertFalse(PhoneCallCore.expired(1_000L, 1_000L + PhoneCallCore.CONFIRM_TTL_MS - 1))
        assertTrue(PhoneCallCore.expired(1_000L, 1_000L + PhoneCallCore.CONFIRM_TTL_MS))
        assertTrue("clock going backwards expires", PhoneCallCore.expired(1_000L, 500L))
        assertTrue(PhoneCallCore.pendingAllowed(0))
        assertFalse(PhoneCallCore.pendingAllowed(1))
        val now = 1_000_000_000L
        assertTrue(PhoneCallCore.rateAllowed(emptyList(), now))
        assertFalse(PhoneCallCore.rateAllowed(listOf(now - 1_000L, now - 2_000L), now))
    }

    @Test fun auditIsMasked() {
        val a = PhoneCallCore.audit("+213555123456", place = true, result = "requested")
        assertEquals("+213 ••• •• 56", a.getString("number"))
        assertTrue(a.getBoolean("place"))
        assertEquals("requested", a.getString("result"))
        assertFalse(a.toString().contains("555123"))
    }

    @Test fun shellDenylistBlocksCallPathsButAllowsOrdinaryCommands() {
        assertNotNull(PhoneCallCore.denyReason("am start -a android.intent.action.CALL tel:123"))
        assertNotNull(PhoneCallCore.denyReason("service call telecom 1"))
        assertNotNull(PhoneCallCore.denyReason("cmd telecom placeCall 123"))
        assertNotNull(PhoneCallCore.denyReason("input keyevent 5"))
        assertNotNull(PhoneCallCore.denyReason("input keyevent KEYCODE_CALL"))
        assertTrue(PhoneCallCore.shellAllowed("pm list packages"))
        assertTrue(PhoneCallCore.shellAllowed("getprop ro.build.version.sdk"))
        assertTrue(PhoneCallCore.shellAllowed("uname -a"))
        assertFalse(PhoneCallCore.shellAllowed("am start -n com.android.dialer/.Call"))
    }
}
