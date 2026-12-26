package dev.phoneserver

import org.junit.Assert.*
import org.junit.Test

class RagCoreTest {
    @Test fun chunksAreDeterministicOrderedAndBounded() {
        val text = (1..40).joinToString("\n") { "Paragraph $it about phone server storage and modules." }
        val a = RagCore.chunk("Guide", text, maxChars = 300, overlap = 40)
        val b = RagCore.chunk("Guide", text, maxChars = 300, overlap = 40)
        assertTrue(a.size >= 2)
        assertEquals(a.map { it.id }, b.map { it.id })
        assertEquals(a.map { it.ordinal }, (0 until a.size).toList())
        assertTrue(a.all { it.text.length <= 300 })
        assertTrue(a.first().heading.startsWith("Paragraph 1"))
        assertEquals(RagCore.docId("Guide", text), a.first().docId)
        assertTrue(RagCore.chunk("Guide", "   \n ").isEmpty())
    }

    @Test fun queryNormalizationRedactsSecretsAndBuildsSafeFts() {
        val q = RagCore.normalizeQuery("  How   to rotate password=supersecret Bearer abc.def token:xyz  ")
        assertFalse(q.contains("supersecret")); assertFalse(q.contains("abc.def")); assertFalse(q.contains("xyz"))
        assertTrue(q.contains("[redacted]"))
        assertEquals("how OR to OR rotate OR password OR redacted".let { "how OR to OR rotate OR password=[redacted]" }, RagCore.ftsQuery("how to rotate password=supersecret"))
        assertNull(RagCore.ftsQuery("   "))
        assertNull(RagCore.ftsQuery("a"))
        assertEquals("\"quote\"\"term\"", RagCore.ftsQuery("quote\"term"))
        assertEquals("%a\\%b%", RagCore.likePattern("a%b"))
        assertTrue(RagCore.terms("the and a of").isEmpty())
    }

    @Test fun citationsAndTopKAreBoundedStable() {
        val chunk = RagCore.chunk("Guide", "First paragraph\nSecond paragraph", maxChars = 300).first()
        val c = RagCore.citation("Guide", "docs/guide.md", chunk, 0.9)
        assertEquals("Guide", c.title); assertEquals("docs/guide.md", c.path); assertTrue(c.snippet.length <= 240)
        val list = List(30) { RagCore.citation("Doc$it", "p$it", chunk.copy(id = "id-${it % 3}"), it.toDouble()) }
        val top = RagCore.topK(list, 5)
        assertEquals(5, top.size)
        assertTrue(top.zipWithNext().all { (x, y) -> x.score >= y.score })
        assertTrue(RagCore.topK(list, 500).size <= 20)
    }
}
