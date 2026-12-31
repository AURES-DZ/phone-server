package dev.phoneserver

import org.json.JSONArray
import org.json.JSONObject

/**
 * Pure TinyASR model-pack core (REQ-20261230-005, T1).
 *
 * Zero Android imports — pure Kotlin/JDK + org.json, unit-tested in TinyAsrCoreTest.kt.
 *
 * Three optional local model packs (Arabic, English, French). Models are NOT embedded in
 * the APK; they are downloaded on first use and verified against a pinned SHA-256 before
 * activation. Apache-2.0 license is shown before any install.
 *
 * Engine name: "tinyasr". Job kind: "asr" (reuses VoiceGatewayCore.JOB_KINDS).
 * Audio: WAV/PCM 16 kHz mono. Language tags: ar / en / fr.
 *
 * Honest status: libtinyasr Rust/NDK binding (libtinyasr.so for aarch64-linux-android via
 * cargo-ndk) is documented but NOT built or linked here — see docs/TINYASR.md. All
 * downloader/model-install logic is pure and unit-tested; real-phone model download and
 * transcription remain NOT VERIFIED.
 */
object TinyAsrCore {
    const val ENGINE = "tinyasr"
    const val KIND = "asr"

    /** License shown before installing any pack (Apache-2.0, dkaraush/tinyasr). */
    const val LICENSE = "Apache-2.0"
    const val COMMERCIAL_USE = true

    /** Pinned upstream SHA-256 per pack (placeholders pending verification against a real
     * dkaraush/tinyasr release asset). Replace with actual hashes before shipping. */
    const val SHA256_AR = "placeholder-sha256-ar"
    const val SHA256_EN = "placeholder-sha256-en"
    const val SHA256_FR = "placeholder-sha256-fr"

    const val BYTES_AR = 29_800_000L   // ~29.8 MiB Arabic pack (per owner update)
    const val BYTES_EN = 32_000_000L
    const val BYTES_FR = 31_000_000L
    const val RAM_MB_AR = 128L
    const val RAM_MB_EN = 144L
    const val RAM_MB_FR = 140L

    const val SAMPLE_RATE_HZ = 16000
    const val CHANNELS = 1

    /** One optional TinyASR pack. */
    data class Pack(
        val id: String,
        val language: String,
        val bytes: Long,
        val ramMb: Long,
        val version: String = "1",
        val sha256: String = "",
        val url: String = "",
        val installed: Boolean = false,
    ) {
        fun json(): JSONObject = JSONObject()
            .put("id", id).put("language", language).put("engine", ENGINE)
            .put("kind", KIND).put("bytes", bytes).put("ramMb", ramMb)
            .put("license", LICENSE).put("commercialUse", COMMERCIAL_USE)
            .put("version", version).put("sha256", sha256).put("installed", installed)
    }

    /** The three supported packs, default-off (not installed). Arabic is first per owner. */
    val PACKS: List<Pack> = listOf(
        Pack("tinyasr-ar", "ar", BYTES_AR, RAM_MB_AR, sha256 = SHA256_AR,
            url = "https://github.com/dkaraush/tinyasr/releases/download/v1/tinyasr-ar.bin"),
        Pack("tinyasr-en", "en", BYTES_EN, RAM_MB_EN, sha256 = SHA256_EN,
            url = "https://github.com/dkaraush/tinyasr/releases/download/v1/tinyasr-en.bin"),
        Pack("tinyasr-fr", "fr", BYTES_FR, RAM_MB_FR, sha256 = SHA256_FR,
            url = "https://github.com/dkaraush/tinyasr/releases/download/v1/tinyasr-fr.bin"),
    )

    /** Pack by id, or null. */
    fun pack(models: List<Pack>, id: String): Pack? = models.firstOrNull { it.id == id }

    /** Installed pack ids. */
    fun installed(models: List<Pack>): List<String> = models.filter { it.installed }.map { it.id }

    /**
     * Validates a downloaded pack's SHA-256 against the pinned value. Returns "" when OK
     * (or when the pinned hash is still a placeholder — caller must not treat that as
     * verified until real hashes are recorded), or a stable reason token otherwise.
     */
    fun verifySha256(pack: Pack, observed: String): String {
        val pinned = pack.sha256.trim()
        if (pinned.isEmpty() || pinned.startsWith("placeholder")) {
            return "placeholder-hash"   // not verified — do not activate
        }
        val hex = observed.trim().lowercase()
        if (!Regex("^[0-9a-f]{64}$").matches(hex)) return "bad-hex"
        if (hex != pinned.lowercase()) return "mismatch"
        return ""
    }

    /** Installs [id] after verification passes: marks installed=true unless engine busy. */
    fun install(models: List<Pack>, id: String, verified: Boolean): Pair<List<Pack>, String> {
        val m = models.firstOrNull { it.id == id } ?: return models to "unknown-pack"
        if (!verified) return models to "not-verified"
        if (models.any { it.installed && it.engine == ENGINE && it.id != id }) return models to "engine-busy"
        return models.map { if (it.id == id) it.copy(installed = true) else it } to ""
    }

    /** Removes [id] unless a job still uses it. */
    fun remove(models: List<Pack>, id: String, inUse: Boolean): Pair<List<Pack>, String> =
        if (inUse) models to "in-use"
        else models.map { if (it.id == id) it.copy(installed = false) else it } to ""

    /** Packs as JSON array (never exposes download URLs/secrets beyond URL itself). */
    fun packsJson(models: List<Pack>): JSONArray =
        JSONArray().apply { models.forEach { put(it.json()) } }

    /** Transcription result shape (pure: no audio processed here). */
    data class Transcribe(
        val text: String,
        val language: String,
        val durationSec: Double,
        val model: String,
    ) {
        fun json(): JSONObject = JSONObject()
            .put("text", text).put("language", language)
            .put("durationSec", durationSec).put("model", model)
    }
}
