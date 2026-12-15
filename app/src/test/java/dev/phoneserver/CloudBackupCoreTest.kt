package dev.phoneserver

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class CloudBackupCoreTest {
    private val now = 1_700_000_000_000L
    private val day = BackupScheduleCore.DAY_MS

    private fun sha(n: Int): String = "%064x".format(n)
    private fun remote(key: String, daysAgo: Long, complete: Boolean = true, size: Long = 1000L, hash: String = sha(key.hashCode() and 0xffff)) =
        CloudBackupCore.RemoteObject(key, size, hash, now - daysAgo * day, complete)
    private fun fresh(daysAgo: Long = 0, key: String = "backup-new.psbackup", complete: Boolean = true, hash: String = sha(4242)) =
        CloudBackupCore.NewBackup(key, 1000L, hash, now - daysAgo * day, complete)
    private fun aggressive() = CloudBackupCore.RetentionPolicy(0, 0, 0, 0)
    private fun ByteArray.hex(): String = joinToString("") { "%02x".format(it) }
    private fun salt16(): ByteArray = ByteArray(16) { it.toByte() }
    private fun nonce12(): ByteArray = ByteArray(12) { it.toByte() }

    // --- target model ----------------------------------------------------------------------

    @Test fun driveTargetMinimalIsValid() {
        val t = CloudBackupCore.Target("drive-main", CloudBackupCore.Kind.DRIVE, "Main Drive")
        assertTrue(CloudBackupCore.targetErrors(t).isEmpty())
        assertTrue(CloudBackupCore.isValidTarget(t))
    }

    @Test fun targetKindFieldRules() {
        val driveEp = CloudBackupCore.Target("d1", CloudBackupCore.Kind.DRIVE, endpoint = "https://example.com")
        assertTrue(CloudBackupCore.ERR_ENDPOINT_FORBIDDEN in CloudBackupCore.targetErrors(driveEp))
        val driveBucket = CloudBackupCore.Target("d1", CloudBackupCore.Kind.DRIVE, bucket = "backups")
        assertTrue(CloudBackupCore.ERR_BUCKET_FORBIDDEN in CloudBackupCore.targetErrors(driveBucket))
        val webdavNoEp = CloudBackupCore.Target("w1", CloudBackupCore.Kind.WEBDAV)
        assertEquals(listOf(CloudBackupCore.ERR_ENDPOINT_REQUIRED), CloudBackupCore.targetErrors(webdavNoEp))
        val webdavBucket = CloudBackupCore.Target("w1", CloudBackupCore.Kind.WEBDAV,
            endpoint = "https://dav.example.com", bucket = "backups")
        assertTrue(CloudBackupCore.ERR_BUCKET_FORBIDDEN in CloudBackupCore.targetErrors(webdavBucket))
        val s3NoBucket = CloudBackupCore.Target("s1", CloudBackupCore.Kind.S3)
        assertEquals(listOf(CloudBackupCore.ERR_BUCKET_REQUIRED), CloudBackupCore.targetErrors(s3NoBucket))
        // S3 with no endpoint is the provider default (AWS); MinIO always sets one.
        val s3Aws = CloudBackupCore.Target("s1", CloudBackupCore.Kind.S3, bucket = "my-backups")
        assertTrue(CloudBackupCore.targetErrors(s3Aws).isEmpty())
    }

    @Test fun endpointRequiresHttpsUnlessFlaggedLoopback() {
        fun webdav(ep: String, loopback: Boolean = false) =
            CloudBackupCore.Target("w1", CloudBackupCore.Kind.WEBDAV, endpoint = ep, allowInsecureLoopback = loopback)
        assertTrue(CloudBackupCore.targetErrors(webdav("https://dav.example.com/backups")).isEmpty())
        assertTrue(CloudBackupCore.ERR_ENDPOINT_SCHEME in CloudBackupCore.targetErrors(webdav("http://dav.example.com")))
        // Loopback http is still refused without the explicit flag.
        assertTrue(CloudBackupCore.ERR_ENDPOINT_SCHEME in CloudBackupCore.targetErrors(webdav("http://127.0.0.1:8080")))
        assertTrue(CloudBackupCore.targetErrors(webdav("http://127.0.0.1:8080", loopback = true)).isEmpty())
        assertTrue(CloudBackupCore.targetErrors(webdav("http://localhost:9000", loopback = true)).isEmpty())
        // The flag never legitimises a public http endpoint.
        assertTrue(CloudBackupCore.ERR_ENDPOINT_SCHEME in CloudBackupCore.targetErrors(webdav("http://dav.example.com", loopback = true)))
        // Credentials-in-URL and fragments are refused outright.
        assertTrue(CloudBackupCore.ERR_ENDPOINT_URL in CloudBackupCore.targetErrors(webdav("https://user:pass@dav.example.com")))
        assertTrue(CloudBackupCore.ERR_ENDPOINT_URL in CloudBackupCore.targetErrors(webdav("https://dav.example.com/#frag")))
        assertTrue(CloudBackupCore.ERR_ENDPOINT_URL in CloudBackupCore.targetErrors(webdav("not a url")))
        assertTrue(CloudBackupCore.ERR_ENDPOINT_SCHEME in CloudBackupCore.targetErrors(webdav("ftp://dav.example.com")))
    }

    @Test fun s3BucketNamingRules() {
        assertTrue(CloudBackupCore.isValidBucket("my-backups-1"))
        assertTrue(CloudBackupCore.isValidBucket("a.b.c"))
        assertFalse(CloudBackupCore.isValidBucket("ab"))
        assertFalse(CloudBackupCore.isValidBucket("MyBucket"))
        assertFalse(CloudBackupCore.isValidBucket("-leading"))
        assertFalse(CloudBackupCore.isValidBucket("trailing-"))
        assertFalse(CloudBackupCore.isValidBucket("a..b"))
        assertFalse(CloudBackupCore.isValidBucket("192.168.0.1"))
        assertFalse(CloudBackupCore.isValidBucket("with_underscore"))
        assertFalse(CloudBackupCore.isValidBucket("a".repeat(64)))
    }

    @Test fun targetIdCharsetAndPaths() {
        assertTrue(CloudBackupCore.isValidId("a"))
        assertTrue(CloudBackupCore.isValidId("drive-1_x"))
        assertFalse(CloudBackupCore.isValidId("Drive"))
        assertFalse(CloudBackupCore.isValidId("has space"))
        assertFalse(CloudBackupCore.isValidId("-leading"))
        assertFalse(CloudBackupCore.isValidId(""))
        assertFalse(CloudBackupCore.isValidId("a".repeat(49)))
        val badPrefix = CloudBackupCore.Target("s1", CloudBackupCore.Kind.S3, bucket = "bkt", prefix = "../escape")
        assertTrue(CloudBackupCore.ERR_PATH in CloudBackupCore.targetErrors(badPrefix))
        val backslash = CloudBackupCore.Target("s1", CloudBackupCore.Kind.S3, bucket = "bkt", prefix = "a\\b")
        assertTrue(CloudBackupCore.ERR_PATH in CloudBackupCore.targetErrors(backslash))
        val okPrefix = CloudBackupCore.Target("s1", CloudBackupCore.Kind.S3, bucket = "bkt", prefix = "phones/main")
        assertTrue(CloudBackupCore.targetErrors(okPrefix).isEmpty())
    }

    @Test fun targetJsonRoundTripAndTolerantParse() {
        val t = CloudBackupCore.Target("w1", CloudBackupCore.Kind.WEBDAV, "WebDAV",
            endpoint = "https://dav.example.com", prefix = "phones/main", allowInsecureLoopback = true)
        val back = CloudBackupCore.targetFromJson(CloudBackupCore.targetToJson(t))
        assertEquals(t, back)
        // Case-insensitive kind, absent optionals default blank.
        val lax = CloudBackupCore.targetFromJson(JSONObject("""{"id":"d9","kind":"drive"}"""))
        assertEquals(CloudBackupCore.Kind.DRIVE, lax?.kind)
        assertEquals("", lax?.endpoint)
        // Unknown kind / missing id fail closed to null.
        assertNull(CloudBackupCore.targetFromJson(JSONObject("""{"id":"x","kind":"dropbox"}""")))
        assertNull(CloudBackupCore.targetFromJson(JSONObject("""{"kind":"drive"}""")))
        assertNull(CloudBackupCore.targetFromJson(null))
        // Malformed array entries are skipped, never thrown on.
        val list = CloudBackupCore.targetsFromJsonText("""[{"id":"a1","kind":"s3","bucket":"bkt"},{"nope":1}]""")
        assertEquals(1, list.size)
        assertEquals("a1", list[0].id)
        assertTrue(CloudBackupCore.targetsFromJsonText("not json").isEmpty())
        assertTrue(CloudBackupCore.targetsFromJsonText(null).isEmpty())
    }

    @Test fun targetJsonNeverCarriesSecrets() {
        val incoming = JSONObject("""{"id":"d1","kind":"drive","label":"D","token":"ya29.secret","secret":"shh","password":"pw"}""")
        val parsed = CloudBackupCore.targetFromJson(incoming)
        assertNotNull(parsed)
        val out = CloudBackupCore.targetToJson(parsed!!)
        assertFalse(out.has("token"))
        assertFalse(out.has("secret"))
        assertFalse(out.has("password"))
        assertFalse(out.toString().contains("ya29.secret"))
        // The credential slot is named, never valued, in the pure model.
        assertEquals("cloudBackup.d1.credential", CloudBackupCore.credentialSecretName("d1"))
        val sanitized = CloudBackupCore.sanitizeLogLine("Bearer abcdef ps_ab12cd")
        assertFalse(sanitized.contains("abcdef"))
        assertFalse(sanitized.contains("ps_ab12cd"))
    }

    // --- manifest verification -------------------------------------------------------------

    @Test fun manifestVerdicts() {
        val expected = remote("backup-a.psbackup", 1)
        assertEquals(CloudBackupCore.ManifestVerdict.OK, CloudBackupCore.verifyEntry(expected, expected))
        assertEquals(CloudBackupCore.ManifestVerdict.MISSING_REMOTE, CloudBackupCore.verifyEntry(expected, null))
        // Incomplete beats size: a half-upload is not judgeable by size or hash.
        val half = expected.copy(complete = false, size = 12L)
        assertEquals(CloudBackupCore.ManifestVerdict.INCOMPLETE, CloudBackupCore.verifyEntry(expected, half))
        val expectedHalf = expected.copy(complete = false)
        assertEquals(CloudBackupCore.ManifestVerdict.INCOMPLETE, CloudBackupCore.verifyEntry(expectedHalf, expected))
        // Size mismatch is reported before hash mismatch when both are wrong.
        val wrongBoth = expected.copy(size = 999L, sha256 = sha(7))
        assertEquals(CloudBackupCore.ManifestVerdict.SIZE_MISMATCH, CloudBackupCore.verifyEntry(expected, wrongBoth))
        val wrongHash = expected.copy(sha256 = sha(7))
        assertEquals(CloudBackupCore.ManifestVerdict.HASH_MISMATCH, CloudBackupCore.verifyEntry(expected, wrongHash))
        // Digest comparison is case-insensitive.
        val upper = expected.copy(sha256 = expected.sha256.uppercase())
        assertEquals(CloudBackupCore.ManifestVerdict.OK, CloudBackupCore.verifyEntry(expected, upper))
        // Malformed stored digest is a hash mismatch, never an OK.
        val malformed = expected.copy(sha256 = "not-hex")
        assertEquals(CloudBackupCore.ManifestVerdict.HASH_MISMATCH, CloudBackupCore.verifyEntry(expected, malformed))
    }

    @Test fun verifyManifestPerEntryInOrder() {
        val a = remote("a.psbackup", 3)
        val b = remote("b.psbackup", 2)
        val c = remote("c.psbackup", 1)
        val verdicts = CloudBackupCore.verifyManifest(listOf(a, b, c), listOf(a.copy(size = 5L), c))
        assertEquals(3, verdicts.size)
        assertEquals(CloudBackupCore.ManifestVerdict.SIZE_MISMATCH, verdicts[0].verdict)
        assertEquals(CloudBackupCore.ManifestVerdict.MISSING_REMOTE, verdicts[1].verdict)
        assertEquals(CloudBackupCore.ManifestVerdict.OK, verdicts[2].verdict)
        assertEquals(listOf("a.psbackup", "b.psbackup", "c.psbackup"), verdicts.map { it.key })
    }

    // --- retention planner -------------------------------------------------------------------

    @Test fun retentionNeverDeletesLastGoodCopy() {
        // One good copy, aggressive keep-nothing policy, fresh backup incomplete:
        // the sole good copy survives, nothing is deleted, nothing uploads.
        val only = remote("only.psbackup", 5)
        val plan = CloudBackupCore.planRetention(listOf(only), fresh(complete = false), aggressive(), now)
        assertTrue(plan.uploads.isEmpty())
        assertTrue(plan.deletes.isEmpty())
        assertEquals(listOf(only.key), plan.protected.map { it.key })
        assertEquals(listOf("backup-new.psbackup"), plan.quarantined.map { it.key })
    }

    @Test fun retentionAggressivePolicyStillKeepsNewestGoodOnceFreshLands() {
        val old = remote("old.psbackup", 5)
        val plan = CloudBackupCore.planRetention(listOf(old), fresh(), aggressive(), now)
        assertEquals(listOf("backup-new.psbackup"), plan.uploads.map { it.key })
        assertEquals(listOf("backup-new.psbackup"), plan.protected.map { it.key })
        // The fresh copy is now the last good; the older one is prunable.
        assertEquals(listOf(old.key), plan.deletes.map { it.key })
    }

    @Test fun retentionEmptyRemoteUploadsAndProtectsFresh() {
        val plan = CloudBackupCore.planRetention(emptyList(), fresh(), aggressive(), now)
        assertEquals(1, plan.uploads.size)
        assertEquals(listOf("backup-new.psbackup"), plan.protected.map { it.key })
        assertTrue(plan.deletes.isEmpty())
        assertTrue(plan.quarantined.isEmpty())
    }

    @Test fun retentionIncompleteNewestDoesNotProtectAndGoodNewestIsKept() {
        val g1 = remote("g1.psbackup", 30)
        val g2 = remote("g2.psbackup", 20)
        val half = remote("half.psbackup", 0, complete = false)
        val plan = CloudBackupCore.planRetention(listOf(g1, g2, half), fresh(complete = false),
            CloudBackupCore.RetentionPolicy(keepLastNGood = 1, keepDailyDays = 0, keepWeeklyWeeks = 0, keepMonthlyMonths = 0), now)
        // Newest GOOD (g2) is the protected last copy; g1 prunes; the half upload is
        // quarantined — neither deleted nor allowed to extend protection to g1.
        assertEquals(listOf(g2.key), plan.protected.map { it.key })
        assertEquals(listOf(g1.key), plan.deletes.map { it.key })
        assertTrue("half.psbackup" in plan.quarantined.map { it.key })
    }

    @Test fun retentionCorruptObjectIsQuarantinedNotDeleted() {
        val good = remote("good.psbackup", 2)
        val corrupt = CloudBackupCore.RemoteObject("corrupt.psbackup", 1000L, "zz-not-hex", now, true)
        val plan = CloudBackupCore.planRetention(listOf(good, corrupt), fresh(complete = false), aggressive(), now)
        assertTrue(plan.deletes.isEmpty())
        assertEquals(listOf(good.key), plan.protected.map { it.key })
        assertTrue("corrupt.psbackup" in plan.quarantined.map { it.key })
    }

    @Test fun retentionKeepLastNGoodMatrix() {
        val existing = listOf(remote("d3.psbackup", 3), remote("d2.psbackup", 2), remote("d1.psbackup", 1))
        val plan = CloudBackupCore.planRetention(existing, fresh(),
            CloudBackupCore.RetentionPolicy(keepLastNGood = 2, keepDailyDays = 0, keepWeeklyWeeks = 0, keepMonthlyMonths = 0), now)
        assertEquals(listOf("backup-new.psbackup", "d1.psbackup"), plan.protected.map { it.key })
        // Deletes are oldest-first.
        assertEquals(listOf("d3.psbackup", "d2.psbackup"), plan.deletes.map { it.key })
    }

    @Test fun retentionGfsBands() {
        val existing = listOf(
            remote("d1.psbackup", 1), remote("d2.psbackup", 2), remote("d8.psbackup", 8),
            remote("d40.psbackup", 40), remote("d200.psbackup", 200),
        )
        val plan = CloudBackupCore.planRetention(existing, fresh(),
            CloudBackupCore.RetentionPolicy(keepLastNGood = 0, keepDailyDays = 7, keepWeeklyWeeks = 4, keepMonthlyMonths = 3), now)
        val kept = plan.protected.map { it.key }.toSet()
        assertTrue("backup-new.psbackup" in kept)
        assertTrue("d1.psbackup" in kept)
        assertTrue("d2.psbackup" in kept)
        assertTrue("d8.psbackup" in kept)
        assertTrue("d40.psbackup" in kept)
        assertEquals(listOf("d200.psbackup"), plan.deletes.map { it.key })
    }

    @Test fun retentionDuplicateFreshUploadsNothingAndBadFreshQuarantines() {
        val existingKey = remote("backup-new.psbackup", 1)
        val dup = CloudBackupCore.planRetention(listOf(existingKey), fresh(), aggressive(), now)
        assertTrue(dup.uploads.isEmpty())
        assertEquals(listOf("backup-new.psbackup"), dup.protected.map { it.key })

        val badFresh = fresh(hash = "nope")
        val bad = CloudBackupCore.planRetention(listOf(existingKey), badFresh, aggressive(), now)
        assertTrue(bad.uploads.isEmpty())
        assertEquals(listOf("backup-new.psbackup"), bad.protected.map { it.key })
        assertTrue(bad.quarantined.any { it.key == "backup-new.psbackup" && it.sha256 == "nope" })
    }

    @Test fun retentionNothingGoodDeletesNothing() {
        val half = remote("half.psbackup", 1, complete = false)
        val plan = CloudBackupCore.planRetention(listOf(half), fresh(complete = false), aggressive(), now)
        assertTrue(plan.uploads.isEmpty())
        assertTrue(plan.deletes.isEmpty())
        assertTrue(plan.protected.isEmpty())
        assertEquals(2, plan.quarantined.size)
    }

    // --- chunk plan + resume -----------------------------------------------------------------

    @Test fun chunkPlanShapes() {
        assertTrue(CloudBackupCore.chunkPlan(0L).isEmpty())
        assertEquals(listOf(CloudBackupCore.Chunk(0, 0L, 1)), CloudBackupCore.chunkPlan(1L))
        val oneFull = CloudBackupCore.chunkPlan(CloudBackupCore.CHUNK_SIZE.toLong())
        assertEquals(1, oneFull.size)
        assertEquals(CloudBackupCore.CHUNK_SIZE, oneFull[0].length)
        val plusOne = CloudBackupCore.chunkPlan(CloudBackupCore.CHUNK_SIZE + 1L)
        assertEquals(2, plusOne.size)
        assertEquals(1, plusOne[1].length)
        assertEquals(CloudBackupCore.CHUNK_SIZE.toLong(), plusOne[1].offset)
        val custom = CloudBackupCore.chunkPlan(10L, chunkSize = 4)
        assertEquals(listOf(0L, 4L, 8L), custom.map { it.offset })
        assertEquals(listOf(4, 4, 2), custom.map { it.length })
        assertEquals(8 * 1024 * 1024, CloudBackupCore.CHUNK_SIZE)
    }

    @Test(expected = IllegalArgumentException::class)
    fun chunkPlanRejectsNegativeSize() {
        CloudBackupCore.chunkPlan(-1L)
    }

    @Test(expected = IllegalArgumentException::class)
    fun chunkPlanRejectsZeroChunkSize() {
        CloudBackupCore.chunkPlan(10L, chunkSize = 0)
    }

    @Test fun resumeMergeUnionsAndRejectsConflictsClosed() {
        val base = CloudBackupCore.ResumeState("k.psbackup", 10L, chunkSize = 4, completedChunks = setOf(0))
        val incoming = CloudBackupCore.ResumeState("k.psbackup", 10L, chunkSize = 4, completedChunks = setOf(2))
        val merged = CloudBackupCore.mergeResume(base, incoming)
        assertTrue(merged.accepted)
        assertEquals(CloudBackupCore.MERGE_OK, merged.reason)
        assertEquals(setOf(0, 2), merged.state.completedChunks)

        val fresh = CloudBackupCore.mergeResume(null, incoming)
        assertTrue(fresh.accepted)
        assertEquals(setOf(2), fresh.state.completedChunks)

        val wrongKey = CloudBackupCore.mergeResume(base, incoming.copy(key = "other.psbackup"))
        assertFalse(wrongKey.accepted)
        assertEquals(CloudBackupCore.MERGE_KEY_MISMATCH, wrongKey.reason)
        assertEquals(base, wrongKey.state)

        val wrongSize = CloudBackupCore.mergeResume(base, incoming.copy(totalSize = 99L))
        assertFalse(wrongSize.accepted)
        assertEquals(CloudBackupCore.MERGE_SIZE_MISMATCH, wrongSize.reason)
        assertEquals(base, wrongSize.state)

        val wrongChunk = CloudBackupCore.mergeResume(base, incoming.copy(chunkSize = 5, completedChunks = setOf(1)))
        assertFalse(wrongChunk.accepted)
        assertEquals(CloudBackupCore.MERGE_CHUNK_SIZE_MISMATCH, wrongChunk.reason)
        assertEquals(base, wrongChunk.state)

        val outOfRange = CloudBackupCore.mergeResume(base, incoming.copy(completedChunks = setOf(3)))
        assertFalse(outOfRange.accepted)
        assertEquals(CloudBackupCore.MERGE_INDEX_OUT_OF_RANGE, outOfRange.reason)
        assertEquals(base, outOfRange.state)
    }

    @Test fun remainingChunksAndCompleteness() {
        val state = CloudBackupCore.ResumeState("k.psbackup", 10L, chunkSize = 4, completedChunks = setOf(0, 2))
        assertEquals(listOf(1), CloudBackupCore.remainingChunks(10L, state)?.map { it.index })
        assertFalse(CloudBackupCore.resumeComplete(10L, state))
        val done = state.copy(completedChunks = setOf(0, 1, 2))
        assertTrue(CloudBackupCore.resumeComplete(10L, done))
        // Mismatched or out-of-range state refuses to guess: null, restart the upload.
        assertNull(CloudBackupCore.remainingChunks(11L, state))
        assertNull(CloudBackupCore.remainingChunks(10L, state.copy(completedChunks = setOf(7))))
        assertNull(CloudBackupCore.remainingChunks(10L, state.copy(chunkSize = 0)))
        // Zero-byte object: matching empty state is complete.
        assertTrue(CloudBackupCore.resumeComplete(0L, CloudBackupCore.ResumeState("k", 0L)))
    }

    @Test fun resumeJsonRoundTripAndValidation() {
        val s = CloudBackupCore.ResumeState("k.psbackup", 10L, chunkSize = 4, completedChunks = setOf(2, 0))
        val back = CloudBackupCore.resumeFromJson(CloudBackupCore.resumeToJson(s))
        assertEquals(s, back)
        assertNull(CloudBackupCore.resumeFromJson(JSONObject("""{"key":"k","totalSize":10,"chunkSize":4,"completedChunks":[9]}""")))
        assertNull(CloudBackupCore.resumeFromJson(JSONObject("""{"totalSize":10}""")))
        assertNull(CloudBackupCore.resumeFromJson(null))
    }

    // --- sealing: KDF + AES-GCM ----------------------------------------------------------------
    // Vectors below were produced by an independent Python prototype (hashlib.pbkdf2_hmac +
    // cryptography AESGCM) run for this wave; see the wave report for provenance. PBKDF2
    // password/salt vectors are the standard published PBKDF2-HMAC-SHA256 test values.

    @Test fun kdfStandardVectors() {
        val salt = "salt".toByteArray(Charsets.US_ASCII)
        assertEquals("120fb6cffcf8b32c43e7225256c4f837a86548c92ccc35480805987cb70be17b",
            CloudBackupCore.deriveKey("password", salt, iterations = 1).hex())
        assertEquals("ae4d0c95af6b46d32d0adff928f06dd02a303f8ef3c251dfd6e2d85a95474c43",
            CloudBackupCore.deriveKey("password", salt, iterations = 2).hex())
        assertEquals("c5e478d59288c841aa530db6845c4c8d962893a001ce4e11a4963873aa98134a",
            CloudBackupCore.deriveKey("password", salt, iterations = 4096).hex())
    }

    @Test fun kdfProductionParamsPinnedByPythonPrototype() {
        // salt = bytes 00..0f, 600_000 iterations (KDF_ITERATIONS), passphrase ASCII.
        assertEquals(600_000, CloudBackupCore.KDF_ITERATIONS)
        assertEquals(16, CloudBackupCore.SALT_LENGTH)
        assertEquals(32, CloudBackupCore.KEY_LENGTH)
        assertEquals("ef177144eec9420cbc1093d2a8b344a92bc506d0d4ec9c028dd19f8324d8c1e6",
            CloudBackupCore.deriveKey("correct horse battery staple", salt16()).hex())
    }

    @Test fun gcmVectorMatchesPythonPrototype() {
        val header = CloudBackupCore.SealHeader(
            headerVersion = 1, keyVersion = 3, kdfIterations = 4096,
            kdfSaltB64 = "AAECAwQFBgcICQoLDA0ODw==", nonceB64 = "AAECAwQFBgcICQoL",
        )
        val key = CloudBackupCore.deriveKey("password", salt16(), iterations = 4096)
        assertEquals("91700e3c494e10071700866601efd486e43765fa8b42b9a129203386a5ca509b", key.hex())
        assertEquals(
            "ps-cloud-backup/v1|target=drive-main|key=backup-2026-001.psbackup|kv=3|iter=4096|salt=AAECAwQFBgcICQoLDA0ODw==|nonce=AAECAwQFBgcICQoL",
            String(CloudBackupCore.associatedData("drive-main", "backup-2026-001.psbackup", header), Charsets.UTF_8),
        )
        val ct = CloudBackupCore.sealWithKey(key, header, "drive-main", "backup-2026-001.psbackup",
            "hello cloud backup".toByteArray(Charsets.UTF_8))
        assertEquals("c7ea9f38409978bd3c2e4dce3a5662d06f62a485310f70b541a2a0a2f0cabc6ab400", ct.hex())
        val empty = CloudBackupCore.sealWithKey(key, header, "drive-main", "backup-2026-001.psbackup", ByteArray(0))
        assertEquals("fae0e886d7566a48f02e9a855a92bd7f", empty.hex())
        // And the vector opens back.
        assertEquals("hello cloud backup",
            String(CloudBackupCore.openWithKey(key, header, "drive-main", "backup-2026-001.psbackup", ct)!!, Charsets.UTF_8))
    }

    @Test fun sealRoundTripWithPassphrase() {
        val plain = "sealed backup bytes".toByteArray(Charsets.UTF_8)
        val sealed = CloudBackupCore.sealWithPassphrase("pw-test", "drive-main", "backup-1.psbackup", plain,
            keyVersion = 7, kdfIterations = 1000, salt = salt16(), nonce = nonce12())
        assertEquals(7, sealed.header.keyVersion)
        assertEquals(1000, sealed.header.kdfIterations)
        assertEquals("AAECAwQFBgcICQoLDA0ODw==", sealed.header.kdfSaltB64)
        assertEquals("AAECAwQFBgcICQoL", sealed.header.nonceB64)
        val opened = CloudBackupCore.openWithPassphrase("pw-test", "drive-main", "backup-1.psbackup", sealed)
        assertArrayEquals(plain, opened)
    }

    @Test fun sealFailuresAreClosed() {
        val plain = "sealed backup bytes".toByteArray(Charsets.UTF_8)
        val sealed = CloudBackupCore.sealWithPassphrase("pw-test", "drive-main", "backup-1.psbackup", plain,
            keyVersion = 7, kdfIterations = 1000, salt = salt16(), nonce = nonce12())
        // Wrong passphrase.
        assertNull(CloudBackupCore.openWithPassphrase("pw-wrong", "drive-main", "backup-1.psbackup", sealed))
        // Tampered ciphertext (flip one bit) and truncated ciphertext.
        val tampered = sealed.copy(ciphertext = sealed.ciphertext.copyOf().also { it[0] = (it[0].toInt() xor 1).toByte() })
        assertNull(CloudBackupCore.openWithPassphrase("pw-test", "drive-main", "backup-1.psbackup", tampered))
        assertNull(CloudBackupCore.openWithPassphrase("pw-test", "drive-main", "backup-1.psbackup",
            sealed.copy(ciphertext = sealed.ciphertext.copyOf(8))))
        // Transplant: another target, another backup key, another key version, another nonce.
        assertNull(CloudBackupCore.openWithPassphrase("pw-test", "webdav-other", "backup-1.psbackup", sealed))
        assertNull(CloudBackupCore.openWithPassphrase("pw-test", "drive-main", "backup-2.psbackup", sealed))
        val kv = sealed.copy(header = sealed.header.copy(keyVersion = 8))
        assertNull(CloudBackupCore.openWithPassphrase("pw-test", "drive-main", "backup-1.psbackup", kv))
        val otherNonce = sealed.copy(header = sealed.header.copy(
            nonceB64 = java.util.Base64.getEncoder().encodeToString(ByteArray(12) { (it + 1).toByte() })))
        assertNull(CloudBackupCore.openWithPassphrase("pw-test", "drive-main", "backup-1.psbackup", otherNonce))
        // Tampered iteration count changes both AAD and derived key.
        val otherIter = sealed.copy(header = sealed.header.copy(kdfIterations = 1001))
        assertNull(CloudBackupCore.openWithPassphrase("pw-test", "drive-main", "backup-1.psbackup", otherIter))
    }

    @Test fun sealHeaderJsonRoundTripAndRejection() {
        val header = CloudBackupCore.SealHeader(1, 3, 4096, "AAECAwQFBgcICQoLDA0ODw==", "AAECAwQFBgcICQoL")
        assertEquals(header, CloudBackupCore.sealHeaderFromJson(CloudBackupCore.sealHeaderToJson(header)))
        assertEquals(header, CloudBackupCore.sealHeaderFromJsonText(CloudBackupCore.sealHeaderToJson(header).toString()))
        // Wrong salt/nonce lengths, absurd iterations, unsupported version: all null.
        assertNull(CloudBackupCore.sealHeaderFromJsonText("""{"headerVersion":1,"keyVersion":1,"kdfIterations":10,"kdfSaltB64":"c2FsdA==","nonceB64":"AAECAwQFBgcICQoL"}"""))
        assertNull(CloudBackupCore.sealHeaderFromJsonText("""{"headerVersion":1,"keyVersion":1,"kdfIterations":10,"kdfSaltB64":"AAECAwQFBgcICQoLDA0ODw==","nonceB64":"AAEC"}"""))
        assertNull(CloudBackupCore.sealHeaderFromJsonText("""{"headerVersion":1,"keyVersion":1,"kdfIterations":0,"kdfSaltB64":"AAECAwQFBgcICQoLDA0ODw==","nonceB64":"AAECAwQFBgcICQoL"}"""))
        assertNull(CloudBackupCore.sealHeaderFromJsonText("""{"headerVersion":1,"keyVersion":1,"kdfIterations":99999999,"kdfSaltB64":"AAECAwQFBgcICQoLDA0ODw==","nonceB64":"AAECAwQFBgcICQoL"}"""))
        assertNull(CloudBackupCore.sealHeaderFromJsonText("""{"headerVersion":2,"keyVersion":1,"kdfSaltB64":"AAECAwQFBgcICQoLDA0ODw==","nonceB64":"AAECAwQFBgcICQoL"}"""))
        assertNull(CloudBackupCore.sealHeaderFromJsonText("""{"headerVersion":1,"kdfSaltB64":"!!!not-base64!!!","nonceB64":"AAECAwQFBgcICQoL"}"""))
        assertNull(CloudBackupCore.sealHeaderFromJsonText(null))
        assertNull(CloudBackupCore.sealHeaderFromJsonText(""))
    }

    @Test(expected = IllegalArgumentException::class)
    fun sealWithKeyRejectsBadKeySize() {
        val header = CloudBackupCore.SealHeader(1, 1, 1000, "AAECAwQFBgcICQoLDA0ODw==", "AAECAwQFBgcICQoL")
        CloudBackupCore.sealWithKey(ByteArray(10), header, "t", "k", ByteArray(0))
    }

    @Test fun sha256HexKnownValue() {
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            CloudBackupCore.sha256Hex("abc".toByteArray(Charsets.US_ASCII)))
    }

    // --- health ------------------------------------------------------------------------------

    @Test fun healthTable() {
        assertEquals(CloudBackupCore.Health.UNKNOWN, CloudBackupCore.healthOf(null).health)
        assertEquals("NEVER_ATTEMPTED", CloudBackupCore.healthOf(null).reason)
        assertNull(CloudBackupCore.healthOf(null).errorKind)

        assertEquals(CloudBackupCore.Health.HEALTHY,
            CloudBackupCore.healthOf(CloudBackupCore.Attempt(true, CloudBackupCore.ErrorKind.UNKNOWN, now)).health)

        val auth = CloudBackupCore.healthOf(CloudBackupCore.Attempt(false, CloudBackupCore.ErrorKind.AUTH_EXPIRED, now, 2))
        assertEquals(CloudBackupCore.Health.DEGRADED, auth.health)
        assertEquals("AUTH_EXPIRED", auth.reason)
        assertEquals(CloudBackupCore.ErrorKind.AUTH_EXPIRED, auth.errorKind)

        val quota = CloudBackupCore.healthOf(CloudBackupCore.Attempt(false, CloudBackupCore.ErrorKind.QUOTA, now))
        assertEquals(CloudBackupCore.Health.DEGRADED, quota.health)
        assertEquals("QUOTA", quota.reason)

        val checksum = CloudBackupCore.healthOf(CloudBackupCore.Attempt(false, CloudBackupCore.ErrorKind.CHECKSUM_MISMATCH, now))
        assertEquals(CloudBackupCore.Health.DEGRADED, checksum.health)
        assertEquals("CHECKSUM_MISMATCH", checksum.reason)

        val unreachable = CloudBackupCore.healthOf(CloudBackupCore.Attempt(false, CloudBackupCore.ErrorKind.UNREACHABLE, now))
        assertEquals(CloudBackupCore.Health.UNREACHABLE, unreachable.health)
        assertEquals("UNREACHABLE", unreachable.reason)
        assertEquals(CloudBackupCore.ErrorKind.UNREACHABLE, unreachable.errorKind)

        val unknown = CloudBackupCore.healthOf(CloudBackupCore.Attempt(false, CloudBackupCore.ErrorKind.UNKNOWN, now))
        assertEquals(CloudBackupCore.Health.DEGRADED, unknown.health)
        assertEquals("UNKNOWN_ERROR", unknown.reason)
    }

    @Test fun errorKindWordsAndAttemptJson() {
        assertEquals(CloudBackupCore.ErrorKind.AUTH_EXPIRED, CloudBackupCore.errorKindOf("auth-expired"))
        assertEquals(CloudBackupCore.ErrorKind.UNREACHABLE, CloudBackupCore.errorKindOf("timeout"))
        assertEquals(CloudBackupCore.ErrorKind.QUOTA, CloudBackupCore.errorKindOf("QUOTA"))
        assertEquals(CloudBackupCore.ErrorKind.CHECKSUM_MISMATCH, CloudBackupCore.errorKindOf("hash_mismatch"))
        assertEquals(CloudBackupCore.ErrorKind.UNKNOWN, CloudBackupCore.errorKindOf("something-else"))
        assertEquals(CloudBackupCore.ErrorKind.UNKNOWN, CloudBackupCore.errorKindOf(null))
        val a = CloudBackupCore.Attempt(false, CloudBackupCore.ErrorKind.QUOTA, now, 3)
        assertEquals(a, CloudBackupCore.attemptFromJson(CloudBackupCore.attemptToJson(a)))
    }
}
