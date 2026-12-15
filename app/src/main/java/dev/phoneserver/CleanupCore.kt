package dev.phoneserver

/**
 * Pure rules for the smart cleanup tool: what is safe to reclaim, how items are grouped, and how a
 * plan is applied. Android-free so the safety rules are unit-tested.
 *
 * Hard rule: only Phone Server's own caches, rotated logs, temp leftovers and dead daemons are ever
 * listed. User data (projects, the phone storage, module library folders, module data) never
 * appears in a plan, so applying a plan cannot delete anything the user owns.
 */
object CleanupCore {
    /** Category ids, in display order. */
    val CATEGORIES = listOf("processes", "logs", "temp", "alpineTmp")

    /** One reclaimable thing: a file (deleted on apply) or a daemon (restarted on apply). */
    data class Item(
        val id: String,
        val category: String,
        val label: String,
        val path: String,
        val size: Long,
        val kind: String, // "file" or "daemon"
    )

    /** A stable id for a planned item, so apply can match exactly what was scanned. */
    fun itemId(category: String, path: String): String =
        category + ":" + Integer.toHexString(path.hashCode())

    /** Total bytes a plan would reclaim (files only; daemons reclaim memory, not disk). */
    fun reclaimable(items: List<Item>): Long = items.filter { it.kind == "file" }.sumOf { it.size }

    /**
     * Whether a cache/temp file may be planned. Only own leftovers, and only when old enough that
     * nothing can still be writing them (an update or backup in progress keeps its file).
     */
    fun isTempLeftover(name: String, ageMs: Long, minAgeMs: Long): Boolean {
        if (ageMs < minAgeMs) return false
        return name.endsWith(".transfer")
            || name.startsWith("import") || name.startsWith("restore")
            || name == "phone-server-backup.psbackup"
            || name == "update.apk" || name == "update.version"
    }

    /** Rotated daemon logs (`*.log.1`) are always safe: the live `.log` is never touched. */
    fun isRotatedLog(name: String): Boolean = name.endsWith(".log.1")

    /** The big uncapped logs may be planned only when they grew past [capBytes] and are old enough. */
    fun isOversizedLog(name: String, size: Long, ageMs: Long, capBytes: Long, minAgeMs: Long): Boolean =
        (name == "caddy-access.log" || name == "ssh-sessions.jsonl") && size > capBytes && ageMs >= minAgeMs

    /**
     * Files in Alpine's /tmp older than [minAgeMs]; proot leaves them there when a run is killed.
     */
    fun isAlpineTmpLeftover(ageMs: Long, minAgeMs: Long): Boolean = ageMs >= minAgeMs

    /**
     * Daemon states that mean "leftover/crashed": the repair is a restart, not a delete.
     * Accepts the Supervisor wire strings ("backoff"/"degraded"/"failed") as well as the
     * enum names, so a hibernating ("sleeping") or user-stopped daemon is never listed.
     */
    fun isDeadDaemon(state: String): Boolean =
        state.uppercase() in setOf("BACKOFF", "DEGRADED", "FAILED")

    /**
     * The ids apply may act on: the intersection of the requested ids and the fresh scan, so a
     * file that appeared after the scan (or changed) is never touched, and unknown ids are ignored.
     */
    fun applicable(requested: List<String>, scanned: List<Item>): List<Item> {
        val byId = scanned.associateBy { it.id }
        return requested.mapNotNull { byId[it] }
    }
}
