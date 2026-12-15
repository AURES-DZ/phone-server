package dev.phoneserver

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.Signature
import java.security.spec.ECGenParameterSpec

class PhoneCaTest {
    @get:Rule val tmp = TemporaryFolder()

    /** Fixed instant (2027-01-15) so validity-window decisions are deterministic. */
    private val t0 = 1_800_000_000_000L

    private fun ecKeyPair(): KeyPair = KeyPairGenerator.getInstance("EC")
        .apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()

    private fun name(cn: String) = Der.seq(Der.set(Der.seq(Der.oid(2, 5, 4, 3), Der.utf8(cn))))

    /** A minimal PKCS#10 CSR: SEQ { SEQ { 0, subject, spki }, algId, BIT STRING signature }. */
    private fun csr(spki: ByteArray, signKey: PrivateKey, cn: String = "sanad"): ByteArray {
        val alg = Der.seq(Der.oid(1, 2, 840, 10045, 4, 3, 2)) // ecdsa-with-SHA256
        val info = Der.seq(Der.tlv(0x02, byteArrayOf(0)), name(cn), spki)
        val sig = Signature.getInstance("SHA256withECDSA").run { initSign(signKey); update(info); sign() }
        return Der.seq(info, alg, Der.tlv(0x03, byteArrayOf(0) + sig))
    }

    private fun csrFor(pair: KeyPair, cn: String = "sanad") = csr(pair.public.encoded, pair.private, cn)

    private fun issue(ca: PhoneCa, pair: KeyPair, level: String = "L0", scopes: List<String> = listOf("read"),
                      days: Int = 30, now: Long = t0, justification: String = "test enrollment") =
        ca.issue(csrFor(pair), "sanad", level, scopes, justification, days, now)

    @Test fun caGeneratesOnceAndPersists() {
        val dir = tmp.newFolder("ca")
        val first = PhoneCa(dir)
        val cert = first.caCertificate
        assertTrue(File(dir, "ca-key.pk8").isFile)
        assertTrue(File(dir, "ca-cert.der").isFile)
        assertTrue(cert.basicConstraints != -1) // CA:TRUE
        assertTrue(cert.keyUsage[5]) // certSign
        cert.verify(cert.publicKey) // self-signed

        val second = PhoneCa(dir)
        assertEquals(first.caFingerprint, second.caFingerprint)
        assertEquals(first.caFingerprint, PhoneCa.fingerprintOfDer(cert.encoded))
        assertEquals(first.caFingerprint, ClusterIdentity.fingerprint(cert))
        assertEquals(first.caFingerprint, second.peekFingerprint())
    }

    @Test fun peekDoesNotGenerate() {
        val dir = tmp.newFolder("fresh")
        assertNull(PhoneCa(dir).peekFingerprint())
        assertFalse(File(dir, "ca-cert.der").exists())
        assertFalse(File(dir, "ca-key.pk8").exists())
    }

    @Test fun halfPresentCaFailsClosed() {
        val dir = tmp.newFolder("half")
        PhoneCa(dir).caCertificate
        File(dir, "ca-key.pk8").delete()
        assertThrows(IllegalStateException::class.java) { PhoneCa(dir).caCertificate }
        assertThrows(IllegalStateException::class.java) { PhoneCa(dir).peekFingerprint() }
    }

    @Test fun issueAndVerifyChain() {
        val ca = PhoneCa(tmp.newFolder("ca"))
        val client = ecKeyPair()
        val (certDer, rec) = issue(ca, client)
        val leaf = ClusterIdentity.parse(certDer)

        assertEquals(PhoneCa.Verdict.OK, PhoneCa.verifyClientCert(certDer, ca.caCertificate, ca.revokedFingerprints(), t0))
        assertEquals(rec.fingerprint, PhoneCa.fingerprintOfDer(certDer))
        assertEquals(rec.fingerprint, ClusterIdentity.fingerprint(leaf))
        assertTrue(leaf.subjectX500Principal.name.contains("sanad")) // CSR subject carried through
        assertEquals(ca.caCertificate.subjectX500Principal, leaf.issuerX500Principal)
        assertEquals(-1, leaf.basicConstraints) // end entity, not a CA
        assertTrue(leaf.keyUsage[0]) // digitalSignature
        assertFalse(leaf.keyUsage[5]) // cannot sign certificates
        assertTrue(leaf.extendedKeyUsage!!.contains("1.3.6.1.5.5.7.3.2")) // clientAuth
        assertEquals(t0 + 30 * 86_400_000L, rec.expiresAt)
        assertEquals("sanad", rec.project)
        assertEquals("L0", rec.level)
        assertEquals(listOf("read"), rec.scopes)
    }

    @Test fun registryPersistsAcrossInstances() {
        val dir = tmp.newFolder("ca")
        val (_, rec) = issue(PhoneCa(dir), ecKeyPair(), level = "L1", scopes = listOf("read", "write", "services"))
        val again = PhoneCa(dir).findByFingerprint(rec.fingerprint)!!
        assertEquals("sanad", again.project)
        assertEquals("L1", again.level)
        assertEquals(listOf("read", "write", "services"), again.scopes)
        assertEquals("test enrollment", again.justification)
        assertFalse(again.revoked)
    }

    @Test fun wrongCaRejected() {
        val ca = PhoneCa(tmp.newFolder("ca"))
        val other = PhoneCa(tmp.newFolder("other"))
        val (foreignDer, _) = issue(other, ecKeyPair())
        assertEquals(PhoneCa.Verdict.WRONG_CA, PhoneCa.verifyClientCert(foreignDer, ca.caCertificate, emptySet(), t0))
        // And the mirror image: our leaf under their CA.
        val (ourDer, _) = issue(ca, ecKeyPair())
        assertEquals(PhoneCa.Verdict.WRONG_CA, PhoneCa.verifyClientCert(ourDer, other.caCertificate, emptySet(), t0))
    }

    @Test fun expiryAndNotYetValidNamed() {
        val ca = PhoneCa(tmp.newFolder("ca"))
        val (certDer, _) = issue(ca, ecKeyPair())
        assertEquals(PhoneCa.Verdict.NOT_YET_VALID,
            PhoneCa.verifyClientCert(certDer, ca.caCertificate, emptySet(), t0 - 60_000))
        assertEquals(PhoneCa.Verdict.OK,
            PhoneCa.verifyClientCert(certDer, ca.caCertificate, emptySet(), t0 + 29 * 86_400_000L))
        assertEquals(PhoneCa.Verdict.EXPIRED,
            PhoneCa.verifyClientCert(certDer, ca.caCertificate, emptySet(), t0 + 31 * 86_400_000L))
    }

    @Test fun revocationNamedAndImmediate() {
        val ca = PhoneCa(tmp.newFolder("ca"))
        val (certDer, rec) = issue(ca, ecKeyPair())
        assertEquals(PhoneCa.Verdict.OK, PhoneCa.verifyClientCert(certDer, ca.caCertificate, ca.revokedFingerprints(), t0))

        assertTrue(ca.revoke(rec.fingerprint))
        assertFalse(ca.revoke("0".repeat(64))) // unknown fingerprint
        assertTrue(ca.findByFingerprint(rec.fingerprint)!!.revoked)
        assertEquals(PhoneCa.Verdict.REVOKED, PhoneCa.verifyClientCert(certDer, ca.caCertificate, ca.revokedFingerprints(), t0))
        // Revocation stays the named reason even after the certificate would have expired.
        assertEquals(PhoneCa.Verdict.REVOKED,
            PhoneCa.verifyClientCert(certDer, ca.caCertificate, ca.revokedFingerprints(), t0 + 100L * 86_400_000L))
    }

    @Test fun malformedLeafNamed() {
        val ca = PhoneCa(tmp.newFolder("ca"))
        assertEquals(PhoneCa.Verdict.MALFORMED, PhoneCa.verifyClientCert(byteArrayOf(1, 2, 3), ca.caCertificate, emptySet(), t0))
        assertEquals(PhoneCa.Verdict.MALFORMED, PhoneCa.verifyClientCert(ByteArray(0), ca.caCertificate, emptySet(), t0))
    }

    @Test fun rotationOverlapBothValid() {
        val ca = PhoneCa(tmp.newFolder("ca"))
        val (first, _) = issue(ca, ecKeyPair(), now = t0)
        val (second, _) = issue(ca, ecKeyPair(), now = t0 + 20 * 86_400_000L)
        val atRenewal = t0 + 20 * 86_400_000L
        assertEquals(PhoneCa.Verdict.OK, PhoneCa.verifyClientCert(first, ca.caCertificate, ca.revokedFingerprints(), atRenewal))
        assertEquals(PhoneCa.Verdict.OK, PhoneCa.verifyClientCert(second, ca.caCertificate, ca.revokedFingerprints(), atRenewal))
        assertEquals(2, ca.issued().size)
    }

    @Test fun badlySignedCsrRejected() {
        val ca = PhoneCa(tmp.newFolder("ca"))
        val a = ecKeyPair()
        val b = ecKeyPair()
        // B's public key, but signed by A: the CSR self-signature must not verify.
        val forged = csr(b.public.encoded, a.private)
        val e = assertThrows(IllegalArgumentException::class.java) {
            ca.issue(forged, "sanad", "L0", listOf("read"), "", 30, t0)
        }
        assertTrue(e.message!!.contains("signature"))
        assertThrows(IllegalArgumentException::class.java) {
            ca.issue(byteArrayOf(0x30, 0x03, 0x02, 0x01, 0x05), "sanad", "L0", listOf("read"), "", 30, t0)
        }
        assertTrue(ca.issued().isEmpty()) // nothing recorded for refused CSRs
    }

    @Test fun csrB64AndPemRoundTrip() {
        val pair = ecKeyPair()
        val der = csrFor(pair)
        assertArrayEquals(der, PhoneCa.decodeCsrB64(PhoneCa.pemOf(der, "NEW CERTIFICATE REQUEST")))
        assertTrue(PhoneCa.pemOf(der).startsWith("-----BEGIN CERTIFICATE-----"))
        assertThrows(IllegalArgumentException::class.java) { PhoneCa.decodeCsrB64("  \n ") }
        val parsed = PhoneCa.parseCsr(der)
        assertArrayEquals(pair.public.encoded, parsed.spkiDer)
        assertTrue(parsed.subjectDer.isNotEmpty())
    }

    // --- levels (McpCore) ---------------------------------------------------------------------

    @Test fun levelDefaultsAndCeilings() {
        assertEquals("L0", McpCore.normalizeCertLevel(null))
        assertEquals("L0", McpCore.normalizeCertLevel(""))
        assertEquals("L0", McpCore.normalizeCertLevel("l0"))
        assertEquals("L1", McpCore.normalizeCertLevel(" L1 "))
        assertEquals("L2", McpCore.normalizeCertLevel("l2"))
        assertNull(McpCore.normalizeCertLevel("L3"))
        assertNull(McpCore.normalizeCertLevel("admin"))

        assertEquals(setOf("read"), McpCore.certLevelScopes("L0"))
        assertEquals(setOf("read", "write", "services"), McpCore.certLevelScopes("L1"))
        val l2 = McpCore.certLevelScopes("L2")
        assertTrue(l2.containsAll(setOf("read", "write", "services", "network", "files", "git")))
        assertFalse(l2.contains("shell"))
        assertFalse(l2.contains("device-admin"))
        assertFalse(l2.contains("cluster"))
    }

    @Test fun levelScopesIntersectAdminRequest() {
        // The level ceiling binds even when the admin asks for more.
        assertEquals(listOf("read"), McpCore.certScopesFor("L0", listOf("read", "write", "services")))
        assertEquals(listOf("read", "services", "write"), McpCore.certScopesFor("L1", null))
        assertEquals(listOf("read"), McpCore.certScopesFor("L2", listOf("read", "shell", "bogus-scope")))
        // Dropping "read" or inventing a level is refused, never silently widened.
        assertNull(McpCore.certScopesFor("L1", listOf("write")))
        assertNull(McpCore.certScopesFor("L9", null))
    }

    @Test fun levelToToolGate() {
        fun allowed(level: String, toolName: String) =
            McpCore.toolAllowed(McpCore.TOOLS.first { it.name == toolName }, McpCore.certLevelScopes(level), null)

        assertTrue(allowed("L0", "get_status"))
        assertTrue(allowed("L0", "get_service_logs"))
        assertFalse(allowed("L0", "restart_service")) // L0 denied operate
        assertFalse(allowed("L0", "write_project_file")) // L0 denied edit
        assertTrue(allowed("L1", "restart_service")) // L1 operate
        assertTrue(allowed("L1", "redeploy"))
        assertFalse(allowed("L1", "write_project_file")) // L1 is not edit
        assertFalse(allowed("L1", "run_command")) // L1 is not shell
        assertTrue(allowed("L2", "write_project_file")) // L2 restricted edit
        assertTrue(allowed("L2", "git"))
        assertFalse(allowed("L2", "run_command"))
        assertFalse(allowed("L2", "adb_shell"))
    }

    @Test fun validityClampedToThirtyDays() {
        assertEquals(30, McpCore.certValidityDays(0))
        assertEquals(30, McpCore.certValidityDays(-5))
        assertEquals(7, McpCore.certValidityDays(7))
        assertEquals(30, McpCore.certValidityDays(365))
    }

    // --- gateway decision table (the Mcp seam) --------------------------------------------------

    @Test fun gatewayDecisionTable() {
        val fp = "a".repeat(64)
        // Off, or no certificate from the transport: the Bearer path is unchanged.
        assertEquals(McpCore.GatewayAuth.BEARER, McpCore.gatewayDecision(false, fp, "OK"))
        assertEquals(McpCore.GatewayAuth.BEARER, McpCore.gatewayDecision(false, fp, "REVOKED"))
        assertEquals(McpCore.GatewayAuth.BEARER, McpCore.gatewayDecision(true, null, "OK"))
        assertEquals(McpCore.GatewayAuth.BEARER, McpCore.gatewayDecision(true, "", "OK"))
        // A presented certificate is never downgraded to Bearer.
        assertEquals(McpCore.GatewayAuth.CERT_OK, McpCore.gatewayDecision(true, fp, "OK"))
        assertEquals(McpCore.GatewayAuth.DENY_REVOKED, McpCore.gatewayDecision(true, fp, "REVOKED"))
        assertEquals(McpCore.GatewayAuth.DENY_EXPIRED, McpCore.gatewayDecision(true, fp, "EXPIRED"))
        assertEquals(McpCore.GatewayAuth.DENY_WRONG_CA, McpCore.gatewayDecision(true, fp, "WRONG_CA"))
        assertEquals(McpCore.GatewayAuth.DENY_MALFORMED, McpCore.gatewayDecision(true, fp, "MALFORMED"))
        assertEquals(McpCore.GatewayAuth.DENY_NOT_YET_VALID, McpCore.gatewayDecision(true, fp, "NOT_YET_VALID"))
        assertEquals(McpCore.GatewayAuth.DENY_UNKNOWN_CERT, McpCore.gatewayDecision(true, fp, "UNKNOWN"))
        assertEquals(McpCore.GatewayAuth.DENY_UNKNOWN_CERT, McpCore.gatewayDecision(true, fp, "anything-else"))
        assertEquals(McpCore.GatewayAuth.DENY_UNKNOWN_CERT, McpCore.gatewayDecision(true, fp, null))
    }
}
