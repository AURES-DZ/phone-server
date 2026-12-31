package dev.phoneserver

import org.json.JSONArray
import org.json.JSONObject

/**
 * Pure logic for the optional Telegram voice-note bridge (TinyASR T4, REQ-20261230-005).
 *
 * No Android imports and no network or file I/O here: long polling, vault reads and audio
 * conversion stay in `VoiceTelegram.kt`. Every rule is unit-tested in `VoiceTelegramCoreTest`.
 *
 * Security invariants:
 * - only Chat IDs explicitly in the allowlist are processed;
 * - the bot token never appears in status JSON, logs or error strings;
 * - voice notes are size- and duration-bounded; raw audio is never logged.
 */
object VoiceTelegramCore {
    const val MAX_VOICE_BYTES = 20L * 1024 * 1024
    const val MAX_VOICE_SECONDS = 60
    const val POLL_TIMEOUT_SEC = 10
    const val MAX_UPDATES_PER_POLL = 20
    private val CHAT_ID = Regex("-?\\d{1,20}|@[A-Za-z0-9_]{4,64}")
    private val VOICE_MIME = setOf("audio/ogg", "audio/mpeg", "audio/mp4", "audio/wav", "audio/x-wav", "audio/webm")

    data class Config(
        val token: String = "",
        val allowlist: Set<String> = emptySet(),
        val language: String = "ar",
        val model: String = "tinyasr-ar",
        val offset: Long = 0,
    ) {
        val enabled: Boolean get() = token.isNotEmpty() && allowlist.isNotEmpty()
    }

    data class Incoming(
        val updateId: Long,
        val chatId: String,
        val fileId: String?,
        val durationSec: Int,
        val text: String?,
        val mimeType: String,
    ) {
        val isVoice: Boolean get() = !fileId.isNullOrEmpty()
    }

    /** Keeps only syntactically valid Chat IDs; duplicates collapse. */
    fun parseAllowlist(raw: String): Set<String> =
        raw.split(Regex("[,\\s]+")).map { it.trim() }.filter { CHAT_ID.matches(it) }.toSet()

    fun isAllowed(chatId: String, allowlist: Set<String>): Boolean =
        chatId.isNotEmpty() && chatId in allowlist

    /** Never let a bot token leak into a log line, toast or HTTP error response. */
    fun redact(message: String?, token: String): String {
        val clean = message ?: ""
        if (token.isEmpty()) return clean
        return clean.replace("bot$token", "[REDACTED]").replace(token, "[REDACTED]")
    }

    /** Parses Telegram `getUpdates` JSON. Malformed or non-OK payloads yield an empty list. */
    fun parseUpdates(body: String): List<Incoming> = try {
        val root = JSONObject(body)
        if (!root.optBoolean("ok", false) || root.isNull("result")) emptyList()
        else {
            val arr: JSONArray = root.getJSONArray("result")
            val out = ArrayList<Incoming>(arr.length())
            for (i in 0 until arr.length()) {
                val u = arr.optJSONObject(i) ?: continue
                val id = u.optLong("update_id", -1)
                if (id < 0) continue
                val msg = u.optJSONObject("message") ?: u.optJSONObject("channel_post") ?: continue
                val chat = msg.optJSONObject("chat") ?: continue
                val chatId = chat.optString("id", "").ifEmpty { chat.optString("username", "") }
                if (chatId.isEmpty()) continue
                val voice = msg.optJSONObject("voice")
                val fileId = voice?.optString("file_id", "")?.ifEmpty { null }
                val duration = voice?.optInt("duration", 0) ?: 0
                val mime = voice?.optString("mime_type", "") ?: ""
                val text = msg.optString("text", "").ifEmpty { null }
                if (fileId == null && text == null) continue
                out.add(Incoming(id, chatId, fileId, duration, text, mime))
            }
            out
        }
    } catch (e: Exception) {
        emptyList()
    }

    /** Telegram offset is the next update_id to fetch. */
    fun nextOffset(updates: List<Incoming>, previous: Long): Long =
        updates.fold(previous) { acc, u -> if (u.updateId + 1 > acc) u.updateId + 1 else acc }

    fun voiceTooLarge(bytes: Long, durationSec: Int): Boolean =
        bytes > MAX_VOICE_BYTES || durationSec > MAX_VOICE_SECONDS

    fun voiceMimeAllowed(mime: String): Boolean =
        mime.isEmpty() || mime.lowercase() in VOICE_MIME

    /** Public status for the dashboard/audit — structurally cannot contain the token. */
    fun statusJson(config: Config): JSONObject = JSONObject()
        .put("enabled", config.enabled)
        .put("hasToken", config.token.isNotEmpty())
        .put("allowedChats", config.allowlist.size)
        .put("language", config.language.takeIf { it in setOf("ar", "en", "fr") } ?: "ar")
        .put("model", config.model)
        .put("offset", config.offset)
}
