package dev.phoneserver

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TailscaleDnsCoreTest {
    @Test fun filteringOnlyWhenAdGuardIsInstalledAndEnabled() {
        val plan = TailscaleDnsCore.plan(adguardInstalled = true, adguardEnabled = true, tailscaleEnabled = true)
        assertTrue(plan.enabled)
        assertEquals(TailscaleDnsCore.FILTERING_UPSTREAM, plan.upstream)
        assertEquals("127.0.0.1:1053", plan.upstream)
        assertEquals(mapOf("TS_LOCAL_DNS_UPSTREAM" to "127.0.0.1:1053"), TailscaleDnsCore.environment(plan))
        assertTrue(TailscaleDnsCore.describe(plan).contains("AdGuard filtering"))
    }

    @Test fun noOverrideWhenTailscaleIsOff() {
        val plan = TailscaleDnsCore.plan(true, true, false)
        assertFalse(plan.enabled)
        assertEquals("tailscale-off", plan.reason)
        assertTrue(TailscaleDnsCore.environment(plan).isEmpty())
    }

    @Test fun startingAdGuardKeepsTheOverrideForFailOpen() {
        val plan = TailscaleDnsCore.plan(adguardInstalled = true, adguardEnabled = true, tailscaleEnabled = true, adguardRunning = false)
        assertTrue(plan.enabled)
        assertEquals("adguard-starting", plan.reason)
        assertEquals(TailscaleDnsCore.FILTERING_UPSTREAM, plan.upstream)
        assertTrue(TailscaleDnsCore.describe(plan).contains("fail-open"))
    }

    @Test fun noOverrideWithoutAdGuard() {
        val missing = TailscaleDnsCore.plan(adguardInstalled = false, adguardEnabled = true, tailscaleEnabled = true)
        val off = TailscaleDnsCore.plan(adguardInstalled = true, adguardEnabled = false, tailscaleEnabled = true)
        assertFalse(missing.enabled); assertFalse(off.enabled)
        assertEquals("adguard-not-installed", missing.reason)
        assertEquals("adguard-off", off.reason)
        assertTrue(TailscaleDnsCore.environment(missing).isEmpty())
        assertTrue(TailscaleDnsCore.environment(off).isEmpty())
    }
}
