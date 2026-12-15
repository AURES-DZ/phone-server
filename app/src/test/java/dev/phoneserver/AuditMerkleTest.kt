package dev.phoneserver

import org.junit.Assert.*
import org.junit.Test

/**
 * RFC 6962-style Merkle trees over the audit chain. Expected roots/leaves below were computed
 * independently from the documented scheme (leaf = SHA256(0x00 || sha256(canonical)), node =
 * SHA256(0x01 || left || right), split at the largest power of two below n) for this exact log.
 */
class AuditMerkleTest {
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

    // Pinned vectors for `five` (see class doc).
    private val leaf0 = "86d9dc989831156d98d97764d68591fca490afbe71afced23a29015db866103c"
    private val roots = listOf(
        leaf0,
        "5cb0c0044c8ae19b0a39ea9a2452c7cc736802cd673b689b863f8cd1e1810d69",
        "753c8262d8e0196785ad19be02bf2db91b03666b1185576df69251bea7829749",
        "156482c88106342e9600d567b1c742048b7a95d7f64723ad8daa8c3e848f07b7",
        "a754263f040d520fb9188c9728f90d623171fc53ed33025496bf9fdf688da8b3",
    )

    @Test fun emptyTreeRootsAtSha256OfEmpty() {
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
            AuditCore.merkleRoot(emptyList()))
    }

    @Test fun rootsForOneToFiveLeavesMatchVectors() {
        for (n in 1..5) {
            assertEquals("root of $n leaves", roots[n - 1], AuditCore.merkleRoot(five.take(n)))
        }
        assertEquals(leaf0, AuditCore.leafHash(five[0]))
        assertNotEquals(five[0].hash, AuditCore.leafHash(five[0]))
        assertEquals(roots[1], AuditCore.nodeHash(AuditCore.leafHash(five[0]), AuditCore.leafHash(five[1])))
    }

    @Test fun leafHashFallsBackForMalformedEntryHash() {
        val weird = five[0].copy(hash = "not-hex")
        val leaf = AuditCore.leafHash(weird)
        assertTrue(leaf.matches(Regex("[0-9a-f]{64}")))
        assertEquals(leaf, AuditCore.leafHash(weird)) // deterministic
        assertNotEquals(leaf, AuditCore.leafHash(five[0]))
        // The tree still builds (and differs from the honest root).
        assertNotEquals(roots[0], AuditCore.merkleRoot(listOf(weird)))
    }

    @Test fun inclusionProofVerifiesForEveryIndexUpToFive() {
        for (n in 1..5) {
            val entries = five.take(n)
            for (index in 0 until n) {
                assertTrue(
                    "n=$n index=$index",
                    AuditCore.verifyInclusion(
                        AuditCore.leafHash(entries[index]),
                        AuditCore.inclusionProof(entries, index),
                        roots[n - 1], index, n),
                )
            }
        }
        // Pinned shape: the last leaf of a 5-leaf tree proves against the 4-leaf root alone.
        assertEquals(listOf(roots[3]), AuditCore.inclusionProof(five, 4))
        assertTrue(AuditCore.inclusionProof(five.take(1), 0).isEmpty())
    }

    @Test fun inclusionDetectsTampering() {
        val proof = AuditCore.inclusionProof(five, 2)
        val leaf = AuditCore.leafHash(five[2])
        // Tampered leaf (edited entry content, hash recomputed over the forged detail:
        // leafHash reads entry.hash, so a bare copy(detail=) would keep the old hash).
        val src = five[2]
        val tampered = src.copy(detail = "forged",
            hash = AuditCore.hashOf(src.prevHash, src.at, src.actor, src.action, src.target, "forged"))
        val tamperedLeaf = AuditCore.leafHash(tampered)
        assertFalse(AuditCore.verifyInclusion(tamperedLeaf, proof, roots[4], 2, 5))
        // Tampered proof node.
        val badProof = proof.toMutableList().also {
            it[0] = (if (it[0][0] == '0') '1' else '0') + it[0].substring(1)
        }
        assertFalse(AuditCore.verifyInclusion(leaf, badProof, roots[4], 2, 5))
        // Wrong index, wrong total, wrong root, truncated and extended proofs.
        assertFalse(AuditCore.verifyInclusion(leaf, proof, roots[4], 3, 5))
        assertFalse(AuditCore.verifyInclusion(leaf, proof, roots[4], 2, 4))
        assertFalse(AuditCore.verifyInclusion(leaf, proof, roots[3], 2, 5))
        assertFalse(AuditCore.verifyInclusion(leaf, proof.drop(1), roots[4], 2, 5))
        assertFalse(AuditCore.verifyInclusion(leaf, proof + roots[0], roots[4], 2, 5))
        // Malformed inputs fail instead of throwing.
        assertFalse(AuditCore.verifyInclusion("zz", proof, roots[4], 2, 5))
        assertFalse(AuditCore.verifyInclusion(leaf, proof, "zz", 2, 5))
        assertFalse(AuditCore.verifyInclusion(leaf, proof, roots[4], 5, 5))
        assertFalse(AuditCore.verifyInclusion(leaf, proof, roots[4], 0, 0))
    }

    @Test fun inclusionProofRejectsOutOfRangeIndex() {
        try {
            AuditCore.inclusionProof(five, 5)
            fail("expected IllegalArgumentException")
        } catch (_: IllegalArgumentException) {
        }
        try {
            AuditCore.inclusionProof(emptyList(), 0)
            fail("expected IllegalArgumentException")
        } catch (_: IllegalArgumentException) {
        }
    }

    @Test fun consistencyProofVerifiesForAllSizePairsUpToFive() {
        for (second in 1..5) {
            for (first in 1..second) {
                val proof = AuditCore.consistencyProof(five, first, second)
                assertTrue(
                    "first=$first second=$second proof=$proof",
                    AuditCore.verifyConsistency(roots[first - 1], roots[second - 1], first, second, proof),
                )
            }
        }
    }

    @Test fun consistencyDetectsTamperingAndWrongRoots() {
        val proof = AuditCore.consistencyProof(five, 3, 5)
        assertTrue(proof.isNotEmpty())
        val badProof = proof.toMutableList().also {
            it[0] = (if (it[0][0] == '0') '1' else '0') + it[0].substring(1)
        }
        assertFalse(AuditCore.verifyConsistency(roots[2], roots[4], 3, 5, badProof))
        assertFalse(AuditCore.verifyConsistency(roots[1], roots[4], 3, 5, proof)) // wrong first root
        assertFalse(AuditCore.verifyConsistency(roots[2], roots[3], 3, 5, proof)) // wrong second root
        assertFalse(AuditCore.verifyConsistency(roots[2], roots[4], 3, 5, proof.drop(1)))
        assertFalse(AuditCore.verifyConsistency(roots[2], roots[4], 4, 5, proof)) // wrong first size
        // Equal sizes: only the empty proof with equal roots verifies.
        assertTrue(AuditCore.verifyConsistency(roots[2], roots[2], 3, 3, emptyList()))
        assertFalse(AuditCore.verifyConsistency(roots[2], roots[2], 3, 3, listOf(roots[2])))
        assertFalse(AuditCore.verifyConsistency(roots[2], roots[3], 3, 3, emptyList()))
        // Malformed inputs fail instead of throwing.
        assertFalse(AuditCore.verifyConsistency(roots[2], roots[4], 0, 5, proof))
        assertFalse(AuditCore.verifyConsistency("zz", roots[4], 3, 5, proof))
    }

    @Test fun consistencyProofRejectsBadSizes() {
        for ((first, second) in listOf(0 to 1, 3 to 2, 1 to 6)) {
            try {
                AuditCore.consistencyProof(five, first, second)
                fail("expected IllegalArgumentException for $first->$second")
            } catch (_: IllegalArgumentException) {
            }
        }
    }

    @Test fun hmacMatchesRfc4231Vector() {
        // RFC 4231 test case 2: key "Jefe", data "what do ya want for nothing?".
        assertEquals(
            "5bdcc146bf60754e6a042426089575c75a003f089d2739839dec58b964ec3843",
            AuditCore.hmacSha256Hex("Jefe".toByteArray(Charsets.UTF_8), "what do ya want for nothing?"))
    }

    @Test fun checkpointSignatureCommitsToRootCountHead() {
        val key = ByteArray(32) { it.toByte() }
        val root = roots[4]
        val head = five.last().hash
        assertEquals(
            AuditCore.hmacSha256Hex(key, "$root|5|$head"),
            AuditCore.checkpointSignature(key, root, 5, head))
        assertNotEquals(
            AuditCore.checkpointSignature(key, root, 4, head),
            AuditCore.checkpointSignature(key, root, 5, head))
    }
}
