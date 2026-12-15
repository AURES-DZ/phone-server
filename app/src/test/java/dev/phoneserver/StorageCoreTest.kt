package dev.phoneserver

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class StorageCoreTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun readOnlyMediaIsUsable() {
        assertTrue(StorageCore.isUsableState("mounted"))
        assertTrue(StorageCore.isUsableState("mounted_ro"))
        assertFalse(StorageCore.isUsableState("unmounted"))
        assertFalse(StorageCore.isUsableState("ejecting"))
        assertFalse(StorageCore.isUsableState(null))
    }

    @Test fun usbDetectedFromDescription() {
        assertTrue(StorageCore.looksLikeUsb("USB drive"))
        assertTrue(StorageCore.looksLikeUsb("SanDisk usb"))
        assertTrue(StorageCore.looksLikeUsb("OTG storage"))
        assertFalse(StorageCore.looksLikeUsb("SD card"))
        assertFalse(StorageCore.looksLikeUsb(null))
    }

    @Test fun labels() {
        assertEquals("USB drive", StorageCore.label(null, true))
        assertEquals("USB drive", StorageCore.label("  ", true))
        assertEquals("SanDisk USB", StorageCore.label("SanDisk USB", true))
        assertEquals("USB drive (Kingston)", StorageCore.label("Kingston", true))
        assertEquals("SD card", StorageCore.label("SD card", false))
        assertEquals("Storage", StorageCore.label(null, false))
    }

    @Test fun volumeDirNames() {
        assertTrue(StorageCore.isVolumeDirName("1A2B-3C4D"))
        assertTrue(StorageCore.isVolumeDirName("0123456789AbcDeF"))
        assertTrue(StorageCore.isVolumeDirName("0123abcd-0123-4567-89ab-0123456789ab"))
        assertFalse(StorageCore.isVolumeDirName("emulated"))
        assertFalse(StorageCore.isVolumeDirName("self"))
        assertFalse(StorageCore.isVolumeDirName("1A2B-3C4D.bak"))
        assertFalse(StorageCore.isVolumeDirName("0123456789AbcDeG"))
    }

    @Test fun scanFindsOnlyVolumeFolders() {
        val s = tmp.newFolder("storage")
        File(s, "emulated").mkdir()
        File(s, "self").mkdir()
        File(s, "ABCD-1234").mkdir()
        File(s, "1111-2222").writeText("not a dir")
        assertEquals(listOf("ABCD-1234"), StorageCore.scanStorage(s).map { it.name })
    }

    @Test fun scanOfMissingDirIsEmpty() {
        assertTrue(StorageCore.scanStorage(File(tmp.root, "nope")).isEmpty())
    }

    @Test fun mergeAddsMissedDriveAndDedupes() {
        val sd = tmp.newFolder("AAAA-0001")
        val usb = tmp.newFolder("BBBB-0002")
        val declared = listOf(VolumeCandidate(sd, "SD card", true, false, false))
        val merged = StorageCore.merge(declared, listOf(sd, usb, usb))
        assertEquals(2, merged.size)
        assertEquals("SD card", merged[0].description)
        assertEquals(usb, merged[1].root)
        assertTrue(merged[1].usb && merged[1].removable && !merged[1].primary)
        assertEquals("USB drive", StorageCore.label(merged[1].description, merged[1].usb))
    }

    @Test fun mergeDedupesThroughSymlinkPaths() {
        org.junit.Assume.assumeFalse("Windows does not canonicalise symlinks in File.canonicalFile",
            System.getProperty("os.name").lowercase().startsWith("windows"))
        val real = tmp.newFolder("CCCC-0003")
        val link = File(tmp.root, "link")
        java.nio.file.Files.createSymbolicLink(link.toPath(), real.toPath())
        val declared = listOf(VolumeCandidate(real, "USB drive", true, false, true))
        assertEquals(1, StorageCore.merge(declared, listOf(link)).size)
    }

    @Test fun rawMountScanFindsExfatAndNtfsAndRejectsSymlinks() {
        val raw = tmp.newFolder("media_rw")
        val ntfs = tmp.newFolder("media_rw", "0123456789ABCDEF")
        val exfat = tmp.newFolder("media_rw", "AAAA-0001")
        tmp.newFolder("media_rw", "unmounted")
        val outside = tmp.newFolder("outside")
        if (!System.getProperty("os.name").lowercase().startsWith("windows")) {
            java.nio.file.Files.createSymbolicLink(File(raw, "BBBB-0002").toPath(), outside.toPath())
        }

        assertEquals(listOf(ntfs.canonicalFile, exfat.canonicalFile), StorageCore.scanMediaRw(raw))
        assertTrue(StorageCore.scanMediaRw(File(raw, "absent")).isEmpty())
    }

    @Test fun rawMountsOnlyFillMissingPublicVolumes() {
        val storage = tmp.newFolder("storage")
        val raw = tmp.newFolder("media_rw")
        val visible = tmp.newFolder("storage", "AAAA-0001")
        val visibleRaw = tmp.newFolder("media_rw", "aaaa-0001")
        val missingRaw = tmp.newFolder("media_rw", "BBBB-0002")
        val ntfs = tmp.newFolder("media_rw", "0123456789ABCDEF")
        val declared = listOf(VolumeCandidate(File(storage, missingRaw.name), "Samsung HDD", true, false, false))

        val merged = StorageCore.merge(declared, listOf(visible), listOf(visibleRaw, missingRaw, ntfs))

        assertEquals(listOf(missingRaw, visible, ntfs), merged.map { it.root })
        assertEquals("USB drive (Samsung HDD)", StorageCore.label(merged.first().description, merged.first().usb))
    }

    @Test fun mountInfoOnlyNamesDirectRawStorageMounts() {
        val lines = sequenceOf(
            "24 19 8:1 / /mnt/media_rw/0032-C5D5 rw,nosuid - exfat /dev/block/vold/public:8,1 rw",
            "25 19 8:2 / /mnt/media_rw/0123456789ABCDEF rw - ntfs /dev/block/vold/public:8,2 rw",
            "26 24 8:3 / /mnt/media_rw/0032-C5D5/nested rw - exfat /dev/other rw",
            "27 19 8:3 / /storage/EEEE-FFFF rw - fuse /dev/fuse rw",
            "28 19 8:4 / /mnt/media_rw/0032-C5D5 rw - exfat /dev/duplicate rw",
            "short line",
        )
        assertEquals(listOf("0032-C5D5", "0123456789ABCDEF"), StorageCore.rawMountNames(lines))
    }

    @Test fun rawMountScanProbesKnownVolumesWhenItCannotListTheParent() {
        org.junit.Assume.assumeFalse("Windows cannot make a folder unreadable for its owner",
            System.getProperty("os.name").lowercase().startsWith("windows"))
        val raw = tmp.newFolder("media_rw")
        val known = tmp.newFolder("media_rw", "0032-C5D5")
        val fromMountInfo = tmp.newFolder("media_rw", "0123456789ABCDEF")
        try {
            assertTrue(raw.setReadable(false, false))
            val names = listOf(known.name, "missing", "BBBB-0002", "../outside")
            val discovered = StorageCore.scanMediaRw(raw, names) { listOf(fromMountInfo.name) }
            assertEquals(listOf(known.canonicalFile, fromMountInfo.canonicalFile).sortedBy { it.name }, discovered)
        } finally {
            raw.setReadable(true, true)
        }
    }

    @Test fun moduleBindsPutPrimaryAtPhoneMount() {
        val binds = StorageCore.moduleBinds(listOf(
            StorageCore.Vol("/storage/emulated/0", removable = false, name = "emulated"),
            StorageCore.Vol("/storage/0032-C5D5", removable = true, name = "0032-C5D5"),
        ))
        assertEquals(
            listOf("/storage/emulated/0" to StorageCore.PHONE_MOUNT,
                "/storage/0032-C5D5" to "${StorageCore.PHONES_MOUNT}/0032-C5D5"),
            binds,
        )
    }

    @Test fun moduleBindsFallsBackToFirstVolumeWhenAllRemovable() {
        val binds = StorageCore.moduleBinds(listOf(
            StorageCore.Vol("/storage/AAAA-BBBB", removable = true, name = "AAAA-BBBB"),
        ))
        assertEquals(listOf("/storage/AAAA-BBBB" to StorageCore.PHONE_MOUNT), binds)
        assertEquals(emptyList<Pair<String, String>>(), StorageCore.moduleBinds(emptyList()))
    }

    @Test fun grantsGatePhoneVolumeBinds() {
        val vols = listOf(
            StorageCore.Vol("/storage/emulated/0", removable = false, name = "internal"),
            StorageCore.Vol("/storage/AAAA-BBBB", removable = true, name = "AAAA-BBBB"),
        )
        assertEquals(2, StorageCore.moduleBinds(vols, StorageCore.Grant.PHONE_RW).size)
        assertEquals(2, StorageCore.moduleBinds(vols, StorageCore.Grant.PHONE_RO).size)
        assertTrue(StorageCore.moduleBinds(vols, StorageCore.Grant.NONE).isEmpty())
        assertTrue(StorageCore.moduleBinds(vols, StorageCore.Grant.OWN_DATA).isEmpty())
        assertTrue(StorageCore.moduleBinds(vols, StorageCore.Grant.PROJECTS).isEmpty())
        // Undeclared/wrong-case/underscore spellings: RW is the compatibility default.
        assertEquals(StorageCore.Grant.PHONE_RW, StorageCore.parseGrant(null))
        assertEquals(StorageCore.Grant.PHONE_RW, StorageCore.parseGrant(" "))
        assertEquals(StorageCore.Grant.PHONE_RW, StorageCore.parseGrant("everything"))
        assertEquals(StorageCore.Grant.PHONE_RO, StorageCore.parseGrant("Phone_RO"))
        assertEquals(StorageCore.Grant.OWN_DATA, StorageCore.parseGrant("own_data"))
        assertEquals(StorageCore.Grant.NONE, StorageCore.parseGrant("NONE"))
    }

    @Test fun safeDirNameIsFolderSafe() {
        assertEquals("sd-card-1", StorageCore.safeDirName("SD Card 1"))
        assertEquals("0032-C5D5", StorageCore.safeDirName("0032-C5D5"))
        assertEquals("volume", StorageCore.safeDirName("///"))
        assertEquals("volume", StorageCore.safeDirName(""))
    }
}

