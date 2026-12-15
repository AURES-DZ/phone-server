package dev.phoneserver

/**
 * Pure hibernation policy (ROADMAP "Module hibernation: idle sleep with
 * wake-on-first-request"): decides, per supervisor element, whether it may sleep after an
 * idle window, and whether a wake may proceed now or must defer. No Android imports: the
 * shell (`Supervisor` sleep/wake lifecycle, `Dashboard` evaluator + wake gate) reads the
 * live signals into [Element] / [Blockers] and acts on the [Decision]. Unit-tested in
 * `IdlePolicyCoreTest`.
 *
 * Sleeping is a *separate* state from `STOPPED` (an explicit user stop or a daemon that
 * gave up, which never auto-wakes): a sleeping element is process-stopped by this policy
 * after [Element.lastActivityAtMs] goes idle, its on-disk state is untouched, and the
 * first request wakes it again. Nothing here stops a `STOPPED` element from staying
 * stopped — the policy only ever returns [DecisionKind.SLEEP] for an element the shell
 * has observed running with known recent activity.
 *
 * Conservative unknown-activity rule (pinned by tests): an element that has never
 * reported activity (`lastActivityAtMs == null`) is **never** put to sleep. The shell
 * seeds the baseline when it first observes the element running (that observation is a
 * health success), so "unknown" means "never seen running", and those stay awake.
 *
 * Permanent exceptions are enforced here, whatever the threshold: DNS/AdGuard
 * ([HARD_EXEMPT_IDS]), the dashboard/MCP itself, HA-critical elements
 * ([Element.haCritical], decided by the shell from the HA placement), and user-pinned
 * never-sleep elements ([Element.pinned]).
 */
object IdlePolicyCore {

    /** Default idle window when an element declares none: 30 minutes. */
    const val DEFAULT_THRESHOLD_MS = 30 * 60_000L

    /** Shortest configurable idle window: 5 minutes. */
    const val MIN_THRESHOLD_MS = 5 * 60_000L

    /** Longest configurable idle window: 24 hours. */
    const val MAX_THRESHOLD_MS = 24 * 3_600_000L

    /** Threshold value meaning "never sleep" (also what a non-positive raw value parses to). */
    const val NEVER_THRESHOLD_MS = 0L

    /** Cold-boot budget for a declared-light module on LAN (target, named — item text). */
    const val WAKE_TARGET_MS = 5_000L

    /** Hard cap on a wake wait: no first request hangs past this (item text). */
    const val WAKE_HARD_CAP_MS = 15_000L

    // Wire reasons for a KEEP_AWAKE / DEFER verdict. Stable strings: they are audited and
    // shown verbatim in the wake-failure message, so they must never carry free user text.
    const val REASON_EXEMPT = "exempt"
    const val REASON_PINNED = "pinned"
    const val REASON_DISABLED = "disabled"
    const val REASON_NEVER = "never"
    const val REASON_NO_SAFE_STOP = "no-safe-stop"
    const val REASON_DIRECT_PORT = "direct-port"
    const val REASON_ACTIVE_JOB = "active-job"
    const val REASON_UNKNOWN_ACTIVITY = "unknown-activity"
    const val REASON_IDLE_SHORT = "idle-short"
    const val REASON_ALREADY_SLEEPING = "already-sleeping"
    const val REASON_IDLE = "idle"
    const val REASON_BATTERY_SAVER = "battery-saver"
    const val REASON_THERMAL_THROTTLE = "thermal-throttle"
    const val REASON_WAKE_BACKOFF = "wake-backoff"
    const val REASON_WAKE = "wake"

    /**
     * Element ids that can never sleep by construction, whatever any setting says:
     * AdGuard Home (the phone's DNS — sleeping it would cut name resolution and the
     * very dashboard control paths that wake things), and the dashboard/MCP themselves
     * (they are not supervisor daemons today, but the names are reserved so a future
     * daemonised control plane inherits the exemption instead of re-deciding it).
     */
    val HARD_EXEMPT_IDS: Set<String> = setOf("adguard", "dns", "dashboard", "mcp")

    /** What kind of element is being judged (item text: network daemon / background job). */
    enum class ElementKind {
        /** A network module daemon serving client requests on a port. */
        NETWORK_DAEMON,

        /** A background module job with no client-facing port; wakes on schedule/job/app action. */
        BACKGROUND_JOB,
    }

    /** Why the element last counted as active (item text: the three activity events). */
    enum class ActivityKind {
        /** A successful client request reached the element. */
        CLIENT_REQUEST,

        /** A health observation found the element answering/running. */
        HEALTH_SUCCESS,

        /** A background job belonging to the element made progress. */
        JOB_PROGRESS,
    }

    /** One activity observation: [kind] at [atMs] (epoch millis). */
    data class ActivityEvent(val kind: ActivityKind, val atMs: Long)

    /**
     * Everything the sleep decision needs about one element. The shell fills this from
     * config + daemon state; the core never reads clocks or prefs itself ([decide] takes
     * `nowMs`).
     */
    data class Element(
        /** Element id: the catalog app id (or core module id) settings are keyed by. */
        val id: String,
        val kind: ElementKind = ElementKind.NETWORK_DAEMON,
        /** Last activity epoch ms, or null when the element never reported any. */
        val lastActivityAtMs: Long? = null,
        /** The kind of that last activity, when known. */
        val lastActivityKind: ActivityKind? = null,
        /** Configured idle window in ms; [NEVER_THRESHOLD_MS] is "Never". Normalized by [normalizeThresholdMs]. */
        val thresholdMs: Long = DEFAULT_THRESHOLD_MS,
        /** Hibernation switched on for this element (global master + per-element opt-in, resolved by the shell). */
        val enabled: Boolean = false,
        /** The element declares a state-preserved (safe) stop in the catalog. */
        val safeStopDeclared: Boolean = false,
        /**
         * The user explicitly opted this element in. Stateful database modules
         * (Forgejo/Gitea/PostgreSQL) have no safe-stop declaration today, so this
         * explicit opt-in is the only way they can ever sleep — see [decide].
         */
        val optIn: Boolean = false,
        /** HA-critical: the cluster may need this element answering at any moment. */
        val haCritical: Boolean = false,
        /** User-pinned never-sleep element. */
        val pinned: Boolean = false,
        /** Already sleeping; kept out of the sleep path so a second sleep is a no-op. */
        val sleeping: Boolean = false,
        /**
         * The element is reachable by a direct port URL that bypasses any wake gate
         * (bookmarked module URLs, Caddy ingress). Until a gateway wake path exists,
         * such elements are ineligible for sleep — safety before savings: a sleeping
         * module nobody can wake is worse than a running one. Manual sleep is blocked
         * too (the manual action reuses [decide]).
         */
        val directPortUngated: Boolean = false,
    )

    /** Live blockers the shell reads once per evaluation. */
    data class Blockers(
        /** An install/update/backup job is running: never hibernate underneath it. */
        val jobRunning: Boolean = false,
        /** Battery saver is on, or the battery is low and not charging (wake deferral only). */
        val batterySaverOrLow: Boolean = false,
        /** The device reports thermal throttling (wake retry delay only). */
        val thermalThrottled: Boolean = false,
    )

    /** The sleep verdict: [kind] plus the stable wire [reason] and the measured idle time. */
    data class Decision(val kind: Kind, val reason: String, val idleMs: Long = 0L) {
        enum class Kind { SLEEP, KEEP_AWAKE }
    }

    /** The wake verdict: [kind] plus the stable wire [reason] when deferring. */
    data class WakeDecision(val kind: Kind, val reason: String) {
        enum class Kind { WAKE, DEFER }

        val wake: Boolean get() = kind == Kind.WAKE
    }

    /**
     * Normalizes a configured threshold: non-positive is [NEVER_THRESHOLD_MS] ("Never" —
     * a mistyped or stale negative can never sleep anything), below the minimum clamps
     * up to [MIN_THRESHOLD_MS], above the maximum clamps down to [MAX_THRESHOLD_MS].
     */
    fun normalizeThresholdMs(raw: Long): Long = when {
        raw <= 0L -> NEVER_THRESHOLD_MS
        raw < MIN_THRESHOLD_MS -> MIN_THRESHOLD_MS
        raw > MAX_THRESHOLD_MS -> MAX_THRESHOLD_MS
        else -> raw
    }

    /**
     * Parses a settings threshold: `"never"`/`"0"`/blank-ish zero values are
     * [NEVER_THRESHOLD_MS], a number is normalized by [normalizeThresholdMs], and
     * anything unparseable falls back to [DEFAULT_THRESHOLD_MS] rather than Never (a
     * typo in a saved value must not silently disable a feature the user turned on).
     */
    fun parseThresholdMs(raw: String?): Long {
        val v = raw?.trim()?.lowercase().orEmpty()
        if (v == "never" || v == "off" || v == "none") return NEVER_THRESHOLD_MS
        val n = v.toLongOrNull() ?: return DEFAULT_THRESHOLD_MS
        return normalizeThresholdMs(n)
    }

    /** True when [id] is intrinsically exempt (see [HARD_EXEMPT_IDS]); case/space-normalized. */
    fun isHardExempt(id: String?): Boolean =
        id?.trim()?.lowercase() in HARD_EXEMPT_IDS

    /** True when the element can never sleep for a permanent-exception reason. */
    fun isExempt(element: Element): Boolean =
        isHardExempt(element.id) || element.haCritical || element.pinned

    /**
     * The sleep decision for one element, in this order (first match wins):
     * 1. already sleeping → KEEP_AWAKE `already-sleeping`
     * 2. permanent exception (hard-exempt id, HA-critical, pinned) → `exempt`/`pinned`
     * 3. hibernation off for the element → `disabled`
     * 4. threshold "Never" → `never`
     * 5. no safe-stop declaration and no explicit opt-in → `no-safe-stop`
     * 6. an install/update/backup job is running → `active-job`
     * 7. no known activity → `unknown-activity` (never sleep what never reported)
     * 8. idle shorter than the (normalized) threshold → `idle-short`
     * 9. otherwise → SLEEP `idle`
     *
     * Battery/thermal state never blocks *sleeping* (sleeping is the low-power state);
     * those guards defer *wakes* instead — see [wakeDecision].
     */
    fun decide(element: Element, nowMs: Long, blockers: Blockers = Blockers()): Decision {
        if (element.sleeping) return Decision(Decision.Kind.KEEP_AWAKE, REASON_ALREADY_SLEEPING)
        if (element.pinned) return Decision(Decision.Kind.KEEP_AWAKE, REASON_PINNED)
        if (isHardExempt(element.id) || element.haCritical) {
            return Decision(Decision.Kind.KEEP_AWAKE, REASON_EXEMPT)
        }
        if (!element.enabled) return Decision(Decision.Kind.KEEP_AWAKE, REASON_DISABLED)
        val threshold = normalizeThresholdMs(element.thresholdMs)
        if (threshold == NEVER_THRESHOLD_MS) return Decision(Decision.Kind.KEEP_AWAKE, REASON_NEVER)
        if (!element.safeStopDeclared && !element.optIn) {
            return Decision(Decision.Kind.KEEP_AWAKE, REASON_NO_SAFE_STOP)
        }
        if (element.directPortUngated) {
            return Decision(Decision.Kind.KEEP_AWAKE, REASON_DIRECT_PORT)
        }
        if (blockers.jobRunning) return Decision(Decision.Kind.KEEP_AWAKE, REASON_ACTIVE_JOB)
        val last = element.lastActivityAtMs ?: return Decision(
            Decision.Kind.KEEP_AWAKE, REASON_UNKNOWN_ACTIVITY,
        )
        val idleMs = (nowMs - last).coerceAtLeast(0L)
        if (idleMs < threshold) return Decision(Decision.Kind.KEEP_AWAKE, REASON_IDLE_SHORT, idleMs)
        return Decision(Decision.Kind.SLEEP, REASON_IDLE, idleMs)
    }

    /**
     * Whether a wake may start now. Order (first match wins):
     * 1. a previous wake failure's backoff has not elapsed → DEFER `wake-backoff`
     * 2. thermal throttling → DEFER `thermal-throttle` (delays wake retries)
     * 3. battery saver on / battery low, for a non-critical element → DEFER
     *    `battery-saver` (named deferral instead of starting; critical elements —
     *    hard-exempt ids and HA-critical ones — always wake, their whole point is
     *    answering)
     * 4. otherwise → WAKE
     *
     * [nowMs] / [nextRetryAtMs] are the shell's wake-failure backoff bookkeeping (see
     * [retryBackoffMs]); `nextRetryAtMs <= 0` means no backoff is pending.
     */
    fun wakeDecision(
        element: Element,
        nowMs: Long,
        nextRetryAtMs: Long = 0L,
        blockers: Blockers = Blockers(),
    ): WakeDecision {
        if (nextRetryAtMs > 0L && nowMs < nextRetryAtMs) {
            return WakeDecision(WakeDecision.Kind.DEFER, REASON_WAKE_BACKOFF)
        }
        if (blockers.thermalThrottled) {
            return WakeDecision(WakeDecision.Kind.DEFER, REASON_THERMAL_THROTTLE)
        }
        val critical = isHardExempt(element.id) || element.haCritical
        if (blockers.batterySaverOrLow && !critical) {
            return WakeDecision(WakeDecision.Kind.DEFER, REASON_BATTERY_SAVER)
        }
        return WakeDecision(WakeDecision.Kind.WAKE, REASON_WAKE)
    }

    /**
     * Exponential wake-failure backoff: [WAKE_BACKOFF_BASE_MS] doubled per consecutive
     * failure, capped at [WAKE_BACKOFF_MAX_MS]. Pure so the shell's retry bookkeeping is
     * tested here, not on the phone.
     */
    fun retryBackoffMs(consecutiveFailures: Int): Long {
        if (consecutiveFailures <= 0) return 0L
        var ms = WAKE_BACKOFF_BASE_MS
        repeat((consecutiveFailures - 1).coerceAtMost(30)) {
            ms = (ms * 2).coerceAtMost(WAKE_BACKOFF_MAX_MS)
        }
        return ms.coerceAtMost(WAKE_BACKOFF_MAX_MS)
    }

    /** Whole minutes between two epoch-ms instants (0 when the span is not positive). */
    fun minutesBetween(fromMs: Long, toMs: Long): Long =
        if (toMs <= fromMs) 0L else (toMs - fromMs) / 60_000L

    /**
     * Estimated RAM-hours saved by one sleep interval: sampled resident size (MB) times
     * slept duration (hours). Labeled an estimate wherever it is shown (item text): the
     * resident sample is taken when the element sleeps, the counterfactual is always-on.
     */
    fun ramHoursSaved(residentMb: Double, sleptFromMs: Long, toMs: Long): Double {
        if (residentMb <= 0.0 || toMs <= sleptFromMs) return 0.0
        return residentMb * (toMs - sleptFromMs).toDouble() / 3_600_000.0
    }

    const val WAKE_BACKOFF_BASE_MS = 5_000L
    const val WAKE_BACKOFF_MAX_MS = 5 * 60_000L
}
