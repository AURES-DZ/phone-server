package dev.phoneserver

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** JVM tests for TinyAsrCore (REQ-20261230-005, T1): pure model-pack logic, no Android. */
class TinyAsrCoreTest {

    private val packs = TinyAsrCore.PACKS

    @Test fun packsHaveArEnFr() {
        assertEquals(3, packs.size)
        assertEquals("tinyasr-ar", packs[0].id)
        assertEquals("ar", packs[0].language)
        assertEquals("tinyasr-en", packs[1].id)
        assertEquals("en", packs[1].language)
        assertEquals("tinyasr-fr", packs[2].id)
        assertEquals("fr", packs[2].language)
    }

    @Test fun packsAreDefaultOffAndApache2() {
        for (p in packs) {
            assertFalse(p.installed)
            assertEquals("Apache-2.0", TinyAsrCore.LICENSE)
            assertTrue(TinyAsrCore.COMMERCIAL_USE)
        }
    }

    @Test fun packByIdAndInstalledList() {
        assertNull(TinyAsrCore.pack(packs, "nope"))
        assertSame(packs[0], TinyAsrCore.pack(packs, "tinyasr-ar"))
        assertTrue(TinyAsrCore.installed(packs).isEmpty())
    }

    @Test fun verifySha256RejectsPlaceholderHash() {
        val ar = packs.find { it.id == "tinyasr-ar" }!!
        // Placeholder pinned hash: not verified even if observed matches the placeholder.
        assertEquals("placeholder-hash", TinyAsrCore.verifySha256(ar, TinyAsrCore.SHA256_AR))
        assertEquals("placeholder-hash", TinyAsrCore.verifySha256(ar, "anything-else"))
    }

    @Test fun verifySha256AcceptsRealMatchAndRejectsMismatch() {
        val ar = packs.find { it.id == "tinyasr-ar" }!!
        val real = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
        val pinned = ar.copy(sha256 = real)
        assertEquals("", TinyAsrCore.verifySha256(pinned, real))
        assertEquals("", TinyAsrCore.verifySha256(pinned, real.uppercase())) // case-insensitive
        assertEquals("bad-hex", TinyAsrCore.verifySha256(pinned, "not-hex"))
        assertEquals("bad-hex", TinyAsrCore.verifySha256(pinned, "0123456789abcdef")) // too short
        assertEquals("mismatch", TinyAsrCore.verifySha256(pinned, "fedcba9876543210fedcba9876543210fedcba9876543210fedcba9876543210"))
    }

    @Test fun installRequiresVerificationAndRejectsEngineBusy() {
        val ar = packs.find { it.id == "tinyasr-ar" }!!
        // Unverified install rejected even for a known pack.
        val (afterUnverified, why1) = TinyAsrCore.install(packs, "tinyasr-ar", verified = false)
        assertEquals("not-verified", why1)
        assertFalse(afterUnverified.find { it.id == "tinyasr-ar" }!!.installed)

        // Verified install works.
        val (afterInstall, why2) = TinyAsrCore.install(packs, "tinyasr-ar", verified = true)
        assertEquals("", why2)
        assertTrue(afterInstall.find { it.id == "tinyasr-ar" }!!.installed)
        assertFalse(afterInstall.find { it.id == "tinyasr-en" }!!.installed)

        // Installing a second tinyasr pack while one is installed is engine-busy.
        val (afterBusy, why3) = TinyAsrCore.install(afterInstall, "tinyasr-en", verified = true)
        assertEquals("engine-busy", why3)
        assertTrue(afterBusy.find { it.id == "tinyasr-ar" }!!.installed)
        assertFalse(afterBusy.find { it.id == "tinyasr-en" }!!.installed)
    }

    @Test fun installRejectsUnknownPack() {
        val (m, why) = TinyAsrCore.install(packs, "tinyasr-de", verified = true)
        assertEquals("unknown-pack", why)
        assertSame(packs, m)
    }

    @Test fun removeRespectsInUse() {
        val (installed, _) = TinyAsrCore.install(packs, "tinyasr-ar", verified = true)
        // In use: removal rejected, model stays installed.
        val (kept, why1) = TinyAsrCore.remove(installed, "tinyasr-ar", inUse = true)
        assertEquals("in-use", why1)
        assertTrue(kept.find { it.id == "tinyasr-ar" }!!.installed)
        // Not in use: removal succeeds.
        val (removed, why2) = TinyAsrCore.remove(installed, "tinyasr-ar", inUse = false)
        assertEquals("", why2)
        assertFalse(removed.find { it.id == "tinyasr-ar" }!!.installed)
    }

    @Test fun packsJsonOmitsDownloadSecretsAndExposesShape() {
        val arr = TinyAsrCore.packsJson(packs)
        assertEquals(3, arr.length())
        val ar = arr.getJSONObject(0)
        assertEquals("tinyasr-ar", ar.getString("id"))
        assertEquals("ar", ar.getString("language"))
        assertEquals("tinyasr", ar.getString("engine"))
        assertEquals("asr", ar.getString("kind"))
        assertEquals("Apache-2.0", ar.getString("license"))
        assertTrue(ar.getBoolean("commercialUse"))
        assertEquals(29_800_000L, ar.getLong("bytes"))
        assertFalse(ar.getBoolean("installed"))
    }

    @Test fun transcribeResultShape() {
        val t = TinyAsrCore.Transcribe("مرحبا", "ar", 1.5, "tinyasr-ar")
        val o = t.json()
        assertEquals("مرحبا", o.getString("text"))
        assertEquals("ar", o.getString("language"))
        assertEquals(1.5, o.getDouble("durationSec"), 0.0)
        assertEquals("tinyasr-ar", o.getString("model"))
    }
}
