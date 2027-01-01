package dev.phoneserver

import org.json.JSONArray
import org.json.JSONObject

/**
 * Pure-Kotlin engine for the notification inbox: bounded local store for notifications
 * captured by [NotificationListenerService]. No Android imports; pure logic for unit tests.
 *
 * Features:
 * - Bounded inbox (configurable max entries, default 500)
 * - Per-app filtering and search
 * - Redaction of sensitive content in logs
 * - Retention policy (time-based + count-based)
 * - Per-app allow/block control via NotifyPolicyCore
 *
 * All logic is pure and unit-tested in NotificationInboxCoreTest.kt.
 */
object NotificationInboxCore {

    /** One captured notification entry. */
    data class Entry(
        val key: String,              // unique key: package|tag|id from NotificationListenerService
        val packageName: String,      // posting app's package name
        val title: String,            // notification title (may be empty)
        val text: String,             // notification text (may be empty)
        val time: Long,               // epoch millis when posted
        val category: String,         // notification category (e.g., "message", "email", "social")
    )

    /** Inbox configuration. */
    data class Config(
        val maxEntries: Int = 500,           // hard cap on stored entries
        val maxAgeDays: Int = 30,            // auto-purge entries older than this
        val maxPerPackage: Int = 50,         // per-package soft cap
        val redactBodies: Boolean = true,    // redact notification bodies in logs
    )

    /** Result of a query. */
    data class QueryResult(
        val entries: List<Entry>,
        val total: Int,
        val filtered: Int,
    )

    /** Default configuration. */
    val DEFAULT_CONFIG = Config()

    /** Validates retention fields from the dashboard, keeping [base] for absent keys. */
    fun retentionConfig(body: JSONObject, base: Config = DEFAULT_CONFIG): Config {
        val days = if (body.has("notificationsDays")) body.optInt("notificationsDays", -1) else base.maxAgeDays
        val max = if (body.has("notificationsMax")) body.optInt("notificationsMax", -1) else base.maxEntries
        val perApp = if (body.has("perAppMax")) body.optInt("perAppMax", -1) else base.maxPerPackage
        require(days in 1..365) { "Notification retention days must be 1 to 365" }
        require(max in 50..2000) { "Stored notifications must be 50 to 2000" }
        require(perApp in 5..500) { "Per-app notifications must be 5 to 500" }
        require(perApp <= max) { "Per-app limit cannot exceed the total stored limit" }
        return base.copy(maxAgeDays = days, maxEntries = max, maxPerPackage = perApp)
    }

    /**
     * Adds a notification to the inbox, enforcing bounds and per-package limits.
     * Returns the entry that was stored (with generated key).
     */
    fun add(
        inbox: MutableList<Entry>,
        entry: Entry,
        config: Config = DEFAULT_CONFIG,
    ): Entry {
        val newEntry = entry.copy(time = entry.time.takeIf { it > 0 } ?: System.currentTimeMillis())

        // Add to front (newest first). An updated notification reuses its key, so the
        // previous copy is dropped: the newest text wins in place instead of duplicating.
        // Blank keys carry no identity and are never deduped against each other.
        val updated = mutableListOf<Entry>().apply {
            add(newEntry)
            addAll(inbox.filter { it.key.isBlank() || newEntry.key.isBlank() || it.key != newEntry.key })
        }
        dedupeInPlace(updated)

        // Enforce per-package cap
        val perPackage = mutableMapOf<String, MutableList<Entry>>()
        for (e in updated) {
            perPackage.getOrPut(e.packageName) { mutableListOf() }.add(e)
        }
        for ((pkg, entries) in perPackage) {
            if (entries.size > config.maxPerPackage) {
                val toRemove = entries.drop(config.maxPerPackage)
                updated.removeAll(toRemove)
            }
        }

        // Enforce global cap
        if (updated.size > config.maxEntries) {
            updated.subList(config.maxEntries, updated.size).clear()
        }

        // Age-based purge
        val cutoff = System.currentTimeMillis() - config.maxAgeDays * 86400000L
        updated.removeAll { it.time < cutoff }

        // Clear and repopulate original list
        inbox.clear()
        inbox.addAll(updated)

        return newEntry
    }

    /**
     * Queries the inbox with optional filters.
     */
    fun query(
        inbox: List<Entry>,
        packageName: String? = null,
        query: String? = null,
        limit: Int = 100,
        offset: Int = 0,
    ): QueryResult {
        var filtered = inbox

        if (packageName != null && packageName.isNotBlank()) {
            filtered = filtered.filter { it.packageName == packageName }
        }
        if (query != null && query.isNotBlank()) {
            val q = query.trim().lowercase()
            filtered = filtered.filter { it.title.lowercase().contains(q) || it.text.lowercase().contains(q) }
        }

        val total = filtered.size
        val paged = filtered.drop(offset).take(limit)

        return QueryResult(paged, inbox.size, total)
    }

    /**
     * Dismisses (removes) one entry by key.
     */
    fun dismiss(inbox: MutableList<Entry>, key: String): Boolean {
        val idx = inbox.indexOfFirst { it.key == key }
        if (idx >= 0) {
            inbox.removeAt(idx)
            return true
        }
        return false
    }

    /**
     * Dismisses all entries (optionally filtered by package).
     */
    fun dismissAll(inbox: MutableList<Entry>, packageName: String? = null): Int {
        if (packageName != null && packageName.isNotBlank()) {
            val toRemove = inbox.filter { it.packageName == packageName }.toList()
            inbox.removeAll(toRemove)
            return toRemove.size
        } else {
            val count = inbox.size
            inbox.clear()
            return count
        }
    }

    /**
     * Gets per-app summary for the settings UI.
     */
    fun getPackageSummary(inbox: List<Entry>): List<PackageSummary> {
        val map = mutableMapOf<String, PackageSummaryBuilder>()
        for (e in inbox) {
            val builder = map.getOrPut(e.packageName) { PackageSummaryBuilder(e.packageName) }
            builder.add(e)
        }
        return map.values.map { it.build() }.sortedByDescending { it.count }
    }

    /** Per-app summary data. */
    data class PackageSummary(
        val packageName: String,
        val count: Int,
        val lastTime: Long,
        val lastTitle: String?,
        val lastText: String?,
    )

    private class PackageSummaryBuilder(val packageName: String) {
        var count = 0
        var lastTime = 0L
        var lastTitle: String? = null
        var lastText: String? = null

        fun add(e: Entry) {
            count++
            if (e.time > lastTime) {
                lastTime = e.time
                lastTitle = e.title
                lastText = e.text
            }
        }

        fun build(): PackageSummary = PackageSummary(packageName, count, lastTime, lastTitle, lastText)
    }

    // --- Per-app inbox control (CP / DEVICE-CONTROL §3: mute or allow per package) -----------
    // Built on top of NotifyPolicyCore's Policy model: ALLOW maps to ALL, MUTE maps to NEVER.
    // Default is ALLOW (previous capture behaviour); only explicit MUTE entries are stored.

    enum class AppMode(val wire: String) {
        ALLOW("allow"),
        MUTE("mute");
    }

    fun validPackage(packageName: String?): Boolean {
        val p = packageName?.trim().orEmpty()
        return p.length in 3..255 && Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+$").matches(p)
    }

    fun parseMode(raw: String?): AppMode =
        if (raw?.trim()?.lowercase() == AppMode.MUTE.wire) AppMode.MUTE else AppMode.ALLOW

    /** Parses {"packages":{"pkg":"mute"}} or a bare {"pkg":"mute"} map; invalid entries ignored. */
    fun parsePolicies(json: String?): Map<String, AppMode> {
        if (json.isNullOrBlank()) return emptyMap()
        return try {
            val root = JSONObject(json)
            val obj = root.optJSONObject("packages") ?: root
            val out = LinkedHashMap<String, AppMode>()
            for (key in obj.keys()) {
                val pkg = key.trim()
                if (validPackage(pkg)) out[pkg] = parseMode(obj.optString(key))
            }
            out
        } catch (_: Exception) {
            emptyMap()
        }
    }

    fun policiesJson(policies: Map<String, AppMode>): JSONObject {
        val packages = JSONObject()
        for ((pkg, mode) in policies.toSortedMap()) if (validPackage(pkg)) packages.put(pkg, mode.wire)
        return JSONObject().put("packages", packages).put("default", AppMode.ALLOW.wire)
    }

    fun modeFor(policies: Map<String, AppMode>, packageName: String?): AppMode =
        policies[packageName?.trim().orEmpty()] ?: AppMode.ALLOW

    /** False only for an explicitly muted package; everything else keeps the default capture. */
    fun shouldCapture(policies: Map<String, AppMode>, packageName: String?): Boolean =
        modeFor(policies, packageName) == AppMode.ALLOW

    /** Applies the existing NotifyPolicyCore policy model: mute -> NEVER, allow -> ALL. */
    fun notifyPolicyFor(policies: Map<String, AppMode>, packageName: String?): NotifyPolicyCore.Policy =
        if (modeFor(policies, packageName) == AppMode.MUTE) NotifyPolicyCore.Policy.NEVER else NotifyPolicyCore.Policy.ALL

    /** Sets/clears one package mode (ALLOW removes the override, MUTE stores it). */
    fun setPolicy(policies: MutableMap<String, AppMode>, packageName: String?, mode: AppMode): Map<String, AppMode> {
        val pkg = packageName?.trim().orEmpty()
        if (!validPackage(pkg)) return policies.toMap()
        if (mode == AppMode.ALLOW) policies.remove(pkg) else policies[pkg] = AppMode.MUTE
        return policies.toMap()
    }

    /**
     * Redacts sensitive content from notification text for safe logging.
     */
    fun redact(text: String): String {
        if (text.isBlank()) return text
        // Redact potential secrets: tokens, passwords, codes, URLs with credentials
        var redacted = text
        // Redact Bearer tokens and any Authorization scheme value
        redacted = redacted.replace(Regex("(?i)\\bauthorization:\\s*[A-Za-z0-9\\-._~+/=]+(?:\\s+[A-Za-z0-9\\-._~+/=]+)?"), "Authorization: [REDACTED]")
        redacted = redacted.replace(Regex("(?i)\\bbearer\\s+[A-Za-z0-9\\-._~+/=]+"), "Bearer [REDACTED]")
        redacted = redacted.replace(Regex("(?i)\\bbasic\\s+[A-Za-z0-9\\-._~+/=]+"), "Basic [REDACTED]")
        // Redact query params and key=value secrets (case-insensitive, widened key list)
        redacted = redacted.replace(
            Regex("(?i)([?&])(token|access_token|refresh_token|id_token|key|api_key|apikey|secret|password|passwd|pwd|auth|session|sig|signature)=([^&\\s]+)"),
            "$1$2=[REDACTED]",
        )
        redacted = redacted.replace(
            Regex("(?i)\\b(token|access_token|refresh_token|id_token|api_key|apikey|secret|password|passwd|pwd|session)=([^\\s&,;]+)"),
            "$1=[REDACTED]",
        )
        // Redact potential API keys / long opaque strings (32+ char alphanumeric/underscore/dash)
        redacted = redacted.replace(Regex("\\b[A-Za-z0-9_-]{32,}\\b"), "[REDACTED_KEY]")
        // Redact standalone 4-8 digit OTP-like codes when preceded by a keyword
        redacted = redacted.replace(Regex("(?i)\\b(otp|code|pin|verification)\\b[^0-9]{0,12}([0-9]{4,8})\\b"), "$1 [REDACTED]")
        return redacted
    }

    /** Serializes inbox to JSON for persistence. */
    fun toJson(inbox: List<Entry>): String {
        val arr = JSONArray()
        for (e in inbox) {
            arr.put(JSONObject()
                .put("key", e.key)
                .put("package", e.packageName)
                .put("title", e.title)
                .put("text", e.text)
                .put("time", e.time)
                .put("category", e.category))
        }
        return JSONObject().put("entries", arr).toString()
    }

    /** Loads inbox from JSON. */
    fun fromJson(json: String, config: Config = DEFAULT_CONFIG): List<Entry> {
        val list = mutableListOf<Entry>()
        try {
            val obj = JSONObject(json)
            val arr = obj.optJSONArray("entries") ?: return emptyList()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val entry = Entry(
                    key = o.optString("key", ""),
                    packageName = o.optString("package", ""),
                    title = o.optString("title", ""),
                    text = o.optString("text", ""),
                    time = o.optLong("time", 0),
                    category = o.optString("category", ""),
                )
                if (entry.key.isNotBlank() && entry.packageName.isNotBlank()) {
                    list.add(entry)
                }
            }
            // Apply bounds on load
            return addAll(list, config).toList()
        } catch (_: Exception) {
            return emptyList()
        }
    }

    /** Keeps the first entry per non-blank key; blank keys are kept (no identity to dedupe on). */
    private fun dedupeByKey(entries: List<Entry>): List<Entry> {
        val seen = mutableSetOf<String>()
        return entries.filter { it.key.isBlank() || seen.add(it.key) }
    }

    private fun dedupeInPlace(entries: MutableList<Entry>) {
        val deduped = dedupeByKey(entries)
        if (deduped.size != entries.size) {
            entries.clear()
            entries.addAll(deduped)
        }
    }

    private fun addAll(inbox: MutableList<Entry>, config: Config): MutableList<Entry> {
        val now = System.currentTimeMillis()
        val cutoff = now - config.maxAgeDays * 86400000L

        // Filter by age
        val filtered = inbox.filter { it.time >= cutoff }

        // Sort by time descending, then drop older copies of a reused key (newest wins).
        val sorted = dedupeByKey(filtered.sortedByDescending { it.time })

        // Apply per-package cap
        val perPackage = mutableMapOf<String, MutableList<Entry>>()
        for (e in sorted) {
            perPackage.getOrPut(e.packageName) { mutableListOf() }.add(e)
        }
        val capped = mutableListOf<Entry>()
        for ((_, entries) in perPackage) {
            capped.addAll(entries.take(config.maxPerPackage))
        }

        // Global cap
        return capped.take(config.maxEntries).toMutableList()
    }
}