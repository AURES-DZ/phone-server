package dev.phoneserver

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The pure seams of the Notify/UpdateNotifications wiring itself (the Context/prefs reads in
 * [Notify.decideFor] need Android and stay covered by NotifyPolicyCoreTest's decision matrix):
 * the interim `policies_json` parsing, the severity mapping, the event-family service key, and
 * the preserved updates/updates_silent channel split.
 */
class NotifyWireTest {

    // ===== policies_json parsing =============================================================

    @Test fun missingOrBrokenPoliciesJsonMeansNoPolicies() {
        for (raw in listOf(null, "", "  ", "{}", "not json", "[]", "\"never\"")) {
            assertEquals("raw=$raw", emptyMap<String, NotifyPolicyCore.Policy>(), Notify.policiesFromJson(raw))
        }
        // No stored policies: every service is ALL, i.e. exactly pre-wiring behaviour.
        val none = Notify.policiesFromJson(null)
        assertEquals(NotifyPolicyCore.Policy.ALL, NotifyPolicyCore.policyFor("jellyfin", none))
        assertEquals(NotifyPolicyCore.Policy.ALL, NotifyPolicyCore.policyFor(null, none))
    }

    @Test fun policiesJsonParsesWireNamesAndNormalisesKeys() {
        val parsed = Notify.policiesFromJson(
            """{" Jellyfin ":"never","adguard":"errors_only","":"never","tailscale":"bogus"}""",
        )
        assertEquals(NotifyPolicyCore.Policy.NEVER, parsed["jellyfin"])
        assertEquals(NotifyPolicyCore.Policy.ERRORS_ONLY, parsed["adguard"])
        assertEquals(NotifyPolicyCore.Policy.ALL, parsed["tailscale"])
        assertTrue("" !in parsed)
        assertEquals(listOf("adguard", "jellyfin", "tailscale"), parsed.keys.toList())
        for (p in NotifyPolicyCore.Policy.entries) {
            assertEquals(p, Notify.policiesFromJson("""{"svc":"${p.wireName}"}""")["svc"])
        }
    }

    @Test fun policiesJsonToleratesNonStringValues() {
        val parsed = Notify.policiesFromJson("""{"jellyfin":123,"adguard":true,"tailscale":{}}""")
        assertEquals(NotifyPolicyCore.Policy.ALL, parsed["jellyfin"])
        assertEquals(NotifyPolicyCore.Policy.ALL, parsed["adguard"])
        assertEquals(NotifyPolicyCore.Policy.ALL, parsed["tailscale"])
    }

    // ===== severity and service-key mapping ====================================================

    @Test fun policySeverityPreservesRankAcrossCores() {
        for (s in NotifyCore.Severity.entries) {
            val mapped = Notify.policySeverity(s)
            assertEquals(s.name, mapped.name)
            assertEquals(s.rank, mapped.rank)
        }
        assertEquals(NotifyPolicyCore.Severity.CRITICAL, Notify.policySeverity(NotifyCore.Severity.CRITICAL))
    }

    @Test fun serviceForEventTakesTheFamilyPrefix() {
        assertEquals("battery", Notify.serviceForEvent("battery.low"))
        assertEquals("job", Notify.serviceForEvent(" JOB.FAILED "))
        assertEquals("updates", Notify.serviceForEvent("updates.available"))
        assertEquals("test", Notify.serviceForEvent("test"))
        assertEquals("digest", Notify.serviceForEvent("digest"))
        assertNull(Notify.serviceForEvent(null))
        assertNull(Notify.serviceForEvent(""))
        assertNull(Notify.serviceForEvent("  "))
        assertNull(Notify.serviceForEvent(".low"))
    }

    // ===== updates channel split =============================================================

    @Test fun updateChannelSplitIsPreserved() {
        val sounding = NotifyPolicyCore.decide(NotifyPolicyCore.Input(
            category = NotifyPolicyCore.Category.UPDATES, severity = NotifyPolicyCore.Severity.WARNING,
        ))
        assertEquals("updates", sounding.channelId)
        assertTrue(sounding.notify)
        assertEquals("updates", UpdateNotifications.channelFor(sounding, sound = true))
        // The pre-core quiet variant keeps its own legacy channel.
        assertEquals("updates_silent", UpdateNotifications.channelFor(sounding, sound = false))

        val progress = NotifyPolicyCore.decide(NotifyPolicyCore.Input(
            category = NotifyPolicyCore.Category.PROGRESS, severity = NotifyPolicyCore.Severity.INFO,
        ))
        assertEquals("updates_progress", progress.channelId)
        assertEquals("updates_progress", UpdateNotifications.channelFor(progress, sound = false))
        assertEquals("updates_progress", UpdateNotifications.channelFor(progress, sound = true))

        val backup = NotifyPolicyCore.decide(NotifyPolicyCore.Input(
            category = NotifyPolicyCore.Category.BACKUP, severity = NotifyPolicyCore.Severity.WARNING,
        ))
        assertEquals("backup", UpdateNotifications.channelFor(backup, sound = false))
    }
}
