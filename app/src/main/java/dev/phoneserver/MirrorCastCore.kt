package dev.phoneserver

/**
 * View-only mirror-cast session rules (REQ-20261223-076). Pure and Android-free.
 *
 * The state machine makes silent capture unrepresentable: casting is reachable only
 * through an explicit consent grant for this session, and every stop path (user stop,
 * server stop, consent revoked) lands in STOPPED. The Android capture service itself
 * is device work and stays NOT VERIFIED until run on a phone.
 */
object MirrorCastCore {
    enum class State {
        IDLE, AWAITING_CONSENT, CASTING, STOPPING, STOPPED;

        val wire: String get() = name.lowercase()
    }

    enum class Event {
        REQUEST, CONSENT_GRANTED, CONSENT_DENIED, STOP_REQUESTED, SERVER_STOPPED, REVOKED
    }

    data class Session(val state: State = State.IDLE, val width: Int = 0, val height: Int = 0, val fps: Int = 0)

    /** The next state, or null when the event is not allowed from [state]. */
    fun next(state: State, event: Event): State? = when (state) {
        State.IDLE -> if (event == Event.REQUEST) State.AWAITING_CONSENT else null
        State.AWAITING_CONSENT -> when (event) {
            Event.CONSENT_GRANTED -> State.CASTING
            Event.CONSENT_DENIED -> State.STOPPED
            Event.STOP_REQUESTED, Event.SERVER_STOPPED -> State.STOPPED
            else -> null
        }
        State.CASTING -> when (event) {
            Event.STOP_REQUESTED, Event.SERVER_STOPPED, Event.REVOKED -> State.STOPPING
            else -> null
        }
        State.STOPPING -> if (event == Event.STOP_REQUESTED || event == Event.SERVER_STOPPED) State.STOPPED else null
        State.STOPPED -> if (event == Event.REQUEST) State.AWAITING_CONSENT else null
    }

    fun canCast(state: State): Boolean = state == State.CASTING

    /** A cast may only start at a sane size; anything else is refused before consent. */
    fun validSize(width: Int, height: Int, fps: Int): Boolean =
        width in 320..2560 && height in 320..2560 && fps in 1..60

    fun transition(session: Session, event: Event): Session? {
        val next = next(session.state, event) ?: return null
        return if (next == State.STOPPED || next == State.IDLE) session.copy(state = next, width = 0, height = 0, fps = 0)
        else session.copy(state = next)
    }

    /** Starting size for a session; throws via require when the display size is unusable. */
    fun sized(session: Session, width: Int, height: Int, fps: Int): Session {
        require(validSize(width, height, fps)) { "Cast size must be 320-2560px at 1-60 fps" }
        return session.copy(width = width, height = height, fps = fps)
    }
}
