package dev.phoneserver

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** REQ-20261223-087: loopback/LAN/CGNAT allowed, public/unknown alert (once per cooldown). */
class ConnectionGuardCoreTest {
    @Test fun classifiesEveryNetworkKind() {
        assertEquals(ConnectionGuardCore.Verdict.LOOPBACK, ConnectionGuardCore.classify("127.0.0.1"))
        assertEquals(ConnectionGuardCore.Verdict.LOOPBACK, ConnectionGuardCore.classify("::1"))
        assertEquals(ConnectionGuardCore.Verdict.LOOPBACK, ConnectionGuardCore.classify("localhost"))
        assertEquals(ConnectionGuardCore.Verdict.LAN, ConnectionGuardCore.classify("192.168.1.20"))
        assertEquals(ConnectionGuardCore.Verdict.LAN, ConnectionGuardCore.classify("10.0.0.5"))
        assertEquals(ConnectionGuardCore.Verdict.LAN, ConnectionGuardCore.classify("172.20.1.1"))
        assertEquals(ConnectionGuardCore.Verdict.LAN, ConnectionGuardCore.classify("fd00::5"))
        assertEquals(ConnectionGuardCore.Verdict.CGNAT, ConnectionGuardCore.classify("100.64.0.1"))
        assertEquals(ConnectionGuardCore.Verdict.CGNAT, ConnectionGuardCore.classify("100.100.1.1"))
        assertEquals(ConnectionGuardCore.Verdict.PUBLIC, ConnectionGuardCore.classify("8.8.8.8"))
        assertEquals(ConnectionGuardCore.Verdict.PUBLIC, ConnectionGuardCore.classify("2001:db8::1"))
        assertEquals(ConnectionGuardCore.Verdict.UNKNOWN, ConnectionGuardCore.classify(""))
        assertEquals(ConnectionGuardCore.Verdict.UNKNOWN, ConnectionGuardCore.classify(null))
        assertEquals(ConnectionGuardCore.Verdict.UNKNOWN, ConnectionGuardCore.classify("999.1.1.1"))
        assertEquals(ConnectionGuardCore.Verdict.UNKNOWN, ConnectionGuardCore.classify("not-an-ip"))
    }

    @Test fun allowedNetworksNeverAlert() {
        for (v in listOf(ConnectionGuardCore.Verdict.LOOPBACK, ConnectionGuardCore.Verdict.LAN, ConnectionGuardCore.Verdict.CGNAT)) {
            assertTrue(v.wire, ConnectionGuardCore.allowed(v))
        }
        assertFalse(ConnectionGuardCore.allowed(ConnectionGuardCore.Verdict.PUBLIC))
        assertFalse(ConnectionGuardCore.allowed(ConnectionGuardCore.Verdict.UNKNOWN))
        assertFalse(ConnectionGuardCore.shouldAlert("192.168.1.9", 8800, 0L, 1_000L, enabled = true))
        assertFalse(ConnectionGuardCore.shouldAlert("100.64.0.9", 8800, 0L, 1_000L, enabled = true))
        assertFalse(ConnectionGuardCore.shouldAlert("127.0.0.1", 8800, 0L, 1_000L, enabled = true))
    }

    @Test fun outsideAttemptsAlertOncePerCooldownAndKey() {
        assertTrue(ConnectionGuardCore.shouldAlert("8.8.8.8", 8800, 0L, 1_000L, enabled = true))
        assertTrue(ConnectionGuardCore.shouldAlert("garbage", 8800, 0L, 1_000L, enabled = true))
        assertFalse(ConnectionGuardCore.shouldAlert("8.8.8.8", 8800, 1_000L, 2_000L, enabled = true))
        assertTrue(ConnectionGuardCore.shouldAlert("8.8.8.8", 8800, 0L, ConnectionGuardCore.COOLDOWN_MS + 1, enabled = true))
        assertFalse(ConnectionGuardCore.shouldAlert("8.8.8.8", 8800, 0L, 1_000L, enabled = false))
        assertEquals("8.8.8.8|8800", ConnectionGuardCore.dedupKey(" 8.8.8.8 ", 8800))
        assertFalse(ConnectionGuardCore.dedupKey("8.8.8.8", 8800) == ConnectionGuardCore.dedupKey("8.8.8.8", 22))
    }
}
