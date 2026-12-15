package dev.phoneserver

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The metered opt-in (`allowMeteredDownload`, default off) and its boundary with the older
 * gates: [UpdatePrefsCore.mayDownload] keeps its exact Wi-Fi semantics, and the transport
 * gate ([UpdateTransportCore.shouldDownloadNow], as wired in Updater.afterCheck) is what
 * defers metered and low-battery auto-downloads.
 */
class UpdatePrefsMeteredTest {
    @Test fun meteredOptInDefaultsOff() {
        assertFalse(UpdatePrefs().allowMeteredDownload)
        assertFalse(UpdatePrefsCore.RECOMMENDED.allowMeteredDownload)
    }

    @Test fun mayDownloadSemanticsAreUnchangedByTheMeteredOptIn() {
        // The pre-existing Wi-Fi rule behaves exactly as before, opt-in or not.
        assertFalse(UpdatePrefsCore.mayDownload(
            UpdatePrefs(autoDownload = true, wifiOnly = true, allowMeteredDownload = true), onWifi = false))
        assertTrue(UpdatePrefsCore.mayDownload(
            UpdatePrefs(autoDownload = true, wifiOnly = true, allowMeteredDownload = true), onWifi = true))
        assertTrue(UpdatePrefsCore.mayDownload(
            UpdatePrefs(autoDownload = true, wifiOnly = false), onWifi = false))
        assertFalse(UpdatePrefsCore.mayDownload(
            UpdatePrefs(autoDownload = false, allowMeteredDownload = true), onWifi = true))
    }

    @Test fun transportGateDefersMeteredAndLowBatteryOnly() {
        val metered = UpdateTransportCore.TierInputs(meteredNetwork = true, charging = true)
        assertFalse(UpdateTransportCore.shouldDownloadNow(metered, autoDownload = true))
        assertTrue(UpdateTransportCore.shouldDownloadNow(
            metered, autoDownload = true, allowMeteredDownload = true))

        val lowBattery = UpdateTransportCore.TierInputs(batteryPercent = 10, charging = false)
        assertFalse(UpdateTransportCore.shouldDownloadNow(lowBattery, autoDownload = true))
        // Charging overrides the battery deferral; unmetered+charged is unchanged.
        assertTrue(UpdateTransportCore.shouldDownloadNow(
            UpdateTransportCore.TierInputs(batteryPercent = 10, charging = true), autoDownload = true))
        assertTrue(UpdateTransportCore.shouldDownloadNow(
            UpdateTransportCore.TierInputs(charging = true), autoDownload = true))
        assertFalse(UpdateTransportCore.shouldDownloadNow(
            UpdateTransportCore.TierInputs(charging = true), autoDownload = false))
    }
}
