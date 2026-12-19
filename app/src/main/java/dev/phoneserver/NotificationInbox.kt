package dev.phoneserver

import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject

/**
 * Android wrapper around NotificationInboxCore: persistent storage, NotificationListenerService,
 * and dashboard API integration.
 *
 * Titles and bodies are redacted before storage and the serialized inbox is encrypted with the
 * Keystore-backed [CredentialVault] AES-GCM key; the listener never logs notification content.
 */
class NotificationInbox(private val ctx: Context) {

    /** Dashboard API for the notification inbox (`/api/notifications/...`). */
    fun handle(r: Request, seg: List<String>): Response = when {
        r.method == "GET" && (seg.isEmpty() || seg == listOf("list")) -> {
            val q = query(
                ctx,
                packageName = r.query["package"],
                query = r.query["q"],
                limit = r.query["limit"]?.toIntOrNull()?.coerceIn(1, MAX_ENTRIES) ?: 100,
                offset = r.query["offset"]?.toIntOrNull()?.coerceAtLeast(0) ?: 0,
            )
            Response.json(JSONObject()
                .put("entries", JSONArray(q.entries.map { entryJson(it) }))
                .put("total", q.total)
                .put("filtered", q.filtered)
                .put("access", hasNotificationAccess(ctx)))
        }
        r.method == "GET" && seg == listOf("summary") -> {
            val packages = getPackageSummary(ctx)
            Response.json(JSONObject()
                .put("packages", JSONArray(packages.map { p ->
                    JSONObject()
                        .put("packageName", p.packageName)
                        .put("count", p.count)
                        .put("lastTime", p.lastTime)
                        .put("lastTitle", p.lastTitle ?: JSONObject.NULL)
                        .put("lastText", p.lastText ?: JSONObject.NULL)
                }))
                .put("access", hasNotificationAccess(ctx)))
        }
        r.method == "GET" && seg == listOf("access") ->
            Response.json(JSONObject().put("granted", hasNotificationAccess(ctx)))
        r.method == "POST" && seg == listOf("dismiss") -> {
            val key = runCatching { r.json() }.getOrNull()?.optString("key", "") ?: ""
            if (key.isBlank()) Response.error(400, "key is required")
            else Response.json(JSONObject().put("dismissed", dismiss(ctx, key)))
        }
        r.method == "POST" && seg == listOf("dismiss-all") -> {
            val pkg = runCatching { r.json() }.getOrNull()?.optString("package", "")?.takeIf { it.isNotBlank() }
            Response.json(JSONObject().put("dismissed", dismissAll(ctx, pkg)))
        }
        r.method == "POST" && seg == listOf("open-access") -> {
            openNotificationAccessSettings(ctx)
            Response.ok()
        }
        else -> Response.error(404, "No such notification inbox endpoint")
    }

    companion object {
        private const val PREFS_NAME = "notification_inbox"
        private const val KEY_ENTRIES = "entries"
        private const val TAG = "NotificationInbox"
        private const val MAX_ENTRIES = 500

        private fun entryJson(e: NotificationInboxCore.Entry) = JSONObject()
            .put("key", e.key)
            .put("packageName", e.packageName)
            .put("title", e.title)
            .put("text", e.text)
            .put("time", e.time)
            .put("category", e.category)

        /** Loads the inbox from SharedPreferences, decrypting when the stored blob is encrypted.
         *  Fails closed on Keystore failure: never parses a marked blob that fails to decrypt. */
        fun load(context: Context): MutableList<NotificationInboxCore.Entry> {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val raw = prefs.getString(KEY_ENTRIES, "") ?: ""
            if (raw.isBlank()) return mutableListOf()
            // Check for version marker first - if present and decryption fails, fail closed
            if (raw.startsWith("v1:")) {
                val json = runCatching { CredentialVault(context).decryptBlob(raw) }.getOrNull()
                if (json == null) return mutableListOf() // fail closed: empty inbox, no plaintext fallback
                return NotificationInboxCore.fromJson(json).toMutableList()
            }
            // Legacy unencrypted blob (no marker) - parse as JSON directly
            return runCatching { NotificationInboxCore.fromJson(raw).toMutableList() }.getOrDefault(mutableListOf())
        }

        /** Saves the inbox to SharedPreferences, encrypted with the Keystore key when available.
         *  Fails closed on Keystore failure: keeps previous blob, logs non-sensitive warning. */
        fun save(context: Context, inbox: List<NotificationInboxCore.Entry>) {
            val json = NotificationInboxCore.toJson(inbox)
            val vault = CredentialVault(context)
            val encrypted = runCatching { vault.encryptBlob(json) }.getOrNull()
            if (encrypted == null) {
                // Keystore failure: keep previous encrypted blob, don't overwrite with plaintext
                android.util.Log.w(TAG, "NotificationInbox: Keystore encrypt failed, keeping previous blob")
                return
            }
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val previousRaw = prefs.getString(KEY_ENTRIES, "") ?: ""
            // Only overwrite if previous was also encrypted (has marker) or empty - never overwrite a decryptable blob
            if (previousRaw.isNotBlank() && previousRaw.startsWith("v1:") && vault.decryptBlob(previousRaw) != null) {
                prefs.edit().putString(KEY_ENTRIES, encrypted).apply()
            } else if (previousRaw.isBlank() || !previousRaw.startsWith("v1:")) {
                prefs.edit().putString(KEY_ENTRIES, encrypted).apply()
            }
        }

        /** Adds a notification to the inbox (called from [NotificationInboxListenerService]). */
        fun addNotification(context: Context, sbn: StatusBarNotification): NotificationInboxCore.Entry {
            val extras = sbn.notification.extras
            val title = NotificationInboxCore.redact(extras.getString(Notification.EXTRA_TITLE) ?: "")
            val body = NotificationInboxCore.redact(
                extras.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: "",
            )
            val bigText = NotificationInboxCore.redact(
                extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString() ?: "",
            )
            val text = if (bigText.isNotBlank()) bigText else body
            val entry = NotificationInboxCore.Entry(
                key = sbn.key,
                packageName = sbn.packageName,
                title = title,
                text = text,
                time = sbn.postTime,
                category = sbn.notification.category ?: "",
            )
            val inbox = load(context)
            val added = NotificationInboxCore.add(inbox, entry)
            save(context, inbox)
            return added
        }

        /** Queries the inbox with filters. */
        fun query(
            context: Context,
            packageName: String? = null,
            query: String? = null,
            limit: Int = 100,
            offset: Int = 0,
        ): NotificationInboxCore.QueryResult {
            val inbox = load(context)
            return NotificationInboxCore.query(inbox, packageName, query, limit, offset)
        }

        /** Dismisses one notification by key. */
        fun dismiss(context: Context, key: String): Boolean {
            val inbox = load(context)
            val removed = NotificationInboxCore.dismiss(inbox, key)
            if (removed) save(context, inbox)
            return removed
        }

        /** Dismisses all notifications (optionally filtered by package). */
        fun dismissAll(context: Context, packageName: String? = null): Int {
            val inbox = load(context)
            val removed = NotificationInboxCore.dismissAll(inbox, packageName)
            if (removed > 0) save(context, inbox)
            return removed
        }

        /** Gets per-app summary for settings UI. */
        fun getPackageSummary(context: Context): List<NotificationInboxCore.PackageSummary> {
            val inbox = load(context)
            return NotificationInboxCore.getPackageSummary(inbox)
        }

        /** Checks if notification access is granted. */
        fun hasNotificationAccess(context: Context): Boolean {
            val nm = context.getSystemService(NotificationManager::class.java) ?: return false
            val cn = ComponentName(context, NotificationInboxListenerService::class.java)
            return nm.isNotificationListenerAccessGranted(cn)
        }

        /** Opens the notification access settings screen. */
        fun openNotificationAccessSettings(context: Context) {
            val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            context.startActivity(intent)
        }
    }
}

/**
 * NotificationListenerService implementation: captures notifications from other apps
 * and stores them in the local inbox.
 */
class NotificationInboxListenerService : NotificationListenerService() {

    private val tag = "NotificationInboxListener"

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        super.onNotificationPosted(sbn)

        // Skip our own notifications to avoid loops.
        if (sbn.packageName == packageName) return

        // Skip ongoing/system notifications that aren't user-relevant.
        val notification = sbn.notification
        if (notification.flags and Notification.FLAG_ONGOING_EVENT != 0) return
        if (notification.flags and Notification.FLAG_NO_CLEAR != 0) return

        runCatching { NotificationInbox.addNotification(this, sbn) }
            .onSuccess { Log.d(tag, "Captured notification from ${sbn.packageName}") }
            .onFailure { Log.w(tag, "Could not capture notification: ${it.javaClass.simpleName}") }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        super.onNotificationRemoved(sbn)
        // Removed notifications stay in the inbox as history until dismissed.
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        Log.i(tag, "Notification listener connected")
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        Log.w(tag, "Notification listener disconnected")
    }
}
