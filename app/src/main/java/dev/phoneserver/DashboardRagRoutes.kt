package dev.phoneserver

import org.json.JSONObject

/**
 * REQ-20261223-170 RAG-1: local-only ingest/query/sources/status/delete routes. No cloud calls,
 * no embeddings, no LLM in this slice; retrieval is FTS5/FTS4/LIKE with citations.
 */
internal fun Dashboard.dashboardRagRoutes(r: Request, seg: List<String>, peer: Peer?, phoneControl: PhoneControl): Response? {
    if (seg.firstOrNull() != "rag") return null
    val store = RagStore.get(ctx)
    return when {
        r.method == "GET" && seg == listOf("rag", "status") -> Response.json(store.status())
        r.method == "GET" && seg == listOf("rag", "sources") -> Response.json(JSONObject().put("sources", store.sources()))
        r.method == "POST" && seg == listOf("rag", "ingest") -> {
            val body = runCatching { r.json() }.getOrNull() ?: return Response.error(400, "Expected a JSON object")
            if (!body.optBoolean("confirm", false)) return Response.error(400, "confirm-required")
            val text = body.optString("text", "")
            if (text.isBlank()) return Response.error(400, "empty-document")
            if (text.length > 2_000_000) return Response.error(413, "Document is too large (2 MB cap)")
            val res = store.ingest(body.optString("title", "Untitled"), body.optString("path", ""), text)
            if (!res.optBoolean("ok")) return Response.error(503, res.optString("error", "index-unavailable"))
            mcp.auditEvent(r.client, "dashboard", "rag.ingest", JSONObject().put("docId", res.optString("docId")).put("chunks", res.optInt("chunks")))
            Response.json(res)
        }
        r.method == "POST" && seg == listOf("rag", "query") -> {
            val body = runCatching { r.json() }.getOrNull() ?: return Response.error(400, "Expected a JSON object")
            val q = RagCore.normalizeQuery(body.optString("query", ""))
            if (q.isBlank()) return Response.error(400, "query-required")
            val results = store.query(q, body.optInt("topK", 5))
            mcp.auditEvent(r.client, "dashboard", "rag.query", JSONObject().put("topK", body.optInt("topK", 5)).put("hits", results.length()))
            Response.json(JSONObject().put("query", q).put("answerMode", "extractive")
                .put("insufficientEvidence", results.length() == 0).put("results", results))
        }
        r.method == "POST" && seg == listOf("rag", "delete") -> {
            val body = runCatching { r.json() }.getOrNull() ?: return Response.error(400, "Expected a JSON object")
            if (!body.optBoolean("confirm", false)) return Response.error(400, "confirm-required")
            val id = body.optString("docId", "")
            if (!store.deleteDoc(id)) return Response.error(404, "No such document")
            mcp.auditEvent(r.client, "dashboard", "rag.delete", JSONObject().put("docId", id))
            Response.json(JSONObject().put("ok", true).put("docId", id))
        }
        r.method == "POST" && seg == listOf("rag", "clear") -> {
            val body = runCatching { r.json() }.getOrNull() ?: return Response.error(400, "Expected a JSON object")
            if (!body.optBoolean("confirm", false)) return Response.error(400, "confirm-required")
            val res = store.clear()
            if (!res.optBoolean("ok")) return Response.error(503, res.optString("error", "index-unavailable"))
            mcp.auditEvent(r.client, "dashboard", "rag.clear", JSONObject().put("clearedDocs", res.optLong("clearedDocs")))
            Response.json(res)
        }
        else -> null
    }
}
