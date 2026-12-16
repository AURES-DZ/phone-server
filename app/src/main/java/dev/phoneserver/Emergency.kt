package dev.phoneserver

import android.content.Context
import org.json.JSONObject
import java.io.File

/**
 * Recovery from a bad state: a release that broke the dashboard, or a module that stops the
 * server from starting. Everything here is reachable from the dashboard, from MCP and from the
 * phone app, so a broken web UI is never a dead end.
 *
 * Nothing here deletes module data:
 *  - safe mode turns every installed module off (and remembers which were on);
 *  - reset layout restores the default dashboard look;
 *  - restore settings puts back the snapshot taken before the last update;
 *  - update latest rolls forward to the newest published build.
 */
object Emergency {
    private fun stateFile(paths: Paths) = File(Backup.dir(paths), "safe-mode.ids")

    fun isSafeMode(paths: Paths) = stateFile(paths).isFile

    /** Turns every installed module off, remembering which were on, then restarts. Returns their ids. */
    fun enterSafeMode(ctx: Context): List<String> {
        val paths = Paths(ctx)
        val apps = Apps(ctx, paths)
        val cfg = Config(ctx)
        val wasOn = apps.installed().filter { !cfg.isDisabled(it.id) }.map { it.id }
        stateFile(paths).writeText(EmergencyCore.encode(wasOn))
        for (app in apps.installed()) cfg.setDisabled(app.id, true)
        ServerService.restart(ctx)
        return wasOn
    }

    /** Re-enables the modules that were on before safe mode, then restarts. Returns how many. */
    fun exitSafeMode(ctx: Context): Int {
        val paths = Paths(ctx)
        val apps = Apps(ctx, paths)
        val cfg = Config(ctx)
        val on = EmergencyCore.decode(runCatching { stateFile(paths).readText() }.getOrNull()).toSet()
        var enabled = 0
        for (app in apps.installed()) {
            val wanted = app.id in on
            cfg.setDisabled(app.id, !wanted)
            if (wanted) enabled++
        }
        stateFile(paths).delete()
        ServerService.restart(ctx)
        return enabled
    }

    /** Restores the default dashboard layout (the `ui-prefs.json` the panel writes). */
    fun resetDashboardLayout(paths: Paths): Boolean =
        File(paths.root, "ui-prefs.json").let { it.isFile && it.delete() }

    /** Puts back the pre-update settings snapshot and restarts so it takes effect. */
    fun restoreSettings(ctx: Context): Boolean {
        val ok = Backup.restoreSettings(Paths(ctx))
        if (ok) {
            Backup.importVaultExport(ctx, Paths(ctx))
            ServerService.restart(ctx)
        }
        return ok
    }

    fun status(ctx: Context): JSONObject {
        val paths = Paths(ctx)
        val apps = Apps(ctx, paths)
        val cfg = Config(ctx)
        val installed = apps.installed()
        val snap = Backup.snapshotFile(paths)
        return JSONObject()
            .put("safeMode", isSafeMode(paths))
            .put("snapshot", snap.isFile)
            .put("snapshotAt", if (snap.isFile) snap.lastModified() else 0L)
            .put("installed", installed.size)
            .put("enabled", installed.count { !cfg.isDisabled(it.id) })
            .put(
                "version",
                runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "",
            )
    }
}
