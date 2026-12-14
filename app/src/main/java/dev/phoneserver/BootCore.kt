package dev.phoneserver

/**
 * Decides whether a broadcast should bring the server back. Pure so the reboot matrix can be
 * tested without Android: credential-encrypted data is unavailable until the user unlocks, and a
 * package replacement only resumes when the update asked for it.
 */
object BootCore {
    const val BOOT_COMPLETED = "android.intent.action.BOOT_COMPLETED"
    const val LOCKED_BOOT_COMPLETED = "android.intent.action.LOCKED_BOOT_COMPLETED"
    const val USER_UNLOCKED = "android.intent.action.USER_UNLOCKED"
    const val PACKAGE_REPLACED = "android.intent.action.MY_PACKAGE_REPLACED"
    const val QUICKBOOT = "android.intent.action.QUICKBOOT_POWERON"
    const val HTC_QUICKBOOT = "com.htc.intent.action.QUICKBOOT_POWERON"

    /** Our own keepalive broadcast: an alarm that still fires in Doze, unlike a deferred job. */
    const val KEEPALIVE = "dev.phoneserver.KEEPALIVE"

    /** Every action that may arrive around a reboot, including the quick-boot broadcasts some OEMs send. */
    val ACTIONS = setOf(BOOT_COMPLETED, LOCKED_BOOT_COMPLETED, USER_UNLOCKED, PACKAGE_REPLACED, QUICKBOOT, HTC_QUICKBOOT, KEEPALIVE)

    /** The persisted watchdog's job id and cadence; it repairs a missed boot or an OEM kill. */
    const val WATCHDOG_JOB_ID = 0x4844
    const val WATCHDOG_MINUTES = 15L

    fun isBootAction(action: String?): Boolean = action in ACTIONS

    fun shouldStart(action: String?, autostart: Boolean, userUnlocked: Boolean, resumeAfterUpdate: Boolean): Boolean {
        if (!isBootAction(action)) return false
        // The server, Alpine root and settings live in credential-encrypted storage.
        if (!userUnlocked) return false
        if (action == PACKAGE_REPLACED) return resumeAfterUpdate || autostart
        return autostart
    }
}
