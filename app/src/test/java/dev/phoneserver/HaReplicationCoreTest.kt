package dev.phoneserver

import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class HaReplicationCoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private lateinit var root: File
    private lateinit var chunkDir: File
    private lateinit var store: HaReplicationCore.ChunkStore

    @Before fun setUp() {
        root = tmp.newFolder("app-data")
        chunkDir = tmp.newFolder("chunks")
        store = HaReplicationCore.ChunkStore(chunkDir)
    }

    @After fun tearDown() {
        chunkDir.deleteRecursively()
        root.deleteRecursively()
    }

    private fun write(path: String, text: String): File =
        File(root, path).apply { parentFile?.mkdirs(); writeText(text) }

    // ===== chunk store ======================================================================

    @Test fun chunksRoundTripAndDeduplicate() {
        val a = "hello ".repeat(20).toByteArray()
        val h1 = store.put(a)
        val h2 = store.put(a)
        assertEquals(h1, h2)
        assertTrue(store.has(h1))
        assertTrue(a.contentEquals(store.read(h1)))
        // 11 bytes repeated 20 times is one 64 KiB chunk, so one blob on disk.
        assertEquals(1, chunkDir.listFiles()!!.count { it.isFile && HaReplicationCore.isHash(it.name) })
    }

    @Test fun aTamperedChunkIsNotReturnedOrOverwritten() {
        val data = "important".toByteArray()
        val hash = store.put(data)
        val file = store.file(hash)
        val original = file.readBytes()
        file.writeBytes(original.copyOf().also { it[it.size - 1] = (it.last() + 1).toByte() })
        assertNull(store.read(hash))
        assertFalse(store.verify(hash))
        // put() keeps the existing blob; the caller can delete and retry explicitly.
        assertEquals(hash, store.put(data))
        assertNull(store.read(hash))
        store.delete(hash)
        assertEquals(hash, store.put(data))
        assertTrue(data.contentEquals(store.read(hash)))
    }

    @Test fun storeRejectsBadHashesAndCleansOnlyUnreferencedBlobs() {
        val kept = store.put("keep".toByteArray())
        val unused = store.put("unused".toByteArray())
        assertFalse(store.has("../escape"))
        assertNull(store.read("../../etc/passwd"))
        assertEquals(1, store.gc(setOf(kept)))
        assertTrue(store.has(kept))
        assertFalse(store.has(unused))
        assertEquals(4L, store.bytes())
        assertFalse(store.delete("not-a-hash"))
    }

    @Test fun aesGcmEncryptsAtRestAndRejectsTheWrongKey() {
        val cipher = HaReplicationCore.AesGcm(ByteArray(32) { it.toByte() })
        val encrypted = HaReplicationCore.ChunkStore(chunkDir, cipher)
        val data = "secret database page".toByteArray()
        val hash = encrypted.put(data)
        assertFalse(chunkDir.listFiles()!!.first { it.name == hash }.readBytes().contentEquals(data))
        assertTrue(data.contentEquals(encrypted.read(hash)))
        // A different key must not decrypt the blob.
        val other = HaReplicationCore.ChunkStore(chunkDir, HaReplicationCore.AesGcm(ByteArray(32) { (it + 1).toByte() }))
        assertNull(other.read(hash))
    }

    @Test fun aesGcmRejectsShortOrFlippedBlobs() {
        val cipher = HaReplicationCore.AesGcm(ByteArray(16) { 7 })
        val blob = cipher.encrypt("abc".toByteArray())
        val flipped = blob.copyOf().also { it[it.size - 1] = (it.last() + 1).toByte() }
        var failed = 0
        for (bad in listOf(byteArrayOf(), blob.copyOf(5), flipped)) {
            try { cipher.decrypt(bad) } catch (_: Exception) { failed++ }
        }
        assertEquals(3, failed)
    }

    @Test fun splitHandlesEmptyExactAndRemainder() {
        assertEquals(0, HaReplicationCore.split(ByteArray(0), 4).size)
        assertEquals(listOf(4, 4), HaReplicationCore.split(ByteArray(8), 4).map { it.size })
        assertEquals(listOf(4, 4, 1), HaReplicationCore.split(ByteArray(9), 4).map { it.size })
        // A zero/negative chunk size must not loop forever.
        assertEquals(1, HaReplicationCore.split(ByteArray(1), 0).size)
    }

    // ===== manifests ========================================================================

    @Test fun buildManifestCoversNestedFilesAndEmptyFiles() {
        write("db/data.sqlite", "0123456789")
        write("config/settings.yml", "port: 8080\n")
        write("empty", "")
        val manifest = HaReplicationCore.buildManifest(root, "app", term = 4, store = store,
            chunkSize = 4, snapshotId = "s1", created = 99)
        assertEquals("app", manifest.appId)
        assertEquals(4L, manifest.term)
        assertEquals("s1", manifest.snapshotId)
        assertEquals(3, manifest.files.size)
        assertEquals(0, manifest.files["empty"]!!.chunks.size)
        assertEquals(3, manifest.files["db/data.sqlite"]!!.chunks.size)
        assertEquals(21L, manifest.totalSize)
        assertTrue(manifest.files.keys.all { '\\' !in it })
    }

    @Test fun manifestJsonRoundTripsAndToleratesLegacyShapes() {
        write("a.txt", "hello world")
        val manifest = HaReplicationCore.buildManifest(root, "app", 2, store, chunkSize = 5, created = 123)
        val back = HaReplicationCore.parseManifest(HaReplicationCore.manifestToJson(manifest).toString())
        assertEquals(manifest.files, back!!.files)
        assertEquals(manifest.totalSize, back.totalSize)
        assertEquals(manifest.chunkCount, back.chunkCount)

        // v2: no term/snapshotId, `sha256` alias, files as an array.
        val legacy = JSONObject()
            .put("version", 2).put("appId", "old")
            .put("files", JSONArray().put(JSONObject()
                .put("path", "x/y.txt").put("size", 3).put("mtime", 5)
                .put("sha256", "a".repeat(64))
                .put("chunks", JSONArray().put(JSONObject()
                    .put("hash", "a".repeat(64)).put("size", 3).put("offset", 0)))))
        val old = HaReplicationCore.parseManifest(legacy)
        assertEquals("old", old!!.appId)
        assertEquals(2, old.version)
        assertEquals(0L, old.term)
        assertEquals("a".repeat(64), old.files["x/y.txt"]!!.hash)
        assertEquals(1, old.chunkCount)
    }

    @Test fun manifestParsingRejectsUnsafeOrMalformedEntries() {
        assertNull(HaReplicationCore.parseManifest("{not json"))
        assertNull(HaReplicationCore.parseManifest("{}")) // no app id
        assertNull(HaReplicationCore.parseManifest(null as String?))
        val json = JSONObject().put("appId", "app").put("files", JSONObject()
            .put("../escape", JSONObject().put("path", "../escape").put("hash", "b".repeat(64)))
            .put("ok", JSONObject().put("path", "ok").put("hash", "NOT-A-HASH"))
            .put("deleted", JSONObject().put("path", "gone").put("hash", HaReplicationCore.DELETED)))
        val parsed = HaReplicationCore.parseManifest(json)!!
        assertNull(parsed.files["../escape"])
        assertNull(parsed.files["ok"])
        assertEquals(HaReplicationCore.DELETED, parsed.files["gone"]!!.hash)
    }

    @Test fun relativePathsAndNormalisationRefuseEscapes() {
        assertEquals("a/b.txt", HaReplicationCore.normalizePath("./a/b.txt"))
        assertEquals("a/b.txt", HaReplicationCore.normalizePath("a\\b.txt"))
        assertNull(HaReplicationCore.normalizePath("../a"))
        assertNull(HaReplicationCore.normalizePath("a/../../b"))
        assertNull(HaReplicationCore.normalizePath("/abs"))
        assertNull(HaReplicationCore.normalizePath("C:/win"))
        assertNull(HaReplicationCore.normalizePath(""))
        assertNull(HaReplicationCore.normalizePath("a\u0000b"))
        assertNull(HaReplicationCore.resolve(root, "../x"))
        assertNotNull(HaReplicationCore.resolve(root, "ok.txt"))
    }

    // ===== delta and apply ==================================================================

    private fun manifestOf(vararg pairs: Pair<String, String>): HaReplicationCore.Manifest {
        val files = pairs.associate { (path, text) ->
            val entry = HaReplicationCore.FileEntry(path, text.length.toLong(), 0, 420,
                emptyList(), HaReplicationCore.sha256(text.toByteArray()))
            path to entry
        }
        return HaReplicationCore.Manifest(appId = "app", files = files,
            totalSize = files.values.sumOf { it.size }, chunkCount = 0)
    }

    @Test fun diffFindsAddedChangedAndDeleted() {
        val old = manifestOf("keep" to "a", "change" to "b", "gone" to "c")
        val now = manifestOf("keep" to "a", "change" to "B", "new" to "d")
        val delta = HaReplicationCore.diff(old, now)
        assertEquals(listOf("new"), delta.added)
        assertEquals(listOf("change"), delta.changed)
        assertEquals(listOf("gone"), delta.deleted)
        assertFalse(delta.empty)
        val only = HaReplicationCore.deltaManifest("app", 9, now, delta)
        assertEquals(setOf("change", "new", "gone"), only.files.keys)
        assertEquals(HaReplicationCore.DELETED, only.files["gone"]!!.hash)
        assertEquals(9L, only.term)
        assertTrue(HaReplicationCore.diff(now, now).empty)
    }

    @Test fun planSendsOnlyMissingChunksThenApplyRestoresTheTree() {
        write("db/data.sqlite", "0123456789")
        write("config.yml", "port: 1\n")
        val remote = HaReplicationCore.buildManifest(root, "app", 3, store, chunkSize = 4)
        val followerDir = tmp.newFolder("follower-chunks")
        val followerStore = HaReplicationCore.ChunkStore(followerDir)
        val plan = HaReplicationCore.plan(null, remote, followerStore)
        assertEquals(remote.chunkCount, plan.chunks.size)
        assertEquals(remote.totalSize, plan.bytes)

        for (hash in plan.chunks) followerStore.put(store.read(hash)!!)
        val complete = HaReplicationCore.plan(null, remote, followerStore)
        assertTrue(complete.chunks.isEmpty())
        assertEquals(0L, complete.bytes)

        val target = tmp.newFolder("follower-data")
        val applied = HaReplicationCore.apply(target, null, remote, followerStore)
        assertTrue(applied.ok)
        assertEquals(2, applied.files)
        assertEquals("0123456789", File(target, "db/data.sqlite").readText())
        assertEquals("port: 1\n", File(target, "config.yml").readText())
    }

    @Test fun applyDeletesRemovedFilesAndRetriesFailingOnes() {
        write("a.txt", "new")
        val remote = HaReplicationCore.buildManifest(root, "app", 1, store)
        val target = tmp.newFolder("target")
        File(target, "old.txt").writeText("old")
        File(target, "a.txt").writeText("old")
        val local = HaReplicationCore.Manifest(appId = "app", files = mapOf(
            "old.txt" to HaReplicationCore.FileEntry("old.txt", 3, 0, 420, emptyList(), "c".repeat(64)),
            "a.txt" to HaReplicationCore.FileEntry("a.txt", 3, 0, 420, emptyList(), "d".repeat(64)),
        ))
        val ok = HaReplicationCore.apply(target, local, remote, store)
        assertTrue(ok.ok)
        assertFalse(File(target, "old.txt").exists())
        assertEquals("new", File(target, "a.txt").readText())

        val emptyStore = HaReplicationCore.ChunkStore(tmp.newFolder("empty-store"))
        val failed = HaReplicationCore.apply(target, null, remote, emptyStore)
        assertFalse(failed.ok)
        assertTrue(failed.errors.any { it.startsWith("missing chunk") })
    }

    @Test fun applyRefusesAPathTraversalInAManifest() {
        val entry = HaReplicationCore.FileEntry("../escape.txt", 3, 0, 420, emptyList(), "e".repeat(64))
        val remote = HaReplicationCore.Manifest(appId = "app", files = mapOf(entry.path to entry))
        val applied = HaReplicationCore.apply(root, null, remote, store)
        assertFalse(applied.ok)
        assertTrue(applied.errors.first().contains("unsafe path"))
    }

    // ===== resumable snapshots ==============================================================

    @Test fun aKilledSnapshotResumesAndADuplicateChunkIsNotWrittenTwice() {
        write("big.bin", "0123456789abcdef")
        val manifest = HaReplicationCore.buildManifest(root, "app", 0, store, chunkSize = 4, snapshotId = "snap")
        val part = File(tmp.newFolder("snapshots"), "app_1.snapshot.part")
        val prepared = HaReplicationCore.prepareSnapshot(part, manifest)
        assertEquals("snap", prepared.manifest!!.snapshotId)
        assertEquals(0, prepared.chunks.size)
        val refs = manifest.files.values.flatMap { it.chunks }
        assertEquals(4, refs.size)

        // Simulate a kill after two chunks.
        for (i in 0 until 2) {
            val ref = refs[i]
            assertTrue(HaReplicationCore.appendSnapshotChunk(part, ref.hash, store.file(ref.hash).readBytes()))
        }
        assertEquals(2, HaReplicationCore.snapshotState(part).chunks.size)

        // A torn third line is discarded by prepare, and the file is truncated back.
        part.appendText("{\"kind\":\"chunk\",\"hash\":\"")
        val resumed = HaReplicationCore.prepareSnapshot(part, manifest)
        assertEquals(2, resumed.chunks.size)

        for (ref in refs) {
            if (ref.hash in resumed.chunks) continue
            assertTrue(HaReplicationCore.appendSnapshotChunk(part, ref.hash, store.file(ref.hash).readBytes()))
        }
        val target = File(part.parentFile, "app_1.snapshot")
        assertTrue(HaReplicationCore.completeSnapshot(part, target))
        assertFalse(part.exists())
        val read = HaReplicationCore.readSnapshot(target, store.cipher)!!
        assertEquals(manifest.files, read.manifest.files)
        assertEquals(refs.map { it.hash }.toSet(), read.chunks.keys)
        assertTrue(read.errors.isEmpty())
    }

    @Test fun snapshotReaderReportsTamperedChunksAndIgnoresGarbage() {
        write("a.txt", "abc")
        val manifest = HaReplicationCore.buildManifest(root, "app", 0, store, chunkSize = 2)
        val part = File(tmp.newFolder("snap2"), "app_2.snapshot.part")
        HaReplicationCore.prepareSnapshot(part, manifest)
        for (ref in manifest.files.values.flatMap { it.chunks }) {
            HaReplicationCore.appendSnapshotChunk(part, ref.hash, store.file(ref.hash).readBytes())
        }
        part.appendText("not-json\n")
        val target = File(part.parentFile, "app_2.snapshot")
        HaReplicationCore.completeSnapshot(part, target)
        val read = HaReplicationCore.readSnapshot(target, store.cipher)!!
        assertEquals(1, read.manifest.files.size)
        assertEquals(2, read.chunks.size)
        assertTrue(read.errors.isEmpty())
        // A tampered blob is reported instead of being returned as data.
        val text = target.readText().replace("\"data\":\"", "\"data\":\"A")
        target.writeText(text)
        val bad = HaReplicationCore.readSnapshot(target, store.cipher)!!
        assertTrue(bad.errors.isNotEmpty())
    }

    @Test fun snapshotStateOfAMissingOrEmptyFileIsEmpty() {
        val missing = File(tmp.root, "nope.snapshot.part")
        val state = HaReplicationCore.snapshotState(missing)
        assertNull(state.manifest)
        assertTrue(state.chunks.isEmpty())
        assertEquals(0, state.validBytes)
        assertNull(HaReplicationCore.readSnapshot(missing))
    }

    // ===== retention and pinning ============================================================

    @Test fun retentionKeepsTheNewestAndNeverDeletesAPin() {
        val dir = tmp.newFolder("retention")
        val files = (1..5).map { day ->
            File(dir, "app_${day * 1000}.snapshot").apply { writeText("x") }
        }
        // Oldest two are beyond keep=3; the older of those is pinned, so only one goes.
        val pins = setOf(HaReplicationCore.pinKey("app", "1000"))
        val deleted = HaReplicationCore.retentionToDelete(files, 3, pins)
        assertEquals(listOf("app_2000.snapshot"), deleted.map { it.name })
        assertTrue(HaReplicationCore.isPinned(pins, "app", "1000"))
        assertFalse(HaReplicationCore.isPinned(pins, "other", "1000"))
        // A legacy bare pin still works.
        assertTrue(HaReplicationCore.isPinned(setOf("3000"), "app", "3000"))
    }

    @Test fun retentionBoundariesAndMalformedNames() {
        val dir = tmp.newFolder("retention2")
        val good = (1..3).map { File(dir, "app_${it}000.snapshot").apply { writeText("x") } }
        val malformed = listOf(
            File(dir, "backup.tar"), File(dir, "app_.snapshot"), File(dir, "_100.snapshot"),
            File(dir, "app_notanumber.snapshot"),
        ).onEach { it.writeText("x") }
        // keep=0 is normalised to the safe default of 3: all three good snapshots stay.
        assertTrue(HaReplicationCore.retentionToDelete(good + malformed, 0, emptySet()).isEmpty())
        assertEquals(2, HaReplicationCore.retentionToDelete(good, 1, emptySet()).size)
        assertTrue(malformed.none { it in HaReplicationCore.retentionToDelete(good + malformed, 1, emptySet()) })
        // Legacy gzip names are still classified.
        val legacy = File(dir, "app_9000.snapshot.gz").apply { writeText("x") }
        assertEquals("9000", HaReplicationCore.snapshotRef(legacy)!!.snapshotId)
    }

    @Test fun settingsClampUnsafeValues() {
        assertEquals(15, HaReplicationCore.intervalMinutes(null))
        assertEquals(15, HaReplicationCore.intervalMinutes(0))
        assertEquals(5, HaReplicationCore.intervalMinutes(1))
        assertEquals(60, HaReplicationCore.intervalMinutes(60))
        assertEquals(3, HaReplicationCore.retentionCount(null))
        assertEquals(3, HaReplicationCore.retentionCount(0))
        assertEquals(100, HaReplicationCore.retentionCount(1_000))
        assertEquals(30, HaReplicationCore.ttlSeconds(0))
        assertEquals(300, HaReplicationCore.ttlSeconds(9999))
    }

    // ===== schedule =========================================================================

    private fun sync(
        now: Long = 1_000_000,
        last: Long = 0,
        charging: Boolean = false,
        percent: Int = 80,
        saver: Boolean = false,
        allow: Boolean = false,
        force: Boolean = false,
        interval: Int = 15,
    ) = HaReplicationCore.shouldSync(HaReplicationCore.SyncInput(
        now, last, interval, charging, percent, saver, "balanced", allow, force))

    @Test fun forcedAndChargingSyncsAlwaysRun() {
        assertTrue(sync(charging = true, force = true, saver = true, last = 1_000_000, interval = 60).sync)
        assertTrue(sync(charging = true, saver = true).sync)
        assertEquals("sync requested", sync(force = true, percent = 1).reason)
    }

    @Test fun idleSyncStaysOffOnBatteryByDefault() {
        val blocked = sync(last = 0, percent = 90)
        assertFalse(blocked.sync)
        assertTrue(blocked.reason.contains("on battery"))
        assertFalse(sync(last = 0, percent = 90, saver = true).sync)
        assertTrue(sync(last = 0, percent = 90, saver = true).reason.contains("saver"))
    }

    @Test fun batteryPermissionStillNeedsTheMinimumCharge() {
        assertFalse(sync(last = 0, percent = 19, allow = true).sync)
        assertTrue(sync(last = 0, percent = 20, allow = true).sync)
        assertFalse(sync(last = 0, percent = -1, allow = true).sync)
        assertTrue(sync(last = 0, percent = -1, allow = true).reason.contains("unknown"))
    }

    @Test fun theIntervalIsAFloorAndANotYetDueSyncWaits() {
        val now = 10_000_000L
        val notDue = sync(now = now, last = now - 60_000, charging = true, interval = 5)
        // Charging wins even when the interval has not elapsed.
        assertTrue(notDue.sync)
        val waiting = sync(now = now, last = now - 60_000, percent = 80, allow = true, interval = 60)
        assertFalse(waiting.sync)
        assertTrue(waiting.reason.startsWith("next sync in"))
        val due = sync(now = now, last = now - 60 * 60_000, percent = 80, allow = true, interval = 60)
        assertTrue(due.sync)
    }

    // ===== hooks ============================================================================

    @Test fun hooksAreReadFromHaOrTopLevelAndBlankValuesIgnored() {
        val catalog = JSONArray()
            .put(JSONObject().put("id", "db").put("ha", JSONObject()
                .put("quiesce", "sqlite3 .backup").put("resume", " start ").put("verify", "")))
            .put(JSONObject().put("id", "legacy").put("quiesce", "pg_dump"))
        val db = HaReplicationCore.hooks(catalog, "db")
        assertEquals("sqlite3 .backup", db.quiesce)
        assertEquals("start", db.resume)
        assertNull(db.verify)
        assertEquals("pg_dump", HaReplicationCore.hooks(catalog, "legacy").quiesce)
        assertNull(HaReplicationCore.hooks(catalog, "missing").quiesce)
        assertNull(HaReplicationCore.hooks(null, "db").quiesce)
        assertNull(HaReplicationCore.hooks(JSONArray().put(JSONObject().put("id", "x")
            .put("ha", JSONObject().put("verify", 5))), "x").verify)
    }
}