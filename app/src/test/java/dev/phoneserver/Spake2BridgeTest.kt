package dev.phoneserver

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Wave 14 bridge seams that are pure enough for the JVM: the `ready()` truth table,
 * the exporter API gate, the status pairing name, and the exporter label the bridge
 * hands to `SSLEngines.exportKeyingMaterial` (pinned against [Spake2Core]'s bytes,
 * never a bridge-side copy of the literal). Everything Android-coupled (NSD browse,
 * the SSLEngine handshake, the SPAKE2 packet exchange over a real adbd) is NOT
 * covered here and stays a compile + on-device check — pairing is never claimed
 * verified from these tests. SSID is likewise not a `readyDecision` input by design:
 * the trusted-SSID gate fires where auto-connect decides (`attemptConnect`).
 */
class Spake2BridgeTest {

    private fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

    @Test fun readyDecisionTruthTableAllGatesMustHold() {
        // (enabled, paired, exporterAvailable) -> ready; only the all-true row passes.
        assertFalse(LocalAdbBridge.readyDecision(enabled = false, paired = false, exporterAvailable = false))
        assertFalse(LocalAdbBridge.readyDecision(enabled = false, paired = false, exporterAvailable = true))
        assertFalse(LocalAdbBridge.readyDecision(enabled = false, paired = true, exporterAvailable = false))
        assertFalse(LocalAdbBridge.readyDecision(enabled = false, paired = true, exporterAvailable = true))
        assertFalse(LocalAdbBridge.readyDecision(enabled = true, paired = false, exporterAvailable = false))
        assertFalse(LocalAdbBridge.readyDecision(enabled = true, paired = false, exporterAvailable = true))
        assertFalse(LocalAdbBridge.readyDecision(enabled = true, paired = true, exporterAvailable = false))
        assertTrue(LocalAdbBridge.readyDecision(enabled = true, paired = true, exporterAvailable = true))
    }

    @Test fun exporterAvailableForSdkBoundaryIsApi31() {
        assertEquals(31, LocalAdbBridge.EXPORTER_MIN_SDK_INT)
        assertFalse(LocalAdbBridge.exporterAvailableForSdk(0))
        assertFalse(LocalAdbBridge.exporterAvailableForSdk(-1))
        assertFalse(LocalAdbBridge.exporterAvailableForSdk(28))
        assertFalse(LocalAdbBridge.exporterAvailableForSdk(29))
        assertFalse(LocalAdbBridge.exporterAvailableForSdk(30))
        assertTrue(LocalAdbBridge.exporterAvailableForSdk(31))
        assertTrue(LocalAdbBridge.exporterAvailableForSdk(32))
        assertTrue(LocalAdbBridge.exporterAvailableForSdk(36))
        assertTrue(LocalAdbBridge.exporterAvailableForSdk(Int.MAX_VALUE))
    }

    @Test fun pairingStatusStoredTrustWinsOverALaterFailedRepair() {
        assertEquals("paired", LocalAdbBridge.pairingStatus(paired = true, pairingFailed = true))
        assertEquals("paired", LocalAdbBridge.pairingStatus(paired = true, pairingFailed = false))
        assertEquals("pairing-failed", LocalAdbBridge.pairingStatus(paired = false, pairingFailed = true))
        assertEquals("not-paired", LocalAdbBridge.pairingStatus(paired = false, pairingFailed = false))
    }

    @Test fun exporterLabelMatchesSpake2CoreBytesIncludingTheNul() {
        // The bridge derives its label from Spake2Core, so the bytes it will hand to
        // SSLEngines are exactly the core's published label: "adb-label" + NUL.
        val label = LocalAdbBridge.exporterLabel()
        assertEquals(10, Spake2Core.TLS_EXPORTER_LABEL.size)
        assertEquals(hex(Spake2Core.TLS_EXPORTER_LABEL), hex(label.toByteArray(Charsets.UTF_8)))
        assertEquals("6164622d6c6162656c00", hex(Spake2Core.TLS_EXPORTER_LABEL))
        assertEquals(10, label.length)
        assertEquals('\u0000', label[label.length - 1])
        // The exporter length the bridge requests is the core's contract length, and
        // password material refuses anything else (no non-exporter fallback exists).
        assertEquals(64, Spake2Core.TLS_EXPORTER_LENGTH)
        assertEquals(70, Spake2Core.passwordMaterialForCode("123456", ByteArray(64))!!.size)
        assertEquals(null, Spake2Core.passwordMaterialForCode("123456", ByteArray(63)))
        assertEquals(null, Spake2Core.passwordMaterialForCode("123456", null))
    }
}
