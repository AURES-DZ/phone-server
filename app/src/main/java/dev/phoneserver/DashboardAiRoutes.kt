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
internal fun Dashboard.dashboardAiRoutes(r: Request, seg: List<String>, peer: Peer?, phoneControl: PhoneControl): Response? {
    return when {
        seg.firstOrNull() == "ai" && seg.getOrNull(1) in setOf("routines", "briefs", "speak") -> routines.handle(r, seg.drop(1))
        seg.firstOrNull() == "ai" -> ai.handle(r, seg.drop(1))
        seg.firstOrNull() == "mcp" -> mcp.api(r, seg.drop(1), peer != null)
        // Phase 2 smart re-integration (REQ-20261228-006): one minimal contract, cached probe.
        r.method == "GET" && (seg == listOf("opencode") || seg == listOf("opencode", "status")) ->
            Response.json(OpenCode.status(ctx, paths, cfg))
        r.method == "GET" && seg == listOf("opencode", "catalog") ->
            Response.json(OpenCode.catalog(ctx, paths, cfg))
        r.method == "POST" && seg == listOf("opencode", "start") -> Response.json(OpenCode.start(ctx, paths, cfg))
        r.method == "POST" && seg == listOf("opencode", "stop") -> Response.json(OpenCode.stop(ctx, paths, cfg))
        r.method == "POST" && seg == listOf("opencode", "check") ->
            Response.json(OpenCode.status(ctx, paths, cfg, forceProbe = true))
        r.method == "POST" && seg == listOf("opencode", "provider") -> {
            val b = r.json()
            val res = OpenCode.saveProvider(ctx, paths, cfg, b.optString("provider"), b.optString("apiKey"), b.optString("baseUrl"))
            Response.json(res, if (res.optBoolean("ok")) 200 else 400)
        }
        r.method == "POST" && seg == listOf("opencode", "provider", "remove") -> {
            val b = r.json()
            val res = OpenCode.removeProvider(ctx, paths, cfg, b.optString("provider"))
            Response.json(res, if (res.optBoolean("ok")) 200 else 400)
        }
        else -> null
    }
}
