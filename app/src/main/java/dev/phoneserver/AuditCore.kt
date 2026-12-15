package dev.phoneserver

import org.json.JSONObject
import java.security.MessageDigest

/**
 * Tamper-evident audit log: an append-only, hash-chained log of security-relevant
 * actions (pure logic, unit-tested; persistence lives outside this core).
 *
 * Each [Entry] stores the SHA-256 hex of the canonical string
 * `prevHash|at|actor|action|target|detail`, so editing, reordering, or dropping
 * any entry breaks the chain and [verify] fails. The first entry chains to the
 * fixed [GENESIS] hash. [redact] masks obvious secrets (API tokens, bearer
 * tokens, passwords) before a detail string is ever written to the log.
 */
object AuditCore {
    /** prevHash of the very first entry: 64 zeros, a fixed constant. */
    const val GENESIS = "0000000000000000000000000000000000000000000000000000000000000000"

    /** Masked replacement for redacted secret values. */
    const val REDACTED = "***"

    data class Entry(
        val id: Long,
        val at: Long,
        val actor: String,
        val action: String,
        val target: String,
        val detail: String,
        val prevHash: String,
        val hash: String,
    )

    /**
     * SHA-256 hex of the canonical `prevHash|at|actor|action|target|detail` string.
     */
    fun hashOf(
        prevHash: String, at: Long, actor: String, action: String,
        target: String, detail: String,
    ): String {
        val canonical = listOf(prevHash, at.toString(), actor, action, target, detail)
            .joinToString("|")
        val digest = MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    /**
     * Builds the next entry appended to [entries]: `prevHash` is the last entry's
     * hash (or [GENESIS] when the log is empty), `id` is last id + 1 (or 1), and
     * `hash` recomputes over the canonical fields.
     */
    fun append(
        entries: List<Entry>, at: Long, actor: String, action: String,
        target: String, detail: String,
    ): Entry {
        val last = entries.lastOrNull()
        val prevHash = last?.hash ?: GENESIS
        val id = (last?.id ?: 0L) + 1L
        val hash = hashOf(prevHash, at, actor, action, target, detail)
        return Entry(id, at, actor, action, target, detail, prevHash, hash)
    }

    /**
     * True iff the whole chain is intact: every entry's hash recomputes from its
     * fields, the first entry chains to [GENESIS], and each entry's prevHash
     * equals the previous entry's hash. An empty log verifies.
     */
    fun verify(entries: List<Entry>): Boolean {
        var prevHash = GENESIS
        for (e in entries) {
            if (e.prevHash != prevHash) return false
            val expected = hashOf(e.prevHash, e.at, e.actor, e.action, e.target, e.detail)
            if (e.hash != expected) return false
            prevHash = e.hash
        }
        return true
    }

    /**
     * Masks obvious secrets in [detail] with [REDACTED]: `ps_...` and `hdm_...`
     * tokens, `nvapi-...` keys, `Bearer ...` headers, `password=...` values, and
     * JSON `"secret": "..."` fields. Ordinary text is left untouched.
     */
    fun redact(detail: String): String {
        var out = detail
        out = Regex("(?i)\\b(ps_[A-Za-z0-9_]+)\\b").replace(out, REDACTED)
        out = Regex("(?i)\\b(hdm_[A-Za-z0-9_]+)\\b").replace(out, REDACTED)
        out = Regex("(?i)\\b(nvapi-[A-Za-z0-9_]+)\\b").replace(out, REDACTED)
        out = Regex("(?i)(Bearer\\s+)[A-Za-z0-9._~+/=-]+").replace(out, "${'$'}1$REDACTED")
        out = Regex("(?i)(password=)[^\\s&]+").replace(out, "${'$'}1$REDACTED")
        out = Regex("(?i)(\"secret\"\\s*:\\s*\")[^\"]*(\")").replace(out, "${'$'}1$REDACTED${'$'}2")
        return out
    }

    /** Outcome of [verifyLines]: chain intact, first broken entry id (-1 when intact), and how many pre-chain legacy lines were skipped. */
    data class Verification(val ok: Boolean, val entries: Int, val brokenAt: Long, val entriesChecked: Long, val legacySkipped: Int)

    /**
     * Verifies raw audit-log lines. Lines written before the hash chain existed
     * (plain time/client/via/tool/args/ok JSON, no `hash` field) form a legacy prefix:
     * they are skipped and counted, never reported as tampering — an upgraded install
     * must not show a forever-broken chain over its own history. Once the first chained
     * entry appears, every later line must parse and continue the chain; the first
     * failure (malformed, bad prevHash, or hash mismatch) is [Verification.brokenAt].
     */
    fun verifyLines(lines: List<String>): Verification {
        val entries = mutableListOf<Entry>()
        var prevHash = GENESIS
        var brokenAt = -1L
        var checked = 0L
        var legacySkipped = 0
        var seenChained = false
        for (line in lines) {
            if (line.isBlank()) continue
            val obj = try { JSONObject(line) } catch (_: Exception) { null }
            if (obj == null || !obj.has("hash")) {
                if (!seenChained && obj != null) {
                    legacySkipped++
                    continue
                }
                if (brokenAt == -1L) brokenAt = obj?.optLong("id", 0L)?.takeIf { it > 0 } ?: ((entries.lastOrNull()?.id ?: 0L) + 1L)
                continue
            }
            val entry = try { fromJson(obj) } catch (_: Exception) { null }
            if (entry == null) {
                if (brokenAt == -1L) brokenAt = obj.optLong("id", 0L).takeIf { it > 0 } ?: ((entries.lastOrNull()?.id ?: 0L) + 1L)
                continue
            }
            seenChained = true
            entries += entry
            if (brokenAt != -1L) continue
            checked++
            val intact = entry.prevHash == prevHash &&
                entry.hash == hashOf(entry.prevHash, entry.at, entry.actor, entry.action, entry.target, entry.detail)
            if (!intact) brokenAt = entry.id else prevHash = entry.hash
        }
        val ok = brokenAt == -1L && verify(entries)
        return Verification(ok, entries.size, brokenAt, if (ok) entries.size.toLong() else checked, legacySkipped)
    }

    fun toJson(e: Entry): JSONObject = JSONObject()
        .put("id", e.id)
        .put("at", e.at)
        .put("actor", e.actor)
        .put("action", e.action)
        .put("target", e.target)
        .put("detail", e.detail)
        .put("prevHash", e.prevHash)
        .put("hash", e.hash)

    fun fromJson(o: JSONObject): Entry = Entry(
        id = o.getLong("id"),
        at = o.getLong("at"),
        actor = o.getString("actor"),
        action = o.getString("action"),
        target = o.getString("target"),
        detail = o.getString("detail"),
        prevHash = o.getString("prevHash"),
        hash = o.getString("hash"),
    )
}
