package dev.phoneserver

import org.json.JSONObject

/**
 * REQ-136 appearance application: resolves the dashboard's saved look (ui-prefs.json theme
 * skin/mode) into the native Android palette decision. Pure and Android-free; unknown or
 * malformed prefs fall back to the legacy Config.appearance setting, never a crash.
 */
object AppearanceCore {
    data class Look(
        val skin: String,
        val dark: Boolean,
        val oled: Boolean,
        val dynamicAllowed: Boolean,
        /** "dashboard", "config" or "system". */
        val source: String,
    )

    private val DARK = setOf("ps-dark", "oled", "midnight", "forest", "ember", "nordic", "terminal", "contrast-dark")
    private val LIGHT = setOf("ps-light", "paper", "solar", "lavender", "contrast-light")
    private val ALIASES = mapOf("phoneserver-dark" to "ps-dark", "phoneserver-light" to "ps-light")
    private val DYNAMIC_SKINS = setOf("ps-dark", "ps-light", "oled")

    fun resolve(uiPrefsJson: String?, configAppearance: String, systemDark: Boolean, dynamicColor: Boolean): Look {
        val fallback = fallback(configAppearance, systemDark, dynamicColor)
        if (uiPrefsJson.isNullOrBlank()) return fallback
        return try {
            val theme = JSONObject(uiPrefsJson).optJSONObject("theme") ?: return fallback
            val mode = theme.optString("mode", "system")
            val raw = if (mode == "fixed") theme.optString("skin") else {
                val pair = if (systemDark) theme.optString("dark") else theme.optString("light")
                pair.ifBlank { if (systemDark) "ps-dark" else "ps-light" }
            }
            val skin = ALIASES[raw] ?: raw
            if (skin !in DARK && skin !in LIGHT) return fallback
            val dark = skin in DARK
            Look(skin, dark, oled = skin == "oled",
                dynamicAllowed = dynamicColor && skin in DYNAMIC_SKINS, source = "dashboard")
        } catch (_: Exception) {
            fallback
        }
    }

    private fun fallback(configAppearance: String, systemDark: Boolean, dynamicColor: Boolean): Look = when (configAppearance) {
        "light" -> Look("ps-light", dark = false, oled = false, dynamicAllowed = dynamicColor, source = "config")
        "dark" -> Look("ps-dark", dark = true, oled = false, dynamicAllowed = dynamicColor, source = "config")
        "oled" -> Look("oled", dark = true, oled = true, dynamicAllowed = dynamicColor, source = "config")
        else -> if (systemDark) Look("ps-dark", dark = true, oled = false, dynamicAllowed = dynamicColor, source = "system")
            else Look("ps-light", dark = false, oled = false, dynamicAllowed = dynamicColor, source = "system")
    }
}
