package dev.phoneserver

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** AUDIOQ-R1: profile, codec and transport decisions plus checksum framing. */
class AudioQualityCoreTest {
    @Test fun profilesCarrySupportedRatesAndMonoTalk() {
        assertEquals(8000, AudioQualityCore.Profile.LOW.sampleRate)
        assertEquals(16000, AudioQualityCore.Profile.STANDARD.sampleRate)
        assertEquals(44100, AudioQualityCore.Profile.HIGH.sampleRate)
        for (p in AudioQualityCore.Profile.entries) assertEquals(1, p.channels)
    }

    @Test fun customRatesClampToTheSupportedSetAndBitrateBounds() {
        val c = AudioQualityCore.decide("custom", customRate = 12000, customBitrate = 9999, aacAvailable = false, guaranteeDelivery = true)
        assertEquals(16000, c.sampleRate)
        assertEquals(AudioQualityCore.MAX_BITRATE_KBPS, c.bitrateKbps)
        val low = AudioQualityCore.decide("custom", customRate = 8000, customBitrate = 8, aacAvailable = false, guaranteeDelivery = true)
        assertEquals(AudioQualityCore.MIN_BITRATE_KBPS, low.bitrateKbps)
    }

    @Test fun aacOnlyWhenTheEncoderReportsAvailable() {
        assertEquals(AudioQualityCore.Codec.AAC,
            AudioQualityCore.decide("standard", aacAvailable = true, guaranteeDelivery = true).codec)
        assertEquals(AudioQualityCore.Codec.PCM16,
            AudioQualityCore.decide("standard", aacAvailable = false, guaranteeDelivery = true).codec)
    }

    @Test fun guaranteeAlwaysWinsTheReliableTransport() {
        assertEquals(AudioQualityCore.Transport.RELIABLE,
            AudioQualityCore.decide("low", aacAvailable = true, guaranteeDelivery = true, udpAvailable = true).transport)
        assertEquals(AudioQualityCore.Transport.RELIABLE,
            AudioQualityCore.decide("low", aacAvailable = true, guaranteeDelivery = false, udpAvailable = false).transport)
        assertEquals(AudioQualityCore.Transport.LOW_LATENCY,
            AudioQualityCore.decide("low", aacAvailable = true, guaranteeDelivery = false, udpAvailable = true).transport)
    }

    @Test fun unknownProfileFallsBackToStandard() {
        assertEquals(AudioQualityCore.Profile.STANDARD,
            AudioQualityCore.decide("ultra", aacAvailable = false, guaranteeDelivery = false).profile)
        assertEquals(AudioQualityCore.Profile.STANDARD,
            AudioQualityCore.decide(null, aacAvailable = false, guaranteeDelivery = false).profile)
    }

    @Test fun framesRoundTripAndCorruptionIsDetected() {
        val payload = byteArrayOf(1, 2, 3, 4, 5)
        val framed = AudioQualityCore.frame(258L, payload)
        assertEquals(AudioQualityCore.HEADER_BYTES + payload.size, framed.size)
        val parsed = AudioQualityCore.parse(framed)
        assertEquals(258L, parsed?.sequence)
        assertArrayEquals(payload, parsed?.payload)
        val corrupt = framed.copyOf()
        corrupt[corrupt.lastIndex] = (corrupt[corrupt.lastIndex] + 1).toByte()
        assertNull(AudioQualityCore.parse(corrupt))
        assertNull(AudioQualityCore.parse(byteArrayOf(1, 2)))
        assertNull(AudioQualityCore.parse(null))
        assertTrue(AudioQualityCore.parse(AudioQualityCore.frame(0L, byteArrayOf(9))) != null)
    }
}
