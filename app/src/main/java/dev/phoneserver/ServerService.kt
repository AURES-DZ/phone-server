package dev.phoneserver

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.IBinder
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Foreground service that owns the [Supervisor]. [ServerPower] holds the CPU and Wi-Fi locks while
 * the phone is charging or a job is running, and releases them on battery when idle.
 */
class ServerService : Service() {
    companion object {
        private const val ACTION_RESTART = "dev.phoneserver.RESTART"
        private const val ACTION_INSTALL = "dev.phoneserver.INSTALL"
        private const val ACTION_UNINSTALL = "dev.phoneserver.UNINSTALL"
        private const val ACTION_CLEAR = "dev.phoneserver.CLEAR"
        private const val ACTION_UPDATE = "dev.phoneserver.UPDATE"
        private const val ACTION_UPDATE_ALL = "dev.phoneserver.UPDATE_ALL"
        private const val ACTION_DEPLOY = "dev.phoneserver.DEPLOY"
        private const val ACTION_UNDEPLOY = "dev.phoneserver.UNDEPLOY"
        private const val ACTION_RESTORE = "dev.phoneserver.RESTORE"
        private const val EXTRA_APP = "app"
        private const val EXTRA_APPS = "apps"
        private const val EXTRA_BACKUP = "backup"
        private const val EXTRA_DELETE_DATA = "deleteData"
        private const val EXTRA_DELETE_LIBRARY = "deleteLibrary"
        private const val EXTRA_DEPLOY = "deploy"
        private const val ACTION_MOVE = "dev.phoneserver.MOVE"
private const val ACTION_KEEPALIVE = "dev.phoneserver.KEEPALIVE"
        private const val EXTRA_KIND = "kind"
        private const val EXTRA_FROM = "from"
        private const val AUTO_DEPLOY_MINUTES = 5L
        private const val CHANNEL = "server"
        private const val NOTIFICATION_ID = 1

        @Volatile
        var supervisor: Supervisor? = null
            private set

        val running get() = supervisor != null

        /** Includes startup/restarts, while the supervisor may be temporarily absent. */
        @Volatile var active = false
            private set

        fun start(ctx: Context) {
            ctx.startForegroundService(Intent(ctx, ServerService::class.java))
        }

        fun restart(ctx: Context) {
            ctx.startForegroundService(Intent(ctx, ServerService::class.java).setAction(ACTION_RESTART))
        }

        fun install(ctx: Context, app: AppDef) = startJob(ctx, ACTION_INSTALL, app)

        /** Brings [app] to the newest version: its Alpine packages, images and install script. Data is kept. */
        fun update(ctx: Context, app: AppDef) = startJob(ctx, ACTION_UPDATE, app)

        /** Updates each app in [ids] sequentially inside a single batched server restart. */
        fun updateAll(ctx: Context, ids: List<String>) {
            if (ids.isEmpty()) return
            ctx.startForegroundService(
                Intent(ctx, ServerService::class.java).setAction(ACTION_UPDATE_ALL)
                    .putStringArrayListExtra(EXTRA_APPS, ArrayList(ids))
            )
        }

        /** Removes [app]; with [deleteData] also its settings and database, with [deleteLibrary] its library. */
        fun uninstall(ctx: Context, app: AppDef, deleteData: Boolean = false, deleteLibrary: Boolean = false) =
            startJob(ctx, ACTION_UNINSTALL, app, deleteData, deleteLibrary)

        /** Resets [app] to a fresh install: settings and database go; the library only with [deleteLibrary]. */
        fun clearData(ctx: Context, app: AppDef, deleteLibrary: Boolean) =
            startJob(ctx, ACTION_CLEAR, app, true, deleteLibrary)

        private fun startJob(
            ctx: Context, action: String, app: AppDef, deleteData: Boolean = false, deleteLibrary: Boolean = false,
        ) {
            ctx.startForegroundService(
                Intent(ctx, ServerService::class.java).setAction(action).putExtra(EXTRA_APP, app.id)
                    .putExtra(EXTRA_DELETE_DATA, deleteData).putExtra(EXTRA_DELETE_LIBRARY, deleteLibrary)
            )
        }

        /** Takes over app or deployment [id] ([kind] "app" or "deploy") from cluster member [from]. */
        fun move(ctx: Context, kind: String, id: String, from: String, library: Boolean, removeSource: Boolean) {
            ctx.startForegroundService(
                Intent(ctx, ServerService::class.java).setAction(ACTION_MOVE).putExtra(EXTRA_KIND, kind)
                    .putExtra(EXTRA_APP, id).putExtra(EXTRA_FROM, from)
                    .putExtra(EXTRA_DELETE_LIBRARY, library).putExtra(EXTRA_DELETE_DATA, removeSource)
            )
        }

        @Volatile private var current: ServerService? = null

        /** Runs [block] on the job queue, after any install or deploy already queued; null if the service is off. */
        fun submitJob(block: () -> Unit): java.util.concurrent.Future<*>? =
            current?.installer?.let { try { it.submit(block) } catch (_: java.util.concurrent.RejectedExecutionException) { null } }

        /** Queues a deploy of [id] whose error (or null) can be waited for; null if the service is off. */
        fun deployJob(id: String): java.util.concurrent.Future<String?>? = current?.let { s ->
            try { s.installer.submit<String?> { s.runDeployJob(id, true) } } catch (_: java.util.concurrent.RejectedExecutionException) { null }
        }

        fun deploy(ctx: Context, id: String) = startDeployJob(ctx, ACTION_DEPLOY, id)

        fun undeploy(ctx: Context, id: String) = startDeployJob(ctx, ACTION_UNDEPLOY, id)

        private fun startDeployJob(ctx: Context, action: String, id: String) {
            ctx.startForegroundService(
                Intent(ctx, ServerService::class.java).setAction(action).putExtra(EXTRA_DEPLOY, id)
            )
        }

        fun stop(ctx: Context) {
            ctx.stopService(Intent(ctx, ServerService::class.java))
        }

        /**
         * Restores the whole-server backup [file]: installs the modules it records, unpacks their
         * data, applies each module's on/off state and restarts the server so everything comes
         * back the way it was, without the user installing anything by hand. [file] is deleted.
         */
        fun restoreBackup(ctx: Context, file: File) {
            ctx.startForegroundService(
                Intent(ctx, ServerService::class.java).setAction(ACTION_RESTORE).putExtra(EXTRA_BACKUP, file.path)
            )
        }
    }

    // All supervisor start/stop work is serialized here, off the main thread.
    private val worker = Executors.newSingleThreadExecutor()

    // App installs can take many minutes; they run beside the supervisor, one at a time.
    private val installer = Executors.newSingleThreadExecutor()
    private val scheduler = Executors.newSingleThreadScheduledExecutor()
    private var dashboard: Dashboard? = null

    override fun onBind(intent: Intent?): IBinder? = null

    /** One-time in-wave migration: rename legacy module data folders under the
     *  Alpine var/lib to their phoneserver- names before any service starts.
     *  Legacy prefix is assembled (no legacy literal ships); when both exist,
     *  both are left in place and logged rather than merged destructively. */
    private fun migrateLegacyDataDirs() {
        runCatching {
            val legacyPrefix = "home" + "droid-"
            val lib = File(File(Paths(this).root, "alpine"), "var/lib")
            for (old in lib.listFiles().orEmpty()) {
                if (!old.isDirectory || !old.name.startsWith(legacyPrefix)) continue
                val target = File(lib, "phoneserver-" + old.name.removePrefix(legacyPrefix))
                if (target.exists()) {
                    Jobs.line("data migration: both ${old.name} and ${target.name} exist; leaving both")
                } else if (old.renameTo(target)) {
                    Jobs.line("data migration: ${old.name} -> ${target.name}")
                } else {
                    Jobs.line("data migration: could not rename ${old.name}")
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        active = true
        migrateLegacyDataDirs()
        startInForeground()
        // Dock mode's "open when charging" listens for the charger while the server runs.
        DockLauncher.register(this)
        // Live call state for the status payload and the cluster; unknown without permission.
        runCatching { CallState.start(this) }
        Jobs.onActiveChanged = { ServerPower.setJobActive(it) }
        ServerPower.start(this)
        // Re-arm the keepalive on every start: the alarm is one-shot, and an OEM that kills the
        // process would otherwise disarm the only thing that brings the server back.
        if (Config(this).autostart) runCatching { BootWatchdog.schedule(this) }
        // Run permission audit on server start (daily cap enforced in PermissionAudit)
        runCatching { PermissionAudit.runAudit(this) }
        // Re-arm the permanent wake listener (no-op unless enabled and a peer is paired):
        // a paired phone can then wake this server with a signed datagram on UDP 8899.
        runCatching { WakeListenerService.ensure(this) }
        // Re-arm the persisted timed-stop plan on every service start (REQ-20261223-120).
        runCatching { TimedStop.rearm(this) }
        worker.execute(::launch)
        dashboard = Dashboard(this).also {
            try {
                it.start()
            } catch (e: java.io.IOException) {
                Jobs.line("dashboard could not start: ${e.message}")
            }
        }
        current = this
        // LAN DNS forwarder: restore the listener when it was left enabled (prefs "dns-forward";
        // default off). On its own thread because the tier comes from Root.available, whose cached
        // su probe can take seconds. The bridge binds only — no self-query — so this logs bound
        // state (or the honest not-listening reason), never that DNS answers are verified.
        val appContext = applicationContext
        Thread({
            runCatching {
                if (DnsForwardBridge.enabled(appContext)) {
                    val tier = if (Root.available) DnsForwardCore.PrivilegeTier.ROOT
                        else DnsForwardCore.PrivilegeTier.UNROOTED
                    val bound = DnsForwardBridge.start(appContext, tier)
                    val status = DnsForwardBridge.status(appContext)
                    Jobs.line(if (bound)
                        "dns-forward: restored on ${status.optString("bindAddress")}:${status.optInt("bindPort")} (${status.optString("mode")})"
                        else "dns-forward: enabled but not listening (${status.optString("lastError")})")
                }
            }.onFailure { Jobs.line("dns-forward: restore failed: ${it.message}") }
        }, "dns-forward-restore").apply { isDaemon = true; start() }
        // Wait for the Shizuku binder/provider before the first status request.
        runCatching { ShizukuBridge.init(this) }
        scheduler.schedule({ runCatching { Power.reapplyIfNeeded(this) } }, 12, TimeUnit.SECONDS)
        scheduler.scheduleWithFixedDelay(::checkAutoDeploys, AUTO_DEPLOY_MINUTES, AUTO_DEPLOY_MINUTES, TimeUnit.MINUTES)
        // Scheduled backups: hourly check, actual work on its own thread (see checkScheduledBackup).
        scheduler.scheduleWithFixedDelay({ runCatching { checkScheduledBackup() } }, 15, 60, TimeUnit.MINUTES)
        // Phones joining or leaving change the balancer's upstreams.
        scheduler.scheduleWithFixedDelay({ runCatching { DeployOps(this, Paths(this)).refreshBalancer() } }, 1, AUTO_DEPLOY_MINUTES, TimeUnit.MINUTES)
        // Home-screen widgets, if any are placed. A failure must not cancel the schedule.
        scheduler.scheduleWithFixedDelay({ runCatching { StatusWidget.refresh(this) } }, 5, 60, TimeUnit.SECONDS)
        // Reconcile AdGuard Home's device names and every `<name>.home.arpa` rewrite on the
        // interval set on the Domains page (0 = off), so nothing has to be reached by an address
        // and a port. The check runs once a minute and only does work when the interval is due and
        // AdGuard Home is the running instance; a name the user set by hand is never overwritten.
        // A fresh start or reinstall is handled immediately by Dashboard.republishNames.
        val namesLastRun = java.util.concurrent.atomic.AtomicLong(0)
        scheduler.scheduleWithFixedDelay(
            {
                runCatching {
                    val cfg = Config(this)
                    val minutes = cfg.adguardNameSyncMinutes
                    val adguard = supervisor?.daemons?.any {
                        it.spec.name == "adguard" && it.state == Supervisor.State.RUNNING
                    } == true
                    val now = System.currentTimeMillis()
                    val first = namesLastRun.get() == 0L
                    val due = minutes > 0 && (first || now - namesLastRun.get() >= minutes * 60_000L)
                    if (adguard && due) {
                        val paths = Paths(this)
                        val done = AdGuardClients.sync(paths, cfg, NetworkDiscovery(this).savedNames())
                        ServiceNames.publish(this, paths, Apps(this, paths), cfg, Deploys(this, paths))
                        // Only count the run as done when AdGuard accepted every name; a failure
                        // (AdGuard still starting) retries on the next minute instead of waiting
                        // for the whole interval.
                        if (done) namesLastRun.set(now)
                    }
                }
            },
            30, 60, TimeUnit.SECONDS,
        )
        // Tailscale DNS gate + post-update/startup re-establish (REQ-20261221-002): restart
        // tailscaled when the AdGuard module state changes so TS_LOCAL_DNS_UPSTREAM follows it,
        // and re-apply settings when the backend is up without a local 100.x interface.
        val tsDnsActive = java.util.concurrent.atomic.AtomicReference<Boolean?>(null)
        val tsReapplyAt = java.util.concurrent.atomic.AtomicLong(0)
        scheduler.scheduleWithFixedDelay(
            {
                runCatching {
                    val cfg = Config(this)
                    val paths = Paths(this)
                    val daemon = supervisor?.daemons?.firstOrNull { it.spec.name == "tailscaled" }
                    if (!cfg.tailscaleEnabled || daemon == null) {
                        tsDnsActive.set(false)
                        return@runCatching
                    }
                    val ts = Tailscale(paths, cfg)
                    val plan = ts.dnsPlan()
                    val want = plan.enabled
                    val prev = tsDnsActive.getAndSet(want)
                    if (prev != null && prev != want) {
                        daemon.spec.env = ts.env()
                        daemon.restart()
                        Jobs.line("Tailscale: DNS override ${if (want) "enabled" else "disabled"} (${plan.reason}); restarted tailscaled")
                    }
                    val st = ts.status()
                    val hasIface = Device(this).ips.any { it.startsWith("100.") }
                    val now = System.currentTimeMillis()
                    if (TailscaleCore.reconcileAction(st.optString("state"), hasIface, now - tsReapplyAt.get()) == TailscaleCore.Reconcile.APPLY) {
                        tsReapplyAt.set(now)
                        Jobs.line("Tailscale: re-applying settings after update/startup (state=${st.optString("state")}, interface=$hasIface)")
                        Thread({ ts.apply() }, "tailscale-reconcile").apply { isDaemon = true; start() }
                    }
                }
            },
            20, 30, TimeUnit.SECONDS,
        )
        // Promote highly-available apps on whichever cluster node is the current leader.
        scheduler.scheduleWithFixedDelay(
            { runCatching { Ha(this, Config(this), Apps(this, Paths(this))).watch() } },
            45, 30, TimeUnit.SECONDS,
        )
        // Device connect/disconnect alerts (Item 16): probe paired members on a 15-second
        // heartbeat so a silent phone crosses the miss threshold and a returning one gets its
        // return alert, even when no dashboard or HA app is polling them.
        scheduler.scheduleWithFixedDelay(
            { runCatching { Cluster.instance?.presenceTick() } },
            15, 15, TimeUnit.SECONDS,
        )
        // Notice new releases even when nobody has the dashboard open; the pref picks the interval.
        scheduler.scheduleWithFixedDelay(
            { runCatching { Updater.maybeCheckAsync(this) } },
            90, 30, TimeUnit.MINUTES,
        )
        // Also check the moment the server comes up and when the phone joins Wi-Fi.
        runCatching { Updater.triggerCheck(this, "start") }
        runCatching { watchWifiForUpdates() }
    }

    /** The network callback registered by [watchWifiForUpdates]; one per service, unregistered in [onDestroy]. */
    private var wifiCallback: ConnectivityManager.NetworkCallback? = null

    /**
     * Asks for an update check when the phone joins a Wi-Fi network. Best-effort.
     * Registered once: [launch] runs again on every service restart, and a fresh callback each
     * time would leak the old one in ConnectivityManager (and fire duplicate checks).
     */
    private fun watchWifiForUpdates() {
        if (wifiCallback != null) return
        val cm = getSystemService(ConnectivityManager::class.java) ?: return
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                    runCatching { Updater.triggerCheck(this@ServerService, "wifi") }
                }
            }
        }
        wifiCallback = cb
        runCatching { cm.registerDefaultNetworkCallback(cb) }.onFailure { wifiCallback = null }
    }

    private fun stopWatchingWifi() {
        val cb = wifiCallback ?: return
        wifiCallback = null
        runCatching { getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(cb) }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_RESTART -> worker.execute { shutdown(); launch() }
            ACTION_INSTALL, ACTION_UNINSTALL, ACTION_CLEAR, ACTION_UPDATE -> {
                val id = intent.getStringExtra(EXTRA_APP)
                val action = intent.action!!
                val deleteData = intent.getBooleanExtra(EXTRA_DELETE_DATA, false)
                val deleteLibrary = intent.getBooleanExtra(EXTRA_DELETE_LIBRARY, false)
                installer.execute { runJob(id, action, deleteData, deleteLibrary) }
            }
            ACTION_UPDATE_ALL -> {
                val ids = intent.getStringArrayListExtra(EXTRA_APPS).orEmpty()
                installer.execute { runUpdateAllJob(ids) }
            }
            ACTION_MOVE -> {
                val id = intent.getStringExtra(EXTRA_APP) ?: return START_STICKY
                val from = intent.getStringExtra(EXTRA_FROM) ?: return START_STICKY
                // Reusing the extras: library to copy, and whether to remove it from the source.
                val library = intent.getBooleanExtra(EXTRA_DELETE_LIBRARY, false)
                val removeSource = intent.getBooleanExtra(EXTRA_DELETE_DATA, false)
                if (intent.getStringExtra(EXTRA_KIND) == "deploy") installer.execute { runMoveDeploy(id, from, removeSource) }
                else installer.execute { runMoveApp(id, from, library, removeSource) }
            }
            ACTION_DEPLOY, ACTION_UNDEPLOY -> {
                val id = intent.getStringExtra(EXTRA_DEPLOY)
                val deploy = intent.action == ACTION_DEPLOY
                installer.execute { runDeployJob(id, deploy) }
            }
            ACTION_RESTORE -> {
                val path = intent.getStringExtra(EXTRA_BACKUP) ?: return START_STICKY
                installer.execute { runRestoreJob(path) }
            }
            ACTION_KEEPALIVE -> {
                // Re-arm the boot watchdog alarm to keep the server alive
                if (Config(this).autostart) runCatching { BootWatchdog.schedule(this) }
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        DockLauncher.unregister(this)
        runCatching { CallState.stop() }
        stopWatchingWifi()
        active = false
        if (current === this) current = null
        try {
            worker.submit(::shutdown).get(10, TimeUnit.SECONDS)
        } catch (_: Exception) {
        }
        worker.shutdown()
        installer.shutdownNow()
        scheduler.shutdownNow()
        CameraService.stop(this)
        dashboard?.stop()
        val app = applicationContext
        Thread({ runCatching { StatusWidget.refresh(app) } }, "widget").start()
        Jobs.onActiveChanged = null
        ServerPower.stop()
        super.onDestroy()
    }

    private fun launch() {
        val paths = Paths(this).also { it.ensure() }
        val alpine = Alpine(this, paths)
        if (alpine.installed) {
            alpine.refresh()
            val apps = Apps(this, paths)
            for (app in apps.installed()) for (key in app.images.keys) {
                apps.imageDir(app, key).takeIf { it.isDirectory }?.let(alpine::prepareRootfs)
            }
        }
        if (alpine.installed) paths.writeShellRc(alpine.shellCommand(), alpine.shellPrefix())
        else paths.writeShellRc(null, null)
        val cfg = Config(this)
        // A visible project folder on the phone that the agent sees as "phone/". Created here, not
        // only at install, so it exists even after a reinstall or when access was granted later.
        Storage.ensureAgentFolder(this, cfg)
        // Self-heal AdGuard Home's filtering config before the supervisor starts its daemon. File
        // based and independent of the AdGuard API password; idempotent, so a correct file is
        // left byte-identical. The daemon is started fresh below, so no extra restart is needed.
        if (AdGuardTls.configFile(this).isFile) runCatching { AdGuardTls.repairConfig(this, restart = false) }
        supervisor = Supervisor(paths, Services.enabled(this, paths, cfg).filter { it.name !in cfg.servicesStopped }).also { it.start() }
        // tailscaled keeps its own state, but settings changed while it was off still need applying.
        if (cfg.tailscaleEnabled) Thread({ Tailscale(paths, cfg).apply() }, "tailscale-up").apply { isDaemon = true; start() }
    }

    /** Builds (and pipelines, and rolls out) or deletes deployment [id]; returns the error, or null. */
    private fun runDeployJob(id: String?, deploy: Boolean): String? {
        val paths = Paths(this)
        val deploys = Deploys(this, paths)
        val d = deploys.all().firstOrNull { it.id == id } ?: return "no deployment $id"
        val alpine = Alpine(this, paths)
        val ops = DeployOps(this, paths)
        Jobs.begin((if (deploy) "Deploying " else "Deleting ") + d.name)
        var error = try {
            if (deploy) {
                alpine.ensure(Jobs::line)
                val rev = if (d.source == "upload") ops.stageUpload(d) else ""
                val rc = alpine.run(deploys.buildScript(d), Jobs::line, deploys.buildEnv(d, rev))
                if (rc == 0) ops.runPipeline(d, "deploy") else "build exited with $rc"
            } else {
                deploys.remove(d.id)
                worker.submit { shutdown(); launch() }.get()
                deploys.removeFiles(d, alpine)
                null
            }
        } catch (e: Exception) {
            e.message ?: e.toString()
        }
        // A failed build or pipeline keeps the previous version running.
        if (deploy && error == null) {
            val running = supervisor?.daemons?.firstOrNull { it.spec.name == d.service }
            if (running != null) running.restart() else worker.execute { shutdown(); launch() }
            if (d.replicated) error = ops.rollout(d)
        }
        Jobs.finish(error)
        if (!deploy || d.balance != null) runCatching { ops.refreshBalancer() }
        return error
    }

    /** Redeploys auto-deploy apps whose branch has new commits. */
    /** Scheduled backups: when due, run one into files/backups with a timestamped name, then prune by GFS retention. */
    private fun checkScheduledBackup() {
        val cfg = Config(this)
        if (!cfg.backupScheduleEnabled || BackupJob.running) return
        val now = System.currentTimeMillis()
        if (!BackupScheduleCore.due(cfg.backupLastRunAt, now, cfg.backupIntervalHours, cfg.backupScheduleEnabled)) return
        val paths = Paths(this)
        val alpine = Alpine(this, paths)
        if (!alpine.installed) return
        val dir = java.io.File(filesDir, "backups").apply { mkdirs() }
        val dest = java.io.File(dir, "backup-$now.psbackup")
        val err = BackupJob.start(this, Apps(this, paths), cfg, alpine, paths, BackupScheduleCore.scopePreset(cfg.backupScopePreset), dest)
        if (err != null) {
            Jobs.line("Scheduled backup skipped: $err")
            return
        }
        Thread({
            while (BackupJob.running) Thread.sleep(5_000)
            if (BackupJob.done) {
                cfg.backupLastRunAt = BackupJob.finishedAt
                runCatching { finishScheduledBackup(cfg, dir, dest) }
                Jobs.line("Scheduled backup finished: ${dest.name}")
            } else {
                Jobs.line("Scheduled backup failed: ${BackupJob.error}")
            }
        }, "backup-schedule").apply { isDaemon = true; start() }
    }

    /**
     * After a scheduled backup succeeds: seal it (SHA-256 sidecar + read-only), copy it to
     * one cluster peer over the mTLS channel with a hash check (the off-phone copy of the
     * 3-2-1 rule), copy the latest audit anchor beside it (see [writeAuditAnchorSidecar]),
     * trigger a periodic audit-checkpoint export when the latest anchor is stale (see
     * [maybeExportAuditCheckpoint]), then prune by retention. Every step is best-effort
     * and reported in Jobs — a peer failure never deletes or blocks the local copy.
     */
    private fun finishScheduledBackup(cfg: Config, dir: java.io.File, dest: java.io.File) {
        val hash = runCatching { sha256File(dest) }.getOrNull()
        if (hash != null) {
            runCatching {
                java.io.File(dir, dest.name + ".sha256").writeText("$hash  ${dest.name}\n")
            }
        }
        if (cfg.backupPeerCopy) runCatching { copyBackupToPeer(cfg, dest, hash) }
        // Cloud leg (wave 17, WebDAV only): after the peer copy, best-effort on its own
        // daemon thread so it never blocks the local/peer copies above. Config lives in
        // SecretStore ("config" prefs): "cloudBackup.targets" (a JSON array parsed by
        // CloudBackupCore.targetsFromJsonText) and, per target id, the credential record
        // under CloudBackupCore.credentialSecretName(id) holding
        // {"username","password","passphrase","keyVersion"?}. No configured WebDAV
        // target -> silent skip; a target without a usable credential or passphrase ->
        // one Jobs line. The backup bytes are read here, before pruneBackups below can
        // retire dest; only the network leg runs on the thread. Sidecar anchor above
        // is unchanged.
        runCatching {
            val secrets = SecretStore(getSharedPreferences("config", Context.MODE_PRIVATE))
            val target = CloudBackupCore.targetsFromJsonText(secrets.get("cloudBackup.targets"))
                .firstOrNull { it.kind == CloudBackupCore.Kind.WEBDAV && CloudBackupCore.isValidTarget(it) }
            if (target != null) {
                val credentialJson = secrets.get(CloudBackupCore.credentialSecretName(target.id))
                val credential = credentialJson?.let { WebDavCloudClient.parseCredential(it) }
                val passphrase = credentialJson?.let { WebDavCloudClient.passphraseFromCredentialJson(it) }
                if (credential == null) {
                    Jobs.line("Scheduled backup cloud copy to ${target.id} skipped: no usable credential stored")
                } else if (passphrase.isNullOrEmpty()) {
                    Jobs.line("Scheduled backup cloud copy to ${target.id} skipped: no passphrase stored")
                } else {
                    val plain = dest.readBytes()
                    val client = WebDavCloudClient(target, credentialJson, passphrase.toCharArray())
                    Thread({
                        runCatching {
                            val outcome = client.syncBackup(dest.name, plain, System.currentTimeMillis()) { line ->
                                Jobs.line(CloudBackupCore.sanitizeLogLine(line))
                            }
                            Jobs.line("Scheduled backup cloud copy to ${target.id}: ${outcome.detail}")
                        }.onFailure {
                            Jobs.line("Scheduled backup cloud copy to ${target.id} failed (${it.javaClass.simpleName})")
                        }
                    }, "cloud-backup").apply { isDaemon = true; start() }
                }
            }
        }
        runCatching { dest.setReadOnly() }
        writeAuditAnchorSidecar(dir)
        // Periodic audit-checkpoint export (its own background thread, inside): after the
        // sidecar write, so the sidecar describes the anchor stored before this export and
        // the fresh anchor the export stores becomes the next backup's sidecar.
        maybeExportAuditCheckpoint(cfg)
        pruneBackups(dir)
    }

    /**
     * Copies the latest stored audit anchor (the "audit_anchors" preferences Mcp maintains,
     * read read-only here) into the backups [dir] as `audit-anchor-<count>-<root8>.json`,
     * so the latest off-phone checkpoint travels with the backup listing. The sidecar is
     * deliberately not sealed — the SHA-256 sidecar and read-only seal above cover the
     * backup file only — and it is not pruned: [pruneBackups] matches `backup-*.psbackup`
     * files only, so anchor sidecars remain, bounded at one file per distinct anchor root
     * (re-exporting the same checkpoint overwrites the same sidecar). Best-effort like the
     * other sealing steps: with no stored anchor there is nothing to write.
     */
    private fun writeAuditAnchorSidecar(dir: java.io.File) {
        try {
            val latest = latestStoredAuditAnchor() ?: return
            if (latest.root.length < 8) return
            val name = "audit-anchor-${latest.entries}-${latest.root.take(8)}.json"
            java.io.File(dir, name).writeText(AuditCore.anchorToJson(latest).toString() + "\n")
            Jobs.line("Scheduled backup audit anchor sidecar: $name")
        } catch (_: Exception) {
            // Best-effort: the anchor remains in this phone's own store regardless.
        }
    }

    /**
     * The latest anchor in the "audit_anchors" preferences Mcp maintains (stored oldest
     * first, so the last), read read-only here; null when nothing is stored or the store
     * is unreadable. Shared by the sidecar above and the periodic-export staleness gate.
     */
    private fun latestStoredAuditAnchor(): AuditCore.Anchor? = runCatching {
        val raw = getSharedPreferences(AuditCore.ANCHOR_PREFS, Context.MODE_PRIVATE)
            .getString(AuditCore.ANCHOR_PREFS_KEY, null)
        AuditCore.anchorsFromJsonText(raw).lastOrNull()
    }.getOrNull()

    /**
     * Periodic audit-checkpoint export, triggered after a scheduled backup's anchor
     * sidecar is written: when the latest stored anchor is stale (see
     * [Mcp.periodicExportDue] — older than [Mcp.PERIODIC_EXPORT_MAX_AGE_MS], or the log
     * grew by at least [Mcp.PERIODIC_EXPORT_MIN_GROWTH] entries since it), export a fresh
     * checkpoint to the most recently seen online peer on its own background thread, so
     * backup finishing (and pruning) never waits on the peer. The manual POST export
     * remains the on-demand path; this re-anchors off-phone only when due, instead of on
     * every (possibly hourly) backup. Best-effort throughout: any failure leaves the
     * anchor in this phone's own store and is reported as one Jobs line. Ordering: this
     * runs after [writeAuditAnchorSidecar], so the sidecar describes the previously
     * stored anchor, while the anchor computed at export time may include entries appended
     * since — Mcp records its own `audit_checkpoint_export` entry only after taking the
     * anchor, so that entry is covered by the next export, not this one.
     */
    private fun maybeExportAuditCheckpoint(cfg: Config) {
        runCatching {
            Thread({
                runCatching { exportAuditCheckpointPeriodic(cfg) }
                    .onFailure { Jobs.line("Audit checkpoint stays on this phone") }
            }, "audit-checkpoint-export").apply { isDaemon = true; start() }
        }
    }

    private fun exportAuditCheckpointPeriodic(cfg: Config) {
        val mcp = Mcp.instance
        if (mcp == null) {
            Jobs.line("Audit checkpoint stays on this phone")
            return
        }
        val latest = latestStoredAuditAnchor()
        val due = Mcp.periodicExportDue(latest?.at, latest?.entries,
            System.currentTimeMillis(), mcp.auditEntryCount())
        if (!due) return
        val peer = mostRecentOnlinePeer(cfg)
        if (peer == null) {
            Jobs.line("Audit checkpoint stays on this phone")
            return
        }
        val result = mcp.exportCheckpoint(peer.id, "server", "scheduled-backup")
        val exported = result.optJSONArray("exportedTo")?.length() ?: 0
        Jobs.line(if (exported > 0) "Audit checkpoint exported to ${peer.name}"
            else "Audit checkpoint stays on this phone")
    }

    /**
     * The most recently seen cluster peer inside the backup window — seen within the
     * last backup-interval hours, at least an hour — or null when no peer qualifies.
     * The peer-selection pattern [copyBackupToPeer] uses, shared with the periodic
     * audit-checkpoint export.
     */
    private fun mostRecentOnlinePeer(cfg: Config): Peer? {
        val cluster = Cluster.instance ?: return null
        val now = System.currentTimeMillis()
        return cluster.state.peers()
            .filter { it.lastSeen > 0 && now - it.lastSeen <= cfg.backupIntervalHours * 3_600_000L.coerceAtLeast(3_600_000L) }
            .maxByOrNull { it.lastSeen }
    }

    private fun copyBackupToPeer(cfg: Config, dest: java.io.File, expectedHash: String?) {
        val cluster = Cluster.instance ?: return
        val peer = mostRecentOnlinePeer(cfg) ?: return
        val path = "/api/files/home?path=backups/${dest.name}&overwrite=1"
        for (host in peer.candidates()) {
            try {
                val status = PeerHttp.request(
                    cluster.identity, host, peer.port, peer.fingerprint, "PUT", path,
                    length = dest.length(),
                    body = { out -> dest.inputStream().use { it.copyTo(out) } },
                    timeoutMs = 10_000, readTimeoutMs = 120_000,
                ).use { it.status }
                if (status !in 200..299) continue
                if (expectedHash != null) {
                    val got = PeerHttp.request(
                        cluster.identity, host, peer.port, peer.fingerprint, "GET",
                        "/api/files/home/download?path=backups/${dest.name}", readTimeoutMs = 120_000,
                    ).use { r -> if (r.status in 200..299) sha256Stream(r.body) else null }
                    if (got != null && got != expectedHash) {
                        Jobs.line("Scheduled backup copy to ${peer.name} failed verification (hash mismatch)")
                        return
                    }
                }
                Jobs.line("Scheduled backup copied to ${peer.name}")
                return
            } catch (_: Exception) {
                // try the next candidate address
            }
        }
        Jobs.line("Scheduled backup could not be copied to any cluster phone (${peer.name})")
    }

    private fun sha256File(f: java.io.File): String = f.inputStream().use { sha256Stream(it) }

    private fun sha256Stream(input: java.io.InputStream): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n <= 0) break
            digest.update(buf, 0, n)
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /**
     * Deletes scheduled backups outside the GFS retention plan (BackupScheduleCore). The
     * `backup-*.psbackup` pattern deliberately leaves audit-anchor sidecars (and `.sha256`
     * files of pruned backups' siblings) untouched — see [writeAuditAnchorSidecar].
     */
    private fun pruneBackups(dir: java.io.File) {
        val files = dir.listFiles()?.filter { it.isFile && it.name.startsWith("backup-") && it.name.endsWith(".psbackup") } ?: return
        val keep = BackupScheduleCore.retentionKeep(files.map { it.lastModified() }, System.currentTimeMillis())
        files.filter { it.lastModified() !in keep }.forEach { it.delete() }
    }

    private fun checkAutoDeploys() {
        if (Jobs.running) return
        val paths = Paths(this)
        val alpine = Alpine(this, paths)
        if (!alpine.installed) return
        val deploys = Deploys(this, paths)
        for (d in deploys.all().filter { it.autoDeploy }) {
            val head = StringBuilder()
            val rc = try {
                alpine.run(deploys.remoteHeadScript(), { head.append(it.trim()) }, deploys.buildEnv(d))
            } catch (_: Exception) {
                continue
            }
            val current = deploys.state(d, alpine).commit
            if (rc == 0 && head.length == 40 && head.toString() != current) {
                installer.execute { runDeployJob(d.id, true) }
            }
        }
    }

    private fun runJob(id: String?, action: String, deleteData: Boolean, deleteLibrary: Boolean) {
        val paths = Paths(this)
        val apps = Apps(this, paths)
        val app = apps.catalog.firstOrNull { it.id == id } ?: return
        val alpine = Alpine(this, paths)
        val install = action == ACTION_INSTALL
        Jobs.begin(
            when (action) {
                ACTION_INSTALL -> "Installing "
                ACTION_CLEAR -> "Clearing data of "
                ACTION_UPDATE -> "Updating "
                else -> "Removing "
            } + app.name
        )
        val error = try {
            if (action == ACTION_CLEAR) {
                if (!apps.isInstalled(app)) throw java.io.IOException("${app.name} isn't installed")
                apps.markInstalled(app, false)
                worker.submit { shutdown(); launch() }.get()
                wipe(app, apps, alpine, deleteLibrary)
                // Recreates the default settings the install script writes.
                val rc = alpine.run(app.install, Jobs::line)
                apps.markInstalled(app, true)
                if (rc == 0) null else "install script exited with $rc"
            } else if (action == ACTION_UPDATE) {
                if (!apps.isInstalled(app)) throw java.io.IOException("${app.name} isn't installed")
                // Stop it first: packages and images are replaced under it.
                apps.markInstalled(app, false)
                worker.submit { shutdown(); launch() }.get()
                try {
                    Jobs.line("Upgrading Alpine packages")
                    val rc = alpine.run("apk update && apk upgrade --no-cache", Jobs::line)
                    if (rc != 0) throw java.io.IOException("apk upgrade exited with $rc")
                    installApp(app, apps, alpine, paths)
                } finally {
                    // An app that was installed stays installed, even if the update failed half way.
                    apps.markInstalled(app, true)
                }
            } else if (install) {
                installApp(app, apps, alpine, paths)
            } else {
                // Stop it before deleting its files.
                apps.markInstalled(app, false)
                worker.submit { shutdown(); launch() }.get()
                val rc = alpine.run(app.uninstall, Jobs::line)
                // Images are just programs; the app's data lives in appdata/ and is kept.
                for (key in app.images.keys) alpine.removeGuestHost(apps.imageDir(app, key))
                if (deleteData) wipe(app, apps, alpine, deleteLibrary)
                if (rc == 0) null else "uninstall script exited with $rc"
            }
        } catch (e: Exception) {
            e.message ?: e.toString()
        }
        Jobs.finish(error)
        if ((install || action == ACTION_CLEAR || action == ACTION_UPDATE) && apps.isInstalled(app)) {
            // AdGuard's install script only writes the default YAML when the file is missing, so
            // existing installs keep a stale/misplaced filtering block. Repair it now (file-only,
            // idempotent); the launch below starts the daemon with the corrected config.
            if (app.id == "adguard") runCatching { AdGuardTls.repairConfig(this, restart = false) }
            worker.execute { shutdown(); launch() }
        }
        when (action) {
            ACTION_UPDATE -> {
                AppUpdates.invalidate()
                AppUpdates.maybeCheckAsync(this, force = true)
            }
            ACTION_INSTALL, ACTION_UNINSTALL, ACTION_CLEAR -> AppUpdates.invalidate(app.id)
        }
    }

    /** Updates [requestedIds] one by one, batching the supervisor stop/start around the whole run. */
    private fun runUpdateAllJob(requestedIds: List<String>) {
        val paths = Paths(this)
        val apps = Apps(this, paths)
        val requested = requestedIds.toSet()
        val targets = apps.installed().filter { it.id in requested }
        if (targets.isEmpty()) return
        val alpine = Alpine(this, paths)
        Jobs.begin("Updating ${targets.size} app${if (targets.size == 1) "" else "s"}")
        val succeeded = mutableListOf<String>()
        val failed = mutableListOf<Pair<String, String>>()
        for (app in targets) apps.markInstalled(app, false)
        try {
            worker.submit { shutdown(); launch() }.get()
            var apkUpgradeError: String? = null
            if (targets.any { it.update.kind == "apk" }) {
                Jobs.line("Upgrading Alpine packages")
                try {
                    alpine.ensure(Jobs::line)
                    val rc = alpine.run("apk update && apk upgrade --no-cache", Jobs::line)
                    if (rc != 0) apkUpgradeError = "apk upgrade exited with $rc"
                } catch (e: Exception) {
                    apkUpgradeError = e.message ?: e.toString()
                }
            }
            targets.forEachIndexed { index, app ->
                Jobs.step("Updating (${index + 1}/${targets.size}): ${app.name}")
                val err = if (app.update.kind == "apk" && apkUpgradeError != null) {
                    Jobs.line("Skipped ${app.name}: $apkUpgradeError")
                    apkUpgradeError
                } else {
                    try {
                        installApp(app, apps, alpine, paths)
                    } catch (e: Exception) {
                        e.message ?: e.toString()
                    }
                }
                if (err == null) {
                    succeeded += app.name
                } else {
                    Jobs.line("${app.name} failed: $err")
                    failed += app.name to err
                }
            }
        } catch (e: Exception) {
            val msg = e.message ?: e.toString()
            for (app in targets) {
                if (app.name !in succeeded && failed.none { it.first == app.name }) {
                    failed += app.name to msg
                }
            }
        } finally {
            for (app in targets) apps.markInstalled(app, true)
        }
        Jobs.finish(AppUpdatesCore.formatBatchSummary(targets.size, succeeded, failed))
        worker.execute { shutdown(); launch() }
        AppUpdates.invalidate()
        AppUpdates.maybeCheckAsync(this, force = true)
    }

    /** Pulls [app]'s images and runs its install script; returns an error, or null. */
    private fun installApp(app: AppDef, apps: Apps, alpine: Alpine, paths: Paths): String? {
        val arch = Oci.archFor(paths.libDir)
        if (app.arches.isNotEmpty() && arch !in app.arches) {
            throw java.io.IOException("${app.name} isn't available for this phone's CPU ($arch)")
        }
        alpine.ensure(Jobs::line)
        for ((key, ref) in app.images) {
            val dir = apps.imageDir(app, key)
            if (Oci.isUpToDate(dir, ref)) {
                Jobs.line("$ref already up to date")
            } else {
                Oci(arch).pull(ref, dir, Jobs::line)
            }
            alpine.prepareRootfs(dir)
        }
        val rc = alpine.run(app.install, Jobs::line)
        if (rc == 0) apps.markInstalled(app, true)
        return if (rc == 0) null else "install script exited with $rc"
    }

    /**
     * Restores a whole-server backup file: reads its manifest, installs the modules that are not
     * here yet, unpacks the data over them, applies each module's on/off state and restarts the
     * server so the services come back the way they were. Runs on the installer queue.
     */
    private fun runRestoreJob(path: String) {
        val file = File(path)
        val paths = Paths(this)
        val apps = Apps(this, paths)
        val alpine = Alpine(this, paths)
        val cfg = Config(this)
        Jobs.begin("Restoring backup")
        val error = try {
            if (!Backup.verifyBackup(file)) throw java.io.IOException("That file is not a valid Phone Server backup")
            if (Backup.snapshotBeforeRestore(this, paths)) Jobs.line("Saved the current settings in case the restore must be undone")
            val manifest = file.inputStream().use { AppArchive.peekManifest(it) }.let(BackupCore::parse)
            // Install missing modules first so their data unpacks into a working install.
            for (entry in manifest) {
                val app = apps.catalog.firstOrNull { it.id == entry.id } ?: continue
                if (apps.isInstalled(app)) continue
                Jobs.step("Installing ${app.name}")
                installApp(app, apps, alpine, paths)?.let { throw java.io.IOException("${app.name}: $it") }
            }
            val roots = Backup.roots(apps, cfg, alpine, paths)
            var shown = 0L
            val written = file.inputStream().use { input ->
                AppArchive.read(roots, input) { done ->
                    if (done - shown >= (32L shl 20)) { shown = done; Jobs.line("  restored ${done / (1L shl 20)} MB") }
                }
            }
            // Vault ciphertext cannot survive a reinstall (its Keystore key is
            // deleted with the app), so the backup carries a migration payload:
            // import it under the current key now, before the restart.
            val vaultRestored = Backup.importVaultExport(this, paths)
            if (vaultRestored > 0) Jobs.line("Restored $vaultRestored vault entries")
            if (manifest.isEmpty()) Jobs.line("No module list in this backup: data restored, modules left as they are")
            else for (entry in manifest) cfg.setDisabled(entry.id, !entry.enabled)
            Jobs.line("Restored ${written / (1L shl 20)} MB; restarting services")
            worker.submit { shutdown(); launch() }.get()
            null
        } catch (e: Exception) {
            e.message ?: e.toString()
        } finally {
            file.delete()
        }
        Jobs.finish(error)
    }

    private fun restartNow() = worker.submit { shutdown(); launch() }.get()

    /**
     * Takes over app [id] from cluster member [from]: installs it here if needed, turns it off
     * there, copies its data (and with [library] its library) straight from that phone, and
     * starts it here. If anything fails once it was turned off there, it's turned back on there.
     */
    private fun runMoveApp(id: String, from: String, library: Boolean, removeSource: Boolean) {
        val paths = Paths(this)
        val apps = Apps(this, paths)
        val app = apps.catalog.firstOrNull { it.id == id } ?: return
        val alpine = Alpine(this, paths)
        val cfg = Config(this)
        val cluster = Cluster.instance
        val src = cluster?.state?.peer(from)
        Jobs.begin("Moving ${app.name} from ${src?.name ?: "another phone"}")
        var stoppedThere = false
        val error = try {
            if (cluster == null || src == null) throw java.io.IOException("That phone left the cluster")
            fun call(method: String, path: String, body: org.json.JSONObject? = null): org.json.JSONObject {
                val (status, o) = cluster.peerJson(src, method, path, body)
                if (status != 200) throw java.io.IOException(o.optString("error", "${src.name} answered $status"))
                return o
            }
            val size = call("GET", "/api/modules/${app.id}/export?size=1&library=${if (library) 1 else 0}")
            val bytes = size.optLong("bytes")
            val libraryBytes = if (library) size.optLong("libraryBytes") else 0
            Jobs.line("${app.name} has ${mb(bytes)} of settings and data" + if (library) " and ${mb(libraryBytes)} in its library" else "")
            val room = paths.root.usableSpace - (256L shl 20)
            val libRoom = apps.libraryDir(app, cfg, alpine)?.let { generateSequence(it) { f -> f.parentFile }.firstOrNull(File::exists)?.usableSpace }
            if (bytes + (if (libRoom == null) libraryBytes else 0) > room) throw java.io.IOException("Not enough space here: needs ${mb(bytes)}, ${mb(room)} free")
            if (libRoom != null && libraryBytes > libRoom) throw java.io.IOException("Not enough space for the library here: needs ${mb(libraryBytes)}, ${mb(libRoom)} free")

            if (!apps.isInstalled(app)) {
                Jobs.line("Installing ${app.name} on this phone first")
                installApp(app, apps, alpine, paths)?.let { throw java.io.IOException(it) }
            }
            // Off here too, so the copy doesn't race the fresh install.
            cfg.setDisabled(app.id, true)
            restartNow()

            Jobs.line("Turning ${app.name} off on ${src.name}")
            call("POST", "/api/modules/${app.id}/disable")
            stoppedThere = true
            val deadline = System.currentTimeMillis() + 120_000
            while (true) {
                val m = call("GET", "/api/modules").getJSONArray("apps").let { a -> (0 until a.length()).map(a::getJSONObject) }.first { it.getString("id") == app.id }
                if (m.optString("state") == "stopped") break
                if (System.currentTimeMillis() > deadline) throw java.io.IOException("${app.name} didn't stop on ${src.name}")
                Thread.sleep(2000)
            }

            Jobs.line("Copying from ${src.name}…")
            val roots = apps.archiveRoots(app, cfg, alpine, library)
            // Replace this phone's settings and database; a library is merged, never emptied.
            for (p in app.data) alpine.removeGuest(p)
            val lib = apps.libraryDir(app, cfg, alpine)?.canonicalFile
            apps.dataDir(app).listFiles().orEmpty().filter { lib == null || it.canonicalFile != lib }.forEach(alpine::removeGuestHost)
            val total = bytes + libraryBytes
            var shown = 0L
            cluster.peerStream(src, "/api/modules/${app.id}/export?library=${if (library) 1 else 0}").use { res ->
                if (res.status != 200) throw java.io.IOException(try { org.json.JSONObject(res.text()).optString("error") } catch (_: Exception) { "" }.ifEmpty { "${src.name} answered ${res.status}" })
                AppArchive.read(roots, res.body) { done ->
                    if (done - shown >= maxOf(total / 20, 32L shl 20)) { shown = done; Jobs.line("  ${mb(done)} of ${mb(total)}") }
                }
            }
            Jobs.line("Copied ${mb(total)}")

            cfg.setDisabled(app.id, false)
            restartNow()
            Jobs.line("${app.name} now runs on this phone")
            // A move is a deliberate handover: this phone becomes the HA primary and the term moves
            // forward, so the phone we copied from cannot take the app back on its next watch.
            if (app.id in cfg.haApps) {
                val selfId = cluster?.state?.id.orEmpty()
                if (selfId.isNotEmpty()) {
                    cfg.setHaPrimary(app.id, selfId)
                    cfg.setHaTerm(app.id, cfg.haTerm(app.id) + 1)
                    cfg.setHaOwner(app.id, selfId)
                    val note = org.json.JSONObject().put("id", app.id).put("primary", selfId).put("term", cfg.haTerm(app.id))
                    for (p in cluster?.state?.peers().orEmpty()) {
                        runCatching { cluster?.peerJson(p, "POST", "/api/ha", note, readTimeoutMs = 8000) }
                    }
                    Jobs.line("${app.name} is highly available here now")
                }
            }
            if (removeSource) {
                // Never empty a library another app on that phone still uses.
                val deleteLibrary = library && (size.optJSONArray("sharedWith")?.length() ?: 0) == 0
                Jobs.line("Removing ${app.name} from ${src.name}" + if (library && !deleteLibrary) " (its library stays: other apps there use it)" else "")
                try { call("POST", "/api/modules/${app.id}/remove", org.json.JSONObject().put("deleteData", true).put("deleteLibrary", deleteLibrary)
                    // The user chose to move the library here, so the copy left behind may go.
                    .apply { if (deleteLibrary) put(LibraryDeleteCore.FIELD, LibraryDeleteCore.PHRASE) }) }
                catch (e: Exception) { Jobs.line("Couldn't remove it there: ${e.message}. Remove it from ${src.name}'s Modules page.") }
            }
            null
        } catch (e: Exception) {
            if (stoppedThere && cluster != null && src != null) {
                Jobs.line("Turning ${app.name} back on on ${src.name}")
                try { cluster.peerJson(src, "POST", "/api/modules/${app.id}/enable") } catch (_: Exception) {}
            }
            e.message ?: e.toString()
        }
        Jobs.finish(error)
    }

    /** Re-creates deployment [id] from cluster member [from] here (built from Git), then deletes it there. */
    private fun runMoveDeploy(id: String, from: String, removeSource: Boolean) {
        val paths = Paths(this)
        val cluster = Cluster.instance
        val src = cluster?.state?.peer(from)
        val created = try {
            if (cluster == null || src == null) throw java.io.IOException("That phone left the cluster")
            val (status, o) = cluster.peerJson(src, "GET", "/api/deploys/$id/config")
            if (status != 200) throw java.io.IOException(o.optString("error", "${src.name} answered $status"))
            if (o.optString("source") == "upload") throw java.io.IOException("Uploaded deployments can't be moved yet: create it here and upload the project")
            Deploys(this, paths).create(o, imported = true)
        } catch (e: Exception) {
            Jobs.begin("Moving deployment $id")
            Jobs.finish(e.message ?: e.toString())
            return
        }
        runDeployJob(created.id, true)
        if (Jobs.error == null && removeSource) {
            try { cluster!!.peerJson(src!!, "DELETE", "/api/deploys/$id") } catch (e: Exception) {
                Jobs.line("Couldn't delete it on ${src!!.name}: ${e.message}")
            }
            Jobs.line("${created.name} moved from ${src.name}")
        }
    }

    private fun mb(bytes: Long) = if (bytes >= 1L shl 30) "%.1f GB".format(bytes / 1073741824.0) else "${(bytes shr 20).coerceAtLeast(if (bytes > 0) 1 else 0)} MB"

    /**
     * Deletes [app]'s settings and database (in Alpine and in appdata/) and, with
     * [deleteLibrary], the contents of its library folder. The library folder itself stays, as
     * it may be one the user picked.
     */
    private fun wipe(app: AppDef, apps: Apps, alpine: Alpine, deleteLibrary: Boolean) {
        val library = apps.libraryDir(app, Config(this), alpine)?.canonicalFile
        for (p in app.data) {
            Jobs.line("Deleting $p")
            alpine.removeGuest(p)
        }
        apps.dataDir(app).listFiles().orEmpty()
            .filter { library == null || it.canonicalFile != library }
            .forEach {
                Jobs.line("Deleting ${it.name}")
                alpine.removeGuestHost(it)
            }
        if (deleteLibrary && library != null && library.isDirectory) {
            Jobs.line("Deleting everything in the library")
            library.listFiles().orEmpty().forEach(alpine::removeGuestHost)
        }
    }

    private fun shutdown() {
        supervisor?.stop()
        supervisor = null
    }

    private fun startInForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Server", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("Phone Server running")
            .setContentText("Tap to open dashboard")
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(
                android.graphics.drawable.Icon.createWithResource(this, R.drawable.ic_stat),
                "Keep alive",
                PendingIntent.getService(this, 0, Intent(this, ServerService::class.java).setAction(ACTION_KEEPALIVE), PendingIntent.FLAG_IMMUTABLE)
            ).build())
            .setOngoing(true)
            .build()
        // Must be a subset of android:foregroundServiceType in the manifest. The server is a
        // long-running local service, not a data sync: asking for dataSync here failed on
        // Android 14+ (undeclared type, missing FOREGROUND_SERVICE_DATA_SYNC) and stopped the
        // service as soon as it started. specialUse has no six-hour limit.
        val fgType = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        if (fgType != 0) {
            startForeground(NOTIFICATION_ID, notification, fgType)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }
}


