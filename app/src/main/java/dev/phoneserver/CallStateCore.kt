package dev.phoneserver

/**
 * The call-state vocabulary shared by the phone, the cluster and the dashboard.
 *
 * Privacy: the state is the only thing that ever leaves the phone - never the number,
 * the contact name or any call content.
 */
object CallStateCore {
    const val UNKNOWN = "unknown"
    const val IDLE = "idle"
    const val RINGING = "ringing"
    const val OFFHOOK = "offhook"

    val ALL = setOf(UNKNOWN, IDLE, RINGING, OFFHOOK)

    /**
     * Maps Android's `TelephonyManager.CALL_STATE_*` codes to the wire vocabulary:
     * `CALL_STATE_IDLE` (0), `CALL_STATE_RINGING` (1), `CALL_STATE_OFFHOOK` (2).
     * Anything else - a vendor value or a failed read - is honestly `unknown`.
     */
    fun fromCode(code: Int): String = when (code) {
        0 -> IDLE
        1 -> RINGING
        2 -> OFFHOOK
        else -> UNKNOWN
    }

    /** A reported value clamped to the vocabulary; absent or garbled becomes `unknown`. */
    fun fromWire(value: String?): String {
        val v = value?.trim()?.lowercase() ?: return UNKNOWN
        return if (v in ALL) v else UNKNOWN
    }

    /** True while the phone is busy: ringing or in a call. */
    fun busy(value: String?): Boolean = fromWire(value).let { it == RINGING || it == OFFHOOK }
}
