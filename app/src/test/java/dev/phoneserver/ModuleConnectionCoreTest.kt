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

    @Test fun legacyPasswordFileIsTheFallbackWhenPrimaryIsMissing() {
        val root = tmp.newFolder("alpine")
        val legacyDir = root.resolve("var/lib/examplemod").apply { mkdirs() }
        val legacy = legacyDir.resolve("password").apply { writeText("legacy-secret\n") }
        val connection = ModuleConnection("examplemod", "/var/lib/examplemod-credentials/password",
            "Default password", null, "/var/lib/examplemod/password")
        // Upgrade window: new location not written yet, old one still answers.
        assertEquals("legacy-secret", connection.password(root))
        // Once the new file exists it wins, and an invalid new file still falls back.
        val currentDir = root.resolve("var/lib/examplemod-credentials").apply { mkdirs() }
        val current = currentDir.resolve("password").apply { writeText("current-secret\n") }
        assertEquals("current-secret", connection.password(root))
        current.writeText("bad\nlines\n")
        assertEquals("legacy-secret", connection.password(root))
        legacy.delete()
        assertNull(connection.password(root))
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

