package dev.phoneserver

import org.json.JSONObject
import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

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

    // --- Merkle tree over the chain (RFC 6962 style) -------------------------------------------
    //
    // Scheme, pinned by AuditMerkleTest vectors:
    // - leaf(entry) = SHA-256(0x00 || rawBytes(entry.hash)): entry.hash is the hex of
    //   SHA-256(canonical), so decoding it gives back that digest; a malformed (non-32-byte-hex)
    //   entry hash falls back to hashing its UTF-8 bytes after the 0x00 prefix instead.
    // - node(l, r)  = SHA-256(0x01 || rawBytes(l) || rawBytes(r)).
    // - root        = the RFC 6962 Merkle Tree Hash (MTH): a one-leaf tree hashes to the leaf,
    //   an empty tree to SHA-256(""); otherwise the leaves split at the largest power of two
    //   strictly below n and the root is node(MTH(left), MTH(right)). No odd-leaf promotion or
    //   duplication: the unbalanced right subtree is hashed as its own MTH.
    // - inclusionProof is the RFC 6962 audit path: for each level from the leaf upward, the
    //   sibling subtree root, deepest first and the top-level sibling last; [] for a 1-leaf tree.
    // - consistencyProof(first -> second) is RFC 6962 SUBPROOF over the first `second` leaves
    //   with b=true; [] when first == second (the roots must then be equal).
    // Hashes cross the API as lowercase hex; internally everything is raw 32-byte arrays.

    private fun sha256Bytes(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(data)

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

    private fun hexToBytes(hex: String): ByteArray? {
        if (hex.length % 2 != 0) return null
        val out = ByteArray(hex.length / 2)
        for (i in out.indices) {
            val hi = Character.digit(hex[2 * i], 16)
            val lo = Character.digit(hex[2 * i + 1], 16)
            if (hi < 0 || lo < 0) return null
            out[i] = ((hi shl 4) + lo).toByte()
        }
        return out
    }

    private fun hex32(hex: String): ByteArray? = hexToBytes(hex)?.takeIf { it.size == 32 }

    private fun leafBytes(entry: Entry): ByteArray {
        val raw = hex32(entry.hash)
        val input = if (raw != null) byteArrayOf(0) + raw else byteArrayOf(0) + entry.hash.toByteArray(Charsets.UTF_8)
        return sha256Bytes(input)
    }

    private fun nodeBytes(left: ByteArray, right: ByteArray): ByteArray =
        sha256Bytes(byteArrayOf(1) + left + right)

    private fun largestPowerOfTwoLessThan(n: Int): Int {
        require(n >= 2) { "need at least 2 leaves to split" }
        var k = 1
        while (k * 2 < n) k *= 2
        return k
    }

    /** RFC 6962 leaf hash of [entry]: SHA-256(0x00 || raw entry-hash bytes), as hex. */
    fun leafHash(entry: Entry): String = leafBytes(entry).toHex()

    /** RFC 6962 interior node hash of two hex node hashes; both must be 32-byte hex. */
    fun nodeHash(left: String, right: String): String {
        val l = hex32(left) ?: throw IllegalArgumentException("left node hash must be 32-byte hex")
        val r = hex32(right) ?: throw IllegalArgumentException("right node hash must be 32-byte hex")
        return nodeBytes(l, r).toHex()
    }

    private fun mth(leaves: List<ByteArray>, from: Int, until: Int): ByteArray {
        val n = until - from
        if (n == 1) return leaves[from]
        val k = largestPowerOfTwoLessThan(n)
        return nodeBytes(mth(leaves, from, from + k), mth(leaves, from + k, until))
    }

    /** The Merkle root over [entries] in chain order; the empty tree roots at SHA-256(""). */
    fun merkleRoot(entries: List<Entry>): String {
        if (entries.isEmpty()) return sha256Bytes(ByteArray(0)).toHex()
        val leaves = entries.map { leafBytes(it) }
        return mth(leaves, 0, leaves.size).toHex()
    }

    private fun inclusionPath(leaves: List<ByteArray>, from: Int, until: Int, index: Int): List<ByteArray> {
        val n = until - from
        if (n == 1) return emptyList()
        val k = largestPowerOfTwoLessThan(n)
        return if (index < k) inclusionPath(leaves, from, from + k, index) + mth(leaves, from + k, until)
        else inclusionPath(leaves, from + k, until, index - k) + mth(leaves, from, from + k)
    }

    /** Audit path proving [entries]\[index] (0-based) is in the tree: sibling roots, deepest first. */
    fun inclusionProof(entries: List<Entry>, index: Int): List<String> {
        require(index in entries.indices) { "index out of range: $index" }
        val leaves = entries.map { leafBytes(it) }
        return inclusionPath(leaves, 0, leaves.size, index).map { it.toHex() }
    }

    private fun foldInclusion(leaf: ByteArray, index: Int, size: Int,
                              proof: List<ByteArray>, proofUntil: Int): ByteArray? {
        if (size == 1) return if (proofUntil == 0) leaf else null
        if (proofUntil <= 0) return null
        val k = largestPowerOfTwoLessThan(size)
        val sibling = proof[proofUntil - 1]
        return if (index < k) foldInclusion(leaf, index, k, proof, proofUntil - 1)?.let { nodeBytes(it, sibling) }
        else foldInclusion(leaf, index - k, size - k, proof, proofUntil - 1)?.let { nodeBytes(sibling, it) }
    }

    /**
     * True iff [proof] (from [inclusionProof]) folds [leafHash] up to [root] in a tree of
     * [total] leaves at 0-based [index]. Malformed hex, an out-of-range index, or a proof of
     * the wrong length all fail rather than throw.
     */
    fun verifyInclusion(leafHash: String, proof: List<String>, root: String, index: Int, total: Int): Boolean {
        if (total <= 0 || index !in 0 until total) return false
        val leaf = hex32(leafHash) ?: return false
        val expected = hex32(root) ?: return false
        val path = proof.map { hex32(it) ?: return false }
        val computed = foldInclusion(leaf, index, total, path, path.size) ?: return false
        return computed.contentEquals(expected)
    }

    private fun subProof(leaves: List<ByteArray>, from: Int, until: Int, m: Int, b: Boolean): List<ByteArray> {
        val n = until - from
        if (m == n) return if (b) emptyList() else listOf(mth(leaves, from, until))
        val k = largestPowerOfTwoLessThan(n)
        return if (m <= k) subProof(leaves, from, from + k, m, b) + mth(leaves, from + k, until)
        else subProof(leaves, from + k, until, m - k, false) + mth(leaves, from, from + k)
    }

    /**
     * RFC 6962 consistency proof that the first [first] entries are a prefix of the first
     * [second] entries of [entries] (1 <= first <= second <= entries.size); [] when equal.
     */
    fun consistencyProof(entries: List<Entry>, first: Int, second: Int): List<String> {
        require(first >= 1 && second >= first && second <= entries.size) {
            "need 1 <= first <= second <= entries.size"
        }
        if (first == second) return emptyList()
        val leaves = entries.map { leafBytes(it) }
        return subProof(leaves, 0, second, first, true).map { it.toHex() }
    }

    private fun foldConsistency(size: Int, m: Int, b: Boolean, proof: List<ByteArray>, proofUntil: Int,
                                firstRoot: ByteArray): Pair<ByteArray, ByteArray>? {
        if (m == size) {
            // b=true: this segment is exactly the first tree, its root is the supplied firstRoot.
            // b=false: the segment root is the one proof node this level contributes.
            if (b) return if (proofUntil == 0) firstRoot to firstRoot else null
            return if (proofUntil == 1) proof[0] to proof[0] else null
        }
        if (proofUntil <= 0) return null
        val k = largestPowerOfTwoLessThan(size)
        val sibling = proof[proofUntil - 1]
        return if (m <= k) foldConsistency(k, m, b, proof, proofUntil - 1, firstRoot)
            ?.let { (firstPart, left) -> firstPart to nodeBytes(left, sibling) }
        else foldConsistency(size - k, m - k, false, proof, proofUntil - 1, firstRoot)
            ?.let { (firstPart, right) -> nodeBytes(sibling, firstPart) to nodeBytes(sibling, right) }
    }

    /**
     * True iff [proof] (from [consistencyProof]) shows the [first]-leaf tree with root
     * [firstRoot] is an append-only prefix of the [second]-leaf tree with root [secondRoot].
     * Malformed input fails rather than throws.
     */
    fun verifyConsistency(firstRoot: String, secondRoot: String, first: Int, second: Int, proof: List<String>): Boolean {
        if (first < 1 || second < first) return false
        val fr = hex32(firstRoot) ?: return false
        val sr = hex32(secondRoot) ?: return false
        val path = proof.map { hex32(it) ?: return false }
        if (first == second) return path.isEmpty() && fr.contentEquals(sr)
        val r = foldConsistency(second, first, true, path, path.size, fr) ?: return false
        return r.first.contentEquals(fr) && r.second.contentEquals(sr)
    }

    /** HMAC-SHA256 of [message] under [key] (non-empty), hex. The checkpoint signing primitive. */
    fun hmacSha256Hex(key: ByteArray, message: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(message.toByteArray(Charsets.UTF_8)).toHex()
    }

    /** Signature over a checkpoint's `root|count|head` commitment (see Mcp's checkpoint routes). */
    fun checkpointSignature(key: ByteArray, root: String, entries: Int, head: String): String =
        hmacSha256Hex(key, "$root|$entries|$head")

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
