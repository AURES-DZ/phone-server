package dev.phoneserver

import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ModuleConnectionCoreTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun readsOnlyTheInstalledDefaultPassword() {
        val connection = ModuleConnection("phoneserver", "/var/lib/module/default-password")
        val root = tmp.newFolder("alpine")
        val dir = root.resolve("var/lib/module").apply { mkdirs() }
        val password = dir.resolve("default-password")
        assertNull(connection.password(root))
        password.writeText("0987654321abcdef\n")
        assertEquals("0987654321abcdef", connection.password(root))
        for (invalid in listOf("", "\n", "two\nlines", "trailing space ", "x".repeat(129))) {
            password.writeText(invalid)
            assertNull(connection.password(root))
        }
    }

    @Test fun readsAGeneratedUsernameAndKeepsItsLabel() {
        val root = tmp.newFolder("alpine")
        val dir = root.resolve("var/lib/stalwart").apply { mkdirs() }
        dir.resolve("admin-user").writeText("owner@example.org\n")
        dir.resolve("admin-password").writeText("s3cret-value\n")
        val connection = ModuleConnection("", "/var/lib/stalwart/admin-password",
            "Admin token", "/var/lib/stalwart/admin-user")
        assertEquals("owner@example.org", connection.resolveUsername(root))
        assertEquals("s3cret-value", connection.password(root))
        assertEquals("Admin token", connection.label)
        assertEquals("", ModuleConnection("", "/missing", "RPC secret").resolveUsername(root))
        assertEquals("Default password", ModuleConnection("admin", "/missing").label)
    }

    @Test fun pathEscapesAndNonFilesAreRejected() {
        val root = tmp.newFolder("alpine")
        val outside = tmp.newFile("outside").apply { writeText("secret") }
        val path = root.resolve("password")
        assertNull(ModuleConnection("phoneserver", "../outside").password(root))
        path.mkdir()
        assertNull(ModuleConnection("phoneserver", "/password").password(root))
        path.delete()
        if (!System.getProperty("os.name").lowercase().startsWith("windows")) {
            Files.createSymbolicLink(path.toPath(), outside.toPath())
            assertNull(ModuleConnection("phoneserver", "/password").password(root))
        }
    }
}

