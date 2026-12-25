package dev.phoneserver

import android.app.AppOpsManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.provider.Settings
import java.util.concurrent.TimeUnit

/**
 * Android wrapper around PermissionAuditCore: performs platform-specific permission checks,
 * manages the daily notification cap via prefs, and fires the local notification.
 * Called from MainActivity (beside BootWatchdog) and ServerService at startup.
 */
object PermissionAudit {

    private const val PREFS_NAME = "perm_audit"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_LAST_NOTIFY_DAY = "last_notify_day"
    private const val CHANNEL_ID = "perm_audit"
    private const val NOTIF_ID = 1984

    /**
     * Runs the audit: builds the missing-permission list, evaluates the notification decision,
     * fires a local notification if needed, and schedules the next 24h job.
     * Call from MainActivity.onCreate (beside BootWatchdog.schedule) and ServerService.onCreate.
     */
    fun runAudit(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val enabled = prefs.getBoolean(KEY_ENABLED, true)
        val lastNotifyDay = prefs.getLong(KEY_LAST_NOTIFY_DAY, -1).takeIf { it >= 0 }

        val missing = findMissingPermissions(context)
        val todayDay = PermissionAuditCore.epochDay()

        // Convert missing permission names to Core Entry objects using the catalog
        val coreMissing = PermissionAuditCore.CATALOG.filter { entry ->
            entry.kind == PermissionAuditCore.Kind.RUNTIME || entry.kind == PermissionAuditCore.Kind.SPECIAL
        }.filter { entry ->
            entry.name in missing
        }

        val decision = PermissionAuditCore.decide(
            missing = coreMissing,
            enabled = enabled,
            lastNotifyDay = lastNotifyDay,
            todayDay = todayDay,
        )

        // Update prefs
        prefs.edit().apply {
            if (decision.decision == PermissionAuditCore.Decision.NOTIFY) {
                putLong(KEY_LAST_NOTIFY_DAY, todayDay)
            }
            putBoolean(KEY_ENABLED, enabled) // persist default if missing
        }.apply()

        // Fire notification if needed
        if (decision.decision == PermissionAuditCore.Decision.NOTIFY) {
            fireNotification(context, decision.missingCount)
        }

        // Schedule next 24h run
        scheduleNextRun(context)
    }

    /**
     * Builds the missing-permission list by checking RUNTIME grants and SPECIAL guards.
     * Iterates over PermissionAuditCore catalog instead of hardcoded list.
     */
    fun findMissingPermissions(context: Context): List<String> {
        val missing = mutableListOf<String>()
        val sdk = Build.VERSION.SDK_INT

        // RUNTIME core permissions from Core catalog (excludes NORMAL)
        for (entry in PermissionAuditCore.RUNTIME_CORE) {
            if (shouldCheckRuntime(entry.name, sdk) && context.checkSelfPermission(entry.name) != PackageManager.PERMISSION_GRANTED) {
                missing.add(entry.name)
            }
        }

        // SPECIAL permissions
        if (!Settings.canDrawOverlays(context)) {
            missing.add("android.permission.SYSTEM_ALERT_WINDOW")
        }

        if (Build.VERSION.SDK_INT >= 34) {
            val nm = context.getSystemService(NotificationManager::class.java)
            if (nm != null && !nm.canUseFullScreenIntent()) {
                missing.add("android.permission.USE_FULL_SCREEN_INTENT")
            }
        }

        val powerManager = context.getSystemService(PowerManager::class.java)
        if (powerManager != null && !powerManager.isIgnoringBatteryOptimizations(context.packageName)) {
            missing.add("android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS")
        }

        if (!context.packageManager.canRequestPackageInstalls()) {
            missing.add("android.permission.REQUEST_INSTALL_PACKAGES")
        }

        if (Build.VERSION.SDK_INT >= 30) {
            if (!Environment.isExternalStorageManager()) {
                missing.add("android.permission.MANAGE_EXTERNAL_STORAGE")
            }
        }

        val appOps = context.getSystemService(AppOpsManager::class.java)
        if (appOps != null) {
            val mode = appOps.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), context.packageName)
            if (mode != AppOpsManager.MODE_ALLOWED) {
                missing.add("android.permission.PACKAGE_USAGE_STATS")
            }
        }

        return missing
    }

    private fun shouldCheckRuntime(perm: String, sdk: Int): Boolean {
        // Only check if SDK is in the permission's range
        return when (perm) {
            "android.permission.FOREGROUND_SERVICE_CAMERA" -> sdk >= 31
            "android.permission.FOREGROUND_SERVICE_MICROPHONE" -> sdk >= 31
            "android.permission.NEARBY_WIFI_DEVICES" -> sdk >= 33
            "android.permission.ACCESS_FINE_LOCATION" -> sdk <= 32
            "android.permission.ACCESS_COARSE_LOCATION" -> sdk <= 32
            "android.permission.POST_NOTIFICATIONS" -> sdk >= 33
            "android.permission.BLUETOOTH_CONNECT" -> sdk >= 31
            "android.permission.USE_BIOMETRIC" -> sdk >= 23
            "android.permission.FOREGROUND_SERVICE_SPECIAL_USE" -> sdk >= 31
            "android.permission.READ_EXTERNAL_STORAGE" -> sdk <= 29
            "android.permission.WRITE_EXTERNAL_STORAGE" -> sdk <= 29
            else -> true
        }
    }

    /**
     * Fires a local notification summarizing missing permissions.
     * Click opens SettingsActivity with extra to open the permissions sheet.
     */
    private fun fireNotification(context: Context, missingCount: Int) {
        val decision = Notify.decideFor(
            context,
            "permissions",
            NotifyPolicyCore.Category.SERVICE,
            NotifyPolicyCore.Severity.INFO,
        )
        if (!decision.notify) return

        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.perm_audit_channel),
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = context.getString(R.string.perm_audit_channel_desc)
        }
        nm.createNotificationChannel(channel)

        val intent = Intent(context, SettingsActivity::class.java).apply {
            putExtra("open_permissions_sheet", true)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            context, 0, intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val title = context.getString(R.string.perm_missing_title)
        val body = context.getString(R.string.perm_missing_body, missingCount)

        val notification = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(Notification.BigTextStyle().bigText(body))
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .setCategory(Notification.CATEGORY_STATUS)
            .build()

        nm.notify(NOTIF_ID, notification)
    }

    /**
     * Schedules the next 24h run via JobScheduler (persisted across reboots).
     * Mirrors BootWatchdog pattern.
     */
    fun scheduleNextRun(context: Context) {
        val js = context.getSystemService(android.app.job.JobScheduler::class.java) ?: return
        val component = android.content.ComponentName(context, PermissionAuditJobService::class.java)
        val job = android.app.job.JobInfo.Builder(PermissionAuditCore.JOB_ID, component)
            .setPeriodic(TimeUnit.HOURS.toMillis(24))
            .setPersisted(true)
            .setRequiredNetworkType(android.app.job.JobInfo.NETWORK_TYPE_NONE)
            .build()
        js.schedule(job)
    }

    /** Enables/disables the audit (persisted in prefs). */
    fun setEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    fun isEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_ENABLED, true)
}
