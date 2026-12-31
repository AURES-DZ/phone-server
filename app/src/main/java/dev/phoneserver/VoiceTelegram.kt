package dev.phoneserver

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Telegram voice-note bridge (TinyASR T4, REQ-20261230-005) — optional, off until the owner
 * configures a bot token and an explicit Chat ID allowlist.
 *
 * Long polling (`getUpdates`, no public webhook) → allowlist check → voice note download →
 * WAV passthrough to [VoiceGateway.transcribe] → text reply to the same chat. Opus/OGG notes
 * need on-device decoding, which is NOT VERIFIED together with the NDK binding (T2 gap): they
 * fail closed with an honest reply and an audit line instead of a fake transcript.
 *
 * The bot token is stored only as a Keystore-encrypted blob (same pattern as
 * NotificationInbox) in this subsystem's own prefs, and structurally never appears in status
 * JSON, logs or replies ([VoiceTelegramCore.redact] scrubs it from every error string).
 */
class VoiceTelegram(internal val ctx: Context, private val gateway: VoiceGateway) {
    private val prefs: SharedPreferences = ctx.getSharedPreferences("voice_telegram", Context.MODE_PRIVATE)
    private val routinesPrefs: SharedPreferences = ctx.getSharedPreferences("routines", Context.MODE_PRIVATE)
    private val running = AtomicBoolean(false)
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "voice-telegram").apply { isDaemon = true } }
    private val auditFile = File(ctx.filesDir, "logs/voice-telegram.jsonl")

    companion object {
        private const val TAG = "VoiceTelegram"
        private const val KEY_TOKEN_BLOB = "token_blob"
        private const val KEY_ALLOWLIST = "allowlist"
        private const val KEY_LANGUAGE = "language"
        private const val KEY_MODEL = "model"
        private const val KEY_OFFSET = "offset"
        private const val API = "https://api.telegram.org"
    }

    /** Current configuration; the token itself is never exposed. */
    fun config(): VoiceTelegramCore.Config {
        val token = token()
        return VoiceTelegramCore.Config(
            token = token,
            allowlist = VoiceTelegramCore.parseAllowlist(prefs.getString(KEY_ALLOWLIST, "").orEmpty()),
            language = prefs.getString(KEY_LANGUAGE, "ar").orEmpty().takeIf { it in setOf("ar", "en", "fr") } ?: "ar",
            model = prefs.getString(KEY_MODEL, "tinyasr-ar").orEmpty().ifEmpty { "tinyasr-ar" },
            offset = prefs.getLong(KEY_OFFSET, 0),
        )
    }

    private fun token(): String {
        val blob = prefs.getString(KEY_TOKEN_BLOB, "").orEmpty()
        if (blob.isNotBlank()) {
            val plain = runCatching { CredentialVault(ctx).decryptBlob(blob) }.getOrNull()
            if (!plain.isNullOrEmpty()) return plain
        }
        // Fall back to the bot the owner already configured for routine notifications.
        return routinesPrefs.getString("telegram_token", "").orEmpty()
    }

    /** Persists settings; a blank/absent token keeps the stored one. Returns the public status. */
    fun save(body: JSONObject): JSONObject {
        val e = prefs.edit()
        body.optString("allowlist").takeIf { body.has("allowlist") }?.let {
            e.putString(KEY_ALLOWLIST, VoiceTelegramCore.parseAllowlist(it).joinToString(","))
        }
        body.optString("language").takeIf { it in setOf("ar", "en", "fr") }?.let { e.putString(KEY_LANGUAGE, it) }
        body.optString("model").takeIf { it.isNotBlank() }?.let { e.putString(KEY_MODEL, it.trim()) }
        val token = body.optString("token").trim()
        if (token.isNotEmpty()) {
            if (!Regex("\\d{5,15}:[A-Za-z0-9_-]{20,64}").matches(token))
                return JSONObject().put("ok", false).put("error", "That bot token doesn't look right")
            val blob = runCatching { CredentialVault(ctx).encryptBlob(token) }.getOrNull()
            if (blob == null) return JSONObject().put("ok", false).put("error", "Keystore unavailable; token not stored")
            e.putString(KEY_TOKEN_BLOB, blob)
        }
        e.apply()
        return JSONObject().put("ok", true).put("status", status())
    }

    fun status(): JSONObject = VoiceTelegramCore.statusJson(config())
        .put("running", running.get())
        .put("hint", if (config().allowlist.isEmpty()) "allowlist-empty" else "")

    private fun audit(event: String, chatId: String, detail: String) {
        runCatching {
            auditFile.parentFile?.mkdirs()
            val line = JSONObject()
                .put("at", System.currentTimeMillis()).put("event", event)
                .put("chat", chatId).put("detail", VoiceTelegramCore.redact(detail, token()).take(200))
            auditFile.appendText(line.toString() + "\n")
        }
    }

    fun start() {
        if (!running.compareAndSet(false, true)) return
        worker.execute { pollLoop() }
    }

    fun stop() {
        running.set(false)
        worker.shutdownNow()
    }

    private fun pollLoop() {
        while (running.get()) {
            val cfg = config()
            if (!cfg.enabled) { Thread.sleep(5_000); continue }
            try {
                val q = "offset=${cfg.offset}&timeout=${VoiceTelegramCore.POLL_TIMEOUT_SEC}&limit=${VoiceTelegramCore.MAX_UPDATES_PER_POLL}&allowed_updates=%5B%22message%22%5D"
                val updates = VoiceTelegramCore.parseUpdates(call(cfg.token, "getUpdates?$q", null, 25_000))
                for (u in updates.take(VoiceTelegramCore.MAX_UPDATES_PER_POLL)) handle(cfg, u)
                val next = VoiceTelegramCore.nextOffset(updates, cfg.offset)
                if (next != cfg.offset) prefs.edit().putLong(KEY_OFFSET, next).apply()
            } catch (e: InterruptedException) {
                break
            } catch (e: Exception) {
                Log.w(TAG, "poll failed: " + VoiceTelegramCore.redact(e.message, cfg.token))
                audit("poll-error", "", e.javaClass.simpleName)
                Thread.sleep(5_000)
            }
        }
    }

    private fun handle(cfg: VoiceTelegramCore.Config, u: VoiceTelegramCore.Incoming) {
        if (!VoiceTelegramCore.isAllowed(u.chatId, cfg.allowlist)) {
            audit("rejected-chat", u.chatId, "not in allowlist")
            return
        }
        val text = u.text?.trim().orEmpty()
        if (text == "/status") {
            send(cfg, u.chatId, "Voice bridge: enabled=${cfg.enabled}, language=${cfg.language}, model=${cfg.model}. Send a voice note to transcribe.")
            audit("status", u.chatId, "ok")
            return
        }
        val fileId = u.fileId ?: run {
            if (text.isNotEmpty()) send(cfg, u.chatId, "Send a voice note and I will transcribe it on this phone.")
            return
        }
        if (!VoiceTelegramCore.voiceMimeAllowed(u.mimeType) || VoiceTelegramCore.voiceTooLarge(0L, u.durationSec)) {
            send(cfg, u.chatId, "That voice note is too long or in an unsupported format.")
            audit("rejected-voice", u.chatId, "duration=${u.durationSec} mime=${u.mimeType}")
            return
        }
        try {
            val info = JSONObject(call(cfg.token, "getFile?file_id=${URLEncoder.encode(fileId, "UTF-8")}", null, 15_000))
            val path = info.optJSONObject("result")?.optString("file_path", "").orEmpty()
            if (path.isEmpty()) throw IOException("getFile returned no path")
            val audio = download(cfg.token, path)
            if (VoiceTelegramCore.voiceTooLarge(audio.length().toLong(), u.durationSec)) {
                audio.delete()
                send(cfg, u.chatId, "That voice note is too large.")
                audit("rejected-voice", u.chatId, "bytes=${audio.length()}")
                return
            }
            val isWav = u.mimeType.contains("wav", ignoreCase = true) || audio.name.endsWith(".wav")
            if (!isWav) {
                val bytes = audio.length()
                audio.delete()
                send(cfg, u.chatId, "Voice-note decoding (Opus/OGG) is not verified on this device yet — NOT VERIFIED. The dashboard WAV path works by design.")
                audit("decode-pending", u.chatId, "mime=${u.mimeType} bytes=$bytes")
                return
            }
            val job = gateway.transcribe(audio, cfg.language, cfg.model)
            val reply = awaitTranscript(cfg, job.id)
            send(cfg, u.chatId, reply)
            audit("transcribed", u.chatId, "job=${job.id}")
        } catch (e: Exception) {
            audit("voice-error", u.chatId, e.javaClass.simpleName)
            sendQuiet(cfg, u.chatId, "Transcription failed: " + VoiceTelegramCore.redact(e.message, cfg.token).take(200))
        }
    }

    /** Polls the gateway job briefly; the placeholder engine answers NOT VERIFIED on device. */
    private fun awaitTranscript(cfg: VoiceTelegramCore.Config, jobId: String): String {
        val deadline = System.currentTimeMillis() + 60_000
        while (System.currentTimeMillis() < deadline) {
            val job = gateway.jobStatus(jobId) ?: break
            val text = job.checkpoint?.optString("text", "").orEmpty()
            if (text.isNotEmpty()) return text.take(4000)
            if (job.terminal) return "No transcript returned${job.error?.let { ": $it" } ?: ""}"
            Thread.sleep(600)
        }
        return "Transcription is still running; check the dashboard Voice tab."
    }

    private fun sendQuiet(cfg: VoiceTelegramCore.Config, chatId: String, text: String) {
        runCatching { send(cfg, chatId, text) }
    }

    private fun send(cfg: VoiceTelegramCore.Config, chatId: String, text: String) {
        val payload = JSONObject().put("chat_id", chatId).put("text", text.take(4000))
        call(cfg.token, "sendMessage", payload.toString().toByteArray(Charsets.UTF_8), 15_000)
    }

    private fun download(token: String, filePath: String): File {
        val conn = (URL("$API/file/bot$token/$filePath").openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000; readTimeout = 60_000
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw IOException("HTTP $code")
            val ext = filePath.substringAfterLast('.', "bin").take(8)
            val out = File(ctx.cacheDir, "tgvoice-${System.currentTimeMillis()}.$ext")
            conn.inputStream.use { input -> out.outputStream().use { input.copyTo(it) } }
            return out
        } finally { conn.disconnect() }
    }

    /** Telegram Bot API call; returns the body. The token is scrubbed from any failure. */
    private fun call(token: String, method: String, body: ByteArray?, readTimeoutMs: Int): String {
        val conn = (URL("$API/bot$token/$method").openConnection() as HttpURLConnection).apply {
            requestMethod = if (body == null) "GET" else "POST"
            connectTimeout = 15_000; readTimeout = readTimeoutMs
            if (body != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                setFixedLengthStreamingMode(body.size)
            }
        }
        try {
            if (body != null) conn.outputStream.use { it.write(body) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.use { it.readBytes().toString(Charsets.UTF_8) } ?: ""
            if (code !in 200..299) throw IOException("HTTP $code: " + VoiceTelegramCore.redact(text, token).take(200))
            return text
        } catch (e: IOException) {
            throw IOException(VoiceTelegramCore.redact(e.message, token))
        } finally { conn.disconnect() }
    }
}

/** Routes under /api/ai/voice/telegram/ (dispatched before the generic voice branch). */
object VoiceTelegramRoutes {
    fun handle(r: Request, seg: List<String>, bridge: VoiceTelegram): Response? {
        if (!AiConfig(bridge.ctx).enabled) return Response.error(409, "Turn on AI first")
        return when {
            r.method == "GET" && seg.isEmpty() -> Response.json(bridge.status())
            r.method == "POST" && seg == listOf("settings") -> {
                val saved = bridge.save(r.json())
                if (saved.optBoolean("ok")) Response.json(saved) else Response.error(400, saved.optString("error", "Invalid settings"))
            }
            else -> null
        }
    }
}
