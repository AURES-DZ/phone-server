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
}
