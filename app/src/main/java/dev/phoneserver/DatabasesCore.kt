package dev.phoneserver

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.math.BigInteger

/**
 * SQL text handling for the database browser, without Android so the JVM tests cover it.
 * The scanner knows SQLite's quoting ('text', "id", `id`, [id]) and comments (-- and /* */),
 * which is all that's needed to find statement boundaries and leading keywords.
 */
object Sql {
    class Token(val kind: Char, val text: String, val start: Int, val end: Int)

    /** Words ('w'), quoted strings or names ('q'), comments ('c') and single punctuation ('p'). */
    fun tokens(sql: String): List<Token> {
        val out = ArrayList<Token>()
        var i = 0
        while (i < sql.length) {
            val c = sql[i]
            val start = i
            when {
                c.isWhitespace() -> { i++; continue }
                c == '-' && sql.startsWith("--", i) -> {
                    i = sql.indexOf('\n', i).let { if (it < 0) sql.length else it + 1 }
                    out += Token('c', "", start, i)
                }
                c == '/' && sql.startsWith("/*", i) -> {
                    i = sql.indexOf("*/", i + 2).let { if (it < 0) sql.length else it + 2 }
                    out += Token('c', "", start, i)
                }
                c == '\'' || c == '"' || c == '`' || c == '[' -> {
                    val close = if (c == '[') ']' else c
                    i++
                    while (i < sql.length) {
                        if (sql[i] == close) {
                            // A doubled quote is an escaped one, except inside [brackets].
                            if (close != ']' && i + 1 < sql.length && sql[i + 1] == close) i += 2 else break
                        } else i++
                    }
                    i = minOf(i + 1, sql.length)
                    out += Token('q', sql.substring(start, i), start, i)
                }
                c.isLetterOrDigit() || c == '_' || c == '$' || c.code > 127 -> {
                    while (i < sql.length && sql[i].let { it.isLetterOrDigit() || it == '_' || it == '$' || it.code > 127 }) i++
                    out += Token('w', sql.substring(start, i), start, i)
                }
                else -> { i++; out += Token('p', c.toString(), start, i) }
            }
        }
        return out
    }

    /** [sql] with each comment replaced by a space; strings and names are left as they are. */
    fun stripComments(sql: String): String {
        val sb = StringBuilder()
        var last = 0
        for (t in tokens(sql)) if (t.kind == 'c') {
            sb.append(sql, last, t.start).append(' ')
            last = t.end
        }
        return sb.append(sql, last, sql.length).toString().trim()
    }

    /**
     * The one statement in [sql], without comments or a trailing semicolon. More than one is
     * refused, which also rules out CREATE TRIGGER bodies (BEGIN … ; … END).
     */
    fun single(sql: String): String {
        val toks = tokens(sql).filter { it.kind != 'c' }
        val semi = toks.indexOfFirst { it.kind == 'p' && it.text == ";" }
        if (semi >= 0) require(toks.drop(semi + 1).all { it.kind == 'p' && it.text == ";" }) { "Run one statement at a time" }
        val text = stripComments(if (semi >= 0) sql.substring(0, toks[semi].start) else sql)
        require(text.isNotEmpty()) { "Enter an SQL statement" }
        require(text.length <= 100_000) { "That statement is too long" }
        return text
    }

    private val READ_START = setOf("SELECT", "WITH", "PRAGMA", "EXPLAIN")
    /** What a WITH can lead into besides SELECT; none of them can be an unquoted name. */
    private val WRITES = setOf("INSERT", "UPDATE", "DELETE", "REPLACE")
    /** Pragmas that take an argument and only read. */
    private val PRAGMA_ARGS = setOf("table_info", "table_xinfo", "table_list", "index_list", "index_info", "index_xinfo",
        "foreign_key_list", "foreign_key_check", "integrity_check", "quick_check")
    /** Pragmas that do work even without an argument. */
    private val PRAGMA_ACTIONS = setOf("wal_checkpoint", "optimize", "incremental_vacuum", "shrink_memory", "writable_schema")

    /**
     * Whether a single statement (from [single]) only reads. The database is opened read-only
     * as well; this is the friendlier first check, with a message instead of an SQLite error.
     */
    fun isRead(stmt: String): Boolean {
        val toks = tokens(stmt).filter { it.kind != 'c' }
        val first = toks.firstOrNull()?.takeIf { it.kind == 'w' }?.text?.uppercase() ?: return false
        if (first !in READ_START) return false
        if (first == "EXPLAIN") return true
        if (first == "PRAGMA") {
            var name = toks.getOrNull(1)?.text.orEmpty()
            if (toks.getOrNull(2)?.text == ".") name = toks.getOrNull(3)?.text.orEmpty()
            name = name.lowercase()
            if (toks.any { it.kind == 'p' && it.text == "=" } || name in PRAGMA_ACTIONS) return false
            return toks.none { it.kind == 'p' && it.text == "(" } || name in PRAGMA_ARGS
        }
        // A WITH can lead into INSERT/UPDATE/DELETE. "replace" is also a function: only REPLACE INTO counts.
        return toks.withIndex().none { (i, t) ->
            t.kind == 'w' && t.text.uppercase().let { w ->
                w in WRITES && (w != "REPLACE" || toks.getOrNull(i + 1)?.text?.uppercase() == "INTO")
            }
        }
    }

    /** A SELECT or WITH statement limited to [cap] + 1 rows, so the caller can tell it was cut off. */
    fun capped(stmt: String, cap: Int): String {
        val first = tokens(stmt).firstOrNull { it.kind != 'c' }?.text?.uppercase()
        return if (first == "SELECT" || first == "WITH") "SELECT * FROM (\n$stmt\n) LIMIT ${cap + 1}" else stmt
    }

    fun quote(name: String) = "\"" + name.replace("\"", "\"\"") + "\""

    /**
     * One page of [table] for the grid. Each column comes back as two: a value with long text
     * and blobs cut to a preview, then its full length.
     */
    fun browse(table: String, columns: List<String>, order: String?, desc: Boolean, limit: Int, offset: Long): String {
        require(columns.isNotEmpty()) { "That table has no columns" }
        require(order == null || order in columns) { "No column $order" }
        val select = columns.joinToString(", ") { c ->
            val q = quote(c)
            "CASE typeof($q) WHEN 'blob' THEN substr($q, 1, ${DbValues.BLOB_PREVIEW}) " +
                "WHEN 'text' THEN substr($q, 1, ${DbValues.TEXT_PREVIEW}) ELSE $q END, length($q)"
        }
        val sort = order?.let { " ORDER BY ${quote(it)} ${if (desc) "DESC" else "ASC"}" }.orEmpty()
        return "SELECT $select FROM ${quote(table)}$sort LIMIT $limit OFFSET $offset"
    }

    /** Counts at most [cap] + 1 rows: a full count of a huge table would take too long. */
    fun count(table: String, cap: Int) = "SELECT count(*) FROM (SELECT 1 FROM ${quote(table)} LIMIT ${cap + 1})"
}

/** Values between SQLite and JSON. */
object DbValues {
    const val TEXT_PREVIEW = 2000
    const val BLOB_PREVIEW = 32

    /**
     * A cell as JSON: null, a number or a string, or for blobs {"blob": size, "hex": first bytes}
     * and for text cut short {"text": start, "size": full length}. [size] is the full length when
     * [v] is already a preview.
     */
    fun cell(v: Any?, size: Long? = null): Any = when (v) {
        null -> JSONObject.NULL
        is Long, is Int -> v
        is Double -> if (v.isFinite()) v else v.toString()
        is ByteArray -> JSONObject().put("blob", size ?: v.size.toLong()).put("hex", hex(v, BLOB_PREVIEW))
        is String -> if (v.length > TEXT_PREVIEW || size != null && size > v.length) {
            JSONObject().put("text", v.take(TEXT_PREVIEW)).put("size", maxOf(size ?: 0, v.length.toLong()))
        } else v
        else -> v.toString()
    }

    fun hex(b: ByteArray, max: Int = b.size) = b.take(max).joinToString("") { "%02x".format(it) }

    /** A JSON query parameter as a value to bind: null, Long, Double, String or (from {"hex": …}) ByteArray. */
    fun param(v: Any?): Any? = when (v) {
        null, JSONObject.NULL -> null
        is Boolean -> if (v) 1L else 0L
        is Int, is Long, is Short, is Byte -> (v as Number).toLong()
        is BigInteger -> { require(v.bitLength() < 64) { "Number too large" }; v.toLong() }
        is Number -> v.toDouble()
        is String -> v
        is JSONObject -> {
            val h = v.optString("hex")
            require(v.length() == 1 && v.has("hex") && Regex("([0-9a-fA-F]{2})*").matches(h)) { "Parameters must be values or {\"hex\": …} for a blob" }
            ByteArray(h.length / 2) { h.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
        }
        else -> throw IllegalArgumentException("Parameters must be strings, numbers, booleans, null or {\"hex\": …}")
    }

    fun params(a: JSONArray?): List<Any?> {
        if (a == null) return emptyList()
        require(a.length() <= 999) { "Too many parameters" }
        return (0 until a.length()).map { param(a.opt(it)) }
    }
}

/** The JSON document store: collections are tables of id, JSON text and timestamps. */
object Docs {
    private val NAME = Regex("[A-Za-z0-9_-]{1,64}")
    private val ID = Regex("[A-Za-z0-9_.:-]{1,128}")
    const val PREFIX = "docs_"
    val META = setOf("_id", "_created", "_updated")

    fun table(collection: String): String {
        require(NAME.matches(collection)) { "Collection names use letters, digits, - and _ (up to 64)" }
        return Sql.quote(PREFIX + collection)
    }

    fun id(s: String): String {
        require(ID.matches(s)) { "Ids use letters, digits and . _ : - (up to 128)" }
        return s
    }

    fun create(collection: String) = "CREATE TABLE IF NOT EXISTS ${table(collection)} " +
        "(id TEXT PRIMARY KEY NOT NULL, data TEXT NOT NULL, created INTEGER NOT NULL, updated INTEGER NOT NULL)"

    /** The document's own fields, without the ones the store adds. */
    fun clean(o: JSONObject) = JSONObject().also { out -> o.keys().forEach { if (it !in META) out.put(it, o.get(it)) } }

    fun output(id: String, data: String, created: Long, updated: Long): JSONObject =
        JSONObject(data).put("_id", id).put("_created", created).put("_updated", updated)

    private fun path(key: String): String {
        require(key.isNotEmpty() && key.length <= 128 && key.none { it == '"' || it == '\\' || it.code < 32 }) { "Invalid filter field $key" }
        return "$.\"$key\""
    }

    /**
     * Equality on top-level fields as an SQL condition (json_extract/json_type) and its
     * parameters. The type is checked too, so "5" doesn't match 5 and 1 doesn't match true.
     */
    fun where(q: JSONObject): Pair<String, List<Any?>> {
        val parts = ArrayList<String>()
        val args = ArrayList<Any?>()
        for (key in q.keys().asSequence().sorted()) {
            val p = path(key)
            when (val v = q.get(key)) {
                JSONObject.NULL -> { parts += "json_type(data, ?) = 'null'"; args += p }
                is Boolean -> { parts += "json_type(data, ?) = ?"; args += p; args += v.toString() }
                is Number -> { parts += "json_type(data, ?) IN ('integer', 'real') AND json_extract(data, ?) = ?"; args += p; args += p; args += DbValues.param(v) }
                is String -> { parts += "json_type(data, ?) = 'text' AND json_extract(data, ?) = ?"; args += p; args += p; args += v }
                else -> throw IllegalArgumentException("Filter values must be strings, numbers, booleans or null")
            }
        }
        return (if (parts.isEmpty()) "" else " WHERE " + parts.joinToString(" AND ")) to args
    }

    /** The same test as [where], for SQLite builds without the JSON functions. */
    fun matches(doc: JSONObject, q: JSONObject): Boolean = q.keys().asSequence().all { key ->
        path(key)
        val want = q.get(key)
        val have = doc.opt(key)
        when (want) {
            JSONObject.NULL -> have == JSONObject.NULL
            is Boolean -> have == want
            is Number -> have is Number && have.toDouble() == want.toDouble()
            is String -> have == want
            else -> throw IllegalArgumentException("Filter values must be strings, numbers, booleans or null")
        }
    }
}

/** Finding and opening database files inside the file browser's locations. */
object DbFiles {
    const val MAX_DEPTH = 7
    private val EXTENSIONS = setOf("db", "sqlite", "sqlite3")
    private val SKIP = setOf("node_modules", ".git", "proc", "sys", "dev", "__pycache__", "site-packages", ".venv", "venv", ".cache", ".npm")
    /** System folders at the top of Alpine: packages, not data. */
    private val SKIP_ALPINE = setOf("usr", "lib", "bin", "sbin", "run", "tmp", "etc", "media")

    fun candidate(name: String) = name.substringAfterLast('.', "").lowercase() in EXTENSIONS

    fun skip(name: String, depth: Int, root: String) =
        name in SKIP || depth > MAX_DEPTH || root == "alpine" && depth == 1 && name in SKIP_ALPINE

    /** The first 100 bytes of an SQLite file start with this. */
    fun isSqlite(header: ByteArray) = header.size >= 100 && String(header, 0, 16, Charsets.ISO_8859_1) == "SQLite format 3\u0000"

    /** File format versions 2/2 mean the database is in WAL mode. */
    fun isWal(header: ByteArray) = isSqlite(header) && header[18].toInt() == 2 && header[19].toInt() == 2

    /** [rel] inside [base], symlinks resolved; null if it leads outside or names [base] itself. */
    fun resolve(base: File, rel: String): File? {
        if (rel.isBlank() || '\u0000' in rel) return null
        val root = base.canonicalFile
        val f = File(root, rel.trimStart('/')).canonicalFile
        return f.takeIf { it.path.startsWith(root.path + File.separator) }
    }

    /** The owner whose path prefix (relative to the root, "" for all of it) matches [path] most closely. */
    fun <T> owner(path: String, prefixes: List<Pair<String, T>>): T? = prefixes
        .filter { (p, _) -> p.isEmpty() || path == p || path.startsWith("$p/") }
        .maxByOrNull { it.first.length }?.second
}

/**
 * Test-connection plans for database modules (`POST /api/modules/<id>/db-test`), without Android
 * so the JVM tests cover validation, quoting and result reading.
 *
 * A plan never carries a password: there is no password input at all. When the values name the
 * module's own superuser and that module's generated credential is stored on this phone, the
 * plan is a real client login (`mariadb … --execute='SELECT 1'` / `psql -c 'SELECT 1'`, the same
 * clients [DatabaseDumpCore] already uses) and the guest shell reads the password from the
 * module's own password file at run time — the value never appears in argv, logs or responses,
 * exactly as the dump scripts do it. In every other case (a different user, no stored credential,
 * an engine with no client invocation in the codebase) the plan is TCP-only and the result says
 * so: a listening socket is not a login.
 *
 * Hosts are loopback only — `127.0.0.1`, `localhost`, `::1` — matching the presets
 * ([DatabasePresetCore] always points at `127.0.0.1` on this phone). Anything else is rejected
 * here, in pure code, before any socket or process exists.
 */
object DbTestCore {
    const val KIND_TCP = "TCP"
    const val KIND_CLIENT_PING = "CLIENT_PING"
    const val TIMEOUT_TCP_MS = 3000
    const val TIMEOUT_CLIENT_MS = 5000
    const val MAX_DETAIL = 200

    // The guest-side password sources, as the shell fragments the existing dump scripts use.
    // These name files inside Alpine; the values stay there.
    const val MARIADB_PASSWORD_FILE = "/var/lib/mariadb/.initial-password"
    const val POSTGRES_PASSWORD_FILE = "/var/lib/postgres/password"
    private const val MARIADB_PASSWORD_ARG = "--password=\"\$(cat $MARIADB_PASSWORD_FILE)\""
    private const val POSTGRES_PASSWORD_ENV = "PGPASSWORD=\"\$(cat $POSTGRES_PASSWORD_FILE)\""

    class Plan(
        val engine: String,
        val kind: String,
        val host: String,
        val port: Int,
        val user: String,
        val database: String,
        /** The client invocation as an argv list; empty for a TCP plan. The password-file
         *  substitution element is a shell fragment, rendered raw only in [script]. */
        val argv: List<String>,
        /** The Alpine shell line that runs [argv] (house single-quoting), or null for TCP. */
        val script: String?,
        val timeoutMs: Int,
        val storedCredential: Boolean,
    )

    class Result(val ok: Boolean, val kind: String, val latencyMs: Long, val detailCode: String, val detail: String)

    private val LOOPBACK = setOf("127.0.0.1", "localhost", "::1")
    private val USER = Regex("[A-Za-z0-9_][A-Za-z0-9_@.\\-]{0,63}")
    private val DATABASE = Regex("[A-Za-z0-9_][A-Za-z0-9_.\\-]{0,127}")

    /** The database engine a module id speaks, or null when it is not a database module. */
    fun engineOf(id: String): String? = when (id.trim().lowercase()) {
        "mariadb", "mysql" -> "mariadb"
        "postgres", "postgresql" -> "postgres"
        else -> null
    }

    fun defaultUser(engine: String): String = when (engine) {
        "mariadb" -> "root"
        "postgres" -> "postgres"
        else -> ""
    }

    fun defaultDatabase(engine: String): String = when (engine) {
        "postgres" -> "postgres"
        else -> ""
    }

    private fun displayName(engine: String): String = when (engine) {
        "mariadb" -> "MariaDB"
        "postgres" -> "PostgreSQL"
        else -> engine
    }

    /**
     * The plan for one test. [port] <= 0 means "the module's own port" ([defaultPort]).
     * [storedCredentialAvailable] is whether this phone holds the module's generated password;
     * it only ever enables a client login for that module's superuser, never a supplied one.
     */
    fun plan(
        engine: String,
        host: String?,
        port: Int,
        user: String?,
        database: String?,
        defaultPort: Int,
        storedCredentialAvailable: Boolean,
    ): Plan {
        val eng = engineOf(engine) ?: engine.trim().lowercase()
        val h = (host?.trim()?.trim('[', ']')?.lowercase()).takeUnless { it.isNullOrEmpty() } ?: "127.0.0.1"
        require(h in LOOPBACK) { "host must be 127.0.0.1, localhost or ::1 on this phone" }
        val p = if (port > 0) port else defaultPort
        require(p in 1..65535) { "port must be between 1 and 65535" }
        val givenUser = user?.trim().orEmpty()
        require(givenUser.isEmpty() || USER.matches(givenUser)) { "invalid username" }
        val u = givenUser.ifEmpty { defaultUser(eng) }
        val givenDb = database?.trim().orEmpty()
        require(givenDb.isEmpty() || DATABASE.matches(givenDb)) { "invalid database name" }
        val db = givenDb.ifEmpty { defaultDatabase(eng) }

        // A client login is only honest with the credential that belongs to the named user:
        // this module's stored superuser password, and only for that superuser.
        val client = eng in setOf("mariadb", "postgres") && storedCredentialAvailable && u == defaultUser(eng)
        if (!client) return Plan(eng, KIND_TCP, h, p, u, db, emptyList(), null, TIMEOUT_TCP_MS, false)

        val argv = when (eng) {
            "mariadb" -> ArrayList<String>().apply {
                add("mariadb"); add("--host=$h"); add("--port=$p"); add("--user=$u")
                add(MARIADB_PASSWORD_ARG); add("--connect-timeout=3")
                if (db.isNotEmpty()) add(db)
                add("--execute=SELECT 1")
            }
            else -> ArrayList<String>().apply {
                add("su-exec"); add("postgres"); add("psql")
                add("--host=$h"); add("--port=$p"); add("--username=$u"); add("--dbname=$db")
                add("--no-password"); add("-v"); add("ON_ERROR_STOP=1"); add("-c"); add("SELECT 1")
            }
        }
        val quoted = argv.joinToString(" ") { a -> if (a == MARIADB_PASSWORD_ARG) a else shellQuote(a) }
        val script = if (eng == "postgres") "$POSTGRES_PASSWORD_ENV $quoted" else quoted
        return Plan(eng, KIND_CLIENT_PING, h, p, u, db, argv, script, TIMEOUT_CLIENT_MS, true)
    }

    /** Client output on one line: the password warning dropped, [secret] scrubbed, bounded. */
    fun sanitize(output: String, secret: String? = null): String {
        var text = output
        if (!secret.isNullOrEmpty()) text = text.replace(secret, "***")
        return text.lines()
            .filter { !it.contains("password on the command line", ignoreCase = true) }
            .joinToString(" ")
            .replace(Regex("[\\u0000-\\u001F\\u007F]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(MAX_DETAIL)
    }

    private fun failureDetail(code: String, output: String, secret: String?): String {
        val clean = sanitize(output, secret)
        if (clean.isNotEmpty()) return clean
        return when (code) {
            "auth_failed" -> "The server refused the login. Check the user and the stored password on this phone."
            "unknown_database" -> "The server answered, but that database does not exist."
            "client_unavailable" -> "The database client is not installed on this phone."
            "unreachable" -> "Could not connect to the server."
            else -> "The client reported an error without details."
        }
    }

    private fun codeFor(lower: String): String = when {
        "not found" in lower && ("mariadb" in lower || "psql" in lower || "su-exec" in lower) -> "client_unavailable"
        "access denied" in lower || "password authentication failed" in lower ||
            "28p01" in lower || "1045" in lower || "authentication failed" in lower -> "auth_failed"
        "unknown database" in lower || "does not exist" in lower -> "unknown_database"
        "can't connect" in lower || "could not connect" in lower || "connection refused" in lower ||
            "failed to connect" in lower || "timed out" in lower || "timeout" in lower ||
            "name or service not known" in lower || "no route to host" in lower ||
            "network is unreachable" in lower -> "unreachable"
        else -> "client_error"
    }

    /** Reads a client-ping run: exit code decides, output only explains a failure. */
    fun interpret(plan: Plan, exitCode: Int, output: String, latencyMs: Long, secret: String? = null): Result {
        if (plan.kind == KIND_TCP) return interpretTcp(plan, exitCode == 0, latencyMs)
        if (exitCode == 0) return Result(true, plan.kind, latencyMs, "ok",
            "Connected to ${displayName(plan.engine)} at ${plan.host}:${plan.port} as ${plan.user}; SELECT 1 succeeded.")
        val code = codeFor(output.lowercase())
        return Result(false, plan.kind, latencyMs, code, failureDetail(code, output, secret))
    }

    /** Reads a TCP probe: honest about never checking the login. */
    fun interpretTcp(plan: Plan, connected: Boolean, latencyMs: Long): Result =
        if (connected) Result(true, KIND_TCP, latencyMs, "tcp_ok",
            "TCP connection to ${plan.host}:${plan.port} succeeded. Login not checked: passwords are never " +
                "accepted here, and no stored credential for this user is available on this phone.")
        else Result(false, KIND_TCP, latencyMs, "unreachable",
            "Could not connect to ${plan.host}:${plan.port} within ${plan.timeoutMs} ms.")

    /** House single-quoting (ProjectsCore/MailCore): '…' with '\'' for a quote. */
    private fun shellQuote(s: String): String = "'" + s.replace("'", "'\\''") + "'"
}

/**
 * The database registry behind the Databases page (wave 21): server-engine records register
 * alongside the SQLite file records `GET /api/db` already returned, and the presets strip
 * (`GET /api/databases/presets`) reads the engine records from the same registry.
 *
 * Records are derived on every scan from the catalog descriptors plus install/daemon state —
 * there is no persisted registry to go stale. Building the registry is idempotent and keyed
 * by module id (the backfill-on-upgrade behaviour the roadmap item asks for): the same
 * candidates always yield the same records, duplicates collapse to one record per id, and
 * an uninstalled module simply yields no record (its data is kept; the skip says so by name).
 *
 * Catalog descriptor schema (apps.json):
 *  - Engine modules (mariadb/postgres) extend the existing `connection` block with `engine`,
 *    `host`, `database`, `databaseSource` (`default`|`linked`|`empty`) and `health`
 *    (`tcp`|`client-ping`). Port is the entry's top-level `port`, user and the password-file
 *    path (by name, never its value) are the existing `username`/`passwordFile` fields.
 *  - Linked modules (forgejo/gitea) declare a top-level `database` block: `kind:"linked"`,
 *    `config` (the app's own app.ini guest path), `section:"database"`, `health:"config"`.
 *    The linked engine/database are resolved at runtime from that config, never guessed.
 *
 * Visibility never depends on password readability: an engine record appears whether or not
 * its password file can be read, carrying `passwordAvailable:false` and the named diagnostic
 * `password-unreadable` instead of a DSN secret. Skip reasons name every other gate:
 * `not-installed`, `no-descriptor`, `unknown-engine`, `descriptor-invalid`, `config-missing`,
 * `config-invalid`.
 */
object DbRegistryCore {
    const val KIND_SERVER = "server"
    const val KIND_LINKED = "linked"
    const val SOURCE_CATALOG = "catalog"
    const val SOURCE_APP_INI = "app.ini"
    const val STATE_EMBEDDED = "embedded"

    const val SKIP_NOT_INSTALLED = "not-installed"
    const val SKIP_NO_DESCRIPTOR = "no-descriptor"
    const val SKIP_UNKNOWN_ENGINE = "unknown-engine"
    const val SKIP_DESCRIPTOR_INVALID = "descriptor-invalid"
    const val SKIP_CONFIG_MISSING = "config-missing"
    const val SKIP_CONFIG_INVALID = "config-invalid"

    const val DIAG_PASSWORD_UNREADABLE = "password-unreadable"
    const val DIAG_EMBEDDED_FILE_MISSING = "embedded-file-missing"

    /** Catalog ids that belong to the registry family even if a descriptor ever goes missing. */
    val KNOWN_IDS = listOf("mariadb", "postgres", "forgejo", "gitea")

    private val LOOPBACK = setOf("127.0.0.1", "localhost", "::1")
    private val USER = Regex("[A-Za-z0-9_][A-Za-z0-9_@.\\-]{0,63}")
    private val DATABASE = Regex("[A-Za-z0-9_][A-Za-z0-9_.\\-]{0,127}")
    private val HOST_TEXT = Regex("[A-Za-z0-9_.:\\[\\]-]{1,253}")
    private val SECTION = Regex("[A-Za-z0-9_-]{1,64}")
    private val HEALTH = setOf("tcp", "client-ping", "embedded", "config")
    private val DB_SOURCES = setOf("default", "linked", "empty", "owner-config")

    /** A catalog descriptor. [engine] is normalized (`""` when unknown); [passwordFile] is a
     *  guest path referenced by name — the value behind it is never carried here. */
    data class Descriptor(
        val kind: String,
        val engine: String,
        val host: String,
        val port: Int,
        val user: String,
        val defaultDatabase: String,
        val databaseSource: String,
        val passwordFile: String?,
        val health: String,
        val config: String?,
        val section: String,
    )

    /** One registered database. [password] is only ever populated for the presets response
     *  (in memory, no-store); the file-list records are built with it empty. */
    data class Record(
        val id: String,
        val name: String,
        val kind: String,
        val engine: String,
        val host: String,
        val port: Int,
        val user: String,
        val database: String,
        val databases: List<String>,
        val owner: String,
        val ownerName: String,
        val state: String,
        val running: Boolean,
        val health: String,
        val source: String,
        val passwordFile: String?,
        val passwordAvailable: Boolean,
        val password: String = "",
        val filePresent: Boolean? = null,
        val path: String? = null,
        val diagnostics: List<String> = emptyList(),
    )

    data class Skip(val id: String, val reason: String)

    data class Registry(val records: List<Record>, val skipped: List<Skip>) {
        fun byId(id: String): Record? = records.firstOrNull { it.id == id }
    }

    /** Everything the registry needs about one candidate module, gathered by the caller
     *  (install marker, daemon state, password readability, its own config text). */
    data class Candidate(
        val id: String,
        val name: String,
        val descriptor: Descriptor?,
        val installed: Boolean,
        val state: String?,
        val passwordReadable: Boolean,
        val iniText: String?,
        val sqliteFilePresent: Boolean,
    )

    /** The `[database]` section of an app.ini, password keys excluded by construction. */
    data class IniDb(
        val type: String,
        val host: String,
        val port: Int,
        val name: String,
        val path: String,
        val user: String,
    )

    /** Canonical engine name, or `""` for an engine this registry does not know. */
    fun normalizeEngine(raw: String?): String = when (raw?.trim()?.lowercase()) {
        "mariadb", "mysql" -> "mariadb"
        "postgres", "postgresql" -> "postgres"
        "sqlite", "sqlite3" -> "sqlite"
        else -> ""
    }

    fun defaultPort(engine: String): Int = when (normalizeEngine(engine)) {
        "mariadb" -> 3306
        "postgres" -> 5432
        else -> 0
    }

    /** Supervisor wire state -> registry health verdict. No probe is run here: the verdict
     *  only ever restates daemon state, never a socket or login result. */
    fun healthOf(state: String?): String = when (state?.trim()?.lowercase()) {
        "running" -> "running"
        "starting", "sleeping", "degraded" -> "starting"
        "stopped", "backoff", "failed" -> "stopped"
        STATE_EMBEDDED -> STATE_EMBEDDED
        else -> "unknown"
    }

    /** Whether a daemon in [state] counts as alive (mirrors the file owners' running test). */
    fun isAlive(state: String?): Boolean = when (state?.trim()?.lowercase()) {
        "running", "starting", "sleeping", "degraded" -> true
        else -> false
    }

    private fun guestPathOk(path: String?): Boolean =
        !path.isNullOrEmpty() && path.startsWith("/") && path.length <= 512 &&
            path.split('/').none { it == ".." || it.contains('\u0000') }

    /** Null when [d] is usable, else the skip reason that excludes it. */
    fun validate(d: Descriptor): String? {
        val engine = normalizeEngine(d.engine)
        if (d.kind == KIND_SERVER) {
            if (engine.isEmpty() || engine == "sqlite") return SKIP_UNKNOWN_ENGINE
            if (d.host.lowercase() !in LOOPBACK) return SKIP_DESCRIPTOR_INVALID
            if (d.port !in 1..65535) return SKIP_DESCRIPTOR_INVALID
            if (d.user.isNotEmpty() && !USER.matches(d.user)) return SKIP_DESCRIPTOR_INVALID
            if (d.defaultDatabase.isNotEmpty() && !DATABASE.matches(d.defaultDatabase)) return SKIP_DESCRIPTOR_INVALID
            if (!guestPathOk(d.passwordFile)) return SKIP_DESCRIPTOR_INVALID
            if (d.health !in HEALTH || d.databaseSource !in DB_SOURCES) return SKIP_DESCRIPTOR_INVALID
            return null
        }
        if (d.kind == KIND_LINKED) {
            if (!guestPathOk(d.config)) return SKIP_DESCRIPTOR_INVALID
            if (!SECTION.matches(d.section)) return SKIP_DESCRIPTOR_INVALID
            if (d.health !in HEALTH) return SKIP_DESCRIPTOR_INVALID
            return null
        }
        return SKIP_DESCRIPTOR_INVALID
    }

    /** The descriptor declared by one catalog entry, or null when it declares none. An engine
     *  descriptor lives in the existing `connection` block; a linked one in `database`. */
    fun descriptorFor(entry: JSONObject): Descriptor? {
        entry.optJSONObject("database")?.let { linked ->
            return Descriptor(
                kind = KIND_LINKED, engine = "", host = "", port = 0, user = "",
                defaultDatabase = "", databaseSource = "owner-config", passwordFile = null,
                health = linked.optString("health", "config"),
                config = linked.optString("config").ifEmpty { null },
                section = linked.optString("section", "database"),
            )
        }
        val conn = entry.optJSONObject("connection") ?: return null
        if (!conn.has("engine")) return null
        return Descriptor(
            kind = KIND_SERVER,
            engine = normalizeEngine(conn.optString("engine")),
            host = conn.optString("host", "127.0.0.1"),
            port = entry.optInt("port", 0),
            user = conn.optString("username"),
            defaultDatabase = conn.optString("database"),
            databaseSource = conn.optString("databaseSource", "default"),
            passwordFile = conn.optString("passwordFile").ifEmpty { null },
            health = conn.optString("health", "tcp"),
            config = null, section = "database",
        )
    }

    /**
     * Parses the `[database]` section of a Gitea/Forgejo app.ini. Only DB_TYPE/HOST/PORT/
     * NAME/PATH/USER are read — password keys (PASSWD/PASSWORD/…) are never looked at, so a
     * secret in the file cannot reach a record, a log or a response through this parser.
     * HOST may carry `:port`; an explicit PORT wins. Null when there is no `[database]`
     * section or no DB_TYPE in it.
     */
    fun parseAppIni(text: String): IniDb? {
        var section = ""
        var inDatabase = false
        val values = HashMap<String, String>()
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith(";") || line.startsWith("#")) continue
            if (line.startsWith("[") && line.endsWith("]")) {
                section = line.substring(1, line.length - 1).trim().lowercase()
                inDatabase = section == "database"
                continue
            }
            if (!inDatabase) continue
            val eq = line.indexOf('=')
            if (eq < 0) continue
            val key = line.substring(0, eq).trim().uppercase()
            if (key !in setOf("DB_TYPE", "HOST", "PORT", "NAME", "PATH", "USER", "USERNAME")) continue
            values[key] = iniValue(line.substring(eq + 1))
        }
        val type = values["DB_TYPE"].orEmpty()
        if ((!inDatabase && values.isEmpty()) || type.isEmpty()) return null
        var host = values["HOST"].orEmpty()
        var port = values["PORT"]?.toIntOrNull() ?: 0
        if (port <= 0 && host.isNotEmpty()) {
            val cut = host.lastIndexOf(':')
            if (cut > 0 && host.substring(cut + 1).toIntOrNull() != null) {
                port = host.substring(cut + 1).toInt()
                host = host.substring(0, cut)
            }
        }
        return IniDb(
            type = type, host = host.trim('[', ']'), port = port,
            name = values["NAME"].orEmpty(), path = values["PATH"].orEmpty(),
            user = values["USER"].orEmpty().ifEmpty { values["USERNAME"].orEmpty() },
        )
    }

    private fun iniValue(raw: String): String {
        var v = raw.trim()
        if (v.startsWith("\"") || v.startsWith("'")) {
            val close = v.indexOf(v[0], 1)
            if (close > 0) return v.substring(1, close)
        }
        val cut = v.indexOf(';').let { if (it < 0) v.length else it }
        val hash = v.indexOf('#').let { if (it < 0) v.length else it }
        return v.substring(0, minOf(cut, hash)).trim()
    }

    /**
     * Builds the registry from [candidates]: linked records first (their databases merge
     * into the engine record they point at), then engine records. One record per module id,
     * in candidate order; every candidate that yields no record yields a named skip.
     */
    fun buildRegistry(candidates: List<Candidate>): Registry {
        val seen = HashSet<String>()
        val ordered = candidates.filter { seen.add(it.id) }
        val records = ArrayList<Record>()
        val skipped = ArrayList<Skip>()
        val linkedByEngine = LinkedHashMap<String, MutableList<String>>()

        for (c in ordered) {
            if (c.descriptor?.kind != KIND_LINKED) continue
            val (record, skip) = linkedOutcome(c)
            if (record != null) {
                records += record
                if (record.engine in setOf("mariadb", "postgres") && record.database.isNotEmpty()) {
                    val list = linkedByEngine.getOrPut(record.engine) { ArrayList() }
                    if (record.database !in list) list += record.database
                }
            } else skipped += skip!!
        }
        for (c in ordered) {
            if (c.descriptor?.kind == KIND_LINKED) continue
            val engineKey = c.descriptor?.let { normalizeEngine(it.engine) } ?: ""
            val (record, skip) = engineOutcome(c, linkedByEngine[engineKey].orEmpty())
            if (record != null) records += record else skipped += skip!!
        }
        records.sortBy { ordered.indexOfFirst { c -> c.id == it.id } }
        skipped.sortBy { ordered.indexOfFirst { c -> c.id == it.id } }
        return Registry(records, skipped)
    }

    private fun skip(id: String, reason: String) = null to Skip(id, reason)

    private fun engineOutcome(c: Candidate, linkedDatabases: List<String>): Pair<Record?, Skip?> {
        if (!c.installed) return skip(c.id, SKIP_NOT_INSTALLED)
        val d = c.descriptor ?: return skip(c.id, SKIP_NO_DESCRIPTOR)
        validate(d)?.let { return skip(c.id, it) }
        val engine = normalizeEngine(d.engine)
        val databases = linkedDatabases.toMutableList()
            .apply { if (d.defaultDatabase.isNotEmpty() && d.defaultDatabase !in this) add(d.defaultDatabase) }
        val diagnostics = if (c.passwordReadable) emptyList() else listOf(DIAG_PASSWORD_UNREADABLE)
        return Record(
            id = c.id, name = c.name, kind = KIND_SERVER, engine = engine,
            host = d.host.lowercase(), port = d.port, user = d.user,
            database = d.defaultDatabase, databases = databases.filter { it.isNotEmpty() }.distinct(),
            owner = c.id, ownerName = c.name, state = c.state ?: "unknown",
            running = isAlive(c.state), health = healthOf(c.state), source = SOURCE_CATALOG,
            passwordFile = d.passwordFile, passwordAvailable = c.passwordReadable,
            diagnostics = diagnostics,
        ) to null
    }

    private fun linkedOutcome(c: Candidate): Pair<Record?, Skip?> {
        if (!c.installed) return skip(c.id, SKIP_NOT_INSTALLED)
        val d = c.descriptor ?: return skip(c.id, SKIP_NO_DESCRIPTOR)
        validate(d)?.let { return skip(c.id, it) }
        val text = c.iniText ?: return skip(c.id, SKIP_CONFIG_MISSING)
        val ini = parseAppIni(text) ?: return skip(c.id, SKIP_CONFIG_INVALID)
        val engine = normalizeEngine(ini.type)
        if (engine.isEmpty()) return skip(c.id, SKIP_UNKNOWN_ENGINE)
        val baseState = c.state ?: "unknown"
        if (engine == "sqlite") {
            val path = ini.path.ifEmpty { null }
            return Record(
                id = c.id, name = c.name, kind = KIND_LINKED, engine = engine,
                host = "", port = 0, user = ini.user,
                database = ini.name.ifEmpty { ini.path }, databases = listOf(ini.name.ifEmpty { ini.path }).filter { it.isNotEmpty() },
                owner = c.id, ownerName = c.name, state = STATE_EMBEDDED,
                running = isAlive(baseState), health = STATE_EMBEDDED, source = SOURCE_APP_INI,
                passwordFile = null, passwordAvailable = false,
                filePresent = c.sqliteFilePresent, path = path,
                diagnostics = if (c.sqliteFilePresent) emptyList() else listOf(DIAG_EMBEDDED_FILE_MISSING),
            ) to null
        }
        // External engine: the record states the configured engine honestly, loopback or not.
        if (ini.host.isEmpty() || !HOST_TEXT.matches(ini.host)) return skip(c.id, SKIP_CONFIG_INVALID)
        if (ini.name.isNotEmpty() && !DATABASE.matches(ini.name)) return skip(c.id, SKIP_CONFIG_INVALID)
        if (ini.user.isNotEmpty() && !USER.matches(ini.user)) return skip(c.id, SKIP_CONFIG_INVALID)
        val port = ini.port.takeIf { it in 1..65535 } ?: defaultPort(engine)
        if (port !in 1..65535) return skip(c.id, SKIP_CONFIG_INVALID)
        return Record(
            id = c.id, name = c.name, kind = KIND_LINKED, engine = engine,
            host = ini.host, port = port, user = ini.user,
            database = ini.name, databases = listOf(ini.name).filter { it.isNotEmpty() },
            owner = c.id, ownerName = c.name, state = baseState,
            running = isAlive(baseState), health = healthOf(baseState), source = SOURCE_APP_INI,
            passwordFile = null, passwordAvailable = false,
        ) to null
    }
}


