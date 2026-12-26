# RAG study — Phone Server (REQ-20261223-170, Phase 1 study only)

Date: 26 December 2026 · Branch: `my-main` · RULE-031 CI-only (no local build/test).
Baseline audited: local `8f9d55b` / remote `my-main` `0ed2fe55da52da07ec1eb2e3ac02c62eb2160123`
(tree `b2ada969…`). **Study only: no product code changes in this phase.**

## 1. What RAG means for Phone Server

A private, on-phone assistant layer that answers questions over *the user's own data already on
this phone*: Phone Server/module documentation (`docs/`, guides, module descriptions), text files
in the developer workspace/projects, uploaded/selected documents, notes/JSON documents, and
optional user-chosen text collections. Answers must cite exact sources (document id + chunk +
path/section) and say "not found in indexed sources" instead of inventing. No phone-wide crawl,
no external upload by default, no secrets in retrieval text or logs.

## 2. Current architecture fit (verified in repo)

| Existing | Verified fact | Use for RAG |
|---|---|---|
| `Mcp.kt` / `McpCore.kt` | JSON-RPC MCP server (`POST /mcp`, `GET /mcp/sse`, `POST /mcp/messages`), `tools/list`/`tools/call`, scoped tokens, write gate, hash-chained audit. | Add tools (`rag_ingest`, `rag_query`, `rag_sources`, `rag_delete`) through the same `Server` tool registry; read/write scopes; audit every call with ids/counts only. |
| `Http.kt` / `Dashboard.kt` | One shared HTTP listener; `/api/*` behind dashboard session/Bearer auth, routed per-domain modules. | Add `DashboardRagRoutes.kt` under `/api/rag/...` reusing auth and JSON conventions. |
| `Jobs` | Single serialized background job executor with live log/progress (`Jobs.begin/line/finish`). | Ingest/index jobs run through `Jobs`; bounded, cancellable later through existing job seams. |
| `AiCore.kt` / `Ai.kt` | Local llama.cpp chat models (e.g. Qwen/Llama/Gemma GGUF) on CPU + cloud providers opt-in; MCP can route to local AI. **No embedding endpoint/model or vector store exists today.** | Answer generation can reuse existing local chat model routing; embeddings are a separate optional opt-in slice, not assumed available. |
| `Databases.kt` | Android `SQLiteDatabase` wrapper for browsing app DBs; no FTS/vector index code exists. | New app-private SQLite DB (`files/rag/index.db`) with FTS table; use Android SQLite APIs directly (no new dependency). |
| `search_project` / project tools | Regex search over project text files, skips `.git/node_modules/build`; workspace roots. | Baseline corpus location and reusable file-walk/skip rules; RAG adds chunking + ranked retrieval + citations. |
| `NotificationRelayCore` / `SensitiveDataCore` | Default-deny privacy rules; `NotificationInboxCore.redact` and `SensitiveDataCore.redactLog` redact secrets/tokens; audit records carry no titles/bodies. | Apply the same redaction before indexing chunks, snippets, logs and MCP responses; never store/log secrets. |

## 3. Feasible approach on Android (lightweight first)

- **Storage/index baseline: SQLite FTS5 (recommended, verify at implementation).** Android's
  SQLite usually includes FTS5; if `CREATE VIRTUAL TABLE ... USING fts5` fails on a build, fall
  back cleanly to FTS4 or normalized token/`LIKE` search with the same API and hidden capability
  flag. No Room/vector library/new dependency; one app-private SQLite file.
- **Schema (proposed):**
  - `rag_docs(id TEXT PK, title, source_type, source_uri, root, mtime, sha256, size, lang, indexed_at, status)`
  - `rag_chunks(id TEXT PK, doc_id, ordinal, heading, text, char_start, char_end, token_count)`
  - `rag_fts` FTS virtual table over `(title, heading, text)` keyed by chunk id (or FTS4 fallback).
  - optional `rag_vectors(chunk_id, model, dim, vector BLOB)` for a later opt-in embedding slice.
- **Ingest pipeline:** allowlisted roots → file-type readers (plain text/markdown/JSON/HTML
  stripped; PDF/DOCX via existing module if user adds one, not assumed) → size/secret/binary
  filters → redaction → deterministic chunking (headings + ~800–1200 chars with ~150 overlap,
  stable ids) → upsert docs/chunks/FTS in one transaction → status/counts in `Jobs` log.
- **Retrieval + rerank skeleton:** query normalization/redaction → FTS5 BM25 top-K (with
  prefix/AND fallback) → optional cheap rerank (title/heading match boosts + exact-term coverage
  + recency/source weight) → return top-N chunks with stable source citations; answer generation
  uses existing AI routing (local model preferred; cloud only if user configured it), otherwise
  extractive snippets only. Never treat a low/empty score as evidence.
- **Optional semantic embeddings (later, opt-in):** no vector DB dependency; for small corpora
  compute normalized vectors and store as BLOB in SQLite; cosine scan is acceptable up to tens of
  thousands of chunks. Candidate embeddings: a small local embedding GGUF via llama.cpp if an
  embedding path is added, or an existing user-configured Ollama/OpenAI-compatible provider
  `/v1/embeddings` — **not verified present today**, so implement as an opt-in capability probe
  with `status: unavailable/degraded` honesty, never a silent cloud call.
- **Resource limits:** background/throttled ingest (text-only by default, per-doc cap e.g. 2 MB
  / per-index cap user-visible), bounded top-K, no wake-lock changes; phone CPU/RAM measurement
  on device NOT VERIFIED until tested. FTS-only baseline avoids model RAM entirely.

## 4. API surface (reusing existing patterns)

REST (session/Bearer auth, JSON like other `Dashboard*Routes`):
- `POST /api/rag/ingest` `{roots?: [...], paths?: [...], mode:"upsert"|"reindex", confirm:true}`
  → starts `Jobs` job; returns `{ok, job}`; refuses unapproved roots/paths and secrets; response
  exposes counts/status only.
- `GET /api/rag/status` → `{ready, fts: "fts5"|"fts4"|"like", docs, chunks, lastIndexedAt,
  embedding: {configured, available, model}}` (capability honesty).
- `POST /api/rag/query` `{query, topK?: 5, filters?: {sourceType?, root?}}` →
  `{answer?: string, answerMode: "model"|"extractive"|"none", results: [{chunkId, docId, title,
  source, path, heading, snippet, score}]}`; results carry citations; missing evidence returns
  explicit `insufficientEvidence: true`.
- `GET /api/rag/sources` → indexed docs (title/source/path/chunks/status), paginated.
- `DELETE /api/rag/doc/<id>` and `POST /api/rag/clear` `{confirm:true}` → remove doc/chunks;
  index deletion explicit.

MCP tools (through `McpCore` tool catalog with schemas/scopes):
- `rag_status` (read), `rag_query` (read) returning citations + honest insufficient-evidence,
  `rag_ingest` (write, confirm true, allowlisted roots only) starting a job, `rag_sources`
  (read), `rag_delete` (write, explicit id/confirm). Every call audited (tool, ids/counts/score,
  never document body or secrets).

Dashboard UI (later slice): AI/RAG card with index status, allowed-root picker, ingest/clear
buttons with confirmation, query box with citations/links to source files.

## 5. Privacy and safety

- **Own-data-only:** index only explicitly selected/allowed local roots (workspace/projects,
  docs, uploaded documents); default deny for arbitrary phone storage and other apps' private
  data. No phone-wide crawl, no remote discovery.
- **No cloud embedding/LLM without explicit opt-in:** default retrieval is local FTS; any cloud
  embedding or model call uses the existing explicit provider configuration and must be shown
  in the query/ingest response; local-only mode must work with zero network.
- **Redaction:** reuse `SensitiveDataCore.redactLog` / `NotificationInboxCore.redact` patterns
  before storing chunks/snippets and before audit/log output; skip files that look like keys,
  tokens, credential stores or binary blobs; no secret values in errors.
- **Logs/audit:** document ids/paths/counts/scores only; no chunk text in audit logs; query
  strings redacted; no telemetry export.
- **User control:** view indexed sources, delete doc or clear index; `confirm:true` required for
  clear/reindex and write MCP tools; no hidden background re-index; bounded resource use.
- **Security gates:** MCP auth/scopes/rate limits/audit unchanged; dashboard auth unchanged;
  same path traversal protection as `FileBrowser`/project tools; no new Android dependency.

## 6. Go / no-go recommendation

**GO — SQLite FTS5/BM25 first, no heavy vector DB; chunking + citations + MCP/REST ingestion/query
skeleton in the next implementation slice; optional local/opt-in embeddings only after a real
embedding path and device measurements exist.**

Rationale: FTS gives immediate on-device search/Q&A grounding with near-zero RAM and no new
dependency; existing MCP/HTTP/Jobs/redaction/audit pieces cover transport, access and privacy.
Embedding models/vector store are not present today and would add CPU/RAM/battery cost; keep
them an explicit opt-in extension with honest capability reporting.

## 7. Next implementation slice (RAG-1)

Pure `RagCore.kt` (chunking with deterministic ids/headings, query normalization/redaction,
FTS query builder with escaping, citation/result formatting, caps/limits) + JVM tests; SQLite
index store (FTS5 with FTS4/LIKE fallback) app-private; `GET/POST /api/rag/*` routes +
`DashboardRagRoutes.kt`; MCP tools registered in `McpCore`/`Mcp`; mock parity and Node guards;
no cloud calls and no embeddings in RAG-1. Device/Chromium checks remain NOT VERIFIED until
a real device run; Phase 1 itself changed no product code.

## 8. RAG-1 implementation status (26 December 2026)

Landed in 1.1.0: `RagCore.kt` (deterministic chunking/ids, secret-redacting query normalization,
safe FTS5/LIKE builders, citations and bounded top-K) with JVM tests; `RagStore.kt` app-private
SQLite index (`rag_docs`/`rag_chunks`, FTS5 BM25 with FTS4 and LIKE fallbacks, explicit text-only
ingest redacted before storage, per-document delete and confirmed clear, honest capability
status); `DashboardRagRoutes.kt` (`/api/rag/status|sources|ingest|query|delete|clear`, confirm
gates, audit events without chunk text); MCP tools `rag_status`, `rag_sources`, `rag_query`,
`rag_ingest`, `rag_delete`; mock parity and `tests/rag-routes.test.cjs` source/mock guards.

Deliberate RAG-1 scope: explicit text-document ingest only (`path` is a metadata label; no
filesystem crawl, root picker or background re-index yet), extractive snippets only (no LLM or
answer generation), and `embedding` reports `configured:false, available:false`. Deferred to
later slices: RAG-2 dashboard AI/RAG card, RAG-3 opt-in embeddings with capability probe and
device measurements, filesystem ingestion with allowlisted roots. Device and Chromium checks
remain NOT VERIFIED; the core/store/routes make no cloud or network calls.

RAG-2 dashboard card (26 December 2026): AI → Local RAG tab with index status/capability,
confirmed text ingest, extractive query with escaped citations and honest insufficient-evidence
state, indexed-source list and confirmed delete/clear actions, localized in EN/AR/PT-BR and
guarded by `tests/rag-ui.test.cjs`. RAG-3 embeddings remain open and device/Chromium visual
checks remain NOT VERIFIED.
