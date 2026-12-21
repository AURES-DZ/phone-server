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
internal fun Dashboard.emergencyRoute(r: Request, seg: List<String>): Response = when {
    r.method == "GET" && seg.isEmpty() -> Response.json(Emergency.status(ctx))
    r.method == "POST" && seg == listOf("safe-mode") ->
        Response.json(JSONObject().put("ok", true).put("disabled", org.json.JSONArray(Emergency.enterSafeMode(ctx))))
    r.method == "POST" && seg == listOf("safe-mode", "exit") ->
        Response.json(JSONObject().put("ok", true).put("enabled", Emergency.exitSafeMode(ctx)))
    r.method == "POST" && seg == listOf("reset-ui") ->
        Response.json(JSONObject().put("ok", Emergency.resetDashboardLayout(paths)))
    r.method == "POST" && seg == listOf("snapshot") ->
        Response.json(JSONObject().put("ok", Backup.snapshotSettings(ctx, paths)))
    r.method == "POST" && seg == listOf("restore-settings") ->
        Response.json(JSONObject().put("ok", Emergency.restoreSettings(ctx)))
    r.method == "POST" && seg == listOf("update-latest") ->
        Updater.installLatest(ctx)?.let { Response.error(409, it) }
            ?: Response.json(JSONObject().put("ok", true).put("queued", true))
    else -> Response.error(404, "unknown emergency action")
}

internal fun Dashboard.dashboardSystemRoutes(r: Request, seg: List<String>, peer: Peer?, phoneControl: PhoneControl): Response? {
    return when {
        seg.firstOrNull() == "emergency" -> emergencyRoute(r, seg.drop(1))
        else -> null
    }
}
