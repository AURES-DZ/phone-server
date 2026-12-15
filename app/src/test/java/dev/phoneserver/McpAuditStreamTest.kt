package dev.phoneserver

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class McpAuditStreamTest {
    private fun lines(count: Int): List<String> {
        var entries = emptyList<AuditCore.Entry>()
        for (i in 0 until count) {
            entries = entries + AuditCore.append(entries, 1000L + i, "admin", "tool$i", "mcp", "ok")
        }
        return entries.map { AuditCore.toJson(it).toString() }
    }

    private fun ids(entries: List<JSONObject>) = entries.map { it.getLong("id") }

    @Test fun afterZeroReturnsTheNewestTail() {
        val all = lines(5)
        assertEquals(listOf(4L, 5L), ids(Mcp.auditEntriesAfter(all, 0L, 2)))
        assertEquals(listOf(1L, 2L, 3L, 4L, 5L), ids(Mcp.auditEntriesAfter(all, 0L, 100)))
        assertTrue(Mcp.auditEntriesAfter(emptyList(), 0L, 100).isEmpty())
    }

    @Test fun afterWalksForwardOldestFirst() {
        val all = lines(5)
        assertEquals(listOf(3L, 4L), ids(Mcp.auditEntriesAfter(all, 2L, 2)))
        assertEquals(listOf(5L), ids(Mcp.auditEntriesAfter(all, 4L, 100)))
        assertTrue(Mcp.auditEntriesAfter(all, 5L, 100).isEmpty())
        // Entries carry the AuditCore fields a stream consumer needs.
        val e = Mcp.auditEntriesAfter(all, 0L, 1).single()
        assertEquals(1004L, e.getLong("at"))
        assertEquals("admin", e.getString("actor"))
        assertEquals("tool4", e.getString("action"))
        assertEquals(64, e.getString("hash").length)
    }

    @Test fun rotatedLogHandsBackItsFreshTailOnce() {
        val fresh = lines(2) // ids restart at 1 after rotation
        assertEquals(listOf(1L, 2L), ids(Mcp.auditEntriesAfter(fresh, 99L, 100)))
        // ...and a client caught up to the fresh tail then sees nothing new.
        assertTrue(Mcp.auditEntriesAfter(fresh, 2L, 100).isEmpty())
    }

    @Test fun malformedAndIdLessLinesAreSkipped() {
        val all = lines(2).toMutableList().apply {
            add(0, "")
            add(1, "not json")
            add(2, JSONObject().put("time", 1L).toString())
        }
        assertEquals(listOf(1L, 2L), ids(Mcp.auditEntriesAfter(all, 0L, 100)))
    }
}
