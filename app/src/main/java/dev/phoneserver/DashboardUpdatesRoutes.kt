package dev.phoneserver

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

// DASH-R2 structural split: moved verbatim from Dashboard.kt; behavior unchanged.
internal fun Dashboard.updatePrefsJson(cfg: Config): JSONObject {
    val p = cfg.updatePrefs
    val r = UpdatePrefsCore.RECOMMENDED
    return JSONObject()
        .put("channel", p.channel)
        .put("checkEveryHours", p.checkEveryHours)
        .put("notify", p.notify)
        .put("autoDownload", p.autoDownload)
        .put("autoInstall", p.autoInstall)
        .put("checkOnStart", p.checkOnStart)
        .put("checkOnWifi", p.checkOnWifi)
        .put("wifiOnly", p.wifiOnly)
        .put("allowMeteredDownload", p.allowMeteredDownload)
        .put("keepApk", p.keepApk)
        .put("sound", p.sound)
        .put("intervals", org.json.JSONArray(UpdatePrefsCore.INTERVALS))
        .put(
            "recommended",
            JSONObject().put("channel", r.channel).put("checkEveryHours", r.checkEveryHours)
                .put("notify", r.notify).put("autoDownload", r.autoDownload).put("autoInstall", r.autoInstall)
                .put("checkOnStart", r.checkOnStart).put("checkOnWifi", r.checkOnWifi)
                .put("wifiOnly", r.wifiOnly).put("allowMeteredDownload", r.allowMeteredDownload)
                .put("keepApk", r.keepApk).put("sound", r.sound),
        )
}

internal fun Dashboard.saveUpdatePrefs(cfg: Config, body: JSONObject) {
    if (body.optBoolean("reset")) {
        cfg.updatePrefs = UpdatePrefsCore.RECOMMENDED
        return
    }
    val cur = cfg.updatePrefs
    cfg.updatePrefs = UpdatePrefsCore.normalize(
        UpdatePrefs(
            channel = body.optString("channel", cur.channel),
            checkEveryHours = body.optInt("checkEveryHours", cur.checkEveryHours),
            notify = body.optBoolean("notify", cur.notify),
            autoDownload = body.optBoolean("autoDownload", cur.autoDownload),
            autoInstall = body.optBoolean("autoInstall", cur.autoInstall),
            checkOnStart = body.optBoolean("checkOnStart", cur.checkOnStart),
            checkOnWifi = body.optBoolean("checkOnWifi", cur.checkOnWifi),
            wifiOnly = body.optBoolean("wifiOnly", cur.wifiOnly),
            allowMeteredDownload = body.optBoolean("allowMeteredDownload", cur.allowMeteredDownload),
            keepApk = body.optBoolean("keepApk", cur.keepApk),
            sound = body.optBoolean("sound", cur.sound),
        ),
    )
}

internal fun Dashboard.dashboardUpdatesRoutes(r: Request, seg: List<String>, peer: Peer?, phoneControl: PhoneControl): Response? {
    return when {
        r.method == "GET" && seg == listOf("update") -> Response.json(Updater.json(ctx, r.query["refresh"] == "1"))
        r.method == "POST" && seg == listOf("update", "install") ->
            Updater.installVersion(ctx, r.query["version"] ?: r.json().optString("version").ifBlank { null })
                ?.let { Response.error(409, it) } ?: Response.ok()
        r.method == "POST" && seg == listOf("update", "apply") ->
            Updater.applyDownloaded(ctx)?.let { Response.error(409, it) } ?: Response.ok()
        r.method == "POST" && seg == listOf("update", "upload") ->
            Updater.installUpload(ctx, r)?.let { Response.error(409, it) }
                ?: Updater.error?.let { Response.error(400, it) } ?: Response.ok()
        r.method == "GET" && seg == listOf("update", "prefs") -> Response.json(updatePrefsJson(cfg))
        r.method == "POST" && seg == listOf("update", "prefs") -> {
            saveUpdatePrefs(cfg, r.json())
            Response.json(updatePrefsJson(cfg))
        }
        else -> null
    }
}
