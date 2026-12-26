package dev.phoneserver

import org.junit.Assert.*
import org.junit.Test

class ImmichMlCoreTest {
    @Test fun defaultOffKeepsServerEnvDisabled() {
        val d = ImmichMlCore.decide(enabled = false, mlInstalled = false)
        assertFalse(d.effective); assertFalse(d.blocked); assertEquals("", d.reason)
        assertEquals("false", d.env[ImmichMlCore.ENV_ENABLED])
        assertNull(d.env[ImmichMlCore.ENV_URL])
        assertFalse(ImmichMlCore.effectiveEnabled(false, mlInstalled = true))
        assertEquals(mapOf("IMMICH_MACHINE_LEARNING_ENABLED" to "false"), ImmichMlCore.envOverride(false))
    }

    @Test fun enablingRequiresCompanionAndImmich() {
        val noMl = ImmichMlCore.decide(enabled = true, mlInstalled = false, immichInstalled = true)
        assertFalse(noMl.effective); assertTrue(noMl.blocked); assertEquals("ml-missing", noMl.reason)
        assertEquals("false", noMl.env[ImmichMlCore.ENV_ENABLED])
        val noImmich = ImmichMlCore.decide(enabled = true, mlInstalled = true, immichInstalled = false)
        assertFalse(noImmich.effective); assertTrue(noImmich.blocked); assertEquals("immich-missing", noImmich.reason)
    }

    @Test fun enabledWithCompanionSetsTrueAndRealLoopbackUrl() {
        val d = ImmichMlCore.decide(enabled = true, mlInstalled = true, immichInstalled = true)
        assertTrue(d.effective); assertFalse(d.blocked); assertEquals("", d.reason)
        assertEquals("true", d.env[ImmichMlCore.ENV_ENABLED])
        assertEquals("http://127.0.0.1:3003", d.env[ImmichMlCore.ENV_URL])
        assertTrue(ImmichMlCore.effectiveEnabled(true, mlInstalled = true))
        assertEquals(d.env, ImmichMlCore.envOverride(true))
    }

    @Test fun heavyResourceWarningTracksChargingState() {
        assertEquals("immich.ml.warnCharging", ImmichMlCore.warningKey(true))
        assertEquals("immich.ml.warnBattery", ImmichMlCore.warningKey(false))
        assertEquals("immich.ml.warnUnknown", ImmichMlCore.warningKey(null))
    }
}
