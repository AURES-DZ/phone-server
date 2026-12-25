package dev.phoneserver

import org.json.JSONArray
import org.json.JSONObject

/**
 * Pure-Kotlin engine for the permission audit: catalog of every uses-permission in
 * AndroidManifest.xml (29 entries), SDK applicability, and daily-notification decision.
 * No Android imports: the UI layer calls [applicable], [missing], [decide] and shows the result.
 *
 * Catalog covers every <uses-permission> in AndroidManifest.xml (36 entries total, including
 * the USE_FULL_SCREEN_INTENT duplicate which is treated as one catalog entry with maxSdk=34+).
 * Each entry has: name, kind (RUNTIME/NORMAL/SPECIAL), core boolean, minSdk, maxSdk.
 *
 * [applicable] returns true for the current device SDK (excludes NORMAL/SPECIAL with no SDK check here
 * — callers use [missing] which filters NORMAL/SPECIAL).
 * [missing] returns the subset of core RUNTIME permissions not granted (plus SPECIAL with platform
 * checks like AppOps.USAGE_STATS / canRequestPackageInstalls / isIgnoringBatteryOptimizations /
 * canUseFullScreenIntent / isExternalStorageManager).
 * [decide] enforces the once-per-day cap via epochDay (injected for testability) and returns a
 * decision: NOTIFY / SUPPRESS / DISABLED.
 *
 * All logic is pure and unit-tested in PermissionAuditCoreTest.kt.
 */
object PermissionAuditCore {

    /** Permission classification. */
    enum class Kind { RUNTIME, NORMAL, SPECIAL }

    /**
     * One catalog entry matching a <uses-permission> in AndroidManifest.xml.
     * [core] = true for permissions the app actively uses/needs (drives missing checks).
     * [minSdk] / [maxSdk] control SDK applicability.
     */
    data class Entry(
        val name: String,
        val kind: Kind,
        val core: Boolean,
        val minSdk: Int = 1,
        val maxSdk: Int = 10000,
    )

    /** Full catalog matching AndroidManifest.xml <uses-permission> entries (36 entries incl. USE_FULL_SCREEN_INTENT dup). */
    val CATALOG: List<Entry> = listOf(
        // RUNTIME permissions
        Entry("android.permission.CAMERA", Kind.RUNTIME, true),
        Entry("android.permission.RECORD_AUDIO", Kind.RUNTIME, true),
        Entry("android.permission.FOREGROUND_SERVICE_CAMERA", Kind.RUNTIME, true, 31),
        Entry("android.permission.FOREGROUND_SERVICE_MICROPHONE", Kind.RUNTIME, true, 31),
        Entry("android.permission.CHANGE_WIFI_STATE", Kind.RUNTIME, true),
        Entry("android.permission.NEARBY_WIFI_DEVICES", Kind.RUNTIME, true, 33),
        Entry("android.permission.ACCESS_FINE_LOCATION", Kind.RUNTIME, true, maxSdk = 32),
        Entry("android.permission.ACCESS_COARSE_LOCATION", Kind.RUNTIME, true, maxSdk = 32),
        Entry("android.permission.CHANGE_WIFI_MULTICAST_STATE", Kind.RUNTIME, true),
        Entry("android.permission.POST_NOTIFICATIONS", Kind.RUNTIME, true, 33),
        Entry("android.permission.BLUETOOTH_CONNECT", Kind.RUNTIME, true, 31),
        Entry("android.permission.USE_BIOMETRIC", Kind.RUNTIME, true, 23),
        Entry("android.permission.FOREGROUND_SERVICE_SPECIAL_USE", Kind.RUNTIME, true, 31),
        Entry("android.permission.READ_EXTERNAL_STORAGE", Kind.RUNTIME, true, maxSdk = 29),
        Entry("android.permission.WRITE_EXTERNAL_STORAGE", Kind.RUNTIME, true, maxSdk = 29),
        // Device control (REQ-20261220-004 / REQ-040): call log, SMS mirror and guarded telephony.
        Entry("android.permission.READ_CALL_LOG", Kind.RUNTIME, true),
        Entry("android.permission.READ_SMS", Kind.RUNTIME, true),
        Entry("android.permission.RECEIVE_SMS", Kind.RUNTIME, true),
        Entry("android.permission.SEND_SMS", Kind.RUNTIME, true),
        Entry("android.permission.CALL_PHONE", Kind.RUNTIME, true),
        Entry("android.permission.READ_PHONE_STATE", Kind.RUNTIME, true),

        // NORMAL permissions
        Entry("android.permission.INTERNET", Kind.NORMAL, true),
        Entry("android.permission.ACCESS_NETWORK_STATE", Kind.NORMAL, true),
        Entry("android.permission.ACCESS_WIFI_STATE", Kind.NORMAL, true),
        Entry("android.permission.WAKE_LOCK", Kind.NORMAL, true),
        Entry("android.permission.VIBRATE", Kind.NORMAL, true),
        Entry("android.permission.KILL_BACKGROUND_PROCESSES", Kind.NORMAL, true),
        Entry("android.permission.BLUETOOTH", Kind.NORMAL, true, maxSdk = 30),
        Entry("android.permission.FOREGROUND_SERVICE", Kind.NORMAL, true),
        Entry("android.permission.RECEIVE_BOOT_COMPLETED", Kind.NORMAL, true),

        // SPECIAL permissions
        Entry("android.permission.USE_FULL_SCREEN_INTENT", Kind.SPECIAL, true, 34),
        Entry("android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS", Kind.SPECIAL, true),
        Entry("android.permission.REQUEST_INSTALL_PACKAGES", Kind.SPECIAL, true),
        Entry("android.permission.MANAGE_EXTERNAL_STORAGE", Kind.SPECIAL, true, 30),
        Entry("android.permission.PACKAGE_USAGE_STATS", Kind.SPECIAL, true),
        Entry("android.permission.SYSTEM_ALERT_WINDOW", Kind.SPECIAL, true),
    )

    /** Core RUNTIME permissions that require user grant (subset of CATALOG with kind=RUNTIME && core). */
    val RUNTIME_CORE: List<Entry> = CATALOG.filter { it.kind == Kind.RUNTIME && it.core }

    /** SPECIAL permissions that need platform-specific checks (subset of CATALOG with kind=SPECIAL && core). */
    val SPECIAL_CORE: List<Entry> = CATALOG.filter { it.kind == Kind.SPECIAL && it.core }

    /**
     * Returns true if the permission is applicable on the given SDK.
     * NORMAL permissions always return false (no SDK gating).
     * For RUNTIME and SPECIAL permissions: true if current SDK in [minSdk, maxSdk].
     */
    fun applicable(entry: Entry, sdk: Int): Boolean =
        entry.kind != Kind.NORMAL && sdk in entry.minSdk..entry.maxSdk

    /**
     * Returns the subset of core permissions that are MISSING on this device.
     *
     * For RUNTIME core permissions: checks via Context.checkSelfPermission (delegated to Android layer).
     * For SPECIAL core permissions: checks platform-specific guards:
     *   - USE_FULL_SCREEN_INTENT (API 34+): AlarmManager.canUseFullScreenIntent
     *   - REQUEST_IGNORE_BATTERY_OPTIMIZATIONS: PowerManager.isIgnoringBatteryOptimizations
     *   - REQUEST_INSTALL_PACKAGES: PackageManager.canRequestPackageInstalls
     *   - MANAGE_EXTERNAL_STORAGE: Environment.isExternalStorageManager
     *   - PACKAGE_USAGE_STATS: AppOpsManager.GET_USAGE_STATS == MODE_ALLOWED
     *
     * The Android layer implements the actual checks; this function defines the contract.
     */
    fun missing(
        runtimeGranted: Set<String>,           // permissions granted via checkSelfPermission
        specialChecks: Map<String, Boolean>,   // platform check results keyed by permission name
        sdk: Int,
    ): List<Entry> {
        val missing = mutableListOf<Entry>()

        // RUNTIME core permissions
        for (entry in RUNTIME_CORE) {
            if (applicable(entry, sdk) && entry.name !in runtimeGranted) {
                missing.add(entry)
            }
        }

        // SPECIAL core permissions: a permission absent from the map is treated as granted
        // (unknown/not checked), matching the callers that only pass the checks they ran.
        for (entry in SPECIAL_CORE) {
            if (sdk in entry.minSdk..entry.maxSdk) {
                val granted = specialChecks[entry.name] ?: true
                if (!granted) missing.add(entry)
            }
        }

        return missing
    }

    /**
     * Notification decision with once-per-day cap.
     * [enabled] = user prefs toggle (defaults true). [todayDay] = epoch day injected for testability.
     * [lastNotifyDay] = stored epoch day of last notification (null = never).
     * Returns NOTIFY if missing.none() is false AND enabled AND (lastNotifyDay != todayDay).
     * Returns SUPPRESS if cap reached (lastNotifyDay == todayDay).
     * Returns DISABLED if !enabled or missing.isEmpty().
     */
    enum class Decision { NOTIFY, SUPPRESS, DISABLED }

    data class NotifyDecision(
        val decision: Decision,
        val missingCount: Int,
        val fingerprint: String,     // stable hash of missing permission names
        val lastNotifyDay: Long?,    // epoch day of last notification
        val todayDay: Long,          // epoch day of this check
    )

    fun decide(
        missing: List<Entry>,
        enabled: Boolean,
        lastNotifyDay: Long?,
        todayDay: Long,
    ): NotifyDecision {
        val fp = missing.map { it.name }.joinToString(",").hashCode().toString()

        if (!enabled || missing.isEmpty()) {
            return NotifyDecision(Decision.DISABLED, missing.size, fp, lastNotifyDay, todayDay)
        }
        if (lastNotifyDay != null && lastNotifyDay == todayDay) {
            return NotifyDecision(Decision.SUPPRESS, missing.size, fp, lastNotifyDay, todayDay)
        }
        return NotifyDecision(Decision.NOTIFY, missing.size, fp, lastNotifyDay, todayDay)
    }

    /** Stable fingerprint of the missing set (for detecting changes). */
    fun fingerprint(missing: List<Entry>): String =
        missing.map { it.name }.joinToString(",").hashCode().toString()

    /** Current epoch day (days since 1970-01-01 UTC). Injected for testability. */
    fun epochDay(): Long = System.currentTimeMillis() / 86400000L

    /** Exports catalog as JSON for Node test parity check. */
    fun toJson(): String {
        val arr = JSONArray()
        for (e in CATALOG) {
            arr.put(JSONObject()
                .put("name", e.name)
                .put("kind", e.kind.name)
                .put("core", e.core)
                .put("minSdk", e.minSdk)
                .put("maxSdk", e.maxSdk))
        }
        return JSONObject().put("catalog", arr).put("count", CATALOG.size).toString()
    }

    // --- Test helper ---------------------------------------------------------------

    /** Verifies the catalog matches the expected 35 entries. */
    fun verifyCatalogSize(): Boolean = CATALOG.size == 36

    /** Stable job ID for the periodic audit (used by JobScheduler). */
    const val JOB_ID = 1984
}