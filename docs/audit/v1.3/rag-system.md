# RAG System Audit — Phone Server

**Date:** 2026-12-30
**Branch:** my-main (tip: bfd38e2)
**Auditor:** GAPGS Orchestrator

---

## Summary

| Metric | Value |
|--------|-------|
| **RAG Version** | RAG-1 (REQ-20261223-170) |
| **Architecture** | Local-only, no cloud/embeddings/LLM |
| **Search Backend** | SQLite FTS5 → FTS4 → LIKE fallback |
| **Database** | App-private `rag/index.db` |
| **Core Components** | `RagCore.kt` (pure JVM), `RagStore.kt` (Android-coupled), `DashboardRagRoutes.kt` |
| **MCP Tools** | 5 (rag_status, rag_sources, rag_query, rag_ingest, rag_delete) |
| **Dashboard Routes** | 6 (status, sources, ingest, query, delete, clear) |
| **Test Coverage** | 1 test file, 3 test methods (RagCoreTest.kt) |
| **Index Status** | 0 documents (empty) |

---

## 1. Architecture Overview

```
┌─────────────────────────────────────────────────────────────────┐
│                        RAG System                               │
├─────────────────────────────────────────────────────────────────┤
│                                                                 │
│  ┌──────────────┐     ┌──────────────┐     ┌──────────────┐    │
│  │  MCP Tools   │     │ Dashboard    │     │   External   │    │
│  │  (5 tools)   │     │  Routes (6)  │     │   Clients    │    │
│  └──────┬───────┘     └──────┬───────┘     └──────┬───────┘    │
│         │                    │                    │             │
│         └────────────────────┼────────────────────┘             │
│                              ▼                                  │
│                    ┌─────────────────────┐                      │
│                    │   RagStore (Android)│                      │
│                    │  - SQLite FTS5/4    │                      │
│                    │  - LIKE fallback    │                      │
│                    │  - App-private DB   │                      │
│                    └──────────┬──────────┘                      │
│                               │                                 │
│                    ┌──────────▼──────────┐                      │
│                    │    RagCore (Pure)   │                      │
│                    │  - Chunking         │                      │
│                    │  - Redaction        │                      │
│                    │  - Query builders   │                      │
│                    │  - Citations/Top-K  │                      │
│                    └─────────────────────┘                      │
│                                                                 │
└─────────────────────────────────────────────────────────────────┘
```

### 1.1 Design Principles (from code comments)

- **Local-only**: No cloud calls, no embeddings, no LLM in this slice
- **Offline-first**: Works without network
- **Privacy**: Chunk text never logged; secrets redacted before storage
- **Testable core split**: `RagCore` zero Android imports, pure JVM
- **Graceful degradation**: FTS5 → FTS4 → LIKE fallback chain

---

## 2. Component Details

### 2.1 RagCore.kt — Pure Core (108 lines)

| Function | Purpose |
|----------|---------|
| `sha256(value)` | SHA-256 hex digest |
| `docId(title, text)` | Deterministic 24-char document ID from title+text |
| `redactSecrets(raw)` | Masks `Bearer *`, `password=*`, `secret=*`, `token=*`, `api_key=*`, 32+ char tokens |
| `normalizeQuery(raw)` | Redact + whitespace collapse + 500 char cap |
| `terms(raw)` | Extract alphanumeric terms ≥2 chars, lowercase, distinct, max 12 |
| `ftsQuery(raw)` | FTS5 query: `"term1" OR "term2" OR ...` (quoted, escaped); null if empty |
| `likePattern(raw)` | LIKE pattern: `%term%` (escaped); null if empty |
| `escapeLike(term)` | Escape `\`, `%`, `_` for SQLite LIKE |
| `chunk(title, text)` | Deterministic paragraph-aware chunking (default 1000 chars, 150 overlap) |
| `citation(...)` | Build Citation object with snippet (default 240 chars) |
| `topK(citations, k)` | Sort by score desc, stable by chunkId, clamp k to 1..20 |

**Constants:**
- `DEFAULT_MAX_CHARS = 1000`
- `DEFAULT_OVERLAP = 150`
- `MAX_QUERY_CHARS = 500`
- `MAX_TERMS = 12`

**Data Classes:**
- `Chunk(id, docId, ordinal, heading, text, start, end)`
- `Citation(chunkId, docId, title, path, heading, snippet, score)`

### 2.2 RagStore.kt — Android-Coupled Store (~170 lines)

**Database Schema:**
```sql
-- Documents
CREATE TABLE rag_docs (
    id TEXT PRIMARY KEY,      -- docId from RagCore
    title TEXT,
    path TEXT,
    indexed_at INTEGER        -- epoch ms
);

-- Chunks (always created)
CREATE TABLE rag_chunks (
    id TEXT PRIMARY KEY,      -- chunk id (docId-ordinal)
    doc_id TEXT,
    ordinal INTEGER,
    title TEXT,               -- denormalized doc title
    heading TEXT,
    text TEXT                 -- chunk text (redacted)
);

-- FTS5 (preferred)
CREATE VIRTUAL TABLE rag_fts5 USING fts5(
    chunk_id UNINDEXED, doc_id UNINDEXED, title, heading, text
);

-- FTS4 (fallback)
CREATE VIRTUAL TABLE rag_fts4 USING fts4(
    chunk_id, doc_id, title, heading, text
);
```

**Capability Detection:**
1. Try FTS5 → success = "fts5"
2. Try FTS4 → success = "fts4"
3. Else = "like" (no virtual table)

**Operations:**

| Method | Parameters | Returns | Notes |
|--------|------------|---------|-------|
| `ingest(title, path, text, maxChars)` | title≤200, path≤1024, text≤2MB | JSONObject `{ok, docId, title, chunks}` | Redacts text, deletes existing doc, transactional |
| `query(raw, topK=5)` | raw query, topK 1..20 | JSONArray of hits | FTS5→FTS4→LIKE fallback; BM25 ranking for FTS5 |
| `sources()` | — | JSONArray of 500 latest docs | `{docId, title, path, indexedAt, chunks}` |
| `status()` | — | JSONObject | `{ready, fts, docs, chunks, embedding{configured,available}}` |
| `deleteDoc(docId)` | docId | Boolean | Transactional cleanup across tables |
| `clear()` | — | JSONObject `{ok, clearedDocs}` | Nukes entire index |

**Database Location:** `Paths(ctx).root + "/rag/index.db"` (app-private)

**Threading:** Each operation opens/closes DB; no connection pooling

### 2.3 DashboardRagRoutes.kt — HTTP Endpoints (6 routes)

| Route | Method | Auth | Request | Response |
|-------|--------|------|---------|----------|
| `/api/rag/status` | GET | Dashboard | — | `store.status()` |
| `/api/rag/sources` | GET | Dashboard | — | `{sources: [...]}` |
| `/api/rag/ingest` | POST | Dashboard | `{confirm:true, title?, path?, text}` | Ingest result |
| `/api/rag/query` | POST | Dashboard | `{query, topK?}` | `{query, answerMode:"extractive", insufficientEvidence, results}` |
| `/api/rag/delete` | POST | Dashboard | `{confirm:true, docId}` | `{ok, docId}` |
| `/api/rag/clear` | POST | Dashboard | `{confirm:true}` | Clear result |

**Validation:**
- All mutating routes require `confirm: true` (400 if missing)
- Ingest: text ≤ 2MB, title defaults "Untitled"
- Query: normalized via `RagCore.normalizeQuery`, blank = 400
- Delete: docId must exist (404 if not)

**Audit Events:** All routes emit `mcp.auditEvent` with actor "dashboard"

---

## 3. MCP Tools (5 tools)

Defined in `McpCore.kt` lines 291-305, executed in `Mcp.kt` lines 957-961.

| Tool | Scope | HTTP Mapping | Description |
|------|-------|--------------|-------------|
| `rag_status` | read | GET /api/rag/status | Index capability, doc/chunk counts, embedding status |
| `rag_sources` | read | GET /api/rag/sources | Indexed documents with metadata |
| `rag_query` | read | POST /api/rag/query | Search index, returns citations/snippets |
| `rag_ingest` | write + files | POST /api/rag/ingest | Add/replace document (requires confirm) |
| `rag_delete` | write + files | POST /api/rag/delete | Delete document (requires confirm) |

**Missing MCP Tool:** `rag_clear` — exposed via Dashboard API but not MCP

---

## 4. Search & Ranking

### 4.1 FTS5 (Primary)
- **Algorithm**: BM25 (Okapi BM25 via `bm25()` function)
- **Query**: `RagCore.ftsQuery()` → `"term1" OR "term2" ...`
- **Ranking**: `-bm25()` (lower = better) → coerced to ≥0.01

### 4.2 FTS4 (Fallback)
- **Algorithm**: FTS4 built-in ranking (no BM25 access)
- **Query**: Same FTS query format
- **Ranking**: Constant 1.0 (no relevance ordering)

### 4.3 LIKE (Last Resort)
- **Algorithm**: SQLite `LIKE ... ESCAPE '\'`
- **Query**: `RagCore.likePattern()` → `%first_term%`
- **Scope**: Searches both `chunk.text` AND `chunk.title`
- **Ranking**: Constant 1.0

### 4.4 Query Flow

```
raw query
    │
    ▼
normalizeQuery() ──► redactSecrets() ──► trim/collapse/500cap
    │
    ▼
terms() ──► alphanumeric ≥2chars, lowercase, distinct, max12
    │
    ├─► ftsQuery() ──► FTS5? ──► MATCH "t1" OR "t2" ... ──► BM25 rank
    │                 │
    │                 └─► FTS4? ──► MATCH "t1" OR "t2" ... ──► const 1.0
    │
    └─► likePattern() ──► %first_term% ──► LIKE on text/title ──► const 1.0
    │
    ▼
topK(k=5 default, max 20) ──► score desc, chunkId asc
```

---

## 5. Ingest Pipeline

```
ingest(title, path, text, maxChars=1000)
    │
    ▼
title.trim().take(200) or "Untitled"
    │
    ▼
text → redactSecrets() → normalize line endings
    │
    ▼
RagCore.chunk(title, text, maxChars, overlap=150)
    │
    ├─► split on \n\n (paragraphs) or \n (lines)
    ├─► pack up to maxChars (min 120)
    ├─► overlap = min(overlap, step/2) chars from end
    ├─► heading = first line of chunk (≤80 chars)
    └─► stable IDs: docId-ordinal
    │
    ▼
Transaction:
    DELETE from FTS (if capable)
    DELETE from rag_chunks WHERE doc_id=?
    DELETE from rag_docs WHERE id=?
    INSERT rag_docs
    INSERT rag_chunks (all chunks)
    INSERT FTS (all chunks, if capable)
    │
    ▼
Return {ok, docId, title, chunks: N}
```

---

## 6. Current State (Index Empty)

```json
{
  "ready": true,
  "fts": "fts5",        -- or "fts4" / "like"
  "docs": 0,
  "chunks": 0,
  "embedding": {
    "configured": false,
    "available": false
  }
}
```

**Status:** No documents ingested yet. Ready for use.

---

## 7. Test Coverage

### 7.1 RagCoreTest.kt (3 tests, pure JVM)

| Test | Coverage |
|------|----------|
| `chunksAreDeterministicOrderedAndBounded` | Chunking: deterministic IDs, ordering, bounds, headings, empty handling |
| `queryNormalizationRedactsSecretsAndBuildsSafeFts` | Redaction, FTS query building, LIKE pattern, escapeLike, terms extraction |
| `citationsAndTopKAreBoundedStable` | Citation building, topK sorting/bounding/stability |

**Coverage Gaps:**
- No integration tests for `RagStore` (Android-coupled, needs Robolectric or device)
- No tests for FTS5/4 capability detection
- No tests for transactional ingest/delete/clear
- No tests for 2MB ingest limit
- No tests for audit event emission

---

## 8. Issues & Recommendations

### Critical (Must Fix)

| ID | Issue | Recommendation |
|----|-------|----------------|
| RG-01 | **No `rag_clear` MCP tool** | Add to `McpCore.kt` + `Mcp.kt`; Dashboard route exists but not exposed via MCP |

### High (Should Fix)

| ID | Issue | Recommendation |
|----|-------|----------------|
| RG-02 | **No integration tests for RagStore** | Add Robolectric tests or document "NOT VERIFIED" honestly per AGENTS.md |
| RG-03 | **2MB ingest limit hardcoded in Dashboard route** | Move to `RagCore` constant for consistency |
| RG-04 | **No document update path** | `ingest` replaces by docId (title+text hash); no partial update |
| RG-05 | **LIKE fallback searches only first term** | Consider OR across all terms for better recall |

### Medium (Consider)

| ID | Issue | Recommendation |
|----|-------|----------------|
| RG-06 | **No embedding/vector search (by design)** | Document future extension point; `embedding` status always false |
| RG-07 | **Single app-private DB** | Multi-user/cluster scenarios need separate indexes |
| RG-08 | **No pagination for sources/query** | `sources()` limited to 500; `query` limited to topK (max 20) |
| RG-09 | **Heading extraction = first line only** | Could extract Markdown headings (#, ##) for better structure |
| RG-10 | **Overlap chars carried, not tokens** | Semantic overlap (sentence boundary) might be better |

### Low (Nice to Have)

| ID | Issue | Recommendation |
|----|-------|----------------|
| RG-11 | **No MCP resource subscriptions** | Could implement `resources/subscribe` for live index updates |
| RG-12 | **No document metadata/tags** | Could add `tags` field to `rag_docs` for filtering |
| RG-13 | **FTS5 `UNINDEXED` on chunk_id/doc_id** | Correct for performance; worth documenting why |

---

## 9. Compliance with AGENTS.md Standards

| Standard | Status | Evidence |
|----------|--------|----------|
| **Testable core split** | ✅ | `RagCore.kt` zero Android imports; `RagStore.kt` Android-coupled |
| **JVM unit tests** | ✅ | `RagCoreTest.kt` (3 tests) in `app/src/test/java/dev/phoneserver/` |
| **No third-party deps** | ✅ | Only JUnit 4 + org.json + Android SQLite |
| **Privacy/redaction** | ✅ | `RagCore.redactSecrets()` before storage/logging |
| **Graceful degradation** | ✅ | FTS5 → FTS4 → LIKE fallback chain |
| **Deterministic IDs** | ✅ | `docId` from SHA-256(title+text); chunk IDs from docId+ordinal |
| **Offline-only** | ✅ | No network calls in any component |
| **Audit integration** | ✅ | All Dashboard routes emit `mcp.auditEvent` |
| **Input validation** | ✅ | confirm flag, size limits, blank checks |
| **Scope honesty** | ✅ | Dashboard routes = Dashboard auth; MCP tools = scoped (read/write+files) |

---

## 10. Summary

**Overall Grade: B+**

The RAG system is **well-architected for its stated scope (local-only, no embeddings)**:

- ✅ Clean core/store separation (testable)
- ✅ Robust fallback chain (FTS5→FTS4→LIKE)
- ✅ Secret redaction at ingest + query time
- ✅ Deterministic chunking with overlap
- ✅ BM25 ranking on FTS5
- ✅ Audit integration on all mutating operations
- ✅ Confirmation gates on all writes

**Top 3 Priority Actions:**
1. **RG-01**: Add `rag_clear` MCP tool (Dashboard has it, MCP missing)
2. **RG-02**: Add integration tests or document "NOT VERIFIED" for RagStore
3. **RG-03**: Centralize 2MB limit in RagCore constants

**Blocking Issues:** None. RAG-1 is functional and ready for document ingestion.

**Index Status:** Empty (0 docs, 0 chunks) — awaiting first ingestion.

---

## 11. Next Steps (Phase 1 Audit Continuation)

- [x] Task 1.5: MCP Tools Audit — **COMPLETE**
- [x] Task 1.6: CI Workflows Audit — **COMPLETE**
- [x] Task 1.7: RAG System Audit — **COMPLETE** → `audit/rag-system.md`
- [ ] Task 1.8: File Transfer Audit → `audit/file-transfer.md`
- [ ] Task 1.9: Security/Network Audit → `audit/security-network.md`