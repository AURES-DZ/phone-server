package dev.phoneserver

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CallLogCoreTest {
    private fun entry(id: Long, time: Long, number: String = "+213555123456", type: Int = 1, name: String = "Ali", restricted: Boolean = false) =
        CallLogCore.Entry(id, number, name, type, time, 12, restricted)

    @Test fun limitsAndWindowAreClamped() {
        assertEquals(1, CallLogCore.clampLimit(0))
        assertEquals(50, CallLogCore.clampLimit(500))
        assertEquals(50, CallLogCore.clampLimit(null))
        assertEquals(0, CallLogCore.clampOffset(-3))
        assertEquals(90, CallLogCore.clampWindowDays(999))
        assertEquals(1, CallLogCore.clampWindowDays(0))
        val now = 1_000_000_000_000L
        assertEquals(now - 90L * CallLogCore.DAY_MS, CallLogCore.windowStart(now, 90))
    }

    @Test fun typeNamesAndParsing() {
        assertEquals("missed", CallLogCore.typeName(3))
        assertEquals("other", CallLogCore.typeName(99))
        assertEquals(3, CallLogCore.parseType("missed"))
        assertEquals(3, CallLogCore.parseType("3"))
        assertNull(CallLogCore.parseType("all"))
        assertNull(CallLogCore.parseType(""))
        assertNull(CallLogCore.parseType("bogus"))
    }

    @Test fun maskingNeverLeaksFullNumbersAndRestrictedHasNoDigits() {
        assertEquals("•••", CallLogCore.maskNumber("1234"))
        assertEquals("•••", CallLogCore.maskNumber("12345", restricted = true))
        assertEquals("•••", CallLogCore.maskNumber("+213555123456", restricted = true))
        val masked = CallLogCore.maskNumber("+213555123456")
        assertEquals("+213 ••• •• 56", masked)
        assertFalse(masked.contains("555123"))
        assertEquals("••• •• 56", CallLogCore.maskNumber("0555123456"))
        assertEquals("•••", CallLogCore.maskNumber(""))
    }

    @Test fun keysetPagingIsStableAndNewestFirst() {
        val entries = (1L..6L).map { entry(it, 10_000L + it * 1_000L) }
        val first = CallLogCore.query(entries, type = null, fromMs = 0, toMs = 100_000, limit = 2)
        assertEquals(listOf(6L, 5L), first.entries.map { it.id })
        assertTrue(first.hasMore)
        assertNotNull(first.nextCursor)
        val second = CallLogCore.query(entries, type = null, fromMs = 0, toMs = 100_000, limit = 2, cursor = first.nextCursor)
        assertEquals(listOf(4L, 3L), second.entries.map { it.id })
        val third = CallLogCore.query(entries, type = null, fromMs = 0, toMs = 100_000, limit = 2, cursor = second.nextCursor)
        assertEquals(listOf(2L, 1L), third.entries.map { it.id })
        assertFalse(third.hasMore)
        assertNull(third.nextCursor)
    }

    @Test fun windowAndTypeFiltersApply() {
        val entries = listOf(
            entry(1, 1_000L, type = 1),
            entry(2, 50_000L, type = 3),
            entry(3, 50_000L, type = 2),
        )
        val missed = CallLogCore.query(entries, type = 3, fromMs = 0, toMs = 100_000, limit = 50)
        assertEquals(listOf(2L), missed.entries.map { it.id })
        assertEquals("missed", missed.type)
        val windowed = CallLogCore.query(entries, type = null, fromMs = 40_000L, toMs = 100_000, limit = 50)
        assertEquals(listOf(3L, 2L), windowed.entries.map { it.id })
    }

    @Test fun cursorParsingRejectsGarbage() {
        assertEquals(10L to 4L, CallLogCore.parseCursor("10:4"))
        assertNull(CallLogCore.parseCursor("nope"))
        assertNull(CallLogCore.parseCursor("1:2:3"))
        assertNull(CallLogCore.parseCursor(""))
    }

    @Test fun projectionMasksByDefaultAndRevealKeepsRestrictedHidden() {
        val e = entry(1, 50_000L)
        val masked = CallLogCore.project(e, reveal = false)
        assertEquals("+213 ••• •• 56", masked.getString("number"))
        assertEquals("", masked.getString("name"))
        assertTrue(masked.getBoolean("masked"))
        assertEquals("incoming", masked.getString("type"))
        val revealed = CallLogCore.project(e, reveal = true)
        assertEquals("+213555123456", revealed.getString("number"))
        assertEquals("Ali", revealed.getString("name"))
        assertFalse(revealed.getBoolean("masked"))
        val restricted = CallLogCore.project(entry(2, 50_000L, restricted = true), reveal = true)
        assertEquals("•••", restricted.getString("number"))
        assertTrue(restricted.getBoolean("masked"))
    }

    @Test fun auditCarriesNoNumbersOrNames() {
        val a = CallLogCore.audit(90, 3, 12, reveal = true)
        assertEquals(90, a.getInt("windowDays"))
        assertEquals("missed", a.getString("type"))
        assertEquals(12, a.getInt("count"))
        assertTrue(a.getBoolean("reveal"))
        assertFalse(a.toString().contains("+213"))
        assertFalse(a.toString().contains("Ali"))
    }
}
