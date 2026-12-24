package dev.phoneserver

import android.app.ActivityManager
import android.app.AppOpsManager
import android.app.NotificationManager
import android.app.usage.UsageStats
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import org.json.JSONArray
import org.json.JSONObject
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

    /** Request autostart (OEM-specific) - posts notification with deep link */
    fun requestAutostart(): Pair<Boolean, String> {
        return Pair(true, Power.askBatteryExemption(ctx))
    }

    // --- Device Settings -------------------------------------------------------

    /**
     * Runs [command] through the strongest shell tier available (root first, else paired
     * local ADB, else Shizuku — the `LocalAdbCore.route` ladder), or returns null when no
     * tier works — callers then fall back to their plain/panel path. This is what makes the
     * device toggles truly direct on rooted phones, not just Shizuku.
     */
    private fun privilegedRun(command: String): Pair<Boolean, String>? {
        if (Root.available) return runCatching { Root.run(command) }.getOrNull()
            ?.let { true to it } ?: (false to "su refused the command")
        if (LocalAdbBridge.ready(ctx)) {
            // ready() = paired + enabled, not connected: exec auto-connects or returns null.
            // A non-ok result also falls through to Shizuku (local-ADB shell exit status is
            // not yet device-verified — see LocalAdbBridge), never a claimed success here.
            val r = LocalAdbBridge.exec(ctx, command)
            if (r != null && r.ok) return true to r.output
        }
        if (ShizukuBridge.ready()) {
            val r = ShizukuBridge.exec(command) ?: return false to "Shizuku didn't answer"
            return if (r.ok) true to r.output else false to r.output.ifBlank { "command failed (${r.exit})" }
        }
        return null
    }

    private fun quote(s: String) = "'" + s.replace("'", "'\\''") + "'"

    /** Toggle Wi-Fi (root/Shizuku direct, else open the panel). */
    fun setWifi(enabled: Boolean): Pair<Boolean, String> {
        privilegedRun("svc wifi ${if (enabled) "enable" else "disable"}")
            ?.let { return if (it.first) true to if (enabled) "Wi-Fi enabled" else "Wi-Fi disabled" else it }
        openPanel("android.settings.WIFI_SETTINGS")
        return true to "Opened the Wi-Fi settings"
    }

    /** Toggle mobile data (root/Shizuku direct, else open the panel). */
    fun setMobileData(enabled: Boolean): Pair<Boolean, String> {
        privilegedRun("svc data ${if (enabled) "enable" else "disable"}")
            ?.let { return if (it.first) true to if (enabled) "Mobile data enabled" else "Mobile data disabled" else it }
        openPanel("android.settings.DATA_USAGE_SETTINGS")
        return true to "Opened the mobile data settings"
    }

    /** Toggle Bluetooth (root/Shizuku direct, else open the panel). */
    fun setBluetooth(enabled: Boolean): Pair<Boolean, String> {
        privilegedRun("svc bluetooth ${if (enabled) "enable" else "disable"}")
            ?.let { return if (it.first) true to if (enabled) "Bluetooth enabled" else "Bluetooth disabled" else it }
        openPanel("android.settings.BLUETOOTH_SETTINGS")
        return true to "Opened the Bluetooth settings"
    }

    /** Toggle hotspot (root/Shizuku direct, else open the panel). */
    fun setHotspot(enabled: Boolean): Pair<Boolean, String> {
        privilegedRun("svc tethering ${if (enabled) "enable" else "disable"}")
            ?.let { return if (it.first) true to if (enabled) "Hotspot enabled" else "Hotspot disabled" else it }
        openPanel("android.settings.TETHER_SETTINGS")
        return true to "Opened the hotspot settings"
    }

    /** Toggle airplane mode (root/Shizuku direct, else open the panel). */
    fun setAirplaneMode(enabled: Boolean): Pair<Boolean, String> {
        privilegedRun("settings put global airplane_mode_on ${if (enabled) 1 else 0}")
            ?.let { return if (it.first) true to if (enabled) "Airplane mode on" else "Airplane mode off" else it }
        openPanel("android.settings.AIRPLANE_MODE_SETTINGS")
        return true to "Opened the airplane mode settings"
    }

    /** Toggle location (root/Shizuku direct, else open the panel). */
    fun setLocation(enabled: Boolean): Pair<Boolean, String> {
        privilegedRun("settings put secure location_mode ${if (enabled) 3 else 0}")
            ?.let { return if (it.first) true to if (enabled) "Location on" else "Location off" else it }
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

    /** Root/Shizuku when present, else Settings.System.putInt (needs "Modify system settings"). */
    private fun withSystemWrite(key: String, value: String, ok: String): Pair<Boolean, String> {
        privilegedRun("settings put system ${quote(key)} ${quote(value)}")
            ?.let { return if (it.first) true to ok else it }
        if (!Settings.System.canWrite(ctx)) {
            requestWriteSettings()
            return false to "Grant 'Modify system settings' in the screen that opened, then try again"
        }
        return runCatching { Settings.System.putInt(ctx.contentResolver, key, value.toInt()); true to ok }
            .getOrElse { false to (it.message ?: "Android refused the change") }
    }

    /** The real current level of one stream; a field is null when Android will not read it. */
    fun volumeState(stream: Int): JSONObject {
        val audio = ctx.getSystemService(AudioManager::class.java)
        val index = runCatching { audio.getStreamVolume(stream) }.getOrNull()
        val max = runCatching { audio.getStreamMaxVolume(stream) }.getOrNull()
        return JSONObject()
            .put("stream", VolumeCore.streamName(stream))
            .put("index", index ?: JSONObject.NULL)
            .put("max", max ?: JSONObject.NULL)
            .put("percent", VolumeCore.toPercent(index, max) ?: JSONObject.NULL)
            .put("muted", index == 0)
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

    /** Set Do Not Disturb: root/Shizuku, else the notification policy access the app can be granted. */
    fun setDnd(mode: Int): Pair<Boolean, String> {
        privilegedRun("settings put global zen_mode $mode")
            ?.let { return if (it.first) true to "Do Not Disturb set" else it }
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

    /** Lock screen now (needs Device Admin) */
    fun lockNow(): Pair<Boolean, String> {
        val ok = PhoneAdmin.lock(ctx)
        return Pair(ok, if (ok) "Locked" else "Activate Device Admin first")
    }

    /** The strongest shell available: "root", "local-adb", "shizuku" or "none". */
    fun shellVia(): String = when {
        Root.available -> "root"
        LocalAdbBridge.connected(ctx) -> "local-adb"
        ShizukuBridge.ready() -> "shizuku"
        else -> "none"
    }

    /** Runs a shell command with the strongest mechanism: root, else local ADB, else Shizuku. */
    fun shell(command: String): Pair<Boolean, String> {
        val cmd = command.trim()
        if (cmd.isEmpty()) return false to "Type a command"
        PhoneCallCore.denyReason(cmd)?.let { return false to it }
        if (Root.available) return runCatching { Root.run(cmd) }.getOrNull()
            ?.let { true to it } ?: (false to "su refused the command")
        if (LocalAdbBridge.ready(ctx)) {
            // Same fall-through as privilegedRun: only a verified ok is claimed here.
            val r = LocalAdbBridge.exec(ctx, cmd)
            if (r != null && r.ok) return true to r.output
        }
        val r = ShizukuBridge.exec(cmd) ?: return false to "Grant Shizuku or root to run shell commands"
        return if (r.ok) true to r.output else false to r.output.ifBlank { "command failed (${r.exit})" }
    }

    /** Take screenshot (root/Shizuku shell, else the Shizuku bridge path). */
    fun takeScreenshot(): Pair<Boolean, String> {
        val file = "/sdcard/Screenshot_${System.currentTimeMillis()}.png"
        privilegedRun("screencap -p ${quote(file)}")
            ?.let { return if (it.first) true to "Screenshot saved to $file" else it }
        return ShizukuBridge.screenshot(ctx)
    }

    // --- Capabilities & Device state -------------------------------------------

    /**
     * The honest capability matrix: what Android allows on this phone right now and, for anything
     * disabled, the reason the dashboard explains instead of hiding it.
     */
    fun capabilities(): JSONObject {
        val shizuku = ShizukuBridge.ready()
        val owner = PhoneAdmin.owner(ctx)
        val admin = PhoneAdmin.active(ctx)
        val granted = { perm: String -> ctx.checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED }
        val permissions = mapOf(
            "READ_CALL_LOG" to granted(android.Manifest.permission.READ_CALL_LOG),
            "READ_SMS" to granted(android.Manifest.permission.READ_SMS),
            "SEND_SMS" to granted(android.Manifest.permission.SEND_SMS),
            "CALL_PHONE" to granted(android.Manifest.permission.CALL_PHONE),
            "READ_PHONE_STATE" to granted(android.Manifest.permission.READ_PHONE_STATE),
        )
        return JSONObject()
            .put("shizuku", shizuku)
            .put("owner", owner)
            .put("admin", admin)
            .put("android", Build.VERSION.SDK_INT)
            .put("actions", PhoneControlCore.matrix(shizuku, owner, admin, Root.available, permissions))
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
                "stop" -> privilegedRun("am force-stop ${quote(pkg)}")
                "clear" -> privilegedRun("pm clear ${quote(pkg)}")
                "disable" -> privilegedRun("pm disable-user ${quote(pkg)}")
                "limit" -> privilegedRun("am set-standby-bucket ${quote(pkg)} restricted")
                else -> Pair(false, "Unknown action")
            } ?: Pair(false, "Needs Shizuku or root")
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