package dev.phoneserver

import org.junit.Assert.*
import org.junit.Test

class ProjectsCoreTest {
    @Test fun relativePathsAreNormalized() {
        assertEquals("", ProjectsCore.safeRelative(""))
        assertEquals("", ProjectsCore.safeRelative(" / "))
        assertEquals("a/b", ProjectsCore.safeRelative(" /a/b/ "))
        assertEquals("src/main/App.kt", ProjectsCore.safeRelative("src\\main\\App.kt"))
    }

    @Test fun traversalAndEmptySegmentsAreRejected() {
        for (bad in listOf("..", "../x", "a/../../b", "a//b", "a/./b", "a/\u0000b")) {
            assertNull(bad, ProjectsCore.safeRelative(bad))
        }
    }

    @Test fun projectNamesAreRestricted() {
        assertTrue(ProjectsCore.safeProject("my-app_1"))
        assertTrue(ProjectsCore.safeProject("app.v2"))
        for (bad in listOf("", ".", "..", "a/b", "a b", "a\\b", "x".repeat(65))) {
            assertFalse(bad, ProjectsCore.safeProject(bad))
        }
    }

    @Test fun aProjectMustStayUnderItsWorkspaceBase() {
        val base = "/data/user/0/dev.phoneserver/files/home/projects"
        // The project's own folder and anything below it are inside.
        assertTrue(ProjectsCore.within(base, base))
        assertTrue(ProjectsCore.within(base, "$base/app/README.md"))
        assertTrue(ProjectsCore.within(base, "$base/app.v2/src/Main.kt"))
    }

    @Test fun aSymlinkedProjectThatResolvesOutsideIsRejected() {
        val base = "/data/user/0/dev.phoneserver/files/home/projects"
        // A symlink at projects/diag -> /data would canonicalize here.
        assertFalse(ProjectsCore.within(base, "/data"))
        assertFalse(ProjectsCore.within(base, "/data/local/tmp/secret"))
        // A sibling whose name only shares the prefix is not inside either.
        assertFalse(ProjectsCore.within(base, base + "-evil/x"))
        assertFalse(ProjectsCore.within(base, "/sdcard/Projects/app"))
    }

    @Test fun aTrailingSeparatorDoesNotConfuseTheCheck() {
        assertTrue(ProjectsCore.within("/a/b/", "/a/b/c"))
        assertFalse(ProjectsCore.within("/a/b/", "/a/bc"))
    }

    @Test fun destructiveDeletesAtOrAboveTheProjectRootAreRefused() {
        val roots = listOf("/mnt/phoneserver/projects/scratch", "/data/user/0/dev.phoneserver/files/home/projects/scratch")
        val prot = listOf("/", "/mnt/phone", "/mnt/phoneserver", "/mnt/homedroid", "/sdcard", "/storage/emulated/0")
        for (bad in listOf(
            "rm -rf /mnt/phoneserver/projects/scratch",
            "rm -rf /mnt/phoneserver/projects/scratch/*",
            "rm -rf /mnt/phoneserver/projects/phone",
            "rm -rf /mnt/phone/DCIM",
            "rm -rf /storage/emulated/0/Pictures",
            "rm -rf /",
            "rm -rf ..",
            "rm -rf ./*",
            "rm -rf /var/lib/foo",
            "cd x && rm -rf /mnt/phoneserver/projects/scratch",
            "/bin/rm -rf /mnt/phone",
        )) {
            assertNotNull(bad, ProjectsCore.refusedRmTarget(bad, roots, prot))
        }
    }

    @Test fun deletesBelowTheProjectRootAndHarmlessMentionsAreAllowed() {
        val roots = listOf("/mnt/phoneserver/projects/scratch")
        val prot = listOf("/", "/mnt/phone", "/mnt/phoneserver", "/sdcard", "/storage/emulated/0")
        for (ok in listOf(
            "rm -rf build",
            "rm -rf ./build/output",
            "rm -rf sub/dir",
            "rm -rf /mnt/phoneserver/projects/scratch/build/output",
            "rm -r build",
            "rm file.txt",
            "echo 'rm -rf /'",
            "git commit -m 'rm -rf /'",
        )) {
            assertNull(ok, ProjectsCore.refusedRmTarget(ok, roots, prot))
        }
    }

    @Test fun shellArgumentsAreQuoted() {
        assertEquals("'plain'", ProjectsCore.shellQuote("plain"))
        assertEquals("'a b'", ProjectsCore.shellQuote("a b"))
        assertEquals("'it'\\''s'", ProjectsCore.shellQuote("it's"))
    }
}
