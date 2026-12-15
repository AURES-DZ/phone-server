package dev.phoneserver

/**
 * Hermetic sandbox restore drill for cloud backups (wave 19, ROADMAP "Cloud backup
 * targets" acceptance: a SHA-256 manifest verified on drill, recording verified/error
 * counts — any recovery error fails the drill visibly). One run proves the full
 * seal -> store -> fetch -> open -> verify loop against a [WebDavTransport] seam with
 * NO network and NO device: production wiring later points the same code at the real
 * WebDAV transport, while tests point it at an in-memory fake with corruption hooks.
 *
 * Fidelity to the shipped WebDAV leg is by construction, not by copy: the object the
 * drill stores is exactly what [WebDavCloudClient.uploadSealed] / [WebDavCloudSync.sync]
 * store — [WebDavCloudClient.sourceKey] naming (a `finishScheduledBackup` dest name
 * such as `backup-<ts>.psbackup` becomes `backup-<ts>.psbackup.sealed`),
 * [WebDavCloudClient.containerBytes] (seal-header JSON line + ciphertext),
 * [WebDavCloudClient.metaJsonText] sidecar at [WebDavCloudClient.metaKey], container
 * PUT first and sidecar second — and sealing/opening is [CloudBackupCore]'s
 * passphrase format throughout. No Android, no network in this file: the transport
 * interface is the only seam, so the drill runs as a plain JVM unit test.
 *
 * Steps run in order and stop at the first failure (later steps are absent from the
 * report, so a failed drill can never be read as having produced plaintext):
 * validate-inputs, ensure-collection, seal, store-container, store-sidecar,
 * fetch-container, fetch-sidecar, verify-container, open, verify-plain.
 *
 * Verdict rules: PASS only on a byte-identical round-trip (fetched container
 * SHA-256 == the sealed container's, sidecar consistent with it, opened plaintext
 * size + SHA-256 == the expected plain digest). Everything else fails closed with
 * [Report.reason] naming the failing step's code: corrupt ciphertext is attributed
 * at verify-container (the drill's own sealed hash is ground truth, so a flipped
 * container byte and a tampered sidecar hash are told apart), a truncated fetch is
 * TRUNCATED before any hash is judged, a missing container is MISSING_OBJECT, and
 * an open failure on hash-verified bytes is OPEN_FAILED (wrong passphrase / AAD
 * mismatch — tampering is already ruled out by then). The report never carries
 * plaintext or passphrase material; [Report.remoteObject] turns a PASS into the
 * manifest entry the retention planner protects as the newest good copy.
 *
 * The scheduled/device drill (real Drive/WebDAV round-trip onto a spare profile,
 * a ServerService trigger behind settings, audit/metric counts) is follow-up
 * wiring on this same [run] — it deliberately does not land here.
 */
object CloudRestoreDrill {

    enum class Verdict { PASS, FAIL }

    // Step names, in run order (pinned as literals by CloudRestoreDrillTest).
    const val STEP_VALIDATE = "validate-inputs"
    const val STEP_ENSURE = "ensure-collection"
    const val STEP_SEAL = "seal"
    const val STEP_STORE_CONTAINER = "store-container"
    const val STEP_STORE_SIDECAR = "store-sidecar"
    const val STEP_FETCH_CONTAINER = "fetch-container"
    const val STEP_FETCH_SIDECAR = "fetch-sidecar"
    const val STEP_VERIFY_CONTAINER = "verify-container"
    const val STEP_OPEN = "open"
    const val STEP_VERIFY_PLAIN = "verify-plain"

    // Step detail codes (OK on success; the failing step's code is also Report.reason).
    const val OK = "OK"
    const val INVALID_INPUT = "INVALID_INPUT"
    const val TRANSPORT_ERROR = "TRANSPORT_ERROR"
    const val SEAL_FAILED = "SEAL_FAILED"
    const val STORE_FAILED = "STORE_FAILED"
    const val MISSING_OBJECT = "MISSING_OBJECT"
    const val TRUNCATED = "TRUNCATED"
    const val SIZE_MISMATCH = "SIZE_MISMATCH"
    const val SIDECAR_MISSING = "SIDECAR_MISSING"
    const val SIDECAR_INVALID = "SIDECAR_INVALID"
    const val SIDECAR_KEY_MISMATCH = "SIDECAR_KEY_MISMATCH"
    const val SIDECAR_HASH_MISMATCH = "SIDECAR_HASH_MISMATCH"
    const val CONTAINER_HASH_MISMATCH = "CONTAINER_HASH_MISMATCH"
    const val CONTAINER_INVALID = "CONTAINER_INVALID"
    const val OPEN_FAILED = "OPEN_FAILED"
    const val PLAIN_SIZE_MISMATCH = "PLAIN_SIZE_MISMATCH"
    const val PLAIN_HASH_MISMATCH = "PLAIN_HASH_MISMATCH"

    /**
     * Fetch cap for the drilled container when the caller does not raise it: the same
     * 16 MiB bound the WebDAV sync leg uses for its post-upload download verification.
     * A larger drill backup must pass a larger [run] cap explicitly — the fetch fails
     * closed (TRANSPORT_ERROR) rather than truncating silently.
     */
    const val DEFAULT_DOWNLOAD_CAP_BYTES: Long = WebDavCloudClient.DEFAULT_VERIFY_DOWNLOAD_CAP_BYTES

    data class Step(val name: String, val ok: Boolean, val detailCode: String)

    /**
     * One drill outcome. [reason] is OK on PASS and the failing step's detail code
     * otherwise. [key]/[containerSize]/[containerSha256] describe the drilled sealed
     * object (null/0/"" when validation stopped the run before sealing);
     * [plainSha256] is the expected plaintext digest the open was verified against.
     */
    data class Report(
        val verdict: Verdict,
        val reason: String,
        val steps: List<Step>,
        val key: String?,
        val containerSize: Long,
        val containerSha256: String,
        val plainSha256: String,
        val createdAt: Long,
    ) {
        fun step(name: String): Step? = steps.firstOrNull { it.name == name }

        /** The drilled copy as a manifest entry — non-null only on PASS, for retention plans. */
        fun remoteObject(): CloudBackupCore.RemoteObject? =
            if (verdict == Verdict.PASS && !key.isNullOrBlank() && CloudBackupCore.isSha256Hex(containerSha256)) {
                CloudBackupCore.RemoteObject(key!!, containerSize, containerSha256, createdAt, true)
            } else {
                null
            }
    }

    /**
     * Runs one full drill: seals [plain] under [passphrase] for [target], stores the
     * container + sidecar through [transport] exactly as the WebDAV client does,
     * fetches both back under caps, opens with [openPassphrase] (defaults to the seal
     * passphrase; tests pass a wrong one to prove the fail-closed path), and verifies
     * the opened bytes against [expectedPlainSha256] (derived from [plain] when the
     * caller omits it — the `finishScheduledBackup` producer always knows it).
     * [sourceName] is the scheduled-backup dest name (`backup-<ts>.psbackup`); the
     * object key is [WebDavCloudClient.sourceKey] of it. [salt]/[nonce]/[kdfIterations]
     * are injectable for deterministic tests, as in the sync leg. Never throws for
     * transport/crypto failures — those are FAIL reports; only caller contract
     * violations detectable up front (bad inputs) also report FAIL, at validate-inputs.
     */
    fun run(
        transport: WebDavTransport,
        target: CloudBackupCore.Target,
        sourceName: String,
        plain: ByteArray,
        passphrase: CharArray,
        expectedPlainSha256: String = CloudBackupCore.sha256Hex(plain),
        openPassphrase: CharArray = passphrase,
        now: Long = System.currentTimeMillis(),
        keyVersion: Int = 1,
        kdfIterations: Int = CloudBackupCore.KDF_ITERATIONS,
        salt: ByteArray = CloudBackupCore.newSalt(),
        nonce: ByteArray = CloudBackupCore.newNonce(),
        downloadCapBytes: Long = DEFAULT_DOWNLOAD_CAP_BYTES,
        sidecarCapBytes: Long = WebDavCloudClient.META_CAP_BYTES,
        log: (String) -> Unit = {},
    ): Report {
        val steps = mutableListOf<Step>()
        val targetId = target.id.trim()
        val expectedPlain = expectedPlainSha256.trim().lowercase()

        fun logLine(line: String) = log(CloudBackupCore.sanitizeLogLine(line))

        fun finish(
            verdict: Verdict,
            reason: String,
            key: String?,
            containerSize: Long,
            containerSha256: String,
        ): Report {
            val report = Report(verdict, reason, steps.toList(), key, containerSize, containerSha256, expectedPlain, now)
            logLine("Cloud restore drill $targetId: ${verdict.name} ($reason)${key?.let { " key=$it" }.orEmpty()}")
            return report
        }

        fun fail(step: String, code: String, key: String?, containerSize: Long, containerSha256: String): Report {
            steps += Step(step, false, code)
            return finish(Verdict.FAIL, code, key, containerSize, containerSha256)
        }

        fun pass(step: String) {
            steps += Step(step, true, OK)
        }

        // --- validate-inputs ---------------------------------------------------------------
        if (targetId.isEmpty()) return fail(STEP_VALIDATE, INVALID_INPUT, null, 0L, "")
        val objectKey = WebDavCloudClient.sourceKey(sourceName)
            ?: return fail(STEP_VALIDATE, INVALID_INPUT, null, 0L, "")
        if (passphrase.isEmpty()) return fail(STEP_VALIDATE, INVALID_INPUT, objectKey, 0L, "")
        if (!CloudBackupCore.isSha256Hex(expectedPlain)) return fail(STEP_VALIDATE, INVALID_INPUT, objectKey, 0L, "")
        if (salt.size != CloudBackupCore.SALT_LENGTH || nonce.size != CloudBackupCore.NONCE_LENGTH) {
            return fail(STEP_VALIDATE, INVALID_INPUT, objectKey, 0L, "")
        }
        if (kdfIterations !in 1..CloudBackupCore.KDF_ITERATIONS_MAX) {
            return fail(STEP_VALIDATE, INVALID_INPUT, objectKey, 0L, "")
        }
        if (downloadCapBytes <= 0L || sidecarCapBytes <= 0L) {
            return fail(STEP_VALIDATE, INVALID_INPUT, objectKey, 0L, "")
        }
        pass(STEP_VALIDATE)

        // --- ensure-collection + seal --------------------------------------------------------
        try {
            transport.ensureCollection()
        } catch (_: Exception) {
            return fail(STEP_ENSURE, TRANSPORT_ERROR, objectKey, 0L, "")
        }
        pass(STEP_ENSURE)

        val sealed = try {
            CloudBackupCore.sealWithPassphrase(
                String(passphrase), targetId, objectKey, plain, keyVersion, kdfIterations, salt, nonce,
            )
        } catch (_: Exception) {
            return fail(STEP_SEAL, SEAL_FAILED, objectKey, 0L, "")
        }
        pass(STEP_SEAL)
        val container = WebDavCloudClient.containerBytes(sealed)
        val containerSize = container.size.toLong()
        val containerSha256 = CloudBackupCore.sha256Hex(container)

        // --- store: container first, sidecar second (the client's upload order) --------------
        try {
            transport.putObject(objectKey, container)
        } catch (_: Exception) {
            return fail(STEP_STORE_CONTAINER, STORE_FAILED, objectKey, containerSize, containerSha256)
        }
        pass(STEP_STORE_CONTAINER)

        val metaText = WebDavCloudClient.metaJsonText(objectKey, container, expectedPlain, now, sealed.header)
        try {
            transport.putObject(
                WebDavCloudClient.metaKey(objectKey), metaText.toByteArray(Charsets.UTF_8),
            )
        } catch (_: Exception) {
            return fail(STEP_STORE_SIDECAR, STORE_FAILED, objectKey, containerSize, containerSha256)
        }
        pass(STEP_STORE_SIDECAR)

        // --- fetch the container back under cap; size is judged before any hash ----------------
        val fetchedResult: ByteArray? = try {
            transport.getObject(objectKey, downloadCapBytes)
        } catch (_: Exception) {
            return fail(STEP_FETCH_CONTAINER, TRANSPORT_ERROR, objectKey, containerSize, containerSha256)
        }
        val fetched = fetchedResult
            ?: return fail(STEP_FETCH_CONTAINER, MISSING_OBJECT, objectKey, containerSize, containerSha256)
        if (fetched.size.toLong() < containerSize) {
            return fail(STEP_FETCH_CONTAINER, TRUNCATED, objectKey, containerSize, containerSha256)
        }
        if (fetched.size.toLong() > containerSize) {
            return fail(STEP_FETCH_CONTAINER, SIZE_MISMATCH, objectKey, containerSize, containerSha256)
        }
        pass(STEP_FETCH_CONTAINER)

        // --- fetch + parse the sidecar ---------------------------------------------------------
        val metaKey = WebDavCloudClient.metaKey(objectKey)
        val metaBytesResult: ByteArray? = try {
            transport.getObject(metaKey, sidecarCapBytes)
        } catch (_: Exception) {
            return fail(STEP_FETCH_SIDECAR, TRANSPORT_ERROR, objectKey, containerSize, containerSha256)
        }
        val metaBytes = metaBytesResult
            ?: return fail(STEP_FETCH_SIDECAR, SIDECAR_MISSING, objectKey, containerSize, containerSha256)
        val meta = WebDavCloudClient.metaFromJsonBytes(metaBytes)
            ?: return fail(STEP_FETCH_SIDECAR, SIDECAR_INVALID, objectKey, containerSize, containerSha256)
        if (meta.key != objectKey) {
            return fail(STEP_FETCH_SIDECAR, SIDECAR_KEY_MISMATCH, objectKey, containerSize, containerSha256)
        }
        pass(STEP_FETCH_SIDECAR)

        // --- verify-container: attribute corruption against the locally sealed ground truth -----
        // Sidecar fields that disagree with what was sealed are sidecar tampering; a fetched
        // hash that disagrees with the sealed container is container corruption (bit-rot),
        // even if the sidecar was rewritten to match the corrupt bytes.
        val fetchedSha256 = CloudBackupCore.sha256Hex(fetched)
        when {
            meta.size != containerSize ->
                return fail(STEP_VERIFY_CONTAINER, SIDECAR_HASH_MISMATCH, objectKey, containerSize, containerSha256)
            meta.plainSha256 != expectedPlain ->
                return fail(STEP_VERIFY_CONTAINER, SIDECAR_HASH_MISMATCH, objectKey, containerSize, containerSha256)
            meta.header != null && meta.header != sealed.header ->
                return fail(STEP_VERIFY_CONTAINER, SIDECAR_HASH_MISMATCH, objectKey, containerSize, containerSha256)
            fetchedSha256 != containerSha256 ->
                return fail(STEP_VERIFY_CONTAINER, CONTAINER_HASH_MISMATCH, objectKey, containerSize, containerSha256)
            meta.sha256 != containerSha256 ->
                return fail(STEP_VERIFY_CONTAINER, SIDECAR_HASH_MISMATCH, objectKey, containerSize, containerSha256)
        }
        pass(STEP_VERIFY_CONTAINER)

        // --- open: hash-verified bytes, so a failure here is passphrase/AAD, never tamper --------
        val parsed = WebDavCloudClient.parseContainer(fetched)
            ?: return fail(STEP_OPEN, CONTAINER_INVALID, objectKey, containerSize, containerSha256)
        val openedResult: ByteArray? = try {
            CloudBackupCore.openWithPassphrase(String(openPassphrase), targetId, objectKey, parsed)
        } catch (_: Exception) {
            null
        }
        val opened = openedResult
            ?: return fail(STEP_OPEN, OPEN_FAILED, objectKey, containerSize, containerSha256)
        pass(STEP_OPEN)

        // --- verify-plain: byte-identical round-trip, or the drill failed -----------------------
        if (opened.size != plain.size) {
            return fail(STEP_VERIFY_PLAIN, PLAIN_SIZE_MISMATCH, objectKey, containerSize, containerSha256)
        }
        if (CloudBackupCore.sha256Hex(opened) != expectedPlain) {
            return fail(STEP_VERIFY_PLAIN, PLAIN_HASH_MISMATCH, objectKey, containerSize, containerSha256)
        }
        pass(STEP_VERIFY_PLAIN)

        return finish(Verdict.PASS, OK, objectKey, containerSize, containerSha256)
    }
}
