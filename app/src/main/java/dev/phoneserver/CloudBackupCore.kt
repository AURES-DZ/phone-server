package dev.phoneserver

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Pure model and decisions for cloud backup targets (ROADMAP TASK-002-16, wave 16):
 * the rclone-style destination config, the per-destination retention planner that can
 * never prune the last good copy, SHA-256 manifest verdicts, the client-side
 * AES-256-GCM sealing format under a user-held passphrase, the resumable-upload chunk
 * plan, and the per-destination health verdict. No network, no Android, no storage:
 * the follow-up wave wires these pure decisions to Drive/WebDAV/S3 clients,
 * SecretStore-held credentials, and the scheduled-backup finish path in ServerService.
 *
 * Invariants pinned by CloudBackupCoreTest:
 * - The newest COMPLETE, well-formed remote copy is never in a delete plan, whatever
 *   the policy asks for; an incomplete newest copy protects nothing.
 * - Corrupt (malformed-hash) or incomplete remote objects are quarantined in the
 *   plan, never silently deleted.
 * - A sealed blob is bound by GCM associated data to its target id, backup key, key
 *   version, KDF iteration count, salt and nonce, so it cannot be transplanted
 *   between targets or edited undetected; wrong passphrase and tampering fail closed.
 * - Resume-state merges fail closed on any key/size/chunk-size disagreement.
 */
object CloudBackupCore {

    // --- destinations ---------------------------------------------------------------------

    enum class Kind { DRIVE, WEBDAV, S3 }

    /**
     * One cloud destination. [endpoint] is the WebDAV base URL or S3 endpoint (blank
     * for S3 means the provider default; MinIO always sets one). [bucket] is the S3
     * bucket, [prefix] a key prefix inside a WebDAV/S3 destination, and [remoteRoot]
     * the Drive folder. [allowInsecureLoopback] is the explicit opt-in that permits a
     * plain-http endpoint on a loopback host only (a local MinIO/WebDAV on this phone).
     * Credentials are NEVER part of this record: they live in SecretStore under
     * [credentialSecretName] and are only referenced, never carried, here.
     */
    data class Target(
        val id: String,
        val kind: Kind,
        val label: String = "",
        val endpoint: String = "",
        val bucket: String = "",
        val prefix: String = "",
        val remoteRoot: String = "",
        val allowInsecureLoopback: Boolean = false,
    )

    // Validation error codes returned by [targetErrors] (empty list = valid).
    const val ERR_ID = "ID_INVALID"
    const val ERR_LABEL = "LABEL_INVALID"
    const val ERR_ENDPOINT_REQUIRED = "ENDPOINT_REQUIRED"
    const val ERR_ENDPOINT_FORBIDDEN = "ENDPOINT_FORBIDDEN"
    const val ERR_ENDPOINT_URL = "ENDPOINT_INVALID_URL"
    const val ERR_ENDPOINT_SCHEME = "ENDPOINT_NOT_HTTPS"
    const val ERR_BUCKET_REQUIRED = "BUCKET_REQUIRED"
    const val ERR_BUCKET_FORBIDDEN = "BUCKET_FORBIDDEN"
    const val ERR_BUCKET_NAME = "BUCKET_INVALID_NAME"
    const val ERR_PATH = "PATH_INVALID"

    private val ID_RE = Regex("^[a-z0-9][a-z0-9_-]{0,47}$")
    private val BUCKET_RE = Regex("^[a-z0-9][a-z0-9.-]{1,61}[a-z0-9]$")

    fun isValidId(id: String): Boolean = ID_RE.matches(id.trim())

    private fun isLoopbackHost(host: String): Boolean {
        val h = host.trim().lowercase().removeSurrounding("[", "]")
        return h == "localhost" || h == "127.0.0.1" || h == "::1"
    }

    private fun pathOk(p: String): Boolean {
        if (p.length > 512) return false
        if (p.any { it.code < 0x20 || it.code == 0x7f || it == '\\' }) return false
        return p.split('/').none { it == ".." }
    }

    /**
     * Mirror of the AWS bucket rules we enforce minimally: 3-63 chars of lowercase
     * letters, digits, hyphens and dots, starting and ending alphanumeric, no
     * consecutive dots, and not formatted like an IP address.
     */
    fun isValidBucket(bucket: String): Boolean {
        val b = bucket.trim()
        if (!BUCKET_RE.matches(b) || b.contains("..")) return false
        if (b.matches(Regex("^\\d+\\.\\d+\\.\\d+\\.\\d+$"))) return false
        return true
    }

    /**
     * Every reason [t] is not a usable destination, as [ERR_*] codes (empty = valid).
     * Remote kinds require https; plain http is accepted only for a loopback host
     * when the target explicitly sets [Target.allowInsecureLoopback]. Endpoints with
     * embedded userinfo are rejected (credentials belong in SecretStore, never a URL).
     */
    fun targetErrors(t: Target): List<String> {
        val errs = mutableListOf<String>()
        if (!isValidId(t.id)) errs += ERR_ID
        if (t.label.length > 80) errs += ERR_LABEL
        val endpoint = t.endpoint.trim()
        when (t.kind) {
            Kind.DRIVE -> {
                if (endpoint.isNotEmpty()) errs += ERR_ENDPOINT_FORBIDDEN
                if (t.bucket.isNotBlank()) errs += ERR_BUCKET_FORBIDDEN
            }
            Kind.WEBDAV -> {
                if (endpoint.isEmpty()) errs += ERR_ENDPOINT_REQUIRED
                if (t.bucket.isNotBlank()) errs += ERR_BUCKET_FORBIDDEN
            }
            Kind.S3 -> {
                if (t.bucket.isBlank()) errs += ERR_BUCKET_REQUIRED
                else if (!isValidBucket(t.bucket)) errs += ERR_BUCKET_NAME
            }
        }
        if (endpoint.isNotEmpty()) {
            if (endpoint.any { it.code <= 0x20 || it.code == 0x7f }) {
                errs += ERR_ENDPOINT_URL
            } else {
                val uri = try { URI(endpoint) } catch (_: Exception) { null }
                val host = uri?.host
                if (uri == null || host == null || host.isBlank()) {
                    errs += ERR_ENDPOINT_URL
                } else {
                    val scheme = uri.scheme?.lowercase().orEmpty()
                    val loopbackHttp = scheme == "http" && t.allowInsecureLoopback && isLoopbackHost(host)
                    if (scheme != "https" && !loopbackHttp) errs += ERR_ENDPOINT_SCHEME
                    if (uri.userInfo != null) errs += ERR_ENDPOINT_URL
                    if (uri.fragment != null) errs += ERR_ENDPOINT_URL
                }
            }
        }
        if (!pathOk(t.prefix) || !pathOk(t.remoteRoot)) errs += ERR_PATH
        return errs
    }

    fun isValidTarget(t: Target): Boolean = targetErrors(t).isEmpty()

    /**
     * The SecretStore name under which this target's credential is held by the wiring
     * wave (Drive OAuth token, WebDAV password, or S3 secret key). The pure core only
     * names the slot; the secret value never appears in a Target, a log line, or JSON.
     */
    fun credentialSecretName(targetId: String): String = "cloudBackup.$targetId.credential"

    fun targetToJson(t: Target): JSONObject = JSONObject()
        .put("id", t.id.trim())
        .put("kind", t.kind.name)
        .put("label", t.label.trim())
        .put("endpoint", t.endpoint.trim())
        .put("bucket", t.bucket.trim())
        .put("prefix", t.prefix.trim())
        .put("remoteRoot", t.remoteRoot.trim())
        .put("allowInsecureLoopback", t.allowInsecureLoopback)

    /**
     * Tolerant parse: unknown/absent optional fields default blank, kind is
     * case-insensitive, and anything without a usable id or a known kind is null
     * (fail closed). Validity is a separate question — see [targetErrors].
     */
    fun targetFromJson(o: JSONObject?): Target? {
        if (o == null) return null
        return try {
            val id = o.optString("id").trim()
            if (id.isEmpty()) return null
            val kind = Kind.values().firstOrNull { it.name.equals(o.optString("kind").trim(), ignoreCase = true) }
                ?: return null
            Target(
                id = id,
                kind = kind,
                label = o.optString("label").trim(),
                endpoint = o.optString("endpoint").trim(),
                bucket = o.optString("bucket").trim(),
                prefix = o.optString("prefix").trim(),
                remoteRoot = o.optString("remoteRoot").trim(),
                allowInsecureLoopback = o.optBoolean("allowInsecureLoopback", false),
            )
        } catch (_: Exception) { null }
    }

    fun targetsToJson(targets: List<Target>): JSONArray = JSONArray().apply {
        targets.forEach { put(targetToJson(it)) }
    }

    /** The valid targets in [arr], in order; malformed items are skipped, never thrown on. */
    fun targetsFromJsonArray(arr: JSONArray?): List<Target> {
        if (arr == null) return emptyList()
        val out = mutableListOf<Target>()
        for (i in 0 until arr.length()) {
            try { targetFromJson(arr.optJSONObject(i))?.let { out += it } } catch (_: Exception) { /* skip */ }
        }
        return out
    }

    fun targetsFromJsonText(text: String?): List<Target> {
        if (text.isNullOrBlank()) return emptyList()
        return try { targetsFromJsonArray(JSONArray(text)) } catch (_: Exception) { emptyList() }
    }

    /** Log/audit-safe rendering of a line destined for Jobs/audit: masks secret-shaped values. */
    fun sanitizeLogLine(line: String): String = AuditCore.redact(line)

    // --- manifest verification -------------------------------------------------------------

    /** One remote object as the destination's listing/manifest reports it. */
    data class RemoteObject(
        val key: String,
        val size: Long,
        val sha256: String,
        val createdAt: Long,
        val complete: Boolean,
    )

    enum class ManifestVerdict { OK, MISSING_REMOTE, SIZE_MISMATCH, HASH_MISMATCH, INCOMPLETE }

    data class EntryVerdict(val key: String, val verdict: ManifestVerdict)

    fun isSha256Hex(s: String): Boolean {
        val h = s.trim().lowercase()
        return h.length == 64 && h.all { it in '0'..'9' || it in 'a'..'f' }
    }

    /**
     * The verdict for one manifest [expected] entry against what the remote actually
     * holds ([remote], null when absent). Order is deliberate: absence, then
     * incompleteness (a half-uploaded object is neither size- nor hash-judgeable),
     * then size, then the SHA-256 hex. Case-insensitive on the digest.
     */
    fun verifyEntry(expected: RemoteObject, remote: RemoteObject?): ManifestVerdict {
        if (remote == null) return ManifestVerdict.MISSING_REMOTE
        if (!expected.complete || !remote.complete) return ManifestVerdict.INCOMPLETE
        if (expected.size < 0 || remote.size != expected.size) return ManifestVerdict.SIZE_MISMATCH
        if (!isSha256Hex(expected.sha256) || !isSha256Hex(remote.sha256)) return ManifestVerdict.HASH_MISMATCH
        if (!expected.sha256.trim().equals(remote.sha256.trim(), ignoreCase = true)) return ManifestVerdict.HASH_MISMATCH
        return ManifestVerdict.OK
    }

    /** One verdict per expected entry, in expected order. Pure; never throws. */
    fun verifyManifest(expected: List<RemoteObject>, remote: List<RemoteObject>): List<EntryVerdict> {
        val byKey = HashMap<String, RemoteObject>()
        for (r in remote) if (r.key !in byKey) byKey[r.key] = r
        return expected.map { EntryVerdict(it.key, verifyEntry(it, byKey[it.key])) }
    }

    fun remoteToJson(r: RemoteObject): JSONObject = JSONObject()
        .put("key", r.key)
        .put("size", r.size)
        .put("sha256", r.sha256.trim().lowercase())
        .put("createdAt", r.createdAt)
        .put("complete", r.complete)

    fun remoteFromJson(o: JSONObject?): RemoteObject? {
        if (o == null) return null
        return try {
            val key = o.optString("key").trim()
            if (key.isEmpty()) return null
            RemoteObject(
                key = key,
                size = o.optLong("size", -1L),
                sha256 = o.optString("sha256").trim().lowercase(),
                createdAt = o.optLong("createdAt", 0L),
                complete = o.optBoolean("complete", false),
            )
        } catch (_: Exception) { null }
    }

    // --- retention planner (never deletes the last good copy) ------------------------------

    /** The new sealed backup about to be uploaded, as its manifest entry. */
    data class NewBackup(
        val key: String,
        val size: Long,
        val sha256: String,
        val at: Long,
        val complete: Boolean = true,
    ) {
        fun asRemote(): RemoteObject = RemoteObject(key, size, sha256.trim().lowercase(), at, complete)
    }

    /**
     * Per-destination retention: the newest [keepLastNGood] good copies, plus the GFS
     * bands (one per day for [keepDailyDays], then one per week for [keepWeeklyWeeks],
     * then one per 30 days for [keepMonthlyMonths]) measured from the newest good copy.
     * Negative values behave as zero. The hard rule overrides all of it: the newest
     * good copy is always protected.
     */
    data class RetentionPolicy(
        val keepLastNGood: Int = 3,
        val keepDailyDays: Int = 7,
        val keepWeeklyWeeks: Int = 4,
        val keepMonthlyMonths: Int = 3,
    )

    /**
     * What the uploader should do: upload the new backup (when it is complete,
     * well-formed, and not already the remote good copy under its key), delete the
     * prunable good copies oldest-first, keep [protected] good copies newest-first,
     * and leave [quarantined] objects untouched for an operator to inspect.
     */
    data class RetentionPlan(
        val uploads: List<NewBackup>,
        val deletes: List<RemoteObject>,
        val protected: List<RemoteObject>,
        val quarantined: List<RemoteObject>,
    )

    private fun isGoodRemote(r: RemoteObject): Boolean =
        r.complete && r.size >= 0 && isSha256Hex(r.sha256)

    /**
     * Plans one scheduled run: [existing] is the destination's current manifest,
     * [fresh] the new sealed backup, [now] the planner's clock (epoch millis).
     *
     * "Good" means a complete remote object with a well-formed SHA-256 and a
     * non-negative size (full remote verification is [verifyManifest]'s job, run
     * before planning). The effective good set is the existing good copies plus the
     * fresh backup when it is good and not already present under its key. Protected
     * is the union of the newest [RetentionPolicy.keepLastNGood] effective good
     * copies, the GFS bands from [BackupScheduleCore.retentionKeep], and always the
     * single newest effective good copy — so a one-copy destination, an aggressive
     * keep-nothing policy, or an incomplete fresh backup can never prune the last
     * good copy off the phone's only off-phone destination.
     *
     * Incomplete and corrupt (malformed-hash) existing objects are quarantined, never
     * deleted: the planner cannot prove they are finished, garbage, rather than a
     * half-finished upload a resume might still complete, and deleting evidence of
     * corruption silently would hide exactly the failure the health card must show.
     */
    fun planRetention(existing: List<RemoteObject>, fresh: NewBackup, policy: RetentionPolicy, now: Long): RetentionPlan {
        fun freshGood(): Boolean = fresh.complete && fresh.size >= 0 && isSha256Hex(fresh.sha256) && fresh.key.isNotBlank()

        val goodExisting = existing.filter { isGoodRemote(it) }
        val quarantinedExisting = existing.filter { !isGoodRemote(it) }

        val freshRemote = fresh.asRemote()
        val alreadyThere = goodExisting.any { it.key == fresh.key }
        val uploads = if (freshGood() && !alreadyThere) listOf(fresh) else emptyList()

        val effectiveGood = (if (freshGood() && !alreadyThere) goodExisting + freshRemote else goodExisting)
            .sortedWith(compareByDescending<RemoteObject> { it.createdAt }.thenByDescending { it.key })

        if (effectiveGood.isEmpty()) {
            // Nothing good anywhere: delete nothing, quarantine everything we saw,
            // and (if the fresh backup itself is bad) quarantine it too.
            val q = quarantinedExisting.toMutableList()
            if (!freshGood()) q += freshRemote
            return RetentionPlan(uploads, emptyList(), emptyList(), q)
        }

        val keepKeys = LinkedHashSet<String>()
        // Hard rule first: the newest good copy is untouchable, whatever the policy says.
        keepKeys += effectiveGood.first().key
        val n = policy.keepLastNGood.coerceAtLeast(0)
        effectiveGood.take(n).forEach { keepKeys += it.key }
        val gfsKeep = BackupScheduleCore.retentionKeep(
            effectiveGood.map { it.createdAt },
            now,
            policy.keepDailyDays.coerceAtLeast(0),
            policy.keepWeeklyWeeks.coerceAtLeast(0),
            policy.keepMonthlyMonths.coerceAtLeast(0),
        )
        effectiveGood.filter { it.createdAt in gfsKeep }.forEach { keepKeys += it.key }

        val protectedCopies = effectiveGood.filter { it.key in keepKeys }
        val deletes = effectiveGood.filter { it.key !in keepKeys }.sortedBy { it.createdAt }
        // A bad fresh backup is quarantined evidence, never uploaded and never a deleter.
        val quarantined = if (freshGood()) quarantinedExisting else quarantinedExisting + freshRemote
        return RetentionPlan(uploads, deletes, protectedCopies, quarantined)
    }

    // --- client-side sealing (AES-256-GCM under a user passphrase) --------------------------

    const val HEADER_VERSION = 1
    /** PBKDF2-HMAC-SHA256 iterations for new seals (OWASP 2023 guidance for this PRF). */
    const val KDF_ITERATIONS = 600_000
    /** Upper bound accepted when parsing a stored header (DoS guard on hostile headers). */
    const val KDF_ITERATIONS_MAX = 5_000_000
    const val SALT_LENGTH = 16
    const val KEY_LENGTH = 32
    const val NONCE_LENGTH = 12
    const val TAG_BITS = 128

    /**
     * Per-copy sealing header as recorded in the generation manifest: everything
     * needed to re-derive the key and authenticate the blob, never the key itself.
     */
    data class SealHeader(
        val headerVersion: Int = HEADER_VERSION,
        val keyVersion: Int,
        val kdfIterations: Int = KDF_ITERATIONS,
        val kdfSaltB64: String,
        val nonceB64: String,
    )

    /** A sealed backup object: its [header] plus the AES-GCM ciphertext (tag appended). */
    data class SealedCopy(val header: SealHeader, val ciphertext: ByteArray) {
        // ByteArray needs value semantics for tests/callers comparing copies.
        override fun equals(other: Any?): Boolean =
            other is SealedCopy && header == other.header && ciphertext.contentEquals(other.ciphertext)
        override fun hashCode(): Int = 31 * header.hashCode() + ciphertext.contentHashCode()
    }

    fun newSalt(random: SecureRandom = SecureRandom()): ByteArray =
        ByteArray(SALT_LENGTH).also { random.nextBytes(it) }

    fun newNonce(random: SecureRandom = SecureRandom()): ByteArray =
        ByteArray(NONCE_LENGTH).also { random.nextBytes(it) }

    /**
     * PBKDF2-HMAC-SHA256 over the passphrase's characters
     * ([PBEKeySpec] encodes each char's low byte, the standard Java behaviour; the
     * pinned test vectors use ASCII passphrases, where this is unambiguous).
     * [iterations] is a parameter so stored headers with older counts keep working;
     * new seals always use [KDF_ITERATIONS].
     */
    fun deriveKey(passphrase: String, salt: ByteArray, iterations: Int = KDF_ITERATIONS): ByteArray {
        require(salt.isNotEmpty()) { "salt must not be empty" }
        require(iterations in 1..KDF_ITERATIONS_MAX) { "iterations out of range: $iterations" }
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, iterations, KEY_LENGTH * 8)
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    /**
     * The GCM associated data binding a sealed copy to its destination and manifest
     * slot: `ps-cloud-backup/v1|target=<id>|key=<backupKey>|kv=<keyVersion>|iter=<n>|salt=<b64>|nonce=<b64>`.
     * Any change to the target, the backup key, the key version, or the header
     * fields changes the AAD (and, for salt/iterations, the derived key too), so a
     * transplanted or edited blob fails authentication rather than decrypting.
     */
    fun associatedData(targetId: String, backupKey: String, header: SealHeader): ByteArray {
        val canonical = "ps-cloud-backup/v1|target=${targetId.trim()}|key=${backupKey.trim()}" +
            "|kv=${header.keyVersion}|iter=${header.kdfIterations}" +
            "|salt=${header.kdfSaltB64.trim()}|nonce=${header.nonceB64.trim()}"
        return canonical.toByteArray(Charsets.UTF_8)
    }

    private fun b64Decode(s: String): ByteArray? = try {
        Base64.getDecoder().decode(s)
    } catch (_: Exception) { null }

    private fun headerNonce(header: SealHeader): ByteArray? =
        b64Decode(header.nonceB64.trim())?.takeIf { it.size == NONCE_LENGTH }

    private fun headerSalt(header: SealHeader): ByteArray? =
        b64Decode(header.kdfSaltB64.trim())?.takeIf { it.size == SALT_LENGTH }

    /**
     * AES-256-GCM encryption of [plain] under an already-derived [key] (16, 24 or 32
     * bytes; production always derives 32 via [deriveKey]), mirroring the chunk-store
     * cipher in HaReplicationCore: AES/GCM/NoPadding, 12-byte nonce, 128-bit tag.
     * The returned ciphertext includes the GCM tag, as [Cipher.doFinal] produces it.
     */
    fun sealWithKey(key: ByteArray, header: SealHeader, targetId: String, backupKey: String, plain: ByteArray): ByteArray {
        require(key.size == 16 || key.size == 24 || key.size == 32) { "AES key must be 16, 24 or 32 bytes" }
        val nonce = headerNonce(header) ?: throw IllegalArgumentException("header nonce must decode to $NONCE_LENGTH bytes")
        require(header.headerVersion == HEADER_VERSION) { "unsupported header version: ${header.headerVersion}" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, nonce))
        cipher.updateAAD(associatedData(targetId, backupKey, header))
        return cipher.doFinal(plain)
    }

    /**
     * Decryption counterpart of [sealWithKey]. Returns null — never corrupt plaintext —
     * on any failure: wrong key or passphrase, tampered ciphertext or header,
     * transplant to another target/backup key, or a malformed header.
     */
    fun openWithKey(key: ByteArray, header: SealHeader, targetId: String, backupKey: String, ciphertext: ByteArray): ByteArray? {
        if (key.size != 16 && key.size != 24 && key.size != 32) return null
        if (header.headerVersion != HEADER_VERSION) return null
        if (header.kdfIterations !in 1..KDF_ITERATIONS_MAX) return null
        val nonce = headerNonce(header) ?: return null
        if (headerSalt(header) == null) return null
        if (ciphertext.size < TAG_BITS / 8) return null
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, nonce))
            cipher.updateAAD(associatedData(targetId, backupKey, header))
            cipher.doFinal(ciphertext)
        } catch (_: Exception) { null }
    }

    /**
     * Seals [plain] under a key freshly derived from [passphrase] with a per-copy
     * random salt and nonce ([salt]/[nonce] are injectable for tests; production
     * callers leave them null). [keyVersion] is recorded in the header so key
     * rotation re-keys new generations only.
     */
    fun sealWithPassphrase(
        passphrase: String,
        targetId: String,
        backupKey: String,
        plain: ByteArray,
        keyVersion: Int = 1,
        kdfIterations: Int = KDF_ITERATIONS,
        salt: ByteArray = newSalt(),
        nonce: ByteArray = newNonce(),
    ): SealedCopy {
        require(salt.size == SALT_LENGTH) { "salt must be $SALT_LENGTH bytes" }
        require(nonce.size == NONCE_LENGTH) { "nonce must be $NONCE_LENGTH bytes" }
        val header = SealHeader(
            headerVersion = HEADER_VERSION,
            keyVersion = keyVersion,
            kdfIterations = kdfIterations,
            kdfSaltB64 = Base64.getEncoder().encodeToString(salt),
            nonceB64 = Base64.getEncoder().encodeToString(nonce),
        )
        val key = deriveKey(passphrase, salt, kdfIterations)
        try {
            return SealedCopy(header, sealWithKey(key, header, targetId, backupKey, plain))
        } finally {
            key.fill(0)
        }
    }

    /**
     * Opens a copy sealed by [sealWithPassphrase]. Null on wrong passphrase, tamper,
     * transplant, or malformed header — the restore path fails closed with that one
     * named outcome instead of partial plaintext.
     */
    fun openWithPassphrase(
        passphrase: String,
        targetId: String,
        backupKey: String,
        sealed: SealedCopy,
    ): ByteArray? {
        val salt = headerSalt(sealed.header) ?: return null
        val key = try {
            deriveKey(passphrase, salt, sealed.header.kdfIterations)
        } catch (_: Exception) { return null }
        try {
            return openWithKey(key, sealed.header, targetId, backupKey, sealed.ciphertext)
        } finally {
            key.fill(0)
        }
    }

    fun sealHeaderToJson(h: SealHeader): JSONObject = JSONObject()
        .put("headerVersion", h.headerVersion)
        .put("keyVersion", h.keyVersion)
        .put("kdfIterations", h.kdfIterations)
        .put("kdfSaltB64", h.kdfSaltB64.trim())
        .put("nonceB64", h.nonceB64.trim())

    /**
     * Parses a stored seal header tolerantly (missing iterations default to
     * [KDF_ITERATIONS]); null — fail closed — when the version is unsupported, the
     * salt is not [SALT_LENGTH] bytes, the nonce is not [NONCE_LENGTH] bytes, or
     * the iteration count is outside the accepted band.
     */
    fun sealHeaderFromJson(o: JSONObject?): SealHeader? {
        if (o == null) return null
        return try {
            val version = o.optInt("headerVersion", HEADER_VERSION)
            if (version != HEADER_VERSION) return null
            val iterations = o.optInt("kdfIterations", KDF_ITERATIONS)
            if (iterations !in 1..KDF_ITERATIONS_MAX) return null
            val saltB64 = o.optString("kdfSaltB64").trim()
            val nonceB64 = o.optString("nonceB64").trim()
            if (b64Decode(saltB64)?.size != SALT_LENGTH) return null
            if (b64Decode(nonceB64)?.size != NONCE_LENGTH) return null
            SealHeader(version, o.optInt("keyVersion", 1), iterations, saltB64, nonceB64)
        } catch (_: Exception) { null }
    }

    fun sealHeaderFromJsonText(text: String?): SealHeader? {
        if (text.isNullOrBlank()) return null
        return try { sealHeaderFromJson(JSONObject(text)) } catch (_: Exception) { null }
    }

    // --- resumable upload chunks -------------------------------------------------------------

    /** Upload chunk size: 8 MiB (bounded memory per request, resumable at this grain). */
    const val CHUNK_SIZE = 8 * 1024 * 1024

    data class Chunk(val index: Int, val offset: Long, val length: Int)

    /**
     * The chunk plan for an object of [totalSize] bytes at [chunkSize]: consecutive
     * full chunks plus a short tail; a zero-byte object plans no chunks. Throws on a
     * negative size or a non-positive chunk size (programmer errors, not data).
     */
    fun chunkPlan(totalSize: Long, chunkSize: Int = CHUNK_SIZE): List<Chunk> {
        require(totalSize >= 0) { "totalSize must not be negative: $totalSize" }
        require(chunkSize > 0) { "chunkSize must be positive: $chunkSize" }
        if (totalSize == 0L) return emptyList()
        val count = ((totalSize + chunkSize - 1) / chunkSize).toInt()
        return (0 until count).map { i ->
            val offset = i.toLong() * chunkSize
            Chunk(i, offset, minOf(chunkSize.toLong(), totalSize - offset).toInt())
        }
    }

    /**
     * Persisted resume state for one in-flight upload: which chunks the destination
     * has acknowledged complete. Indexes are validated against the plan on every use.
     */
    data class ResumeState(
        val key: String,
        val totalSize: Long,
        val chunkSize: Int = CHUNK_SIZE,
        val completedChunks: Set<Int> = emptySet(),
    )

    // Merge rejection reason codes (the existing state always stands on rejection).
    const val MERGE_OK = "OK"
    const val MERGE_KEY_MISMATCH = "KEY_MISMATCH"
    const val MERGE_SIZE_MISMATCH = "SIZE_MISMATCH"
    const val MERGE_CHUNK_SIZE_MISMATCH = "CHUNK_SIZE_MISMATCH"
    const val MERGE_INDEX_OUT_OF_RANGE = "INDEX_OUT_OF_RANGE"
    const val MERGE_INVALID = "INVALID_STATE"

    data class MergeResult(val state: ResumeState, val accepted: Boolean, val reason: String)

    private fun resumeIndexesValid(state: ResumeState): Boolean {
        if (state.totalSize < 0 || state.chunkSize <= 0 || state.key.isBlank()) return false
        val planned = chunkPlan(state.totalSize, state.chunkSize).size
        return state.completedChunks.all { it in 0 until planned }
    }

    /**
     * Merges a freshly reported [incoming] resume state into [existing]. Acceptance
     * requires agreement on key, total size and chunk size and only in-range chunk
     * indexes; the merged state is the union of completed chunks. Any disagreement
     * is rejected fail-closed: the existing state stands unchanged and [MergeResult.reason]
     * names the conflict, so a stale or foreign progress report can never resurrect
     * chunks the destination never acknowledged.
     */
    fun mergeResume(existing: ResumeState?, incoming: ResumeState): MergeResult {
        if (!resumeIndexesValid(incoming)) {
            return MergeResult(existing ?: incoming, false, MERGE_INDEX_OUT_OF_RANGE
                .takeIf { incoming.totalSize >= 0 && incoming.chunkSize > 0 } ?: MERGE_INVALID)
        }
        if (existing == null) return MergeResult(incoming, true, MERGE_OK)
        if (!resumeIndexesValid(existing)) return MergeResult(existing, false, MERGE_INVALID)
        if (existing.key != incoming.key) return MergeResult(existing, false, MERGE_KEY_MISMATCH)
        if (existing.totalSize != incoming.totalSize) return MergeResult(existing, false, MERGE_SIZE_MISMATCH)
        if (existing.chunkSize != incoming.chunkSize) return MergeResult(existing, false, MERGE_CHUNK_SIZE_MISMATCH)
        return MergeResult(existing.copy(completedChunks = existing.completedChunks + incoming.completedChunks), true, MERGE_OK)
    }

    /**
     * The chunks still to send for [totalSize] under [state], in order; null when the
     * state does not describe this object (size or chunk-size mismatch, out-of-range
     * or negative indexes) — callers must restart the upload rather than guess.
     */
    fun remainingChunks(totalSize: Long, state: ResumeState): List<Chunk>? {
        if (totalSize < 0 || state.totalSize != totalSize || state.chunkSize <= 0) return null
        val plan = chunkPlan(totalSize, state.chunkSize)
        if (!state.completedChunks.all { it in plan.indices }) return null
        return plan.filter { it.index !in state.completedChunks }
    }

    /** True when every planned chunk is complete (trivially true for a zero-byte object). */
    fun resumeComplete(totalSize: Long, state: ResumeState): Boolean =
        remainingChunks(totalSize, state)?.isEmpty() == true

    fun resumeToJson(s: ResumeState): JSONObject = JSONObject()
        .put("key", s.key)
        .put("totalSize", s.totalSize)
        .put("chunkSize", s.chunkSize)
        .put("completedChunks", JSONArray(s.completedChunks.sorted()))

    /** Tolerant parse; null when the state is not even self-consistent. */
    fun resumeFromJson(o: JSONObject?): ResumeState? {
        if (o == null) return null
        return try {
            val key = o.optString("key").trim()
            if (key.isEmpty()) return null
            val totalSize = o.optLong("totalSize", -1L)
            val chunkSize = o.optInt("chunkSize", CHUNK_SIZE)
            val arr = o.optJSONArray("completedChunks") ?: JSONArray()
            val done = sortedSetOf<Int>()
            for (i in 0 until arr.length()) done += arr.optInt(i, -1)
            val state = ResumeState(key, totalSize, chunkSize, done)
            if (resumeIndexesValid(state)) state else null
        } catch (_: Exception) { null }
    }

    // --- per-destination health --------------------------------------------------------------

    enum class ErrorKind { AUTH_EXPIRED, UNREACHABLE, QUOTA, CHECKSUM_MISMATCH, UNKNOWN }

    enum class Health { HEALTHY, DEGRADED, UNREACHABLE, UNKNOWN }

    /** The last upload/drill attempt against one destination, as the ledger records it. */
    data class Attempt(val ok: Boolean, val errorKind: ErrorKind, val at: Long, val consecutiveFailures: Int = 0)

    data class HealthVerdict(val health: Health, val reason: String, val errorKind: ErrorKind?)

    fun errorKindOf(word: String?): ErrorKind = when (word?.trim()?.uppercase()) {
        "AUTH_EXPIRED", "AUTH-EXPIRED", "AUTH" -> ErrorKind.AUTH_EXPIRED
        "UNREACHABLE", "NETWORK", "TIMEOUT", "CONNECTION" -> ErrorKind.UNREACHABLE
        "QUOTA", "QUOTA_EXCEEDED", "NO_SPACE" -> ErrorKind.QUOTA
        "CHECKSUM_MISMATCH", "CHECKSUM", "HASH_MISMATCH" -> ErrorKind.CHECKSUM_MISMATCH
        else -> ErrorKind.UNKNOWN
    }

    /**
     * The dashboard-card/ledger health for one destination from its last attempt:
     * success is healthy; auth-expired, quota and checksum failures are degraded
     * (the destination exists but needs attention); unreachable is unreachable; a
     * destination never attempted is unknown rather than silently assumed fine.
     * Every non-healthy verdict carries the error kind so the card can name it.
     */
    fun healthOf(last: Attempt?): HealthVerdict = when {
        last == null -> HealthVerdict(Health.UNKNOWN, "NEVER_ATTEMPTED", null)
        last.ok -> HealthVerdict(Health.HEALTHY, "OK", null)
        last.errorKind == ErrorKind.UNREACHABLE -> HealthVerdict(Health.UNREACHABLE, "UNREACHABLE", ErrorKind.UNREACHABLE)
        last.errorKind == ErrorKind.AUTH_EXPIRED -> HealthVerdict(Health.DEGRADED, "AUTH_EXPIRED", ErrorKind.AUTH_EXPIRED)
        last.errorKind == ErrorKind.QUOTA -> HealthVerdict(Health.DEGRADED, "QUOTA", ErrorKind.QUOTA)
        last.errorKind == ErrorKind.CHECKSUM_MISMATCH -> HealthVerdict(Health.DEGRADED, "CHECKSUM_MISMATCH", ErrorKind.CHECKSUM_MISMATCH)
        else -> HealthVerdict(Health.DEGRADED, "UNKNOWN_ERROR", ErrorKind.UNKNOWN)
    }

    fun attemptToJson(a: Attempt): JSONObject = JSONObject()
        .put("ok", a.ok)
        .put("errorKind", a.errorKind.name)
        .put("at", a.at)
        .put("consecutiveFailures", a.consecutiveFailures)

    fun attemptFromJson(o: JSONObject?): Attempt? {
        if (o == null) return null
        return try {
            Attempt(
                ok = o.optBoolean("ok", false),
                errorKind = errorKindOf(o.optString("errorKind")),
                at = o.optLong("at", 0L),
                consecutiveFailures = o.optInt("consecutiveFailures", 0).coerceAtLeast(0),
            )
        } catch (_: Exception) { null }
    }

    /** Hex SHA-256 of [data], lowercase — the manifest digest format used throughout. */
    fun sha256Hex(data: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }
}
