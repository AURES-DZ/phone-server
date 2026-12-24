package dev.phoneserver

/**
 * Output-volume rules for the IPCam page (IPCAVOL-R1): named streams, a 0-100 level and
 * the index conversions. Pure and Android-free; the stream constants mirror
 * `AudioManager.STREAM_*` (3 music, 4 alarm, 5 notification, 2 ring, 1 system).
 */
object VolumeCore {
    val STREAMS: Map<String, Int> = linkedMapOf(
        "music" to 3,
        "alarm" to 4,
        "notification" to 5,
        "ring" to 2,
        "system" to 1,
    )

    /** A named stream, or null when Android/an older client sent an unknown name. */
    fun stream(name: String?): Int? = STREAMS[name?.trim()?.lowercase()]

    fun streamName(stream: Int): String = STREAMS.entries.firstOrNull { it.value == stream }?.key ?: "stream-$stream"

    fun validLevel(level: Int?): Boolean = level != null && level in 0..100

    /** 0-100 percent to a stream index. */
    fun toIndex(level: Int, max: Int): Int = if (max <= 0) 0 else max * level.coerceIn(0, 100) / 100

    /** A stream index back to 0-100 percent, or null when the device will not say. */
    fun toPercent(index: Int?, max: Int?): Int? =
        if (index == null || max == null || max <= 0) null else (index * 100 / max).coerceIn(0, 100)
}
