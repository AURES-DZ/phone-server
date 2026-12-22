package dev.phoneserver

import android.Manifest
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.graphics.Color
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.FrameLayout
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import java.util.concurrent.Executors

/** The phone's landing screen: server state, how to connect, vitals and services. */
class MainActivity : MobileActivity() {
    private lateinit var cfg: Config
    private val p get() = design.p

    // Hero
    private lateinit var hero: LinearLayout
    private lateinit var heroBg: GradientDrawable
    private lateinit var status: MobileUi.Pill
    private lateinit var phone: TextView
    private lateinit var summary: TextView
    private lateinit var toggle: UiButton
    private lateinit var connect: LinearLayout
    private lateinit var connectBg: GradientDrawable
    private lateinit var connectLabel: TextView
    private lateinit var url: TextView
    private lateinit var noAddress: TextView
    private val heroTexts = mutableListOf<TextView>()
    private val heroIcons = mutableListOf<IconView>()
    private var heroOnline: Boolean? = null

    // Vitals
    private lateinit var heat: MobileUi.Banner
    private lateinit var battery: MobileUi.GaugeTile
    private lateinit var temperature: MobileUi.GaugeTile
    private lateinit var cpu: MobileUi.GaugeTile
    private lateinit var memory: MobileUi.GaugeTile
    private lateinit var storage: MobileUi.GaugeTile
    private lateinit var network: MobileUi.GaugeTile

    // Services
    private lateinit var services: MobileUi.GroupLayout
    private lateinit var servicesEmpty: View
    private val serviceRows = linkedMapOf<String, Pair<MobileUi.ListRow, MobileUi.Pill>>()
    private lateinit var camera: MobileUi.SwitchRow

    // Burn-in protection: a dim, drifting standby view after a while without a touch.
    private var lastTouch = SystemClock.elapsedRealtime()
    private var standby: FrameLayout? = null
    private var standbySince = 0L
    private var standbyStep = -1L
    private var lastBattery = ""
    private var swallowGesture = false
    private var notifPrimingChecked = false

    private val worker = Executors.newSingleThreadExecutor()
    @Volatile private var sampling = false
    private val ui = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            checkStandby()
            if (standby == null) refresh()
            sampleVitals() // standby shows the battery too
            ui.postDelayed(this, 2000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        cfg = Config(this)
        // Keep the persisted repair job in step with the setting, even if the phone never rebooted.
        if (cfg.autostart) BootWatchdog.schedule(this) else BootWatchdog.cancel(this)
        PermissionAudit.runAudit(this)
        Paths(this).ensure()
        val page = design.page(MainActivity::class.java, getString(R.string.nav_overview), maxWidth = 1040)
        page.addView(buildHero())

        heat = design.banner(Tone.Warning, Icon.Thermometer, getString(R.string.home_warm_title),
            getString(R.string.home_warm_body))
        heat.view.visibility = View.GONE
        page.addView(heat.view)

        page.addView(design.header(getString(R.string.home_vitals)))
        battery = design.gaugeTile(Icon.Battery, getString(R.string.home_battery))
        temperature = design.gaugeTile(Icon.Thermometer, getString(R.string.home_temperature))
        cpu = design.gaugeTile(Icon.Cpu, getString(R.string.home_cpu))
        memory = design.gaugeTile(Icon.Memory, getString(R.string.home_memory))
        storage = design.gaugeTile(Icon.Storage, getString(R.string.home_storage))
        network = design.gaugeTile(Icon.Network, getString(R.string.home_network), ring = false)
        design.grid(page, listOf(battery, temperature, cpu, memory, storage, network).map { it.view })

        services = design.group(page, getString(R.string.home_services))
        servicesEmpty = design.state(Icon.Server, getString(R.string.home_no_services),
            getString(R.string.home_no_services_body), tone = Tone.Neutral)
        servicesEmpty.layoutParams = design.lp()
        page.addView(servicesEmpty)
        val logs = design.group(page)
        logs.item(design.listRow(Icon.Logs, getString(R.string.home_service_logs), getString(R.string.home_service_logs_body)) { showLogs() }.view)
        (logs.layoutParams as LinearLayout.LayoutParams).topMargin = design.dp(Space.SM)

        page.addView(design.header(getString(R.string.home_quick_actions)))
        design.grid(page, listOf(
            design.actionTile(Icon.Tune, getString(R.string.home_control_panel), getString(R.string.home_control_panel_body)) { DashboardActivity.open(this, "overview") },
            design.actionTile(Icon.Folder, getString(R.string.home_files), getString(R.string.home_files_body), tone = Tone.Primary) { DashboardActivity.open(this, "files") },
            design.actionTile(Icon.Sparkle, getString(R.string.home_ai), getString(R.string.home_ai_body)) { DashboardActivity.open(this, "ai") },
            design.actionTile(Icon.Layers, getString(R.string.home_deploys), getString(R.string.home_deploys_body)) { DashboardActivity.open(this, "deploys") },
            design.actionTile(Icon.Nodes, getString(R.string.home_phones), getString(R.string.home_phones_body)) { ClusterActivity.open(this) },
            design.actionTile(Icon.Camera, getString(R.string.home_camera), getString(R.string.home_camera_body)) { DashboardActivity.open(this, "camera") },
        ))
        val cameraGroup = design.group(page)
        camera = design.switchRow(Icon.Camera, getString(R.string.home_camera_toggle), getString(R.string.home_camera_toggle_body),
            CameraService.instance != null) { toggleCamera() }
        cameraGroup.item(camera.view)

        page.addView(design.header(getString(R.string.home_tools), getString(R.string.home_tools_body)))
        design.grid(page, listOf(
            design.actionTile(Icon.Dock, getString(R.string.home_dock), getString(R.string.home_dock_body), tone = Tone.Primary, action = { DockActivity.open(this) }),
            design.actionTile(Icon.Keypad, getString(R.string.home_macropads), getString(R.string.home_macropads_body), tone = Tone.Primary, action = { MacroPadActivity.open(this) }),
        ))
        val notifChannel = design.group(page)
        notifChannel.item(design.listRow(Icon.Bell, getString(R.string.settings_notif_channel),
            getString(R.string.settings_notif_channel_body), Trailing.External) {
            UpdateNotifications.openChannelSettings(this)
        }.view)
        (notifChannel.layoutParams as LinearLayout.LayoutParams).topMargin = design.dp(Space.SM)

        // The maintainer's credit, visible without opening About: an unsigned app has no profile otherwise.
        page.addView(design.text(getString(R.string.home_credit, getString(R.string.settings_maintainer)),
            TypeStyle.BodySmall, p.onSurfaceVariant).apply {
            gravity = android.view.Gravity.CENTER
            setPadding(0, design.dp(Space.LG), 0, design.dp(Space.SM))
        })

        if (savedInstanceState == null) design.enter(page)
        refresh()
    }

    private fun buildHero(): LinearLayout {
        // Hero background with a subtle gradient that responds to server state
        heroBg = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(p.surfaceHigh, p.surfaceContainer)
        ).apply { cornerRadius = design.dpf(Shape.LG.toFloat()) }

        hero = design.column().apply {
            background = heroBg
            setPadding(design.dp(Space.LG), design.dp(Space.LG), design.dp(Space.LG), design.dp(Space.LG))
            layoutParams = design.lp()
            // Subtle elevation for depth
            if (Build.VERSION.SDK_INT >= 21) elevation = design.dpf(1f)
        }

        // Add a decorative accent line at the top that changes with server state
        val accentLine = View(this).apply {
            layoutParams = design.lp(-1, design.dp(3))
            background = design.shape(p.primary, Shape.FULL)
            alpha = 0f // Will animate in when server starts
        }
        hero.addView(accentLine, 0)

        val state = design.column()
        val top = design.row().apply { gravity = Gravity.TOP }
        status = design.pill(getString(R.string.home_offline), Tone.Neutral)
        top.addView(status.view, design.lp(-2, -2))
        val name = runCatching { android.provider.Settings.Global.getString(contentResolver, android.provider.Settings.Global.DEVICE_NAME) }.getOrNull()
            ?.takeIf { it.isNotBlank() } ?: "${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL}"
        phone = design.text(name, TypeStyle.BodySmall, p.onSurfaceVariant).apply {
            maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; tooltipText = name
            gravity = android.view.Gravity.END
        }
        top.addView(phone, design.lp(0, -2, 1f, start = Space.SM))
        state.addView(top)

        val control = design.row().apply { gravity = Gravity.CENTER_VERTICAL }
        summary = design.text("", TypeStyle.BodyMedium, p.onSurfaceVariant).apply {
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        control.addView(summary, design.lp(0, -2, 1f, end = Space.SM))
        toggle = design.button(getString(R.string.home_start_server), ButtonKind.Filled, Icon.Power, compact = true) { onToggle() }
        control.addView(toggle, design.lp(-2, -2))
        state.addView(control, design.lp(top = Space.SM))

        // The address opens the dashboard; the related actions stay together below it.
        connectBg = design.shape(p.alpha(p.onSurface, 0.05f), Shape.MD)
        connect = design.column().apply { background = connectBg }
        val line = design.row().apply {
            minimumHeight = design.dp(48)
            setPadding(design.dp(Space.MD), design.dp(Space.SM), design.dp(Space.MD), design.dp(Space.SM))
            background = design.ripple(null, design.shape(Color.WHITE, Shape.MD))
            isClickable = true; isFocusable = true
            design.role(this, "android.widget.Button")
            setOnClickListener { DashboardActivity.open(this@MainActivity, "overview") }
        }
        val words = design.column()
        connectLabel = design.text(getString(R.string.home_open_dashboard), TypeStyle.LabelMedium, p.onSurfaceVariant)
        url = design.text("", TypeStyle.TitleSmall)
        words.addView(connectLabel); words.addView(url)
        line.addView(words, design.lp(0, -2, 1f))
        val openIcon = design.icon(Icon.OpenExternal, p.onSurfaceVariant, 18)
        heroIcons += openIcon
        line.addView(openIcon, design.lp(design.dp(18), design.dp(18), start = Space.SM))
        connect.addView(line)
        val actions = design.row().apply { setPadding(design.dp(Space.XS), 0, design.dp(Space.XS), design.dp(Space.XS)) }
        actions.addView(design.button(getString(R.string.common_copy), ButtonKind.Text, compact = true) {
            dashboardUrl()?.let { design.copy(getString(R.string.home_dashboard_address), it) }
        }, design.lp(0, -2, 1f))
        actions.addView(design.button(getString(R.string.home_share), ButtonKind.Text, compact = true) { share() }, design.lp(0, -2, 1f))
        actions.addView(design.button(getString(R.string.common_password), ButtonKind.Text, compact = true) { showCredentials() }, design.lp(0, -2, 1f))
        connect.addView(actions)
        noAddress = design.text(getString(R.string.home_connect_wifi), TypeStyle.BodyMedium, p.onSurfaceVariant)
        heroTexts += url
        val connection = design.column().apply { addView(connect); addView(noAddress) }
        if (resources.configuration.screenWidthDp >= (if (design.largeFont) 720 else 600)) {
            val panes = design.row().apply { gravity = android.view.Gravity.TOP }
            panes.addView(state, design.lp(0, -2, 1f, end = Space.MD))
            panes.addView(connection, design.lp(0, -2, 1f))
            hero.addView(panes)
        } else {
            hero.addView(state)
            hero.addView(connection, design.lp(top = Space.SM))
        }
        return hero
    }

    private fun dashboardUrl(): String? = Device.localIps().firstOrNull()?.let { "http://$it:${cfg.dashboardPort}" }

    private fun share() {
        val address = dashboardUrl() ?: return design.snackbar(getString(R.string.home_connect_wifi_share))
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"; putExtra(Intent.EXTRA_TEXT, getString(R.string.home_share_text, address))
        }, getString(R.string.home_share_title)))
    }

    private fun onToggle() {
        if (ServerService.active) {
            design.confirm(getString(R.string.home_stop_title), getString(R.string.home_stop_body),
                getString(R.string.home_stop_server), destructive = true) {
                ServerService.stop(this); design.haptic(toggle, Haptic.Confirm)
                ui.postDelayed(::refresh, 300)
            }
        } else {
            design.haptic(toggle, Haptic.Confirm)
            ServerService.start(this); ui.postDelayed(::refresh, 300)
        }
    }

    private fun showCredentials() {
        val s = design.sheet(getString(R.string.home_dashboard_login), getString(R.string.home_dashboard_login_body))
        val field = design.field(s.body, getString(R.string.common_password), cfg.dashboardPassword, secret = true)
        field.edit.isFocusable = false; field.edit.isLongClickable = false
        val row = FlowLayout(this, design.dp(Space.SM), 0)
        row.addView(design.button(getString(R.string.home_copy_password), ButtonKind.Tonal, Icon.Copy) { design.copy(getString(R.string.common_password), cfg.dashboardPassword, sensitive = true, host = s.frame) })
        row.addView(design.button(getString(R.string.common_change), ButtonKind.Text) { s.close(); startActivity(Intent(this, SettingsActivity::class.java)) }, design.lp(-2, -2))
        s.body.addView(row, design.lp(top = Space.LG))
        s.done()
        s.show()
    }

    private fun showLogs() {
        val daemons = ServerService.supervisor?.daemons.orEmpty()
        if (daemons.isEmpty()) { logSheet(getString(R.string.home_service_logs), null); return }
        val options = listOf(getString(R.string.home_logs_all) to null as String?) + daemons.map { serviceName(it.spec.name) to null }
        design.choose(getString(R.string.home_service_logs), options, -1, getString(R.string.home_logs_choose)) { index ->
            logSheet(options[index].first, if (index == 0) null else daemons[index - 1].spec.name)
        }
    }

    /** The recent output of [service], or of all services when null. */
    private fun logSheet(title: String, service: String?) {
        val daemons = ServerService.supervisor?.daemons.orEmpty().filter { service == null || it.spec.name == service }
        val output = daemons.flatMap { d -> d.log.tail(if (service == null) 40 else 120).map { if (service == null) "[${d.spec.name}] $it" else it } }
            .joinToString("\n").ifEmpty { getString(R.string.home_no_activity) }
        val s = design.sheet(title)
        s.body.addView(logBox(output), design.lp(top = Space.SM))
        val r = design.row()
        r.addView(design.button(getString(R.string.common_copy), ButtonKind.Tonal, Icon.Copy) { design.copy(getString(R.string.logs), output, host = s.frame) })
        s.body.addView(r, design.lp(top = Space.MD))
        s.done(); s.show()
    }

    private fun logBox(output: String) = design.text(output, TypeStyle.BodySmall, p.onSurfaceVariant).apply {
        typeface = Typeface.MONOSPACE; textSize = 11.5f; setTextIsSelectable(true)
        background = design.shape(p.surfaceHighest, Shape.MD)
        setPadding(design.dp(Space.MD), design.dp(Space.MD), design.dp(Space.MD), design.dp(Space.MD))
    }

    private fun serviceSheet(name: String) {
        val d = ServerService.supervisor?.daemons?.firstOrNull { it.spec.name == name } ?: return
        val s = design.sheet(serviceName(name))
        val (label, tone) = stateOf(d)
        s.body.addView(design.pill(label, tone).view, design.lp(-2, -2, top = Space.XS))
        if (d.restarts > 0) s.body.addView(design.text(resources.getQuantityString(R.plurals.home_restarted_since, d.restarts, d.restarts),
            TypeStyle.BodyMedium, p.onSurfaceVariant), design.lp(top = Space.MD))
        s.body.addView(design.text(getString(R.string.home_recent_output), TypeStyle.TitleSmall), design.lp(top = Space.LG, bottom = Space.SM))
        s.body.addView(logBox(d.log.tail(60).joinToString("\n").ifEmpty { getString(R.string.home_no_output) }))
        // Per-service start/stop beside the restart below, through the same
        // ServiceControlCore decision and persistence as the dashboard actions.
        // Stop asks first, naming the service and the after-restart consequence.
        val svcActions = FlowLayout(this, design.dp(Space.SM), 0)
        svcActions.addView(design.button(getString(R.string.apps_service_start_action), ButtonKind.Tonal) {
            if (runServiceAction(name, ServiceControlCore.Action.START)) s.close()
        })
        svcActions.addView(design.button(getString(R.string.apps_service_stop_action), ButtonKind.DangerText) {
            design.confirm(
                getString(R.string.home_service_stop_title, serviceName(name)),
                getString(R.string.home_service_stop_body),
                getString(R.string.apps_service_stop_action),
                destructive = true,
            ) {
                if (runServiceAction(name, ServiceControlCore.Action.STOP)) s.close()
            }
        })
        s.body.addView(svcActions, design.lp(top = Space.LG))
        s.actions(getString(R.string.common_restart), ButtonKind.Tonal, getString(R.string.common_close)) {
            runServiceAction(name, ServiceControlCore.Action.RESTART)
        }
        s.show()
    }

    /**
     * Runs one per-service action through the one service-control decision, like
     * AppsActivity's toggles: APP surface, the daemon's state as the signal.
     * Protection is known by construction on this phone — cfg.protectedServices
     * is the same store the server itself enforces — so no loopback fetch and
     * no protection-expired deny here. This sheet cannot ask for the service
     * password, so a protected service fails closed with the named reason
     * instead of running password-less (start/stop/restart it from the app's
     * Manage sheet or the dashboard). Already-running/stopped and
     * not-running/unknown-state denies keep the dashboard's fall-through to the
     * idempotent executions below, which mirror Dashboard's start/stop/restart
     * persistence exactly (servicesStopped, wake-gateway unregister on stop,
     * re-enable + server restart when a switched-off module is started).
     * Returns true when the action ran (the sheet may close).
     */
    private fun runServiceAction(name: String, action: ServiceControlCore.Action): Boolean {
        val live = ServerService.supervisor?.daemons?.firstOrNull { it.spec.name == name }
        val decision = live?.let { d ->
            ServiceControlCore.decide(ServiceControlCore.Input(
                service = name,
                state = ServiceControlCore.parseState(d.state.name),
                action = action,
                surface = ServiceControlCore.Surface.APP,
                protectedService = name in cfg.protectedServices,
                protectionKnown = true,
                daemonPresent = true,
                stoppedByUser = name in cfg.servicesStopped,
            ))
        }
        val compatDeny = decision != null && decision.reason in setOf(
            ServiceControlCore.REASON_NOT_RUNNING,
            ServiceControlCore.REASON_UNKNOWN_STATE,
            ServiceControlCore.REASON_ALREADY_RUNNING,
            ServiceControlCore.REASON_ALREADY_STOPPED,
        )
        if (decision != null && !compatDeny && !decision.allowed) {
            design.snackbar(getString(R.string.apps_service_failed, serviceName(name), decision.reason), long = true)
            return false
        }
        when (action) {
            ServiceControlCore.Action.START -> {
                cfg.servicesStopped = cfg.servicesStopped - name
                val d = live
                if (d == null) {
                    val app = catalog.firstOrNull { it.id == name }
                        ?: catalog.firstOrNull { name in it.serviceNames }
                    if (app == null || !Apps(this, Paths(this)).isInstalled(app)) {
                        design.snackbar(getString(R.string.apps_service_failed, serviceName(name), ServiceControlCore.REASON_NOT_INSTALLED), long = true)
                        return false
                    }
                    cfg.setDisabled(app.id, false)
                    ServerService.restart(this)
                } else d.startNow()
                design.snackbar(getString(R.string.apps_service_started, serviceName(name)))
            }
            ServiceControlCore.Action.STOP -> {
                val d = live ?: run {
                    design.snackbar(getString(R.string.apps_service_failed, serviceName(name), ServiceControlCore.REASON_NOT_RUNNING), long = true)
                    return false
                }
                cfg.servicesStopped = cfg.servicesStopped + name
                catalog.firstOrNull { name in it.serviceNames }?.let { app ->
                    if (app.port > 0) ModuleWakeGateway.unregister(app.port)
                }
                d.stopNow()
                design.snackbar(getString(R.string.apps_service_stopped_done, serviceName(name)))
            }
            ServiceControlCore.Action.RESTART -> {
                live?.restart()
                design.snackbar(getString(R.string.home_restarting, serviceName(name)))
            }
            // Module on/off belongs to the module switch (Apps/Manage), not this sheet.
            ServiceControlCore.Action.TOGGLE -> Unit
        }
        return true
    }

    // --- notification permission priming ----------------------------------------------------

    /**
     * Asks for POST_NOTIFICATIONS only after the priming sheet explains why. Granted needs
     * nothing; a permanent denial (asked before, and the system no longer offers a rationale)
     * keeps the old cold behaviour exactly — the platform answers at once without a dialog.
     * A "Not now" (or any dismissal of the sheet without Continue) is remembered per
     * versionCode, so the sheet does not nag on every launch; the next version asks again.
     * State elsewhere still comes only from real detection — tapping Continue never fakes a grant.
     */
    private fun maybeRequestNotificationPermission() {
        if (Build.VERSION.SDK_INT < 33) return
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return
        val prefs = getSharedPreferences(NOTIF_PRIMING_PREFS, MODE_PRIVATE)
        val permanentlyDenied = prefs.getBoolean(NOTIF_PRIMING_REQUESTED, false) &&
            !shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)
        if (permanentlyDenied) {
            requestNotificationPermissionNow(prefs)
            return
        }
        val versionCode = currentVersionCode()
        if (prefs.getInt(NOTIF_PRIMING_DISMISSED_VERSION, -1) == versionCode) return
        showNotificationPriming(prefs, versionCode)
    }

    /** Fires the system request; records that we asked, so a permanent denial is detectable later. */
    private fun requestNotificationPermissionNow(prefs: SharedPreferences) {
        prefs.edit().putBoolean(NOTIF_PRIMING_REQUESTED, true).apply()
        requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
    }

    private fun showNotificationPriming(prefs: SharedPreferences, versionCode: Int) {
        var proceeded = false
        val s = design.sheet(getString(R.string.notif_priming_title), getString(R.string.notif_priming_body))
        // Any dismissal without Continue (Not now, scrim, back, drag) defers for this version;
        // Continue clears the flag first, and a denial there is remembered in the result handler.
        s.onClosed = {
            if (!proceeded) prefs.edit().putInt(NOTIF_PRIMING_DISMISSED_VERSION, versionCode).apply()
        }
        s.actions(getString(R.string.notif_priming_continue), ButtonKind.Filled, getString(R.string.notif_priming_not_now)) {
            proceeded = true
            requestNotificationPermissionNow(prefs)
            true
        }
        s.show()
    }

    private fun currentVersionCode(): Int = runCatching {
        packageManager.getPackageInfo(packageName, 0).longVersionCode.toInt()
    }.getOrDefault(0)

    private fun toggleCamera() {
        if (CameraService.instance != null) CameraService.stop(this)
        else if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) armCamera()
        else requestPermissions(arrayOf(Manifest.permission.CAMERA), 2)
        ui.postDelayed(::refresh, 400)
    }

    private fun armCamera() {
        cfg.cameraEnabled = true
        try {
            CameraService.arm(this)
            // The camera works without the microphone; ask for it separately so a denied
            // microphone never blocks photos, the live view or announcements.
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
                requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 3)
        } catch (e: Exception) { design.snackbar(getString(R.string.home_camera_error, e.message.orEmpty()), long = true) }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        when (requestCode) {
            1 -> {
                // POST_NOTIFICATIONS, asked for from the priming sheet. A denial is remembered
                // for this version so the sheet does not nag on every launch; a later version
                // asks again. Nothing here fakes a grant — detection stays the only truth.
                if (grantResults.firstOrNull() != PackageManager.PERMISSION_GRANTED) {
                    getSharedPreferences(NOTIF_PRIMING_PREFS, MODE_PRIVATE).edit()
                        .putInt(NOTIF_PRIMING_DISMISSED_VERSION, currentVersionCode()).apply()
                }
            }
            2 -> {
                if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) armCamera()
                else design.snackbar(getString(R.string.home_camera_permission), getString(R.string.common_settings), long = true) {
                    startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:$packageName")))
                }
                refresh()
            }
            3 -> if (grantResults.firstOrNull() != PackageManager.PERMISSION_GRANTED)
                design.snackbar(getString(R.string.home_camera_mic_later), long = true)
        }
    }

    override fun onResumeUnlocked() {
        // Notification priming runs here, after the app lock, once per instance: the sheet
        // must never flash behind the lock screen or stack on every resume.
        if (!notifPrimingChecked) {
            notifPrimingChecked = true
            maybeRequestNotificationPermission()
        }
        // A quick check for a new release whenever the app comes to the foreground.
        runCatching { Updater.triggerCheck(this, "start") }
        // Holding the screen on is opt-in (Settings → Display); otherwise it times out as usual.
        if (cfg.keepScreenOn) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        lastTouch = SystemClock.elapsedRealtime()
        exitStandby()
        ui.removeCallbacks(tick); ui.post(tick)
    }

    override fun onPause() {
        ui.removeCallbacks(tick)
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        super.onPause()
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        lastTouch = SystemClock.elapsedRealtime()
        if (ev.actionMasked == MotionEvent.ACTION_DOWN && standby != null) {
            // The tap that wakes the view up shouldn't also press whatever is under it.
            swallowGesture = true
            exitStandby()
        }
        if (swallowGesture) {
            if (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) swallowGesture = false
            return true
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        lastTouch = SystemClock.elapsedRealtime()
        return super.dispatchKeyEvent(event)
    }

    private fun checkStandby() {
        val now = SystemClock.elapsedRealtime()
        // Touches in a bottom sheet go to its own window; an open sheet counts as in use.
        if (design.openSheets > 0) lastTouch = now
        if (standby == null) {
            if (BurnIn.shouldStandby(cfg.burnInProtection, lastTouch, now, cfg.standbyMinutes)) enterStandby()
            return
        }
        val step = BurnIn.step(standbySince, now, cfg.burnInInterval)
        if (step != standbyStep) { standbyStep = step; drawStandby() }
    }

    /** A black screen with small, dim status text that moves every minute; a tap returns. */
    private fun enterStandby() {
        val root = findViewById<FrameLayout>(android.R.id.content) ?: return
        val overlay = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            isClickable = true; isFocusable = true
            contentDescription = getString(R.string.home_standby_description)
            setOnClickListener { exitStandby() }
        }
        val box = design.column().apply { tag = "box"; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS }
        box.addView(design.text("", TypeStyle.DisplaySmall, Palette.c("#6E6E6E")).apply { tag = "time"; typeface = Typeface.create(Typeface.SANS_SERIF, 300, false) })
        box.addView(design.text("", TypeStyle.BodyMedium, Palette.c("#555555")).apply { tag = "status" })
        overlay.addView(box, FrameLayout.LayoutParams(-2, -2))
        // What's underneath is invisible, so screen readers and keyboards mustn't reach it either.
        for (i in 0 until root.childCount) root.getChildAt(i).let {
            it.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            (it as? ViewGroup)?.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        }
        root.addView(overlay, FrameLayout.LayoutParams(-1, -1))
        overlay.requestFocus()
        standby = overlay
        standbySince = SystemClock.elapsedRealtime(); standbyStep = 0
        window.attributes = window.attributes.apply {
            screenBrightness = BurnIn.brightness(BurnIn.mode(cfg.burnInMode), cfg.burnInIntensity)
        }
        if (Build.VERSION.SDK_INT >= 30) window.insetsController?.let {
            it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            it.hide(WindowInsets.Type.systemBars())
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = window.decorView.systemUiVisibility or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_FULLSCREEN
        }
        if (Motion.enabled()) { overlay.alpha = 0f; overlay.animate().alpha(1f).setDuration(Motion.LONG).start() }
        overlay.post { drawStandby() }
    }

    private fun drawStandby() {
        val overlay = standby ?: return
        val box = overlay.findViewWithTag<View>("box") ?: return
        overlay.findViewWithTag<TextView>("time")?.setTextIfChanged(android.text.format.DateFormat.getTimeFormat(this).format(java.util.Date()))
        val sv = ServerService.supervisor
        val state = when {
            sv != null -> getString(R.string.home_server_online, sv.daemons.count { it.state == Supervisor.State.RUNNING })
            ServerService.active -> getString(R.string.home_server_starting)
            else -> getString(R.string.home_server_off)
        }
        overlay.findViewWithTag<TextView>("status")?.setTextIfChanged(listOf(state, lastBattery).filter { it.isNotEmpty() }.joinToString(" · "))
        if (overlay.width == 0) return
        box.measure(View.MeasureSpec.makeMeasureSpec(overlay.width, View.MeasureSpec.AT_MOST), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        if (!BurnIn.moves(BurnIn.mode(cfg.burnInMode))) {
            // Dim mode keeps the clock still and centred; only its brightness changes.
            box.translationX = (overlay.width - box.measuredWidth) / 2f
            box.translationY = (overlay.height - box.measuredHeight) / 2f
        } else {
            val margin = design.dp(BurnIn.amplitudeDp(cfg.burnInIntensity))
            val (x, y) = BurnIn.position(standbyStep, overlay.width - 2 * margin, overlay.height - 2 * margin, box.measuredWidth, box.measuredHeight)
            box.translationX = (x + margin).toFloat(); box.translationY = (y + margin).toFloat()
        }
    }

    private fun exitStandby() {
        val overlay = standby ?: return
        standby = null
        window.attributes = window.attributes.apply { screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE }
        if (Build.VERSION.SDK_INT >= 30) window.insetsController?.show(WindowInsets.Type.systemBars())
        else design.applyWindow() // back to the normal (non-immersive) flags
        val root = overlay.parent as? ViewGroup
        root?.removeView(overlay)
        if (root != null) for (i in 0 until root.childCount) root.getChildAt(i).let {
            it.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
            (it as? ViewGroup)?.descendantFocusability = ViewGroup.FOCUS_BEFORE_DESCENDANTS
        }
        lastTouch = SystemClock.elapsedRealtime()
        refresh(); sampleVitals()
    }
    override fun onDestroy() { worker.shutdownNow(); super.onDestroy() }

    private fun refresh() {
        val sv = ServerService.supervisor
        val daemons = sv?.daemons.orEmpty()
        val online = sv != null
        val running = daemons.count { it.state == Supervisor.State.RUNNING }
        val trouble = daemons.count { it.state == Supervisor.State.BACKOFF }
        when {
            online && trouble > 0 -> status.set(getString(R.string.home_needs_attention), Tone.Warning)
            online -> status.set(getString(R.string.home_online), Tone.Success)
            ServerService.active -> status.set(getString(R.string.state_starting), Tone.Warning)
            else -> status.set(getString(R.string.home_offline), Tone.Neutral)
        }
        summary.setTextIfChanged(when {
            online && daemons.isEmpty() -> getString(R.string.home_summary_none)
            online -> getString(R.string.home_summary_running, running, daemons.size) + if (trouble > 0) " · " + getString(R.string.home_summary_retrying, trouble) else ""
            ServerService.active -> getString(R.string.home_summary_preparing)
            else -> getString(R.string.home_summary_off)
        })
        toggle.setTextIfChanged(if (ServerService.active) getString(R.string.home_stop_server) else getString(R.string.home_start_server))
        paintHero(ServerService.active)

        val address = dashboardUrl()
        connect.setVisibleIfChanged(address != null)
        noAddress.setVisibleIfChanged(address == null)
        if (address != null) url.setTextIfChanged(address)
        if (camera.checked != (CameraService.instance != null)) camera.set(CameraService.instance != null)

        // Services: rebuild the rows only when the set of services changes.
        val names = daemons.map { it.spec.name }
        if (names != serviceRows.keys.toList()) {
            services.removeAllViews(); serviceRows.clear()
            for (d in daemons) {
                val row = design.listRow(iconFor(d.spec.name), serviceName(d.spec.name), null, Trailing.None) { serviceSheet(d.spec.name) }
                val pill = design.pill()
                row.end.addView(pill.view, design.lp(-2, -2, start = Space.SM))
                services.item(row.view)
                serviceRows[d.spec.name] = row to pill
            }
        }
        services.setVisibleIfChanged(daemons.isNotEmpty())
        servicesEmpty.setVisibleIfChanged(daemons.isEmpty())
        for (d in daemons) {
            val (row, pill) = serviceRows[d.spec.name] ?: continue
            val (label, tone) = stateOf(d)
            pill.set(label, tone)
            row.setSupporting(if (d.restarts > 0) resources.getQuantityString(R.plurals.home_restarts_short, d.restarts, d.restarts) else null)
        }
    }

    /** Colours the hero by server state: primary container when on, a neutral surface when off. */
    private fun paintHero(on: Boolean) {
        if (heroOnline == on) return
        val first = heroOnline == null
        heroOnline = on
        val bgStart = if (on) p.primaryContainer else p.surfaceHigh
        val bgEnd = if (on) p.primaryContainer else p.surfaceContainer
        val ink = if (on) p.onPrimaryContainer else p.onSurface
        val soft = if (on) p.alpha(p.onPrimaryContainer, 0.8f) else p.onSurfaceVariant
        fun apply(b: Int, i: Int, s: Int) {
            // Animate the gradient colors
            heroBg.setColors(intArrayOf(b, bgEnd))
            heroTexts.forEach { it.setTextColor(i) }
            summary.setTextColor(s); phone.setTextColor(s); connectLabel.setTextColor(s); noAddress.setTextColor(s)
            heroIcons.forEach { it.color = s }
        }
        if (first) apply(bgStart, ink, soft)
        else {
            val oldStart = if (!on) p.primaryContainer else p.surfaceHigh
            design.animateColor(oldStart, bgStart) { heroBg.setColors(intArrayOf(it, bgEnd)) }
            apply(bgStart, ink, soft)
        }
        // Animate the accent line
        val accentLine = hero.getChildAt(0)
        if (on && Motion.enabled()) {
            accentLine.alpha = 1f
            accentLine.animate().scaleX(1f).setDuration(Motion.LONG).setInterpolator(Motion.emphasized).start()
        } else if (!on && Motion.enabled()) {
            accentLine.animate().alpha(0f).scaleX(0f).setDuration(Motion.MEDIUM).setInterpolator(Motion.accelerate).start()
        } else {
            accentLine.alpha = if (on) 1f else 0f
        }
        connectBg.setColor(p.alpha(ink, 0.06f))
        if (on) toggle.paint(p.onPrimaryContainer, p.primaryContainer) else toggle.paint(ButtonKind.Filled)
        toggle.icon = if (on) Icon.Stop else Icon.Power
    }

    private fun sampleVitals() {
        if (sampling) return
        sampling = true
        try {
            worker.execute {
                val dev = Device(this)
                val m = runCatching { Metrics.sample(this) }.getOrNull()
                runOnUiThread {
                    sampling = false
                    if (!isFinishing && !isDestroyed) showVitals(dev, m)
                }
            }
        } catch (_: java.util.concurrent.RejectedExecutionException) { sampling = false }
    }

    private fun showVitals(dev: Device, m: org.json.JSONObject?) {
        val pct = dev.batteryPercent
        lastBattery = if (pct < 0) "" else if (dev.charging) getString(R.string.home_battery_level_charging, pct) else getString(R.string.home_battery_level, pct)
        battery.set(if (pct < 0) "—" else "$pct%", if (dev.charging) getString(R.string.home_charging) else getString(R.string.home_on_battery), if (pct < 0) 0f else pct / 100f,
            when { dev.charging -> Tone.Success; pct in 0..15 -> Tone.Error; pct in 16..30 -> Tone.Warning; else -> Tone.Primary },
            spoken = if (pct < 0) getString(R.string.common_unknown) else getString(R.string.home_battery_spoken, pct))
        val t = dev.batteryTempC
        val cpuTemp = m?.optDouble("cpuTemp")?.takeIf { !it.isNaN() }
        temperature.set(String.format(uiLocale, "%.0f °C", t), when {
            dev.hot -> getString(R.string.home_too_warm)
            cpuTemp != null -> getString(R.string.home_cpu_temperature, String.format(uiLocale, "%.0f", cpuTemp))
            else -> getString(R.string.home_battery)
        }, (t - 20f) / 30f, when { dev.hot -> Tone.Error; t >= 40f -> Tone.Warning; else -> Tone.Primary }, spoken = getString(R.string.home_temperature_spoken, String.format(uiLocale, "%.0f", t)))
        heat.view.setVisibleIfChanged(dev.hot)

        val load = m?.optDouble("cpu", 0.0) ?: 0.0
        val cores = m?.optInt("cores", Runtime.getRuntime().availableProcessors()) ?: Runtime.getRuntime().availableProcessors()
        cpu.set(String.format(uiLocale, "%.0f%%", load), getString(R.string.home_cores, cores), (load / 100).toFloat(), if (load >= 85) Tone.Warning else Tone.Primary,
            spoken = getString(R.string.home_load_spoken, String.format(uiLocale, "%.0f", load)))

        val ramUsed = 1f - dev.ramFreeMb.toFloat() / dev.ramTotalMb.coerceAtLeast(1)
        memory.set(gb(dev.ramFreeMb), getString(R.string.home_free_of, gb(dev.ramTotalMb, 0)), ramUsed, if (ramUsed >= 0.9f) Tone.Warning else Tone.Primary)
        val diskUsed = 1f - dev.storageFreeMb.toFloat() / dev.storageTotalMb.coerceAtLeast(1)
        storage.set(gb(dev.storageFreeMb), getString(R.string.home_free_of, gb(dev.storageTotalMb, 0)), diskUsed,
            when { diskUsed >= 0.95f -> Tone.Error; diskUsed >= 0.85f -> Tone.Warning; else -> Tone.Primary })
        val rx = m?.optLong("rxBps", 0) ?: 0
        val tx = m?.optLong("txBps", 0) ?: 0
        network.set("↓ ${rate(rx)}", "↑ ${rate(tx)}", null, Tone.Primary, spoken = getString(R.string.home_network_spoken, rate(rx), rate(tx)))
    }

    /** The language this screen is in, for numbers; services and logs keep the phone's own locale. */
    private val uiLocale get() = resources.configuration.locales[0]

    private fun gb(mb: Long, decimals: Int = 1) =
        if (decimals == 0) String.format(uiLocale, "%.0f GB", mb / 1024.0) else String.format(uiLocale, "%.1f GB", mb / 1024.0)

    private fun rate(bps: Long) = when {
        bps >= 1_000_000 -> String.format(uiLocale, "%.1f MB/s", bps / 1_000_000.0)
        bps >= 1_000 -> String.format(uiLocale, "%.0f KB/s", bps / 1_000.0)
        else -> "$bps B/s"
    }

    private fun stateOf(d: Supervisor.Daemon): Pair<String, Tone> = when (d.state) {
        Supervisor.State.RUNNING -> getString(R.string.state_running) to Tone.Success
        Supervisor.State.STARTING -> getString(R.string.state_starting) to Tone.Primary
        Supervisor.State.STOPPED -> getString(R.string.state_stopped) to Tone.Neutral
        Supervisor.State.BACKOFF -> getString(R.string.state_retrying) to Tone.Error
    }

    private fun iconFor(name: String) = when (name) {
        "sshd" -> Icon.Terminal
        "caddy" -> Icon.Globe
        "cloudflared" -> Icon.Cloud
        "tailscaled" -> Icon.Nodes
        "ai-llama" -> Icon.Sparkle
        else -> Icon.Apps
    }

    private val catalog by lazy { runCatching { Apps(this, Paths(this)).catalog }.getOrDefault(emptyList()) }

    /** What people call a service: app names from the catalog, not supervisor ids like "qbittorrent". */
    private fun serviceName(name: String): String {
        when (name) {
            "sshd" -> return getString(R.string.service_ssh)
            "caddy" -> return getString(R.string.service_web)
            "cloudflared" -> return getString(R.string.service_cloudflare)
            "tailscaled" -> return getString(R.string.service_tailscale)
            "ai-llama" -> return getString(R.string.service_ai)
        }
        catalog.firstOrNull { it.id == name }?.let { return it.name }
        // An app with several processes: "seerr-server" is the app itself, the rest are its helpers.
        catalog.firstOrNull { a -> a.services.isNotEmpty() && name.startsWith("${a.id}-") }?.let { a ->
            val part = name.removePrefix("${a.id}-")
            return if (part == "server") a.name else "${a.name} · $part"
        }
        if (name.startsWith("deploy-")) return getString(R.string.home_service_site, name.removePrefix("deploy-"))
        return name.replaceFirstChar { it.uppercase() }
    }

    private companion object {
        const val NOTIF_PRIMING_PREFS = "notif_priming"
        const val NOTIF_PRIMING_DISMISSED_VERSION = "notifPrimingDismissedVersion"
        const val NOTIF_PRIMING_REQUESTED = "notifRequestedBefore"
    }
}