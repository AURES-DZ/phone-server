package dev.phoneserver

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BurnInTest {
    private val minute = 60_000L

    @Test
    fun standbyStartsAfterTheIdleTime() {
        assertFalse(BurnIn.shouldStandby(true, 0, 2 * minute - 1, 2))
        assertTrue(BurnIn.shouldStandby(true, 0, 2 * minute, 2))
        assertTrue(BurnIn.shouldStandby(true, 0, 30 * minute, 2))
    }

    @Test
    fun standbyNeverStartsWhenTurnedOff() {
        assertFalse(BurnIn.shouldStandby(false, 0, 99 * minute, 2))
    }

    @Test
    fun aTouchRestartsTheCountdown() {
        assertFalse(BurnIn.shouldStandby(true, 5 * minute, 6 * minute, 2))
        assertEquals(minute, BurnIn.msUntilStandby(5 * minute, 6 * minute, 2))
        assertEquals(0, BurnIn.msUntilStandby(0, 10 * minute, 2))
    }

    @Test
    fun zeroMinutesIsTreatedAsOne() {
        assertFalse(BurnIn.shouldStandby(true, 0, minute - 1, 0))
        assertTrue(BurnIn.shouldStandby(true, 0, minute, 0))
    }

    @Test
    fun stepsAdvanceOncePerMinute() {
        assertEquals(0, BurnIn.step(1000, 1000 + minute - 1))
        assertEquals(1, BurnIn.step(1000, 1000 + minute))
        assertEquals(0, BurnIn.step(5000, 1000)) // clock went back
    }

    @Test
    fun positionsAlwaysFitTheArea() {
        for (step in 0L until 500L) {
            val (x, y) = BurnIn.position(step, 1080, 2340, 600, 200)
            assertTrue(x in 0..480)
            assertTrue(y in 0..2140)
        }
    }

    @Test
    fun consecutivePositionsDiffer() {
        for (step in 0L until 200L) {
            assertNotEquals(BurnIn.position(step, 1080, 2340, 600, 200), BurnIn.position(step + 1, 1080, 2340, 600, 200))
        }
    }

    @Test
    fun positionsSpreadAcrossTheScreen() {
        val spots = (0L until 20L).map { BurnIn.position(it, 1080, 2340, 600, 200) }
        assertTrue(spots.minOf { it.second } < 2140 / 5)
        assertTrue(spots.maxOf { it.second } >= 2140 * 4 / 5)
        assertTrue(spots.minOf { it.first } < 480 / 4)
        assertTrue(spots.maxOf { it.first } >= 480 * 3 / 4)
    }

    @Test
    fun contentLargerThanTheAreaSitsAtTheCorner() {
        assertEquals(0 to 0, BurnIn.position(7, 300, 300, 600, 600))
    }

    @Test
    fun modesSayWhatTheyActuallyDo() {
        assertEquals(BurnIn.Mode.MOVE_DIM, BurnIn.mode(null))
        assertEquals(BurnIn.Mode.MOVE_DIM, BurnIn.mode("nonsense"))
        assertEquals(BurnIn.Mode.MOVE, BurnIn.mode(" MOVE "))
        assertEquals(BurnIn.Mode.DIM, BurnIn.mode("dim"))
        assertTrue(BurnIn.moves(BurnIn.Mode.MOVE))
        assertFalse(BurnIn.moves(BurnIn.Mode.DIM))
        assertFalse(BurnIn.dims(BurnIn.Mode.MOVE))
        assertTrue(BurnIn.dims(BurnIn.Mode.DIM))
        assertTrue(BurnIn.moves(BurnIn.Mode.MOVE_DIM))
        assertTrue(BurnIn.dims(BurnIn.Mode.MOVE_DIM))
    }

    @Test
    fun intervalAndIntensityAreClamped() {
        assertEquals(1, BurnIn.interval(0))
        assertEquals(1, BurnIn.interval(-5))
        assertEquals(10, BurnIn.interval(99))
        assertEquals(5, BurnIn.interval(5))
        assertEquals(1, BurnIn.intensity(0))
        assertEquals(10, BurnIn.intensity(42))
        assertEquals(10, BurnIn.amplitudeDp(1))
        assertEquals(28, BurnIn.amplitudeDp(10))
    }

    @Test
    fun theIntervalChangesHowOftenTheClockMoves() {
        assertEquals(0, BurnIn.step(1000, 1000 + minute - 1, 5))
        assertEquals(1, BurnIn.step(1000, 1000 + 5 * minute, 5))
        assertEquals(2, BurnIn.step(1000, 1000 + 10 * minute, 5))
        assertEquals("the default stays one minute", BurnIn.step(1000, 1000 + minute), BurnIn.step(1000, 1000 + minute, 1))
    }

    @Test
    fun dimmingIsDarkerWithMoreIntensityAndAbsentInMoveOnly() {
        assertEquals(0.35, BurnIn.brightness(BurnIn.Mode.MOVE, 10).toDouble(), 0.0001)
        assertTrue(BurnIn.brightness(BurnIn.Mode.DIM, 10) < BurnIn.brightness(BurnIn.Mode.DIM, 1))
        assertTrue(BurnIn.brightness(BurnIn.Mode.MOVE_DIM, 10) >= 0.05f)
        assertEquals(BurnIn.brightness(BurnIn.Mode.DIM, 5).toDouble(), BurnIn.brightness(BurnIn.Mode.MOVE_DIM, 5).toDouble(), 0.0001)
    }
}

