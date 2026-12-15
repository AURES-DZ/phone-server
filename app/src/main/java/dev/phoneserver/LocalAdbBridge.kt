package dev.phoneserver

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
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
 * - Discovery: [NsdManager] browse/resolve for `_adb-tls-connect._tcp`, mirroring
 *   `NetworkDiscovery` (serialized resolves, multicast lock), feeding
 *   [LocalAdbCore.parseCandidates]. Only `127.0.0.1:<port>` ([LocalAdbCore.Candidate.target])
 *   is ever dialled; mDNS hosts are never trusted as targets.
 * - TLS: client-certificate `SSLSocket` to loopback, mirroring `ClusterTls` (extended key
 *   manager, TLS 1.3/1.2 filter). The adbd certificate is unpinned (loopback only) and its
 *   fingerprint recorded for status.
 * - ADB framing: the public 24-byte message header (little-endian command/args, byte-sum
 *   checksum, magic = command XOR 0xFFFFFFFF) is encoded and verified on every message, and
 *   a connection counts as live only when adbd answers CNXN with a well-formed reply.
 *
 * Where the wire stops (honest limits — never dressed up as success):
 *
 * - SPAKE2 pairing core IS implemented and vector-tested ([Spake2Core]: BoringSSL SPAKE25519
 *   over Edwards25519, HKDF peer-info key, pairing-packet/PeerInfo framing), but the bridge
 *   still cannot complete a pairing in this build: there is no pairing-code entry path (no
 *   code is accepted or stored here) and the pairing-socket client (TLS exporter bytes +
 *   PeerInfo exchange over `_adb-tls-pairing`) is not wired, so the password material the
 *   core needs cannot be formed here. [startPairing] therefore still generates/keeps the
 *   keypair, then feeds [LocalAdbCore.Event.PAIRING_FAILED] back through the state machine:
 *   the bridge stays UNPAIRED and [ready] stays false. First pairing remains an on-device
 *   check; adbd interoperability of the core is not claimed from JVM vectors alone.
 * - Shell exit status is unavailable over the v1 `shell:` service, and the v2 exit-packet
 *   semantics are not device-verified here, so [exec] never reports `ok` (exit is always -1,
 *   "unknown"). Callers must fall through to the next tier; resolving exit semantics must
 *   land together with the pairing-socket client, before any phone can report paired.
 * - The CNXN property payload format adbd expects is sent well-formed but is unverified
 *   against a real adbd; a bad reply simply fails the connect (backoff), never a false
 *   CONNECTED.
 *
 * Threading: [exec]/[requestConnect] perform blocking discovery and socket I/O and must not
 * be called on the main thread (discovery callbacks are posted to the main handler; a main-
 * thread call would wait out the bounded discovery timeout and fail closed). One shell
 * stream at a time; there is no ADB multiplexing.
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

    private val PROTOCOLS = arrayOf("TLSv1.3", "TLSv1.2")

    @Volatile var lastError: String? = null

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
                is LocalAdbCore.Effect.OpenPairing -> failPairing(ctx)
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
     * SPAKE2 stop boundary: the [Spake2Core] PAKE, HKDF peer-info key, and pairing-packet/
     * PeerInfo framing are implemented and JVM-vector-tested, but this bridge still cannot
     * run the exchange — there is no pairing-code entry path supplying a code, and the
     * pairing-socket client (pairing-port discovery, TLS exporter bytes for
     * [Spake2Core.passwordMaterialForCode], PeerInfo exchange) is not wired in this build.
     * Opening the pairing service therefore fails the ceremony through the core
     * (PAIRING_CODE_WAITING -> UNPAIRED) instead of pretending to wait for a code. The future
     * socket client replaces this body only: behind the same default-off enable pref it must
     * form the password material from the entered code + TLS exporter, run the exchange via
     * [Spake2Core], persist `pairedAt` in the metadata ONLY on a successful PeerInfo
     * exchange, and feed [LocalAdbCore.Event.PAIRING_APPROVED]; on a wrong code or timeout it
     * feeds [LocalAdbCore.Event.PAIRING_FAILED]. No pairing code is accepted or stored here.
     */
    private fun failPairing(ctx: Context) {
        lastError = "Local ADB pairing (SPAKE2) cannot complete in this build; nothing was paired. " +
            "The SPAKE2 core is implemented and tested, but this build has no pairing-code entry " +
            "and the pairing-socket client (TLS exporter + PeerInfo exchange) is not wired yet. " +
            "First pairing is an on-device check that remains to be done."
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
     * Starts the pairing ceremony through the core. Today this honestly fails: the keypair
     * is generated/kept, then the SPAKE2 stop boundary ([failPairing] — no code-entry path
     * and no pairing-socket client wired yet, see its KDoc) returns the bridge to UNPAIRED.
     */
    fun startPairing(ctx: Context): Pair<Boolean, String> {
        val app = ctx.applicationContext
        if (!enabled(app)) return false to "Turn on Local ADB on this phone first."
        if (currentState(app) == LocalAdbCore.State.PAIRING_CODE_WAITING) {
            return false to "Pairing is already waiting for a code."
        }
        val transition = feed(app, LocalAdbCore.Event.START_PAIRING)
        return if (transition.reason == LocalAdbCore.REASON_PAIRING_STARTED) {
            false to (lastError ?: "Pairing failed")
        } else {
            false to "Can't start pairing now (state: ${currentState(app).wireName})."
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

    /** Paired + enabled. Deliberately NOT "connected": [exec] auto-connects or falls through. */
    fun ready(ctx: Context): Boolean {
        val app = ctx.applicationContext
        return enabled(app) && loadMetadata(app)?.paired == true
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
            .put("pairing", "spake2-core-not-wired")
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
