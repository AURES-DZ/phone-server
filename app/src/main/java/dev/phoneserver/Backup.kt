package dev.phoneserver

import android.content.Context
import java.io.File

/**
 * Whole-server backup and restore.
 *
 * One archive holds EVERYTHING: every installed app's data, ALL system configurations,
 * the Tailscale state, AdGuard Home, SSH keys, dashboard passwords, network settings,
 * SSL certificates, custom scripts, and the app preferences. It reuses the same
 * [AppArchive] format as the per-app export/import, so a backup taken here can be
 * restored after a reinstall or onto another phone, without the helper scripts
 * keeping module state in sync by hand.
 *
 * Restoring overwrites the current module data: stop the affected modules first.
 */
object Backup {
    /** The roots to archive, in a stable order so a restore reads them back into the same spots. */
    fun roots(apps: Apps, cfg: Config, alpine: Alpine, paths: Paths, include: Set<String> = BackupCore.ALL): List<AppArchive.Root> {
        val out = ArrayList<AppArchive.Root>()
        // Every catalog app, not just the installed ones: a backup taken before a reinstall must
        // find its roots again after it. Names are unique per app, or two apps' "data0" collide.
        if ("modules" in include) {
            for (app in apps.catalog) {
                for (r in apps.archiveRoots(app, cfg, alpine, library = false)) {
                    out += AppArchive.Root("${app.id}~${r.name}", r.dir, r.skip)
                }
            }
        }
        if ("media" in include) {
            for (app in apps.catalog) {
                for (r in apps.archiveRoots(app, cfg, alpine, library = true)) {
                    if (r.name == "library") out += AppArchive.Root("${app.id}~library", r.dir, r.skip)
                }
            }
        }
        // SQL dumps of the database modules, written just before the archive is built.
        if ("databases" in include) out += AppArchive.Root("dbdump", File(paths.home, "dbdump"))
        if ("settings" !in include) return out
        // The Tailscale node key: restoring it keeps the same node identity and login.
        out += AppArchive.Root("tailscale", File(paths.root, "tailscale"))
        // App preferences live beside filesDir, in shared_prefs.
        paths.root.parentFile?.let { out += AppArchive.Root("prefs", File(it, "shared_prefs")) }
        // SSH keys: authorized_keys + host keys
        out += AppArchive.Root("ssh", File(paths.home, ".ssh"))
        // Dashboard password hash + auth config
        out += AppArchive.Root("dashboard-auth", File(paths.root, "dashboard-auth.json"))
        // AdGuard Home configuration (if installed)
        out += AppArchive.Root("adguard", File(paths.root, "alpine/etc/adguardhome"))
        // Network/DNS configuration
        out += AppArchive.Root("dns-config", File(paths.root, "alpine/etc/resolv.conf"))
        // Caddy configuration (web server)
        out += AppArchive.Root("caddy", File(paths.etc, "Caddyfile"))
        out += AppArchive.Root("caddy-snippets", File(paths.etc, "Caddyfile.d"))
        // SSL certificates
        out += AppArchive.Root("certs", File(paths.root, "alpine/etc/ssl"))
        // Custom scripts and hooks
        out += AppArchive.Root("scripts", File(paths.root, "scripts"))
        // Alpine package database (installed packages list)
        out += AppArchive.Root("apk-world", File(paths.root, "alpine/etc/apk/world"))
        // Cron jobs
        out += AppArchive.Root("cron", File(paths.root, "alpine/etc/crontabs"))
        // All /etc configs that user might have modified
        out += AppArchive.Root("etc-all", File(paths.root, "alpine/etc"))
        return out
    }

    /** Total uncompressed size of [roots], for a pre-flight check in the UI. */
    fun size(roots: List<AppArchive.Root>): Long = AppArchive.size(roots)

    /**
     * The manifest of the current install: every installed module and whether it is running.
     * A restore reads it back to reinstall the modules and start the ones that were on.
     */
    fun manifest(apps: Apps, cfg: Config, include: Set<String> = BackupCore.ALL): ByteArray =
        BackupCore.manifest(apps.installed().map { BackupCore.Entry(it.id, !cfg.isDisabled(it.id)) }, System.currentTimeMillis(), include)

    /** Where automatic pre-update snapshots and safe-mode state live. */
    fun dir(paths: Paths) = File(paths.root, "backups").also { it.mkdirs() }

    /** The last settings snapshot, taken just before an update; see [snapshotSettings]. */
    fun snapshotFile(paths: Paths) = File(dir(paths), "pre-update.psbackup")

    /** A settings snapshot taken just before a restore, so a restore that fails can be undone. */
    fun preRestoreFile(paths: Paths) = File(dir(paths), "pre-restore.psbackup")

    fun snapshotBeforeRestore(paths: Paths): Boolean = try {
        preRestoreFile(paths).outputStream().use { AppArchive.write(fullSettingsRoots(paths), it) }
        true
    } catch (_: Exception) {
        false
    }

    fun restoreBeforeRestore(paths: Paths): Boolean {
        val f = preRestoreFile(paths)
        if (!f.isFile) return false
        f.inputStream().use { AppArchive.read(fullSettingsRoots(paths), it) }
        return true
    }

    /**
     * Comprehensive settings snapshot: dashboard layout + tailnet identity + passwords + SSH + AdGuard + network.
     * This is larger than the old snapshot but ensures full recovery.
     */
    fun fullSettingsRoots(paths: Paths): List<AppArchive.Root> = listOf(
        AppArchive.Root("uiprefs", File(paths.root, "ui-prefs.json")),
        AppArchive.Root("tailscale", File(paths.root, "tailscale")),
        AppArchive.Root("dashboard-auth", File(paths.root, "dashboard-auth.json")),
        AppArchive.Root("ssh", File(paths.home, ".ssh")),
        AppArchive.Root("adguard", File(paths.root, "alpine/etc/adguardhome")),
        AppArchive.Root("caddy", File(paths.etc, "Caddyfile")),
        AppArchive.Root("caddy-snippets", File(paths.etc, "Caddyfile.d")),
    )

    /** Best-effort snapshot taken before an update, so the emergency restore has something to put back. */
    fun snapshotSettings(paths: Paths): Boolean = try {
        snapshotFile(paths).outputStream().use { AppArchive.write(fullSettingsRoots(paths), it) }
        true
    } catch (_: Exception) {
        false
    }

    /** Restores the last pre-update settings snapshot; false if there is none. */
    fun restoreSettings(paths: Paths): Boolean {
        val f = snapshotFile(paths)
        if (!f.isFile) return false
        f.inputStream().use { AppArchive.read(fullSettingsRoots(paths), it) }
        return true
    }

    /** Verifies a backup file is a readable archive with at least one root and a manifest. */
    fun verifyBackup(file: File): Boolean = try {
        val roots = file.inputStream().use { AppArchive.listRoots(it) }
        val manifest = file.inputStream().use { AppArchive.peekManifest(it) }
        roots.isNotEmpty() && manifest != null
    } catch (_: Exception) {
        false
    }
}

