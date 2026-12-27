package dev.phoneserver

import org.junit.Assert.assertEquals
import org.junit.Test

/** AURORA-14: skin -> web-identity roles mapping (docs/BRANDING.md default identity). */
class SkinPaletteCoreTest {
    @Test fun psLightIsTheDocumentedLightIdentity() {
        val r = SkinPaletteCore.rolesFor("ps-light")
        assertEquals(0xFFF6F7F9.toInt(), r.background)
        assertEquals(0xFFFFFFFF.toInt(), r.surface)
        assertEquals(0xFF15171C.toInt(), r.text)
        assertEquals(0xFF4F46E5.toInt(), r.accent)
    }

    @Test fun psDarkIsTheDocumentedDarkIdentity() {
        val r = SkinPaletteCore.rolesFor("ps-dark")
        assertEquals(0xFF101114.toInt(), r.background)
        assertEquals(0xFF18191E.toInt(), r.surface)
        assertEquals(0xFFF0F1F5.toInt(), r.text)
        assertEquals(0xFFA6A2FF.toInt(), r.accent)
    }

    @Test fun oledKeepsDarkRolesOnTrueBlack() {
        val r = SkinPaletteCore.rolesFor("oled")
        assertEquals(0xFF000000.toInt(), r.background)
        assertEquals(SkinPaletteCore.PS_DARK.accent, r.accent)
        assertEquals(SkinPaletteCore.PS_DARK.text, r.text)
    }

    @Test fun otherSkinsConvergeOnTheNearestIdentityPalette() {
        for (skin in listOf("midnight", "forest", "ember", "nordic", "terminal", "contrast-dark")) {
            assertEquals(skin, SkinPaletteCore.PS_DARK, SkinPaletteCore.rolesFor(skin))
        }
        for (skin in listOf("paper", "solar", "lavender", "contrast-light")) {
            assertEquals(skin, SkinPaletteCore.PS_LIGHT, SkinPaletteCore.rolesFor(skin))
        }
    }

    @Test fun legacyAliasesAndCasingNormalize() {
        assertEquals(SkinPaletteCore.PS_DARK, SkinPaletteCore.rolesFor("phoneserver-dark"))
        assertEquals(SkinPaletteCore.PS_LIGHT, SkinPaletteCore.rolesFor(" PhoneServer-Light "))
        assertEquals(SkinPaletteCore.PS_DARK, SkinPaletteCore.rolesFor("PS-DARK"))
    }

    @Test fun unknownSkinFallsBackByDarkFlagNeverCrashes() {
        assertEquals(SkinPaletteCore.PS_DARK, SkinPaletteCore.rolesFor(null, dark = true))
        assertEquals(SkinPaletteCore.PS_LIGHT, SkinPaletteCore.rolesFor(null, dark = false))
        assertEquals(SkinPaletteCore.PS_LIGHT, SkinPaletteCore.rolesFor(""))
        assertEquals(SkinPaletteCore.PS_DARK, SkinPaletteCore.rolesFor("no-such-skin", dark = true))
    }
}
