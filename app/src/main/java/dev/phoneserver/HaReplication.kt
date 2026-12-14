package dev.phoneserver

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Android glue for the HA replication engine. All rules live in [HaReplicationCore]; this file
 * supplies the Keystore key, the app data root, the cluster transport and the battery state.
 *
 * Layout (under `filesDir/replication`):
 *   chunks/<sha256>                    AES-GCM blobs
 *   manifests/<app>.json               last manifest applied on this phone
 *   snapshots/<app>_<millis>.snapshot  resumable snapshots, newest kept per retention
 *
 * In transit the bytes are protected by the cluster's mutual TLS; the owner sends plaintext only
 * to a paired phone, and the receiver re-encrypts with its own Keystore key before storing.
 */
object HaReplication {
    private const val REPLICATION_DIR = "replication"
    private const val CHUNKS_DIR = "chunks"
    private const val MANIFESTS_DIR = "manifests"
    private const val SNAPSHOTS_DIR = "snapshots"
    private const val KEYSTORE = "HaReplicationKeyStore"
    private const val KEY_ALIAS = "HaReplicationAESKey"

    /** The current app data folder, matching [Apps.dataDir]: `<paths.root>/appdata/<app>`. */
    fun appDataDir(ctx: Context, appId: String): File = File(Paths(ctx).root, "appdata/$appId")

    fun replicationRoot(ctx: Context): File = File(ctx.filesDir, REPLICATION_DIR).apply { mkdirs() }
    fun chunksDir(ctx: Context): File = File(replicationRoot(ctx), CHUNKS_DIR).apply { mkdirs() }
    fun manifestsDir(ctx: Context): File = File(replicationRoot(ctx), MANIFESTS_DIR).apply { mkdirs() }
    fun snapshotsDir(ctx: Context): File = File(replicationRoot(ctx), SNAPSHOTS_DIR).apply { mkdirs() }

    /** AES-GCM over the Android Keystore key; the key never leaves the Keystore. */
    private class KeystoreCipher(private val ctx: Context) : HaReplicationCore.ChunkCipher {
        private fun key(): SecretKey {
            val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            if (!keyStore.containsAlias(KEY_ALIAS)) {
                KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
                    init(
                        KeyGenParameterSpec.Builder(
                            KEY_ALIAS,
                            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                        )
                            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                            .setKeySize(256)
                            .setUserAuthenticationRequired(false)
                            .build(),
                    )
                    generateKey()
                }
            }
            return (keyStore.getEntry(KEY_ALIAS, null) as KeyStore.SecretKeyEntry).secretKey
        }

        override fun encrypt(plain: ByteArray): ByteArray {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key())
            // Keystore's own IV is 12 bytes; keep the same nonce-prefix shape as the core.
            val iv = cipher.iv
            val body = cipher.doFinal(plain)
            return iv + body
        }

        override fun decrypt(blob: ByteArray): ByteArray {
            if (blob.size < 13) throw java.io.IOException("Encrypted chunk is too short")
            val iv = blob.copyOfRange(0, 12)
            val body = blob.copyOfRange(12, blob.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
            return cipher.doFinal(body)
        }
    }

    fun store(ctx: Context): HaReplicationCore.ChunkStore {
        val cipher = if (Config(ctx).haReplicationEncrypt) KeystoreCipher(ctx) else HaReplicationCore.Plaintext
        return HaReplicationCore.ChunkStore(chunksDir(ctx), cipher)
    }

    private fun manifestFile(ctx: Context, appId: String): File = File(manifestsDir(ctx), "$appId.json")

    fun loadManifest(ctx: Context, appId: String): HaReplicationCore.Manifest? {
        val file = manifestFile(ctx, appId)
        if (!file.isFile) return null
        return HaReplicationCore.parseManifest(file.readText())
    }

    fun saveManifest(ctx: Context, manifest: HaReplicationCore.Manifest) {
        val file = manifestFile(ctx, manifest.appId)
        val tmp = File(file.parentFile, ".${file.name}.tmp")
        FileOutputStream(tmp).use { it.write(HaReplicationCore.manifestToJson(manifest).toString(2).toByteArray()) }
        if (!tmp.renameTo(file)) {
            file.delete()
            tmp.renameTo(file)
        }
    }

    /** Manifest as JSON for a paired peer asking over mutual TLS. */
    fun manifestJson(ctx: Context, appId: String): JSONObject? {
        val manifest = loadManifest(ctx, appId) ?: return null
        return HaReplicationCore.manifestToJson(manifest)
    }

    /** A plaintext chunk for a paired peer; the receiver re-encrypts it with its own key. */
    fun chunkBytes(ctx: Context, hash: String): ByteArray? = store(ctx).read(hash)

    /** The app's live manifest, built without writing it (the applied copy stays the last sync). */
    fun currentManifest(ctx: Context, appId: String): HaReplicationCore.Manifest {
        val cfg = Config(ctx)
        return HaReplicationCore.buildManifest(
            root = appDataDir(ctx, appId),
            appId = appId,
            term = cfg.haTerm(appId),
            store = store(ctx),
        )
    }

    // ===== scheduling =======================================================================

    private fun powerFacts(ctx: Context): Triple<Boolean, Int, Boolean> {
        val status = runCatching { Power.status(ctx) }.getOrNull() ?: JSONObject()
        return Triple(
            status.optBoolean("charging", false),
            status.optInt("percent", -1),
            status.optBoolean("batterySaver", false),
        )
    }

    data class SyncDecision(val sync: Boolean, val reason: String)

    fun shouldSyncNow(ctx: Context, force: Boolean = false): SyncDecision {
        val cfg = Config(ctx)
        val (charging, percent, saver) = powerFacts(ctx)
        val decision = HaReplicationCore.shouldSync(
            HaReplicationCore.SyncInput(
                now = System.currentTimeMillis(),
                lastSync = cfg.lastReplicationSync,
                intervalMinutes = cfg.replicationIntervalMinutes,
                charging = charging,
                batteryPercent = percent,
                batterySaver = saver,
                powerProfile = cfg.powerProfile,
                allowOnBattery = cfg.haReplicationAllowOnBattery,
                force = force,
            ),
        )
        return SyncDecision(decision.sync, decision.reason)
    }

    fun markSynced(ctx: Context) {
        Config(ctx).lastReplicationSync = System.currentTimeMillis()
    }

    // ===== snapshot (resumable) =============================================================

    data class SnapshotResult(
        val ok: Boolean,
        val snapshot: File?,
        val files: Int,
        val chunks: Int,
        val bytes: Long,
        val resumed: Int,
        val message: String,
    )

    /**
     * Creates (or resumes) a full snapshot of the app's data. Chunks already present in the part
     * file are skipped, so a killed sync continues where it stopped instead of starting over.
     */
    fun snapshot(ctx: Context, appId: String, force: Boolean = false): SnapshotResult {
        val decision = shouldSyncNow(ctx, force)
        if (!decision.sync) return SnapshotResult(false, null, 0, 0, 0, 0, "skipped: ${decision.reason}")
        val dataDir = appDataDir(ctx, appId)
        if (!dataDir.isDirectory) {
            return SnapshotResult(false, null, 0, 0, 0, 0, "no data directory for $appId")
        }
        val cfg = Config(ctx)
        val store = store(ctx)
        val created = System.currentTimeMillis()
        val manifest = HaReplicationCore.buildManifest(
            root = dataDir,
            appId = appId,
            term = cfg.haTerm(appId),
            store = store,
            snapshotId = "$created",
            created = created,
        )
        val part = File(snapshotsDir(ctx), HaReplicationCore.partName(appId, created))
        val state = HaReplicationCore.prepareSnapshot(part, manifest)
        val known = state.chunks
        var appended = 0
        var resumed = 0
        for (entry in manifest.files.values) {
            for (ref in entry.chunks) {
                if (ref.hash in known) {
                    resumed++
                    continue
                }
                val blob = File(chunksDir(ctx), ref.hash).takeIf { it.isFile }?.readBytes()
                if (blob == null) {
                    return SnapshotResult(false, null, manifest.files.size, 0, 0, resumed,
                        "chunk ${ref.hash} is missing from the store")
                }
                if (!HaReplicationCore.appendSnapshotChunk(part, ref.hash, blob)) {
                    return SnapshotResult(false, null, manifest.files.size, 0, 0, resumed,
                        "cannot append chunk ${ref.hash}")
                }
                appended++
            }
        }
        val target = File(snapshotsDir(ctx), HaReplicationCore.snapshotName(appId, created))
        if (!HaReplicationCore.completeSnapshot(part, target)) {
            return SnapshotResult(false, null, manifest.files.size, appended, 0, resumed,
                "cannot finalise the snapshot")
        }
        saveManifest(ctx, manifest)
        markSynced(ctx)
        applyRetention(ctx, appId)
        return SnapshotResult(true, target, manifest.files.size, manifest.chunkCount,
            manifest.totalSize, resumed, "snapshot kept for $appId")
    }

    /**
     * Applies the owner's manifest locally: fetches only missing chunks from [peer] over the
     * cluster's mTLS stream, verifies each one, then rewrites the changed files.
     */
    fun pull(ctx: Context, appId: String, peer: Peer): JSONObject {
        val cluster = Cluster.instance ?: return JSONObject().put("error", "No cluster")
        val reply = cluster.peerStream(peer, "/cluster/ha/manifest?app=${encode(appId)}")
        val remoteJson = try { reply.json() } finally { reply.close() }
        val remote = HaReplicationCore.parseManifest(remoteJson)
            ?: return JSONObject().put("error", "owner has no manifest for $appId")
        val local = loadManifest(ctx, appId)
        val store = store(ctx)
        val plan = HaReplicationCore.plan(local, remote, store)
        var fetched = 0
        var bytes = 0L
        for (hash in plan.chunks) {
            val stream = cluster.peerStream(peer, "/cluster/ha/chunk?hash=$hash")
            val data = try { stream.body.readBytes() } finally { stream.close() }
            if (HaReplicationCore.sha256(data) != hash) {
                return JSONObject().put("error", "chunk $hash failed verification")
            }
            store.put(data)
            fetched++
            bytes += data.size
        }
        val applied = HaReplicationCore.apply(appDataDir(ctx, appId), local, remote, store)
        if (applied.ok) {
            saveManifest(ctx, remote.copy(created = System.currentTimeMillis()))
            markSynced(ctx)
        }
        return JSONObject()
            .put("ok", applied.ok)
            .put("app", appId)
            .put("owner", peer.id)
            .put("files", applied.files)
            .put("chunks", fetched)
            .put("bytes", bytes)
            .put("errors", JSONArray().apply { applied.errors.forEach { put(it) } })
    }

    data class RestoreResult(val ok: Boolean, val files: Int = 0, val snapshot: String? = null, val message: String = "")

    /**
     * Restores the newest local snapshot of [appId] into its appdata folder — a real rollback.
     * Every chunk is decrypted and hash-verified from the snapshot before
     * [HaReplicationCore.apply] rewrites files, so a tampered snapshot cannot write corrupt data.
     */
    fun restoreLatest(ctx: Context, appId: String): RestoreResult {
        val ref = snapshotsDir(ctx).listFiles().orEmpty()
            .mapNotNull { HaReplicationCore.snapshotRef(it) }
            .filter { it.appId == appId }
            .maxByOrNull { it.created }
            ?: return RestoreResult(false, 0, null, "No snapshot for $appId on this phone")
        val cipher = if (Config(ctx).haReplicationEncrypt) KeystoreCipher(ctx) else HaReplicationCore.Plaintext
        val snap = HaReplicationCore.readSnapshot(ref.file, cipher)
            ?: return RestoreResult(false, 0, ref.snapshotId, "Snapshot unreadable")
        if (snap.errors.isNotEmpty()) return RestoreResult(false, 0, ref.snapshotId, snap.errors.first())
        val tmp = File(ctx.cacheDir, "ha-restore-$appId-${System.currentTimeMillis()}")
        tmp.mkdirs()
        val store = HaReplicationCore.ChunkStore(tmp, HaReplicationCore.Plaintext)
        try {
            for ((hash, data) in snap.chunks) store.put(data)
            val applied = HaReplicationCore.apply(appDataDir(ctx, appId), loadManifest(ctx, appId), snap.manifest, store)
            return if (applied.ok) {
                saveManifest(ctx, snap.manifest.copy(created = System.currentTimeMillis()))
                RestoreResult(true, applied.files, ref.snapshotId, "restored ${applied.files} file(s) from ${ref.snapshotId}")
            } else RestoreResult(false, applied.files, ref.snapshotId, applied.errors.firstOrNull() ?: "apply failed")
        } finally {
            tmp.deleteRecursively()
        }
    }

    // ===== retention and pinning ============================================================

    fun applyRetention(ctx: Context, appId: String): Int {
        val cfg = Config(ctx)
        val files = snapshotsDir(ctx).listFiles()
            ?.filter { it.name.startsWith("${appId}_") }
            ?.toList().orEmpty()
        val pinned = cfg.haReplicationPins
            .filter { it.startsWith("$appId@") }
            .map { it.substringAfter('@') }
            .toSet()
        var removed = 0
        for (file in HaReplicationCore.retentionToDelete(files, cfg.haReplicationRetention, pinned)) {
            if (file.delete()) removed++
        }
        return removed
    }

    fun pin(ctx: Context, appId: String, snapshotId: String, pinned: Boolean): Boolean {
        val exists = snapshotsDir(ctx).listFiles().orEmpty().any { file ->
            val ref = HaReplicationCore.snapshotRef(file)
            ref != null && ref.appId == appId && ref.snapshotId == snapshotId
        }
        if (!exists) return false
        Config(ctx).setReplicationPinned(appId, snapshotId, pinned)
        return true
    }

    fun state(ctx: Context, appId: String): JSONObject {
        val cfg = Config(ctx)
        val applied = loadManifest(ctx, appId)
        val now = System.currentTimeMillis()
        val snapshots = JSONArray()
        for (ref in snapshotsDir(ctx).listFiles().orEmpty()
            .mapNotNull { HaReplicationCore.snapshotRef(it) }
            .filter { it.appId == appId }
            .sortedByDescending { it.created }) {
            snapshots.put(
                JSONObject()
                    .put("id", ref.snapshotId)
                    .put("snapshotId", ref.snapshotId)
                    .put("name", ref.file.name)
                    .put("created", ref.created)
                    .put("bytes", ref.file.length())
                    .put("pinned", cfg.isReplicationPinned(appId, ref.snapshotId)),
            )
        }
        return JSONObject()
            .put("app", appId)
            .put("interval", cfg.replicationInterval)
            .put("retention", cfg.haReplicationRetention)
            .put("encrypt", cfg.haReplicationEncrypt)
            .put("allowOnBattery", cfg.haReplicationAllowOnBattery)
            .put("lastSync", if (cfg.lastReplicationSync > 0) cfg.lastReplicationSync else JSONObject.NULL)
            .put("rpo", if (cfg.lastReplicationSync > 0) (now - cfg.lastReplicationSync) / 1000 else JSONObject.NULL)
            .put("files", applied?.files?.size ?: 0)
            .put("chunks", applied?.chunkCount ?: 0)
            .put("bytes", applied?.totalSize ?: 0L)
            .put("storeBytes", store(ctx).bytes())
            .put("snapshots", snapshots)
    }

    // ===== hooks from apps.json =============================================================

    private fun catalog(ctx: Context): JSONArray? = runCatching {
        JSONArray(ctx.assets.open("apps.json").bufferedReader().use { it.readText() })
    }.getOrNull()

    fun hooks(ctx: Context, appId: String): HaReplicationCore.Hooks =
        HaReplicationCore.hooks(catalog(ctx), appId)

    private fun alpine(ctx: Context): Alpine = Alpine(ctx, Paths(ctx))

    /**
     * Quiesce, snapshot and resume around one app. The hooks run only when `apps.json` declares
     * them, so an app without a hook is never stopped for a routine sync.
     */
    fun snapshotWithHooks(ctx: Context, appId: String, force: Boolean = false): SnapshotResult {
        val hooks = hooks(ctx, appId)
        val decision = shouldSyncNow(ctx, force)
        if (!decision.sync) return SnapshotResult(false, null, 0, 0, 0, 0, "skipped: ${decision.reason}")
        if (hooks.quiesce != null) {
            val quiesced = quiesceApp(ctx, appId)
            if (!quiesced.first) return SnapshotResult(false, null, 0, 0, 0, 0, quiesced.second)
        }
        return try {
            snapshot(ctx, appId, force = true)
        } finally {
            if (hooks.resume != null) runCatching { resumeApp(ctx, appId) }
        }
    }

    /** Runs the app's pre-copy command (pg_dump, sqlite .backup, stop service) before the snapshot. */
    fun quiesceApp(ctx: Context, appId: String): Pair<Boolean, String> {
        val hook = hooks(ctx, appId).quiesce ?: return Pair(true, "no quiesce hook")
        val code = runCatching { alpine(ctx).run(hook, { Jobs.line("HA quiesce $appId: $it") }) }
            .getOrElse { return Pair(false, "quiesce failed: ${it.message}") }
        return if (code == 0) Pair(true, "quiesce ok") else Pair(false, "quiesce exit $code")
    }

    /** Runs the app's post-copy command, or restarts it when no hook is configured. */
    fun resumeApp(ctx: Context, appId: String): Pair<Boolean, String> {
        val hook = hooks(ctx, appId).resume
        if (hook != null) {
            val code = runCatching { alpine(ctx).run(hook, { Jobs.line("HA resume $appId: $it") }) }
                .getOrElse { return Pair(false, "resume failed: ${it.message}") }
            return if (code == 0) Pair(true, "resume ok") else Pair(false, "resume exit $code")
        }
        val ok = runCatching { PhoneControl(ctx).openApp(appId) }.getOrDefault(false)
        return Pair(ok, if (ok) "App restarted" else "No resume hook; app not opened")
    }

    /** Runs the `verify` hook and re-hashes every file in the applied manifest. */
    fun verifySync(ctx: Context, appId: String): Pair<Boolean, String> {
        val manifest = loadManifest(ctx, appId) ?: return Pair(false, "No manifest")
        val dataDir = appDataDir(ctx, appId)
        var errors = 0
        for ((path, entry) in manifest.files) {
            if (entry.hash == HaReplicationCore.DELETED) continue
            val file = HaReplicationCore.resolve(dataDir, path)
            if (file == null || !file.isFile) {
                errors++
            } else if (HaReplicationCore.sha256(file) != entry.hash) {
                errors++
            }
        }
        if (errors > 0) return Pair(false, "$errors file(s) mismatch")
        val hook = hooks(ctx, appId).verify ?: return Pair(true, "Verified OK")
        val code = runCatching { alpine(ctx).run(hook, { Jobs.line("HA verify $appId: $it") }) }
            .getOrElse { return Pair(false, "verify failed: ${it.message}") }
        return if (code == 0) Pair(true, "Verified OK") else Pair(false, "verify exit $code")
    }

    /** Deletes chunks no applied manifest references. */
    fun gcChunks(ctx: Context): Int {
        val referenced = HashSet<String>()
        for (file in manifestsDir(ctx).listFiles().orEmpty()) {
            HaReplicationCore.parseManifest(runCatching { file.readText() }.getOrNull())
                ?.files?.values?.forEach { entry -> entry.chunks.forEach { referenced.add(it.hash) } }
        }
        return store(ctx).gc(referenced)
    }

    private fun encode(value: String): String =
        java.net.URLEncoder.encode(value, "UTF-8")
}