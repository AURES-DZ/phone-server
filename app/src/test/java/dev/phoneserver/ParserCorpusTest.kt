package dev.phoneserver

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/**
 * Seed-corpus robustness for the pure parsers (Review 14 December: isolated fuzzing).
 * These run against crafted malformed inputs only — never against a live phone
 * (MISSION-002 protection rules outrank fuzzing). Every case must either parse to a
 * safe default or fail closed; none may throw or produce an out-of-range value.
 */
class ParserCorpusTest {

    @Test fun adGuardResolveSurvivesGarbageYaml() {
        for (bad in listOf(null, "", " ", "\n\n\n", ":::garbage\n\t- [unclosed", "http:\n  address: \"not a port\"",
            "x".repeat(100_000), "\u0000\u0001\u0002 binary-ish", "tls:\n  enabled: true\n  port_https: 99999")) {
            val e = AdGuardEndpointCore.resolve(bad)
            assertTrue("port in range for <$bad>", e.port in 1..65535)
            assertTrue(e.scheme in setOf("http", "https"))
        }
        // Out-of-range ports fall back to AdGuard's own defaults, never propagate.
        assertEquals(3000, AdGuardEndpointCore.resolve("http:\n  address: 0.0.0.0:99999").port)
        assertEquals(3000, AdGuardEndpointCore.resolve("http:\n  address: 0.0.0.0:0").port)
        assertEquals(8443, AdGuardEndpointCore.resolve("tls:\n  enabled: true\n  port_https: 70000").port)
        assertEquals(8443, AdGuardEndpointCore.resolve("tls:\n  enabled: true\n  port_https: abc").port)
    }

    @Test fun moduleOpenUrlRejectsEvilSchemesAndPorts() {
        assertEquals("http://127.0.0.1:4096",
            ModuleOpenCore.url(ModuleOpenCore.Open(scheme = "javascript"), 4096, "127.0.0.1"))
        assertEquals("http://127.0.0.1:4096",
            ModuleOpenCore.url(ModuleOpenCore.Open(scheme = "http", port = 70000), 4096, "127.0.0.1"))
        assertEquals("http://127.0.0.1:4096",
            ModuleOpenCore.url(ModuleOpenCore.Open(scheme = "http", port = 0), 4096, "127.0.0.1"))
        assertEquals("http://[::1]:4096", ModuleOpenCore.url(null, 4096, "::1"))
        assertNull(ModuleOpenCore.effective(null, "tls:\n  enabled: true"))
    }

    @Test fun credentialsEncodingNeutralizesAuthorityBreakers() {
        val url = ModuleOpenCore.withCredentials("http://127.0.0.1:4096", "opencode", "p@ss:word%\nnext")
        assertEquals(1, url.count { it == '@' }, "exactly one authority separator survives: $url")
        assertFalse(url.contains("\n"))
        assertTrue(url.contains("%40"))
        assertTrue(url.contains("%3A"))
        assertTrue(url.contains("%25"))
        assertTrue(url.contains("%0A"))
        // No scheme separator: input returned unchanged rather than mangled.
        assertEquals("127.0.0.1:4096", ModuleOpenCore.withCredentials("127.0.0.1:4096", "u", "p"))
    }

    @Test fun peerFromRejectsMalformedMembers() {
        assertNull(Peer.from(JSONObject()))
        assertNull(Peer.from(JSONObject().put("id", "not-hex").put("fingerprint", "a".repeat(64))))
        assertNull(Peer.from(JSONObject().put("id", "0123456789abcdef").put("fingerprint", "short")))
        val peer = Peer.from(JSONObject()
            .put("id", "0123456789abcdef")
            .put("fingerprint", "a".repeat(64))
            .put("address", "http://evil.test/x")
            .put("name", "  padded name \u0001 tail  "))
        assertNotNull(peer)
        assertEquals("", peer!!.address)
        assertTrue(peer.port in 1..65535)
        assertFalse(peer.name.contains("\u0001"))
    }
}
