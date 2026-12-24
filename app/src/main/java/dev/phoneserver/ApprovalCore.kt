package dev.phoneserver

/**
 * One-time approval for outbound calls and messages (APPROVE-R1, REQ-20261222-049).
 *
 * The owner asked that a call or a message through a cluster device not need an approval
 * every time: the approval becomes a setting enabled once. This object owns the decision
 * only; it never grants an Android permission, skips the system call screen or bypasses
 * the phone's own limits.
 */
object ApprovalCore {
    const val ASK = "ask"
    const val APPROVED = "approved"

    enum class Kind { DIAL, CALL, SMS }

    enum class Route {
        /** The per-action confirmation card stays (the default). */
        CONFIRM,
        /** Run the action directly; permissions, placement and rate limits were already checked. */
        DIRECT,
        /** Refuse with the named reason (the same refusal the confirm path would give). */
        BLOCKED,
    }

    data class Decision(val route: Route, val reason: String)

    /** Only the exact approved value turns the confirmation off; anything else is ask. */
    fun normalize(value: String?): String =
        if (value?.trim()?.lowercase() == APPROVED) APPROVED else ASK

    fun direct(setting: String?): Boolean = normalize(setting) == APPROVED

    /**
     * ask: always confirm. approved: dial directly; a placed call needs CALL_PHONE and
     * placement on; SMS needs SEND_SMS. A missing permission is never skipped - it is the
     * same named refusal the user would see with ask.
     */
    fun decide(setting: String?, kind: Kind, permissionGranted: Boolean, placementEnabled: Boolean = true): Decision {
        if (!direct(setting)) return Decision(Route.CONFIRM, "ask")
        return when (kind) {
            Kind.DIAL -> Decision(Route.DIRECT, "approved")
            Kind.CALL -> when {
                !placementEnabled -> Decision(Route.BLOCKED, "placement-off")
                !permissionGranted -> Decision(Route.BLOCKED, "need-call-permission")
                else -> Decision(Route.DIRECT, "approved")
            }
            Kind.SMS -> if (permissionGranted) Decision(Route.DIRECT, "approved")
            else Decision(Route.BLOCKED, "need-send-permission")
        }
    }
}
