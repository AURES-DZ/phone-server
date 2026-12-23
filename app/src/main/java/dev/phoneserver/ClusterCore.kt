package dev.phoneserver

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.FileOutputStream
import java.math.BigInteger
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.net.Socket
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Principal
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.util.LinkedHashSet
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509ExtendedKeyManager
import javax.net.ssl.X509TrustManager

/**
 * Replaces [file] with [bytes] through a temporary file that reaches the disk before the
 * rename, so losing power right after leaves either the old contents or the new, never an
 * empty file.
 */
fun writeDurably(file: File, bytes: ByteArray): Boolean {
    val tmp = File(file.path + ".tmp")
    return try {
        FileOutputStream(tmp).use { it.write(bytes); it.fd.sync() }
        Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        true
    } catch (_: IOException) {
        false
    }
}

/**
 * A phone's identity in a cluster: an EC P-256 key and a self-signed certificate, made on
 * first use. Phones know each other by the SHA-256 fingerprint of that certificate, learned
 * during pairing, so no certificate authority is involved.
 */
class ClusterIdentity private constructor(val key: PrivateKey, val cert: X509Certificate) {
    val fingerprint: String = fingerprint(cert)

    companion object {
        fun load(dir: File): ClusterIdentity {
            dir.mkdirs()
            val keyFile = File(dir, "key.pk8")
            val certFile = File(dir, "cert.der")
            if (!keyFile.exists() || !certFile.exists()) {
                val pair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
                val der = selfSigned(pair.public.encoded, pair.private)
                // Certificate first, so a crash never leaves a key without its certificate.
                writeDurably(certFile, der)
                writeDurably(keyFile, pair.private.encoded)
            }
            val key = KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(keyFile.readBytes()))
            return ClusterIdentity(key, parse(certFile.readBytes()))
        }

        fun parse(der: ByteArray) =
            CertificateFactory.getInstance("X.509").generateCertificate(der.inputStream()) as X509Certificate

        fun fingerprint(cert: X509Certificate): String = sha256(cert.encoded)

        /** A minimal X.509 v1 certificate, valid 2020–2099, signed by its own key. */
        internal fun selfSigned(publicKey: ByteArray, key: PrivateKey): ByteArray {
            val algorithm = Der.seq(Der.oid(1, 2, 840, 10045, 4, 3, 2)) // ecdsa-with-SHA256
            val name = Der.seq(Der.set(Der.seq(Der.oid(2, 5, 4, 3), Der.utf8("Phone Server cluster node"))))
            val serial = BigInteger(1, ByteArray(16).also(SecureRandom()::nextBytes))
            val tbs = Der.seq(
                Der.tlv(0x02, serial.toByteArray()),
                algorithm,
                name,
                Der.seq(Der.tlv(0x17, "200101000000Z".toByteArray()), Der.tlv(0x18, "20991231235959Z".toByteArray())),
                name,
                publicKey, // already a DER SubjectPublicKeyInfo
            )
            val signature = Signature.getInstance("SHA256withECDSA").run { initSign(key); update(tbs); sign() }
            return Der.seq(tbs, algorithm, Der.tlv(0x03, byteArrayOf(0) + signature))
        }
    }
}

/** Just enough DER to write a certificate. */
internal object Der {
    fun tlv(tag: Int, content: ByteArray): ByteArray {
        val n = content.size
        val length = when {
            n < 0x80 -> byteArrayOf(n.toByte())
            n < 0x100 -> byteArrayOf(0x81.toByte(), n.toByte())
            else -> byteArrayOf(0x82.toByte(), (n shr 8).toByte(), n.toByte())
        }
        return byteArrayOf(tag.toByte()) + length + content
    }

    fun seq(vararg items: ByteArray) = tlv(0x30, items.reduce(ByteArray::plus))
    fun set(vararg items: ByteArray) = tlv(0x31, items.reduce(ByteArray::plus))
    fun utf8(s: String) = tlv(0x0c, s.toByteArray())

    fun oid(vararg parts: Long): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        out.write((parts[0] * 40 + parts[1]).toInt())
        for (p in parts.drop(2)) {
            var v = p
            val chunk = ArrayDeque<Int>()
            do { chunk.addFirst((v and 0x7f).toInt()); v = v shr 7 } while (v > 0)
            chunk.forEachIndexed { i, b -> out.write(if (i < chunk.size - 1) b or 0x80 else b) }
        }
        return tlv(0x06, out.toByteArray())
    }
}

fun sha256(data: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }

/**
 * Mutual TLS between phones. Both sides always present their certificate. The server accepts
 * any client certificate at the TLS layer (a stranger may ask to pair) and checks who it is per
 * request; a client pins the server's fingerprint, except on the very first pairing request,
 * where it records it instead and the user compares the resulting code on both phones.
 */
object ClusterTls {
    private val PROTOCOLS = arrayOf("TLSv1.3", "TLSv1.2")

    private class KeyManager(private val id: ClusterIdentity) : X509ExtendedKeyManager() {
        override fun getClientAliases(keyType: String?, issuers: Array<out Principal>?) = arrayOf(ALIAS)
        override fun chooseClientAlias(keyType: Array<out String>?, issuers: Array<out Principal>?, socket: Socket?) = ALIAS
        override fun getServerAliases(keyType: String?, issuers: Array<out Principal>?) = arrayOf(ALIAS)
        override fun chooseServerAlias(keyType: String?, issuers: Array<out Principal>?, socket: Socket?) = ALIAS
        override fun chooseEngineClientAlias(keyType: Array<out String>?, issuers: Array<out Principal>?, engine: SSLEngine?) = ALIAS
        override fun chooseEngineServerAlias(keyType: String?, issuers: Array<out Principal>?, engine: SSLEngine?) = ALIAS
        override fun getCertificateChain(alias: String?) = arrayOf(id.cert)
        override fun getPrivateKey(alias: String?) = id.key
    }

    // Deliberately not the system's CA trust: phones pin each other's self-signed certificates
    // (servers) or check the client's fingerprint on every request (Cluster.handle).
    @android.annotation.SuppressLint("CustomX509TrustManager")
    private class Trust(private val pin: String?, private val seen: (String) -> Unit) : X509TrustManager {
        override fun checkClientTrusted(chain: Array<out X509Certificate>, authType: String?) {
            if (chain.isEmpty()) throw CertificateException("no client certificate")
        }

        override fun checkServerTrusted(chain: Array<out X509Certificate>, authType: String?) {
            if (chain.isEmpty()) throw CertificateException("no server certificate")
            val fp = ClusterIdentity.fingerprint(chain[0])
            if (pin != null && fp != pin) throw CertificateException("this is not the phone that was paired")
            seen(fp)
        }

        override fun getAcceptedIssuers() = arrayOf<X509Certificate>()
    }

    fun server(id: ClusterIdentity): SSLContext =
        SSLContext.getInstance("TLS").apply { init(arrayOf(KeyManager(id)), arrayOf(Trust(null) {}), SecureRandom()) }

    fun configureServer(socket: javax.net.ssl.SSLServerSocket) {
        socket.needClientAuth = true
        socket.enabledProtocols = PROTOCOLS.filter { it in socket.supportedProtocols }.toTypedArray()
    }

    /** The fingerprint of the certificate the client presented, once the handshake is done. */
    fun clientFingerprint(socket: SSLSocket): String? = try {
        (socket.session.peerCertificates.firstOrNull() as? X509Certificate)?.let(ClusterIdentity::fingerprint)
    } catch (_: Exception) { null }

    fun connect(id: ClusterIdentity, host: String, port: Int, pin: String?, timeoutMs: Int = 4000): Pair<SSLSocket, String> {
        var server: String? = null
        val ctx = SSLContext.getInstance("TLS").apply { init(arrayOf(KeyManager(id)), arrayOf(Trust(pin) { server = it }), SecureRandom()) }
        val raw = Socket().apply { connect(InetSocketAddress(host, port), timeoutMs); soTimeout = timeoutMs * 2 }
        val socket = try {
            (ctx.socketFactory.createSocket(raw, host, port, true) as SSLSocket).apply {
                enabledProtocols = PROTOCOLS.filter { it in supportedProtocols }.toTypedArray()
                useClientMode = true
                startHandshake()
            }
        } catch (e: Exception) {
            raw.close()
            throw e
        }
        return socket to (server ?: throw IOException("no server certificate"))
    }

    private const val ALIAS = "node"
}

/** A response from another phone. The body streams; close it (or the connection) when done. */
class PeerResponse(
    val status: Int,
    val headers: Map<String, String>,
    val body: InputStream,
    val socket: SSLSocket,
    /** The server's certificate fingerprint. */
    val fingerprint: String,
) : java.io.Closeable {
    fun text(): String = body.use { it.readBytes().toString(Charsets.UTF_8) }
    fun json(): JSONObject = JSONObject(text().ifEmpty { "{}" })
    override fun close() = try { socket.close() } catch (_: IOException) {}
}

/** HTTP/1.1 over the cluster's TLS: one request per connection, like the server. */
object PeerHttp {
    fun request(
        id: ClusterIdentity, host: String, port: Int, pin: String?,
        method: String, path: String,
        headers: Map<String, String> = emptyMap(),
        length: Long = 0, body: ((OutputStream) -> Unit)? = null,
        timeoutMs: Int = 4000, readTimeoutMs: Int = 15_000,
    ): PeerResponse {
        val (socket, fp) = ClusterTls.connect(id, host, port, pin, timeoutMs)
        try {
            socket.soTimeout = readTimeoutMs
            val out = socket.outputStream.buffered()
            val head = StringBuilder("$method $path HTTP/1.1\r\nHost: ${if (':' in host) "[$host]" else host}:$port\r\n")
            for ((k, v) in headers) {
                require(k.none { it == '\r' || it == '\n' || it == ':' } && v.none { it == '\r' || it == '\n' }) { "bad header" }
                head.append(k).append(": ").append(v).append("\r\n")
            }
            if (length > 0 || method in setOf("POST", "PUT")) head.append("Content-Length: ").append(length).append("\r\n")
            head.append("\r\n")
            out.write(head.toString().toByteArray())
            body?.invoke(out)
            out.flush()
            val input = BufferedInputStream(socket.inputStream)
            val status = readLine(input)?.split(' ')?.getOrNull(1)?.toIntOrNull() ?: throw IOException("bad response from the phone")
            val h = HashMap<String, String>()
            while (true) {
                val line = readLine(input) ?: throw IOException("truncated response")
                if (line.isEmpty()) break
                val i = line.indexOf(':')
                if (i > 0) h[line.substring(0, i).trim().lowercase()] = line.substring(i + 1).trim()
                if (h.size > 64) throw IOException("too many headers")
            }
            val size = h["content-length"]?.toLongOrNull()
            val stream = if (size != null && status != 101) Limited(input, size) else input
            return PeerResponse(status, h, stream, socket, fp)
        } catch (e: Exception) {
            socket.close()
            throw e
        }
    }

    fun json(
        id: ClusterIdentity, host: String, port: Int, pin: String?, method: String, path: String,
        body: JSONObject? = null, timeoutMs: Int = 4000, readTimeoutMs: Int = 15_000,
    ): Pair<Int, JSONObject> {
        val bytes = body?.toString()?.toByteArray()
        request(
            id, host, port, pin, method, path,
            if (bytes != null) mapOf("Content-Type" to "application/json") else emptyMap(),
            bytes?.size?.toLong() ?: 0, bytes?.let { b -> { it.write(b) } }, timeoutMs, readTimeoutMs,
        ).use { r ->
            val text = r.text()
            val json = try { JSONObject(text.ifEmpty { "{}" }) } catch (_: Exception) { JSONObject().put("error", "invalid response") }
            return r.status to json
        }
    }

    private fun readLine(input: InputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val c = input.read()
            if (c < 0) return if (sb.isEmpty()) null else sb.toString()
            if (c == '\n'.code) return sb.toString().trimEnd('\r')
            if (sb.length > 8192) throw IOException("line too long")
            sb.append(c.toChar())
        }
    }

    private class Limited(input: InputStream, private var left: Long) : FilterInputStream(input) {
        override fun read(): Int = if (left <= 0) -1 else super.read().also { if (it >= 0) left-- }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (left <= 0) return -1
            val n = super.read(b, off, minOf(len.toLong(), left).toInt())
            if (n > 0) left -= n
            return n
        }
    }
}

/** Another phone in the cluster, trusted by its certificate [fingerprint]. */
class Peer(
    val id: String,
    @Volatile var name: String,
    @Volatile var model: String,
    val fingerprint: String,
    @Volatile var address: String,
    @Volatile var port: Int,
    /** Last time this phone answered us, in wall-clock milliseconds; 0 means never. */
    @Volatile var lastSeen: Long = 0,
    /**
     * The phone's certificate DER, learned at pairing or from any authenticated cluster
     * connection. Needed to verify its signed SMS wake when the network is down; null until
     * learned, and never trusted unless its fingerprint equals [fingerprint].
     */
    @Volatile var certDer: ByteArray? = null,
) {
    // Every address this phone has been seen at, including [address]. Kept so a phone that
    // moves between Wi-Fi and Tailscale can still be reached at the address that works now.
    private val known = java.util.Collections.synchronizedSet(LinkedHashSet<String>())

    init { if (address.isNotEmpty()) known.add(address) }

    /** Where to try this phone, best first. Never empty strings or forward/proxy addresses. */
    fun candidates(): List<String> = synchronized(known) {
        (listOf(address) + known).filter { it.isNotEmpty() && validHost(it) && !isLocal(it) }.distinct()
    }

    /** Remembers [host]; returns true when it was not known before. */
    fun addAddress(host: String): Boolean {
        if (host.isEmpty() || !validHost(host) || isLocal(host)) return false
        val added = synchronized(known) { known.add(host) }
        if (address.isEmpty()) address = host
        return added
    }

    fun toJson(): JSONObject = JSONObject().put("id", id).put("name", name).put("model", model)
        .put("fingerprint", fingerprint).put("address", address).put("port", port).put("lastSeen", lastSeen)
        .put("addresses", JSONArray().apply { candidates().forEach { put(it) } })
        .apply { certDer?.let { put("cert", java.util.Base64.getEncoder().encodeToString(it)) } }

    companion object {
        fun from(o: JSONObject): Peer? {
            val id = o.optString("id")
            val fp = o.optString("fingerprint")
            if (!ID.matches(id) || !FP.matches(fp)) return null
            val peer = Peer(id, cleanName(o.optString("name")).ifEmpty { "Phone" }, cleanName(o.optString("model")), fp,
                o.optString("address").takeIf { validHost(it) && !isLocal(it) } ?: "",
                o.optInt("port", ClusterState.PORT).takeIf { it in 1..65535 } ?: ClusterState.PORT,
                o.optLong("lastSeen", 0).coerceAtLeast(0))
            val certText = o.optString("cert")
            if (certText.isNotEmpty()) {
                val der = runCatching { java.util.Base64.getDecoder().decode(certText) }.getOrNull()
                if (der != null && der.size <= 8192 && WakeProtocolCore.fingerprintOf(der) == fp) peer.certDer = der
            }
            val list = o.optJSONArray("addresses") ?: o.optJSONArray("ips")
            for (i in 0 until (list?.length() ?: 0)) peer.addAddress(list!!.optString(i))
            return peer
        }

        val ID = Regex("[0-9a-f]{16}")
        val FP = Regex("[0-9a-f]{64}")
        fun cleanName(s: String) = s.filter { !it.isISOControl() }.trim().take(40)

        /** An IPv4/IPv6 literal or a plain hostname: nothing that could smuggle a path or header. */
        fun validHost(s: String) = s.length in 1..253 && Regex("[0-9A-Za-z.:%-]+").matches(s)

        /**
         * This device itself: what a connection seems to come from when it arrives through a
         * local port forward or relay. Never another phone's address.
         */
        fun isLocal(s: String): Boolean {
            val h = s.lowercase()
            if (h == "localhost") return true
            // Only IP literals are parsed, so this never looks a name up.
            val literal = Regex("[0-9.]+").matches(h) || (':' in h && Regex("[0-9a-f:.]+").matches(h))
            if (!literal) return false
            val a = try { InetAddress.getByName(h) } catch (_: Exception) { return false }
            return a.isLoopbackAddress || a.isAnyLocalAddress
        }
    }
}

/**
 * Who is in the cluster, and pairing requests waiting for the user. Pure state, saved through
 * [persist], so the rules can be tested off the phone.
 *
 * Pairing: phone A asks phone B; B shows a 6-digit code made from both certificates and waits
 * for the user to approve it on B. Each phone's code only matches if nobody sits in between.
 * Once approved, members vouch for each other: a phone the user added anywhere is trusted
 * everywhere.
 */
class ClusterState(
    saved: String,
    private val selfFingerprint: String,
    private val clock: () -> Long = System::currentTimeMillis,
    private val persist: (String) -> Unit = {},
) {
    class Pending(val peer: Peer, val code: String, val created: Long) {
        @Volatile var state = "pending" // pending, approved, rejected
    }

    val id: String
    @Volatile var name: String; private set
    private val peers = LinkedHashMap<String, Peer>()
    private val pending = LinkedHashMap<String, Pending>() // by fingerprint
    private val attempts = HashMap<String, MutableList<Long>>() // by address

    init {
        val o = try { JSONObject(saved) } catch (_: Exception) { JSONObject() }
        id = o.optString("id").takeIf(Peer.ID::matches) ?: ByteArray(8).also(SecureRandom()::nextBytes).joinToString("") { "%02x".format(it) }
        name = Peer.cleanName(o.optString("name"))
        o.optJSONArray("peers")?.let { a -> for (i in 0 until a.length()) Peer.from(a.getJSONObject(i))?.let { peers[it.id] = it } }
        if (!o.has("id")) save()
    }

    @Synchronized fun peers(): List<Peer> = peers.values.toList()
    @Synchronized fun peer(id: String) = peers[id]
    @Synchronized fun byFingerprint(fp: String?) = fp?.let { f -> peers.values.firstOrNull { it.fingerprint == f } }

    @Synchronized fun rename(n: String) {
        name = Peer.cleanName(n)
        save()
    }

    /** A pairing request from [peer]; returns the code to compare, or an error message. */
    @Synchronized fun request(peer: Peer, address: String): Result<String> {
        val now = clock()
        expire(now)
        if (peer.fingerprint == selfFingerprint || peer.id == id) return Result.failure(IllegalArgumentException("A phone can't pair with itself"))
        val recent = attempts.getOrPut(address) { mutableListOf() }.apply { removeAll { now - it > RATE_WINDOW } }
        if (recent.size >= RATE_LIMIT && pending[peer.fingerprint] == null) {
            return Result.failure(IllegalStateException("Too many pairing requests; try again in a few minutes"))
        }
        pending[peer.fingerprint]?.let { if (it.state == "pending") return Result.success(it.code) }
        recent.add(now)
        while (pending.size >= MAX_PENDING) pending.remove(pending.keys.first())
        val code = code(selfFingerprint, peer.fingerprint)
        pending[peer.fingerprint] = Pending(peer, code, now)
        return Result.success(code)
    }

    @Synchronized fun pending(): List<Pending> { expire(clock()); return pending.values.filter { it.state == "pending" } }

    /** The state of [fingerprint]'s request: pending, approved, rejected or expired. */
    @Synchronized fun requestState(fingerprint: String): String {
        expire(clock())
        if (byFingerprint(fingerprint) != null) return "approved"
        return pending[fingerprint]?.state ?: "expired"
    }

    /** Approves a request by the requesting phone's id; returns it, now a member. */
    @Synchronized fun approve(peerId: String): Peer? {
        expire(clock())
        val p = pending.values.firstOrNull { it.peer.id == peerId && it.state == "pending" } ?: return null
        p.state = "approved"
        add(p.peer)
        save()
        return p.peer
    }

    @Synchronized fun reject(peerId: String): Boolean {
        val p = pending.values.firstOrNull { it.peer.id == peerId && it.state == "pending" } ?: return false
        p.state = "rejected"
        return true
    }

    /** Adds members a trusted phone told us about; returns the ones that were new. */
    @Synchronized fun addMembers(members: JSONArray?): List<Peer> {
        val added = mutableListOf<Peer>()
        for (i in 0 until (members?.length() ?: 0)) {
            val p = Peer.from(members!!.optJSONObject(i) ?: continue) ?: continue
            if (p.id == id || p.fingerprint == selfFingerprint) continue
            val known = peers[p.id]
            if (known == null) { if (add(p)) added += p }
            else if (known.fingerprint == p.fingerprint) {
                var changed = false
                if (known.address.isEmpty() && p.address.isNotEmpty()) { known.address = p.address; changed = true }
                for (a in p.candidates()) if (known.addAddress(a)) changed = true
                if (changed) save()
            }
        }
        if (added.isNotEmpty()) save()
        return added
    }

    /** Adds [p] unless its id or certificate is already taken by another member. */
    @Synchronized fun add(p: Peer): Boolean {
        if (peers.values.any { it.fingerprint == p.fingerprint && it.id != p.id }) return false
        val known = peers[p.id]
        if (known != null && known.fingerprint != p.fingerprint) return false
        peers[p.id] = p
        save()
        return true
    }

    @Synchronized fun remove(peerId: String): Boolean = (peers.remove(peerId) != null).also { if (it) save() }

    /**
     * Learns [peer]'s certificate from an authenticated cluster connection. Only stored when the
     * certificate really hashes to the paired fingerprint, once; a later key rotation requires a
     * fresh pairing (the peer would have a new fingerprint and id check fails in [add]).
     */
    @Synchronized fun noteCert(peer: Peer, der: ByteArray?) {
        if (der == null || der.isEmpty() || der.size > 8192 || peer.certDer != null) return
        if (WakeProtocolCore.fingerprintOf(der) != peer.fingerprint) return
        peer.certDer = der
        save()
    }

    @Synchronized fun clear() { peers.clear(); save() }

    /**
     * Records where a member was last heard from; only saved when it changed. A loopback source
     * means the request came through a forward on this device, so it says nothing about where
     * the member is.
     */
    @Synchronized fun seen(p: Peer, address: String, info: JSONObject? = null, port: Int? = null) {
        var changed = false
        // Keep the in-memory timestamp exact, but only rewrite state.json about once a minute.
        // The first observation of a peer does not save on its own: pairing already persisted it,
        // and a repeated local address must stay a no-op.
        val now = clock()
        if (p.lastSeen > 0 && now - p.lastSeen > 60_000) { p.lastSeen = now; changed = true }
        else if (now > p.lastSeen) p.lastSeen = now
        if (port != null && port in 1..65535 && port != p.port) { p.port = port; changed = true }
        if (Peer.validHost(address) && !Peer.isLocal(address)) {
            if (p.addAddress(address)) changed = true
            if (address != p.address) { p.address = address; changed = true }
        }
        info?.optString("name")?.let(Peer::cleanName)?.takeIf { it.isNotEmpty() && it != p.name }?.let { p.name = it; changed = true }
        info?.optString("model")?.let(Peer::cleanName)?.takeIf { it.isNotEmpty() && it != p.model }?.let { p.model = it; changed = true }
        if (changed) save()
    }

    private fun expire(now: Long) {
        pending.entries.removeAll { now - it.value.created > PAIR_TIMEOUT }
    }

    @Synchronized private fun save() = persist(JSONObject().put("id", id).put("name", name)
        .put("peers", JSONArray().apply { peers.values.forEach { put(it.toJson()) } }).toString())

    companion object {
        const val PORT = 8801
        /** Bumped when phones on different versions could no longer understand each other. */
        // Bumped when the peer protocol gains a requirement an older build cannot honour. 2 adds
        // the HA heartbeat and lease terms, so a mixed-version cluster would promote on stale data.
        const val PROTOCOL = 2
        const val PAIR_TIMEOUT = 3 * 60_000L
        private const val MAX_PENDING = 4
        private const val RATE_LIMIT = 5
        private const val RATE_WINDOW = 10 * 60_000L

        /** The 6-digit code both phones show, from both certificate fingerprints. */
        fun code(a: String, b: String): String {
            val (x, y) = listOf(a, b).sorted()
            val h = MessageDigest.getInstance("SHA-256").digest("phoneserver-pair-v2|$x|$y".toByteArray())
            val n = ((h[0].toLong() and 0xff) shl 24) or ((h[1].toLong() and 0xff) shl 16) or ((h[2].toLong() and 0xff) shl 8) or (h[3].toLong() and 0xff)
            return "%06d".format(n % 1_000_000)
        }
    }
}

// --- Wave 18: nearby-device cluster join (signed, expiring, anti-replay) -------------------
// Appended helpers, per the wave ownership rule (existing code above is untouched). Pure JVM:
// zero Android imports; the only crypto is java.security (the ClusterIdentity EC P-256 key
// already signs its own certificate with SHA256withECDSA, so signing join requests with the
// same key needs no new key material).

/**
 * Verification gate for a signed cluster join request, decided before any pending entry exists.
 *
 * Signing construction: the requester proves possession of its device identity key
 * ([ClusterIdentity.key], EC P-256) by signing the canonical bytes from [canonicalBytes] with
 * SHA256withECDSA. The target cannot verify that signature from the mTLS channel fingerprint
 * alone (a fingerprint is a hash of the certificate, not a public key), so the pair payload
 * also carries the requester's certificate (base64 DER). Binding is then: the certificate in
 * the payload must hash to the channel-authenticated fingerprint — the mTLS handshake already
 * proved the peer holds the private key for that certificate, and the payload certificate is
 * that same certificate (SHA-256 collision aside) — and the signature must verify under that
 * certificate's public key over a canonical string naming this target.
 */
object JoinGate {
    /** Join-request protocol version inside the signed payload (separate from [ClusterState.PROTOCOL]). */
    const val PROTOCOL = 1

    /** Domain separator / purpose prefix of the canonical signed bytes. */
    const val DOMAIN = "phoneserver-cluster-join-v1"

    /** A signed request is valid for at most this long after it was minted (5 minutes). */
    const val MAX_TTL_MS = 5 * 60_000L

    /**
     * Clock-skew allowance (30 s): a request whose expiry is at most this far in the past, or
     * whose expiry is at most this far beyond [MAX_TTL_MS] in the future, still passes the
     * expiry check. Phones on one LAN can have clocks a few seconds apart; 30 s absorbs that
     * without materially lengthening a 5-minute window.
     */
    const val SKEW_MS = 30_000L

    /**
     * Pairing-attempt rate limit, mirroring the private `ClusterState` constants above
     * (5 attempts per address per 10 minutes there; those constants are file-private to
     * `ClusterState`, so the same values are restated here for the gate's per-fingerprint
     * count). `ClusterState.request` keeps its own per-address limit as a backstop.
     */
    const val RATE_LIMIT = 5
    const val RATE_WINDOW_MS = 10 * 60_000L

    /** Cap on remembered nonces; the eldest (then expired) entries are evicted past this. */
    const val MAX_NONCES = 256

    private val NONCE = Regex("[0-9a-f]{32}")

    /** Named rejection reasons; [wire] is the stable machine-readable name sent to the requester. */
    enum class Reason(val wire: String, val message: String) {
        ACCEPT_DISABLED("accept-disabled", "This phone isn't accepting cluster join requests right now"),
        UNKNOWN_SIGNER("unknown-signer", "Couldn't verify the requesting phone's identity"),
        BAD_SIGNATURE("bad-signature", "The join request signature doesn't verify"),
        EXPIRED("expired", "The join request has expired; ask again from the other phone"),
        REPLAY("replay", "This join request was already used"),
        DUPLICATE_PENDING("duplicate-pending", "That phone already has a join request waiting for approval"),
        SELF("self", "A phone can't pair with itself"),
        RATE_LIMITED("rate-limited", "Too many pairing requests; try again in a few minutes"),
        UNKNOWN_PROTOCOL("unknown-protocol", "Update both phones to the same Phone Server version first"),
    }

    /** The outcome of [decide]: allowed (with a null [reason]) or rejected for exactly one named reason. */
    data class Decision(val allowed: Boolean, val reason: Reason? = null)

    /**
     * A parsed join request. [certificate] is null when the payload carried no usable
     * certificate (missing, oversized or unparseable); [signature] likewise for the signature.
     */
    class Request(
        val protocol: Int,
        val targetFingerprint: String,
        val requesterFingerprint: String,
        val nonce: String,
        val expiresAtMs: Long,
        val certificate: X509Certificate?,
        val signature: ByteArray?,
    )

    /**
     * The canonical bytes that are signed. Fixed field order, `|` separators, hex identities
     * and a decimal expiry: no field can smuggle another field's boundary.
     * `"phoneserver-cluster-join-v1|v=<protocol>|target=<hex64>|requester=<hex64>|nonce=<hex32>|expires=<epochMs>"` (UTF-8).
     */
    fun canonicalBytes(protocol: Int, targetFingerprint: String, requesterFingerprint: String, nonce: String, expiresAtMs: Long): ByteArray =
        "$DOMAIN|v=$protocol|target=$targetFingerprint|requester=$requesterFingerprint|nonce=$nonce|expires=$expiresAtMs".toByteArray(Charsets.UTF_8)

    /** SHA256withECDSA signature under [key] (the device identity key signs its own certificate the same way). */
    fun sign(key: PrivateKey, data: ByteArray): ByteArray =
        Signature.getInstance("SHA256withECDSA").run { initSign(key); update(data); sign() }

    /** True when [signature] is a valid signature over [data] under [publicKey]; malformed signatures are false, never an exception. */
    fun verify(publicKey: java.security.PublicKey, data: ByteArray, signature: ByteArray): Boolean = runCatching {
        Signature.getInstance("SHA256withECDSA").run { initVerify(publicKey); update(data); verify(signature) }
    }.getOrDefault(false)

    /** A fresh single-use nonce: 16 SecureRandom bytes as 32 lowercase hex characters. */
    fun newNonce(): String = ByteArray(16).also(SecureRandom()::nextBytes).joinToString("") { "%02x".format(it) }

    /**
     * Builds the signed `join` object the requester puts inside its pair payload. [targetFingerprint]
     * is the target identity the requester learned over the (unpinned) mTLS hello channel;
     * [identity] signs with its own key and presents its own certificate for binding.
     */
    fun build(identity: ClusterIdentity, targetFingerprint: String, nowMs: Long): JSONObject {
        val nonce = newNonce()
        val expiresAtMs = nowMs + MAX_TTL_MS
        val signature = sign(identity.key, canonicalBytes(PROTOCOL, targetFingerprint, identity.fingerprint, nonce, expiresAtMs))
        val b64 = java.util.Base64.getEncoder()
        return JSONObject()
            .put("v", PROTOCOL)
            .put("target", targetFingerprint)
            .put("requester", identity.fingerprint)
            .put("nonce", nonce)
            .put("expiresAt", expiresAtMs)
            .put("cert", b64.encodeToString(identity.cert.encoded))
            .put("signature", b64.encodeToString(signature))
    }

    /** Parses a `join` object (null in, null out); unusable cert/signature bytes become null fields, never exceptions. */
    fun parse(join: JSONObject?): Request? {
        if (join == null) return null
        val decoder = java.util.Base64.getDecoder()
        val cert = join.optString("cert").takeIf { it.isNotEmpty() }?.let { text ->
            // A P-256 self-signed cert is well under 1 KB; anything far larger is not one of ours.
            runCatching { decoder.decode(text) }.getOrNull()
                ?.takeIf { it.size <= 8192 }
                ?.let { runCatching { ClusterIdentity.parse(it) }.getOrNull() }
        }
        val signature = join.optString("signature").takeIf { it.isNotEmpty() }?.let { text ->
            runCatching { decoder.decode(text) }.getOrNull()?.takeIf { it.size in 1..512 }
        }
        return Request(
            protocol = join.optInt("v", -1),
            targetFingerprint = join.optString("target"),
            requesterFingerprint = join.optString("requester"),
            nonce = join.optString("nonce"),
            expiresAtMs = join.optLong("expiresAt", 0L),
            certificate = cert,
            signature = signature,
        )
    }

    /**
     * The gate decision, in a fixed order so the named reason is stable:
     * accept-disabled -> self -> unknown-protocol -> unknown-signer (no usable certificate, a
     * certificate whose fingerprint is not the channel fingerprint, or a signed requester that
     * is not the channel fingerprint) -> expired (outside `[now - SKEW, now + MAX_TTL + SKEW]`)
     * -> bad-signature (signature missing/invalid, or signed for a different target)
     * -> replay -> duplicate-pending -> rate-limited.
     *
     * The nonce is consumed only when every check passes, so a rejected attempt does not burn
     * the nonce. [nonces] methods are individually synchronized; a caller handling concurrent
     * pair requests should also serialize decide+consume+pending creation (Cluster does, under
     * its join lock). [recentAttempts] is the caller's already-recorded attempt count for this
     * fingerprint in the current window (see [RateLimiter]); [hasPending] is whether this
     * fingerprint already has a pending entry.
     */
    fun decide(
        acceptJoins: Boolean,
        selfFingerprint: String,
        channelFingerprint: String,
        request: Request?,
        nowMs: Long,
        hasPending: Boolean,
        recentAttempts: Int,
        nonces: NonceCache,
    ): Decision {
        fun reject(reason: Reason) = Decision(false, reason)

        if (!acceptJoins) return reject(Reason.ACCEPT_DISABLED)
        if (channelFingerprint == selfFingerprint) return reject(Reason.SELF)
        val req = request ?: return reject(Reason.UNKNOWN_SIGNER)
        if (req.requesterFingerprint == selfFingerprint || req.targetFingerprint == req.requesterFingerprint) {
            return reject(Reason.SELF)
        }
        if (req.protocol != PROTOCOL) return reject(Reason.UNKNOWN_PROTOCOL)
        val cert = req.certificate ?: return reject(Reason.UNKNOWN_SIGNER)
        if (!Peer.FP.matches(req.requesterFingerprint) || !Peer.FP.matches(req.targetFingerprint) || !NONCE.matches(req.nonce)) {
            return reject(Reason.UNKNOWN_SIGNER)
        }
        // The payload certificate must be the certificate the mTLS channel authenticated, and
        // the signed requester must be that same channel identity; either mismatch is a signer
        // presented over somebody else's channel.
        if (ClusterIdentity.fingerprint(cert) != channelFingerprint) return reject(Reason.UNKNOWN_SIGNER)
        if (req.requesterFingerprint != channelFingerprint) return reject(Reason.UNKNOWN_SIGNER)
        if (req.expiresAtMs <= 0 || req.expiresAtMs < nowMs - SKEW_MS || req.expiresAtMs > nowMs + MAX_TTL_MS + SKEW_MS) {
            return reject(Reason.EXPIRED)
        }
        // A signature minted for another target is not valid here, however valid it is there.
        if (req.targetFingerprint != selfFingerprint) return reject(Reason.BAD_SIGNATURE)
        val signature = req.signature ?: return reject(Reason.BAD_SIGNATURE)
        val canonical = canonicalBytes(req.protocol, req.targetFingerprint, req.requesterFingerprint, req.nonce, req.expiresAtMs)
        if (!verify(cert.publicKey, canonical, signature)) return reject(Reason.BAD_SIGNATURE)

        val nonceKey = "${req.requesterFingerprint}:${req.nonce}"
        if (nonces.contains(nonceKey, nowMs)) return reject(Reason.REPLAY)
        if (hasPending) return reject(Reason.DUPLICATE_PENDING)
        if (recentAttempts >= RATE_LIMIT) return reject(Reason.RATE_LIMITED)
        if (!nonces.consume(nonceKey, req.expiresAtMs, nowMs)) return reject(Reason.REPLAY)
        return Decision(true)
    }

    /**
     * Single-use nonce memory: `key -> expiry` in insertion order, pruned once a nonce's own
     * signed expiry (plus [SKEW_MS]) has passed — after that the request itself is expired, so
     * forgetting the nonce cannot reopen replay. Bounded to [maxEntries]; past the cap the
     * eldest entries are evicted (expired ones are pruned first on every call).
     */
    class NonceCache(private val maxEntries: Int = MAX_NONCES) {
        private val seen = LinkedHashMap<String, Long>()

        @Synchronized fun contains(key: String, nowMs: Long): Boolean {
            prune(nowMs)
            return seen.containsKey(key)
        }

        /** Records [key] until [expiresAtMs]; false when [key] was already consumed (a replay). */
        @Synchronized fun consume(key: String, expiresAtMs: Long, nowMs: Long): Boolean {
            prune(nowMs)
            if (seen.containsKey(key)) return false
            seen[key] = expiresAtMs
            while (seen.size > maxEntries) seen.remove(seen.keys.first())
            return true
        }

        @Synchronized fun size(nowMs: Long): Int {
            prune(nowMs)
            return seen.size
        }

        private fun prune(nowMs: Long) {
            seen.entries.removeAll { nowMs > it.value + SKEW_MS }
        }
    }

    /**
     * Per-key pairing-attempt timestamps in a sliding window. The caller records every attempt
     * (accepted or not); [recentCount] is the count [decide] compares against [RATE_LIMIT].
     * Keys whose windows have fully passed are dropped on the next call, and the key map is
     * capped (eldest key evicted) so minted-fingerprint floods cannot grow it without bound.
     */
    class RateLimiter(
        private val limit: Int = RATE_LIMIT,
        private val windowMs: Long = RATE_WINDOW_MS,
        private val maxKeys: Int = 1024,
    ) {
        private val attempts = LinkedHashMap<String, MutableList<Long>>()

        @Synchronized fun recentCount(key: String, nowMs: Long): Int {
            prune(nowMs)
            return attempts[key]?.size ?: 0
        }

        @Synchronized fun record(key: String, nowMs: Long) {
            prune(nowMs)
            attempts.getOrPut(key) { mutableListOf() }.add(nowMs)
            while (attempts.size > maxKeys) attempts.remove(attempts.keys.first())
        }

        /** True when another attempt for [key] is within the limit at [nowMs]. */
        @Synchronized fun allowed(key: String, nowMs: Long): Boolean = recentCount(key, nowMs) < limit

        private fun prune(nowMs: Long) {
            val each = attempts.entries.iterator()
            while (each.hasNext()) {
                val entry = each.next()
                entry.value.removeAll { nowMs - it > windowMs }
                if (entry.value.isEmpty()) each.remove()
            }
        }
    }
}


/**
 * A member's call state, clamped to idle/ringing/offhook/unknown (CLUSTERCALL-R1).
 * Reads only the state field: never the number, the contact or any call content.
 */
internal fun memberCallState(status: JSONObject?): String =
    CallStateCore.fromWire(status?.optString("telephonyCallState"))
