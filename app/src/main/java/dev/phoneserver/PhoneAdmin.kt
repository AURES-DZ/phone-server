package dev.phoneserver

import android.app.Activity
import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import org.json.JSONObject

/** Receives the system's device-admin enable/disable events. */
class PhoneAdminReceiver : DeviceAdminReceiver() {
    override fun onEnabled(context: Context, intent: Intent) {
        Jobs.line("Device administrator enabled")
    }

    override fun onDisabled(context: Context, intent: Intent) {
        Jobs.line("Device administrator disabled")
    }
}

/**
 * The optional device administrator (lock, erase, reset password) and the device-owner check.
 * Activation is the system's own dialog, opened from the Android app, the dashboard link or the
 * Shizuku device-owner command. Nothing here runs unless the user activated the administrator.
 */
object PhoneAdmin {
    private fun dpm(ctx: Context) = ctx.getSystemService(DevicePolicyManager::class.java)
    fun component(ctx: Context) = ComponentName(ctx, PhoneAdminReceiver::class.java)

    fun active(ctx: Context): Boolean = runCatching { dpm(ctx).isAdminActive(component(ctx)) }.getOrDefault(false)
    fun owner(ctx: Context): Boolean = runCatching { dpm(ctx).isDeviceOwnerApp(ctx.packageName) }.getOrDefault(false)

    fun status(ctx: Context) = PhoneAdminCore.status(active(ctx), owner(ctx), Build.VERSION.SDK_INT)

    /** The system confirmation dialog. Nothing is granted until the user approves it there. */
    fun activation(ctx: Context): Intent = Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
        .putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, component(ctx))
        .putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION, ctx.getString(R.string.admin_explanation))

    fun lock(ctx: Context): Boolean {
        if (!PhoneAdminCore.canLock(active(ctx))) return false
        dpm(ctx).lockNow()
        return true
    }

    /** Erases everything on the phone. Callers must ask for [PhoneAdminCore.WIPE_CONFIRMATION] first. */
    fun wipe(ctx: Context): Boolean {
        if (!PhoneAdminCore.canWipe(active(ctx))) return false
        @Suppress("DEPRECATION")
        dpm(ctx).wipeData(0)
        return true
    }

    @Suppress("DEPRECATION")
    fun resetPassword(ctx: Context, password: String): Boolean {
        if (!PhoneAdminCore.canResetPassword(active(ctx))) return false
        if (!PhoneAdminCore.validPassword(password)) return false
        dpm(ctx).resetPassword(password, 0)
        return true
    }

    /**
     * Asks the system to refuse this app's uninstall. Only a device owner may; a plain
     * administrator returns false and relies on Android's own block while it stays active.
     */
    fun setUninstallBlocked(ctx: Context, on: Boolean): Boolean {
        if (!owner(ctx)) return false
        return runCatching { dpm(ctx).setUninstallBlocked(component(ctx), ctx.packageName, on); true }.getOrDefault(false)
    }

    /** Turns the administrator off, which lets Android uninstall the app. Gate it with the password. */
    fun deactivate(ctx: Context): Boolean =
        runCatching { dpm(ctx).removeActiveAdmin(component(ctx)); true }.getOrDefault(false)

    fun activationJson(ctx: Context) = JSONObject().put("active", active(ctx))
        .put("owner", owner(ctx)).put("sdk", Build.VERSION.SDK_INT)
}

/** `phoneserver://admin`: shows the system's add-administrator dialog, then closes. */
class AdminActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!PhoneAdmin.active(this)) {
            @Suppress("DEPRECATION")
            startActivityForResult(PhoneAdmin.activation(this), REQUEST)
        } else finish()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST) finish()
    }

    private companion object {
        const val REQUEST = 1
    }
}
