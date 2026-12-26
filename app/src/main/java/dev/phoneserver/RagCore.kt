package dev.phoneserver

import java.security.MessageDigest

/**
 * REQ-20261223-170 RAG-1 pure core: deterministic chunking, secret-redacting query
 * normalization, safe FTS/LIKE query builders and citation labels. No Android imports, no
 * network/cloud, no vector or model calls; the SQLite store and routes live outside this core.
 */
object RagCore {
    const val DEFAULT_MAX_CHARS = 1000
    const val DEFAULT_OVERLAP = 150
    const val MAX_QUERY_CHARS = 500
    const val MAX_TERMS = 12

    data class Chunk(
        val id: String,
        val docId: String,
        val ordinal: Int,
        val heading: String,
        val text: String,
        val start: Int,
        val end: Int,
    )

    data class Citation(
        val chunkId: String,
        val docId: String,
        val title: String,
        val path: String,
        val heading: String,
        val snippet: String,
        val score: Double,
    )

    fun sha256(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    fun docId(title: String, text: String): String = sha256(title.trim() + "\n" + text).take(24)

    /** Masks token/password/key shapes before a query is logged, stored, or sent to a model. */
    fun redactSecrets(raw: String): String = raw
        .replace(Regex("(?i)bearer\\s+[A-Za-z0-9._~+/-]+=*"), "Bearer [redacted]")
        .replace(Regex("(?i)\\b(password|passwd|secret|token|api[_-]?key|authorization)\\b\\s*[=:]\\s*\\S+")) { m ->
            (m.groupValues.getOrNull(1) ?: "") + "=[redacted]"
        }
        .replace(Regex("\\b[A-Za-z0-9_-]{32,}\\b"), "[redacted]")

    fun normalizeQuery(raw: String?): String = redactSecrets(raw.orEmpty())
        .replace(Regex("\\s+"), " ").trim().take(MAX_QUERY_CHARS)

    fun terms(raw: String?): List<String> = Regex("[A-Za-z0-9_\\-]+").findAll(normalizeQuery(raw))
        .map { it.value.lowercase() }.filter { it.length >= 2 }.distinct().take(MAX_TERMS).toList()

    /** FTS5 query with quoted terms; null when nothing usable remains (never a match-all query). */
    fun ftsQuery(raw: String?): String? {
        val list = terms(raw)
        if (list.isEmpty()) return null
        return list.joinToString(" OR ") { "\"" + it.replace("\"", "\"\"") + "\"" }
    }

    /** LIKE fallback over chunk text/title, with escaped wildcards; null for empty queries. */
    fun likePattern(raw: String?): String? = terms(raw).firstOrNull()?.let { "%" + escapeLike(it) + "%" }

    fun escapeLike(term: String): String = term.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")

    fun documentId(title: String, text: String): String = docId(title, text)

    /**
     * Deterministic chunking: splits on non-empty paragraph/line boundaries, packs up to
     * [maxChars] and carries [overlap] characters of context into the next chunk. Stable ids
     * depend only on title+text and ordinal.
     */
    fun chunk(title: String, text: String, maxChars: Int = DEFAULT_MAX_CHARS, overlap: Int = DEFAULT_OVERLAP): List<Chunk> {
        val clean = text.replace("\r\n", "\n").replace('\r', '\n')
        if (clean.isBlank()) return emptyList()
        val id = docId(title, clean)
        val step = maxChars.coerceAtLeast(120)
        val ov = overlap.coerceIn(0, step / 2)
        val out = ArrayList<Chunk>()
        var start = 0
        var ordinal = 0
        while (start < clean.length) {
            var end = (start + step).coerceAtMost(clean.length)
            if (end < clean.length) {
                val cut = clean.lastIndexOf('\n', end - 1)
                if (cut > start + step / 2) end = cut + 1
            }
            val piece = clean.substring(start, end).trim()
            if (piece.isNotEmpty()) {
                val heading = piece.lineSequence().firstOrNull()?.trim()?.take(80).orEmpty()
                out += Chunk("$id-$ordinal", id, ordinal, heading, piece, start, end)
                ordinal++
            }
            if (end >= clean.length) break
            start = (end - ov).coerceAtLeast(start + 1)
        }
        return out
    }

    fun citation(title: String, path: String, chunk: Chunk, score: Double, snippetChars: Int = 240): Citation =
        Citation(chunk.id, chunk.docId, title, path, chunk.heading, chunk.text.take(snippetChars.coerceAtLeast(32)), score)

    /** Bounded top-K ordering: higher score first, stable by chunk id. */
    fun topK(citations: List<Citation>, k: Int = 5): List<Citation> =
        citations.sortedWith(compareByDescending<Citation> { it.score }.thenBy { it.chunkId })
            .take(k.coerceIn(1, 20))
}
