package dev.phoneserver

import android.app.AppOpsManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import org.json.JSONObject

/**
 * Android side of the Permissions Center (PERM-R1): the real checks behind
 * [PermissionCore.matrix], the exact settings screen for each permission, and the runtime
 * request through the existing [PhonePermissionActivity].
 *
 * Opening a screen is never a grant: the caller re-reads the matrix afterwards and only a real
 * check turns a row green. Call/SMS permissions are only offered when the caller asks for the
 * device-control feature or the user taps them explicitly.
 */
object PermissionCenter {
    private const val PREFS = "permission_center"
    private const val KEY_ASKED = "asked"
    private const val P = "android.permission."

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun asked(ctx: Context): Set<String> = prefs(ctx).getStringSet(KEY_ASKED, emptySet()) ?: emptySet()

    fun markAsked(ctx: Context, names: Collection<String>) {
        prefs(ctx).edit().putStringSet(KEY_ASKED, (asked(ctx) + names).toSet()).apply()
    }

    fun isRuntime(name: String): Boolean =
        PermissionAuditCore.CATALOG.any { it.name == name && it.kind == PermissionAuditCore.Kind.RUNTIME }

    private fun runtimeGranted(ctx: Context): Set<String> =
        PermissionAuditCore.RUNTIME_CORE
            .filter { ctx.checkSelfPermission(it.name) == PackageManager.PERMISSION_GRANTED }
            .map { it.name }.toSet()

    /** Real platform checks for the special accesses, keyed by catalog name. */
    private fun specialChecks(ctx: Context): Map<String, Boolean> {
        val out = linkedMapOf<String, Boolean>()
        out["${P}MANAGE_EXTERNAL_STORAGE"] = Build.VERSION.SDK_INT < 30 || Environment.isExternalStorageManager()
        val ops = ctx.getSystemService(AppOpsManager::class.java)
        out["${P}PACKAGE_USAGE_STATS"] = ops == null ||
            ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName) == AppOpsManager.MODE_ALLOWED
        val power = ctx.getSystemService(PowerManager::class.java)
        out["${P}REQUEST_IGNORE_BATTERY_OPTIMIZATIONS"] = power == null || power.isIgnoringBatteryOptimizations(ctx.packageName)
        out["${P}REQUEST_INSTALL_PACKAGES"] = ctx.packageManager.canRequestPackageInstalls()
        val nm = ctx.getSystemService(NotificationManager::class.java)
        out["${P}USE_FULL_SCREEN_INTENT"] = if (Build.VERSION.SDK_INT >= 34) nm?.canUseFullScreenIntent() ?: true else true
        out["special:overlay"] = Settings.canDrawOverlays(ctx)
        out["${P}SYSTEM_ALERT_WINDOW"] = Settings.canDrawOverlays(ctx)
        out["special:notification_listener"] = PhoneControl(ctx).hasNotificationAccess()
        out["special:accessibility"] = accessibilityEnabled(ctx)
        out["special:exact_alarm"] = PhoneControl(ctx).hasExactAlarmPermission()
        return out
    }

    private fun accessibilityEnabled(ctx: Context): Boolean = runCatching {
        Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            ?.contains(ctx.packageName) == true
    }.getOrDefault(false)

    /** The live matrix for this device (used by the dashboard and the Android settings sheet). */
    fun items(ctx: Context, features: Set<String> = emptySet()): List<PermissionCore.Item> =
        PermissionCore.matrix(Build.VERSION.SDK_INT, runtimeGranted(ctx), asked(ctx), specialChecks(ctx), features = features)

    /** The live matrix plus summary, wizard order and OEM guidance. */
    fun snapshot(ctx: Context, features: Set<String> = emptySet()): JSONObject =
        PermissionCore.toJson(items(ctx, features), Build.MANUFACTURER).put("sdk", Build.VERSION.SDK_INT)

    /** The current state word of one permission, from a fresh check. */
    fun stateOf(ctx: Context, name: String, features: Set<String> = emptySet()): String {
        val items = PermissionCore.matrix(Build.VERSION.SDK_INT, runtimeGranted(ctx), asked(ctx), specialChecks(ctx), features = features)
        return items.firstOrNull { it.name == name }?.state?.name?.lowercase() ?: "unknown"
    }

    /** Launches the existing runtime-permission screen; the dialog is the phone's, not ours. */
    fun requestRuntime(ctx: Context, names: List<String>): Boolean {
        if (names.isEmpty()) return false
        markAsked(ctx, names)
        return try {
            ctx.startActivity(Intent(ctx, PhonePermissionActivity::class.java)
                .putExtra("permissions", names.toTypedArray())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun start(ctx: Context, intent: Intent): Boolean = try {
        ctx.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (_: Exception) {
        false
    }

    private fun appInfo(ctx: Context): Boolean =
        start(ctx, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}")))

    /**
     * Opens the exact system screen for [name]. Returns {ok, opened, name, state, message}:
     * [ok] only means a screen opened, never that the permission was granted.
     */
    fun openSettings(ctx: Context, name: String): JSONObject {
        val pc = PhoneControl(ctx)
        val opened = when (name) {
            "special:overlay", "${P}SYSTEM_ALERT_WINDOW" -> pc.requestOverlayPermission()
            "special:notification_listener" -> pc.requestNotificationAccess()
            "special:accessibility" -> start(ctx, Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            "special:exact_alarm" -> pc.requestExactAlarmPermission()
            "${P}PACKAGE_USAGE_STATS" -> pc.requestUsageAccess()
            "${P}REQUEST_IGNORE_BATTERY_OPTIMIZATIONS" -> pc.requestBatteryExemption()
            "${P}MANAGE_EXTERNAL_STORAGE" -> (if (Build.VERSION.SDK_INT >= 30) start(ctx, Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                Uri.parse("package:${ctx.packageName}"))) else false) || appInfo(ctx)
            "${P}REQUEST_INSTALL_PACKAGES" -> start(ctx, Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${ctx.packageName}"))) || appInfo(ctx)
            "${P}USE_FULL_SCREEN_INTENT" -> (if (Build.VERSION.SDK_INT >= 34) start(ctx, Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT,
                Uri.parse("package:${ctx.packageName}"))) else false) || appInfo(ctx)
            else -> appInfo(ctx)
        }
        return JSONObject().put("ok", opened).put("opened", opened).put("name", name)
            .put("state", stateOf(ctx, name))
            .put("message", if (opened) "Opened the settings screen; check again after granting" else "Could not open the settings screen; app info was not available either")
    }

    /** The vendor screens this phone resolves (never a dead button) and the honest reply. */
    fun oemScreens(ctx: Context) = Power.oemScreens(ctx)

    fun openOem(ctx: Context, id: String): String = Power.openOemScreen(ctx, id)
}
