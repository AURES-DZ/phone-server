package dev.phoneserver

import dev.phoneserver.AiResourceGovernorCore.BatteryProfile
import dev.phoneserver.AiResourceGovernorCore.ModelLimit
import dev.phoneserver.AiResourceGovernorCore.Settings
import dev.phoneserver.AiResourceGovernorCore.Telemetry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AiResourceGovernorCoreTest {
    @Test fun validatesBoundsAndPerModelOverrides() {
        assertTrue(AiResourceGovernorCore.validate(Settings()).ok)
        assertFalse(AiResourceGovernorCore.validate(Settings(cpuPercentLimit = 5)).ok)
        assertFalse(AiResourceGovernorCore.validate(Settings(cpuPercentLimit = 101)).ok)
        assertFalse(AiResourceGovernorCore.validate(Settings(ramLimitMb = 100)).ok)
        assertFalse(AiResourceGovernorCore.validate(Settings(maxConcurrentTokens = 100000)).ok)
        assertFalse(AiResourceGovernorCore.validate(Settings(perModelLimits = mapOf("m" to ModelLimit(cpuPercentLimit = 1)))).ok)
        assertFalse(AiResourceGovernorCore.validate(Settings(perModelLimits = mapOf("m" to ModelLimit(allowedBatteryProfiles = emptySet())))).ok)
        assertTrue(AiResourceGovernorCore.validate(Settings(perModelLimits = mapOf("m" to ModelLimit(cpuPercentLimit = 60, ramLimitMb = 1024)))).ok)
    }

    @Test fun disabledGovernorFailsClosed() {
        val c = AiResourceGovernorCore.checkModelStart(Settings(enabled = false), "gemma4-e2b", Telemetry())
        assertFalse(c.ok)
        assertEquals(AiResourceGovernorCore.DISABLED_BY_GOVERNOR, c.error)
    }

    @Test fun offlineOnlyNeedsCharging() {
        val s = Settings(batteryProfile = BatteryProfile.OFFLINE_ONLY)
        assertFalse(AiResourceGovernorCore.checkModelStart(s, "m", Telemetry(charging = false, batteryPercent = 90)).ok)
        assertTrue(AiResourceGovernorCore.checkModelStart(s, "m", Telemetry(charging = true, batteryPercent = 90)).ok)
    }

    @Test fun batteryProfilesThrottleAtTheirThresholds() {
        val ps = Settings(batteryProfile = BatteryProfile.POWER_SAVE)
        assertTrue(AiResourceGovernorCore.checkModelStart(ps, "m", Telemetry(batteryPercent = 50)).wouldThrottle)
        assertFalse(AiResourceGovernorCore.checkModelStart(ps, "m", Telemetry(batteryPercent = 70)).wouldThrottle)
        assertFalse(AiResourceGovernorCore.checkModelStart(ps, "m", Telemetry(batteryPercent = 50, charging = true)).wouldThrottle)
        val bal = Settings(batteryProfile = BatteryProfile.BALANCED)
        assertTrue(AiResourceGovernorCore.checkModelStart(bal, "m", Telemetry(batteryPercent = 20)).wouldThrottle)
        assertFalse(AiResourceGovernorCore.checkModelStart(bal, "m", Telemetry(batteryPercent = 21)).wouldThrottle)
        assertEquals("power save: battery at 30%", AiResourceGovernorCore.batteryReason(BatteryProfile.POWER_SAVE, Telemetry(batteryPercent = 30)))
        assertNull(AiResourceGovernorCore.batteryReason(BatteryProfile.PERFORMANCE, Telemetry(batteryPercent = 5)))
    }

    @Test fun telemetryAboveLimitThrottlesAndModelOverrideApplies() {
        val s = Settings(cpuPercentLimit = 80, ramLimitMb = 2048, perModelLimits = mapOf("gemma4-e2b" to ModelLimit(cpuPercentLimit = 60)))
        assertFalse(AiResourceGovernorCore.checkModelStart(s, "other", Telemetry(cpuPercent = 70.0)).wouldThrottle)
        assertTrue(AiResourceGovernorCore.checkModelStart(s, "gemma4-e2b", Telemetry(cpuPercent = 70.0)).wouldThrottle)
        assertTrue(AiResourceGovernorCore.checkModelStart(s, "other", Telemetry(ramUsedMb = 4096)).wouldThrottle)
        val eff = AiResourceGovernorCore.effective(s, "gemma4-e2b")
        assertEquals(60, eff.cpuPercentLimit)
        assertEquals(2048, eff.ramLimitMb)
        assertEquals(80, AiResourceGovernorCore.effective(s, "unknown").cpuPercentLimit)
    }

    @Test fun profileAllowListBlocksTheModel() {
        val s = Settings(batteryProfile = BatteryProfile.POWER_SAVE,
            perModelLimits = mapOf("heavy" to ModelLimit(allowedBatteryProfiles = setOf(BatteryProfile.PERFORMANCE))))
        val c = AiResourceGovernorCore.checkModelStart(s, "heavy", Telemetry(charging = true))
        assertFalse(c.ok)
        assertTrue(c.error!!.contains("power_save"))
    }

    @Test fun enforcementNumbersFollowTheProfileAndLimits() {
        val s = Settings(cpuPercentLimit = 50, ramLimitMb = 1024, maxConcurrentTokens = 1024,
            batteryProfile = BatteryProfile.POWER_SAVE)
        val e = AiResourceGovernorCore.applyLimits(s, "m", cores = 8)
        assertEquals(0b1111, e.cpuAffinityMask)
        assertEquals(1024L * 1024L * 1024L, e.memoryLimitBytes)
        assertEquals(AiResourceGovernorCore.WAKE_NONE, e.wakeLockLevel)
        assertEquals(4, e.maxConcurrentRequests)

        val full = AiResourceGovernorCore.applyLimits(Settings(cpuPercentLimit = 100, batteryProfile = BatteryProfile.PERFORMANCE), "m", cores = 8)
        assertNull(full.cpuAffinityMask)
        assertEquals(AiResourceGovernorCore.WAKE_FULL, full.wakeLockLevel)
        val tiny = AiResourceGovernorCore.applyLimits(Settings(cpuPercentLimit = 10, maxConcurrentTokens = 256), "m", cores = 2)
        assertEquals(0b1, tiny.cpuAffinityMask)
        assertEquals(1, tiny.maxConcurrentRequests)
    }

    @Test fun mergeTelemetryAddsRatesAndKeepsTheWorstFlags() {
        val base = Telemetry(tokensPerSecond = 10.0, cpuPercent = 30.0, ramUsedMb = 500, batteryDrainMa = 100.0,
            activeModel = null, isThrottled = false, batteryPercent = 80, charging = true, timestamp = 100)
        val model = Telemetry(tokensPerSecond = 5.5, cpuPercent = 45.0, ramUsedMb = 700, batteryDrainMa = 50.0,
            activeModel = "gemma4-e2b", isThrottled = true, throttleReason = "power save: battery at 30%",
            batteryPercent = 30, charging = false, timestamp = 200)
        val m = AiResourceGovernorCore.mergeTelemetry(base, model)
        assertEquals(15.5, m.tokensPerSecond, 0.0001)
        assertEquals(45.0, m.cpuPercent, 0.0001)
        assertEquals(1200L, m.ramUsedMb)
        assertEquals(150.0, m.batteryDrainMa, 0.0001)
        assertEquals("gemma4-e2b", m.activeModel)
        assertTrue(m.isThrottled)
        assertEquals("power save: battery at 30%", m.throttleReason)
        assertEquals(30, m.batteryPercent)
        assertFalse(m.charging)
        assertEquals(200L, m.timestamp)
    }
}
