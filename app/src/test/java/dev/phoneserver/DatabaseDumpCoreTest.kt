package dev.phoneserver

import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DatabaseDumpCoreTest {
    @Test fun dumpsTheKnownDatabaseModules() {
        assertTrue(DatabaseDumpCore.dumpScript("mariadb")!!.contains("mariadb-dump"))
        assertTrue(DatabaseDumpCore.dumpScript("postgres")!!.contains("pg_dumpall"))
        assertTrue(DatabaseDumpCore.restoreScript("mariadb")!!.contains("mariadb"))
        assertTrue(DatabaseDumpCore.restoreScript("postgres")!!.contains("psql"))
    }

    @Test fun otherModulesHaveNoDump() {
        assertNull(DatabaseDumpCore.dumpScript("gitea"))
        assertNull(DatabaseDumpCore.dumpScript("memos"))
        assertNull(DatabaseDumpCore.restoreScript("gitea"))
    }
}