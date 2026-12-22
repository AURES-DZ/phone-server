package dev.phoneserver

import android.app.Activity
import android.app.NotificationManager
import android.app.TimePickerDialog
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import kotlin.math.min

/**
 * The dock's customisation sheet: slides in from the side (landscape) or the bottom (portrait).
 * Migrated to [MobileUi] and the semantic tokens (EXP2 Phase 1): every label comes from
 * strings.xml (en/ar/pt-BR) and every control is a shared primitive with a 48 dp target.
 * It is only opened from [DockActivity] (interactive), so the context is an Activity.
 */
class DockSettings(private val screen: DockScreen, private val host: DockScreen.Host) {
    private val ctx: Context = screen.ctx
    private val ui = MobileUi(ctx as Activity)
    private val prefs = screen.prefs
    private val density = ctx.resources.displayMetrics.density
    private fun dp(v: Int) = (v * density).toInt()
    private fun text(id: Int) = ctx.getString(id)

    private val scrim = View(ctx)
    private val sheet = FrameLayout(ctx)
    private val scroll = ScrollView(ctx)
    private val content = LinearLayout(ctx)
    private var landscape = false
    var open = false; private set

    init {
        scrim.setBackgroundColor(ui.p.alpha(android.graphics.Color.BLACK, 0.45f))
        scrim.setOnClickListener { hide() }
        scrim.contentDescription = text(R.string.dock_settings_close)
        content.orientation = LinearLayout.VERTICAL
        content.setPadding(dp(Space.XXL), dp(Space.XL), dp(Space.XXL), dp(Space.XXXL))
        scroll.addView(content)
        scroll.isVerticalScrollBarEnabled = false
        sheet.addView(scroll, FrameLayout.LayoutParams(-1, -1))
        sheet.isClickable = true // Touches on the sheet never reach the dock's gestures.
    }

    fun show(root: ViewGroup) {
        if (scrim.parent == null) { root.addView(scrim, FrameLayout.LayoutParams(-1, -1)); root.addView(sheet) }
        place(root)
        build()
        open = true
        scrim.visibility = View.VISIBLE; sheet.visibility = View.VISIBLE
        scrim.alpha = 0f; scrim.animate().alpha(1f).setDuration(Motion.SHORT).start()
        val w = sheet.layoutParams.width.toFloat(); val h = sheet.layoutParams.height.toFloat()
        if (landscape) sheet.translationX = w else sheet.translationY = h
        sheet.alpha = 0f
        sheet.animate().translationX(0f).translationY(0f).alpha(1f).setDuration(Motion.MEDIUM).setInterpolator(Motion.decelerate).start()
    }

    fun hide() {
        if (!open) return
        open = false
        scrim.animate().alpha(0f).setDuration(Motion.SHORT).withEndAction { scrim.visibility = View.GONE }.start()
        val lp = sheet.layoutParams
        sheet.animate().alpha(0f).setDuration(Motion.MEDIUM)
            .translationX(if (landscape) lp.width.toFloat() else 0f).translationY(if (landscape) 0f else lp.height.toFloat())
            .withEndAction { sheet.visibility = View.GONE }.start()
    }

    /** Re-anchors the sheet after a rotation. */
    fun place(root: ViewGroup) {
        val w = root.width.takeIf { it > 0 } ?: ctx.resources.displayMetrics.widthPixels
        val h = root.height.takeIf { it > 0 } ?: ctx.resources.displayMetrics.heightPixels
        landscape = w > h
        sheet.background = ui.shape(ui.p.surfaceLow, Shape.XXL, 0)
        sheet.layoutParams = if (landscape) FrameLayout.LayoutParams(min(dp(440), (w * 0.56f).toInt()), -1, Gravity.END)
            else FrameLayout.LayoutParams(-1, (h * 0.78f).toInt(), Gravity.BOTTOM)
        // The dock root pads for cut-outs; the sheet should reach the screen edges.
        (sheet.layoutParams as FrameLayout.LayoutParams).setMargins(if (landscape) 0 else -root.paddingLeft, if (landscape) -root.paddingTop else 0, -root.paddingRight, -root.paddingBottom)
        (scrim.layoutParams as? FrameLayout.LayoutParams)?.setMargins(-root.paddingLeft, -root.paddingTop, -root.paddingRight, -root.paddingBottom)
        if (open) build()
    }

    private fun changed() {
        screen.touched()
        screen.applyPrefs()
        build()
    }

    // ---- Building --------------------------------------------------------------------------

    private fun build() {
        content.removeAllViews()
        val header = ui.row()
        header.addView(ui.text(text(R.string.dock_settings_title), TypeStyle.HeadlineSmall).apply { isAccessibilityHeading = true }, ui.lp(0, -2, 1f))
        header.addView(ui.button(text(R.string.common_done), ButtonKind.Tonal) { hide() })
        content.addView(header)
        content.addView(ui.text(text(R.string.dock_settings_subtitle), TypeStyle.BodyMedium, ui.p.onSurfaceVariant), ui.lp(-1, -2, top = Space.XS))

        section(R.string.dock_settings_clock_face)
        chips(DockFaces.IDS.map { it to DockFaces.NAMES.getValue(it) }, prefs.face) { prefs.face = it; changed() }

        section(R.string.dock_settings_accent)
        val swatches = ui.row()
        val options = DockCore.PALETTES.map { Triple(it.id, it.name, it.primary) }.toMutableList()
        if (Build.VERSION.SDK_INT >= 31) options.add(0, Triple(DockCore.DYNAMIC, text(R.string.dock_settings_wallpaper), ctx.getColor(android.R.color.system_accent1_200)))
        for ((id, name, color) in options) {
            swatches.addView(Swatch(ctx, color, id == prefs.palette, ui.p.onSurface, id == DockCore.DYNAMIC,
                ui.p.alpha(android.graphics.Color.BLACK, 0.33f)).apply {
                contentDescription = ctx.getString(R.string.dock_settings_accent_desc, name)
                setOnClickListener { prefs.palette = id; changed() }
            }, LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginEnd = dp(Space.SM) })
        }
        content.addView(HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false; addView(swatches) })
        val current = options.firstOrNull { it.first == prefs.palette }?.second ?: DockCore.PALETTES.first().name
        content.addView(ui.text(if (prefs.palette == DockCore.DYNAMIC) text(R.string.dock_settings_wallpaper_colors) else current,
            TypeStyle.BodySmall, ui.p.onSurfaceVariant), ui.lp(-1, -2, top = Space.SM))

        section(R.string.dock_settings_time)
        toggle(R.string.dock_settings_24h, null, prefs.use24h) { prefs.use24h = it; changed() }
        toggle(R.string.dock_settings_seconds, R.string.dock_settings_seconds_desc, prefs.showSeconds) { prefs.showSeconds = it; changed() }

        section(R.string.dock_settings_tiles)
        content.addView(ui.text(ctx.getString(R.string.dock_settings_tiles_hint, DockCore.MAX_TILES), TypeStyle.BodySmall, ui.p.onSurfaceVariant),
            ui.lp(-1, -2, bottom = Space.SM))
        val on = prefs.tiles
        for (t in on + DockCore.Tile.entries.filter { it !in on }) tileRow(t, on)

        section(R.string.dock_settings_night)
        chips(listOf(DockCore.NIGHT_OFF to text(R.string.dock_settings_off),
            DockCore.NIGHT_AUTO to text(R.string.dock_settings_scheduled),
            DockCore.NIGHT_ALWAYS to text(R.string.dock_settings_always)), prefs.night) { prefs.night = it; changed() }
        if (prefs.night == DockCore.NIGHT_AUTO) {
            action(R.string.dock_settings_dim_from, DockCore.clockLabel(prefs.nightStart, prefs.use24h), Icon.Clock) { pickTime(prefs.nightStart) { prefs.nightStart = it; changed() } }
            action(R.string.dock_settings_until, DockCore.clockLabel(prefs.nightEnd, prefs.use24h), Icon.Clock) { pickTime(prefs.nightEnd) { prefs.nightEnd = it; changed() } }
        }
        content.addView(ui.text(text(R.string.dock_settings_night_note), TypeStyle.BodySmall, ui.p.onSurfaceVariant), ui.lp(-1, -2, top = Space.SM))

        section(R.string.dock_settings_oled)
        toggle(R.string.dock_settings_oled_care, R.string.dock_settings_oled_desc, prefs.oledCare) { prefs.oledCare = it; changed() }
        if (prefs.oledCare) {
            toggle(R.string.dock_settings_pixel_shift, R.string.dock_settings_pixel_shift_desc, prefs.burnIn) { prefs.burnIn = it; changed() }
            toggle(R.string.dock_settings_swap, R.string.dock_settings_swap_desc, prefs.layoutSwap) { prefs.layoutSwap = it; changed() }
            toggle(R.string.dock_settings_dim_text, R.string.dock_settings_dim_text_desc, prefs.dimText) { prefs.dimText = it; changed() }
            toggle(R.string.dock_settings_fade, R.string.dock_settings_fade_desc, prefs.fadeChrome) { prefs.fadeChrome = it; changed() }
            content.addView(ui.text(text(R.string.dock_settings_auto_dim), TypeStyle.LabelLarge, ui.p.onSurface), ui.lp(-1, -2, top = Space.MD))
            chips(listOf("0" to text(R.string.dock_settings_never),
                "5" to ctx.getString(R.string.settings_minutes_short, 5),
                "10" to ctx.getString(R.string.settings_minutes_short, 10),
                "30" to ctx.getString(R.string.settings_minutes_short, 30)), prefs.autoDim.toString()) { prefs.autoDim = it.toInt(); changed() }
            content.addView(ui.text(text(R.string.dock_settings_oled_note), TypeStyle.BodySmall, ui.p.onSurfaceVariant), ui.lp(-1, -2, top = Space.SM))
        }

        section(R.string.dock_settings_screen_off)
        chips(listOf(DockCore.SCREEN_OFF_NONE to text(R.string.dock_settings_off),
            DockCore.SCREEN_OFF_BLANK to text(R.string.dock_settings_go_black),
            DockCore.SCREEN_OFF_SLEEP to text(R.string.dock_settings_let_sleep)), prefs.screenOff) { prefs.screenOff = it; changed() }
        if (prefs.screenOff != DockCore.SCREEN_OFF_NONE) {
            action(R.string.dock_settings_from, DockCore.clockLabel(prefs.offStart, prefs.use24h), Icon.Clock) { pickTime(prefs.offStart) { prefs.offStart = it; changed() } }
            action(R.string.dock_settings_until, DockCore.clockLabel(prefs.offEnd, prefs.use24h), Icon.Clock) { pickTime(prefs.offEnd) { prefs.offEnd = it; changed() } }
            content.addView(ui.text(text(if (prefs.screenOff == DockCore.SCREEN_OFF_BLANK) R.string.dock_settings_blank_note else R.string.dock_settings_sleep_note),
                TypeStyle.BodySmall, ui.p.onSurfaceVariant), ui.lp(-1, -2, top = Space.SM))
        }

        section(R.string.dock_settings_charging)
        toggle(R.string.dock_settings_open_charging, R.string.dock_settings_open_charging_desc, prefs.openOnCharge) {
            prefs.openOnCharge = it
            if (it) host.requestNotificationPermission()
            changed()
        }
        if (prefs.openOnCharge && Build.VERSION.SDK_INT >= 34 && !ctx.getSystemService(NotificationManager::class.java).canUseFullScreenIntent()) {
            action(R.string.dock_settings_allow_fullscreen, R.string.dock_settings_allow_fullscreen_desc, Icon.Alert) {
                launch(Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:${ctx.packageName}")))
            }
        }
        action(R.string.dock_settings_screen_saver, R.string.dock_settings_screen_saver_desc, Icon.Clock) { launch(Intent(Settings.ACTION_DREAM_SETTINGS)) }
    }

    private fun launch(i: Intent) {
        try { ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: ActivityNotFoundException) {
            try { ctx.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: ActivityNotFoundException) {}
        }
    }

    private fun pickTime(minute: Int, done: (Int) -> Unit) {
        TimePickerDialog(ctx, android.R.style.Theme_DeviceDefault_Dialog_Alert, { _, h, m -> done(h * 60 + m) },
            minute / 60, minute % 60, prefs.use24h).show()
    }

    // ---- Pieces ----------------------------------------------------------------------------

    private fun section(title: Int) {
        content.addView(ui.text(text(title), TypeStyle.LabelMedium, ui.p.primary).apply { isAccessibilityHeading = true },
            ui.lp(-1, -2, top = Space.XXL, bottom = Space.SM))
    }

    private fun chips(items: List<Pair<String, String>>, selected: String, pick: (String) -> Unit) {
        val row = ui.row()
        for ((id, name) in items) {
            val chip = ui.chip(name) { pick(id) }
            if (id == selected) {
                chip.background = ui.shape(ui.p.primaryContainer, Shape.PILL)
                chip.setTextColor(ui.p.onPrimaryContainer)
            }
            row.addView(chip, ui.lp(-2, -2, end = Space.SM))
        }
        content.addView(HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false; addView(row) })
    }

    private fun toggle(title: Int, detail: Int?, checked: Boolean, set: (Boolean) -> Unit) {
        val row = ui.switchRow(null, text(title), detail?.let { text(it) }, checked) { set(it) }
        content.addView(row.view, ui.lp(-1, -2, top = Space.XS))
    }

    private fun action(title: Int, detail: String, icon: Icon, go: () -> Unit) {
        content.addView(ui.listRow(icon, text(title), detail, Trailing.Chevron) { go() }.view, ui.lp(-1, -2, top = Space.XS))
    }

    /** Same row when the detail is itself a string resource. */
    private fun action(title: Int, detail: Int, icon: Icon, go: () -> Unit) = action(title, text(detail), icon, go)

    private fun tileRow(t: DockCore.Tile, on: List<DockCore.Tile>) {
        val enabled = t in on
        val full = on.size >= DockCore.MAX_TILES
        val detail = when {
            enabled -> "#${on.indexOf(t) + 1}"
            full -> text(R.string.dock_turn_off_first)
            else -> null
        }
        val row = ui.listRow(tileIcon(t), tileTitle(t), detail, Trailing.None) {
            if (enabled || !full) { prefs.tiles = DockCore.toggle(on, t, !enabled); changed() }
        }
        if (enabled) {
            row.end.addView(ui.iconButton(Icon.ChevronDown, ctx.getString(R.string.dock_move_up)) { prefs.tiles = DockCore.move(on, t, -1); changed() }
                .apply { rotation = 180f })
            row.end.addView(ui.iconButton(Icon.ChevronDown, ctx.getString(R.string.dock_move_down)) { prefs.tiles = DockCore.move(on, t, 1); changed() })
        }
        row.end.addView(ui.pill(if (enabled) text(R.string.dock_settings_on) else text(R.string.dock_settings_off),
            if (enabled) Tone.Success else Tone.Neutral).view, ui.lp(-2, -2, start = Space.SM))
        content.addView(row.view, ui.lp(-1, -2, top = Space.XS))
    }

    private fun tileIcon(t: DockCore.Tile): Icon = when (t) {
        DockCore.Tile.SERVER -> Icon.Server
        DockCore.Tile.BATTERY -> Icon.Battery
        DockCore.Tile.CPU -> Icon.Cpu
        DockCore.Tile.RAM -> Icon.Memory
        DockCore.Tile.STORAGE -> Icon.Storage
        DockCore.Tile.NETWORK -> Icon.Network
        DockCore.Tile.UPTIME -> Icon.Clock
        DockCore.Tile.ADDRESS -> Icon.Globe
        DockCore.Tile.TAILSCALE -> Icon.Nodes
        DockCore.Tile.ALARM -> Icon.Clock
        DockCore.Tile.CLUSTER -> Icon.Nodes
        DockCore.Tile.DATE -> Icon.Calendar
        DockCore.Tile.AI -> Icon.Sparkle
        DockCore.Tile.UPDATES -> Icon.Download
    }

    /** The tile's name in the current language. */
    private fun tileTitle(t: DockCore.Tile): String = ctx.getString(
        when (t) {
            DockCore.Tile.SERVER -> R.string.dock_tile_server
            DockCore.Tile.BATTERY -> R.string.dock_tile_battery
            DockCore.Tile.CPU -> R.string.dock_tile_cpu
            DockCore.Tile.RAM -> R.string.dock_tile_ram
            DockCore.Tile.STORAGE -> R.string.dock_tile_storage
            DockCore.Tile.NETWORK -> R.string.dock_tile_network
            DockCore.Tile.UPTIME -> R.string.dock_tile_uptime
            DockCore.Tile.ADDRESS -> R.string.dock_tile_address
            DockCore.Tile.TAILSCALE -> R.string.dock_tile_tailscale
            DockCore.Tile.ALARM -> R.string.dock_tile_alarm
            DockCore.Tile.CLUSTER -> R.string.dock_tile_cluster
            DockCore.Tile.DATE -> R.string.dock_tile_date
            DockCore.Tile.AI -> R.string.dock_tile_ai
            DockCore.Tile.UPDATES -> R.string.dock_tile_updates
        }
    )

    /** A colour choice; the wallpaper one is split to hint that it follows the system. */
    private class Swatch(ctx: Context, private val color: Int, private val chosen: Boolean, private val ring: Int,
                         private val dynamic: Boolean, private val split: Int) : View(ctx) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        init { isClickable = true; isFocusable = true; isSelected = chosen }
        override fun onDraw(canvas: Canvas) {
            val cx = width / 2f; val cy = height / 2f; val r = min(cx, cy)
            p.color = color
            canvas.drawCircle(cx, cy, r * 0.66f, p)
            if (dynamic) {
                p.color = split
                canvas.drawArc(cx - r * 0.66f, cy - r * 0.66f, cx + r * 0.66f, cy + r * 0.66f, 90f, 180f, true, p)
            }
            if (chosen) { stroke.color = ring; stroke.strokeWidth = r * 0.09f; canvas.drawCircle(cx, cy, r * 0.88f, stroke) }
        }
    }
}
