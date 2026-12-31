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
        // Voice Gateway (TinyASR T2, VOICEAI-R1): /api/ai/voice/* — before the generic ai branch
        seg.firstOrNull() == "ai" && seg.getOrNull(1) == "voice" ->
            VoiceGatewayRoutes.handle(r, seg.drop(1), voiceGateway, voiceTelegram)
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
        // Phase 2 Slice 2: OpenCode chat (REQ-20261228-006).
        r.method == "GET" && seg == listOf("opencode", "chat-models") ->
            Response.json(OpenCode.chatModelsInfo(ctx, paths, cfg))
        r.method == "GET" && seg == listOf("opencode", "sessions") ->
            Response.json(OpenCode.listSessions(ctx, paths, cfg))
        r.method == "POST" && seg == listOf("opencode", "sessions") -> {
            val res = OpenCode.createSession(ctx, paths, cfg, r.json())
            Response.json(res, if (res.optBoolean("ok")) 200 else 400)
        }
        r.method == "GET" && seg.size == 4 && seg[0] == "opencode" && seg[1] == "sessions" && seg[3] == "messages" -> {
            val res = OpenCode.sessionMessages(ctx, paths, cfg, seg[2])
            Response.json(res, if (res.optBoolean("ok")) 200 else 404)
        }
        r.method == "POST" && seg.size == 4 && seg[0] == "opencode" && seg[1] == "sessions" && seg[3] == "messages" -> {
            val res = OpenCode.streamChatMessage(ctx, paths, cfg, seg[2], r.json())
            if (res == null) Response.error(400, "OpenCode is not ready") else res
        }
        r.method == "POST" && seg.size == 4 && seg[0] == "opencode" && seg[1] == "sessions" && seg[3] == "abort" -> {
            val res = OpenCode.abortSession(ctx, paths, cfg, seg[2])
            Response.json(res, if (res.optBoolean("ok")) 200 else 404)
        }
        else -> null
    }
}
