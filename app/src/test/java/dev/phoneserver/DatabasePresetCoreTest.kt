package dev.phoneserver

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DatabasePresetCoreTest {
    @Test fun mariadbPresetUsesTheInstalledPortAndPassword() {
        val p = DatabasePresetCore.preset("mariadb", "MariaDB", 3306, "s3cret")!!
        assertEquals("127.0.0.1", p.host)
        assertEquals(3306, p.port)
        assertEquals("root", p.user)
        assertTrue(p.dsn.startsWith("mysql://root:s3cret@127.0.0.1:3306/"))
    }

    @Test fun postgresPresetUsesItsOwnUserAndDatabase() {
        val p = DatabasePresetCore.preset("postgres", "PostgreSQL", 5432, "pw")!!
        assertEquals("postgres", p.user)
        assertEquals("postgres", p.database)
        assertTrue(p.dsn.startsWith("postgresql://postgres:pw@127.0.0.1:5432/postgres"))
    }

    @Test fun otherModulesAreNotDatabases() {
        assertNull(DatabasePresetCore.preset("gitea", "Gitea", 13000, "x"))
        assertNull(DatabasePresetCore.preset("memos", "Memos", 5230, "x"))
    }
}