/**
 * JVM unit tests for the File Transfer hub core (REQ-20261230-011).
 * Zero Android imports; pure Kotlin/JDK + org.json.
 */
package dev.phoneserver

import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files
import java.security.SecureRandom

class FileTransferCoreTest {

    private val base = FileTransferSettings()

    @Test fun defaultsAreDefaultOff() {
        assertFalse(base.enabled)
        assertFalse(base.ftpEnabled)
        assertFalse(base.ftpPlainEnabled)
        assertFalse(base.webdavEnabled)
        assertTrue(base.readOnly)
        assertEquals(2121, base.ftpPort)
        assertEquals(8444, base.webdavPort)
        assertEquals("127.0.0.1", base.bindHost)
        assertTrue(FileTransferCore.validate(base).ok)
    }

    @Test fun enablingHubWithoutProtocolRejected() {
        val s = FileTransferSettings(enabled = true)
        val c = FileTransferCore.validate(s)
        assertFalse(c.ok)
        assertTrue(c.error!!.contains("protocol"))
    }

    @Test fun portsMustBeUnprivilegedAndNotReserved() {
        assertFalse(FileTransferCore.validate(base.copy(ftpPort = 21)).ok)
        assertFalse(FileTransferCore.validate(base.copy(ftpPort = 990)).ok)
        assertFalse(FileTransferCore.validate(base.copy(ftpPort = 8080)).ok)
        assertFalse(FileTransferCore.validate(base.copy(webdavPort = 443)).ok)
        assertFalse(FileTransferCore.validate(base.copy(webdavPort = 8022)).ok)
        assertFalse(FileTransferCore.validate(base.copy(webdavPort = 8443)).ok)
        assertFalse(FileTransferCore.validate(base.copy(webdavPort = 8090)).ok)
        assertTrue(FileTransferCore.validate(base.copy(ftpPort = 2121, webdavPort = 8444)).ok)
    }

    @Test fun ftpAndWebdavCannotSharePort() {
        val s = base.copy(ftpEnabled = true, webdavEnabled = true, ftpPort = 9000, webdavPort = 9000)
        assertFalse(FileTransferCore.validate(s).ok)
        val ok = s.copy(webdavPort = 9001)
        assertTrue(FileTransferCore.validate(ok).ok)
    }

    @Test fun passiveRangeValidated() {
        assertFalse(FileTransferCore.validate(base.copy(passiveMin = 500, passiveMax = 600)).ok)
        assertFalse(FileTransferCore.validate(base.copy(passiveMin = 600, passiveMax = 500)).ok)
        assertFalse(FileTransferCore.validate(base.copy(passiveMin = 40000, passiveMax = 41000)).ok)
        assertTrue(FileTransferCore.validate(base.copy(passiveMin = 50000, passiveMax = 50050)).ok)
    }

    @Test fun bindHostValidated() {
        assertTrue(FileTransferCore.validBindHost("127.0.0.1"))
        assertTrue(FileTransferCore.validBindHost("0.0.0.0"))
        assertTrue(FileTransferCore.validBindHost("192.168.1.20"))
        assertTrue(FileTransferCore.validBindHost("phone.tailnet.ts.net"))
        assertFalse(FileTransferCore.validBindHost(""))
        assertFalse(FileTransferCore.validBindHost("http://evil"))
        assertFalse(FileTransferCore.validBindHost("bad host"))
        assertFalse(FileTransferCore.validBindHost("a/b"))
    }

    @Test fun rootsValidatedAndTraversalRejected() {
        assertFalse(FileTransferCore.validate(base.copy(roots = emptyList())).ok)
        assertFalse(FileTransferCore.validate(base.copy(roots = listOf("etc"))).ok)
        assertFalse(FileTransferCore.validate(base.copy(roots = listOf(".."))).ok)
        assertFalse(FileTransferCore.validate(base.copy(roots = listOf("home", "home"))).ok)
        assertTrue(FileTransferCore.validate(base.copy(roots = listOf("home"))).ok)

        val tmp = Files.createTempDirectory("ft-root").toFile()
        try {
            val path = FileTransferCore.safeRootPath(tmp.path, "home")
            assertNotNull(path)
            assertTrue(path!!.startsWith(tmp.canonicalPath))
            assertNull(FileTransferCore.safeRootPath(tmp.path, "../etc"))
            assertNull(FileTransferCore.safeRootPath(tmp.path, "etc"))
        } finally {
            tmp.deleteRecursively()
        }
    }

    @Test fun pathInsideRootsRejectsTraversalAndSymlinkEscape() {
        val roots = listOf("/data/home", "/data/www")
        assertTrue(FileTransferCore.isPathInsideRoots("/data/home/a/b.txt", roots))
        assertTrue(FileTransferCore.isPathInsideRoots("a/b.txt", roots))
        assertFalse(FileTransferCore.isPathInsideRoots("../etc/passwd", roots))
        assertFalse(FileTransferCore.isPathInsideRoots("/data/home/../www2/x", roots))
        assertFalse(FileTransferCore.isPathInsideRoots("/data/other/x", roots))
        assertFalse(FileTransferCore.isPathInsideRoots("a\u0000b", roots))
        assertFalse(FileTransferCore.isPathInsideRoots("C:/Windows/System32", roots))
        // A symlink resolving outside the root is refused when the canonicalizer reports escape.
        val escape = FileTransferCore.isPathInsideRoots("/data/home/link", roots) { p ->
            if (p.endsWith("link")) "/etc/shadow" else p
        }
        assertFalse(escape)
        val stay = FileTransferCore.isPathInsideRoots("/data/home/ok", roots) { p ->
            if (p.endsWith("ok")) "/data/home/real-ok" else p
        }
        assertTrue(stay)
    }

    @Test fun plaintextFtpNeedsExplicitAcknowledgement() {
        val plain = base.copy(enabled = true, ftpPlainEnabled = true)
        val refused = FileTransferCore.validate(plain)
        assertFalse(refused.ok)
        assertTrue(refused.error!!.contains("acknowledgePlaintext"))
        assertTrue(FileTransferCore.validate(plain, acknowledgePlaintext = true).ok)
    }

    @Test fun usernamesValidatedAndAnonymousNeverAllowed() {
        assertNull(FileTransferCore.usernameError("owner"))
        assertNull(FileTransferCore.usernameError("desk.top-2_a"))
        assertNotNull(FileTransferCore.usernameError(""))
        assertNotNull(FileTransferCore.usernameError("has space"))
        assertNotNull(FileTransferCore.usernameError("a".repeat(33)))
        assertNotNull(FileTransferCore.usernameError("../root"))
        assertThrows(IllegalArgumentException::class.java) {
            FileTransferCore.makeUser("anonymous", "strong-password-123", false, 1L)
        }
        assertThrows(IllegalArgumentException::class.java) {
            FileTransferCore.makeUser("FTP", "strong-password-123", false, 1L)
        }
    }

    @Test fun generatedPasswordIsStrongAndUnambiguous() {
        val p = FileTransferCore.generatePassword(SecureRandom())
        assertEquals(FileTransferCore.GENERATED_PASSWORD_LENGTH, p.length)
        assertTrue(p.all { it in FileTransferCore.PASSWORD_ALPHABET })
        assertFalse(p.contains('0') || p.contains('O') || p.contains('1') || p.contains('l'))
        val q = FileTransferCore.generatePassword(SecureRandom())
        assertNotEquals(p, q)
        assertNull(FileTransferCore.passwordError(p))
        assertNotNull(FileTransferCore.passwordError("short"))
        assertNotNull(FileTransferCore.passwordError("has\u0001control"))
    }

    @Test fun pbkdf2VerifierRoundTripAndNoPlaintextInJson() {
        val password = "Correct-Horse-Battery-42"
        val user = FileTransferCore.makeUser("owner", password, readOnly = false, createdAt = 1000L)
        assertTrue(FileTransferCore.verifyPassword(user, password))
        assertFalse(FileTransferCore.verifyPassword(user, "wrong-password"))
        assertFalse(FileTransferCore.verifyPassword(user.copy(hashHex = "00".repeat(32)), password))
        assertEquals(FileTransferCore.PBKDF2_ITERATIONS, user.iterations)
        val json = FileTransferCore.usersJson(listOf(user))
        assertFalse(json.contains(password))
        assertTrue(json.contains("owner"))
        val parsed = FileTransferCore.parseUsersJson(json)
        assertEquals(1, parsed.size)
        assertTrue(FileTransferCore.verifyPassword(parsed[0], password))
        assertFalse(parsed[0].readOnly)
    }

    @Test fun endpointsReflectProtocolsAndWarnOnPlainFtp() {
        val s = base.copy(enabled = true, ftpEnabled = true, webdavEnabled = true, ftpPort = 2121, webdavPort = 8444, bindHost = "0.0.0.0")
        val eps = FileTransferCore.endpoints(s, "192.168.1.20", null, 8022)
        assertTrue(eps.any { it.protocol == "sftp" && it.url == "sftp://192.168.1.20:8022" })
        assertTrue(eps.any { it.protocol == "ftps" && it.url == "ftps://192.168.1.20:2121" && it.tls })
        assertTrue(eps.any { it.protocol == "webdav" && it.url == "https://192.168.1.20:8444" && it.tls })
        assertFalse(eps.any { it.protocol == "ftp" && it.tls })
        val plain = FileTransferCore.endpoints(s.copy(ftpEnabled = false, ftpPlainEnabled = true), "192.168.1.20", "phone.ts.net", 8022)
        val ftp = plain.first { it.protocol == "ftp" }
        assertFalse(ftp.tls)
        assertNotNull(ftp.warning)
        assertTrue(plain.any { it.url == "ftps://phone.ts.net:2121" }.not() && plain.any { it.url == "ftp://phone.ts.net:2121" })
    }

    @Test fun auditSummaryStripsControlCharactersAndKeys() {
        val line = FileTransferCore.auditSummary("FTP", "upload\n", "owner\r", "/home/a\u0000b")
        assertFalse(line.contains('\n') || line.contains('\r') || line.contains('\u0000'))
        assertTrue(line.startsWith("ftp upload user=owner"))
        assertFalse(line.contains("password"))
    }
}
