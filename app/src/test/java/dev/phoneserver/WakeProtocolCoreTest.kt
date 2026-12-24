package dev.phoneserver

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WakeProtocolCoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private val now = 1_700_000_000_000L

    private fun identity(name: String) = ClusterIdentity.load(tmp.newFolder(name))

    private fun packet(id: ClusterIdentity, nonce: String = "n-1", exp: Long = now + 60_000,
                       action: String = WakeProtocolCore.ACTION_START_SERVER) =
        WakeProtocolCore.buildPacket(id.key, id.cert.encoded, id.fingerprint, nonce, exp, action)

    @Test fun validSignedWakeAcceptedAndNonceConsumed() {
        val a = identity("a")
        val cache = mutableSetOf<String>()
        val r = WakeProtocolCore.parseAndVerify(packet(a), now, setOf(a.fingerprint), cache)
        assertTrue(r.ok)
        assertEquals(a.fingerprint, r.request!!.senderFingerprint)
        assertTrue("n-1" in cache)
        // Replay of the same packet is refused by name.
        val replay = WakeProtocolCore.parseAndVerify(packet(a), now, setOf(a.fingerprint), cache)
        assertFalse(replay.ok)
        assertEquals("replay", replay.reason)
    }

    @Test fun expiredWakeRefused() {
        val a = identity("a")
        val r = WakeProtocolCore.parseAndVerify(
            packet(a, exp = now - 1), now, setOf(a.fingerprint), mutableSetOf())
        assertFalse(r.ok)
        assertEquals("expired", r.reason)
    }

    @Test fun farFutureWakeRefused() {
        val a = identity("a")
        val r = WakeProtocolCore.parseAndVerify(
            packet(a, exp = now + 600_000), now, setOf(a.fingerprint), mutableSetOf())
        assertFalse(r.ok)
        assertEquals("not-yet-valid", r.reason)
    }

    @Test fun unknownDeviceRefusedEvenWithValidSignature() {
        val a = identity("a")
        val stranger = identity("stranger")
        val r = WakeProtocolCore.parseAndVerify(
            packet(stranger), now, setOf(a.fingerprint), mutableSetOf())
        assertFalse(r.ok)
        assertEquals("unknown-device", r.reason)
    }

    @Test fun wrongSignerRefused() {
        val a = identity("a")
        val b = identity("b")
        // Signed by b's key but carries a's certificate/fingerprint.
        val forged = WakeProtocolCore.buildPacket(b.key, a.cert.encoded, a.fingerprint, "n-9", now + 60_000)
        val r = WakeProtocolCore.parseAndVerify(forged, now, setOf(a.fingerprint), mutableSetOf())
        assertFalse(r.ok)
        assertEquals("bad-signature", r.reason)
    }

    @Test fun certFingerprintMismatchRefused() {
        val a = identity("a")
        val fakeFp = "00".repeat(32)
        val p = WakeProtocolCore.buildPacket(a.key, a.cert.encoded, fakeFp, "n-5", now + 60_000)
        val r = WakeProtocolCore.parseAndVerify(p, now, setOf(fakeFp), mutableSetOf())
        assertFalse(r.ok)
        assertEquals("cert-mismatch", r.reason)
    }

    @Test fun unsupportedActionRefused() {
        val a = identity("a")
        val r = WakeProtocolCore.parseAndVerify(
            packet(a, action = "stop-server"), now, setOf(a.fingerprint), mutableSetOf())
        assertFalse(r.ok)
        assertEquals("unsupported-action", r.reason)
    }

    @Test fun garbageAndOversizedPacketsRefused() {
        val a = identity("a")
        assertEquals("malformed",
            WakeProtocolCore.parseAndVerify("not json".toByteArray(), now, setOf(a.fingerprint), mutableSetOf()).reason)
        assertEquals("too-large",
            WakeProtocolCore.parseAndVerify(ByteArray(WakeProtocolCore.MAX_PACKET_BYTES + 1), now, setOf(a.fingerprint), mutableSetOf()).reason)
    }

    @Test fun ackSignsAndVerifiesOnlyForIntactPacket() {
        val a = identity("a")
        val sig = WakeProtocolCore.signAck(a.key, "n-1", "started", now + 60_000)
        assertTrue(WakeProtocolCore.verifyAck(a.cert.publicKey, "n-1", "started", now + 60_000, sig))
        assertFalse(WakeProtocolCore.verifyAck(a.cert.publicKey, "n-2", "started", now + 60_000, sig))
        assertFalse(WakeProtocolCore.verifyAck(a.cert.publicKey, "n-1", "started", now + 60_000, sig.copyOf().also { it[0] = (it[0] + 1).toByte() }))
    }

    @Test fun sourceScopeCoversLanAndTailnetOnly() {
        val lan = listOf(byteArrayOf(192.toByte(), 168.toByte(), 0, 0) to byteArrayOf(255.toByte(), 255.toByte(), 0, 0))
        assertTrue(WakeProtocolCore.inScope(byteArrayOf(192.toByte(), 168.toByte(), 1, 5), lan))
        assertFalse(WakeProtocolCore.inScope(byteArrayOf(8, 8, 8, 8), lan))
        assertTrue(WakeProtocolCore.inScope(byteArrayOf(100, 64, 1, 2), lan))
        assertFalse(WakeProtocolCore.inScope(byteArrayOf(100, 128.toByte(), 1, 2), lan))
        assertFalse(WakeProtocolCore.inScope(ByteArray(16), lan))
    }

    private fun ackPacket(signer: ClusterIdentity, nonce: String = "n-1", exp: Long = now + 60_000,
                          status: String = "started", certId: ClusterIdentity = signer): ByteArray {
        val sig = WakeProtocolCore.signAck(signer.key, nonce, status, exp)
        return org.json.JSONObject()
            .put("v", 1).put("nonce", nonce).put("status", status).put("exp", exp)
            .put("cert", java.util.Base64.getEncoder().encodeToString(certId.cert.encoded))
            .put("sig", java.util.Base64.getEncoder().encodeToString(sig))
            .toString().toByteArray(Charsets.UTF_8)
    }

    @Test fun validAckVerifiesAgainstPinnedPeerCert() {
        val peer = identity("peer")
        val r = WakeProtocolCore.parseAck(ackPacket(peer), "n-1", peer.fingerprint, now)
        assertTrue(r.verified)
        assertEquals("started", r.status)
    }

    @Test fun ackRefusalsAreNamed() {
        val peer = identity("peer")
        val other = identity("other")
        // Wrong nonce echoed back.
        assertEquals("nonce-mismatch",
            WakeProtocolCore.parseAck(ackPacket(peer, nonce = "n-2"), "n-1", peer.fingerprint, now).reason)
        // Expired ack.
        assertEquals("expired",
            WakeProtocolCore.parseAck(ackPacket(peer, exp = now - 1), "n-1", peer.fingerprint, now).reason)
        // Signed by a different phone than the cert claims.
        assertEquals("bad-signature",
            WakeProtocolCore.parseAck(ackPacket(other, certId = peer), "n-1", peer.fingerprint, now).reason)
        // A different phone entirely than the peer we meant to wake.
        assertEquals("cert-mismatch",
            WakeProtocolCore.parseAck(ackPacket(other), "n-1", peer.fingerprint, now).reason)
        // Garbage.
        assertEquals("malformed",
            WakeProtocolCore.parseAck("nope".toByteArray(), "n-1", peer.fingerprint, now).reason)
    }

    @Test fun stateWordsCoverAliveStoppedAndNeedsPermission() {
        assertEquals("alive", WakeProtocolCore.stateFor(running = true, enabled = true, hasPeers = true, batteryExempt = false))
        assertEquals("stopped", WakeProtocolCore.stateFor(running = true, enabled = false, hasPeers = true, batteryExempt = true))
        assertEquals("stopped", WakeProtocolCore.stateFor(running = true, enabled = true, hasPeers = false, batteryExempt = true))
        assertEquals("needs-permission", WakeProtocolCore.stateFor(running = false, enabled = true, hasPeers = true, batteryExempt = false))
        assertEquals("stopped", WakeProtocolCore.stateFor(running = false, enabled = true, hasPeers = true, batteryExempt = true))
    }
}

class WakeRateLimitTest {
    @org.junit.Test fun acceptedWakesAreRateLimited() {
        org.junit.Assert.assertTrue(WakeProtocolCore.wakeAllowed(0L, 1_000L))
        org.junit.Assert.assertFalse(WakeProtocolCore.wakeAllowed(1_000L, 2_000L))
        org.junit.Assert.assertFalse(WakeProtocolCore.wakeAllowed(1_000L, 1_000L + WakeProtocolCore.WAKE_COOLDOWN_MS - 1))
        org.junit.Assert.assertTrue(WakeProtocolCore.wakeAllowed(1_000L, 1_000L + WakeProtocolCore.WAKE_COOLDOWN_MS))
    }

    @org.junit.Test fun scopeCoversLanAndCgnatOnly() {
        fun ip(a: Int, b: Int, c: Int, d: Int) = byteArrayOf(a.toByte(), b.toByte(), c.toByte(), d.toByte())
        val lan = listOf(ip(192, 168, 1, 0) to ip(255, 255, 255, 0))
        org.junit.Assert.assertTrue(WakeProtocolCore.inScope(ip(192, 168, 1, 9), lan))
        org.junit.Assert.assertTrue(WakeProtocolCore.inScope(ip(100, 64, 0, 9), lan))
        org.junit.Assert.assertFalse(WakeProtocolCore.inScope(ip(8, 8, 8, 8), lan))
        org.junit.Assert.assertFalse(WakeProtocolCore.inScope(ip(192, 168, 2, 9), lan))
    }
}
