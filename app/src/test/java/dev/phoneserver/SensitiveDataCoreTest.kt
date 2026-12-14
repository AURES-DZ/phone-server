package dev.phoneserver

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SensitiveDataCoreTest {
    private val secrets = listOf(
        "temporary password is provided for this session: Xk3pQ9mZ2",
        "Web UI login: admin / hd7Tq2Lw",
        "AdGuard Home login: admin / hd7Tq2Lw",
        "CalDAV/CardDAV login: alice / c4l3nd4r",
        "RPC secret: 0123abcd",
        "rpc secret 0123abcd",
    )

    @Test fun hidesGeneratedCredentialsFromLogs() {
        for (line in secrets) {
            val redacted = SensitiveDataCore.redactLog(line)
            assertFalse("not redacted: $line -> $redacted", redacted.contains("Xk3pQ9mZ2") ||
                redacted.contains("hd7Tq2Lw") || redacted.contains("c4l3nd4r") || redacted.contains("0123abcd"))
            assertTrue(redacted.contains("[hidden — use Connection details]"))
        }
    }

    @Test fun leavesOrdinaryLogLinesAlone() {
        val lines = listOf(
            "Rocket has launched from http://127.0.0.1:8000",
            "GET /api/modules 200 in 4 ms",
            "Password authentication is disabled; use a key",
            "AdGuard Home is listening on 0.0.0.0:3000",
        )
        for (line in lines) assertEquals(line, SensitiveDataCore.redactLog(line))
    }
}
