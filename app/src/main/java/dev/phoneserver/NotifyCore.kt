package dev.phoneserver

/**
 * Notification Intelligence rules: which server events are worth a push, how severity and quiet
 * hours apply, when a repeated event is muted, and the text sent to ntfy or Telegram.
 *
 * Pure Kotlin with no Android imports so every decision is unit-tested on the JVM.
 */
object NotifyCore {
    const val HISTORY_LIMIT = 100
    const val DEFAULT_COOLDOWN_MINUTES = 30
    private const val MAX_BODY = 3_500
    private const val MAX_TITLE = 80

    enum class Severity(val id: String, val rank: Int) {
        INFO("info", 1),
        WARNING("warning", 2),
        CRITICAL("critical", 3);

        companion object {
            fun parse(value: String?): Severity = entries.firstOrNull { it.id == value } ?: INFO
        }
    }

    data class EventDef(val id: String, val severity: Severity)

    /** Every event the phone can push. Labels live in the dashboard catalogues. */
    val EVENTS: List<EventDef> = listOf(
        EventDef("server.started", Severity.INFO),
        EventDef("job.done", Severity.INFO),
        EventDef("job.failed", Severity.CRITICAL),
        EventDef("updates.available", Severity.WARNING),
        EventDef("battery.low", Severity.WARNING),
        EventDef("disk.low", Severity.WARNING),
        EventDef("module.down", Severity.WARNING),
        EventDef("cluster.member.online", Severity.INFO),
        EventDef("cluster.member.offline", Severity.WARNING),
        EventDef("cluster.member.degraded", Severity.INFO),
        EventDef("notification.relay", Severity.WARNING),
        EventDef("test", Severity.INFO),
    )

    /** The channels a push can go to, matching the routines settings. */
    val CHANNELS: List<String> = listOf("ntfy", "telegram")

    /** Noisy "finished" events stay off until the user asks for them. */
    val DEFAULT_EVENTS: Set<String> = setOf(
        "server.started", "job.failed", "updates.available", "battery.low", "disk.low", "module.down",
        "cluster.member.online", "cluster.member.offline", "cluster.member.degraded",
    )

    data class Settings(
        val enabled: Boolean = true,
        val events: Set<String> = DEFAULT_EVENTS,
        val minSeverity: Severity = Severity.INFO,
        val quiet: Boolean = false,
        val quietStart: Int = 22 * 60,
        val quietEnd: Int = 7 * 60,
        val cooldownMinutes: Int = DEFAULT_COOLDOWN_MINUTES,
        /** Per-event channels; an event missing here goes to every channel. */
        val routes: Map<String, Set<String>> = emptyMap(),
    )

    /** The channels [eventId] is routed to: the user's choice, or every channel by default. */
    fun channelsFor(settings: Settings, eventId: String): Set<String> {
        val known = CHANNELS.toSet()
        val chosen = settings.routes[eventId]?.intersect(known).orEmpty()
        return chosen.ifEmpty { known }
    }

    /** `reason` is a stable id the dashboard translates: ok, disabled, event-off, severity, quiet, cooldown. */
    data class Decision(val send: Boolean, val reason: String)

    fun event(id: String): EventDef? = EVENTS.firstOrNull { it.id == id }

    fun shouldSend(
        settings: Settings,
        eventId: String,
        nowMinute: Int,
        lastSentMs: Long,
        nowMs: Long,
    ): Decision {
        if (!settings.enabled) return Decision(false, "disabled")
        if (eventId !in settings.events) return Decision(false, "event-off")
        val severity = event(eventId)?.severity ?: Severity.INFO
        if (severity.rank < settings.minSeverity.rank) return Decision(false, "severity")
        // Critical alerts are never silenced: a failed backup at 02:00 still matters.
        if (severity == Severity.CRITICAL) return Decision(true, "ok")
        if (settings.quiet && inQuietHours(nowMinute, settings.quietStart, settings.quietEnd)) {
            return Decision(false, "quiet")
        }
        val cooldown = settings.cooldownMinutes.coerceIn(0, 24 * 60) * 60_000L
        if (lastSentMs > 0 && nowMs >= lastSentMs && nowMs - lastSentMs < cooldown) {
            return Decision(false, "cooldown")
        }
        return Decision(true, "ok")
    }

    /** True inside the quiet window. A window that starts and ends at the same minute is off. */
    fun inQuietHours(nowMinute: Int, start: Int, end: Int): Boolean {
        val now = nowMinute.mod(24 * 60)
        if (start == end) return false
        val from = start.coerceIn(0, 24 * 60 - 1)
        val to = end.coerceIn(0, 24 * 60 - 1)
        return if (from < to) now >= from && now < to else now >= from || now < to
    }

    /** Parses "22:00" or "7:5"; returns [fallback] for anything that is not a real clock time. */
    fun parseClock(value: String?, fallback: Int): Int {
        val text = value?.trim().orEmpty()
        val parts = text.split(':')
        if (parts.size != 2) return fallback
        val hour = parts[0].toIntOrNull() ?: return fallback
        val minute = parts[1].toIntOrNull() ?: return fallback
        if (hour !in 0..23 || minute !in 0..59) return fallback
        return hour * 60 + minute
    }

    fun formatClock(minute: Int): String {
        val m = minute.mod(24 * 60)
        return "${(m / 60).toString().padStart(2, '0')}:${(m % 60).toString().padStart(2, '0')}"
    }

    /** ntfy reads the title from an HTTP header, so keep it printable ASCII. */
    fun headerTitle(title: String): String = title
        .replace(Regex("[\\r\\n]+"), " ")
        .filter { it.code in 32..126 }
        .trim()
        .take(MAX_TITLE)
        .ifBlank { "Phone Server" }

    fun body(text: String): String = text.trim().take(MAX_BODY).ifBlank { "Phone Server" }

    /** A safe ntfy tag / dedupe key: lowercase letters, digits, dot, dash and underscore. */
    fun tag(value: String): String = value
        .lowercase()
        .replace(Regex("[^a-z0-9._-]+"), "-")
        .trim('-')
        .take(64)
        .ifBlank { "phone-server" }

    /**
     * The webhook we will POST a JSON event to: the trimmed URL when it is http(s), otherwise
     * null so a typo never becomes a request to somewhere unexpected.
     */
    fun webhookTarget(value: String?): String? {
        val url = value?.trim().orEmpty()
        return url.takeIf { (it.startsWith("https://") || it.startsWith("http://")) && it.length in 8..500 }
    }

    /**
     * A daily digest is due when it is enabled ([digestMinute] >= 0), its time has passed today,
     * and nothing was sent yet today. [lastSentDay] and [today] are epoch days.
     */
    fun digestDue(nowMinute: Int, digestMinute: Int, lastSentDay: Long, today: Long): Boolean =
        digestMinute >= 0 && nowMinute >= digestMinute && today > lastSentDay

    fun settingsFrom(
        enabled: Boolean,
        eventsCsv: String?,
        minSeverity: String?,
        quiet: Boolean,
        quietStart: String?,
        quietEnd: String?,
        cooldown: Int,
        routes: Map<String, Set<String>> = emptyMap(),
    ): Settings = Settings(
        enabled = enabled,
        events = (eventsCsv ?: DEFAULT_EVENTS.joinToString(","))
            .split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet(),
        minSeverity = Severity.parse(minSeverity),
        quiet = quiet,
        quietStart = parseClock(quietStart, 22 * 60),
        quietEnd = parseClock(quietEnd, 7 * 60),
        cooldownMinutes = cooldown.coerceIn(0, 24 * 60),
        routes = routes.filterKeys { event(it) != null }.mapValues { (_, v) -> v.intersect(CHANNELS.toSet()) }
            .filterValues { it.isNotEmpty() && it.size < CHANNELS.size },
    )
}
