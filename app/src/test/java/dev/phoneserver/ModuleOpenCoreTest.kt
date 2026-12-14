package dev.phoneserver

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

/** The module "Open" URL: plain by default, TLS-aware for AdGuard (IR-003 / FINDING-004). */
class ModuleOpenCoreTest {

    private val tlsYaml = """
        http:
          address: 0.0.0.0:3000
        tls:
          enabled: true
          server_name: phone-server-p.tail3d28bc.ts.net
          port_https: 8443
    """.trimIndent()

    private val plainYaml = """
        http:
          address: 0.0.0.0:3000
        tls:
          enabled: false
    """.trimIndent()

    @Test
    fun aModuleWithoutAnOpenBlockKeepsThePlainPortRule() {
        assertEquals("http://phone:8080", ModuleOpenCore.url(null, 8080, "phone"))
    }

    @Test
    fun anExplicitOpenBlockWins() {
        val open = ModuleOpenCore.Open(scheme = "https", port = 9443, host = "nas")
        assertEquals("https://nas:9443", ModuleOpenCore.url(open, 8080, "phone"))
    }

    @Test
    fun autoFollowsTheModuleConfigWhenTlsIsOn() {
        val spec = ModuleOpenCore.effective(
            ModuleOpenCore.Open(scheme = "auto", port = 3000, host = "tailnet"), tlsYaml,
        )!!
        assertEquals("https", spec.scheme)
        assertEquals(8443, spec.port)
    }

    @Test
    fun autoKeepsPlainHttpWhenTlsIsOff() {
        val spec = ModuleOpenCore.effective(
            ModuleOpenCore.Open(scheme = "auto", port = 3000, host = "tailnet"), plainYaml,
        )!!
        assertEquals("http", spec.scheme)
        assertEquals(3000, spec.port)
    }

    @Test
    fun autoFallsBackToDefaultsWithoutAConfig() {
        val spec = ModuleOpenCore.effective(ModuleOpenCore.Open(scheme = "auto"), null)!!
        assertEquals("http", spec.scheme)
        assertEquals(3000, spec.port)
    }

    @Test
    fun aNonAutoSchemeIgnoresTheModuleConfig() {
        val spec = ModuleOpenCore.effective(ModuleOpenCore.Open(scheme = "https", port = 8443), tlsYaml)!!
        assertEquals("https", spec.scheme)
        assertEquals(8443, spec.port)
    }

    @Test
    fun theTailnetSentinelBecomesTheMagicDnsName() {
        val open = ModuleOpenCore.Open(scheme = "https", port = 8443, host = "tailnet")
        assertEquals(
            "https://phone-server-p.tail3d28bc.ts.net:8443",
            ModuleOpenCore.url(open, 3000, "127.0.0.1", "phone-server-p.tail3d28bc.ts.net."),
        )
    }

    @Test
    fun theTailnetSentinelFallsBackToTheCurrentHost() {
        val open = ModuleOpenCore.Open(scheme = "https", port = 8443, host = "tailnet")
        assertEquals("https://127.0.0.1:8443", ModuleOpenCore.url(open, 3000, "127.0.0.1", null))
    }

    @Test
    fun ipv6HostsAreBracketed() {
        assertEquals("[fd7a::1]", ModuleOpenCore.bracket("fd7a::1"))
        assertEquals("[fd7a::1]", ModuleOpenCore.bracket("[fd7a::1]"))
        assertEquals("100.85.86.118", ModuleOpenCore.bracket("100.85.86.118"))
    }

    @Test
    fun anOutOfRangePortFallsBack() {
        val open = ModuleOpenCore.Open(scheme = "https", port = 0)
        assertEquals("https://phone:8080", ModuleOpenCore.url(open, 8080, "phone"))
    }

    @Test
    fun unknownSchemesFallBackToHttp() {
        val open = ModuleOpenCore.Open(scheme = "gopher", port = 70)
        assertEquals("http://phone:70", ModuleOpenCore.url(open, 8080, "phone"))
    }

    @Test
    fun aBasicModuleGetsItsAccountInTheUrl() {
        assertEquals(
            "http://opencode:1e3411027d973907fb7a9656ed4e394a@100.109.146.1:4096",
            ModuleOpenCore.withCredentials(
                "http://100.109.146.1:4096", "opencode", "1e3411027d973907fb7a9656ed4e394a",
            ),
        )
    }

    @Test
    fun userinfoMetacharactersArePercentEncoded() {
        assertEquals(
            "https://a%40b:p%3Aq%25r%2Fs@phone:8443/",
            ModuleOpenCore.withCredentials("https://phone:8443/", "a@b", "p:q%r/s"),
        )
    }

    @Test
    fun credentialsAreNotAddedToAMalformedUrl() {
        assertEquals("phone:4096", ModuleOpenCore.withCredentials("phone:4096", "u", "p"))
    }
}
