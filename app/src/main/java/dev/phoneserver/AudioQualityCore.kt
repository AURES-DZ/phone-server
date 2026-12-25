package dev.phoneserver

/**
 * Talk audio quality and transport policy (AUDIOQ-R1). Pure and Android-free.
 *
 * "Guaranteed" means the reliable transport only (ordered, no loss, higher latency).
 * The low-latency transport is UDP-style: sequenced frames with a checksum and honest
 * loss reporting - frames are validated here, delivery itself stays NOT VERIFIED.
 */
object AudioQualityCore {
    enum class Profile(val sampleRate: Int, val channels: Int, val bitrateKbps: Int, val frameMs: Int) {
        LOW(8000, 1, 128, 20),
        STANDARD(16000, 1, 256, 20),
        HIGH(44100, 1, 705, 20),
        CUSTOM(16000, 1, 256, 20),
    }

    val SUPPORTED_RATES = listOf(8000, 16000, 24000, 44100)
    const val MIN_BITRATE_KBPS = 64
    const val MAX_BITRATE_KBPS = 512

    enum class Codec { PCM16, AAC }

    enum class Transport(val wire: String, val reliable: Boolean) {
        RELIABLE("reliable", true),
        LOW_LATENCY("low-latency", false),
    }

    data class Choice(
        val profile: Profile,
        val sampleRate: Int,
        val channels: Int,
        val bitrateKbps: Int,
        val codec: Codec,
        val transport: Transport,
        val reason: String,
    )

    // Nearest supported rate; an exact tie (e.g. 12000 between 8000 and 16000)
    // resolves to the higher rate rather than list order.
    private fun clampRate(rate: Int): Int {
        var best = SUPPORTED_RATES.first()
        var bestDist = kotlin.math.abs(best - rate)
        for (r in SUPPORTED_RATES) {
            val d = kotlin.math.abs(r - rate)
            if (d < bestDist || (d == bestDist && r > best)) {
                best = r
                bestDist = d
            }
        }
        return best
    }

    /**
     * The one decision the UI and the player share. Talk is mono by definition; AAC is
     * chosen only when the encoder reports available; a delivery guarantee always wins
     * the reliable transport.
     */
    fun decide(
        profileName: String?,
        customRate: Int = 16000,
        customBitrate: Int = 256,
        aacAvailable: Boolean,
        guaranteeDelivery: Boolean,
        udpAvailable: Boolean = true,
    ): Choice {
        val profile = Profile.entries.firstOrNull { it.name.equals(profileName?.trim(), true) } ?: Profile.STANDARD
        val rate = if (profile == Profile.CUSTOM) clampRate(customRate) else profile.sampleRate
        val bitrate = if (profile == Profile.CUSTOM) customBitrate.coerceIn(MIN_BITRATE_KBPS, MAX_BITRATE_KBPS) else profile.bitrateKbps
        val codec = if (aacAvailable) Codec.AAC else Codec.PCM16
        val transport = when {
            guaranteeDelivery -> Transport.RELIABLE
            !udpAvailable -> Transport.RELIABLE
            else -> Transport.LOW_LATENCY
        }
        val reason = when {
            guaranteeDelivery -> "guaranteed delivery uses the reliable transport"
            !udpAvailable -> "low-latency transport unavailable here; reliable transport used"
            codec == Codec.PCM16 -> "AAC encoder not reported by this device; PCM16 used"
            else -> "low latency chosen; loss is reported, never hidden"
        }
        return Choice(profile, rate, 1, bitrate, codec, transport, reason)
    }

    // --- framing: seq(4 BE) + len(2 BE) + checksum(1) + payload ---------------------------

    const val HEADER_BYTES = 7
    const val MAX_FRAME_BYTES = 8192

    fun frame(sequence: Long, payload: ByteArray): ByteArray {
        require(payload.size in 1..MAX_FRAME_BYTES)
        val out = ByteArray(HEADER_BYTES + payload.size)
        val seq = sequence.coerceAtLeast(0)
        out[0] = (seq shr 24).toByte(); out[1] = (seq shr 16).toByte()
        out[2] = (seq shr 8).toByte(); out[3] = seq.toByte()
        out[4] = (payload.size shr 8).toByte(); out[5] = payload.size.toByte()
        out[6] = checksum(payload)
        payload.copyInto(out, HEADER_BYTES)
        return out
    }

    fun checksum(payload: ByteArray): Byte {
        var sum = 0
        for (b in payload) sum = (sum + (b.toInt() and 0xFF)) and 0xFF
        return sum.toByte()
    }

    data class Parsed(val sequence: Long, val payload: ByteArray)

    /** The payload when the frame is intact, or null (loss/corruption is reported, not hidden). */
    fun parse(bytes: ByteArray?): Parsed? {
        if (bytes == null || bytes.size < HEADER_BYTES + 1) return null
        val len = ((bytes[4].toInt() and 0xFF) shl 8) or (bytes[5].toInt() and 0xFF)
        if (len < 1 || len > MAX_FRAME_BYTES || bytes.size != HEADER_BYTES + len) return null
        val payload = bytes.copyOfRange(HEADER_BYTES, bytes.size)
        if (checksum(payload) != bytes[6]) return null
        val seq = ((bytes[0].toLong() and 0xFF) shl 24) or ((bytes[1].toLong() and 0xFF) shl 16) or
            ((bytes[2].toLong() and 0xFF) shl 8) or (bytes[3].toLong() and 0xFF)
        return Parsed(seq, payload)
    }
}
