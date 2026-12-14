package dev.phoneserver

import org.junit.Assert.*
import org.junit.Test

class AuditCoreTest {
    private fun log(vararg steps: Pair<String, String>): List<AuditCore.Entry> {
        var entries = emptyList<AuditCore.Entry>()
        var at = 1000L
        for ((action, target) in steps) {
            entries = entries + AuditCore.append(entries, at, "admin", action, target, "ok")
            at += 1L
        }
        return entries
    }

    @Test fun appendChainsFromGenesis() {
        val e = AuditCore.append(emptyList(), 42L, "admin", "login", "session", "ok")
        assertEquals(1L, e.id)
        assertEquals(AuditCore.GENESIS, e.prevHash)
        assertEquals(
            AuditCore.hashOf(AuditCore.GENESIS, 42L, "admin", "login", "session", "ok"),
            e.hash,
        )
    }

    @Test fun appendIncrementsIdAndChainsPrevHash() {
        val entries = log("login" to "session", "shell" to "bash", "write" to "/tmp/f")
        assertEquals(listOf(1L, 2L, 3L), entries.map { it.id })
        assertEquals(AuditCore.GENESIS, entries[0].prevHash)
        assertEquals(entries[0].hash, entries[1].prevHash)
        assertEquals(entries[1].hash, entries[2].prevHash)
        for (e in entries) {
            assertEquals(
                AuditCore.hashOf(e.prevHash, e.at, e.actor, e.action, e.target, e.detail),
                e.hash,
            )
        }
    }

    @Test fun hashOfIsDeterministicSha256Hex() {
        val h = AuditCore.hashOf("abc", 7L, "a", "b", "c", "d")
        assertEquals(h, AuditCore.hashOf("abc", 7L, "a", "b", "c", "d"))
        assertTrue(h.matches(Regex("[0-9a-f]{64}")))
        assertNotEquals(h, AuditCore.hashOf("abd", 7L, "a", "b", "c", "d"))
        assertNotEquals(h, AuditCore.hashOf("abc", 8L, "a", "b", "c", "d"))
    }

    @Test fun verifyPassesOnHonestLog() {
        assertTrue(AuditCore.verify(emptyList()))
        assertTrue(AuditCore.verify(log("login" to "s", "shell" to "sh", "write" to "/f")))
    }

    @Test fun verifyFailsOnTamperedMiddleEntry() {
        val entries = log("login" to "s", "shell" to "sh", "write" to "/f")
        val tampered = entries.toMutableList().also {
            it[1] = it[1].copy(action = "escalate")
        }
        assertFalse(AuditCore.verify(tampered))
    }

    @Test fun verifyFailsOnTamperedDetail() {
        val entries = log("login" to "s", "write" to "/f")
        val tampered = entries.toMutableList().also {
            it[1] = it[1].copy(detail = "forged")
        }
        assertFalse(AuditCore.verify(tampered))
    }

    @Test fun verifyFailsOnReorderedEntries() {
        val entries = log("login" to "s", "shell" to "sh", "write" to "/f")
        assertFalse(AuditCore.verify(listOf(entries[1], entries[0], entries[2])))
        assertFalse(AuditCore.verify(listOf(entries[0], entries[2], entries[1])))
    }

    @Test fun verifyFailsOnBadGenesis() {
        val entries = log("login" to "s")
        val badGenesis = entries.toMutableList().also {
            it[0] = it[0].copy(prevHash = "f".repeat(64), hash = AuditCore.hashOf("f".repeat(64), it[0].at, it[0].actor, it[0].action, it[0].target, it[0].detail))
        }
        assertFalse(AuditCore.verify(badGenesis))
    }

    @Test fun verifyFailsOnDroppedEntry() {
        val entries = log("login" to "s", "shell" to "sh", "write" to "/f")
        assertFalse(AuditCore.verify(entries.drop(1)))
    }

    @Test fun redactMasksSecrets() {
        assertEquals("token ***", AuditCore.redact("token ps_live_123abc"))
        assertEquals("key ${AuditCore.REDACTED}", AuditCore.redact("key hdm_xyz789"))
        assertEquals("auth Bearer ***", AuditCore.redact("auth Bearer eyJhbGciOiJIUzI1NiJ9.payload.sig"))
        assertEquals("nv key ***", AuditCore.redact("nv key nvapi-abcdef123456"))
        assertEquals("login password=*** ok", AuditCore.redact("login password=hunter2 ok"))
        assertEquals("""{"secret": "***", "a": 1}""", AuditCore.redact("""{"secret": "s3cr3t", "a": 1}"""))
    }

    @Test fun redactLeavesNormalText() {
        val plain = "shell opened for operator on /data/local/tmp"
        assertEquals(plain, AuditCore.redact(plain))
        assertEquals("", AuditCore.redact(""))
    }

    @Test fun jsonRoundTrip() {
        val entries = log("login" to "s", "shell" to "sh")
        for (e in entries) {
            val back = AuditCore.fromJson(AuditCore.toJson(e))
            assertEquals(e, back)
        }
        assertTrue(AuditCore.verify(entries.map { AuditCore.fromJson(AuditCore.toJson(it)) }))
    }
}
