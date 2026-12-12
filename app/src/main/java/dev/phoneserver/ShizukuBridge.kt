package dev.phoneserver

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import org.json.JSONObject
import rikka.shizuku.Shizuku
import java.io.File

/**
 * Optional bridge to Shizuku (https://shizuku.rikka.app), which runs a shell service over ADB
 * or root. With the user's permission it lets Phone Server do the few things Android reserves
 * for adb: force-stop an app, change its standby bucket, set battery saver/brightness, and
 * install an update without the confirmation prompt. Everything degrades to a normal Android
 * action (or a clear message) when Shizuku is missing, stopped or not granted.
 */
object ShizukuBridge {
    const val REQUEST_CODE = 4242
    private const val CHANNEL = "shizuku"
    private const val NOTIFICATION_ID = 8
    private val PACKAGES = listOf("moe.shizuku.privileged.api", "moe.shizuku.manager", "com.rikka.shizuku")

    @Volatile var lastError: String? = null

    data class Result(val exit: Int, val output: String) {
        val ok get() = exit == 0
    }

    init {
        runCatching {
            Shizuku.addBinderReceivedListenerSticky { lastError = null }
            Shizuku.addBinderDeadListener { lastError = "Shizuku stopped (restart it after a reboot)" }
            Shizuku.addRequestPermissionResultListener { _, grant ->
                lastError = if (grant == PackageManager.PERMISSION_GRANTED) null else "Shizuku permission was denied"
            }
        }
    }

    private fun alive(): Boolean = try {
        Shizuku.pingBinder()
    } catch (_: Throwable) {
        false
    }

    fun granted(): Boolean = alive() && try {
        Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    } catch (_: Throwable) {
        false
    }

    fun installed(ctx: Context): Boolean = PACKAGES.any {
        try {
            ctx.packageManager.getPackageInfo(it, 0)
            true
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }
    }

    /** Everything the dashboard needs to explain the state instead of just "unavailable". */
    fun status(ctx: Context): JSONObject {
        val installed = installed(ctx)
        val alive = alive()
        val granted = granted()
        val version = if (alive) runCatching { Shizuku.getVersion() }.getOrDefault(0) else 0
        val uid = if (granted) runCatching { Shizuku.getUid() }.getOrDefault(-1) else -1
        val state = when {
            !installed -> "missing"
            !alive -> "stopped"
            !granted -> "permission"
            else -> "ready"
        }
        return JSONObject()
            .put("installed", installed)
            .put("alive", alive)
            .put("granted", granted)
            .put("state", state)
            .put("version", version)
            .put("uid", uid)
            .put("shell", uid == 2000)
            .put("error", lastError ?: JSONObject.NULL)
            .put("package", PACKAGES.first())
            .put("download", "https://shizuku.rikka.app/download/")
    }

    /**
     * Opens Shizuku's own screen. Android blocks background activity starts unless the app
     * can draw over other apps, so without that permission it posts a notification whose tap
     * opens Shizuku instead of failing silently.
     */
    fun open(ctx: Context): JSONObject {
        if (!installed(ctx)) return JSONObject().put("ok", false)
            .put("error", "Install Shizuku first, then start it over wireless debugging.")
        val intent = PACKAGES.firstNotNullOfOrNull { pkg ->
            runCatching { ctx.packageManager.getLaunchIntentForPackage(pkg) }.getOrNull()
        } ?: return JSONObject().put("ok", false).put("error", "Shizuku has no launch screen on this phone.")
        val direct = if (Settings.canDrawOverlays(ctx)) runCatching {
            ctx.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.isSuccess else false
        if (direct) return JSONObject().put("ok", true).put("message", "Shizuku opened on the phone")
        return try {
            notifyOpen(ctx, intent)
            JSONObject().put("ok", true)
                .put("message", "Posted a notification on the phone: tap it to open Shizuku")
        } catch (e: Throwable) {
            JSONObject().put("ok", false).put("error", e.message ?: "Could not open Shizuku")
        }
    }

    private fun notifyOpen(ctx: Context, intent: Intent) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, ctx.getString(R.string.shizuku_channel), NotificationManager.IMPORTANCE_DEFAULT))
        val pi = PendingIntent.getActivity(ctx, 4, intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(ctx, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_manage)
            .setContentTitle(ctx.getString(R.string.shizuku_open_title))
            .setContentText(ctx.getString(R.string.shizuku_open_text))
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        nm.notify(NOTIFICATION_ID, n)
    }

    /** Asks the Shizuku app to show its permission dialog. Returns an error, or null. */
    fun requestPermission(): String? {
        if (!installed(AppContext.get())) return "Install Shizuku first, then start it over wireless debugging."
        if (!alive()) return "Shizuku isn't running. Open Shizuku and start it (on Android 11+ it can start itself with wireless debugging)."
        return try {
            Shizuku.requestPermission(REQUEST_CODE)
            null
        } catch (e: Throwable) {
            lastError = e.message ?: "Could not ask Shizuku for permission"
            lastError
        }
    }

    private fun newProcess(cmd: Array<String>): Process {
        val method = Shizuku::class.java.getDeclaredMethod(
            "newProcess",
            Array<String>::class.java,
            Array<String>::class.java,
            String::class.java,
        )
        method.isAccessible = true
        return method.invoke(null, cmd, null, null) as Process
    }

    /** Runs a shell command as the Shizuku user. Returns null only when Shizuku isn't usable. */
    fun exec(command: String, timeoutMs: Long = 20_000): Result? {
        if (!granted()) return null
        return try {
            val p = newProcess(arrayOf("/system/bin/sh", "-c", command))
            val out = StringBuilder()
            val reader = Thread {
                runCatching {
                    p.inputStream.bufferedReader().use { r ->
                        val buf = CharArray(4096)
                        while (true) {
                            val n = r.read(buf)
                            if (n < 0) break
                            synchronized(out) { out.append(buf, 0, n) }
                        }
                    }
                }
            }
            val err = Thread {
                runCatching {
                    p.errorStream.bufferedReader().use { r ->
                        val buf = CharArray(4096)
                        while (true) {
                            val n = r.read(buf)
                            if (n < 0) break
                            synchronized(out) { out.append(buf, 0, n) }
                        }
                    }
                }
            }
            reader.isDaemon = true
            err.isDaemon = true
            reader.start()
            err.start()
            val finished = p.waitFor(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS)
            if (!finished) p.destroyForcibly()
            reader.join(1000)
            err.join(1000)
            Result(if (finished) runCatching { p.exitValue() }.getOrDefault(-1) else -1, out.toString().trim())
        } catch (e: Throwable) {
            lastError = e.message ?: e.toString()
            Result(-1, lastError.orEmpty())
        }
    }

    /**
     * Runs [command] and returns its raw stdout. Used for screenshots, where `screencap -p`
     * writes PNG bytes and a text result would corrupt them. Null when Shizuku is not granted or
     * the command fails.
     */
    fun execBytes(command: String, timeoutMs: Long = 20_000): ByteArray? {
        if (!granted()) return null
        return try {
            val p = newProcess(arrayOf("/system/bin/sh", "-c", command))
            val out = java.io.ByteArrayOutputStream()
            val err = java.io.ByteArrayOutputStream()
            val reader = Thread { runCatching { p.inputStream.use { it.copyTo(out) } } }
            val errReader = Thread { runCatching { p.errorStream.use { it.copyTo(err) } } }
            reader.isDaemon = true
            errReader.isDaemon = true
            reader.start()
            errReader.start()
            val finished = p.waitFor(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS)
            if (!finished) p.destroyForcibly()
            reader.join(3000)
            errReader.join(1000)
            if (!finished || runCatching { p.exitValue() }.getOrDefault(-1) != 0) null else out.toByteArray()
        } catch (e: Throwable) {
            lastError = e.message ?: e.toString()
            null
        }
    }

    /** True when shell-level actions can really run. */
    fun ready(): Boolean = granted()

    /** Runs [command] and returns its output; a friendlier error when Shizuku isn't ready. */
    fun run(command: String): String? = exec(command)?.let { if (it.ok) null else it.output.ifBlank { "command failed (${it.exit})" } }
        ?: "Shizuku isn't connected. Install and start it, then grant Phone Server permission."

    private fun quote(s: String) = "'" + s.replace("'", "'\\''") + "'"

    /**
     * Installs an APK silently: streams it to /data/local/tmp (the app's cache is private to
     * shell), then asks the package manager to replace the current version. Returns an error,
     * or null. Running this on the updater thread is intentional; a successful install
     * restarts the app before the call returns.
     */
    fun installApk(apk: File): String? {
        if (!granted()) return "Shizuku isn't connected"
        if (!apk.isFile) return "The update file is missing"
        val remote = "/data/local/tmp/phone-server-update.apk"
        return try {
            val p = newProcess(
                arrayOf(
                    "/system/bin/sh", "-c",
                    "cat > $remote && pm install -r -d $remote; rc=\$?; rm -f $remote; exit \$rc"
                )
            )
            val out = StringBuilder()
            val reader = Thread {
                runCatching {
                    p.inputStream.bufferedReader().use { r ->
                        val buf = CharArray(4096)
                        while (true) {
                            val n = r.read(buf)
                            if (n < 0) break
                            synchronized(out) { out.append(buf, 0, n) }
                        }
                    }
                }
            }
            reader.isDaemon = true
            reader.start()
            p.outputStream.use { input -> apk.inputStream().use { it.copyTo(input) } }
            val finished = p.waitFor(180, java.util.concurrent.TimeUnit.SECONDS)
            if (!finished) p.destroyForcibly()
            reader.join(1500)
            val text = out.toString()
            if (finished && runCatching { p.exitValue() }.getOrDefault(-1) == 0 && text.contains("Success")) null
            else text.ifBlank { "pm install failed" }
        } catch (e: Throwable) {
            lastError = e.message ?: e.toString()
            lastError
        }
    }

    /** A tiny holder so [requestPermission] can look up the app context without Android imports in Config. */
    object AppContext {
        @Volatile private var ctx: Context? = null
        fun set(c: Context) { ctx = c.applicationContext }
        fun get(): Context = ctx ?: throw IllegalStateException("Phone Server hasn't started yet")
    }

    /** Called once from the server so permission requests work from the dashboard. */
    fun init(ctx: Context) {
        AppContext.set(ctx)
        if (Build.VERSION.SDK_INT >= 29) runCatching { ShizukuProviderHack.enable() }
    }

    /** Kept separate so a missing provider class (older Shizuku) can't break startup. */
    private object ShizukuProviderHack {
        fun enable() {
            // The provider is declared in the manifest; nothing else is needed on one process.
        }
    }

    // --- Phone Control Bridge Methods ------------------------------------------

    /** Force-stop an app */
    fun amForceStop(ctx: Context, packageName: String): Pair<Boolean, String> {
        if (!granted()) return Pair(false, "Shizuku not granted")
        val result = exec("am force-stop ${quote(packageName)}")
        return if (result?.ok == true) Pair(true, "Stopped") else Pair(false, result?.output ?: "am force-stop failed")
    }

    /** Put an app in a standby bucket (active, working_set, frequent, rare, restricted). */
    fun amStandby(ctx: Context, packageName: String, bucket: String): Pair<Boolean, String> {
        if (!granted()) return Pair(false, "Shizuku not granted")
        if (!PhoneControlCore.validStandbyBucket(bucket)) return Pair(false, "Unknown standby bucket")
        val result = exec("am set-standby-bucket ${quote(packageName)} $bucket")
        return if (result?.ok == true) Pair(true, "Limited") else Pair(false, result?.output ?: "am set-standby-bucket failed")
    }

    /** Clear app cache */
    fun pmClearCache(ctx: Context, packageName: String): Pair<Boolean, String> {
        if (!granted()) return Pair(false, "Shizuku not granted")
        val result = exec("pm clear ${quote(packageName)}")
        return if (result?.ok == true) Pair(true, "Cache cleared") else Pair(false, result?.output ?: "pm clear failed")
    }

    /** Enable/disable an app */
    fun pmSetEnabled(ctx: Context, packageName: String, enable: Boolean): Pair<Boolean, String> {
        if (!granted()) return Pair(false, "Shizuku not granted")
        val cmd = if (enable) "pm enable ${quote(packageName)}" else "pm disable-user ${quote(packageName)}"
        val result = exec(cmd)
        return if (result?.ok == true) Pair(true, if (enable) "Enabled" else "Disabled") else Pair(false, result?.output ?: "pm set-enabled failed")
    }

    /** Toggle Wi-Fi */
    fun svcWifi(ctx: Context, enabled: Boolean): Pair<Boolean, String> {
        if (!granted()) return Pair(false, "Shizuku not granted")
        val result = exec("svc wifi ${if (enabled) "enable" else "disable"}")
        return if (result?.ok == true) Pair(true, if (enabled) "Wi-Fi enabled" else "Wi-Fi disabled") else Pair(false, result?.output ?: "svc wifi failed")
    }

    /** Toggle mobile data */
    fun svcData(ctx: Context, enabled: Boolean): Pair<Boolean, String> {
        if (!granted()) return Pair(false, "Shizuku not granted")
        val result = exec("svc data ${if (enabled) "enable" else "disable"}")
        return if (result?.ok == true) Pair(true, if (enabled) "Mobile data enabled" else "Mobile data disabled") else Pair(false, result?.output ?: "svc data failed")
    }

    /** Toggle Bluetooth */
    fun svcBluetooth(ctx: Context, enabled: Boolean): Pair<Boolean, String> {
        if (!granted()) return Pair(false, "Shizuku not granted")
        val result = exec("svc bluetooth ${if (enabled) "enable" else "disable"}")
        return if (result?.ok == true) Pair(true, if (enabled) "Bluetooth enabled" else "Bluetooth disabled") else Pair(false, result?.output ?: "svc bluetooth failed")
    }

    /** Toggle hotspot */
    fun svcHotspot(ctx: Context, enabled: Boolean): Pair<Boolean, String> {
        if (!granted()) return Pair(false, "Shizuku not granted")
        // Hotspot requires tethering service
        val result = exec("svc tethering ${if (enabled) "enable" else "disable"}")
        return if (result?.ok == true) Pair(true, if (enabled) "Hotspot enabled" else "Hotspot disabled") else Pair(false, result?.output ?: "svc tethering failed")
    }

    /** Set global setting */
    fun settingsGlobal(ctx: Context, key: String, value: String): Pair<Boolean, String> {
        if (!granted()) return Pair(false, "Shizuku not granted")
        val result = exec("settings put global ${quote(key)} ${quote(value)}")
        return if (result?.ok == true) Pair(true, "Set") else Pair(false, result?.output ?: "settings put global failed")
    }

    /** Set secure setting */
    fun settingsSecure(ctx: Context, key: String, value: String): Pair<Boolean, String> {
        if (!granted()) return Pair(false, "Shizuku not granted")
        val result = exec("settings put secure ${quote(key)} ${quote(value)}")
        return if (result?.ok == true) Pair(true, "Set") else Pair(false, result?.output ?: "settings put secure failed")
    }

    /** Set system setting */
    fun settingsSystem(ctx: Context, key: String, value: String): Pair<Boolean, String> {
        if (!granted()) return Pair(false, "Shizuku not granted")
        val result = exec("settings put system ${quote(key)} ${quote(value)}")
        return if (result?.ok == true) Pair(true, "Set") else Pair(false, result?.output ?: "settings put system failed")
    }

    /** Set media volume */
    fun mediaVolume(ctx: Context, stream: Int, level: Int): Pair<Boolean, String> {
        if (!granted()) return Pair(false, "Shizuku not granted")
        // media volume: stream 3 = music, 0-100 scale
        val result = exec("media volume --stream $stream --set $level")
        return if (result?.ok == true) Pair(true, "Volume set") else Pair(false, result?.output ?: "media volume failed")
    }

    /** Take screenshot */
    fun screenshot(ctx: Context): Pair<Boolean, String> {
        if (!granted()) return Pair(false, "Shizuku not granted")
        val file = "/sdcard/Screenshot_${System.currentTimeMillis()}.png"
        val result = exec("screencap -p ${quote(file)}")
        return if (result?.ok == true) Pair(true, "Screenshot saved to $file") else Pair(false, result?.output ?: "screencap failed")
    }
}

