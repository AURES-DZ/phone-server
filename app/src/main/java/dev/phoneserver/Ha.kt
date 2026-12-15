package dev.phoneserver

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Highly-available apps across the cluster.
 *
 * Each app has a chosen primary phone. While the primary answers and the cluster has a majority,
 * the primary owns the app. When it stops answering, [HaLeaseCore] promotes the smallest healthy
 * phone and moves the app's term forward, so the old owner cannot keep acting after it comes back.
 * A returning primary takes the app back only once it reports the current term, which is what the
 * heartbeat exchange below establishes before any decision is taken.
 *
 * Two phones never form a majority, so `auto` mode falls back to manual there: the UI says so
 * instead of promising a failover it cannot guarantee.
 */
class Ha(private val ctx: Context, private val cfg: Config, private val apps: Apps) {
    private fun cluster() = Cluster.instance

    /** How long a member may stay silent before it counts as down. */
    private val failAfterMs: Long get() = cfg.haFailAfter * 1000L

    private fun memberList(probe: Boolean): Pair<String, List<HaLeaseCore.Member>>? {
        val c = cluster() ?: return null
        if (probe) runCatching { c.membersJson() }
        val now = System.currentTimeMillis()
        val out = ArrayList<HaLeaseCore.Member>()
        out.add(HaLeaseCore.Member(c.state.id, true))
        for (p in c.state.peers()) {
            out.add(HaLeaseCore.Member(p.id, p.lastSeen > 0 && now - p.lastSeen <= failAfterMs))
        }
        return c.state.id to out
    }

    private fun mode(members: Int): HaLeaseCore.Mode = when {
        cfg.haFailover == "manual" -> HaLeaseCore.Mode.MANUAL
        cfg.haFailover == "witness" -> HaLeaseCore.Mode.WITNESS
        members >= 3 -> HaLeaseCore.Mode.AUTOMATIC
        else -> HaLeaseCore.Mode.MANUAL
    }

    private fun modeName(mode: HaLeaseCore.Mode): String = when (mode) {
        HaLeaseCore.Mode.MANUAL -> "manual"
        HaLeaseCore.Mode.WITNESS -> "witness"
        HaLeaseCore.Mode.AUTOMATIC -> "auto"
    }

    /**
     * Exchanges lease terms with every member before deciding anything. A phone that was down
     * learns the newest term here, and every member records what the others hold so a promotion
     * is never based on a stale view.
     */
    private fun exchangeTerms(c: Cluster) {
        val mine = JSONObject().apply { for (id in cfg.haApps) put(id, cfg.haTerm(id)) }
        val body = JSONObject().put("id", c.state.id).put("terms", mine)
        for (p in c.state.peers()) {
            runCatching {
                val (status, reply) = c.peerJson(p, "POST", "/cluster/heartbeat", body, readTimeoutMs = 4000)
                if (status != 200) return@runCatching
                val theirs = reply.optJSONObject("terms") ?: return@runCatching
                for (id in cfg.haApps) {
                    val term = theirs.optLong(id, 0)
                    cfg.setHaPeerTerm(id, p.id, term)
                    // Fencing: adopt the newest term anybody reports, never go backwards.
                    if (term > cfg.haTerm(id)) cfg.setHaTerm(id, term)
                }
            }
        }
    }

    /** Whether a returning primary already has the current term for [id]. */
    private fun primaryReady(id: String): Boolean {
        val primary = cfg.haPrimary[id] ?: return true
        return cfg.haPeerTerm(id, primary) >= cfg.haTerm(id)
    }

    private fun decision(
        id: String,
        members: List<HaLeaseCore.Member>,
        mode: HaLeaseCore.Mode,
        single: Boolean,
        selfId: String
    ): HaLeaseCore.Decision {
        if (single) return HaLeaseCore.Decision(selfId.ifEmpty { null }, cfg.haTerm(id), "primary", "single phone", 1, 1)
        return HaLeaseCore.decide(
            HaLeaseCore.Input(
                selfId = selfId,
                primary = cfg.haPrimary[id],
                members = members,
                heldTerm = cfg.haTerm(id),
                mode = mode,
                currentOwner = cfg.haOwner(id),
                primaryReady = primaryReady(id),
                // The witness phone's newest reported term can grant promotion in witness mode.
                witnessTerm = if (mode == HaLeaseCore.Mode.WITNESS) cfg.haWitnessPhone?.let { cfg.haPeerTerm(id, it) } ?: 0L else 0L,
            )
        )
    }

    fun status(): JSONObject {
        val c = cluster()
        val snap = memberList(probe = false)
        val selfId = snap?.first ?: ""
        val members = snap?.second.orEmpty()
        val single = c == null || c.state.peers().isEmpty()
        val mode = mode(members.size)
        val healthy = members.filter { it.healthy }.map { it.id }
        val now = System.currentTimeMillis()
        val memberHealth = JSONArray()
        // Self
        val selfPeer = c?.state?.peers()?.firstOrNull { it.id == selfId }
        val selfLastSeen = if (selfPeer != null) selfPeer.lastSeen else now
        memberHealth.put(JSONObject().put("id", selfId).put("name", c?.state?.name ?: "this phone")
            .put("online", true).put("lastSeen", selfLastSeen).put("rttMs", 0))
        // Peers
        for (p in c?.state?.peers().orEmpty()) {
            val age = if (p.lastSeen > 0) now - p.lastSeen else -1L
            // RTT is not stored on Peer; estimate from lastSeen age or use a small placeholder for online peers
            val rtt = if (p.lastSeen > 0 && now - p.lastSeen <= failAfterMs) 50 else 0
            memberHealth.put(JSONObject().put("id", p.id).put("name", p.name).put("online", p.lastSeen > 0 && now - p.lastSeen <= failAfterMs)
                .put("lastSeen", p.lastSeen).put("rttMs", rtt))
        }
        return JSONObject()
            .put("inCluster", !single)
            .put("members", healthy.size)
            .put("known", members.size)
            .put("quorum", HaLeaseCore.quorum(members.size))
            .put("mode", modeName(mode))
            .put("failAfter", cfg.haFailAfter)
            .put("selfId", selfId)
            .put("leader", HaCore.leader(healthy) ?: JSONObject.NULL)
            .put("isLeader", HaCore.isLeader(healthy, selfId))
            .put("singleActive", cfg.haSingleActive)
            // Witness state: which phone's terms grant promotion in witness mode.
            .put("witness", if (cfg.haFailover == "witness") "dynamic" else "none")
            .put("witnessPhone", cfg.haWitnessPhone ?: JSONObject.NULL)
            .put("witnessEnabled", cfg.haWitness)
            .put("memberHealth", memberHealth)
            .put("timeline", timelineJson())
            .put("endpoint", HaEndpoint.status(ctx, cfg))
            .put("apps", JSONArray().apply {
                for (id in cfg.haApps.sorted()) {
                    val app = apps.catalog.firstOrNull { it.id == id }
                    val d = decision(id, members, mode, single, selfId)
                    // Read-only replication facts: the last snapshot manifest gives the sync state
                    // and RPO (how far behind the newest copy a restore could be).
                    val manifest = runCatching { HaReplication.loadManifest(ctx, id) }.getOrNull()
                    val lastSync = manifest?.created ?: 0L
                    val rpo = if (lastSync > 0) ((now - lastSync) / 1000).coerceAtLeast(0) else -1L
                    val interval = (cfg.replicationInterval.coerceAtLeast(60)) * 1000L
                    val syncState = when {
                        manifest == null -> "never"
                        lastSync > 0 && now - lastSync <= interval -> "synced"
                        else -> "stale"
                    }
                    put(JSONObject().put("id", id).put("name", app?.name ?: id)
                        .put("installed", app != null && apps.isInstalled(app))
                        .put("enabled", !cfg.isDisabled(id))
                        .put("primary", cfg.haPrimary[id] ?: JSONObject.NULL)
                        .put("owner", d.owner ?: JSONObject.NULL)
                        .put("ownerOnline", d.owner != null && d.owner in healthy)
                        .put("role", d.role)
                        .put("term", d.term)
                        .put("quorum", d.quorum)
                        .put("reason", d.reason)
                        .put("healthy", d.healthy)
                        .put("needed", d.needed)
                        .put("sync", syncState)
                        .put("lastSync", if (lastSync > 0) lastSync else JSONObject.NULL)
                        .put("rpo", if (rpo >= 0) rpo else JSONObject.NULL)
                        .put("snapshotSize", manifest?.totalSize ?: 0L))
                }
            })
    }

    /**
     * Snapshot of what the stable service names must follow: the current leader plus every
     * HA app's lease term. Compared at the tail of [watch] against the snapshot seen at the
     * start of this run and at the end of the previous one; any difference republishes the
     * service names/addresses through the same `ServiceNames.publish` the name-sync
     * scheduler uses, so the names move with ownership/terms.
     */
    private fun leaderTermsSnapshot(healthy: List<String>, ha: Set<String>): String =
        (HaCore.leader(healthy) ?: "-") + "|" +
            ha.sorted().joinToString(",") { "$it=${cfg.haTerm(it)}" }

    /** Runs on the server's scheduler: heartbeats, then promotes or stops this phone's copies. */
    fun watch() {
        val ha = cfg.haApps
        if (ha.isEmpty()) return
        val c = cluster() ?: return restoreStopped(ha)
        // No other phone has ever been paired: a single phone keeps running everything.
        if (c.state.peers().isEmpty()) return restoreStopped(ha)

        // Leader+terms before this run's heartbeat exchange/decisions; the tail compares
        // against it (and against the previous run's tail snapshot) to republish names.
        val beforeLeaderTerms = memberList(probe = false)?.let { snap ->
            leaderTermsSnapshot(snap.second.filter { it.healthy }.map { it.id }, ha)
        }

        exchangeTerms(c)
        val (selfId, members) = memberList(probe = true) ?: return
        val mode = mode(members.size)
        val stopped = cfg.haStopped.toMutableSet()
        var changed = false
        var endpointChanged = false
        val owned = ArrayList<String>()

        for (id in ha) {
            val app = apps.catalog.firstOrNull { it.id == id } ?: continue
            val previousOwner = cfg.haOwner(id)
            val previousTerm = cfg.haTerm(id)
            val d = decision(id, members, mode, single = false, selfId = selfId)
            if (d.term > cfg.haTerm(id)) cfg.setHaTerm(id, d.term)
            if (previousOwner != d.owner) {
                cfg.setHaOwner(id, d.owner)
                endpointChanged = true
                recordEvent(System.currentTimeMillis(), id, app.name,
                    if (d.owner == null) "released" else "promote", previousOwner, d.owner, d.term, d.reason)
            } else if (d.term > previousTerm) {
                recordEvent(System.currentTimeMillis(), id, app.name, "term", previousOwner, d.owner, d.term, d.reason)
            }

            val isOwner = d.owner == selfId
            if (isOwner && apps.isInstalled(app)) owned.add(id)
            val installed = apps.isInstalled(app)
            val enabled = !cfg.isDisabled(id)
            when (HaCore.action(isOwner, cfg.haSingleActive, installed, enabled, id in stopped)) {
                HaCore.Action.START -> {
                    if (!enabled) cfg.setDisabled(id, false)
                    if (stopped.remove(id)) cfg.haStopped = stopped
                    changed = changed || !enabled
                }
                HaCore.Action.STOP -> {
                    cfg.setDisabled(id, true)
                    stopped.add(id); cfg.haStopped = stopped
                    changed = true
                }
                HaCore.Action.NONE -> {}
            }
        }
        if (endpointChanged) runCatching { HaEndpoint.publish(ctx, cfg) }
        // Stable service names follow ownership: when the leader or any app term changed
        // during this run, or since the previous run's tail snapshot, republish through
        // the same ServiceNames.publish the scheduler's name-sync task uses. The snapshot
        // lives in the companion (see below): the scheduler builds a fresh Ha per tick,
        // so an instance field would reset before it could ever compare. First run after
        // a process start only sets the baseline, unless this run itself changed things.
        val afterLeaderTerms = leaderTermsSnapshot(members.filter { it.healthy }.map { it.id }, ha)
        val changedSinceLastWatch = synchronized(leaderTermsLock) {
            val changed = lastLeaderTermsSnapshot != null && lastLeaderTermsSnapshot != afterLeaderTerms
            lastLeaderTermsSnapshot = afterLeaderTerms
            changed
        }
        if (changedSinceLastWatch || (beforeLeaderTerms != null && beforeLeaderTerms != afterLeaderTerms)) {
            runCatching {
                val paths = Paths(ctx)
                ServiceNames.publish(ctx, paths, apps, cfg, Deploys(ctx, paths))
            }
        }
        // The owner takes one resumable snapshot per due interval; the battery rule is inside.
        val due = HaReplication.shouldSyncNow(ctx)
        if (due.sync) owned.firstOrNull()?.let { runCatching { HaReplication.snapshotWithHooks(ctx, it) } }
        if (changed) ServerService.restart(ctx)
    }

    /** Starts again the apps this phone stopped as a follower; [ha] narrows it to the current HA set. */
    private fun restoreStopped(ha: Set<String>) {
        val stopped = cfg.haStopped
        if (stopped.isEmpty()) return
        val targets = stopped.filter { it in ha }
        if (targets.isEmpty()) return
        var changed = false
        for (id in targets) {
            if (cfg.isDisabled(id)) { cfg.setDisabled(id, false); changed = true }
        }
        cfg.haStopped = stopped - targets.toSet()
        if (changed) ServerService.restart(ctx)
    }

    /** Returns a detailed analysis of the HA cluster state. */
    fun analyze(): JSONObject {
        val c = cluster() ?: return JSONObject().put("error", "No cluster")
        val snap = memberList(probe = true)
        val selfId = snap?.first ?: ""
        val members = snap?.second.orEmpty()
        val single = c == null || c.state.peers().isEmpty()
        val mode = mode(members.size)
        val healthy = members.filter { it.healthy }.map { it.id }
        val needed = HaLeaseCore.quorum(members.size)
        val quorumOk = healthy.size >= needed
        val modeName = modeName(mode)

        val recs = mutableListOf<JSONObject>()

        if (!quorumOk) {
            recs.add(JSONObject().put("type", "quorum").put("severity", "critical")
                .put("message", "Quorum not reached: " + healthy.size + " of " + needed + " members healthy.")
                .put("action", "Bring more members online or add a witness."))
        }
        for (member in members) if (!member.healthy) recs.add(JSONObject().put("type", "member").put("severity", "warning")
            .put("message", "Member " + member.id + " is offline."))
        val appsWithoutPrimary = cfg.haApps.filter { cfg.haPrimary[it] == null }.map { app -> apps.catalog.firstOrNull { cat -> cat.id == app }?.name ?: app }
        if (appsWithoutPrimary.isNotEmpty()) recs.add(JSONObject().put("type", "placement").put("severity", "high")
            .put("message", "Apps without primary: " + appsWithoutPrimary.joinToString(", ") + ". Set a primary for each.")
            .put("action", "Set a primary phone in the HA settings for each app."))
        val appsWithoutOwner = cfg.haApps.filter { cfg.haOwner(it) == null }.map { app -> apps.catalog.firstOrNull { cat -> cat.id == app }?.name ?: app }
        if (appsWithoutOwner.isNotEmpty()) recs.add(JSONObject().put("type", "ownership").put("severity", "medium")
            .put("message", "Apps without owner: " + appsWithoutOwner.joinToString(", ") + ". Failover may not work correctly.")
            .put("action", "Run a sync or set a primary phone for each app."))
        val appsWithStaleTerms = cfg.haApps.filter { cfg.haTerm(it) == 0L }.map { app -> apps.catalog.firstOrNull { cat -> cat.id == app }?.name ?: app }
        if (appsWithStaleTerms.isNotEmpty()) {
            val message = "Apps with no term set: " + appsWithStaleTerms.joinToString(", ") + ". Run a sync to initialize terms."
            recs.add(JSONObject().put("type", "term").put("severity", "medium")
                .put("message", message))
        }

        return JSONObject()
            .put("cluster", JSONObject()
                .put("healthy", healthy.size)
                .put("total", members.size)
                .put("quorum", quorumOk)
                .put("needed", needed)
                .put("mode", modeName(mode))
                .put("selfId", selfId))
            .put("apps", JSONArray().apply {
                for (id in cfg.haApps.sorted()) {
                    val app = apps.catalog.firstOrNull { it.id == id }
                    val d = decision(id, members.filter { it.id in healthy }.toList(), mode(snap?.second?.size ?: 0), single, selfId)
                    put(JSONObject().put("id", id).put("name", app?.name ?: id)
                        .put("installed", app != null && apps.isInstalled(app))
                        .put("enabled", !cfg.isDisabled(id))
                        .put("primary", cfg.haPrimary[id] ?: JSONObject.NULL)
                        .put("owner", d.owner ?: JSONObject.NULL)
                        .put("ownerOnline", d.owner != null && d.owner in healthy)
                        .put("role", d.role)
                        .put("term", d.term)
                        .put("reason", d.reason)
                        .put("healthy", d.healthy)
                        .put("needed", d.needed))
                }
            })
            .put("members", JSONArray().apply {
                for (member in members) {
                    val app = apps.catalog.firstOrNull { it.id == member.id }
                    val obj = JSONObject()
                        .put("id", member.id)
                        .put("name", app?.name ?: member.id)
                        .put("healthy", member.healthy)
                        .put("lastSeen", 0L)
                        .put("rttMs", if (member.healthy) 50 else 0)
                    put(obj)
                }
            })
            .put("recommendations", JSONArray(recs))
    }

        /** Returns recommendations for HA configuration based on the given focus. */
    fun recommend(focus: String = "all"): JSONObject {
        val c = cluster() ?: return JSONObject().put("error", "No cluster")
        val snap = memberList(probe = false)
        val allMembers = snap?.second.orEmpty()
        val single = c == null || c.state.peers().isEmpty()
        val mode = mode(snap?.second?.size ?: 0)
        val healthyMembers = snap?.second?.filter { it.healthy }?.orEmpty() ?: emptyList()
        val healthyIds = healthyMembers.map { it.id }
        val needed = HaLeaseCore.quorum(snap?.second?.size ?: 0)
        val quorumOk = healthyMembers.size >= HaLeaseCore.quorum(snap?.second?.size ?: 0)

        val recommendations = JSONObject().put("focus", focus).put("timestamp", System.currentTimeMillis())
        val recs = mutableListOf<JSONObject>()

        if (focus == "all" || focus == "placement") {
            for (id in cfg.haApps) {
                val app = apps.catalog.firstOrNull { it.id == id }
                val primary: String? = cfg.haPrimary[id]
                val owner: String? = cfg.haOwner(id)
                val d = decision(id, healthyMembers, mode(snap?.second?.size ?: 0), single, apps.catalog.firstOrNull { it.id == id }?.id ?: "")
                if (primary == null) {
                    val obj = JSONObject().put("type", "placement").put("app", app?.name ?: id)
                        .put("severity", "high")
                        .put("message", "No primary phone set. App will run on first available node.")
                        .put("action", "Set a primary phone in the HA settings for this app.")
                    recs.add(obj)
                } else if (owner != null && owner != d.owner) {
                    val obj = JSONObject().put("type", "placement").put("app", app?.name ?: id)
                        .put("severity", "medium")
                        .put("message", "Primary phone ($primary) differs from current owner ($owner).")
                        .put("action", "Run a sync to reconcile, or set the primary explicitly.")
                    recs.add(obj)
                }
            }
            if (!quorumOk) {
                val obj = JSONObject().put("type", "quorum").put("severity", "critical")
                    .put("message", "Quorum not reached: " + healthyIds.size + " of " + needed + " members healthy.")
                    .put("action", "Bring more members online or add a witness.")
                recs.add(obj)
            }
        }

        if (focus == "all" || focus == "failover") {
            val appsWithoutPrimary = cfg.haApps.filter { cfg.haPrimary[it] == null }
            if (appsWithoutPrimary.isNotEmpty()) {
                val obj = JSONObject().put("type", "failover").put("severity", "high")
                    .put("message", appsWithoutPrimary.size.toString() + " app(s) without primary phone.")
                    .put("action", "Set a primary phone for each HA app in the HA settings.")
                recs.add(obj)
            }
            val appsWithStaleTerms = cfg.haApps.filter { cfg.haTerm(it) == 0L }
            if (appsWithStaleTerms.isNotEmpty()) {
                val obj = JSONObject().put("type", "failover").put("severity", "medium")
                    .put("message", appsWithStaleTerms.size.toString() + " app(s) have no term set (stale).")
                    .put("action", "Run a sync to initialize terms, or trigger a failover.")
                recs.add(obj)
            }
        }

        if (focus == "all" || focus == "witness") {
            val totalMembers = (cluster()?.state?.peers()?.size ?: 0) + 1
            if (totalMembers == 2 && cfg.haFailover == "auto") {
                val obj = JSONObject().put("type", "witness").put("severity", "high")
                    .put("message", "Two-node cluster with automatic failover has no witness.")
                    .put("action", "Add a witness phone, or set failover mode to 'manual' or 'witness'.")
                recs.add(obj)
            }
        }

        if (focus == "all" || focus == "replication") {
            val appsWithoutOwner = cfg.haApps.filter { cfg.haOwner(it) == null }
            if (appsWithoutOwner.isNotEmpty()) {
                val obj = JSONObject().put("type", "replication").put("severity", "medium")
                    .put("message", appsWithoutOwner.size.toString() + " app(s) have no owner assigned.")
                    .put("action", "Run a sync or set a primary phone for each app.")
                recs.add(obj)
            }
            val appsWithStaleTerms = cfg.haApps.filter { cfg.haTerm(it) == 0L }
            if (appsWithStaleTerms.isNotEmpty()) {
                val obj = JSONObject().put("type", "replication").put("severity", "medium")
                    .put("message", appsWithStaleTerms.size.toString() + " app(s) have no term set.")
                    .put("action", "Run a sync to initialize terms, or trigger a failover.")
                recs.add(obj)
            }
        }

        return JSONObject().put("focus", focus).put("timestamp", System.currentTimeMillis())
            .put("recommendations", recs)
    }

    companion object {
        /**
         * Leader+terms snapshot at the previous [watch] tail, for change-triggered name
         * republication. Process-wide on purpose: ServerService constructs a new Ha on
         * every scheduler tick, so instance state would never survive to be compared.
         */
        @Volatile private var lastLeaderTermsSnapshot: String? = null
        private val leaderTermsLock = Any()

        /** A bounded, newest-first log of lease and failover events for the dashboard timeline. */
        private const val TIMELINE_MAX = 50
        private val timeline = ArrayDeque<JSONObject>()
        private val timelineLock = Any()

        /** Records one observation; read-only for HA decisions, only shown in the dashboard. */
        fun recordEvent(at: Long, app: String, name: String?, kind: String, from: String?, to: String?, term: Long, reason: String) {
            synchronized(timelineLock) {
                timeline.addFirst(JSONObject().put("at", at).put("app", app).put("name", name ?: app)
                    .put("kind", kind).put("from", from ?: JSONObject.NULL).put("to", to ?: JSONObject.NULL)
                    .put("term", term).put("reason", reason))
                while (timeline.size > TIMELINE_MAX) timeline.removeLast()
            }
        }

        fun timelineJson(): JSONArray = synchronized(timelineLock) {
            JSONArray().apply { for (e in timeline) put(JSONObject(e.toString())) }
        }
    }
}
