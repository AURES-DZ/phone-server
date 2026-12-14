package dev.phoneserver

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AdGuardEndpointCoreTest {
    @Test fun missingConfigFallsBackToTheFactoryPlainPort() {
        val ep = AdGuardEndpointCore.resolve(null)
        assertEquals("http", ep.scheme)
        assertEquals(3000, ep.port)
        assertNull(ep.serverName)
        assertFalse(ep.tls)
    }

    @Test fun plainHttpUsesTheAddressPort() {
        val yaml = """
            http:
              address: 0.0.0.0:3000
            tls:
              enabled: false
        """.trimIndent()
        val ep = AdGuardEndpointCore.resolve(yaml)
        assertEquals("http", ep.scheme)
        assertEquals(3000, ep.port)
    }

    /** The regression: TLS moves the admin UI to https:8443 and the plain port stops listening. */
    @Test fun tlsMovesTheAdminUiToHttps() {
        val yaml = """
            # AdGuard Home configuration
            http:
              address: 0.0.0.0:3000
            tls:
              enabled: true
              server_name: phone-server-p.tail3d28bc.ts.net
              port_https: 8443
              port_dns_over_tls: 8854
        """.trimIndent()
        val ep = AdGuardEndpointCore.resolve(yaml)
        assertEquals("https", ep.scheme)
        assertEquals(8443, ep.port)
        assertEquals("phone-server-p.tail3d28bc.ts.net", ep.serverName)
        assertTrue(ep.tls)
    }

    @Test fun customHttpsPortAndQuotedServerNameAreRead() {
        val yaml = """
            tls:
              enabled: true
              port_https: 9443
              server_name: "dns.example.org"
        """.trimIndent()
        val ep = AdGuardEndpointCore.resolve(yaml)
        assertEquals(9443, ep.port)
        assertEquals("dns.example.org", ep.serverName)
    }

    @Test fun tlsOffIgnoresTheHttpsPort() {
        val yaml = """
            http:
              address: 127.0.0.1:3080
            tls:
              port_https: 8443
              enabled: false
        """.trimIndent()
        val ep = AdGuardEndpointCore.resolve(yaml)
        assertEquals("http", ep.scheme)
        assertEquals(3080, ep.port)
        assertNull(ep.serverName)
    }

    @Test fun aHalfWrittenConfigNeverChangesTheHost() {
        val yaml = """
            tls:
              port_https: 8443
        """.trimIndent()
        val ep = AdGuardEndpointCore.resolve(yaml, "10.0.0.2")
        assertEquals("http", ep.scheme)
        assertEquals(3000, ep.port)
        assertEquals("10.0.0.2", ep.host)
        assertEquals("http://10.0.0.2:3000", ep.baseUrl)
    }

    @Test fun commentsAndUnknownKeysAreIgnored() {
        val yaml = """
            # top-level comment
            http:
              # the admin listener
              address: 0.0.0.0:3000
            tls:
              enabled: true # switched on by the TLS setup
              server_name: phone-server-p.tail3d28bc.ts.net
              port_https: 8443
        """.trimIndent()
        val ep = AdGuardEndpointCore.resolve(yaml)
        assertEquals("https://127.0.0.1:8443", ep.baseUrl)
    }
}
