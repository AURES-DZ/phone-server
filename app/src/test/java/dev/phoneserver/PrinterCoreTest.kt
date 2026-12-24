package dev.phoneserver

import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** PRINT-R1: printer addresses, discovery merge and bounded ESC/POS payloads. */
class PrinterCoreTest {
    private fun ok(raw: String): PrinterCore.Address {
        val v = PrinterCore.parseAddress(raw)
        assertTrue("expected $raw to be valid, got $v", v is PrinterCore.Verdict.Ok)
        return (v as PrinterCore.Verdict.Ok).address
    }

    private fun bad(raw: String) {
        assertTrue("expected $raw to be refused, got ${PrinterCore.parseAddress(raw)}",
            PrinterCore.parseAddress(raw) is PrinterCore.Verdict.Bad)
    }

    @Test fun addressDefaultsToTheRawEscPosPort() {
        assertEquals(PrinterCore.Address("192.168.1.50", 9100), ok("192.168.1.50"))
        assertEquals(PrinterCore.Address("printer.local", 9100), ok("printer.local"))
    }

    @Test fun addressAcceptsAnExplicitPortAndIpv6() {
        assertEquals(PrinterCore.Address("192.168.1.50", 631), ok("192.168.1.50:631"))
        assertEquals(PrinterCore.Address("fd00::5", 515), ok("[fd00::5]:515"))
    }

    @Test fun addressRefusesPublicHostsBadPortsAndJunk() {
        bad("")
        bad("8.8.8.8:9100")
        bad("example.com")
        bad("192.168.1.50:0")
        bad("192.168.1.50:70000")
        bad("192.168.1.50:abc")
        bad("not a host")
        bad("[fd00::5")
    }

    @Test fun onlyPrivateAddressesCount() {
        for (h in listOf("10.0.0.8", "192.168.1.50", "172.20.1.1", "100.100.1.1", "127.0.0.1", "169.254.2.2", "localhost", "printer.lan", "phone.home.arpa", "myprinter", "::1", "fd00::1", "fe80::1")) {
            assertTrue(h, PrinterCore.isPrivateHost(h))
        }
        for (h in listOf("8.8.8.8", "1.1.1.1", "2001:db8::1", "example.com", "172.32.0.1", "")) {
            assertFalse(h, PrinterCore.isPrivateHost(h))
        }
    }

    @Test fun probeHostsArePrivateDedupedAndCapped() {
        val hosts = listOf("192.168.1.2", "8.8.8.8", "192.168.1.2", "printer.local") + (1..100).map { "10.0.0.$it" }
        val out = PrinterCore.probeHosts(hosts)
        assertEquals(PrinterCore.MAX_HOSTS, out.size)
        assertEquals(listOf("192.168.1.2", "printer.local"), out.take(2))
        assertFalse(out.contains("8.8.8.8"))
        assertEquals(out.distinct().size, out.size)
    }

    @Test fun bluetoothMacIsNormalizedOrRefused() {
        assertEquals("AA:BB:CC:DD:EE:FF", PrinterCore.parseMac("aa:bb:cc:dd:ee:ff"))
        assertNull(PrinterCore.parseMac("aa:bb:cc:dd:ee"))
        assertNull(PrinterCore.parseMac("not-a-mac"))
        assertNull(PrinterCore.parseMac(null))
    }

    @Test fun mergeKeepsSavedEntriesAndDedupesByAddress() {
        val saved = listOf(PrinterCore.printer("p1", "Front desk", PrinterCore.Kind.NETWORK, "192.168.1.50", 9100, PrinterCore.STATUS_SAVED))
        val found = listOf(
            PrinterCore.Printer("f1", "192.168.1.50", PrinterCore.Kind.NETWORK, "192.168.1.50", 9100, PrinterCore.STATUS_FOUND),
            PrinterCore.Printer("f2", "Office", PrinterCore.Kind.NETWORK, "192.168.1.51", 9100, PrinterCore.STATUS_FOUND),
            PrinterCore.Printer("f3", "Office again", PrinterCore.Kind.NETWORK, "192.168.1.51", 9100, PrinterCore.STATUS_FOUND),
        )
        val merged = PrinterCore.merge(saved, found)
        assertEquals(2, merged.size)
        assertEquals("Front desk", merged[0].name)
        assertEquals(PrinterCore.STATUS_FOUND, merged[0].status)
        assertTrue(merged[0].saved)
        assertEquals("Office", merged[1].name)
        assertTrue(PrinterCore.merge(emptyList(), emptyList()).isEmpty())
    }

    @Test fun printerJsonRoundTrips() {
        val p = PrinterCore.printer("p1", "Desk", PrinterCore.Kind.BLUETOOTH, "AA:BB:CC:DD:EE:FF", 1, PrinterCore.STATUS_SAVED)
        val back = PrinterCore.fromJson(p.json())
        assertEquals(p, back)
        assertNull(PrinterCore.fromJson(JSONObject().put("kind", "warp").put("address", "x")))
        assertNull(PrinterCore.fromJson(null))
    }

    @Test fun escPosStartsResetsAndEscapesControlBytes() {
        val init = PrinterCore.EscPos().init().bytes()
        assertArrayEquals(byteArrayOf(0x1B, 0x40), init)
        val text = PrinterCore.EscPos().text("hi\u001B\u001Dthere\nok").bytes()
        // ESC and GS become spaces, \n stays a line feed.
        assertArrayEquals("hi  there\nok".toByteArray(Charsets.UTF_8), text)
    }

    @Test fun escPosKeepsArabicAsUtf8AndIsHonestAboutThePrinter() {
        val text = PrinterCore.EscPos().text("مرحبا").bytes()
        assertArrayEquals("مرحبا".toByteArray(Charsets.UTF_8), text)
    }

    @Test fun escPosIsBoundedAndReportsTruncation() {
        val small = PrinterCore.EscPos(8).text("123456789012345")
        assertTrue(small.truncated)
        assertEquals(8, small.size)
        val exact = PrinterCore.EscPos(5).text("12345")
        assertFalse(exact.truncated)
        assertEquals(5, exact.size)
    }

    @Test fun escPosCommandsAndReceipt() {
        assertArrayEquals(byteArrayOf(0x0A, 0x0A), PrinterCore.EscPos().feed(2).bytes())
        assertArrayEquals(byteArrayOf(0x1B, 0x61, 0x01), PrinterCore.EscPos().align(PrinterCore.Align.CENTER).bytes())
        assertArrayEquals(byteArrayOf(0x1B, 0x45, 0x01), PrinterCore.EscPos().bold(true).bytes())
        assertArrayEquals(byteArrayOf(0x1D, 0x56, 0x00), PrinterCore.EscPos().cut().bytes())
        assertArrayEquals(byteArrayOf(0x1D, 0x56, 0x01), PrinterCore.EscPos().cut(partial = true).bytes())
        assertArrayEquals(byteArrayOf(0x1B, 0x70, 0x00, 0x19, 0xFA.toByte()), PrinterCore.EscPos().drawerKick().bytes())
        val (bytes, truncated) = PrinterCore.textReceipt("hello")
        assertFalse(truncated)
        assertArrayEquals(byteArrayOf(0x1B, 0x40) + "hello".toByteArray() + ByteArray(3) { 0x0A } + byteArrayOf(0x1D, 0x56, 0x00), bytes)
    }
}
