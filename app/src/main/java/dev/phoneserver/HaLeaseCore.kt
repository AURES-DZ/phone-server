package dev.phoneserver

/**
 * Lease rules for highly-available apps.
 *
 * A phone may only run an HA app while it holds a lease backed by a strict majority of the
 * cluster, and every promotion takes a higher term, so a phone that was cut off cannot keep
 * acting as the owner when it comes back (fencing). Two phones can never form a majority on their
 * own, so they either stay manual or need a witness that grants the new term.
 *
 * Pure: [Ha] applies the decision and this file only decides what is safe. Pass **every known
 * member**, healthy or not, because the quorum is computed on the full membership, not on who
 * answered the last probe.
 */
object HaLeaseCore {
    /** Healthy members that must agree before an owner may be chosen: a strict majority. */
    fun quorum(total: Int): Int = if (total <= 0) 0 else total / 2 + 1

    enum class Mode {
        /** Promote automatically when a majority of the cluster is reachable. */
        AUTOMATIC,

        /** Never promote without the user; the primary keeps the app while it answers. */
        MANUAL,

        /** Two-phone cluster: the witness must grant a newer term before a promotion. */
        WITNESS
    }

    data class Member(val id: String, val healthy: Boolean)

    data class Input(
        val selfId: String,
        val primary: String?,
        val members: List<Member>,
        /** The term this phone last stored for the app. */
        val heldTerm: Long,
        val mode: Mode = Mode.AUTOMATIC,
        /** The last term the witness granted for this app; 0 when there is no witness. */
        val witnessTerm: Long = 0L,
        /** The owner this phone last stored; a change is what moves the term forward. */
        val currentOwner: String? = null,
        /**
         * Whether the primary is allowed to take the app back. A phone that just came back is not
         * ready until it has the current term and a verified copy of the data.
         */
        val primaryReady: Boolean = true
    )

    data class Decision(
        /** The phone that may run the app, or null when nobody may. */
        val owner: String?,
        /** The term the owner holds; higher than any earlier term after a promotion. */
        val term: Long,
        /** primary, promoted, follower or none. */
        val role: String,
        /** Why, in words the dashboard can show. */
        val reason: String,
        val healthy: Int,
        val needed: Int
    ) {
        val quorum: Boolean get() = needed > 0 && healthy >= needed
    }

    /** A command or state carrying [incoming] is refused when it is older than the term we hold. */
    fun accepts(incoming: Long, held: Long): Boolean = incoming >= held

    fun isStale(incoming: Long, held: Long): Boolean = incoming < held

    /**
     * Decides who may run one HA app.
     *
     * - A reachable primary keeps the app at its current term.
     * - Otherwise, with a majority (or a witness grant), the smallest healthy id is promoted and
     *   the term moves forward.
     * - Without a majority or a grant nobody owns the app, so two phones separated by a network
     *   split never both serve it.
     */
    fun decide(input: Input): Decision {
        val byId = LinkedHashMap<String, Member>()
        for (m in input.members) {
            val id = m.id.trim()
            if (id.isEmpty()) continue
            val old = byId[id]
            byId[id] = if (old == null) Member(id, m.healthy) else Member(id, old.healthy || m.healthy)
        }
        val self = input.selfId.trim()
        if (self.isNotEmpty() && self !in byId) byId[self] = Member(self, true)

        val healthy = byId.values.filter { it.healthy }.map { it.id }
        val needed = quorum(byId.size)
        val reachable = needed > 0 && healthy.size >= needed
        val primary = input.primary?.trim().orEmpty()
        val primaryHealthy = primary.isNotEmpty() && primary in healthy

        // Manual mode is the user's explicit choice for a two-phone cluster: it keeps the app on
        // the primary without pretending a majority exists, and never promotes on its own.
        if (input.mode == Mode.MANUAL) {
            val owner = if (primaryHealthy) primary else null
            val role = when {
                owner == null -> "none"
                owner == self -> "primary"
                else -> "follower"
            }
            val reason = if (owner == null) {
                "manual mode: waiting for the primary or an approval"
            } else {
                "primary phone answers"
            }
            return Decision(owner, input.heldTerm, role, reason, healthy.size, needed)
        }

        // Without a majority the primary must also stop: a phone that cannot reach the cluster
        // could be the isolated half of a split brain.
        val granted = reachable || (input.mode == Mode.WITNESS && input.witnessTerm > input.heldTerm)
        if (!granted) {
            return Decision(null, input.heldTerm, "none",
                "no majority: ${healthy.size} of $needed phone(s) answer", healthy.size, needed)
        }

        val candidate = if (primaryHealthy) primary else healthy.minOrNull()
        if (candidate == null) {
            return Decision(null, input.heldTerm, "none", "no healthy phone", healthy.size, needed)
        }

        // A returning primary only takes the app back once it has the current term and its copy is
        // verified, so the cluster never serves older data on the phone that was down.
        if (candidate == primary && !input.primaryReady) {
            val keeper = listOfNotNull(input.currentOwner)
                .firstOrNull { it in healthy && it != primary }
                ?: healthy.filter { it != primary }.minOrNull()
                ?: return Decision(null, input.heldTerm, "none",
                    "primary is catching up, nobody else can serve", healthy.size, needed)
            val role = if (keeper == self) "promoted" else "follower"
            return Decision(keeper, input.heldTerm, role,
                "primary is catching up, $keeper keeps the app", healthy.size, needed)
        }

        if (primaryHealthy) {
            val role = if (primary == self) "primary" else "follower"
            return Decision(primary, moving(input, primary, primary), role,
                if (input.currentOwner == primary) "primary phone answers" else "primary is back, $primary takes over",
                healthy.size, needed)
        }

        val owner = healthy.minOrNull()
            ?: return Decision(null, input.heldTerm, "none", "no healthy phone", healthy.size, needed)
        val term = moving(input, owner, primary)
        val role = if (owner == self) "promoted" else "follower"
        val reason = if (reachable) "primary is down, $owner takes over" else "witness granted term $term"
        return Decision(owner, term, role, reason, healthy.size, needed)
    }

    /**
     * The term a new owner takes: unchanged while the same phone keeps the app, one higher when
     * ownership moves, or the witness's term when it granted a newer one. Seeing the chosen
     * primary for the first time is not a handover, so it does not bump the term.
     */
    private fun moving(input: Input, owner: String, primary: String): Long = when {
        owner == input.currentOwner -> input.heldTerm
        input.currentOwner == null && owner == primary -> input.heldTerm
        input.witnessTerm > input.heldTerm -> input.witnessTerm
        else -> input.heldTerm + 1
    }
}
