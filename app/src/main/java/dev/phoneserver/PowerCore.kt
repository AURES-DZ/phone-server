package dev.phoneserver

/**
 * The power profiles offered by Settings. Pure data and validation, so the reason for each
 * value is testable without Android. Actual changes live in [Power].
 */
object PowerCore {
    const val EXTREME = "extreme"
    const val BALANCED = "balanced"
    const val SAVER = "saver"
    const val MAX = "max"

    /** One profile: what it promises, and the settings the server can really change. */
    class Profile(
        val id: String,
        val title: String,
        val summary: String,
        /** Minutes before the dashboard drifts into its dim standby view. */
        val standbyMinutes: Int,
        /** Android battery saver: null leaves it alone. Needs Shizuku (or an ADB grant). */
        val lowPower: Boolean?,
        /** Screen brightness in percent: null leaves it alone. Needs Shizuku. */
        val brightness: Int?,
        /** Fixed performance mode: null leaves it alone. Needs Shizuku on Android 11+. */
        val fixedPerformance: Boolean?,
    )

    val PROFILES: List<Profile> = listOf(
        Profile(
            EXTREME, "Ultimate",
            "Everything stays awake: no dimming, full brightness and fixed performance. Use while charging or when modules must never wait.",
            standbyMinutes = 60, lowPower = false, brightness = 100, fixedPerformance = true,
        ),
        Profile(
            BALANCED, "Balanced (recommended)",
            "Best for everyday use: the CPU and Wi-Fi sleep when idle on battery, and the screen dims after ten idle minutes.",
            standbyMinutes = 10, lowPower = false, brightness = null, fixedPerformance = false,
        ),
        Profile(
            SAVER, "Battery saver",
            "Dims sooner and turns on Android's battery saver. On battery the server may answer later and background work can wait.",
            standbyMinutes = 5, lowPower = true, brightness = 60, fixedPerformance = false,
        ),
        Profile(
            MAX, "Maximum saver",
            "For a phone on a small battery: dims after two minutes, low brightness and battery saver. The server process still runs.",
            standbyMinutes = 2, lowPower = true, brightness = 35, fixedPerformance = false,
        ),
    )

    fun normalize(id: String?): String = PROFILES.firstOrNull { it.id == id }?.id ?: BALANCED

    fun profile(id: String?): Profile = PROFILES.first { it.id == normalize(id) }

    fun json(): org.json.JSONArray = org.json.JSONArray().apply {
        PROFILES.forEach { p ->
            put(
                org.json.JSONObject()
                    .put("id", p.id)
                    .put("title", p.title)
                    .put("summary", p.summary)
                    .put("standbyMinutes", p.standbyMinutes)
                    .put("lowPower", p.lowPower ?: org.json.JSONObject.NULL)
                    .put("brightness", p.brightness ?: org.json.JSONObject.NULL)
                    .put("fixedPerformance", p.fixedPerformance ?: org.json.JSONObject.NULL)
            )
        }
    }

    /** What still needs Shizuku, so the UI can be honest instead of pretending it applied. */
    fun privilegedParts(p: Profile): List<String> = buildList {
        if (p.lowPower != null) add("Android battery saver")
        if (p.brightness != null) add("screen brightness")
        if (p.fixedPerformance != null) add("fixed performance mode")
    }

    /** Accepts only a real Android package name before it is put into a shell command. */
    fun validPackage(name: String?): Boolean {
        if (name.isNullOrBlank() || name.length > 255) return false
        return name.matches(Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+"))
    }

    /** "3 h 20 min" for the app-use list. */
    fun duration(millis: Long): String {
        val min = (millis / 60_000).coerceAtLeast(0)
        if (min < 60) return "$min min"
        val h = min / 60
        val m = min % 60
        return if (m == 0L) "$h h" else "$h h $m min"
    }

    /** Launches a package by its launcher category, so no activity name has to be guessed. */
    fun launchCommand(pkg: String): String = "monkey -p '$pkg' -c android.intent.category.LAUNCHER 1"

    /**
     * Search and ordering for the Phone control app list. Empty query keeps everything; matching
     * ignores case and reads both the label and the package name. Pure for JVM tests.
     */
    fun filterApps(apps: org.json.JSONArray, query: String, usedOnly: Boolean = false): org.json.JSONArray {
        val q = query.trim().lowercase()
        val rows = ArrayList<org.json.JSONObject>()
        for (i in 0 until apps.length()) {
            val a = apps.optJSONObject(i) ?: continue
            if (usedOnly && a.optLong("ms", 0) <= 0) continue
            if (q.isNotEmpty() &&
                !a.optString("name").lowercase().contains(q) &&
                !a.optString("package").lowercase().contains(q)
            ) continue
            rows.add(a)
        }
        rows.sortWith(
            if (usedOnly) compareByDescending<org.json.JSONObject> { it.optLong("ms", 0) }
                .thenBy { it.optString("name").lowercase() }
            else compareBy<org.json.JSONObject> { it.optString("name").lowercase() }
                .thenBy { it.optString("package") }
        )
        return org.json.JSONArray(rows)
    }
}

