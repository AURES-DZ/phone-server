package dev.phoneserver

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AdGuardWatchdogCoreTest {
    private fun healthy() = AdGuardWatchdogCore.Health(
        running = true,
        protectionEnabled = true,
        filteringEnabled = true,
        enabledFilters = 3,
        rulesTotal = 4_800_000,
        nonGlobalClients = 0,
        dnsPort = 1053,
        dnsListening = true,
        dnsAddresses = listOf("127.0.0.1:1053", "[::1]:1053"),
    )

    @Test fun healthyAdGuardHasNoProblems() {
        assertTrue(AdGuardWatchdogCore.problems(healthy()).isEmpty())
    }

    @Test fun everyBrokenPartIsReported() {
        val p = AdGuardWatchdogCore.problems(healthy().copy(
            running = false,
            protectionEnabled = false,
            filteringEnabled = false,
            enabledFilters = 0,
            rulesTotal = 0,
            nonGlobalClients = 2,
            dnsListening = false,
            dnsAddresses = listOf("100.109.146.1:1053"),
        ))
        assertEquals(7, p.size)
        assertTrue(p.any { it.contains("not running") })
        assertTrue(p.any { it.contains("protection is disabled") })
        assertTrue(p.any { it.contains("filtering is disabled") })
        assertTrue(p.any { it.contains("zero rules") })
        assertTrue(p.any { it.contains("bypass the global settings") })
        assertTrue(p.any { it.contains("not listening") })
        assertTrue(p.any { it.contains("loopback DNS is missing") })
    }

    @Test fun loopbackCheckAcceptsEitherIpFamily() {
        assertFalse(AdGuardWatchdogCore.loopbackDnsMissing(listOf("127.0.0.1:1053")))
        assertFalse(AdGuardWatchdogCore.loopbackDnsMissing(listOf("[::1]:1053")))
        assertTrue(AdGuardWatchdogCore.loopbackDnsMissing(listOf("100.109.146.1:1053", "10.124.38.5:1053")))
        assertTrue(AdGuardWatchdogCore.loopbackDnsMissing(emptyList()))
    }

    @Test fun anyBindHostsListIsRepaired() {
        assertTrue(AdGuardWatchdogCore.configNeedsRepair(listOf("0.0.0.0")))
        assertTrue(AdGuardWatchdogCore.configNeedsRepair(listOf("::")))
        assertFalse(AdGuardWatchdogCore.configNeedsRepair(null))
        assertFalse(AdGuardWatchdogCore.configNeedsRepair(emptyList()))
    }

    @Test fun removeBindHostsDeletesOnlyTheDnsBlock() {
        val yaml = """
            dns:
              bind_hosts:
                - 0.0.0.0
              port: 1053
              upstream_dns:
                - https://dns.quad9.net/dns-query
            tls:
              enabled: true
        """.trimIndent()
        val out = AdGuardWatchdogCore.removeBindHosts(yaml)!!
        assertTrue(out.contains("dns:"))
        assertFalse(out.contains("bind_hosts"))
        assertTrue(out.contains("port: 1053"))
        assertTrue(out.contains("upstream_dns:"))
        assertTrue(out.contains("tls:"))
        assertNull(AdGuardWatchdogCore.removeBindHosts("dns:\n  port: 1053\n"))
        assertNull(AdGuardWatchdogCore.removeBindHosts("tls:\n  enabled: true\n"))
    }
}
