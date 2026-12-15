package dev.phoneserver

/**
 * Pure-Kotlin engine for the guided permissions tour shown on first run and after updates.
 * No Android imports: the UI layer reads [StepState] lists and calls [mark] as the user
 * grants, skips or fails each step. Unit-tested.
 *
 * Tour rules:
 * - Steps are walked in [ORDER]; a step can only become [Status.DONE] once every earlier
 *   step is DONE or SKIPPED ([mark] enforces this, so an out-of-order grant is rejected).
 * - [Status.SKIPPED] is terminal: a skipped step never flips to DONE later.
 * - [isComplete] requires at least NOTIFICATIONS to be DONE: a tour where everything was
 *   skipped is [isDismissed], not complete.
 * - [delta] powers the post-update "what's new" delta (tourVersion bumps).
 * - [autoGrantable] and [verificationPlan] derive follow-up actions from what is DONE.
 */
object PermissionsTourCore {

    /** One screen of the tour, in dependency order. */
    enum class Step {
        NOTIFICATIONS,
        BATTERY_OPTIMIZATION,
        OEM_AUTOSTART,
        ALL_FILES_ACCESS,
        SHIZUKU,
        LOCAL_ADB_PAIRING,
        AUTO_GRANT_SWEEP,
        ACCESSIBILITY,
        DEVICE_OWNER,
        TAILSCALE_DDNS,
    }

    enum class Status { PENDING, DONE, SKIPPED, BLOCKED }

    data class StepState(val step: Step, val status: Status, val detail: String = "")

    /** Result of a capability self-test from [verificationPlan]. */
    data class Verification(val step: String, val ok: Boolean, val detail: String)

    /** Dependency order of the tour. */
    val ORDER: List<Step> = listOf(
        Step.NOTIFICATIONS,
        Step.BATTERY_OPTIMIZATION,
        Step.OEM_AUTOSTART,
        Step.ALL_FILES_ACCESS,
        Step.SHIZUKU,
        Step.LOCAL_ADB_PAIRING,
        Step.AUTO_GRANT_SWEEP,
        Step.ACCESSIBILITY,
        Step.DEVICE_OWNER,
        Step.TAILSCALE_DDNS,
    )

    /** Verification ids used by [verificationPlan]. */
    const val VERIFY_FILE_WRITE = "file-write"        // write a test file in an accessible folder
    const val VERIFY_SHELL_EXEC = "shell-exec"        // shell exec at the highest available tier
    const val VERIFY_TAILNET_DASHBOARD = "tailnet-dashboard" // dashboard reachable over the tailnet
    const val VERIFY_CLUSTER_HELLO = "cluster-hello"  // cluster hello round-trip

    /** Fresh tour: every step PENDING, in [ORDER]. */
    fun initialState(): List<StepState> = ORDER.map { StepState(it, Status.PENDING) }

    fun statusOf(state: List<StepState>, step: Step): Status? =
        state.firstOrNull { it.step == step }?.status

    /** Steps currently DONE (input for [delta]). */
    fun doneSteps(state: List<StepState>): Set<Step> =
        state.filter { it.status == Status.DONE }.map { it.step }.toSet()

    /**
     * Apply a status change for [step] and return a NEW list (the input is never mutated).
     *
     * - DONE is only accepted when the step is reachable: every earlier step in [ORDER] is
     *   DONE or SKIPPED. An out-of-order DONE is rejected (list returned unchanged).
     * - SKIPPED is accepted any time, but a step that is SKIPPED stays SKIPPED forever:
     *   any later mark on it is a no-op.
     * - BLOCKED and PENDING are accepted any time on a non-skipped step.
     */
    fun mark(
        state: List<StepState>,
        step: Step,
        status: Status,
        detail: String = "",
    ): List<StepState> {
        val current = state.firstOrNull { it.step == step } ?: return state.toList()
        if (current.status == Status.SKIPPED) return state.toList() // skipped is terminal
        if (status == Status.DONE && !isReachable(state, step)) return state.toList()
        return state.map { if (it.step == step) StepState(step, status, detail) else it }
    }

    /** Every earlier step in [ORDER] is DONE or SKIPPED. */
    fun isReachable(state: List<StepState>, step: Step): Boolean {
        val idx = ORDER.indexOf(step)
        if (idx <= 0) return true
        return ORDER.subList(0, idx).all { earlier ->
            val s = statusOf(state, earlier)
            s == Status.DONE || s == Status.SKIPPED
        }
    }

    /**
     * The tour is complete when every step is DONE or SKIPPED and at least NOTIFICATIONS
     * is DONE. A tour where everything was skipped is [isDismissed], not complete.
     */
    fun isComplete(state: List<StepState>): Boolean =
        state.isNotEmpty() &&
            state.all { it.status == Status.DONE || it.status == Status.SKIPPED } &&
            statusOf(state, Step.NOTIFICATIONS) == Status.DONE

    /** The user skipped every step: the tour was dismissed, never completed. */
    fun isDismissed(state: List<StepState>): Boolean =
        state.isNotEmpty() && state.all { it.status == Status.SKIPPED }

    /**
     * Steps newly DONE since the previous tour run, in [ORDER] — the post-update delta
     * shown when the tour version bumps.
     */
    fun delta(previousDone: Set<Step>, currentDone: Set<Step>): List<Step> =
        ORDER.filter { it in currentDone && it !in previousDone }

    /** First PENDING step in [ORDER], or null when nothing is pending. */
    fun nextPending(state: List<StepState>): Step? =
        ORDER.firstOrNull { statusOf(state, it) == Status.PENDING }

    /**
     * pm-grant targets the [Step.AUTO_GRANT_SWEEP] step can grant once a privileged shell
     * tier exists: SHIZUKU or LOCAL_ADB_PAIRING DONE. Empty until then.
     */
    fun autoGrantable(state: List<StepState>): List<String> {
        val hasShell = statusOf(state, Step.SHIZUKU) == Status.DONE ||
            statusOf(state, Step.LOCAL_ADB_PAIRING) == Status.DONE
        return if (hasShell) listOf("android.permission.WRITE_SECURE_SETTINGS") else emptyList()
    }

    /**
     * Capability self-tests to run at tour end, but only those whose prerequisites are
     * DONE:
     * - ALL_FILES_ACCESS DONE -> [VERIFY_FILE_WRITE]
     * - SHIZUKU or LOCAL_ADB_PAIRING DONE -> [VERIFY_SHELL_EXEC]
     * - TAILSCALE_DDNS DONE -> [VERIFY_TAILNET_DASHBOARD] and [VERIFY_CLUSTER_HELLO]
     *
     * Callers pair each returned id with a [Verification] result.
     */
    fun verificationPlan(state: List<StepState>): List<String> {
        val plan = mutableListOf<String>()
        if (statusOf(state, Step.ALL_FILES_ACCESS) == Status.DONE) plan += VERIFY_FILE_WRITE
        if (statusOf(state, Step.SHIZUKU) == Status.DONE ||
            statusOf(state, Step.LOCAL_ADB_PAIRING) == Status.DONE
        ) plan += VERIFY_SHELL_EXEC
        if (statusOf(state, Step.TAILSCALE_DDNS) == Status.DONE) {
            plan += VERIFY_TAILNET_DASHBOARD
            plan += VERIFY_CLUSTER_HELLO
        }
        return plan
    }
}
