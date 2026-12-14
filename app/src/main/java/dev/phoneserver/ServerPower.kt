package dev.phoneserver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import org.json.JSONObject

/**
 * Owns the server's CPU and Wi-Fi wake locks. One policy, in [ServerPowerCore]: hold them while
 * charging or while an install/update/deploy/backup runs; release them on battery when idle.
 *
 * Before 1.0.13 the service acquired a partial wake lock and a `WIFI_MODE_FULL_HIGH_PERF` lock in
 * `onCreate` and kept both until it was stopped, which prevented the CPU from sleeping and kept
 * the Wi-Fi radio out of power save around the clock. That was the largest self-inflicted part of
 * the reported battery drain.
 */
object ServerPower {
    private var app: Context? = null
    private var wake: PowerManager.WakeLock? = null
    private var wifi: WifiManager.WifiLock? = null
    private var wakeHeld = false
    private var wifiHeld = false
    @Volatile private var charging = false
    @Volatile private var job = false
    @Volatile private var backup = false
    @Volatile private var ultimate = false

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_POWER_CONNECTED -> { charging = true; apply() }
                Intent.ACTION_POWER_DISCONNECTED -> { charging = false; apply() }
            }
        }
    }

    @Synchronized
    fun start(context: Context) {
        if (app != null) return
        val ctx = context.applicationContext
        app = ctx
        wake = ctx.getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "phone-server:server")
            .apply { setReferenceCounted(false) }
        @Suppress("DEPRECATION")
        wifi = ctx.getSystemService(WifiManager::class.java)
            .createWifiLock(WifiManager.WIFI_MODE_FULL, "phone-server:server")
            .apply { setReferenceCounted(false) }
        charging = isCharging(ctx)
        job = Jobs.running
        backup = BackupJob.running
        ultimate = isUltimate(ctx)
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
        }
        try {
            if (Build.VERSION.SDK_INT >= 33) ctx.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            else ctx.registerReceiver(receiver, filter)
        } catch (_: Exception) {
            // A receiver failure must not stop the server; the next poll of power_status still reports it.
        }
        apply()
    }

    /** Called by [Jobs] when the current install/update/deploy/restore starts or ends. */
    @Synchronized
    fun setJobActive(active: Boolean) {
        if (job == active) return
        job = active
        apply()
    }

    /** Called by [BackupJob] while a whole-server backup is being written. */
    @Synchronized
    fun setBackupActive(active: Boolean) {
        if (backup == active) return
        backup = active
        apply()
    }

    /** Re-read the saved profile after the user changes it in Phone control. */
    @Synchronized
    fun refreshProfile(ctx: Context) {
        val next = isUltimate(ctx)
        if (ultimate == next) return
        ultimate = next
        apply()
    }

    @Synchronized
    fun stop() {
        val ctx = app ?: return
        try { ctx.unregisterReceiver(receiver) } catch (_: Exception) {}
        release()
        wake = null
        wifi = null
        app = null
        charging = false
        job = false
        backup = false
        ultimate = false
    }

    /** What `power_status` shows: whether the locks are held and why. Safe before the server starts. */
    @Synchronized
    fun status(ctx: Context? = null): JSONObject {
        val c = app ?: ctx?.applicationContext
        val plugged = if (c != null) isCharging(c) else charging
        val interactive = c?.getSystemService(PowerManager::class.java)?.isInteractive ?: true
        // The power broadcast is authoritative, but a missed or undelivered event must not make
        // this report claim "charging" while the locks are actually released.
        if (app != null && plugged != charging) {
            charging = plugged
            apply()
        }
        return JSONObject()
            .put("running", app != null)
            .put("held", wakeHeld || wifiHeld)
            .put("wakeLock", wakeHeld)
            .put("wifiLock", wifiHeld)
            .put("wifiMode", "full")
            .put("charging", plugged)
            .put("jobRunning", job)
            .put("backupRunning", backup)
            .put("ultimateProfile", ultimate)
            .put("interactive", interactive)
            .put("reason", ServerPowerCore.reason(plugged, job, interactive, backup, ultimate))
    }

    @Synchronized
    private fun apply() {
        val hold = ServerPowerCore.holdServerLocks(charging, job, backup, ultimate)
        if (hold) {
            if (!wakeHeld) wake?.let { lock ->
                runCatching { lock.acquire() }.onSuccess { wakeHeld = true }
            }
            if (!wifiHeld) wifi?.let { lock ->
                runCatching { lock.acquire() }.onSuccess { wifiHeld = true }
            }
        } else {
            release()
        }
    }

    private fun release() {
        if (wakeHeld) { runCatching { wake?.release() }; wakeHeld = false }
        if (wifiHeld) { runCatching { wifi?.release() }; wifiHeld = false }
    }

    private fun isCharging(ctx: Context): Boolean {
        val i = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        return (i?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
    }

    private fun isUltimate(ctx: Context): Boolean =
        PowerCore.normalize(Config(ctx).powerProfile) == PowerCore.EXTREME
}
