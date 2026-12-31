package dev.phoneserver

import org.junit.Assert.*
import org.junit.Test

class VoiceTelegramCoreTest {
    private val token = "123456789:AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"

    @Test fun allowlistParsesAndRejectsInvalidIds() {
        assertEquals(setOf("123456789", "-1001234567890", "@owner"),
            VoiceTelegramCore.parseAllowlist("123456789, -1001234567890 @owner, junk, 12;3, 99999999999999999999999"))
        assertTrue(VoiceTelegramCore.isAllowed("123456789", setOf("123456789")))
        assertFalse(VoiceTelegramCore.isAllowed("999", setOf("123456789")))
        assertFalse(VoiceTelegramCore.isAllowed("", setOf("")))
    }

    @Test fun configEnabledOnlyWithTokenAndAllowlist() {
        assertFalse(VoiceTelegramCore.Config().enabled)
        assertFalse(VoiceTelegramCore.Config(token = token).enabled)
        assertFalse(VoiceTelegramCore.Config(allowlist = setOf("1")).enabled)
        assertTrue(VoiceTelegramCore.Config(token, setOf("1")).enabled)
    }

    @Test fun statusNeverContainsToken() {
        val s = VoiceTelegramCore.statusJson(VoiceTelegramCore.Config(token, setOf("1", "2"), "fr", "tinyasr-fr", 42)).toString()
        assertFalse(s.contains(token))
        assertTrue(s.contains("\"hasToken\":true"))
        assertTrue(s.contains("\"allowedChats\":2"))
        assertTrue(s.contains("\"offset\":42"))
        assertEquals("ar", VoiceTelegramCore.statusJson(VoiceTelegramCore.Config(token, setOf("1"), "xx", "m", 0)).getString("language"))
    }

    @Test fun redactionScrubsTokenFromErrors() {
        val msg = "GET https://api.telegram.org/bot$token/getUpdates failed: $token is invalid"
        val clean = VoiceTelegramCore.redact(msg, token)
        assertFalse(clean.contains(token))
        assertFalse(clean.contains("bot$token"))
        assertEquals(msg, VoiceTelegramCore.redact(msg, ""))
    }

    @Test fun parsesVoiceNotesAndTextMessages() {
        val body = """{"ok":true,"result":[
          {"update_id":10,"message":{"chat":{"id":123456789},"voice":{"file_id":"AbC","duration":12,"mime_type":"audio/ogg"}}},
          {"update_id":11,"message":{"chat":{"id":123456789},"text":"/status"}},
          {"update_id":12,"message":{"chat":{"id":777},"voice":{"file_id":"Denied","duration":3}}},
          {"update_id":13,"message":{"chat":{"id":123456789}}},
          {"update_id":"bad"}
        ]}"""
        val list = VoiceTelegramCore.parseUpdates(body)
        assertEquals(3, list.size)
        assertTrue(list[0].isVoice)
        assertEquals("AbC", list[0].fileId)
        assertEquals(12, list[0].durationSec)
        assertEquals("123456789", list[0].chatId)
        assertNull(list[1].fileId)
        assertEquals("/status", list[1].text)
        assertEquals("777", list[2].chatId)
        // Only updates 10, 11 and 12 were kept (13 has no voice/text, "bad" is not a number),
        // so the next offset is the highest kept update_id + 1.
        assertEquals(13, VoiceTelegramCore.nextOffset(list, 0))
        assertEquals(99, VoiceTelegramCore.nextOffset(emptyList(), 99))
    }

    @Test fun malformedPayloadsFailClosed() {
        assertTrue(VoiceTelegramCore.parseUpdates("not json").isEmpty())
        assertTrue(VoiceTelegramCore.parseUpdates("{\"ok\":false,\"result\":[]}").isEmpty())
        assertTrue(VoiceTelegramCore.parseUpdates("{}").isEmpty())
        assertTrue(VoiceTelegramCore.parseUpdates("{\"ok\":true,\"result\":\"oops\"}").isEmpty())
    }

    @Test fun boundsAndMimeTypesAreEnforced() {
        assertTrue(VoiceTelegramCore.voiceTooLarge(VoiceTelegramCore.MAX_VOICE_BYTES + 1, 1))
        assertTrue(VoiceTelegramCore.voiceTooLarge(100, VoiceTelegramCore.MAX_VOICE_SECONDS + 1))
        assertFalse(VoiceTelegramCore.voiceTooLarge(VoiceTelegramCore.MAX_VOICE_BYTES, VoiceTelegramCore.MAX_VOICE_SECONDS))
        assertTrue(VoiceTelegramCore.voiceMimeAllowed("audio/ogg"))
        assertTrue(VoiceTelegramCore.voiceMimeAllowed(""))
        assertFalse(VoiceTelegramCore.voiceMimeAllowed("application/pdf"))
    }
}
