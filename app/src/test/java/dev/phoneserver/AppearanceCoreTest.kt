package dev.phoneserver

import org.junit.Assert.*
import org.junit.Test

class AppearanceCoreTest {
    @Test fun skinsFollowDashboardPrefs() {
        val dark = AppearanceCore.resolve("""{"theme":{"mode":"fixed","skin":"ps-dark"}}""", "system", false, true)
        assertEquals("ps-dark", dark.skin); assertTrue(dark.dark); assertFalse(dark.oled); assertEquals("dashboard", dark.source)
        val light = AppearanceCore.resolve("""{"theme":{"mode":"fixed","skin":"ps-light"}}""", "dark", true, true)
        assertEquals("ps-light", light.skin); assertFalse(light.dark)
        val oled = AppearanceCore.resolve("""{"theme":{"mode":"fixed","skin":"oled"}}""", "light", false, true)
        assertEquals("oled", oled.skin); assertTrue(oled.dark); assertTrue(oled.oled)
        val midnight = AppearanceCore.resolve("""{"theme":{"mode":"fixed","skin":"midnight"}}""", "light", false, true)
        assertEquals("midnight", midnight.skin); assertTrue(midnight.dark); assertFalse(midnight.oled)
    }

    @Test fun systemModeUsesLightDarkPairAndAliases() {
        val json = """{"theme":{"mode":"system","light":"paper","dark":"forest"}}"""
        assertEquals("paper", AppearanceCore.resolve(json, "dark", false, true).skin)
        assertEquals("forest", AppearanceCore.resolve(json, "light", true, true).skin)
        assertFalse(AppearanceCore.resolve(json, "dark", false, true).dark)
        assertTrue(AppearanceCore.resolve(json, "light", true, true).dark)
        // Legacy skin ids keep migrating instead of resetting the user's look.
        assertEquals("ps-dark", AppearanceCore.resolve("""{"theme":{"mode":"fixed","skin":"phoneserver-dark"}}""", "light", false, true).skin)
        assertEquals("ps-light", AppearanceCore.resolve("""{"theme":{"mode":"fixed","skin":"phoneserver-light"}}""", "dark", true, true).skin)
    }

    @Test fun invalidOrMissingPrefsFallBackToConfig() {
        val missing = AppearanceCore.resolve(null, "dark", false, true)
        assertEquals("ps-dark", missing.skin); assertEquals("config", missing.source); assertTrue(missing.dark)
        val garbage = AppearanceCore.resolve("not json", "oled", false, true)
        assertEquals("oled", garbage.skin); assertTrue(garbage.oled); assertEquals("config", garbage.source)
        val unknown = AppearanceCore.resolve("""{"theme":{"mode":"fixed","skin":"gone"}}""", "light", true, true)
        assertEquals("ps-light", unknown.skin); assertEquals("config", unknown.source)
        val system = AppearanceCore.resolve("{}", "system", true, true)
        assertEquals("ps-dark", system.skin); assertEquals("system", system.source)
    }

    @Test fun customSkinsMapToNearestPalette() {
        // A dark custom skin keeps the dark curated palette; dynamic wallpaper colours stay only
        // on the neutral skins so an explicit brand skin is not overridden by the system palette.
        val forest = AppearanceCore.resolve("""{"theme":{"mode":"fixed","skin":"forest"}}""", "system", false, true)
        assertTrue(forest.dark); assertFalse(forest.dynamicAllowed)
        val paper = AppearanceCore.resolve("""{"theme":{"mode":"fixed","skin":"paper"}}""", "system", true, true)
        assertFalse(paper.dark); assertFalse(paper.dynamicAllowed)
        val base = AppearanceCore.resolve("""{"theme":{"mode":"fixed","skin":"ps-dark"}}""", "system", false, true)
        assertTrue(base.dynamicAllowed)
        val noDynamic = AppearanceCore.resolve("""{"theme":{"mode":"fixed","skin":"ps-dark"}}""", "system", false, false)
        assertFalse(noDynamic.dynamicAllowed)
    }

    @Test fun configMirrorFollowsDashboardLook() {
        val oled = AppearanceCore.resolve("""{"theme":{"mode":"fixed","skin":"oled"}}""", "light", false, true)
        assertEquals("oled", AppearanceCore.configMirror(oled))
        val dark = AppearanceCore.resolve("""{"theme":{"mode":"fixed","skin":"forest"}}""", "light", false, true)
        assertEquals("dark", AppearanceCore.configMirror(dark))
        val light = AppearanceCore.resolve("""{"theme":{"mode":"fixed","skin":"paper"}}""", "dark", true, true)
        assertEquals("light", AppearanceCore.configMirror(light))
        val system = AppearanceCore.resolve("""{"theme":{"mode":"system","light":"solar","dark":"nordic"}}""", "dark", false, true)
        assertEquals("system", AppearanceCore.configMirror(system))
        assertEquals("system", system.mode)
        val synced = AppearanceCore.syncMirror("""{"theme":{"mode":"fixed","skin":"oled"}}""", "light", false, true)
        assertEquals("oled", synced.configAppearance); assertTrue(synced.mirrorChanged); assertEquals("oled", synced.look.skin)
        val unchanged = AppearanceCore.syncMirror(null, "dark", false, true)
        assertEquals("dark", unchanged.configAppearance); assertFalse(unchanged.mirrorChanged)
        val followsSystem = AppearanceCore.syncMirror("""{"theme":{"mode":"system","light":"paper","dark":"forest"}}""", "dark", false, true)
        assertEquals("system", followsSystem.configAppearance); assertTrue(followsSystem.mirrorChanged)
        assertEquals("system", AppearanceCore.normalizeConfigAppearance("garbage"))
        assertEquals("light", AppearanceCore.normalizeConfigAppearance("phoneserver-light"))
        assertEquals("dark", AppearanceCore.normalizeConfigAppearance("PS-DARK"))
        assertEquals("oled", AppearanceCore.normalizeConfigAppearance(" OLED "))
    }

    @Test fun nativeConfigRoundTripsIntoDashboardPrefs() {
        val fromOled = AppearanceCore.prefsFromConfig("oled")
        val lookOled = AppearanceCore.resolve(fromOled, "system", false, true)
        assertEquals("oled", lookOled.skin); assertEquals("dashboard", lookOled.source); assertTrue(lookOled.oled)
        val fromDark = AppearanceCore.prefsFromConfig("dark")
        assertEquals("ps-dark", AppearanceCore.resolve(fromDark, "light", false, true).skin)
        val fromLight = AppearanceCore.prefsFromConfig("light")
        assertEquals("ps-light", AppearanceCore.resolve(fromLight, "dark", true, true).skin)
        val fromSystem = AppearanceCore.prefsFromConfig("system", """{"v":3,"layout":{"shell":"rail"},"theme":{"mode":"system","light":"paper","dark":"forest"}}""")
        val sysLight = AppearanceCore.resolve(fromSystem, "dark", false, true)
        assertEquals("paper", sysLight.skin); assertEquals("system", sysLight.mode)
        assertEquals("forest", AppearanceCore.resolve(fromSystem, "light", true, true).skin)
        assertTrue(fromSystem.contains("\"layout\""))
        val fixedWins = AppearanceCore.resolve(AppearanceCore.prefsFromConfig("oled", """{"theme":{"mode":"system","light":"paper","dark":"forest"}}"""), "system", false, true)
        assertEquals("oled", fixedWins.skin)
    }

    @Test fun persistenceAfterRestartIsStableAndMalformedSafe() {
        val saved = AppearanceCore.prefsFromConfig("dark", """{"v":2,"layout":{"shell":"rail"},"theme":{"mode":"fixed","skin":"oled"}}""")
        val first = AppearanceCore.resolve(saved, "system", false, true)
        val again = AppearanceCore.resolve(saved, "system", false, true)
        assertEquals(first, again); assertEquals("ps-dark", first.skin); assertEquals("dashboard", first.source)
        val repaired = AppearanceCore.prefsFromConfig("light", "not json")
        assertEquals("ps-light", AppearanceCore.resolve(repaired, "system", false, true).skin)
        val malformedExisting = AppearanceCore.prefsFromConfig("oled", """{"theme":"broken""")
        assertEquals("oled", AppearanceCore.resolve(malformedExisting, "system", false, true).skin)
        val garbage = AppearanceCore.resolve("""{"theme":{"mode":"fixed","skin":"gone"}}""", "garbage", false, true)
        assertEquals("ps-light", garbage.skin); assertEquals("system", garbage.source)
        val badSync = AppearanceCore.syncMirror("not json", "bogus", false, true)
        assertEquals("system", badSync.configAppearance); assertTrue(badSync.mirrorChanged)
        val roundTrip = AppearanceCore.syncMirror(AppearanceCore.prefsFromConfig("dark", saved), "system", false, true)
        assertEquals("dark", roundTrip.configAppearance); assertEquals("ps-dark", roundTrip.look.skin); assertTrue(roundTrip.mirrorChanged)
    }
}
