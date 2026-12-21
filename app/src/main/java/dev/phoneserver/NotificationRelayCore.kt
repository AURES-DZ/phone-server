package dev.phoneserver

import org.json.JSONObject
import java.security.MessageDigest

/**
 * Pure rules for the read-only notification relay (DEVICE-CONTROL-PROGRAM §3):
 * default-deny with an empty allowlist, per-app modes FULL | TITLE_ONLY (default for newly
 * allowed apps) | APP_ONLY | OFF, VISIBILITY_SECRET drops the body, group summaries / ongoing /
 * foreground-service notifications are skipped. The caller composes a per-app policy, then the
 * one silent/policy decision (`Notify.decideFor`), then `NotifyCore.shouldSend` for the new
 * `notification.relay` event (WARNING-capped, off by default, never quiet-bypassing).
 *
 * Wire discipline: destination is exclusive, receiver-side acceptance is default OFF, dead
 * entries are deduplicated by key-hash + text-hash, per-package token buckets cap rate, and no
 * audit/receiver log ever carries titles or bodies. Android-free and unit-tested in
 * `NotificationRelayCoreTest`.
 */
object NotificationRelayCore {
    const val MODE_OFF = "off"
    const val MODE_APP_ONLY = "app_only"
    const val MODE_TITLE_ONLY = "title_only"
    const val MODE_FULL = "full"
    val MODES = listOf(MODE_OFF, MODE_APP_ONLY, MODE_TITLE_ONLY, MODE_FULL)
    const val DEFAULT_NEW_APP_MODE = MODE_TITLE_ONLY

    const val EVENT_ID = "notification.relay"

    const val DEST_INBOX = "inbox"
    const val DEST_CLUSTER = "cluster"
    const val DEST_PUSH = "push"
    val DESTINATIONS = listOf(DEST_INBOX, DEST_CLUSTER, DEST_PUSH)

    const val DEFAULT_PER_PACKAGE_PER_MINUTE = 10
    const val DEDUP_WINDOW_MS = 60_000L

    data class Config(
        val enabled: Boolean = false,
        val destination: String = DEST_INBOX,
        val allowlist: Map<String, String> = emptyMap(),
        val perPackagePerMinute: Int = DEFAULT_PER_PACKAGE_PER_MINUTE,
        /** Receiver-side acceptance of cluster-relayed notifications: default OFF. */
        val acceptNotificationRelay: Boolean = false,
    )

    data class Payload(
        val send: Boolean,
        val reason: String,
        val packageName: String = "",
        val title: String = "",
        val text: String = "",
        val mode: String = MODE_OFF,
        val keyHash: String = "",
        val textHash: String = "",
    )

    fun validMode(mode: String?): String = mode?.trim()?.lowercase()?.takeIf { it in MODES } ?: MODE_OFF

    fun normalizeDestination(dest: String?): String =
        dest?.trim()?.lowercase()?.takeIf { it in DESTINATIONS } ?: DEST_INBOX

    /** Parses the persisted relay config; unknown modes become OFF and blank allowlist stays empty. */
    fun parseConfig(json: String?): Config {
        if (json.isNullOrBlank()) return Config()
        return try {
            val o = JSONObject(json)
            val allow = LinkedHashMap<String, String>()
            o.optJSONObject("allowlist")?.let { a ->
                for (key in a.keys()) {
                    val pkg = key.trim()
                    if (pkg.isNotEmpty()) allow[pkg] = validMode(a.optString(key, MODE_OFF))
                }
            }
            Config(
                enabled = o.optBoolean("enabled", false),
                destination = normalizeDestination(o.optString("destination")),
                allowlist = allow,
                perPackagePerMinute = o.optInt("perPackagePerMinute", DEFAULT_PER_PACKAGE_PER_MINUTE)
                    .coerceIn(1, 60),
                acceptNotificationRelay = o.optBoolean("acceptNotificationRelay", false),
            )
        } catch (_: Exception) {
            Config()
        }
    }

    fun toJson(cfg: Config): JSONObject = JSONObject()
        .put("enabled", cfg.enabled)
        .put("destination", normalizeDestination(cfg.destination))
        .put("allowlist", JSONObject().apply { cfg.allowlist.forEach { (k, v) -> put(k, validMode(v)) } })
        .put("perPackagePerMinute", cfg.perPackagePerMinute.coerceIn(1, 60))
        .put("acceptNotificationRelay", cfg.acceptNotificationRelay)
        .put("defaultNewAppMode", DEFAULT_NEW_APP_MODE)
        .put("eventId", EVENT_ID)

    /** Effective mode for a package: OFF unless relay is enabled and the package is allowlisted. */
    fun modeFor(cfg: Config, packageName: String): String {
        if (!cfg.enabled) return MODE_OFF
        val pkg = packageName.trim()
        if (pkg.isEmpty()) return MODE_OFF
        return validMode(cfg.allowlist[pkg])
    }

    /**
     * The pure relay decision for one posted notification. Only an allowlisted package in a
     * non-OFF mode can relay; visibility-secret drops the body; TITLE_ONLY carries the title
     * only; APP_ONLY carries neither title nor body; FULL carries both. Every field is redacted
     * with [NotificationInboxCore.redact] before it can leave the phone.
     */
    fun decide(
        cfg: Config,
        packageName: String,
        title: String,
        text: String,
        visibilitySecret: Boolean = false,
        groupSummary: Boolean = false,
        ongoing: Boolean = false,
        foregroundService: Boolean = false,
    ): Payload {
        if (!cfg.enabled) return Payload(false, "disabled")
        if (cfg.allowlist.isEmpty()) return Payload(false, "not-allowed")
        val mode = modeFor(cfg, packageName)
        if (mode == MODE_OFF) return Payload(false, "not-allowed")
        if (foregroundService || ongoing) return Payload(false, "ongoing")
        if (groupSummary) return Payload(false, "group-summary")

        val safeTitle = NotificationInboxCore.redact(title.trim()).take(200)
        var safeText = NotificationInboxCore.redact(text.trim()).take(1000)
        if (visibilitySecret || mode == MODE_TITLE_ONLY || mode == MODE_APP_ONLY) safeText = ""
        if (mode == MODE_APP_ONLY) {
            return Payload(true, "ok", packageName, "", "", mode, keyHash(packageName), "")
        }
        val payloadTitle = if (mode == MODE_FULL || mode == MODE_TITLE_ONLY) safeTitle else ""
        return Payload(
            send = true,
            reason = "ok",
            packageName = packageName,
            title = payloadTitle,
            text = if (mode == MODE_FULL) safeText else "",
            mode = mode,
            keyHash = keyHash(packageName),
            textHash = keyHash(payloadTitle + "|" + (if (mode == MODE_FULL) safeText else "")),
        )
    }

    fun hash(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray()).joinToString("") { "%02x".format(it) }.take(16)

    fun keyHash(value: String): String = hash(value)

    /**
     * Dedup gate for relayed entries: the same key-hash + text-hash inside [windowMs] is dropped.
     * Returns true when the entry is new and recorded; false when it is a duplicate.
     */
    fun acceptDedup(seen: MutableMap<String, Long>, payload: Payload, nowMs: Long, windowMs: Long = DEDUP_WINDOW_MS): Boolean {
        val cutoff = nowMs - windowMs
        seen.entries.removeAll { it.value < cutoff }
        val dedupKey = payload.keyHash + ":" + payload.textHash
        if (seen.containsKey(dedupKey)) return false
        seen[dedupKey] = nowMs
        return true
    }

    /** Per-package sliding-window token bucket (one minute). */
    class TokenBuckets(private val perMinute: Int = DEFAULT_PER_PACKAGE_PER_MINUTE) {
        private val hits = HashMap<String, MutableList<Long>>()

        @Synchronized
        fun allow(packageName: String, nowMs: Long): Boolean {
            val list = hits.getOrPut(packageName) { mutableListOf() }
            list.removeAll { it < nowMs - 60_000L || it > nowMs }
            if (list.size >= perMinute.coerceAtLeast(1)) return false
            list.add(nowMs)
            return true
        }

        @Synchronized
        fun clear() = hits.clear()
    }

    /** Receiver-side gate: relaying into this phone only while its accept switch is ON (default OFF). */
    fun receiverAccepts(acceptNotificationRelay: Boolean): Boolean = acceptNotificationRelay

    /** Exclusive destination check: a blank/unknown destination falls back to inbox-only. */
    fun destinationAllowsDelivery(destination: String, acceptNotificationRelay: Boolean): Boolean = when (normalizeDestination(destination)) {
        DEST_CLUSTER -> acceptNotificationRelay
        else -> false
    }

    /** Audit/receiver record: classes and outcomes only, never a title, body or package content. */
    fun audit(packageName: String, mode: String, reason: String, destination: String, count: Int = 1): JSONObject = JSONObject()
        .put("package", NotificationInboxCore.redact(packageName).take(128))
        .put("mode", validMode(mode))
        .put("reason", reason)
        .put("destination", normalizeDestination(destination))
        .put("count", count)
}
