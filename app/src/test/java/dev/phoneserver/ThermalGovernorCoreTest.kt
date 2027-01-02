package dev.phoneserver

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class ThermalGovernorCoreTest {
    private fun tempDir(): File = Files.createTempDirectory("thermal-governor-test").toFile()

    private fun zone(root: File, name: String, type: String, raw: String) {
        val dir = File(root, name).apply { mkdirs() }
        File(dir, "type").writeText(type)
        File(dir, "temp").writeText(raw)
    }

    @Test fun defaultsAre80CWithFiveDegreeHysteresis() {
        val s = ThermalGovernorCore.Settings()
        assertEquals(80.0, s.maxCpuTempC, 0.0)
        assertEquals(5.0, s.hysteresisC, 0.0)
        assertEquals(75.0, ThermalGovernorCore.resumeAtC(s), 0.0)
        assertTrue(ThermalGovernorCore.validate(s).ok)
    }

    @Test fun pausesAtTheCeilingAndResumesOnlyAfterHysteresis() {
        val s = ThermalGovernorCore.Settings(maxCpuTempC = 80.0)
        assertEquals(ThermalGovernorCore.Action.NONE, ThermalGovernorCore.decide(false, 79.9, s).action)
        assertEquals(ThermalGovernorCore.Action.PAUSE, ThermalGovernorCore.decide(false, 80.0, s).action)
        assertEquals(ThermalGovernorCore.Action.PAUSE, ThermalGovernorCore.decide(false, 84.2, s).action)
        assertTrue(ThermalGovernorCore.decide(false, 80.0, s).paused)

        // Paused: still hot or inside the 5 °C hysteresis band -> stay paused.
        assertEquals(ThermalGovernorCore.Action.NONE, ThermalGovernorCore.decide(true, 90.0, s).action)
        assertEquals(ThermalGovernorCore.Action.NONE, ThermalGovernorCore.decide(true, 75.1, s).action)
        assertEquals(ThermalGovernorCore.Action.RESUME, ThermalGovernorCore.decide(true, 75.0, s).action)
        assertEquals(ThermalGovernorCore.Action.RESUME, ThermalGovernorCore.decide(true, 70.0, s).action)
        assertFalse(ThermalGovernorCore.decide(true, 75.0, s).paused)
        // After resuming, a warm-but-under-ceiling reading does not pause again.
        assertEquals(ThermalGovernorCore.Action.NONE, ThermalGovernorCore.decide(false, 78.0, s).action)
    }

    @Test fun noUsableReadingNeverChangesState() {
        val s = ThermalGovernorCore.Settings()
        assertEquals(ThermalGovernorCore.Action.NONE, ThermalGovernorCore.decide(false, null, s).action)
        assertEquals(ThermalGovernorCore.Action.NONE, ThermalGovernorCore.decide(true, null, s).action)
        assertTrue(ThermalGovernorCore.decide(true, null, s).paused)
        assertEquals(ThermalGovernorCore.Action.NONE, ThermalGovernorCore.decide(false, Double.NaN, s).action)
    }

    @Test fun customCeilingAndHysteresis() {
        val s = ThermalGovernorCore.Settings(maxCpuTempC = 65.0, hysteresisC = 3.0)
        assertEquals(62.0, ThermalGovernorCore.resumeAtC(s), 0.0)
        assertEquals(ThermalGovernorCore.Action.PAUSE, ThermalGovernorCore.decide(false, 65.0, s).action)
        assertEquals(ThermalGovernorCore.Action.NONE, ThermalGovernorCore.decide(true, 62.1, s).action)
        assertEquals(ThermalGovernorCore.Action.RESUME, ThermalGovernorCore.decide(true, 62.0, s).action)
    }

    @Test fun validatesCeilingBoundsAndHysteresis() {
        assertFalse(ThermalGovernorCore.validate(ThermalGovernorCore.Settings(maxCpuTempC = 39.0)).ok)
        assertFalse(ThermalGovernorCore.validate(ThermalGovernorCore.Settings(maxCpuTempC = 101.0)).ok)
        assertFalse(ThermalGovernorCore.validate(ThermalGovernorCore.Settings(maxCpuTempC = Double.NaN)).ok)
        assertFalse(ThermalGovernorCore.validate(ThermalGovernorCore.Settings(hysteresisC = -1.0)).ok)
        assertFalse(ThermalGovernorCore.validate(ThermalGovernorCore.Settings(hysteresisC = 25.0)).ok)
        assertTrue(ThermalGovernorCore.validate(ThermalGovernorCore.Settings(maxCpuTempC = 40.0)).ok)
        assertTrue(ThermalGovernorCore.validate(ThermalGovernorCore.Settings(maxCpuTempC = 100.0)).ok)
    }

    @Test fun readsThermalZoneDirectoriesAndIgnoresNonCpuSensors() {
        val root = tempDir()
        try {
            zone(root, "thermal_zone0", "battery", "45000")
            zone(root, "thermal_zone1", "soc", "99")
            zone(root, "thermal_zone2", "cpu-0-0-usr", "61000")
            zone(root, "thermal_zone3", "tsens_tz_sensor12", "73500")
            zone(root, "thermal_zone4", "cpu-1-1-usr", "n/a")
            File(root, "thermal_zone5").mkdirs() // missing type/temp files
            assertEquals(73.5, ThermalGovernorCore.cpuTempC(root)!!, 0.0)
        } finally { root.deleteRecursively() }
    }

    @Test fun missingSensorDirectoryReturnsNull() {
        val root = File(tempDir(), "does-not-exist")
        assertNull(ThermalGovernorCore.cpuTempC(root))
        assertNull(ThermalGovernorCore.parseZones(emptyList()))
    }

    @Test fun governorSettingsPersistAndValidateTheCeiling() {
        val defaults = AiResourceGovernorCore.parseSettings(JSONObject())
        assertEquals(80.0, defaults.maxCpuTempC, 0.0)
        val custom = defaults.copy(maxCpuTempC = 72.0)
        val json = AiResourceGovernorCore.settingsJson(custom)
        assertEquals(72.0, json.getDouble("maxCpuTempC"), 0.0)
        val parsed = AiResourceGovernorCore.parseSettings(json)
        assertEquals(72.0, parsed.maxCpuTempC, 0.0)
        assertTrue(AiResourceGovernorCore.validate(custom).ok)
        assertFalse(AiResourceGovernorCore.validate(defaults.copy(maxCpuTempC = 20.0)).ok)
    }
}
