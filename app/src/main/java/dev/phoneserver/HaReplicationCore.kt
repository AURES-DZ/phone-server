package dev.phoneserver

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Pure half of the HA replication engine: a content-addressed chunk store, per-app manifests,
 * resumable snapshots, delta transfer plans, retention/pinning and the battery-aware schedule.
 *
 * Only `java.*`, `javax.crypto` and `org.json` are used, so every rule here runs on the JVM test
 * suite. The Android side ([HaReplication]) only supplies the Keystore key, the app data root and
 * the cluster transport. Nothing in this file contacts the network.
 *
 * Store layout (under one root):
 *   chunks/<sha256>                    AES-GCM blobs, nonce+tag included
 *   manifests/<app>.json               last applied manifest
 *   snapshots/<app>_<millis>.snapshot  newline-delimited JSON, resumable via `.part`
 */
object HaReplicationCore {
    /** 64 KiB keeps a changed database page from invalidating a whole file. */
    const val CHUNK_SIZE = 64 * 1024
    const val MANIFEST_VERSION = 3

    /** Never sync more often than every 5 minutes: the plan's floor for incremental sync. */
    const val MIN_INTERVAL_MINUTES = 5
    const val DEFAULT_INTERVAL_MINUTES = 15

    /** Last N snapshots; the plan's default is 3. */
    const val DEFAULT_RETENTION = 3
    /** On battery, idle sync needs at least this much charge when the user allows it. */
    const val MIN_BATTERY_PERCENT = 20
    /** Clients cache the owner address for a short time; the plan says 30 s. */
    const val DEFAULT_TTL_SECONDS = 30
    const val MAX_TTL_SECONDS = 300

    /** Marks a deletion in a delta manifest, like the old engine did. */
    const val DELETED = "deleted"
    private const val SNAPSHOT_SUFFIX = ".snapshot"
    private const val PART_SUFFIX = ".part"
    private const val NONCE_LENGTH = 12
    private const val TAG_BITS = 128

    private fun indexOf(bytes: ByteArray, value: Byte, from: Int): Int {
        for (i in from until bytes.size) if (bytes[i] == value) return i
        return -1
    }

    data class ChunkRef(val hash: String, val size: Long, val offset: Long)

    data class FileEntry(
        val path: String,
        val size: Long,
        val mtime: Long,
        val mode: Int,
        val chunks: List<ChunkRef>,
        val hash: String,
    )

    data class Manifest(
        val version: Int = MANIFEST_VERSION,
        val appId: String,
        val term: Long = 0L,
        val snapshotId: String = "",
        val created: Long = 0L,
        val files: Map<String, FileEntry> = emptyMap(),
        val totalSize: Long = 0L,
        val chunkCount: Int = 0,
    )

    /** Paths that changed since [old]; [added]+[changed]+[deleted], each sorted for determinism. */
    data class Delta(
        val added: List<String>,
        val changed: List<String>,
        val deleted: List<String>,
    ) {
        val empty: Boolean get() = added.isEmpty() && changed.isEmpty() && deleted.isEmpty()
        val touched: List<String> get() = added + changed
    }

    /** The chunks a follower still needs from the owner, and their plaintext byte total. */
    data class TransferPlan(
        val added: List<String>,
        val changed: List<String>,
        val deleted: List<String>,
        val chunks: List<String>,
        val bytes: Long,
    ) {
        val empty: Boolean get() = chunks.isEmpty() && added.isEmpty() && changed.isEmpty() && deleted.isEmpty()
    }

    data class ApplyResult(val ok: Boolean, val files: Int, val bytes: Long, val errors: List<String>)

    data class SyncInput(
        val now: Long,
        val lastSync: Long,
        val intervalMinutes: Int = DEFAULT_INTERVAL_MINUTES,
        val charging: Boolean,
        val batteryPercent: Int = -1,
        val batterySaver: Boolean = false,
        val powerProfile: String = "balanced",
        /** The user explicitly allowed idle sync on battery. Default: never on battery. */
        val allowOnBattery: Boolean = false,
        /** A user-triggered "Sync now" overrides the schedule and the battery guard. */
        val force: Boolean = false,
    )

    data class SyncDecision(val sync: Boolean, val reason: String, val intervalMinutes: Int)

    /** Per-app hooks read from `apps.json`. Empty strings are treated as absent. */
    data class Hooks(val quiesce: String? = null, val resume: String? = null, val verify: String? = null)

    // ===== settings =========================================================================

    /** Clamp an interval to the documented 5-minute floor. A missing/0 value uses the default. */
    fun intervalMinutes(value: Int?): Int = when {
        value == null || value <= 0 -> DEFAULT_INTERVAL_MINUTES
        value < MIN_INTERVAL_MINUTES -> MIN_INTERVAL_MINUTES
        else -> value
    }

    /** Retention is 1..100 snapshots; a missing or unsafe value falls back to the default of 3. */
    fun retentionCount(value: Int?): Int = when {
        value == null || value <= 0 -> DEFAULT_RETENTION
        value > 100 -> 100
        else -> value
    }

    fun ttlSeconds(value: Int?): Int = when {
        value == null || value <= 0 -> DEFAULT_TTL_SECONDS
        value > MAX_TTL_SECONDS -> MAX_TTL_SECONDS
        else -> value
    }

    /** `app@snapshot` pairs, so one app's pin can never keep another app's snapshot. */
    fun pinKey(appId: String, snapshotId: String): String = "${appId.trim()}@${snapshotId.trim()}"

    /** Accepts both the current key and a legacy bare snapshot id. */
    fun isPinned(pins: Set<String>, appId: String, snapshotId: String): Boolean {
        if (snapshotId.isEmpty()) return false
        return pinKey(appId, snapshotId) in pins || snapshotId in pins
    }

    // ===== hashing ==========================================================================

    fun isHash(value: String?): Boolean =
        value != null && value.length == 64 && value.all { it in '0'..'9' || it in 'a'..'f' }

    fun sha256(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(bytes)
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered(1 shl 16).use { input ->
            val buffer = ByteArray(1 shl 16)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /** Splits [data] into fixed-size pieces. An empty file has no chunks; the caller keeps a hash. */
    fun split(data: ByteArray, chunkSize: Int = CHUNK_SIZE): List<ByteArray> {
        if (data.isEmpty()) return emptyList()
        val size = if (chunkSize <= 0) CHUNK_SIZE else chunkSize
        val out = ArrayList<ByteArray>(data.size / size + 1)
        var offset = 0
        while (offset < data.size) {
            val end = minOf(offset + size, data.size)
            out.add(data.copyOfRange(offset, end))
            offset = end
        }
        return out
    }

    // ===== encryption at rest ===============================================================

    /** Small seam so tests can use a fixed key while Android passes the Keystore key. */
    interface ChunkCipher {
        fun encrypt(plain: ByteArray): ByteArray
        fun decrypt(blob: ByteArray): ByteArray
    }

    /** Used by callers that keep data in app-private storage without an extra layer. */
    object Plaintext : ChunkCipher {
        override fun encrypt(plain: ByteArray): ByteArray = plain
        override fun decrypt(blob: ByteArray): ByteArray = blob
    }

    /**
     * AES-256-GCM with a 12-byte random nonce prefixed to the ciphertext. Authenticated, so a
     * flipped byte or a wrong key makes [decrypt] throw instead of returning corrupt data.
     */
    class AesGcm(private val key: ByteArray, private val random: SecureRandom = SecureRandom()) : ChunkCipher {
        init {
            require(key.size == 16 || key.size == 24 || key.size == 32) { "AES key must be 16, 24 or 32 bytes" }
        }

        override fun encrypt(plain: ByteArray): ByteArray {
            val nonce = ByteArray(NONCE_LENGTH).also(random::nextBytes)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, nonce))
            val body = cipher.doFinal(plain)
            return ByteArray(nonce.size + body.size).also {
                System.arraycopy(nonce, 0, it, 0, nonce.size)
                System.arraycopy(body, 0, it, nonce.size, body.size)
            }
        }

        override fun decrypt(blob: ByteArray): ByteArray {
            if (blob.size < NONCE_LENGTH + 1) throw IOException("Encrypted chunk is too short")
            val nonce = blob.copyOfRange(0, NONCE_LENGTH)
            val body = blob.copyOfRange(NONCE_LENGTH, blob.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, nonce))
            return cipher.doFinal(body)
        }
    }

    // ===== chunk store ======================================================================

    /** Content-addressed blobs. Writes are atomic (temp + rename) so a killed sync leaves no stub. */
    class ChunkStore(val dir: File, val cipher: ChunkCipher = Plaintext) {
        fun file(hash: String): File = File(dir, hash)

        fun has(hash: String): Boolean = isHash(hash) && file(hash).isFile

        fun put(data: ByteArray): String {
            val hash = sha256(data)
            val target = file(hash)
            if (target.isFile && target.length() > 0) return hash
            target.parentFile?.mkdirs()
            val tmp = File(dir, "$hash.tmp")
            try {
                FileOutputStream(tmp).use { it.write(cipher.encrypt(data)) }
                if (!tmp.renameTo(target)) {
                    target.delete()
                    if (!tmp.renameTo(target)) throw IOException("Cannot store chunk $hash")
                }
            } finally {
                if (tmp.exists()) tmp.delete()
            }
            return hash
        }

        /** Returns null for a missing, unreadable or tampered chunk. Never returns corrupt data. */
        fun read(hash: String): ByteArray? {
            if (!has(hash)) return null
            return try {
                val plain = cipher.decrypt(file(hash).readBytes())
                if (sha256(plain) != hash) null else plain
            } catch (_: Exception) {
                null
            }
        }

        fun verify(hash: String): Boolean = read(hash) != null

        fun delete(hash: String): Boolean = isHash(hash) && file(hash).delete()

        /** Deletes blobs no manifest references. Malformed file names are left alone. */
        fun gc(referenced: Set<String>): Int {
            val files = dir.listFiles() ?: return 0
            var removed = 0
            for (f in files) {
                if (!f.isFile) continue
                if (!isHash(f.name)) continue
                if (f.name !in referenced && f.delete()) removed++
            }
            return removed
        }

        fun bytes(): Long = dir.listFiles()?.filter { it.isFile && isHash(it.name) }?.sumOf { it.length() } ?: 0L
    }

    // ===== manifests ========================================================================

    /** Walks [root], chunks every regular file and returns a manifest (the store keeps the data). */
    fun buildManifest(
        root: File,
        appId: String,
        term: Long = 0L,
        store: ChunkStore,
        chunkSize: Int = CHUNK_SIZE,
        snapshotId: String = "",
        created: Long = System.currentTimeMillis(),
    ): Manifest {
        val files = LinkedHashMap<String, FileEntry>()
        if (root.isDirectory) {
            val walk = root.walkTopDown().filter { it.isFile }.toList()
                .sortedBy { relativePath(root, it) ?: "" }
            for (file in walk) {
                val path = relativePath(root, file) ?: continue
                val data = try { file.readBytes() } catch (_: IOException) { continue }
                val refs = ArrayList<ChunkRef>()
                var offset = 0L
                for (chunk in split(data, chunkSize)) {
                    val hash = store.put(chunk)
                    refs.add(ChunkRef(hash, chunk.size.toLong(), offset))
                    offset += chunk.size
                }
                files[path] = FileEntry(path, data.size.toLong(), file.lastModified(), 420, refs, sha256(data))
            }
        }
        return Manifest(
            appId = appId,
            term = term,
            snapshotId = snapshotId,
            created = created,
            files = files,
            totalSize = files.values.sumOf { it.size },
            chunkCount = files.values.sumOf { it.chunks.size },
        )
    }

    /** Path of [file] below [root], or null when it escapes the root or cannot be represented. */
    fun relativePath(root: File, file: File): String? {
        return try {
            val base = root.canonicalFile.toPath()
            val target = file.canonicalFile.toPath()
            if (!target.startsWith(base)) return null
            val rel = base.relativize(target).toString().replace('\\', '/')
            normalizePath(rel)
        } catch (_: IOException) {
            null
        }
    }

    /**
     * Rejects absolute paths, drive letters, NUL and `..` segments. Used for both manifest parsing
     * and restore, so a hostile peer cannot write outside the app's data root.
     */
    fun normalizePath(raw: String?): String? {
        if (raw == null) return null
        var path = raw.trim().replace('\\', '/')
        if (path.isEmpty() || path.contains('\u0000')) return null
        if (path.startsWith("/") || Regex("^[A-Za-z]:").containsMatchIn(path)) return null
        while (path.startsWith("./")) path = path.substring(2)
        val parts = path.split('/').filter { it.isNotEmpty() && it != "." }
        if (parts.isEmpty() || parts.any { it == ".." }) return null
        return parts.joinToString("/")
    }

    /** Resolves a manifest path under [root], refusing anything outside it. */
    fun resolve(root: File, path: String?): File? {
        val safe = normalizePath(path) ?: return null
        val file = File(root, safe)
        return try {
            val base = root.canonicalFile.toPath()
            if (!file.canonicalFile.toPath().startsWith(base)) null else file
        } catch (_: IOException) {
            null
        }
    }

    fun diff(old: Manifest?, current: Manifest): Delta {
        val added = ArrayList<String>()
        val changed = ArrayList<String>()
        for ((path, entry) in current.files) {
            val previous = old?.files?.get(path)
            if (previous == null) added.add(path)
            else if (previous.hash != entry.hash) changed.add(path)
        }
        val deleted = old?.files?.keys?.filter { it !in current.files }.orEmpty()
        return Delta(added.sorted(), changed.sorted(), deleted.sorted())
    }

    /** A manifest carrying only the delta; deletions keep [DELETED] as their hash. */
    fun deltaManifest(appId: String, term: Long, current: Manifest, delta: Delta): Manifest {
        val files = LinkedHashMap<String, FileEntry>()
        for (path in delta.added + delta.changed) current.files[path]?.let { files[path] = it }
        for (path in delta.deleted) files[path] = FileEntry(path, 0, 0, 0, emptyList(), DELETED)
        return Manifest(
            appId = appId,
            term = term,
            snapshotId = current.snapshotId,
            created = current.created,
            files = files,
            totalSize = files.values.filter { it.hash != DELETED }.sumOf { it.size },
            chunkCount = files.values.sumOf { it.chunks.size },
        )
    }

    fun missingChunks(manifest: Manifest, store: ChunkStore): List<String> =
        manifest.files.values.flatMap { it.chunks }.map { it.hash }
            .filter { !store.has(it) }
            .distinct().sorted()

    /** Plans which owner chunks a follower lacks for [remote], given its own applied manifest. */
    fun plan(local: Manifest?, remote: Manifest, store: ChunkStore): TransferPlan {
        val delta = diff(local, remote)
        val hashes = LinkedHashSet<String>()
        var bytes = 0L
        for (path in delta.added + delta.changed) {
            val entry = remote.files[path] ?: continue
            for (ref in entry.chunks) {
                if (!store.has(ref.hash) && hashes.add(ref.hash)) bytes += ref.size
            }
        }
        return TransferPlan(delta.added, delta.changed, delta.deleted, hashes.toList(), bytes)
    }

    // ===== applying a manifest ==============================================================

    /**
     * Reconstructs the changed/added files from [store] and removes deleted ones, verifying every
     * file hash before it replaces the old copy. A missing or tampered chunk fails that file only;
     * the next sync retries it, because the applied manifest is written by the caller.
     */
    fun apply(root: File, local: Manifest?, remote: Manifest, store: ChunkStore): ApplyResult {
        val delta = diff(local, remote)
        val errors = ArrayList<String>()
        var files = 0
        var bytes = 0L
        root.mkdirs()
        for (path in delta.deleted) {
            resolve(root, path)?.delete()
        }
        for (path in delta.added + delta.changed) {
            val entry = remote.files[path] ?: continue
            val target = resolve(root, path)
            if (target == null) {
                errors.add("unsafe path: $path")
                continue
            }
            try {
                val data = join(entry, store)
                if (data == null) {
                    errors.add("missing chunk: $path")
                    continue
                }
                if (sha256(data) != entry.hash) {
                    errors.add("hash mismatch: $path")
                    continue
                }
                target.parentFile?.mkdirs()
                val tmp = File(target.parentFile, ".${target.name}.ha-tmp")
                FileOutputStream(tmp).use { it.write(data) }
                if (!tmp.renameTo(target)) {
                    target.delete()
                    if (!tmp.renameTo(target)) throw IOException("cannot replace $path")
                }
                if (entry.mtime > 0) target.setLastModified(entry.mtime)
                files++
                bytes += data.size
            } catch (e: Exception) {
                errors.add("$path: ${e.message}")
            }
        }
        return ApplyResult(errors.isEmpty(), files, bytes, errors)
    }

    /** Joins a file's chunks in offset order, or null if any chunk is missing. */
    fun join(entry: FileEntry, store: ChunkStore): ByteArray? {
        if (entry.hash == DELETED) return null
        if (entry.chunks.isEmpty()) return ByteArray(0)
        if (entry.size > Int.MAX_VALUE) return null
        val sorted = entry.chunks.sortedBy { it.offset }
        var expected = 0L
        val out = ByteArray(entry.size.toInt())
        for (ref in sorted) {
            if (ref.offset != expected) return null
            val chunk = store.read(ref.hash) ?: return null
            if (chunk.size.toLong() != ref.size) return null
            if (ref.offset + chunk.size > out.size) return null
            System.arraycopy(chunk, 0, out, ref.offset.toInt(), chunk.size)
            expected += chunk.size
        }
        return if (expected == entry.size) out else null
    }

    // ===== resumable snapshots ==============================================================

    data class SnapshotState(
        val manifest: Manifest?,
        val chunks: Set<String>,
        /** Bytes of complete lines; anything after this is a torn write and can be truncated. */
        val validBytes: Long,
    )

    fun snapshotName(appId: String, created: Long): String = "${appId}_${created}$SNAPSHOT_SUFFIX"

    fun partName(appId: String, created: Long): String = "${appId}_${created}$SNAPSHOT_SUFFIX$PART_SUFFIX"

    /** Reads the resumable part file, stopping at the first torn or unparsable line. */
    fun snapshotState(part: File): SnapshotState {
        if (!part.isFile) return SnapshotState(null, emptySet(), 0)
        val bytes = part.readBytes()
        var manifest: Manifest? = null
        val hashes = LinkedHashSet<String>()
        var valid = 0
        var start = 0
        while (start < bytes.size) {
            val nl = indexOf(bytes, '\n'.code.toByte(), start)
            if (nl < 0) break
            val line = String(bytes, start, nl - start, Charsets.UTF_8)
            val obj = try { JSONObject(line) } catch (_: Exception) { null }
            if (obj == null) break
            when (obj.optString("kind")) {
                "header" -> if (manifest == null) manifest = parseManifest(obj.optJSONObject("manifest"))
                "chunk" -> {
                    val hash = obj.optString("hash")
                    if (isHash(hash)) hashes.add(hash)
                }
            }
            valid = nl + 1
            start = nl + 1
        }
        return SnapshotState(manifest, hashes, valid.toLong())
    }

    /**
     * Prepares [part] for a resumable write: truncates a torn tail, writes the header once and
     * returns what is already stored so the caller only sends the missing chunks.
     */
    fun prepareSnapshot(part: File, manifest: Manifest): SnapshotState {
        part.parentFile?.mkdirs()
        val state = snapshotState(part)
        if (state.validBytes < part.length()) {
            RandomAccessFile(part, "rw").use { it.setLength(state.validBytes) }
        }
        if (state.manifest == null) {
            FileOutputStream(part, true).use { out ->
                out.write(JSONObject().put("kind", "header").put("manifest", manifestToJson(manifest)).toString().toByteArray())
                out.write('\n'.code)
            }
            return SnapshotState(manifest, state.chunks, part.length())
        }
        return SnapshotState(state.manifest, state.chunks, state.validBytes)
    }

    /** Appends one encrypted chunk; the line ends with a newline, so a torn write is detectable. */
    fun appendSnapshotChunk(part: File, hash: String, blob: ByteArray): Boolean {
        if (!isHash(hash)) return false
        return try {
            val line = JSONObject().put("kind", "chunk")
                .put("hash", hash)
                .put("data", Base64.getEncoder().encodeToString(blob))
                .toString() + "\n"
            FileOutputStream(part, true).use { it.write(line.toByteArray()) }
            true
        } catch (_: IOException) {
            false
        }
    }

    /** Renames a complete part file into place. The caller must check every chunk was written. */
    fun completeSnapshot(part: File, target: File): Boolean {
        target.delete()
        return part.renameTo(target)
    }

    data class Snapshot(
        val manifest: Manifest,
        val chunks: Map<String, ByteArray>,
        val errors: List<String>,
    )

    /** Reads a completed snapshot and verifies every decrypted chunk against its hash. */
    fun readSnapshot(file: File, cipher: ChunkCipher = Plaintext): Snapshot? {
        if (!file.isFile) return null
        var manifest: Manifest? = null
        val chunks = LinkedHashMap<String, ByteArray>()
        val errors = ArrayList<String>()
        file.forEachLine { line ->
            if (line.isBlank()) return@forEachLine
            val obj = try { JSONObject(line) } catch (_: Exception) { null } ?: return@forEachLine
            when (obj.optString("kind")) {
                "header" -> manifest = manifest ?: parseManifest(obj.optJSONObject("manifest"))
                "chunk" -> {
                    val hash = obj.optString("hash")
                    val data = obj.optString("data")
                    if (!isHash(hash) || data.isEmpty()) return@forEachLine
                    try {
                        val plain = cipher.decrypt(Base64.getDecoder().decode(data))
                        if (sha256(plain) != hash) errors.add("chunk $hash failed verification")
                        else chunks[hash] = plain
                    } catch (e: Exception) {
                        errors.add("chunk $hash: ${e.message}")
                    }
                }
            }
        }
        val m = manifest ?: return null
        return Snapshot(m, chunks, errors)
    }

    // ===== retention and pinning ============================================================

    data class SnapshotRef(val file: File, val appId: String, val snapshotId: String, val created: Long)

    /** Parses `<app>_<millis>.snapshot` (and the legacy `.snapshot.gz`); malformed names are null. */
    fun snapshotRef(file: File): SnapshotRef? {
        if (!file.isFile) return null
        var name = file.name
        for (suffix in listOf("$SNAPSHOT_SUFFIX.gz", SNAPSHOT_SUFFIX)) {
            if (name.endsWith(suffix)) {
                name = name.substring(0, name.length - suffix.length)
                break
            }
        }
        val at = name.lastIndexOf('_')
        if (at <= 0 || at == name.length - 1) return null
        val appId = name.substring(0, at).trim()
        val created = name.substring(at + 1).toLongOrNull() ?: return null
        if (appId.isEmpty() || created <= 0) return null
        return SnapshotRef(file, appId, name.substring(at + 1), created)
    }

    /**
     * Snapshots to delete: newest [keep] are kept, plus every pinned one. Files whose name does
     * not parse are never deleted, because that is user data we cannot classify.
     */
    fun retentionToDelete(files: List<File>, keep: Int, pins: Set<String>): List<File> {
        val refs = files.mapNotNull { snapshotRef(it) }
        val ordered = refs.sortedWith(compareByDescending<SnapshotRef> { it.created }.thenByDescending { it.snapshotId })
        val keepCount = retentionCount(keep)
        val out = ArrayList<File>()
        for ((index, ref) in ordered.withIndex()) {
            if (index < keepCount) continue
            if (isPinned(pins, ref.appId, ref.snapshotId)) continue
            out.add(ref.file)
        }
        return out
    }

    // ===== battery-aware schedule ===========================================================

    /** Battery-aware idle sync. A phone on battery stays idle unless the user explicitly allows it. */
    fun shouldSync(input: SyncInput): SyncDecision {
        val interval = intervalMinutes(input.intervalMinutes)
        if (input.force) return SyncDecision(true, "sync requested", interval)
        if (input.charging) return SyncDecision(true, "charging", interval)
        if (input.batterySaver) return SyncDecision(false, "battery saver on", interval)
        val due = input.lastSync <= 0 || input.now - input.lastSync >= interval * 60_000L
        if (!due) {
            val wait = ((interval * 60_000L) - (input.now - input.lastSync)).coerceAtLeast(0)
            return SyncDecision(false, "next sync in ${(wait / 1000) + 1}s", interval)
        }
        if (!input.allowOnBattery) return SyncDecision(false, "on battery: idle sync is off", interval)
        val percent = input.batteryPercent
        if (percent < 0) return SyncDecision(false, "battery level unknown", interval)
        if (percent < MIN_BATTERY_PERCENT) {
            return SyncDecision(false, "battery $percent% is below $MIN_BATTERY_PERCENT%", interval)
        }
        return SyncDecision(true, "on battery, user allowed sync", interval)
    }

    // ===== apps.json hooks ==================================================================

    /** Reads the optional `ha` object of [appId]; top-level keys are accepted for older catalogues. */
    fun hooks(catalog: JSONArray?, appId: String): Hooks {
        if (catalog == null || appId.isBlank()) return Hooks()
        for (i in 0 until catalog.length()) {
            val app = catalog.optJSONObject(i) ?: continue
            if (app.optString("id") != appId) continue
            val ha = app.optJSONObject("ha")
            return Hooks(
                quiesce = command(ha?.opt("quiesce") ?: app.opt("quiesce")),
                resume = command(ha?.opt("resume") ?: app.opt("resume")),
                verify = command(ha?.opt("verify") ?: app.opt("verify")),
            )
        }
        return Hooks()
    }

    private fun command(value: Any?): String? {
        if (value !is String) return null
        val trimmed = value.trim()
        if (trimmed.isEmpty() || trimmed.length > 2048 || '\u0000' in trimmed) return null
        return trimmed
    }

    // ===== JSON =============================================================================

    fun manifestToJson(m: Manifest): JSONObject = JSONObject()
        .put("version", m.version)
        .put("appId", m.appId)
        .put("term", m.term)
        .put("snapshotId", m.snapshotId)
        .put("created", m.created)
        .put("totalSize", m.totalSize)
        .put("chunkCount", m.chunkCount)
        .put("files", JSONObject().apply {
            for ((path, entry) in m.files) {
                put(path, JSONObject()
                    .put("path", entry.path)
                    .put("size", entry.size)
                    .put("mtime", entry.mtime)
                    .put("mode", entry.mode)
                    .put("hash", entry.hash)
                    .put("chunks", JSONArray().apply {
                        for (ref in entry.chunks) put(JSONObject()
                            .put("hash", ref.hash).put("size", ref.size).put("offset", ref.offset))
                    }))
            }
        })

    fun parseManifest(text: String?): Manifest? = try {
        if (text.isNullOrBlank()) null else parseManifest(JSONObject(text))
    } catch (_: Exception) {
        null
    }

    /**
     * Tolerant reader: accepts v3, the older v2 shape, a `files` array and `sha256` as an alias of
     * `hash`. Entries with an unsafe path or an invalid hash are skipped, never trusted.
     */
    fun parseManifest(json: JSONObject?): Manifest? {
        if (json == null) return null
        val appId = json.optString("appId").trim()
        if (appId.isEmpty()) return null
        val files = LinkedHashMap<String, FileEntry>()
        val rawFiles = json.opt("files")
        if (rawFiles is JSONObject) {
            val keys = rawFiles.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val entry = rawFiles.optJSONObject(key) ?: continue
                val parsed = parseEntry(key, entry) ?: continue
                files[parsed.path] = parsed
            }
        } else if (rawFiles is JSONArray) {
            for (i in 0 until rawFiles.length()) {
                val entry = rawFiles.optJSONObject(i) ?: continue
                val parsed = parseEntry(entry.optString("path"), entry) ?: continue
                files[parsed.path] = parsed
            }
        }
        val created = json.optLong("created", 0L)
        return Manifest(
            version = json.optInt("version", 1),
            appId = appId,
            term = json.optLong("term", 0L).coerceAtLeast(0L),
            snapshotId = json.optString("snapshotId").trim(),
            created = created.coerceAtLeast(0L),
            files = files,
            totalSize = files.values.filter { it.hash != DELETED }.sumOf { it.size },
            chunkCount = files.values.sumOf { it.chunks.size },
        )
    }

    private fun parseEntry(key: String, json: JSONObject): FileEntry? {
        val path = normalizePath(json.optString("path").ifBlank { key }) ?: return null
        val hash = json.optString("hash").ifBlank { json.optString("sha256") }.trim().lowercase()
        val deleted = hash == DELETED || hash.isEmpty()
        if (!deleted && !isHash(hash)) return null
        val chunks = ArrayList<ChunkRef>()
        val array = json.optJSONArray("chunks")
        if (array != null) {
            for (i in 0 until array.length()) {
                val c = array.optJSONObject(i) ?: continue
                val chunkHash = c.optString("hash").trim().lowercase()
                if (!isHash(chunkHash)) continue
                val size = c.optLong("size", -1L)
                val offset = c.optLong("offset", -1L)
                if (size < 0 || offset < 0) continue
                chunks.add(ChunkRef(chunkHash, size, offset))
            }
        }
        return FileEntry(
            path = path,
            size = json.optLong("size", 0L).coerceAtLeast(0L),
            mtime = json.optLong("mtime", 0L).coerceAtLeast(0L),
            mode = json.optInt("mode", 420),
            chunks = chunks,
            hash = if (deleted) DELETED else hash,
        )
    }
}