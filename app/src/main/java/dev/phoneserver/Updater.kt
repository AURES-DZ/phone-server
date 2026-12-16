package dev.phoneserver

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.PowerManager
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.time.Instant

/**
 * Updates the app from the web dashboard: downloads the APK for this phone's CPU from the
 * latest GitHub release (or takes one uploaded from the browser), checks it is Phone Server
 * signed with the same key, and hands it to PackageInstaller.
 *
 * Android asks for confirmation on the phone (a notification opens the prompt), except on
 * Android 12 and later once Phone Server itself installed the version being replaced.
 * Which transport may install silently is decided by [UpdateTransportCore] from the live
 * privilege signals; this object executes the decision through the existing paths.
 */
object Updater {
    private const val REPO = "mecheri-abdellatif-dz/phone-server"
    private const val CHANNEL = "updates"
    private const val NOTIFICATION_ID = 2
    private const val CHECK_EVERY_MS = 6 * 3600_000L

    /** idle, downloading, installing (handed to Android), confirm (waiting on the phone), failed. */
    @Volatile var state = "idle"; private set
    @Volatile private var confirmSince = 0L
    @Volatile var error: String? = null; private set
    @Volatile private var done = 0L
    @Volatile private var total = 0L
    @Volatile private var latest: JSONObject? = null
    @Volatile private var catalog: JSONArray? = null
    /** The APK saved for a downgrade attempt, quoted in the instructions if Android refuses it. */
    @Volatile private var savedApk: String? = null
    @Volatile private var checkedAt = 0L
    @Volatile private var checkError: String? = null

    /**
     * Whether the last completed check found a newer build. `null` until a check finishes; read by
     * the dock, which must never make a network call itself.
     */
    @Volatile var updateAvailable: Boolean? = null
        private set

    fun json(ctx: Context, refresh: Boolean): JSONObject {
        // Explicit refresh checks inline; a stale interval kicks the background check
        // instead of holding this (polled, dock-visible) request on GitHub I/O.
        if (refresh) check(ctx)
        else if (System.currentTimeMillis() - checkedAt > CHECK_EVERY_MS) maybeCheckAsync(ctx, force = true)
        // Dismissing Android's prompt doesn't always report back; don't wait on it forever.
        if (state == "confirm" && System.currentTimeMillis() - confirmSince > 10 * 60_000L) state = "idle"
        val current = installed(ctx)
        val l = latest
        val tierInputs = transportInputs(ctx)
        val installedEpoch = epochForCert(ownCertSha256(ctx))
        val latestEpoch = l?.let { epochForPublishedIso(it.optString("published")) } ?: installedEpoch
        val decision = decideUpdate(current.versionName ?: "", installedEpoch, l?.optString("version"), latestEpoch)
        return JSONObject()
            .put("version", current.versionName)
            .put("versionCode", current.longVersionCode)
            .put("latest", l ?: JSONObject.NULL)
            .put("releases", catalog ?: JSONArray())
            .put("available", decision == UpdateDecision.UPDATE_AVAILABLE)
            .put("epoch", installedEpoch.name.lowercase())
            .put("latestEpoch", latestEpoch.name.lowercase())
            .put("cleanInstallRequired", decision == UpdateDecision.CLEAN_INSTALL_REQUIRED)
            .put("checkError", checkError ?: JSONObject.NULL)
            .put("checkedAt", checkedAt / 1000)
            .put("state", state)
            .put("ready", state == "ready")
            .put("downloaded", latest?.let { l ->
                File(ctx.cacheDir, "update.apk").length() > 0 && downloadedVersion(ctx) == l.optString("version")
            } ?: false)
            .put("error", error ?: JSONObject.NULL)
            .put("done", done)
            .put("total", total)
            // Without "Install unknown apps", Android shows a settings shortcut in the prompt instead.
            .put("allowed", ctx.packageManager.canRequestPackageInstalls())
            .put("silent", tierInputs.selfInstaller)
            .put("transport", UpdateTransportCore.selectTransport(tierInputs).name)
    }

    /** Reads every published release with an APK for this phone and keeps the newest as [latest]. */
    private fun check(ctx: Context) {
        checkedAt = System.currentTimeMillis()
        try {
            val prefs = Config(ctx).updatePrefs
            // Not /releases/latest: GitHub leaves pre-releases out of it, and every beta is one.
            val conn = open("https://api.github.com/repos/$REPO/releases?per_page=30", ctx)
            val raw = releases(JSONArray(conn.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }), abi(ctx))
            val all = keepChannel(raw, prefs)
            if (all.length() == 0) throw IOException("no release with an APK yet")
            catalog = all
            latest = all.getJSONObject(0)
            val inst = installed(ctx)
            updateAvailable = decideUpdate(
                inst.versionName ?: "", epochForCert(ownCertSha256(ctx)),
                latest!!.optString("version"), epochForPublishedIso(latest!!.optString("published")),
            ) == UpdateDecision.UPDATE_AVAILABLE
            checkError = null
            afterCheck(ctx, prefs)
        } catch (e: Exception) {
            checkError = "Couldn't check GitHub for updates: ${e.message ?: e.javaClass.simpleName}"
        }
    }

    /** Drops releases the chosen channel should not offer. */
    private fun keepChannel(all: JSONArray, prefs: UpdatePrefs): JSONArray {
        val out = JSONArray()
        for (i in 0 until all.length()) {
            val r = all.getJSONObject(i)
            if (UpdatePrefsCore.accepts(prefs, r.optBoolean("prerelease"))) out.put(r)
        }
        return out
    }

    /** Tells the phone about a newer build, and starts the download when the user asked for it. */
    private fun afterCheck(ctx: Context, prefs: UpdatePrefs) {
        val l = latest ?: return
        val version = l.optString("version")
        val inst = installed(ctx)
        if (decideUpdate(
                inst.versionName ?: "", epochForCert(ownCertSha256(ctx)),
                version, epochForPublishedIso(l.optString("published")),
            ) != UpdateDecision.UPDATE_AVAILABLE) return
        if (prefs.notify) {
            UpdateNotifications.notifyAvailable(ctx, version, l.optString("notes"), l.optLong("size"), prefs.sound)
        }
        // Auto-download only: mayDownload keeps the user's Wi-Fi rule, and the transport
        // gate defers metered networks (unless opted in) plus battery-saver/low-battery
        // starts on battery. Manual checks never download from here on their own — the
        // dashboard install button calls installVersion directly, ungated — and on an
        // unmetered, charging phone both gates pass exactly as before.
        val inputs = transportInputs(ctx)
        if (UpdatePrefsCore.mayDownload(prefs, onWifi(ctx)) &&
            UpdateTransportCore.shouldDownloadNow(
                inputs,
                autoDownload = prefs.autoDownload,
                allowMeteredDownload = prefs.allowMeteredDownload,
            )
        ) {
            installVersion(ctx, version, installAfter = prefs.autoInstall)
        }
    }

    /** Checks in the background when the interval elapsed; called from the server scheduler. */
    fun maybeCheckAsync(ctx: Context, force: Boolean = false) {
        val prefs = Config(ctx).updatePrefs
        if (!force && !UpdatePrefsCore.dueForCheck(prefs, checkedAt, System.currentTimeMillis())) return
        if (busy) return
        Thread({ if (!busy) check(ctx) }, "updater-check").apply { isDaemon = true; start() }
    }

    /** How often an event ("start", "wifi") may trigger a check, whatever the interval says. */
    private const val EVENT_THROTTLE_MS = 15 * 60_000L
    @Volatile private var lastEventCheck = 0L

    /** Runs a check when the app/server starts or the phone joins Wi-Fi, if the user enabled it. */
    fun triggerCheck(ctx: Context, trigger: String) {
        val prefs = Config(ctx).updatePrefs
        val enabled = when (trigger) {
            "start" -> prefs.checkOnStart
            "wifi" -> prefs.checkOnWifi
            else -> false
        }
        if (!enabled || busy) return
        val now = System.currentTimeMillis()
        if (now - lastEventCheck < EVENT_THROTTLE_MS) return
        lastEventCheck = now
        maybeCheckAsync(ctx, force = true)
    }

    private fun onWifi(ctx: Context): Boolean {
        val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return false
        val net = cm.activeNetwork ?: return false
        return cm.getNetworkCapabilities(net)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
    }

    /**
     * Live signals for [UpdateTransportCore]. Local ADB and accessibility stay false: this
     * app has no live local-ADB shell signal and declares no accessibility service yet, so
     * those inputs are never faked. Root is the cached [Root.available] detection.
     */
    private fun transportInputs(ctx: Context): UpdateTransportCore.TierInputs {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        val caps = cm?.activeNetwork?.let { cm.getNetworkCapabilities(it) }
        val device = Device(ctx)
        return UpdateTransportCore.TierInputs(
            rootAvailable = Root.available,
            shizukuReady = ShizukuBridge.ready(),
            deviceOwner = PhoneAdmin.owner(ctx),
            selfInstaller = selfInstalled(ctx),
            canRequestInstalls = ctx.packageManager.canRequestPackageInstalls(),
            meteredNetwork = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == false,
            onBatterySaverOrLow = ctx.getSystemService(PowerManager::class.java)?.isPowerSaveMode == true,
            batteryPercent = device.batteryPercent,
            charging = device.charging,
            channelStable = Config(ctx).updatePrefs.channel != UpdatePrefs.CHANNEL_BETA,
        )
    }

    /** The "silent" test: on API 31+ this app installed the version it is replacing. */
    private fun selfInstalled(ctx: Context): Boolean = Build.VERSION.SDK_INT >= 31 &&
        ctx.packageManager.getInstallSourceInfo(ctx.packageName).installingPackageName == ctx.packageName

    private fun abi(ctx: Context) = when (Oci.archFor(Paths(ctx).libDir)) {
        "arm64" -> "arm64-v8a"
        "arm" -> "armeabi-v7a"
        else -> "x86_64"
    }

    /**
     * Every non-draft release that ships an APK for [abi], newest first, with the notes and the
     * download URL the dashboard needs to offer older versions. Pure, so it is unit-tested.
     */
    fun releases(input: JSONArray, abi: String): JSONArray {
        val list = (0 until input.length()).map { input.getJSONObject(it) }
            .filter { r -> !r.optBoolean("draft") && r.optString("tag_name").isNotEmpty() }
            .sortedWith { a, b ->
                val x = a.getString("tag_name").removePrefix("v")
                val y = b.getString("tag_name").removePrefix("v")
                when {
                    newer(x, y) -> -1
                    newer(y, x) -> 1
                    else -> 0
                }
            }
        val out = JSONArray()
        for (r in list) {
            val assets = r.optJSONArray("assets") ?: JSONArray()
            val apks = (0 until assets.length()).map { assets.getJSONObject(it) }
                .filter { it.optString("name").endsWith(".apk") }
            // Prefer this phone's ABI, then the universal build, then whatever is there.
            val apk = apks.firstOrNull { it.optString("name").endsWith("-$abi.apk") }
                ?: apks.firstOrNull { it.optString("name").endsWith("-universal.apk") }
                ?: apks.firstOrNull()
                ?: continue
            out.put(JSONObject()
                .put("version", r.getString("tag_name").removePrefix("v"))
                .put("name", r.optString("name"))
                .put("notes", r.optString("body"))
                .put("url", r.optString("html_url"))
                .put("published", r.optString("published_at"))
                .put("prerelease", r.optBoolean("prerelease"))
                .put("apk", apk.optString("browser_download_url"))
                .put("apkName", apk.optString("name"))
                .put("size", apk.optLong("size")))
        }
        return out
    }

    private val busy get() = state == "downloading" || state == "installing"

    /** Downloads the latest release's APK and installs it; runs in the background. */
    fun installLatest(ctx: Context): String? = installVersion(ctx, null, installAfter = true)

    /**
     * Downloads and installs one release: the newest when [version] is blank, otherwise the
     * matching entry from the release list. Older versions are allowed and passed to Android as
     * a downgrade request, so the dashboard can offer every published version.
     *
     * With [installAfter] false the APK is only downloaded and the phone is notified that it is
     * ready — that is what "download automatically, install when I say" means.
     */
    fun installVersion(ctx: Context, version: String?, installAfter: Boolean = true): String? {
        val all = catalog ?: JSONArray()
        val list = (0 until all.length()).map { all.getJSONObject(it) }
        val pick = if (version.isNullOrBlank()) list.firstOrNull()
            else list.firstOrNull { it.optString("version") == version }
        if (pick == null) {
            return if (version.isNullOrBlank()) "No APK in the latest release"
            else "Version $version is not in the release list; press Check now and try again"
        }
        // Never even download across a signing epoch change: Android would refuse the
        // install anyway, and the honest path is the documented clean install.
        if (epochForCert(ownCertSha256(ctx)) != epochForPublishedIso(pick.optString("published"))) {
            return "A clean install is required: this build and release ${pick.optString("version")} use different signing epochs, so Android cannot update in place. Follow docs/CLEAN-UPDATE-TRIAL.md."
        }
        val url = pick.optString("apk").takeIf { it.startsWith("https://") }
            ?: return "No APK in release ${pick.optString("version")}"
        val versionName = pick.optString("version")
        // Already downloaded this exact release: install it again instead of spending data.
        val cached = File(ctx.cacheDir, "update.apk")
        if (cached.length() > 0 && downloadedVersion(ctx) == versionName) return applyDownloaded(ctx)
        savedApk = null
        return startJob(ctx, installAfter = installAfter, version = versionName) { apk -> download(ctx, url, apk) }
    }

    private fun downloadedVersion(ctx: Context): String? =
        File(ctx.cacheDir, "update.version").takeIf { it.exists() }?.readText()?.trim()?.ifEmpty { null }

    private fun markDownloaded(ctx: Context, version: String?) {
        if (version.isNullOrBlank()) return
        runCatching { File(ctx.cacheDir, "update.version").writeText(version) }
    }

    /**
     * The version of the retained previous staged APK (`update-prev.apk`, see
     * [retainPreviousStaged]), or null when nothing was retained. Pair with the installed
     * version in [UpdateTransportCore.shouldRollback] to decide on a rollback.
     */
    fun previousStagedVersion(ctx: Context): String? =
        File(ctx.cacheDir, "update-prev.version").takeIf { it.exists() }?.readText()?.trim()?.ifEmpty { null }

    /**
     * Retains the currently staged APK as the rollback copy before a new download
     * overwrites it: when `update.apk` holds a completed download at a different version
     * than the one about to be fetched, copy it to `update-prev.apk` (with its version in
     * `update-prev.version`, read by [previousStagedVersion]). Same-version re-downloads
     * and uploads (no known target version, [version] null) retain nothing. Called only
     * from the download path in [startJob], before the staged files are deleted.
     */
    private fun retainPreviousStaged(ctx: Context, version: String?) {
        if (version.isNullOrBlank()) return
        val previousVersion = downloadedVersion(ctx) ?: return
        if (previousVersion == version) return
        val staged = File(ctx.cacheDir, "update.apk")
        if (staged.length() <= 0L) return
        runCatching {
            staged.copyTo(File(ctx.cacheDir, "update-prev.apk"), overwrite = true)
            File(ctx.cacheDir, "update-prev.version").writeText(previousVersion)
        }
    }

    /**
     * Installs the retained previous staged APK (`update-prev.apk`) through the exact same
     * [install] path a normal update takes — same signer/package checks, same transport
     * selection, so a downgrade goes through the Shizuku `pm install -d` path when Shizuku
     * is ready and otherwise the PackageInstaller session (which Android may refuse, as
     * for any in-app downgrade; [install] already copies such an APK for `adb install -d`).
     * The caller gates this on post-install health via [UpdateTransportCore.shouldRollback]
     * with [previousStagedVersion]. Returns false when there is nothing retained or an
     * update is already busy; true once the install has been handed off in the background.
     */
    fun rollbackStaged(ctx: Context): Boolean {
        val apk = File(ctx.cacheDir, "update-prev.apk")
        if (apk.length() <= 0L) return false
        synchronized(this) {
            if (busy) return false
            state = "installing"; error = null
        }
        Thread({
            try {
                install(ctx, apk)
            } catch (e: Exception) {
                fail(e.message ?: e.toString())
            }
        }, "updater-rollback").apply { isDaemon = true; start() }
        return true
    }

    /** Installs the APK that was already downloaded by a "download only" run. */
    fun applyDownloaded(ctx: Context): String? {
        val apk = File(ctx.cacheDir, "update.apk")
        if (!apk.exists()) return "No downloaded update yet; download one first"
        synchronized(this) {
            if (busy) return "An update is already in progress"
            state = "installing"; error = null
        }
        Thread({
            try {
                install(ctx, apk)
            } catch (e: Exception) {
                fail(e.message ?: e.toString())
            }
        }, "updater").apply { isDaemon = true; start() }
        return null
    }

    private fun download(ctx: Context, url: String, apk: File) {
        val conn = open(url, ctx)
        total = conn.contentLengthLong.coerceAtLeast(0)
        var lastNotified = 0L
        UpdateNotifications.progress(ctx, 0, total)
        conn.inputStream.use { input ->
            apk.outputStream().use { out ->
                val buf = ByteArray(1 shl 16)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    done += n
                    // Don't post on every 64 KB chunk.
                    if (done - lastNotified >= 512 * 1024 || (total > 0 && done >= total)) {
                        lastNotified = done
                        UpdateNotifications.progress(ctx, done, total)
                    }
                }
            }
        }
        UpdateNotifications.progress(ctx, done, total)
    }

    /** Installs an APK uploaded from the browser (an older one is a downgrade). */
    fun installUpload(ctx: Context, r: Request): String? {
        if (r.length <= 0 || r.length > 512L shl 20) return "Upload an APK of up to 512 MB"
        total = r.length
        return startJob(ctx, async = false) { apk ->
            apk.outputStream().use { if (!r.bodyTo(it)) throw IOException("upload interrupted") }
            done = r.length
        }
    }

    private fun startJob(ctx: Context, async: Boolean = true, installAfter: Boolean = true, version: String? = null, fetch: (File) -> Unit): String? {
        synchronized(this) {
            if (busy) return "An update is already in progress"
            state = "downloading"; error = null; done = 0
        }
        val work = {
            try {
                // Download path only ([version] is the target being fetched; the upload
                // path passes none): keep the previous staged APK for rollback before
                // this job overwrites/deletes it.
                retainPreviousStaged(ctx, version)
                val apk = File(ctx.cacheDir, "update.apk").also { it.delete() }
                File(ctx.cacheDir, "update.version").delete()
                fetch(apk)
                markDownloaded(ctx, version)
                if (installAfter) {
                    state = "installing"
                    install(ctx, apk)
                } else {
                    state = "ready"
                    UpdateNotifications.notifyReady(ctx)
                }
            } catch (e: Exception) {
                fail(e.message ?: e.toString())
            }
        }
        if (async) Thread(work, "updater").apply { isDaemon = true; start() } else work()
        return null
    }

    private fun fail(message: String) {
        error = message
        state = "failed"
    }

    private fun install(ctx: Context, apk: File) {
        // Keep the dashboard layout and tailnet identity so the emergency restore can put them back.
        runCatching { Backup.snapshotSettings(ctx, Paths(ctx)) }
        val pm = ctx.packageManager
        @Suppress("DEPRECATION")
        // Android 10 leaves signingInfo empty for archives unless GET_SIGNATURES is asked for too.
        val info = pm.getPackageArchiveInfo(apk.path, PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_SIGNATURES)
            ?: throw IOException("That file isn't an Android app")
        if (info.packageName != ctx.packageName) throw IOException("That APK is ${info.packageName}, not Phone Server")
        val mine = installed(ctx)
        // A lower versionCode is a downgrade. Stock Android only accepts one from adb (`-d`), so
        // keep a copy the user can install that way, and still try in case this phone allows it.
        val downgrade = info.longVersionCode < mine.longVersionCode
        savedApk = if (downgrade) copyForAdb(ctx, apk, info.versionName)?.absolutePath else null
        @Suppress("DEPRECATION")
        val theirs = (info.signingInfo?.apkContentsSigners ?: info.signatures).orEmpty().map { it.toCharsString() }.toSet()
        val ours = mine.signingInfo?.apkContentsSigners.orEmpty().map { it.toCharsString() }.toSet()
        if (theirs != ours) throw IOException("That APK is signed with a different key (a debug build?), so it can't update this install")

        // The highest-privilege transport the live signals allow. The PackageInstaller
        // session below is the silent path for a device owner or an API 31+ self-install,
        // so Shizuku is skipped then — except for a downgrade, which only its `pm install
        // -d` can do. Root, local ADB and accessibility have no APK-install backend in
        // this codebase yet, so those tiers fall back to the paths below unchanged.
        val transport = UpdateTransportCore.selectTransport(transportInputs(ctx))
        Jobs.line("Update transport: ${transport.name}")
        // Shizuku installs as the shell user, which can also downgrade (`-d`) when Android
        // blocks an in-app downgrade. If it isn't granted, Android's own installer below runs.
        if ((transport != UpdateTransportCore.Transport.SILENT_PACKAGE_INSTALLER || downgrade) &&
            ShizukuBridge.ready()
        ) {
            Config(ctx).resumeAfterUpdate = ServerService.running
            val shizuku = ShizukuBridge.installApk(apk)
            if (shizuku == null) {
                state = "idle"
                return
            }
            Jobs.line("Shizuku couldn't install the update (${shizuku.lineSequence().lastOrNull { it.isNotBlank() } ?: shizuku}); asking Android")
        }

        val installer = pm.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(ctx.packageName)
            setSize(apk.length())
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            session.openWrite("phone-server.apk", 0, apk.length()).use { out ->
                apk.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            // The server comes back after the update even if it doesn't start on boot.
            Config(ctx).resumeAfterUpdate = ServerService.running
            val done = PendingIntent.getBroadcast(
                ctx, id, Intent(ctx, UpdateReceiver::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
            )
            session.commit(done.intentSender)
        }
        UpdateNotifications.clearProgress(ctx)
        // Keep the downloaded APK: if Android refuses the install (different key, downgrade),
        // "Install again" reuses this file instead of downloading it a second time.
    }

    private fun installed(ctx: Context): PackageInfo =
        ctx.packageManager.getPackageInfo(ctx.packageName, PackageManager.GET_SIGNING_CERTIFICATES)

    /** SHA-256 (lowercase hex) of this build's own signing certificate, or null. */
    private fun ownCertSha256(ctx: Context): String? = try {
        val info = installed(ctx)
        @Suppress("DEPRECATION")
        val sigs = info.signingInfo?.apkContentsSigners ?: info.signatures
        val bytes = sigs?.firstOrNull()?.toByteArray() ?: return null
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    } catch (_: Exception) {
        null
    }

    /** Copies a downgrade APK to app storage so a computer can install it with `adb install -d`. */
    private fun copyForAdb(ctx: Context, apk: File, version: String?): File? = try {
        val dir = File(ctx.getExternalFilesDir(null), "updates").also { it.mkdirs() }
        val out = File(dir, "phone-server-${version ?: "downgrade"}.apk")
        apk.inputStream().use { input -> out.outputStream().use { output -> input.copyTo(output) } }
        out
    } catch (_: Exception) {
        null
    }

    private fun open(url: String, ctx: Context): HttpURLConnection {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 15_000
        conn.readTimeout = 30_000
        conn.setRequestProperty("User-Agent", "PhoneServer/${installed(ctx).versionName}")
        conn.setRequestProperty("Accept", if ("api.github.com" in url) "application/vnd.github+json" else "application/octet-stream")
        if (conn.responseCode != 200) throw IOException("${conn.responseCode} from ${URL(url).host}")
        return conn
    }

    /** The release with the highest version that isn't a draft and has an APK, pre-releases included. */
    fun newest(releases: JSONArray): JSONObject? =
        (0 until releases.length()).map { releases.getJSONObject(it) }
            .filter { r ->
                !r.optBoolean("draft") && r.optString("tag_name").isNotEmpty() &&
                    r.optJSONArray("assets")?.let { a -> (0 until a.length()).any { a.getJSONObject(it).optString("name").endsWith(".apk") } } == true
            }
            .fold(null as JSONObject?) { best, r ->
                if (best == null || newer(r.getString("tag_name").removePrefix("v"), best.getString("tag_name").removePrefix("v"))) r else best
            }

    // --- Signing epochs (clean-slate reset) -------------------------------------------
    //
    // The 2026 clean-slate reset renumbered releases (legacy 1.0.48 -> clean 1.0.0) AND
    // changed the signing key, so a legacy install can never update in place to a clean
    // release (Android refuses a different signer) and a numeric "1.0.48 > 1.0.0" compare
    // across the reset is meaningless. Epochs are therefore explicit: the installed epoch
    // comes from this build's own signing certificate, a release's epoch from its publish
    // time (every release published from the reset onward is clean-signed; before it,
    // legacy-signed). Updates are only ever offered inside one epoch.

    enum class Epoch { LEGACY, CLEAN }

    /** SHA-256 of the clean-slate signing certificate (docs/RELEASE-KEY.md), lowercase hex. */
    const val CLEAN_CERT_SHA256 = "1995e571e0f58819bb903f860084974b2896b499dedae89b7e52a83628c54b1c"

    /** Publish instant of the first clean-epoch release (v1.0.0, 2026-12-15T17:46:58Z). */
    const val CLEAN_EPOCH_START_MS = 1_797_356_818_000L

    fun epochForCert(sha256Hex: String?): Epoch =
        if (sha256Hex?.trim()?.lowercase()?.replace(":", "") == CLEAN_CERT_SHA256) Epoch.CLEAN else Epoch.LEGACY

    fun epochForPublished(publishedAtMs: Long): Epoch =
        if (publishedAtMs >= CLEAN_EPOCH_START_MS) Epoch.CLEAN else Epoch.LEGACY

    fun epochForPublishedIso(iso: String?): Epoch = try {
        epochForPublished(Instant.parse(iso).toEpochMilli())
    } catch (_: Exception) {
        // The release catalog only carries post-reset releases today; an unparseable date
        // on a catalog entry is treated as current-epoch rather than blocking updates.
        Epoch.CLEAN
    }

    enum class UpdateDecision { UPDATE_AVAILABLE, UP_TO_DATE, CLEAN_INSTALL_REQUIRED }

    /**
     * The one update decision, epoch-aware: cross-epoch is always
     * [UpdateDecision.CLEAN_INSTALL_REQUIRED] (never an in-place update across a signing
     * change); inside one epoch it is the plain [newer] compare.
     */
    fun decideUpdate(installedVersion: String, installedEpoch: Epoch, latestVersion: String?, latestEpoch: Epoch): UpdateDecision {
        if (latestVersion.isNullOrEmpty()) return UpdateDecision.UP_TO_DATE
        if (installedEpoch != latestEpoch) return UpdateDecision.CLEAN_INSTALL_REQUIRED
        return if (newer(latestVersion, installedVersion)) UpdateDecision.UPDATE_AVAILABLE else UpdateDecision.UP_TO_DATE
    }

    /** "0.8.10" > "0.8.9"; a pre-release suffix only breaks ties. */
    fun newer(a: String, b: String): Boolean {
        fun parts(v: String) = v.substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
        val (x, y) = parts(a) to parts(b)
        for (i in 0 until maxOf(x.size, y.size)) {
            val d = x.getOrElse(i) { 0 } - y.getOrElse(i) { 0 }
            if (d != 0) return d > 0
        }
        return '-' in b && '-' !in a
    }

    /** Result of a PackageInstaller session. */
    class UpdateReceiver : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
                PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                    @Suppress("DEPRECATION")
                    val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                    state = "confirm"
                    confirmSince = System.currentTimeMillis()
                    askOnPhone(ctx, confirm)
                }
                PackageInstaller.STATUS_SUCCESS -> state = "idle"
                else -> {
                    Config(ctx).resumeAfterUpdate = false
                    ctx.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
                    val raw = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "Android didn't install the update"
                    fail(
                        if (raw.contains("VERSION_DOWNGRADE")) {
                            val where = savedApk?.let { " The APK is saved on the phone at $it." } ?: ""
                            "Android blocks in-app downgrades on this phone.$where With USB debugging on a computer: adb pull <path>, then adb install -d -r <file>. Your data is kept. ($raw)"
                        } else raw,
                    )
                }
            }
        }

        /**
         * Android won't let a background app open the prompt itself, so a notification does;
         * if the Phone Server screen is open, the prompt appears straight away.
         */
        private fun askOnPhone(ctx: Context, confirm: Intent) {
            confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try {
                ctx.startActivity(confirm)
            } catch (_: Exception) {
            }
            // CRITICAL matches this notifier's own IMPORTANCE_HIGH channel creation below
            // (the core table maps CRITICAL to HIGH), so with silent mode off and no
            // "updates" policy configured the confirm notification posts exactly as before.
            // Only the shade post is gated: the direct startActivity attempt above and the
            // confirm state the caller already recorded are existing non-notification
            // behaviour and stay unconditional.
            val decision = Notify.decideFor(
                ctx, "updates", NotifyPolicyCore.Category.UPDATES, NotifyPolicyCore.Severity.CRITICAL,
            )
            if (!decision.notify) return
            val nm = ctx.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Updates", NotificationManager.IMPORTANCE_HIGH))
            val tap = PendingIntent.getActivity(ctx, 0, confirm, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            nm.notify(
                NOTIFICATION_ID,
                Notification.Builder(ctx, decision.channelId)
                    .setSmallIcon(R.drawable.ic_stat)
                    .setContentTitle(ctx.getString(R.string.update_ready_title))
                    .setContentText(ctx.getString(R.string.update_ready_text))
                    .setContentIntent(tap)
                    .setAutoCancel(true)
                    .build(),
            )
        }
    }
}

