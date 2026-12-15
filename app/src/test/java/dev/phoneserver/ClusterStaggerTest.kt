package dev.phoneserver

import org.junit.Assert.*
import org.junit.Test

/** Pure stagger-schedule policy for peer connection attempts (RFC 8305): no sockets involved. */
class ClusterStaggerTest {
    @Test fun staggerIs250ms() {
        assertEquals(250L, Cluster.STAGGER_MS)
    }

    @Test fun firstAttemptStartsImmediatelyThenOnePerStagger() {
        assertEquals(1, Cluster.attemptsToStart(0, 4))
        assertEquals(1, Cluster.attemptsToStart(1, 4))
        assertEquals(1, Cluster.attemptsToStart(249, 4))
        assertEquals(2, Cluster.attemptsToStart(250, 4))
        assertEquals(2, Cluster.attemptsToStart(499, 4))
        assertEquals(3, Cluster.attemptsToStart(500, 4))
        assertEquals(4, Cluster.attemptsToStart(750, 4))
    }

    @Test fun startsNeverExceedCandidateCount() {
        assertEquals(4, Cluster.attemptsToStart(60_000, 4))
        assertEquals(1, Cluster.attemptsToStart(60_000, 1))
        assertEquals(2, Cluster.attemptsToStart(250, 2))
    }

    @Test fun noCandidatesMeansNoStarts() {
        assertEquals(0, Cluster.attemptsToStart(0, 0))
        assertEquals(0, Cluster.attemptsToStart(10_000, 0))
    }

    @Test fun negativeElapsedClampsToFirstAttempt() {
        assertEquals(1, Cluster.attemptsToStart(-1, 3))
        assertEquals(1, Cluster.attemptsToStart(Long.MIN_VALUE, 3))
    }

    @Test fun customStaggerIsHonoured() {
        assertEquals(1, Cluster.attemptsToStart(99, 5, staggerMs = 100))
        assertEquals(2, Cluster.attemptsToStart(100, 5, staggerMs = 100))
        assertEquals(5, Cluster.attemptsToStart(400, 5, staggerMs = 100))
        // A non-positive stagger degenerates to starting everything at once.
        assertEquals(5, Cluster.attemptsToStart(0, 5, staggerMs = 0))
    }
}
