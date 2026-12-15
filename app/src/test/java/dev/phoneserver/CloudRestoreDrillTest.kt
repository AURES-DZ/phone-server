package dev.phoneserver

import org.junit.Assert.*
import org.junit.Test

class CloudRestoreDrillTest {
    private val now = 1_700_000_000_000L
    private val day = 86_400_000L
    private val pass = "pw-test"
    // finishScheduledBackup dest naming: backup-<ts>.psbackup -> .sealed object key.
    private val source = "backup-1700000000000.psbackup"
    private val freshKey = "backup-1700000000000.psbackup.sealed"
    private val plain = "plain backup bytes".toByteArray(Charsets.UTF_8)

    private fun salt16(): ByteArray = ByteArray(16) { it.toByte() }
    private fun nonce12(): ByteArray = ByteArray(12) { it.toByte() }
    private fun sha(n: Int): String = "%064x".format(n)

    private fun validTarget() = CloudBackupCore.Target(
        "w1", CloudBackupCore.Kind.WEBDAV,
        endpoint = "https://dav.example.com/dav", prefix = "phones/main",
    )

    /**
     * In-memory transport with corruption hooks, mirroring the fake in
     * WebDavCloudClientTest (same sidecar-joined listing) so drill results read
     * against the same listing semantics. Hooks fire on PUT, as storage-layer
     * bit-rot / truncation / drops would present to a later GET.
     */
    private class FakeTransport : WebDavTransport {
        val storage = mutableMapOf<String, ByteArray>()
        val ops = mutableListOf<String>()
        var failPutKey: String? = null
        var flipContainerByteOnPut = false
        var truncateContainerOnPut = false
        var dropContainerOnPut = false
        var dropSidecarOnPut = false
        var tamperSidecarShaOnPut = false

        override fun ensureCollection() {
            ops += "ensure"
        }

        override fun listRemoteObjects(): List<CloudBackupCore.RemoteObject> {
            ops += "list"
            val out = mutableListOf<CloudBackupCore.RemoteObject>()
            for (key in storage.keys.filter { it.endsWith(".sealed") }.sorted()) {
                val bytes = storage.getValue(key)
                val meta = storage[WebDavCloudClient.metaKey(key)]?.let {
                    WebDavCloudClient.metaFromJsonText(String(it, Charsets.UTF_8))
                }
                out += when {
                    meta == null || meta.key != key ->
                        CloudBackupCore.RemoteObject(key, bytes.size.toLong(), "", 0L, false)
                    meta.size != bytes.size.toLong() ->
                        CloudBackupCore.RemoteObject(key, bytes.size.toLong(), meta.sha256, meta.createdAt, false)
                    else -> CloudBackupCore.RemoteObject(
                        key, meta.size, meta.sha256, meta.createdAt, meta.complete,
                    )
                }
            }
            return out
        }

        override fun putObject(key: String, bytes: ByteArray) {
            ops += "put:$key"
            if (key == failPutKey) throw WebDavException(CloudBackupCore.ErrorKind.UNREACHABLE, "put boom")
            if (dropContainerOnPut && key.endsWith(".sealed")) return
            if (dropSidecarOnPut && key.endsWith(".meta.json")) return
            var stored = bytes
            if (flipContainerByteOnPut && key.endsWith(".sealed") && stored.isNotEmpty()) {
                // Bit-rot in the ciphertext tail: same size, same header line, wrong bytes.
                stored = stored.copyOf().also {
                    it[it.lastIndex] = (it[it.lastIndex].toInt() xor 1).toByte()
                }
            }
            if (truncateContainerOnPut && key.endsWith(".sealed")) {
                stored = stored.copyOf((stored.size - 1).coerceAtLeast(0))
            }
            if (tamperSidecarShaOnPut && key.endsWith(".meta.json")) {
                // Flip one hex digit of the sidecar SHA-256: JSON stays valid, hash lies.
                val marker = "\"sha256\":\""
                var text = String(stored, Charsets.UTF_8)
                val at = text.indexOf(marker)
                if (at >= 0) {
                    val pos = at + marker.length
                    val repl = if (text[pos] == '0') '1' else '0'
                    text = text.substring(0, pos) + repl + text.substring(pos + 1)
                    stored = text.toByteArray(Charsets.UTF_8)
                }
            }
            storage[key] = stored
        }

        override fun getObject(key: String, capBytes: Long): ByteArray? {
            ops += "get:$key"
            val bytes = storage[key] ?: return null
            if (bytes.size > capBytes) {
                throw WebDavException(CloudBackupCore.ErrorKind.UNKNOWN, "too large")
            }
            return bytes.copyOf()
        }

        override fun deleteObject(key: String): Boolean {
            ops += "delete:$key"
            return storage.remove(key) != null
        }
    }

    private fun runDrill(
        fake: FakeTransport,
        openPassphrase: String = pass,
        sourceName: String = source,
        expectedPlainSha256: String = CloudBackupCore.sha256Hex(plain),
    ): CloudRestoreDrill.Report = CloudRestoreDrill.run(
        transport = fake,
        target = validTarget(),
        sourceName = sourceName,
        plain = plain,
        passphrase = pass.toCharArray(),
        expectedPlainSha256 = expectedPlainSha256,
        openPassphrase = openPassphrase.toCharArray(),
        now = now,
        kdfIterations = 1000,
        salt = salt16(),
        nonce = nonce12(),
    )

    // --- the drill itself ----------------------------------------------------------------------

    @Test fun drillPassRoundTrip() {
        val fake = FakeTransport()

        val report = runDrill(fake)

        assertEquals(CloudRestoreDrill.Verdict.PASS, report.verdict)
        assertEquals("OK", report.reason)
        assertEquals(
            listOf(
                "validate-inputs", "ensure-collection", "seal", "store-container", "store-sidecar",
                "fetch-container", "fetch-sidecar", "verify-container", "open", "verify-plain",
            ),
            report.steps.map { it.name },
        )
        assertTrue(report.steps.all { it.ok })
        assertTrue(report.steps.all { it.detailCode == "OK" })
        assertEquals(freshKey, report.key)
        assertEquals(fake.storage.getValue(freshKey).size.toLong(), report.containerSize)
        assertEquals(CloudBackupCore.sha256Hex(fake.storage.getValue(freshKey)), report.containerSha256)
        assertEquals(CloudBackupCore.sha256Hex(plain), report.plainSha256)
        assertEquals(now, report.createdAt)
        // Stored exactly like the client: container PUT, sidecar PUT, then the fetches.
        val putContainer = fake.ops.indexOf("put:$freshKey")
        val putSidecar = fake.ops.indexOf("put:$freshKey.meta.json")
        val getContainer = fake.ops.indexOf("get:$freshKey")
        val getSidecar = fake.ops.indexOf("get:$freshKey.meta.json")
        assertTrue(putContainer >= 0 && putSidecar > putContainer)
        assertTrue(getContainer > putSidecar && getSidecar > getContainer)
        // The PASS report is the newest-good manifest entry retention would see.
        assertEquals(
            CloudBackupCore.RemoteObject(freshKey, report.containerSize, report.containerSha256, now, true),
            report.remoteObject(),
        )
    }

    @Test fun drillCorruptCiphertextFailsClosed() {
        val fake = FakeTransport()
        fake.flipContainerByteOnPut = true

        val report = runDrill(fake)

        assertEquals(CloudRestoreDrill.Verdict.FAIL, report.verdict)
        assertEquals("CONTAINER_HASH_MISMATCH", report.reason)
        assertEquals(false, report.step("verify-container")?.ok)
        assertEquals("CONTAINER_HASH_MISMATCH", report.step("verify-container")?.detailCode)
        // Never reaches open: no partial plaintext is ever produced on this path.
        assertNull(report.step("open"))
        assertNull(report.step("verify-plain"))
        assertNull(report.remoteObject())
    }

    @Test fun drillWrongPassphraseFails() {
        val fake = FakeTransport()

        val report = runDrill(fake, openPassphrase = "pw-wrong")

        assertEquals(CloudRestoreDrill.Verdict.FAIL, report.verdict)
        assertEquals("OPEN_FAILED", report.reason)
        // Container and sidecar verified clean; only the passphrase/AAD input was wrong.
        assertEquals(true, report.step("verify-container")?.ok)
        assertEquals(false, report.step("open")?.ok)
        assertNull(report.step("verify-plain"))
        assertNull(report.remoteObject())
    }

    @Test fun drillTruncatedFails() {
        val fake = FakeTransport()
        fake.truncateContainerOnPut = true

        val report = runDrill(fake)

        assertEquals(CloudRestoreDrill.Verdict.FAIL, report.verdict)
        assertEquals("TRUNCATED", report.reason)
        assertEquals(false, report.step("fetch-container")?.ok)
        assertNull(report.step("fetch-sidecar"))
        assertNull(report.step("verify-plain"))
    }

    @Test fun drillSidecarTamperFails() {
        val fake = FakeTransport()
        fake.tamperSidecarShaOnPut = true

        val report = runDrill(fake)

        assertEquals(CloudRestoreDrill.Verdict.FAIL, report.verdict)
        // Container bytes are intact (hash matches the seal), the sidecar hash lies.
        assertEquals("SIDECAR_HASH_MISMATCH", report.reason)
        assertEquals(true, report.step("fetch-container")?.ok)
        assertEquals(true, report.step("fetch-sidecar")?.ok)
        assertEquals(false, report.step("verify-container")?.ok)
        assertNull(report.step("open"))
    }

    @Test fun drillMissingObjectFails() {
        val fake = FakeTransport()
        fake.dropContainerOnPut = true

        val report = runDrill(fake)

        assertEquals(CloudRestoreDrill.Verdict.FAIL, report.verdict)
        assertEquals("MISSING_OBJECT", report.reason)
        assertEquals(false, report.step("fetch-container")?.ok)
        assertNull(report.step("verify-plain"))
    }

    @Test fun drillSidecarMissingFails() {
        val fake = FakeTransport()
        fake.dropSidecarOnPut = true

        val report = runDrill(fake)

        assertEquals(CloudRestoreDrill.Verdict.FAIL, report.verdict)
        assertEquals("SIDECAR_MISSING", report.reason)
        assertEquals(true, report.step("fetch-container")?.ok)
        assertEquals(false, report.step("fetch-sidecar")?.ok)
        assertNull(report.step("verify-container"))
    }

    @Test fun drillWrongExpectedPlainHashFailsAtVerifyPlain() {
        val fake = FakeTransport()

        val report = runDrill(fake, expectedPlainSha256 = sha(7))

        // Open succeeds (passphrase right) but the opened bytes are not the expected
        // generation: the drill still fails closed, at the last step.
        assertEquals(CloudRestoreDrill.Verdict.FAIL, report.verdict)
        assertEquals("PLAIN_HASH_MISMATCH", report.reason)
        assertEquals(true, report.step("open")?.ok)
        assertEquals(false, report.step("verify-plain")?.ok)
    }

    @Test fun drillStoreFailureStopsBeforeSidecar() {
        val fake = FakeTransport()
        fake.failPutKey = freshKey

        val report = runDrill(fake)

        assertEquals(CloudRestoreDrill.Verdict.FAIL, report.verdict)
        assertEquals("STORE_FAILED", report.reason)
        assertEquals(false, report.step("store-container")?.ok)
        assertNull(report.step("store-sidecar"))
        assertTrue(fake.storage.isEmpty())
    }

    @Test fun drillInvalidSourceNameTouchesNothing() {
        val fake = FakeTransport()

        val report = runDrill(fake, sourceName = "../evil.psbackup")

        assertEquals(CloudRestoreDrill.Verdict.FAIL, report.verdict)
        assertEquals("INVALID_INPUT", report.reason)
        assertEquals(1, report.steps.size)
        assertEquals(false, report.step("validate-inputs")?.ok)
        assertNull(report.key)
        assertTrue(fake.ops.isEmpty())
        assertTrue(fake.storage.isEmpty())
    }

    // --- retention interplay ---------------------------------------------------------------------

    @Test fun drillRetentionProtectsDrilledCopy() {
        val fake = FakeTransport()
        val report = runDrill(fake)
        assertEquals(CloudRestoreDrill.Verdict.PASS, report.verdict)

        // The drilled object as the destination listing sees it: complete, sidecar-joined.
        val listed = fake.listRemoteObjects().firstOrNull { it.key == report.key }
        assertNotNull(listed)
        assertEquals(true, listed?.complete)
        assertEquals(report.containerSha256, listed?.sha256)
        assertEquals(report.remoteObject(), listed)

        val older = CloudBackupCore.RemoteObject(
            "backup-old.psbackup.sealed", 1000L, sha(1), now - 10 * day, true,
        )
        // A later incomplete fresh backup must not extend or replace protection:
        // the drilled copy is the newest GOOD copy and stays untouchable.
        val incompleteFresh = CloudBackupCore.NewBackup(
            "backup-newer.psbackup.sealed", 1000L, sha(2), now, complete = false,
        )
        val plan = CloudBackupCore.planRetention(
            existing = listOf(older, listed!!),
            fresh = incompleteFresh,
            policy = CloudBackupCore.RetentionPolicy(0, 0, 0, 0),
            now = now,
        )

        assertTrue(report.key in plan.protected.map { it.key })
        assertEquals(listOf(report.key), plan.protected.map { it.key })
        assertEquals(listOf(older.key), plan.deletes.map { it.key })
        assertTrue(report.key !in plan.deletes.map { it.key })
        assertTrue(incompleteFresh.key in plan.quarantined.map { it.key })
    }

    // --- WebDavCloudClient format fidelity (client is Android-free; no HTTP is touched) -----------

    @Test fun drillStoredBytesAreClientContainerFormat() {
        val fake = FakeTransport()
        val report = runDrill(fake)
        assertEquals(CloudRestoreDrill.Verdict.PASS, report.verdict)

        // Key naming is the client's sourceKey of the scheduled-backup dest name.
        assertEquals(freshKey, WebDavCloudClient.sourceKey(source))
        assertEquals(WebDavCloudClient.metaKey(freshKey), "$freshKey.meta.json")

        // The stored container parses and opens through the client's own seams.
        val sealed = WebDavCloudClient.parseContainer(fake.storage.getValue(freshKey))
        assertNotNull(sealed)
        val opened = CloudBackupCore.openWithPassphrase(pass, "w1", freshKey, sealed!!)
        assertArrayEquals(plain, opened)

        // The stored sidecar is the client's manifest for exactly those bytes.
        val meta = WebDavCloudClient.metaFromJsonBytes(
            fake.storage.getValue(WebDavCloudClient.metaKey(freshKey)),
        )
        assertNotNull(meta)
        assertEquals(freshKey, meta?.key)
        assertEquals(report.containerSize, meta?.size)
        assertEquals(report.containerSha256, meta?.sha256)
        assertEquals(CloudBackupCore.sha256Hex(plain), meta?.plainSha256)
        assertEquals(now, meta?.createdAt)
        assertEquals(true, meta?.complete)
        assertEquals(sealed.header, meta?.header)

        // The real client class also constructs on a plain JVM (no Android imports);
        // construction touches no network — the drill above ran against the fake.
        val client = WebDavCloudClient(
            validTarget(),
            """{"username":"alice","password":"s3cret","keyVersion":2}""",
            pass.toCharArray(),
        )
        assertEquals("w1", client.target.id)
        assertEquals(2, client.keyVersion)
    }
}
