package dev.phoneserver

import org.json.JSONObject
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.PublicKey
import java.security.Signature
import java.security.cert.CertificateFactory
import java.util.Base64

/**
 * Signed wake protocol for the permanent cluster wake listener (pure logic).
 *
 * A paired phone that wants this phone's server started sends one small UDP
 * datagram: {v, fp, cert, nonce, exp, act, sig} where sig is the sender's
 * device-key signature (SHA256withECDSA) over the canonical string
 * "v1|<senderFp>|<nonce>|<exp>|<action>". The receiver pins the sender by
 * certificate fingerprint against its paired peers, enforces a 60-second
 * expiry and a single-use nonce cache, and only then acts. Unsigned,
 * expired, replayed, unknown-device and out-of-scope packets are rejected
 * with a named reason; nothing about this protocol accepts anonymous input.
 */
object WakeProtocolCore {

    /** Dedicated wake port — clear of dashboard/MCP/cluster/AdGuard ports. */
    const val PORT = 8899
    const val EXPIRY_MS = 60_000L
    const val ACTION_START_SERVER = "start-server"
    const val MAX_PACKET_BYTES = 8192

    data class WakeRequest(
        val senderFingerprint: String,
        val senderCertDer: ByteArray,
        val nonce: String,
        val expiresAtMs: Long,
        val action: String,
    )

    class VerifyResult(val ok: Boolean, val reason: String?, val request: WakeRequest?)

    private fun reject(reason: String) = VerifyResult(false, reason, null)

    fun fingerprintOf(certDer: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(certDer).joinToString("") { "%02x".format(it) }

    fun canonical(senderFp: String, nonce: String, expiresAtMs: Long, action: String): String =
        "v1|$senderFp|$nonce|$expiresAtMs|$action"

    fun ackCanonical(nonce: String, status: String, expiresAtMs: Long): String =
        "ack-v1|$nonce|$status|$expiresAtMs"

    fun sign(key: PrivateKey, canonical: String): ByteArray =
        Signature.getInstance("SHA256withECDSA").run {
            initSign(key)
            update(canonical.toByteArray(Charsets.UTF_8))
            sign()
        }

    fun signAck(key: PrivateKey, nonce: String, status: String, expiresAtMs: Long): ByteArray =
        sign(key, ackCanonical(nonce, status, expiresAtMs))

    fun verifyAck(publicKey: PublicKey, nonce: String, status: String, expiresAtMs: Long, sig: ByteArray): Boolean =
        try {
            Signature.getInstance("SHA256withECDSA").run {
                initVerify(publicKey)
                update(ackCanonical(nonce, status, expiresAtMs).toByteArray(Charsets.UTF_8))
                verify(sig)
            }
        } catch (_: Exception) {
            false
        }

    fun buildPacket(
        key: PrivateKey,
        certDer: ByteArray,
        senderFingerprint: String,
        nonce: String,
        expiresAtMs: Long,
        action: String = ACTION_START_SERVER,
    ): ByteArray {
        val sig = sign(key, canonical(senderFingerprint, nonce, expiresAtMs, action))
        val json = JSONObject()
            .put("v", 1)
            .put("fp", senderFingerprint)
            .put("cert", Base64.getEncoder().encodeToString(certDer))
            .put("nonce", nonce)
            .put("exp", expiresAtMs)
            .put("act", action)
            .put("sig", Base64.getEncoder().encodeToString(sig))
        return json.toString().toByteArray(Charsets.UTF_8)
    }

    fun parseAndVerify(
        packet: ByteArray,
        nowMs: Long,
        peerFingerprints: Set<String>,
        nonceCache: MutableSet<String>,
    ): VerifyResult {
        if (packet.size > MAX_PACKET_BYTES) return reject("too-large")
        val o = try {
            JSONObject(String(packet, Charsets.UTF_8))
        } catch (_: Exception) {
            return reject("malformed")
        }
        if (o.optInt("v", -1) != 1) return reject("bad-version")
        val fp = o.optString("fp")
        val nonce = o.optString("nonce")
        val exp = o.optLong("exp", -1)
        val action = o.optString("act")
        val certB64 = o.optString("cert")
        val sigB64 = o.optString("sig")
        if (fp.isEmpty() || nonce.isEmpty() || exp < 0 || action.isEmpty() || certB64.isEmpty() || sigB64.isEmpty()) {
            return reject("malformed")
        }
        if (fp !in peerFingerprints) return reject("unknown-device")
        if (exp < nowMs) return reject("expired")
        if (exp > nowMs + 120_000L) return reject("not-yet-valid")
        if (nonce in nonceCache) return reject("replay")
        val certDer = try {
            Base64.getDecoder().decode(certB64)
        } catch (_: Exception) {
            return reject("malformed-cert")
        }
        val cert = try {
            CertificateFactory.getInstance("X.509").generateCertificate(certDer.inputStream()) as java.security.cert.X509Certificate
        } catch (_: Exception) {
            return reject("malformed-cert")
        }
        if (fingerprintOf(cert.encoded) != fp) return reject("cert-mismatch")
        val sig = try {
            Base64.getDecoder().decode(sigB64)
        } catch (_: Exception) {
            return reject("malformed-signature")
        }
        val verified = try {
            Signature.getInstance("SHA256withECDSA").run {
                initVerify(cert.publicKey)
                update(canonical(fp, nonce, exp, action).toByteArray(Charsets.UTF_8))
                verify(sig)
            }
        } catch (_: Exception) {
            false
        }
        if (!verified) return reject("bad-signature")
        if (action != ACTION_START_SERVER) return reject("unsupported-action")
        nonceCache.add(nonce)
        return VerifyResult(true, null, WakeRequest(fp, certDer, nonce, exp, action))
    }

    class AckResult(val status: String?, val verified: Boolean, val reason: String?)

    /**
     * Parses and verifies a wake ack {v, nonce, status, exp, cert, sig} from the
     * listening phone: the nonce must echo ours, the ack must be unexpired, and
     * the included certificate must fingerprint-pin to [expectedFingerprint]
     * and verify the signature — so a spoofed ack from another host on the LAN
     * cannot fake a wake. Verified acks carry the receiver's status word.
     */
    fun parseAck(packet: ByteArray, expectedNonce: String, expectedFingerprint: String, nowMs: Long): AckResult {
        fun bad(reason: String) = AckResult(null, false, reason)
        if (packet.size > MAX_PACKET_BYTES) return bad("too-large")
        val o = try {
            JSONObject(String(packet, Charsets.UTF_8))
        } catch (_: Exception) {
            return bad("malformed")
        }
        if (o.optInt("v", -1) != 1) return bad("bad-version")
        if (o.optString("nonce") != expectedNonce) return bad("nonce-mismatch")
        val exp = o.optLong("exp", -1)
        if (exp < nowMs) return bad("expired")
        val status = o.optString("status")
        val certB64 = o.optString("cert")
        val sigB64 = o.optString("sig")
        if (status.isEmpty() || certB64.isEmpty() || sigB64.isEmpty()) return bad("malformed")
        val certDer = try {
            Base64.getDecoder().decode(certB64)
        } catch (_: Exception) {
            return bad("malformed-cert")
        }
        val cert = try {
            CertificateFactory.getInstance("X.509").generateCertificate(certDer.inputStream()) as java.security.cert.X509Certificate
        } catch (_: Exception) {
            return bad("malformed-cert")
        }
        if (fingerprintOf(cert.encoded) != expectedFingerprint) return bad("cert-mismatch")
        val sig = try {
            Base64.getDecoder().decode(sigB64)
        } catch (_: Exception) {
            return bad("malformed-signature")
        }
        if (!verifyAck(cert.publicKey, expectedNonce, status, exp, sig)) return bad("bad-signature")
        return AckResult(status, true, null)
    }

    /** IPv4 source-scope check: inside any configured LAN network, or in CGNAT 100.64/10 (tailnet). */
    fun inScope(sourceIp: ByteArray, networks: List<Pair<ByteArray, ByteArray>>): Boolean {
        if (sourceIp.size != 4) return false
        if (sourceIp[0].toInt() == 100 && (sourceIp[1].toInt() and 0xC0) == 0x40) return true
        for ((addr, mask) in networks) {
            if (addr.size != 4 || mask.size != 4) continue
            var inside = true
            for (i in 0..3) {
                if ((sourceIp[i].toInt() and mask[i].toInt()) != (addr[i].toInt() and mask[i].toInt())) {
                    inside = false
                    break
                }
            }
            if (inside) return true
        }
        return false
    }

    /** Minimum gap between two accepted wakes (RG-P4): a paired peer cannot flood acks. */
    const val WAKE_COOLDOWN_MS: Long = 5_000L

    fun wakeAllowed(lastAcceptedMs: Long, nowMs: Long): Boolean =
        lastAcceptedMs <= 0L || nowMs - lastAcceptedMs >= WAKE_COOLDOWN_MS

    /** Dashboard state word: alive / stopped / needs-permission. */
    fun stateFor(running: Boolean, enabled: Boolean, hasPeers: Boolean, batteryExempt: Boolean): String = when {
        !enabled || !hasPeers -> "stopped"
        running -> "alive"
        !batteryExempt -> "needs-permission"
        else -> "stopped"
    }
}
