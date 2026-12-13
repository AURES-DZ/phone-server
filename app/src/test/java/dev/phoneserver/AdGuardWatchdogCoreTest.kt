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
        assertEquals(8, p.size)
        assertTrue(p.any { it.contains("not running") })
        assertTrue(p.any { it.contains("protection is disabled") })
        assertTrue(p.any { it.contains("filtering is disabled") })
        assertTrue(p.any { it.contains("no blocklist is enabled") })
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

    @Test
    fun restartAfterAFailedUpdateHonoursTheCooldown() {
        val now = 1_000_000L
        assertTrue(AdGuardWatchdogCore.restartDue(now, 0L, 300_000L))
        assertFalse(AdGuardWatchdogCore.restartDue(now, now - 60_000L, 300_000L))
        assertTrue(AdGuardWatchdogCore.restartDue(now, now - 300_000L, 300_000L))
    }

    @Test fun sessionStorageCrashLoopIsDetectedInTheLogTail() {
        val tail = """
            [error] session_storage: opening db filename=/var/lib/adguardhome/data/sessions.db err=timeout
            [fatal] initializing auth module: creating session storage: timeout
            ! gave up after 6 quick exits (last exit 1); fix the cause and start it again
        """.trimIndent()
        assertTrue(AdGuardWatchdogCore.crashLoopInLog(tail))
        assertFalse(AdGuardWatchdogCore.crashLoopInLog("starting adguard home version=\"v0.107.77\"\nlistening to udp addr=[::]:1053"))
        assertFalse(AdGuardWatchdogCore.crashLoopInLog(""))
    }

    @Test fun enableProtectionFlipsOnlyTheTopLevelFlag() {
        val yaml = "dns:\n  port: 1053\n  protection_enabled: false\nprotection_enabled: false\n"
        val out = AdGuardWatchdogCore.enableProtection(yaml)!!
        assertTrue(out.contains("\nprotection_enabled: true"))
        assertTrue(out.contains("  protection_enabled: false")) // nested flag untouched
        assertNull(AdGuardWatchdogCore.enableProtection("protection_enabled: true\n"))
        assertNull(AdGuardWatchdogCore.enableProtection("dns:\n  port: 1053\n"))
    }

    @Test fun quarantineMovesSessionsDbAsideWithoutDeleting() {
        val dir = java.nio.file.Files.createTempDirectory("agh").toFile()
        java.io.File(dir, "sessions.db").writeText("corrupt")
        java.io.File(dir, "sessions.db-wal").writeText("")
        java.io.File(dir, "stats.db").writeText("keep")
        val moved = AdGuardWatchdogCore.quarantineSessionsDb(dir)
        assertEquals(listOf("sessions.db", "sessions.db-wal").sorted(), moved.sorted())
        assertFalse(java.io.File(dir, "sessions.db").exists())
        assertTrue(java.io.File(dir, "sessions.db.ps-quarantine").exists())
        assertTrue(java.io.File(dir, "stats.db").exists())
        dir.deleteRecursively()
    }
}
