package dev.phoneserver

import android.content.Context
import org.json.JSONObject
import java.io.File

/**
 * A whole-server backup built in the background, so the dashboard can show a real percentage
 * instead of an opaque download. The finished file is cached; [BackupTransfer] copies it to a
 * location the user chooses.
 *
 * Now includes COMPLETE backup: all app data, Tailscale, SSH, AdGuard, passwords,
 * SSL certs, Caddy, network config, scripts, cron, Alpine packages, etc.
 */
object BackupJob {
    @Volatile var running = false; private set
    @Volatile var done = false; private set
    @Volatile var error: String? = null; private set
    @Volatile var total = 0L; private set
    @Volatile var sent = 0L; private set
    @Volatile var started = 0L; private set
    @Volatile var finishedAt = 0L

    fun file(ctx: Context): File = File(ctx.cacheDir, "phone-server-backup.psbackup")

    fun percent(): Int = when {
        done -> 100
        total <= 0L -> 0
        else -> (sent * 100 / total).toInt().coerceIn(0, 99)
    }

    @Synchronized
    fun start(ctx: Context, apps: Apps, cfg: Config, alpine: Alpine, paths: Paths, include: Set<String> = BackupCore.ALL, dest: File? = null): String? {
        if (running) return "A backup is already running"
        val f = dest ?: file(ctx)
        f.delete()
        // Dump the databases first when they are wanted, so the SQL lands inside the archive.
        if ("databases" in include) DatabaseDump.before(alpine, apps)
        if ("settings" in include) Backup.writeVaultExport(ctx, paths)
        val roots = Backup.roots(apps, cfg, alpine, paths, include)
        val manifest = Backup.manifest(apps, cfg, include)
        total = Backup.size(roots)
        sent = 0
        done = false
        error = null
        started = System.currentTimeMillis()
        finishedAt = 0
        running = true
        ServerPower.setBackupActive(true)
        Thread({
            try {
                f.outputStream().buffered(1 shl 16).use { out ->
                    AppArchive.write(roots, out, manifest) { n -> sent = n }
                }
                done = true
            } catch (e: Exception) {
                error = e.message ?: "The backup failed"
                f.delete()
            } finally {
                // The decrypted vault-migration payload must not linger at rest
                // once the archive has been written (or failed).
                runCatching { Backup.vaultExportFile(paths).delete() }
                running = false
                finishedAt = System.currentTimeMillis()
                ServerPower.setBackupActive(false)
            }
        }, "backup").apply { isDaemon = true; start() }
        return null
    }

    fun status(): JSONObject = JSONObject()
        .put("running", running)
        .put("done", done)
        .put("error", error ?: JSONObject.NULL)
        .put("bytes", sent)
        .put("total", total)
        .put("percent", percent())
        .put("started", started)
        .put("finishedAt", finishedAt)
        .put("size", if (done) total else 0)
}

