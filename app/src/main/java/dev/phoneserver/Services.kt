package dev.phoneserver

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** A daemon to supervise: its argv, extra environment and, if not the home folder, its working directory. */
class Spec(val name: String, val command: List<String>, var env: Map<String, String> = emptyMap(), val workdir: File? = null)

object Services {
    private const val WAIT_FOR_DIR =
        "[ -d \"\$1\" ] && [ -w \"\$1\" ] || " +
            "{ echo \"Storage \$1 is not available (card or drive removed?)\"; exit 1; }; shift; exec \"\$@\""

    /**
     * Checked on every (re)start, so an app whose card was removed waits for it to come back
     * instead of writing somewhere else.
     */
    private fun waitFor(dir: String?, command: List<String>) =
        if (dir == null) command else listOf("/system/bin/sh", "-c", WAIT_FOR_DIR, "sh", dir) + command

    /** One process of a multi-service app, in its image's rootfs or in Alpine. */
    private fun serviceSpec(
        app: AppDef, svc: ServiceDef, apps: Apps, alpine: Alpine, p: Paths, storageDir: String?,
        procEnv: Map<String, String>, extraEnv: Map<String, String> = emptyMap(),
    ): Spec {
        val rootfs = svc.image?.let { apps.imageDir(app, it) } ?: alpine.root
        val image = svc.image?.let { ImageConfig.read(rootfs) }
        val argv = (svc.run ?: image?.let { it.entrypoint + it.cmd }.orEmpty()) + svc.args
        val secret = if (svc.env.values.any { "{{secret}}" in it }) apps.secret(app) else ""
        val env = svc.env.mapValues { it.value.replace("{{secret}}", secret) } + extraEnv
        val binds = svc.binds.map { (host, guest) ->
            val path = when {
                host == "@storage" -> storageDir ?: File(apps.dataDir(app), "storage").path
                host.startsWith("@data/") -> File(apps.dataDir(app), host.removePrefix("@data/")).path
                else -> host
            }
            File(path).mkdirs()
            path to guest
        }
        val usesStorage = svc.binds.any { it.first == "@storage" }
        val command = alpine.command(
            argv, env, binds,
            rootfs = rootfs,
            workdir = image?.workdir ?: "/root",
            baseEnv = image?.env ?: Alpine.BASE_ENV,
            sysvipc = svc.sysvipc,
        )
        return Spec("${app.id}-${svc.name}", waitFor(storageDir.takeIf { usesStorage }, command), procEnv)
    }

    fun enabled(ctx: Context, p: Paths, c: Config): List<Spec> = buildList {
        // sshd also serves the dashboard's terminal, so it runs even with SSH off: then it only
        // listens on loopback, on a port picked by the system.
        add(
            Spec(
                "sshd", listOf(
                    p.exe("sshd"),
                    "-listen", if (c.sshEnabled) ":${c.sshPort}" else "127.0.0.1:0",
                    "-hostkey", p.hostKey.path,
                    "-authorized-keys", p.authorizedKeys.path,
                    "-home", p.home.path,
                    "-session-log", p.sessionLog.path,
                    "-terminal-listen", "127.0.0.1:${Terminal.port(c.sshPort)}",
                ),
                mapOf("PHONE_SERVER_TERMINAL_TOKEN" to Terminal.token),
            )
        )
        if (c.webEnabled) add(
            Spec(
                "caddy",
                listOf(p.exe("caddy"), "run", "--config", p.caddyfile.path, "--adapter", "caddyfile"),
                CaddyConfigCore.ENV,
            )
        )
        if (c.tunnelToken.isNotEmpty() && !c.isDisabled("tunnel")) add(
            // Token goes through the environment so it doesn't show up in `ps`.
            Spec(
                "cloudflared",
                listOf(p.exe("cloudflared"), "tunnel", "--no-autoupdate", "run"),
                mapOf("TUNNEL_TOKEN" to c.tunnelToken),
            )
        )
        // llama.cpp is built for Android itself (LlamaRuntime), so it needs no Alpine.
        Ai.spec(ctx)?.let(::add)
        val alpine = Alpine(ctx, p)
        if (c.tailscaleEnabled) add(Tailscale(p, c).spec())
        // File Transfer hub (REQ-20261230-011): default off; starts only when enabled
        // and at least one protocol is on. Writes its config JSON once per start so
        // settings changes take effect at next restart; no secrets in this file.
        fileTransferSpec(p, c)?.let(::add)

        // File Transfer hub (REQ-20261230-011): default off; starts only when enabled
        // and at least one protocol is on. Writes its config JSON once per start so
        // settings changes take effect at next restart; no secrets in this file.
        fileTransferSpec(p, c)?.let(::add)

        if (alpine.installed) {
            val deploys = Deploys(ctx, p)
            for (d in deploys.all()) deploys.spec(d, alpine)?.let(::add)
            val procEnv = alpine.processEnv()
            val apps = Apps(ctx, p)
            val mlInstalled = apps.catalog.firstOrNull { it.id == ImmichMlCore.ML_APP_ID }
                ?.let { apps.isInstalled(it) } == true
            for (app in apps.installed().filterNot { c.isDisabled(it.id) || it.toolOnly }) {
                val dir = app.storagePath?.let { c.storageDir(app) }
                val extraEnv = if (app.id == ImmichMlCore.APP_ID) {
                    ImmichMlCore.envOverride(ImmichMlCore.effectiveEnabled(c.immichMlEnabled, mlInstalled))
                } else emptyMap()
                if (app.services.isEmpty()) {
                    val binds = if (dir != null) listOf(dir to app.storagePath!!) else emptyList()
                    add(Spec(app.id, waitFor(dir, alpine.command(app.run, app.env + extraEnv, binds)), procEnv))
                } else {
                    for (svc in app.services) add(serviceSpec(app, svc, apps, alpine, p, dir, procEnv, extraEnv))
                }
            }
        }
    }

    /** File Transfer daemon spec: one JSON config written from [Config] per start;
     *  defaults off; single listener only when enabled with at least one protocol. */
    private fun fileTransferSpec(p: Paths, c: Config): Spec? {
        val s = c.fileTransferSettings()
        if (!s.enabled || !s.anyProtocol) return null
        val cfg = JSONObject()
            .put("bind_host", s.bindHost)
            .put("ftp_port", s.ftpPort)
            .put("ftp_enabled", s.ftpEnabled)
            .put("plain_ftp", s.ftpPlainEnabled)
            .put("webdav_enabled", s.webdavEnabled)
            .put("webdav_port", s.webdavPort)
            .put("passive_min", s.passiveMin)
            .put("passive_max", s.passiveMax)
            .put("read_only", s.readOnly)
            .put("roots", s.roots.map { it.lowercase() }.filter { it in setOf("home", "www", "apps") }.joinToString(","))
            .put("users_file", p.fileTransferUsers.path)
            .put("cert_file", p.fileTransferCert.path)
            .put("key_file", p.fileTransferKey.path)
            .put("audit_file", p.fileTransferAudit.path)
            .put("max_file_size_mb", FileTransferCore.MAX_FILE_BYTES / (1024 * 1024))
        // One source of truth: settings -> config file; rotate/revoke users by rewriting
        // etc/filetransfer-users.json via T3 routes (daemon re-reads per request).
        p.fileTransferConfig.parentFile.mkdirs()
        p.fileTransferConfig.writeText(cfg.toString(2))
        val roots = s.roots.joinToString(":")
        return Spec(
            "filetransfer",
            listOf(
                p.exe("filetransfer"),
                "--config", p.fileTransferConfig.path,
            ),
            mapOf(
                "PHONE_SERVER_FILETRANSFER_ROOTS" to roots,
                "PHONE_SERVER_FILETRANSFER_USERS" to p.fileTransferUsers.path,
                "PHONE_SERVER_FILETRANSFER_AUDIT" to p.fileTransferAudit.path,
            ),
        )
    }
}

