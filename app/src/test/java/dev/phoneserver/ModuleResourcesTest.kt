package dev.phoneserver

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Tests for the memory/CPU estimates and their translations read from assets/resources.json. */
class ModuleResourcesTest {

    private val sample = """
        {
          "_about": "ignored",
          "memos": {
            "ram": "40-90 MB", "cpu": "low",
            "note": "One SQLite database and a small Go server.",
            "i18n": {"ar": {"cpu": "منخفض", "note": "قاعدة SQLite واحدة."}}
          },
          "web": {"ram": "40–60 MB", "cpu": "medium", "note": "Grows with traffic."}
        }
    """.trimIndent()

    @Test fun `parses the English fields for every module without the _about key`() {
        val all = ModuleResources.parse(sample)
        assertEquals(setOf("memos", "web"), all.keys)
        assertEquals("40-90 MB", all.getValue("memos").ram)
        assertEquals("low", all.getValue("memos").cpu)
    }

    @Test fun `keeps the per-locale overrides and defaults the missing ones`() {
        val memos = ModuleResources.parse(sample).getValue("memos")
        assertEquals("منخفض", memos.i18n.getValue("ar").getValue("cpu"))
        // No ram override: the card falls back to the English ram.
        assertTrue(memos.i18n.getValue("ar")["ram"] == null)

        val web = ModuleResources.parse(sample).getValue("web")
        assertTrue(web.i18n.isEmpty())
    }

    @Test fun `json carries the English fields and, when present, the i18n map`() {
        val memos = ModuleResources.parse(sample).getValue("memos").json()
        assertEquals("40-90 MB", memos.getString("ram"))
        assertEquals("منخفض", memos.getJSONObject("i18n").getJSONObject("ar").getString("cpu"))

        val web = ModuleResources.parse(sample).getValue("web").json()
        assertTrue(!web.has("i18n"))
    }
}
