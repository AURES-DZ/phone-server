package dev.phoneserver

import java.util.Locale
import kotlin.math.roundToInt
import org.json.JSONArray
import org.json.JSONObject

/**
 * Dock 2.0's logic, kept away from Android so it can be unit-tested: the mode catalogue, the tile
 * library, layout normalisation, drag-reorder maths, the burn-in walk, the dim-schedule window,
 * right-to-left mirroring and the "the dock stays offline" invariant.
 *
 * Nothing here touches `android.*` and nothing performs I/O: the dock only ever reads local state.
 */
object Dock20Core {

    // ---- Modes -----------------------------------------------------------------------------

    const val MODE_CLOCK = "clock"
    const val MODE_DASHBOARD = "dashboard"
    const val MODE_MEDIA = "media"
    const val MODE_PHOTO = "photo"

    /** Clock, Dashboard, Media, Photo — in the order the picker shows them. */
    val MODES = listOf(MODE_CLOCK, MODE_DASHBOARD, MODE_MEDIA, MODE_PHOTO)

    fun parseMode(saved: String?): String = if (saved != null && saved in MODES) saved else MODE_CLOCK

    // ---- Layout sizes ----------------------------------------------------------------------

    const val LAYOUT_1x1 = "1x1"
    const val LAYOUT_2x2 = "2x2"
    const val LAYOUT_3x3 = "3x3"

    val LAYOUTS = listOf(LAYOUT_1x1, LAYOUT_2x2, LAYOUT_3x3)

    fun parseLayout(saved: String?): String = if (saved != null && saved in LAYOUTS) saved else LAYOUT_2x2

    /** Columns for a layout id; the boards are square. */
    fun columns(size: String): Int = when (parseLayout(size)) {
        LAYOUT_1x1 -> 1
        LAYOUT_3x3 -> 3
        else -> 2
    }

    fun rows(size: String): Int = columns(size)

    fun cellCount(size: String): Int = columns(size) * rows(size)

    // ---- Tile library ----------------------------------------------------------------------

    const val TILE_CLOCK = "clock"
    const val TILE_WEATHER = "weather"
    const val TILE_SYSTEM = "system"
    const val TILE_UPDATES = "updates"
    const val TILE_HA = "ha"
    const val TILE_CAMERAS = "cameras"
    const val TILE_NOW_PLAYING = "now_playing"
    const val TILE_QUICK_ACTIONS = "quick_actions"
    const val TILE_CUSTOM = "custom"
    const val TILE_BATTERY = "battery"
    const val TILE_NETWORK = "network"
    const val TILE_STORAGE = "storage"

    /**
     * One entry of the tile library. [local] is false only for a tile that would have to reach the
     * network; the whole catalogue is local, because the dock reads local state and nothing else.
     * [layouts] lists the boards the tile can live in; [config] names the options the editor offers.
     */
    data class TileSpec(
        val id: String,
        val local: Boolean,
        val layouts: List<String>,
        val config: List<String>,
    )

    /** Weather, CPU/RAM/storage, updates, HA owner, cameras, now playing and quick actions. */
    val CATALOGUE: List<TileSpec> = listOf(
        TileSpec(TILE_CLOCK, true, listOf(LAYOUT_1x1, LAYOUT_2x2, LAYOUT_3x3), listOf("format", "showSeconds")),
        TileSpec(TILE_WEATHER, true, listOf(LAYOUT_1x1, LAYOUT_2x2, LAYOUT_3x3), listOf("location", "units", "cached")),
        TileSpec(TILE_SYSTEM, true, listOf(LAYOUT_1x1, LAYOUT_2x2, LAYOUT_3x3), listOf("showCpu", "showRam", "showTemp", "showUptime")),
        TileSpec(TILE_UPDATES, true, listOf(LAYOUT_1x1, LAYOUT_2x2, LAYOUT_3x3), listOf("showModules", "showSystem")),
        TileSpec(TILE_HA, true, listOf(LAYOUT_1x1, LAYOUT_2x2, LAYOUT_3x3), listOf("showLeader", "showMembers")),
        TileSpec(TILE_CAMERAS, true, listOf(LAYOUT_2x2, LAYOUT_3x3), listOf("cameraIds", "refreshInterval", "layout")),
        TileSpec(TILE_NOW_PLAYING, true, listOf(LAYOUT_1x1, LAYOUT_2x2, LAYOUT_3x3), listOf("source", "showArtwork", "showControls")),
        TileSpec(TILE_QUICK_ACTIONS, true, listOf(LAYOUT_1x1, LAYOUT_2x2, LAYOUT_3x3), listOf("actions", "columns")),
        TileSpec(TILE_BATTERY, true, listOf(LAYOUT_1x1, LAYOUT_2x2), listOf("showPercent", "showTemp")),
        TileSpec(TILE_NETWORK, true, listOf(LAYOUT_1x1, LAYOUT_2x2), listOf("showLocalIp")),
        TileSpec(TILE_STORAGE, true, listOf(LAYOUT_1x1, LAYOUT_2x2), listOf("showInternal", "showSd")),
        TileSpec(TILE_CUSTOM, true, listOf(LAYOUT_2x2, LAYOUT_3x3), listOf("type", "source")),
    )

    /** The order the editor appends tiles in when the board is empty. */
    val LIBRARY_ORDER: List<String> = CATALOGUE.map { it.id }

    fun spec(id: String): TileSpec? = CATALOGUE.firstOrNull { it.id == id }

    fun isKnownTile(id: String): Boolean = spec(id) != null

    fun supports(id: String, size: String): Boolean = spec(id)?.layouts?.contains(parseLayout(size)) ?: false

    // ---- Model -----------------------------------------------------------------------------

    /** A placed tile: [id] is unique on the board, [type] selects the renderer and the library. */
    data class Tile(
        val id: String,
        val type: String,
        val x: Int = 0,
        val y: Int = 0,
        val w: Int = 1,
        val h: Int = 1,
        val enabled: Boolean = true,
        val config: Map<String, Any?> = emptyMap(),
    ) {
        fun toJson(): JSONObject = tileToJson(this)
    }

    /** Dim hours read the same way as the classic dock's night window. */
    data class DimSchedule(
        val enabled: Boolean = false,
        val startMinute: Int = 22 * 60,
        val endMinute: Int = 7 * 60,
        val level: Int = 20,
        val onlyWhenCharging: Boolean = true,
    ) {
        fun toJson(): JSONObject = dimToJson(this)
    }

    /** The whole board: mode, grid, ordered tiles, burn-in, dim, wake flags and the RTL setting. */
    data class DockLayout(
        val mode: String = MODE_CLOCK,
        val gridSize: String = LAYOUT_2x2,
        val tiles: List<Tile> = emptyList(),
        val burnInShift: Boolean = true,
        val dimSchedule: DimSchedule? = null,
        val faceWake: Boolean = false,
        val proximityWake: Boolean = false,
        /** null = follow the phone's layout direction. */
        val rtl: Boolean? = null,
    ) {
        fun toJson(): JSONObject = layoutToJson(this)
    }

    /** Every catalogue id is local; this is the constant behind "no network calls from the dock". */
    const val STAYS_OFFLINE = true

    // ---- Normalisation ---------------------------------------------------------------------

    /** Clamps [layout] to its grid, drops unknown/duplicate tiles and fixes the mode and size ids. */
    fun normalize(layout: DockLayout): DockLayout {
        val size = parseLayout(layout.gridSize)
        val cols = columns(size)
        val rows = rows(size)
        val seen = HashSet<String>()
        val out = ArrayList<Tile>(layout.tiles.size)
        for (t in layout.tiles) {
            if (!isKnownTile(t.type)) continue
            val id = t.id.ifBlank { "${t.type}${out.size + 1}" }
            if (!seen.add(id)) continue
            val w = t.w.coerceIn(1, cols)
            val h = t.h.coerceIn(1, rows)
            out += t.copy(id = id, x = t.x.coerceIn(0, cols - w), y = t.y.coerceIn(0, rows - h), w = w, h = h)
        }
        return layout.copy(mode = parseMode(layout.mode), gridSize = size, tiles = out)
    }

    /** The tiles the board actually draws, in order: unknown tiles and switched-off tiles are gone. */
    fun placement(layout: DockLayout): List<Tile> = normalize(layout).tiles.filter { it.enabled }

    fun covers(t: Tile, x: Int, y: Int): Boolean = x >= t.x && x < t.x + t.w && y >= t.y && y < t.y + t.h

    /** The tile occupying cell ([x], [y]), if any. Later tiles win, as they draw on top. */
    fun tileAt(tiles: List<Tile>, x: Int, y: Int): Tile? = tiles.lastOrNull { covers(it, x, y) }

    // ---- Drag reorder ----------------------------------------------------------------------

    /** Moves [id] to cell ([x], [y]); a tile already there takes the dragged tile's old cell. */
    fun drop(tiles: List<Tile>, id: String, x: Int, y: Int, size: String): List<Tile> {
        val cols = columns(size)
        val rows = rows(size)
        val from = tiles.indexOfFirst { it.id == id }
        if (from < 0) return tiles
        val moved = tiles[from]
        val mw = moved.w.coerceIn(1, cols)
        val mh = moved.h.coerceIn(1, rows)
        val cx = x.coerceIn(0, cols - mw)
        val cy = y.coerceIn(0, rows - mh)
        val occupant = tiles.indexOfFirst { it.id != id && covers(it, cx, cy) }
        val out = tiles.toMutableList()
        out[from] = moved.copy(x = cx, y = cy)
        if (occupant >= 0) {
            val other = tiles[occupant]
            val ow = other.w.coerceIn(1, cols)
            val oh = other.h.coerceIn(1, rows)
            out[occupant] = other.copy(x = moved.x.coerceIn(0, cols - ow), y = moved.y.coerceIn(0, rows - oh))
        }
        return out
    }

    /** Relocates index [from] to [to], clamped; the remaining items keep their order. */
    fun reorder(items: List<String>, from: Int, to: Int): List<String> = reorderList(items, from, to)

    fun <T> reorderList(items: List<T>, from: Int, to: Int): List<T> {
        if (from !in items.indices || items.isEmpty()) return items
        val dest = to.coerceIn(0, items.lastIndex)
        if (dest == from) return items
        val m = items.toMutableList()
        m.add(dest, m.removeAt(from))
        return m
    }

    /** Moves item [index] by [delta] places; an out-of-range move changes nothing. */
    fun <T> moveBy(items: List<T>, index: Int, delta: Int): List<T> {
        if (index !in items.indices) return items
        val dest = index + delta
        if (dest !in items.indices) return items
        return reorderList(items, index, dest)
    }

    /** Row-major cell index. */
    fun indexOf(col: Int, row: Int, cols: Int): Int = row * cols + col

    /** Row-major cell coordinate for [index]; the remainder past the last row wraps. */
    fun cellOf(index: Int, cols: Int): Pair<Int, Int> {
        val c = cols.coerceAtLeast(1)
        val i = ((index % (c * c)) + c * c) % (c * c)
        return (i % c) to (i / c)
    }

    /** Lays [tiles] out row-major into the first free cells, one after another. */
    fun placeSequentially(tiles: List<Tile>, size: String): List<Tile> {
        val cols = columns(size)
        val rows = rows(size)
        val grid = Array(rows) { BooleanArray(cols) }
        fun fits(x: Int, y: Int, w: Int, h: Int): Boolean {
            if (x + w > cols || y + h > rows) return false
            for (r in y until y + h) for (c in x until x + w) if (grid[r][c]) return false
            return true
        }
        fun mark(x: Int, y: Int, w: Int, h: Int) {
            for (r in y until y + h) for (c in x until x + w) grid[r][c] = true
        }
        val out = ArrayList<Tile>(tiles.size)
        for (t in tiles) {
            var w = t.w.coerceIn(1, cols)
            var h = t.h.coerceIn(1, rows)
            var spot: Pair<Int, Int>? = null
            loop@ for (r in 0 until rows) for (c in 0 until cols) if (fits(c, r, w, h)) { spot = c to r; break@loop }
            if (spot == null && (w != 1 || h != 1)) {
                w = 1; h = 1
                loop@ for (r in 0 until rows) for (c in 0 until cols) if (fits(c, r, w, h)) { spot = c to r; break@loop }
            }
            val s = spot
            if (s != null) { mark(s.first, s.second, w, h); out += t.copy(x = s.first, y = s.second, w = w, h = h) }
        }
        return out
    }

    // ---- RTL -------------------------------------------------------------------------------

    /** Mirrors a tile's column for a right-to-left board. */
    fun displayX(t: Tile, size: String, rtl: Boolean): Int =
        if (!rtl) t.x else (columns(size) - t.x - t.w).coerceAtLeast(0)

    /** Mirrors every tile's column, leaving the order untouched. */
    fun applyRtl(tiles: List<Tile>, size: String, rtl: Boolean): List<Tile> =
        if (!rtl) tiles else tiles.map { it.copy(x = displayX(it, size, true)) }

    /** The drawing order a right-to-left board uses. */
    fun <T> rtlOrder(items: List<T>, rtl: Boolean): List<T> = if (rtl) items.asReversed() else items

    /** The board's direction: an explicit setting wins, otherwise follow the locale. */
    fun isRtl(setting: Boolean?, localeIsRtl: Boolean): Boolean = setting ?: localeIsRtl

    // ---- Burn-in shift ---------------------------------------------------------------------

    /** Grid positions per axis the content walks through. */
    const val SHIFT_STEPS = 5

    /** One full there-and-back walk, in minutes. */
    const val SHIFT_PERIOD = 2 * (SHIFT_STEPS * SHIFT_STEPS - 1)

    /**
     * The content offset for minute [step]: a serpentine walk over a 5×5 grid and back, so
     * consecutive minutes move one cell and every position is visited. Offsets stay within ±[amplitude].
     */
    fun burnInOffset(step: Long, amplitude: Int): Pair<Int, Int> {
        val cells = SHIFT_STEPS * SHIFT_STEPS
        val p = Math.floorMod(step, SHIFT_PERIOD.toLong()).toInt()
        val i = if (p < cells) p else SHIFT_PERIOD - p
        val row = i / SHIFT_STEPS
        val col = if (row % 2 == 0) i % SHIFT_STEPS else SHIFT_STEPS - 1 - i % SHIFT_STEPS
        val half = (SHIFT_STEPS - 1) / 2f
        return ((col - half) / half * amplitude).roundToInt() to ((row - half) / half * amplitude).roundToInt()
    }

    // ---- Dim schedule ----------------------------------------------------------------------

    /** "22:00", "7:05" → minutes past midnight; null when the text is not a clock time. */
    fun parseClock(text: String?): Int? {
        if (text == null) return null
        val parts = text.trim().split(":")
        if (parts.size != 2) return null
        val h = parts[0].toIntOrNull() ?: return null
        val m = parts[1].toIntOrNull() ?: return null
        if (h !in 0..23 || m !in 0..59) return null
        return h * 60 + m
    }

    /** Minutes past midnight → "HH:mm". */
    fun formatClock(minuteOfDay: Int): String {
        val m = ((minuteOfDay % 1440) + 1440) % 1440
        return "%02d:%02d".format(Locale.ROOT, m / 60, m % 60)
    }

    /** Whether [minuteOfDay] falls in the dim window [start, end); it may cross midnight. */
    fun inWindow(minuteOfDay: Int, start: Int, end: Int): Boolean = when {
        start == end -> false
        start < end -> minuteOfDay in start until end
        else -> minuteOfDay >= start || minuteOfDay < end
    }

    /** Whether the dim schedule wants the screen low right now (schedule off/charing gates included). */
    fun dimActive(schedule: DimSchedule?, minuteOfDay: Int, charging: Boolean): Boolean {
        if (schedule == null || !schedule.enabled) return false
        if (schedule.onlyWhenCharging && !charging) return false
        return inWindow(minuteOfDay, schedule.startMinute, schedule.endMinute)
    }

    /** Target backlight for the dim schedule: 0..1, 1 = unchanged. */
    fun dimBrightness(schedule: DimSchedule?): Float =
        if (schedule == null) 1f else schedule.level.coerceIn(0, 100) / 100f

    // ---- Wake ------------------------------------------------------------------------------

    enum class WakeSource { FACE, PROXIMITY }

    /** Which sensor should lift the screen, given what the phone has and what the layout enables. */
    fun wakeSource(layout: DockLayout, hasFace: Boolean, hasProximity: Boolean): WakeSource? = when {
        layout.faceWake && hasFace -> WakeSource.FACE
        layout.proximityWake && hasProximity -> WakeSource.PROXIMITY
        else -> null
    }

    // ---- The offline invariant -------------------------------------------------------------

    /** Tile types on the board that would need the network; empty for the whole catalogue. */
    fun remoteTiles(layout: DockLayout): List<String> =
        layout.tiles.map { it.type }.filter { spec(it)?.local == false }

    private val URL = Regex("(?i)\\b(?:https?|wss?|ftp)://")

    /** Any config values (urls, hosts) that would turn a tile into a network call. */
    fun networkRefs(layout: DockLayout): List<String> = layout.tiles.flatMap { t ->
        t.config.values.filterIsInstance<String>().filter { URL.containsMatchIn(it) }
    }

    /** True when nothing on the board reads the network: local tiles only, no urls in config. */
    fun isNetworkFree(layout: DockLayout): Boolean =
        remoteTiles(layout).isEmpty() && networkRefs(layout).isEmpty()

    // ---- Defaults --------------------------------------------------------------------------

    fun defaultLayout(mode: String = MODE_CLOCK): DockLayout = when (parseMode(mode)) {
        MODE_DASHBOARD -> normalize(
            DockLayout(
                mode = MODE_DASHBOARD, gridSize = LAYOUT_3x3,
                tiles = listOf(
                    Tile("system1", TILE_SYSTEM, 0, 0, 2, 2, config = mapOf("showCpu" to true, "showRam" to true)),
                    Tile("updates1", TILE_UPDATES, 2, 0),
                    Tile("ha1", TILE_HA, 2, 1),
                    Tile("storage1", TILE_STORAGE, 0, 2),
                    Tile("actions1", TILE_QUICK_ACTIONS, 1, 2, 2, 1, config = mapOf("actions" to listOf("reboot", "screenshot"))),
                    Tile("battery1", TILE_BATTERY, 1, 1),
                ),
            ),
        )
        MODE_MEDIA -> normalize(
            DockLayout(
                mode = MODE_MEDIA, gridSize = LAYOUT_2x2,
                tiles = listOf(
                    Tile("now1", TILE_NOW_PLAYING, 0, 0, 2, 1, config = mapOf("showArtwork" to true, "showControls" to true)),
                    Tile("actions1", TILE_QUICK_ACTIONS, 0, 1, 2, 1, config = mapOf("actions" to listOf("play_pause", "next", "prev"))),
                ),
            ),
        )
        MODE_PHOTO -> normalize(
            DockLayout(
                mode = MODE_PHOTO, gridSize = LAYOUT_3x3,
                tiles = listOf(
                    Tile("frame1", TILE_CUSTOM, 0, 0, 3, 3, config = mapOf("type" to "photo_frame", "source" to "gallery")),
                    Tile("clock1", TILE_CLOCK, 0, 0, 1, 1, config = mapOf("format" to "12h")),
                ),
            ),
        )
        else -> normalize(
            DockLayout(
                mode = MODE_CLOCK, gridSize = LAYOUT_2x2,
                tiles = listOf(
                    Tile("clock1", TILE_CLOCK, 0, 0, 2, 1, config = mapOf("format" to "24h", "showSeconds" to true)),
                    Tile("weather1", TILE_WEATHER, 0, 1),
                    Tile("system1", TILE_SYSTEM, 1, 1),
                ),
            ),
        )
    }

    // ---- JSON ------------------------------------------------------------------------------

    private fun readConfig(o: JSONObject?): Map<String, Any?> {
        if (o == null) return emptyMap()
        val out = LinkedHashMap<String, Any?>()
        for (key in o.keys()) {
            when (val v = o.opt(key)) {
                null, JSONObject.NULL -> {}
                is JSONArray -> out[key] = (0 until v.length()).map { v.opt(it).toString() }
                is Number -> {
                    val d = v.toDouble()
                    out[key] = if (d == Math.rint(d) && d >= Int.MIN_VALUE && d <= Int.MAX_VALUE) d.toInt() else d
                }
                is Boolean -> out[key] = v
                else -> out[key] = v.toString()
            }
        }
        return out
    }

    private fun writeConfig(config: Map<String, Any?>, o: JSONObject) {
        for ((k, v) in config) when (v) {
            null -> {}
            is Boolean -> o.put(k, v)
            is Int -> o.put(k, v)
            is Long -> o.put(k, v)
            is Float -> o.put(k, v.toDouble())
            is Double -> o.put(k, v)
            is String -> o.put(k, v)
            is List<*> -> o.put(k, JSONArray(v.filterNotNull()))
            else -> o.put(k, v.toString())
        }
    }

    fun tileToJson(t: Tile): JSONObject = JSONObject()
        .put("id", t.id)
        .put("type", t.type)
        .put("x", t.x).put("y", t.y).put("w", t.w).put("h", t.h)
        .put("enabled", t.enabled)
        .put("config", JSONObject().also { writeConfig(t.config, it) })

    fun tileFromJson(o: JSONObject): Tile = Tile(
        id = o.optString("id", ""),
        type = o.optString("type", ""),
        x = o.optInt("x", 0),
        y = o.optInt("y", 0),
        w = o.optInt("w", 1),
        h = o.optInt("h", 1),
        enabled = o.optBoolean("enabled", true),
        config = readConfig(o.optJSONObject("config")),
    )

    fun dimToJson(s: DimSchedule): JSONObject = JSONObject()
        .put("enabled", s.enabled)
        .put("startMinute", s.startMinute)
        .put("endMinute", s.endMinute)
        .put("level", s.level)
        .put("onlyWhenCharging", s.onlyWhenCharging)

    fun dimFromJson(o: JSONObject): DimSchedule = DimSchedule(
        enabled = o.optBoolean("enabled", false),
        startMinute = o.optInt("startMinute", 22 * 60),
        endMinute = o.optInt("endMinute", 7 * 60),
        level = o.optInt("level", 20),
        onlyWhenCharging = o.optBoolean("onlyWhenCharging", true),
    )

    fun layoutToJson(l: DockLayout): JSONObject {
        val tiles = JSONArray()
        for (t in l.tiles) tiles.put(tileToJson(t))
        val dim = l.dimSchedule?.let { dimToJson(it) } ?: JSONObject()
        return JSONObject()
            .put("mode", l.mode)
            .put("gridSize", l.gridSize)
            .put("tiles", tiles)
            .put("burnInShift", l.burnInShift)
            .put("dimSchedule", dim)
            .put("faceWake", l.faceWake)
            .put("proximityWake", l.proximityWake)
            .put("rtl", l.rtl?.let { it } ?: JSONObject.NULL)
    }

    fun layoutFromJson(o: JSONObject): DockLayout {
        val tiles = ArrayList<Tile>()
        val arr = o.optJSONArray("tiles")
        if (arr != null) for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { tiles += tileFromJson(it) }
        val dimObj = o.optJSONObject("dimSchedule")
        val dim = if (dimObj == null || dimObj.length() == 0) null else dimFromJson(dimObj)
        return DockLayout(
            mode = o.optString("mode", MODE_CLOCK),
            gridSize = o.optString("gridSize", LAYOUT_2x2),
            tiles = tiles,
            burnInShift = o.optBoolean("burnInShift", true),
            dimSchedule = dim,
            faceWake = o.optBoolean("faceWake", false),
            proximityWake = o.optBoolean("proximityWake", false),
            rtl = if (o.has("rtl") && !o.isNull("rtl")) o.optBoolean("rtl") else null,
        )
    }

    /** Parses a saved board; anything malformed falls back to the Clock default. */
    fun fromJson(text: String?): DockLayout = try {
        if (text.isNullOrBlank()) defaultLayout() else normalize(layoutFromJson(JSONObject(text)))
    } catch (_: Exception) {
        defaultLayout()
    }

    fun toJson(text: DockLayout): String = layoutToJson(normalize(text)).toString()
}
