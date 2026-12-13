package dev.phoneserver

/**
 * Rules for the Supervisor's restart policy. A daemon that keeps exiting right away (a crash
 * loop, for example llama.cpp loading a GPU driver it cannot use) must not restart forever: after
 * a few quick exits the Supervisor gives up and leaves it stopped with a clear reason, instead of
 * spinning the phone. Pure and Android-free so it is unit-tested.
 */
object SupervisorCore {
    /** An exit sooner than this counts as a crash, not a normal stop. */
    const val FAST_CRASH_MS = 10_000L

    /** How many quick exits in a row before the Supervisor stops restarting the daemon. */
    const val MAX_FAST_CRASHES = 6

    /**
     * After giving up the Supervisor does not stay dead forever: it waits this long and tries
     * again, so a cause fixed in the meantime (a quarantined database, a freed port, a new
     * version) recovers without anyone restarting the service by hand. The wait is long enough
     * that a real crash loop still cannot spin the phone.
     */
    const val GIVEUP_RETRY_MS = 5 * 60_000L

    /** The next streak: a run that lasted [ranMs] resets it, a quick exit grows it. */
    fun nextStreak(streak: Int, ranMs: Long) = if (ranMs < FAST_CRASH_MS) streak + 1 else 0

    /** True when the daemon has crashed too many times in a row and should pause restarting. */
    fun gaveUp(streak: Int) = streak >= MAX_FAST_CRASHES

    /** True while a gave-up daemon is inside its [GIVEUP_RETRY_MS] cooldown. */
    fun inGiveupCooldown(waitedMs: Long) = waitedMs < GIVEUP_RETRY_MS
}
