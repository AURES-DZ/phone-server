package dev.phoneserver

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.net.ServerSocket
import java.net.Socket
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.util.concurrent.CopyOnWriteArrayList
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509ExtendedKeyManager
import javax.net.ssl.X509TrustManager

/**
 * Wave 21 (trusted MCP gateway listener): the pure handshake-outcome -> decision mapping the
 * listener composes — [PhoneCa.verifyClientCert] (the exact call the trust manager makes per
 * handshake) into [McpCore.gatewayDecision] (the exact call Mcp.handle makes), the auth-time
 * level intersection, the handshake attempt budget, the listener start-status table, and one
 * loopback socket test of the real TLS stack (Http + gateway SSLContext), mirroring
 * ClusterTest.mutualTlsCarriesTheClientIdentityAndPinsTheServer. No Android, no threads beyond
 * Http's own pool; the socket test is three local handshakes and stays well under 10 s.
 */
class PhoneCaListenerTest {
    @get:Rule val tmp = TemporaryFolder()

    /** Fixed instant (2027-01-15) so validity-window decisions are deterministic. */
    private val t0 = 1_800_000_000_000L

    private fun ecKeyPair(): KeyPair = KeyPairGenerator.getInstance("EC")
        .apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()

    private fun name(cn: String) = Der.seq(Der.set(Der.seq(Der.oid(2, 5, 4, 3), Der.utf8(cn))))

    private fun csrFor(pair: KeyPair, cn: String = "sanad"): ByteArray {
        val alg = Der.seq(Der.oid(1, 2, 840, 10045, 4, 3, 2)) // ecdsa-with-SHA256
        val info = Der.seq(Der.tlv(0x02, byteArrayOf(0)), name(cn), pair.public.encoded)
        val sig = Signature.getInstance("SHA256withECDSA").run { initSign(pair.private); update(info); sign() }
        return Der.seq(info, alg, Der.tlv(0x03, byteArrayOf(0) + sig))
    }

    private fun issue(ca: PhoneCa, pair: KeyPair, level: String = "L0", scopes: List<String> = listOf("read"),
                      days: Int = 30, now: Long = t0) =
        ca.issue(csrFor(pair), "sanad", level, scopes, "listener test", days, now)

    /** The decision string Mcp.handle feeds [McpCore.gatewayDecision] for a registry row. */
    private fun registryVerdict(rec: PhoneCa.IssuedCert?, now: Long): String = when {
        rec == null -> "UNKNOWN"
        rec.revoked -> "REVOKED"
        rec.expired(now) -> "EXPIRED"
        else -> "OK"
    }

    // --- handshake outcome -> decision -----------------------------------------------------------

    @Test fun validCertReachesCertOkWithIntersectedScopes() {
        val ca = PhoneCa(tmp.newFolder("ca"))
        val (der, rec) = issue(ca, ecKeyPair(), level = "L1", scopes = listOf("read", "write", "services"))
        assertEquals(PhoneCa.Verdict.OK, PhoneCa.verifyClientCert(der, ca.caCertificate, ca.revokedFingerprints(), t0))
        val found = ca.findByFingerprint(rec.fingerprint)!!
        assertEquals(McpCore.GatewayAuth.CERT_OK,
            McpCore.gatewayDecision(true, rec.fingerprint, registryVerdict(found, t0)))
        // The ScopedToken Mcp.certScopedToken builds: level ceiling intersected at auth time.
        val scopes = McpCore.certScopesFor(found.level, found.scopes)!!
        val token = McpCore.ScopedToken(label = "cert:${found.project}", project = found.project, hash = "",
            created = found.created, scopes = scopes)
        // Project-bound exactly like a scoped token: runTool passes the fixed project, so only
        // project tools are allowed at all, and L1 (no "files") still cannot edit them.
        assertTrue(McpCore.toolAllowed(McpCore.TOOLS.first { it.name == "read_project_file" }, token.scopes.toSet(), token.project))
        assertFalse(McpCore.toolAllowed(McpCore.TOOLS.first { it.name == "write_project_file" }, token.scopes.toSet(), token.project))
        assertFalse(McpCore.toolAllowed(McpCore.TOOLS.first { it.name == "get_status" }, token.scopes.toSet(), token.project))
    }

    @Test fun revokedCertIsDeniedByName() {
        val ca = PhoneCa(tmp.newFolder("ca"))
        val (der, rec) = issue(ca, ecKeyPair())
        assertTrue(ca.revoke(rec.fingerprint))
        // The handshake gate refuses it (verifyClientCert is the trust manager's call)...
        assertEquals(PhoneCa.Verdict.REVOKED,
            PhoneCa.verifyClientCert(der, ca.caCertificate, ca.revokedFingerprints(), t0))
        // ...and the registry half names the same refusal if it ever reaches Mcp.handle.
        assertEquals(McpCore.GatewayAuth.DENY_REVOKED,
            McpCore.gatewayDecision(true, rec.fingerprint, registryVerdict(ca.findByFingerprint(rec.fingerprint), t0)))
    }

    @Test fun expiredAndNotYetValidCertsAreDeniedByName() {
        val ca = PhoneCa(tmp.newFolder("ca"))
        val (der, rec) = issue(ca, ecKeyPair())
        assertEquals(PhoneCa.Verdict.EXPIRED,
            PhoneCa.verifyClientCert(der, ca.caCertificate, emptySet(), t0 + 31 * 86_400_000L))
        assertEquals(McpCore.GatewayAuth.DENY_EXPIRED, McpCore.gatewayDecision(true, rec.fingerprint,
            registryVerdict(ca.findByFingerprint(rec.fingerprint), t0 + 31 * 86_400_000L)))
        assertEquals(PhoneCa.Verdict.NOT_YET_VALID,
            PhoneCa.verifyClientCert(der, ca.caCertificate, emptySet(), t0 - 60_000))
        assertEquals(McpCore.GatewayAuth.DENY_NOT_YET_VALID,
            McpCore.gatewayDecision(true, rec.fingerprint, "NOT_YET_VALID"))
    }

    @Test fun wrongCaAndMalformedCertsAreDeniedByName() {
        val ca = PhoneCa(tmp.newFolder("ca"))
        val other = PhoneCa(tmp.newFolder("other"))
        val (foreignDer, _) = issue(other, ecKeyPair())
        assertEquals(PhoneCa.Verdict.WRONG_CA,
            PhoneCa.verifyClientCert(foreignDer, ca.caCertificate, emptySet(), t0))
        assertEquals(McpCore.GatewayAuth.DENY_WRONG_CA,
            McpCore.gatewayDecision(true, PhoneCa.fingerprintOfDer(foreignDer), "WRONG_CA"))
        assertEquals(PhoneCa.Verdict.MALFORMED,
            PhoneCa.verifyClientCert(byteArrayOf(1, 2, 3), ca.caCertificate, emptySet(), t0))
        assertEquals(McpCore.GatewayAuth.DENY_MALFORMED,
            McpCore.gatewayDecision(true, PhoneCa.fingerprintOfDer(byteArrayOf(1, 2, 3)), "MALFORMED"))
    }

    @Test fun chainValidButUnregisteredCertIsUnknownNotCertOk() {
        val dir = tmp.newFolder("ca")
        val ca = PhoneCa(dir)
        val (der, rec) = issue(ca, ecKeyPair())
        // Chain + dates are valid, so the trust manager lets the handshake complete...
        assertEquals(PhoneCa.Verdict.OK, PhoneCa.verifyClientCert(der, ca.caCertificate, emptySet(), t0))
        // ...but with no registry row the binding check in Mcp.handle refuses it as UNKNOWN.
        File(dir, "issued.json").delete()
        assertNull(ca.findByFingerprint(rec.fingerprint))
        assertEquals(McpCore.GatewayAuth.DENY_UNKNOWN_CERT,
            McpCore.gatewayDecision(true, rec.fingerprint, registryVerdict(null, t0)))
        // The CA certificate itself is likewise never a registered client certificate.
        assertNull(ca.findByFingerprint(ca.caFingerprint))
    }

    @Test fun widenedRegistryRowStillCapsAtLevelCeiling() {
        fun rec(level: String, scopes: List<String>) = PhoneCa.IssuedCert(
            project = "sanad", fingerprint = "a".repeat(64), level = level, scopes = scopes,
            justification = "", created = t0, expiresAt = t0 + 86_400_000L, revoked = false)

        // A tampered/widened row cannot escape its level: L0 keeps read only, L1 loses files.
        val widenedL0 = rec("L0", listOf("read", "write", "services"))
        assertEquals(listOf("read"), McpCore.certScopesFor(widenedL0.level, widenedL0.scopes))
        assertEquals(listOf("read", "write"), McpCore.certScopesFor("L1", listOf("read", "write", "files")))
        // A row that would drop read (or names an unknown level) is refused, never widened.
        val noRead = rec("L1", listOf("write"))
        assertNull(McpCore.certScopesFor(noRead.level, noRead.scopes))
        assertNull(McpCore.certScopesFor("L9", listOf("read")))
    }

    // --- attempt budget + port policy ------------------------------------------------------------

    @Test fun handshakeRateLimiterBudgetsPerKeyAndSlides() {
        val limiter = GatewayHandshakeRateLimiter(3, 60_000L)
        assertTrue(limiter.allow("fp:aaa", 1_000L))
        assertTrue(limiter.allow("fp:aaa", 1_001L))
        assertTrue(limiter.allow("fp:aaa", 1_002L))
        assertFalse(limiter.allow("fp:aaa", 1_003L)) // budget for this fingerprint is spent
        assertTrue(limiter.allow("fp:bbb", 1_003L)) // keys are independent
        assertTrue(limiter.allow("ip:1.2.3.4", 1_003L))
        // Past the window the oldest attempts age out and the same fingerprint may retry.
        assertTrue(limiter.allow("fp:aaa", 61_001L))
        // No key (the plain trust-manager callback without a socket) is never charged.
        repeat(5) { assertTrue(limiter.allow(null, 1_003L)) }
        val one = GatewayHandshakeRateLimiter(1, 60_000L)
        assertTrue(one.allow("k", 0L))
        assertFalse(one.allow("k", 0L))
    }

    @Test fun gatewayPortPolicyAndDefault() {
        assertEquals(8446, PhoneCa.GATEWAY_DEFAULT_PORT)
        assertTrue(PhoneCa.validGatewayPort(8446, 8022))
        assertTrue(PhoneCa.validGatewayPort(1024, 8022))
        assertFalse(PhoneCa.validGatewayPort(1023, 8022))
        assertFalse(PhoneCa.validGatewayPort(65_536, 8022))
        assertFalse(PhoneCa.validGatewayPort(8800, 8022)) // dashboard
        assertFalse(PhoneCa.validGatewayPort(8801, 8022)) // cluster
        assertFalse(PhoneCa.validGatewayPort(8080, 8022)) // web
        assertFalse(PhoneCa.validGatewayPort(8022, 8022)) // the configured SSH port
        assertTrue(PhoneCa.validGatewayPort(8022, 9000)) // free again under another SSH port
    }

    @Test fun listenerStartStatusTable() {
        fun status(gateway: Boolean = true, mcp: Boolean = true, hasCa: Boolean = true,
                   portValid: Boolean = true, bindError: String? = null) =
            Mcp.gatewayListenerStartStatus(gateway, mcp, hasCa, portValid, bindError)

        assertEquals("DISABLED", status(gateway = false))
        assertEquals("DISABLED", status(mcp = false))
        assertEquals("BAD_PORT", status(portValid = false, hasCa = false))
        assertEquals("NO_CA", status(hasCa = false))
        assertEquals("PORT_IN_USE", status(bindError = "PORT_IN_USE"))
        assertEquals("FAILED", status(bindError = "FAILED"))
        assertEquals("RUNNING", status())
    }

    // --- loopback socket test (real TLS stack) ----------------------------------------------------

    private fun clientContext(key: PrivateKey, leaf: X509Certificate, serverCaFingerprint: String): SSLContext {
        val keyManager = object : X509ExtendedKeyManager() {
            override fun getClientAliases(keyType: String?, issuers: Array<out java.security.Principal>?) = arrayOf("client")
            override fun chooseClientAlias(keyType: Array<out String>?, issuers: Array<out java.security.Principal>?, socket: Socket?) = "client"
            override fun getServerAliases(keyType: String?, issuers: Array<out java.security.Principal>?) = arrayOf("client")
            override fun chooseServerAlias(keyType: String?, issuers: Array<out java.security.Principal>?, socket: Socket?) = "client"
            override fun chooseEngineClientAlias(keyType: Array<out String>?, issuers: Array<out java.security.Principal>?, engine: SSLEngine?) = "client"
            override fun chooseEngineServerAlias(keyType: Array<out String>?, issuers: Array<out java.security.Principal>?, engine: SSLEngine?) = "client"
            override fun getCertificateChain(alias: String?) = arrayOf(leaf)
            override fun getPrivateKey(alias: String?) = key
        }
        val trustManager = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>, authType: String?) {
                throw CertificateException("this client never receives client certificates")
            }

            override fun checkServerTrusted(chain: Array<out X509Certificate>, authType: String?) {
                // Pin the phone CA certificate the gateway presents as its server identity.
                if (PhoneCa.fingerprintOfDer(chain[0].encoded) != serverCaFingerprint) {
                    throw CertificateException("unexpected server certificate")
                }
            }

            override fun getAcceptedIssuers() = arrayOf<X509Certificate>()
        }
        return SSLContext.getInstance("TLS").apply { init(arrayOf(keyManager), arrayOf(trustManager), SecureRandom()) }
    }

    /** One HTTPS request on a fresh TLS connection; returns (status, body). Throws IOException when the handshake is refused. */
    private fun httpsGet(port: Int, key: PrivateKey, leaf: X509Certificate, serverCaFingerprint: String): Pair<Int, String> {
        val socket = clientContext(key, leaf, serverCaFingerprint).socketFactory
            .createSocket("127.0.0.1", port) as SSLSocket
        return socket.use { s ->
            s.soTimeout = 4_000
            s.enabledProtocols = arrayOf("TLSv1.3", "TLSv1.2")
                .filter { it in s.supportedProtocols }.toTypedArray()
            s.startHandshake()
            s.getOutputStream().write("GET /mcp HTTP/1.1\r\nHost: 127.0.0.1\r\n\r\n".toByteArray())
            s.getOutputStream().flush()
            val text = s.getInputStream().readBytes().toString(Charsets.UTF_8)
            val status = text.lineSequence().firstOrNull()?.split(' ')?.getOrNull(1)?.toIntOrNull() ?: -1
            status to text.substringAfter("\r\n\r\n")
        }
    }

    private fun refused(port: Int, key: PrivateKey, leaf: X509Certificate, serverCaFingerprint: String): Boolean =
        try {
            httpsGet(port, key, leaf, serverCaFingerprint).first != 200
        } catch (_: IOException) {
            true // TLS alert / reset: the handshake was refused, by design (no HTTP response)
        }

    private fun awaitDenied(denied: List<String>, verdict: String) {
        repeat(40) {
            if (verdict in denied) return
            Thread.sleep(50)
        }
    }

    @Test fun gatewayListenerAcceptsIssuedCertAndRefusesWrongCaAndRevoked() {
        val ca = PhoneCa(tmp.newFolder("gw-ca"))
        val now = System.currentTimeMillis()
        val client = ecKeyPair()
        val (leafDer, rec) = issue(ca, client, now = now)
        val leaf = ClusterIdentity.parse(leafDer)
        val denied = CopyOnWriteArrayList<String>()
        val pair = ca.peekKeyPair()!!
        val serverContext = PhoneCa.serverSslContextFor(
            key = pair.first, cert = pair.second,
            revokedFingerprints = { ca.revokedFingerprints() },
            rateAllow = { _, _ -> true }, // the budget itself is pinned by the pure test above
            onDenied = { verdict, _, _ -> denied.add(verdict) },
        )
        val http = Http(0, serverContext) { r ->
            Response.json(JSONObject().put("peer", r.peer ?: JSONObject.NULL))
        }
        http.start()
        try {
            val port = http.localPort
            // An issued certificate completes mTLS and Http reports its fingerprint as the peer.
            val (status, body) = httpsGet(port, client.private, leaf, ca.caFingerprint)
            assertEquals(200, status)
            assertEquals(rec.fingerprint, JSONObject(body).getString("peer"))

            // A certificate from another CA never reaches HTTP: handshake refused, named WRONG_CA.
            val other = PhoneCa(tmp.newFolder("other-ca"))
            val foreignPair = ecKeyPair()
            val (foreignDer, _) = issue(other, foreignPair, now = now)
            assertTrue(refused(port, foreignPair.private, ClusterIdentity.parse(foreignDer), ca.caFingerprint))
            awaitDenied(denied, "WRONG_CA")
            assertTrue(denied.contains("WRONG_CA"))

            // Revocation takes effect on the very next handshake (registry read fresh per attempt).
            assertTrue(ca.revoke(rec.fingerprint))
            assertTrue(refused(port, client.private, leaf, ca.caFingerprint))
            awaitDenied(denied, "REVOKED")
            assertTrue(denied.contains("REVOKED"))
        } finally {
            http.stop()
        }
    }

    @Test fun listenerBindOnTakenPortThrowsBindException() {
        val ca = PhoneCa(tmp.newFolder("ca"))
        ca.caCertificate // mint the pair peekKeyPair reads
        val pair = ca.peekKeyPair()!!
        val serverContext = PhoneCa.serverSslContextFor(
            key = pair.first, cert = pair.second,
            revokedFingerprints = { emptyList() },
            rateAllow = { _, _ -> true },
            onDenied = { _, _, _ -> },
        )
        ServerSocket(0).use { held ->
            val http = Http(held.localPort, serverContext) { Response.ok() }
            // Mcp.startGatewayListener maps this BindException to the PORT_IN_USE status above.
            assertThrows(java.net.BindException::class.java) { http.start() }
        }
    }
}
