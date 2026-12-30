/**
 * JVM unit tests for the File Transfer hub T3 API helpers (REQ-20261230-011):
 * settings merge, audit projection, bounded audit tail, user file persistence
 * and cert fingerprint. Zero Android imports; pure Kotlin/JDK + org.json.
 */
package dev.phoneserver

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class FileTransferCoreApiTest {

    private val base = FileTransferSettings()

    @Test fun settingsFromMergesPartialBody() {
        val body = JSONObject().put("ftpPort", 2122)
        val merged = FileTransferCore.settingsFrom(base, body)
        assertEquals(2122, merged.ftpPort)
        assertEquals(base.enabled, merged.enabled)
        assertEquals(base.bindHost, merged.bindHost)
        assertEquals(base.roots, merged.roots)
    }

    @Test fun settingsFromAcceptsRootsAsArrayOrString() {
        val arr = JSONObject().put("roots", JSONArray(listOf("home", " www ")))
        assertEquals(listOf("home", "www"), FileTransferCore.settingsFrom(base, arr).roots)
        val str = JSONObject().put("roots", "home,www,apps")
        assertEquals(listOf("home", "www", "apps"), FileTransferCore.settingsFrom(base, str).roots)
        // Wrong types keep the current roots.
        val bad = JSONObject().put("roots", 42)
        assertEquals(base.roots, FileTransferCore.settingsFrom(base, bad).roots)
    }

    @Test fun settingsFromWrongTypesKeepCurrentValues() {
        val body = JSONObject()
            .put("ftpPort", "not-a-number")
            .put("bindHost", 7)
            .put("enabled", "yes")
        val merged = FileTransferCore.settingsFrom(base, body)
        assertEquals(base.ftpPort, merged.ftpPort)
        assertEquals(base.bindHost, merged.bindHost)
        assertEquals(base.enabled, merged.enabled)
    }

    @Test fun auditEventsProjectsAllowedKeysOnly() {
        val text = """
            {"ts":"t1","event":"login","protocol":"sftp","user":"owner","password":"secret","path":"/home/a"}
            this is not json
            {"ts":"t3"}
            {"ts":"t2","event":"logout","protocol":"ftp","user":"x","action":"exit"}
        """.trimIndent()
        val events = FileTransferCore.auditEvents(text)
        assertEquals(2, events.length())
        val first = events.getJSONObject(0)
        assertEquals("t1", first.optString("ts"))
        assertEquals("login", first.optString("event"))
        assertEquals("/home/a", first.optString("path"))
        assertFalse(first.has("password"))
        val second = events.getJSONObject(1)
        assertEquals("logout", second.optString("event"))
        assertEquals("exit", second.optString("action"))
    }

    @Test fun auditEventsBoundedToLimit() {
        val lines = (1..10).joinToString("\n") { i -> """{"ts":"t$i","event":"e$i"}""" }
        val events = FileTransferCore.auditEvents(lines, limit = 3)
        assertEquals(3, events.length())
        assertEquals("e8", events.getJSONObject(0).optString("event"))
        assertEquals("e10", events.getJSONObject(2).optString("event"))
    }

    @Test fun cleanFieldStripsControlCharsAndBounds() {
        assertEquals("a b c ", FileTransferCore.cleanField("a\u0000b\u0001c\u007f", 10))
        assertEquals(5, FileTransferCore.cleanField("x".repeat(20), 5).length)
    }

    @Test fun readAuditTextReturnsWholeFileWhenSmall() {
        val f = File.createTempFile("ft-audit", ".jsonl")
        f.writeText("line1\nline2\n")
        try {
            assertEquals("line1\nline2\n", FileTransferCore.readAuditText(f))
        } finally {
            f.delete()
        }
    }

    @Test fun readAuditTextBoundedTailDropsPartialLine() {
        val f = File.createTempFile("ft-audit", ".jsonl")
        f.writeText("x\ny\nz\n")
        try {
            val tail = FileTransferCore.readAuditText(f, maxBytes = 4)
            assertFalse(tail.contains('x'))
            assertFalse(tail.contains('y'))
            assertTrue(tail.endsWith("z\n"))
        } finally {
            f.delete()
        }
    }

    @Test fun readUsersFileMissingFileMeansNoUsers() {
        val missing = File("/tmp/opencode/ft-users-missing-${System.nanoTime()}.json")
        assertTrue(FileTransferCore.readUsersFile(missing).isEmpty())
    }

    @Test fun writeUsersFileStoresVerifiersOnlyAndReadsBack() {
        val f = File.createTempFile("ft-users", ".json")
        val password = "Correct-Horse-Battery-42"
        val user = FileTransferCore.makeUser("owner", password, readOnly = false, createdAt = 1L)
        FileTransferCore.writeUsersFile(f, listOf(user))
        try {
            val text = f.readText()
            assertFalse(text.contains(password))
            val users = FileTransferCore.readUsersFile(f)
            assertEquals(1, users.size)
            assertEquals("owner", users[0].name)
            assertTrue(FileTransferCore.verifyPassword(users[0], password))
        } finally {
            f.delete()
        }
    }

    @Test fun certFingerprintOfPemAndNullForGarbage() {
        val pem = """
-----BEGIN CERTIFICATE-----
MIIDBTCCAe2gAwIBAgIUbC+szRx4d1adJIXmaiHNXtu1WmswDQYJKoZIhvcNAQEL
BQAwEjEQMA4GA1UEAwwHZnQtdGVzdDAeFw0yNjEyMzAxNTU5MDJaFw0zNjEyMjcx
NTU5MDJaMBIxEDAOBgNVBAMMB2Z0LXRlc3QwggEiMA0GCSqGSIb3DQEBAQUAA4IB
DwAwggEKAoIBAQDaqIXdRlFiYy0ooEUoMLEW0s5Y8GN4P73lba8Qqt1bY54ui1pI
FbZmc5FbwgDoWHz2SSQR45Xv1GeU13Bw0BRlq9Nkg/CutgWdjgGCkni2f0ieYwAZ
N7jvCHGG8n81qFTZ1ewFUriQ4k5qQDB8mUEoIhRYZL7ys+p4EgoSwO0Jhat23zgG
6KZAhHN3JDmiTP3W4WmYo41830c8LLU7U/c70V4zs1CbbFv7U1JfzV4LvaamYtAJ
pR1PqYq2YW2HHRAwNs+K3Rf1wSX0B7bHn7jKfvjLfuimhS2fxEKhAcRIw0TdTDN3
C5AobobIeptpqu6p+qMAJ+Xa33S410llJ1vdAgMBAAGjUzBRMB0GA1UdDgQWBBSt
nTR5Kfz+OOIlQxQOOQhKbWgHmjAfBgNVHSMEGDAWgBStnTR5Kfz+OOIlQxQOOQhK
bWgHmjAPBgNVHRMBAf8EBTADAQH/MA0GCSqGSIb3DQEBCwUAA4IBAQCabl16dMjj
jwtNWFRiKc7mEiml5ioVN52ZPiTBiN2AvPm9Fr/tH95KCdgEBLWalH3dmGUtXW7I
yY+VwGivnG9aGLbNmdorPRfb19LbBuH4F3Q/6ZWPsLx/sZLyzzi/7p+v8s3iAasW
3PPAeC8ftvFCNssstoyJLSanbvS1TZg1lR2w8IjQBpR6w7StPVZ1cBRq36PC17J3
Dz9UahMGijY0eCbOxvMKg/pOUNnQSi/ZLHXeXz4++EYkGOVvts+HxKjRyv7PNGMQ
lxy0sk5lo8XGQrl3FMn4qQnhXbzHl7mm79j0LuNYkFv/697Ku+wq9/gY8iCl+3ZZ
PSnpEXImPZgs
-----END CERTIFICATE-----
        """
        val fp = FileTransferCore.certFingerprint(pem)
        assertNotNull(fp)
        assertTrue(fp!!.contains(":"))
        assertNull(FileTransferCore.certFingerprint("not a pem"))
    }

    @Test fun endpointsJsonWrapsEndpoints() {
        val s = base.copy(enabled = true, ftpEnabled = true, ftpPort = 2121)
        val eps = FileTransferCore.endpoints(s, "192.168.1.20", null, 8022)
        val arr = FileTransferCore.endpointsJson(eps)
        assertEquals(eps.size, arr.length())
        val first = arr.getJSONObject(0)
        assertEquals("sftp", first.optString("protocol"))
        assertEquals("sftp://192.168.1.20:8022", first.optString("url"))
        assertTrue(first.optBoolean("tls"))
    }
}
