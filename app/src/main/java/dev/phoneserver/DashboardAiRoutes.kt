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
        r.method == "GET" && (seg == listOf("opencode") || seg == listOf("opencode", "status")) -> Response.json(OpenCode.status(ctx, paths, cfg))
        r.method == "POST" && seg == listOf("opencode", "provider") -> {
            val b = r.json()
            val res = OpenCode.configureProvider(ctx, paths, cfg, b.optString("provider"), b.optString("apiKey"), b.optString("baseUrl"), b.optString("models"))
            Response.json(res, if (res.optBoolean("ok")) 200 else 400)
        }
        r.method == "POST" && seg == listOf("opencode", "check") -> Response.json(OpenCode.status(ctx, paths, cfg))
        else -> null
    }
}
