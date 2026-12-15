package dev.phoneserver

import java.io.File
import java.io.IOException

/** Reads generated connection secrets explicitly, outside the polled module status. */
class ModuleConnection(
    /** The username written into the app config when the install does not generate one. */
    val username: String,
    private val passwordPath: String,
    val label: String = "Default password",
    private val usernamePath: String? = null,
    /** Pre-rename password location read only when [passwordPath] is missing (upgrade window). */
    private val legacyPasswordPath: String? = null,
) {
    fun resolveUsername(alpineRoot: File): String = usernamePath?.let { read(alpineRoot, it) } ?: username

    fun password(alpineRoot: File): String? =
        read(alpineRoot, passwordPath) ?: legacyPasswordPath?.let { read(alpineRoot, it) }

    private fun read(alpineRoot: File, path: String): String? = try {
        val root = alpineRoot.canonicalFile
        val file = File(root, path.trimStart('/')).canonicalFile
        if (!file.toPath().startsWith(root.toPath()) || !file.isFile || file.length() !in 1L..129L) null
        else file.readText().removeSuffix("\n").takeIf { text ->
            text.length in 1..128 && text.all { it in '!'..'~' }
        }
    } catch (_: IOException) {
        null
    }
}
