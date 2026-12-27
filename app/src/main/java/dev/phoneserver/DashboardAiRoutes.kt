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
        r.method == "POST" && seg == listOf("opencode", "test") -> {
            val b = r.json()
            Response.json(OpenCode.testProvider(ctx, paths, cfg, b.optString("provider"), b.optString("apiKey"),
                b.optString("baseUrl"), b.optString("defaultModel")))
        }
        r.method == "POST" && seg == listOf("opencode", "provider") -> {
            val b = r.json()
            val res = OpenCode.configureProvider(ctx, paths, cfg, b.optString("provider"), b.optString("apiKey"),
                b.optString("baseUrl"), b.optString("models"), b.optString("defaultModel"),
                b.optString("titleModel"), b.optString("smallModel"), b.optBoolean("verified", false))
            Response.json(res, if (res.optBoolean("ok")) 200 else 400)
        }
        r.method == "POST" && seg == listOf("opencode", "start") -> Response.json(OpenCode.start(ctx, paths, cfg))
        r.method == "POST" && seg == listOf("opencode", "stop") -> Response.json(OpenCode.stop(ctx, paths, cfg))
        r.method == "POST" && seg == listOf("opencode", "providers") -> {
            val b = r.json()
            val res = OpenCode.setProviderEnabled(ctx, paths, cfg, b.optString("provider"), b.optBoolean("enabled", true))
            Response.json(res, if (res.optBoolean("ok")) 200 else 400)
        }
        r.method == "POST" && seg == listOf("opencode", "check") -> Response.json(OpenCode.status(ctx, paths, cfg))
        r.method == "POST" && seg == listOf("opencode", "default") -> {
            val res = OpenCode.setDefaultModel(ctx, paths, cfg, r.json().optString("model"))
            Response.json(res, if (res.optBoolean("ok")) 200 else 400)
        }
        r.method == "POST" && seg == listOf("opencode", "settings") -> {
            val res = OpenCode.updateModels(ctx, paths, cfg, r.json())
            Response.json(res, if (res.optBoolean("ok")) 200 else 400)
        }
        // OCUI-1: ChatGPT-like OpenCode chat surface over the running module server.
        r.method == "GET" && seg == listOf("opencode", "chat-models") -> Response.json(OpenCode.chatModelsInfo(ctx, paths, cfg))
        r.method == "GET" && seg == listOf("opencode", "sessions") -> {
            val res = OpenCode.listSessions(ctx, paths, cfg)
            Response.json(res, if (res.optBoolean("ok")) 200 else 409)
        }
        r.method == "POST" && seg == listOf("opencode", "sessions") -> {
            val res = OpenCode.createSession(ctx, paths, cfg, r.json().optString("title"))
            Response.json(res, if (res.optBoolean("ok")) 200 else if (res.optString("error") == "opencode-not-ready") 409 else 400)
        }
        r.method == "GET" && seg.size == 4 && seg[0] == "opencode" && seg[1] == "sessions" && seg[3] == "messages" -> {
            val res = OpenCode.sessionMessages(ctx, paths, cfg, seg[2])
            Response.json(res, if (res.optBoolean("ok")) 200 else if (res.optString("error") == "opencode-not-ready") 409 else 400)
        }
        r.method == "POST" && seg.size == 4 && seg[0] == "opencode" && seg[1] == "sessions" && seg[3] == "messages" -> {
            val b = r.json()
            val res = OpenCode.sendChatMessage(ctx, paths, cfg, seg[2], b.optString("model"), b.optString("text"))
            Response.json(res, if (res.optBoolean("ok")) 200 else if (res.optString("error") == "opencode-not-ready") 409 else 400)
        }
        r.method == "POST" && seg.size == 5 && seg[0] == "opencode" && seg[1] == "sessions" && seg[3] == "messages" && seg[4] == "stream" -> {
            val b = r.json()
            val res = OpenCode.sendChatMessage(ctx, paths, cfg, seg[2], b.optString("model"), b.optString("text"))
            if (!res.optBoolean("ok")) {
                Response.json(res, if (res.optString("error") == "opencode-not-ready") 409 else 400)
            } else {
                val content = res.optJSONObject("message")?.optString("content").orEmpty()
                Response(200, ByteArray(0), contentType = "text/event-stream",
                    headers = mapOf("Cache-Control" to "no-cache"), chunked = true, stream = { out ->
                        content.split(Regex("(?<=\\s)")).filter { it.isNotEmpty() }.forEach { word ->
                            out.write(OpenCodeCore.sseFrame(seg[2], "message.delta", mapOf("text" to word)).toByteArray(Charsets.UTF_8)); out.flush()
                        }
                        out.write(OpenCodeCore.sseFrame(seg[2], "message.done",
                            mapOf("content" to content, "model" to res.optString("model"))).toByteArray(Charsets.UTF_8)); out.flush()
                    })
            }
        }
        r.method == "POST" && seg.size == 4 && seg[0] == "opencode" && seg[1] == "sessions" && seg[3] == "abort" -> {
            val res = OpenCode.abortSession(ctx, paths, cfg, seg[2])
            Response.json(res, if (res.optBoolean("ok")) 200 else if (res.optString("error") == "opencode-not-ready") 409 else 400)
        }
        else -> null
    }
}
