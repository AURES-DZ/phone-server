package dev.phoneserver

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MirrorCoreTest {
    @Test fun qualityTierNeverUpscales() {
        assertEquals(576 to 1280, MirrorCore.targetSize(1080, 2400, "720p"))
        assertEquals(720 to 1280, MirrorCore.targetSize(720, 1280, "1080p"))
        // Odd sizes are rounded down so the JPEG encoder keeps even dimensions.
        assertEquals(854 to 480, MirrorCore.targetSize(855, 481, "480p"))
        // A corrupt or missing screen size still gets a usable surface.
        assertEquals(720 to 1280, MirrorCore.targetSize(0, 0, "720p"))
    }

    @Test fun clientOptionsAreClamped() {
        val clean = MirrorCore.Options(tier = "4k", fps = 120, jpeg = 200, audio = "speaker",
            sampleRate = 44100, notification = "silent").sanitized()
        assertEquals(MirrorCore.DEFAULT_TIER, clean.tier)
        assertEquals(MirrorCore.FPS.last(), clean.fps)
        assertEquals(95, clean.jpeg)
        assertEquals("off", clean.audio)
        assertEquals(MirrorCore.DEFAULT_RATE, clean.sampleRate)
        assertEquals("visible", clean.notification)
    }

    @Test fun audioChunkIsTwentyMillisecondsOfMono16() {
        assertEquals(1920, MirrorCore.audioChunkBytes(48_000))
        assertEquals(640, MirrorCore.audioChunkBytes(16_000))
    }

    @Test fun pathTellsTheUserWhichRouteIsUsed() {
        assertEquals("phone", MirrorCore.pathFor("127.0.0.1"))
        assertEquals("phone", MirrorCore.pathFor("::ffff:127.0.0.1"))
        assertEquals("tailscale", MirrorCore.pathFor("100.101.102.103"))
        assertEquals("tailscale", MirrorCore.pathFor("fd7a:115c:a1e0::1"))
        assertEquals("lan", MirrorCore.pathFor("192.168.1.20"))
        assertEquals("lan", MirrorCore.pathFor("10.0.0.5"))
        assertEquals("wan", MirrorCore.pathFor("203.0.113.9"))
    }

    @Test fun streamTokenIsComparedInConstantTimeShape() {
        val token = MirrorCore.newToken(ByteArray(16) { it.toByte() })
        assertEquals(32, token.length)
        assertTrue(MirrorCore.tokenMatches(token, token))
        assertFalse(MirrorCore.tokenMatches(token, token.dropLast(1) + "0"))
        assertFalse(MirrorCore.tokenMatches(null, token))
        assertFalse(MirrorCore.tokenMatches("", ""))
    }

    @Test fun descriptionMatchesTheCard() {
        assertEquals("720p · 24 fps · no audio",
            MirrorCore.describe(MirrorCore.Options()))
        assertEquals("480p · 15 fps · audio 48 kHz",
            MirrorCore.describe(MirrorCore.Options(tier = "480p", fps = 15, audio = "mic")))
    }
}
