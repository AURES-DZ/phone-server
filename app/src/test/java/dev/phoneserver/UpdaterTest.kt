package dev.phoneserver

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class UpdaterTest {
    private fun release(tag: String, apk: Boolean = true, draft: Boolean = false, pre: Boolean = true) =
        JSONObject().put("tag_name", tag).put("draft", draft).put("prerelease", pre)
            .put("assets", JSONArray().apply {
                put(JSONObject().put("name", "SHA256SUMS"))
                if (apk) put(JSONObject().put("name", "phoneserver-${tag.removePrefix("v")}-arm64-v8a.apk"))
            })

    @Test fun picksTheHighestReleaseIncludingPreReleases() {
        val list = JSONArray().put(release("v0.9.2-beta")).put(release("v0.9.10-beta")).put(release("v0.8.4", pre = false))
        assertEquals("v0.9.10-beta", Updater.newest(list)?.getString("tag_name"))
    }

    @Test fun skipsDraftsAndReleasesStillWithoutAnApk() {
        val list = JSONArray().put(release("v0.9.5-beta", draft = true)).put(release("v0.9.4-beta", apk = false)).put(release("v0.9.3-beta"))
        assertEquals("v0.9.3-beta", Updater.newest(list)?.getString("tag_name"))
        assertNull(Updater.newest(JSONArray()))
    }

    @Test fun aFinalReleaseBeatsItsBeta() {
        assertTrue(Updater.newer("1.0.0", "1.0.0-beta"))
        assertFalse(Updater.newer("0.9.3-beta", "0.9.3-beta"))
        assertTrue(Updater.newer("0.9.10-beta", "0.9.9-beta"))
    }

    @Test fun listsEveryReleaseNewestFirstWithTheAbiApk() {
        val list = JSONArray().put(release("v0.9.3-beta")).put(release("v0.9.10-beta")).put(release("v0.8.4", pre = false))
        val out = Updater.releases(list, "arm64-v8a")
        assertEquals(3, out.length())
        assertEquals("0.9.10-beta", out.getJSONObject(0).getString("version"))
        assertEquals("0.9.3-beta", out.getJSONObject(1).getString("version"))
        assertEquals("0.8.4", out.getJSONObject(2).getString("version"))
        assertEquals("phoneserver-0.9.10-beta-arm64-v8a.apk", out.getJSONObject(0).getString("apkName"))
        assertEquals("0.9.10-beta", Updater.newest(list)?.getString("tag_name")?.removePrefix("v"))
    }

    @Test fun keepsTheUniversalApkWhenTheAbiIsMissing() {
        val r = JSONObject().put("tag_name", "v1.0.0")
            .put("assets", JSONArray().put(JSONObject().put("name", "phoneserver-1.0.0-universal.apk")
                .put("browser_download_url", "https://example.test/u.apk")))
        val out = Updater.releases(JSONArray().put(r), "arm64-v8a")
        assertEquals("https://example.test/u.apk", out.getJSONObject(0).getString("apk"))
        assertEquals("phoneserver-1.0.0-universal.apk", out.getJSONObject(0).getString("apkName"))
    }

    @Test fun listsOnlyPublishedReleasesThatShipAnApk() {
        val list = JSONArray().put(release("v0.9.5", draft = true)).put(release("v0.9.4", apk = false)).put(release("v0.9.3"))
        val out = Updater.releases(list, "arm64-v8a")
        assertEquals(1, out.length())
        assertEquals("0.9.3", out.getJSONObject(0).getString("version"))
    }
}

