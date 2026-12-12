package dev.phoneserver

/**
 * Pure rules for MirrorCast, the live screen mirror: quality tiers, frame sizing, the transport
 * path between the browser and the phone, and the per-session token. Android-free so the same
 * rules are unit-tested (`MirrorCoreTest`) and used by both the service and the dashboard.
 *
 * Video is a sequence of JPEG frames (one request per frame, like the camera live view) and audio
 * is raw 16-bit little-endian PCM. That works in every browser without a WebRTC dependency; the
 * dashboard page merges the audio chunks through Web Audio.
 */
object MirrorCore {
    /** Long side in pixels; the phone's real aspect ratio is preserved. */
    data class Tier(val id: String, val label: String, val longSide: Int)

    val TIERS = listOf(
        Tier("480p", "480p", 854),
        Tier("720p", "720p", 1280),
        Tier("1080p", "1080p", 1920),
    )

    val FPS = listOf(15, 24, 30)
    const val DEFAULT_TIER = "720p"
    const val DEFAULT_FPS = 24
    const val DEFAULT_JPEG = 75
    const val DEFAULT_RATE = 48000

    /** Audio sources: off, the microphone, or the phone's own playback (Android 10+). */
    val AUDIO_MODES = setOf("off", "mic", "internal")
    val SAMPLE_RATES = listOf(16000, 48000)

    /** Both are real foreground-service notifications; "quiet" only hides the text. */
    val NOTIFICATION_MODES = setOf("visible", "quiet")

    data class Options(
        val tier: String = DEFAULT_TIER,
        val fps: Int = DEFAULT_FPS,
        val jpeg: Int = DEFAULT_JPEG,
        val audio: String = "off",
        val sampleRate: Int = DEFAULT_RATE,
        val notification: String = "visible",
    ) {
        /** Clamped copy: nothing a client sends can make the encoder or the phone unsafe. */
        fun sanitized() = Options(
            tier = tier.takeIf { t -> TIERS.any { it.id == t } } ?: DEFAULT_TIER,
            fps = fps.coerceIn(FPS.first(), FPS.last()),
            jpeg = jpeg.coerceIn(40, 95),
            audio = audio.takeIf { it in AUDIO_MODES } ?: "off",
            sampleRate = sampleRate.takeIf { it in SAMPLE_RATES } ?: DEFAULT_RATE,
            notification = notification.takeIf { it in NOTIFICATION_MODES } ?: "visible",
        )
    }

    /** Even dimensions keep the JPEG encoder and the virtual display happy. */
    fun even(value: Int): Int = if (value % 2 == 0) maxOf(2, value) else maxOf(2, value - 1)

    /**
     * The virtual display size for a phone screen. Never upscales: a 1080p phone asked for 1080p
     * streams at its own resolution, and a smaller phone is not stretched.
     */
    fun targetSize(width: Int, height: Int, tier: String): Pair<Int, Int> {
        if (width <= 0 || height <= 0) return 720 to 1280
        val longSide = TIERS.firstOrNull { it.id == tier }?.longSide ?: 1280
        val scale = minOf(1.0, longSide.toDouble() / maxOf(width, height))
        return even((width * scale).toInt()) to even((height * scale).toInt())
    }

    /** bytes per 20 ms audio chunk at [sampleRate], mono 16-bit. */
    fun audioChunkBytes(sampleRate: Int): Int = even(sampleRate / 50 * 2)

    /** 100.64.0.0/10 (Tailscale IPv4) or fd7a:115c:a1e0::/48 (Tailscale IPv6). */
    fun isTailscale(address: String): Boolean {
        val ip = normalize(address)
        if (ip.startsWith("fd7a:115c:a1e0")) return true
        val parts = ip.split('.')
        if (parts.size != 4) return false
        val first = parts[0].toIntOrNull() ?: return false
        val second = parts[1].toIntOrNull() ?: return false
        return first == 100 && second in 64..127
    }

    private fun normalize(address: String): String =
        address.removePrefix("::ffff:").trim().lowercase()

    /**
     * How a client reached this phone: the phone itself, the Tailscale tailnet, the local
     * network, or an outside address through a tunnel. Shown in the MirrorCast card so the user
     * knows which route the stream is taking.
     */
    fun pathFor(remote: String): String {
        val ip = normalize(remote)
        if (ip == "127.0.0.1" || ip == "::1" || ip == "0:0:0:0:0:0:0:1" || ip.startsWith("127.")) return "phone"
        if (isTailscale(ip)) return "tailscale"
        if (isPrivate(ip) || ip.startsWith("fe80:")) return "lan"
        return "wan"
    }

    /** RFC 1918 plus carrier-grade NAT, without the Tailscale range (handled above). */
    fun isPrivate(address: String): Boolean {
        val ip = normalize(address)
        val parts = ip.split('.')
        if (parts.size == 4) {
            val a = parts[0].toIntOrNull() ?: return false
            val b = parts[1].toIntOrNull() ?: return false
            return a == 10 || (a == 192 && b == 168) || (a == 172 && b in 16..31)
        }
        return ip.startsWith("fc") || ip.startsWith("fd")
    }

    /**
     * A short-lived secret for the frame and audio endpoints. The dashboard session already
     * authenticates the page; this token keeps a leaked stream URL from working on its own and
     * makes "stop streaming" revoke access immediately.
     */
    fun newToken(random: ByteArray): String =
        random.joinToString("") { "%02x".format(it) }

    fun tokenMatches(given: String?, expected: String): Boolean {
        if (given == null || expected.isEmpty() || given.length != expected.length) return false
        var diff = 0
        for (i in expected.indices) diff = diff or (given[i].code xor expected[i].code)
        return diff == 0
    }

    /** Human label for the card, e.g. "720p · 24 fps". */
    fun describe(options: Options): String =
        "${options.tier} · ${options.fps} fps · ${if (options.audio == "off") "no audio" else "audio ${options.sampleRate / 1000} kHz"}"
}
