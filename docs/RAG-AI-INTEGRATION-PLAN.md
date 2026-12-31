# RAG + Phone Server AI Integration — Complete Development Plan

**Status:** DRAFT — ready for review and execution
**Target:** 1.2.x (after AI Resource Governor approval)
**Author:** GAPGS Chief Orchestrator

---

## 1. Executive Summary

This plan covers the full integration of the existing Local RAG (RAG-1/RAG-2, already shipped in 1.1.0) with Phone Server AI (llama.cpp runtime, cloud providers, routing chains) to enable **Retrieval-Augmented Generation** on-device and via cloud — with citations, privacy controls, and MCP tool access.

**Current State:**
- ✅ RAG-0: Study complete (`docs/RAG-STUDY.md`)
- ✅ RAG-1: Pure `RagCore` + `RagStore` (SQLite FTS5/BM25 → FTS4 → LIKE fallback) + `/api/rag/*` routes + MCP tools
- ✅ RAG-2: Dashboard AI/RAG card with confirmed ingest, query with citations, per-doc delete/clear
- ⏳ RAG-3: Optional opt-in local embeddings path (NOT VERIFIED — needs device evidence)
- ✅ Phone Server AI: llama.cpp runtime, model catalog, provider health, routing chains, OpenCode integration
- ⏳ AI Resource Governor: SPEC drafted, awaiting approval

**Integration Goal:** RAG as a first-class tool in the AI routing chain — local retrieval feeds cloud/local LLM, with privacy redaction and audit trail.

---

## 2. Architecture Overview

```
┌─────────────────────────────────────────────────────────────────────────────┐
│                        USER QUERY (Dashboard / MCP / API)                   │
└─────────────────────────────────────────────────────────────────────────────┘
                                      │
                                      ▼
┌─────────────────────────────────────────────────────────────────────────────┐
│                        AI ROUTING CHAIN (AiConfig.chain)                    │
│  default: ["local/qwen2.5-3b", "nvidia/nemotron-3.5-super-vl-120b-a12b"]   │
└─────────────────────────────────────────────────────────────────────────────┘
                                      │
                    ┌─────────────────┴─────────────────┐
                    ▼                                   ▼
┌─────────────────────────────────────┐   ┌─────────────────────────────────────┐
│     LOCAL RAG RETRIEVAL             │   │     CLOUD / LOCAL LLM               │
│  /api/rag/query → citations         │──▶│  /api/ai/chat (proxyChat)           │
│  (FTS5/BM25, no embeddings)         │   │  Receives context + citations       │
└─────────────────────────────────────┘   └─────────────────────────────────────┘
                    │                                   │
                    ▼                                   ▼
┌─────────────────────────────────────────────────────────────────────────────┐
│                    ANSWER WITH INLINE CITATIONS                             │
│  [source: docTitle §heading, score: 0.87] "relevant snippet..."             │
└─────────────────────────────────────────────────────────────────────────────┘
```

---

## 3. Integration Points

| Layer | Current | Required Changes |
|-------|---------|------------------|
| **Core** | `RagCore` (chunking, query, citations) | Add `RagRetriever` interface for AI chain |
| **Store** | `RagStore` (SQLite FTS5) | Add `searchForContext(query, topK)` returning `RagContext` |
| **AI Config** | `AiConfig.chain` (routing) | Add `"rag"` task type to `AiUsageCore.TASKS` |
| **AI Proxy** | `Ai.proxyChat()` | Pre-retrieve RAG context when task=`rag` |
| **Dashboard** | Separate AI tab + RAG tab | Unified "AI + RAG" chat with retrieval toggle |
| **MCP** | `rag_*` tools separate | Add `rag_query` as callable from AI agent |
| **Telemetry** | Separate | Unified usage + retrieval metrics |

---

## 4. Detailed Work Breakdown

### Wave 1: Core Retrieval Interface (Pure Kotlin, JVM Tests)

**Files:** `RagRetriever.kt`, `RagRetrieverTest.kt`

```kotlin
// RagRetriever.kt — new pure core
data class RagContext(
    val query: String,
    val citations: List<Citation>,  // from RagCore
    val snippetChars: Int = 800,    // max chars per citation for context window
)

data class Citation(
    val docId: String,
    val docTitle: String,
    val docPath: String,
    val heading: String?,
    val snippet: String,
    val score: Double,
)

interface RagRetriever {
    /** Retrieves context for a query; empty list = no local evidence. */
    fun retrieve(query: String, topK: Int = 5): List<Citation>
    
    /** Builds a context block for LLM prompt injection. */
    fun buildContextBlock(citations: List<Citation>, maxChars: Int = 3000): String
}

object RagRetrieverImpl : RagRetriever {
    private val store = RagStore.getInstance()
    
    override fun retrieve(query: String, topK: Int): List<Citation> {
        val results = store.query(query, topK)
        return results.map { Citation(
            docId = it.id,
            docTitle = it.title,
            docPath = it.path,
            heading = it.heading,
            snippet = it.snippet.take(800),
            score = it.score
        ) }
    }
    
    override fun buildContextBlock(citations: List<Citation>, maxChars: Int): String {
        if (citations.isEmpty()) return ""
        val sb = StringBuilder("=== LOCAL KNOWLEDGE BASE ===\n")
        var used = 0
        for (c in citations) {
            val block = "[${c.docTitle}${c.heading?.let { " §$it" } ?: ""}] ${c.snippet}\n"
            if (used + block.length > maxChars) break
            sb.append(block)
            used += block.length
        }
        sb.append("=== END LOCAL KNOWLEDGE ===")
        return sb.toString()
    }
}
```

**Tests:** `RagRetrieverTest.kt` — empty index, single/multi doc, heading preservation, char budget, score ordering.

---

### Wave 2: AI Chain Integration — "rag" Task Type

**Files:** `AiUsageCore.kt` (modify), `AiUsageCoreTest.kt` (extend), `Ai.kt` (modify)

```kotlin
// In AiUsageCore.kt — add to TASKS
const val TASK_RAG = "rag"
val TASKS = listOf("default", "chat", "coding", "brief", "speak", TASK_RAG)

// In Ai.kt — modify proxyChat to pre-retrieve when task == "rag"
fun proxyChat(body: JSONObject, task: String = "chat"): Response {
    val requested = body.optString("model")
    val candidates = AiUsageCore.chainOrder(requested, cfg.chainFor(task), cfg.fallback)
    
    // NEW: Pre-retrieve RAG context for "rag" task
    var ragContext = ""
    if (task == TASK_RAG && RagStore.isAvailable()) {
        val retriever = RagRetrieverImpl()
        val citations = retriever.retrieve(body.optString("query", ""), 5)
        if (citations.isNotEmpty()) {
            ragContext = retriever.buildContextBlock(citations)
            // Inject as system message at the start
            val messages = body.optJSONArray("messages") ?: JSONArray()
            val systemMsg = JSONObject().put("role", "system")
                .put("content", "Use the following local knowledge to answer. Cite sources inline.\n$ragContext")
            val newMessages = JSONArray().put(systemMsg)
            for (i in 0 until messages.length()) newMessages.put(messages.get(i))
            body.put("messages", newMessages)
        }
    }
    // ... rest of proxyChat unchanged
}
```

**Chain Configuration (Dashboard):** User sets chain for `rag` task:
```
rag: ["local/qwen2.5-3b", "nvidia/nemotron-3.5-super-vl-120b-a12b"]
```

---

### Wave 3: Dashboard Unified AI+RAG Chat

**Files:** `dashboard.html` (modify AI tab), `dashboard-i18n.js` (add keys), `dashboard-mock/server.cjs` (extend)

**UI Changes:**
- Single "AI Chat" tab replacing separate AI + RAG tabs
- Toggle: "🔍 Use Local RAG" (on by default when index has docs)
- Streaming replies show citations inline as they arrive
- Citation cards expandable with doc title, path, score
- "Sources" sidebar shows all indexed docs with delete/ingest actions

**Mock Parity:**
- `rag_query` tool returns citations
- `rag_ingest` tool with confirm gate
- Streaming SSE includes `X-PhoneServer-Rag-Citations` header

---

### Wave 4: MCP Tool Integration

**Files:** `McpCore.kt` (modify), `Mcp.kt` (modify), `McpCoreTest.kt` (extend)

```kotlin
// In McpCore.kt — add rag_query as AI-callable tool
Tool("rag_query", "Query local RAG index", 
    "Searches the on-phone RAG index and returns citations/snippets for LLM context injection. No cloud calls.",
    schema(
        "query" to string("Search query", maxLength = 500),
        "topK" to integer("Max results", 1, 20, 5),
        "forContext" to boolean("Return formatted context block for LLM", false)
    )
)

// In Mcp.kt — handle rag_query
"rag_query" -> {
    val q = a.optString("query")
    val k = a.optInt("topK", 5)
    val forContext = a.optBoolean("forContext", false)
    val citations = RagRetrieverImpl().retrieve(q, k)
    if (forContext) {
        val ctx = RagRetrieverImpl().buildContextBlock(citations)
        call("GET", "/api/ai/models") // ensure AI is configured
        Response.json(JSONObject().put("context", ctx).put("citations", JSONArray().apply { citations.forEach { put(it.toJson()) } }))
    } else {
        call("POST", "/api/rag/query", body = a)
    }
}
```

---

### Wave 5: Privacy & Redaction Pipeline

**Files:** `RagRedaction.kt` (new), `RagRedactionTest.kt`

```kotlin
// RagRedaction.kt — pure core
object RagRedaction {
    private val PATTERNS = listOf(
        Regex("(?i)\\b(api[_-]?key|secret|token|password|auth[_-]?token)\\s*[:=]\\s*\\S+"),
        Regex("\\b\\d{4}[- ]?\\d{4}[- ]?\\d{4}[- ]?\\d{4}\\b"),  // credit cards
        Regex("\\b[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}\\b"),  // emails
        Regex("\\b(?:\\+?1[-.]?)?\\(?\\d{3}\\)?[-.]?\\d{3}[-.]?\\d{4}\\b"),  // phones
    )
    
    fun redact(text: String): String {
        var out = text
        for (p in PATTERNS) {
            out = p.replace(out, "[REDACTED]")
        }
        return out
    }
    
    fun redactForIngest(text: String): String = redact(text)
    
    fun redactForContext(text: String): String = redact(text) // same for now
}
```

**Integration Points:**
- `RagStore.ingest()` → `RagRedaction.redactForIngest()` before storage
- `RagRetriever.buildContextBlock()` → `RagRedaction.redactForContext()` before LLM injection
- Dashboard shows "Redacted" badge on citations that were modified

---

### Wave 6: Telemetry & Usage

**Files:** `AiUsageCore.kt` (extend), `Ai.kt` (extend)

```kotlin
// Extend usage recording for RAG-enhanced requests
data class RagUsage(
    val retrievalMs: Long,
    val citationsCount: Int,
    val contextChars: Int,
    val modelLatencyMs: Long,
    val totalLatencyMs: Long,
    val model: String,
    val provider: String,
    val task: String,
)
```

**Dashboard:** Show in AI usage page:
- Retrieval latency (p50/p95)
- Citations per request
- % of requests using RAG
- Context window utilization

---

### Wave 7: i18n (EN/AR/PT-BR)

**Files:** `dashboard-i18n.js` (add keys), `strings.xml` (Android), `values-pt-rBR/strings.xml`

**Keys to Add:**
```
ai.chat.tab = "AI Chat"
ai.chat.ragToggle = "Use Local RAG"
ai.chat.ragOn = "RAG active — {count} docs indexed"
ai.chat.ragOff = "RAG off — no local knowledge"
ai.chat.citations = "Citations"
ai.chat.citationScore = "Score: {score}"
ai.chat.noLocalEvidence = "No local evidence found; answering from model knowledge only."
ai.chat.ragPrivacy = "Local RAG only searches text you explicitly indexed. No cloud, no embeddings in this slice."
```

---

### Wave 8: Tests (Node + JVM)

| Test File | Scope |
|-----------|-------|
| `tests/rag-ai-integration.test.cjs` | End-to-end: ingest → query → chat with citations |
| `tests/rag-retriever.test.cjs` | Retriever interface parity |
| `tests/rag-redaction.test.cjs` | Redaction patterns |
| `RagRetrieverTest.kt` | Pure core logic |
| `RagRedactionTest.kt` | Pure core logic |
| `AiRagIntegrationTest.kt` | Chain + retriever integration |

---

### Wave 9: Device Verification (NOT VERIFIED — Requires Phone)

- [ ] Real model run (qwen2.5-3b) with RAG context injection
- [ ] Citations rendered correctly in dashboard chat
- [ ] MCP `rag_query` called from AI agent returns context
- [ ] Redaction works on sensitive test data
- [ ] Latency: retrieval < 200ms, total < 5s on 6 GB RAM phone
- [ ] Battery: 10 RAG+LLM queries < 2% drain

---

## 5. RAG-3: Optional Embeddings Path (Deferred)

Per roadmap, RAG-3 is opt-in embeddings with device measurements. This plan keeps FTS5/BM25 as the default. Embeddings can be added later as:
- `RagEmbeddings.kt` — optional, downloads sentence-transformer model (ONNX)
- `RagStore` → add `embeddings` BLOB column
- `RagRetriever` → hybrid search (BM25 + vector)
- Dashboard toggle: "Enable semantic search (downloads 50 MB model)"

**NOT IN THIS PLAN** — requires separate approval and device evidence.

---

## 6. Security Considerations

| Risk | Mitigation |
|------|------------|
| RAG index leaks sensitive text | Redaction pipeline at ingest + context injection; user confirm gate |
| MCP `rag_query` exposes docs | Scope `rag.read` required; audit log entry per call |
| Context injection exceeds token budget | `buildContextBlock` enforces `maxChars` (default 3000) |
| Cloud provider sees local citations | Only snippets sent; full doc never leaves phone |
| Index corruption | SQLite WAL mode; `RagStore` validates on open |

---

## 7. Rollout Sequence

| Wave | Deliverable | Dependencies | Est. Effort |
|------|-------------|--------------|-------------|
| 1 | `RagRetriever` core + tests | RAG-1/2 complete | 1 session |
| 2 | "rag" task in AI chain | Wave 1 | 1 session |
| 3 | Unified Dashboard AI+RAG chat | Wave 2 | 2 sessions |
| 4 | MCP `rag_query` tool | Wave 1 | 1 session |
| 5 | Redaction pipeline | Wave 1 | 1 session |
| 6 | Telemetry extensions | Wave 2 | 1 session |
| 7 | i18n keys (EN/AR/PT-BR) | Wave 3 | 1 session |
| 8 | Full test suite | Waves 1-6 | 1 session |
| 9 | Device verification | All waves | Requires phone |

**Total:** ~9 sessions (can parallelize Waves 1, 5, 7)

---

## 8. Acceptance Criteria (Definition of Done)

| # | Criterion | Verification |
|---|-----------|--------------|
| 1 | User enables "Use Local RAG" in AI chat, asks question, gets answer with inline citations | Visual + `tests/rag-ai-integration.test.cjs` |
| 2 | RAG index empty → chat falls back to model knowledge with "No local evidence" notice | Test + visual |
| 3 | MCP agent calls `rag_query` with `forContext=true` → receives formatted context block | `McpCoreTest` + mock |
| 4 | Ingested text with API key → key redacted in stored index AND in LLM context | `RagRedactionTest` + visual |
| 5 | Chain for `rag` task uses local model first, falls back to cloud | `AiUsageCoreTest` + device |
| 6 | Telemetry shows retrieval latency, citation count, context chars | Dashboard usage page |
| 7 | All user-facing strings in EN/AR/PT-BR; Android lint passes | `tests/i18n.test.cjs` + `./gradlew lint` |
| 8 | Settings persist across restarts (chain, RAG toggle) | Device check: reboot, verify |

---

## 9. Open Questions (Resolve Before Wave 1)

1. **Context window budget:** 3000 chars default — tune per model (Qwen 3B = 4k context, Gemma 4B = 8k)?
2. **Citation format in stream:** Inline `[docTitle §heading]` vs separate `citations` array in SSE?
3. **Redaction aggressiveness:** Current patterns may over-redact (e.g., "my token is..." in casual text) — allow user to review?
4. **RAG + Voice AI Studio:** Future integration — keep retriever interface generic?
5. **Cluster RAG:** Multi-phone index sync — out of scope for 1.2.x, track in HA mission.

---

## 10. Related Specs & Docs

- `docs/RAG-STUDY.md` — Phase 0 audit
- `spec/SPEC-ai-resource-governor.md` — Governor (parallel work)
- `docs/VOICE-AI-STUDIO-PLAN.md` — Future voice integration
- `docs/MISSIONS.md` — Mission 003 (AI + Automation)
- `docs/EXECUTION-MASTER-LEDGER.md` — Current checkpoint

---

## 11. Approval

**Human review required.** This plan is DRAFT until approved.

- [ ] **Approve** — proceed to Wave 1 execution
- [ ] **Modify** — adjust scope/sequence (specify in reply)
- [ ] **Defer** — move to 1.3+
- [ ] **Split** — do RAG retrieval only (Waves 1-2, 4-5), defer UI unification

---

*Generated by GAPGS Chief Orchestrator. Next: Execute Wave 1 upon approval.*