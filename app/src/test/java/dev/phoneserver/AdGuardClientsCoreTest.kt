package dev.phoneserver

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AdGuardClientsCoreTest {
    @Test fun mapsTailnetIpv4ToLoopback() {
        assertEquals("127.78.145.66", AdGuardClientsCore.synthetic("100.78.145.66"))
        assertEquals("127.72.53.126", AdGuardClientsCore.synthetic("100.72.53.126"))
    }

    @Test fun trimsWhitespace() {
        assertEquals("127.1.2.3", AdGuardClientsCore.synthetic(" 100.1.2.3 "))
    }

    @Test fun rejectsNonIpv4() {
        assertNull(AdGuardClientsCore.synthetic("fd7a:115c:a1e0::1"))
        assertNull(AdGuardClientsCore.synthetic("100.64.0"))
        assertNull(AdGuardClientsCore.synthetic("100.64.0.999"))
        assertNull(AdGuardClientsCore.synthetic("not-an-ip"))
        assertNull(AdGuardClientsCore.synthetic(""))
    }

    /** Two tailnet clients must map to two distinct AdGuard clients (no shared loopback). */
    @Test fun distinguishesTwoTailnetClients() {
        val a = AdGuardClientsCore.synthetic("100.78.145.66")
        val b = AdGuardClientsCore.synthetic("100.72.53.126")
        assertEquals("127.78.145.66", a)
        assertEquals("127.72.53.126", b)
        org.junit.Assert.assertNotEquals(a, b)
    }

    @Test fun makesDnsSafeHomeArpaNames() {
        assertEquals("thinkpad-l16.home.arpa", AdGuardClientsCore.domain("ThinkPad-L16"))
        assertEquals("phone-server.home.arpa", AdGuardClientsCore.domain("  Phone Server  "))
        assertEquals("a-b.home.arpa", AdGuardClientsCore.domain("a--b"))
        assertEquals("x.home.arpa", AdGuardClientsCore.domain("-x-"))
        assertEquals("node-1.home.arpa", AdGuardClientsCore.domain("node_1"))
    }

    @Test fun aNameWithNothingUsableHasNoDomain() {
        assertNull(AdGuardClientsCore.domain(""))
        assertNull(AdGuardClientsCore.domain("   "))
        assertNull(AdGuardClientsCore.domain("🤖"))
        assertNull(AdGuardClientsCore.domain("---"))
    }

    @Test fun clientNameIsNeverEmpty() {
        assertEquals("thinkpad-l16", AdGuardClientsCore.clientName("ThinkPad-L16", "127.78.145.66"))
        assertEquals("device-78-145-66", AdGuardClientsCore.clientName("", "127.78.145.66"))
        assertEquals("device-78-145-66", AdGuardClientsCore.clientName("🤖", "127.78.145.66"))
    }

    /** A free name and id is added; a known id is skipped. */
    @Test fun plansAddForNewClientAndSkipForKnownId() {
        val plan = AdGuardClientsCore.planClientActions(
            existing = listOf("laptop" to listOf("127.1.2.3")),
            peers = listOf("Laptop" to "100.1.2.3", "Phone" to "100.78.145.66"),
        )
        assertEquals(
            listOf(
                AdGuardClientsCore.ClientAction.Skip("127.1.2.3"),
                AdGuardClientsCore.ClientAction.Add("phone", "127.78.145.66"),
            ),
            plan,
        )
    }

    /**
     * AdGuard Home ≥ v1.0.0 answers clients/add with HTTP 400 when the name is taken, so a peer
     * whose name exists (but whose loopback id moved) must be updated, not added.
     */
    @Test fun plansUpdateWhenNameExistsWithOldId() {
        val plan = AdGuardClientsCore.planClientActions(
            existing = listOf("phone" to listOf("127.72.53.126")),
            peers = listOf("phone" to "100.78.145.66"),
        )
        assertEquals(
            listOf(AdGuardClientsCore.ClientAction.Update("phone", listOf("127.72.53.126", "127.78.145.66"))),
            plan,
        )
    }

    /** Running the plan twice registers nothing the second time (idempotent). */
    @Test fun planIsIdempotent() {
        val peers = listOf("phone" to "100.78.145.66")
        val first = AdGuardClientsCore.planClientActions(emptyList(), peers)
        assertEquals(listOf(AdGuardClientsCore.ClientAction.Add("phone", "127.78.145.66")), first)
        val second = AdGuardClientsCore.planClientActions(listOf("phone" to listOf("127.78.145.66")), peers)
        assertEquals(listOf(AdGuardClientsCore.ClientAction.Skip("127.78.145.66")), second)
    }

    /** Clients created before 1.0.56 defaulted to use_global_settings=false: repair, not skip. */
    @Test fun repairsClientsWhoseFilteringWasDisabled() {
        val broken = AdGuardClientsCore.ExistingClient("phone", listOf("127.78.145.66"), useGlobalSettings = false, filteringEnabled = false)
        val plan = AdGuardClientsCore.planClientActionsFor(listOf(broken), listOf("phone" to "100.78.145.66"))
        assertEquals(listOf(AdGuardClientsCore.ClientAction.Update("phone", listOf("127.78.145.66"))), plan)
        val ok = AdGuardClientsCore.ExistingClient("phone", listOf("127.78.145.66"), useGlobalSettings = true, filteringEnabled = true)
        assertEquals(listOf(AdGuardClientsCore.ClientAction.Skip("127.78.145.66")),
            AdGuardClientsCore.planClientActionsFor(listOf(ok), listOf("phone" to "100.78.145.66")))
    }

    @Test fun planIgnoresNonIpv4PeersAndDuplicateIps() {
        val plan = AdGuardClientsCore.planClientActions(
            emptyList(),
            listOf("a" to "fd7a:115c:a1e0::1", "b" to "100.1.2.3", "c" to "100.1.2.3"),
        )
        assertEquals(listOf(AdGuardClientsCore.ClientAction.Add("b", "127.1.2.3")), plan)
    }
}

