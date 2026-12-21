package dev.phoneserver

import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/**
 * Decides how [Tailscale.apply] (re)configures the embedded daemon. Pure logic, unit-tested.
 *
 * The rule that prevents stranding a phone (IR-005): a blank auth key must never reset a
 * running node. With no key and a running backend we only `set` prefs (hostname/routes/tags)
 * and keep the existing login; the interactive `up --reset` flow is reserved for a genuinely
 * logged-out node, and `--reset` with a key only when a key was explicitly provided.
 *
 * Also holds the last-known-good snapshot rules, the dead-man restore plan and the node-key
 * watchdog derivations (expiry/auth warnings, duplicate node names) used by [Tailscale.status].
 */
object TailscaleCore {
    enum class Mode { UP_WITH_KEY, SET_ONLY, UP_INTERACTIVE }

    data class Plan(val mode: Mode, val args: List<String>)

    fun plan(
        hasKey: Boolean,
        running: Boolean,
        hostname: String,
        routes: String,
        tags: String,
        exitNode: Boolean,
        authKeyFile: String,
    ): Plan {
        val extras = mutableListOf<String>()
        if (routes.isNotEmpty()) extras += "--advertise-routes=$routes"
        if (tags.isNotEmpty()) extras += "--advertise-tags=$tags"
        return when {
            hasKey -> Plan(Mode.UP_WITH_KEY, mutableListOf(
                "up", "--reset", "--timeout=45s", "--accept-dns=true", "--hostname=$hostname",
                "--auth-key=file:$authKeyFile",
            ).also { if (exitNode) it += "--advertise-exit-node"; it += extras })

            running -> Plan(Mode.SET_ONLY, mutableListOf(
                "set", "--accept-dns=true", "--hostname=$hostname", "--advertise-exit-node=$exitNode",
            ).also { it += extras })

            else -> Plan(Mode.UP_INTERACTIVE, mutableListOf(
                "up", "--reset", "--timeout=5s", "--accept-dns=true", "--hostname=$hostname",
            ).also { if (exitNode) it += "--advertise-exit-node"; it += extras })
        }
    }

    /**
     * The effective Tailscale settings at one moment, as saved for a last-known-good restore.
     * Only whether an auth key is configured is kept — never the key value itself — so a
     * snapshot file is safe to keep on disk and to show in the dashboard.
     */
    data class Snapshot(
        val hostname: String,
        val routes: String,
        val tags: String,
        val serve: String,
        val exitNode: Boolean,
        val proxy: Boolean,
        val doh: Boolean,
        val enabled: Boolean,
        val hasAuthKey: Boolean,
        val takenAtMs: Long = 0,
    )

    /** Any meaningful change earns a fresh last-known-good snapshot of the prior config. */
    fun needsSnapshot(before: Snapshot, after: Snapshot): Boolean =
        before.hostname != after.hostname || before.routes != after.routes ||
            before.tags != after.tags || before.serve != after.serve ||
            before.exitNode != after.exitNode || before.proxy != after.proxy ||
            before.doh != after.doh || before.enabled != after.enabled ||
            before.hasAuthKey != after.hasAuthKey

    /**
     * Changes that can strand the phone (IR-005): turning the module off, forgetting the auth
     * key, or renaming/republishing the node. These arm the dead-man rollback ([DeadManCore]);
     * an ordinary routes/tags tweak only refreshes the last-known-good snapshot.
     */
    fun isNetworkFatal(before: Snapshot, after: Snapshot): Boolean =
        (before.enabled && !after.enabled) ||
            (before.hasAuthKey && !after.hasAuthKey) ||
            before.hostname != after.hostname ||
            before.serve != after.serve

    /**
     * How a restore of [snapshot] would re-apply it. A usable key file (written by an earlier
     * apply and not deleted when the setting was cleared) re-logs in with `--reset`; while the
     * backend is running only prefs are set; otherwise the interactive login flow starts.
     */
    fun restorePlan(
        snapshot: Snapshot,
        hasKeyFile: Boolean,
        running: Boolean,
        authKeyFile: String,
    ): Plan = plan(
        hasKey = hasKeyFile, running = running,
        hostname = snapshot.hostname, routes = snapshot.routes,
        tags = snapshot.tags, exitNode = snapshot.exitNode,
        authKeyFile = authKeyFile,
    )

    /** Re-establishment decision for the post-update/startup watchdog (REQ-20261221-002). */
    enum class Reconcile { NONE, APPLY }

    const val REAPPLY_INTERVAL_MS = 120_000L

    /**
     * When to re-apply tailscale settings after an update/reboot: the backend must be Running
     * and a local 100.x interface must exist, otherwise retry at most once per interval.
     */
    fun reconcileAction(backendState: String, hasInterface: Boolean, sinceLastApplyMs: Long): Reconcile =
        if (backendState == "Running" && hasInterface) Reconcile.NONE
        else if (sinceLastApplyMs >= REAPPLY_INTERVAL_MS) Reconcile.APPLY else Reconcile.NONE

    // --- node-key watchdog (status JSON derivations) -------------------------------------

    data class Watchdog(
        val keyExpiryDays: Long?,
        val keyWarning: String?,
        val authWarning: String?,
        val duplicateNodes: List<String>,
    ) {
        /** Every warning in one list, for status UIs that just show what needs attention. */
        val warnings: List<String> get() = listOfNotNull(keyWarning, authWarning) +
            duplicateNodes.map { "Duplicate tailnet node '$it': a stale phone-server node may still exist — delete it in the Tailscale admin console" }
    }

    /** Full derivation from the fields [Tailscale.status] already reads out of the LocalAPI. */
    fun watchdog(
        keyExpiryIso: String?,
        nowMs: Long,
        backendState: String,
        authUrl: String,
        health: List<String>,
        selfName: String,
        peerNames: List<String>,
    ): Watchdog {
        val days = keyExpiryDays(keyExpiryIso, nowMs)
        return Watchdog(
            keyExpiryDays = days,
            keyWarning = keyWarning(days),
            authWarning = authWarning(backendState, authUrl, health),
            duplicateNodes = duplicateNodes(selfName, peerNames),
        )
    }

    /**
     * Whole days until the node's key expires, from its RFC 3339 expiry in the status JSON
     * (Go marshals `time.Time` that way). Negative once expired; null when unknown/unparsable.
     */
    fun keyExpiryDays(keyExpiryIso: String?, nowMs: Long): Long? {
        val expiry = parseRfc3339(keyExpiryIso) ?: return null
        return Math.floorDiv(expiry - nowMs, DAY_MS)
    }

    private const val DAY_MS = 86_400_000L

    fun keyWarning(days: Long?): String? = when {
        days == null -> null
        days < 0 -> "Tailscale node key expired ${-days} day(s) ago; sign in again in the Tailscale card"
        days < 7 -> "Tailscale node key expires in $days day(s); re-authenticate soon or this phone drops off the tailnet"
        else -> null
    }

    fun authWarning(backendState: String, authUrl: String, health: List<String>): String? {
        val stateWarning = when (backendState) {
            "NeedsLogin" -> if (authUrl.isNotEmpty())
                "Tailscale is waiting for sign-in; open the sign-in link in the Tailscale card"
            else "Tailscale needs sign-in; open the Tailscale card to log in again"
            "NeedsMachineAuth" -> "Tailscale needs this machine approved in the admin console"
            "Stopped", "" -> "Tailscale daemon is stopped"
            else -> null
        }
        if (stateWarning != null) return stateWarning
        // Health entries are plain strings from the LocalAPI; only auth-shaped ones are warnings here.
        return health.firstOrNull { h ->
            val s = h.lowercase()
            "auth" in s || "key" in s || "login" in s || "expired" in s
        }?.trim()?.take(200)?.takeIf { it.isNotEmpty() }
    }

    /**
     * Peer names that look like this node again — the same name with a `-2`/`-3` suffix is how
     * the tailnet renames a re-registered phone (phone-server-s vs phone-server-s-2).
     */
    fun duplicateNodes(selfName: String, peerNames: List<String>): List<String> {
        fun short(name: String) = name.trim().trimEnd('.').substringBefore('.')
        fun base(name: String) = short(name).lowercase().replace(Regex("-\\d+$"), "")
        val selfBase = base(selfName)
        if (selfBase.isEmpty()) return emptyList()
        val selfShort = short(selfName)
        return peerNames.map(::short).filter { it.isNotEmpty() && base(it) == selfBase && !it.equals(selfShort, ignoreCase = true) }
            .distinct()
    }

    private fun parseRfc3339(value: String?): Long? {
        val text = value?.trim().orEmpty()
        if (text.isEmpty()) return null
        // Normalize fractional seconds to exactly three digits for SimpleDateFormat.
        val normalized = text.replace(Regex("^(.*T\\d{2}:\\d{2}:\\d{2})\\.(\\d+)(.*)$")) { m ->
            "${m.groupValues[1]}.${m.groupValues[2].take(3).padEnd(3, '0')}${m.groupValues[3]}"
        }
        val utc = TimeZone.getTimeZone("UTC")
        val attempts = listOf(
            "yyyy-MM-dd'T'HH:mm:ss.SSSXXX" to null,
            "yyyy-MM-dd'T'HH:mm:ssXXX" to null,
            "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'" to utc,
            "yyyy-MM-dd'T'HH:mm:ss'Z'" to utc,
        )
        for ((pattern, zone) in attempts) {
            try {
                val format = SimpleDateFormat(pattern, Locale.US).apply {
                    isLenient = false
                    if (zone != null) timeZone = zone
                }
                return format.parse(normalized)?.time
            } catch (_: Exception) {
                // Try the next shape.
            }
        }
        return null
    }
}
