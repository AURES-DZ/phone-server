package dev.phoneserver

/**
 * How update checks, downloads and installs behave.
 *
 * The defaults are the common advice for a self-hosted server app: check regularly, tell the
 * user when a build is ready, download over Wi-Fi, and never change the install without them.
 */
data class UpdatePrefs(
    val channel: String = CHANNEL_STABLE,
    /** Hours between automatic checks; 0 means "only when I ask". */
    val checkEveryHours: Int = 6,
    val notify: Boolean = true,
    val autoDownload: Boolean = false,
    /** Install as soon as it is downloaded, without asking (only possible when the system allows it). */
    val autoInstall: Boolean = false,
    /** Check when the server or the app starts, not only on the timer. */
    val checkOnStart: Boolean = true,
    /** Check when the phone joins a Wi-Fi network. */
    val checkOnWifi: Boolean = true,
    val wifiOnly: Boolean = true,
    /**
     * Opt-in: automatic downloads may also start on a metered network. Off (the default), a
     * metered network defers the auto-download (see UpdateTransportCore.shouldDownloadNow);
     * [mayDownload] is unchanged and still applies the Wi-Fi rule above.
     */
    val allowMeteredDownload: Boolean = false,
    /** Keep the downloaded APK after a failed/old install so adb can still use it. */
    val keepApk: Boolean = true,
    val sound: Boolean = true,
) {
    companion object {
        const val CHANNEL_STABLE = "stable"
        const val CHANNEL_BETA = "beta"
    }
}

object UpdatePrefsCore {
    /** The values a fresh install starts with, and what "Recommended" restores. */
    val RECOMMENDED = UpdatePrefs()

    val INTERVALS = listOf(0, 1, 3, 6, 12, 24)

    /** Clamps anything a client sent to a value the app understands. */
    fun normalize(p: UpdatePrefs): UpdatePrefs = p.copy(
        channel = if (p.channel == UpdatePrefs.CHANNEL_BETA) UpdatePrefs.CHANNEL_BETA else UpdatePrefs.CHANNEL_STABLE,
        checkEveryHours = if (p.checkEveryHours in INTERVALS) p.checkEveryHours else RECOMMENDED.checkEveryHours,
    )

    /** Stable skips pre-releases; beta accepts everything. */
    fun accepts(p: UpdatePrefs, prerelease: Boolean): Boolean =
        p.channel == UpdatePrefs.CHANNEL_BETA || !prerelease

    /** Whether an automatic download may start right now. */
    fun mayDownload(p: UpdatePrefs, onWifi: Boolean): Boolean =
        p.autoDownload && (!p.wifiOnly || onWifi)

    /** True when [now] is at least one interval after [last] (milliseconds). */
    fun dueForCheck(p: UpdatePrefs, last: Long, now: Long): Boolean {
        if (p.checkEveryHours <= 0) return false
        return now - last >= p.checkEveryHours * 3600_000L
    }
}

