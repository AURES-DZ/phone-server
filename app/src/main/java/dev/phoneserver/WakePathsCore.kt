package dev.phoneserver

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.Base64

/**
 * Waking a phone that is offline, sleeping or stopped (REQ-20261222-003).
 *
 * A paired phone can be in several honest states, and each needs a different path:
 *
 * - **Server stopped, app alive** — the signed UDP wake on [WakeProtocolCore.PORT] reaches
 *   [WakeListenerService] and it starts the server; the listener signs an ack, so success is
 *   *proved*, not assumed.
 * - **Phone asleep on Wi-Fi, app alive** — the same signed UDP, plus a Wake-on-LAN magic packet
 *   when the user saved the phone's Wi-Fi MAC; WOL has no acknowledgement, so it is reported as
 *   "sent", never as verified.
 * - **No shared network (different Wi-Fi, mobile data only)** — a signed SMS to the phone number
 *   the owner saved. [WakeSmsReceiver] verifies the signature against the sender's stored cluster
 *   certificate, so an SMS from anyone else is ignored.
 * - **Local ADB paired** — `am start` on the target, which is the only path that survives a
 *   force-stop.
 *
 * Nothing here pretends: a path that cannot be acknowledged says so, and [nextStep] names the
 * real reason (force-stop, missing MAC/number, unknown certificate) instead of "wake failed".
 * Pure logic only, so the plan/summary rules are JVM-tested.
 */
object WakePathsCore {
    const val UDP = "udp"
    const val WOL = "wol"
    const val SMS = "sms"
    const val ADB = "adb"

    /** Order paths are tried in; [plan] filters it to the ones that can work. */
    val ORDER = listOf(UDP, WOL, SMS, ADB)

    /** A path proved it worked (a signed ack, or ADB started the activity). */
    const val VERIFIED = "verified"
    /** The path carried the request but cannot be acknowledged (WOL, SMS). */
    const val SENT = "sent"
    const val FAILED = "failed"

    /** Android blocks every path until the app is opened once after a force-stop. */
    const val FORCE_STOP_NOTE =
        "If that phone was force-stopped, Android blocks every wake path until Phone Server is opened on it once. " +
            "Only a local ADB connection or a reboot can bring it back without touching it."

    /** Per-phone wake settings the owner saves: Wi-Fi MAC for WOL, number for signed SMS. */
    data class Target(
        val mac: String = "",
        val phone: String = "",
        val broadcast: String = "",
        val port: Int = 9,
    ) {
        val hasWol: Boolean get() = mac.isNotEmpty()
        val hasSms: Boolean get() = phone.isNotEmpty()

        fun toJson(): JSONObject = JSONObject()
            .put("mac", mac).put("phone", phone).put("broadcast", broadcast).put("port", port)
    }

    /** Reads saved settings; anything unparsable is dropped rather than guessed. */
    fun target(o: JSONObject?): Target {
        if (o == null) return Target()
        return Target(
            mac = WolCore.parseMac(o.optString("mac")).orEmpty(),
            phone = normalizePhone(o.optString("phone")).orEmpty(),
            broadcast = o.optString("broadcast").trim().takeIf { WolCore.validIpv4(it) }.orEmpty(),
            port = o.optInt("port", 9).takeIf { it in 1..65535 } ?: 9,
        )
    }

    /** A dialable number: optional +, 7–15 digits. Short codes and premium numbers are refused. */
    fun normalizePhone(raw: String): String? {
        val s = raw.trim()
        if (s.isEmpty()) return null
        val plus = s.startsWith("+")
        val digits = s.filter { it.isDigit() }
        if (digits.length !in 7..15) return null
        if (digits.startsWith("1900") || digits.startsWith("1976")) return null
        return (if (plus) "+" else "") + digits
    }

    /** The paths that can actually run for [target], in [ORDER]; [prefer] moves one to the front. */
    fun plan(target: Target, adbAvailable: Boolean, prefer: String? = null): List<String> {
        val usable = buildList {
            add(UDP)
            if (target.hasWol) add(WOL)
            if (target.hasSms) add(SMS)
            if (adbAvailable) add(ADB)
        }
        val first = prefer?.takeIf { it in usable }
        return if (first == null) usable else listOf(first) + usable.filter { it != first }
    }

    data class Attempt(
        val path: String,
        val state: String,
        val reason: String,
        val detail: String = "",
    ) {
        fun toJson(): JSONObject = JSONObject()
            .put("path", path).put("state", state).put("reason", reason).put("detail", detail)
    }

    /**
     * The honest result of a wake: [ok] only for a proved path, [delivered] when a request was
     * carried without acknowledgement, and a [nextStep] the user can act on.
     */
    fun summary(peerName: String, attempts: List<Attempt>): JSONObject {
        val verified = attempts.firstOrNull { it.state == VERIFIED }
        val sent = attempts.filter { it.state == SENT }
        val failed = attempts.filter { it.state == FAILED }
        val ok = verified != null
        val delivered = ok || sent.isNotEmpty()
        val reason = when {
            ok -> ""
            sent.isNotEmpty() -> ""
            else -> failed.lastOrNull()?.reason ?: "no-path"
        }
        return JSONObject()
            .put("ok", ok)
            .put("delivered", delivered)
            .put("verified", ok)
            .put("path", verified?.path ?: sent.firstOrNull()?.path.orEmpty())
            .put("peer", peerName)
            .put("reason", reason)
            .put("nextStep", if (delivered) "" else nextStep(reason))
            .put("forceStop", FORCE_STOP_NOTE)
            .put("attempts", JSONArray().apply { attempts.forEach { put(it.toJson()) } })
    }

    /** What the user should do next, by the real refusal reason — never a generic "failed". */
    fun nextStep(reason: String): String = when (reason) {
        "unknown-peer" -> "That phone is no longer in the cluster. Pair it again from Devices."
        "no-answer", "peer-unreachable", "unresolvable-address" ->
            "No network path answered. Check that both phones are on the same Wi-Fi or Tailscale, " +
                "or save its MAC (Wake on LAN) or number (signed SMS) in Wake settings."
        "identity-unavailable", "state-unavailable" ->
            "This phone's cluster identity could not be read. Reopen the app and try again."
        "sms-denied" -> "Allow the SMS permission on this phone to use the signed SMS wake."
        "sms-cert-unknown", "cert-unknown", "cert-mismatch" ->
            "The target's certificate is not known yet. Open Devices while both phones are online once, then try again."
        "sms-failed" -> "The wake SMS could not be sent. Check the saved number and the phone's SIM."
        "adb-unavailable" -> "Local ADB is not connected. Enable it under Developer, or use the network paths."
        "wol-failed" -> "The magic packet could not be sent; is this phone on Wi-Fi or Ethernet?"
        else -> "Check that the phone is powered on, has a network path, and was not force-stopped."
    }

    /** Wake-on-LAN has no reply; this is the most it can honestly claim. */
    fun wolDetail(count: Int, port: Int): String =
        if (count <= 0) "no network accepted the magic packet"
        else "magic packet sent to $count address(es) on port $port — no acknowledgement"
}

/**
 * The signed-SMS half of the wake paths. The message is one SMS:
 *
 * `PSW1|<senderPeerId>|<nonce>|<exp>|<signature>` where the signature is the sender's device key
 * over `sms-v1|<senderPeerId>|<nonce>|<exp>` and is base64url without padding. The receiver looks
 * the sender up in its own cluster state, verifies the signature with the certificate it learned
 * when the phones paired, and checks expiry and the single-use nonce. The sender's number is never
 * trusted: an SMS from anyone else fails the signature check.
 */
object WakeSmsCore {
    const val PREFIX = "PSW1"
    /** SMS can be delayed by the network; a wake older than this is useless anyway. */
    const val MAX_AGE_MS = 10 * 60_000L

    fun canonical(peerId: String, nonce: String, exp: Long) = "sms-v1|$peerId|$nonce|$exp"

    fun build(key: PrivateKey, peerId: String, nonce: String, exp: Long): String {
        val sig = Signature.getInstance("SHA256withECDSA").run {
            initSign(key)
            update(canonical(peerId, nonce, exp).toByteArray(Charsets.UTF_8))
            sign()
        }
        return "$PREFIX|$peerId|$nonce|$exp|${Base64.getUrlEncoder().withoutPadding().encodeToString(sig)}"
    }

    data class Token(val peerId: String, val nonce: String, val exp: Long, val signature: ByteArray)

    fun parse(body: String): Token? {
        val text = body.trim()
        if (!text.startsWith("$PREFIX|")) return null
        val parts = text.split('|')
        if (parts.size != 5) return null
        val peerId = parts[1]
        val nonce = parts[2]
        val exp = parts[3].toLongOrNull() ?: return null
        if (!Peer.ID.matches(peerId) || nonce.length !in 8..64 || exp <= 0) return null
        val sig = try {
            Base64.getUrlDecoder().decode(parts[4])
        } catch (_: Exception) {
            return null
        }
        if (sig.isEmpty()) return null
        return Token(peerId, nonce, exp, sig)
    }

    /** null when the token is genuine and fresh; otherwise the named refusal. */
    fun verify(token: Token, certDer: ByteArray, expectedFingerprint: String, nowMs: Long): String? {
        if (WakeProtocolCore.fingerprintOf(certDer) != expectedFingerprint) return "cert-mismatch"
        if (token.exp < nowMs) return "expired"
        if (token.exp > nowMs + MAX_AGE_MS) return "not-yet-valid"
        val cert = try {
            CertificateFactory.getInstance("X.509").generateCertificate(certDer.inputStream()) as X509Certificate
        } catch (_: Exception) {
            return "malformed-cert"
        }
        val ok = try {
            Signature.getInstance("SHA256withECDSA").run {
                initVerify(cert.publicKey)
                update(canonical(token.peerId, token.nonce, token.exp).toByteArray(Charsets.UTF_8))
                verify(token.signature)
            }
        } catch (_: Exception) {
            false
        }
        return if (ok) null else "bad-signature"
    }

    /** A short stable nonce for one wake attempt. */
    fun nonce(): String {
        val bytes = ByteArray(12)
        java.security.SecureRandom().nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    fun digest(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
}

/**
 * Replay guard for the signed-SMS wake receiver, which can run in the `:wake` process and must
 * not trust process memory alone; the seen-nonce set lives in a file rather than in memory.
 * Expired entries are pruned on every write and the file is capped, so it cannot grow without
 * bound.
 */
class WakeNonceStore(private val file: File) {
    @Synchronized
    fun accept(nonce: String, expiresAtMs: Long, nowMs: Long): Boolean {
        val live = load().filterValues { it >= nowMs }
        if (nonce in live) return false
        val next = (live + (nonce to expiresAtMs))
            .entries.sortedByDescending { it.value }.take(MAX).associate { it.key to it.value }
        save(next)
        return true
    }

    @Synchronized
    fun size(): Int = load().size

    private fun load(): Map<String, Long> = try {
        if (!file.exists()) emptyMap()
        else JSONObject(file.readText()).let { o ->
            o.keys().asSequence().associateWith { o.optLong(it, 0) }
        }
    } catch (_: Exception) {
        emptyMap()
    }

    private fun save(entries: Map<String, Long>) {
        val o = JSONObject()
        entries.forEach { (k, v) -> o.put(k, v) }
        writeDurably(file, o.toString().toByteArray())
    }

    companion object {
        const val MAX = 128
    }
}
