package dev.phoneserver

/**
 * Dead-man rollback for network-fatal Tailscale changes (IR-005). Pure decision logic.
 *
 * When a fatal change is applied (auth key cleared, module off, hostname/Serve changed), the
 * prior config is snapshotted and a pending rollback is armed for [WINDOW_MS]. A fresh
 * successful connection confirms the change — in [Tailscale] that is the next status check
 * showing the backend Running, or the explicit confirm endpoint. If the window passes with
 * no confirmation, the snapshot is re-applied — unless the node is healthy right now, because
 * a working connection must never be rolled back under the user's feet.
 */
object DeadManCore {
    /** How long a network-fatal change gets to prove itself before it is reverted. */
    const val WINDOW_MS = 90_000L

    data class Pending(val takenAtMs: Long, val deadlineMs: Long)

    fun pending(takenAtMs: Long, windowMs: Long = WINDOW_MS) = Pending(takenAtMs, takenAtMs + windowMs)

    enum class Decision {
        /** Deadline not reached yet; keep waiting. */
        WAIT,

        /** A fresh successful connection confirmed the change; drop the pending rollback. */
        CONFIRMED_KEEP,

        /** Window passed unconfirmed and unhealthy: re-apply the last-known-good snapshot. */
        REVERT,

        /** Window passed but the node is healthy now; keep the new config anyway. */
        KEEP_HEALTHY,
    }

    fun decide(nowMs: Long, pending: Pending, confirmed: Boolean, healthy: Boolean): Decision = when {
        confirmed -> Decision.CONFIRMED_KEEP
        healthy -> Decision.KEEP_HEALTHY
        nowMs >= pending.deadlineMs -> Decision.REVERT
        else -> Decision.WAIT
    }

    /**
     * The confirmation signal: a status check after the apply showing the backend Running with
     * no apply error since. Anything else (NeedsLogin, stopped, an error) confirms nothing.
     */
    fun isConfirmed(backendState: String?, lastApplyError: String?): Boolean =
        backendState == "Running" && lastApplyError.isNullOrBlank()
}
