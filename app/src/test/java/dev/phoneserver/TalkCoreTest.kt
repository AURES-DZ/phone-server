package dev.phoneserver

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** IPCTALK-R1: bounded jitter buffer - sequence, duplicates and drop-oldest. */
class TalkCoreTest {
    private fun frame(n: Int = 4) = ByteArray(n) { it.toByte() }

    @Test fun acceptsSequencedChunksInOrder() {
        val b = TalkCore.JitterBuffer()
        assertTrue(b.offer(0, frame()))
        assertTrue(b.offer(1, frame()))
        assertEquals(0L, b.poll()?.first)
        assertEquals(1L, b.poll()?.first)
        assertEquals(null, b.poll())
    }

    @Test fun duplicatesAndRedeliveriesAreIgnored() {
        val b = TalkCore.JitterBuffer()
        assertTrue(b.offer(5, frame()))
        assertFalse(b.offer(5, frame()))
        assertEquals(1, b.duplicates)
        b.poll()
        assertFalse(b.offer(5, frame()))
        assertEquals(2, b.duplicates)
    }

    @Test fun invalidChunksAreRefused() {
        val b = TalkCore.JitterBuffer()
        assertFalse(b.offer(0, ByteArray(0)))
        assertFalse(b.offer(0, ByteArray(3)))
        assertFalse(b.offer(0, ByteArray(TalkCore.MAX_CHUNK_BYTES + 2)))
        assertFalse(b.offer(-1, frame()))
        assertEquals(0, b.size)
    }

    @Test fun pressureDropsOldestAndNeverExceedsTheCap() {
        val cap = TalkCore.MAX_CHUNK_BYTES * 2
        val b = TalkCore.JitterBuffer(cap)
        assertTrue(b.offer(0, frame(TalkCore.MAX_CHUNK_BYTES)))
        assertTrue(b.offer(1, frame(TalkCore.MAX_CHUNK_BYTES)))
        assertTrue(b.offer(2, frame(TalkCore.MAX_CHUNK_BYTES)))
        assertEquals(cap, b.size)
        assertEquals(1, b.dropped)
        assertEquals(1L, b.poll()?.first)
        assertEquals(2L, b.poll()?.first)
    }

    @Test fun oneFrameIs100msOfMono16k() {
        // 100 ms at 16 kHz mono PCM16 = 1600 samples x 2 bytes = 3200 bytes.
        assertEquals(3200, TalkCore.RATE * 100 / 1000 * 2)
        assertEquals(65536, TalkCore.MAX_BUFFER_BYTES)
    }
}
