package dev.phoneserver

import org.junit.Assert.*
import org.junit.Test
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime

class TimedStopCoreTest {
    private val utc = ZoneOffset.UTC
    private fun at(y: Int, mo: Int, d: Int, h: Int, mi: Int = 0): Long =
        ZonedDateTime.of(y, mo, d, h, mi, 0, 0, utc).toInstant().toEpochMilli()

    @Test fun parseAndFormatTime() {
        assertEquals(23, TimedStopCore.parseTime("23:00")!!.hour)
        assertEquals(5, TimedStopCore.parseTime("05:07")!!.minute)
        assertEquals(0, TimedStopCore.parseTime("0:00")!!.hour)
        assertNull(TimedStopCore.parseTime("24:00"))
        assertNull(TimedStopCore.parseTime("23:60"))
        assertNull(TimedStopCore.parseTime("nope"))
        assertNull(TimedStopCore.parseTime(""))
        assertEquals("05:07", TimedStopCore.formatTime(TimedStopCore.parseTime("5:07")!!))
    }

    @Test fun buildValidatesEveryModeAndBounds() {
        val now = at(2026, 12, 25, 22)
        val once = TimedStopCore.build("once", "", at(2026, 12, 26, 1), 0, 30, now, utc)
        assertEquals(at(2026, 12, 26, 1), once.stopAtMs)
        assertEquals(30, once.resumeMinutes)
        assertThrows(IllegalArgumentException::class.java) { TimedStopCore.build("once", "", now, 0, 0, now, utc) }
        val daily = TimedStopCore.build("daily", "23:00", 0, 0, 0, now, utc)
        assertEquals(at(2026, 12, 25, 23), daily.stopAtMs)
        assertEquals("23:00", daily.time)
        // After today's time, the daily plan rolls to tomorrow.
        val late = TimedStopCore.build("daily", "21:00", 0, 0, 0, now, utc)
        assertEquals(at(2026, 12, 26, 21), late.stopAtMs)
        assertThrows(IllegalArgumentException::class.java) { TimedStopCore.build("daily", "25:00", 0, 0, 0, now, utc) }
        val countdown = TimedStopCore.build("countdown", "", 0, 45, 0, now, utc)
        assertEquals(now + 45 * TimedStopCore.MINUTE_MS, countdown.stopAtMs)
        assertThrows(IllegalArgumentException::class.java) { TimedStopCore.build("countdown", "", 0, 0, 0, now, utc) }
        assertThrows(IllegalArgumentException::class.java) { TimedStopCore.build("countdown", "", 0, 1441, 0, now, utc) }
        assertThrows(IllegalArgumentException::class.java) { TimedStopCore.build("hourly", "", 0, 1, 0, now, utc) }
        assertThrows(IllegalArgumentException::class.java) { TimedStopCore.build("countdown", "", 0, 1, -1, now, utc) }
        assertThrows(IllegalArgumentException::class.java) { TimedStopCore.build("countdown", "", 0, 1, 1441, now, utc) }
    }

    @Test fun nextAfterOnlyRepeatsDailyPlans() {
        val now = at(2026, 12, 25, 23, 5)
        val daily = TimedStopPlan("daily", at(2026, 12, 25, 23), "23:00", 0)
        assertEquals(at(2026, 12, 26, 23), TimedStopCore.nextAfter(daily, now, utc))
        assertNull(TimedStopCore.nextAfter(TimedStopPlan("once", at(2026, 12, 25, 23), "", 0), now, utc))
        assertNull(TimedStopCore.nextAfter(TimedStopPlan("countdown", at(2026, 12, 25, 23), "", 0), now, utc))
        assertNull(TimedStopCore.nextAfter(TimedStopPlan("daily", 0, "bad", 0), now, utc))
    }

    @Test fun decideFiresAtMostGraceAndHonorsTimeZone() {
        val stop = at(2026, 12, 25, 23)
        val once = TimedStopPlan("once", stop, "", 0)
        val early = TimedStopCore.decide(once, stop - 1, utc)
        assertFalse(early.fire); assertFalse(early.missed); assertEquals(stop, early.nextAtMs)
        val exact = TimedStopCore.decide(once, stop, utc)
        assertTrue(exact.fire); assertFalse(exact.missed); assertNull(exact.nextAtMs)
        val late = TimedStopCore.decide(once, stop + TimedStopCore.MISSED_GRACE_MS, utc)
        assertTrue("exactly at the grace boundary still fires", late.fire)
        val missed = TimedStopCore.decide(once, stop + TimedStopCore.MISSED_GRACE_MS + 1, utc)
        assertFalse(missed.fire); assertTrue(missed.missed); assertNull(missed.nextAtMs)
        // A daily plan missed by hours rolls to the next local day instead of firing late.
        val daily = TimedStopPlan("daily", stop, "23:00", 0)
        val rolled = TimedStopCore.decide(daily, stop + TimedStopCore.MISSED_GRACE_MS + 1, utc)
        assertTrue(rolled.missed); assertFalse(rolled.fire); assertEquals(at(2026, 12, 26, 23), rolled.nextAtMs)
        // Same instant in UTC+2 is 01:00 next day; the plan uses the caller's zone.
        val plus2 = ZoneId.of("+02:00")
        val built = TimedStopCore.build("daily", "23:00", 0, 0, 0, stop, plus2)
        assertEquals(at(2026, 12, 26, 21), built.stopAtMs)
    }

    @Test fun resumeAtHonorsDelayAndZeroMeansStayStopped() {
        val plan = TimedStopPlan("once", at(2026, 12, 25, 23), "", 15)
        assertEquals(at(2026, 12, 25, 23) + 15 * TimedStopCore.MINUTE_MS, TimedStopCore.resumeAt(plan, at(2026, 12, 25, 23)))
        assertNull(TimedStopCore.resumeAt(TimedStopPlan("once", 0, "", 0), at(2026, 12, 25, 23)))
    }

    @Test fun firePathIsAuditBeforeStopWithFakeClock() {
        val stop = at(2026, 12, 25, 23)
        val plan = TimedStopPlan("once", stop, "", 10)
        val order = ArrayList<String>()
        // Fake clock: explicit nowMs, not wall time.
        val ran = TimedStopCore.runDue(plan, stop, utc, audit = { order += "audit" }, stop = { order += "stop" })
        assertTrue(ran.fired); assertFalse(ran.missed)
        assertEquals(listOf("audit", "stop"), order)
        assertNull(ran.nextStopAtMs)
        assertEquals(stop + 10 * TimedStopCore.MINUTE_MS, ran.resumeAtMs)

        // Not due yet: neither callback runs, next stop stays.
        val earlyOrder = ArrayList<String>()
        val early = TimedStopCore.runDue(plan, stop - 1000, utc, audit = { earlyOrder += "audit" }, stop = { earlyOrder += "stop" })
        assertFalse(early.fired); assertTrue(earlyOrder.isEmpty()); assertEquals(stop, early.nextStopAtMs)
        assertNull(early.resumeAtMs)

        // Missed one-shot: skipped with no callbacks and no next stop.
        val missedOrder = ArrayList<String>()
        val missed = TimedStopCore.runDue(plan, stop + TimedStopCore.MISSED_GRACE_MS + 1, utc,
            audit = { missedOrder += "audit" }, stop = { missedOrder += "stop" })
        assertFalse(missed.fired); assertTrue(missed.missed); assertTrue(missedOrder.isEmpty())
        assertNull(missed.nextStopAtMs); assertNull(missed.resumeAtMs)

        // Daily fire rolls forward to tomorrow and stays enabled.
        val daily = TimedStopPlan("daily", stop, "23:00", 0)
        val dailyOrder = ArrayList<String>()
        val rolled = TimedStopCore.runDue(daily, stop, utc, audit = { dailyOrder += "audit" }, stop = { dailyOrder += "stop" })
        assertTrue(rolled.fired); assertEquals(listOf("audit", "stop"), dailyOrder)
        assertEquals(at(2026, 12, 26, 23), rolled.nextStopAtMs)
        assertNull(rolled.resumeAtMs)
    }
}
