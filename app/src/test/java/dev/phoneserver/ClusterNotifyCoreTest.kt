package dev.phoneserver

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Item 16 — cluster device connect/disconnect notifications: event -> message payload with
 * member identity, miss threshold before the smart loss alert, degraded warning, and
 * cooldown/anti-flap suppression for flapping phones and extra dashboard polls.
 */
class ClusterNotifyCoreTest {
    private fun tracker(config: ClusterNotifyCore.Config = ClusterNotifyCore.Config(minObservationGapMs = 0)) =
        ClusterNotifyCore.Tracker(config)

    @Test fun firstOnlineIsSilentAndLossNeedsMissThreshold() {
        val t = tracker()
        val id = "a1b2c3d4e5f6a7b8"
        assertTrue("first successful probe is initial discovery",
            t.observe(id, "Kitchen phone", ok = true, nowMs = 1_000).isEmpty())
        // One missed heartbeat is a transient hiccup: neither degraded nor offline yet.
        assertTrue("single miss must not alert",
            t.observe(id, "Kitchen phone", ok = false, nowMs = 2_000).isEmpty())
        // Second consecutive miss: degraded warning, still below the loss threshold.
        val degraded = t.observe(id, "Kitchen phone", ok = false, nowMs = 3_000)
        assertEquals(1, degraded.size)
        assertEquals(ClusterNotifyCore.Kind.DEGRADED, degraded.single().kind)
        // Third consecutive miss crosses LivenessCore.MISS_LIMIT: smart loss alert.
        val offline = t.observe(id, "Kitchen phone", ok = false, nowMs = 4_000)
        assertEquals(1, offline.size)
        assertEquals(ClusterNotifyCore.Kind.OFFLINE, offline.single().kind)
        // Staying down does not re-alert on every later heartbeat.
        assertTrue("sustained loss must not repeat alerts",
            t.observe(id, "Kitchen phone", ok = false, nowMs = 120_000).isEmpty())
    }

    @Test fun eventPayloadCarriesMemberIdentityDistinctIconAndEventId() {
        val id = "0123456789abcdef"
        val name = "Office phone"
        val online = ClusterNotifyCore.alert(ClusterNotifyCore.Kind.ONLINE, id, name, misses = 3)
        assertEquals("cluster.member.online", online.eventId)
        assertEquals(NotifyCore.Severity.INFO, online.severity)
        assertEquals("ic_cluster", online.icon)
        assertEquals(id, online.memberId)
        assertEquals(name, online.memberName)
        assertTrue("return alert title names the member", online.title.contains(name))
        assertTrue("return alert body names the member", online.body.contains(name))
        assertTrue("return alert body identifies the member id", online.body.contains(id.take(8)))

        val offline = ClusterNotifyCore.alert(ClusterNotifyCore.Kind.OFFLINE, id, name, misses = 3)
        assertEquals("cluster.member.offline", offline.eventId)
        assertEquals(NotifyCore.Severity.WARNING, offline.severity)
        assertEquals("ic_cluster", offline.icon)
        assertEquals(id, offline.memberId)
        assertTrue("loss alert title names the member", offline.title.contains(name))
        assertTrue("loss alert body names the member", offline.body.contains(name))
        assertTrue("loss alert body identifies the member id", offline.body.contains(id.take(8)))
        assertTrue("loss alert states the miss threshold", offline.body.contains("3"))

        val degraded = ClusterNotifyCore.alert(ClusterNotifyCore.Kind.DEGRADED, id, name, misses = 2)
        assertEquals("cluster.member.degraded", degraded.eventId)
        assertEquals(NotifyCore.Severity.INFO, degraded.severity)
        assertEquals("ic_cluster", degraded.icon)
        assertTrue("degraded title names the member", degraded.title.contains(name))
        assertTrue("degraded body identifies the member id", degraded.body.contains(id.take(8)))
    }

    @Test fun reconnectEmitsReturnAlertWithMemberIdentity() {
        val t = tracker()
        val id = "fedcba9876543210"
        val name = "Hall tablet"
        t.observe(id, name, ok = true, nowMs = 1_000)
        t.observe(id, name, ok = false, nowMs = 2_000)
        t.observe(id, name, ok = false, nowMs = 3_000)
        assertEquals(1, t.observe(id, name, ok = false, nowMs = 4_000).size)
        // The member answers again: return alert (device back) with its identity.
        val back = t.observe(id, name, ok = true, nowMs = 10_000)
        assertEquals(1, back.size)
        val alert = back.single()
        assertEquals(ClusterNotifyCore.Kind.ONLINE, alert.kind)
        assertEquals("cluster.member.online", alert.eventId)
        assertEquals("ic_cluster", alert.icon)
        assertEquals(id, alert.memberId)
        assertEquals(name, alert.memberName)
        assertTrue(alert.title.contains(name))
        assertTrue(alert.body.contains(name))
        // A second consecutive success is not another return alert.
        assertTrue(t.observe(id, name, ok = true, nowMs = 20_000).isEmpty())
    }

    @Test fun neverSeenMemberGoingOfflineDoesNotAlarm() {
        val t = tracker()
        val id = "1111222233334444"
        assertTrue(t.observe(id, "Garage phone", ok = false, nowMs = 1_000).isEmpty())
        assertTrue(t.observe(id, "Garage phone", ok = false, nowMs = 2_000).isEmpty())
        assertTrue("unknown member must not raise a loss alert",
            t.observe(id, "Garage phone", ok = false, nowMs = 3_000).isEmpty())
        // Its first appearance online is discovery, not a reconnect; later loss does alert.
        assertTrue(t.observe(id, "Garage phone", ok = true, nowMs = 4_000).isEmpty())
        t.observe(id, "Garage phone", ok = false, nowMs = 5_000)
        assertEquals(ClusterNotifyCore.Kind.DEGRADED,
            t.observe(id, "Garage phone", ok = false, nowMs = 6_000).single().kind)
        assertEquals(ClusterNotifyCore.Kind.OFFLINE,
            t.observe(id, "Garage phone", ok = false, nowMs = 7_000).single().kind)
    }

    @Test fun antiFlapCooldownSuppressesRapidRepeatAlerts() {
        val t = tracker(ClusterNotifyCore.Config(minObservationGapMs = 0, cooldownMs = 60_000))
        val id = "aaaabbbbccccdddd"
        val name = "Patio phone"
        assertTrue(t.observe(id, name, ok = true, nowMs = 1_000).isEmpty())
        t.observe(id, name, ok = false, nowMs = 2_000)
        t.observe(id, name, ok = false, nowMs = 3_000)
        assertEquals(ClusterNotifyCore.Kind.OFFLINE,
            t.observe(id, name, ok = false, nowMs = 4_000).single().kind)
        // Reconnect inside the cooldown still raises one return alert.
        val back = t.observe(id, name, ok = true, nowMs = 10_000)
        assertEquals(1, back.size)
        assertEquals(ClusterNotifyCore.Kind.ONLINE, back.single().kind)
        // Flapping down again immediately: both degraded and loss alerts are suppressed.
        assertTrue("rapid repeat must be suppressed by cooldown",
            t.observe(id, name, ok = false, nowMs = 20_000).isEmpty())
        assertTrue(t.observe(id, name, ok = false, nowMs = 30_000).isEmpty())
        val flap = t.observe(id, name, ok = false, nowMs = 40_000)
        assertTrue("rapid repeat loss must not alert on every flap", flap.isEmpty())
        // After the cooldown has elapsed, a new sustained loss alerts again.
        t.observe(id, name, ok = true, nowMs = 90_000)
        assertTrue(t.observe(id, name, ok = false, nowMs = 100_000).isEmpty())
        t.observe(id, name, ok = false, nowMs = 110_000)
        val later = t.observe(id, name, ok = false, nowMs = 120_000)
        assertEquals(1, later.size)
        assertEquals(ClusterNotifyCore.Kind.OFFLINE, later.single().kind)
        assertEquals(id, later.single().memberId)
    }

    @Test fun extraDashboardPollsDoNotCountAsMisses() {
        val t = tracker(ClusterNotifyCore.Config(minObservationGapMs = 12_000))
        val id = "1234567890abcdef"
        val name = "Lounge phone"
        assertTrue(t.observe(id, name, ok = true, nowMs = 1_000).isEmpty())
        // First miss arrives at or after the 12 s observation gap.
        assertTrue(t.observe(id, name, ok = false, nowMs = 13_000).isEmpty())
        // An extra dashboard poll 3 s later sits inside the gap and is ignored, so the
        // same failure cannot be counted twice.
        assertTrue("poll inside the observation gap is ignored",
            t.observe(id, name, ok = false, nowMs = 16_000).isEmpty())
        // Next recorded miss 12 s after the first is only the second miss: degraded, not offline yet.
        val second = t.observe(id, name, ok = false, nowMs = 25_000)
        assertEquals(1, second.size)
        assertEquals(ClusterNotifyCore.Kind.DEGRADED, second.single().kind)
        val third = t.observe(id, name, ok = false, nowMs = 37_000)
        assertEquals(1, third.size)
        assertEquals(ClusterNotifyCore.Kind.OFFLINE, third.single().kind)
    }

    @Test fun forgetAndClearResetPresenceState() {
        val t = tracker()
        val id = "9999888877776666"
        t.observe(id, "Shed phone", ok = true, nowMs = 1_000)
        t.observe(id, "Shed phone", ok = false, nowMs = 2_000)
        t.observe(id, "Shed phone", ok = false, nowMs = 3_000)
        assertEquals(ClusterNotifyCore.Kind.OFFLINE,
            t.observe(id, "Shed phone", ok = false, nowMs = 4_000).single().kind)
        t.forget(id)
        // Re-pairing after forget starts at discovery again, not a stale offline state.
        assertTrue(t.observe(id, "Shed phone", ok = true, nowMs = 10_000).isEmpty())
        t.clear()
        assertTrue(t.observe(id, "Shed phone", ok = true, nowMs = 20_000).isEmpty())
        assertTrue(t.observe(id, "Shed phone", ok = false, nowMs = 21_000).isEmpty())
    }

    @Test fun clusterEventsAreRegisteredNotifyCatalogueEntries() {
        for (kind in ClusterNotifyCore.Kind.entries) {
            val def = NotifyCore.event(kind.eventId)
            assertTrue("event ${kind.eventId} must be in NotifyCore.EVENTS", def != null)
            assertEquals("event ${kind.eventId} severity", kind.severity, def?.severity)
            assertTrue("event ${kind.eventId} must be on by default", kind.eventId in NotifyCore.DEFAULT_EVENTS)
            assertEquals("event ${kind.eventId} maps to CLUSTER policy",
                NotifyPolicyCore.Category.CLUSTER, NotifyPolicyCore.categoryOf(kind.eventId))
            assertEquals("ic_cluster", kind.icon)
        }
    }
}
