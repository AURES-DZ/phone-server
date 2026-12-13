package dev.phoneserver

import android.app.ActivityManager
import android.app.AppOpsManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.app.usage.UsageStats
import android.app.usage.UsageStatsManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.TimeUnit

/**
 * Phone Control Center — unified API for device management.
 * Sections: Overview, Apps, Permissions, Device, Automation.
 * All actions are honest about Android limits and use the deepest available path:
 * system API → Shizuku → Device Owner → system settings intent.
 */
class PhoneControl(private val ctx: Context) {

    private val pm: PackageManager = ctx.packageManager
    private val usageStatsManager = ctx.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
    private val appOpsManager = ctx.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
    private val powerManager = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
    private val device = Device(ctx)

    // --- Overview --------------------------------------------------------------

    fun overview(): JSONObject {
        val battery = Power.status(ctx)
        val metrics = Metrics.sample(ctx)
        val cpu = JSONObject().put("load", metrics.optDouble("cpu")).put("cores", metrics.optInt("cores"))
            .put("rxBps", metrics.optLong("rxBps")).put("txBps", metrics.optLong("txBps"))
        val memory = JSONObject().put("freeMb", device.ramFreeMb).put("totalMb", device.ramTotalMb)
        val storage = JSONObject().put("freeMb", device.storageFreeMb).put("totalMb", device.storageTotalMb)
        val uptimeS = device.uptimeS
        val charging = device.charging
        val profile = Config(ctx).powerProfile

        return JSONObject()
            .put("battery", battery)
            .put("thermal", metrics.optString("thermal"))
            .put("cpuTemp", metrics.opt("cpuTemp"))
            .put("cpu", cpu)
            .put("memory", memory)
            .put("storage", storage)
            .put("uptime", uptimeS)
            .put("charging", charging)
            .put("powerProfile", profile)
            .put("model", device.model)
            .put("android", device.android)
    }

    // --- Apps ------------------------------------------------------------------

    /** List installed apps with optional filter: all, recent, system, user */
    fun listApps(filter: String = "all", query: String = ""): JSONArray {
        val flags = PackageManager.GET_META_DATA or PackageManager.GET_PERMISSIONS
        val allApps = pm.getInstalledApplications(flags)
        val now = System.currentTimeMillis()
        val dayMs = TimeUnit.DAYS.toMillis(1)

        // Get usage stats for "recent" filter
        val usageMap = mutableMapOf<String, Long>()
        if (filter == "recent") {
            try {
                val stats = usageStatsManager.queryUsageStats(
                    UsageStatsManager.INTERVAL_DAILY, now - 7 * dayMs, now
                )
                stats?.forEach { usageMap[it.packageName] = it.lastTimeUsed }
            } catch (_: SecurityException) { /* no usage access */ }
        }

        val result = JSONArray()
        for (app in allApps) {
            val info = try { pm.getApplicationInfo(app.packageName, 0) } catch (_: PackageManager.NameNotFoundException) { continue }
            val pkgName = app.packageName
            val label = pm.getApplicationLabel(info).toString()
            val isSystem = (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0
            val isUpdatedSystem = (info.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
            val enabled = pm.getApplicationEnabledSetting(pkgName) != PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            val enabledState = pm.getApplicationEnabledSetting(pkgName)
            val disabled = enabledState == PackageManager.COMPONENT_ENABLED_STATE_DISABLED ||
                           enabledState == PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER ||
                           enabledState == PackageManager.COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED

            // Apply filter
            when (filter) {
                "system" -> if (!isSystem && !isUpdatedSystem) continue
                "user" -> if (isSystem || isUpdatedSystem) continue
                "recent" -> if (!usageMap.containsKey(pkgName)) continue
                "disabled" -> if (!disabled) continue
            }

            // Apply search query
            if (query.isNotBlank() && !label.contains(query, true) && !pkgName.contains(query, true)) continue

            val lastUsed = usageMap[pkgName] ?: 0L
            val size = try {
                val pkgInfo = pm.getPackageInfo(pkgName, 0)
                pkgInfo.applicationInfo?.sourceDir?.let { java.io.File(it).length() } ?: 0L
            } catch (_: Exception) { 0L }

            result.put(JSONObject()
                .put("package", pkgName)
                .put("label", label)
                .put("icon", pm.getApplicationIcon(info).toString())
                .put("system", isSystem || isUpdatedSystem)
                .put("enabled", enabled && !disabled)
                .put("disabled", disabled)
                .put("lastUsed", lastUsed)
                .put("size", size)
                .put("version", try { pm.getPackageInfo(pkgName, 0).versionName } catch (_: Exception) { "?" })
            )
        }
        return result
    }

    /** Open an app on the phone */
    fun openApp(packageName: String): Boolean {
        val intent = pm.getLaunchIntentForPackage(packageName)
        if (intent == null) return false
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(intent)
        return true
    }

    /** Force-stop an app (needs Shizuku for reliability) */
    fun stopApp(packageName: String): Pair<Boolean, String> {
        return ShizukuBridge.amForceStop(ctx, packageName)
    }

    /** Clear app cache (needs Shizuku) */
    fun clearCache(packageName: String): Pair<Boolean, String> {
        return ShizukuBridge.pmClearCache(ctx, packageName)
    }

    /** Enable/disable an app (needs Shizuku or Device Owner) */
    fun setEnabled(packageName: String, enable: Boolean): Pair<Boolean, String> {
        return ShizukuBridge.pmSetEnabled(ctx, packageName, enable)
    }

    /** Get app permissions */
    fun getAppPermissions(packageName: String): JSONArray {
        val perms = JSONArray()
        try {
            val info = pm.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
            val requested = info.requestedPermissions ?: arrayOf()
            val granted = info.requestedPermissionsFlags ?: intArrayOf()
            for (i in requested.indices) {
                val perm = requested[i]
                val flag = if (i < granted.size) granted[i] else 0
                val isGranted = (flag and PackageInfo.REQUESTED_PERMISSION_GRANTED) != 0
                perms.put(JSONObject()
                    .put("permission", perm)
                    .put("granted", isGranted)
                    .put("group", getPermissionGroup(perm))
                )
            }
        } catch (_: PackageManager.NameNotFoundException) {}
        return perms
    }

    /** Open app info screen in system settings */
    fun openAppInfo(packageName: String): Boolean {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
        intent.data = Uri.fromParts("package", packageName, null)
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            ctx.startActivity(intent)
            return true
        } catch (_: Exception) { return false }
    }

    /** Open app notifications settings */
    fun openAppNotifications(packageName: String): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            intent.putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try { ctx.startActivity(intent); return true } catch (_: Exception) {}
        }
        // Fallback for older Android
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
        intent.data = Uri.fromParts("package", packageName, null)
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try { ctx.startActivity(intent); return true } catch (_: Exception) { return false }
    }

    /** Open app battery usage settings */
    fun openAppBattery(packageName: String): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val intent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try { ctx.startActivity(intent); return true } catch (_: Exception) {}
        }
        return openAppInfo(packageName)
    }

    /** Open app storage settings */
    fun openAppStorage(packageName: String): Boolean {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
        intent.data = Uri.fromParts("package", packageName, null)
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try { ctx.startActivity(intent); return true } catch (_: Exception) { return false }
    }

    /** Uninstall an app (user apps only, shows system uninstall dialog) */
    fun uninstallApp(packageName: String): Pair<Boolean, String> {
        val info = try { pm.getApplicationInfo(packageName, 0) } catch (_: PackageManager.NameNotFoundException) {
            return Pair(false, "Package not found")
        }
        val isSystem = (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0
        if (isSystem) {
            return Pair(false, "System apps cannot be uninstalled. Use 'Disable' instead.")
        }
        val intent = Intent(Intent.ACTION_UNINSTALL_PACKAGE).setData(Uri.fromParts("package", packageName, null))
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            ctx.startActivity(intent)
            return Pair(true, "Uninstall dialog shown")
        } catch (_: Exception) {
            return Pair(false, "Failed to open uninstall dialog")
        }
    }

    /**
     * Installs an APK streamed from the dashboard through Android's PackageInstaller, so a 60 MB
     * upload is never held in memory. The system still shows its own confirmation screen — an app
     * cannot install silently without Device Owner. The session result comes back to
     * [InstallResultReceiver].
     */
    fun installApk(name: String, size: Long, write: (OutputStream) -> Unit): Pair<Boolean, String> {
        if (size <= 0L) return false to "The upload is empty"
        if (size > 300L * 1024 * 1024) return false to "The APK is larger than 300 MB"
        val pm = ctx.packageManager
        // Without this system switch Android fails the session at once with an opaque error;
        // say it plainly instead, and point at the "Allow installs" button.
        if (!pm.canRequestPackageInstalls())
            return false to "Allow “install unknown apps” for Phone Server first (the “Allow installs” button), then install again"
        return runCatching {
            val installer = pm.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                setSize(size)
                setAppLabel(name)
                // On Android 12+ the system may skip its own prompt when it is allowed to.
                if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
            val id = installer.createSession(params)
            try {
                installer.openSession(id).use { session ->
                    session.openWrite("base.apk", 0, size).use { out ->
                        val checked = ApkHeaderStream(out)
                        write(checked)
                        checked.flush()
                        session.fsync(out)
                    }
                    val intent = Intent(ctx, InstallResultReceiver::class.java)
                        .putExtra(InstallResultReceiver.EXTRA_NAME, name)
                    val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                        (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                    val pending = PendingIntent.getBroadcast(ctx, id, intent, flags)
                    session.commit(pending.intentSender)
                }
                true to "Android is asking you to confirm the install on the phone"
            } catch (e: Exception) {
                runCatching { installer.abandonSession(id) }
                throw e
            }
        }.getOrElse { false to (it.message ?: "Android refused to start the install") }
    }

    /** Opens the system screen that lets this app install APKs (needed once). */
    fun requestInstallPermission(): Boolean {
        val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val opened = runCatching { ctx.startActivity(intent); true }.getOrDefault(false)
        // Android 10+ blocks a background app from opening a screen itself; a notification can.
        if (!opened) notifyAllowInstalls(intent)
        return opened
    }

    private fun notifyAllowInstalls(intent: Intent) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(InstallResultReceiver.CHANNEL,
            ctx.getString(R.string.install_channel), NotificationManager.IMPORTANCE_HIGH))
        val tap = PendingIntent.getActivity(ctx, InstallResultReceiver.NOTIF_ALLOW, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        nm.notify(InstallResultReceiver.NOTIF_ALLOW, Notification.Builder(ctx, InstallResultReceiver.CHANNEL)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(ctx.getString(R.string.install_allow_title))
            .setContentText(ctx.getString(R.string.install_allow_text))
            .setContentIntent(tap).setAutoCancel(true).build())
    }

    // --- Permissions -----------------------------------------------------------

    /** Check if usage stats access is granted */
    fun hasUsageAccess(): Boolean {
        val ops = ctx.getSystemService(AppOpsManager::class.java)
        val mode = ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName)
        return mode == AppOpsManager.MODE_ALLOWED
    }

    /** Check if notification access is granted */
    fun hasNotificationAccess(): Boolean {
        val enabled = Settings.Secure.getString(ctx.contentResolver, "enabled_notification_listeners") ?: ""
        return enabled.contains(ctx.packageName)
    }

    /** Check Shizuku status */
    fun getShizukuStatus(): JSONObject {
        return ShizukuBridge.status(ctx)
    }

    /** Check Device Admin status */
    fun getDeviceAdminStatus(): JSONObject {
        return PhoneAdmin.status(ctx)
    }

    /** Check camera/mic permission */
    fun getCameraMicStatus(): JSONObject {
        return JSONObject()
            .put("camera", ctx.checkSelfPermission(android.Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
            .put("microphone", ctx.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
    }

    /** Check overlay permission */
    fun hasOverlayPermission(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            return Settings.canDrawOverlays(ctx)
        }
        return true // Pre-M always allowed
    }

    /** Check exact alarm permission */
    fun hasExactAlarmPermission(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return try {
                val method = PowerManager::class.java.getMethod("canScheduleExactAlarms")
                method.invoke(powerManager) as Boolean
            } catch (_: Exception) {
                true
            }
        }
        return true // Pre-S always allowed
    }

    /** Check battery optimization exemption */
    fun isIgnoringBatteryOptimizations(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            return powerManager.isIgnoringBatteryOptimizations(ctx.packageName)
        }
        return true
    }

    /** Request usage access */
    fun requestUsageAccess(): Boolean {
        val intent = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try { ctx.startActivity(intent); return true } catch (_: Exception) { return false }
    }

    /** Request notification access */
    fun requestNotificationAccess(): Boolean {
        val intent = Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS")
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try { ctx.startActivity(intent); return true } catch (_: Exception) { return false }
    }

    /** Request overlay permission */
    fun requestOverlayPermission(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${ctx.packageName}"))
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try { ctx.startActivity(intent); return true } catch (_: Exception) { return false }
        }
        return true
    }

    /** Request exact alarm permission */
    fun requestExactAlarmPermission(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${ctx.packageName}"))
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try { ctx.startActivity(intent); return true } catch (_: Exception) { return false }
        }
        return true
    }

    /** Request battery optimization exemption */
    fun requestBatteryExemption(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}"))
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try { ctx.startActivity(intent); return true } catch (_: Exception) { return false }
        }
        return true
    }

    /** Modify system settings (brightness, rotation and other Settings.System values without Shizuku). */
    fun hasWriteSettings(): Boolean = Settings.System.canWrite(ctx)

    fun requestModifySystemSettings(): Boolean = runCatching {
        ctx.startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:${ctx.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    }.getOrDefault(false)

    /** All files access is needed to browse /sdcard and write screenshots there on Android 11+. */
    fun hasAllFilesAccess(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.R || Environment.isExternalStorageManager()

    fun requestAllFilesAccess(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return true
        return runCatching {
            ctx.startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                Uri.parse("package:${ctx.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        }.getOrDefault(false)
    }

    /** A full-screen notification can wake the lock screen (Android 14+ makes it a special access). */
    fun hasFullScreenIntent(): Boolean {
        if (Build.VERSION.SDK_INT < 34) return true
        return runCatching {
            appOpsManager.unsafeCheckOpNoThrow("android:use_full_screen_intent", Process.myUid(), ctx.packageName) ==
                AppOpsManager.MODE_ALLOWED
        }.getOrDefault(true)
    }

    fun requestFullScreenIntent(): Boolean {
        if (Build.VERSION.SDK_INT < 34) return true
        return runCatching {
            ctx.startActivity(Intent("android.settings.MANAGE_APP_USE_FULL_SCREEN_INTENT",
                Uri.parse("package:${ctx.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        }.getOrDefault(false)
    }

    /** Do Not Disturb access, needed to change the interruption filter without Shizuku. */
    fun hasDndAccess(): Boolean = runCatching {
        ctx.getSystemService(NotificationManager::class.java).isNotificationPolicyAccessGranted
    }.getOrDefault(false)

    fun requestDndAccess(): Boolean = runCatching {
        ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    }.getOrDefault(false)

    /** Request autostart (OEM-specific) - posts notification with deep link */
    fun requestAutostart(): Pair<Boolean, String> {
        return Pair(true, Power.askBatteryExemption(ctx))
    }

    // --- Device Settings -------------------------------------------------------

    /** Toggle Wi-Fi (Shizuku when present, else open the panel). */
    fun setWifi(enabled: Boolean): Pair<Boolean, String> {
        if (ShizukuBridge.ready()) return ShizukuBridge.svcWifi(ctx, enabled)
        openPanel("android.settings.WIFI_SETTINGS")
        return true to "Opened the Wi-Fi settings"
    }

    /** Toggle mobile data (Shizuku when present, else open the panel). */
    fun setMobileData(enabled: Boolean): Pair<Boolean, String> {
        if (ShizukuBridge.ready()) return ShizukuBridge.svcData(ctx, enabled)
        openPanel("android.settings.DATA_USAGE_SETTINGS")
        return true to "Opened the mobile data settings"
    }

    /** Toggle Bluetooth (Shizuku when present, else open the panel). */
    fun setBluetooth(enabled: Boolean): Pair<Boolean, String> {
        if (ShizukuBridge.ready()) return ShizukuBridge.svcBluetooth(ctx, enabled)
        openPanel("android.settings.BLUETOOTH_SETTINGS")
        return true to "Opened the Bluetooth settings"
    }

    /** Toggle hotspot (Shizuku when present, else open the panel). */
    fun setHotspot(enabled: Boolean): Pair<Boolean, String> {
        if (ShizukuBridge.ready()) return ShizukuBridge.svcHotspot(ctx, enabled)
        openPanel("android.settings.TETHER_SETTINGS")
        return true to "Opened the hotspot settings"
    }

    /** Toggle airplane mode (Shizuku when present, else open the panel). */
    fun setAirplaneMode(enabled: Boolean): Pair<Boolean, String> {
        if (ShizukuBridge.ready()) return ShizukuBridge.settingsGlobal(ctx, "airplane_mode_on", if (enabled) "1" else "0")
        openPanel("android.settings.AIRPLANE_MODE_SETTINGS")
        return true to "Opened the airplane mode settings"
    }

    /** Toggle location (Shizuku when present, else open the panel). */
    fun setLocation(enabled: Boolean): Pair<Boolean, String> {
        if (ShizukuBridge.ready()) return ShizukuBridge.settingsSecure(ctx, "location_mode", if (enabled) "3" else "0")
        openPanel("android.settings.LOCATION_SOURCE_SETTINGS")
        return true to "Opened the location settings"
    }

    /** Set brightness (0-255): Shizuku, else Settings.System when the app may modify system settings. */
    fun setBrightness(value: Int): Pair<Boolean, String> =
        withSystemWrite("screen_brightness", value.coerceIn(0, 255).toString(), "Brightness set")

    /** Set auto-brightness. */
    fun setAutoBrightness(enabled: Boolean): Pair<Boolean, String> =
        withSystemWrite("screen_brightness_mode", if (enabled) "1" else "0", "Auto-brightness set")

    /** Turn automatic rotation on or off. */
    fun setRotation(enabled: Boolean): Pair<Boolean, String> =
        withSystemWrite("accelerometer_rotation", if (enabled) "1" else "0", "Rotation set")

    /** Set the screen timeout in milliseconds. */
    fun setScreenTimeout(ms: Long): Pair<Boolean, String> =
        withSystemWrite("screen_off_timeout", ms.toString(), "Screen timeout set")

    /** Shizuku when present, else Settings.System.putInt (needs "Modify system settings"). */
    private fun withSystemWrite(key: String, value: String, ok: String): Pair<Boolean, String> {
        if (ShizukuBridge.ready()) return ShizukuBridge.settingsSystem(ctx, key, value)
        if (!Settings.System.canWrite(ctx)) {
            requestWriteSettings()
            return false to "Grant 'Modify system settings' in the screen that opened, then try again"
        }
        return runCatching { Settings.System.putInt(ctx.contentResolver, key, value.toInt()); true to ok }
            .getOrElse { false to (it.message ?: "Android refused the change") }
    }

    /** Set volume (stream, 0-100): Shizuku, else AudioManager directly. */
    fun setVolume(stream: Int, level: Int): Pair<Boolean, String> {
        if (ShizukuBridge.ready()) return ShizukuBridge.mediaVolume(ctx, stream, level)
        val audio = ctx.getSystemService(AudioManager::class.java)
        return runCatching {
            val max = audio.getStreamMaxVolume(stream)
            audio.setStreamVolume(stream, max * level.coerceIn(0, 100) / 100, 0)
            true to "Volume set"
        }.getOrElse { false to (it.message ?: "Android refused the change") }
    }

    /** Set Do Not Disturb: Shizuku, else the notification policy access the app can be granted. */
    fun setDnd(mode: Int): Pair<Boolean, String> {
        if (ShizukuBridge.ready()) return ShizukuBridge.settingsGlobal(ctx, "zen_mode", mode.toString())
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (!nm.isNotificationPolicyAccessGranted) {
            requestNotificationPolicy()
            return false to "Grant notification policy access in the screen that opened, then try again"
        }
        val filter = when (mode) {
            1 -> NotificationManager.INTERRUPTION_FILTER_NONE
            2 -> NotificationManager.INTERRUPTION_FILTER_ALARMS
            3 -> NotificationManager.INTERRUPTION_FILTER_PRIORITY
            else -> NotificationManager.INTERRUPTION_FILTER_ALL
        }
        return runCatching { nm.setInterruptionFilter(filter); true to "Do Not Disturb set" }
            .getOrElse { false to (it.message ?: "Android refused the change") }
    }

    private fun openPanel(action: String) {
        runCatching {
            ctx.startActivity(android.content.Intent(action).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    fun requestWriteSettings() {
        runCatching {
            ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_MANAGE_WRITE_SETTINGS,
                android.net.Uri.parse("package:${ctx.packageName}")).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    fun requestNotificationPolicy() {
        runCatching {
            ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    /**
     * Hides the launcher icon (and its entry in the app drawer) without stopping the server.
     * The dashboard stays the only way in until the user turns it back on. Android still shows
     * the mandatory foreground-service notification while a capture or server is running; the
     * app cannot legally remove that.
     */
    fun hiddenMode(): Boolean = runCatching {
        pm.getComponentEnabledSetting(ComponentName(ctx, "${ctx.packageName}.LauncherAlias")) ==
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED
    }.getOrDefault(false)

    fun setHiddenMode(hidden: Boolean): Pair<Boolean, String> = runCatching {
        pm.setComponentEnabledSetting(
            ComponentName(ctx, "${ctx.packageName}.LauncherAlias"),
            if (hidden) PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            else PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
            PackageManager.DONT_KILL_APP,
        )
        true to if (hidden) "Launcher icon hidden. Open this dashboard to bring it back." else "Launcher icon restored."
    }.getOrElse { false to (it.message ?: "Android refused to change the launcher icon") }

    /** Lock screen now (needs Device Admin) */
    fun lockNow(): Pair<Boolean, String> {
        val ok = PhoneAdmin.lock(ctx)
        return Pair(ok, if (ok) "Locked" else "Activate Device Admin first")
    }

    /** The strongest shell available: "root", "shizuku" or "none". */
    fun shellVia(): String = when {
        Root.available -> "root"
        ShizukuBridge.ready() -> "shizuku"
        else -> "none"
    }

    /** Runs a shell command with the strongest mechanism: root first, else Shizuku. */
    fun shell(command: String): Pair<Boolean, String> {
        val cmd = command.trim()
        if (cmd.isEmpty()) return false to "Type a command"
        if (Root.available) return runCatching { Root.run(cmd) }.getOrNull()
            ?.let { true to it } ?: (false to "su refused the command")
        val r = ShizukuBridge.exec(cmd) ?: return false to "Grant Shizuku or root to run shell commands"
        return if (r.ok) true to r.output else false to r.output.ifBlank { "command failed (${r.exit})" }
    }

    /** Take screenshot (needs Shizuku or MediaProjection) */
    fun takeScreenshot(): Pair<Boolean, String> {
        return ShizukuBridge.screenshot(ctx)
    }

    /**
     * A screenshot as image bytes for the dashboard: `screencap -p` through root or Shizuku when
     * either is available, otherwise the newest MirrorCast frame. The user's saved size/format
     * choices are applied locally, so no external image tool is needed.
     */
    fun captureScreenshot(scalePercent: Int = 100, format: String = "png", quality: Int = 90): Shot? {
        val scale = scalePercent.coerceIn(10, 100)
        val jpeg = format.equals("jpeg", ignoreCase = true) || format.equals("jpg", ignoreCase = true)
        val raw = when {
            Root.available -> Root.runBytes("screencap -p")
            ShizukuBridge.ready() -> ShizukuBridge.execBytes("screencap -p")
            else -> null
        }
        val source = when {
            raw != null -> if (Root.available) "root" else "shizuku"
            else -> "mirror"
        }
        val bytes = raw?.takeIf { it.isNotEmpty() } ?: MirrorService.instance?.screenshot() ?: return null
        val full = try {
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        } catch (_: Throwable) {
            null
        } ?: return null
        var scaled: Bitmap? = null
        try {
            val w = maxOf(1, full.width * scale / 100)
            val h = maxOf(1, full.height * scale / 100)
            scaled = if (scale < 100) Bitmap.createScaledBitmap(full, w, h, true) else full
            val out = java.io.ByteArrayOutputStream(256 * 1024)
            val ok = scaled.compress(if (jpeg) Bitmap.CompressFormat.JPEG else Bitmap.CompressFormat.PNG,
                quality.coerceIn(30, 100), out)
            if (!ok) return null
            return Shot(out.toByteArray(), if (jpeg) "image/jpeg" else "image/png", scaled.width, scaled.height, source)
        } finally {
            if (scaled != null && scaled !== full) runCatching { scaled.recycle() }
            runCatching { full.recycle() }
        }
    }

    /** One captured image plus the path that produced it, for the dashboard response headers. */
    data class Shot(val bytes: ByteArray, val mime: String, val width: Int, val height: Int, val source: String)

    // --- Capabilities & Device state -------------------------------------------

    /**
     * The honest capability matrix: what Android allows on this phone right now and, for anything
     * disabled, the reason the dashboard explains instead of hiding it.
     */
    fun capabilities(): JSONObject {
        val shizuku = ShizukuBridge.ready()
        val owner = PhoneAdmin.owner(ctx)
        val admin = PhoneAdmin.active(ctx)
        return JSONObject()
            .put("shizuku", shizuku)
            .put("owner", owner)
            .put("admin", admin)
            .put("android", Build.VERSION.SDK_INT)
            .put("actions", PhoneControlCore.matrix(shizuku, owner, admin, Root.available))
    }

    /** Best-effort current device values; a value is null when Android will not read it here. */
    fun deviceState(): JSONObject {
        val cr = ctx.contentResolver
        val audio = ctx.getSystemService(AudioManager::class.java)
        val volume = runCatching { audio.getStreamVolume(AudioManager.STREAM_MUSIC) }.getOrNull()
        val maxVolume = runCatching { audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC) }.getOrNull()
        val level = if (volume != null && maxVolume != null && maxVolume > 0) volume * 100 / maxVolume else null
        return JSONObject()
            .put("brightness", sysInt(cr, Settings.System.SCREEN_BRIGHTNESS) ?: JSONObject.NULL)
            .put("autoBrightness", sysInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE) == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC)
            .put("rotation", sysInt(cr, Settings.System.ACCELEROMETER_ROTATION) == 1)
            .put("timeoutMs", sysInt(cr, Settings.System.SCREEN_OFF_TIMEOUT) ?: JSONObject.NULL)
            .put("volume", level ?: JSONObject.NULL)
            .put("dnd", globalInt(cr, "zen_mode") ?: JSONObject.NULL)
            .put("wifi", flag(globalInt(cr, "wifi_on")))
            .put("mobileData", flag(globalInt(cr, "mobile_data")))
            .put("bluetooth", flag(globalInt(cr, "bluetooth_on")))
            .put("airplane", flag(globalInt(cr, "airplane_mode_on")))
            .put("location", flag(secureInt(cr, "location_mode")))
    }

    private fun sysInt(cr: android.content.ContentResolver, key: String): Int? =
        runCatching { Settings.System.getInt(cr, key) }.getOrNull()

    private fun globalInt(cr: android.content.ContentResolver, key: String): Int? =
        runCatching { Settings.Global.getInt(cr, key, -1) }.getOrNull()?.takeIf { it >= 0 }

    private fun secureInt(cr: android.content.ContentResolver, key: String): Int? =
        runCatching { Settings.Secure.getInt(cr, key, -1) }.getOrNull()?.takeIf { it >= 0 }

    /** 0/1 settings become true/false; an unreadable setting stays null. */
    private fun flag(value: Int?): Any = if (value == null) JSONObject.NULL else value != 0

    /**
     * Runs one bulk action over a validated selection. Every result is returned, so the dashboard
     * reports exactly which apps changed and which did not, with the phone's own message.
     */
    fun bulk(action: String, packages: List<String>): JSONObject {
        val done = JSONArray()
        val failed = JSONArray()
        for (pkg in packages) {
            val result = when (action) {
                "stop" -> ShizukuBridge.amForceStop(ctx, pkg)
                "clear" -> ShizukuBridge.pmClearCache(ctx, pkg)
                "disable" -> ShizukuBridge.pmSetEnabled(ctx, pkg, false)
                "limit" -> ShizukuBridge.amStandby(ctx, pkg, "restricted")
                else -> Pair(false, "Unknown action")
            }
            if (result.first) done.put(pkg)
            else failed.put(JSONObject().put("package", pkg).put("message", result.second))
        }
        return JSONObject()
            .put("ok", failed.length() == 0)
            .put("action", action)
            .put("done", done)
            .put("failed", failed)
    }

    // --- Helpers ---------------------------------------------------------------

    private fun getPermissionGroup(permission: String): String = PhoneControlCore.permissionGroup(permission)
}

/** Refuses a stream that does not start with the ZIP signature every APK has ("PK"). */
private class ApkHeaderStream(private val out: OutputStream) : OutputStream() {
    private val head = ByteArray(4)
    private var n = 0
    private var checked = false

    private fun check(b: ByteArray, off: Int, len: Int) {
        if (checked) return
        var i = 0
        while (n < 4 && i < len) head[n++] = b[off + i++]
        if (n == 4) {
            if (head[0] != 'P'.code.toByte() || head[1] != 'K'.code.toByte())
                throw IOException("That file is not an APK (it must start with PK)")
            checked = true
        }
    }

    override fun write(b: Int) {
        check(byteArrayOf(b.toByte()), 0, 1)
        out.write(b)
    }

    override fun write(b: ByteArray, off: Int, len: Int) {
        check(b, off, len)
        out.write(b, off, len)
    }

    override fun flush() = out.flush()
    override fun close() = out.close()
}

/** Receives Android's answer to a PackageInstaller session and tells the user on the phone. */
class InstallResultReceiver : BroadcastReceiver() {
    companion object {
        const val EXTRA_NAME = "name"
        const val CHANNEL = "installs"
        const val NOTIF_ID = 3
        const val NOTIF_ALLOW = 4
    }

    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val name = intent.getStringExtra(EXTRA_NAME).orEmpty()
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT) as? Intent
                if (confirm != null) askOnPhone(context, confirm, name)
                toast(context, context.getString(R.string.install_confirm_toast, name))
            }
            PackageInstaller.STATUS_SUCCESS -> toast(context, "$name installed")
            PackageInstaller.STATUS_FAILURE_ABORTED -> toast(context, "$name: install cancelled")
            PackageInstaller.STATUS_FAILURE_BLOCKED -> toast(context, "$name: install blocked by the phone")
            PackageInstaller.STATUS_FAILURE_CONFLICT -> toast(context, "$name: conflicts with the installed version")
            PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> toast(context, "$name: not compatible with this Android version")
            PackageInstaller.STATUS_FAILURE_INVALID -> toast(context, "$name: the APK is invalid")
            PackageInstaller.STATUS_FAILURE_STORAGE -> toast(context, "$name: not enough storage")
            else -> {
                val raw = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "install failed ($status)"
                // The commonest cause is the missing "install unknown apps" switch.
                val hint = if (!context.packageManager.canRequestPackageInstalls())
                    " Allow “install unknown apps” for Phone Server in Settings, then try again." else ""
                toast(context, "$name: $raw$hint")
            }
        }
    }

    /**
     * Android won't let a background app open the installer prompt itself, so a high-priority
     * notification does; if the Phone Server screen is already open, the prompt appears at once.
     */
    private fun askOnPhone(context: Context, confirm: Intent, name: String) {
        confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(confirm) }
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL,
            context.getString(R.string.install_channel), NotificationManager.IMPORTANCE_HIGH))
        val tap = PendingIntent.getActivity(context, NOTIF_ID, confirm,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        nm.notify(NOTIF_ID, Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(context.getString(R.string.install_confirm_title, name))
            .setContentText(context.getString(R.string.install_confirm_text))
            .setContentIntent(tap).setAutoCancel(true).build())
    }

    private fun toast(context: Context, message: String) =
        runCatching { android.widget.Toast.makeText(context, message, android.widget.Toast.LENGTH_LONG).show() }
}
