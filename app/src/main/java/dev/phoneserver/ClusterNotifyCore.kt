package dev.phoneserver

/**
 * Device connect/disconnect notification policy for cluster members (Item 16): a pure
 * state machine fed by the heartbeat/status liveness probes (`Cluster.membersJson()`)
 * that emits at most a return, smart-loss or degraded alert per state transition.
 *
 * A member's first successful probe is silent (initial discovery). A loss is only
 * announced after [Config.missesToOffline] consecutive misses, never on a single missed
 * heartbeat, and each kind of alert has a per-member cooldown so flapping links cannot
 * spam notifications. Every alert carries the member's id and name so the concerned
 * device is identified in each notification, and uses the distinct `ic_cluster` icon.
 */
object ClusterNotifyCore {
    enum class Kind(
        val eventId: String,
        val severity: NotifyCore.Severity,
        val icon: String,
    ) {
        ONLINE("cluster.member.online", NotifyCore.Severity.INFO, "ic_cluster"),
        OFFLINE("cluster.member.offline", NotifyCore.Severity.WARNING, "ic_cluster"),
        DEGRADED("cluster.member.degraded", NotifyCore.Severity.INFO, "ic_cluster"),
    }

    data class Alert(
        val kind: Kind,
        val memberId: String,
        val memberName: String,
        val title: String,
        val body: String,
    ) {
        val eventId: String get() = kind.eventId
        val severity: NotifyCore.Severity get() = kind.severity
        val icon: String get() = kind.icon
    }

    data class Config(
        /** Consecutive failed probes before a member is reported offline. */
        val missesToOffline: Int = LivenessCore.MISS_LIMIT,
        /** Consecutive failed probes before a degraded warning (kept below the loss threshold). */
        val degradeAt: Int = 2,
        /** Minimum time between two alerts of the same kind for one member. */
        val cooldownMs: Long = 5 * 60_000L,
        /** Ignore repeated observations faster than this, so extra dashboard polls do not count as misses. */
        val minObservationGapMs: Long = 12_000L,
    )

    private enum class State { UNKNOWN, ONLINE, DEGRADED, OFFLINE }

    private class Member(
        var name: String,
        var state: State = State.UNKNOWN,
        var misses: Int = 0,
        var seenOnline: Boolean = false,
        var lastObservationAt: Long = Long.MIN_VALUE,
        val lastAlertAt: MutableMap<Kind, Long> = HashMap(),
    )

    /** Builds the user-visible payload for [kind], naming the member in title and body. */
    fun alert(
        kind: Kind,
        memberId: String,
        memberName: String,
        misses: Int = LivenessCore.MISS_LIMIT,
    ): Alert {
        val name = cleanName(memberName)
        val shortId = memberId.take(8)
        val missed = misses.coerceAtLeast(1)
        val (title, body) = when (kind) {
            Kind.ONLINE -> "$name is back online" to
                "$name ($shortId) reconnected to the cluster and is answering heartbeats again."
            Kind.OFFLINE -> "$name lost connection" to
                "$name ($shortId) stopped answering after $missed missed heartbeats. The other phones keep running."
            Kind.DEGRADED -> "$name is slow to answer" to
                "$name ($shortId) missed a cluster heartbeat; watching for recovery."
        }
        return Alert(kind, memberId, name, title, body)
    }

    fun cleanName(raw: String): String =
        raw.filter { !it.isISOControl() }.trim().take(40).ifEmpty { "Phone" }

    /**
     * Per-member presence tracker. Thread-safe: the dashboard poll and the scheduled
     * heartbeat tick may feed observations concurrently.
     */
    class Tracker(private val config: Config = Config()) {
        private val members = HashMap<String, Member>()

        /**
         * Records one liveness observation ([ok] = the member answered its heartbeat/status
         * probe) and returns any notifications its state transition deserves (normally zero
         * or one).
         */
        @Synchronized
        fun observe(id: String, name: String, ok: Boolean, nowMs: Long): List<Alert> {
            val clean = ClusterNotifyCore.cleanName(name)
            val member = members.getOrPut(id) { Member(clean) }
            member.name = clean
            if (member.lastObservationAt != Long.MIN_VALUE &&
                nowMs - member.lastObservationAt < config.minObservationGapMs
            ) {
                return emptyList()
            }
            member.lastObservationAt = nowMs
            val alerts = ArrayList<Alert>(1)
            if (ok) {
                val wasDown = member.seenOnline && member.state != State.ONLINE
                member.misses = 0
                member.state = State.ONLINE
                if (!member.seenOnline) {
                    member.seenOnline = true
                } else if (wasDown) {
                    emit(Kind.ONLINE, id, member, nowMs)?.let { alerts.add(it) }
                }
            } else {
                member.misses += 1
                if (member.state != State.OFFLINE) {
                    if (member.misses >= config.missesToOffline) {
                        member.state = State.OFFLINE
                        if (member.seenOnline) emit(Kind.OFFLINE, id, member, nowMs)?.let { alerts.add(it) }
                    } else if (member.misses >= config.degradeAt && member.state != State.DEGRADED) {
                        member.state = State.DEGRADED
                        if (member.seenOnline) emit(Kind.DEGRADED, id, member, nowMs)?.let { alerts.add(it) }
                    }
                }
            }
            return alerts
        }

        /** Drops a removed member so a later re-pairing starts clean. */
        @Synchronized
        fun forget(id: String) {
            members.remove(id)
        }

        /** Drops every member (leaving the cluster). */
        @Synchronized
        fun clear() {
            members.clear()
        }

        private fun emit(kind: Kind, id: String, member: Member, nowMs: Long): Alert? {
            val last = member.lastAlertAt[kind]
            if (last != null && nowMs - last < config.cooldownMs) return null
            member.lastAlertAt[kind] = nowMs
            return ClusterNotifyCore.alert(kind, id, member.name, member.misses)
        }
    }
}
