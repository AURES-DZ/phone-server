package dev.phoneserver

/**
 * Per-service alert policy and the one silent decision (docs/ROADMAP.md, "NotifyPolicyCore:
 * per-service alert policy and one silent decision for every notifier", building on "Per-service
 * notifications/alerts", "Silent mode" and "Silent mode via notification channels"): given a
 * service, an event category/severity, that service's alert policy and the global silent-mode
 * switch, decide whether any notifier may interrupt — or must stay a record in the app's own
 * log surfaces only. Pure and unit-tested; every notify path (server pushes, update
 * notifications, cluster, power, camera, backups) consults this one decision instead of keeping
 * its own silent gate. Quiet hours, cooldowns and event enablement stay [NotifyCore]'s job:
 * this core answers only "may this service interrupt at all, right now?".
 *
 * Rules, in order (the first matching rule wins):
 *
 * 1. Global silent mode suppresses every notification — zero shown, whatever the policy or
 *    severity ([REASON_SILENT_MODE]). An event on the explicit critical list ([CRITICAL_EVENTS],
 *    or a caller-supplied `critical`) is still suppressed as a notification, but its reason is
 *    [REASON_SILENT_CRITICAL] and it is guaranteed visible in the in-app log instead of
 *    interrupting, per the roadmap item: silence never deletes or hides the record.
 * 2. A per-service [Policy.NEVER] suppresses with [REASON_POLICY_NEVER], even for critical
 *    events — an explicit per-service mute is the user's intent, and the record still lands
 *    in-app. Silencing one service never touches another service's alerts.
 * 3. [Policy.ERRORS_ONLY] suppresses INFO events ([REASON_POLICY_ERRORS_ONLY]); WARNING and
 *    CRITICAL pass.
 * 4. Everything else notifies ([REASON_OK]) through the category's [channelId] at the mapped
 *    [importance]: progress is always LOW, critical is HIGH, warnings DEFAULT, plain info LOW
 *    (the quiet channel), matching the channels UpdateNotifications already creates.
 *
 * [Decision.logInApp] is true for every outcome: notified events enter the history as today,
 * and suppressed events stay visible in the app's status/log surfaces. A service with no
 * configured policy defaults to [Policy.ALL] — exactly today's behaviour, so wiring this core
 * changes nothing until a user configures a service.
 */
object NotifyPolicyCore {

    // --- stable reason codes: every notifier reports these, never re-derives them ---

    const val REASON_OK = "ok"
    const val REASON_SILENT_MODE = "silent-mode"
    const val REASON_SILENT_CRITICAL = "silent-critical"
    const val REASON_POLICY_NEVER = "policy-never"
    const val REASON_POLICY_ERRORS_ONLY = "policy-errors-only"

    /** How much a service alerts: everything, only warnings-and-above, or nothing. */
    enum class Policy(val wireName: String) {
        ALL("all"),
        ERRORS_ONLY("errors"),
        NEVER("never"),
    }

    /**
     * Tolerant policy parser, mirroring FailoverPolicyCore.parsePolicy: case, surrounding
     * spaces and `_`/`-` separators are ignored (`errors_only`, `Errors-Only` agree). Null,
     * blank and unknown values default to [Policy.ALL] — the existing behaviour before any
     * per-service policy existed.
     */
    fun parsePolicy(raw: String?): Policy =
        when (raw?.trim()?.lowercase()?.replace('_', '-')) {
            "never", "none", "off", "muted", "mute", "silent" -> Policy.NEVER
            "errors", "errors-only", "error", "warning", "warnings" -> Policy.ERRORS_ONLY
            else -> Policy.ALL
        }

    /** Event severity. Ids match NotifyCore.Severity's, so a known event parses across. */
    enum class Severity(val wireName: String, val rank: Int) {
        INFO("info", 1),
        WARNING("warning", 2),
        CRITICAL("critical", 3),
    }

    /**
     * Tolerant severity parser (`warn`, `error`, `failed` understood). Null, blank and unknown
     * values are [Severity.INFO], the same default NotifyCore.Severity.parse applies.
     */
    fun parseSeverity(raw: String?): Severity =
        when (raw?.trim()?.lowercase()?.replace('_', '-')) {
            "warning", "warn" -> Severity.WARNING
            "critical", "error", "errors", "failure", "failed" -> Severity.CRITICAL
            else -> Severity.INFO
        }

    /** The notification family an event belongs to; drives channel and importance mapping. */
    enum class Category(val wireName: String) {
        SERVICE("service"),
        UPDATES("updates"),
        PROGRESS("progress"),
        BACKUP("backup"),
        CLUSTER("cluster"),
        POWER("power"),
        CAMERA("camera"),
        OTHER("other"),
    }

    /**
     * Maps an event id to its [Category] by tolerant prefix/keyword, in a fixed order so the
     * result is deterministic: backup and cluster first (a `backup.progress` stays a backup),
     * then progress (a `updates.progress` is progress, not an update alert), then updates/power/
     * camera keywords, then the service families (`server.*`, `job.*`, `module.*`, `service.*`).
     * Null, blank and unrecognised ids are [Category.OTHER].
     */
    fun categoryOf(eventId: String?): Category {
        val id = eventId?.trim()?.lowercase().orEmpty()
        return when {
            id.isEmpty() -> Category.OTHER
            id.contains("backup") -> Category.BACKUP
            id.contains("cluster") -> Category.CLUSTER
            id.contains("progress") -> Category.PROGRESS
            id.contains("update") -> Category.UPDATES
            id.contains("battery") || id.startsWith("power.") -> Category.POWER
            id.startsWith("camera.") -> Category.CAMERA
            id.startsWith("server.") || id.startsWith("job.") || id.startsWith("module.") ||
                id.startsWith("service.") -> Category.SERVICE
            else -> Category.OTHER
        }
    }

    /** Android notification-channel importance a category/severity pair posts at. */
    enum class Importance(val wireName: String) {
        NONE("none"),
        LOW("low"),
        DEFAULT("default"),
        HIGH("high"),
    }

    /**
     * The importance table: progress is always LOW (it updates in place and must not chime),
     * critical is HIGH, warnings are DEFAULT, and plain info is LOW — the quiet channel.
     * Policy suppression is [decide]'s job; this only maps what may show.
     */
    fun importance(category: Category, severity: Severity): Importance = when {
        category == Category.PROGRESS -> Importance.LOW
        severity == Severity.CRITICAL -> Importance.HIGH
        severity == Severity.WARNING -> Importance.DEFAULT
        else -> Importance.LOW
    }

    /**
     * The Android channel id for a category. Updates/progress reuse the channels
     * UpdateNotifications already creates (`updates`, `updates_progress`); a service event gets
     * its own per-service channel `service-<slug>` so per-service importance can be retuned in
     * Android settings, falling back to the shared `service` channel for a blank name.
     */
    fun channelId(category: Category, service: String? = null): String = when (category) {
        Category.UPDATES -> "updates"
        Category.PROGRESS -> "updates_progress"
        Category.BACKUP -> "backup"
        Category.CLUSTER -> "cluster"
        Category.POWER -> "power"
        Category.CAMERA -> "camera"
        Category.SERVICE -> slug(service)?.let { "service-$it" } ?: "service"
        Category.OTHER -> "other"
    }

    private fun slug(value: String?): String? = value?.trim()?.lowercase()
        ?.replace(Regex("[^a-z0-9]+"), "-")?.trim('-')?.takeIf { it.isNotEmpty() }?.take(48)

    /**
     * The explicit critical list: events that, under silent mode, stay guaranteed-visible in
     * the in-app log (reason [REASON_SILENT_CRITICAL]) instead of interrupting. Today that is
     * the catalogue's one CRITICAL event; callers may also flag `critical` directly.
     */
    val CRITICAL_EVENTS: Set<String> = setOf("job.failed")

    /** True when [eventId] is on the explicit critical list (tolerant of case and spaces). */
    fun isCriticalEvent(eventId: String?): Boolean {
        val id = eventId?.trim()?.lowercase().orEmpty()
        return id in CRITICAL_EVENTS
    }

    enum class Outcome(val wireName: String) {
        NOTIFY("notify"),
        SUPPRESS_SILENT("suppress-silent"),
        SUPPRESS_POLICY("suppress-policy"),
    }

    /**
     * Everything one notification decision needs. [policy] is the resolved per-service policy
     * (see [policyFor]); [silentMode] is the global switch; [critical] flags the explicit
     * critical list. [service] only names the channel for service events.
     */
    data class Input(
        val service: String? = null,
        val category: Category,
        val severity: Severity,
        val policy: Policy = Policy.ALL,
        val silentMode: Boolean = false,
        val critical: Boolean = false,
    )

    /**
     * The one silent decision. [logInApp] is always true by contract (see the object KDoc):
     * silence suppresses the interruption, never the record.
     */
    data class Decision(
        val outcome: Outcome,
        val reason: String,
        val category: Category,
        val channelId: String,
        val importance: Importance,
        val logInApp: Boolean = true,
    ) {
        val notify: Boolean get() = outcome == Outcome.NOTIFY
    }

    /**
     * Normalises raw per-service policies (e.g. from prefs or JSON) into a deterministic map:
     * keys trimmed and lowercased, blank keys dropped, keys sorted, and when two raw keys
     * normalise to the same service the first in sorted-raw-key order wins. Values go through
     * [parsePolicy], so an unknown spelling lands on [Policy.ALL].
     */
    fun policiesFrom(raw: Map<String, String?>): Map<String, Policy> {
        val out = LinkedHashMap<String, Policy>()
        val sorted = raw.entries.sortedWith(
            compareBy<Map.Entry<String, String?>>({ it.key.trim().lowercase() }, { it.key })
        )
        for ((key, value) in sorted) {
            val normalised = key.trim().lowercase()
            if (normalised.isEmpty() || normalised in out) continue
            out[normalised] = parsePolicy(value)
        }
        return out
    }

    /**
     * The configured policy for [service], matched trim/case-insensitively against [policies]
     * (first match in sorted-key order when duplicates exist). A blank service or a service
     * with no entry is [Policy.ALL] — unconfigured services alert exactly as they do today.
     */
    fun policyFor(service: String?, policies: Map<String, Policy>): Policy {
        val wanted = service?.trim()?.lowercase().orEmpty()
        if (wanted.isEmpty()) return Policy.ALL
        val match = policies.entries
            .sortedBy { it.key.trim().lowercase() }
            .firstOrNull { it.key.trim().lowercase() == wanted }
        return match?.value ?: Policy.ALL
    }

    /** The single decision entry point; see the object KDoc for the numbered rules. */
    fun decide(input: Input): Decision {
        val channel = channelId(input.category, input.service)
        val importance = importance(input.category, input.severity)
        fun outcome(kind: Outcome, reason: String) =
            Decision(kind, reason, input.category, channel, importance, logInApp = true)
        // Global silent first, like the first-line gates in Notify/UpdateNotifications today:
        // it outranks per-service policy, and the critical list only changes the reason.
        if (input.silentMode) {
            return outcome(
                Outcome.SUPPRESS_SILENT,
                if (input.critical) REASON_SILENT_CRITICAL else REASON_SILENT_MODE,
            )
        }
        if (input.policy == Policy.NEVER) return outcome(Outcome.SUPPRESS_POLICY, REASON_POLICY_NEVER)
        if (input.policy == Policy.ERRORS_ONLY && input.severity == Severity.INFO) {
            return outcome(Outcome.SUPPRESS_POLICY, REASON_POLICY_ERRORS_ONLY)
        }
        return outcome(Outcome.NOTIFY, REASON_OK)
    }

    /**
     * Event-id convenience: derives the category from [eventId] and treats ids on
     * [CRITICAL_EVENTS] as critical unless the caller already flagged [critical].
     */
    fun decide(
        service: String?,
        eventId: String?,
        severity: Severity,
        policy: Policy,
        silentMode: Boolean,
        critical: Boolean = false,
    ): Decision = decide(Input(
        service = service,
        category = categoryOf(eventId),
        severity = severity,
        policy = policy,
        silentMode = silentMode,
        critical = critical || isCriticalEvent(eventId),
    ))

    /** Raw-string variant for prefs/JSON callers: severity and policy go through tolerant parsers. */
    fun decideRaw(
        service: String?,
        eventId: String?,
        rawSeverity: String?,
        rawPolicy: String?,
        silentMode: Boolean,
        critical: Boolean = false,
    ): Decision = decide(
        service, eventId, parseSeverity(rawSeverity), parsePolicy(rawPolicy), silentMode, critical,
    )
}
