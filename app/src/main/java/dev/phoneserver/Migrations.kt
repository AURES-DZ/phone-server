package dev.phoneserver

import java.io.File

/**
 * One-shot migrations that must survive module updates and reinstalls. Currently the
 * homedroid → phoneserver rename of the paths inside the Alpine rootfs: each move happens only
 * when the old path exists and the new one does not, so data is never overwritten and running
 * it twice is a no-op.
 */
object Migrations {
    /**
     * Applies [MigrationsCore.renames()] under the Alpine rootfs. Returns the moves that happened,
     * as "old → new" lines for the job log. Never throws: a phone that cannot rename something
     * keeps working under the old name (the readers accept both).
     */
    fun run(paths: Paths): List<String> {
        val root = File(paths.root, "alpine")
        if (!root.isDirectory) return emptyList()
        val done = ArrayList<String>()
        for ((from, to) in MigrationsCore.renames()) {
            val old = File(root, from)
            val new = File(root, to)
            if (!old.exists() || new.exists()) continue
            runCatching {
                new.parentFile?.mkdirs()
                if (old.renameTo(new)) done += "$from → $to"
            }
        }
        return done
    }
}
