/**
 * Pure phone-side Smooth notification-event + ack validation (protocol §5.8 / §5.9).
 * Zero Android imports — pure Kotlin data structures and validation, unit-tested in
 * SmoothNotificationCoreTest.kt / SmoothEventAckCoreTest.kt.
 *
 * Default-deny: an event is accepted only when receiver_opt_in == true, mode != off,
 * redacted is true (unless mode==full with explicit policy), the dedup key is new,
 * no secret is present, and no loop is possible (hop <= max_hops and the event is not
 * echoed back to its origin device class). Audit/receiver records carry ids/modes/reasons
 * only — never titles, bodies or package content.
 */
package dev.phoneserver

import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.concurrent.ConcurrentHashMap

/** A NotificationEvent as received (unvalidated). */
data class NotificationEventInput(
    val eventId: String,
    val deviceId: String,
    val origin: String,
    val hop: Int?,
    val maxHops: Int?,
    val source: String,
    val privacy: JSONObject?,
    val packageName: String?,
    val appName: String?,
    val title: String?,
    val body: String?,
    val priority: String?,
    val postedAt: Instant?,
    val dedupKey: String?,
    val link: String?,
    val action: JSONObject?,
    val redaction: JSONObject?,
    val receiverOptIn: Boolean?,
    val expiresAt: Instant?,
    val malformedTime: Boolean = false
)

/** Why a NotificationEvent was rejected. */
enum class NotificationEventRejection(val status: String) {
    INVALID_INPUT("invalid_input"),
    INVALID_STATUS("invalid_status"),
    INVALID_ORIGIN("invalid_origin"),
    INVALID_SOURCE("invalid_source"),
    OPT_OUT("opt_out"),
    INVALID_PRIVACY("invalid_privacy"),
    INVALID_MODE("invalid_mode"),
    INVALID_POLICY("invalid_policy"),
    SECRET_DROPPED("secret_dropped"),
    INVALID_DEDUP("invalid_dedup"),
    INVALID_LINK("invalid_link"),
    INVALID_ACTION("invalid_action"),
    RATE_LIMITED("rate_limited"),
    LOOP_DETECTED("loop_detected"),
    EXPIRED("expired");

    override fun toString(): String = status
}

/** Closed value sets (protocol §5.8). */
object NotificationEventCore {
    val ORIGINS: Set<String> = setOf("phone", "desktop")
    val SOURCES: Set<String> = setOf("phone_relay", "smooth_windows", "test")
    val PRIORITIES: Set<String> = setOf("low", "normal", "high", "critical")
    val MODES: Set<String> = setOf("off", "app_only", "title_only", "full")
    val POLICIES: Set<String> = setOf("allowlist", "user_forward", "test")
    val ACTION_KINDS: Set<String> = setOf("none", "open_app", "open_link")
    const val MAX_HOPS: Int = 4
    const val DEDUP_WINDOW_MS: Long = 60_000L
    const val MAX_PACKAGE_BYTES: Int = 256
    const val MAX_APP_NAME_BYTES: Int = 128
    const val MAX_TITLE_BYTES: Int = 256
    const val MAX_BODY_BYTES: Int = 2048
    const val MAX_LINK_BYTES: Int = 2048

    /** Validation outcome for a NotificationEvent. */
    data class Check(
        val eventId: String,
        val deviceId: String,
        val origin: String?,
        val status: String?,
        val rejection: NotificationEventRejection?,
        val reason: String?
    ) {
        val accepted: Boolean get() = rejection == null
    }

    /**
     * Validate a NotificationEvent against §5.8. `deviceOrigin` is the device class that
     * originally created this event on the phone side (phone or desktop) used for loop
     * detection; unknown before the first relay is tolerated.
     */
    fun check(input: NotificationEventInput, deviceOrigin: String?, now: Instant): Check {
        fun reject(rejection: NotificationEventRejection, reason: String) =
            Check(input.eventId, input.deviceId, input.origin.takeIf { it in ORIGINS }, rejection.status, rejection, reason)

        if (input.eventId.isBlank() || input.deviceId.isBlank() || input.origin.isBlank()) {
            return reject(NotificationEventRejection.INVALID_INPUT,
                "event_id/device_id/origin required")
        }
        if (input.origin !in ORIGINS) {
            return Check(input.eventId, input.deviceId, null, NotificationEventRejection.INVALID_ORIGIN.status, NotificationEventRejection.INVALID_ORIGIN, "unknown origin")
        }
        if (input.source !in SOURCES) {
            return reject(NotificationEventRejection.INVALID_SOURCE, "unknown source")
        }
        val hop = input.hop ?: 1
        val maxHops = input.maxHops ?: 2
        if (hop < 1 || maxHops < 1 || maxHops > MAX_HOPS || hop > maxHops) {
            return reject(NotificationEventRejection.INVALID_INPUT,
                "invalid hop/max_hops")
        }
        // Loop: never re-emit to the origin device class.
        if (deviceOrigin != null && input.origin == deviceOrigin) {
            return reject(NotificationEventRejection.LOOP_DETECTED,
                "event echoes its origin device class")
        }
        if (input.malformedTime) {
            return reject(NotificationEventRejection.INVALID_INPUT, "malformed time field")
        }
        // Expiry.
        val expiresAt = input.expiresAt
        if (expiresAt != null && now.isAfter(expiresAt)) {
            return reject(NotificationEventRejection.EXPIRED, "event expired")
        }
        // Receiver opt-in is mandatory.
        if (input.receiverOptIn != true) {
            return reject(NotificationEventRejection.OPT_OUT, "receiver not opted in")
        }
        val privacy = input.privacy ?: JSONObject()
        val mode = privacy.optString("mode").takeIf { it.isNotEmpty() } ?: "off"
        val policy = privacy.optString("policy").takeIf { it.isNotEmpty() } ?: "allowlist"
        val redacted = privacy.optBoolean("redacted")
        val redactionVersion = privacy.optInt("redaction_version", 1)
        if (mode !in MODES) {
            return reject(NotificationEventRejection.INVALID_MODE, "unknown privacy mode")
        }
        if (policy !in POLICIES) {
            return reject(NotificationEventRejection.INVALID_POLICY, "unknown privacy policy")
        }
        if (mode == "off") {
            return reject(NotificationEventRejection.INVALID_PRIVACY, "mode off cannot emit")
        }
        if (!redacted && !(mode == "full" && policy != "test")) {
            return reject(NotificationEventRejection.INVALID_PRIVACY,
                "redacted must be true unless mode=full with explicit policy")
        }
        if (redactionVersion < 1) {
            return reject(NotificationEventRejection.INVALID_PRIVACY,
                "redaction_version must be >= 1")
        }
        // Package / app name bounds.
        val pkg = input.packageName ?: ""
        if (pkg.isBlank() || pkg.toByteArray(StandardCharsets.UTF_8).size > MAX_PACKAGE_BYTES) {
            return reject(NotificationEventRejection.INVALID_INPUT, "invalid package")
        }
        val app = input.appName ?: ""
        if (app.isNotBlank() && app.toByteArray(StandardCharsets.UTF_8).size > MAX_APP_NAME_BYTES) {
            return reject(NotificationEventRejection.INVALID_INPUT, "invalid app_name")
        }
        // Title / body bounds and redaction.
        val title = input.title ?: ""
        if (title.toByteArray(StandardCharsets.UTF_8).size > MAX_TITLE_BYTES) {
            return reject(NotificationEventRejection.INVALID_INPUT, "title too long")
        }
        val body = input.body ?: ""
        if (body.toByteArray(StandardCharsets.UTF_8).size > MAX_BODY_BYTES) {
            return reject(NotificationEventRejection.INVALID_INPUT, "body too long")
        }
        if ((mode == "app_only" || mode == "title_only") && body.isNotBlank()) {
            return reject(NotificationEventRejection.INVALID_PRIVACY,
                "body must be empty for $mode")
        }
        // Dedup key: sha256: + 64 hex.
        val dedupKey = input.dedupKey ?: ""
        if (!dedupKey.startsWith("sha256:") || dedupKey.length != 71) {
            return reject(NotificationEventRejection.INVALID_DEDUP,
                "dedup_key must be sha256: + 64 hex")
        }
        // Link: https:// only, never ms- / file: / javascript:.
        val link = input.link
        if (link != null && link.isNotEmpty() && !link.startsWith("https://")) {
            return reject(NotificationEventRejection.INVALID_LINK, "link must be https://")
        }
        // Action schema.
        val action = input.action
        if (action != null) {
            val kind = action.optString("kind")
            if (kind !in ACTION_KINDS) {
                return reject(NotificationEventRejection.INVALID_ACTION, "unknown action kind")
            }
            val target = action.optString("target")
            if (kind == "none" && !target.isNullOrEmpty()) {
                return reject(NotificationEventRejection.INVALID_ACTION,
                    "target must be null for none")
            }
            if (kind == "open_link" && (target == null || !target.startsWith("https://"))) {
                return reject(NotificationEventRejection.INVALID_ACTION,
                    "open_link target must be an https:// link")
            }
        }
        // Redaction block consistency.
        val redaction = input.redaction
        if (redaction != null) {
            val rm = redaction.optString("mode")
            if (rm.isNotEmpty() && rm != mode) {
                return reject(NotificationEventRejection.INVALID_PRIVACY,
                    "redaction mode must match privacy mode")
            }
            val dropped = redaction.optBoolean("dropped")
            if (dropped) {
                return reject(NotificationEventRejection.INVALID_PRIVACY,
                    "dropped must be false if emitted")
            }
        }
        // Secret notifications are never emitted even at mode=full.
        // The phone-side caller must have dropped VISIBILITY_SECRET before constructing this;
        // treat an explicit secret flag in redaction or privacy as a drop.
        if ((redaction != null && redaction.optBoolean("secret", false)) ||
            (privacy.has("secret") && privacy.optBoolean("secret", true))) {
            return reject(NotificationEventRejection.SECRET_DROPPED,
                "secret notification must not be emitted")
        }
        return Check(input.eventId, input.deviceId, input.origin, "accepted", null, null)
    }

    /** Deduplicate by dedup_key within the 60 s window. Returns true when new and recorded. */
    fun acceptDedup(seen: MutableMap<String, Long>, dedupKey: String, nowMs: Long): Boolean {
        val cutoff = nowMs - DEDUP_WINDOW_MS
        seen.entries.removeAll { it.value < cutoff }
        if (seen.containsKey(dedupKey)) return false
        seen[dedupKey] = nowMs
        return true
    }
}

/** Incoming-event cache: duplicate event_id returns the cached check (idempotent). */
object NotificationEventCoreCache {
    private val cache = ConcurrentHashMap<String, NotificationEventCore.Check>()
    fun get(eventId: String): NotificationEventCore.Check? = cache[eventId]
    fun put(eventId: String, check: NotificationEventCore.Check) {
        if (eventId.isNotBlank()) cache[eventId] = check
    }
}

/** An EventAck as received (unvalidated). */
data class EventAckInput(
    val ackId: String,
    val eventId: String?,
    val refMessageId: String?,
    val status: String?,
    val receivedAt: Instant?,
    val expiresAt: Instant?,
    val errorCode: String?,
    val malformedTime: Boolean = false
)

/** Why an EventAck was rejected. */
enum class EventAckRejection(val status: String) {
    INVALID_INPUT("invalid_input"),
    INVALID_STATUS("invalid_status"),
    MISSING_ERROR_CODE("missing_error_code"),
    INVALID_ERROR_CODE("invalid_error_code"),
    EXPIRED("expired");

    override fun toString(): String = status
}

/** Validation outcome for an EventAck. */
data class EventAckCheck(
    val ackId: String,
    val eventId: String?,
    val status: String?,
    val rejection: EventAckRejection?,
    val reason: String?
) {
    val accepted: Boolean get() = rejection == null
}

/** Closed EventAck validation (protocol §5.9). */
object EventAckCore {
    val STATUSES: Set<String> = setOf("accepted", "duplicate", "rejected", "expired")
    val ERROR_CODES: Set<String> = setOf(
        "schema_rejected", "expired", "dedup_rejected", "opt_out", "rate_limited",
        "loop_detected", "secret_dropped", "unsupported_protocol", "invalid_link"
    )

    fun check(input: EventAckInput, now: Instant): EventAckCheck {
        fun reject(rejection: EventAckRejection, reason: String) =
            EventAckCheck(input.ackId, input.eventId, rejection.status, rejection, reason)

        if (input.ackId.isBlank()) {
            return reject(EventAckRejection.INVALID_INPUT, "ack_id required")
        }
        val status = input.status ?: "accepted"
        if (status !in STATUSES) {
            return reject(EventAckRejection.INVALID_STATUS, "unknown status")
        }
        val receivedAt = input.receivedAt ?: now
        val expiresAt = input.expiresAt
        if (input.malformedTime) {
            return reject(EventAckRejection.INVALID_INPUT, "malformed time field")
        }
        if (expiresAt != null && expiresAt.isAfter(receivedAt.plus(600, ChronoUnit.SECONDS))) {
            return reject(EventAckRejection.INVALID_INPUT, "expires_at beyond received_at + 600s")
        }
        if (expiresAt != null && now.isAfter(expiresAt)) {
            return reject(EventAckRejection.EXPIRED, "ack expired")
        }
        val errorCode = input.errorCode
        val needsError = status == "rejected" || status == "expired"
        if (needsError && (errorCode == null || errorCode.isBlank())) {
            return reject(EventAckRejection.MISSING_ERROR_CODE, "error_code required for $status")
        }
        if (needsError && errorCode !in ERROR_CODES) {
            return reject(EventAckRejection.INVALID_ERROR_CODE, "unknown error_code for $status")
        }
        if (!needsError && errorCode != null && errorCode.isNotBlank()) {
            return reject(EventAckRejection.INVALID_ERROR_CODE, "error_code only for rejected/expired")
        }
        return EventAckCheck(input.ackId, input.eventId, status, null, null)
    }

    /** Ack cache: duplicate ack_id returns the cached check, never re-recorded. */
    private val cache = ConcurrentHashMap<String, EventAckCheck>()
    fun record(input: EventAckInput, now: Instant): EventAckCheck {
        if (input.ackId.isNotBlank() && cache.containsKey(input.ackId)) {
            return cache[input.ackId]!!
        }
        val result = check(input, now)
        if (result.accepted && input.ackId.isNotBlank()) {
            cache[input.ackId] = result
        }
        return result
    }
}

/** Dedup window store for accepted notification events (in-memory, per session). */
object NotificationDedup {
    val seen = ConcurrentHashMap<String, Long>()
}
