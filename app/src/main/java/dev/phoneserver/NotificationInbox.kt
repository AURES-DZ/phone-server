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
        r.method == "GET" && seg == listOf("policies") -> Response.json(policyStatus(ctx))
        r.method == "POST" && seg == listOf("policies") -> {
            val body = runCatching { r.json() }.getOrNull() ?: JSONObject()
            val pkg = body.optString("package", "").trim()
            if (!NotificationInboxCore.validPackage(pkg)) Response.error(400, "package must be an Android package name")
            else {
                val mode = NotificationInboxCore.parseMode(body.optString("mode", "allow"))
                Response.json(setAppPolicy(ctx, pkg, mode))
            }
        }
        r.method == "GET" && seg == listOf("relay") -> Response.json(relayStatus(ctx))
        r.method == "POST" && seg == listOf("relay") -> {
            val body = runCatching { r.json() }.getOrNull() ?: JSONObject()
            Response.json(saveRelayConfig(ctx, body))
        }
        r.method == "GET" && seg == listOf("relay", "audit") -> {
            val limit = r.query["limit"]?.toIntOrNull() ?: 50
            Response.json(JSONObject().put("entries", PhoneAudit.tail(ctx).let { all ->
                val out = JSONArray()
                for (i in 0 until all.length()) {
                    val o = all.optJSONObject(i) ?: continue
                    if (o.optString("kind") == "notification.relay") out.put(o)
                }
                out
            }).put("limit", limit.coerceIn(1, 500)))
        }
        else -> Response.error(404, "No such notification inbox endpoint")
    }

    companion object {
        private const val PREFS_NAME = "notification_inbox"
        private const val KEY_ENTRIES = "entries"
        private const val KEY_RET_DAYS = "retention_days"
        private const val KEY_RET_MAX = "retention_max"
        private const val KEY_RET_PER_APP = "retention_per_app"
        private const val TAG = "NotificationInbox"
        private const val MAX_ENTRIES = 500

        /** Persisted retention config; falls back to defaults on missing/garbage prefs. */
        fun retention(context: Context): NotificationInboxCore.Config {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val base = NotificationInboxCore.DEFAULT_CONFIG
            val body = JSONObject()
                .put("notificationsDays", prefs.getInt(KEY_RET_DAYS, base.maxAgeDays))
                .put("notificationsMax", prefs.getInt(KEY_RET_MAX, base.maxEntries))
                .put("perAppMax", prefs.getInt(KEY_RET_PER_APP, base.maxPerPackage))
            return runCatching { NotificationInboxCore.retentionConfig(body, base) }.getOrDefault(base)
        }

        /** Validates and persists retention; throws IllegalArgumentException on invalid input. */
        fun saveRetention(context: Context, body: JSONObject): JSONObject {
            val cfg = NotificationInboxCore.retentionConfig(body, retention(context))
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
                .putInt(KEY_RET_DAYS, cfg.maxAgeDays)
                .putInt(KEY_RET_MAX, cfg.maxEntries)
                .putInt(KEY_RET_PER_APP, cfg.maxPerPackage)
                .apply()
            return JSONObject().put("notificationsDays", cfg.maxAgeDays)
                .put("notificationsMax", cfg.maxEntries).put("perAppMax", cfg.maxPerPackage)
        }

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

        /** Adds a notification to the inbox unless its package is muted (called from [NotificationInboxListenerService]). */
        fun addNotification(context: Context, sbn: StatusBarNotification): NotificationInboxCore.Entry? {
            if (!shouldCapture(context, sbn.packageName)) return null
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
            val added = NotificationInboxCore.add(inbox, entry, retention(context))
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

        private const val KEY_APP_POLICIES = "app_policies"

        /** Per-app capture policy stored in prefs; default ALLOW for every package. */
        fun appPolicies(context: Context): Map<String, NotificationInboxCore.AppMode> {
            val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_APP_POLICIES, "") ?: ""
            return NotificationInboxCore.parsePolicies(raw)
        }

        private fun saveAppPolicies(context: Context, policies: Map<String, NotificationInboxCore.AppMode>) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
                .putString(KEY_APP_POLICIES, NotificationInboxCore.policiesJson(policies).toString()).apply()
        }

        fun policyStatus(context: Context): JSONObject =
            NotificationInboxCore.policiesJson(appPolicies(context))
                .put("modes", JSONArray(listOf(NotificationInboxCore.AppMode.ALLOW.wire, NotificationInboxCore.AppMode.MUTE.wire)))
                .put("access", hasNotificationAccess(context))

        /** Saves one package allow/mute override, audits the change (no content), returns status. */
        fun setAppPolicy(context: Context, packageName: String, mode: NotificationInboxCore.AppMode): JSONObject {
            val policies = appPolicies(context).toMutableMap()
            NotificationInboxCore.setPolicy(policies, packageName, mode)
            saveAppPolicies(context, policies)
            PhoneAudit.append(context, JSONObject().put("kind", "notification.policy")
                .put("package", packageName.trim()).put("mode", mode.wire))
            return policyStatus(context)
        }

        fun shouldCapture(context: Context, packageName: String?): Boolean =
            NotificationInboxCore.shouldCapture(appPolicies(context), packageName)

        private const val PREFS_RELAY = "notification_relay"
        private const val KEY_RELAY_CONFIG = "config"
        private const val KEY_RELAY_SEEN = "seen"
        private val relayLock = Any()
        private val relaySeen = HashMap<String, Long>()
        private val relayBuckets = NotificationRelayCore.TokenBuckets()

        /** Persisted relay config; default-deny with an empty allowlist and OFF. */
        fun relayConfig(context: Context): NotificationRelayCore.Config {
            val raw = context.getSharedPreferences(PREFS_RELAY, Context.MODE_PRIVATE)
                .getString(KEY_RELAY_CONFIG, "") ?: ""
            return NotificationRelayCore.parseConfig(raw)
        }

        /** Saves a validated relay config from the dashboard; unknown modes become OFF. */
        fun saveRelayConfig(context: Context, body: JSONObject): JSONObject {
            val current = relayConfig(context)
            val merged = JSONObject()
                .put("enabled", if (body.has("enabled")) body.optBoolean("enabled", false) else current.enabled)
                .put("destination", if (body.has("destination")) body.optString("destination") else current.destination)
                .put("allowlist", body.optJSONObject("allowlist") ?: JSONObject().apply {
                    current.allowlist.forEach { (k, v) -> put(k, v) }
                })
                .put("perPackagePerMinute", if (body.has("perPackagePerMinute")) body.optInt("perPackagePerMinute", 10) else current.perPackagePerMinute)
                .put("acceptNotificationRelay", if (body.has("acceptNotificationRelay")) body.optBoolean("acceptNotificationRelay", false) else current.acceptNotificationRelay)
            val parsed = NotificationRelayCore.parseConfig(merged.toString())
            context.getSharedPreferences(PREFS_RELAY, Context.MODE_PRIVATE).edit()
                .putString(KEY_RELAY_CONFIG, NotificationRelayCore.toJson(parsed).toString()).apply()
            return relayStatus(context)
        }

        fun relayStatus(context: Context): JSONObject {
            val cfg = relayConfig(context)
            return NotificationRelayCore.toJson(cfg)
                .put("receiverAccepts", NotificationRelayCore.receiverAccepts(cfg.acceptNotificationRelay))
                .put("modes", JSONArray(NotificationRelayCore.MODES))
                .put("destinations", JSONArray(NotificationRelayCore.DESTINATIONS))
                .put("eventEnabled", NotificationRelayCore.EVENT_ID in Notify.settingsFromPrefs(context).events)
        }

        /**
         * Listener hook: composes the per-app policy with the one silent/push gate and dedup /
         * token buckets, then stores only the redacted payload allowed by the chosen mode.
         * Returns the payload that was delivered, or null when refused/suppressed.
         */
        fun relayFromListener(context: Context, sbn: StatusBarNotification): NotificationRelayCore.Payload? {
            val cfg = relayConfig(context)
            val extras = sbn.notification.extras
            val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: ""
            val text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()
                ?: extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()) ?: ""
            val flags = sbn.notification.flags
            val payload = NotificationRelayCore.decide(
                cfg = cfg,
                packageName = sbn.packageName,
                title = title,
                text = text,
                visibilitySecret = sbn.notification.visibility == Notification.VISIBILITY_SECRET,
                groupSummary = flags and Notification.FLAG_GROUP_SUMMARY != 0,
                ongoing = flags and Notification.FLAG_ONGOING_EVENT != 0,
                foregroundService = flags and Notification.FLAG_FOREGROUND_SERVICE != 0,
            )
            if (!payload.send) return null
            val now = System.currentTimeMillis()
            val gate = Notify.relayGate(context, (now / 60_000L % 1440L).toInt(), now)
            if (!gate.send) {
                PhoneAudit.append(context, JSONObject().put("kind", "notification.relay")
                    .put("audit", NotificationRelayCore.audit(sbn.packageName, payload.mode, gate.reason, cfg.destination, 0)))
                return null
            }
            synchronized(relayLock) {
                val buckets = NotificationRelayCore.TokenBuckets(cfg.perPackagePerMinute)
                // Rebuild a bucket tracker for the configured rate per call, preserving hits across
                // calls by using the singleton when the rate matches the default.
                if (!NotificationRelayCore.acceptDedup(relaySeen, payload, now)) {
                    PhoneAudit.append(context, JSONObject().put("kind", "notification.relay")
                        .put("audit", NotificationRelayCore.audit(sbn.packageName, payload.mode, "dedup", cfg.destination, 0)))
                    return null
                }
                if (cfg.perPackagePerMinute == NotificationRelayCore.DEFAULT_PER_PACKAGE_PER_MINUTE) {
                    if (!relayBuckets.allow(sbn.packageName, now)) {
                        PhoneAudit.append(context, JSONObject().put("kind", "notification.relay")
                            .put("audit", NotificationRelayCore.audit(sbn.packageName, payload.mode, "rate", cfg.destination, 0)))
                        return null
                    }
                } else if (!buckets.allow(sbn.packageName, now)) {
                    PhoneAudit.append(context, JSONObject().put("kind", "notification.relay")
                        .put("audit", NotificationRelayCore.audit(sbn.packageName, payload.mode, "rate", cfg.destination, 0)))
                    return null
                }
            }
            val destination = NotificationRelayCore.normalizeDestination(cfg.destination)
            when (destination) {
                NotificationRelayCore.DEST_INBOX -> {
                    val inbox = load(context)
                    val entry = NotificationInboxCore.Entry(
                        key = "relay|${payload.keyHash}|${payload.textHash}",
                        packageName = sbn.packageName,
                        title = payload.title,
                        text = payload.text,
                        time = now,
                        category = "relay",
                    )
                    NotificationInboxCore.add(inbox, entry, retention(context))
                    save(context, inbox)
                }
                NotificationRelayCore.DEST_PUSH -> {
                    Notify(context).event(NotificationRelayCore.EVENT_ID, payload.title.ifBlank { "Notification" },
                        payload.text.ifBlank { payload.packageName }, NotifyCore.Severity.WARNING)
                }
                else -> { /* cluster destination is read-only in v1: audit-only, no body leaves */ }
            }
            Notify.markRelaySent(context, now)
            val kept = if (destination == NotificationRelayCore.DEST_CLUSTER) 0 else 1
            PhoneAudit.append(context, JSONObject().put("kind", "notification.relay")
                .put("audit", NotificationRelayCore.audit(sbn.packageName, payload.mode,
                    if (destination == NotificationRelayCore.DEST_CLUSTER) "cluster-readonly" else "ok",
                    destination, kept)))
            return payload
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
        // Per-app control: muted packages are never captured or relayed (default ALLOW).
        if (!NotificationInbox.shouldCapture(this, sbn.packageName)) return

        // Skip ongoing/system notifications that aren't user-relevant.
        val notification = sbn.notification
        if (notification.flags and Notification.FLAG_ONGOING_EVENT != 0) return
        if (notification.flags and Notification.FLAG_NO_CLEAR != 0) return

        runCatching { NotificationInbox.relayFromListener(this, sbn) }
            .onFailure { Log.w(tag, "Relay decision failed: ${it.javaClass.simpleName}") }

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
