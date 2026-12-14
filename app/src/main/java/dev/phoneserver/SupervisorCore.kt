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

    /** The next streak: a run that lasted [ranMs] resets it, a quick exit grows it. */
    fun nextStreak(streak: Int, ranMs: Long) = if (ranMs < FAST_CRASH_MS) streak + 1 else 0

    /** True when the daemon has crashed too many times in a row and should be left stopped. */
    fun gaveUp(streak: Int) = streak >= MAX_FAST_CRASHES
}
