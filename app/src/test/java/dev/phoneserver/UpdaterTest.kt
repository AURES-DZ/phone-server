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

    // --- Signing epochs: the clean-slate reset (legacy 1.0.48 -> clean 1.0.0) -------------

    @Test fun epochClassificationByCertAndPublishTime() {
        assertEquals(Updater.Epoch.CLEAN, Updater.epochForCert(Updater.CLEAN_CERT_SHA256))
        assertEquals(Updater.Epoch.CLEAN, Updater.epochForCert(Updater.CLEAN_CERT_SHA256.uppercase()))
        assertEquals(Updater.Epoch.CLEAN, Updater.epochForCert("19:95:${Updater.CLEAN_CERT_SHA256.substring(4)}"))
        assertEquals(Updater.Epoch.LEGACY, Updater.epochForCert("5dde3d13deadbeef"))
        assertEquals(Updater.Epoch.LEGACY, Updater.epochForCert(null))
        assertEquals(Updater.Epoch.LEGACY, Updater.epochForCert(""))
        assertEquals(Updater.Epoch.CLEAN, Updater.epochForPublished(Updater.CLEAN_EPOCH_START_MS))
        assertEquals(Updater.Epoch.LEGACY, Updater.epochForPublished(Updater.CLEAN_EPOCH_START_MS - 1))
        assertEquals(Updater.Epoch.CLEAN, Updater.epochForPublishedIso("2026-12-15T17:46:58Z"))
        assertEquals(Updater.Epoch.LEGACY, Updater.epochForPublishedIso("2026-12-14T00:00:00Z"))
    }

    // Guard (D1, 2026-12-16): the pin was once 62 hex chars (a dropped "99d"
    // segment), which no SHA-256 can ever equal, so epochForCert could never
    // return CLEAN and every clean-signed install looked cross-epoch. The pin
    // is the release key's full fingerprint — the same string as
    // EXPECTED_APK_CERT_SHA256 in release.yml and docs/RELEASE-KEY.md.
    @Test fun cleanCertPinIsTheFull64HexReleaseFingerprint() {
        assertEquals(64, Updater.CLEAN_CERT_SHA256.length)
        assertEquals("1995e571e0f58819bb903f860084974b2896b499dedae89b7e52a83628c54b1c", Updater.CLEAN_CERT_SHA256)
        assertEquals(Updater.Epoch.CLEAN, Updater.epochForCert(Updater.CLEAN_CERT_SHA256))
        assertEquals(Updater.Epoch.LEGACY, Updater.epochForCert(null))
        assertEquals(Updater.Epoch.LEGACY, Updater.epochForCert("1995e571"))
    }

    @Test fun updateDecisionMatrixAcrossEpochs() {
        // Legacy installed (1.0.48, old key) vs every clean latest: never an in-place update,
        // whatever the numbers say (1.0.48 "newer than" 1.0.0 is meaningless across epochs).
        for (latest in listOf("1.0.0", "1.0.1", "1.0.49", "1.1.0")) {
            assertEquals("legacy 1.0.48 vs clean $latest",
                Updater.UpdateDecision.CLEAN_INSTALL_REQUIRED,
                Updater.decideUpdate("1.0.48", Updater.Epoch.LEGACY, latest, Updater.Epoch.CLEAN))
        }
        // Reverse direction is equally not an in-place update.
        assertEquals(Updater.UpdateDecision.CLEAN_INSTALL_REQUIRED,
            Updater.decideUpdate("1.0.0", Updater.Epoch.CLEAN, "1.0.48", Updater.Epoch.LEGACY))
        // Inside the clean epoch: newer latest is an update, equal/older is up to date.
        assertEquals(Updater.UpdateDecision.UPDATE_AVAILABLE,
            Updater.decideUpdate("1.0.0", Updater.Epoch.CLEAN, "1.0.1", Updater.Epoch.CLEAN))
        assertEquals(Updater.UpdateDecision.UP_TO_DATE,
            Updater.decideUpdate("1.0.1", Updater.Epoch.CLEAN, "1.0.1", Updater.Epoch.CLEAN))
        assertEquals(Updater.UpdateDecision.UP_TO_DATE,
            Updater.decideUpdate("1.0.2", Updater.Epoch.CLEAN, "1.0.1", Updater.Epoch.CLEAN))
        // Inside the legacy epoch the plain compare still governs.
        assertEquals(Updater.UpdateDecision.UPDATE_AVAILABLE,
            Updater.decideUpdate("1.0.47", Updater.Epoch.LEGACY, "1.0.48", Updater.Epoch.LEGACY))
        assertEquals(Updater.UpdateDecision.UP_TO_DATE,
            Updater.decideUpdate("1.0.48", Updater.Epoch.LEGACY, "1.0.48", Updater.Epoch.LEGACY))
        // No latest at all: nothing to offer, never a clean-install demand.
        assertEquals(Updater.UpdateDecision.UP_TO_DATE,
            Updater.decideUpdate("1.0.48", Updater.Epoch.LEGACY, null, Updater.Epoch.CLEAN))
        assertEquals(Updater.UpdateDecision.UP_TO_DATE,
            Updater.decideUpdate("1.0.48", Updater.Epoch.LEGACY, "", Updater.Epoch.CLEAN))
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

