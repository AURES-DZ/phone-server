package dev.phoneserver

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/**
 * Off-phone checkpoint anchors: JSON round-trip, verification verdicts against a presented
 * log (OK_EXTENSION / ROLLBACK / TAMPERED / UNRELATED), inclusion hit/miss naming the
 * checkpoint, fail-closed malformed handling, and the pure store merge (dedupe by
 * root+entries, capped). Logs are built with the same AuditCore.append pattern as
 * AuditMerkleTest.
 */
class AuditAnchorTest {
    private fun log(vararg steps: Pair<String, String>): List<AuditCore.Entry> {
        var entries = emptyList<AuditCore.Entry>()
        var at = 1000L
        for ((action, target) in steps) {
            entries = entries + AuditCore.append(entries, at, "admin", action, target, "ok")
            at += 1L
        }
        return entries
    }

    private val five = log("login" to "s", "shell" to "sh", "write" to "/f", "read" to "/g", "exec" to "bash")
    private val other = log("boot" to "sys", "net" to "wan", "cron" to "job", "sync" to "files")

    private val key = ByteArray(32) { it.toByte() }
    private val wrongKey = ByteArray(32) { (it + 1).toByte() }

    private fun flipped(hex: String): String = (if (hex[0] == '0') '1' else '0') + hex.substring(1)

    @Test fun anchorJsonRoundTrip() {
        val signed = AuditCore.anchorOf(five.take(3), 4242L, key)
        assertEquals(five.take(3).size, signed.entries)
        assertEquals(AuditCore.merkleRoot(five.take(3)), signed.root)
        assertEquals(five[2].hash, signed.head)
        assertEquals(4242L, signed.at)
        assertTrue(signed.signed)
        assertEquals(signed, AuditCore.anchorFromJson(AuditCore.anchorToJson(signed)))
        assertEquals(signed, AuditCore.anchorFromJsonText(AuditCore.anchorToJson(signed).toString()))

        val unsigned = AuditCore.anchorOf(five.take(1), 7L)
        assertFalse(unsigned.signed)
        assertEquals(null, unsigned.signature)
        assertEquals("none", unsigned.signing)
        assertEquals(unsigned, AuditCore.anchorFromJson(AuditCore.anchorToJson(unsigned)))

        val list = listOf(signed, unsigned)
        assertEquals(list, AuditCore.anchorsFromJsonText(AuditCore.anchorsToJson(list).toString()))
    }

    @Test fun okExtensionViaConsistencyFold() {
        // Anchor taken halfway: the current log must fold it to the current root.
        val anchor = AuditCore.anchorOf(five.take(3), 3000L, key)
        val verdict = AuditCore.verifyAnchorAgainstLog(anchor, five, key)
        assertEquals(AuditCore.ANCHOR_OK_EXTENSION, verdict.code)
        assertTrue(verdict.ok)
        assertTrue(verdict.reason.contains("entries=3"))

        // Exact-size anchor (empty consistency proof) also extends trivially.
        val exact = AuditCore.anchorOf(five, 5000L, key)
        assertEquals(AuditCore.ANCHOR_OK_EXTENSION, AuditCore.verifyAnchorAgainstLog(exact, five, key).code)

        // Unsigned anchor verifies on root/head alone when no key is supplied.
        val unsigned = AuditCore.anchorOf(five.take(2), 2000L)
        assertEquals(AuditCore.ANCHOR_OK_EXTENSION, AuditCore.verifyAnchorAgainstLog(unsigned, five).code)

        // The empty-log checkpoint is a prefix of any log.
        val empty = AuditCore.anchorOf(emptyList(), 100L, key)
        assertEquals(AuditCore.ANCHOR_OK_EXTENSION, AuditCore.verifyAnchorAgainstLog(empty, five, key).code)
    }

    @Test fun rollbackWhenLogTruncatedBelowAnchor() {
        val anchor = AuditCore.anchorOf(five, 5000L, key)
        val verdict = AuditCore.verifyAnchorAgainstLog(anchor, five.take(3), key)
        assertEquals(AuditCore.ANCHOR_ROLLBACK, verdict.code)
        assertFalse(verdict.ok)
        assertTrue(verdict.reason.contains(AuditCore.ANCHOR_REASON_COUNT_AHEAD))
        assertTrue(verdict.reason.contains("entries=5"))
    }

    @Test fun tamperedRootAndHeadFailClosed() {
        val anchor = AuditCore.anchorOf(five.take(3), 3000L, key)

        // Flipped root char, key supplied: the signature no longer matches the root.
        val flippedRoot = anchor.copy(root = flipped(anchor.root))
        val withKey = AuditCore.verifyAnchorAgainstLog(flippedRoot, five, key)
        assertEquals(AuditCore.ANCHOR_TAMPERED, withKey.code)
        assertTrue(withKey.reason.contains(AuditCore.ANCHOR_REASON_BAD_SIGNATURE))

        // Same flipped root without a key: caught by the prefix-root comparison instead.
        val noKey = AuditCore.verifyAnchorAgainstLog(flippedRoot, five)
        assertEquals(AuditCore.ANCHOR_TAMPERED, noKey.code)
        assertTrue(noKey.reason.contains(AuditCore.ANCHOR_REASON_ROOT_MISMATCH))

        // Flipped head char: caught against the chain head at the anchor count.
        val flippedHead = anchor.copy(head = flipped(anchor.head))
        val headVerdict = AuditCore.verifyAnchorAgainstLog(flippedHead, five)
        assertEquals(AuditCore.ANCHOR_TAMPERED, headVerdict.code)
        assertTrue(headVerdict.reason.contains(AuditCore.ANCHOR_REASON_HEAD_MISMATCH))
    }

    @Test fun badSignatureFailsWithKeyOnly() {
        val anchor = AuditCore.anchorOf(five.take(3), 3000L, key)
        val forged = anchor.copy(signature = flipped(requireNotNull(anchor.signature)))
        val verdict = AuditCore.verifyAnchorAgainstLog(forged, five, key)
        assertEquals(AuditCore.ANCHOR_TAMPERED, verdict.code)
        assertTrue(verdict.reason.contains(AuditCore.ANCHOR_REASON_BAD_SIGNATURE))
        // The honest signature under the wrong device key is likewise rejected.
        assertEquals(AuditCore.ANCHOR_TAMPERED, AuditCore.verifyAnchorAgainstLog(anchor, five, wrongKey).code)
    }

    @Test fun inclusionHitAndMissNameTheCheckpoint() {
        val anchor = AuditCore.anchorOf(five, 5000L, key)
        val hit = AuditCore.verifyAnchorInclusion(anchor, five, 2)
        assertTrue(hit.hit)
        assertEquals(AuditCore.ANCHOR_INCLUSION_HIT, hit.code)
        assertTrue(hit.reason.contains("entries=5"))
        assertTrue(hit.reason.contains(anchor.head.take(8)))

        // Index beyond the anchor's size misses, naming the anchor it was judged against.
        val outside = AuditCore.verifyAnchorInclusion(AuditCore.anchorOf(five.take(3), 3000L, key), five, 4)
        assertFalse(outside.hit)
        assertEquals(AuditCore.ANCHOR_INCLUSION_MISS, outside.code)
        assertTrue(outside.reason.contains("entries=3"))
        assertTrue(outside.reason.contains(AuditCore.ANCHOR_REASON_INDEX_OUTSIDE_ANCHOR))

        // A tampered anchor root proves nothing, even for an honest entry.
        val forged = anchor.copy(root = flipped(anchor.root))
        val miss = AuditCore.verifyAnchorInclusion(forged, five, 1)
        assertFalse(miss.hit)
        assertEquals(AuditCore.ANCHOR_INCLUSION_MISS, miss.code)
        assertTrue(miss.reason.contains(anchor.head.take(8)))
    }

    @Test fun malformedInputsFailClosedWithoutThrowing() {
        val anchor = AuditCore.anchorOf(five.take(3), 3000L, key)

        val badRoot = AuditCore.verifyAnchorAgainstLog(anchor.copy(root = "zz"), five, key)
        assertEquals(AuditCore.ANCHOR_MALFORMED, badRoot.code)
        assertTrue(badRoot.reason.contains(AuditCore.ANCHOR_REASON_MALFORMED_ROOT))

        val badHead = AuditCore.verifyAnchorAgainstLog(anchor.copy(head = "zz"), five)
        assertEquals(AuditCore.ANCHOR_MALFORMED, badHead.code)
        assertTrue(badHead.reason.contains(AuditCore.ANCHOR_REASON_MALFORMED_HEAD))

        val badCount = AuditCore.verifyAnchorAgainstLog(anchor.copy(entries = -1), five)
        assertEquals(AuditCore.ANCHOR_MALFORMED, badCount.code)
        assertTrue(badCount.reason.contains(AuditCore.ANCHOR_REASON_MALFORMED_COUNT))

        val badSignature = AuditCore.verifyAnchorAgainstLog(anchor.copy(signature = "zz"), five, key)
        assertEquals(AuditCore.ANCHOR_TAMPERED, badSignature.code)

        val badInclusion = AuditCore.verifyAnchorInclusion(anchor.copy(root = "zz"), five, 1)
        assertFalse(badInclusion.hit)
        assertEquals(AuditCore.ANCHOR_INCLUSION_MISS, badInclusion.code)

        // Parsers return null / empty instead of throwing on garbage.
        assertEquals(null, AuditCore.anchorFromJson(null))
        assertEquals(null, AuditCore.anchorFromJsonText("{not json"))
        assertEquals(null, AuditCore.anchorFromJsonText(""))
        assertEquals(null, AuditCore.anchorFromJson(JSONObject().put("root", "zz")))
        assertEquals(emptyList<AuditCore.Anchor>(), AuditCore.anchorsFromJsonText("{bad"))
        assertEquals(emptyList<AuditCore.Anchor>(), AuditCore.anchorsFromJsonText(null))
    }

    @Test fun peerAnchorAgainstDifferentLogIsUnrelated() {
        // A peer phone's anchor describes its own log: incomparable here, never a rollback.
        val peerAnchor = AuditCore.anchorOf(five.take(3), 3000L, key, source = "kitchen-phone")
        val verdict = AuditCore.verifyAnchorAgainstLog(peerAnchor, other)
        assertEquals(AuditCore.ANCHOR_UNRELATED, verdict.code)
        assertFalse(verdict.ok)

        // Even a longer peer log against a shorter local log is UNRELATED, not ROLLBACK:
        // this phone's log is not the origin's, so its length says nothing about the origin.
        val longerPeer = AuditCore.anchorOf(five, 5000L, key, source = "kitchen-phone")
        assertEquals(AuditCore.ANCHOR_UNRELATED,
            AuditCore.verifyAnchorAgainstLog(longerPeer, other.take(2)).code)
    }

    @Test fun mergeDedupesByRootAndCountAndCaps() {
        val a1 = AuditCore.anchorOf(five.take(1), 1000L, key)
        val a2 = AuditCore.anchorOf(five.take(2), 2000L, key)
        val a2Again = a2.copy(at = 9999L)

        val merged = AuditCore.mergeAnchors(listOf(a1, a2), a2Again)
        assertEquals(2, merged.size)
        assertEquals(a1, merged[0])
        assertEquals(a2Again, merged[1])

        // Cap keeps the most recent anchors, dropping the oldest first.
        var stored = emptyList<AuditCore.Anchor>()
        for (n in 1..5) stored = AuditCore.mergeAnchors(stored, AuditCore.anchorOf(five.take(n), 1000L * n, key), cap = 3)
        assertEquals(3, stored.size)
        assertEquals(3, stored[0].entries)
        assertEquals(5, stored[2].entries)

        // A malformed incoming anchor changes nothing but the valid-shape filter.
        assertEquals(listOf(a1), AuditCore.mergeAnchors(listOf(a1, a1.copy(root = "zz")), a1.copy(root = "zz")))
    }
}
