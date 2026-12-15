package dev.phoneserver

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Locale
import java.util.TimeZone
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509ExtendedKeyManager
import javax.net.ssl.X509ExtendedTrustManager
import java.net.Socket

/**
 * The phone's MCP gateway CA: the single trusted channel for projects outside this phone
 * ("Trusted universal MCP gateway" in docs/ROADMAP.md, first slice).
 *
 * Trust model and custody, as the item prescribes:
 * - One CA keypair, generated on the device on first issuance and kept in app-private
 *   storage under `filesDir/phone-ca/` (`ca-key.pk8`, `ca-cert.der`), following the
 *   [ClusterIdentity] precedent (EC P-256, durable writes, certificate written first).
 *   The CA private key is never exported: no endpoint returns it, and losing half the
 *   pair fails closed instead of silently minting a replacement CA everyone must re-trust.
 * - Clients generate their own keypair and a CSR (PKCS#10, ECDSA-with-SHA256); the phone
 *   admin issues by signing the CSR through the dashboard-gated `POST /api/mcp/ca/issue`.
 *   The client private key never touches the phone — there is no keypair-export mode.
 * - Certificates are short-lived (<= 30 days, see [McpCore.certValidityDays]), per
 *   project/session, with the permission level (L0 default) and scopes fixed by the admin
 *   at issuance and recorded phone-side in `issued.json` (fingerprint, project, level,
 *   scopes, justification, expiry, revocation). Rotation is issuing a replacement while
 *   the old certificate is still valid (overlap), then revoking the old one.
 * - [verifyClientCert] is the per-handshake gate a future mTLS listener must run through
 *   its trust manager: strict chain signature against this CA, validity window, and the
 *   revocation list, each failure a named [Verdict] for the audit log. There is **no TLS
 *   listener in this slice**: the dashboard port is plain HTTP, so [Mcp] can only see a
 *   certificate fingerprint (`Request.peer`) when a request arrives over a TLS transport
 *   at all — today it never does for /mcp. The auth branch in [Mcp] is therefore dormant
 *   (seam documented there); what's real now is the CA, issuance, the registry, the named
 *   verify decisions, and their tests.
 */
class PhoneCa(private val dir: File) {
    private val keyFile get() = File(dir, "ca-key.pk8")
    private val certFile get() = File(dir, "ca-cert.der")
    private val registryFile get() = File(dir, "issued.json")

    @Volatile private var ca: Pair<PrivateKey, X509Certificate>? = null

    private fun caPair(): Pair<PrivateKey, X509Certificate> =
        ca ?: synchronized(this) { ca ?: loadOrCreate().also { ca = it } }

    /** The CA certificate, generating the CA pair on first use (issuance only). */
    val caCertificate: X509Certificate get() = caPair().second

    /** SHA-256 fingerprint of the CA certificate, like [ClusterIdentity.fingerprint]. */
    val caFingerprint: String get() = fingerprintOfDer(caCertificate.encoded)

    /**
     * The CA fingerprint from disk without generating anything (status/settings reads must
     * stay side-effect free while the gateway is off), or null when no CA exists yet.
     */
    fun peekFingerprint(): String? {
        val f = certFile
        if (!f.isFile) return null
        if (!keyFile.isFile) throw IllegalStateException("phone CA is half-present (cert without key); refusing to invent a new CA")
        return fingerprintOfDer(ClusterIdentity.parse(f.readBytes()).encoded)
    }

    private fun loadOrCreate(): Pair<PrivateKey, X509Certificate> {
        val hasKey = keyFile.isFile
        val hasCert = certFile.isFile
        if (hasKey != hasCert) {
            // Fail closed: a one-sided pair means tampering or a torn write outside the
            // durable-write order. Never silently rotate the trust anchor.
            throw IllegalStateException("phone CA is half-present (key=$hasKey cert=$hasCert); refusing to invent a new CA")
        }
        if (!hasKey) {
            dir.mkdirs()
            val pair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
            val der = buildCertificate(
                subjectDer = caName(), spkiDer = pair.public.encoded,
                issuerDer = caName(), issuerKey = pair.private,
                notBeforeMs = System.currentTimeMillis() - 86_400_000L,
                notAfterMs = System.currentTimeMillis() + CA_VALIDITY_MS, ca = true,
            )
            writeDurably(certFile, der) // certificate first, like ClusterIdentity
            writeDurably(keyFile, pair.private.encoded)
            return pair.private to ClusterIdentity.parse(der)
        }
        val key = KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(keyFile.readBytes()))
        val cert = ClusterIdentity.parse(certFile.readBytes())
        // The stored key must actually be the cert's key, or every signature we mint is a lie.
        val probe = "phone-ca-self-check".toByteArray()
        val sig = Signature.getInstance("SHA256withECDSA").run { initSign(key); update(probe); sign() }
        val ok = try {
            Signature.getInstance("SHA256withECDSA").run { initVerify(cert.publicKey); update(probe); verify(sig) }
        } catch (_: Exception) { false }
        if (!ok) throw IllegalStateException("phone CA key does not match its certificate; refusing to issue")
        return key to cert
    }

    // --- issuance -----------------------------------------------------------------------------

    /**
     * Signs a client CSR (PKCS#10 DER) into a short-lived client certificate and records it
     * in the phone-side registry. [level]/[scopes] come from [McpCore.certScopesFor] (already
     * the level ceiling intersected with the admin's request); [validityDays] is clamped by
     * [McpCore.certValidityDays] at the endpoint. Throws [IllegalArgumentException] with a
     * named reason for a malformed, non-ECDSA or badly-signed CSR.
     */
    @Synchronized
    fun issue(
        csrDer: ByteArray, project: String, level: String, scopes: List<String>,
        justification: String, validityDays: Int, nowMs: Long = System.currentTimeMillis(),
    ): Pair<ByteArray, IssuedCert> {
        val csr = parseCsr(csrDer)
        val (caKey, caCert) = caPair()
        val days = validityDays.coerceIn(1, McpCore.CERT_MAX_VALIDITY_DAYS)
        val certDer = buildCertificate(
            subjectDer = csr.subjectDer, spkiDer = csr.spkiDer,
            issuerDer = caCert.subjectX500Principal.encoded, issuerKey = caKey,
            notBeforeMs = nowMs, notAfterMs = nowMs + days * 86_400_000L, ca = false,
        )
        val record = IssuedCert(
            project = project, fingerprint = fingerprintOfDer(certDer), level = level,
            scopes = scopes, justification = justification.take(200),
            created = nowMs, expiresAt = nowMs + days * 86_400_000L, revoked = false,
        )
        writeRegistry(issued() + record)
        return certDer to record
    }

    // --- registry -----------------------------------------------------------------------------

    data class IssuedCert(
        val project: String, val fingerprint: String, val level: String,
        val scopes: List<String>, val justification: String,
        val created: Long, val expiresAt: Long, val revoked: Boolean,
    ) {
        fun expired(now: Long = System.currentTimeMillis()) = now > expiresAt

        fun json(now: Long = System.currentTimeMillis()): JSONObject = JSONObject()
            .put("project", project).put("fingerprint", fingerprint).put("level", level)
            .put("scopes", JSONArray(scopes)).put("justification", justification)
            .put("created", created).put("expiresAt", expiresAt)
            .put("revoked", revoked).put("expired", expired(now))

        companion object {
            fun fromJson(o: JSONObject): IssuedCert? {
                val project = o.optString("project")
                val fingerprint = o.optString("fingerprint")
                val level = o.optString("level")
                if (project.isEmpty() || fingerprint.length != 64 || level !in McpCore.CERT_LEVELS) return null
                val scopes = o.optJSONArray("scopes")?.let { a ->
                    (0 until a.length()).map { a.optString(it) }.filter { it in McpCore.SCOPES }
                } ?: return null
                return IssuedCert(project, fingerprint, level, scopes, o.optString("justification"),
                    o.optLong("created"), o.optLong("expiresAt"), o.optBoolean("revoked"))
            }
        }
    }

    /**
     * Every issued certificate, read fresh from disk (the file is the single source of truth,
     * so an external edit or a second instance can never resurrect a revoked entry). A corrupt
     * or malformed registry fails closed: silently dropping a revoked record would un-revoke it.
     */
    @Synchronized
    fun issued(): List<IssuedCert> {
        val f = registryFile
        if (!f.isFile) return emptyList()
        val arr = try { JSONArray(f.readText()) } catch (e: Exception) {
            throw IllegalStateException("phone CA registry is unreadable; refusing to guess", e)
        }
        return (0 until arr.length()).map { i ->
            arr.optJSONObject(i)?.let(IssuedCert::fromJson)
                ?: throw IllegalStateException("phone CA registry entry $i is malformed; refusing to guess")
        }
    }

    fun findByFingerprint(fingerprint: String): IssuedCert? =
        issued().firstOrNull { it.fingerprint.equals(fingerprint, ignoreCase = true) }

    /** Fingerprints of every revoked certificate — the list a handshake check consults. */
    fun revokedFingerprints(): Set<String> = issued().filter { it.revoked }.map { it.fingerprint }.toSet()

    /** Revokes by fingerprint; false when no such certificate was issued. Takes effect at once. */
    @Synchronized
    fun revoke(fingerprint: String): Boolean {
        val all = issued()
        val idx = all.indexOfFirst { it.fingerprint.equals(fingerprint, ignoreCase = true) }
        if (idx < 0 || all[idx].revoked) return idx >= 0
        val updated = all.toMutableList().also { it[idx] = all[idx].copy(revoked = true) }
        writeRegistry(updated)
        return true
    }

    private fun writeRegistry(records: List<IssuedCert>) {
        dir.mkdirs()
        val arr = JSONArray()
        records.forEach { r ->
            arr.put(JSONObject().put("project", r.project).put("fingerprint", r.fingerprint)
                .put("level", r.level).put("scopes", JSONArray(r.scopes))
                .put("justification", r.justification).put("created", r.created)
                .put("expiresAt", r.expiresAt).put("revoked", r.revoked))
        }
        if (!writeDurably(registryFile, arr.toString().toByteArray())) {
            throw IllegalStateException("could not persist the phone CA registry")
        }
    }

    // --- certificate/CSR construction and verification ------------------------------------------

    enum class Verdict { OK, MALFORMED, WRONG_CA, EXPIRED, NOT_YET_VALID, REVOKED }

    data class Csr(val subjectDer: ByteArray, val spkiDer: ByteArray, val publicKey: PublicKey)

    companion object {
        /** CA validity when minted (10 years); issuance validity is the short-lived <=30d bound. */
        const val CA_VALIDITY_MS = 10L * 365 * 86_400_000L

        /** SHA-256 fingerprint of a certificate DER — the same value [ClusterIdentity.fingerprint] reports. */
        fun fingerprintOfDer(der: ByteArray): String = sha256(der)

        /** PEM armor for a certificate or CSR DER blob. */
        fun pemOf(der: ByteArray, label: String = "CERTIFICATE"): String {
            val b64 = Base64.getMimeEncoder(64, "\n".toByteArray()).encodeToString(der)
            return "-----BEGIN $label-----\n$b64\n-----END $label-----\n"
        }

        /** Decodes a base64 CSR, accepting PEM armor and surrounding whitespace. */
        fun decodeCsrB64(text: String): ByteArray {
            val cleaned = text.lines().filter { !it.trim().startsWith("-----") }.joinToString("").trim()
            if (cleaned.isEmpty()) throw IllegalArgumentException("empty CSR")
            return try { Base64.getMimeDecoder().decode(cleaned) }
            catch (_: IllegalArgumentException) { throw IllegalArgumentException("CSR is not valid base64") }
        }

        /**
         * The per-handshake chain check a TLS terminator must run: parse, revocation,
         * issuer + signature against [ca], then the validity window. Order matters for the
         * *named* reason: a revoked certificate says REVOKED even past its expiry, and a
         * badly-signed one says WRONG_CA before anyone looks at its dates.
         */
        fun verifyClientCert(
            leafDer: ByteArray, ca: X509Certificate,
            revokedFingerprints: Collection<String>, nowMs: Long = System.currentTimeMillis(),
        ): Verdict {
            val leaf = try { ClusterIdentity.parse(leafDer) } catch (_: Exception) { return Verdict.MALFORMED }
            if (revokedFingerprints.any { it.equals(fingerprintOfDer(leafDer), ignoreCase = true) }) return Verdict.REVOKED
            if (!leaf.issuerX500Principal.encoded.contentEquals(ca.subjectX500Principal.encoded)) return Verdict.WRONG_CA
            val verified = try {
                leaf.verify(ca.publicKey); true
            } catch (_: Exception) { false }
            if (!verified) return Verdict.WRONG_CA
            if (nowMs < leaf.notBefore.time) return Verdict.NOT_YET_VALID
            if (nowMs > leaf.notAfter.time) return Verdict.EXPIRED
            return Verdict.OK
        }

        /**
         * Minimal PKCS#10 parsing, pure DER: outer SEQ { CertificationRequestInfo, algId,
         * signature }. Only ECDSA-with-SHA256 CSRs are accepted (the cluster precedent key
         * type); the self-signature over the request info must verify with the requested key.
         */
        fun parseCsr(der: ByteArray): Csr {
            fun malformed(why: String): Nothing = throw IllegalArgumentException("malformed CSR: $why")
            val reader = DerReader(der)
            val top = reader.read() ?: malformed("truncated")
            if (top.tag != 0x30 || !reader.atEnd()) malformed("not a single SEQUENCE")
            val parts = DerReader.children(top)
            if (parts.size != 3) malformed("expected 3 fields, found ${parts.size}")
            val (info, algId, signatureBits) = parts
            if (info.tag != 0x30 || algId.tag != 0x30 || signatureBits.tag != 0x03) malformed("unexpected field tags")
            val algOid = DerReader.children(algId).firstOrNull() ?: malformed("empty signature algorithm")
            if (algOid.tag != 0x06 || !algOid.content.contentEquals(ECDSA_SHA256_OID_CONTENT)) {
                throw IllegalArgumentException("unsupported CSR signature algorithm (only ECDSA-with-SHA256)")
            }
            val infoParts = DerReader.children(info)
            if (infoParts.size < 3) malformed("CertificationRequestInfo has ${infoParts.size} fields")
            val subject = infoParts[1]
            val spki = infoParts[2]
            if (subject.tag != 0x30 || spki.tag != 0x30) malformed("subject/public key are not SEQUENCEs")
            val publicKey = try {
                KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(spki.full))
            } catch (_: Exception) {
                throw IllegalArgumentException("CSR public key is not a usable EC key")
            }
            val sigContent = signatureBits.content
            if (sigContent.isEmpty() || sigContent[0].toInt() != 0) malformed("signature BIT STRING")
            val verified = try {
                Signature.getInstance("SHA256withECDSA").run {
                    initVerify(publicKey); update(info.full); verify(sigContent.copyOfRange(1, sigContent.size))
                }
            } catch (_: Exception) { false }
            if (!verified) throw IllegalArgumentException("CSR signature does not verify")
            return Csr(subject.full, spki.full, publicKey)
        }

        private val ECDSA_SHA256_OID_CONTENT = byteArrayOf(0x2a, 0x86.toByte(), 0x48, 0xce.toByte(), 0x3d, 0x04, 0x03, 0x02)

        private fun caName(): ByteArray =
            Der.seq(Der.set(Der.seq(Der.oid(2, 5, 4, 3), Der.utf8("Phone Server MCP CA"))))

        private fun generalizedTime(ms: Long): ByteArray {
            val fmt = SimpleDateFormat("yyyyMMddHHmmss'Z'", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }
            return Der.tlv(0x18, fmt.format(java.util.Date(ms)).toByteArray())
        }

        /**
         * An X.509 v3 certificate: [0] version, random serial, issuer, validity, subject,
         * SPKI (already DER), and basic-constraints/key-usage/extended-key-usage extensions,
         * signed SHA256withECDSA by [issuerKey]. Mirrors the [ClusterIdentity.selfSigned]
         * builder, extended to v3 so the CA bit and client-auth usage are explicit.
         */
        internal fun buildCertificate(
            subjectDer: ByteArray, spkiDer: ByteArray, issuerDer: ByteArray, issuerKey: PrivateKey,
            notBeforeMs: Long, notAfterMs: Long, ca: Boolean,
            serial: BigInteger = BigInteger(1, ByteArray(16).also(SecureRandom()::nextBytes)),
        ): ByteArray {
            val algorithm = Der.seq(Der.oid(1, 2, 840, 10045, 4, 3, 2)) // ecdsa-with-SHA256
            fun extension(oid: ByteArray, value: ByteArray) = Der.seq(oid, Der.tlv(0x04, value))
            val basicConstraints = extension(
                Der.oid(2, 5, 29, 19),
                if (ca) Der.seq(Der.tlv(0x01, byteArrayOf(0xff.toByte()))) else Der.tlv(0x30, ByteArray(0)),
            )
            // keyUsage BIT STRING: CA signs certificates/CRLs (bits 5,6); a client signs (bit 0).
            val keyUsage = extension(
                Der.oid(2, 5, 29, 15),
                if (ca) Der.tlv(0x03, byteArrayOf(1, 0x06)) else Der.tlv(0x03, byteArrayOf(7, 0x80.toByte())),
            )
            val extensions = if (ca) Der.seq(basicConstraints, keyUsage) else Der.seq(
                basicConstraints, keyUsage,
                extension(Der.oid(2, 5, 29, 37), Der.seq(Der.oid(1, 3, 6, 1, 5, 5, 7, 3, 2))), // clientAuth
            )
            val tbs = Der.seq(
                Der.tlv(0xa0, Der.tlv(0x02, byteArrayOf(2))),
                Der.tlv(0x02, serial.toByteArray()),
                algorithm,
                issuerDer,
                Der.seq(generalizedTime(notBeforeMs), generalizedTime(notAfterMs)),
                subjectDer,
                spkiDer,
                Der.tlv(0xa3, extensions),
            )
            val signature = Signature.getInstance("SHA256withECDSA").run { initSign(issuerKey); update(tbs); sign() }
            return Der.seq(tbs, algorithm, Der.tlv(0x03, byteArrayOf(0) + signature))
        }

        // --- trusted gateway listener (wave 21, appended): server identity + handshake gate ------
        //
        // The listener is an ordinary [dev.phoneserver.Http] over this context, exactly like the
        // cluster port ([ClusterTls]): Http.start binds an SSLServerSocket and applies
        // ClusterTls.configureServer (client-auth REQUIRED, TLSv1.3/TLSv1.2 filtered to the
        // supported set), then Http.serve runs the handshake and hands Mcp.handle the verified
        // peer fingerprint as Request.peer. The CA certificate is the server identity (clients
        // pin [fingerprintOfDer] of it, learned at enrollment) and the CA key signs the handshake.

        /** Default dedicated mTLS port for the MCP gateway: free of 8800/8801/8022/8080, of
         *  AdGuard's 8443 and of every port in the module catalog at the time of writing. */
        const val GATEWAY_DEFAULT_PORT = 8446

        /** Handshake attempts per client-certificate fingerprint per minute on the listener. */
        const val GATEWAY_FINGERPRINT_ATTEMPTS_PER_MINUTE = 30

        /** Handshake attempts per source address per minute on the listener (all certificates). */
        const val GATEWAY_IP_ATTEMPTS_PER_MINUTE = 120

        /** Whether [port] may serve as the gateway's mTLS port: bindable by an unrooted app
         *  (no low ports) and not already Phone Server's own dashboard, cluster, web or SSH port. */
        fun validGatewayPort(port: Int, sshPort: Int): Boolean =
            port in 1024..65535 && port != 8800 && port != 8801 && port != 8080 && port != sshPort

        /**
         * The [SSLContext] for the gateway listener: server identity [cert]/[key] (the phone CA
         * pair) and a trust manager that runs the full per-handshake gate — [verifyClientCert]
         * (revocation, issuer + signature against this CA, validity window) — after the
         * [rateAllow] attempt budget. A refusal reports its named [Verdict] (or RATE_LIMITED)
         * through [onDenied] for the audit log and fails the handshake closed, so a bearer-only
         * or wrong-CA client never reaches HTTP on this profile. Registry binding (a chain-valid
         * certificate the phone never issued) is deliberately left to Mcp.handle, which refuses
         * it as UNKNOWN there; revocation/expiry are re-checked there too against the registry
         * read fresh per request.
         */
        fun serverSslContextFor(
            key: PrivateKey, cert: X509Certificate,
            revokedFingerprints: () -> Collection<String>,
            rateAllow: (fingerprint: String?, clientIp: String?) -> Boolean,
            onDenied: (verdict: String, fingerprint: String?, client: String) -> Unit,
        ): SSLContext = SSLContext.getInstance("TLS").apply {
            init(
                arrayOf(GatewayKeyManager(key, cert)),
                arrayOf(GatewayTrustManager(cert, revokedFingerprints, rateAllow, onDenied)),
                SecureRandom(),
            )
        }
    }

    /**
     * The stored CA keypair without generating anything (wave 21): null when no CA exists yet,
     * so starting the gateway listener never silently mints a trust anchor — the admin issues
     * the first certificate first. A half-present or mismatched pair throws, like [caPair],
     * because guessing which half to trust would be worse than refusing to listen.
     */
    fun peekKeyPair(): Pair<PrivateKey, X509Certificate>? {
        val hasKey = keyFile.isFile
        val hasCert = certFile.isFile
        if (!hasKey && !hasCert) return null
        if (hasKey != hasCert) {
            throw IllegalStateException("phone CA is half-present (key=$hasKey cert=$hasCert); refusing to invent a new CA")
        }
        val key = KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(keyFile.readBytes()))
        val cert = ClusterIdentity.parse(certFile.readBytes())
        val probe = "phone-ca-self-check".toByteArray()
        val sig = Signature.getInstance("SHA256withECDSA").run { initSign(key); update(probe); sign() }
        val ok = try {
            Signature.getInstance("SHA256withECDSA").run { initVerify(cert.publicKey); update(probe); verify(sig) }
        } catch (_: Exception) { false }
        if (!ok) throw IllegalStateException("phone CA key does not match its certificate; refusing to listen")
        return key to cert
    }
}

/** Bounds-checked DER reader for the CSR parser: single-byte tags, definite lengths to 0x82. */
private class DerReader(private val bytes: ByteArray) {
    data class Tlv(val tag: Int, val content: ByteArray, val full: ByteArray)

    private var pos = 0

    fun atEnd() = pos == bytes.size

    fun read(): Tlv? {
        if (pos >= bytes.size) return null
        val start = pos
        val tag = bytes[pos++].toInt() and 0xff
        if (tag and 0x1f == 0x1f) throw IllegalArgumentException("malformed CSR: multi-byte tag")
        if (pos >= bytes.size) throw IllegalArgumentException("malformed CSR: truncated length")
        val first = bytes[pos++].toInt() and 0xff
        val length = when {
            first < 0x80 -> first
            first == 0x81 -> {
                if (pos >= bytes.size) throw IllegalArgumentException("malformed CSR: truncated length")
                bytes[pos++].toInt() and 0xff
            }
            first == 0x82 -> {
                if (pos + 1 >= bytes.size) throw IllegalArgumentException("malformed CSR: truncated length")
                ((bytes[pos].toInt() and 0xff) shl 8) or (bytes[pos + 1].toInt() and 0xff).also { pos += 2 }
            }
            else -> throw IllegalArgumentException("malformed CSR: unsupported length form")
        }
        if (length < 0 || pos + length > bytes.size) throw IllegalArgumentException("malformed CSR: truncated value")
        val content = bytes.copyOfRange(pos, pos + length)
        pos += length
        return Tlv(tag, content, bytes.copyOfRange(start, pos))
    }

    companion object {
        fun children(tlv: Tlv): List<Tlv> {
            val reader = DerReader(tlv.content)
            val out = mutableListOf<Tlv>()
            while (!reader.atEnd()) out += reader.read()
                ?: throw IllegalArgumentException("malformed CSR: truncated field")
            return out
        }
    }
}

// --- trusted gateway listener (wave 21, appended): handshake attempt budget + TLS managers ------

/**
 * A small fixed-window attempt budget for gateway handshakes (wave 21): at most [maxAttempts]
 * accepted attempts per key (a certificate fingerprint, or a source address) inside
 * [windowMs]. Handshakes are the expensive unauthenticated operation on the listener (ECDSA
 * verification per attempt), so the budget is charged before [PhoneCa.verifyClientCert] runs.
 * A null/empty key is never charged: the plain trust-manager callback carries no socket, and
 * lumping every such attempt into one shared "unknown" bucket would let one peer lock out all
 * the others. The key map is cleared wholesale past [MAX_KEYS] (the Mcp.hits precedent) so a
 * key-flooding peer cannot grow memory without bound. Pure and clock-injectable for tests.
 */
class GatewayHandshakeRateLimiter(private val maxAttempts: Int, private val windowMs: Long = 60_000L) {
    private val attempts = HashMap<String, MutableList<Long>>()

    @Synchronized
    fun allow(key: String?, nowMs: Long = System.currentTimeMillis()): Boolean {
        if (key.isNullOrEmpty()) return true
        val limit = maxAttempts.coerceAtLeast(1)
        if (attempts.size > MAX_KEYS) attempts.clear()
        val list = attempts.getOrPut(key) { mutableListOf() }
        list.removeAll { it <= nowMs - windowMs }
        if (list.size >= limit) return false
        list.add(nowMs)
        return true
    }

    companion object {
        /** Keys tracked before the map resets; bounds memory under a per-key flood. */
        const val MAX_KEYS = 1024
    }
}

/** Presents the phone CA pair as the gateway listener's server identity (mirrors ClusterTls). */
private class GatewayKeyManager(
    private val key: PrivateKey,
    private val cert: X509Certificate,
) : X509ExtendedKeyManager() {
    override fun getClientAliases(keyType: String?, issuers: Array<out java.security.Principal>?) = arrayOf(ALIAS)
    override fun chooseClientAlias(keyType: Array<out String>?, issuers: Array<out java.security.Principal>?, socket: Socket?) = ALIAS
    override fun getServerAliases(keyType: String?, issuers: Array<out java.security.Principal>?) = arrayOf(ALIAS)
    override fun chooseServerAlias(keyType: String?, issuers: Array<out java.security.Principal>?, socket: Socket?) = ALIAS
    override fun chooseEngineClientAlias(keyType: Array<out String>?, issuers: Array<out java.security.Principal>?, engine: SSLEngine?) = ALIAS
    override fun chooseEngineServerAlias(keyType: String?, issuers: Array<out java.security.Principal>?, engine: SSLEngine?) = ALIAS
    override fun getCertificateChain(alias: String?) = arrayOf(cert)
    override fun getPrivateKey(alias: String?) = key

    private companion object { const val ALIAS = "phone-ca" }
}

/**
 * The gateway listener's client-certificate gate (wave 21): charges the attempt budget, then
 * runs [PhoneCa.verifyClientCert] against the phone CA with the registry's revocation list read
 * fresh for this handshake. Any non-OK verdict is reported by name through [onDenied] (the
 * audit seam in Mcp) and fails the handshake — the request never reaches HTTP, so there is no
 * bearer downgrade on the CA profile. An unreadable registry fails closed as UNKNOWN rather
 * than guessing an empty revocation list.
 */
private class GatewayTrustManager(
    private val ca: X509Certificate,
    private val revokedFingerprints: () -> Collection<String>,
    private val rateAllow: (fingerprint: String?, clientIp: String?) -> Boolean,
    private val onDenied: (verdict: String, fingerprint: String?, client: String) -> Unit,
) : X509ExtendedTrustManager() {

    override fun checkClientTrusted(chain: Array<out X509Certificate>, authType: String?) =
        verifyClient(chain, authType, null)

    override fun checkClientTrusted(chain: Array<out X509Certificate>, authType: String?, socket: Socket?) =
        verifyClient(chain, authType, socket)

    override fun checkClientTrusted(chain: Array<out X509Certificate>, authType: String?, engine: SSLEngine?) =
        verifyClient(chain, authType, null)

    private fun verifyClient(chain: Array<out X509Certificate>, authType: String?, socket: Socket?) {
        val ip = socket?.inetAddress?.hostAddress
        val client = ip ?: "unknown"
        val leaf = chain.firstOrNull()
        if (leaf == null) {
            val verdict = if (rateAllow(null, ip)) "MALFORMED" else "RATE_LIMITED"
            onDenied(verdict, null, client)
            throw CertificateException("no client certificate")
        }
        val fingerprint = PhoneCa.fingerprintOfDer(leaf.encoded)
        if (!rateAllow(fingerprint, ip)) {
            onDenied("RATE_LIMITED", fingerprint, client)
            throw CertificateException("too many handshake attempts")
        }
        val revoked = try {
            revokedFingerprints()
        } catch (e: Exception) {
            onDenied("UNKNOWN", fingerprint, client)
            throw CertificateException("phone CA registry unreadable", e)
        }
        val verdict = PhoneCa.verifyClientCert(leaf.encoded, ca, revoked)
        if (verdict != PhoneCa.Verdict.OK) {
            onDenied(verdict.name, fingerprint, client)
            throw CertificateException("client certificate refused: ${verdict.name}")
        }
    }

    override fun checkServerTrusted(chain: Array<out X509Certificate>, authType: String?) {
        throw CertificateException("the MCP gateway listener never acts as a TLS client")
    }

    fun checkServerTrusted(chain: Array<out X509Certificate>, authType: String?, socket: SSLSocket?) {
        throw CertificateException("the MCP gateway listener never acts as a TLS client")
    }

    override fun checkServerTrusted(chain: Array<out X509Certificate>, authType: String?, engine: SSLEngine?) {
        throw CertificateException("the MCP gateway listener never acts as a TLS client")
    }

    override fun checkServerTrusted(chain: Array<out X509Certificate>, authType: String?, socket: Socket?) {
        throw CertificateException("the MCP gateway listener never acts as a TLS client")
    }

    /** Advertises the phone CA as the one acceptable issuer, so clients pick their issued cert. */
    override fun getAcceptedIssuers(): Array<X509Certificate> = arrayOf(ca)
}
