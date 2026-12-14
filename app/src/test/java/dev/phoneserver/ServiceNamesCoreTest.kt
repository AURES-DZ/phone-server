package dev.phoneserver

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ServiceNamesCoreTest {
    @Test fun moduleIdsBecomeReadableNames() {
        assertEquals("jellyfin.home.arpa", ServiceNamesCore.host("jellyfin"))
        assertEquals("jellyfin.home.arpa", ServiceNamesCore.host("Jellyfin"))
        assertEquals("my-app.home.arpa", ServiceNamesCore.host("My App!"))
        assertEquals("vault-warden.home.arpa", ServiceNamesCore.host("vault  warden"))
    }

    @Test fun blankAndOddIdsStillProduceAUsableName() {
        assertEquals("service.home.arpa", ServiceNamesCore.host(""))
        assertEquals("service.home.arpa", ServiceNamesCore.host("---"))
        assertTrue(ServiceNamesCore.host("a".repeat(200)).length <= 63 + 1 + "home.arpa".length)
    }

    @Test fun theUrlCarriesTheNameAndThePort() {
        val s = ServiceNamesCore.service("jellyfin", "Jellyfin", 8096)
        assertEquals("http://jellyfin.home.arpa:8096", s.url)
        assertEquals(8096, s.port)
        assertEquals("Jellyfin", s.name)
        assertEquals("http://share.home.arpa:8800/share/", ServiceNamesCore.service("share", "Direct Share", 8800, "/share/").url)
    }

    @Test fun thePhonesOwnToolsAreNamedToo() {
        val builtins = ServiceNamesCore.builtins(8800)
        assertTrue(builtins.any { it.id == "dashboard" })
        assertTrue(builtins.any { it.id == "mcp" })
        assertTrue(builtins.any { it.id == "ha" })
        assertEquals(builtins.size, builtins.map { it.host }.distinct().size)
        assertEquals("http://dashboard.home.arpa:8800", builtins.first().url)
    }
}
