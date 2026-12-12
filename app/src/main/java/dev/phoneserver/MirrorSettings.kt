package dev.phoneserver

import android.content.Context

/** Saved MirrorCast choices. Small enough for SharedPreferences; no secret is stored here. */
class MirrorSettings(context: Context) {
    private val prefs = context.getSharedPreferences("mirror", Context.MODE_PRIVATE)

    fun options(): MirrorCore.Options = MirrorCore.Options(
        tier = prefs.getString("tier", null) ?: MirrorCore.DEFAULT_TIER,
        fps = prefs.getInt("fps", MirrorCore.DEFAULT_FPS),
        jpeg = prefs.getInt("jpeg", MirrorCore.DEFAULT_JPEG),
        audio = prefs.getString("audio", null) ?: "off",
        sampleRate = prefs.getInt("rate", MirrorCore.DEFAULT_RATE),
        notification = prefs.getString("notification", null) ?: "visible",
    ).sanitized()

    fun save(options: MirrorCore.Options) {
        val clean = options.sanitized()
        prefs.edit().putString("tier", clean.tier).putInt("fps", clean.fps).putInt("jpeg", clean.jpeg)
            .putString("audio", clean.audio).putInt("rate", clean.sampleRate)
            .putString("notification", clean.notification).apply()
    }

    /** The last refusal or failure, so the dashboard can explain why nothing is streaming. */
    var lastError: String?
        get() = prefs.getString("lastError", null)
        set(value) {
            prefs.edit().putString("lastError", value).apply()
        }
}

/**
 * Saved screenshot choices. A screenshot can come from `screencap` through root/Shizuku or from
 * the latest MirrorCast frame; these control the size and file format either way.
 */
class ScreenshotPrefs(context: Context) {
    private val prefs = context.getSharedPreferences("screenshot", Context.MODE_PRIVATE)

    var scalePercent: Int
        get() = prefs.getInt("scale", 100).coerceIn(10, 100)
        set(value) = prefs.edit().putInt("scale", value.coerceIn(10, 100)).apply()

    /** `png` (lossless, larger) or `jpeg` (smaller, quality applies). */
    var format: String
        get() = prefs.getString("format", "png")?.takeIf { it in setOf("png", "jpeg") } ?: "png"
        set(value) = prefs.edit().putString("format", if (value == "jpeg") "jpeg" else "png").apply()

    var quality: Int
        get() = prefs.getInt("quality", 90).coerceIn(30, 100)
        set(value) = prefs.edit().putInt("quality", value.coerceIn(30, 100)).apply()

    fun json() = org.json.JSONObject().put("scalePercent", scalePercent)
        .put("format", format).put("quality", quality)
}
