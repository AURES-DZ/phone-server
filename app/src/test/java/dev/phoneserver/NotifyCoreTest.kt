package dev.phoneserver

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NotifyCoreTest {
    private val settings = NotifyCore.Settings()

    @Test fun diskAndModuleEventsAreKnownAndOnByDefault() {
        assertEquals(NotifyCore.Severity.WARNING, NotifyCore.event("disk.low")?.severity)
        assertEquals(NotifyCore.Severity.WARNING, NotifyCore.event("module.down")?.severity)
        assertTrue("disk.low" in NotifyCore.DEFAULT_EVENTS)
        assertTrue("module.down" in NotifyCore.DEFAULT_EVENTS)
    }

    @Test fun everyEventGoesToEveryChannelUnlessRouted() {
        assertEquals(NotifyCore.CHANNELS.toSet(), NotifyCore.channelsFor(settings, "job.failed"))
        val routed = settings.copy(routes = mapOf("job.done" to setOf("telegram")))
        assertEquals(setOf("telegram"), NotifyCore.channelsFor(routed, "job.done"))
        // A different event is unaffected.
        assertEquals(NotifyCore.CHANNELS.toSet(), NotifyCore.channelsFor(routed, "job.failed"))
    }

    @Test fun webhookTargetOnlyAcceptsHttpUrls() {
        assertEquals("https://example.com/hook", NotifyCore.webhookTarget("  https://example.com/hook  "))
        assertEquals("http://192.168.1.10:9000/x", NotifyCore.webhookTarget("http://192.168.1.10:9000/x"))
        assertNull(NotifyCore.webhookTarget("ftp://example.com"))
        assertNull(NotifyCore.webhookTarget("example.com/hook"))
        assertNull(NotifyCore.webhookTarget(""))
        assertNull(NotifyCore.webhookTarget(null))
    }

    @Test fun digestIsDueOnceADayAfterItsTime() {
        assertTrue(NotifyCore.digestDue(9 * 60, 8 * 60, 0, 1))
        assertFalse(NotifyCore.digestDue(7 * 60, 8 * 60, 0, 1))   // before its time
        assertFalse(NotifyCore.digestDue(9 * 60, 8 * 60, 1, 1))   // already sent today
        assertFalse(NotifyCore.digestDue(9 * 60, -1, 0, 1))       // disabled
    }

    @Test fun settingsFromDropsUnknownEventsAndEmptyRoutes() {
        val s = NotifyCore.settingsFrom(
            enabled = true, eventsCsv = "job.failed", minSeverity = "info", quiet = false,
            quietStart = "22:00", quietEnd = "07:00", cooldown = 30,
            routes = mapOf(
                "job.failed" to setOf("ntfy", "email"),   // unknown channel dropped
                "bogus.event" to setOf("ntfy"),           // unknown event dropped
                "job.done" to setOf("ntfy", "telegram"),  // both = not a route, dropped
            ),
        )
        assertEquals(setOf("ntfy"), s.routes["job.failed"])
        assertFalse("bogus.event" in s.routes)
        assertFalse("job.done" in s.routes)
    }

    @Test fun quietWindowWrapsMidnight() {
        assertTrue(NotifyCore.inQuietHours(23 * 60, 22 * 60, 7 * 60))
        assertTrue(NotifyCore.inQuietHours(2 * 60, 22 * 60, 7 * 60))
        assertFalse(NotifyCore.inQuietHours(7 * 60, 22 * 60, 7 * 60))
        assertFalse(NotifyCore.inQuietHours(12 * 60, 22 * 60, 7 * 60))
        assertTrue(NotifyCore.inQuietHours(13 * 60, 12 * 60, 14 * 60))
        assertFalse(NotifyCore.inQuietHours(14 * 60, 12 * 60, 14 * 60))
    }

    @Test fun aWindowThatStartsAndEndsTogetherIsOff() {
        assertFalse(NotifyCore.inQuietHours(12 * 60, 9 * 60, 9 * 60))
    }

    @Test fun clockParsingRejectsImpossibleTimes() {
        assertEquals(22 * 60, NotifyCore.parseClock("22:00", 0))
        assertEquals(7 * 60 + 5, NotifyCore.parseClock("7:05", 0))
        assertEquals(99, NotifyCore.parseClock("24:00", 99))
        assertEquals(99, NotifyCore.parseClock("7:60", 99))
        assertEquals(99, NotifyCore.parseClock("", 99))
        assertEquals("22:00", NotifyCore.formatClock(22 * 60))
        assertEquals("07:05", NotifyCore.formatClock(7 * 60 + 5))
    }

    @Test fun disabledSettingsSilenceEverything() {
        val d = NotifyCore.shouldSend(settings.copy(enabled = false), "job.failed", 12 * 60, 0, 1_000)
        assertFalse(d.send)
        assertEquals("disabled", d.reason)
    }

    @Test fun eventsCanBeTurnedOffOneByOne() {
        val d = NotifyCore.shouldSend(settings.copy(events = setOf("job.failed")), "updates.available", 12 * 60, 0, 1_000)
        assertFalse(d.send)
        assertEquals("event-off", d.reason)
    }

    @Test fun minimumSeverityFiltersInfo() {
        val s = settings.copy(minSeverity = NotifyCore.Severity.WARNING)
        assertEquals("ok", NotifyCore.shouldSend(s, "job.failed", 12 * 60, 0, 1_000).reason)
        assertEquals("severity", NotifyCore.shouldSend(s, "server.started", 12 * 60, 0, 1_000).reason)
    }

    @Test fun quietHoursMuteWarningsButNeverCritical() {
        val quiet = settings.copy(quiet = true, quietStart = 22 * 60, quietEnd = 7 * 60)
        assertEquals("quiet", NotifyCore.shouldSend(quiet, "battery.low", 23 * 60, 0, 1_000).reason)
        assertEquals("ok", NotifyCore.shouldSend(quiet, "job.failed", 23 * 60, 0, 1_000).reason)
    }

    @Test fun cooldownMutesRepeatsButCriticalAlertsStillGo() {
        val now = 10_000_000L
        val recent = now - 5 * 60_000L
        assertEquals("cooldown", NotifyCore.shouldSend(settings, "updates.available", 12 * 60, recent, now).reason)
        assertEquals("ok", NotifyCore.shouldSend(settings, "job.failed", 12 * 60, recent, now).reason)
        val old = now - 31 * 60_000L
        assertEquals("ok", NotifyCore.shouldSend(settings, "updates.available", 12 * 60, old, now).reason)
    }

    @Test fun zeroCooldownDisablesTheMute() {
        val now = 10_000_000L
        val s = settings.copy(cooldownMinutes = 0)
        assertEquals("ok", NotifyCore.shouldSend(s, "updates.available", 12 * 60, now - 1_000, now).reason)
    }

    @Test fun headerTitleStaysPrintableAndNeverEmpty() {
        val title = NotifyCore.headerTitle("Échec de la sauvegarde\nligne 2")
        assertTrue(title.all { it.code in 32..126 })
        assertEquals("Phone Server", NotifyCore.headerTitle("\n\n"))
        assertTrue(NotifyCore.headerTitle("x".repeat(200)).length <= 80)
    }

    @Test fun tagsAreSafeForNtfy() {
        assertEquals("battery-low", NotifyCore.tag("Battery LOW"))
        assertEquals("phone-server", NotifyCore.tag("///"))
        assertTrue(NotifyCore.tag("a".repeat(200)).length <= 64)
    }

    @Test fun settingsFromKeepsDefaultsForBrokenValues() {
        val s = NotifyCore.settingsFrom(true, null, "nonsense", false, "99:99", "07:00", 9999)
        assertEquals(NotifyCore.DEFAULT_EVENTS, s.events)
        assertEquals(NotifyCore.Severity.INFO, s.minSeverity)
        assertEquals(22 * 60, s.quietStart)
        assertEquals(7 * 60, s.quietEnd)
        assertEquals(24 * 60, s.cooldownMinutes)
    }
}
