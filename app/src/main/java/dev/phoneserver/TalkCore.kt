package dev.phoneserver

import java.util.ArrayDeque

/**
 * Push-to-talk framing (IPCTALK-R1): mono 16 kHz PCM16 chunks with sequence numbers
 * in a bounded jitter buffer. Pure and Android-free.
 *
 * The buffer never grows past [MAX_BUFFER_MS] of audio: under pressure the oldest
 * chunk is dropped and counted, never queued unboundedly. A chunk whose sequence
 * was already delivered is ignored, so a retried POST cannot echo twice.
 */
object TalkCore {
    const val RATE = 16000
    const val CHANNELS = 1
    const val BITS_PER_SAMPLE = 16

    /** 2048 ms of 16 kHz mono PCM16. */
    const val MAX_BUFFER_MS = 2048
    const val MAX_BUFFER_BYTES = RATE * CHANNELS * (BITS_PER_SAMPLE / 8) * MAX_BUFFER_MS / 1000

    /** One 100 ms frame is 3200 bytes; anything larger is not a talk chunk. */
    const val MAX_CHUNK_BYTES = 8192

    fun validChunk(bytes: ByteArray?): Boolean =
        bytes != null && bytes.isNotEmpty() && bytes.size <= MAX_CHUNK_BYTES && bytes.size % 2 == 0

    class JitterBuffer(private val capBytes: Int = MAX_BUFFER_BYTES) {
        private val queue = ArrayDeque<Pair<Long, ByteArray>>()
        private var buffered = 0
        private var deliveredUpTo = -1L

        var dropped = 0
            private set
        var duplicates = 0
            private set

        val size: Int get() = buffered
        val chunks: Int get() = queue.size

        /** Offers one sequenced chunk. Returns false when it was dropped or a duplicate. */
        @Synchronized fun offer(sequence: Long, bytes: ByteArray): Boolean {
            if (!validChunk(bytes) || sequence < 0) return false
            if (sequence <= deliveredUpTo || queue.any { it.first == sequence }) {
                duplicates++
                return false
            }
            while (buffered + bytes.size > capBytes && queue.isNotEmpty()) {
                val old = queue.removeFirst()
                buffered -= old.second.size
                dropped++
            }
            if (buffered + bytes.size > capBytes) {
                dropped++
                return false
            }
            queue.addLast(sequence to bytes.copyOf())
            buffered += bytes.size
            return true
        }

        /** The next chunk in sequence order, or null when the buffer is empty. */
        @Synchronized fun poll(): Pair<Long, ByteArray>? {
            val next = queue.pollFirst() ?: return null
            buffered -= next.second.size
            if (next.first > deliveredUpTo) deliveredUpTo = next.first
            return next
        }

        @Synchronized fun clear() {
            queue.clear()
            buffered = 0
        }
    }
}
