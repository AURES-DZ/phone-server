package dev.phoneserver

import org.junit.Assert.assertEquals
import org.junit.Test
import java.net.InetAddress
import java.net.Socket
import java.util.concurrent.atomic.AtomicReference

/** A literal '+' belongs to the path (a file name), while the query keeps form-encoded '+' = space. */
class HttpPathDecodeTest {
    @Test fun plusIsKeptInThePathAndDecodedInTheQuery() {
        val seen = AtomicReference<Request>()
        val http = Http(0, bindAddress = InetAddress.getLoopbackAddress()) { r ->
            seen.set(r)
            Response(200, "ok".toByteArray(), "text/plain")
        }
        http.start()
        try {
            Socket("127.0.0.1", http.localPort).use { c ->
                c.soTimeout = 3000
                c.getOutputStream().write(
                    "GET /files/a+b.txt?q=x+y&z=%2B HTTP/1.1\r\nHost: x\r\nConnection: close\r\n\r\n".toByteArray())
                c.getInputStream().bufferedReader().readLine()
            }
            val r = seen.get() ?: throw AssertionError("handler was not called")
            assertEquals("/files/a+b.txt", r.path)
            assertEquals("x y", r.query["q"])
            assertEquals("+", r.query["z"])
        } finally {
            http.stop()
        }
    }
}
