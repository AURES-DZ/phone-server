package dev.phoneserver

import org.junit.Assert.*
import org.junit.Test

class BackupCoreTest {
    @Test fun manifestRoundTripsInstalledModulesAndState() {
        val entries = listOf(
            BackupCore.Entry("adguard", true),
            BackupCore.Entry("gitea", false),
            BackupCore.Entry("home-assistant", true),
        )
        val bytes = BackupCore.manifest(entries, created = 123)
        val back = BackupCore.parse(bytes)
        assertEquals(3, back.size)
        assertEquals("adguard", back[0].id); assertTrue(back[0].enabled)
        assertEquals("gitea", back[1].id); assertFalse(back[1].enabled)
        assertEquals("home-assistant", back[2].id); assertTrue(back[2].enabled)
    }

    @Test fun missingOrEmptyManifestIsAnEmptyList() {
        assertTrue(BackupCore.parse(null).isEmpty())
        assertTrue(BackupCore.parse(ByteArray(0)).isEmpty())
    }

    @Test fun malformedOrForeignManifestIsIgnoredNotFatal() {
        assertTrue(BackupCore.parse("not json".toByteArray()).isEmpty())
        assertTrue(BackupCore.parse("""{"format":999,"apps":[{"id":"x"}]}""".toByteArray()).isEmpty())
        assertTrue(BackupCore.parse("""{"format":1}""".toByteArray()).isEmpty())
    }

    @Test fun anEntryWithoutAnIdIsDropped() {
        val bytes = """{"format":1,"apps":[{"id":""},{"id":"gitea","enabled":true}]}""".toByteArray()
        val back = BackupCore.parse(bytes)
        assertEquals(1, back.size)
        assertEquals("gitea", back[0].id)
        assertTrue("a missing enabled flag defaults to on", back[0].enabled)
    }

    @Test fun theSelectionIsRecordedAndDefaultsToEverything() {
        assertEquals(BackupCore.ALL, BackupCore.selection(BackupCore.manifest(emptyList(), 0)))
        assertEquals(setOf("settings", "media"),
            BackupCore.selection(BackupCore.manifest(emptyList(), 0, setOf("settings", "media"))))
        // An older manifest without the field restores everything.
        assertEquals(BackupCore.ALL, BackupCore.selection("""{"format":2,"apps":[]}""".toByteArray()))
        // Unknown categories are ignored; an empty result means everything.
        assertEquals(BackupCore.ALL, BackupCore.selection("""{"format":2,"apps":[],"include":["nope"]}""".toByteArray()))
    }

    @Test fun vaultPayloadRoundTripsEntriesExactly() {
        val entries = listOf(
            BackupCore.VaultEntry("forgejo-admin", "forgejo", "Forgejo admin", "forgejo-admin", "s3cret-one"),
            BackupCore.VaultEntry("mariadb-root", "mariadb", "MariaDB root", "root", "pässwörd-2"),
        )
        val back = BackupCore.parseVaultPayload(BackupCore.vaultPayload(entries))
        assertEquals(2, back.size)
        assertEquals("forgejo-admin", back[0].id); assertEquals("forgejo", back[0].module)
        assertEquals("Forgejo admin", back[0].label); assertEquals("forgejo-admin", back[0].username)
        assertEquals("s3cret-one", back[0].password)
        assertEquals("mariadb-root", back[1].id); assertEquals("pässwörd-2", back[1].password)
    }

    @Test fun vaultPayloadMalformedOrForeignIsEmptyNotFatal() {
        assertTrue(BackupCore.parseVaultPayload(null).isEmpty())
        assertTrue(BackupCore.parseVaultPayload(ByteArray(0)).isEmpty())
        assertTrue(BackupCore.parseVaultPayload("not json".toByteArray()).isEmpty())
        assertTrue(BackupCore.parseVaultPayload("""{"format":2,"entries":[]}""".toByteArray()).isEmpty())
        assertTrue(BackupCore.parseVaultPayload(BackupCore.vaultPayload(emptyList())).isEmpty())
    }
}
