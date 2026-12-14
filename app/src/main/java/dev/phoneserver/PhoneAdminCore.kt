package dev.phoneserver

import org.json.JSONObject

/**
 * Rules for the optional Android device administrator: lock, erase and reset the phone's
 * password. Pure and Android-free so the dangerous-action guards are unit-tested.
 */
object PhoneAdminCore {
    /** The user must type this before an erase; an accidental tap can never wipe a phone. */
    const val WIPE_CONFIRMATION = "ERASE"

    /** A device-admin password: 4–64 characters and not all spaces. */
    fun validPassword(password: String): Boolean =
        password.length in 4..64 && password.any { !it.isWhitespace() }

    fun wipeConfirmed(confirmation: String): Boolean = confirmation.trim() == WIPE_CONFIRMATION

    fun canLock(active: Boolean) = active
    fun canWipe(active: Boolean) = active
    fun canResetPassword(active: Boolean) = active

    /**
     * Only a device owner can ask the system to refuse the uninstall; a plain device administrator
     * already blocks it until it is deactivated, which the app gates with the dashboard password.
     */
    fun canBlockUninstall(owner: Boolean) = owner

    /** What the dashboard and MCP report about the administrator. */
    fun status(active: Boolean, owner: Boolean, sdk: Int) = JSONObject()
        .put("active", active)
        .put("owner", owner)
        .put("canLock", canLock(active))
        .put("canWipe", canWipe(active))
        .put("canResetPassword", canResetPassword(active))
        .put("canBlockUninstall", canBlockUninstall(owner))
        .put("wipeConfirmation", WIPE_CONFIRMATION)
        .put("ownerNote", if (owner) "This app is the device owner."
        else if (sdk >= 24) "Device owner needs a factory-reset phone: adb shell dpm set-device-owner dev.phoneserver/.PhoneAdminReceiver"
        else "Device owner is not supported on this Android version.")
}
