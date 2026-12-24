package dev.phoneserver

import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

/**
 * Pure rules for the SMS read mirror and guarded send (DEVICE-CONTROL-PROGRAM §4):
 * fetch-through paged reads with three minimization tiers (full, metadata-only, on-device OTP
 * extraction — only code + sender + expiry leave the phone), masked sender presentation,
 * premium/short-code blocking and simple rate caps. Bodies never enter logs or audit payloads;
 * `redact` is reused when anything has to be logged, and the audit shape only has counts.
 *
 * Android-free and unit-tested in `SmsCoreTest`.
 */
object SmsCore {
    const val TIER_FULL = "full"
    const val TIER_METADATA = "metadata"
    const val TIER_OTP = "otp"
    const val DEFAULT_TIER = TIER_FULL
    val TIERS = listOf(TIER_FULL, TIER_METADATA, TIER_OTP)

    const val MAX_PAGE = 50
    const val DEFAULT_PAGE = 50
    const val MAX_SEND_PER_MINUTE = 2
    const val MAX_SEND_PER_DAY = 10

    /** Non-exhaustive premium/short-code guard list for the guarded send flow (labelled heuristic). */
    val PREMIUM_PREFIXES = listOf("+1900", "1900", "+1976", "1976", "+1809", "1809", "0900", "0909", "089", "118", "1180")

    data class Message(
        val id: Long,
        val address: String,
        val body: String,
        val time: Long,
        val type: Int,
        val read: Boolean = true,
    )

    data class Otp(val code: String, val expiresAt: Long? = null, val expiresInMinutes: Int? = null)

    fun tier(raw: String?): String {
        val v = raw?.trim()?.lowercase().orEmpty()
        return if (v in TIERS) v else DEFAULT_TIER
    }

    fun clampLimit(value: Int?): Int = (value ?: DEFAULT_PAGE).coerceIn(1, MAX_PAGE)
    fun clampOffset(value: Int?): Int = (value ?: 0).coerceAtLeast(0)

    private val OTP_KEYWORD = Regex("(?i)\\b(otp|code|verification|verify|pin|passcode)\\b[^0-9]{0,24}([0-9]{4,8})\\b")
    private val OTP_PLAIN = Regex("(?<![0-9])([0-9]{4,8})(?![0-9])")
    private val EXPIRY = Regex("(?i)(?:valid\\s+(?:for|until)|expires?\\s+(?:in|after)|within)\\s*([0-9]{1,3})\\s*(?:min|mins|minute|minutes|m)\\b")

    /** Extracts an OTP code (and optional expiry) from a message body; on-device only. */
    fun extractOtp(body: String, nowMs: Long): Otp? {
        val text = body.trim()
        if (text.isEmpty()) return null
        val keyword = OTP_KEYWORD.find(text)
        val code = keyword?.groupValues?.getOrNull(2)
            ?: OTP_PLAIN.find(text)?.groupValues?.getOrNull(1)
            ?: return null
        val minutes = EXPIRY.find(text)?.groupValues?.getOrNull(1)?.toIntOrNull()?.takeIf { it in 1..1440 }
        return Otp(code = code, expiresAt = minutes?.let { nowMs + it * 60_000L }, expiresInMinutes = minutes)
    }

    fun maskAddress(address: String): String = CallLogCore.maskNumber(address)

    /** A phone-ish address: optional +, digits and normal separators only, 3–21 digits. */
    fun validAddress(address: String?): Boolean {
        val a = address?.trim().orEmpty()
        if (a.isEmpty() || a.length > 24) return false
        if (a.any { it !in "0123456789+ -()" }) return false
        val plus = a.indexOf('+')
        if (plus > 0 || a.count { it == '+' } > 1) return false
        return a.count { it.isDigit() } in 3..21
    }

    /** Why a guarded send refuses this address, or null when it may proceed. */
    fun blockedReason(address: String?): String? {
        val a = address?.trim().orEmpty()
        if (!validAddress(a)) return "phone.sms.reason.invalid"
        val digits = a.filter { it.isDigit() }
        val normalized = (if (a.startsWith("+")) "+" else "") + digits
        if (!a.startsWith("+") && digits.length <= 6) return "phone.sms.reason.shortCode"
        if (PREMIUM_PREFIXES.any { normalized.startsWith(it) || digits.startsWith(it.trimStart('+')) }) {
            return "phone.sms.reason.premium"
        }
        return null
    }

    /** Simple send-rate cap over the caller's local send timestamps: per minute and per day. */
    fun rateAllowed(times: List<Long>, nowMs: Long): Boolean {
        val minute = times.count { it in (nowMs - 60_000L)..nowMs }
        val day = times.count { it in (nowMs - CallLogCore.DAY_MS)..nowMs }
        return minute < MAX_SEND_PER_MINUTE && day < MAX_SEND_PER_DAY
    }

    fun validBody(body: String?): Boolean {
        val b = body?.trim().orEmpty()
        return b.isNotEmpty() && b.length <= 1600
    }

    /**
     * One message in the chosen minimization tier, or null when the tier drops it (OTP tier drops
     * every message that carries no code). Full bodies only leave the phone for TIER_FULL.
     */
    fun project(m: Message, tier: String, nowMs: Long): JSONObject? {
        val t = tier(tier)
        val common = JSONObject()
            .put("id", m.id)
            .put("time", m.time)
            .put("type", if (m.type == 1) "inbox" else if (m.type == 2) "sent" else "other")
            .put("read", m.read)
        return when (t) {
            TIER_METADATA -> common.put("address", maskAddress(m.address)).put("tier", TIER_METADATA)
            TIER_OTP -> {
                val otp = extractOtp(m.body, nowMs) ?: return null
                common.put("address", m.address)
                    .put("code", otp.code)
                    .put("expiresAt", otp.expiresAt ?: JSONObject.NULL)
                    .put("expiresInMinutes", otp.expiresInMinutes ?: JSONObject.NULL)
                    .put("tier", TIER_OTP)
            }
            else -> common.put("address", m.address).put("body", m.body).put("tier", TIER_FULL)
        }
    }

    /**
     * Fetch-through style projection of a fetched batch: newest first, optional search, bounded
     * page. Returns the API JSON shape `{messages, total, hasMore, tier, limit, offset}`.
     */
    fun query(messages: List<Message>, tier: String, query: String?, limit: Int, offset: Int, nowMs: Long): JSONObject {
        val t = tier(tier)
        val q = query?.trim().orEmpty().lowercase()
        val sorted = messages.sortedWith(compareByDescending<Message> { it.time }.thenByDescending { it.id })
        val projected = sorted.mapNotNull { m ->
            if (t == TIER_FULL && q.isNotEmpty() &&
                !m.address.lowercase().contains(q) && !m.body.lowercase().contains(q)) null
            else if (t == TIER_METADATA && q.isNotEmpty() && !m.address.lowercase().contains(q)) null
            else project(m, t, nowMs)
        }
        val cap = clampLimit(limit)
        val skip = clampOffset(offset)
        val page = projected.drop(skip).take(cap)
        return JSONObject()
            .put("messages", JSONArray().apply { page.forEach { put(it) } })
            .put("total", projected.size)
            .put("hasMore", projected.size > skip + page.size)
            .put("tier", t)
            .put("limit", cap)
            .put("offset", skip)
            .put("rcsAbsentNote", "phone.sms.rcsNote")
    }

    /** Audit record for one read batch: tier + counts + whether bodies were included. No bodies. */
    fun audit(tier: String, count: Int): JSONObject {
        val t = tier(tier)
        return JSONObject()
            .put("tier", t)
            .put("count", count)
            .put("bodiesIncluded", t == TIER_FULL && count > 0)
    }

    // --- Inbox operations (SMSUX-R1): read state and deletion, honestly routed -------------

    enum class OpTarget { MESSAGE, CONVERSATION }
    enum class OpRoute { SYSTEM, LOCAL, REFUSED }

    /** Where an inbox operation can act. [systemCopyStays] is always stated to the owner. */
    data class OpPlan(val route: OpRoute, val reason: String, val systemCopyStays: Boolean)

    /**
     * Android only lets the default SMS app change or delete system SMS. As the default we
     * act on the system provider; otherwise we act on the Phone Server copy and say the
     * system copy stays. A message operation without a real id is refused.
     */
    fun opPlan(isDefaultSmsApp: Boolean, target: OpTarget, id: Long? = null): OpPlan = when {
        target == OpTarget.MESSAGE && (id == null || id <= 0) -> OpPlan(OpRoute.REFUSED, "phone.sms.reason.id", false)
        isDefaultSmsApp -> OpPlan(OpRoute.SYSTEM, "phone.sms.op.system", false)
        else -> OpPlan(OpRoute.LOCAL, "phone.sms.op.local", true)
    }

    /** Bounded local override store; the oldest entries fall off. */
    const val MAX_OPS = 500

    fun hash(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray()).joinToString("") { "%02x".format(it) }.take(16)
}
