package dev.phoneserver

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.Socket

/** The dashboard page and its scripts compress on the wire; small bodies and streams do not. */
class HttpCompressionTest {
    private fun headers(port: Int, acceptEncoding: String): List<String> = Socket("127.0.0.1", port).use { c ->
        c.soTimeout = 3000
        val extra = if (acceptEncoding.isEmpty()) "" else "Accept-Encoding: $acceptEncoding\r\n"
        c.getOutputStream().write("GET / HTTP/1.1\r\nHost: x\r\n${extra}Connection: close\r\n\r\n".toByteArray())
        val reader = c.getInputStream().bufferedReader()
        val out = mutableListOf<String>()
        while (true) {
            val line = reader.readLine() ?: break
            if (line.isEmpty()) break
            out.add(line)
        }
        out
    }

    private fun headerValue(lines: List<String>, name: String): String? =
        lines.firstOrNull { it.startsWith("$name:", ignoreCase = true) }?.substringAfter(':')?.trim()

    @Test fun gzipsLargeTextWhenTheClientAsks() {
        val body = "a".repeat(20_000)
        val http = Http(0, bindAddress = InetAddress.getLoopbackAddress()) {
            Response(200, body.toByteArray(), "text/html; charset=utf-8")
        }
        http.start()
        try {
            val gz = headers(http.localPort, "gzip, deflate")
            assertTrue("gzip should be advertised", gz.any { it.equals("Content-Encoding: gzip", ignoreCase = true) })
            val length = headerValue(gz, "Content-Length")?.toIntOrNull() ?: -1
            assertTrue("a 20 KB page must shrink on the wire (was $length)", length in 1 until 5_000)
            val plain = headers(http.localPort, "")
            assertFalse("no gzip without Accept-Encoding", plain.any { it.startsWith("Content-Encoding", ignoreCase = true) })
        } finally {
            http.stop()
        }
    }

    @Test fun leavesSmallBodiesUncompressed() {
        val http = Http(0, bindAddress = InetAddress.getLoopbackAddress()) {
            Response(200, "ok".toByteArray(), "text/plain")
        }
        http.start()
        try {
            val lines = headers(http.localPort, "gzip")
            assertFalse(lines.any { it.startsWith("Content-Encoding", ignoreCase = true) })
        } finally {
            http.stop()
        }
    }
}
