package dev.phoneserver

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.ssl.SSLEngines
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.math.BigInteger
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.Principal
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.PKCS8EncodedKeySpec
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLEngineResult
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509ExtendedKeyManager
import javax.net.ssl.X509TrustManager

/**
 * Built-in local ADB bridge: the Android shell behind [LocalAdbCore]'s decisions, mirroring
 * [ShizukuBridge]'s shape (`ready`/`exec`/`status`, same [Result] shape) so `PhoneControl`
 * treats the two shell tiers alike. Default OFF and fail-closed at every step: nothing here
 * enables, pairs or connects unless the on-device enable pref is set and a pairing exists.
 *
 * What is real in this build:
 *
 * - Keypair + self-signed certificate (RSA-2048, SHA256withRSA): generated once and kept in
 *   app-private storage (`filesDir/local-adb/`: `key.pk8`, `cert.der`, `metadata.txt`),
 *   following the `ClusterIdentity` file pattern in `ClusterCore.kt` — DER encoding reuses
 *   that file's `Der` builder, fingerprints use `ClusterIdentity.fingerprint`. The
 *   AndroidKeyStore is used elsewhere in this repo only for AES wrapping keys
 *   (`SecretStore`, `CredentialVault`), never for an asymmetric key, so the RSA key follows
 *   the proven per-device-key precedent instead. Regenerating a lost key resets the stored
 *   pairing record: a new key is new trust, adbd paired the old one.
 * - Discovery: [NsdManager] browse/resolve for `_adb-tls-connect._tcp` (connect) and
 *   `_adb-tls-pairing._tcp` (pairing), mirroring `NetworkDiscovery` (serialized resolves,
 *   multicast lock), feeding [LocalAdbCore.parseCandidates] /
 *   [LocalAdbCore.parsePairingCandidates]. Only `127.0.0.1:<port>`
 *   ([LocalAdbCore.Candidate.target]) is ever dialled; mDNS hosts are never trusted.
 * - TLS (connect): client-certificate `SSLSocket` to loopback, mirroring `ClusterTls`
 *   (extended key manager, TLS 1.3/1.2 filter). The adbd certificate is unpinned
 *   (loopback only) and its fingerprint recorded for status.
 * - TLS (pairing, wave 14): a manual `SSLEngine` handshake over a plain loopback socket
 *   (same SSLContext/KeyManager/Trust pattern as the connect path, so the engine can
 *   present the stored key if adbd asks and accepts adbd's self-signed cert unpinned),
 *   because only an engine exposes the exporter: `SSLEngines.exportKeyingMaterial`
 *   (Android 12/API 31+; minSdk here is 29, so below that pairing fails closed). The
 *   exporter is taken under [Spake2Core.TLS_EXPORTER_LABEL] with a null context, exactly
 *   64 bytes, and only then is [Spake2Core.passwordMaterialForCode] formed.
 * - Pairing exchange (wave 14): over that exporter-backed TLS stream only — SPAKE2_MSG
 *   both ways (client ephemeral seed from [SecureRandom] through [Spake2Core]), then
 *   PeerInfo both ways under the HKDF/GCM keys from [Spake2Core]. The client PeerInfo
 *   carries the stored cert's public key as SubjectPublicKeyInfo DER (see
 *   [pairWithCode] for the encoding uncertainty). `pairedAt` is persisted only after
 *   adbd's type-1 GUID PeerInfo decrypts and parses; every failure feeds
 *   [LocalAdbCore.Event.PAIRING_FAILED] and persists nothing.
 * - ADB framing: the public 24-byte message header (little-endian command/args, byte-sum
 *   checksum, magic = command XOR 0xFFFFFFFF) is encoded and verified on every message, and
 *   a connection counts as live only when adbd answers CNXN with a well-formed reply.
 *
 * Where the wire stops (honest limits — never dressed up as success):
 *
 * - The pairing-socket client above is implemented but UNVERIFIED against a real adbd:
 *   first pairing on an actual phone (API 31+ exporter label semantics — the label
 *   String carries a terminating NUL that `SSLEngines` may or may not pass through as
 *   the 10 label bytes BoringSSL/adbd uses — and the SPKI-DER PeerInfo key encoding)
 *   remains the device check. Nothing here claims pairing works until that check
 *   passes; JVM tests prove only the pure decisions/label bytes ([Spake2BridgeTest]).
 *   There is still no code-entry UI: [pairWithCode] is the seam a future device-local
 *   UI calls, and [startPairing] (no code) still fails honestly.
 * - Shell exit status is unavailable over the v1 `shell:` service, and the v2 exit-packet
 *   semantics are not device-verified here, so [exec] never reports `ok` (exit is always -1,
 *   "unknown"). Callers must fall through to the next tier; exit semantics remain a
 *   separate device-verification item (they are not settled by pairing succeeding).
 * - The CNXN property payload format adbd expects is sent well-formed but is unverified
 *   against a real adbd; a bad reply simply fails the connect (backoff), never a false
 *   CONNECTED.
 *
 * Threading: [exec]/[requestConnect]/[pairWithCode] perform blocking discovery and
 * socket I/O and must not be called on the main thread (discovery callbacks are posted
 * to the main handler; a main-thread call would wait out the bounded discovery timeout
 * and fail closed). One shell stream and one pairing attempt at a time; there is no
 * ADB multiplexing.
 */
object LocalAdbBridge {

    private const val PREFS = "local-adb"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_TRUSTED_SSIDS = "trusted_ssids"
    private const val DIR = "local-adb"
    private const val KEY_FILE = "key.pk8"
    private const val CERT_FILE = "cert.der"
    private const val META_FILE = "metadata.txt"
    private const val ALIAS = "local-adb"

    private const val DISCOVERY_TIMEOUT_MS = 6_000L
    private const val CONNECT_TIMEOUT_MS = 4_000
    private const val MAX_CANDIDATES_TRIED = 3
    private const val MAX_ADB_DATA = 4 * 1024 * 1024
    private const val MAX_OUTPUT_BYTES = 1024 * 1024
    private const val ADB_VERSION = 0x01000001
    private const val ADB_MAXDATA = 256 * 1024

    /** TCP connect budget for one pairing candidate (the connect path uses 4 s). */
    private const val PAIRING_CONNECT_TIMEOUT_MS = 6_000

    /** Read budget per TLS read during pairing (handshake + SPAKE2/PeerInfo packets). */
    private const val PAIRING_IO_TIMEOUT_MS = 15_000

    /** Upper bound on SSLEngine steps per handshake/packet, so a stuck engine cannot spin. */
    private const val MAX_TLS_STEPS = 1_000

    /**
     * First API level exposing the TLS exporter (`SSLEngines.exportKeyingMaterial`,
     * API 31 / Android 12). Kept as a literal so the pure [exporterAvailableForSdk]
     * check stays unit-testable without touching `Build` on the JVM.
     */
    const val EXPORTER_MIN_SDK_INT = 31

    private val PROTOCOLS = arrayOf("TLSv1.3", "TLSv1.2")

    @Volatile var lastError: String? = null

    /** Last pairing ceremony outcome this process (status `pairing`; not persisted). */
    @Volatile private var lastPairingFailed = false

    private val pairingLock = Any()
    private var pairingInProgress = false

    data class Result(val exit: Int, val output: String) {
        val ok get() = exit == 0
    }

    private val lock = Any()
    private val ioLock = Any()
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    @Volatile private var state: LocalAdbCore.State? = null
    @Volatile private var failures = 0
    @Volatile private var socket: SSLSocket? = null
    @Volatile private var peerFingerprint: String? = null
    private var pendingRetry: Runnable? = null
    private var nextLocalId = 1

    // --- enablement + trusted SSIDs (device-local prefs; default off) ------------------------

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun enabled(ctx: Context): Boolean = prefs(ctx.applicationContext).getBoolean(KEY_ENABLED, false)

    /**
     * The on-device enable switch future UI must call (no UI in this wave). Device-local
     * only: nothing remote can set this. Disabling tears the transport down and restarts
     * from the stored trust state; enabling a paired phone starts a background connect.
     */
    fun setEnabled(ctx: Context, on: Boolean) {
        val app = ctx.applicationContext
        prefs(app).edit().putBoolean(KEY_ENABLED, on).apply()
        if (!on) {
            cancelRetry()
            closeSocket()
            synchronized(lock) {
                failures = 0
                state = LocalAdbCore.startState(loadMetadata(app))
            }
            return
        }
        val st = currentState(app)
        if (st == LocalAdbCore.State.PAIRED_DISCONNECTED || st == LocalAdbCore.State.CONNECT_FAILED_BACKOFF) {
            Thread({ feed(app, LocalAdbCore.Event.CONNECT_REQUESTED) }, "local-adb-connect")
                .apply { isDaemon = true }.start()
        }
    }

    /** Trusted Wi-Fi SSIDs limiting auto-connect, stored as a pref string set (see [Config]). */
    fun trustedSsids(ctx: Context): Set<String> =
        prefs(ctx.applicationContext).getStringSet(KEY_TRUSTED_SSIDS, emptySet())?.toSet().orEmpty()

    fun setTrustedSsids(ctx: Context, ssids: Set<String>) {
        prefs(ctx.applicationContext).edit().putStringSet(KEY_TRUSTED_SSIDS, ssids).apply()
    }

    /** Current SSID via WifiManager (the `AutomationCore` pattern); null when unreadable. */
    private fun currentSsid(ctx: Context): String? = runCatching {
        ctx.getSystemService(WifiManager::class.java)?.connectionInfo?.ssid
            ?.replace("\"", "")?.takeIf { it.isNotBlank() && it != "<unknown ssid>" }
    }.getOrNull()

    /** Empty list = no restriction; a configured list fails closed on any mismatch/unknown. */
    private fun autoConnectAllowed(ctx: Context): Boolean {
        val trusted = trustedSsids(ctx)
        if (trusted.isEmpty()) return true
        val current = currentSsid(ctx) ?: return false
        return current in trusted
    }

    // --- ready()/exporter gates (pure decisions; the `Cluster.attemptsToStart` precedent) ----

    /**
     * Pure `ready()` truth table (wave 14): all three gates must hold together — the
     * device-local enable pref, a completed pairing (`pairedAt > 0`), and a build whose
     * TLS exporter is available. Trusted-SSID is deliberately NOT an input here: it is
     * checked where auto-connect decides ([attemptConnect]'s existing SSID gate), so
     * `ready()` means "paired and allowed to try", never a claim about this network.
     * Unit-tested over all 8 rows in `Spake2BridgeTest`.
     */
    fun readyDecision(enabled: Boolean, paired: Boolean, exporterAvailable: Boolean): Boolean =
        enabled && paired && exporterAvailable

    /** Pure exporter-availability rule for an OS [sdkInt]: API 31+ (`SSLEngines`). */
    fun exporterAvailableForSdk(sdkInt: Int): Boolean = sdkInt >= EXPORTER_MIN_SDK_INT

    /**
     * Whether this build can obtain TLS exporter material at all: API 31+ (the
     * `SSLEngines` exporter level). This is a build gate, not a probe-once latch —
     * an already-paired phone need not re-pair to connect with its stored key — so
     * [ready] includes exactly this. Pairing itself additionally requires a live
     * exporter result (exactly 64 bytes) from the pairing session's own handshake;
     * a probe that returns nothing fails that attempt closed, never a fallback secret.
     */
    fun exporterAvailable(): Boolean = exporterAvailableForSdk(Build.VERSION.SDK_INT)

    /**
     * The exporter label handed to `SSLEngines.exportKeyingMaterial`, derived from
     * [Spake2Core.TLS_EXPORTER_LABEL] (the single source: "adb-label" + terminating
     * NUL, 10 bytes as AOSP passes `sizeof` of the C string). Whether Android's
     * String-based exporter passes the embedded NUL through as that 10th byte on a
     * real device is UNVERIFIED (status `exporterLabelNul`); a throw/null/wrong-size
     * result there fails that pairing attempt closed. Never copied as a literal here.
     */
    fun exporterLabel(): String = String(Spake2Core.TLS_EXPORTER_LABEL, Charsets.UTF_8)

    /**
     * Pure status pairing name: a stored pairing wins over a later failed re-pair
     * attempt (the old trust is still on disk), then the process-local failure flag,
     * else never-paired. Values: `paired` | `pairing-failed` | `not-paired`.
     */
    fun pairingStatus(paired: Boolean, pairingFailed: Boolean): String = when {
        paired -> "paired"
        pairingFailed -> "pairing-failed"
        else -> "not-paired"
    }

    private fun tryBeginPairingAttempt(): Boolean = synchronized(pairingLock) {
        if (pairingInProgress) false else {
            pairingInProgress = true
            true
        }
    }

    private fun endPairingAttempt() {
        synchronized(pairingLock) { pairingInProgress = false }
    }

    private fun pairingAttemptInProgress(): Boolean = synchronized(pairingLock) { pairingInProgress }

    // --- keypair storage (ClusterIdentity pattern: app-private files, durable writes) --------

    private class LocalIdentity(val key: PrivateKey, val cert: X509Certificate)

    private fun dir(ctx: Context) = File(ctx.filesDir, DIR).apply { mkdirs() }

    private fun loadMetadata(ctx: Context): LocalAdbCore.KeypairMetadata? = runCatching {
        LocalAdbCore.parseMetadata(File(dir(ctx), META_FILE).readText())
    }.getOrNull()

    private fun saveMetadata(ctx: Context, metadata: LocalAdbCore.KeypairMetadata) {
        writeDurably(
            File(dir(ctx), META_FILE),
            LocalAdbCore.formatMetadata(metadata).toByteArray(Charsets.UTF_8),
        )
    }

    /**
     * Loads the stored keypair, generating it once when absent (certificate written first,
     * mirroring `ClusterIdentity.load`, so a crash never leaves a key without its cert).
     * Generation resets the metadata pairing record — see the class KDoc.
     */
    private fun ensureIdentity(ctx: Context): LocalIdentity? = try {
        val keyFile = File(dir(ctx), KEY_FILE)
        val certFile = File(dir(ctx), CERT_FILE)
        if (!keyFile.exists() || !certFile.exists()) {
            val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
            val der = rsaSelfSigned(pair.public.encoded, pair.private)
            writeDurably(certFile, der)
            writeDurably(keyFile, pair.private.encoded)
            val cert = parseCert(certFile.readBytes())
            saveMetadata(
                ctx,
                LocalAdbCore.KeypairMetadata(
                    createdAtMs = System.currentTimeMillis(),
                    fingerprintHex = LocalAdbCore.normalizedFingerprint(ClusterIdentity.fingerprint(cert)),
                    pairedAtMs = 0L,
                    deviceName = Build.MODEL,
                ),
            )
        }
        val key = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(keyFile.readBytes()))
        LocalIdentity(key, parseCert(certFile.readBytes()))
    } catch (e: Throwable) {
        lastError = "Local ADB keypair unavailable: ${e.message ?: e.javaClass.simpleName}"
        null
    }

    private fun parseCert(der: ByteArray): X509Certificate =
        CertificateFactory.getInstance("X.509").generateCertificate(der.inputStream()) as X509Certificate

    /** A minimal X.509 v1 certificate, valid 2020–2099, signed by its own RSA key. */
    private fun rsaSelfSigned(publicKey: ByteArray, key: PrivateKey): ByteArray {
        // sha256WithRSAEncryption; RSA AlgorithmIdentifiers carry NULL parameters.
        val algorithm = Der.seq(Der.oid(1, 2, 840, 113549, 1, 1, 11), Der.tlv(0x05, ByteArray(0)))
        val name = Der.seq(Der.set(Der.seq(Der.oid(2, 5, 4, 3), Der.utf8("Phone Server local ADB"))))
        val serial = BigInteger(1, ByteArray(16).also(SecureRandom()::nextBytes))
        val tbs = Der.seq(
            Der.tlv(0x02, serial.toByteArray()),
            algorithm,
            name,
            Der.seq(Der.tlv(0x17, "200101000000Z".toByteArray()), Der.tlv(0x18, "20991231235959Z".toByteArray())),
            name,
            publicKey, // already a DER SubjectPublicKeyInfo
        )
        val signature = Signature.getInstance("SHA256withRSA").run { initSign(key); update(tbs); sign() }
        return Der.seq(tbs, algorithm, Der.tlv(0x03, byteArrayOf(0) + signature))
    }

    private fun deleteKeypairFiles(ctx: Context) {
        runCatching { File(dir(ctx), KEY_FILE).delete() }
        runCatching { File(dir(ctx), CERT_FILE).delete() }
        runCatching { File(dir(ctx), META_FILE).delete() }
    }

    // --- state machine driving (LocalAdbCore.decide owns every pairing/transport decision) --

    private fun currentState(ctx: Context): LocalAdbCore.State = synchronized(lock) {
        state ?: LocalAdbCore.startState(loadMetadata(ctx)).also { state = it }
        state!!
    }

    private fun feed(ctx: Context, event: LocalAdbCore.Event): LocalAdbCore.Transition {
        val transition = synchronized(lock) {
            val decided = LocalAdbCore.decide(currentStateLocked(ctx), event, failures)
            state = decided.state
            when (event) {
                LocalAdbCore.Event.CONNECT_SUCCEEDED,
                LocalAdbCore.Event.PAIRING_APPROVED,
                LocalAdbCore.Event.REVOKE -> failures = 0
                LocalAdbCore.Event.CONNECT_FAILED,
                LocalAdbCore.Event.DISCONNECTED -> failures++
                else -> {}
            }
            when (event) {
                LocalAdbCore.Event.PAIRING_FAILED -> lastPairingFailed = true
                LocalAdbCore.Event.START_PAIRING,
                LocalAdbCore.Event.PAIRING_APPROVED,
                LocalAdbCore.Event.REVOKE -> lastPairingFailed = false
                else -> {}
            }
            decided
        }
        if (event == LocalAdbCore.Event.CONNECT_SUCCEEDED) lastError = null
        drive(ctx, transition)
        return transition
    }

    private fun currentStateLocked(ctx: Context): LocalAdbCore.State =
        state ?: LocalAdbCore.startState(loadMetadata(ctx)).also { state = it }

    /** Performs the effects [LocalAdbCore.decide] ordered, in order. No decisions here. */
    private fun drive(ctx: Context, transition: LocalAdbCore.Transition) {
        for (effect in transition.effects) {
            when (effect) {
                is LocalAdbCore.Effect.GenerateKeypair -> ensureIdentity(ctx)
                // No-op here by design (wave 14): entering PAIRING_CODE_WAITING is the
                // "open"; the exchange itself needs a code, which only pairWithCode
                // supplies (driven explicitly after START_PAIRING). startPairing()
                // (no code) fails the ceremony explicitly instead of waiting forever.
                is LocalAdbCore.Effect.OpenPairing -> {}
                is LocalAdbCore.Effect.Connect -> attemptConnect(ctx)
                is LocalAdbCore.Effect.DeleteKeypair -> {
                    closeSocket()
                    deleteKeypairFiles(ctx)
                }
                is LocalAdbCore.Effect.ScheduleRetry -> scheduleRetry(ctx, effect.delayMs)
                is LocalAdbCore.Effect.None -> {}
            }
        }
    }

    /**
     * Honest no-code failure used by [startPairing] only: the keypair is generated/kept
     * and the ceremony fails through the core (PAIRING_CODE_WAITING -> UNPAIRED ->
     * status `pairing-failed`) instead of pretending to wait for a code nobody can
     * enter. The socket exchange itself lives in [pairWithCode]/[runPairingExchange];
     * this path supplies it no code, so it never touches the wire. The exporter variant
     * keeps the status reason honest on API < 31 builds.
     */
    private fun failPairing(ctx: Context) {
        lastError = if (!exporterAvailableForSdk(Build.VERSION.SDK_INT)) {
            "Local ADB pairing unavailable: the TLS exporter this phone needs for SPAKE2 " +
                "pairing requires Android 12 (API 31) or newer; nothing was paired."
        } else {
            "Local ADB pairing needs the 6-digit code shown by Wireless debugging on this " +
                "phone. No code-entry screen exists in this build yet, so nothing was paired. " +
                "First pairing is an on-device check that remains to be done."
        }
        feed(ctx, LocalAdbCore.Event.PAIRING_FAILED)
    }

    private fun scheduleRetry(ctx: Context, delayMs: Long) {
        cancelRetry()
        val retry = Runnable {
            if (enabled(ctx) && currentState(ctx) == LocalAdbCore.State.CONNECT_FAILED_BACKOFF) {
                feed(ctx, LocalAdbCore.Event.RETRY_DUE)
            }
        }
        synchronized(lock) { pendingRetry = retry }
        mainHandler.postDelayed(retry, delayMs)
    }

    private fun cancelRetry() {
        val pending = synchronized(lock) { pendingRetry.also { pendingRetry = null } }
        if (pending != null) mainHandler.removeCallbacks(pending)
    }

    private fun closeSocket() {
        val old = synchronized(lock) { socket.also { socket = null } }
        peerFingerprint = null
        if (old != null) try { old.close() } catch (_: IOException) {}
    }

    private fun liveSocket(): SSLSocket? = synchronized(lock) {
        socket?.takeIf { !it.isClosed && state == LocalAdbCore.State.CONNECTED }
    }

    // --- public pairing/connect controls (for the future device-local UI) --------------------

    /**
     * Starts the pairing ceremony through the core without a code. This honestly fails
     * (code entry still has no UI in this build): the keypair is generated/kept, then
     * [failPairing] returns the bridge to UNPAIRED with the reason in `lastError`.
     * A future device-local UI calls [pairWithCode] instead; this entry point is kept
     * so no caller can mistake "started" for "waiting" when nothing can be entered.
     */
    fun startPairing(ctx: Context): Pair<Boolean, String> {
        val app = ctx.applicationContext
        if (!enabled(app)) return false to "Turn on Local ADB on this phone first."
        if (pairingAttemptInProgress()) return false to "Pairing is already in progress."
        if (currentState(app) == LocalAdbCore.State.PAIRING_CODE_WAITING) {
            return false to "Pairing is already waiting for a code."
        }
        val transition = feed(app, LocalAdbCore.Event.START_PAIRING)
        return if (transition.reason == LocalAdbCore.REASON_PAIRING_STARTED) {
            failPairing(app)
            false to (lastError ?: "Pairing failed")
        } else {
            false to "Can't start pairing now (state: ${currentState(app).wireName})."
        }
    }

    /**
     * Pairing seam for a future device-local UI: completes the SPAKE2 ceremony with
     * the user-entered [code] against adbd's `_adb-tls-pairing` port on loopback.
     *
     * Blocking: discovery + TLS + PAKE math + the auto-connect the core orders on
     * approval all run on the caller's thread — callers must NOT call this on the main
     * thread (the future UI calls it off-main and reports the returned pair). Returns
     * `true` once pairing itself succeeded (`pairedAt` persisted, PAIRING_APPROVED fed);
     * the immediate connect may still be retrying, and the message says so honestly.
     *
     * Fail-closed throughout: a malformed code (via [Spake2Core.normalizePairingCode]),
     * a disabled bridge, a busy/revoked state, an unavailable TLS exporter (API < 31
     * or a failed probe — never a non-exporter fallback secret), a missing pairing
     * service, a wrong code (GCM tag failure), a timeout, or a malformed reply all
     * return `false`, persist no `pairedAt`, and (once the ceremony has started) feed
     * [LocalAdbCore.Event.PAIRING_FAILED] through the core. The code itself is never
     * stored in fields, logs, metadata, or `lastError`; the derived password/exporter/
     * seed/key byte arrays are zeroed after each attempt (the caller's `String` and
     * the normalized local copy cannot be wiped — best effort ends there).
     *
     * PeerInfo key encoding (DEVICE-UNVERIFIED): the client PeerInfo payload is the
     * stored cert's public key as SubjectPublicKeyInfo DER (`cert.publicKey.encoded`,
     * ~294 bytes for RSA-2048). adbd may instead expect an OpenSSH-style key string;
     * that is exactly what the first on-device pairing must settle — a rejection there
     * surfaces as a pairing failure here, never as a false success, and `status`
     * flags it (`peerInfoKeyEncoding`). Success also requires adbd's type-1 GUID
     * PeerInfo to decrypt under the derived key and parse non-empty.
     */
    fun pairWithCode(ctx: Context, code: String): Pair<Boolean, String> {
        val app = ctx.applicationContext
        if (!enabled(app)) return false to "Turn on Local ADB on this phone first."
        val normalized = Spake2Core.normalizePairingCode(code)
            ?: return false to "Enter the 6-digit pairing code shown by Wireless debugging."
        if (!tryBeginPairingAttempt()) return false to "Pairing is already in progress."
        try {
            val state = currentState(app)
            if (state == LocalAdbCore.State.PAIRING_CODE_WAITING ||
                state == LocalAdbCore.State.CONNECTING ||
                state == LocalAdbCore.State.CONNECTED
            ) {
                return false to "Finish or cancel the current Local ADB operation first."
            }
            val transition = feed(app, LocalAdbCore.Event.START_PAIRING)
            if (transition.reason != LocalAdbCore.REASON_PAIRING_STARTED) {
                return false to "Can't start pairing now (state: ${currentState(app).wireName})."
            }
            // PAIRING_CODE_WAITING now: drive() generated/kept the keypair. From here a
            // failure feeds PAIRING_FAILED (status reason exporter-unavailable etc.).
            if (!exporterAvailable()) {
                lastError = if (!exporterAvailableForSdk(Build.VERSION.SDK_INT)) {
                    "Local ADB pairing unavailable: the TLS exporter for SPAKE2 requires " +
                        "Android 12 (API 31) or newer; nothing was paired."
                } else {
                    "Local ADB pairing unavailable: the TLS exporter returned no material " +
                        "on this connection; nothing was paired."
                }
                feed(app, LocalAdbCore.Event.PAIRING_FAILED)
                return false to (lastError ?: "Pairing failed")
            }
            val identity = ensureIdentity(app)
            if (identity == null) {
                lastError = lastError ?: "Local ADB keypair unavailable; nothing was paired."
                feed(app, LocalAdbCore.Event.PAIRING_FAILED)
                return false to (lastError ?: "Pairing failed")
            }
            if (!runPairingExchange(app, normalized, identity)) {
                val message = lastError ?: "Local ADB pairing failed; nothing was paired."
                // A concurrent revoke/disable already moved the state; only a still-
                // WAITING ceremony is failed through the core (never resurrect it).
                if (currentState(app) == LocalAdbCore.State.PAIRING_CODE_WAITING) {
                    feed(app, LocalAdbCore.Event.PAIRING_FAILED)
                }
                return false to message
            }
            if (currentState(app) != LocalAdbCore.State.PAIRING_CODE_WAITING) {
                lastError = "Local ADB pairing was cancelled or forgotten before it finished; " +
                    "nothing was paired."
                return false to (lastError ?: "Pairing failed")
            }
            val metadata = loadMetadata(app)
            if (metadata == null) {
                lastError = "Local ADB paired key metadata unavailable; nothing was recorded."
                feed(app, LocalAdbCore.Event.PAIRING_FAILED)
                return false to (lastError ?: "Pairing failed")
            }
            // The ONLY place pairedAt is persisted: after the full PeerInfo exchange.
            saveMetadata(app, metadata.copy(pairedAtMs = System.currentTimeMillis()))
            lastError = null
            val approved = feed(app, LocalAdbCore.Event.PAIRING_APPROVED)
            if (approved.reason != LocalAdbCore.REASON_PAIRED) {
                return false to "Local ADB pairing was cancelled or forgotten before it finished."
            }
            return true to if (liveSocket() != null) {
                "Paired with adbd on this phone and connected."
            } else {
                "Paired with adbd on this phone. The connection will keep retrying automatically."
            }
        } finally {
            endPairingAttempt()
        }
    }

    /** Explicit connect (overrides a pending backoff retry in the core). Runs in background. */
    fun requestConnect(ctx: Context): Pair<Boolean, String> {
        val app = ctx.applicationContext
        if (!enabled(app)) return false to "Local ADB is off."
        if (loadMetadata(app)?.paired != true) return false to "Local ADB is not paired on this phone."
        return when (currentState(app)) {
            LocalAdbCore.State.CONNECTED -> true to "Already connected"
            LocalAdbCore.State.CONNECTING -> false to "Connection already in progress"
            LocalAdbCore.State.PAIRING_CODE_WAITING -> false to "Finish or cancel pairing first."
            else -> {
                Thread({ feed(app, LocalAdbCore.Event.CONNECT_REQUESTED) }, "local-adb-connect")
                    .apply { isDaemon = true }.start()
                true to "Connecting…"
            }
        }
    }

    /** Forgets the pairing entirely: core REVOKE plus stored-key deletion (the effects). */
    fun revoke(ctx: Context): Pair<Boolean, String> {
        val app = ctx.applicationContext
        val transition = feed(app, LocalAdbCore.Event.REVOKE)
        return if (transition.reason == LocalAdbCore.REASON_NOT_PAIRED) {
            false to "Local ADB wasn't paired."
        } else {
            lastError = null
            true to "Local ADB pairing forgotten"
        }
    }

    // --- discovery (NsdManager, mirroring NetworkDiscovery) ------------------------------------

    /**
     * Bounded browse+resolve for [serviceType]. Resolves are serialized one at a time (the
     * platform allows only one outstanding resolve), queued through the main handler exactly
     * like `NetworkDiscovery.Scan`. Caller thread blocks up to [timeoutMs]; must not be main.
     */
    private fun discover(ctx: Context, serviceType: String, timeoutMs: Long): List<LocalAdbCore.DiscoveredService> {
        val nsd = ctx.getSystemService(NsdManager::class.java) ?: return emptyList()
        val found = mutableListOf<LocalAdbCore.DiscoveredService>()
        val foundLock = Any()
        val queue = ArrayDeque<NsdServiceInfo>()
        var resolving = false
        var stopped = false
        var mcastLock: WifiManager.MulticastLock? = null

        @Suppress("DEPRECATION")
        fun resolveNext() {
            if (stopped || resolving) return
            val info = queue.removeFirstOrNull() ?: return
            resolving = true
            try {
                nsd.resolveService(info, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(info: NsdServiceInfo, code: Int) {
                        mainHandler.post { resolving = false; resolveNext() }
                    }

                    override fun onServiceResolved(info: NsdServiceInfo) {
                        mainHandler.post {
                            val name = info.serviceName
                            if (name != null) {
                                synchronized(foundLock) {
                                    found.add(LocalAdbCore.DiscoveredService(name, info.port))
                                }
                            }
                            resolving = false; resolveNext()
                        }
                    }
                })
            } catch (_: Exception) {
                resolving = false; resolveNext()
            }
        }

        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(type: String) { if (stopped) runCatching { nsd.stopServiceDiscovery(this) } }
            override fun onDiscoveryStopped(type: String) {}
            override fun onStartDiscoveryFailed(type: String, code: Int) {}
            override fun onStopDiscoveryFailed(type: String, code: Int) {}
            override fun onServiceLost(info: NsdServiceInfo) {}
            override fun onServiceFound(info: NsdServiceInfo) {
                mainHandler.post {
                    if (!stopped && queue.size < 128) { queue.addLast(info); resolveNext() }
                }
            }
        }

        try {
            mcastLock = runCatching {
                ctx.applicationContext.getSystemService(WifiManager::class.java)
                    ?.createMulticastLock("phoneserver:local-adb")
                    ?.apply { setReferenceCounted(false); acquire() }
            }.getOrNull()
            try {
                nsd.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, listener)
            } catch (_: Exception) {
                return emptyList()
            }
            // Bounded wait for browse+resolve callbacks (posted to the main handler).
            CountDownLatch(1).await(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        } finally {
            stopped = true
            runCatching { nsd.stopServiceDiscovery(listener) }
            val held = mcastLock
            if (held != null) mainHandler.post { runCatching { if (held.isHeld) held.release() } }
        }
        return synchronized(foundLock) { found.toList() }
    }

    // --- TLS + ADB wire (headers verified; CNXN reply gates CONNECTED; see class KDoc) ---------

    private class KeyManager(private val cert: X509Certificate, private val key: PrivateKey) : X509ExtendedKeyManager() {
        override fun getClientAliases(keyType: String?, issuers: Array<out Principal>?) = arrayOf(ALIAS)
        override fun chooseClientAlias(keyType: Array<out String>?, issuers: Array<out Principal>?, socket: Socket?) = ALIAS
        override fun getServerAliases(keyType: String?, issuers: Array<out Principal>?) = arrayOf(ALIAS)
        override fun chooseServerAlias(keyType: String?, issuers: Array<out Principal>?, socket: Socket?) = ALIAS
        override fun chooseEngineClientAlias(keyType: Array<out String>?, issuers: Array<out Principal>?, engine: SSLEngine?) = ALIAS
        override fun chooseEngineServerAlias(keyType: String?, issuers: Array<out Principal>?, engine: SSLEngine?) = ALIAS
        override fun getCertificateChain(alias: String?) = arrayOf(cert)
        override fun getPrivateKey(alias: String?) = key
    }

    // Unpinned by design: the peer is adbd on loopback, and its fingerprint is recorded for
    // status. A mismatched (non-adbd) listener still has to complete CNXN below to connect.
    @android.annotation.SuppressLint("CustomX509TrustManager")
    private class Trust(private val seen: (String) -> Unit) : X509TrustManager {
        override fun checkClientTrusted(chain: Array<out X509Certificate>, authType: String?) {
            if (chain.isEmpty()) throw CertificateException("no client certificate")
        }

        override fun checkServerTrusted(chain: Array<out X509Certificate>, authType: String?) {
            if (chain.isEmpty()) throw CertificateException("no server certificate")
            seen(ClusterIdentity.fingerprint(chain[0]))
        }

        override fun getAcceptedIssuers() = arrayOf<X509Certificate>()
    }

    /** TLS client socket to loopback [port] presenting the stored keypair (mirrors ClusterTls). */
    private fun tlsConnect(identity: LocalIdentity, port: Int, timeoutMs: Int): SSLSocket {
        val sslContext = SSLContext.getInstance("TLS").apply {
            init(arrayOf(KeyManager(identity.cert, identity.key)), arrayOf(Trust { peerFingerprint = it }), SecureRandom())
        }
        val raw = Socket().apply {
            connect(InetSocketAddress(LocalAdbCore.LOOPBACK_HOST, port), timeoutMs)
            soTimeout = timeoutMs * 2
        }
        return try {
            (sslContext.socketFactory.createSocket(raw, LocalAdbCore.LOOPBACK_HOST, port, true) as SSLSocket).apply {
                enabledProtocols = PROTOCOLS.filter { it in supportedProtocols }.toTypedArray()
                useClientMode = true
                startHandshake()
            }
        } catch (e: Exception) {
            raw.close()
            throw e
        }
    }

    // --- pairing socket client (wave 14: SSLEngine handshake + exporter + SPAKE2 exchange) --

    /** One pairing candidate's outcome: success, try the next port, or stop (definitive). */
    private enum class PairingAttempt { SUCCESS, NEXT_CANDIDATE, DEFINITIVE_FAILURE }

    /**
     * Blocking `SSLEngine` channel over a plain loopback socket. A manual engine is
     * required here (unlike the `SSLSocket` connect path) because only an engine
     * exposes the TLS exporter pairing is bound to. Buffers are fixed generous sizes
     * (network 64 KiB covers TLS records/cert flights; plaintext 32 KiB covers the
     * 8192-byte PeerInfo), all steps are bounded by [MAX_TLS_STEPS], and every read
     * is governed by the socket timeout set at connect. Not thread-safe: one pairing
     * attempt owns one channel.
     */
    private class PairingTlsChannel(
        private val engine: SSLEngine,
        private val raw: Socket,
    ) {
        private val netIn = ByteBuffer.allocate(64 * 1024)
        private val netOut = ByteBuffer.allocate(64 * 1024)
        private val appIn = ByteBuffer.allocate(32 * 1024)

        init {
            netIn.flip()
            appIn.flip()
        }

        /** Drives wrap/unwrap until the handshake finishes; throws on EOF/stall. */
        fun finishHandshake() {
            engine.beginHandshake()
            var steps = 0
            while (steps++ < MAX_TLS_STEPS) {
                when (engine.handshakeStatus) {
                    SSLEngineResult.HandshakeStatus.FINISHED,
                    SSLEngineResult.HandshakeStatus.NOT_HANDSHAKING -> return
                    SSLEngineResult.HandshakeStatus.NEED_WRAP -> wrapIntoNet(ByteBuffer.wrap(ByteArray(0)))
                    SSLEngineResult.HandshakeStatus.NEED_TASK -> {
                        var task = engine.delegatedTask
                        while (task != null) { task.run(); task = engine.delegatedTask }
                    }
                    SSLEngineResult.HandshakeStatus.NEED_UNWRAP -> {
                        if (!netIn.hasRemaining() && !fillNetIn()) {
                            throw IOException("pairing TLS handshake closed by peer")
                        }
                        unwrapStep()
                    }
                    else -> unwrapStep() // NEED_UNWRAP_AGAIN where the stub exposes it
                }
            }
            throw IOException("pairing TLS handshake did not complete")
        }

        /**
         * The TLS exporter for this (finished) handshake, or null when the platform
         * engine is unsupported / the export itself yields nothing. Callers must have
         * checked the API level ([exporterAvailable]); the lint suppression covers
         * only that compiler-side gate — the runtime gate above it stays authoritative.
         */
        @android.annotation.SuppressLint("NewApi")
        fun exportKeyingMaterial(label: String, length: Int): ByteArray? {
            if (!SSLEngines.isSupportedEngine(engine)) return null
            return SSLEngines.exportKeyingMaterial(engine, label, null, length)
        }

        /** Wraps and flushes all of [data] as TLS application data. */
        fun send(data: ByteArray) {
            val src = ByteBuffer.wrap(data)
            var steps = 0
            while (src.hasRemaining()) {
                if (steps++ >= MAX_TLS_STEPS) throw IOException("pairing TLS send did not progress")
                val before = src.position()
                val result = wrapIntoNet(src)
                if (result.status == SSLEngineResult.Status.BUFFER_OVERFLOW) continue
                if (src.position() == before && result.bytesProduced() == 0) {
                    throw IOException("pairing TLS send stalled")
                }
            }
        }

        /** Reads exactly [count] plaintext bytes; throws IOException on EOF/stall. */
        fun readExact(count: Int): ByteArray {
            val out = ByteArray(count)
            var offset = 0
            var steps = 0
            while (offset < count) {
                if (appIn.hasRemaining()) {
                    val taken = minOf(appIn.remaining(), count - offset)
                    appIn.get(out, offset, taken)
                    offset += taken
                    continue
                }
                if (steps++ >= MAX_TLS_STEPS) throw IOException("pairing TLS read did not progress")
                unwrapStep()
            }
            return out
        }

        /**
         * Reads one pairing packet (6-byte header + payload) for
         * [Spake2Core.decodePairingPacket]. Null only for an out-of-range length field
         * (never allocates on an untrusted length); transport failures throw.
         */
        fun readPacket(): ByteArray? {
            val header = readExact(6)
            val length = ((header[2].toInt() and 0xff) shl 24) or ((header[3].toInt() and 0xff) shl 16) or
                ((header[4].toInt() and 0xff) shl 8) or (header[5].toInt() and 0xff)
            if (length < 1 || length > Spake2Core.MAX_PAIRING_PAYLOAD) return null
            return header + readExact(length)
        }

        fun close() {
            try { raw.close() } catch (_: IOException) {}
        }

        private fun fillNetIn(): Boolean {
            netIn.compact()
            if (!netIn.hasRemaining()) throw IOException("pairing TLS network buffer full")
            val read = raw.inputStream.read(
                netIn.array(), netIn.arrayOffset() + netIn.position(), netIn.remaining(),
            )
            if (read < 0) {
                netIn.flip()
                return false
            }
            netIn.position(netIn.position() + read)
            netIn.flip()
            return true
        }

        private fun flushNetOut() {
            netOut.flip()
            val out = raw.outputStream
            while (netOut.hasRemaining()) {
                out.write(netOut.array(), netOut.arrayOffset() + netOut.position(), netOut.remaining())
                netOut.position(netOut.limit())
            }
            netOut.clear()
        }

        private fun wrapIntoNet(src: ByteBuffer): SSLEngineResult {
            val result = engine.wrap(src, netOut)
            flushNetOut()
            if (result.status == SSLEngineResult.Status.CLOSED) {
                throw IOException("pairing TLS stream closed during wrap")
            }
            return result
        }

        /** One unwrap (filling from the socket on underflow); plaintext lands in [appIn]. */
        private fun unwrapStep() {
            var fills = 0
            while (true) {
                appIn.compact()
                val result = engine.unwrap(netIn, appIn)
                appIn.flip()
                when (result.status) {
                    SSLEngineResult.Status.OK -> {
                        if (result.handshakeStatus == SSLEngineResult.HandshakeStatus.NEED_WRAP) {
                            wrapIntoNet(ByteBuffer.wrap(ByteArray(0)))
                        }
                        return
                    }
                    SSLEngineResult.Status.BUFFER_UNDERFLOW -> {
                        if (!fillNetIn()) throw IOException("pairing TLS stream closed by peer")
                        if (++fills > MAX_TLS_STEPS) throw IOException("pairing TLS read did not progress")
                    }
                    SSLEngineResult.Status.BUFFER_OVERFLOW -> throw IOException("pairing TLS plaintext overflow")
                    SSLEngineResult.Status.CLOSED -> throw IOException("pairing TLS stream closed by peer")
                }
            }
        }
    }

    /**
     * Pairing TLS to loopback [port]: same SSLContext pattern as [tlsConnect]
     * (KeyManager presenting the stored keypair if adbd asks, unpinned Trust recording
     * adbd's fingerprint) but over a manual [SSLEngine] so the exporter is reachable.
     * adbd's pairing server presents its own self-signed cert; presenting ours is the
     * maximum the connect-path factory offers and is harmless if adbd requests no
     * client certificate (anonymous pairing TLS) — device-unverified either way.
     * Throws before touching SSLEngines classes' runtime path when the exporter gate
     * is closed, so API < 31 never reaches the export call.
     */
    private fun pairingTlsConnect(identity: LocalIdentity, port: Int): PairingTlsChannel {
        if (!exporterAvailable()) throw IOException("TLS exporter unavailable on this build")
        val sslContext = SSLContext.getInstance("TLS").apply {
            init(arrayOf(KeyManager(identity.cert, identity.key)), arrayOf(Trust { peerFingerprint = it }), SecureRandom())
        }
        val engine = sslContext.createSSLEngine(LocalAdbCore.LOOPBACK_HOST, port).apply {
            useClientMode = true
            enabledProtocols = PROTOCOLS.filter { it in supportedProtocols }.toTypedArray()
        }
        val raw = Socket().apply {
            connect(InetSocketAddress(LocalAdbCore.LOOPBACK_HOST, port), PAIRING_CONNECT_TIMEOUT_MS)
            soTimeout = PAIRING_IO_TIMEOUT_MS
        }
        return try {
            PairingTlsChannel(engine, raw).apply { finishHandshake() }
        } catch (e: Throwable) {
            try { raw.close() } catch (_: IOException) {}
            throw e
        }
    }

    /**
     * Discovers pairing candidates through the core and tries each in order. Returns
     * true only on a [PairingAttempt.SUCCESS]; the caller persists `pairedAt` and
     * feeds PAIRING_APPROVED only then. Definitive failures (exporter, malformed or
     * rejected peer data from a live adbd) stop the loop; transport failures move to
     * the next candidate port. [normalizedCode] is used only inside this call tree.
     */
    private fun runPairingExchange(ctx: Context, normalizedCode: String, identity: LocalIdentity): Boolean {
        val candidates = LocalAdbCore.parsePairingCandidates(
            discover(ctx, LocalAdbCore.PAIRING_SERVICE_TYPE, DISCOVERY_TIMEOUT_MS),
        ).take(MAX_CANDIDATES_TRIED)
        if (candidates.isEmpty()) {
            lastError = "Local ADB pairing: no Wireless debugging pairing service found " +
                "on this network. Open Android Settings, then Wireless debugging, then " +
                "\"Pair device with pairing code\" first, then try again; nothing was paired."
            return false
        }
        for (candidate in candidates) {
            when (tryPairCandidate(normalizedCode, identity, candidate)) {
                PairingAttempt.SUCCESS -> return true
                PairingAttempt.DEFINITIVE_FAILURE -> return false
                PairingAttempt.NEXT_CANDIDATE -> continue
            }
        }
        return false
    }

    /**
     * One candidate: TLS handshake -> exporter -> SPAKE2_MSG exchange -> PeerInfo
     * exchange, all over that one TLS stream, in the order adbd's pairing state
     * machine expects (client SPAKE2 message first; each side derives the key from
     * both messages, then client PeerInfo, then server GUID PeerInfo; GCM counters
     * run from 0 per direction per [Spake2Core]). Secret byte arrays are zeroed in
     * `finally`; the code and exporter are never logged or stored.
     */
    private fun tryPairCandidate(
        normalizedCode: String,
        identity: LocalIdentity,
        candidate: LocalAdbCore.Candidate,
    ): PairingAttempt {
        var channel: PairingTlsChannel? = null
        var exporterMaterial: ByteArray? = null
        var passwordMaterial: ByteArray? = null
        var ephemeralSeed: ByteArray? = null
        var keyMaterial: ByteArray? = null
        var peerInfoKey: ByteArray? = null
        try {
            val tls = pairingTlsConnect(identity, candidate.port)
            channel = tls

            exporterMaterial = try {
                tls.exportKeyingMaterial(exporterLabel(), Spake2Core.TLS_EXPORTER_LENGTH)
            } catch (e: Throwable) {
                null
            }
            val exporter = exporterMaterial
            if (exporter == null || exporter.size != Spake2Core.TLS_EXPORTER_LENGTH) {
                lastError = "Local ADB pairing failed: TLS exporter unavailable on this " +
                    "connection (Android 12+ exporter returned no usable material); " +
                    "nothing was paired."
                return PairingAttempt.DEFINITIVE_FAILURE
            }

            passwordMaterial = Spake2Core.passwordMaterialForCode(normalizedCode, exporter)
            val password = passwordMaterial
            if (password == null) {
                lastError = "Local ADB pairing failed: invalid pairing code; nothing was paired."
                return PairingAttempt.DEFINITIVE_FAILURE
            }

            ephemeralSeed = ByteArray(Spake2Core.EPHEMERAL_SEED_SIZE).also(SecureRandom()::nextBytes)
            val seed = ephemeralSeed!!
            val myMessage = Spake2Core.generateMessage(
                Spake2Core.Role.ALICE, Spake2Core.CLIENT_NAME, Spake2Core.SERVER_NAME, password, seed,
            )
            if (myMessage == null) {
                lastError = "Local ADB pairing failed: could not start SPAKE2; nothing was paired."
                return PairingAttempt.DEFINITIVE_FAILURE
            }
            val myPacket = Spake2Core.encodePairingPacket(Spake2Core.PACKET_TYPE_SPAKE2_MSG, myMessage)
            if (myPacket == null) {
                lastError = "Local ADB pairing failed: could not start SPAKE2; nothing was paired."
                return PairingAttempt.DEFINITIVE_FAILURE
            }
            tls.send(myPacket)

            val serverPacketBytes = tls.readPacket()
            if (serverPacketBytes == null) {
                lastError = "Local ADB pairing failed: adbd sent a malformed reply; nothing was paired."
                return PairingAttempt.DEFINITIVE_FAILURE
            }
            val serverPacket = Spake2Core.decodePairingPacket(serverPacketBytes)
            if (serverPacket == null ||
                serverPacket.type != Spake2Core.PACKET_TYPE_SPAKE2_MSG ||
                serverPacket.payload.size != Spake2Core.MSG_SIZE
            ) {
                lastError = "Local ADB pairing failed: adbd sent a malformed reply; nothing was paired."
                return PairingAttempt.DEFINITIVE_FAILURE
            }

            keyMaterial = Spake2Core.processMessage(
                Spake2Core.Role.ALICE, Spake2Core.CLIENT_NAME, Spake2Core.SERVER_NAME,
                myMessage, password, seed, serverPacket.payload,
            )
            val key = keyMaterial
            if (key == null) {
                lastError = "Local ADB pairing failed: adbd's SPAKE2 reply was invalid; nothing was paired."
                return PairingAttempt.DEFINITIVE_FAILURE
            }
            peerInfoKey = Spake2Core.peerInfoKey(key)
            val peerKey = peerInfoKey
            if (peerKey == null) {
                lastError = "Local ADB pairing failed: could not derive the pairing key; nothing was paired."
                return PairingAttempt.DEFINITIVE_FAILURE
            }

            // SPKI DER from the stored cert's public key (device-unverified encoding:
            // adbd may want an OpenSSH-style string instead — see pairWithCode KDoc).
            val publicKeyBytes = identity.cert.publicKey.encoded
            if (publicKeyBytes == null || publicKeyBytes.isEmpty()) {
                lastError = "Local ADB pairing failed: stored public key unavailable; nothing was paired."
                return PairingAttempt.DEFINITIVE_FAILURE
            }
            val peerInfoPlain = Spake2Core.buildPeerInfo(
                Spake2Core.PEER_INFO_TYPE_RSA_PUBLIC_KEY, publicKeyBytes,
            )
            if (peerInfoPlain == null) {
                lastError = "Local ADB pairing failed: could not encode the public key; nothing was paired."
                return PairingAttempt.DEFINITIVE_FAILURE
            }
            val encryptedPeerInfo = Spake2Core.aesGcmEncrypt(peerKey, 0L, peerInfoPlain)
            if (encryptedPeerInfo == null) {
                lastError = "Local ADB pairing failed: could not seal the public key; nothing was paired."
                return PairingAttempt.DEFINITIVE_FAILURE
            }
            val peerInfoPacket = Spake2Core.encodePairingPacket(
                Spake2Core.PACKET_TYPE_PEER_INFO, encryptedPeerInfo,
            )
            if (peerInfoPacket == null) {
                lastError = "Local ADB pairing failed: could not seal the public key; nothing was paired."
                return PairingAttempt.DEFINITIVE_FAILURE
            }
            tls.send(peerInfoPacket)

            val guidPacketBytes = tls.readPacket()
            if (guidPacketBytes == null) {
                lastError = "Local ADB pairing failed: adbd sent a malformed reply; nothing was paired."
                return PairingAttempt.DEFINITIVE_FAILURE
            }
            val guidPacket = Spake2Core.decodePairingPacket(guidPacketBytes)
            if (guidPacket == null || guidPacket.type != Spake2Core.PACKET_TYPE_PEER_INFO) {
                lastError = "Local ADB pairing failed: adbd sent a malformed reply; nothing was paired."
                return PairingAttempt.DEFINITIVE_FAILURE
            }
            // The GCM tag is adbd's confirmation the SPAKE2 key matched: a wrong code
            // (or an exporter mismatch) decrypts to null here. Fail closed, no retry
            // of the same code against this adbd.
            val guidPlain = Spake2Core.aesGcmDecrypt(peerKey, 0L, guidPacket.payload)
            if (guidPlain == null) {
                lastError = "Local ADB pairing failed: adbd rejected the pairing data " +
                    "(check the 6-digit code and that Wireless debugging is still " +
                    "waiting for pairing); nothing was paired."
                return PairingAttempt.DEFINITIVE_FAILURE
            }
            val guid = Spake2Core.parsePeerInfo(guidPlain)
            if (guid == null || guid.type != Spake2Core.PEER_INFO_TYPE_DEVICE_GUID || guid.data.isEmpty()) {
                lastError = "Local ADB pairing failed: adbd sent a malformed reply; nothing was paired."
                return PairingAttempt.DEFINITIVE_FAILURE
            }
            return PairingAttempt.SUCCESS
        } catch (e: Throwable) {
            if (e is InterruptedException) Thread.currentThread().interrupt()
            lastError = "Local ADB pairing to 127.0.0.1:${candidate.port} failed: " +
                "${e.message ?: e.javaClass.simpleName}; nothing was paired."
            return PairingAttempt.NEXT_CANDIDATE
        } finally {
            channel?.close()
            exporterMaterial?.fill(0)
            passwordMaterial?.fill(0)
            ephemeralSeed?.fill(0)
            keyMaterial?.fill(0)
            peerInfoKey?.fill(0)
        }
    }

    /** One connect attempt for the CONNECTING transition; feeds the outcome back to the core. */
    private fun attemptConnect(ctx: Context): Boolean {
        cancelRetry()
        if (!autoConnectAllowed(ctx)) {
            lastError = "Local ADB auto-connect blocked: this Wi-Fi network is not trusted."
            feed(ctx, LocalAdbCore.Event.CONNECT_FAILED)
            return false
        }
        val candidates = LocalAdbCore.parseCandidates(
            discover(ctx, LocalAdbCore.CONNECT_SERVICE_TYPE, DISCOVERY_TIMEOUT_MS),
        ).take(MAX_CANDIDATES_TRIED)
        if (candidates.isEmpty()) {
            lastError = "Local ADB: no wireless-debugging service found on this phone's network."
            feed(ctx, LocalAdbCore.Event.CONNECT_FAILED)
            return false
        }
        // A revoke/disable during discovery owns the state now; do not resurrect key files.
        if (currentState(ctx) != LocalAdbCore.State.CONNECTING) return false
        val identity = ensureIdentity(ctx)
        if (identity == null) {
            feed(ctx, LocalAdbCore.Event.CONNECT_FAILED)
            return false
        }
        for (candidate in candidates) {
            var trial: SSLSocket? = null
            try {
                trial = tlsConnect(identity, candidate.port, CONNECT_TIMEOUT_MS)
                if (adbConnect(trial)) {
                    // State may have moved on (revoke/disable) while connecting: only a
                    // still-CONNECTING attempt may claim the socket.
                    val stored = synchronized(lock) {
                        if (state == LocalAdbCore.State.CONNECTING) { socket = trial; true } else false
                    }
                    if (!stored) {
                        try { trial.close() } catch (_: IOException) {}
                        return false
                    }
                    feed(ctx, LocalAdbCore.Event.CONNECT_SUCCEEDED)
                    return true
                }
                lastError = "Local ADB: adbd did not complete the ADB handshake."
            } catch (e: Throwable) {
                lastError = "Local ADB connect failed: ${e.message ?: e.javaClass.simpleName}"
            }
            if (trial != null) try { trial.close() } catch (_: IOException) {}
        }
        feed(ctx, LocalAdbCore.Event.CONNECT_FAILED)
        return false
    }

    // Minimal ADB message framing (public protocol): 24-byte little-endian header —
    // command, arg0, arg1, data length, data checksum (byte sum), magic (command XOR ~0).

    private class Msg(val cmd: Int, val arg0: Int, val arg1: Int, val data: ByteArray)

    private fun cmdInt(command: String): Int {
        val b = command.toByteArray(Charsets.US_ASCII)
        require(b.size == 4) { "ADB commands are 4 bytes" }
        return (b[0].toInt() and 0xFF) or ((b[1].toInt() and 0xFF) shl 8) or
            ((b[2].toInt() and 0xFF) shl 16) or ((b[3].toInt() and 0xFF) shl 24)
    }

    private fun le32(value: Int): ByteArray = byteArrayOf(
        value.toByte(), (value shr 8).toByte(), (value shr 16).toByte(), (value shr 24).toByte(),
    )

    private fun readLe32(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 16) or ((bytes[offset + 3].toInt() and 0xFF) shl 24)

    private fun checksum(data: ByteArray): Int {
        var sum = 0
        for (byte in data) sum += byte.toInt() and 0xFF
        return sum
    }

    private fun writeMessage(out: OutputStream, command: String, arg0: Int, arg1: Int, data: ByteArray = ByteArray(0)) {
        out.write(command.toByteArray(Charsets.US_ASCII))
        out.write(le32(arg0))
        out.write(le32(arg1))
        out.write(le32(data.size))
        out.write(le32(checksum(data)))
        out.write(le32(cmdInt(command) xor -1))
        out.write(data)
        out.flush()
    }

    private fun readFully(input: InputStream, count: Int): ByteArray? {
        val buffer = ByteArray(count)
        var offset = 0
        while (offset < count) {
            val read = input.read(buffer, offset, count - offset)
            if (read < 0) return null
            offset += read
        }
        return buffer
    }

    /** Reads and verifies one message; null on clean EOF, IOException on any corruption. */
    private fun readMessage(input: InputStream): Msg? {
        val header = readFully(input, 24) ?: return null
        val command = readLe32(header, 0)
        if ((readLe32(header, 20) xor command) != -1) throw IOException("bad ADB magic")
        val length = readLe32(header, 8)
        if (length < 0 || length > MAX_ADB_DATA) throw IOException("bad ADB data length")
        val data = readFully(input, length) ?: throw IOException("truncated ADB message")
        if (readLe32(header, 12) != checksum(data)) throw IOException("bad ADB checksum")
        return Msg(command, readLe32(header, 4), readLe32(header, 16), data)
    }

    /**
     * ADB connect exchange: CNXN with version/maxdata plus a well-formed property payload.
     * True only on a well-formed CNXN reply from adbd — anything else fails the connect.
     */
    private fun adbConnect(socket: SSLSocket): Boolean {
        val properties = "host:Phone Server\u0000system:phoneserver\u0000".toByteArray(Charsets.US_ASCII)
        val payload = le32(ADB_VERSION) + le32(ADB_MAXDATA) + properties
        writeMessage(socket.outputStream, "CNXN", ADB_VERSION, ADB_MAXDATA, payload)
        val reply = readMessage(socket.inputStream) ?: return false
        return reply.cmd == cmdInt("CNXN") && reply.data.size >= 8
    }

    // --- ShizukuBridge-shaped surface ------------------------------------------------------------

    /**
     * Enabled + paired (`pairedAt > 0`) + exporter available on this build — see
     * [readyDecision] for the truth table and why SSID is not part of it (the SSID
     * gate fires in [attemptConnect] when auto-connect actually decides).
     * Deliberately NOT "connected": [exec] auto-connects or falls through.
     */
    fun ready(ctx: Context): Boolean {
        val app = ctx.applicationContext
        return readyDecision(enabled(app), loadMetadata(app)?.paired == true, exporterAvailable())
    }

    /** True when a live ADB connection exists (the [LocalAdbCore.route] tier signal). */
    fun connected(ctx: Context): Boolean = liveSocket() != null

    /** Everything status needs to explain the state instead of just "unavailable". */
    fun status(ctx: Context): JSONObject {
        val app = ctx.applicationContext
        val metadata = loadMetadata(app)
        val isReady = ready(app)
        val isConnected = connected(app)
        return JSONObject()
            .put("enabled", enabled(app))
            .put("paired", metadata?.paired == true)
            .put("ready", isReady)
            .put("connected", isConnected)
            .put("state", currentState(app).wireName)
            .put("shell", isConnected)
            .put("fingerprint", metadata?.fingerprintHex ?: JSONObject.NULL)
            .put("deviceName", metadata?.deviceName ?: JSONObject.NULL)
            .put("peerFingerprint", peerFingerprint ?: JSONObject.NULL)
            .put("trustedSsids", trustedSsids(app).size)
            // Honest wave-14 fields: pairing outcome, exporter availability for this
            // build, whether the auto-connect SSID gate would pass right now (true
            // also when no SSID restriction is configured), the unverified
            // exporter-label NUL question, and the unverified PeerInfo public-key
            // encoding. None of these claim a device-verified pairing.
            .put("pairing", pairingStatus(metadata?.paired == true, lastPairingFailed))
            .put(
                "exporter",
                if (exporterAvailableForSdk(Build.VERSION.SDK_INT)) "available" else "unavailable-api",
            )
            .put("ssidTrusted", autoConnectAllowed(app))
            .put("exporterLabelNul", "unverified-on-device")
            .put("peerInfoKeyEncoding", "spki-der-device-unverified")
            .put("error", lastError ?: JSONObject.NULL)
    }

    /**
     * Runs [command] as the shell user over the live connection, auto-connecting first when
     * paired+enabled and disconnected. Returns null exactly when Shizuku's exec does: the
     * tier cannot run right now, so the caller falls through. A returned [Result] is never
     * `ok` in this build (shell-v1 exit status is unknown — see class KDoc), so a collected
     * result also falls through rather than claiming success. Must not be called on main.
     */
    fun exec(ctx: Context, command: String, timeoutMs: Long = 20_000): Result? {
        val app = ctx.applicationContext
        if (!ready(app)) return null
        synchronized(ioLock) {
            if (liveSocket() == null) {
                // Backoff/connecting waits are honoured without hammering discovery; the
                // scheduled retry (or an explicit requestConnect) drives the next attempt.
                val st = currentState(app)
                if (st != LocalAdbCore.State.PAIRED_DISCONNECTED) return null
                feed(app, LocalAdbCore.Event.CONNECT_REQUESTED)
                if (liveSocket() == null) return null
            }
            return runShell(app, command, timeoutMs)
        }
    }

    /** OPEN `shell:<command>`, drain WRTE (OKAY each) until CLSE/deadline. Never reports ok. */
    private fun runShell(ctx: Context, command: String, timeoutMs: Long): Result {
        val live = liveSocket() ?: return Result(-1, "local ADB not connected")
        val deadline = System.currentTimeMillis() + timeoutMs
        val output = ByteArrayOutputStream()
        var localId = 0
        var remoteId = 0
        var opened = false
        try {
            live.soTimeout = timeoutMs.coerceIn(1L, 120_000L).toInt()
            val out = live.outputStream
            val input = live.inputStream
            localId = synchronized(ioLock) { nextLocalId.also { nextLocalId++ } }
            val destination = "shell:$command\u0000".toByteArray(Charsets.UTF_8)
            writeMessage(out, "OPEN", localId, 0, destination)
            while (System.currentTimeMillis() < deadline) {
                val msg = readMessage(input) ?: return shellFailed(ctx, "local ADB connection closed")
                when (msg.cmd) {
                    cmdInt("OKAY") -> {
                        if (opened || msg.arg1 != localId) return shellFailed(ctx, "unexpected ADB OKAY")
                        opened = true
                        remoteId = msg.arg0
                    }
                    cmdInt("WRTE") -> {
                        if (!opened || msg.arg1 != localId) return shellFailed(ctx, "unexpected ADB WRTE")
                        remoteId = msg.arg0
                        val room = MAX_OUTPUT_BYTES - output.size()
                        if (room > 0) output.write(msg.data, 0, minOf(room, msg.data.size))
                        writeMessage(out, "OKAY", localId, msg.arg0)
                    }
                    cmdInt("CLSE") -> {
                        if (msg.arg1 != localId) return shellFailed(ctx, "unexpected ADB CLSE")
                        runCatching { writeMessage(out, "CLSE", localId, remoteId) }
                        return Result(-1, String(output.toByteArray(), Charsets.UTF_8).trim())
                    }
                    else -> return shellFailed(ctx, "unexpected ADB message")
                }
            }
            return shellFailed(ctx, "local ADB shell timed out")
        } catch (e: Throwable) {
            return shellFailed(ctx, "local ADB shell failed: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    private fun shellFailed(ctx: Context, message: String): Result {
        lastError = message
        closeSocket()
        runCatching { feed(ctx, LocalAdbCore.Event.DISCONNECTED) }
        return Result(-1, message)
    }
}
