package dev.phoneserver

/**
 * Pure scheduling rules for automatic backups (the scheduled-backup engine in the
 * Automatic service failover roadmap section): when a run is due, what it scopes to,
 * and which old runs GFS retention keeps. Android-free so the rules are unit-tested;
 * `ServerService` owns the timer and `BackupJob` owns the archive writing.
 */
object BackupScheduleCore {
    const val HOUR_MS = 3_600_000L
    const val DAY_MS = 24 * HOUR_MS
    const val WEEK_MS = 7 * DAY_MS

    /** Scope presets accepted by the settings API, mapped to BackupCore categories. */
    val PRESETS = listOf("full", "modules-data", "settings-only", "databases")

    /** Categories for a preset; unknown names fall back to the full backup. */
    fun scopePreset(name: String): Set<String> = when (name) {
        "modules-data" -> setOf("modules", "media", "databases")
        "settings-only" -> setOf("settings")
        "databases" -> setOf("databases", "settings")
        else -> BackupCore.ALL
    }

    /** True when a scheduled run should start now. Never runs while disabled or mid-interval. */
    fun due(lastRunAt: Long, now: Long, intervalHours: Int, enabled: Boolean): Boolean =
        enabled && intervalHours > 0 && (lastRunAt <= 0L || now - lastRunAt >= intervalHours * HOUR_MS)

    /**
     * GFS retention: from newest to oldest, keep the first run of each of the last
     * [keepDaily] days, then the first run of each of the next [keepWeekly] weeks, then
     * the first run of each of the next [keepMonthly] 30-day months. The newest run is
     * always kept. Returns the timestamps to KEEP; everything else is prunable.
     */
    fun retentionKeep(
        timestamps: List<Long>,
        now: Long,
        keepDaily: Int = 7,
        keepWeekly: Int = 4,
        keepMonthly: Int = 3,
    ): Set<Long> {
        val sorted = timestamps.filter { it > 0 }.sortedDescending()
        if (sorted.isEmpty()) return emptySet()
        val keep = LinkedHashSet<Long>()
        keep.add(sorted.first())
        val days = HashSet<Long>()
        val weeks = HashSet<Long>()
        val months = HashSet<Long>()
        days.add(sorted.first() / DAY_MS)
        for (ts in sorted) {
            val ageDays = (now - ts) / DAY_MS
            when {
                ageDays < keepDaily -> if (days.add(ts / DAY_MS)) keep.add(ts)
                ageDays < keepDaily + keepWeekly * 7L -> if (weeks.add(ts / WEEK_MS)) keep.add(ts)
                ageDays < keepDaily + keepWeekly * 7L + keepMonthly * 30L -> if (months.add(ts / (30 * DAY_MS))) keep.add(ts)
            }
        }
        return keep
    }
}
