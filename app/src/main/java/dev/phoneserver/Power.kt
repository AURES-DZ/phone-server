package dev.phoneserver

import android.app.ActivityManager
import android.app.AppOpsManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import android.app.usage.UsageStatsManager
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar

/**
 * Power profiles and per-app consumption. The profile always changes what the server itself
 * controls (standby timeout); the Android-level parts run through Shizuku when it is granted,
 * and are reported as pending instead of being silently skipped.
 */
object Power {
    private const val CHANNEL = "power"
    private const val NOTIFICATION_ID = 7

    /** Reply when the one silent/policy decision suppresses a settings prompt below. */
    private const val SUPPRESSED_REPLY = "No notification was posted: notifications are silenced " +
        "right now (silent mode or the power alert policy). Open it from the phone's Settings instead."

    fun status(ctx: Context): JSONObject {
        val cfg = Config(ctx)
        val p = PowerCore.profile(cfg.powerProfile)
        val pm = ctx.getSystemService(PowerManager::class.java)
        val shizuku = ShizukuBridge.status(ctx)
        return JSONObject()
            .put("profile", p.id)
            .put("profiles", PowerCore.json())
            .put("standbyMinutes", cfg.standbyMinutes)
            .put("burnIn", burnInJson(cfg))
            .put("appliedAt", cfg.powerAppliedAt)
            .put("auto", cfg.powerAuto)
            .put("batterySaver", pm.isPowerSaveMode)
            .put("ignoringOptimizations", pm.isIgnoringBatteryOptimizations(ctx.packageName))
            .put("usageAccess", usageAccess(ctx))
            .put("shizuku", shizuku)
            .put("needsShizuku", JSONArray(PowerCore.privilegedParts(p)))
            .put("battery", battery(ctx))
            .put("server", ServerPower.status(ctx))
    }

    /** The standby burn-in protection settings, as the dashboard edits them. */
    fun burnInJson(cfg: Config): JSONObject = JSONObject()
        .put("enabled", cfg.burnInProtection)
        .put("mode", cfg.burnInMode)
        .put("modes", JSONArray(BurnIn.Mode.values().map { it.name.lowercase() }))
        .put("interval", cfg.burnInInterval)
        .put("intervals", JSONArray(BurnIn.INTERVALS))
        .put("intensity", cfg.burnInIntensity)
        .put("intensities", JSONArray(BurnIn.INTENSITIES))
        .put("standbyMinutes", cfg.standbyMinutes)
        .put("standbyChoices", JSONArray(BurnIn.MINUTES))
        .put("amplitudeDp", BurnIn.amplitudeDp(cfg.burnInIntensity))
        .put("brightness", BurnIn.brightness(BurnIn.mode(cfg.burnInMode), cfg.burnInIntensity).toDouble())
        .put("appliesTo", "The standby clock and dimming on this phone")

    /** Saves the standby burn-in settings; returns the fresh status (never a fake saved flag). */
    fun setBurnIn(ctx: Context, body: JSONObject): JSONObject {
        val cfg = Config(ctx)
        if (body.has("enabled")) cfg.burnInProtection = body.optBoolean("enabled")
        if (body.has("mode")) cfg.burnInMode = body.optString("mode")
        if (body.has("interval")) cfg.burnInInterval = body.optInt("interval", BurnIn.DEFAULT_INTERVAL)
        if (body.has("intensity")) cfg.burnInIntensity = body.optInt("intensity", BurnIn.DEFAULT_INTENSITY)
        if (body.has("standbyMinutes")) cfg.standbyMinutes = body.optInt("standbyMinutes", BurnIn.DEFAULT_MINUTES)
        return status(ctx)
    }

    private fun battery(ctx: Context): JSONObject {
        val intent = ctx.registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = intent?.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100) ?: 100
        val charging = intent?.getIntExtra(android.os.BatteryManager.EXTRA_STATUS, -1) ==
            android.os.BatteryManager.BATTERY_STATUS_CHARGING
        return JSONObject()
            .put("percent", if (level < 0 || scale <= 0) JSONObject.NULL else level * 100 / scale)
            .put("charging", charging)
    }

    /** Checks if the device is currently charging. */
    fun charging(ctx: Context): Boolean {
        val intent = ctx.registerReceiver(null, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        return intent?.getIntExtra(android.os.BatteryManager.EXTRA_STATUS, -1) ==
            android.os.BatteryManager.BATTERY_STATUS_CHARGING
    }

    /**
     * Saves [id] and applies it. Core changes are immediate; privileged ones need Shizuku.
     * Returns the new status plus the list of parts that could not be applied.
     */
    fun apply(ctx: Context, id: String): JSONObject {
        val cfg = Config(ctx)
        val p = PowerCore.profile(id)
        val failed = JSONArray()
        cfg.powerProfile = p.id
        cfg.standbyMinutes = p.standbyMinutes
        ServerPower.refreshProfile(ctx)
        val sh = ShizukuBridge.status(ctx)
        val ready = sh.optBoolean("granted")

        p.lowPower?.let { on ->
            if (!ready) failed.put("Battery saver: needs Shizuku")
            else ShizukuBridge.run("settings put global low_power ${if (on) 1 else 0}")
                ?.let { failed.put("Battery saver: $it") }
        }
        p.brightness?.let { percent ->
            if (!ready) failed.put("Screen brightness: needs Shizuku")
            else {
                val raw = (percent.coerceIn(5, 100) * 255 / 100)
                ShizukuBridge.run("settings put system screen_brightness_mode 0; settings put system screen_brightness $raw")
                    ?.let { failed.put("Screen brightness: $it") }
            }
        }
        p.fixedPerformance?.let { on ->
            if (!ready) failed.put("Fixed performance mode: needs Shizuku")
            else ShizukuBridge.run("cmd power set-fixed-performance-mode-enabled $on")
                ?.let { failed.put("Fixed performance mode: $it") }
        }
        if (failed.length() == 0) cfg.powerAppliedAt = System.currentTimeMillis()
        return status(ctx).put("failed", failed)
    }

    fun usageAccess(ctx: Context): Boolean = try {
        val ops = ctx.getSystemService(AppOpsManager::class.java)
        val mode = ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName)
        mode == AppOpsManager.MODE_ALLOWED
    } catch (_: Exception) {
        false
    }

    /** Posts a notification that opens Android's Usage access screen for this app. */
    fun askUsageAccess(ctx: Context): String {
        // WARNING matches this channel's IMPORTANCE_DEFAULT (the core table maps WARNING to
        // DEFAULT, and UpdateNotifications.ensureChannels creates "power" the same way), so
        // with silent mode off and no "power" policy configured this posts exactly as before.
        // Note the push side of this family (Notify's battery.low) keys to "battery" via
        // Notify.serviceForEvent; these prompts answer to the category name "power".
        val decision = Notify.decideFor(
            ctx, "power", NotifyPolicyCore.Category.POWER, NotifyPolicyCore.Severity.WARNING,
        )
        if (!decision.notify) return SUPPRESSED_REPLY
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Power and app use", NotificationManager.IMPORTANCE_DEFAULT))
        val intent = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, Uri.parse("package:${ctx.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val pi = PendingIntent.getActivity(ctx, 3, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(ctx, decision.channelId)
            .setSmallIcon(android.R.drawable.ic_menu_recent_history)
            .setContentTitle("Allow app-use history")
            .setContentText("Tap to open Usage access, then allow Phone Server. This shows which apps use the battery.")
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        nm.notify(NOTIFICATION_ID, n)
        return "Posted a notification on the phone: tap it, then allow Phone Server under Usage access."
    }

    /** Whether Android has been told not to optimise this app away with the screen off. */
    fun batteryExempt(ctx: Context): Boolean = try {
        ctx.getSystemService(android.os.PowerManager::class.java)
            ?.isIgnoringBatteryOptimizations(ctx.packageName) == true
    } catch (_: Exception) {
        false
    }

    /**
     * The vendor and system screens this phone really offers for keeping a background app alive.
     * Only activities that resolve are listed, so a vivo user never sees a dead Xiaomi button.
     */
    fun oemScreens(ctx: Context): JSONArray {
        val out = JSONArray()
        val pm = ctx.packageManager
        for (s in OemCore.ordered(android.os.Build.MANUFACTURER)) {
            val resolves = runCatching {
                pm.resolveActivity(Intent().setClassName(s.pkg, s.cls), 0) != null
            }.getOrDefault(false)
            if (resolves) out.put(JSONObject().put("id", s.id).put("label", s.label))
        }
        out.put(JSONObject().put("id", OemCore.BATTERY_LIST).put("label", "Android battery optimisation"))
        out.put(JSONObject().put("id", OemCore.APP_DETAILS).put("label", "App info"))
        return out
    }

    /** Asks Android to stop optimising this app away; a notification carries the dialog. */
    fun askBatteryExemption(ctx: Context): String = notifySettings(ctx, 11,
        Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}")),
        "Keep Phone Server running",
        "Tap, then allow Phone Server to ignore battery optimisation so the server stays up with the screen off.",
        "Posted a notification on the phone: tap it, then allow Phone Server to ignore battery optimisation.")

    /** Opens one of [oemScreens]; the phone shows a notification because background starts are limited. */
    fun openOemScreen(ctx: Context, id: String): String {
        val screen = OemCore.SCREENS.firstOrNull { it.id == id }
        val intent = when (id) {
            OemCore.BATTERY_LIST -> Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
            OemCore.APP_DETAILS -> Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}"))
            else -> screen?.let { Intent().setClassName(it.pkg, it.cls) }
        } ?: return "That screen is not available on this phone"
        val title = screen?.label ?: "Phone Server battery settings"
        return notifySettings(ctx, 12, intent, title,
            "Tap to open $title, then let Phone Server run in the background.",
            "Posted a notification on the phone: tap it to open $title.")
    }

    /** Posts a notification that opens a settings screen; Android 10+ blocks starting it directly. */
    private fun notifySettings(ctx: Context, id: Int, intent: Intent, title: String, text: String, reply: String): String {
        // Same gate and WARNING severity as askUsageAccess (see there): DEFAULT importance,
        // exactly as before when silent mode is off and no "power" policy is configured.
        val decision = Notify.decideFor(
            ctx, "power", NotifyPolicyCore.Category.POWER, NotifyPolicyCore.Severity.WARNING,
        )
        if (!decision.notify) return SUPPRESSED_REPLY
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Power and app use", NotificationManager.IMPORTANCE_DEFAULT))
        val pi = PendingIntent.getActivity(ctx, id, intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        nm.notify(id, Notification.Builder(ctx, decision.channelId)
            .setSmallIcon(android.R.drawable.ic_menu_recent_history)
            .setContentTitle(title).setContentText(text).setContentIntent(pi).setAutoCancel(true).build())
        return reply
    }

    /**
     * The apps used in the last 24 hours, with screen time. Empty until usage access is allowed;
     * [status] tells the UI which message to show.
     */
    fun apps(ctx: Context, hours: Int = 24): JSONObject {
        if (!usageAccess(ctx)) return JSONObject().put("access", false).put("apps", JSONArray())
        val end = System.currentTimeMillis()
        val start = end - hours.coerceIn(1, 72) * 3_600_000L
        val times = usageTimes(ctx, hours)
        val pm = ctx.packageManager
        val rows = ArrayList<JSONObject>()
        for ((pkg, value) in times.entries.sortedByDescending { it.value.first }) {
            val ms = value.first
            val last = value.second
            if (ms < 60_000) continue
            val launchable = runCatching { pm.getLaunchIntentForPackage(pkg) }.getOrNull() != null
            if (!launchable && pkg != ctx.packageName) continue
            val label = runCatching {
                pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
            }.getOrDefault(pkg)
            rows.add(
                JSONObject()
                    .put("package", pkg)
                    .put("name", label)
                    .put("ms", ms)
                    .put("time", PowerCore.duration(ms))
                    .put("last", last / 1000)
                    .put("system", pkg == ctx.packageName || (pm.getApplicationInfo(pkg, 0).flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0)
            )
            if (rows.size >= 40) break
        }
        return JSONObject().put("access", true).put("apps", JSONArray(rows)).put("hours", hours).put("since", start / 1000)
    }

    private fun usageTimes(ctx: Context, hours: Int): Map<String, Pair<Long, Long>> {
        if (!usageAccess(ctx)) return emptyMap()
        val end = System.currentTimeMillis()
        val start = end - hours.coerceIn(1, 72) * 3_600_000L
        val usm = ctx.getSystemService(UsageStatsManager::class.java)
        val stats = runCatching { usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, start, end) }.getOrNull().orEmpty()
        val byPkg = HashMap<String, Long>()
        val last = HashMap<String, Long>()
        stats.forEach { s ->
            if (s.totalTimeInForeground <= 0) return@forEach
            byPkg[s.packageName] = (byPkg[s.packageName] ?: 0L) + s.totalTimeInForeground
            last[s.packageName] = maxOf(last[s.packageName] ?: 0L, s.lastTimeUsed)
        }
        return byPkg.mapValues { (pkg, ms) -> ms to (last[pkg] ?: 0L) }
    }

    /**
     * Every app with a launcher icon, so Phone control can open, limit or stop an app that has
     * not used the battery yet. Screen time comes from Usage access when it is allowed.
     */
    fun installedApps(ctx: Context): JSONObject {
        val pm = ctx.packageManager
        val access = usageAccess(ctx)
        val times = usageTimes(ctx, 24)
        val rows = LinkedHashMap<String, JSONObject>()
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        runCatching { pm.queryIntentActivities(intent, 0) }.getOrDefault(emptyList()).forEach { ri ->
            val pkg = ri.activityInfo.packageName
            if (rows.containsKey(pkg)) return@forEach
            val ms = times[pkg]?.first ?: 0L
            rows[pkg] = JSONObject()
                .put("package", pkg)
                .put("name", runCatching { ri.loadLabel(pm).toString() }.getOrDefault(pkg))
                .put("system", (ri.activityInfo.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0)
                .put("enabled", appEnabled(pm, pkg))
                .put("ms", ms)
                .put("time", if (ms > 0) PowerCore.duration(ms) else JSONObject.NULL)
        }
        return JSONObject()
            .put("access", access)
            .put("apps", PowerCore.filterApps(JSONArray(rows.values.toList()), ""))
            .put("count", rows.size)
    }

    /** False when the user disabled the app, so the dashboard can offer Enable instead of Disable. */
    private fun appEnabled(pm: android.content.pm.PackageManager, pkg: String): Boolean {
        val state = runCatching { pm.getApplicationEnabledSetting(pkg) }
            .getOrDefault(android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DEFAULT)
        return state != android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED &&
            state != android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER &&
            state != android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED
    }

    /**
     * One action on an app: stop, a standby bucket, or open its Android settings. Returns an
     * error string, or null. Commands are package-validated before they reach the shell.
     */
    fun act(ctx: Context, pkg: String, action: String): String? {
        if (!PowerCore.validPackage(pkg)) return "Not a valid package name"
        if (pkg == ctx.packageName && action == "stop") return "Phone Server can't stop itself"
        return when (action) {
            "launch" -> {
                val viaShell = ShizukuBridge.run(PowerCore.launchCommand(pkg))
                if (viaShell == null) null
                else {
                    // Without Shizuku, our own background start may be refused on Android 10+.
                    val intent = runCatching { ctx.packageManager.getLaunchIntentForPackage(pkg) }.getOrNull()
                    if (intent == null) "This app has no launcher screen"
                    else try {
                        ctx.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        null
                    } catch (e: Exception) {
                        "Android blocked opening it in the background. Grant Shizuku for reliable launching."
                    }
                }
            }
            "stop" -> {
                val sh = ShizukuBridge.run("am force-stop '$pkg'")
                if (sh == null) null
                else {
                    // Without Shizuku, Android can still reclaim a background process. It may
                    // restart, so say so rather than pretending this is a force-stop.
                    ctx.getSystemService(ActivityManager::class.java).killBackgroundProcesses(pkg)
                    "Android only let Phone Server stop $pkg in the background. Grant Shizuku permission for a real force-stop."
                }
            }
            "active", "working_set", "frequent", "rare", "restricted" ->
                ShizukuBridge.run("am set-standby-bucket '$pkg' $action")
            "open" -> try {
                ctx.startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                null
            } catch (e: Exception) {
                e.message ?: "Couldn't open the app's settings"
            }
            else -> "Unknown app action"
        }
    }

    /** Re-applies the saved profile on server start (used by [ServerService]). */
    fun reapplyIfNeeded(ctx: Context) {
        val cfg = Config(ctx)
        if (!cfg.powerAuto) return
        runCatching { apply(ctx, cfg.powerProfile) }
    }
}

