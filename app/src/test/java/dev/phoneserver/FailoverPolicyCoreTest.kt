package dev.phoneserver

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-decision tests owned with this change: failover policy placement, ingress
 * load-balancing generation and the update rollback decision. JVM-only (no Android
 * types), like the other *CoreTest classes.
 */
class FailoverPolicyCoreTest {

    // ===== failover policy placement =====================================================

    private fun node(
        id: String,
        online: Boolean = true,
        leader: Boolean = false,
        battery: Int = 50,
        charging: Boolean = false,
        metered: Boolean = false,
    ) = FailoverPolicyCore.NodeInput(id, online, leader, battery, charging, metered)

    private fun decide(
        policy: FailoverPolicyCore.Policy = FailoverPolicyCore.Policy.CONFIG_DATA,
        nodes: List<FailoverPolicyCore.NodeInput>,
        current: String? = null,
        quorum: Boolean = true,
    ) = FailoverPolicyCore.decideOwner("jellyfin", policy, nodes, current, quorum)

    @Test fun quorumUnmetFencesEveryAutomaticPolicy() {
        val nodes = listOf(node("a"), node("b"))
        // Even an eligible current owner must stop serving without quorum: no split brain.
        assertEquals(
            FailoverPolicyCore.Decision.NO_OWNER_QUORUM,
            decide(nodes = nodes, current = "a", quorum = false),
        )
        assertEquals(
            FailoverPolicyCore.Decision.NO_OWNER_QUORUM,
            decide(FailoverPolicyCore.Policy.STATELESS, nodes, current = null, quorum = false),
        )
        assertEquals(
            FailoverPolicyCore.Decision.NO_OWNER_QUORUM,
            decide(FailoverPolicyCore.Policy.SHARED, nodes, current = "b", quorum = false),
        )
    }

    @Test fun manualNeverAutoMoves() {
        val nodes = listOf(node("a"), node("b", leader = true, charging = true, battery = 100))
        // Current owner offline, a perfect leader available: still a manual hold.
        assertEquals(
            FailoverPolicyCore.Decision.MANUAL_HOLD,
            decide(FailoverPolicyCore.Policy.MANUAL, nodes, current = "gone"),
        )
        assertEquals(
            FailoverPolicyCore.Decision.MANUAL_HOLD,
            decide(FailoverPolicyCore.Policy.MANUAL, nodes, current = "a"),
        )
        assertEquals(
            FailoverPolicyCore.Decision.MANUAL_HOLD,
            decide(FailoverPolicyCore.Policy.MANUAL, nodes, current = null, quorum = false),
        )
    }

    @Test fun eligibleCurrentOwnerKeepsTheServiceAntiFlap() {
        // Leader and a charging high-battery node exist, but the serving owner stays.
        val nodes = listOf(
            node("a", battery = 30),
            node("b", leader = true, charging = true, battery = 100),
        )
        assertEquals(
            FailoverPolicyCore.Decision.KEEP_CURRENT,
            decide(nodes = nodes, current = "a"),
        )
        assertEquals(
            FailoverPolicyCore.Decision.KEEP_CURRENT,
            decide(FailoverPolicyCore.Policy.STATELESS, nodes, current = "a"),
        )
        assertEquals(
            FailoverPolicyCore.Decision.KEEP_CURRENT,
            decide(FailoverPolicyCore.Policy.SHARED, nodes, current = "a"),
        )
    }

    @Test fun leaderWinsWhenTheCurrentOwnerIsGone() {
        val nodes = listOf(
            node("a", charging = true, battery = 100),
            node("b", leader = true, battery = 10),
            node("c", battery = 90),
        )
        assertEquals(
            FailoverPolicyCore.Decision.MOVE_TO("b"),
            decide(nodes = nodes, current = "gone"),
        )
        // No current owner yet: the leader is assigned, not the healthiest node.
        assertEquals(
            FailoverPolicyCore.Decision.MOVE_TO("b"),
            decide(nodes = nodes, current = null),
        )
    }

    @Test fun offlineLeaderFlagIsNotEligible() {
        val nodes = listOf(
            node("a", online = false, leader = true, charging = true, battery = 100),
            node("b", battery = 40),
        )
        assertEquals(
            FailoverPolicyCore.Decision.MOVE_TO("b"),
            decide(nodes = nodes, current = "a"),
        )
    }

    @Test fun healthiestWinsWithoutALeaderChargingThenBatteryThenId() {
        // Charging beats a higher battery on battery power.
        val chargingWins = listOf(
            node("a", battery = 95),
            node("b", battery = 20, charging = true),
        )
        assertEquals(
            FailoverPolicyCore.Decision.MOVE_TO("b"),
            decide(nodes = chargingWins, current = null),
        )
        // Among charging nodes the higher battery wins, even against the smaller id.
        val batteryWins = listOf(
            node("a", battery = 40, charging = true),
            node("b", battery = 80, charging = true),
        )
        assertEquals(
            FailoverPolicyCore.Decision.MOVE_TO("b"),
            decide(FailoverPolicyCore.Policy.STATELESS, batteryWins),
        )
        // Equal health is deterministic by id, on every phone seeing the same inputs.
        val idWins = listOf(node("c", battery = 50), node("a", battery = 50), node("b", battery = 50))
        assertEquals(
            FailoverPolicyCore.Decision.MOVE_TO("a"),
            decide(nodes = idWins),
        )
        // Unknown battery (-1) sorts below any known level.
        val unknownLowest = listOf(node("a", battery = -1), node("b", battery = 0))
        assertEquals(
            FailoverPolicyCore.Decision.MOVE_TO("b"),
            decide(nodes = unknownLowest),
        )
    }

    @Test fun sharedFallbackIsCurrentThenLeader() {
        val nodes = listOf(
            node("a", charging = true, battery = 100),
            node("b", leader = true, battery = 10),
        )
        // A node-local copy is sufficient: the leader takes over, health does not matter.
        assertEquals(
            FailoverPolicyCore.Decision.MOVE_TO("b"),
            decide(FailoverPolicyCore.Policy.SHARED, nodes, current = "gone"),
        )
        // Without a flagged leader the healthiest online node (local copy) serves.
        val leaderless = listOf(node("a", battery = 10), node("b", battery = 90))
        assertEquals(
            FailoverPolicyCore.Decision.MOVE_TO("b"),
            decide(FailoverPolicyCore.Policy.SHARED, leaderless, current = null),
        )
    }

    @Test fun nobodyEligibleMeansNoOwnerEvenWithQuorum() {
        assertEquals(
            FailoverPolicyCore.Decision.NO_OWNER_QUORUM,
            decide(nodes = listOf(node("a", online = false), node("b", online = false)), current = "a"),
        )
        assertEquals(
            FailoverPolicyCore.Decision.NO_OWNER_QUORUM,
            decide(nodes = emptyList()),
        )
        // Blank ids are ignored and ids are trimmed before matching the current owner.
        assertEquals(
            FailoverPolicyCore.Decision.KEEP_CURRENT,
            decide(nodes = listOf(node("  "), node(" a ")), current = "a"),
        )
        assertNull(FailoverPolicyCore.Decision.MANUAL_HOLD.moveTarget())
        assertEquals("b", FailoverPolicyCore.Decision.MOVE_TO("b").moveTarget())
    }

    @Test fun parsePolicyAcceptsRoadmapSpellingsAndDefaultsToConfigData() {
        assertEquals(FailoverPolicyCore.Policy.STATELESS, FailoverPolicyCore.parsePolicy("stateless"))
        assertEquals(FailoverPolicyCore.Policy.STATELESS, FailoverPolicyCore.parsePolicy(" STATELESS "))
        assertEquals(FailoverPolicyCore.Policy.CONFIG_DATA, FailoverPolicyCore.parsePolicy("config+data"))
        assertEquals(FailoverPolicyCore.Policy.CONFIG_DATA, FailoverPolicyCore.parsePolicy("config-data"))
        assertEquals(FailoverPolicyCore.Policy.CONFIG_DATA, FailoverPolicyCore.parsePolicy("CONFIG_DATA"))
        assertEquals(FailoverPolicyCore.Policy.SHARED, FailoverPolicyCore.parsePolicy("shared"))
        assertEquals(FailoverPolicyCore.Policy.MANUAL, FailoverPolicyCore.parsePolicy("Manual"))
        // Defaults: null, blank and unknown are config+data, the existing safe behaviour.
        assertEquals(FailoverPolicyCore.Policy.CONFIG_DATA, FailoverPolicyCore.parsePolicy(null))
        assertEquals(FailoverPolicyCore.Policy.CONFIG_DATA, FailoverPolicyCore.parsePolicy(""))
        assertEquals(FailoverPolicyCore.Policy.CONFIG_DATA, FailoverPolicyCore.parsePolicy("database"))
        // Round-trip through the wire names.
        for (p in FailoverPolicyCore.Policy.entries) {
            assertEquals(p, FailoverPolicyCore.parsePolicy(p.wireName))
        }
    }

    // ===== ingress load-balancing generation =============================================

    private fun poolSite(target: Upstream) = Site(
        "app.example.com", "tok", emptyMap(), emptyList(), target,
    )

    @Test fun ingressDefaultOutputIsUnchangedWithoutWeightsOrPools() {
        val site = Site(
            "blog.example.com", "abc123", linkedMapOf("X-Frame-Options" to "DENY"),
            listOf(Triple("/api", true, Upstream.Proxy(4000))),
            Upstream.Static("/data/files/home/www/blog"),
        )
        // Default delegate and core agree exactly, also with an explicit empty map.
        assertEquals(
            IngressCore.caddyConfig(listOf(site), null, "/l"),
            IngressCore.caddyConfig(listOf(site), null, "/l", lbWeights = emptyMap()),
        )
        assertEquals(
            DomainsCore.caddyConfig(listOf(site), null, "/l"),
            DomainsCore.caddyConfig(listOf(site), null, "/l", lbWeights = emptyMap()),
        )
        // A single upstream is never weighted, even when a weight names its port.
        val single = IngressCore.caddyConfig(
            listOf(poolSite(Upstream.Proxy(4000))), null, "/l",
            lbWeights = mapOf("127.0.0.1:4000" to 9),
        )
        assertTrue(single.contains("reverse_proxy 127.0.0.1:4000\n"))
        assertTrue(!single.contains("lb_policy"))
    }

    @Test fun ingressWeightedPoolEmitsPolicyInUpstreamOrder() {
        val site = poolSite(Upstream.Pool(listOf(4000, 4001, 4002)))
        val out = IngressCore.caddyConfig(
            listOf(site), null, "/l",
            lbWeights = mapOf("127.0.0.1:4000" to 3, "127.0.0.1:4001" to 1, "127.0.0.1:4002" to 2),
        )
        assertTrue(out.contains("reverse_proxy 127.0.0.1:4000 127.0.0.1:4001 127.0.0.1:4002 {"))
        assertTrue(out.contains("\t\t\tlb_policy weighted_round_robin 3 1 2\n"))
        assertEquals(out.count { it == '{' }, out.count { it == '}' })
        // The DomainsCore delegate forwards weights identically.
        assertEquals(
            out,
            DomainsCore.caddyConfig(
                listOf(site), null, "/l",
                lbWeights = mapOf("127.0.0.1:4000" to 3, "127.0.0.1:4001" to 1, "127.0.0.1:4002" to 2),
            ),
        )
        // Bare-port keys are accepted too, and a path route pool is weighted the same way.
        val routed = Site(
            "app.example.com", "tok", emptyMap(),
            listOf(Triple("/api", false, Upstream.Pool(listOf(5000, 5001)))),
            Upstream.Missing("gone"),
        )
        val routedOut = IngressCore.caddyConfig(listOf(routed), null, "/l", lbWeights = mapOf("5000" to 4, "5001" to 1))
        assertTrue(routedOut.contains("reverse_proxy 127.0.0.1:5000 127.0.0.1:5001 {"))
        assertTrue(routedOut.contains("lb_policy weighted_round_robin 4 1"))
    }

    @Test fun ingressFiltersNonPositiveWeightsAndInvalidPorts() {
        val site = poolSite(Upstream.Pool(listOf(4000, 4001, 4002)))
        val out = IngressCore.caddyConfig(
            listOf(site), null, "/l",
            lbWeights = mapOf("127.0.0.1:4000" to 3, "127.0.0.1:4001" to 0, "127.0.0.1:4002" to -2),
        )
        // Zero/negative weights exclude their upstream; one left means a plain proxy.
        assertTrue(out.contains("reverse_proxy 127.0.0.1:4000\n"))
        assertTrue(!out.contains("4001"))
        assertTrue(!out.contains("lb_policy"))

        val twoLeft = IngressCore.caddyConfig(
            listOf(site), null, "/l",
            lbWeights = mapOf("127.0.0.1:4000" to 5, "127.0.0.1:4001" to 0, "127.0.0.1:4002" to 1),
        )
        assertTrue(twoLeft.contains("reverse_proxy 127.0.0.1:4000 127.0.0.1:4002 {"))
        assertTrue(twoLeft.contains("lb_policy weighted_round_robin 5 1"))
        assertTrue(!twoLeft.contains("4001"))

        // Every weight filtered out: no upstream at all, answered like a missing target.
        val noneLeft = IngressCore.caddyConfig(
            listOf(site), null, "/l",
            lbWeights = mapOf("127.0.0.1:4000" to 0, "127.0.0.1:4001" to 0, "127.0.0.1:4002" to 0),
        )
        assertTrue(noneLeft.contains("respond \"no healthy upstream\" 502"))
        assertTrue(!noneLeft.contains("reverse_proxy"))

        // No weights at all: the pool proxies plainly (Caddy's default policy), unweighted.
        val plain = IngressCore.caddyConfig(listOf(site), null, "/l")
        assertTrue(plain.contains("reverse_proxy 127.0.0.1:4000 127.0.0.1:4001 127.0.0.1:4002\n"))
        assertTrue(!plain.contains("lb_policy"))

        // Unusable ports never reach the config.
        val badPorts = IngressCore.caddyConfig(
            listOf(poolSite(Upstream.Pool(listOf(0, 4000, 4000, 70000)))), null, "/l",
        )
        assertTrue(badPorts.contains("reverse_proxy 127.0.0.1:4000\n"))
        assertTrue(!badPorts.contains("70000"))
    }

    // ===== post-install rollback decision ===============================================

    @Test fun shouldRollbackOnlyWhenUnhealthyWithADifferentRetainedBuild() {
        // Unhealthy + a retained previous build at a different version: roll back.
        assertTrue(UpdateTransportCore.shouldRollback("1.0.50", "1.0.49", healthy = false))
        // Healthy: never roll back, whatever is retained.
        assertTrue(!UpdateTransportCore.shouldRollback("1.0.50", "1.0.49", healthy = true))
        assertTrue(!UpdateTransportCore.shouldRollback("1.0.49", "1.0.49", healthy = true))
        // Same version retained (nothing newer to undo): no rollback.
        assertTrue(!UpdateTransportCore.shouldRollback("1.0.50", "1.0.50", healthy = false))
        // A leading v is formatting, not a different version.
        assertTrue(!UpdateTransportCore.shouldRollback("1.0.50", "v1.0.50", healthy = false))
        assertTrue(UpdateTransportCore.shouldRollback("v1.0.50", "1.0.49", healthy = false))
        // No retained build (null/blank) means there is nothing to restore.
        assertTrue(!UpdateTransportCore.shouldRollback("1.0.50", null, healthy = false))
        assertTrue(!UpdateTransportCore.shouldRollback("1.0.50", "  ", healthy = false))
        assertTrue(!UpdateTransportCore.shouldRollback("1.0.50", "", healthy = false))
    }
}
