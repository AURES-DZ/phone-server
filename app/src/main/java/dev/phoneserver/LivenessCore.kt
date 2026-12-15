package dev.phoneserver

/**
 * Cluster keep-alive: pure logic for tracking peer liveness and picking the fastest
 * live endpoint to talk to (unit-tested, no Android dependencies).
 *
 * Each peer's RTT is smoothed with an EWMA ([EWMA_ALPHA]); a missing RTT sample
 * ("miss") increments [PeerState.misses], and a peer with [MISS_LIMIT] or more
 * misses is considered down ([isUp]). Down peers stay in the table (so they can
 * recover via [touch]) but can never be [PeerState.best].
 *
 * Best selection is anti-flap ([STICKY_MS]): the current best keeps leadership for
 * at least [STICKY_MS] after the last switch, unless it goes down — a dead best is
 * replaced immediately. Use [Table] to carry [Table.lastSwitch] between calls;
 * the stateless [chooseBest] overloads ignore stickiness.
 */
object LivenessCore {
    /** EWMA smoothing factor for RTT samples. */
    const val EWMA_ALPHA = 0.3

    /** Misses at which a peer is considered down. */
    const val MISS_LIMIT = 3

    /** How long the current best keeps leadership despite a faster peer appearing. */
    const val STICKY_MS = 30_000L

    /** Per-peer liveness snapshot. All times are epoch millis. */
    data class PeerState(
        val id: String,
        val rttEwmaMs: Double,
        val lastSeen: Long,
        val misses: Int,
        val best: Boolean,
    )

    /**
     * Mutable-by-copy liveness table: the peer map plus the best-selection state
     * ([best] and [lastSwitch]) that [chooseBest] needs for anti-flap.
     */
    data class Table(
        val peers: Map<String, PeerState> = emptyMap(),
        val lastSwitch: Long = 0L,
        val best: String? = null,
    ) {
        /** Records an RTT sample (or a miss when [rttMs] is null) for [id]. */
        fun recordSample(id: String, rttMs: Double?, now: Long): Table =
            copy(peers = LivenessCore.recordSample(peers, id, rttMs, now))

        /** Records a heartbeat from [id]: misses reset, lastSeen updated. */
        fun touch(id: String, now: Long): Table =
            copy(peers = LivenessCore.touch(peers, id, now))

        /**
         * Re-elects the best peer at [now], applying [STICKY_MS] anti-flap against
         * [lastSwitch], and stamps [PeerState.best] flags in the peer map.
         */
        fun chooseBest(now: Long): Table {
            val chosen = LivenessCore.chooseBest(peers, best, lastSwitch, now)
            val flagged = peers.mapValues { (k, v) -> v.copy(best = k == chosen) }
            return if (chosen == best) copy(peers = flagged)
            else copy(peers = flagged, best = chosen, lastSwitch = now)
        }
    }

    /** A peer is up while its miss count is below [MISS_LIMIT]. */
    fun isUp(p: PeerState, now: Long): Boolean = p.misses < MISS_LIMIT

    /**
     * Records one RTT sample for [id]. A real sample updates the EWMA (the first
     * sample initializes it), refreshes [PeerState.lastSeen] and clears misses.
     * A null [rttMs] is a miss: misses increments and lastSeen stays unchanged.
     * Unknown ids are created on the fly. Down peers (misses >= [MISS_LIMIT]) are
     * kept in the returned map with best=false.
     */
    fun recordSample(
        peers: Map<String, PeerState>,
        id: String,
        rttMs: Double?,
        now: Long,
    ): Map<String, PeerState> {
        val old = peers[id]
        val next = if (rttMs == null) {
            // A peer first seen through a miss has no RTT sample yet: EWMA stays at
            // +infinity so it cannot win chooseBest over a peer with a real sample.
            (old ?: PeerState(id, rttEwmaMs = Double.POSITIVE_INFINITY, lastSeen = now, misses = 0, best = false))
                .copy(misses = (old?.misses ?: 0) + 1)
        } else {
            val base = old ?: PeerState(id, rttEwmaMs = rttMs, lastSeen = now, misses = 0, best = false)
            val ewma = if (old == null || old.rttEwmaMs == Double.POSITIVE_INFINITY) rttMs
            else EWMA_ALPHA * rttMs + (1.0 - EWMA_ALPHA) * old.rttEwmaMs
            base.copy(rttEwmaMs = ewma, lastSeen = now, misses = 0)
        }
        return peers + (id to next)
    }

    /** Records a heartbeat from [id]: misses reset to 0, lastSeen set to [now]. */
    fun touch(peers: Map<String, PeerState>, id: String, now: Long): Map<String, PeerState> {
        val old = peers[id]
        val next = (old ?: PeerState(id, rttEwmaMs = Double.POSITIVE_INFINITY, lastSeen = now, misses = 0, best = false))
            .copy(misses = 0, lastSeen = now)
        return peers + (id to next)
    }

    /**
     * Stateless best pick: the up peer (misses < [MISS_LIMIT]) with the lowest
     * [PeerState.rttEwmaMs], or null when every peer is down. Ignores stickiness;
     * use the [lastSwitch] overload or [Table.chooseBest] for anti-flap.
     */
    fun chooseBest(peers: Map<String, PeerState>, currentBest: String?, now: Long): String? =
        chooseBest(peers, currentBest, now - STICKY_MS, now)

    /**
     * Best pick with anti-flap: if [currentBest] is still up and fewer than
     * [STICKY_MS] elapsed since [lastSwitch], it keeps leadership; otherwise the
     * up peer with the lowest EWMA wins. A down [currentBest] is replaced
     * immediately (no stickiness for dead peers). Returns null when all are down.
     */
    fun chooseBest(
        peers: Map<String, PeerState>,
        currentBest: String?,
        lastSwitch: Long,
        now: Long,
    ): String? {
        val current = currentBest?.let { peers[it] }
        if (current != null && isUp(current, now) && now - lastSwitch < STICKY_MS) return currentBest
        return peers.values.filter { isUp(it, now) }.minByOrNull { it.rttEwmaMs }?.id
    }
}
