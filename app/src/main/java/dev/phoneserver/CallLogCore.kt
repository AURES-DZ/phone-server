package dev.phoneserver

import org.json.JSONObject

/**
 * Pure rules for the read-only call log mirror (DEVICE-CONTROL-PROGRAM §2): bounded keyset
 * paging (at most 50 rows per page, at most a 90-day window), type filtering, number masking by
 * default, and the audit-of-reads shape that never carries numbers or names.
 *
 * Android-free so every rule is unit-tested (`CallLogCoreTest`); the Android provider query lives
 * in [PhoneTelephony]. Sensitive columns (post-dial digits, transcription, voicemail URI, geocode,
 * photo URIs) are never part of [Entry] and therefore can never be projected.
 */
object CallLogCore {
    const val MAX_PAGE = 50
    const val DEFAULT_PAGE = 50
    const val MAX_WINDOW_DAYS = 90
    const val DEFAULT_WINDOW_DAYS = 90
    const val DAY_MS = 86_400_000L

    /** Android CallLog.Calls type codes, named stably for the API and UI. */
    val TYPES = mapOf(
        1 to "incoming",
        2 to "outgoing",
        3 to "missed",
        4 to "voicemail",
        5 to "rejected",
        6 to "blocked",
        7 to "answered_externally",
    )

    data class Entry(
        val id: Long,
        val number: String,
        val cachedName: String,
        val type: Int,
        val time: Long,
        val durationSec: Int,
        /** The provider marked the number restricted: never show digits, even with reveal. */
        val restricted: Boolean = false,
    )

    data class QueryResult(
        val entries: List<Entry>,
        val nextCursor: String?,
        val hasMore: Boolean,
        val windowDays: Int,
        val type: String,
    )

    fun typeName(code: Int): String = TYPES[code] ?: "other"

    /** Accepts either the wire name ("missed") or a numeric Android type code; null = all types. */
    fun parseType(raw: String?): Int? {
        val v = raw?.trim()?.lowercase().orEmpty()
        if (v.isEmpty() || v == "all") return null
        TYPES.entries.firstOrNull { it.value == v }?.let { return it.key }
        return v.toIntOrNull()?.takeIf { it in TYPES }
    }

    fun clampLimit(value: Int?): Int = (value ?: DEFAULT_PAGE).coerceIn(1, MAX_PAGE)

    fun clampOffset(value: Int?): Int = (value ?: 0).coerceAtLeast(0)

    fun clampWindowDays(value: Int?): Int = (value ?: DEFAULT_WINDOW_DAYS).coerceIn(1, MAX_WINDOW_DAYS)

    fun windowStart(nowMs: Long, windowDays: Int): Long = nowMs - clampWindowDays(windowDays) * DAY_MS

    /**
     * Masked presentation: preserves an international prefix and the last two digits, replaces
     * everything else with bullets. Restricted numbers never show digits. Very short values are
     * fully masked so a short code cannot be guessed by its tails.
     */
    fun maskNumber(number: String, restricted: Boolean = false): String {
        if (restricted) return "•••"
        val raw = number.trim()
        if (raw.isEmpty()) return "•••"
        val digits = raw.filter { it.isDigit() }
        if (digits.length <= 4) return "•••"
        val prefix = if (raw.startsWith("+")) "+" + digits.take(3) + " " else ""
        return prefix + "••• •• " + digits.takeLast(2)
    }

    fun cursorOf(e: Entry): String = "${e.time}:${e.id}"

    fun parseCursor(cursor: String?): Pair<Long, Long>? {
        val c = cursor?.trim().orEmpty()
        if (c.isEmpty()) return null
        val parts = c.split(':')
        if (parts.size != 2) return null
        val time = parts[0].toLongOrNull() ?: return null
        val id = parts[1].toLongOrNull() ?: return null
        return time to id
    }

    /**
     * Keyset-paged query, newest first. A cursor is the `(time, id)` of the last row already
     * returned, so a page stays stable while new calls arrive. [offset] is still accepted for
     * callers that page by number; the offset is applied after the cursor.
     */
    fun query(
        entries: List<Entry>,
        type: Int?,
        fromMs: Long,
        toMs: Long,
        limit: Int,
        cursor: String? = null,
        offset: Int = 0,
        windowDays: Int = DEFAULT_WINDOW_DAYS,
    ): QueryResult {
        val sorted = entries
            .filter { it.time in fromMs..toMs }
            .filter { type == null || it.type == type }
            .sortedWith(compareByDescending<Entry> { it.time }.thenByDescending { it.id })
        val after = parseCursor(cursor)
        val started = if (after == null) sorted else sorted.filter {
            it.time < after.first || (it.time == after.first && it.id < after.second)
        }
        val cap = clampLimit(limit)
        val skip = clampOffset(offset)
        val page = started.drop(skip).take(cap)
        val hasMore = started.size > skip + page.size
        return QueryResult(
            entries = page,
            nextCursor = if (hasMore && page.isNotEmpty()) cursorOf(page.last()) else null,
            hasMore = hasMore,
            windowDays = clampWindowDays(windowDays),
            type = type?.let(::typeName) ?: "all",
        )
    }

    /**
     * Row projection. With `reveal = false` the number is masked and the cached contact name is
     * withheld; with `reveal = true` the number is shown unless the provider restricted it.
     */
    fun project(e: Entry, reveal: Boolean): JSONObject = JSONObject()
        .put("id", e.id)
        .put("number", if (reveal && !e.restricted) e.number else maskNumber(e.number, e.restricted))
        .put("name", if (reveal) e.cachedName else "")
        .put("type", typeName(e.type))
        .put("typeCode", e.type)
        .put("time", e.time)
        .put("durationSec", e.durationSec)
        .put("masked", !reveal || e.restricted)

    /** Audit-of-reads payload: classes and counts only, never a number or a name. */
    fun audit(windowDays: Int, type: Int?, count: Int, reveal: Boolean): JSONObject = JSONObject()
        .put("windowDays", clampWindowDays(windowDays))
        .put("type", type?.let(::typeName) ?: "all")
        .put("count", count)
        .put("reveal", reveal)
}
