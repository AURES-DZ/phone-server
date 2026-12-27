package dev.phoneserver

/**
 * AURORA-14: the web identity roles for a dashboard skin, as packed ARGB ints.
 * Pure and Android-free so the mapping is JVM-testable without android.graphics.Color.
 *
 * The documented default identity (docs/BRANDING.md, `tests/token-parity.test.cjs`) is the
 * dashboard indigo pair: ps-light (accent #4f46e5, background #f6f7f9, text #15171c) and
 * ps-dark (accent #a6a2ff, background #101114, text #f0f1f5). The other skins converge on
 * the nearest light/dark palette of that identity; `oled` keeps ps-dark roles on true black.
 * Dynamic colour stays a per-device option in `Palette.create` and is never overridden here.
 */
object SkinPaletteCore {
    data class SkinRoles(
        val background: Int,
        val surface: Int,
        val text: Int,
        val accent: Int,
    )

    val PS_LIGHT = SkinRoles(argb("F6F7F9"), argb("FFFFFF"), argb("15171C"), argb("4F46E5"))
    val PS_DARK = SkinRoles(argb("101114"), argb("18191E"), argb("F0F1F5"), argb("A6A2FF"))
    val OLED = PS_DARK.copy(background = argb("000000"))

    private val DARK_SKINS = setOf("ps-dark", "midnight", "forest", "ember", "nordic", "terminal", "contrast-dark")
    private val LIGHT_SKINS = setOf("ps-light", "paper", "solar", "lavender", "contrast-light")
    private val ALIASES = mapOf("phoneserver-dark" to "ps-dark", "phoneserver-light" to "ps-light")

    /** Nearest web-identity roles for [skin]; unknown or absent skins fall back by [dark]. */
    fun rolesFor(skin: String?, dark: Boolean = false): SkinRoles {
        val normalized = skin?.trim()?.lowercase()?.let { ALIASES[it] ?: it }
        return when (normalized) {
            "oled" -> OLED
            in DARK_SKINS -> PS_DARK
            in LIGHT_SKINS -> PS_LIGHT
            else -> if (dark) PS_DARK else PS_LIGHT
        }
    }

    private fun argb(hex6: String): Int = (0xFF000000L or hex6.toLong(16)).toInt()
}
