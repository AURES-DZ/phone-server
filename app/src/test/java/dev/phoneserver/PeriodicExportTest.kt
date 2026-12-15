package dev.phoneserver

import org.junit.Assert.*
import org.junit.Test

/**
 * Pure staleness gate for the periodic audit-checkpoint export triggered after a
 * scheduled backup ([Mcp.periodicExportDue]): no Android, no threads, no peers.
 * A scheduled backup exports only when no anchor is stored yet, the latest anchor
 * is at least PERIODIC_EXPORT_MAX_AGE_MS old, or the log grew by at least
 * PERIODIC_EXPORT_MIN_GROWTH entries since that anchor.
 */
class PeriodicExportTest {
    private val now = 200_000_000_000L

    @Test fun thresholdsAre20HoursAnd1000Entries() {
        assertEquals(72_000_000L, Mcp.PERIODIC_EXPORT_MAX_AGE_MS)
        assertEquals(1000, Mcp.PERIODIC_EXPORT_MIN_GROWTH)
    }

    @Test fun neverExportedIsDue() {
        assertEquals(true, Mcp.periodicExportDue(null, null, now, 0))
        assertEquals(true, Mcp.periodicExportDue(null, 5, now, 5))
        assertEquals(true, Mcp.periodicExportDue(now, null, now, 5))
    }

    @Test fun freshAnchorWithoutGrowthIsNotDue() {
        assertEquals(false, Mcp.periodicExportDue(now, 100, now, 100))
        assertEquals(false, Mcp.periodicExportDue(now - 3_600_000L, 100, now, 150))
        assertEquals(false, Mcp.periodicExportDue(now - 71_999_999L, 100, now, 100))
    }

    @Test fun anchorAtLeast20HoursOldIsDue() {
        assertEquals(true, Mcp.periodicExportDue(now - 72_000_000L, 100, now, 100))
        assertEquals(true, Mcp.periodicExportDue(now - 72_000_001L, 100, now, 100))
        assertEquals(true, Mcp.periodicExportDue(0L, 100, now, 100))
    }

    @Test fun growthOf1000EntriesIsDue() {
        assertEquals(false, Mcp.periodicExportDue(now, 100, now, 1099))
        assertEquals(true, Mcp.periodicExportDue(now, 100, now, 1100))
        assertEquals(true, Mcp.periodicExportDue(now - 3_600_000L, 0, now, 5000))
    }

    @Test fun futureAnchorIsDueOnlyOnGrowth() {
        assertEquals(false, Mcp.periodicExportDue(now + 3_600_000L, 100, now, 100))
        assertEquals(true, Mcp.periodicExportDue(now + 3_600_000L, 100, now, 1100))
    }

    @Test fun rotatedShorterLogIsNotDueOnGrowthAlone() {
        assertEquals(false, Mcp.periodicExportDue(now, 5000, now, 10))
        assertEquals(true, Mcp.periodicExportDue(now - 100_000_000L, 5000, now, 10))
    }
}
