package dev.phoneserver

import org.json.JSONArray
import org.json.JSONObject

/**
 * Stable HA endpoint rules, pure and unit-tested.
 *
 * The record `ha.<cluster>.home.arpa` points at the phone that currently owns an app. A lease
 * carries the owner, its term and a short TTL, so a client that cached the old owner stops using
 * it quickly after a failover. When DNS cannot be updated, [reconnect] describes what the
 * dashboard can do instead: follow the owner through the cluster proxy, or show it as offline.
 *
 * No Android type and no I/O here; [HaEndpoint] applies the result to AdGuard/mDNS and the API.
 */
object HaEndpointCore {
    const val PREFIX = "ha"
    const val DOMAIN_SUFFIX = ".home.arpa"

    data class Owner(
        val id: String,
        val name: String = "",
        /** The tailnet DNS name, preferred because it survives a change of Wi-Fi. */
        val tailnet: String = "",
        val addresses: List<String> = emptyList(),
    )

    data class Lease(
        val name: String,
        val ownerId: String,
        val term: Long,
        val answers: List<String>,
        val ttlSeconds: Int,
        val updatedAt: Long,
    ) {
        val expiresAt: Long get() = updatedAt + ttlSeconds * 1000L
    }

    data class Reconnect(
        val appId: String,
        val ownerId: String?,
        val url: String,
        /** `direct`, `proxy`, `offline` or `waiting`. */
        val via: String,
        val ttlSeconds: Int,
        val message: String,
    )

    /** A DNS label from the cluster name: lower-case, `[a-z0-9-]`, at most 63 chars. */
    fun label(value: String?): String {
        val slug = value.orEmpty().trim().lowercase()
            .replace(Regex("[^a-z0-9]+"), "-")
            .trim('-')
            .take(63)
            .trim('-')
        return slug.ifEmpty { "cluster" }
    }

    /** `ha.<cluster>.home.arpa`; a caller that already has a dotted name keeps one label only. */
    fun recordName(clusterName: String?, prefix: String = PREFIX): String =
        "${label(prefix)}.${label(clusterName)}$DOMAIN_SUFFIX"

    /** Tailnet name wins over a LAN address; IPv4 only, because a Host header cannot carry a zone. */
    fun answers(owner: Owner): List<String> {
        val out = LinkedHashSet<String>()
        val tailnet = owner.tailnet.trim().trimEnd('.')
        if (tailnet.isNotEmpty() && ':' !in tailnet) out.add(tailnet)
        for (address in owner.addresses) {
            val a = address.trim()
            if (a.isEmpty() || ':' in a) continue
            out.add(a)
        }
        return out.toList()
    }

    fun ttlSeconds(value: Int?): Int = HaReplicationCore.ttlSeconds(value)

    /** Builds the record for one owner. Addresses are deduplicated and ordered tailnet-first. */
    fun lease(
        clusterName: String?,
        owner: Owner,
        term: Long,
        now: Long = System.currentTimeMillis(),
        ttl: Int? = null,
        prefix: String = PREFIX,
    ): Lease = Lease(
        name = recordName(clusterName, prefix),
        ownerId = owner.id.trim(),
        term = term.coerceAtLeast(0L),
        answers = answers(owner),
        ttlSeconds = ttlSeconds(ttl),
        updatedAt = now.coerceAtLeast(0L),
    )

    fun isExpired(lease: Lease, now: Long): Boolean = now > lease.expiresAt

    /** A split brain or a clock jump must not resurrect an older owner. */
    fun isStale(lease: Lease, now: Long, currentTerm: Long): Boolean =
        isExpired(lease, now) || lease.term < currentTerm

    /**
     * Whether the published DNS record must change. Pinning the term stops a late, older answer
     * from overwriting a newer lease, and an unchanged owner with the same answers is a no-op.
     */
    fun needsUpdate(previous: Lease?, next: Lease): Boolean = when {
        previous == null -> next.answers.isNotEmpty()
        next.term < previous.term -> false
        next.ownerId != previous.ownerId -> true
        next.term > previous.term -> true
        next.answers != previous.answers -> true
        else -> next.updatedAt - previous.updatedAt >= next.ttlSeconds * 1000L / 2
    }

    /**
     * The reconnect action for [appId]. A client that still has the old address needs a short TTL
     * and one of: the owner directly, the cluster proxy on this phone, or an honest "offline".
     */
    fun reconnect(
        appId: String,
        lease: Lease?,
        selfId: String,
        now: Long = System.currentTimeMillis(),
        ttl: Int? = null,
        scheme: String = "https",
    ): Reconnect {
        val ttlSeconds = ttlSeconds(ttl)
        val owner = lease?.ownerId?.takeIf { it.isNotBlank() }
        if (lease == null || owner == null) {
            return Reconnect(appId, null, "", "waiting", ttlSeconds,
                "no owner yet: waiting for a majority")
        }
        if (isStale(lease, now, lease.term)) {
            return Reconnect(appId, owner, "", "waiting", ttlSeconds,
                "lease expired ${(now - lease.expiresAt) / 1000}s ago: waiting for the owner")
        }
        val answer = lease.answers.firstOrNull()
            ?: return Reconnect(appId, owner, "", "offline", ttlSeconds,
                "$owner owns the app but has no reachable address")
        if (owner == selfId) {
            return Reconnect(appId, owner, "$scheme://$answer/", "direct", ttlSeconds,
                "this phone owns the app")
        }
        return Reconnect(appId, owner, "/api/nodes/$owner/", "proxy", ttlSeconds,
            "$owner owns the app; this phone proxies the dashboard to it")
    }

    fun leaseToJson(lease: Lease): JSONObject = JSONObject()
        .put("name", lease.name)
        .put("owner", lease.ownerId)
        .put("term", lease.term)
        .put("ttl", lease.ttlSeconds)
        .put("updatedAt", lease.updatedAt)
        .put("expiresAt", lease.expiresAt)
        .put("answers", JSONArray().apply { lease.answers.forEach { put(it) } })

    /** Tolerant reader for a lease persisted on disk or received from a peer. */
    fun parseLease(json: JSONObject?): Lease? {
        if (json == null) return null
        val name = json.optString("name").trim()
        val owner = json.optString("owner").trim().ifBlank { json.optString("ownerId").trim() }
        if (name.isEmpty() || owner.isEmpty()) return null
        val term = json.optLong("term", 0L).coerceAtLeast(0L)
        val ttl = ttlSeconds(json.optInt("ttl", 0))
        val updated = json.optLong("updatedAt", 0L).coerceAtLeast(0L)
        val answers = ArrayList<String>()
        val array = json.optJSONArray("answers")
        if (array != null) {
            for (i in 0 until array.length()) {
                val a = array.optString(i).trim()
                if (a.isNotEmpty() && ':' !in a) answers.add(a)
            }
        }
        return Lease(name, owner, term, answers.distinct(), ttl, updated)
    }

    fun reconnectToJson(value: Reconnect): JSONObject = JSONObject()
        .put("app", value.appId)
        .put("owner", value.ownerId ?: JSONObject.NULL)
        .put("url", value.url)
        .put("via", value.via)
        .put("ttl", value.ttlSeconds)
        .put("message", value.message)
}