package dev.phoneserver

import org.json.JSONArray
import org.json.JSONObject

/**
 * Pure rules for the Phone Control Center: which mechanism each action really needs, what a bulk
 * action may run over a selection of apps, and how device values are clamped before they reach the
 * phone. Android-free so the guards are unit-tested (`PhoneControlCoreTest`) and shared by the
 * dashboard API.
 *
 * Honesty is the whole point: an action is only "available" when the mechanism the code actually
 * uses is present, and otherwise it carries the translation key that explains what is missing.
 */
object PhoneControlCore {
    /** Available through a normal Android API, a system dialog or a device-admin path. */
    const val PLAIN = "plain"
    /** No direct mechanism: the action only opens the relevant system settings panel. */
    const val PANEL = "panel"
    /** Available only with Shizuku (the ADB bridge). */
    const val SHIZUKU = "shizuku"
    /** Available only as the device owner. */
    const val OWNER = "owner"
    /** Available through `su` (a rooted phone). */
    const val ROOT = "root"
    /** Not possible with what is present. */
    const val NONE = "none"

    /** Bulk actions the dashboard may run over several apps at once. */
    val BULK_ACTIONS = listOf("stop", "limit", "clear", "disable")

    /** Standby buckets accepted by `am set-standby-bucket`. */
    val STANDBY_BUCKETS = setOf("active", "working_set", "frequent", "rare", "restricted")

    /** Automatic-brightness modes accepted by the brightness endpoint. */
    val DND_MODES = 0..3

    private const val MIN_TIMEOUT_MS = 5_000L
    private const val MAX_TIMEOUT_MS = 30L * 60_000L

    /**
     * One row of the "What Android allows" matrix. [plain] is a normal API, a system settings or
     * deep-link path, or an active device administrator; [shizuku] and [owner] are the stronger
     * mechanisms that unlock the same action.
     */
    private data class Entry(
        val id: String,
        val group: String,
        val plain: Boolean = false,
        val panel: Boolean = false,
        val admin: Boolean = false,
        val shizuku: Boolean = false,
        val owner: Boolean = false,
        val root: Boolean = false,
        val permission: String? = null,
    )

    private val MATRIX = listOf(
        Entry("open", "apps", plain = true),
        Entry("stop", "apps", shizuku = true, root = true),
        Entry("disable", "apps", shizuku = true, root = true),
        Entry("clear", "apps", plain = true, shizuku = true, root = true),
        Entry("permission", "apps", plain = true),
        Entry("uninstall", "apps", plain = true),
        Entry("limit", "apps", shizuku = true, root = true),
        Entry("network", "device", panel = true, shizuku = true, root = true),
        Entry("hotspot", "device", panel = true, shizuku = true, root = true),
        Entry("display", "device", plain = true, shizuku = true, root = true),
        Entry("volume", "device", plain = true, shizuku = true, root = true),
        Entry("dnd", "device", plain = true, shizuku = true, root = true),
        Entry("screenshot", "device", shizuku = true, root = true),
        Entry("shell", "advanced", shizuku = true, root = true),
        Entry("lock", "admin", admin = true),
        Entry("wipe", "admin", admin = true),
        Entry("calllog", "device", permission = "READ_CALL_LOG"),
        Entry("sms-read", "device", permission = "READ_SMS"),
        Entry("sms-send", "device", permission = "SEND_SMS"),
        Entry("dial", "device", plain = true),
        Entry("call", "device", permission = "CALL_PHONE"),
    )

    /** True when the action can run right now with the capabilities the phone reports. */
    private fun available(
        e: Entry,
        shizukuReady: Boolean,
        deviceOwner: Boolean,
        adminActive: Boolean,
        rootReady: Boolean,
        permissions: Map<String, Boolean> = emptyMap(),
    ): Boolean {
        if (e.permission != null && permissions[e.permission] != true) return false
        return e.plain || e.panel || (e.admin && adminActive) || (e.shizuku && shizukuReady) ||
            (e.owner && deviceOwner) || (e.root && rootReady)
    }

    /**
     * The mechanism the code will actually use right now, strongest first: root, Shizuku,
     * owner, then a plain API/admin path, and only then a settings panel. (Returning PLAIN
     * first used to mask the real tier — and claimed panel-only toggles "worked now".)
     */
    private fun mode(
        e: Entry,
        shizukuReady: Boolean,
        deviceOwner: Boolean,
        adminActive: Boolean,
        rootReady: Boolean,
        permissions: Map<String, Boolean> = emptyMap(),
    ): String = when {
        e.permission != null && permissions[e.permission] != true -> NONE
        e.root && rootReady -> ROOT
        e.shizuku && shizukuReady -> SHIZUKU
        e.owner && deviceOwner -> OWNER
        e.admin && adminActive -> PLAIN
        e.plain -> PLAIN
        e.panel -> PANEL
        else -> NONE
    }

    /** The translation key that explains why an action is disabled, or null when it is available. */
    private fun reason(e: Entry, mode: String, permissions: Map<String, Boolean> = emptyMap()): String? = if (mode != NONE) null else when {
        e.permission != null && permissions[e.permission] != true -> "phone.cap.needPermission"
        e.root && e.shizuku -> "phone.cap.needRootOrShizuku"
        e.root -> "phone.cap.needRoot"
        e.admin -> "phone.cap.needAdmin"
        e.shizuku -> "phone.cap.needShizuku"
        e.owner -> "phone.cap.needOwner"
        else -> "phone.cap.unsupported"
    }

    /**
     * What Android allows on this phone, as the dashboard renders it. Each row carries the action
     * id, its group, the usable [mode] and, when disabled, the [reason] translation key.
     */
    fun matrix(
        shizukuReady: Boolean,
        deviceOwner: Boolean,
        adminActive: Boolean,
        rootReady: Boolean = false,
        permissions: Map<String, Boolean> = emptyMap(),
    ): JSONArray {
        val out = JSONArray()
        for (e in MATRIX) {
            val m = mode(e, shizukuReady, deviceOwner, adminActive, rootReady, permissions)
            val obj = JSONObject()
                .put("id", e.id)
                .put("group", e.group)
                .put("available", available(e, shizukuReady, deviceOwner, adminActive, rootReady, permissions))
                .put("mode", m)
                .put("reason", reason(e, m, permissions) ?: JSONObject.NULL)
            if (e.permission != null) obj.put("permission", "android.permission." + e.permission)
            out.put(obj)
        }
        return out
    }

    /** A real Android package name, before it is put into a shell command. */
    fun validPackage(pkg: String?): Boolean = PowerCore.validPackage(pkg)

    /** Valid, de-duplicated package names from a dashboard selection, order preserved. */
    fun cleanPackages(raw: Iterable<String>): List<String> {
        val seen = LinkedHashSet<String>()
        for (name in raw) {
            val trimmed = name.trim()
            if (validPackage(trimmed)) seen.add(trimmed)
        }
        return seen.toList()
    }

    fun validBulkAction(action: String): Boolean = action in BULK_ACTIONS

    /**
     * Every bulk action goes through the privileged shell (`PhoneControl.bulk`), so it needs
     * Shizuku or root. Anything outside [BULK_ACTIONS] is not a bulk action and must not claim
     * the bulk privilege gate (previously any string except "open" returned true).
     */
    fun bulkNeedsShizuku(action: String): Boolean = action in BULK_ACTIONS

    fun validStandbyBucket(bucket: String): Boolean = bucket in STANDBY_BUCKETS

    /** Screen brightness is 0–255 on Android. */
    fun clampBrightness(value: Int): Int = value.coerceIn(0, 255)

    /** Media volume on the dashboard is a percentage. */
    fun clampVolume(level: Int): Int = level.coerceIn(0, 100)

    /** Screen timeout: 5 seconds to 30 minutes. */
    fun clampTimeout(ms: Long): Long = ms.coerceIn(MIN_TIMEOUT_MS, MAX_TIMEOUT_MS)

    /** Do Not Disturb: 0 off, 1 total silence, 2 alarms only, 3 priority only. */
    fun validDnd(mode: Int): Boolean = mode in DND_MODES

    /** A coarse group for a requested runtime permission, for the app permissions list. */
    fun permissionGroup(permission: String): String = when {
        permission.startsWith("android.permission.CAMERA") -> "camera"
        permission.startsWith("android.permission.RECORD_AUDIO") -> "microphone"
        permission.startsWith("android.permission.READ_CONTACTS") ||
            permission.startsWith("android.permission.WRITE_CONTACTS") ||
            permission.startsWith("android.permission.GET_ACCOUNTS") -> "contacts"
        permission.startsWith("android.permission.ACCESS_FINE_LOCATION") ||
            permission.startsWith("android.permission.ACCESS_COARSE_LOCATION") ||
            permission.startsWith("android.permission.ACCESS_BACKGROUND_LOCATION") -> "location"
        permission.startsWith("android.permission.READ_SMS") ||
            permission.startsWith("android.permission.RECEIVE_SMS") ||
            permission.startsWith("android.permission.SEND_SMS") -> "sms"
        permission.startsWith("android.permission.READ_PHONE_STATE") ||
            permission.startsWith("android.permission.CALL_PHONE") -> "phone"
        permission.startsWith("android.permission.READ_CALENDAR") ||
            permission.startsWith("android.permission.WRITE_CALENDAR") -> "calendar"
        permission.startsWith("android.permission.READ_EXTERNAL_STORAGE") ||
            permission.startsWith("android.permission.WRITE_EXTERNAL_STORAGE") ||
            permission.startsWith("android.permission.MANAGE_EXTERNAL_STORAGE") -> "storage"
        else -> "other"
    }
}
