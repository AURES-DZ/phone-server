package dev.phoneserver

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModuleReadinessCoreTest {
    private fun ev(requirements: ModuleReadinessCore.Requirements, caps: ModuleReadinessCore.Capabilities) =
        ModuleReadinessCore.evaluate(requirements, caps)

    private fun reqs(
        arches: List<String> = emptyList(),
        prerequisites: List<String> = emptyList(),
        privilege: ModuleReadinessCore.Privilege = ModuleReadinessCore.Privilege.NONE,
        needsPhoneStorage: Boolean = false,
    ) = ModuleReadinessCore.Requirements(arches, prerequisites, privilege, needsPhoneStorage)

    private fun caps(
        rootAvailable: Boolean = false,
        shizukuReady: Boolean = false,
        deviceOwner: Boolean = false,
        abiList: List<String> = emptyList(),
        installedIds: Set<String> = emptySet(),
        storageGranted: Boolean = false,
    ) = ModuleReadinessCore.Capabilities(rootAvailable, shizukuReady, deviceOwner, abiList, installedIds, storageGranted)

    // ===== ready default ====================================================================

    @Test fun nothingDeclaredAndNothingPresentIsReady() {
        val r = ev(reqs(), caps())
        assertFalse(r.blocked)
        assertEquals("", r.reason)
        assertEquals(ModuleReadinessCore.READY, r)
    }

    @Test fun wireReasonsAreThePinnedStrings() {
        assertEquals("root", ModuleReadinessCore.REASON_ROOT)
        assertEquals("shizuku", ModuleReadinessCore.REASON_SHIZUKU)
        assertEquals("abi", ModuleReadinessCore.REASON_ABI)
        assertEquals("prereq", ModuleReadinessCore.REASON_PREREQ)
        assertEquals("storage", ModuleReadinessCore.REASON_STORAGE)
        assertEquals("", ModuleReadinessCore.REASON_READY)
    }

    // ===== abi ============================================================================

    @Test fun unsupportedAbiBlocksWithAbi() {
        val r = ev(reqs(arches = listOf("arm64")), caps(abiList = listOf("x86_64")))
        assertTrue(r.blocked)
        assertEquals("abi", r.reason)
    }

    @Test fun androidAbiNamesMatchRegistryArches() {
        assertEquals(ModuleReadinessCore.READY, ev(reqs(arches = listOf("arm64")), caps(abiList = listOf("arm64-v8a"))))
        assertEquals(ModuleReadinessCore.READY, ev(reqs(arches = listOf("amd64")), caps(abiList = listOf("x86_64"))))
        assertEquals(ModuleReadinessCore.READY, ev(reqs(arches = listOf("arm64", "amd64")), caps(abiList = listOf("armeabi-v7a", "arm64-v8a"))))
        assertEquals(ModuleReadinessCore.READY, ev(reqs(arches = listOf("ARM64")), caps(abiList = listOf("aarch64"))))
    }

    @Test fun undeclaredArchesMeanAllArchitectures() {
        assertEquals(ModuleReadinessCore.READY, ev(reqs(), caps(abiList = listOf("x86"))))
        assertEquals(ModuleReadinessCore.READY, ev(reqs(arches = listOf("", "  ")), caps(abiList = listOf("x86"))))
    }

    @Test fun unknownDeviceAbisNeverBlock() {
        assertEquals(ModuleReadinessCore.READY, ev(reqs(arches = listOf("arm64")), caps(abiList = emptyList())))
        assertEquals(ModuleReadinessCore.READY, ev(reqs(arches = listOf("arm64")), caps(abiList = listOf("", " "))))
    }

    // ===== prereq =========================================================================

    @Test fun missingPrerequisiteBlocksWithPrereq() {
        val r = ev(reqs(prerequisites = listOf("jellyfin")), caps(installedIds = emptySet()))
        assertTrue(r.blocked)
        assertEquals("prereq", r.reason)
    }

    @Test fun installedPrerequisiteClearsTheBadge() {
        assertEquals(
            ModuleReadinessCore.READY,
            ev(reqs(prerequisites = listOf("jellyfin", "qbittorrent")), caps(installedIds = setOf("jellyfin", "qbittorrent"))),
        )
        val stillMissing = ev(reqs(prerequisites = listOf("jellyfin", "qbittorrent")), caps(installedIds = setOf("jellyfin")))
        assertTrue(stillMissing.blocked)
        assertEquals("prereq", stillMissing.reason)
    }

    @Test fun blankPrerequisitesDeclareNothing() {
        assertEquals(ModuleReadinessCore.READY, ev(reqs(prerequisites = listOf("", "  ")), caps()))
    }

    // ===== privilege ======================================================================

    @Test fun rootTierNeedsRootOrAShizukuShell() {
        val noTier = ev(reqs(privilege = ModuleReadinessCore.Privilege.ROOT), caps())
        assertTrue(noTier.blocked)
        assertEquals("root", noTier.reason)
        assertEquals(
            ModuleReadinessCore.READY,
            ev(reqs(privilege = ModuleReadinessCore.Privilege.ROOT), caps(rootAvailable = true)),
        )
        assertEquals(
            ModuleReadinessCore.READY,
            ev(reqs(privilege = ModuleReadinessCore.Privilege.ROOT), caps(shizukuReady = true)),
        )
    }

    @Test fun deviceOwnerSatisfiesNoShellTier() {
        val rootTier = ev(reqs(privilege = ModuleReadinessCore.Privilege.ROOT), caps(deviceOwner = true))
        assertTrue(rootTier.blocked)
        assertEquals("root", rootTier.reason)
        val shizukuTier = ev(reqs(privilege = ModuleReadinessCore.Privilege.SHIZUKU), caps(deviceOwner = true))
        assertTrue(shizukuTier.blocked)
        assertEquals("shizuku", shizukuTier.reason)
    }

    @Test fun shizukuTierNeedsShizukuSpecifically() {
        assertEquals(
            ModuleReadinessCore.READY,
            ev(reqs(privilege = ModuleReadinessCore.Privilege.SHIZUKU), caps(shizukuReady = true)),
        )
        val rooted = ev(reqs(privilege = ModuleReadinessCore.Privilege.SHIZUKU), caps(rootAvailable = true))
        assertTrue(rooted.blocked)
        assertEquals("shizuku", rooted.reason)
        val bare = ev(reqs(privilege = ModuleReadinessCore.Privilege.SHIZUKU), caps())
        assertTrue(bare.blocked)
        assertEquals("shizuku", bare.reason)
    }

    @Test fun grantingShizukuClearsPrivilegeBadgesWithoutAnUpdate() {
        val rootReq = reqs(privilege = ModuleReadinessCore.Privilege.ROOT)
        val shizukuReq = reqs(privilege = ModuleReadinessCore.Privilege.SHIZUKU)
        assertEquals("root", ev(rootReq, caps()).reason)
        assertEquals("shizuku", ev(shizukuReq, caps()).reason)
        assertEquals(ModuleReadinessCore.READY, ev(rootReq, caps(shizukuReady = true)))
        assertEquals(ModuleReadinessCore.READY, ev(shizukuReq, caps(shizukuReady = true)))
    }

    // ===== storage ========================================================================

    @Test fun declaredPhoneStorageNeedBlocksWithoutAllFilesAccess() {
        val r = ev(reqs(needsPhoneStorage = true), caps(storageGranted = false))
        assertTrue(r.blocked)
        assertEquals("storage", r.reason)
        assertEquals(ModuleReadinessCore.READY, ev(reqs(needsPhoneStorage = true), caps(storageGranted = true)))
    }

    @Test fun undeclaredStorageNeedNeverBlocks() {
        assertEquals(ModuleReadinessCore.READY, ev(reqs(), caps(storageGranted = false)))
        assertEquals(ModuleReadinessCore.READY, ev(reqs(needsPhoneStorage = false), caps(storageGranted = false)))
    }

    // ===== precedence: abi > prereq > privilege > storage =================================

    @Test fun abiBeatsPrereqPrivilegeAndStorage() {
        val allFailing = reqs(
            arches = listOf("arm64"),
            prerequisites = listOf("jellyfin"),
            privilege = ModuleReadinessCore.Privilege.ROOT,
            needsPhoneStorage = true,
        )
        val r = ev(allFailing, caps(abiList = listOf("x86_64")))
        assertTrue(r.blocked)
        assertEquals("abi", r.reason)
    }

    @Test fun prereqBeatsPrivilegeAndStorage() {
        val req = reqs(
            arches = listOf("arm64"),
            prerequisites = listOf("jellyfin"),
            privilege = ModuleReadinessCore.Privilege.ROOT,
            needsPhoneStorage = true,
        )
        val r = ev(req, caps(abiList = listOf("arm64-v8a")))
        assertTrue(r.blocked)
        assertEquals("prereq", r.reason)
    }

    @Test fun privilegeBeatsStorage() {
        val rootReq = reqs(prerequisites = listOf("jellyfin"), privilege = ModuleReadinessCore.Privilege.ROOT, needsPhoneStorage = true)
        val installed = caps(installedIds = setOf("jellyfin"))
        assertEquals("root", ev(rootReq, installed).reason)
        val shizukuReq = reqs(prerequisites = listOf("jellyfin"), privilege = ModuleReadinessCore.Privilege.SHIZUKU, needsPhoneStorage = true)
        assertEquals("shizuku", ev(shizukuReq, installed).reason)
    }

    @Test fun storageIsTheLastBlockBeforeReady() {
        val req = reqs(
            arches = listOf("arm64"),
            prerequisites = listOf("jellyfin"),
            privilege = ModuleReadinessCore.Privilege.SHIZUKU,
            needsPhoneStorage = true,
        )
        val almost = caps(shizukuReady = true, abiList = listOf("arm64-v8a"), installedIds = setOf("jellyfin"))
        assertEquals("storage", ev(req, almost).reason)
        assertEquals(ModuleReadinessCore.READY, ev(req, almost.copy(storageGranted = true)))
    }

    // ===== installed vs catalog: the core is conditions only ==============================

    @Test fun theEntrysOwnInstalledStateChangesNothing() {
        // No prereq declared: listing the entry itself among the installed ids (installed
        // card) vs not listing it (catalog card) yields the same ready verdict.
        val plain = reqs()
        assertEquals(ev(plain, caps(installedIds = emptySet())), ev(plain, caps(installedIds = setOf("anything"))))

        // Conditions unmet: an installed entry whose prerequisite vanished reports the same
        // blocked readiness as its catalog card; the core has no installed-self input.
        val needy = reqs(prerequisites = listOf("jellyfin"))
        assertEquals("prereq", ev(needy, caps(installedIds = emptySet())).reason)
        assertEquals("prereq", ev(needy, caps(installedIds = setOf("qbittorrent"))).reason)
        assertEquals(ModuleReadinessCore.READY, ev(needy, caps(installedIds = setOf("jellyfin"))))
    }

    // ===== parsers: unknown parses to absent, never to a block ============================

    @Test fun privilegeParserToleratesCaseAndSeparators() {
        assertEquals(ModuleReadinessCore.Privilege.ROOT, ModuleReadinessCore.parsePrivilege("root"))
        assertEquals(ModuleReadinessCore.Privilege.ROOT, ModuleReadinessCore.parsePrivilege(" ROOT "))
        assertEquals(ModuleReadinessCore.Privilege.ROOT, ModuleReadinessCore.parsePrivilege("root-or-shizuku"))
        assertEquals(ModuleReadinessCore.Privilege.ROOT, ModuleReadinessCore.parsePrivilege("root_or_shizuku"))
        assertEquals(ModuleReadinessCore.Privilege.ROOT, ModuleReadinessCore.parsePrivilege("root/shizuku"))
        assertEquals(ModuleReadinessCore.Privilege.ROOT, ModuleReadinessCore.parsePrivilege("root or shizuku"))
        assertEquals(ModuleReadinessCore.Privilege.SHIZUKU, ModuleReadinessCore.parsePrivilege("shizuku"))
        assertEquals(ModuleReadinessCore.Privilege.SHIZUKU, ModuleReadinessCore.parsePrivilege(" Shizuku "))
    }

    @Test fun privilegeParserTreatsUnknownAsAbsent() {
        assertEquals(ModuleReadinessCore.Privilege.NONE, ModuleReadinessCore.parsePrivilege(null))
        assertEquals(ModuleReadinessCore.Privilege.NONE, ModuleReadinessCore.parsePrivilege(""))
        assertEquals(ModuleReadinessCore.Privilege.NONE, ModuleReadinessCore.parsePrivilege("none"))
        assertEquals(ModuleReadinessCore.Privilege.NONE, ModuleReadinessCore.parsePrivilege("owner"))
        assertEquals(ModuleReadinessCore.Privilege.NONE, ModuleReadinessCore.parsePrivilege("bogus"))
        assertEquals(ModuleReadinessCore.READY, ev(reqs(privilege = ModuleReadinessCore.parsePrivilege("bogus")), caps()))
    }

    @Test fun archParserNormalizesAndDeduplicates() {
        assertEquals(listOf("arm64", "amd64"), ModuleReadinessCore.parseArches(listOf("arm64-v8a", " x86_64 ", "arm64", "")))
        assertEquals(emptyList<String>(), ModuleReadinessCore.parseArches(null))
        assertEquals(emptyList<String>(), ModuleReadinessCore.parseArches(emptyList()))
    }

    @Test fun prereqParserTrimsBlanksAndDuplicates() {
        assertEquals(listOf("jellyfin", "qbittorrent"), ModuleReadinessCore.parsePrerequisites(listOf(" jellyfin ", "", "jellyfin", "qbittorrent")))
        assertEquals(emptyList<String>(), ModuleReadinessCore.parsePrerequisites(null))
    }

    @Test fun phoneStorageParserAcceptsOnlyDeclaredNeeds() {
        assertTrue(ModuleReadinessCore.parseNeedsPhoneStorage("true"))
        assertTrue(ModuleReadinessCore.parseNeedsPhoneStorage("required"))
        assertTrue(ModuleReadinessCore.parseNeedsPhoneStorage("phone"))
        assertTrue(ModuleReadinessCore.parseNeedsPhoneStorage("phone-ro"))
        assertTrue(ModuleReadinessCore.parseNeedsPhoneStorage("PHONE_RW"))
        assertFalse(ModuleReadinessCore.parseNeedsPhoneStorage(null))
        assertFalse(ModuleReadinessCore.parseNeedsPhoneStorage(""))
        assertFalse(ModuleReadinessCore.parseNeedsPhoneStorage("false"))
        assertFalse(ModuleReadinessCore.parseNeedsPhoneStorage("none"))
        assertFalse(ModuleReadinessCore.parseNeedsPhoneStorage("bogus"))
    }

    @Test fun archNormalizationCoversAndroidAndRegistryNames() {
        assertEquals("arm64", ModuleReadinessCore.normalizeArch("arm64-v8a"))
        assertEquals("arm64", ModuleReadinessCore.normalizeArch("AARCH64"))
        assertEquals("arm", ModuleReadinessCore.normalizeArch("armeabi-v7a"))
        assertEquals("amd64", ModuleReadinessCore.normalizeArch("x86_64"))
        assertEquals("amd64", ModuleReadinessCore.normalizeArch("amd64"))
        assertEquals("x86", ModuleReadinessCore.normalizeArch("x86"))
        assertEquals("", ModuleReadinessCore.normalizeArch(null))
        assertEquals("", ModuleReadinessCore.normalizeArch("  "))
    }

    // ===== Apps.parse requirement fields (wave 17): tolerant adapter over the parsers above =====

    private fun requirementEntry(extra: String) = Apps.parse(
        """[{"id": "custom", "name": "Custom", "description": "d", "port": 8000,
             "install": "true", "run": [], $extra}]""",
    ).single()

    @Test fun appsParseReadsDeclaredRequirementFields() {
        val app = requirementEntry(
            """"minPrivilege": "root-or-shizuku", "prerequisites": [" jellyfin ", "jellyfin", "", 42],
                "needsPhoneStorage": true""",
        )
        assertEquals("root", app.minPrivilege)
        assertEquals(listOf("jellyfin"), app.prerequisites)
        assertEquals("true", app.needsPhoneStorage)
        assertEquals(ModuleReadinessCore.Privilege.ROOT, ModuleReadinessCore.parsePrivilege(app.minPrivilege))
        assertTrue(ModuleReadinessCore.parseNeedsPhoneStorage(app.needsPhoneStorage))
    }

    @Test fun appsParseTreatsUnknownRequirementValuesAsAbsent() {
        val app = requirementEntry(
            """"minPrivilege": "owner", "prerequisites": "jellyfin", "needsPhoneStorage": "bogus", "openable": false""",
        )
        org.junit.Assert.assertNull(app.minPrivilege)
        assertEquals(emptyList<String>(), app.prerequisites)
        org.junit.Assert.assertNull(app.needsPhoneStorage)
    }

    @Test fun appsParseTreatsUndeclaredRequirementsAsAbsent() {
        val app = requirementEntry(""""openable": false""")
        org.junit.Assert.assertNull(app.minPrivilege)
        assertEquals(emptyList<String>(), app.prerequisites)
        org.junit.Assert.assertNull(app.needsPhoneStorage)
    }
}
