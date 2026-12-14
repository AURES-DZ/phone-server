package dev.phoneserver

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * The stable HA endpoint: `ha-<app>.<cluster>.home.arpa` points at the phone that currently owns
 * the app, with a short TTL. This object reads the owner/term the lease engine already chose
 * ([Ha] + [HaLeaseCore]) and publishes DNS rewrites through AdGuard when the owner changes. It
 * also exposes the "reconnect" action for a client that cached the previous owner.
 *
 * The rules (name sanitising, TTL, staleness, reconnect target) are in [HaEndpointCore] and unit
 * tested; this file only talks to AdGuard, the cluster and the filesystem.
 */
object HaEndpoint {
    private const val LEASES_FILE = "ha-endpoint.json"

    private fun leasesFile(ctx: Context) = File(ctx.filesDir, LEASES_FILE)

    private fun state(ctx: Context): Map<String, HaEndpointCore.Lease> {
        val file = leasesFile(ctx)
        if (!file.isFile) return emptyMap()
        return runCatching {
            val json = JSONObject(file.readText())
            val out = LinkedHashMap<String, HaEndpointCore.Lease>()
            val keys = json.keys()
            while (keys.hasNext()) {
                val app = keys.next()
                HaEndpointCore.parseLease(json.optJSONObject(app))?.let { out[app] = it }
            }
            out
        }.getOrDefault(emptyMap())
    }

    private fun saveState(ctx: Context, leases: Map<String, HaEndpointCore.Lease>) {
        val json = JSONObject()
        for ((app, lease) in leases) json.put(app, HaEndpointCore.leaseToJson(lease))
        val tmp = File(leasesFile(ctx).parentFile, ".ha-endpoint.tmp")
        runCatching {
            tmp.writeText(json.toString(2))
            val target = leasesFile(ctx)
            if (!tmp.renameTo(target)) {
                target.delete()
                tmp.renameTo(target)
            }
        }
    }

    private fun clusterName(cfg: Config): String = cfg.tailscaleHostname.ifBlank { "phone-server" }

    /** Addresses this phone can be reached at, tailnet first. IPv4 only, like the cluster. */
    private fun selfAddresses(ctx: Context, includeTailnet: Boolean): List<String> {
        val out = LinkedHashSet<String>()
        if (includeTailnet) {
            runCatching {
                val ips = Tailscale(Paths(ctx), Config(ctx)).status().optJSONArray("ips")
                if (ips != null) for (i in 0 until ips.length()) out += ips.optString(i)
            }
        }
        runCatching { out += Device(ctx).ips }
        return out.filter { it.isNotBlank() && ':' !in it }.distinct()
    }

    private fun ownerAnswers(ctx: Context, ownerId: String, includeTailnet: Boolean): List<String> {
        val cluster = Cluster.instance ?: return selfAddresses(ctx, includeTailnet)
        if (ownerId == cluster.state.id) return selfAddresses(ctx, includeTailnet)
        val peer = cluster.state.peer(ownerId) ?: return emptyList()
        return runCatching { peer.candidates() }.getOrDefault(emptyList())
            .filter { it.isNotBlank() && ':' !in it }
    }

    /**
     * One lease per HA app, plus their owners' addresses for the shared name. [includeTailnet] is
     * off for the polled status endpoint, so a localhost Tailscale call never blocks a poll.
     */
    fun leases(ctx: Context, cfg: Config, includeTailnet: Boolean = true): List<Pair<String, HaEndpointCore.Lease>> {
        val now = System.currentTimeMillis()
        val cluster = Cluster.instance
        return cfg.haApps.sorted().mapNotNull { appId ->
            val owner = cfg.haOwner(appId) ?: return@mapNotNull null
            val answers = ownerAnswers(ctx, owner, includeTailnet)
            val ownerInfo = HaEndpointCore.Owner(
                id = owner,
                name = cluster?.state?.peer(owner)?.name ?: "",
                tailnet = "",
                addresses = answers,
            )
            appId to HaEndpointCore.lease(
                clusterName = clusterName(cfg),
                owner = ownerInfo,
                term = cfg.haTerm(appId),
                now = now,
                ttl = cfg.haEndpointTtl,
                prefix = "ha-${HaEndpointCore.label(appId)}",
            )
        }
    }

    fun status(ctx: Context, cfg: Config): JSONObject {
        val now = System.currentTimeMillis()
        val cluster = Cluster.instance
        val selfId = cluster?.state?.id.orEmpty()
        val records = JSONArray()
        val answers = LinkedHashSet<String>()
        for ((app, lease) in leases(ctx, cfg, includeTailnet = false)) {
            lease.answers.forEach { answers.add(it) }
            records.put(
                HaEndpointCore.leaseToJson(lease).put("app", app)
                    .put("expired", HaEndpointCore.isExpired(lease, now))
                    .put("stale", HaEndpointCore.isStale(lease, now, cfg.haTerm(app))),
            )
        }
        val primaryApp = cfg.haApps.sorted().firstOrNull()
        val reconnectInfo = if (primaryApp == null) JSONObject.NULL
        else reconnect(ctx, cfg, primaryApp)
        return JSONObject()
            .put("name", HaEndpointCore.recordName(clusterName(cfg)))
            .put("clusterName", clusterName(cfg))
            .put("ttl", cfg.haEndpointTtl)
            .put("selfId", selfId)
            .put("records", records)
            .put("answers", JSONArray().apply { answers.forEach { put(it) } })
            .put("reconnect", reconnectInfo)
    }

    /**
     * Publishes the current owner as AdGuard DNS rewrites with the configured short TTL. Returns
     * how many rewrites were added; a no-op when the owner did not move and answers are unchanged.
     */
    fun publish(ctx: Context, cfg: Config): JSONObject {
        val previous = state(ctx)
        val next = leases(ctx, cfg).toMap()
        val services = LinkedHashMap<String, List<String>>()
        var changed = 0
        for ((app, lease) in next) {
            if (lease.answers.isEmpty()) continue
            if (HaEndpointCore.needsUpdate(previous[app], lease)) {
                services[lease.name] = lease.answers
                changed++
            }
        }
        // The shared name answers every current owner, so clients can try the cluster as a whole.
        val sharedName = HaEndpointCore.recordName(clusterName(cfg))
        val shared = next.values.flatMap { it.answers }.distinct()
        val previousShared = previous.values.flatMap { it.answers }.distinct()
        if (shared.isNotEmpty() && shared != previousShared && sharedName !in services) {
            services[sharedName] = shared
            changed++
        }
        val added = if (services.isEmpty()) 0
        else runCatching { AdGuardClients.publish(Paths(ctx), services) }.getOrDefault(0)
        saveState(ctx, next)
        return JSONObject()
            .put("ok", true)
            .put("changed", changed)
            .put("added", added)
            .put("records", next.size)
    }

    /** The reconnect action for a client that still points at the previous owner. */
    fun reconnect(ctx: Context, cfg: Config, appId: String): JSONObject {
        val lease = leases(ctx, cfg, includeTailnet = false).firstOrNull { it.first == appId }?.second
        val selfId = Cluster.instance?.state?.id.orEmpty()
        return HaEndpointCore.reconnectToJson(
            HaEndpointCore.reconnect(
                appId = appId,
                lease = lease,
                selfId = selfId,
                ttl = cfg.haEndpointTtl,
            ),
        )
    }
}