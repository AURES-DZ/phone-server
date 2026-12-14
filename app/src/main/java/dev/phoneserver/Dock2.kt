package dev.phoneserver

import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.hardware.Sensor
import android.hardware.SensorManager
import android.os.Build
import android.provider.Settings
import java.util.Calendar
import java.util.Locale

/**
 * Dock 2.0 — the Android half. Clock/Dashboard/Media/Photo modes with a tile library
 * (weather, CPU/RAM/storage, updates, HA owner, cameras, now playing, quick actions) and
 * 1×1/2×2/3×3 boards. All of the pure logic — the catalogue, normalisation, reorder maths,
 * the burn-in walk, the dim window, RTL mirroring and the "stays offline" invariant — lives in
 * [Dock20Core]; this file only draws and reads device state. Every visible word is a string
 * resource, and the board is never allowed to reach the network.
 */
object Dock2 {

    // Tile types
    const val TILE_CLOCK = Dock20Core.TILE_CLOCK
    const val TILE_WEATHER = Dock20Core.TILE_WEATHER
    const val TILE_SYSTEM = Dock20Core.TILE_SYSTEM
    const val TILE_UPDATES = Dock20Core.TILE_UPDATES
    const val TILE_HA = Dock20Core.TILE_HA
    const val TILE_CAMERAS = Dock20Core.TILE_CAMERAS
    const val TILE_NOW_PLAYING = Dock20Core.TILE_NOW_PLAYING
    const val TILE_QUICK_ACTIONS = Dock20Core.TILE_QUICK_ACTIONS
    const val TILE_CUSTOM = Dock20Core.TILE_CUSTOM
    const val TILE_BATTERY = Dock20Core.TILE_BATTERY
    const val TILE_NETWORK = Dock20Core.TILE_NETWORK
    const val TILE_STORAGE = Dock20Core.TILE_STORAGE

    // Dock modes
    const val MODE_CLOCK = Dock20Core.MODE_CLOCK
    const val MODE_DASHBOARD = Dock20Core.MODE_DASHBOARD
    const val MODE_MEDIA = Dock20Core.MODE_MEDIA
    const val MODE_PHOTO = Dock20Core.MODE_PHOTO

    // Layout sizes
    const val LAYOUT_1x1 = Dock20Core.LAYOUT_1x1
    const val LAYOUT_2x2 = Dock20Core.LAYOUT_2x2
    const val LAYOUT_3x3 = Dock20Core.LAYOUT_3x3

    /** The burn-in radius in pixels; [calculateBurnInShift] walks within it. */
    const val BURN_IN_RADIUS = 4

    // ---- Delegation to the pure core -------------------------------------------------------

    fun defaultLayout(mode: String = MODE_CLOCK): Dock20Core.DockLayout = Dock20Core.defaultLayout(mode)

    fun loadLayout(cfg: Config): Dock20Core.DockLayout = Dock20Core.fromJson(cfg.dockLayout)

    fun saveLayout(cfg: Config, layout: Dock20Core.DockLayout) {
        cfg.dockLayout = Dock20Core.toJson(layout)
    }

    fun dockLayoutFromJson(json: org.json.JSONObject): Dock20Core.DockLayout = Dock20Core.layoutFromJson(json)

    fun layoutToJson(layout: Dock20Core.DockLayout): org.json.JSONObject = Dock20Core.layoutToJson(layout)

    /** OLED burn-in shift — a small serpentine walk, one pixel step per minute. */
    fun calculateBurnInShift(minute: Int): Pair<Int, Int> = Dock20Core.burnInOffset(minute.toLong(), BURN_IN_RADIUS)

    /** Which sensor would lift the screen for [layout], or null when none can. */
    fun wakeSource(ctx: Context, layout: Dock20Core.DockLayout): Dock20Core.WakeSource? =
        Dock20Core.wakeSource(layout, isFaceDetectionAvailable(ctx), isProximitySensorAvailable(ctx))

    // ---- Resource ids for the visible surface ----------------------------------------------

    fun tileLabelRes(type: String): Int = when (type) {
        TILE_CLOCK -> R.string.dock2_tile_clock
        TILE_WEATHER -> R.string.dock2_tile_weather
        TILE_SYSTEM -> R.string.dock2_tile_system
        TILE_UPDATES -> R.string.dock2_tile_updates
        TILE_HA -> R.string.dock2_tile_ha
        TILE_CAMERAS -> R.string.dock2_tile_cameras
        TILE_NOW_PLAYING -> R.string.dock2_tile_now_playing
        TILE_QUICK_ACTIONS -> R.string.dock2_tile_quick_actions
        TILE_CUSTOM -> R.string.dock2_tile_custom
        TILE_BATTERY -> R.string.dock2_tile_battery
        TILE_NETWORK -> R.string.dock2_tile_network
        TILE_STORAGE -> R.string.dock2_tile_storage
        else -> R.string.dock2_tile_custom
    }

    fun tileDescriptionRes(type: String): Int = when (type) {
        TILE_CLOCK -> R.string.dock2_desc_clock
        TILE_WEATHER -> R.string.dock2_desc_weather
        TILE_SYSTEM -> R.string.dock2_desc_system
        TILE_UPDATES -> R.string.dock2_desc_updates
        TILE_HA -> R.string.dock2_desc_ha
        TILE_CAMERAS -> R.string.dock2_desc_cameras
        TILE_NOW_PLAYING -> R.string.dock2_desc_now_playing
        TILE_QUICK_ACTIONS -> R.string.dock2_desc_quick_actions
        TILE_CUSTOM -> R.string.dock2_desc_custom
        TILE_BATTERY -> R.string.dock2_desc_battery
        TILE_NETWORK -> R.string.dock2_desc_network
        TILE_STORAGE -> R.string.dock2_desc_storage
        else -> R.string.dock2_desc_custom
    }

    fun modeLabelRes(mode: String): Int = when (Dock20Core.parseMode(mode)) {
        MODE_DASHBOARD -> R.string.dock2_mode_dashboard
        MODE_MEDIA -> R.string.dock2_mode_media
        MODE_PHOTO -> R.string.dock2_mode_photo
        else -> R.string.dock2_mode_clock
    }

    fun layoutLabelRes(size: String): Int = when (Dock20Core.parseLayout(size)) {
        LAYOUT_1x1 -> R.string.dock2_layout_1x1
        LAYOUT_3x3 -> R.string.dock2_layout_3x3
        else -> R.string.dock2_layout_2x2
    }

    /** The tile library as the picker lists it: id, label resource and description resource. */
    fun library(): List<Triple<String, Int, Int>> =
        Dock20Core.CATALOGUE.map { Triple(it.id, tileLabelRes(it.id), tileDescriptionRes(it.id)) }

    // ---- Rendering -------------------------------------------------------------------------

    private fun Dock20Core.Tile.flag(key: String, def: Boolean): Boolean = (config[key] as? Boolean) ?: def
    private fun Dock20Core.Tile.num(key: String, def: Int): Int = (config[key] as? Number)?.toInt() ?: def
    private fun Dock20Core.Tile.text(key: String, def: String): String = (config[key] as? String) ?: def
    private fun Dock20Core.Tile.strings(key: String): List<String> = (config[key] as? List<*>)?.mapNotNull { it?.toString() } ?: emptyList()

    /** Draws one tile into a bitmap (the board composites them; [shiftX]/[shiftY] carry burn-in). */
    fun renderTile(ctx: Context, tile: Dock20Core.Tile, width: Int, height: Int, shiftX: Int = 0, shiftY: Int = 0): Bitmap {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint().apply { isAntiAlias = true; textSize = 16f; color = Color.WHITE }
        canvas.translate(shiftX.toFloat(), shiftY.toFloat())
        when (tile.type) {
            TILE_CLOCK -> renderClock(canvas, paint, width, height, tile)
            TILE_WEATHER -> renderWeather(ctx, canvas, paint, width, height, tile)
            TILE_SYSTEM -> renderSystem(ctx, canvas, paint, width, height, tile)
            TILE_UPDATES -> renderUpdates(ctx, canvas, paint, width, height, tile)
            TILE_HA -> renderHA(ctx, canvas, paint, width, height, tile)
            TILE_BATTERY -> renderBattery(ctx, canvas, paint, width, height, tile)
            TILE_NETWORK -> renderNetwork(ctx, canvas, paint, width, height, tile)
            TILE_STORAGE -> renderStorage(ctx, canvas, paint, width, height, tile)
            TILE_QUICK_ACTIONS -> renderQuickActions(canvas, paint, width, height, tile)
            TILE_NOW_PLAYING -> renderNowPlaying(ctx, canvas, paint, width, height, tile)
            TILE_CAMERAS -> renderCameras(ctx, canvas, paint, width, height)
            else -> canvas.drawText(ctx.getString(R.string.dock2_render_unknown, tile.type), 10f, 30f, paint)
        }
        return bitmap
    }

    private fun renderClock(canvas: Canvas, paint: Paint, w: Int, h: Int, tile: Dock20Core.Tile) {
        val format24 = tile.text("format", "24h") != "12h"
        val now = java.util.Date()
        val sdf = java.text.SimpleDateFormat(if (format24) "HH:mm" else "h:mm", Locale.getDefault())
        val dateSdf = java.text.SimpleDateFormat("EEEE, MMM d", Locale.getDefault())
        paint.textSize = (w * 0.15f).coerceIn(24f, 80f)
        paint.textAlign = Paint.Align.CENTER
        canvas.drawText(sdf.format(now), w / 2f, h / 2f - 16f, paint)
        paint.textSize = (w * 0.06f).coerceIn(12f, 24f)
        canvas.drawText(dateSdf.format(now), w / 2f, h / 2f + 24f, paint)
    }

    private fun renderWeather(ctx: Context, canvas: Canvas, paint: Paint, w: Int, h: Int, tile: Dock20Core.Tile) {
        paint.textSize = 18f
        paint.textAlign = Paint.Align.CENTER
        val tempC = (tile.config["tempC"] as? Number)?.toInt()
        val text = if (tempC == null) ctx.getString(R.string.dock2_render_weather_none)
            else ctx.getString(R.string.dock2_render_weather_value, tempC)
        canvas.drawText(text, w / 2f, h / 2f, paint)
    }

    private fun renderSystem(ctx: Context, canvas: Canvas, paint: Paint, w: Int, h: Int, tile: Dock20Core.Tile) {
        val metrics = Metrics.sample(AppContext.get())
        paint.textSize = 16f
        paint.textAlign = Paint.Align.LEFT
        var y = 30f
        if (tile.flag("showCpu", true)) {
            canvas.drawText(ctx.getString(R.string.dock2_render_cpu, String.format(Locale.ROOT, "%.1f", metrics.optDouble("cpu"))), 10f, y, paint); y += 25f
        }
        if (tile.flag("showRam", true)) {
            val used = (metrics.optLong("memoryTotal") - metrics.optLong("memoryFree")) / 1024 / 1024
            val total = metrics.optLong("memoryTotal") / 1024 / 1024
            canvas.drawText(ctx.getString(R.string.dock2_render_ram, "${used}MB", "${total}MB"), 10f, y, paint); y += 25f
        }
        if (tile.flag("showTemp", true)) {
            metrics.opt("cpuTemp")?.let { temp -> canvas.drawText(ctx.getString(R.string.dock2_render_temp, temp.toString()), 10f, y, paint); y += 25f }
        }
        if (tile.flag("showUptime", true)) {
            canvas.drawText(ctx.getString(R.string.dock2_render_uptime, "${metrics.optLong("uptime") / 3600}h"), 10f, y, paint)
        }
    }

    private fun renderUpdates(ctx: Context, canvas: Canvas, paint: Paint, w: Int, h: Int, tile: Dock20Core.Tile) {
        val count = tile.num("count", 0)
        paint.textSize = 18f
        paint.textAlign = Paint.Align.CENTER
        canvas.drawText(ctx.resources.getQuantityString(R.plurals.dock2_updates_count, count, count), w / 2f, h / 2f, paint)
    }

    private fun renderHA(ctx: Context, canvas: Canvas, paint: Paint, w: Int, h: Int, tile: Dock20Core.Tile) {
        paint.textSize = 18f
        paint.textAlign = Paint.Align.CENTER
        val owner = tile.text("owner", "")
        val text = if (owner.isEmpty()) ctx.getString(R.string.dock2_render_ha_none) else ctx.getString(R.string.dock2_render_ha_owner, owner)
        canvas.drawText(text, w / 2f, h / 2f, paint)
    }

    private fun renderBattery(ctx: Context, canvas: Canvas, paint: Paint, w: Int, h: Int, tile: Dock20Core.Tile) {
        val device = Device(AppContext.get())
        paint.textSize = 24f
        paint.textAlign = Paint.Align.CENTER
        canvas.drawText(ctx.getString(R.string.dock2_render_battery, device.batteryPercent), w / 2f, h / 2f - 10f, paint)
        canvas.drawText(ctx.getString(if (device.charging) R.string.dock2_render_charging else R.string.dock2_render_on_battery), w / 2f, h / 2f + 20f, paint)
    }

    private fun renderNetwork(ctx: Context, canvas: Canvas, paint: Paint, w: Int, h: Int, tile: Dock20Core.Tile) {
        paint.textSize = 14f
        paint.textAlign = Paint.Align.LEFT
        val ips = Device.localIps().joinToString(", ").ifEmpty { ctx.getString(R.string.dock2_render_unavailable) }
        canvas.drawText(ctx.getString(R.string.dock2_render_local_ip, ips), 10f, 25f, paint)
    }

    private fun renderStorage(ctx: Context, canvas: Canvas, paint: Paint, w: Int, h: Int, tile: Dock20Core.Tile) {
        val device = Device(AppContext.get())
        paint.textSize = 16f
        paint.textAlign = Paint.Align.CENTER
        canvas.drawText(ctx.getString(R.string.dock2_render_storage_free, "${device.storageFreeMb}MB"), w / 2f, h / 2f, paint)
    }

    private fun renderQuickActions(canvas: Canvas, paint: Paint, w: Int, h: Int, tile: Dock20Core.Tile) {
        val actions = tile.strings("actions").ifEmpty { listOf("reboot", "screenshot", "lock") }
        val cols = tile.num("columns", 2).coerceAtLeast(1)
        paint.textSize = 14f
        paint.textAlign = Paint.Align.CENTER
        actions.forEachIndexed { i, action ->
            val x = (w / cols.toFloat()) * (i % cols + 0.5f)
            val y = 30f + (i / cols) * 40f
            canvas.drawText(action.replace('_', ' ').uppercase(Locale.getDefault()), x, y, paint)
        }
    }

    private fun renderNowPlaying(ctx: Context, canvas: Canvas, paint: Paint, w: Int, h: Int, tile: Dock20Core.Tile) {
        paint.textSize = 16f
        paint.textAlign = Paint.Align.CENTER
        canvas.drawText(ctx.getString(R.string.dock2_render_now_playing), w / 2f, h / 2f, paint)
    }

    private fun renderCameras(ctx: Context, canvas: Canvas, paint: Paint, w: Int, h: Int) {
        paint.textSize = 14f
        paint.textAlign = Paint.Align.CENTER
        canvas.drawText(ctx.getString(R.string.dock2_render_cameras), w / 2f, h / 2f, paint)
    }

    // ---- Device capability -----------------------------------------------------------------

    /** True when the phone has a front camera and a build new enough to use it for presence. */
    fun isFaceDetectionAvailable(ctx: Context): Boolean = try {
        ctx.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_FRONT) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M
    } catch (_: Exception) { false }

    fun isProximitySensorAvailable(ctx: Context): Boolean = try {
        val sm = ctx.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        sm.getDefaultSensor(Sensor.TYPE_PROXIMITY) != null
    } catch (_: Exception) { false }

    // ---- Dim schedule ----------------------------------------------------------------------

    /** Applies the dim schedule for the current minute when it is due (and, if asked, charging). */
    fun applyDimSchedule(ctx: Context, schedule: Dock20Core.DimSchedule) {
        if (!schedule.enabled) return
        val cal = Calendar.getInstance()
        val minute = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        if (!Dock20Core.dimActive(schedule, minute, Power.charging(AppContext.get()))) return
        try {
            val mode = Settings.System.getInt(ctx.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE)
            if (mode == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC) {
                Settings.System.putInt(ctx.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
            }
            Settings.System.putInt(ctx.contentResolver, Settings.System.SCREEN_BRIGHTNESS, (Dock20Core.dimBrightness(schedule) * 255).toInt().coerceIn(0, 255))
        } catch (_: Exception) {}
    }

    /** Restores automatic brightness after the dim window. */
    fun restoreBrightness(ctx: Context) {
        try {
            Settings.System.putInt(ctx.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC)
        } catch (_: Exception) {}
    }
}

/** AppContext holder for static access */
object AppContext {
    @Volatile private var ctx: Context? = null
    fun set(c: Context) { ctx = c.applicationContext }
    fun get(): Context = ctx ?: throw IllegalStateException("AppContext not initialized")
}
