package dev.phoneserver

/**
 * When the server may keep the CPU and Wi-Fi awake. Pure so the rule can be unit-tested without
 * Android. Separate from [PowerCore], which describes the system performance profiles.
 *
 * A phone that is charging is a server and may hold the locks. A running install, update, deploy,
 * restore or backup also needs them, because Android can otherwise suspend the process in the
 * middle of the work. The explicit **Ultimate** profile is the third exception: it promises that
 * everything stays awake, so it holds the locks even on battery.
 *
 * Everywhere else the locks are released on battery when idle: the foreground service still
 * accepts requests, and the network stack wakes the process for an incoming packet. The screen
 * being on is deliberately not a reason to hold a lock — the display already keeps the CPU awake.
 */
object ServerPowerCore {
    fun holdServerLocks(
        charging: Boolean,
        jobRunning: Boolean,
        backupRunning: Boolean = false,
        ultimateProfile: Boolean = false,
    ): Boolean = charging || jobRunning || backupRunning || ultimateProfile

    /** A short, stable explanation for `power_status` and the battery review. */
    fun reason(
        charging: Boolean,
        jobRunning: Boolean,
        interactive: Boolean,
        backupRunning: Boolean = false,
        ultimateProfile: Boolean = false,
    ): String = when {
        charging && (jobRunning || backupRunning) -> "charging and a job is running"
        charging -> "charging"
        jobRunning || backupRunning -> "a job is running"
        ultimateProfile -> "the Ultimate profile keeps everything awake"
        interactive -> "screen on, on battery"
        else -> "on battery, idle"
    }
}
