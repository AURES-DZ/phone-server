package dev.phoneserver

/**
 * Burn-in protection for the Overview, kept free of Android so it can be tested: when to switch
 * to the dim standby view, and where its text sits each minute.
 *
 * OLED pixels age with use, so a server phone that shows the same bright layout for weeks gets
 * a ghost image. The standby view is mostly black, its text dim and small, and it moves to a
 * new spot every minute so no pixel stays lit for long.
 */
object BurnIn {
    const val DEFAULT_MINUTES = 2
    const val MOVE_EVERY_MS = 60_000L

    /** Choices offered in Settings, in minutes. */
    val MINUTES = listOf(1, 2, 5, 10)

    /** How the standby clock protects the screen. */
    enum class Mode { MOVE, DIM, MOVE_DIM }

    /** Interval choices in minutes and intensity 1..10; the saved value is clamped to these ranges. */
    val INTERVALS = listOf(1, 2, 5, 10)
    val INTENSITIES = (1..10).toList()
    const val DEFAULT_INTERVAL = 1
    const val DEFAULT_INTENSITY = 5

    /** The saved mode, defaulting to moving and dimming; unknown values never disable protection. */
    fun mode(raw: String?): Mode = when (raw?.trim()?.lowercase()) {
        "move" -> Mode.MOVE
        "dim" -> Mode.DIM
        else -> Mode.MOVE_DIM
    }

    fun moves(mode: Mode): Boolean = mode != Mode.DIM
    fun dims(mode: Mode): Boolean = mode != Mode.MOVE

    fun interval(raw: Int): Int = raw.coerceIn(INTERVALS.first(), INTERVALS.last())
    fun intensity(raw: Int): Int = raw.coerceIn(INTENSITIES.first(), INTENSITIES.last())

    /** Whether the untouched screen should be in standby now. */
    fun shouldStandby(enabled: Boolean, lastTouchMs: Long, nowMs: Long, minutes: Int): Boolean =
        enabled && nowMs - lastTouchMs >= minutes.coerceAtLeast(1) * 60_000L

    /** Milliseconds until standby starts (0 if it's due); for scheduling the check. */
    fun msUntilStandby(lastTouchMs: Long, nowMs: Long, minutes: Int): Long =
        (lastTouchMs + minutes.coerceAtLeast(1) * 60_000L - nowMs).coerceAtLeast(0)

    /** Which drift step [nowMs] falls in for [intervalMinutes]; the position changes when this does. */
    fun step(sinceMs: Long, nowMs: Long, intervalMinutes: Int = DEFAULT_INTERVAL): Long =
        ((nowMs - sinceMs).coerceAtLeast(0)) / (interval(intervalMinutes) * MOVE_EVERY_MS)

    /** Margin in dp the clock walks inside; more intensity means a wider walk. */
    fun amplitudeDp(raw: Int): Int = 8 + intensity(raw) * 2

    /** Screen brightness in standby: move-only stays readable, dimming gets darker with intensity. */
    fun brightness(mode: Mode, raw: Int): Float {
        val i = intensity(raw)
        return if (!dims(mode)) 0.35f else (0.25f - 0.02f * i).coerceIn(0.05f, 0.25f)
    }

    /**
     * Top-left corner for content of [contentW]×[contentH] inside [areaW]×[areaH] at drift
     * [step]: a pseudo-random spot that always fits (0 when it can't), never the same as the
     * step before, and well spread so the same pixels aren't reused minute after minute.
     */
    fun position(step: Long, areaW: Int, areaH: Int, contentW: Int, contentH: Int): Pair<Int, Int> {
        val freeX = (areaW - contentW).coerceAtLeast(0)
        val freeY = (areaH - contentH).coerceAtLeast(0)
        // A 4×5 grid of cells, visited in a scrambled order: consecutive steps land in different cells.
        val cells = 20
        val cell = ((step * 7 + 3) % cells).toInt() // 7 is coprime with 20: every cell, once per cycle
        val col = cell % 4
        val row = cell / 4
        // A small jitter inside the cell, so each cycle differs from the last.
        val cycle = step / cells
        val jx = hash(cycle * 31 + cell) % 1000 / 1000f
        val jy = hash(cycle * 17 + cell + 7) % 1000 / 1000f
        val x = ((col + jx) / 4f * freeX).toInt().coerceIn(0, freeX)
        val y = ((row + jy) / 5f * freeY).toInt().coerceIn(0, freeY)
        return x to y
    }

    private fun hash(v: Long): Int {
        var h = v * -0x61c8864680b583ebL
        h = h xor (h ushr 29)
        return (h and 0x7FFFFFFF).toInt()
    }
}

