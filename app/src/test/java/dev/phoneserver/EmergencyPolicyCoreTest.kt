package dev.phoneserver

import org.junit.Assert.*
import org.junit.Test

class EmergencyPolicyCoreTest {
    private val now = 1_700_000_000_000L

    private fun snap(
        diskFreeMb: Long = 10_000,
        memFreeMb: Long = 4_000,
        memTotalMb: Long = 8_000,
        fallenService: String? = null,
        serviceRestartsLastHour: Int = 0,
        gatewayOk: Boolean = true,
        aiOk: Boolean = true,
        dbOk: Boolean? = null,
        networkOk: Boolean = true,
        batteryPct: Int = 80,
        charging: Boolean = true,
        candidateModules: List<String> = emptyList(),
        haCriticalIds: Set<String> = emptySet(),
        pinnedIds: Set<String> = emptySet(),
    ) = EmergencyPolicyCore.Snapshot(diskFreeMb, memFreeMb, memTotalMb, fallenService,
        serviceRestartsLastHour, gatewayOk, aiOk, dbOk, networkOk, batteryPct, charging,
        candidateModules, haCriticalIds, pinnedIds)

    private fun one(s: EmergencyPolicyCore.Snapshot, c: EmergencyPolicyCore.Config = EmergencyPolicyCore.Config(),
                    st: EmergencyPolicyCore.State = EmergencyPolicyCore.State()): List<EmergencyPolicyCore.Decision> =
        EmergencyPolicyCore.decide(s, c, st, now)

    @Test fun healthySnapshotDecidesNothing() {
        assertTrue(one(snap()).isEmpty())
    }

    @Test fun killSwitchSuppressesEverythingImmediately() {
        val d = one(snap(diskFreeMb = 0, gatewayOk = false, networkOk = false),
            st = EmergencyPolicyCore.State(killSwitch = true))
        assertEquals(1, d.size)
        assertEquals(EmergencyPolicyCore.Action.NONE, d[0].action)
        assertEquals("kill-switch", d[0].reason)
    }

    @Test fun dryRunIsTheDefault() {
        val d = one(snap(diskFreeMb = 10))
        assertEquals(EmergencyPolicyCore.Action.SAFE_CLEAN_TEMP, d[0].action)
        assertTrue(d[0].dryRun)
        val live = one(snap(diskFreeMb = 10), EmergencyPolicyCore.Config(dryRun = false))
        assertFalse(live[0].dryRun)
    }

    @Test fun diskFullSafeCleansWithinCapThenEscalates() {
        val cfg = EmergencyPolicyCore.Config()
        var st = EmergencyPolicyCore.State()
        val first = one(snap(diskFreeMb = 100), cfg, st)
        assertEquals(EmergencyPolicyCore.Action.SAFE_CLEAN_TEMP, first[0].action)
        st = EmergencyPolicyCore.recordAttempt(st, EmergencyPolicyCore.Scenario.DISK_FULL, now)
        st = EmergencyPolicyCore.recordAttempt(st, EmergencyPolicyCore.Scenario.DISK_FULL, now)
        val capped = one(snap(diskFreeMb = 100), cfg, st)
        assertEquals(EmergencyPolicyCore.Action.ESCALATE, capped[0].action)
        assertEquals("attempt-cap", capped[0].reason)
        // Attempts older than an hour no longer count.
        val old = EmergencyPolicyCore.State(attemptTimes = mapOf(
            "DISK_FULL" to listOf(now - 3_700_000L, now - 3_700_000L)))
        assertEquals(EmergencyPolicyCore.Action.SAFE_CLEAN_TEMP, one(snap(diskFreeMb = 100), cfg, old)[0].action)
    }

    @Test fun memoryPressureStopsOnlyEligibleModules() {
        val d = one(snap(memFreeMb = 100, memTotalMb = 8_000,
            candidateModules = listOf("jellyfin", "adguard", "dashboard", "forgejo", "rtl-sdr"),
            haCriticalIds = setOf("forgejo"), pinnedIds = setOf("rtl-sdr")))
        val m = d.first { it.scenario == EmergencyPolicyCore.Scenario.MEMORY_PRESSURE }
        assertEquals(EmergencyPolicyCore.Action.STOP_ELIGIBLE_MODULES, m.action)
        assertEquals(listOf("jellyfin"), m.targets)
    }

    @Test fun fallenServiceRestartsUntilCapThenEscalates() {
        val ok = one(snap(fallenService = "gitea", serviceRestartsLastHour = 2))
        assertEquals(EmergencyPolicyCore.Action.RESTART_SERVICE, ok[0].action)
        assertEquals("gitea", ok[0].target)
        val capped = one(snap(fallenService = "gitea", serviceRestartsLastHour = 3))
        assertEquals(EmergencyPolicyCore.Action.ESCALATE, capped[0].action)
        assertEquals("restart-cap", capped[0].reason)
    }

    @Test fun gatewayAndAiRestartOnlyThatService() {
        assertEquals("gateway", one(snap(gatewayOk = false))[0].target)
        assertEquals("ai", one(snap(aiOk = false))[0].target)
    }

    @Test fun databaseDownIsLogOnlyNeverATouch() {
        val d = one(snap(dbOk = false))
        assertEquals(1, d.size)
        assertEquals(EmergencyPolicyCore.Action.LOG_ONLY, d[0].action)
        assertEquals("db-not-answering", d[0].reason)
    }

    @Test fun networkCutRecordsAndRechecksOnly() {
        val d = one(snap(networkOk = false))
        assertEquals(EmergencyPolicyCore.Action.RECORD_AND_RECHECK, d[0].action)
    }

    @Test fun criticalBatteryDefersNonCriticalWakes() {
        assertEquals(EmergencyPolicyCore.Action.DEFER_NONCRITICAL_WAKES,
            one(snap(batteryPct = 9, charging = false))[0].action)
        assertTrue(one(snap(batteryPct = 9, charging = true)).isEmpty())
        assertTrue(one(snap(batteryPct = 50, charging = false)).isEmpty())
    }

    // --- Message commands -------------------------------------------------------------

    private val devices = setOf("wife-phone", "this-phone")

    @Test fun wifeServerExampleParses() {
        val r = EmergencyPolicyCore.parseCommand("start server wife-phone", devices)
        assertNull(r.reason)
        val c = r.command!!
        assertEquals(EmergencyPolicyCore.Verb.START, c.verb)
        assertEquals("server", c.objectKind)
        assertNull(c.target)
        assertEquals("wife-phone", c.deviceId)
        assertFalse(c.dangerous)
    }

    @Test fun serviceAndModuleShapesParse() {
        val a = EmergencyPolicyCore.parseCommand("restart service gitea wife-phone", devices).command!!
        assertEquals("service", a.objectKind)
        assertEquals("gitea", a.target)
        assertTrue(a.dangerous)
        val b = EmergencyPolicyCore.parseCommand("status module jellyfin this-phone", devices).command!!
        assertEquals(EmergencyPolicyCore.Verb.STATUS, b.verb)
        assertEquals("jellyfin", b.target)
        assertFalse(b.dangerous)
    }

    @Test fun freeFormAndUnknownShapesRefused() {
        assertEquals("verb-not-allowlisted:please",
            EmergencyPolicyCore.parseCommand("please start the server on wife-phone now", devices).reason)
        assertEquals("free-form-refused",
            EmergencyPolicyCore.parseCommand("start wife-phone", devices).reason)
        assertEquals("free-form-refused",
            EmergencyPolicyCore.parseCommand("safe-clean module jellyfin wife-phone", devices).reason)
        assertEquals("empty-command", EmergencyPolicyCore.parseCommand("  ", devices).reason)
    }

    @Test fun unknownDeviceRefused() {
        assertEquals("unknown-device",
            EmergencyPolicyCore.parseCommand("start server stranger-phone", devices).reason)
    }

    @Test fun dangerousVerbsFlaggedForConfirmation() {
        for (w in listOf("stop", "restart", "safe-clean")) {
            val text = if (w == "safe-clean") "safe-clean server wife-phone" else "$w server wife-phone"
            val c = EmergencyPolicyCore.parseCommand(text, devices).command!!
            assertTrue("$w must be dangerous", c.dangerous)
        }
        assertFalse(EmergencyPolicyCore.parseCommand("toggle module jellyfin wife-phone", devices).command!!.dangerous)
    }

    @Test fun catalogHasNoDestructiveOrDeployVerbs() {
        val wires = EmergencyPolicyCore.VERBS.map { it.wire }.toSet()
        assertEquals(setOf("start", "stop", "restart", "status", "safe-clean", "toggle"), wires)
        for (bad in listOf("deploy", "push", "delete", "wipe", "exec", "shell", "run")) {
            assertNull("verb $bad must not exist", EmergencyPolicyCore.Verb.byWire(bad))
        }
    }
}
