package dev.phoneserver

/**
 * Pure rules for the runtime edition (Full/Lite) switch, including applying it to a whole
 * cluster. The build-time flag is `BuildConfig.LITE`; this adds the runtime switch the maintainer
 * asked for: one phone can move the whole cluster into Lite mode without the host noticing,
 * because Lite only hides the heavy "full" modules from the catalog — the server, DNS and the
 * running services keep working unchanged.
 */
object EditionCore {
    const val FULL = "full"
    const val LITE = "lite"

    /** All valid mode names. */
    val MODES = listOf(FULL, LITE)

    /** Normalizes [mode] to a valid mode; anything unknown is [FULL]. */
    fun normalize(mode: String?): String = mode?.trim()?.lowercase().takeIf { it in MODES } ?: FULL

    fun isLite(mode: String?): Boolean = normalize(mode) == LITE

    /**
     * Whether a catalog app is part of the core that Lite keeps. Apps marked `"edition": "full"`
     * in apps.json are hidden in Lite, exactly like the build-time Lite flavor does.
     */
    fun isCoreApp(edition: String?): Boolean = edition?.trim()?.lowercase() != FULL

    /**
     * The members a mode change has to reach: every known member except this phone. Returns an
     * empty list when the cluster has no other members, so applying locally is enough.
     */
    fun clusterApplyPlan(memberIds: List<String>, selfId: String): List<String> =
        memberIds.filter { it.isNotBlank() && it != selfId }.distinct()

    /**
     * The local change plus the cluster calls for switching to [mode]: the pair
     * (localMode, memberIds to call). Pure, so the cluster wiring and the tests share one rule.
     */
    fun switchPlan(mode: String?, memberIds: List<String>, selfId: String): Pair<String, List<String>> =
        normalize(mode) to clusterApplyPlan(memberIds, selfId)
}
