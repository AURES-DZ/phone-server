package dev.phoneserver

import org.junit.Assert.*
import org.junit.Test

class LivenessCoreTest {
    private typealias P = LivenessCore.PeerState
    private typealias T = LivenessCore.Table

    @Test fun firstSampleInitializesEwma() {
        val peers = LivenessCore.recordSample(emptyMap(), "a", 42.0, now = 1_000)
        assertEquals(42.0, peers.getValue("a").rttEwmaMs, 1e-9)
        assertEquals(1_000L, peers.getValue("a").lastSeen)
        assertEquals(0, peers.getValue("a").misses)
        assertTrue(LivenessCore.isUp(peers.getValue("a"), 1_000))
    }

    @Test fun ewmaConvergesTowardTrueRtt() {
        var peers = emptyMap<String, P>()
        repeat(60) { i -> peers = LivenessCore.recordSample(peers, "a", 100.0, now = i * 1_000L) }
        assertEquals(100.0, peers.getValue("a").rttEwmaMs, 0.5)
        // And it actually moved from the initial 100 toward a new truth of 20.
        repeat(60) { i -> peers = LivenessCore.recordSample(peers, "a", 20.0, now = 100_000L + i * 1_000L) }
        assertEquals(20.0, peers.getValue("a").rttEwmaMs, 0.5)
    }

    @Test fun missStreakMarksPeerDownOnlyAfterLimit() {
        var peers = LivenessCore.recordSample(emptyMap(), "a", 10.0, now = 0)
        repeat(LivenessCore.MISS_LIMIT - 1) { i ->
            peers = LivenessCore.recordSample(peers, "a", null, now = (i + 1) * 1_000L)
            assertTrue(LivenessCore.isUp(peers.getValue("a"), (i + 1) * 1_000L))
        }
        peers = LivenessCore.recordSample(peers, "a", null, now = LivenessCore.MISS_LIMIT * 1_000L)
        val p = peers.getValue("a")
        assertEquals(LivenessCore.MISS_LIMIT, p.misses)
        assertFalse(LivenessCore.isUp(p, LivenessCore.MISS_LIMIT * 1_000L))
        // Down peers stay in the map.
        assertTrue(peers.containsKey("a"))
    }

    @Test fun missKeepsLastSeenUnchanged() {
        var peers = LivenessCore.recordSample(emptyMap(), "a", 10.0, now = 5_000)
        peers = LivenessCore.recordSample(peers, "a", null, now = 9_000)
        assertEquals(5_000L, peers.getValue("a").lastSeen)
        assertEquals(1, peers.getValue("a").misses)
    }

    @Test fun goodSampleClearsMisses() {
        var peers = LivenessCore.recordSample(emptyMap(), "a", 10.0, now = 0)
        peers = LivenessCore.recordSample(peers, "a", null, now = 1_000)
        peers = LivenessCore.recordSample(peers, "a", null, now = 2_000)
        assertEquals(2, peers.getValue("a").misses)
        peers = LivenessCore.recordSample(peers, "a", 12.0, now = 3_000)
        assertEquals(0, peers.getValue("a").misses)
        assertEquals(3_000L, peers.getValue("a").lastSeen)
    }

    @Test fun touchResetsMissesAndUpdatesLastSeen() {
        var peers = LivenessCore.recordSample(emptyMap(), "a", 10.0, now = 0)
        repeat(LivenessCore.MISS_LIMIT) { i -> peers = LivenessCore.recordSample(peers, "a", null, now = (i + 1) * 1_000L) }
        assertFalse(LivenessCore.isUp(peers.getValue("a"), LivenessCore.MISS_LIMIT * 1_000L))
        peers = LivenessCore.touch(peers, "a", now = 99_000)
        val p = peers.getValue("a")
        assertEquals(0, p.misses)
        assertEquals(99_000L, p.lastSeen)
        assertTrue(LivenessCore.isUp(p, 99_000))
    }

    @Test fun bestSwitchesToFasterPeerOnlyAfterStickinessExpires() {
        var t = T().recordSample("slow", 100.0, now = 0)
        t = t.chooseBest(now = 0)
        assertEquals("slow", t.best)
        // A faster peer appears, but inside the sticky window: no switch.
        t = t.recordSample("fast", 20.0, now = 1_000).chooseBest(now = 1_000)
        assertEquals("slow", t.best)
        assertTrue(t.peers.getValue("slow").best)
        assertFalse(t.peers.getValue("fast").best)
        // Once STICKY_MS has elapsed since the switch, the faster peer wins.
        t = t.chooseBest(now = LivenessCore.STICKY_MS)
        assertEquals("fast", t.best)
        assertEquals(LivenessCore.STICKY_MS, t.lastSwitch)
        assertFalse(t.peers.getValue("slow").best)
        assertTrue(t.peers.getValue("fast").best)
    }

    @Test fun downBestIsReplacedImmediatelyWithoutStickiness() {
        var t = T().recordSample("slow", 100.0, now = 0).chooseBest(now = 0)
        assertEquals("slow", t.best)
        t = t.recordSample("fast", 20.0, now = 1_000)
        repeat(LivenessCore.MISS_LIMIT) { i -> t = t.recordSample("slow", null, now = 2_000L + i) }
        t = t.chooseBest(now = 2_000L + LivenessCore.MISS_LIMIT)
        assertEquals("fast", t.best)
        assertEquals(2_000L + LivenessCore.MISS_LIMIT, t.lastSwitch)
    }

    @Test fun chooseBestReturnsNullWhenAllPeersDown() {
        var peers = LivenessCore.recordSample(emptyMap(), "a", 10.0, now = 0)
        peers = LivenessCore.recordSample(peers, "b", 20.0, now = 0)
        repeat(LivenessCore.MISS_LIMIT) { i ->
            peers = LivenessCore.recordSample(peers, "a", null, now = (i + 1) * 1_000L)
            peers = LivenessCore.recordSample(peers, "b", null, now = (i + 1) * 1_000L)
        }
        assertNull(LivenessCore.chooseBest(peers, "a", now = 99_000))
        assertNull(LivenessCore.chooseBest(peers, "a", lastSwitch = 0, now = 99_000))
        val t = T(peers = peers).chooseBest(now = 99_000)
        assertNull(t.best)
        assertTrue(t.peers.values.none { it.best })
        assertTrue(t.peers.containsKey("a") && t.peers.containsKey("b"))
    }

    @Test fun chooseBestPicksLowestEwmaAmongUpPeers() {
        var peers = LivenessCore.recordSample(emptyMap(), "a", 50.0, now = 0)
        peers = LivenessCore.recordSample(peers, "b", 30.0, now = 0)
        peers = LivenessCore.recordSample(peers, "c", 40.0, now = 0)
        assertEquals("b", LivenessCore.chooseBest(peers, currentBest = null, now = 1_000))
        // A down peer is never chosen even if it had the best RTT.
        repeat(LivenessCore.MISS_LIMIT) { i -> peers = LivenessCore.recordSample(peers, "b", null, now = (i + 1) * 1_000L) }
        assertEquals("c", LivenessCore.chooseBest(peers, currentBest = "b", now = 99_000))
    }

    @Test fun stickyCurrentBestSurvivesViaTableEvenWhenNotLowest() {
        var t = T().recordSample("a", 10.0, now = 0).recordSample("b", 90.0, now = 0).chooseBest(now = 0)
        assertEquals("a", t.best)
        // Make "a" slower than "b" but keep it up; inside the window it stays best.
        repeat(20) { i -> t = t.recordSample("a", 200.0, now = 1_000L + i) }
        t = t.chooseBest(now = 5_000)
        assertEquals("a", t.best)
        // After the window the truly faster peer takes over.
        t = t.chooseBest(now = LivenessCore.STICKY_MS + 1)
        assertEquals("b", t.best)
    }

    @Test fun missFirstPeerDoesNotBeatSampledPeer() {
        // A host first seen through a failed try must not look fastest (EWMA +infinity).
        var peers = LivenessCore.recordSample(emptyMap(), "dead", null, now = 0)
        peers = LivenessCore.recordSample(peers, "live", 40.0, now = 0)
        assertEquals("live", LivenessCore.chooseBest(peers, currentBest = null, now = 1_000))
        // Its first real sample initializes the EWMA instead of staying infinite.
        peers = LivenessCore.recordSample(peers, "dead", 10.0, now = 2_000)
        assertEquals(10.0, peers.getValue("dead").rttEwmaMs, 0.0001)
        assertEquals("dead", LivenessCore.chooseBest(peers, currentBest = null, lastSwitch = 0, now = 99_000))
    }
}
