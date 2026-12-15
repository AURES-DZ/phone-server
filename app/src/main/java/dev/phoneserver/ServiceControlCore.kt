package dev.phoneserver

/**
 * The one service-control decision for every surface (docs/ROADMAP.md, "Single service-control
 * model (ServiceControlCore) for app, WebView and cluster", plus the toggle feedback contract
 * below it): given a service's effective state and the caller's context, decide whether a
 * start/stop/restart may run, through which transport, and — when it may not — the stable
 * reason code to show inline. Pure and unit-tested; the shells ([Supervisor], the dashboard
 * services API, the cluster proxy) execute the transport this core names.
 *
 * Rules, in order (the first matching rule wins):
 *
 * 1. A blank service name is [REASON_INVALID_SERVICE]; a service that is not installed is
 *    [REASON_NOT_INSTALLED]. No control exists for either.
 * 2. Protection memory expired (`protectionKnown == false`: the caller's cache is stale or was
 *    never fetched) fails closed with [REASON_PROTECTION_EXPIRED] — never a silent disable and
 *    never an assumed-unprotected tap-through. The caller refreshes its cache and retries.
 *    (Server-side callers such as the dashboard API always know their own store and pass true.)
 * 3. A protected service without this attempt's password is [Kind.NEEDS_PASSWORD] — asked
 *    exactly once per attempt. With the password it is allowed through the API path on every
 *    surface, never the passwordless direct seam, and no privilege tier downgrades this gate.
 * 4. Below the plain tier ([PrivilegeTier.PLAIN]) nothing runs: [REASON_PRIVILEGE_REQUIRED].
 *    Controlling the phone's own services needs no elevated tier, so PLAIN is the floor.
 * 5. A WebView/cluster caller cannot reach a phone whose server is off: [REASON_SERVER_OFF].
 * 6. State validity: START on a running/starting service is [REASON_ALREADY_RUNNING], STOP on a
 *    stopped one [REASON_ALREADY_STOPPED], RESTART on a stopped one [REASON_NOT_RUNNING], and
 *    STOP/RESTART on an [ServiceState.UNKNOWN] state [REASON_UNKNOWN_STATE] — shown inline,
 *    never a silent no-op dressed as success.
 * 7. Otherwise the action is allowed. Transport: a protected service always uses
 *    [Transport.API]; the app on a phone with a live daemon process uses [Transport.DIRECT]
 *    (`Supervisor.Daemon.startNow/stopNow/restart`); the app with no daemon process falls back
 *    to [Transport.SERVER_RESTART] for START only — the one justified whole-server restart,
 *    reason [REASON_DAEMON_ABSENT] (or [REASON_MODULE_OFF] when the module switch is off),
 *    shown to the user instead of hidden; every other allowed action uses [Transport.API]
 *    (WebView dashboard endpoint, or the cluster proxy to a member phone).
 *
 * Toggle semantics resolve through the effective switch state ([switchOn]): running, starting
 * or backing-off switches off (STOP — this is also how a crash loop is stopped), everything
 * else switches on (START, including ERROR, which retries). A module-off ("user-disabled") or
 * user-stopped service always renders off, whatever the daemon last reported.
 *
 * Feedback contract (the adjacent roadmap item): [pendingFeedback] while an attempt runs, then
 * [settleFeedback] — success settles, failure/cancel reverts the switch, and only a reversible,
 * unprotected STOP offers Undo ([undoTarget]).
 */
object ServiceControlCore {

    // --- stable reason codes: callers map these to their own strings, never re-derive them ---

    const val REASON_OK = "ok"
    const val REASON_NEEDS_PASSWORD = "needs-password"
    const val REASON_PROTECTION_EXPIRED = "protection-expired"
    const val REASON_INVALID_SERVICE = "invalid-service"
    const val REASON_NOT_INSTALLED = "not-installed"
    const val REASON_UNKNOWN_ACTION = "unknown-action"
    const val REASON_UNKNOWN_STATE = "unknown-state"
    const val REASON_ALREADY_RUNNING = "already-running"
    const val REASON_ALREADY_STOPPED = "already-stopped"
    const val REASON_NOT_RUNNING = "not-running"
    const val REASON_SERVER_OFF = "server-off"
    const val REASON_PRIVILEGE_REQUIRED = "privilege-required"
    const val REASON_DAEMON_ABSENT = "daemon-absent"
    const val REASON_MODULE_OFF = "module-off"
    const val REASON_PENDING = "pending"
    const val REASON_FAILED = "failed"
    const val REASON_CANCELLED = "cancelled"

    /** Normalised daemon/service state. [UNKNOWN] covers null, blank and unrecognised input. */
    enum class ServiceState(val wireName: String) {
        RUNNING("running"),
        STARTING("starting"),
        BACKOFF("backoff"),
        STOPPED("stopped"),
        ERROR("error"),
        NOT_INSTALLED("not-installed"),
        UNKNOWN("unknown"),
    }

    /**
     * Tolerant state parser, like the other core parsers: case, surrounding spaces and `_`/`-`
     * separators are ignored. `restarting` is [ServiceState.BACKOFF] (the app's wording for a
     * daemon between attempts); `error`/`failed` are [ServiceState.ERROR], distinct from a
     * supervisor backoff so the row can show "needs attention" for both. Null, blank and
     * unknown values are [ServiceState.UNKNOWN].
     */
    fun parseState(raw: String?): ServiceState =
        when (raw?.trim()?.lowercase()?.replace('_', '-')?.replace(' ', '-')) {
            "running", "up", "online" -> ServiceState.RUNNING
            "starting", "booting" -> ServiceState.STARTING
            "backoff", "restarting" -> ServiceState.BACKOFF
            "error", "errored", "failing", "failed", "crashed" -> ServiceState.ERROR
            "stopped", "off", "disabled", "inactive", "dead" -> ServiceState.STOPPED
            "not-installed", "notinstalled", "missing", "unavailable" -> ServiceState.NOT_INSTALLED
            else -> ServiceState.UNKNOWN
        }

    /** A requested control action. [TOGGLE] is resolved against the state by [resolveAction]. */
    enum class Action(val wireName: String) {
        START("start"),
        STOP("stop"),
        RESTART("restart"),
        TOGGLE("toggle"),
    }

    /**
     * Tolerant action parser: case, spaces and `_`/`-` separators are ignored, so `startNow`,
     * `start_now` and `Start` all mean [Action.START]. Null, blank and unknown values return
     * null — an unrecognised action is denied with [REASON_UNKNOWN_ACTION], never guessed.
     */
    fun parseAction(raw: String?): Action? =
        when (raw?.trim()?.lowercase()?.replace('_', '-')) {
            "start", "startnow", "start-now", "on", "enable", "run" -> Action.START
            "stop", "stopnow", "stop-now", "off", "disable", "halt" -> Action.STOP
            "restart", "restartnow", "restart-now" -> Action.RESTART
            "toggle", "switch", "flip" -> Action.TOGGLE
            else -> null
        }

    /** The surface asking for the control; it selects the transport family in [decide]. */
    enum class Surface(val wireName: String) {
        /** In the Android app, on this phone (direct supervisor seam available). */
        APP("app"),
        /** The web dashboard (WebView or browser) talking to this phone's API. */
        WEBVIEW("webview"),
        /** The app controlling another cluster member through the proxy. */
        CLUSTER("cluster"),
    }

    /** Tolerant surface parser; null, blank and unknown values default to the local [Surface.APP]. */
    fun parseSurface(raw: String?): Surface =
        when (raw?.trim()?.lowercase()?.replace('_', '-')) {
            "webview", "web", "dashboard", "browser" -> Surface.WEBVIEW
            "cluster", "remote", "member", "node" -> Surface.CLUSTER
            else -> Surface.APP
        }

    /**
     * The highest privilege tier the caller can actually use, strongest last by [rank]:
     * plain in-app capability is enough for a phone's own services; Shizuku/local-ADB, device
     * owner and root are recognised so capability catalogs can report them, but none of them
     * changes a service decision beyond clearing the plain floor.
     */
    enum class PrivilegeTier(val wireName: String, val rank: Int) {
        NONE("none", 0),
        PLAIN("plain", 1),
        SHIZUKU("shizuku", 2),
        DEVICE_OWNER("device-owner", 3),
        ROOT("root", 4),
    }

    /**
     * Tolerant tier parser (`device_owner` and `device-owner` agree; `adb`/`local-adb` count as
     * the shell tier, as in PermissionsTourCore). Null, blank and unknown values are
     * [PrivilegeTier.NONE] — fail closed for raw capability strings. Callers that simply have
     * no tier to report should pass typed [PrivilegeTier.PLAIN] instead (see [decideRaw]).
     */
    fun parsePrivilegeTier(raw: String?): PrivilegeTier =
        when (raw?.trim()?.lowercase()?.replace('_', '-')) {
            "plain", "normal", "app", "user", "internal" -> PrivilegeTier.PLAIN
            "shizuku", "adb", "local-adb", "shell" -> PrivilegeTier.SHIZUKU
            "device-owner", "deviceowner", "owner" -> PrivilegeTier.DEVICE_OWNER
            "root", "su" -> PrivilegeTier.ROOT
            else -> PrivilegeTier.NONE
        }

    /** How an allowed action reaches the service. [UNSUPPORTED] accompanies every non-allow. */
    enum class Transport(val wireName: String) {
        /** In-process: `Supervisor.Daemon.startNow/stopNow/restart` on this phone. */
        DIRECT("direct"),
        /** The services API: dashboard endpoint, or the cluster proxy to a member. */
        API("api"),
        /** Justified fallback only: restart the whole server to bring the service back. */
        SERVER_RESTART("server-restart"),
        UNSUPPORTED("unsupported"),
    }

    enum class Kind { ALLOW, NEEDS_PASSWORD, DENY }

    /**
     * Everything a row knows before asking. [protectionKnown] is false when the caller's
     * protected-set cache is stale or was never fetched (the fail-closed case);
     * [daemonPresent] is whether a supervisor process exists for [service] on the target
     * phone; [moduleOff] is the user-disabled/app-off switch, [stoppedByUser] the remembered
     * per-service stop; [serverOff] is the target server/app being down entirely.
     */
    data class Input(
        val service: String,
        val state: ServiceState,
        val action: Action,
        val surface: Surface = Surface.APP,
        val protectedService: Boolean = false,
        val hasPassword: Boolean = false,
        val protectionKnown: Boolean = true,
        val daemonPresent: Boolean = true,
        val installed: Boolean = true,
        val moduleOff: Boolean = false,
        val stoppedByUser: Boolean = false,
        val serverOff: Boolean = false,
        val privilegeTier: PrivilegeTier = PrivilegeTier.PLAIN,
    )

    /**
     * The decision. [action] is the effective action (TOGGLE already resolved), null only when
     * a raw action could not be parsed at all. [switchOn] always reports the effective switch
     * state so a denied or pending row still renders the truth.
     */
    data class Decision(
        val kind: Kind,
        val action: Action?,
        val transport: Transport,
        val reason: String,
        val switchOn: Boolean,
        val service: String,
    ) {
        val allowed: Boolean get() = kind == Kind.ALLOW
        val needsPassword: Boolean get() = kind == Kind.NEEDS_PASSWORD
    }

    /**
     * The effective switch state: on only for a live daemon (running/starting/backing-off) of
     * an installed, enabled, not-user-stopped service. ERROR renders off (its toggle retries
     * with START), as do STOPPED/UNKNOWN/NOT_INSTALLED.
     */
    fun switchOn(
        state: ServiceState,
        moduleOff: Boolean = false,
        stoppedByUser: Boolean = false,
        installed: Boolean = true,
    ): Boolean = installed && !moduleOff && !stoppedByUser &&
        (state == ServiceState.RUNNING || state == ServiceState.STARTING || state == ServiceState.BACKOFF)

    /** [Action.TOGGLE] become STOP when the switch is on, START otherwise; other actions pass through. */
    fun resolveAction(
        action: Action,
        state: ServiceState,
        moduleOff: Boolean = false,
        stoppedByUser: Boolean = false,
        installed: Boolean = true,
    ): Action = if (action != Action.TOGGLE) action
        else if (switchOn(state, moduleOff, stoppedByUser, installed)) Action.STOP else Action.START

    /** The single decision entry point; see the object KDoc for the numbered rules. */
    fun decide(input: Input): Decision {
        val name = input.service.trim()
        val on = switchOn(input.state, input.moduleOff, input.stoppedByUser, input.installed)
        val effective = resolveAction(input.action, input.state, input.moduleOff, input.stoppedByUser, input.installed)
        fun deny(reason: String) = Decision(Kind.DENY, effective, Transport.UNSUPPORTED, reason, on, name)

        if (name.isEmpty()) return deny(REASON_INVALID_SERVICE)
        if (!input.installed || input.state == ServiceState.NOT_INSTALLED) return deny(REASON_NOT_INSTALLED)
        if (!input.protectionKnown) return deny(REASON_PROTECTION_EXPIRED)
        if (input.protectedService && !input.hasPassword) {
            // Exactly one prompt for this attempt; after it, the same decision comes back
            // ALLOW over the API transport — the passwordless direct seam is never used.
            return Decision(Kind.NEEDS_PASSWORD, effective, Transport.API, REASON_NEEDS_PASSWORD, on, name)
        }
        if (input.privilegeTier.rank < PrivilegeTier.PLAIN.rank) return deny(REASON_PRIVILEGE_REQUIRED)
        if (input.serverOff && input.surface != Surface.APP) return deny(REASON_SERVER_OFF)

        when (effective) {
            Action.START -> if (input.state == ServiceState.RUNNING || input.state == ServiceState.STARTING) {
                return deny(REASON_ALREADY_RUNNING)
            }
            Action.STOP -> {
                if (input.state == ServiceState.STOPPED) return deny(REASON_ALREADY_STOPPED)
                if (input.state == ServiceState.UNKNOWN) return deny(REASON_UNKNOWN_STATE)
            }
            Action.RESTART -> {
                if (input.state == ServiceState.STOPPED) return deny(REASON_NOT_RUNNING)
                if (input.state == ServiceState.UNKNOWN) return deny(REASON_UNKNOWN_STATE)
            }
            Action.TOGGLE -> Unit // unreachable: resolveAction above already resolved it
        }

        val transport = when {
            input.protectedService -> Transport.API
            input.surface == Surface.APP && input.daemonPresent -> Transport.DIRECT
            input.surface == Surface.APP && !input.daemonPresent && effective == Action.START ->
                Transport.SERVER_RESTART
            else -> Transport.API
        }
        val reason = when {
            effective == Action.START && input.moduleOff -> REASON_MODULE_OFF
            effective == Action.START && !input.daemonPresent -> REASON_DAEMON_ABSENT
            else -> REASON_OK
        }
        return Decision(Kind.ALLOW, effective, transport, reason, on, name)
    }

    /**
     * Raw-string entry point for callers holding dashboard/JSON strings: every field goes
     * through its tolerant parser, and an unparseable action is an [REASON_UNKNOWN_ACTION]
     * deny. A null [rawTier] means "no tier to report" and counts as [PrivilegeTier.PLAIN]
     * (the app's own capability); a supplied unknown tier string fails closed to NONE.
     */
    fun decideRaw(
        service: String?,
        rawState: String?,
        rawAction: String?,
        rawSurface: String?,
        protectedService: Boolean = false,
        hasPassword: Boolean = false,
        protectionKnown: Boolean = true,
        daemonPresent: Boolean = true,
        installed: Boolean = true,
        moduleOff: Boolean = false,
        stoppedByUser: Boolean = false,
        serverOff: Boolean = false,
        rawTier: String? = null,
    ): Decision {
        val state = parseState(rawState)
        val name = service?.trim().orEmpty()
        val parsed = parseAction(rawAction) ?: return Decision(
            Kind.DENY, null, Transport.UNSUPPORTED, REASON_UNKNOWN_ACTION,
            switchOn(state, moduleOff, stoppedByUser, installed), name,
        )
        return decide(Input(
            service = name,
            state = state,
            action = parsed,
            surface = parseSurface(rawSurface),
            protectedService = protectedService,
            hasPassword = hasPassword,
            protectionKnown = protectionKnown,
            daemonPresent = daemonPresent,
            installed = installed,
            moduleOff = moduleOff,
            stoppedByUser = stoppedByUser,
            serverOff = serverOff,
            privilegeTier = if (rawTier == null) PrivilegeTier.PLAIN else parsePrivilegeTier(rawTier),
        ))
    }

    // --- toggle feedback contract: pending, revert-on-failure, Undo --------------------------

    enum class Outcome { SUCCESS, FAILURE, CANCELLED }

    /** What the row does next: show pending, revert the switch, and/or offer Undo. */
    data class Feedback(
        val pending: Boolean,
        val revertSwitch: Boolean,
        val offerUndo: Boolean,
        val reason: String,
    )

    /** While an allowed attempt runs: switch disabled, in-progress text, no revert, no Undo yet. */
    fun pendingFeedback(): Feedback = Feedback(pending = true, revertSwitch = false, offerUndo = false, reason = REASON_PENDING)

    /**
     * The action Undo would run, or null: only a reversible, unprotected STOP can be undone
     * (by START). Protected/destructive actions never offer Undo, and neither do START,
     * RESTART, an unresolved TOGGLE, or a null (unparseable) action.
     */
    fun undoTarget(effectiveAction: Action?, protectedService: Boolean, reversible: Boolean = true): Action? =
        if (effectiveAction == Action.STOP && reversible && !protectedService) Action.START else null

    /**
     * Settles a finished attempt. SUCCESS keeps the switch and offers Undo when [undoTarget]
     * allows; FAILURE and CANCELLED (e.g. a closed password sheet) revert the switch and
     * never offer Undo, carrying [REASON_FAILED]/[REASON_CANCELLED] for the snackbar text.
     */
    fun settleFeedback(
        effectiveAction: Action?,
        outcome: Outcome,
        protectedService: Boolean,
        reversible: Boolean = true,
    ): Feedback = when (outcome) {
        Outcome.SUCCESS -> Feedback(
            pending = false, revertSwitch = false,
            offerUndo = undoTarget(effectiveAction, protectedService, reversible) != null,
            reason = REASON_OK,
        )
        Outcome.FAILURE -> Feedback(pending = false, revertSwitch = true, offerUndo = false, reason = REASON_FAILED)
        Outcome.CANCELLED -> Feedback(pending = false, revertSwitch = true, offerUndo = false, reason = REASON_CANCELLED)
    }
}
