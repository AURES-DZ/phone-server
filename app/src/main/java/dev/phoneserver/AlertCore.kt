package dev.phoneserver

import org.json.JSONObject
import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * External alerts v1: pure validation, signing and routing decisions.
 *
 * A source (monitor/phone/sanad/aures/wasl/modem/ci) POSTs
 * `{source, severity, title, body, dedupKey}` signed with its per-source
 * HMAC-SHA256 secret (held in SecretStore, never in code): headers
 * `X-PS-Source`, `X-PS-Timestamp` (epoch ms, ±5 min window) and
 * `X-PS-Signature` (hex HMAC over the canonical string below). The routing
 * decision composes the existing gates literally and in their existing
 * order — NotifyPolicyCore's silent/policy gate first (via
 * [decideFor] in Notify), then NotifyCore's enabled/min-severity/
 * critical-bypasses-quiet/quiet/cooldown order (see [decide]) — with one
 * alerts-specific addition: suppression files the alert in the inbox
 * instead of dropping it (NotifyPolicyCore's own contract: silence
 * suppresses the interruption, never the record).
 */
object AlertCore {
    val SOURCES = setOf("monitor", "phone", "sanad", "aures", "wasl", "modem", "ci")
    const val WINDOW_MS = 300_000L
    const val MAX_TITLE = 500
    const val MAX_BODY = 10_000
    const val INBOX_CAP = 500
    const val INBOX_TTL_MS = 30L * 24 * 3600 * 1000

    private val FIELDS = setOf("source", "severity", "title", "body", "dedupKey")
    private val DEDUP = Regex("^[A-Za-z0-9._-]{1,128}$")
    private val SECRET_SHAPE = Regex("(?i)(password|passwd|secret|token|api[_-]?key)\\s*[:=]")

    data class Alert(
        val source: String,
        val severity: NotifyCore.Severity,
        val title: String,
        val body: String,
        val dedupKey: String,
    )

    class ParseResult(val alert: Alert?, val reason: String?)

    fun parse(o: JSONObject): ParseResult {
        val keys = o.keys().asSequence().toList()
        val unknown = keys.firstOrNull { it !in FIELDS }
        if (unknown != null) return ParseResult(null, "unknown-field:$unknown")
        val source = o.optString("source")
        if (source !in SOURCES) return ParseResult(null, "source-not-allowlisted")
        val severityRaw = o.optString("severity")
        val severity = NotifyCore.Severity.entries.firstOrNull { it.id == severityRaw }
            ?: return ParseResult(null, "bad-severity")
        val title = o.optString("title").trim()
        if (title.isEmpty()) return ParseResult(null, "missing:title")
        if (title.length > MAX_TITLE) return ParseResult(null, "title-too-long")
        val body = o.optString("body")
        if (body.length > MAX_BODY) return ParseResult(null, "body-too-long")
        if (SECRET_SHAPE.containsMatchIn(title)) return ParseResult(null, "secret-shaped:title")
        if (SECRET_SHAPE.containsMatchIn(body)) return ParseResult(null, "secret-shaped:body")
        val dedupKey = o.optString("dedupKey").ifBlank { "${source}-${severity.id}" }
        if (!DEDUP.matches(dedupKey)) return ParseResult(null, "bad-dedupKey")
        return ParseResult(Alert(source, severity, title, body, dedupKey), null)
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }

    /** The signed string: binds source, timestamp, severity, dedupKey and title+body. */
    fun canonical(a: Alert, timestampMs: Long): String {
        val bodyHash = sha256Hex((a.title + "\n" + a.body).toByteArray(Charsets.UTF_8))
        return "v1|" + a.source + "|" + timestampMs + "|" + a.severity.id + "|" + a.dedupKey + "|" + bodyHash
    }

    fun sign(secret: String, a: Alert, timestampMs: Long): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        return mac.doFinal(canonical(a, timestampMs).toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    /**
     * Verifies [signatureHex] for [a] at [timestampMs] against [nowMs].
     * Returns null on success, else the named refusal: `expired` (outside
     * the ±5 min window) or `bad-signature`.
     */
    fun verify(secret: String, a: Alert, timestampMs: Long, signatureHex: String, nowMs: Long): String? {
        if (kotlin.math.abs(nowMs - timestampMs) > WINDOW_MS) return "expired"
        val given = signatureHex.lowercase().trim()
        if (!given.matches(Regex("^[0-9a-f]{64}$"))) return "bad-signature"
        val expected = sign(secret, a, timestampMs)
        val ok = MessageDigest.isEqual(given.toByteArray(), expected.toByteArray())
        return if (ok) null else "bad-signature"
    }

    data class Decision(val notify: Boolean, val reason: String)

    /**
     * The routing decision, composing the existing gates in their existing
     * order: policy/silent (already decided by NotifyPolicyCore via
     * Notify.decideFor, passed in as [policyNotifies]/[policyReason]),
     * then enabled, min severity, critical bypasses quiet+cooldown
     * (NotifyCore.shouldSend semantics), quiet window, dedupKey cooldown.
     */
    fun decide(
        policyNotifies: Boolean,
        policyReason: String,
        enabled: Boolean,
        minSeverity: NotifyCore.Severity,
        quiet: Boolean,
        quietStart: Int,
        quietEnd: Int,
        severity: NotifyCore.Severity,
        nowMinute: Int,
        lastNotifiedMs: Long,
        nowMs: Long,
        cooldownMs: Long,
    ): Decision {
        if (!policyNotifies) return Decision(false, policyReason)
        if (!enabled) return Decision(false, "disabled")
        if (severity.rank < minSeverity.rank) return Decision(false, "severity")
        if (severity == NotifyCore.Severity.CRITICAL) return Decision(true, "ok")
        if (quiet && NotifyCore.inQuietHours(nowMinute, quietStart, quietEnd)) return Decision(false, "quiet")
        if (lastNotifiedMs > 0 && nowMs >= lastNotifiedMs && nowMs - lastNotifiedMs < cooldownMs) {
            return Decision(false, "cooldown")
        }
        return Decision(true, "ok")
    }

    /** Bounded inbox pruning: newest-first list, drop beyond cap or TTL. */
    fun prune(entries: List<JSONObject>, nowMs: Long): List<JSONObject> =
        entries.filter { nowMs - it.optLong("at", 0) <= INBOX_TTL_MS }.take(INBOX_CAP)
}
