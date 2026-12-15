package dev.phoneserver

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Ha.watch placement mapping: the lease decision (HaLeaseCore) plus the failover placement
 * decision (FailoverPolicyCore.decideOwner, fed the way watch feeds it) mapped by
 * HaWatchCore.resolve to the owner/term watch applies. JVM-only: both inputs are computed by
 * the real pure cores, exactly as watch computes them, so these tests pin the reconciliation
 * (fencing first, lease safety cases ahead of the core, core agreement on ordinary promotion).
 */
class FailoverWatchTest {

    private fun node(
        id: String,
        online: Boolean = true,
        leader: Boolean = false,
        battery: Int = 50,
        charging: Boolean = false,
    ) = FailoverPolicyCore.NodeInput(id, online, leader, battery, charging, false)

    private fun lease(
        self: String,
        primary: String?,
        held: Long,
        mode: HaLeaseCore.Mode = HaLeaseCore.Mode.AUTOMATIC,
        witness: Long = 0L,
        current: String? = null,
        ready: Boolean = true,
        vararg pairs: Pair<String, Boolean>,
    ) = HaLeaseCore.decide(
        HaLeaseCore.Input(
            selfId = self,
            primary = primary,
            members = pairs.map { HaLeaseCore.Member(it.first, it.second) },
            heldTerm = held,
            mode = mode,
            witnessTerm = witness,
            currentOwner = current,
            primaryReady = ready,
        ),
    )

    private fun policyDecide(
        policy: FailoverPolicyCore.Policy,
        nodes: List<FailoverPolicyCore.NodeInput>,
        current: String?,
        quorumMet: Boolean,
    ) = FailoverPolicyCore.decideOwner("jellyfin", policy, nodes, current, quorumMet)

    private fun resolve(
        lease: HaLeaseCore.Decision,
        mode: HaLeaseCore.Mode,
        self: String,
        primaryHealthy: Boolean,
        primaryReady: Boolean,
        currentOwner: String?,
        heldTerm: Long,
        placement: FailoverPolicyCore.Decision,
    ) = HaWatchCore.resolve(
        leaseOwner = lease.owner,
        leaseTerm = lease.term,
        leaseRole = lease.role,
        leaseReason = lease.reason,
        leaseQuorum = lease.quorum,
        mode = mode,
        selfId = self,
        primaryHealthy = primaryHealthy,
        primaryReady = primaryReady,
        currentOwner = currentOwner,
        heldTerm = heldTerm,
        placement = placement,
    )

    @Test fun quorumLossFencesTheCurrentOwner() {
        // AUTOMATIC, 1 of 3 answering: the lease grants nobody and the core fences.
        val d = lease("a", "b", 5, current = "a", pairs = *arrayOf("a" to true, "b" to false, "c" to false))
        assertNull(d.owner)
        val placement = policyDecide(
            FailoverPolicyCore.Policy.CONFIG_DATA,
            listOf(node("a", leader = true), node("b", online = false), node("c", online = false)),
            current = "a", quorumMet = d.quorum,
        )
        assertEquals(FailoverPolicyCore.Decision.NO_OWNER_QUORUM, placement)

        val placed = resolve(d, HaLeaseCore.Mode.AUTOMATIC, "a", primaryHealthy = false,
            primaryReady = true, currentOwner = "a", heldTerm = 5, placement = placement)
        assertNull(placed.owner)
        assertEquals(5L, placed.term)
        assertEquals("none", placed.role)
        // This phone was the owner: with single-active on, watch now stops its copy.
        assertEquals(
            HaCore.Action.STOP,
            HaCore.action(placed.owner == "a", true, installed = true, enabled = true, stoppedByHa = false),
        )
    }

    @Test fun manualPolicyHoldsTheStoredOwnerAndTerm() {
        // Lease alone would promote the smallest healthy phone (a) at term+1; a manual-policy
        // service must not auto-move, even to the leader.
        val d = lease("a", null, 3, current = "c", pairs = *arrayOf("a" to true, "b" to true, "c" to true))
        assertEquals("a", d.owner)
        val placement = policyDecide(
            FailoverPolicyCore.Policy.MANUAL,
            listOf(node("a", leader = true), node("b"), node("c")),
            current = "c", quorumMet = d.quorum,
        )
        assertEquals(FailoverPolicyCore.Decision.MANUAL_HOLD, placement)

        val placed = resolve(d, HaLeaseCore.Mode.AUTOMATIC, "a", primaryHealthy = false,
            primaryReady = true, currentOwner = "c", heldTerm = 3, placement = placement)
        assertEquals("c", placed.owner)
        assertEquals(3L, placed.term)
        assertEquals("follower", placed.role)
    }

    @Test fun manualPolicyWithNoStoredOwnerAssignsNobody() {
        // No stored owner yet: a manual hold assigns no first owner either.
        val d = lease("a", null, 3, pairs = *arrayOf("a" to true, "b" to true, "c" to true))
        val placement = policyDecide(
            FailoverPolicyCore.Policy.MANUAL,
            listOf(node("a", leader = true), node("b"), node("c")),
            current = null, quorumMet = d.quorum,
        )
        val placed = resolve(d, HaLeaseCore.Mode.AUTOMATIC, "a", primaryHealthy = false,
            primaryReady = true, currentOwner = null, heldTerm = 3, placement = placement)
        assertNull(placed.owner)
        assertEquals(3L, placed.term)
        assertEquals("none", placed.role)
    }

    @Test fun manualHoldDoesNotOverrideLeaseFencing() {
        // The core returns MANUAL_HOLD before looking at quorum, but watch preserves the
        // existing lease fence: no majority in AUTOMATIC mode still means nobody serves.
        val d = lease("a", "b", 5, current = "a", pairs = *arrayOf("a" to true, "b" to false, "c" to false))
        val placement = policyDecide(
            FailoverPolicyCore.Policy.MANUAL,
            listOf(node("a", leader = true), node("b", online = false), node("c", online = false)),
            current = "a", quorumMet = d.quorum,
        )
        assertEquals(FailoverPolicyCore.Decision.MANUAL_HOLD, placement)

        val placed = resolve(d, HaLeaseCore.Mode.AUTOMATIC, "a", primaryHealthy = false,
            primaryReady = true, currentOwner = "a", heldTerm = 5, placement = placement)
        assertNull(placed.owner)
        assertEquals(5L, placed.term)
    }

    @Test fun witnessGrantSurvivesTheCoreQuorumFence() {
        // Two phones, witness term 4 > held 3: the lease promotes a at term 4 with no majority.
        // Fed the lease quorum (false), the core fences — the documented gap; the grant stands.
        val d = lease("a", "b", 3, mode = HaLeaseCore.Mode.WITNESS, witness = 4, current = "b",
            pairs = *arrayOf("a" to true, "b" to false))
        assertEquals("a", d.owner)
        assertEquals(false, d.quorum)
        val placement = policyDecide(
            FailoverPolicyCore.Policy.CONFIG_DATA,
            listOf(node("a", leader = true), node("b", online = false)),
            current = "b", quorumMet = d.quorum,
        )
        assertEquals(FailoverPolicyCore.Decision.NO_OWNER_QUORUM, placement)

        val placed = resolve(d, HaLeaseCore.Mode.WITNESS, "a", primaryHealthy = false,
            primaryReady = true, currentOwner = "b", heldTerm = 3, placement = placement)
        assertEquals("a", placed.owner)
        assertEquals(4L, placed.term)
    }

    @Test fun clusterManualModeKeepsThePrimaryServing() {
        // Cluster manual mode: primary b answers, so b owns the service at the held term even
        // though the core's anti-flap would keep the stored owner a. The primary pin wins.
        val d = lease("a", "b", 2, mode = HaLeaseCore.Mode.MANUAL, current = "a",
            pairs = *arrayOf("a" to true, "b" to true, "c" to true))
        assertEquals("b", d.owner)
        val placement = policyDecide(
            FailoverPolicyCore.Policy.CONFIG_DATA,
            listOf(node("a", leader = true), node("b"), node("c")),
            current = "a", quorumMet = d.quorum,
        )
        assertEquals(FailoverPolicyCore.Decision.KEEP_CURRENT, placement)

        val placed = resolve(d, HaLeaseCore.Mode.MANUAL, "a", primaryHealthy = true,
            primaryReady = true, currentOwner = "a", heldTerm = 2, placement = placement)
        assertEquals("b", placed.owner)
        assertEquals(2L, placed.term)
        assertEquals("follower", placed.role)
    }

    @Test fun returningPrimaryTakesBackAheadOfAntiFlapKeep() {
        // Primary b is back and ready: the lease hands the service back and moves the term,
        // where the core's anti-flap would keep the serving owner a. Documented lease precedence.
        val d = lease("a", "b", 6, current = "a", pairs = *arrayOf("a" to true, "b" to true, "c" to true))
        assertEquals("b", d.owner)
        assertEquals(7L, d.term)
        val placement = policyDecide(
            FailoverPolicyCore.Policy.CONFIG_DATA,
            listOf(node("a", leader = true), node("b"), node("c")),
            current = "a", quorumMet = d.quorum,
        )
        assertEquals(FailoverPolicyCore.Decision.KEEP_CURRENT, placement)

        val placed = resolve(d, HaLeaseCore.Mode.AUTOMATIC, "a", primaryHealthy = true,
            primaryReady = true, currentOwner = "a", heldTerm = 6, placement = placement)
        assertEquals("b", placed.owner)
        assertEquals(7L, placed.term)
    }

    @Test fun catchingUpPrimaryKeepsItsKeeperAtTheHeldTerm() {
        // Primary a (also leader) has not caught up: the lease keeps b serving at the held
        // term, where the core — blind to readiness — would move to the leader a.
        val d = lease("b", "a", 6, current = null, ready = false,
            pairs = *arrayOf("a" to true, "b" to true, "c" to true))
        assertEquals("b", d.owner)
        assertEquals(6L, d.term)
        val placement = policyDecide(
            FailoverPolicyCore.Policy.CONFIG_DATA,
            listOf(node("a", leader = true), node("b"), node("c")),
            current = null, quorumMet = d.quorum,
        )
        assertEquals(FailoverPolicyCore.Decision.MOVE_TO("a"), placement)

        val placed = resolve(d, HaLeaseCore.Mode.AUTOMATIC, "b", primaryHealthy = true,
            primaryReady = false, currentOwner = null, heldTerm = 6, placement = placement)
        assertEquals("b", placed.owner)
        assertEquals(6L, placed.term)
    }

    @Test fun primaryDownPromotionAgreesWithTheCoreLeaderMove() {
        // The ordinary failover: primary b is down, a is leader and smallest healthy. Core and
        // lease choose the same owner; the lease term move (held+1) is what watch applies.
        val d = lease("a", "b", 7, current = "b", pairs = *arrayOf("a" to true, "b" to false, "c" to true))
        assertEquals("a", d.owner)
        val placement = policyDecide(
            FailoverPolicyCore.Policy.CONFIG_DATA,
            listOf(node("a", leader = true), node("b", online = false), node("c")),
            current = "b", quorumMet = d.quorum,
        )
        assertEquals(FailoverPolicyCore.Decision.MOVE_TO("a"), placement)

        val placed = resolve(d, HaLeaseCore.Mode.AUTOMATIC, "a", primaryHealthy = false,
            primaryReady = true, currentOwner = "b", heldTerm = 7, placement = placement)
        assertEquals("a", placed.owner)
        assertEquals(8L, placed.term)
        assertEquals("promoted", placed.role)
    }

    @Test fun firstAssignmentToThePrimaryKeepsTheHeldTerm() {
        val d = lease("a", "a", 4, current = null, pairs = *arrayOf("a" to true, "b" to true, "c" to true))
        assertEquals("a", d.owner)
        val placement = policyDecide(
            FailoverPolicyCore.Policy.CONFIG_DATA,
            listOf(node("a", leader = true), node("b"), node("c")),
            current = null, quorumMet = d.quorum,
        )
        assertEquals(FailoverPolicyCore.Decision.MOVE_TO("a"), placement)

        val placed = resolve(d, HaLeaseCore.Mode.AUTOMATIC, "a", primaryHealthy = true,
            primaryReady = true, currentOwner = null, heldTerm = 4, placement = placement)
        assertEquals("a", placed.owner)
        assertEquals(4L, placed.term)
        assertEquals("primary", placed.role)
    }

    @Test fun servingOwnerKeepsTheServiceAndTermWhenCoreKeepsCurrent() {
        // Promoted owner a still serves (primary down): core KEEPs, lease keeps the same owner
        // at the same term — no flap, no term move.
        val d = lease("a", "b", 7, current = "a", pairs = *arrayOf("a" to true, "b" to false, "c" to true))
        assertEquals("a", d.owner)
        assertEquals(7L, d.term)
        val placement = policyDecide(
            FailoverPolicyCore.Policy.CONFIG_DATA,
            listOf(node("a", leader = true), node("b", online = false), node("c")),
            current = "a", quorumMet = d.quorum,
        )
        assertEquals(FailoverPolicyCore.Decision.KEEP_CURRENT, placement)

        val placed = resolve(d, HaLeaseCore.Mode.AUTOMATIC, "a", primaryHealthy = false,
            primaryReady = true, currentOwner = "a", heldTerm = 7, placement = placement)
        assertEquals("a", placed.owner)
        assertEquals(7L, placed.term)
    }

    @Test fun coreQuorumFenceAppliesWhenLeaseGrantsOutsideItsSafetyCases() {
        // Defensive branch: inconsistent/future inputs where the lease grants an owner but the
        // core fences. Nobody serves at the held term; stopping beats a possible second owner.
        val placed = HaWatchCore.resolve(
            leaseOwner = "a",
            leaseTerm = 5,
            leaseRole = "promoted",
            leaseReason = "primary is down, a takes over",
            leaseQuorum = true,
            mode = HaLeaseCore.Mode.AUTOMATIC,
            selfId = "a",
            primaryHealthy = false,
            primaryReady = true,
            currentOwner = "a",
            heldTerm = 5,
            placement = FailoverPolicyCore.Decision.NO_OWNER_QUORUM,
        )
        assertNull(placed.owner)
        assertEquals(5L, placed.term)
        assertEquals("none", placed.role)
    }
}
