package dev.phoneserver

import org.json.JSONObject

/**
 * Pure rules for the guarded calling flow (DEVICE-CONTROL-PROGRAM §5):
 * tier 1 `dial` handoff needs zero permissions and always confirms on the phone first;
 * tier 2 true placement is opt-in (default OFF), needs `CALL_PHONE`, and goes through the same
 * on-phone confirmation tap. The validator is E.164-ish, rejects MMI/pause injection characters
 * (`*#;,`), short codes, and a labelled non-exhaustive premium-prefix blocklist. Requests expire
 * after 60 seconds, only one may be pending per device, and rate/daily caps apply. Audit entries
 * always carry the masked number.
 *
 * Also owns the tested denylist for the generic shell paths (defense-in-depth, labelled imperfect:
 * the real fence is scope separation between `shell` and `phone`).
 */
object PhoneCallCore {
    const val MODE_DIAL = "dial"
    const val MODE_CALL = "call"
    const val CONFIRM_TTL_MS = 60_000L
    const val MAX_PENDING_PER_DEVICE = 1
    const val MAX_PER_MINUTE = 2
    const val MAX_PER_DAY = 10

    /** Non-exhaustive premium-prefix heuristic; the on-phone confirmation is the real consent. */
    val PREMIUM_PREFIXES = listOf("+1900", "1900", "+1976", "1976", "+1809", "1809", "+881", "0900", "0909", "089", "118")

    data class Validation(val ok: Boolean, val normalized: String = "", val reasonKey: String? = null)

    private fun bad(reason: String) = Validation(false, "", reason)

    /**
     * Validates a number before anything is queued: only `+`, digits, space, `-`, `(` and `)`
     * are accepted; MMI/pause injection (`*#;,`), letters, slashes and short codes are refused.
     */
    fun validate(raw: String?): Validation {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return bad("phone.call.reason.empty")
        if (text.length > 32) return bad("phone.call.reason.tooLong")
        if (text.any { it in "*#,;/\\" } || text.any { it.isLetter() && it != 'x' && it != 'X' }) {
            return bad("phone.call.reason.injection")
        }
        if (text.any { it !in "0123456789+ -()" }) return bad("phone.call.reason.injection")
        val plus = text.indexOf('+')
        if (plus > 0 || text.count { it == '+' } > 1) return bad("phone.call.reason.shape")
        val normalized = (if (text.startsWith("+")) "+" else "") + text.filter { it.isDigit() }
        val digits = normalized.filter { it.isDigit() }
        if (digits.isEmpty()) return bad("phone.call.reason.shape")
        val local = !normalized.startsWith("+")
        if (local && digits.length <= 5) return bad("phone.call.reason.shortCode")
        if (digits.length !in 6..15) return bad("phone.call.reason.shape")
        if (looksPremium(normalized)) return bad("phone.call.reason.premium")
        return Validation(true, normalized)
    }

    fun looksPremium(normalized: String): Boolean {
        val digits = normalized.filter { it.isDigit() }
        return PREMIUM_PREFIXES.any { p ->
            normalized.startsWith(p) || digits.startsWith(p.trimStart('+'))
        }
    }

    fun mask(number: String): String = CallLogCore.maskNumber(number)

    fun expired(createdAt: Long, nowMs: Long): Boolean = nowMs - createdAt >= CONFIRM_TTL_MS || nowMs < createdAt

    fun pendingAllowed(currentCount: Int): Boolean = currentCount < MAX_PENDING_PER_DEVICE

    fun rateAllowed(times: List<Long>, nowMs: Long): Boolean {
        val minute = times.count { it in (nowMs - 60_000L)..nowMs }
        val day = times.count { it in (nowMs - CallLogCore.DAY_MS)..nowMs }
        return minute < MAX_PER_MINUTE && day < MAX_PER_DAY
    }

    /** Masked-number audit entry for a call request or confirmation outcome. */
    fun audit(number: String, place: Boolean, result: String): JSONObject = JSONObject()
        .put("number", mask(number))
        .put("place", place)
        .put("result", result)

    /**
     * Shell denylist for `ACTION_CALL`, telecom service calls and call keyevents. Labelled
     * heuristic: the real fence is that telephony actions need the `phone` scope, not `shell`.
     */
    fun denyReason(command: String?): String? {
        val c = command?.trim().orEmpty()
        if (c.isEmpty()) return null
        val lower = c.lowercase()
        if (Regex("\\bam\\s+start\\b[^\\n]*android\\.intent\\.action\\.(call|call_privileged)").containsMatchIn(lower)) {
            return "ACTION_CALL"
        }
        if (lower.contains("action_call") || lower.contains("action_call_privileged")) return "ACTION_CALL"
        if (Regex("\\bservice\\s+call\\s+telecom\\b").containsMatchIn(lower)) return "service call telecom"
        if (Regex("\\bcmd\\s+telecom\\b").containsMatchIn(lower)) return "cmd telecom"
        if (Regex("\\binput\\s+keyevent\\b[^\\n]*\\b(keycode_call|call|5)\\b").containsMatchIn(lower)) {
            return "input keyevent call"
        }
        if (Regex("\\bam\\s+start\\b[^\\n]*\\bintent\\.action\\.call\\b").containsMatchIn(lower)) return "ACTION_CALL"
        if (Regex("\\bam\\s+start\\b[^\\n]*(com\\.android\\.dialer|\\.call\\b|com\\.android\\.server\\.telecom)").containsMatchIn(lower)) return "dialer component"
        return null
    }

    fun shellAllowed(command: String?): Boolean = denyReason(command) == null
}
