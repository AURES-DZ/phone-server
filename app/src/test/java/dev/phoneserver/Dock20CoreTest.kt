package dev.phoneserver

import dev.phoneserver.Dock20Core.MODE_CLOCK
import dev.phoneserver.Dock20Core.MODE_DASHBOARD
import dev.phoneserver.Dock20Core.MODE_MEDIA
import dev.phoneserver.Dock20Core.MODE_PHOTO
import dev.phoneserver.Dock20Core.TILE_BATTERY
import dev.phoneserver.Dock20Core.TILE_CAMERAS
import dev.phoneserver.Dock20Core.TILE_CLOCK
import dev.phoneserver.Dock20Core.TILE_NOW_PLAYING
import dev.phoneserver.Dock20Core.TILE_SYSTEM
import dev.phoneserver.Dock20Core.TILE_UPDATES
import dev.phoneserver.Dock20Core.TILE_WEATHER
import dev.phoneserver.Dock20Core.Tile
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** Pure JVM tests for the Dock 2.0 tile board: modes, layouts, tile library, reorder, dim, RTL, JSON. */
class Dock20CoreTest {

    // ---- Modes and layouts -----------------------------------------------------------------

    @Test fun modesFallBackToClock() {
        assertEquals(MODE_CLOCK, Dock20Core.parseMode(null))
        assertEquals(MODE_CLOCK, Dock20Core.parseMode("bogus"))
        for (mode in Dock20Core.MODES) assertEquals(mode, Dock20Core.parseMode(mode))
        assertEquals(listOf(MODE_CLOCK, MODE_DASHBOARD, MODE_MEDIA, MODE_PHOTO), Dock20Core.MODES)
    }

    @Test fun layoutsHaveSquareGrids() {
        assertEquals(1, Dock20Core.columns(Dock20Core.LAYOUT_1x1))
        assertEquals(2, Dock20Core.columns(Dock20Core.LAYOUT_2x2))
        assertEquals(3, Dock20Core.columns(Dock20Core.LAYOUT_3x3))
        assertEquals(9, Dock20Core.cellCount(Dock20Core.LAYOUT_3x3))
        assertEquals(Dock20Core.LAYOUT_2x2, Dock20Core.parseLayout("nope"))
        assertEquals(Dock20Core.LAYOUT_2x2, Dock20Core.parseLayout(null))
        assertEquals(2, Dock20Core.rows(Dock20Core.LAYOUT_2x2))
    }

    // ---- Tile library ----------------------------------------------------------------------

    @Test fun catalogueIsCompleteLocalAndUnique() {
        val ids = Dock20Core.CATALOGUE.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        for (required in listOf(TILE_WEATHER, TILE_SYSTEM, TILE_UPDATES, TILE_CLOCK, TILE_CAMERAS, TILE_NOW_PLAYING)) {
            assertNotNull("missing $required", Dock20Core.spec(required))
        }
        // Every library tile reads local state only: the dock never goes online.
        for (spec in Dock20Core.CATALOGUE) {
            assertTrue("${spec.id} is not local", spec.local)
            assertTrue("${spec.id} supports no layout", spec.layouts.isNotEmpty())
            assertTrue("${spec.id} has an unknown layout", spec.layouts.all { it in Dock20Core.LAYOUTS })
        }
        assertNotNull(Dock20Core.spec(TILE_CAMERAS))
    }

    @Test fun layoutSupportMatchesTheLibrary() {
        assertTrue(Dock20Core.supports(TILE_CAMERAS, Dock20Core.LAYOUT_2x2))
        assertFalse(Dock20Core.supports(TILE_CAMERAS, Dock20Core.LAYOUT_1x1))
        assertTrue(Dock20Core.supports(TILE_CLOCK, Dock20Core.LAYOUT_1x1))
        assertFalse(Dock20Core.supports("ghost", Dock20Core.LAYOUT_1x1))
        assertFalse(Dock20Core.isKnownTile("ghost"))
    }

    // ---- Normalisation ---------------------------------------------------------------------

    @Test fun normalizeClampsDropsAndFixesIds() {
        val raw = Dock20Core.DockLayout(
            mode = "bogus",
            gridSize = "bogus",
            tiles = listOf(
                Tile("a", TILE_WEATHER, 5, -2, 9, 9),
                Tile("a", TILE_BATTERY, 0, 0), // duplicate id
                Tile("b", "unknown", 0, 0), // unknown type
                Tile("", TILE_CLOCK, 0, 0, 0, 0), // blank id, zero size
            ),
        )
        val n = Dock20Core.normalize(raw)
        assertEquals(MODE_CLOCK, n.mode)
        assertEquals(Dock20Core.LAYOUT_2x2, n.gridSize)
        assertEquals(listOf("a", "clock2"), n.tiles.map { it.id })
        val a = n.tiles.first()
        assertEquals(2, a.w)
        assertEquals(2, a.h)
        assertEquals(0, a.x)
        assertEquals(0, a.y)
        val clock = n.tiles[1]
        assertEquals(1, clock.w)
        assertEquals(1, clock.h)
    }

    @Test fun placementKeepsOnlyKnownEnabledTiles() {
        val layout = Dock20Core.DockLayout(
            tiles = listOf(
                Tile("a", TILE_WEATHER),
                Tile("b", TILE_BATTERY, enabled = false),
                Tile("c", "unknown"),
            ),
        )
        assertEquals(listOf("a"), Dock20Core.placement(layout).map { it.id })
    }

    @Test fun hitTestingPrefersTheTopTile() {
        val tiles = listOf(Tile("a", TILE_CLOCK, 0, 0, 2, 2), Tile("b", TILE_BATTERY, 0, 0))
        assertTrue(Dock20Core.covers(tiles[0], 1, 1))
        assertFalse(Dock20Core.covers(tiles[1], 1, 1))
        assertEquals("b", Dock20Core.tileAt(tiles, 0, 0)?.id)
        assertNull(Dock20Core.tileAt(tiles, 5, 5))
    }

    // ---- Drag reorder ----------------------------------------------------------------------

    @Test fun dropSwapsTheOccupant() {
        val tiles = listOf(Tile("a", TILE_WEATHER, 0, 0), Tile("b", TILE_BATTERY, 1, 0))
        val moved = Dock20Core.drop(tiles, "b", 0, 0, Dock20Core.LAYOUT_2x2)
        assertEquals(0, moved.first { it.id == "b" }.x)
        assertEquals(0, moved.first { it.id == "b" }.y)
        assertEquals(1, moved.first { it.id == "a" }.x)
        assertEquals(0, moved.first { it.id == "a" }.y)
        // An unknown id is a no-op, and targets are clamped inside the grid.
        assertEquals(tiles, Dock20Core.drop(tiles, "ghost", 0, 0, Dock20Core.LAYOUT_2x2))
        val clamped = Dock20Core.drop(tiles, "a", 9, 9, Dock20Core.LAYOUT_2x2)
        assertEquals(1, clamped.first { it.id == "a" }.x)
        assertEquals(1, clamped.first { it.id == "a" }.y)
    }

    @Test fun reorderMovesOnePlaceAtATime() {
        val items = listOf("a", "b", "c", "d")
        assertEquals(listOf("b", "c", "a", "d"), Dock20Core.reorder(items, 0, 2))
        assertEquals(listOf("d", "a", "b", "c"), Dock20Core.reorder(items, 3, 0))
        assertEquals(items, Dock20Core.reorder(items, 9, 0))
        assertEquals(items, Dock20Core.reorder(items, 1, 1))
        assertEquals(listOf("b", "a", "c", "d"), Dock20Core.moveBy(items, 0, 1))
        assertEquals(items, Dock20Core.moveBy(items, 0, -1))
        assertEquals(items, Dock20Core.moveBy(items, 5, 1))
        assertEquals(emptyList<String>(), Dock20Core.reorder(emptyList(), 0, 0))
    }

    @Test fun gridIndexMathIsConsistent() {
        for (cols in 1..3) for (r in 0 until cols) for (c in 0 until cols) {
            assertEquals(c to r, Dock20Core.cellOf(Dock20Core.indexOf(c, r, cols), cols))
        }
        assertEquals(0 to 0, Dock20Core.cellOf(0, 2))
        assertEquals(1 to 1, Dock20Core.cellOf(3, 2))
    }

    @Test fun sequentialPlacementNeverOverlaps() {
        val placed = Dock20Core.placeSequentially(
            listOf(Tile("a", TILE_CLOCK), Tile("b", TILE_BATTERY), Tile("c", TILE_SYSTEM)),
            Dock20Core.LAYOUT_2x2,
        )
        assertEquals(3, placed.size)
        val cells = placed.flatMap { t -> (t.y until t.y + t.h).flatMap { r -> (t.x until t.x + t.w).map { c -> c to r } } }
        assertEquals(cells.size, cells.toSet().size)
        // A tile that cannot fit falls back to a single cell; a full board drops the overflow.
        val oversized = Dock20Core.placeSequentially(
            listOf(Tile("big", TILE_CLOCK, w = 2, h = 2), Tile("extra", TILE_BATTERY)),
            Dock20Core.LAYOUT_2x2,
        )
        assertEquals(1, oversized.size)
        assertEquals(2, oversized.first().w)
    }

    // ---- Burn-in ---------------------------------------------------------------------------

    @Test fun burnInWalkStaysSmallAndVisitsEveryCell() {
        val amp = 10
        val seen = HashSet<Pair<Int, Int>>()
        for (m in 0L until Dock20Core.SHIFT_PERIOD * 2L) {
            val (x, y) = Dock20Core.burnInOffset(m, amp)
            assertTrue(abs(x) <= amp && abs(y) <= amp)
            val (nx, ny) = Dock20Core.burnInOffset(m + 1, amp)
            assertTrue("minute $m jumps", abs(nx - x) + abs(ny - y) <= amp / 2 + 1)
            seen += x to y
        }
        assertEquals(25, seen.size)
        assertEquals(Dock20Core.burnInOffset(3, amp), Dock20Core.burnInOffset(3L + Dock20Core.SHIFT_PERIOD, amp))
        assertEquals(Dock20Core.burnInOffset(-1, amp), Dock20Core.burnInOffset(Dock20Core.SHIFT_PERIOD - 1L, amp))
        assertEquals(0 to 0, Dock20Core.burnInOffset(5, 0))
    }

    // ---- Dim schedule ----------------------------------------------------------------------

    @Test fun clockTextRoundTrips() {
        assertEquals(22 * 60, Dock20Core.parseClock("22:00"))
        assertEquals(7 * 60 + 5, Dock20Core.parseClock("7:05"))
        assertNull(Dock20Core.parseClock(null))
        assertNull(Dock20Core.parseClock("nope"))
        assertNull(Dock20Core.parseClock("24:00"))
        assertNull(Dock20Core.parseClock("12:60"))
        assertEquals("22:00", Dock20Core.formatClock(22 * 60))
        assertEquals("07:05", Dock20Core.formatClock(7 * 60 + 5))
        assertEquals("00:00", Dock20Core.formatClock(1440))
        assertEquals("23:00", Dock20Core.formatClock(-60))
    }

    @Test fun dimWindowCrossesMidnightAndHonoursCharging() {
        val schedule = Dock20Core.DimSchedule(enabled = true, startMinute = 22 * 60, endMinute = 7 * 60, onlyWhenCharging = true)
        assertTrue(Dock20Core.dimActive(schedule, 23 * 60, charging = true))
        assertTrue(Dock20Core.dimActive(schedule, 3 * 60, charging = true))
        assertFalse(Dock20Core.dimActive(schedule, 23 * 60, charging = false))
        assertFalse(Dock20Core.dimActive(schedule, 12 * 60, charging = true))
        assertFalse(Dock20Core.dimActive(schedule.copy(enabled = false), 23 * 60, charging = true))
        assertFalse(Dock20Core.dimActive(null, 23 * 60, charging = true))
        val anyCharge = schedule.copy(onlyWhenCharging = false)
        assertTrue(Dock20Core.dimActive(anyCharge, 23 * 60, charging = false))
        assertTrue(Dock20Core.inWindow(12 * 60, 12 * 60, 14 * 60))
        assertFalse(Dock20Core.inWindow(14 * 60, 12 * 60, 14 * 60))
        assertFalse(Dock20Core.inWindow(60, 600, 600))
        assertEquals(0.2f, Dock20Core.dimBrightness(schedule), 0.0001f)
        assertEquals(1f, Dock20Core.dimBrightness(null), 0.0001f)
        assertEquals(1f, Dock20Core.dimBrightness(schedule.copy(level = 500)), 0.0001f)
    }

    // ---- RTL -------------------------------------------------------------------------------

    @Test fun rtlMirrorsColumnsAndOrder() {
        val tile = Tile("a", TILE_WEATHER, 0, 0)
        assertEquals(1, Dock20Core.displayX(tile, Dock20Core.LAYOUT_2x2, rtl = true))
        assertEquals(0, Dock20Core.displayX(tile, Dock20Core.LAYOUT_2x2, rtl = false))
        val wide = Tile("w", TILE_CLOCK, 1, 0, 2, 1)
        assertEquals(0, Dock20Core.displayX(wide, Dock20Core.LAYOUT_3x3, rtl = true))
        val mirrored = Dock20Core.applyRtl(listOf(tile), Dock20Core.LAYOUT_2x2, rtl = true)
        assertEquals(1, mirrored.first().x)
        assertEquals(listOf(tile), Dock20Core.applyRtl(listOf(tile), Dock20Core.LAYOUT_2x2, rtl = false))
        assertEquals(listOf(3, 2, 1), Dock20Core.rtlOrder(listOf(1, 2, 3), rtl = true))
        assertEquals(listOf(1, 2, 3), Dock20Core.rtlOrder(listOf(1, 2, 3), rtl = false))
        assertTrue(Dock20Core.isRtl(null, localeIsRtl = true))
        assertFalse(Dock20Core.isRtl(false, localeIsRtl = true))
        assertTrue(Dock20Core.isRtl(true, localeIsRtl = false))
    }

    // ---- Wake ------------------------------------------------------------------------------

    @Test fun wakePrefersTheEnabledAvailableSensor() {
        val layout = Dock20Core.defaultLayout().copy(faceWake = true, proximityWake = true)
        assertEquals(Dock20Core.WakeSource.FACE, Dock20Core.wakeSource(layout, hasFace = true, hasProximity = true))
        assertEquals(Dock20Core.WakeSource.PROXIMITY, Dock20Core.wakeSource(layout, hasFace = false, hasProximity = true))
        assertNull(Dock20Core.wakeSource(layout, hasFace = false, hasProximity = false))
        assertNull(Dock20Core.wakeSource(Dock20Core.defaultLayout(), hasFace = true, hasProximity = true))
    }

    // ---- Offline invariant -----------------------------------------------------------------

    @Test fun dockNeverReadsTheNetwork() {
        for (mode in Dock20Core.MODES) {
            val layout = Dock20Core.defaultLayout(mode)
            assertTrue("$mode is not network free", Dock20Core.isNetworkFree(layout))
            assertTrue(Dock20Core.remoteTiles(layout).isEmpty())
            assertTrue(Dock20Core.networkRefs(layout).isEmpty())
        }
        assertTrue(Dock20Core.STAYS_OFFLINE)
        // A tile configured with a url would be caught and rejected, not silently fetched.
        val tainted = Dock20Core.DockLayout(
            tiles = listOf(Tile("w", TILE_WEATHER, config = mapOf("endpoint" to "https://api.example.com/v1"))),
        )
        assertFalse(Dock20Core.isNetworkFree(tainted))
        assertEquals(listOf("https://api.example.com/v1"), Dock20Core.networkRefs(tainted))
    }

    // ---- JSON round trips ------------------------------------------------------------------

    @Test fun layoutsRoundTripThroughJson() {
        val layout = Dock20Core.defaultLayout(MODE_DASHBOARD).copy(
            burnInShift = false,
            dimSchedule = Dock20Core.DimSchedule(enabled = true, startMinute = 21 * 60, endMinute = 6 * 60, level = 35, onlyWhenCharging = false),
            faceWake = true,
            proximityWake = true,
            rtl = true,
        )
        val back = Dock20Core.layoutFromJson(Dock20Core.layoutToJson(layout))
        assertEquals(layout, back)
        assertEquals(layout, Dock20Core.fromJson(Dock20Core.toJson(layout)))
        // null rtl survives as "follow the phone".
        val noRtl = layout.copy(rtl = null)
        assertNull(Dock20Core.layoutFromJson(Dock20Core.layoutToJson(noRtl)).rtl)
    }

    @Test fun malformedSavedBoardsFallBackToClock() {
        assertEquals(Dock20Core.defaultLayout(MODE_CLOCK), Dock20Core.fromJson(null))
        assertEquals(Dock20Core.defaultLayout(MODE_CLOCK), Dock20Core.fromJson(""))
        assertEquals(Dock20Core.defaultLayout(MODE_CLOCK), Dock20Core.fromJson("{not json"))
        val odd = Dock20Core.fromJson("""{"mode":"ghost","gridSize":"ghost","tiles":[{"id":"a","type":"ghost"}]}""")
        assertEquals(MODE_CLOCK, odd.mode)
        assertEquals(Dock20Core.LAYOUT_2x2, odd.gridSize)
        assertTrue(odd.tiles.isEmpty())
    }

    @Test fun everyDefaultBoardNormalisesToItself() {
        for (mode in Dock20Core.MODES) {
            val layout = Dock20Core.defaultLayout(mode)
            assertEquals(layout, Dock20Core.normalize(layout))
            assertEquals(mode, layout.mode)
            assertTrue(layout.tiles.isNotEmpty())
            assertTrue(layout.tiles.size <= Dock20Core.cellCount(layout.gridSize))
        }
    }

    @Test fun configValuesKeepTheirTypesAcrossJson() {
        val tile = Tile("q", Dock20Core.TILE_QUICK_ACTIONS, config = mapOf(
            "columns" to 2,
            "autoCheck" to true,
            "actions" to listOf("reboot", "screenshot"),
        ))
        val back = Dock20Core.tileFromJson(JSONObject(Dock20Core.tileToJson(tile).toString()))
        assertEquals(tile, back)
    }
}
