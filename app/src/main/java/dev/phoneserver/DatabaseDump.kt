package dev.phoneserver

/**
 * A restorable SQL dump for each database module, written into the backup so the data survives
 * even when the raw data folder is unusable. Best-effort: a database that is stopped or missing
 * simply produces no dump.
 */
object DatabaseDumpCore {
    const val DIR = "/mnt/phoneserver/dbdump"

    /** A shell line that writes the module's dump (inside the guest), or null for a non-database module. */
    fun dumpScript(id: String): String? = when (id) {
        "mariadb" -> "mkdir -p $DIR && mariadb-dump --all-databases --single-transaction --routines --events --user=root --password=\"$(cat /var/lib/mariadb/.initial-password)\" > $DIR/$id.sql 2>/dev/null || true"
        "postgres" -> "mkdir -p $DIR && su-exec postgres pg_dumpall > $DIR/$id.sql 2>/dev/null || true"
        else -> null
    }

    /** A shell line that imports the dump back, or null for a non-database module. */
    fun restoreScript(id: String): String? = when (id) {
        "mariadb" -> "[ -s $DIR/$id.sql ] && mariadb --user=root --password=\"$(cat /var/lib/mariadb/.initial-password)\" < $DIR/$id.sql || true"
        "postgres" -> "[ -s $DIR/$id.sql ] && su-exec postgres psql -f $DIR/$id.sql || true"
        else -> null
    }
}

/** Runs the dump/import for every installed database module. */
object DatabaseDump {
    fun before(alpine: Alpine, apps: Apps) {
        for (app in apps.installed()) DatabaseDumpCore.dumpScript(app.id)?.let { alpine.run(it, { _ -> }) }
    }

    fun after(alpine: Alpine, apps: Apps) {
        for (app in apps.installed()) DatabaseDumpCore.restoreScript(app.id)?.let { alpine.run(it, { _ -> }) }
    }
}