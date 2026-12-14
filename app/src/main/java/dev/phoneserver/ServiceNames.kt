package dev.phoneserver

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Lists and publishes the phone's service names. Publishing is a user action (or a scheduled one),
 * never something a status poll does, because it talks to AdGuard Home over HTTP.
 */
object ServiceNames {
    fun services(ctx: Context, apps: Apps, cfg: Config, deploys: Deploys): List<ServiceNamesCore.Service> {
        val out = ArrayList<ServiceNamesCore.Service>()
        out += ServiceNamesCore.builtins(cfg.dashboardPort)
        for (app in apps.catalog) {
            if (!apps.isInstalled(app) || app.port !in 1..65535) continue
            out += ServiceNamesCore.service(app.id, app.name, app.port)
        }
        // Add deployments
        for (d in deploys.all()) {
            if (d.port in 1..65535) {
                out += ServiceNamesCore.service(d.id, d.name, d.port)
            }
        }
        // Every camera is served by the dashboard's IPCam page, so each gets its own name too.
        runCatching {
            for (cam in CameraService.cameras(ctx)) {
                val id = cam.optString("id")
                if (id.isBlank()) continue
                val name = cam.optString("name").ifBlank { "Camera $id" }
                out += ServiceNamesCore.service("cam-$id", name, cfg.dashboardPort, "/#cameras")
            }
        }
        return out.distinctBy { it.host }
    }

    /** Every IPv4 address this phone answers on, Tailscale first so the name works away from home. */
    fun addresses(ctx: Context, paths: Paths, cfg: Config): List<String> {
        val out = LinkedHashSet<String>()
        runCatching {
            val ips = Tailscale(paths, cfg).status().optJSONArray("ips") ?: return@runCatching
            for (i in 0 until ips.length()) out += ips.optString(i)
        }
        out += Device(ctx).ips
        return out.filter { it.isNotBlank() && ':' !in it && !Peer.isLocal(it) }
    }

    /** Whether AdGuard Home can be configured here (its generated admin password is on disk). */
    fun adguardReady(paths: Paths): Boolean =
        File(paths.root, "alpine/var/lib/adguardhome/.initial-password").isFile

    fun publish(ctx: Context, paths: Paths, apps: Apps, cfg: Config, deploys: Deploys): Int {
        val ips = addresses(ctx, paths, cfg)
        if (ips.isEmpty()) return 0
        return AdGuardClients.publish(paths, services(ctx, apps, cfg, deploys).associate { it.host to ips })
    }

    fun json(ctx: Context, paths: Paths, apps: Apps, cfg: Config, deploys: Deploys, check: Boolean = false): JSONObject {
        val list = services(ctx, apps, cfg, deploys)
        val services = JSONArray().apply {
            list.forEach { put(if (check) it.json().put("reachable", reachable(it.port)) else it.json()) }
        }
        return JSONObject()
            .put("zone", ServiceNamesCore.ZONE)
            .put("adguard", adguardReady(paths))
            .put("every", cfg.adguardNameSyncMinutes)
            .put("checked", check)
            .put("addresses", JSONArray(addresses(ctx, paths, cfg)))
            .put("services", services)
    }

    /**
     * Whether something is listening on the phone's own loopback for a service's port. Runs only
     * when the caller asks (`?check=1`), never on the polled status, so a name whose service is
     * down can be flagged instead of silently failing to open.
     */
    fun reachable(port: Int, timeoutMs: Int = 400): Boolean = runCatching {
        if (port !in 1..65535) return false
        java.net.Socket().use { s -> s.connect(java.net.InetSocketAddress("127.0.0.1", port), timeoutMs); true }
    }.getOrDefault(false)
}
