package dev.phoneserver

/**
 * Pure aggregation rules for the in-app Diagnostics page (`GET /api/diagnostics`).
 * No Android imports so the tone rules are JUnit-tested; the dashboard composes the
 * localized text from the raw fields the endpoint returns, never from baked prose.
 */
object DiagnosticsCore {
    const val OK = "ok"
    const val WARN = "warn"
    const val BAD = "bad"

    /** Worst tone wins; unknown/empty tones count as [OK]. */
    fun worst(tones: List<String>): String = when {
        tones.any { it == BAD } -> BAD
        tones.any { it == WARN } -> WARN
        else -> OK
    }

    /** Services: healthy only when at least one daemon is known and all are running. */
    fun servicesTone(states: List<String>): String = when {
        states.isEmpty() -> WARN
        states.all { it == "running" } -> OK
        else -> WARN
    }

    /** Tailscale: Running with no health warnings is healthy; stopped/other is a warning. */
    fun networkTone(backendState: String, warningCount: Int): String =
        if (backendState == "Running" && warningCount == 0) OK else WARN

    /** Storage: <5% free is bad, <10% is a warning, otherwise ok; unknown totals warn. */
    fun storageTone(freeMb: Long, totalMb: Long): String {
        if (totalMb <= 0) return WARN
        val ratio = freeMb.toDouble() / totalMb.toDouble()
        return when {
            ratio < 0.05 -> BAD
            ratio < 0.10 -> WARN
            else -> OK
        }
    }

    /** Updates: a failed check or a pending/forced install is a warning, otherwise ok. */
    fun updatesTone(available: Boolean, cleanInstallRequired: Boolean, checkError: String): String =
        if (available || cleanInstallRequired || checkError.isNotBlank()) WARN else OK

    /** Permissions: complete only when every step is done (the tour may still have skips). */
    fun permissionsTone(complete: Boolean): String = if (complete) OK else WARN
}
