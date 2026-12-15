package dev.phoneserver

/**
 * Per-service failover placement decisions (docs/ROADMAP.md, "Automatic service failover"):
 * given a service's data [Policy], the cluster nodes' liveness/health inputs, the current
 * owner and whether quorum is met, decide who may serve the service next — or whether
 * nobody may. Pure and unit-tested; the Android shell ([Ha]) owns term/lease enforcement
 * and endpoint publication, this core only chooses the placement.
 *
 * Rules, in order:
 *
 * - [Policy.MANUAL] never auto-moves: [Decision.MANUAL_HOLD] whatever the inputs are.
 * - Without quorum nobody serves ([Decision.NO_OWNER_QUORUM]): a partitioned cluster must
 *   never produce two owners for one service (fencing), so the current owner stops too.
 * - [Policy.STATELESS] and [Policy.CONFIG_DATA] consider every online node eligible. The
 *   current owner keeps the service while it is eligible (anti-flap: a healthier or leader
 *   node does not steal a service that is already happily serving), otherwise the leader
 *   wins, otherwise the healthiest eligible node (charging first, then battery descending,
 *   then node id ascending, so the choice is deterministic on every phone).
 * - [Policy.SHARED] treats a node-local copy as sufficient: the current owner keeps the
 *   service while online, otherwise the leader takes it (health ordering is only the
 *   fallback when no leader is flagged).
 * - When no node is eligible the result is [Decision.NO_OWNER_QUORUM] — there is no
 *   "move to nobody" result, and no placement may invent an offline owner.
 *
 * This core chooses the owner only; making the data ready on that owner first
 * (stateless: nothing, shared: node-local copy suffices, config+data: the chunk delta
 * sync in HaReplicationCore) stays the caller's replication step before a move is acted on.
 */
object FailoverPolicyCore {

    /**
     * How a service's data may move between phones. The names are the roadmap's:
     * `stateless` / `config+data` / `shared` / `manual` (see [Policy.wireName]).
     */
    enum class Policy(val wireName: String) {
        STATELESS("stateless"),
        CONFIG_DATA("config+data"),
        SHARED("shared"),
        MANUAL("manual"),
    }

    /**
     * Tolerant policy parser, like the other core parsers: case, surrounding spaces and
     * `_`/`-` separators are ignored, so `Config_Data`, `config-data` and the roadmap
     * spelling `config+data` all mean [Policy.CONFIG_DATA]. Null, blank and unknown values
     * default to [Policy.CONFIG_DATA] — the safe existing behaviour (chunk delta sync of
     * config+data, single owner).
     */
    fun parsePolicy(raw: String?): Policy = when (raw?.trim()?.lowercase()?.replace('_', '-')) {
        "stateless" -> Policy.STATELESS
        "shared" -> Policy.SHARED
        "manual" -> Policy.MANUAL
        "config+data", "config-data", "configdata", "config" -> Policy.CONFIG_DATA
        else -> Policy.CONFIG_DATA
    }

    /**
     * One cluster node's inputs to a placement decision, read by the caller.
     *
     * - [online]: the node answered within the heartbeat budget. Only online nodes are
     *   ever eligible; an offline node is never chosen, however healthy it was.
     * - [leader]: this node is the current cluster leader (the caller computes it once,
     *   e.g. [HaCore.leader] over the online ids). At most one node should carry it.
     * - [batteryPercent]: -1 when unknown, which sorts below any known level.
     * - [metered]: the node's current network is metered. Carried for the caller's
     *   logging and future constraints; it deliberately does not affect today's ordering
     *   (charging, then battery, then id), which the roadmap pins.
     */
    data class NodeInput(
        val id: String,
        val online: Boolean,
        val leader: Boolean = false,
        val batteryPercent: Int = -1,
        val charging: Boolean = false,
        val metered: Boolean = false,
    )

    /** The placement result. [MOVE_TO] is the only variant that names a new owner. */
    sealed class Decision {
        /** The node [MOVE_TO] names, or null for every hold/keep outcome. */
        fun moveTarget(): String? = (this as? MOVE_TO)?.nodeId

        /** The current owner is eligible and keeps serving; moving would only flap. */
        object KEEP_CURRENT : Decision()

        /** Ownership should move to [nodeId] (or be assigned there when there is none yet). */
        data class MOVE_TO(val nodeId: String) : Decision()

        /** Quorum is unmet (or no node is eligible): nobody serves, so there is no split brain. */
        object NO_OWNER_QUORUM : Decision()

        /** The policy is manual: never auto-move; placement stays under the user's control. */
        object MANUAL_HOLD : Decision()
    }

    /**
     * Health ordering for eligible nodes: charging phones first (they can afford to take
     * load), then highest battery, then smallest id — a total order, so every node that
     * sees the same inputs picks the same winner without coordination.
     */
    private val healthOrder = compareByDescending<NodeInput> { it.charging }
        .thenByDescending { it.batteryPercent }
        .thenBy { it.id }

    /**
     * Decides who should own [service] under [policy].
     *
     * [service] names the service for the caller's context; the decision itself depends
     * only on [policy], [nodes], [currentOwnerId] and [quorumMet]. Duplicate or blank node
     * ids collapse to the first entry for that id, and ids are trimmed, matching the
     * tolerance of [HaCore] and [HaLeaseCore].
     */
    fun decideOwner(
        service: String,
        policy: Policy,
        nodes: List<NodeInput>,
        currentOwnerId: String?,
        quorumMet: Boolean,
    ): Decision {
        // Manual placement is the user's explicit pin: never auto-move, not even to fence.
        // No new owner is promoted here, so this cannot create a second owner either.
        if (policy == Policy.MANUAL) return Decision.MANUAL_HOLD

        // Fencing: without a majority nobody serves, including the current owner, so a
        // partitioned former owner stops instead of becoming a second live owner.
        if (!quorumMet) return Decision.NO_OWNER_QUORUM

        val byId = LinkedHashMap<String, NodeInput>()
        for (n in nodes) {
            val id = n.id.trim()
            if (id.isEmpty() || id in byId) continue
            byId[id] = n.copy(id = id)
        }
        val eligible = byId.values.filter { it.online }
        if (eligible.isEmpty()) return Decision.NO_OWNER_QUORUM

        val current = currentOwnerId?.trim().orEmpty()
        val currentNode = eligible.firstOrNull { it.id == current }
        // Anti-flap: an eligible current owner keeps the service under every automatic
        // policy — for SHARED this is also the whole rule while it is online.
        if (currentNode != null) return Decision.KEEP_CURRENT

        // Leader preference: the flagged leader among eligible nodes wins before health
        // ordering. (More than one flag means inconsistent caller input; health order
        // then picks deterministically among the flagged nodes.)
        val leaders = eligible.filter { it.leader }
        if (leaders.isNotEmpty()) return Decision.MOVE_TO(leaders.sortedWith(healthOrder).first().id)

        // SHARED with no leader and no online current owner: a node-local copy is
        // sufficient, so the healthiest online node is a valid owner.
        // STATELESS / CONFIG_DATA with no leader: the healthiest eligible node.
        return Decision.MOVE_TO(eligible.sortedWith(healthOrder).first().id)
    }
}
