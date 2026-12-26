package dev.phoneserver

import org.json.JSONObject

/**
 * REQ-136 / REQ-140 Phase 1 appearance contract: `ui-prefs.json` (dashboard) is canonical,
 * `Config.appearance` is the native mirror and fallback, and this object is the one resolver
 * and translator between them. Pure and Android-free; unknown or malformed prefs fall back to
 * the legacy Config setting, never a crash.
 */
object AppearanceCore {
    data class Look(
        val skin: String,
        val dark: Boolean,
        val oled: Boolean,
        val dynamicAllowed: Boolean,
        /** "dashboard", "config" or "system". */
        val source: String,
        /** "fixed" or "system" (dashboard mode or config system). */
        val mode: String = "fixed",
    )

    /** Resolved look plus the Config.appearance value that mirrors it. */
    data class Mirror(
        val look: Look,
        val configAppearance: String,
        val mirrorChanged: Boolean,
    )

    val CONFIG_VALUES = listOf("system", "light", "dark", "oled")
    private val DARK = setOf("ps-dark", "oled", "midnight", "forest", "ember", "nordic", "terminal", "contrast-dark")
    private val LIGHT = setOf("ps-light", "paper", "solar", "lavender", "contrast-light")
    private val ALIASES = mapOf("phoneserver-dark" to "ps-dark", "phoneserver-light" to "ps-light")
    private val DYNAMIC_SKINS = setOf("ps-dark", "ps-light", "oled")

    /** Normalizes anything stored in Config.appearance or legacy ids to system/light/dark/oled. */
    fun normalizeConfigAppearance(raw: String?): String = when (raw?.trim()?.lowercase()) {
        "light", "ps-light", "phoneserver-light" -> "light"
        "dark", "ps-dark", "phoneserver-dark" -> "dark"
        "oled" -> "oled"
        else -> "system"
    }

    fun resolve(uiPrefsJson: String?, configAppearance: String, systemDark: Boolean, dynamicColor: Boolean): Look {
        val fallback = fallback(normalizeConfigAppearance(configAppearance), systemDark, dynamicColor)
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
                dynamicAllowed = dynamicColor && skin in DYNAMIC_SKINS, source = "dashboard",
                mode = if (mode == "fixed") "fixed" else "system")
        } catch (_: Exception) {
            fallback
        }
    }

    /** The Config.appearance mirror for a resolved look; system modes stay "system". */
    fun configMirror(look: Look): String = when {
        look.source == "system" || look.mode == "system" -> "system"
        look.oled -> "oled"
        look.dark -> "dark"
        else -> "light"
    }

    /** Resolves the look and returns the Config.appearance mirror the dashboard prefs require. */
    fun syncMirror(uiPrefsJson: String?, configAppearance: String, systemDark: Boolean, dynamicColor: Boolean): Mirror {
        val look = resolve(uiPrefsJson, configAppearance, systemDark, dynamicColor)
        val mirror = if (look.source == "dashboard") configMirror(look) else normalizeConfigAppearance(configAppearance)
        return Mirror(look, mirror, mirror != configAppearance)
    }

    /**
     * Writes a native Config.appearance choice into the canonical ui-prefs.json theme object.
     * Other dashboard preferences (layout, fonts, widgets) are kept; malformed input starts fresh.
     */
    fun prefsFromConfig(configAppearance: String, existingJson: String? = null): String {
        val normalized = normalizeConfigAppearance(configAppearance)
        val root = try {
            if (existingJson.isNullOrBlank()) JSONObject() else JSONObject(existingJson)
        } catch (_: Exception) {
            JSONObject()
        }
        val old = root.optJSONObject("theme")
        val oldLight = skinIn(old?.optString("light"), LIGHT) ?: "ps-light"
        val oldDark = skinIn(old?.optString("dark"), DARK) ?: "ps-dark"
        val theme = JSONObject()
        when (normalized) {
            "light" -> theme.put("mode", "fixed").put("skin", "ps-light")
            "dark" -> theme.put("mode", "fixed").put("skin", "ps-dark")
            "oled" -> theme.put("mode", "fixed").put("skin", "oled")
            else -> theme.put("mode", "system").put("light", oldLight).put("dark", oldDark)
        }
        root.put("theme", theme)
        return root.toString()
    }

    private fun skinIn(raw: String?, group: Set<String>): String? {
        val s = raw?.let { ALIASES[it] ?: it }
        return s?.takeIf { it in group }
    }

    private fun fallback(configAppearance: String, systemDark: Boolean, dynamicColor: Boolean): Look = when (configAppearance) {
        "light" -> Look("ps-light", dark = false, oled = false, dynamicAllowed = dynamicColor, source = "config")
        "dark" -> Look("ps-dark", dark = true, oled = false, dynamicAllowed = dynamicColor, source = "config")
        "oled" -> Look("oled", dark = true, oled = true, dynamicAllowed = dynamicColor, source = "config")
        else -> if (systemDark) Look("ps-dark", dark = true, oled = false, dynamicAllowed = dynamicColor, source = "system", mode = "system")
            else Look("ps-light", dark = false, oled = false, dynamicAllowed = dynamicColor, source = "system", mode = "system")
    }
}
