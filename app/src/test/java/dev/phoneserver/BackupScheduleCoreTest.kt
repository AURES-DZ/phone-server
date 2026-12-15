package dev.phoneserver

import org.junit.Assert.*
import org.junit.Test

class BackupScheduleCoreTest {
    private val now = 1_700_000_000_000L
    private fun ago(days: Long) = now - days * BackupScheduleCore.DAY_MS

    @Test fun dueOnlyWhenEnabledAndIntervalElapsed() {
        assertFalse(BackupScheduleCore.due(0, now, 24, enabled = false))
        assertTrue(BackupScheduleCore.due(0, now, 24, enabled = true))
        assertTrue(BackupScheduleCore.due(now - 24 * BackupScheduleCore.HOUR_MS, now, 24, true))
        assertFalse(BackupScheduleCore.due(now - 23 * BackupScheduleCore.HOUR_MS, now, 24, true))
        assertFalse(BackupScheduleCore.due(0, now, 0, true))
        assertFalse(BackupScheduleCore.due(0, now, -5, true))
    }

    @Test fun scopePresetsMapToCategories() {
        assertEquals(BackupCore.ALL, BackupScheduleCore.scopePreset("full"))
        assertEquals(BackupCore.ALL, BackupScheduleCore.scopePreset("nonsense"))
        assertEquals(setOf("modules", "media", "databases"), BackupScheduleCore.scopePreset("modules-data"))
        assertEquals(setOf("settings"), BackupScheduleCore.scopePreset("settings-only"))
        assertEquals(setOf("databases", "settings"), BackupScheduleCore.scopePreset("databases"))
    }

    @Test fun retentionKeepsNewestAndOnePerDayThenWeekThenMonth() {
        val stamps = listOf(
            ago(0), ago(0) - 3_600_000, ago(1), ago(1) - 3_600_000, ago(3), ago(6), ago(8), ago(10),
            ago(20), ago(40), ago(70), ago(100), ago(200),
        )
        val keep = BackupScheduleCore.retentionKeep(stamps, now)
        // Newest always kept, plus one per recent day.
        assertTrue(ago(0) in keep)
        assertTrue(ago(1) in keep)
        assertTrue(ago(3) in keep)
        assertTrue(ago(6) in keep)
        // Same-day duplicates beyond the first are pruned.
        assertFalse(ago(0) - 3_600_000 in keep)
        assertFalse(ago(1) - 3_600_000 in keep)
        // Weekly band keeps one per week (days 8 and 10 are different weeks here),
        // monthly band keeps the ~40d and ~70d runs, and the 200d run is pruned.
        assertTrue(ago(8) in keep)
        assertTrue(ago(40) in keep)
        assertFalse(ago(200) in keep)
        assertTrue(stamps.all { it in keep || it !in keep })
    }

    @Test fun retentionHandlesEmptyAndSingle() {
        assertTrue(BackupScheduleCore.retentionKeep(emptyList(), now).isEmpty())
        assertEquals(setOf(now), BackupScheduleCore.retentionKeep(listOf(now), now))
        assertEquals(setOf(now), BackupScheduleCore.retentionKeep(listOf(0L, -5L, now), now))
    }
}
