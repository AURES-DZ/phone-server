package dev.phoneserver

/**
 * Light emergency agent — pure policy core (first slice).
 *
 * The agent never invents actions: it applies pre-authored deterministic
 * templates to a live snapshot and returns decisions a thin shell may
 * execute. Templates (ROADMAP "Light emergency agent" scenario matrix):
 * disk full -> owner-scoped safe clean of temp/log classes only (never
 * project data, databases or backups); memory pressure -> stop eligible
 * non-critical modules (IdlePolicyCore exemptions respected); fallen
 * service -> bounded restart (cap per hour, then escalate); gateway/AI
 * down -> ordered restart of that service only; database down -> checks
 * and logs only, data is never touched; network cut -> record and
 * recheck, no configuration changes; critical battery -> defer
 * non-critical wakes. A kill switch suppresses every action immediately,
 * and dry-run is the default until a human opts in per deployment.
 *
 * Message commands (the expansion half of the same item) are a
 * deterministic verb+object+device grammar below: free-form text is
 * refused, there is no execution or generation path, and destructive
 * or deploy/push verbs do not exist in the catalog at all.
 */
object EmergencyPolicyCore {

    enum class Scenario { DISK_FULL, MEMORY_PRESSURE, FALLEN_SERVICE, GATEWAY_DOWN, DATABASE_DOWN, NETWORK_CUT, CRITICAL_BATTERY }
    enum class Action { SAFE_CLEAN_TEMP, STOP_ELIGIBLE_MODULES, RESTART_SERVICE, RESTART_GATEWAY_SERVICE, LOG_ONLY, RECORD_AND_RECHECK, DEFER_NONCRITICAL_WAKES, ESCALATE, NONE }

    data class Snapshot(
        val diskFreeMb: Long,
        val memFreeMb: Long,
        val memTotalMb: Long,
        /** A supervised service observed stopped after restarts, with its restart count in the last hour. */
        val fallenService: String? = null,
        val serviceRestartsLastHour: Int = 0,
        val gatewayOk: Boolean = true,
        val aiOk: Boolean = true,
        /** Null = no database module configured; false = port not answering. */
        val dbOk: Boolean? = null,
        val networkOk: Boolean = true,
        val batteryPct: Int = 100,
        val charging: Boolean = true,
        /** Candidate modules for a pressure stop; exemptions are filtered here. */
        val candidateModules: List<String> = emptyList(),
        val haCriticalIds: Set<String> = emptySet(),
        val pinnedIds: Set<String> = emptySet(),
    )

    data class Config(
        val dryRun: Boolean = true,
        val diskThresholdMb: Long = 256,
        val memFreeFraction: Double = 0.08,
        val maxServiceRestartsPerHour: Int = 3,
        val batteryCriticalPct: Int = 10,
        /** Per-scenario execution attempts allowed per rolling hour (disk/memory/gateway). */
        val attemptCapPerHour: Int = 2,
    )

    data class State(
        val killSwitch: Boolean = false,
        /** Timestamps (ms) of executed/recorded attempts per scenario id. */
        val attemptTimes: Map<String, List<Long>> = emptyMap(),
    )

    data class Decision(
        val scenario: Scenario?,
        val action: Action,
        val target: String? = null,
        val targets: List<String> = emptyList(),
        val dryRun: Boolean,
        val reason: String,
    )

    private fun attemptsInWindow(state: State, scenario: Scenario, nowMs: Long): Int =
        state.attemptTimes[scenario.name].orEmpty().count { nowMs - it in 0 until 3_600_000L }

    /** Records an executed attempt so the next tick sees the cap pressure. Pure. */
    fun recordAttempt(state: State, scenario: Scenario, nowMs: Long): State {
        val kept = state.attemptTimes[scenario.name].orEmpty().filter { nowMs - it < 3_600_000L }
        return state.copy(attemptTimes = state.attemptTimes + (scenario.name to kept + nowMs))
    }

    fun decide(s: Snapshot, config: Config = Config(), state: State = State(), nowMs: Long): List<Decision> {
        if (state.killSwitch) {
            return listOf(Decision(null, Action.NONE, dryRun = config.dryRun, reason = "kill-switch"))
        }
        val out = mutableListOf<Decision>()
        fun capped(scenario: Scenario, action: Action, target: String? = null, targets: List<String> = emptyList(), reason: String) {
            if (attemptsInWindow(state, scenario, nowMs) >= config.attemptCapPerHour) {
                out += Decision(scenario, Action.ESCALATE, target, targets, config.dryRun, "attempt-cap")
            } else {
                out += Decision(scenario, action, target, targets, config.dryRun, reason)
            }
        }
        if (s.diskFreeMb < config.diskThresholdMb) {
            capped(Scenario.DISK_FULL, Action.SAFE_CLEAN_TEMP, reason = "disk-free-${s.diskFreeMb}mb")
        }
        if (s.memTotalMb > 0 && s.memFreeMb.toDouble() / s.memTotalMb < config.memFreeFraction) {
            val eligible = s.candidateModules.filter { id ->
                !IdlePolicyCore.isHardExempt(id) && id.lowercase() !in s.haCriticalIds && id.lowercase() !in s.pinnedIds
            }
            if (eligible.isNotEmpty()) {
                capped(Scenario.MEMORY_PRESSURE, Action.STOP_ELIGIBLE_MODULES, targets = eligible, reason = "mem-free-fraction")
            }
        }
        s.fallenService?.let { name ->
            if (s.serviceRestartsLastHour < config.maxServiceRestartsPerHour) {
                out += Decision(Scenario.FALLEN_SERVICE, Action.RESTART_SERVICE, name, dryRun = config.dryRun, reason = "service-down")
            } else {
                out += Decision(Scenario.FALLEN_SERVICE, Action.ESCALATE, name, dryRun = config.dryRun, reason = "restart-cap")
            }
        }
        if (!s.gatewayOk || !s.aiOk) {
            capped(Scenario.GATEWAY_DOWN, Action.RESTART_GATEWAY_SERVICE,
                target = if (!s.gatewayOk) "gateway" else "ai", reason = "down-check")
        }
        if (s.dbOk == false) {
            // Port/log checks only — a database is never restarted or touched by a template.
            out += Decision(Scenario.DATABASE_DOWN, Action.LOG_ONLY, dryRun = config.dryRun, reason = "db-not-answering")
        }
        if (!s.networkOk) {
            out += Decision(Scenario.NETWORK_CUT, Action.RECORD_AND_RECHECK, dryRun = config.dryRun, reason = "network-down")
        }
        if (!s.charging && s.batteryPct <= config.batteryCriticalPct) {
            out += Decision(Scenario.CRITICAL_BATTERY, Action.DEFER_NONCRITICAL_WAKES, dryRun = config.dryRun, reason = "battery-${s.batteryPct}pct")
        }
        return out
    }

    // --- Message-command grammar -----------------------------------------------------
    //
    // Deterministic verb+object+device parsing. Transport and sender
    // authentication are the shell's job (paired cluster identity); this
    // parser decides only whether the words name a pre-authored template.

    enum class Verb(val wire: String) {
        START("start"), STOP("stop"), RESTART("restart"), STATUS("status"),
        SAFE_CLEAN("safe-clean"), TOGGLE("toggle");

        /** Verbs whose execution needs a second confirmation before any shell acts. */
        val dangerous: Boolean get() = this in setOf(STOP, RESTART, SAFE_CLEAN)

        companion object {
            fun byWire(w: String): Verb? = entries.firstOrNull { it.wire == w }
        }
    }

    /** The complete verb catalog — deploy/push/destroy verbs deliberately do not exist. */
    val VERBS: Set<Verb> = Verb.entries.toSet()

    data class Command(
        val verb: Verb,
        /** "server" | "service" | "module". */
        val objectKind: String,
        /** Service/module name for service/module objects; null for server. */
        val target: String?,
        val deviceId: String,
    ) {
        val dangerous: Boolean get() = verb.dangerous
    }

    class ParseResult(val command: Command?, val reason: String?)

    private val NAME = Regex("^[A-Za-z0-9._-]{1,64}$")

    fun parseCommand(text: String, knownDevices: Set<String>): ParseResult {
        fun bad(reason: String) = ParseResult(null, reason)
        val tokens = text.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return bad("empty-command")
        val verb = Verb.byWire(tokens[0]) ?: return bad("verb-not-allowlisted:${tokens[0]}")
        val deviceId = tokens.last()
        if (deviceId !in knownDevices) return bad("unknown-device")
        val mid = tokens.subList(1, tokens.size - 1)
        fun named(kind: String, target: String?): ParseResult =
            if (target != null && !NAME.matches(target)) bad("bad-target") else ParseResult(Command(verb, kind, target, deviceId), null)
        return when (verb) {
            Verb.SAFE_CLEAN ->
                if (mid == listOf("server")) named("server", null) else bad("free-form-refused")
            Verb.STATUS -> when {
                mid.isEmpty() -> named("server", null)
                mid == listOf("server") -> named("server", null)
                mid.size == 2 && mid[0] in setOf("service", "module") -> named(mid[0], mid[1])
                else -> bad("free-form-refused")
            }
            else -> when {
                mid == listOf("server") -> named("server", null)
                mid.size == 2 && mid[0] in setOf("service", "module") -> named(mid[0], mid[1])
                else -> bad("free-form-refused")
            }
        }
    }
}
