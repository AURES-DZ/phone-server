package dev.phoneserver

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import org.json.JSONObject

/**
 * Phone-speaker side of push-to-talk (IPCTALK-R1): one streaming [AudioTrack] fed by
 * [TalkCore]'s bounded jitter buffer. Nothing plays unless a talk session was started
 * by an explicit press in the dashboard, and [stop] releases everything.
 */
object TalkPlayer {
    private var track: AudioTrack? = null
    private var worker: Thread? = null
    @Volatile private var playing = false
    val buffer = TalkCore.JitterBuffer()

    val running: Boolean get() = playing && track != null

    fun start(ctx: Context): JSONObject {
        if (running) return status()
        buffer.clear()
        val min = AudioTrack.getMinBufferSize(
            TalkCore.RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT,
        )
        val t = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(TalkCore.RATE)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setBufferSizeInBytes(maxOf(min, TalkCore.MAX_BUFFER_BYTES))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        track = t
        playing = true
        t.play()
        worker = Thread({
            while (playing) {
                val next = buffer.poll()
                if (next == null) {
                    Thread.sleep(10)
                } else {
                    var off = 0
                    while (off < next.second.size && playing) {
                        val n = t.write(next.second, off, next.second.size - off, AudioTrack.WRITE_BLOCKING)
                        if (n <= 0) break
                        off += n
                    }
                }
            }
        }, "ipcam-talk").apply { isDaemon = true; start() }
        return status()
    }

    fun offer(sequence: Long, bytes: ByteArray): Boolean = buffer.offer(sequence, bytes)

    fun stop() {
        playing = false
        runCatching { track?.pause(); track?.flush(); track?.release() }
        track = null
        buffer.clear()
        worker = null
    }

    fun status(): JSONObject = JSONObject()
        .put("running", running)
        .put("rate", TalkCore.RATE)
        .put("bufferedBytes", buffer.size)
        .put("dropped", buffer.dropped)
        .put("duplicates", buffer.duplicates)
}
