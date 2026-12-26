package dev.phoneserver

import android.content.Intent
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.widget.CheckBox
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/** Phone settings, grouped by topic; edits happen in bottom sheets and apply when saved. */
class SettingsActivity : MobileActivity() {
    private lateinit var cfg: Config
    private val p get() = design.p
    private val ui = Handler(Looper.getMainLooper())

    private lateinit var keepOn: MobileUi.SwitchRow
    private lateinit var burnIn: MobileUi.SwitchRow
    private lateinit var burnInMode: MobileUi.ListRow
    private lateinit var burnInInterval: MobileUi.ListRow
    private lateinit var burnInIntensity: MobileUi.ListRow
    private lateinit var standbyAfter: MobileUi.ListRow
    private lateinit var autostart: MobileUi.SwitchRow
    private lateinit var silent: MobileUi.SwitchRow
    private lateinit var ssh: MobileUi.SwitchRow
    private lateinit var sshPort: MobileUi.ListRow
    private lateinit var web: MobileUi.SwitchRow
    private lateinit var tailscale: MobileUi.SwitchRow
    private lateinit var tunnel: MobileUi.ListRow
    private lateinit var repeater: MobileUi.SwitchRow
    private lateinit var repeaterInfo: MobileUi.ListRow
    private lateinit var dns: MobileUi.ListRow
    private lateinit var mcp: MobileUi.SwitchRow
    private lateinit var mcpWrite: MobileUi.SwitchRow
    private lateinit var mcpToken: MobileUi.ListRow
    private lateinit var lock: MobileUi.SwitchRow
    private lateinit var changePin: MobileUi.ListRow
    private var biometric: MobileUi.SwitchRow? = null
    private lateinit var lockAfter: MobileUi.ListRow
    private lateinit var background: MobileUi.ListRow
    private lateinit var backgroundPill: MobileUi.Pill
    private lateinit var serviceProtection: MobileUi.ListRow
    private lateinit var silentInstalls: MobileUi.ListRow
    private lateinit var updatesState: MobileUi.ListRow
    private lateinit var updatesAction: MobileUi.ListRow
    private lateinit var vaultEntries: MobileUi.ListRow
    private lateinit var backupCopy: MobileUi.ListRow
    @Volatile private var updatesLatestVersion: String? = null
    @Volatile private var updatesAvailable = false
    @Volatile private var updatesCleanReq = false

    // Last known GET /api/services-protection answer, shown on the protection row.
    @Volatile private var protectedServicesCache: Set<String> = emptySet()
    @Volatile private var servicePasswordRequired = false
    @Volatile private var protectionLoaded = false
    @Volatile private var protectionFetching = false

    /** Seconds before the app lock asks for the PIN again, in the order the sheet shows them. */
    private val lockTimes = listOf(0, 60, 300, 900)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        cfg = Config(this)
        val page = design.page(SettingsActivity::class.java, getString(R.string.nav_settings))

        // Language (applies to the phone app only; the web dashboard and help pages stay English)
        val language = design.group(page, getString(R.string.settings_language))
        language.item(design.listRow(Icon.Globe, getString(R.string.settings_language),
            getString(R.string.settings_language_body), value = languageName(cfg.language)) {
            val values = LocaleCore.offered
            val follows = if (LocaleCore.pinned(cfg.language)) null else
                getString(R.string.settings_language_follows, languageName(LocaleCore.effective(cfg.language, Locale.getDefault())))
            design.choose(getString(R.string.settings_language), values.map { languageName(it) to null },
                values.indexOf(cfg.language), follows) { i ->
                cfg.language = values[i]
                ui.postDelayed({ recreate() }, 180)
            }
        }.view)

        // Display
        val look = design.group(page, getString(R.string.settings_display))
        look.item(design.column().apply {
            setPadding(design.dp(Space.MD), design.dp(Space.SM), design.dp(Space.MD), design.dp(Space.SM))
            val head = design.row()
            head.addView(design.iconBadge(Icon.Contrast, sizeDp = 32), design.lp(design.dp(32), design.dp(32), end = Space.MD))
            val words = design.column()
            words.addView(design.text(getString(R.string.settings_theme), TypeStyle.BodyLarge))
            words.addView(design.text(getString(R.string.settings_theme_body), TypeStyle.BodyMedium, p.onSurfaceVariant))
            head.addView(words, design.lp(0, -2, 1f))
            addView(head)
            val values = listOf("system", "light", "dark", "oled")
            addView(design.segmented(listOf(getString(R.string.settings_theme_auto), getString(R.string.settings_theme_light),
                getString(R.string.settings_theme_dark), getString(R.string.settings_theme_oled)), values.indexOf(cfg.appearance).coerceAtLeast(0)) { i ->
                cfg.appearance = values[i]
                runCatching { UiPrefs(File(Paths(this@SettingsActivity).root, "ui-prefs.json")).syncThemeFromConfig(values[i]) }
                ui.postDelayed({ recreate() }, 180)
            }.view, design.lp(top = Space.SM))
        })
        if (Palette.dynamicAvailable()) look.item(design.switchRow(Icon.Swatch, getString(R.string.settings_wallpaper), getString(R.string.settings_wallpaper_body), cfg.dynamicColor) {
            cfg.dynamicColor = it; ui.postDelayed({ recreate() }, 250)
        }.view)
        keepOn = design.switchRow(Icon.Phone, getString(R.string.settings_keep_on), getString(R.string.settings_keep_on_body),
            cfg.keepScreenOn) { cfg.keepScreenOn = it }
        look.item(keepOn.view)
        burnIn = design.switchRow(Icon.Shield, getString(R.string.settings_burn_in), "", cfg.burnInProtection) { cfg.burnInProtection = it; bind() }
        look.item(burnIn.view)
        burnInMode = design.listRow(Icon.Contrast, getString(R.string.settings_burn_in_mode), getString(R.string.settings_burn_in_mode_body)) {
            val values = BurnIn.Mode.values().toList()
            design.choose(getString(R.string.settings_burn_in_mode), values.map { burnInModeName(it) to null },
                values.indexOf(BurnIn.mode(cfg.burnInMode))) { i -> cfg.burnInMode = values[i].name.lowercase(); bind() }
        }
        look.item(burnInMode.view)
        burnInInterval = design.listRow(Icon.Clock, getString(R.string.settings_burn_in_interval), getString(R.string.settings_burn_in_interval_body)) {
            design.choose(getString(R.string.settings_burn_in_interval), BurnIn.INTERVALS.map { getString(R.string.settings_minutes_short, it) to null },
                BurnIn.INTERVALS.indexOf(cfg.burnInInterval)) { i -> cfg.burnInInterval = BurnIn.INTERVALS[i]; bind() }
        }
        look.item(burnInInterval.view)
        burnInIntensity = design.listRow(Icon.Bolt, getString(R.string.settings_burn_in_intensity), getString(R.string.settings_burn_in_intensity_body)) {
            design.choose(getString(R.string.settings_burn_in_intensity), BurnIn.INTENSITIES.map { "$it" to null },
                BurnIn.INTENSITIES.indexOf(cfg.burnInIntensity)) { i -> cfg.burnInIntensity = BurnIn.INTENSITIES[i]; bind() }
        }
        look.item(burnInIntensity.view)
        standbyAfter = design.listRow(Icon.Clock, getString(R.string.settings_standby), getString(R.string.settings_standby_body)) {
            design.choose(getString(R.string.settings_standby), BurnIn.MINUTES.map { getString(R.string.settings_minutes_short, it) to null },
                BurnIn.MINUTES.indexOf(cfg.standbyMinutes)) { i -> cfg.standbyMinutes = BurnIn.MINUTES[i]; bind() }
        }
        look.item(standbyAfter.view)
        page.addView(design.text(getString(R.string.settings_burn_in_note),
            TypeStyle.BodySmall, p.onSurfaceVariant), design.lp(top = Space.SM, start = Space.LG, end = Space.LG))
        page.addView(design.text(getString(R.string.settings_dock_note),
            TypeStyle.BodySmall, p.onSurfaceVariant), design.lp(top = Space.SM, start = Space.LG, end = Space.LG))

        // Server
        val server = design.group(page, getString(R.string.settings_server))
        autostart = design.switchRow(Icon.Power, getString(R.string.settings_start_on_boot), getString(R.string.settings_start_on_boot_body), cfg.autostart) {
            cfg.autostart = it
            if (it) BootWatchdog.schedule(this) else BootWatchdog.cancel(this)
        }
        server.item(autostart.view)
        silent = design.switchRow(Icon.VolumeMute, getString(R.string.settings_silent_mode), getString(R.string.settings_silent_mode_body), cfg.silentMode) {
            cfg.silentMode = it
        }
        server.item(silent.view)
        server.item(design.listRow(Icon.Download, getString(R.string.settings_update), getString(R.string.settings_update_body)) {
            design.snackbar(getString(R.string.settings_update_checking))
            Thread {
                val err = Updater.installLatest(this)
                runOnUiThread { design.snackbar(err ?: getString(R.string.settings_update_started)) }
            }.apply { isDaemon = true }.start()
        }.view)

        // App updates: epoch-aware state + primary action, mirroring the dashboard panel.
        val updates = design.group(page, getString(R.string.settings_updates), getString(R.string.settings_updates_body))
        updatesState = design.listRow(Icon.Download, getString(R.string.settings_updates_status), getString(R.string.settings_update_checking), Trailing.None, value = "…")
        updates.item(updatesState.view)
        updatesAction = design.listRow(Icon.Download, getString(R.string.settings_updates_check), null, Trailing.None) { onUpdatesAction() }
        updates.item(updatesAction.view)

        // Control & cluster: one section for precise control of this phone and the whole cluster
        val control = design.group(page, getString(R.string.settings_control), getString(R.string.settings_control_body))
        control.item(design.listRow(Icon.Battery, getString(R.string.settings_phone_control), getString(R.string.settings_phone_control_body), Trailing.External) {
            DashboardActivity.open(this, "phone")
        }.view)
        control.item(design.listRow(Icon.Nodes, getString(R.string.settings_cluster), getString(R.string.settings_cluster_body), Trailing.External) {
            DashboardActivity.open(this, "cluster")
        }.view)
        control.item(design.column().apply {
            setPadding(design.dp(Space.MD), design.dp(Space.SM), design.dp(Space.MD), design.dp(Space.SM))
            val head = design.row()
            head.addView(design.iconBadge(Icon.Tune, sizeDp = 32), design.lp(design.dp(32), design.dp(32), end = Space.MD))
            val words = design.column()
            words.addView(design.text(getString(R.string.settings_edition), TypeStyle.BodyLarge))
            words.addView(design.text(getString(R.string.settings_edition_body), TypeStyle.BodyMedium, p.onSurfaceVariant))
            head.addView(words, design.lp(0, -2, 1f))
            addView(head)
            val modes = listOf(EditionCore.FULL, EditionCore.LITE)
            addView(design.segmented(listOf(getString(R.string.settings_edition_full), getString(R.string.settings_edition_lite)),
                modes.indexOf(cfg.editionMode).coerceAtLeast(0)) { i ->
                val mode = modes[i]
                if (mode != cfg.editionMode) {
                    cfg.editionMode = mode
                    Thread {
                        val r = Cluster.instance?.setEdition(mode)
                        runOnUiThread {
                            design.snackbar(getString(R.string.settings_edition_done, mode, r?.optInt("applied") ?: 0))
                            recreate()
                        }
                    }.apply { isDaemon = true }.start()
                }
            }.view, design.lp(top = Space.SM))
        })

        // Services & connections
        val services = design.group(page, getString(R.string.settings_services), getString(R.string.settings_services_body))
        ssh = design.switchRow(Icon.Terminal, getString(R.string.service_ssh), "", cfg.sshEnabled) { cfg.sshEnabled = it; applyServices() }
        services.item(ssh.view)
        sshPort = design.listRow(Icon.Plug, getString(R.string.settings_ssh_port), getString(R.string.settings_ssh_port_body)) { editSshPort() }
        services.item(sshPort.view)
        services.item(design.listRow(Icon.Terminal, getString(R.string.settings_terminal), getString(R.string.settings_terminal_body), Trailing.External) {
            DashboardActivity.open(this, "ssh")
        }.view)
        web = design.switchRow(Icon.Globe, getString(R.string.service_web), getString(R.string.settings_web_body, cfg.webPort), cfg.webEnabled) { cfg.webEnabled = it; applyServices() }
        services.item(web.view)
        tailscale = design.switchRow(Icon.Nodes, getString(R.string.service_tailscale), getString(R.string.settings_tailscale_body), cfg.tailscaleEnabled) { cfg.tailscaleEnabled = it; applyServices() }
        services.item(tailscale.view)
        services.item(design.listRow(Icon.Key, getString(R.string.settings_tailscale_setup), getString(R.string.settings_tailscale_setup_body)) { editTailscale() }.view)
        repeater = design.switchRow(Icon.Wifi, getString(R.string.settings_repeater), "", cfg.repeaterEnabled) { setRepeater(it) }
        services.item(repeater.view)
        repeaterInfo = design.listRow(Icon.Key, getString(R.string.settings_repeater_network), getString(R.string.settings_repeater_network_body)) { repeaterSheet() }
        services.item(repeaterInfo.view)
        tunnel = design.listRow(Icon.Cloud, getString(R.string.service_cloudflare), getString(R.string.settings_tunnel_body)) { editTunnel() }
        services.item(tunnel.view)
        dns = design.listRow(Icon.Server, getString(R.string.settings_dns), getString(R.string.settings_dns_body)) { editDns() }
        services.item(dns.view)
        services.item(design.listRow(Icon.Nodes, getString(R.string.settings_cluster), getString(R.string.settings_cluster_body), Trailing.External) {
            DashboardActivity.open(this, "cluster")
        }.view)
        services.item(design.listRow(Icon.Tune, getString(R.string.settings_all_modules), getString(R.string.settings_all_modules_body), Trailing.External) {
            DashboardActivity.open(this, "modules")
        }.view)

        // Services protection: designated daemons need the service password to start or stop
        val protection = design.group(page, getString(R.string.settings_service_protection))
        serviceProtection = design.listRow(Icon.Lock, getString(R.string.settings_service_protection),
            getString(R.string.settings_service_protection_body)) { serviceProtectionSheet() }
        protection.item(serviceProtection.view)

        // MCP server
        val ai = design.group(page, getString(R.string.settings_mcp), getString(R.string.settings_mcp_body))
        mcp = design.switchRow(Icon.Sparkle, getString(R.string.settings_mcp), "", cfg.mcpEnabled) { on ->
            cfg.mcpEnabled = on; Mcp.instance?.applySettingsFromNative(); bind()
            if (on) design.snackbar(getString(R.string.settings_mcp_on_snackbar), getString(R.string.settings_token)) { tokenSheet() }
        }
        ai.item(mcp.view)
        mcpWrite = design.switchRow(Icon.Shield, getString(R.string.settings_mcp_write), "", cfg.mcpAllowWrite) { cfg.mcpAllowWrite = it; Mcp.instance?.applySettingsFromNative(); bind() }
        ai.item(mcpWrite.view)
        mcpToken = design.listRow(Icon.Key, getString(R.string.settings_mcp_token), getString(R.string.settings_mcp_token_body)) { tokenSheet() }
        ai.item(mcpToken.view)
        ai.item(design.listRow(Icon.Sparkle, getString(R.string.settings_ai_center), getString(R.string.settings_ai_center_body), Trailing.External) {
            DashboardActivity.open(this, "ai")
        }.view)

        // Credential vault: saved module/tool passwords, encrypted on this phone.
        val vaultGroup = design.group(page, getString(R.string.settings_vault), getString(R.string.settings_vault_body))
        vaultEntries = design.listRow(Icon.Key, getString(R.string.settings_vault_entries), null) { vaultSheet() }
        vaultGroup.item(vaultEntries.view)
        vaultGroup.item(design.listRow(Icon.Key, getString(R.string.settings_vault_add), null) { addVaultSheet() }.view)

        // Backup & restore: the dashboard's whole-server backup, from the phone itself.
        val backupGroup = design.group(page, getString(R.string.settings_backup_title), getString(R.string.settings_backup_body))
        backupGroup.item(design.listRow(Icon.Download, getString(R.string.settings_backup_save), getString(R.string.settings_backup_save_body)) { startNativeBackup() }.view)
        backupCopy = design.listRow(Icon.Download, getString(R.string.settings_backup_downloads), null) { copyBackupToDownloads() }
        backupGroup.item(backupCopy.view)
        backupGroup.item(design.listRow(Icon.Refresh, getString(R.string.settings_backup_restore), null) { confirmNativeRestore() }.view)

        // App lock
        val security = design.group(page, getString(R.string.settings_app_lock), getString(R.string.settings_app_lock_body))
        lock = design.switchRow(Icon.Lock, getString(R.string.settings_pin_lock), getString(R.string.settings_pin_lock_body), AppLock.enabled(this)) { on -> if (on) setPin(change = false) else removePin() }
        security.item(lock.view)
        changePin = design.listRow(Icon.Key, getString(R.string.settings_change_pin), null) { setPin(change = true) }
        security.item(changePin.view)
        if (AppLock.biometricAvailable(this)) {
            biometric = design.switchRow(Icon.Fingerprint, getString(R.string.settings_biometric), getString(R.string.settings_biometric_body), AppLock.biometricEnabled(this)) {
                AppLock.setBiometricEnabled(this, it)
            }.also { security.item(it.view) }
        }
        lockAfter = design.listRow(Icon.Clock, getString(R.string.settings_lock_after), getString(R.string.settings_lock_after_body)) {
            val current = lockTimes.indexOf(AppLock.timeoutSeconds(this))
            design.choose(getString(R.string.settings_lock_after), lockTimes.map { lockLabel(it) to null }, current) { i ->
                AppLock.setTimeoutSeconds(this, lockTimes[i]); bind()
            }
        }
        security.item(lockAfter.view)

        // Access & security
        val access = design.group(page, getString(R.string.settings_access))
        access.item(design.listRow(Icon.Key, getString(R.string.settings_dashboard_password), getString(R.string.settings_dashboard_password_body)) { editPassword() }.view)
        access.item(design.listRow(Icon.Shield, getString(R.string.settings_ssh_keys), getString(R.string.settings_ssh_keys_body)) { editKeys() }.view)
        access.item(design.listRow(Icon.Terminal, getString(R.string.settings_terminal), getString(R.string.settings_terminal_body), Trailing.External) {
            DashboardActivity.open(this, "ssh")
        }.view)

        // Phone & permissions
        val phone = design.group(page, getString(R.string.settings_phone))
        background = design.listRow(Icon.Bolt, getString(R.string.settings_background), "") {
            val pm = getSystemService(PowerManager::class.java)
            val intent = if (pm.isIgnoringBatteryOptimizations(packageName)) Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                else Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))
            systemSettings(intent)
        }
        backgroundPill = design.pill()
        background.end.addView(backgroundPill.view, 0, design.lp(-2, -2, start = Space.SM))
        phone.item(background.view)
        phone.item(design.listRow(Icon.Bell, getString(R.string.settings_permissions), getString(R.string.settings_permissions_body), Trailing.External) {
            permissionsSheet()
        }.view)
        phone.item(design.listRow(Icon.Lock, getString(R.string.settings_admin),
            getString(if (PhoneAdmin.owner(this)) R.string.settings_admin_owner
            else if (PhoneAdmin.active(this)) R.string.settings_admin_active
            else R.string.settings_admin_inactive)) {
            if (PhoneAdmin.active(this)) systemSettings(Intent(Settings.ACTION_SECURITY_SETTINGS))
            else startActivity(PhoneAdmin.activation(this))
        }.view)
        silentInstalls = design.listRow(Icon.Download, getString(R.string.settings_silent_installs),
            getString(R.string.settings_silent_installs_body)) { silentInstallsSheet() }
        phone.item(silentInstalls.view)
        phone.item(design.listRow(Icon.Folder, getString(R.string.settings_storage), getString(R.string.settings_storage_body), Trailing.External) { Storage.requestAccess(this) }.view)
        if (Build.VERSION.SDK_INT >= 31) phone.item(design.listRow(Icon.Info, getString(R.string.settings_phantom), getString(R.string.settings_phantom_body)) {
            val s = design.sheet(getString(R.string.settings_phantom), getString(R.string.settings_phantom_sheet_body))
            s.body.addView(design.text(getString(R.string.phantom_tip), TypeStyle.BodyMedium, p.onSurfaceVariant).apply {
                setTextIsSelectable(true); background = design.shape(p.surfaceHighest, Shape.MD)
                setPadding(design.dp(Space.MD), design.dp(Space.MD), design.dp(Space.MD), design.dp(Space.MD))
            }, design.lp(top = Space.SM))
            s.done(); s.show()
        }.view)

        // About
        val about = design.group(page, getString(R.string.settings_about))
        about.item(design.listRow(Icon.Download, getString(R.string.settings_updates), getString(R.string.settings_updates_body), Trailing.External) { DashboardActivity.open(this, "updates") }.view)
        // The maintainer's credit: the app has no signed-in user, so say plainly whose work this is.
        about.item(design.listRow(Icon.Star, getString(R.string.settings_maintainer), getString(R.string.settings_maintained_by), Trailing.None).view)
        about.item(design.listRow(Icon.Cloud, getString(R.string.settings_maintainer), getString(R.string.settings_published_by), Trailing.None).view)
        val version = packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()
        page.addView(design.text(getString(R.string.settings_version, version), TypeStyle.BodySmall, p.onSurfaceVariant).apply {
            gravity = android.view.Gravity.CENTER
        }, design.lp(top = Space.MD))

        bind()
        if (savedInstanceState == null) design.enter(page)
    }

    override fun onResumeUnlocked() {
        bind()
        refreshProtectionState()
    }

    /** Shows the current values; settings can also change from the web dashboard. */
    /** Epoch-aware update state for the Updates section; the primary row follows it. */
    private fun refreshUpdates(force: Boolean = false) {
        Thread {
            val j = runCatching { Updater.json(this, force) }.getOrNull()
            runOnUiThread {
                if (j == null) {
                    updatesState.setSupporting(getString(R.string.settings_updates_failed))
                    updatesAction.setTitle(getString(R.string.settings_updates_check))
                    return@runOnUiThread
                }
                val version = j.optString("version")
                val latest = j.optJSONObject("latest")?.optString("version").orEmpty()
                updatesLatestVersion = latest.takeIf { it.isNotEmpty() }
                updatesAvailable = j.optBoolean("available")
                updatesCleanReq = j.optBoolean("cleanInstallRequired")
                updatesState.setValue(latest.ifEmpty { "—" })
                val state = when {
                    updatesCleanReq -> getString(R.string.settings_updates_clean_body)
                    updatesAvailable -> getString(R.string.settings_updates_available, latest)
                    else -> getString(R.string.settings_updates_current)
                }
                updatesState.setSupporting(state + " · " + getString(
                    R.string.settings_updates_state_body, version, latest.ifEmpty { "—" },
                    j.optString("epoch", "—"), j.optString("latestEpoch", "—")))
                updatesAction.setTitle(when {
                    updatesCleanReq && updatesLatestVersion != null -> getString(R.string.settings_updates_download_package)
                    updatesAvailable -> getString(R.string.settings_updates_download_install, latest)
                    else -> getString(R.string.settings_updates_check)
                })
            }
        }.apply { isDaemon = true }.start()
    }

    private fun onUpdatesAction() {
        val latest = updatesLatestVersion
        when {
            updatesCleanReq && !latest.isNullOrEmpty() -> {
                // Cross-epoch: no in-place update exists; hand the user the clean
                // package file itself (installing it is the trial's uninstall step).
                runCatching {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(
                        "https://github.com/mecheri-abdellatif-dz/phone-server/releases/download/v$latest/phone-server-$latest-arm64-v8a.apk")))
                }.onFailure { design.snackbar(getString(R.string.common_something_wrong)) }
            }
            updatesAvailable -> {
                design.snackbar(getString(R.string.settings_update_checking))
                Thread {
                    val err = Updater.installLatest(this)
                    runOnUiThread {
                        design.snackbar(err ?: getString(R.string.settings_update_started))
                        refreshUpdates()
                    }
                }.apply { isDaemon = true }.start()
            }
            else -> {
                design.snackbar(getString(R.string.settings_update_checking))
                refreshUpdates(force = true)
            }
        }
    }

    // --- credential vault -----------------------------------------------------------

    private fun vaultSheet() {
        val entries = CredentialVault(this).entries()
        val s = design.sheet(getString(R.string.settings_vault_entries))
        if (entries.isEmpty()) {
            s.body.addView(design.text(getString(R.string.settings_vault_empty), TypeStyle.BodyMedium, p.onSurfaceVariant), design.lp(top = Space.MD))
        }
        for (meta in entries) {
            val id = meta.optString("id")
            val title = meta.optString("label").ifEmpty { id }
            val supporting = listOf(meta.optString("module"), meta.optString("username")).filter { it.isNotEmpty() }.joinToString(" · ")
            val row = design.listRow(Icon.Key, title, supporting.ifEmpty { null }, Trailing.None) {
                s.close()
                revealVaultEntry(id, title)
            }
            s.body.addView(row.view, design.lp(top = Space.SM))
        }
        s.done()
        s.show()
    }

    private fun revealVaultEntry(id: String, title: String) {
        val pw = CredentialVault(this).reveal(id) ?: run {
            design.snackbar(getString(R.string.settings_vault_empty))
            return
        }
        val s = design.sheet(title)
        val field = design.field(s.body, getString(R.string.common_password), pw, secret = true, mono = true)
        field.edit.isFocusable = false; field.edit.isLongClickable = false
        val actions = FlowLayout(this, design.dp(Space.SM), 0)
        actions.addView(design.button(getString(R.string.common_copy), ButtonKind.Tonal, Icon.Copy) { design.copy(title, pw, sensitive = true, host = s.frame) })
        actions.addView(design.button(getString(R.string.settings_vault_delete), ButtonKind.DangerText) {
            design.confirm(
                getString(R.string.settings_vault_delete_title, title),
                getString(R.string.settings_vault_delete_body),
                getString(R.string.settings_vault_delete),
                destructive = true,
            ) {
                CredentialVault(this).delete(id)
                design.snackbar(getString(R.string.settings_vault_deleted))
                bind()
            }
        })
        s.body.addView(actions, design.lp(top = Space.LG))
        s.done()
        s.show()
    }

    private fun addVaultSheet() {
        val s = design.sheet(getString(R.string.settings_vault_add))
        val module = design.field(s.body, getString(R.string.settings_vault_module), "")
        val label = design.field(s.body, getString(R.string.settings_vault_label), "")
        val username = design.field(s.body, getString(R.string.settings_vault_username), "")
        val password = design.field(s.body, getString(R.string.common_password), "", secret = true, mono = true)
        s.actions(getString(R.string.settings_vault_add), ButtonKind.Filled, getString(R.string.common_cancel)) {
            val pw = password.edit.text.toString()
            if (pw.isEmpty()) {
                design.snackbar(getString(R.string.settings_vault_password_required), long = true)
                return@actions false
            }
            val vault = CredentialVault(this)
            val base = (label.edit.text.toString().trim().ifEmpty { module.edit.text.toString().trim() }
                .lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-')).ifEmpty { "credential" }
            val taken = vault.entries().map { it.optString("id") }.toSet()
            var id = base; var n = 2
            while (id in taken) id = "$base-${n++}"
            vault.set(id, module.edit.text.toString().trim(), label.edit.text.toString().trim(), username.edit.text.toString().trim(), pw)
            design.snackbar(getString(R.string.settings_vault_saved))
            bind()
            true
        }
        s.show()
    }

    // --- backup & restore -----------------------------------------------------------

    private fun startNativeBackup() {
        val paths = Paths(this)
        val err = BackupJob.start(this, Apps(this, paths), cfg, Alpine(this, paths), paths)
        design.snackbar(err ?: getString(R.string.settings_backup_started), long = err != null)
        if (err == null) bind()
    }

    private fun copyBackupToDownloads() {
        val f = BackupJob.file(this)
        if (!f.isFile) {
            design.snackbar(getString(R.string.settings_backup_not_ready))
            return
        }
        Thread {
            val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmm", java.util.Locale.US).format(java.util.Date())
            val path = BackupTransfer.toDownloads(this, f, "phone-server-backup-$stamp.psbackup")
            runOnUiThread {
                design.snackbar(if (path != null) getString(R.string.settings_backup_saved_to, path) else getString(R.string.common_something_wrong), long = true)
                bind()
            }
        }.apply { isDaemon = true }.start()
    }

    private fun confirmNativeRestore() {
        design.confirm(
            getString(R.string.settings_backup_restore_title),
            getString(R.string.settings_backup_restore_body),
            getString(R.string.settings_backup_restore),
            destructive = true,
        ) {
            runCatching {
                startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), REQUEST_BACKUP_PICK)
            }.onFailure { design.snackbar(getString(R.string.common_something_wrong)) }
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_BACKUP_PICK || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        Thread {
            val missing = runCatching {
                val f = File(cacheDir, "native-restore.psbackup")
                contentResolver.openInputStream(uri)?.use { input -> f.outputStream().use { input.copyTo(it) } }
                    ?: throw java.io.IOException("unreadable")
                val manifest = f.inputStream().use { AppArchive.peekManifest(it) }
                ServerService.restoreBackup(this, f)
                listOf("settings", "modules").filter { it !in BackupCore.selection(manifest) }
            }.getOrElse { e ->
                runOnUiThread { design.snackbar(e.message ?: getString(R.string.common_something_wrong), long = true) }
                return@Thread
            }
            runOnUiThread {
                design.snackbar(
                    if (missing.isNotEmpty()) getString(R.string.settings_backup_restore_missing)
                    else getString(R.string.settings_backup_restore_queued), long = true)
            }
        }.apply { isDaemon = true }.start()
    }

    private fun bind() {
        refreshUpdates()
        keepOn.set(cfg.keepScreenOn, animate = false)
        burnIn.set(cfg.burnInProtection, animate = false)
        burnIn.row.setSupporting(if (cfg.burnInProtection) getString(R.string.settings_burn_in_on_body)
            else getString(R.string.settings_burn_in_off_body))
        val burnMode = BurnIn.mode(cfg.burnInMode)
        burnInMode.setValue(burnInModeName(burnMode))
        burnInMode.setVisible(cfg.burnInProtection)
        burnInInterval.setVisible(cfg.burnInProtection && BurnIn.moves(burnMode))
        burnInInterval.setValue(getString(R.string.settings_minutes_short, cfg.burnInInterval))
        burnInIntensity.setVisible(cfg.burnInProtection)
        burnInIntensity.setValue(cfg.burnInIntensity.toString())
        standbyAfter.setVisible(cfg.burnInProtection)
        standbyAfter.setValue(getString(R.string.settings_minutes_short, cfg.standbyMinutes))
        autostart.set(cfg.autostart, animate = false)
        silent.set(cfg.silentMode, animate = false)
        ssh.set(cfg.sshEnabled, animate = false)
        ssh.row.setSupporting(getString(R.string.settings_ssh_support, cfg.sshPort))
        sshPort.setValue(cfg.sshPort.toString())
        web.set(cfg.webEnabled, animate = false)
        tailscale.set(cfg.tailscaleEnabled, animate = false)
        val rep = WifiRepeater.get(this).json()
        repeater.set(cfg.repeaterEnabled, animate = false)
        repeater.row.setSupporting(when (rep.getString("state")) {
            "running" -> getString(R.string.settings_repeater_on, rep.getJSONObject("network").getString("name"), rep.getJSONObject("clients").getInt("count"))
            "off" -> getString(R.string.settings_repeater_off_body)
            else -> rep.getString("message").ifEmpty { getString(R.string.settings_starting) }
        })
        repeaterInfo.setVisible(cfg.repeaterEnabled)
        tunnel.setValue(if (cfg.tunnelToken.isNotEmpty()) getString(R.string.settings_tunnel_connected) else getString(R.string.settings_tunnel_off))
        dns.setValue(cfg.appsDns.ifEmpty { getString(R.string.settings_automatic) })

        mcp.set(cfg.mcpEnabled, animate = false)
        val ip = Device.localIps().firstOrNull()
        mcp.row.setSupporting(if (!cfg.mcpEnabled) getString(R.string.settings_mcp_off_body) else if (ip != null) getString(R.string.settings_mcp_on_body, ip, cfg.dashboardPort) else getString(R.string.settings_mcp_no_ip))
        mcpWrite.set(cfg.mcpAllowWrite, animate = false)
        mcpWrite.setEnabled(cfg.mcpEnabled)
        mcpWrite.row.setSupporting(if (cfg.mcpAllowWrite) getString(R.string.settings_mcp_write_body) else getString(R.string.settings_mcp_readonly_body))
        mcpToken.setEnabled(cfg.mcpEnabled)
        vaultEntries.setValue(CredentialVault(this).count.toString())
        val backupFile = BackupJob.file(this)
        val backupReady = BackupJob.done && backupFile.isFile
        backupCopy.setValue(if (backupReady) getString(R.string.settings_backup_done_size, (backupFile.length() / (1024 * 1024)).toString()) else "—")
        backupCopy.setEnabled(backupReady)

        val locked = AppLock.enabled(this)
        lock.set(locked, animate = false)
        changePin.setVisible(locked)
        lockAfter.setVisible(locked)
        lockAfter.setValue(lockValue(AppLock.timeoutSeconds(this)))
        biometric?.let { it.row.setVisible(locked); it.set(AppLock.biometricEnabled(this), animate = false) }

        val allowed = getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)
        background.setSupporting(if (allowed) getString(R.string.settings_battery_ok) else getString(R.string.settings_battery_action))
        backgroundPill.set(if (allowed) getString(R.string.settings_allowed) else getString(R.string.settings_action_needed), if (allowed) Tone.Success else Tone.Warning)

        serviceProtection.setValue(when {
            !protectionLoaded -> ""
            protectedServicesCache.isEmpty() -> getString(R.string.settings_tunnel_off)
            else -> resources.getQuantityString(R.plurals.settings_service_protection_count,
                protectedServicesCache.size, protectedServicesCache.size)
        })
        silentInstalls.setSupporting(if (PhoneAdmin.owner(this)) getString(R.string.settings_admin_owner)
            else getString(R.string.settings_silent_installs_body))
    }

    /** A language preference as the label shown in Settings. */
    private fun languageName(pref: String): String = when (LocaleCore.normalize(pref)) {
        LocaleCore.ENGLISH -> getString(R.string.settings_language_english)
        LocaleCore.PORTUGUESE_BRAZIL -> getString(R.string.settings_language_portuguese)
        LocaleCore.ARABIC -> getString(R.string.settings_language_arabic)
        else -> getString(R.string.settings_language_system)
    }

    /** The standby protection mode in the user's language. */
    private fun burnInModeName(m: BurnIn.Mode): String = when (m) {
        BurnIn.Mode.MOVE -> getString(R.string.settings_burn_in_mode_move)
        BurnIn.Mode.DIM -> getString(R.string.settings_burn_in_mode_dim)
        BurnIn.Mode.MOVE_DIM -> getString(R.string.settings_burn_in_mode_both)
    }

    /** "Immediately" or "After 5 minutes", for the lock-after sheet. */
    private fun lockLabel(seconds: Int): String {
        if (seconds == 0) return getString(R.string.settings_lock_immediately)
        val minutes = seconds / 60
        return resources.getQuantityString(R.plurals.settings_lock_after_minutes, minutes, minutes)
    }

    /** The compact value shown on the lock-after row. */
    private fun lockValue(seconds: Int): String = when {
        seconds == 0 -> getString(R.string.settings_lock_immediately)
        seconds % 60 == 0 -> getString(R.string.settings_lock_minutes_value, seconds / 60)
        else -> getString(R.string.settings_lock_seconds_value, seconds)
    }

    private fun systemSettings(intent: Intent) {
        try { startActivity(intent) } catch (_: android.content.ActivityNotFoundException) {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }
    }

    private var repeaterPending = false

    private fun setRepeater(on: Boolean) {
        val r = WifiRepeater.get(this)
        if (on && !r.hasPermission()) {
            repeaterPending = true
            requestPermissions(arrayOf(WifiRepeater.permission()), REQUEST_REPEATER)
            return
        }
        applyRepeater(on)
    }

    private fun applyRepeater(on: Boolean) {
        val problem = WifiRepeater.get(this).setEnabled(on)
        if (problem != null) design.snackbar(problem)
        else if (on) design.snackbar(if (ServerService.active) getString(R.string.settings_repeater_creating) else getString(R.string.settings_repeater_on_snackbar))
        ui.postDelayed({ bind() }, 1500)
        bind()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQUEST_REPEATER || !repeaterPending) return
        repeaterPending = false
        if (grantResults.firstOrNull() == android.content.pm.PackageManager.PERMISSION_GRANTED) applyRepeater(true)
        else { repeater.set(false); design.snackbar(getString(R.string.settings_repeater_permission)) }
    }

    private fun repeaterSheet() {
        val j = WifiRepeater.get(this).json()
        val net = j.getJSONObject("network")
        val proxy = j.getJSONObject("proxy")
        val s = design.sheet(getString(R.string.settings_repeater_network), getString(R.string.settings_repeater_join))
        val text = getString(R.string.settings_repeater_details, net.getString("name"), net.getString("passphrase"),
            proxy.getString("http"), proxy.getString("socks"), proxy.getString("pac"))
        s.body.addView(design.text(text, TypeStyle.BodyMedium, p.onSurface).apply {
            setTextIsSelectable(true); background = design.shape(p.surfaceHighest, Shape.MD)
            setPadding(design.dp(Space.MD), design.dp(Space.MD), design.dp(Space.MD), design.dp(Space.MD))
        }, design.lp(top = Space.SM))
        s.done(); s.show()
    }

    private fun applyServices() { if (ServerService.active) ServerService.restart(this) }

    private fun saved(message: String = getString(R.string.common_saved)) = design.snackbar(if (ServerService.active) getString(R.string.common_saved_restarting, message) else message)

    /** A bottom sheet with fields; [save] returns true when the input was valid and applied. */
    private fun editor(title: String, subtitle: String?, action: String = getString(R.string.common_save), build: (MobileUi.Sheet) -> (() -> Boolean)) {
        val s = design.sheet(title, subtitle)
        val save = build(s)
        s.actions(action) { save() }
        s.show()
    }

    // --- services ---------------------------------------------------------------------------

    private fun editSshPort() = editor(getString(R.string.settings_ssh_port), getString(R.string.settings_ssh_port_sheet_body, DEFAULT_SSH)) { s ->
        val port = design.field(s.body, getString(R.string.settings_port), cfg.sshPort.toString(), numeric = true, supporting = getString(R.string.settings_port_support))
        val save: () -> Boolean = save@{
            port.error(null)
            val value = port.value.trim().toIntOrNull()
            if (value == null || !Config.validPort(value)) { port.error(getString(R.string.settings_port_error)); return@save false }
            if (value != cfg.sshPort) {
                if (!portFree(value) || Deploys(this, Paths(this)).usesPort(value)) { port.error(getString(R.string.settings_port_taken, value)); return@save false }
                cfg.sshPort = value
                if (cfg.sshEnabled && ServerService.active) ServerService.restart(this)
                design.snackbar(getString(R.string.settings_ssh_port_changed, value) + if (cfg.sshEnabled && ServerService.active) getString(R.string.settings_restarting_suffix) else ".")
            }
            bind(); true
        }
        save
    }

    private fun portFree(port: Int) = try { java.net.ServerSocket(port).close(); true } catch (_: java.io.IOException) { false }

    private fun editDns() = editor(getString(R.string.settings_dns),
        getString(R.string.settings_dns_sheet_body)) { s ->
        val field = design.field(s.body, getString(R.string.settings_dns_servers), cfg.appsDns, hint = getString(R.string.settings_automatic),
            supporting = getString(R.string.settings_dns_support))
        val presets = FlowLayout(this, design.dp(Space.SM), 0)
        listOf("Cloudflare" to "1.1.1.1, 1.0.0.1", "Google" to "8.8.8.8, 8.8.4.4", "Quad9" to "9.9.9.9, 149.112.112.112", getString(R.string.settings_automatic) to "").forEach { (name, value) ->
            presets.addView(design.chip(name, if (value.isEmpty()) Icon.Refresh else Icon.Server) { field.edit.setText(value); field.error(null) })
        }
        s.body.addView(presets, design.lp(top = Space.SM))
        val save: () -> Boolean = save@{
            field.error(null)
            val list = DnsConfig.parseCustom(field.value) ?: run { field.error(getString(R.string.settings_dns_error)); return@save false }
            cfg.appsDns = list.joinToString(", ")
            val ctx = applicationContext
            Thread({ runCatching { Alpine(ctx, Paths(ctx)).refresh() } }, "dns").start()
            design.snackbar(if (list.isEmpty()) getString(R.string.settings_dns_auto_saved) else getString(R.string.settings_dns_saved, cfg.appsDns))
            bind(); true
        }
        save
    }

    private fun editTunnel() = editor(getString(R.string.service_cloudflare), getString(R.string.settings_tunnel_sheet_body)) { s ->
        val token = design.field(s.body, getString(R.string.settings_tunnel_token), cfg.tunnelToken, secret = true, supporting = getString(R.string.settings_tunnel_support))
        val save: () -> Boolean = { token.value.trim().takeIf { it.isNotEmpty() }?.let { cfg.tunnelToken = it }; applyServices(); saved(if (cfg.tunnelToken.isEmpty()) getString(R.string.settings_tunnel_disconnected) else getString(R.string.settings_tunnel_saved)); bind(); true }
        save
    }

    private fun editTailscale() = editor(getString(R.string.settings_tailscale_setup), getString(R.string.settings_tailscale_sheet_body)) { s ->
        val host = design.field(s.body, getString(R.string.settings_device_name), cfg.tailscaleHostname)
        val key = design.field(s.body, getString(R.string.settings_auth_key), cfg.tailscaleAuthKey, secret = true)
        val save: () -> Boolean = {
            host.error(null)
            val value = host.value.trim().lowercase()
            if (!PhoneSettings.validHostname(value)) { host.error(getString(R.string.settings_hostname_error)); false }
            else { cfg.tailscaleHostname = value; key.value.trim().takeIf { it.isNotEmpty() }?.let { cfg.tailscaleAuthKey = it }; applyServices(); saved(); true }
        }
        save
    }

    // --- MCP --------------------------------------------------------------------------------

    private fun tokenSheet() {
        val s = design.sheet(getString(R.string.settings_mcp_token), getString(R.string.settings_mcp_token_sheet_body))
        val token = design.field(s.body, getString(R.string.settings_token), cfg.mcpToken, secret = true, mono = true)
        token.edit.isFocusable = false; token.edit.isLongClickable = false
        val ip = Device.localIps().firstOrNull()
        val endpoint = ip?.let { "http://$it:${cfg.dashboardPort}/mcp" }
        if (endpoint != null) {
            s.body.addView(design.text(getString(R.string.settings_endpoint), TypeStyle.LabelLarge, p.onSurfaceVariant), design.lp(top = Space.LG, start = 4))
            s.body.addView(design.text(endpoint, TypeStyle.BodyLarge).apply { setTextIsSelectable(true) }, design.lp(top = Space.XS, start = 4))
        }
        val actions = FlowLayout(this, design.dp(Space.SM), 0)
        actions.addView(design.button(getString(R.string.settings_copy_token), ButtonKind.Tonal, Icon.Copy) { design.copy(getString(R.string.settings_mcp_token), cfg.mcpToken, sensitive = true, host = s.frame) })
        if (endpoint != null) actions.addView(design.button(getString(R.string.settings_copy_endpoint), ButtonKind.Outlined, Icon.Copy) { design.copy(getString(R.string.settings_endpoint), endpoint, host = s.frame) })
        actions.addView(design.button(getString(R.string.settings_new_token), ButtonKind.DangerText, Icon.Refresh) {
            design.confirm(getString(R.string.settings_new_token_title), getString(R.string.settings_new_token_body), getString(R.string.settings_new_token), destructive = true) {
                cfg.mcpToken = McpCore.newToken()
                token.edit.setText(cfg.mcpToken)
                s.snackbar(getString(R.string.settings_new_token_made))
            }
        })
        s.body.addView(actions, design.lp(top = Space.LG))
        s.done()
        s.show()
    }

    // --- app lock ---------------------------------------------------------------------------

    private fun setPin(change: Boolean) {
        val s = design.sheet(if (change) getString(R.string.settings_change_pin) else getString(R.string.settings_set_pin), getString(R.string.settings_pin_sheet_body))
        val current = if (change) design.field(s.body, getString(R.string.settings_current_pin), "", secret = true, numeric = true) else null
        val pin = design.field(s.body, getString(R.string.settings_new_pin), "", secret = true, numeric = true)
        val again = design.field(s.body, getString(R.string.settings_confirm_pin), "", secret = true, numeric = true)
        var done = false
        s.actions(if (change) getString(R.string.settings_change_pin) else getString(R.string.settings_turn_on)) {
            listOfNotNull(current, pin, again).forEach { it.error(null) }
            val wait = AppLock.waitMs(this)
            when {
                current != null && wait > 0 -> { current.error(getString(R.string.settings_pin_wait, (wait + 999) / 1000)); false }
                current != null && !AppLock.tryPin(this, current.value) -> { current.error(getString(R.string.settings_wrong_pin)); current.edit.setText(""); false }
                !AppLockCore.validPin(pin.value) -> { pin.error(getString(R.string.settings_pin_format)); false }
                pin.value != again.value -> { again.error(getString(R.string.settings_pin_mismatch)); again.edit.setText(""); false }
                else -> {
                    AppLock.setPin(this, pin.value)
                    done = true
                    design.snackbar(if (change) getString(R.string.settings_pin_changed) else getString(R.string.settings_app_lock_on))
                    true
                }
            }
        }
        s.onClosed = { bind(); if (!done && !change) lock.set(false) }
        s.show()
    }

    private fun removePin() {
        val s = design.sheet(getString(R.string.settings_lock_off_title), getString(R.string.settings_lock_off_body))
        val pin = design.field(s.body, getString(R.string.settings_pin), "", secret = true, numeric = true)
        s.actions(getString(R.string.settings_turn_off), ButtonKind.Danger) {
            pin.error(null)
            val wait = AppLock.waitMs(this)
            when {
                wait > 0 -> { pin.error(getString(R.string.settings_pin_wait, (wait + 999) / 1000)); false }
                !AppLock.tryPin(this, pin.value) -> { pin.error(getString(R.string.settings_wrong_pin)); pin.edit.setText(""); false }
                else -> { AppLock.clearPin(this); design.snackbar(getString(R.string.settings_app_lock_off)); true }
            }
        }
        s.onClosed = { bind() }
        s.show()
    }

    // --- access -----------------------------------------------------------------------------

    private fun editPassword() = editor(getString(R.string.settings_dashboard_password), getString(R.string.settings_password_sheet_body)) { s ->
        val password = design.field(s.body, getString(R.string.settings_new_password), "", secret = true, supporting = getString(R.string.settings_password_support))
        val confirm = design.field(s.body, getString(R.string.settings_confirm_password), "", secret = true)
        val save: () -> Boolean = {
            listOf(password, confirm).forEach { it.error(null) }
            val value = password.value
            when {
                !PhoneSettings.validPassword(value) -> { password.error(getString(R.string.settings_password_error)); false }
                value != confirm.value -> { confirm.error(getString(R.string.settings_password_mismatch)); false }
                else -> { Dashboard.changePasswordFromPhone(this, value); design.snackbar(getString(R.string.settings_password_changed)); true }
            }
        }
        save
    }

    private fun editKeys() = editor(getString(R.string.settings_ssh_keys), getString(R.string.settings_ssh_keys_sheet_body)) { s ->
        val paths = Paths(this)
        val keys = design.field(s.body, getString(R.string.settings_authorized_keys), paths.authorizedKeys.takeIf { it.exists() }?.readText().orEmpty(),
            multiline = true, mono = true, hint = "ssh-ed25519 AAAA… you@laptop", supporting = getString(R.string.settings_keys_support))
        val save: () -> Boolean = save@{
            keys.error(null)
            val value = keys.value.trim()
            if (value.contains("PRIVATE KEY")) { keys.error(getString(R.string.settings_keys_private)); return@save false }
            paths.authorizedKeys.parentFile!!.mkdirs()
            val tmp = File(paths.authorizedKeys.path + ".phone.tmp")
            tmp.writeText(if (value.isEmpty()) "" else "$value\n")
            check(tmp.renameTo(paths.authorizedKeys)) { getString(R.string.settings_keys_error) }
            design.snackbar(getString(R.string.settings_keys_saved))
            true
        }
        save
    }

    // --- services protection ------------------------------------------------------------------

    /**
     * The daemon names offered in the protection sheet: the main daemons [Services] supervises,
     * whatever the supervisor is running now, services the user stopped, the currently protected
     * set, and the processes of installed modules (the same names the app lists services by).
     */
    private fun knownServiceNames(extra: Set<String>): List<String> {
        val main = listOf("sshd", "caddy", "cloudflared", "tailscaled", "ai-llama")
        val names = linkedSetOf<String>()
        names += main
        ServerService.supervisor?.daemons?.forEach { names += it.spec.name }
        names += cfg.servicesStopped
        names += extra
        runCatching {
            val paths = Paths(this)
            val installed = Apps(this, paths)
            installed.catalog.filter { installed.isInstalled(it) }.forEach { names += it.serviceNames }
        }
        return main.filter { it in names } + names.filter { it !in main }.sorted()
    }

    private fun parseProtection(o: JSONObject): Set<String> {
        val arr = o.optJSONArray("services") ?: JSONArray()
        return (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotEmpty() } }.toSet()
    }

    /** Refreshes the protection row's cached state from the server (best effort, off the UI thread). */
    private fun refreshProtectionState() {
        if (protectionFetching) return
        protectionFetching = true
        Thread({
            val result = runCatching { api("GET", "/api/services-protection") }
            protectionFetching = false
            result.onSuccess { o ->
                protectedServicesCache = parseProtection(o)
                servicePasswordRequired = o.optBoolean("required", false)
                protectionLoaded = true
                ui.post { bind() }
            }
        }, "service-protection-refresh").apply { isDaemon = true }.start()
    }

    /**
     * The protection editor: checkable daemon rows plus the service password fields, saved with
     * PUT /api/services-protection (current password required once protection is on, and the
     * service password itself on every save that protects services). Saving runs off the UI thread; the sheet
     * stays open on failure so the server's message can be shown on the field that caused it.
     */
    private fun serviceProtectionSheet() {
        val s = design.sheet(getString(R.string.settings_service_protection),
            getString(R.string.settings_service_protection_sheet_body))
        val status = design.text(getString(R.string.settings_service_protection_loading),
            TypeStyle.BodyMedium, p.onSurfaceVariant)
        s.body.addView(status, design.lp(top = Space.SM))
        val list = design.column()
        s.body.addView(list, design.lp(top = Space.XS))
        val checks = linkedMapOf<String, CheckBox>()
        val current = design.field(s.body, getString(R.string.settings_service_protection_current), "", secret = true)
        current.view.visibility = View.GONE
        val newPassword = design.field(s.body, getString(R.string.settings_service_protection_new), "", secret = true,
            supporting = getString(R.string.settings_service_protection_new_support))
        val confirm = design.field(s.body, getString(R.string.settings_confirm_password), "", secret = true)
        var ready = false
        var requiredNow = false
        var saving = false
        Thread({
            val fetched = runCatching { api("GET", "/api/services-protection") }
            val currentSet = fetched.getOrNull()?.let { parseProtection(it) } ?: emptySet()
            val required = fetched.getOrNull()?.optBoolean("required", false) ?: servicePasswordRequired
            val names = knownServiceNames(currentSet)
            ui.post {
                fetched.onSuccess { o ->
                    protectionLoaded = true
                    protectedServicesCache = currentSet
                    servicePasswordRequired = o.optBoolean("required", false)
                    status.visibility = View.GONE
                    bind()
                }
                fetched.onFailure { e ->
                    status.text = getString(R.string.settings_service_protection_load_error,
                        e.message ?: e.javaClass.simpleName)
                }
                requiredNow = required
                current.view.visibility = if (required) View.VISIBLE else View.GONE
                for (name in names) {
                    val check = CheckBox(this).apply {
                        text = name
                        with(design) { style(TypeStyle.BodyLarge) }
                        setTextColor(p.onSurface)
                        buttonTintList = ColorStateList(
                            arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                            intArrayOf(p.primary, p.onSurfaceVariant))
                        minHeight = design.dp(48)
                        setPadding(design.dp(Space.SM), design.dp(Space.SM), 0, design.dp(Space.SM))
                        isChecked = name in currentSet
                    }
                    checks[name] = check
                    list.addView(check, design.lp(top = Space.XXS))
                }
                ready = true
            }
        }, "service-protection-load").apply { isDaemon = true }.start()
        s.actions(getString(R.string.common_save)) {
            if (saving) false else {
                listOf(current, newPassword, confirm).forEach { it.error(null) }
                val selected = checks.filterValues { it.isChecked }.keys.toList()
                val currentValue = current.value
                val newValue = newPassword.value
                when {
                    !ready -> { s.snackbar(getString(R.string.settings_service_protection_loading)); false }
                    requiredNow && currentValue.isEmpty() -> {
                        current.error(getString(R.string.settings_service_protection_need_current)); false
                    }
                    // The server re-checks the password on every save that protects services.
                    selected.isNotEmpty() && newValue.isEmpty() -> {
                        newPassword.error(getString(R.string.settings_service_protection_need_password)); false
                    }
                    newValue.isNotEmpty() && !PhoneSettings.validPassword(newValue) -> {
                        newPassword.error(getString(R.string.settings_password_error)); false
                    }
                    newValue.isNotEmpty() && newValue != confirm.value -> {
                        confirm.error(getString(R.string.settings_password_mismatch)); false
                    }
                    else -> {
                        saving = true
                        val body = JSONObject().put("services", JSONArray(selected))
                        if (requiredNow) body.put("currentPassword", currentValue)
                        if (newValue.isNotEmpty() && selected.isNotEmpty()) body.put("password", newValue)
                        Thread({
                            val result = runCatching { api("PUT", "/api/services-protection", body) }
                            ui.post {
                                saving = false
                                result.onFailure { e ->
                                    val msg = e.message ?: e.javaClass.simpleName
                                    if (requiredNow) current.error(msg) else s.snackbar(msg)
                                }
                                result.onSuccess { o ->
                                    if (o.has("services")) {
                                        protectedServicesCache = parseProtection(o)
                                        servicePasswordRequired = o.optBoolean("required", requiredNow)
                                    } else {
                                        protectedServicesCache = selected.toSet()
                                        servicePasswordRequired =
                                            selected.isNotEmpty() && (requiredNow || newValue.isNotEmpty())
                                    }
                                    protectionLoaded = true
                                    s.close()
                                    design.snackbar(if (selected.isEmpty())
                                        getString(R.string.settings_service_protection_cleared)
                                        else getString(R.string.settings_service_protection_saved))
                                    bind()
                                }
                            }
                        }, "service-protection-save").apply { isDaemon = true }.start()
                        false // keep the sheet open until the server answers
                    }
                }
            }
        }
        s.show()
    }

    // --- silent installs guidance ---------------------------------------------------------------

    /**
     * Text-only guidance for unlocking silent installs (Device Owner enrollment or local ADB
     * pairing). Nothing is enrolled from here; the button opens the same system Device
     * administrator flow as the admin row above.
     */
    /** The Permissions Center on the phone: same matrix states and the exact screen per permission. */
    private fun permissionsSheet() {
        val s = design.sheet(getString(R.string.settings_permissions_center))
        s.body.addView(design.text(getString(R.string.settings_permissions_center_body), TypeStyle.BodyMedium, p.onSurfaceVariant),
            design.lp(top = Space.SM))
        for (item in PermissionCenter.items(this)) {
            if (item.state == PermissionCore.State.UNSUPPORTED) continue
            val state = getString(R.string.settings_permissions_state, item.state.name.lowercase().replace('_', ' '))
            val row = design.listRow(Icon.Shield, item.name.replace("android.permission.", ""), state) {
                if (item.state == PermissionCore.State.GRANTED) return@listRow
                if (item.runtime) PermissionCenter.requestRuntime(this, listOf(item.name))
                else PermissionCenter.openSettings(this, item.name)
            }
            s.body.addView(row.view, design.lp(top = Space.XS))
        }
        s.done(); s.show()
    }

    private fun silentInstallsSheet() {
        val s = design.sheet(getString(R.string.settings_silent_installs))
        s.body.addView(design.text(getString(R.string.settings_silent_installs_sheet_body),
            TypeStyle.BodyMedium, p.onSurfaceVariant).apply {
            setTextIsSelectable(true); background = design.shape(p.surfaceHighest, Shape.MD)
            setPadding(design.dp(Space.MD), design.dp(Space.SM), design.dp(Space.MD), design.dp(Space.SM))
        }, design.lp(top = Space.SM))
        val actions = FlowLayout(this, design.dp(Space.SM), 0)
        actions.addView(design.button(getString(R.string.settings_silent_installs_open_admin), ButtonKind.Tonal) {
            s.close()
            if (PhoneAdmin.active(this)) systemSettings(Intent(Settings.ACTION_SECURITY_SETTINGS))
            else startActivity(PhoneAdmin.activation(this))
        })
        s.body.addView(actions, design.lp(top = Space.LG))
        s.done(); s.show()
    }

    /** One call to the phone's own API over loopback, with this app's own dashboard session —
     *  the ClusterActivity pattern. A non-2xx answer throws with the server's error message. */
    private fun api(method: String, path: String, body: JSONObject? = null): JSONObject {
        val port = cfg.dashboardPort
        val conn = URL("http://127.0.0.1:$port$path").openConnection() as HttpURLConnection
        try {
            conn.requestMethod = method
            conn.connectTimeout = 8000
            conn.readTimeout = 30000
            Dashboard.sessionForPhone()?.let { conn.setRequestProperty("Cookie", it) }
            if (body != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                conn.outputStream.use { it.write(body.toString().toByteArray()) }
            }
            val code = conn.responseCode
            val text = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader()?.readText().orEmpty()
            val obj = runCatching { JSONObject(text) }.getOrNull()
                ?: throw IllegalStateException("HTTP $code")
            if (code !in 200..299) throw IllegalStateException(obj.optString("error").ifEmpty { "HTTP $code" })
            return obj
        } finally {
            conn.disconnect()
        }
    }

    private companion object {
        const val DEFAULT_SSH = Config.DEFAULT_SSH_PORT
        const val REQUEST_REPEATER = 77
        const val REQUEST_BACKUP_PICK = 72
    }

    override fun onDestroy() { ui.removeCallbacksAndMessages(null); super.onDestroy() }

}


