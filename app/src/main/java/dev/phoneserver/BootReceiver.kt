package dev.phoneserver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.UserManager

/**
 * Brings the server back after a reboot, an unlock or an app update. Android may deliver the boot
 * broadcast before the credential-encrypted data is readable, and some OEMs kill background
 * services later; [BootWatchdog] is scheduled either way so a missed start repairs itself.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (!BootCore.isBootAction(intent.action)) return
        val unlocked = ctx.getSystemService(UserManager::class.java)?.isUserUnlocked != false
        if (!unlocked) {
            // Wait for ACTION_USER_UNLOCKED: reading Config here would touch locked storage.
            BootWatchdog.schedule(ctx)
            return
        }
        val cfg = Config(ctx)
        val resume = intent.action == Intent.ACTION_MY_PACKAGE_REPLACED && cfg.resumeAfterUpdate
        if (resume) cfg.resumeAfterUpdate = false
        if (BootCore.shouldStart(intent.action, cfg.autostart, unlocked, resume)) {
            try {
                ServerService.start(ctx)
            } catch (e: Exception) {
                Jobs.line("Autostart failed: ${e.message ?: e.javaClass.simpleName}")
            }
        }
        // Also schedule on a successful boot: the job is the safety net if Android or the OEM
        // stops the service later, and it keeps working across the next reboot.
        if (BootCore.shouldStart(intent.action, cfg.autostart, unlocked, resume)) {
            try {
                ServerService.start(ctx)
            } catch (e: Exception) {
                Jobs.line("Autostart failed: ${e.message ?: e.javaClass.simpleName}")
            }
        }
        // Re-arm the persisted timed-stop plan (REQ-20261223-120): the alarm does not survive
        // reboots. Unlocked path only: Config lives in credential-encrypted storage.
        runCatching { TimedStop.rearm(ctx) }
        // Also schedule on a successful boot: the job is the safety net if Android or the OEM
        // stops the service later, and it keeps working across the next reboot.
        BootWatchdog.schedule(ctx)
    }
}
