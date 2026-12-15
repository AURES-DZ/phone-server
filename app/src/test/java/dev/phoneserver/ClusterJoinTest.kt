package dev.phoneserver

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.security.cert.X509Certificate
import java.util.Base64

/**
 * Wave 18 nearby-device cluster join: pure-JVM tests for [JoinGate] (sign/verify, expiry,
 * replay, gate decisions). Follows ClusterTest's patterns: real [ClusterIdentity] keypairs in
 * a TemporaryFolder, no Android classes. The Cluster.kt wiring (pending creation only after
 * an allowed decision, audit lines, mDNS toggles) is Android-coupled and stays a device/CI
 * check; the accept-disabled test below encodes the same decide-then-request sequence
 * Cluster.pairRequest performs, against a real [ClusterState].
 */
class ClusterJoinTest {
    @get:Rule val tmp = TemporaryFolder()

    private var seq = 0
    private fun identity(tag: String = "id") = ClusterIdentity.load(tmp.newFolder("$tag${seq++}"))

    private val now = 1_700_000_000_000L

    /** A correctly signed request by [signer] for [targetFp], with overridable fields. */
    private fun signedRequest(
        signer: ClusterIdentity,
        targetFp: String,
        protocol: Int = JoinGate.PROTOCOL,
        expiresAt: Long = now + JoinGate.MAX_TTL_MS,
        nonce: String = JoinGate.newNonce(),
        cert: X509Certificate? = signer.cert,
        requesterFp: String = signer.fingerprint,
    ): JoinGate.Request {
        val signature = JoinGate.sign(signer.key, JoinGate.canonicalBytes(protocol, targetFp, requesterFp, nonce, expiresAt))
        return JoinGate.Request(protocol, targetFp, requesterFp, nonce, expiresAt, cert, signature)
    }

    private fun decide(
        request: JoinGate.Request?,
        selfFp: String,
        channelFp: String,
        at: Long = now,
        accept: Boolean = true,
        hasPending: Boolean = false,
        recent: Int = 0,
        nonces: JoinGate.NonceCache = JoinGate.NonceCache(),
    ) = JoinGate.decide(accept, selfFp, channelFp, request, at, hasPending, recent, nonces)

    // --- signing ---------------------------------------------------------------------------

    @Test fun canonicalBytesAreTheDocumentedShape() {
        val s = String(JoinGate.canonicalBytes(1, "a".repeat(64), "b".repeat(64), "c".repeat(32), 42), Charsets.UTF_8)
        assertEquals("phoneserver-cluster-join-v1|v=1|target=${"a".repeat(64)}|requester=${"b".repeat(64)}|nonce=${"c".repeat(32)}|expires=42", s)
    }

    @Test fun signVerifyRoundTripAndEveryTamperFails() {
        val a = identity("a"); val b = identity("b")
        val data = JoinGate.canonicalBytes(1, b.fingerprint, a.fingerprint, "0".repeat(32), now + 1000)
        val sig = JoinGate.sign(a.key, data)
        assertTrue(JoinGate.verify(a.cert.publicKey, data, sig))
        // Wrong public key.
        assertFalse(JoinGate.verify(b.cert.publicKey, data, sig))
        // Tampered canonical fields.
        assertFalse(JoinGate.verify(a.cert.publicKey, JoinGate.canonicalBytes(1, a.fingerprint, a.fingerprint, "0".repeat(32), now + 1000), sig))
        assertFalse(JoinGate.verify(a.cert.publicKey, JoinGate.canonicalBytes(2, b.fingerprint, a.fingerprint, "0".repeat(32), now + 1000), sig))
        assertFalse(JoinGate.verify(a.cert.publicKey, JoinGate.canonicalBytes(1, b.fingerprint, a.fingerprint, "1".repeat(32), now + 1000), sig))
        assertFalse(JoinGate.verify(a.cert.publicKey, JoinGate.canonicalBytes(1, b.fingerprint, a.fingerprint, "0".repeat(32), now + 1001), sig))
        // Malformed signatures are false, not exceptions.
        assertFalse(JoinGate.verify(a.cert.publicKey, data, ByteArray(0)))
        assertFalse(JoinGate.verify(a.cert.publicKey, data, byteArrayOf(1, 2, 3)))
        assertFalse(JoinGate.verify(a.cert.publicKey, data, sig.copyOf(sig.size - 1)))
    }

    @Test fun buildThenParseRoundTripsAndDecidesAllowed() {
        val requester = identity("req"); val target = identity("tgt")
        val join = JoinGate.build(requester, target.fingerprint, now)
        assertEquals(JoinGate.PROTOCOL, join.getInt("v"))
        assertEquals(target.fingerprint, join.getString("target"))
        assertEquals(requester.fingerprint, join.getString("requester"))
        assertTrue(Regex("[0-9a-f]{32}").matches(join.getString("nonce")))
        assertEquals(now + JoinGate.MAX_TTL_MS, join.getLong("expiresAt"))
        assertNotEquals(join.getString("nonce"), JoinGate.build(requester, target.fingerprint, now).getString("nonce"))

        val parsed = JoinGate.parse(join)!!
        assertNotNull(parsed.certificate)
        assertEquals(requester.fingerprint, ClusterIdentity.fingerprint(parsed.certificate!!))
        assertNotNull(parsed.signature)
        assertTrue(JoinGate.verify(parsed.certificate!!.publicKey,
            JoinGate.canonicalBytes(parsed.protocol, parsed.targetFingerprint, parsed.requesterFingerprint, parsed.nonce, parsed.expiresAtMs),
            parsed.signature!!))

        val d = decide(parsed, target.fingerprint, requester.fingerprint)
        assertTrue(d.allowed)
        assertNull(d.reason)
    }

    @Test fun tamperedSignatureBytesAreBadSignature() {
        val requester = identity("req"); val target = identity("tgt")
        val join = JoinGate.build(requester, target.fingerprint, now)
        val sig = Base64.getDecoder().decode(join.getString("signature"))
        sig[sig.size - 1] = (sig[sig.size - 1].toInt() xor 0x01).toByte()
        join.put("signature", Base64.getEncoder().encodeToString(sig))
        val d = decide(JoinGate.parse(join), target.fingerprint, requester.fingerprint)
        assertFalse(d.allowed)
        assertEquals(JoinGate.Reason.BAD_SIGNATURE, d.reason)
        assertEquals("bad-signature", d.reason!!.wire)
    }

    // --- signer binding ----------------------------------------------------------------------

    @Test fun signedByAOverChannelBIsUnknownSigner() {
        val a = identity("a"); val b = identity("b"); val target = identity("tgt")
        // A's correctly signed request (A's cert inside), presented over B's mTLS channel:
        // A's cert fingerprint is not the channel fingerprint.
        val req = signedRequest(a, target.fingerprint)
        val d = decide(req, target.fingerprint, b.fingerprint)
        assertEquals(JoinGate.Reason.UNKNOWN_SIGNER, d.reason)

        // The payload's requester field rewritten to B (signature still by A, cert now B's):
        // identity checks pass, so this reaches the signature check and fails there.
        val forged = signedRequest(a, target.fingerprint, cert = b.cert, requesterFp = b.fingerprint)
        assertEquals(JoinGate.Reason.BAD_SIGNATURE, decide(forged, target.fingerprint, b.fingerprint).reason)
    }

    @Test fun missingJoinCertOrMalformedNonceIsUnknownSigner() {
        val requester = identity("req"); val target = identity("tgt")
        assertEquals(JoinGate.Reason.UNKNOWN_SIGNER, decide(null, target.fingerprint, requester.fingerprint).reason)
        assertEquals(JoinGate.Reason.UNKNOWN_SIGNER, decide(signedRequest(requester, target.fingerprint, cert = null), target.fingerprint, requester.fingerprint).reason)
        assertEquals(JoinGate.Reason.UNKNOWN_SIGNER, decide(signedRequest(requester, target.fingerprint, nonce = "zz"), target.fingerprint, requester.fingerprint).reason)
        assertEquals(JoinGate.Reason.UNKNOWN_SIGNER, decide(signedRequest(requester, target.fingerprint, nonce = "ab".repeat(8)), target.fingerprint, requester.fingerprint).reason)
    }

    @Test fun requestSignedForAnotherTargetIsBadSignature() {
        val requester = identity("req"); val target = identity("tgt"); val other = identity("oth")
        val req = signedRequest(requester, other.fingerprint)
        assertEquals(JoinGate.Reason.BAD_SIGNATURE, decide(req, target.fingerprint, requester.fingerprint).reason)
    }

    @Test fun unknownProtocolIsRejectedBeforeSignature() {
        val requester = identity("req"); val target = identity("tgt")
        val req = signedRequest(requester, target.fingerprint, protocol = 99)
        val d = decide(req, target.fingerprint, requester.fingerprint)
        assertEquals(JoinGate.Reason.UNKNOWN_PROTOCOL, d.reason)
        assertEquals("unknown-protocol", d.reason!!.wire)
    }

    // --- expiry (injected clock) -------------------------------------------------------------

    @Test fun expiryBoundariesWithSkewAllowance() {
        val requester = identity("req"); val target = identity("tgt")
        val expires = now + JoinGate.MAX_TTL_MS
        val req = signedRequest(requester, target.fingerprint, expiresAt = expires)
        // Exactly at expiry, and within the skew allowance past it: still valid.
        assertTrue(decide(req, target.fingerprint, requester.fingerprint, at = expires).allowed)
        assertTrue(decide(req, target.fingerprint, requester.fingerprint, at = expires + JoinGate.SKEW_MS).allowed)
        // One millisecond beyond the allowance: expired.
        assertEquals(JoinGate.Reason.EXPIRED, decide(req, target.fingerprint, requester.fingerprint, at = expires + JoinGate.SKEW_MS + 1).reason)
        // A just-minted request (requester clock behind ours by up to the skew) is valid.
        assertTrue(decide(req, target.fingerprint, requester.fingerprint, at = expires + JoinGate.SKEW_MS - 1).allowed)

        // Furthest-future expiry the window tolerates, and one past it.
        val furthest = now + JoinGate.MAX_TTL_MS + JoinGate.SKEW_MS
        assertTrue(decide(signedRequest(requester, target.fingerprint, expiresAt = furthest), target.fingerprint, requester.fingerprint, at = now).allowed)
        assertEquals(JoinGate.Reason.EXPIRED,
            decide(signedRequest(requester, target.fingerprint, expiresAt = furthest + 1), target.fingerprint, requester.fingerprint, at = now).reason)
        // No expiry at all.
        assertEquals(JoinGate.Reason.EXPIRED,
            decide(signedRequest(requester, target.fingerprint, expiresAt = 0), target.fingerprint, requester.fingerprint, at = now).reason)
        assertEquals("expired", JoinGate.Reason.EXPIRED.wire)
    }

    // --- replay / nonce cache ------------------------------------------------------------------

    @Test fun nonceSecondUseIsReplayAndRejectionDoesNotBurnTheNonce() {
        val requester = identity("req"); val target = identity("tgt")
        val nonces = JoinGate.NonceCache()
        val req = signedRequest(requester, target.fingerprint)
        assertTrue(decide(req, target.fingerprint, requester.fingerprint, nonces = nonces).allowed)
        val replay = decide(req, target.fingerprint, requester.fingerprint, nonces = nonces)
        assertEquals(JoinGate.Reason.REPLAY, replay.reason)
        assertEquals("replay", replay.reason!!.wire)

        // A duplicate-pending rejection leaves the nonce usable for the (single) real attempt.
        val req2 = signedRequest(requester, target.fingerprint)
        assertEquals(JoinGate.Reason.DUPLICATE_PENDING,
            decide(req2, target.fingerprint, requester.fingerprint, hasPending = true, nonces = nonces).reason)
        assertTrue(decide(req2, target.fingerprint, requester.fingerprint, nonces = nonces).allowed)

        // An expired rejection does not burn it either (still valid at an earlier injected time).
        val req3 = signedRequest(requester, target.fingerprint, expiresAt = now + 1000)
        assertEquals(JoinGate.Reason.EXPIRED,
            decide(req3, target.fingerprint, requester.fingerprint, at = now + 1000 + JoinGate.SKEW_MS + 1, nonces = nonces).reason)
        assertTrue(decide(req3, target.fingerprint, requester.fingerprint, at = now, nonces = nonces).allowed)
    }

    @Test fun nonceCacheIsBoundedAndPrunesAfterExpiryPlusSkew() {
        val cache = JoinGate.NonceCache(maxEntries = 3)
        val far = now + 10_000_000L
        assertTrue(cache.consume("k1", far, now))
        assertTrue(cache.consume("k2", far, now))
        assertTrue(cache.consume("k3", far, now))
        assertTrue(cache.consume("k4", far, now))
        assertEquals(3, cache.size(now))
        assertFalse(cache.contains("k1", now)) // eldest evicted past the cap
        assertTrue(cache.contains("k4", now))
        assertFalse(cache.consume("k4", far, now)) // second consume is a replay

        val expiry = now + 5000
        assertTrue(cache.consume("kx", expiry, now))
        assertTrue(cache.contains("kx", expiry + JoinGate.SKEW_MS))
        assertFalse(cache.contains("kx", expiry + JoinGate.SKEW_MS + 1))
        // After pruning, the same key may be consumed again — the original request is expired by then.
        assertTrue(cache.consume("kx", far, expiry + JoinGate.SKEW_MS + 1))
    }

    // --- gates: accept / self / duplicate / rate ------------------------------------------------

    @Test fun acceptDisabledRejectsWithoutConsumingNonceOrCreatingPending() {
        val requester = identity("req"); val target = identity("tgt")
        val state = ClusterState("{}", target.fingerprint, clock = { now })
        val nonces = JoinGate.NonceCache()
        val req = signedRequest(requester, target.fingerprint)

        // Cluster.pairRequest's sequence: gate first, ClusterState.request only when allowed.
        val refused = decide(req, target.fingerprint, requester.fingerprint, accept = false, nonces = nonces)
        assertFalse(refused.allowed)
        assertEquals(JoinGate.Reason.ACCEPT_DISABLED, refused.reason)
        assertEquals("accept-disabled", refused.reason!!.wire)
        assertTrue(state.pending().isEmpty())

        // The same signed request, once accepting is on, is still usable (nonce not burned)
        // and only then creates the pending entry.
        val accepted = decide(req, target.fingerprint, requester.fingerprint, accept = true, recent = 1, nonces = nonces)
        assertTrue(accepted.allowed)
        val peer = Peer.from(JSONObject().put("id", "a".repeat(16)).put("name", "Phone A").put("model", "Model")
            .put("fingerprint", requester.fingerprint).put("address", "10.0.0.5"))!!
        state.request(peer, "10.0.0.5").getOrThrow()
        assertEquals(1, state.pending().size)
    }

    @Test fun selfPairingIsRejected() {
        val requester = identity("req"); val target = identity("tgt")
        // Channel is this phone itself.
        val fromSelf = signedRequest(target, target.fingerprint)
        assertEquals(JoinGate.Reason.SELF, decide(fromSelf, target.fingerprint, target.fingerprint).reason)
        // Signed requester names this phone, whoever the channel is.
        val namingSelf = signedRequest(requester, target.fingerprint, requesterFp = target.fingerprint)
        val d = decide(namingSelf, target.fingerprint, requester.fingerprint)
        assertEquals(JoinGate.Reason.SELF, d.reason)
        assertEquals("self", d.reason!!.wire)
    }

    @Test fun duplicatePendingAndRateLimitEdgesAtTheGate() {
        val requester = identity("req"); val target = identity("tgt")
        val req = signedRequest(requester, target.fingerprint)
        assertEquals(JoinGate.Reason.DUPLICATE_PENDING,
            decide(req, target.fingerprint, requester.fingerprint, hasPending = true).reason)
        // Rate limit: the RATE_LIMIT-th prior attempt still passes, one more is refused.
        assertTrue(decide(req, target.fingerprint, requester.fingerprint, recent = JoinGate.RATE_LIMIT - 1).allowed)
        val limited = decide(req, target.fingerprint, requester.fingerprint, recent = JoinGate.RATE_LIMIT)
        assertEquals(JoinGate.Reason.RATE_LIMITED, limited.reason)
        assertEquals("rate-limited", limited.reason!!.wire)
    }

    @Test fun rateLimiterWindowEdgesAndPerKeyIsolation() {
        val limiter = JoinGate.RateLimiter()
        val key = "a".repeat(64)
        repeat(JoinGate.RATE_LIMIT) { limiter.record(key, now) }
        assertEquals(JoinGate.RATE_LIMIT, limiter.recentCount(key, now))
        assertFalse(limiter.allowed(key, now))
        // Exactly one window later the attempts still count (prune is strictly older-than-window,
        // the same rule ClusterState uses); one millisecond past that they have all aged out.
        assertEquals(JoinGate.RATE_LIMIT, limiter.recentCount(key, now + JoinGate.RATE_WINDOW_MS))
        assertEquals(0, limiter.recentCount(key, now + JoinGate.RATE_WINDOW_MS + 1))
        assertTrue(limiter.allowed(key, now + JoinGate.RATE_WINDOW_MS + 1))
        // Other fingerprints are independent.
        assertEquals(0, limiter.recentCount("b".repeat(64), now))
        limiter.record("b".repeat(64), now)
        assertEquals(1, limiter.recentCount("b".repeat(64), now))
    }

    @Test fun rejectionWireNamesAreThePublishedTaxonomy() {
        assertEquals(
            listOf("accept-disabled", "unknown-signer", "bad-signature", "expired", "replay",
                "duplicate-pending", "self", "rate-limited", "unknown-protocol"),
            JoinGate.Reason.values().map { it.wire },
        )
    }
}
