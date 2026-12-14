package dev.phoneserver

import org.junit.Assert.*
import org.junit.Test

class PhoneSettingsTest {
    @Test fun passwordLimitsAndControlCharacters() {
        assertFalse(PhoneSettings.validPassword("short"))
        assertTrue(PhoneSettings.validPassword("a".repeat(12)))
        assertTrue(PhoneSettings.validPassword("a".repeat(128)))
        assertFalse(PhoneSettings.validPassword("a".repeat(129)))
        assertFalse(PhoneSettings.validPassword("a".repeat(12) + "\n"))
        assertFalse(PhoneSettings.validPassword("a".repeat(12) + "\u0000"))
    }
    @Test fun tailscaleDeviceNames() {
        listOf("phoneserver", "living-room-2", "a", "0", "a".repeat(63)).forEach { assertTrue(it, PhoneSettings.validHostname(it)) }
        listOf("", "-phone", "phone-", "Phone", "phone.local", "a".repeat(64), "phone name").forEach { assertFalse(it, PhoneSettings.validHostname(it)) }
    }
    @Test fun internalModuleUrlsArePanelAndBasicLoopbackOnly() {
        val basic = setOf(4096)
        assertTrue(PhoneSettings.isInternalModuleUrl("http://127.0.0.1:8800/#modules", 8800, basic))
        assertTrue(PhoneSettings.isInternalModuleUrl("http://127.0.0.1:4096/", 8800, basic))
        assertTrue(PhoneSettings.isInternalModuleUrl("http://opencode:s3cret@127.0.0.1:4096/", 8800, basic))
        assertTrue(PhoneSettings.isInternalModuleUrl("http://localhost:4096/session", 8800, basic))
        listOf("http://127.0.0.1:4096@evil.test/", "http://evil.test:4096/", "http://127.0.0.1:9999/",
            "https://127.0.0.1:4096/", "http://user:pw@127.0.0.1:8800/", "file:///etc/passwd").forEach {
            assertFalse(it, PhoneSettings.isInternalModuleUrl(it, 8800, basic))
        }
        assertEquals(4096, PhoneSettings.urlPort("http://opencode:s3cret@127.0.0.1:4096/api"))
        assertNull(PhoneSettings.urlPort("http://127.0.0.1/api"))
        assertNull(PhoneSettings.urlPort("not a URL"))
        assertTrue(PhoneSettings.isLoopbackHost("127.0.0.1"))
        assertTrue(PhoneSettings.isLoopbackHost("localhost"))
        assertFalse(PhoneSettings.isLoopbackHost("phone-server-p.tail123.ts.net"))
        assertFalse(PhoneSettings.isLoopbackHost(null))
    }
    @Test fun webViewAndDownloadsStayOnTheExactLoopbackOrigin() {
        assertTrue(PhoneSettings.isPanelUrl("http://127.0.0.1:8800/#settings", 8800))
        assertTrue(PhoneSettings.isPanelUrl("http://127.0.0.1:8800/api/files/download?q=1", 8800))
        listOf("http://127.0.0.1:8080", "https://127.0.0.1:8800", "http://localhost:8800", "http://127.0.0.1.example.com:8800",
            "http://127.0.0.1:8800@evil.test/", "http://user@127.0.0.1:8800", "file:///etc/passwd", "javascript:alert(1)", "not a URL").forEach {
            assertFalse(it, PhoneSettings.isPanelUrl(it, 8800))
        }
    }
}

