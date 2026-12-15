package dev.phoneserver

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Listing == runtime, exhaustively: for representative scope sets, every tool
 * [McpCore.toolsFor] returns must pass [McpCore.toolAllowed], and every write tool it does
 * NOT return must fail it. Runs over all of [McpCore.TOOLS] with no disabled tools, so a
 * future tool whose listing and runtime gates drift apart fails here.
 */
class McpScopeMatrixTest {
    private data class Case(val label: String, val scopes: Set<String>, val project: String?)

    private val cases = listOf(
        Case("no scopes", emptySet(), null),
        Case("read-only", setOf("read"), null),
        Case("write without groups", setOf("read", "write"), null),
        Case("write scope alone, no read", setOf("write"), null),
        Case("exec group", setOf("read", "write", "shell"), null),
        Case("services group", setOf("read", "write", "services"), null),
        Case("files and git groups", setOf("read", "write", "files", "git"), null),
        Case("all scopes", McpCore.ALL_SCOPES, null),
        Case("project-pinned legacy scopes", McpCore.ScopedToken.PROJECT_SCOPES.toSet(), "site"),
        Case("project-pinned read-only", setOf("read"), "site"),
        Case("project-pinned all scopes", McpCore.ALL_SCOPES, "site"),
    )

    @Test fun listingMatchesRuntimeForEveryScopeSet() {
        for (case in cases) {
            val listed = McpCore.toolsFor(case.scopes, case.project)
            val listedNames = listed.map { it.name }.toSet()

            // Everything listed may run (checked on the returned, possibly project-limited,
            // copies — the same objects a caller would invoke by name).
            for (tool in listed) {
                assertTrue(
                    "${case.label}: listed tool ${tool.name} fails toolAllowed",
                    McpCore.toolAllowed(tool, case.scopes, case.project),
                )
            }

            // Every write tool NOT listed is refused at run time.
            for (tool in McpCore.TOOLS.filter { it.write && it.name !in listedNames }) {
                assertFalse(
                    "${case.label}: unlisted write tool ${tool.name} passes toolAllowed",
                    McpCore.toolAllowed(tool, case.scopes, case.project),
                )
            }

            // Stronger still: with nothing disabled, listing is exactly the allowed set.
            val allowedNames = McpCore.TOOLS
                .filter { McpCore.toolAllowed(it, case.scopes, case.project) }
                .map { it.name }.toSet()
            assertEquals(case.label, allowedNames, listedNames)
        }
    }

    @Test fun representativeSetsListWhatTheyShould() {
        fun names(scopes: Set<String>, project: String? = null) =
            McpCore.toolsFor(scopes, project).map { it.name }.toSet()

        // Read-only: no write tool anywhere.
        assertTrue(McpCore.TOOLS.none { it.write && it.name in names(setOf("read")) })

        // Write with no group scope: still nothing writable, because every write tool
        // belongs to a group.
        assertTrue(names(setOf("read", "write")).none { name ->
            McpCore.TOOLS.first { it.name == name }.write
        })

        // Exec group alone unlocks run_command, adb_shell, install_apk and shizuku_shell.
        val execWrites = names(setOf("read", "write", "shell"))
            .filter { name -> McpCore.TOOLS.first { it.name == name }.write }.toSet()
        assertEquals(setOf("run_command", "adb_shell", "install_apk", "shizuku_shell"), execWrites)

        // Project-pinned: exactly the project tools its scopes cover.
        assertEquals(
            McpCore.PROJECT_TOOLS,
            names(McpCore.ScopedToken.PROJECT_SCOPES.toSet(), "site"),
        )
        assertEquals(
            setOf("list_project_files", "read_project_file", "search_project"),
            names(setOf("read"), "site"),
        )
    }
}
