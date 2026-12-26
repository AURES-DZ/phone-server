package dev.phoneserver

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * REQ-20261223-170 RAG-1 app-private index: SQLite FTS5 when available, FTS4 fallback, else
 * LIKE fallback. Offline only: no cloud/embeddings. Redaction/chunking/query builders are in
 * RagCore. Each operation opens/closes the app-private database (same pattern as TelemetryStore);
 * chunk text is never logged.
 */
class RagStore private constructor(ctx: Context) {
    private val dbFile = File(Paths(ctx).root, "rag/index.db")

    private fun ensure(db: SQLiteDatabase): String {
        db.execSQL("CREATE TABLE IF NOT EXISTS rag_docs(id TEXT PRIMARY KEY, title TEXT, path TEXT, indexed_at INTEGER)")
        db.execSQL("CREATE TABLE IF NOT EXISTS rag_chunks(id TEXT PRIMARY KEY, doc_id TEXT, ordinal INTEGER, title TEXT, heading TEXT, text TEXT)")
        return try {
            db.execSQL("CREATE VIRTUAL TABLE IF NOT EXISTS rag_fts5 USING fts5(chunk_id UNINDEXED, doc_id UNINDEXED, title, heading, text)")
            "fts5"
        } catch (_: Exception) {
            try {
                db.execSQL("CREATE VIRTUAL TABLE IF NOT EXISTS rag_fts4 USING fts4(chunk_id, doc_id, title, heading, text)")
                "fts4"
            } catch (_: Exception) { "like" }
        }
    }

    private fun <T> withDb(fallback: T, block: (SQLiteDatabase, String) -> T): T = try {
        dbFile.parentFile?.mkdirs()
        val db = SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        try { block(db, ensure(db)) } finally { db.close() }
    } catch (_: Exception) { fallback }

    private fun ftsTable(capability: String) = if (capability == "fts5") "rag_fts5" else "rag_fts4"

    fun ingest(title: String, path: String, text: String, maxChars: Int = RagCore.DEFAULT_MAX_CHARS): JSONObject {
        val cleanTitle = title.trim().take(200).ifEmpty { "Untitled" }
        val safeText = RagCore.redactSecrets(text.replace("\r\n", "\n").replace('\r', '\n'))
        val chunks = RagCore.chunk(cleanTitle, safeText, maxChars)
        if (chunks.isEmpty()) return JSONObject().put("ok", false).put("error", "empty-document")
        val docId = chunks.first().docId
        val fallback = JSONObject().put("ok", false).put("error", "index-unavailable")
        return withDb(fallback) { db, capability ->
            db.beginTransaction()
            try {
                if (capability != "like") db.delete(ftsTable(capability), "doc_id = ?", arrayOf(docId))
                db.delete("rag_chunks", "doc_id = ?", arrayOf(docId))
                db.delete("rag_docs", "id = ?", arrayOf(docId))
                db.execSQL("INSERT INTO rag_docs(id,title,path,indexed_at) VALUES(?,?,?,?)",
                    arrayOf<Any>(docId, cleanTitle, path.trim().take(1024), System.currentTimeMillis()))
                for (ch in chunks) {
                    db.execSQL("INSERT INTO rag_chunks(id,doc_id,ordinal,title,heading,text) VALUES(?,?,?,?,?,?)",
                        arrayOf<Any>(ch.id, ch.docId, ch.ordinal, cleanTitle, ch.heading, ch.text))
                    if (capability != "like") db.execSQL(
                        "INSERT INTO ${ftsTable(capability)}(chunk_id,doc_id,title,heading,text) VALUES(?,?,?,?,?)",
                        arrayOf<Any>(ch.id, ch.docId, cleanTitle, ch.heading, ch.text))
                }
                db.setTransactionSuccessful()
            } finally { db.endTransaction() }
            JSONObject().put("ok", true).put("docId", docId).put("title", cleanTitle).put("chunks", chunks.size)
        }
    }

    fun query(raw: String, topK: Int = 5): JSONArray {
        val k = topK.coerceIn(1, 20)
        return withDb(JSONArray()) { db, capability ->
            val out = JSONArray()
            val fts = RagCore.ftsQuery(raw)
            if (fts != null && capability == "fts5") {
                try {
                    val sql = "SELECT c.id,c.doc_id,d.title,d.path,c.heading,c.text,bm25(rag_fts5) AS rank " +
                        "FROM rag_fts5 JOIN rag_chunks c ON c.id=rag_fts5.chunk_id JOIN rag_docs d ON d.id=c.doc_id " +
                        "WHERE rag_fts5 MATCH ? ORDER BY rank LIMIT $k"
                    db.rawQuery(sql, arrayOf(fts)).use { cur ->
                        while (cur.moveToNext()) out.put(hit(cur.getString(0), cur.getString(1), cur.getString(2), cur.getString(3),
                            cur.getString(4), cur.getString(5), (-cur.getDouble(6)).coerceAtLeast(0.01)))
                    }
                } catch (_: Exception) { }
            } else if (fts != null && capability == "fts4") {
                try {
                    val sql = "SELECT c.id,c.doc_id,d.title,d.path,c.heading,c.text " +
                        "FROM rag_fts4 JOIN rag_chunks c ON c.id=rag_fts4.chunk_id JOIN rag_docs d ON d.id=c.doc_id " +
                        "WHERE rag_fts4 MATCH ? LIMIT $k"
                    db.rawQuery(sql, arrayOf(fts)).use { cur ->
                        while (cur.moveToNext()) out.put(hit(cur.getString(0), cur.getString(1), cur.getString(2),
                            cur.getString(3), cur.getString(4), cur.getString(5), 1.0))
                    }
                } catch (_: Exception) { }
            }
            if (out.length() == 0) {
                val like = RagCore.likePattern(raw)
                if (like != null) {
                    try {
                        db.rawQuery("SELECT c.id,c.doc_id,d.title,d.path,c.heading,c.text FROM rag_chunks c " +
                            "JOIN rag_docs d ON d.id=c.doc_id WHERE c.text LIKE ? ESCAPE '\\' OR c.title LIKE ? ESCAPE '\\' LIMIT $k",
                            arrayOf(like, like)).use { cur ->
                            while (cur.moveToNext()) out.put(hit(cur.getString(0), cur.getString(1), cur.getString(2),
                                cur.getString(3), cur.getString(4), cur.getString(5), 1.0))
                        }
                    } catch (_: Exception) { }
                }
            }
            out
        }
    }

    private fun hit(id: String, docId: String, title: String, path: String, heading: String, text: String, score: Double) =
        JSONObject().put("chunkId", id).put("docId", docId).put("title", title).put("path", path)
            .put("heading", heading).put("snippet", text.take(280)).put("score", score)

    fun sources(): JSONArray = withDb(JSONArray()) { db, _ ->
        JSONArray().apply {
            db.rawQuery("SELECT d.id,d.title,d.path,d.indexed_at,(SELECT COUNT(*) FROM rag_chunks c WHERE c.doc_id=d.id) " +
                "FROM rag_docs d ORDER BY d.indexed_at DESC LIMIT 500", null).use { cur ->
                while (cur.moveToNext()) put(JSONObject().put("docId", cur.getString(0)).put("title", cur.getString(1))
                    .put("path", cur.getString(2)).put("indexedAt", cur.getLong(3)).put("chunks", cur.getInt(4)))
            }
        }
    }

    fun status(): JSONObject = withDb(
        JSONObject().put("ready", false).put("fts", "unavailable").put("docs", 0L).put("chunks", 0L)
            .put("embedding", JSONObject().put("configured", false).put("available", false))
    ) { db, capability ->
        fun count(table: String) = try {
            db.rawQuery("SELECT COUNT(*) FROM $table", null).use { c -> if (c.moveToFirst()) c.getLong(0) else 0L }
        } catch (_: Exception) { 0L }
        JSONObject().put("ready", true).put("fts", capability)
            .put("docs", count("rag_docs")).put("chunks", count("rag_chunks"))
            .put("embedding", JSONObject().put("configured", false).put("available", false))
    }

    fun deleteDoc(docId: String): Boolean {
        if (docId.isBlank()) return false
        return withDb(false) { db, capability ->
            val exists = db.rawQuery("SELECT 1 FROM rag_docs WHERE id=?", arrayOf(docId)).use { it.moveToFirst() }
            if (!exists) return@withDb false
            db.beginTransaction()
            try {
                if (capability != "like") db.delete(ftsTable(capability), "doc_id = ?", arrayOf(docId))
                db.delete("rag_chunks", "doc_id = ?", arrayOf(docId))
                db.delete("rag_docs", "id = ?", arrayOf(docId))
                db.setTransactionSuccessful()
            } finally { db.endTransaction() }
            true
        }
    }

    fun clear(): JSONObject = withDb(JSONObject().put("ok", false).put("error", "index-unavailable")) { db, capability ->
        val docs = try {
            db.rawQuery("SELECT COUNT(*) FROM rag_docs", null).use { c -> if (c.moveToFirst()) c.getLong(0) else 0L }
        } catch (_: Exception) { 0L }
        db.beginTransaction()
        try {
            if (capability != "like") db.delete(ftsTable(capability), null, null)
            db.delete("rag_chunks", null, null); db.delete("rag_docs", null, null)
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        JSONObject().put("ok", true).put("clearedDocs", docs)
    }

    companion object {
        @Volatile private var instance: RagStore? = null
        fun get(ctx: Context): RagStore = instance ?: synchronized(this) { instance ?: RagStore(ctx.applicationContext).also { instance = it } }
    }
}
