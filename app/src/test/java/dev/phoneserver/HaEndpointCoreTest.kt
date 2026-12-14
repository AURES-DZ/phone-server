package dev.phoneserver

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HaEndpointCoreTest {
    private fun owner(id: String, tailnet: String = "", vararg addresses: String) =
        HaEndpointCore.Owner(id, name = id, tailnet = tailnet, addresses = addresses.toList())

    @Test fun namesAreSafeDnsLabels() {
        assertEquals("ha.phone-server.home.arpa", HaEndpointCore.recordName("Phone Server"))
        assertEquals("ha-immich.phone-server.home.arpa",
            HaEndpointCore.recordName("phone-server", "Ha-Immich!"))
        assertEquals("cluster", HaEndpointCore.label("  *** "))
        assertEquals("a".repeat(63), HaEndpointCore.label("a".repeat(100)))
        assertFalse(HaEndpointCore.recordName("x y").contains(' '))
        assertEquals("ha.cluster.home.arpa", HaEndpointCore.recordName(""))
    }

    @Test fun answersPreferTheTailnetNameAndDropIpv6() {
        val value = HaEndpointCore.answers(owner("a", "phone.tail.ts.net", "100.64.0.2", "100.64.0.2", "fe80::1", ""))
        assertEquals(listOf("phone.tail.ts.net", "100.64.0.2"), value)
        assertEquals(listOf("100.64.0.1"), HaEndpointCore.answers(owner("a", "", "100.64.0.1")))
        assertTrue(HaEndpointCore.answers(owner("a", "", "fe80::1")).isEmpty())
    }

    @Test fun theLeaseCarriesTheShortTtlAndTerm() {
        val lease = HaEndpointCore.lease("cluster", owner("a", "", "10.0.0.2"), term = 7,
            now = 1_000, ttl = 999)
        assertEquals("ha.cluster.home.arpa", lease.name)
        assertEquals("a", lease.ownerId)
        assertEquals(7L, lease.term)
        assertEquals(300, lease.ttlSeconds)
        assertEquals(1_000 + 300_000L, lease.expiresAt)
        assertEquals(30, HaEndpointCore.lease("cluster", owner("a"), 1, ttl = null).ttlSeconds)
        assertEquals(30, HaEndpointCore.ttlSeconds(-3))
        assertTrue(HaEndpointCore.isExpired(lease, lease.expiresAt + 1))
        assertFalse(HaEndpointCore.isExpired(lease, lease.expiresAt - 1))
    }

    @Test fun staleLeasesCannotOverwriteANewerTerm() {
        val old = HaEndpointCore.lease("c", owner("a", "", "10.0.0.1"), term = 2, now = 1_000)
        val newer = HaEndpointCore.lease("c", owner("b", "", "10.0.0.2"), term = 3, now = 2_000)
        assertTrue(HaEndpointCore.needsUpdate(null, newer))
        assertTrue(HaEndpointCore.needsUpdate(old, newer))
        // A late, older answer must not move the record back.
        assertFalse(HaEndpointCore.needsUpdate(newer, old))
        // Same owner and answers is a no-op until half the TTL has passed.
        val same = HaEndpointCore.lease("c", owner("a", "", "10.0.0.1"), term = 2, now = 2_000)
        assertFalse(HaEndpointCore.needsUpdate(old, same))
        val refreshed = HaEndpointCore.lease("c", owner("a", "", "10.0.0.1"), term = 2, now = 20_000)
        assertTrue(HaEndpointCore.needsUpdate(old, refreshed))
        assertFalse(HaEndpointCore.needsUpdate(null, HaEndpointCore.lease("c", owner("a"), 1)))
        assertTrue(HaEndpointCore.isStale(old, now = 2_000, currentTerm = 3))
    }

    @Test fun reconnectPointsAtTheOwnerOrTheClusterProxy() {
        val lease = HaEndpointCore.lease("c", owner("owner", "", "10.0.0.2"), term = 1,
            now = 1_000, ttl = 30)
        val direct = HaEndpointCore.reconnect("app", lease, "owner", now = 1_000)
        assertEquals("direct", direct.via)
        assertEquals("https://10.0.0.2/", direct.url)
        assertTrue(direct.message.contains("this phone"))

        val proxy = HaEndpointCore.reconnect("app", lease, "other", now = 1_000)
        assertEquals("proxy", proxy.via)
        assertEquals("/api/nodes/owner/", proxy.url)
        assertEquals(30, proxy.ttlSeconds)

        val waiting = HaEndpointCore.reconnect("app", null, "other", now = 1_000)
        assertEquals("waiting", waiting.via)
        assertEquals("", waiting.url)
        assertNull(waiting.ownerId)
    }

    @Test fun reconnectIsHonestWhenTheLeaseOrAddressIsMissing() {
        val expired = HaEndpointCore.lease("c", owner("a", "", "10.0.0.1"), term = 1, now = 1_000, ttl = 30)
        assertEquals("waiting", HaEndpointCore.reconnect("app", expired, "a", now = 99_000).via)
        val noAddress = HaEndpointCore.lease("c", owner("a"), term = 1, now = 1_000)
        assertEquals("offline", HaEndpointCore.reconnect("app", noAddress, "a", now = 1_000).via)
        // A lease with an empty owner is rejected, never treated as owner "".
        assertNull(HaEndpointCore.parseLease(JSONObject().put("name", "ha.c.home.arpa")))
    }

    @Test fun leaseJsonRoundTripsAndRejectsMalformedJson() {
        val lease = HaEndpointCore.lease("c", owner("a", "a.ts.net", "10.0.0.1"), term = 4, now = 5)
        val back = HaEndpointCore.parseLease(HaEndpointCore.leaseToJson(lease))!!
        assertEquals(lease, back)
        assertNull(HaEndpointCore.parseLease(null))
        assertNull(HaEndpointCore.parseLease(JSONObject("{}")))
        assertNull(HaEndpointCore.parseLease(JSONObject().put("name", "").put("owner", "a")))
        val tolerant = HaEndpointCore.parseLease(JSONObject()
            .put("name", "ha.c.home.arpa").put("ownerId", "b").put("ttl", -1)
            .put("answers", org.json.JSONArray().put("10.0.0.5").put("::1").put("")))!!
        assertEquals("b", tolerant.ownerId)
        assertEquals(30, tolerant.ttlSeconds)
        assertEquals(listOf("10.0.0.5"), tolerant.answers)
    }

    @Test fun reconnectJsonHasNoNullLeak() {
        val json = HaEndpointCore.reconnectToJson(HaEndpointCore.reconnect("app", null, "self"))
        assertEquals("app", json.getString("app"))
        assertEquals(JSONObject.NULL, json.get("owner"))
        assertEquals("waiting", json.getString("via"))
    }
}