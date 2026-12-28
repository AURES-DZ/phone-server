package dev.phoneserver

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

class DatabasesCoreTest {
    @Test fun commentsAreStrippedButStringsKept() {
        assertEquals("SELECT 1", Sql.stripComments("-- hi\nSELECT 1 /* trailing */"))
        assertEquals("SELECT '-- not a comment', \"/* nor */\"", Sql.stripComments("SELECT '-- not a comment', \"/* nor */\""))
        assertEquals("SELECT 'it''s'", Sql.stripComments("/* a */SELECT 'it''s'"))
    }

    @Test fun onlyOneStatementRuns() {
        assertEquals("SELECT 1", Sql.single("SELECT 1;"))
        assertEquals("SELECT 1", Sql.single("SELECT 1 ; -- done\n;"))
        assertEquals("SELECT ';' FROM [a;b]", Sql.single("SELECT ';' FROM [a;b]"))
        for (bad in listOf("SELECT 1; DROP TABLE t", "SELECT 1; /* x */ SELECT 2", "", "  -- only a comment", ";"))
            assertThrows(IllegalArgumentException::class.java) { Sql.single(bad) }
    }

    @Test fun readStatementsAreRecognised() {
        for (s in listOf("SELECT * FROM t", "select replace(a, 'x', 'y') from t", "WITH x AS (SELECT 1) SELECT * FROM x",
            "PRAGMA table_info(\"t\")", "PRAGMA main.index_list(t)", "PRAGMA user_version", "EXPLAIN QUERY PLAN DELETE FROM t",
            "SELECT 'DELETE FROM t'", "SELECT \"update\" FROM t"))
            assertTrue(s, Sql.isRead(Sql.single(s)))
        for (s in listOf("DELETE FROM t", "INSERT INTO t VALUES (1)", "WITH x AS (SELECT 1) DELETE FROM t",
            "WITH x AS (SELECT 1) REPLACE INTO t SELECT * FROM x", "PRAGMA journal_mode = DELETE", "PRAGMA user_version=3",
            "PRAGMA wal_checkpoint", "PRAGMA cache_size(10)", "ATTACH 'x.db' AS x", "VACUUM", "/* SELECT */ DROP TABLE t", "VALUES (1)"))
            assertFalse(s, Sql.isRead(Sql.single(s)))
    }

    @Test fun selectsAreCappedOthersNot() {
        assertEquals("SELECT * FROM (\nSELECT a FROM t\n) LIMIT 1001", Sql.capped("SELECT a FROM t", 1000))
        assertTrue(Sql.capped("WITH x AS (SELECT 1) SELECT * FROM x", 5).endsWith("LIMIT 6"))
        assertEquals("PRAGMA table_info(t)", Sql.capped("PRAGMA table_info(t)", 5))
    }

    @Test fun identifiersAreQuoted() {
        assertEquals("\"plain\"", Sql.quote("plain"))
        assertEquals("\"a\"\"; DROP TABLE x; --\"", Sql.quote("a\"; DROP TABLE x; --"))
        val sql = Sql.browse("my table", listOf("id", "da\"ta"), "id", true, 50, 100)
        assertTrue(sql.contains("FROM \"my table\" ORDER BY \"id\" DESC LIMIT 50 OFFSET 100"))
        assertTrue(sql.contains("length(\"da\"\"ta\")"))
        assertThrows(IllegalArgumentException::class.java) { Sql.browse("t", listOf("id"), "nope", false, 1, 0) }
        assertEquals("SELECT count(*) FROM (SELECT 1 FROM \"t\" LIMIT 11)", Sql.count("t", 10))
    }

    @Test fun valuesBecomeJson() {
        assertEquals(JSONObject.NULL, DbValues.cell(null))
        assertEquals(5L, DbValues.cell(5L))
        assertEquals(1.5, DbValues.cell(1.5))
        assertEquals("Infinity", DbValues.cell(Double.POSITIVE_INFINITY))
        assertEquals("short", DbValues.cell("short"))
        val long = DbValues.cell("x".repeat(3000)) as JSONObject
        assertEquals(DbValues.TEXT_PREVIEW, long.getString("text").length)
        assertEquals(3000, long.getLong("size"))
        assertEquals(9000, (DbValues.cell("abc", 9000) as JSONObject).getLong("size"))
        val blob = DbValues.cell(ByteArray(40) { it.toByte() }) as JSONObject
        assertEquals(40, blob.getLong("blob"))
        assertEquals(64, blob.getString("hex").length)
        assertTrue(blob.getString("hex").startsWith("000102"))
        assertEquals(1000L, (DbValues.cell(byteArrayOf(1), 1000) as JSONObject).getLong("blob"))
    }

    @Test fun paramsAreTyped() {
        val p = DbValues.params(JSONArray("[null, true, 7, 2.5, \"s\", {\"hex\": \"00ff\"}]"))
        assertNull(p[0])
        assertEquals(1L, p[1])
        assertEquals(7L, p[2])
        assertEquals(2.5, p[3])
        assertEquals("s", p[4])
        assertArrayEquals(byteArrayOf(0, -1), p[5] as ByteArray)
        for (bad in listOf("[[1]]", "[{\"hex\": \"zz\"}]", "[{\"a\": 1}]"))
            assertThrows(IllegalArgumentException::class.java) { DbValues.params(JSONArray(bad)) }
    }

    @Test fun docFiltersBindEverything() {
        val (where, args) = Docs.where(JSONObject("{\"name\": \"x' OR 1=1\", \"n\": 3, \"ok\": true, \"gone\": null}"))
        assertFalse(where.contains("OR 1=1"))
        assertEquals(" WHERE json_type(data, ?) = 'null' AND json_type(data, ?) IN ('integer', 'real') AND json_extract(data, ?) = ?" +
            " AND json_type(data, ?) = 'text' AND json_extract(data, ?) = ? AND json_type(data, ?) = ?", where)
        assertEquals(listOf("$.\"gone\"", "$.\"n\"", "$.\"n\"", 3L, "$.\"name\"", "$.\"name\"", "x' OR 1=1", "$.\"ok\"", "true"), args)
        assertEquals("" to emptyList<Any?>(), Docs.where(JSONObject()))
        for (bad in listOf("{\"a\": [1]}", "{\"a\": {}}", "{\"a\\\"b\": 1}"))
            assertThrows(IllegalArgumentException::class.java) { Docs.where(JSONObject(bad)) }
    }

    @Test fun docFiltersMatchInMemoryToo() {
        val doc = JSONObject("{\"a\": 5, \"b\": \"5\", \"c\": true, \"d\": null}")
        assertTrue(Docs.matches(doc, JSONObject("{\"a\": 5.0, \"b\": \"5\", \"c\": true, \"d\": null}")))
        assertFalse(Docs.matches(doc, JSONObject("{\"a\": \"5\"}")))
        assertFalse(Docs.matches(doc, JSONObject("{\"b\": 5}")))
        assertFalse(Docs.matches(doc, JSONObject("{\"c\": 1}")))
        assertFalse(Docs.matches(doc, JSONObject("{\"missing\": null}")))
    }

    @Test fun docNamesAndMetaFields() {
        assertEquals("\"docs_notes-2\"", Docs.table("notes-2"))
        for (bad in listOf("", "a b", "a\"b", "../x", "x".repeat(65))) assertThrows(IllegalArgumentException::class.java) { Docs.table(bad) }
        assertThrows(IllegalArgumentException::class.java) { Docs.id("a/b") }
        val clean = Docs.clean(JSONObject("{\"_id\": \"x\", \"_created\": 1, \"title\": \"t\"}"))
        assertEquals(setOf("title"), clean.keys().asSequence().toSet())
        val out = Docs.output("x", clean.toString(), 1, 2)
        assertEquals("x", out.getString("_id"))
        assertEquals(2, out.getLong("_updated"))
    }

    @Test fun pathsStayInsideTheirRoot() {
        val base = Files.createTempDirectory("dbroot").toFile()
        val outside = Files.createTempDirectory("dbout").toFile()
        try {
            File(base, "var/lib").mkdirs()
            val db = File(base, "var/lib/app.db").apply { writeText("") }
            assertEquals(db.canonicalFile, DbFiles.resolve(base, "var/lib/app.db"))
            assertEquals(db.canonicalFile, DbFiles.resolve(base, "/var/lib/../lib/app.db"))
            for (bad in listOf("", "../x.db", "var/../../x.db", ".", "a\u0000b")) assertNull(bad, DbFiles.resolve(base, bad))
            // Windows does not canonicalise symlinks in File.canonicalFile, so the escape check cannot be
            // exercised there; Linux (the phones and CI) covers it.
            if (!System.getProperty("os.name").lowercase().startsWith("windows")) {
                Files.createSymbolicLink(File(base, "out").toPath(), outside.toPath())
                assertNull(DbFiles.resolve(base, "out/x.db"))
            }
        } finally {
            base.deleteRecursively()
            outside.deleteRecursively()
        }
    }

    @Test fun discoveryRulesAndHeaders() {
        assertTrue(DbFiles.candidate("home-assistant_v2.db"))
        assertTrue(DbFiles.candidate("x.SQLITE3"))
        assertFalse(DbFiles.candidate("x.db-wal"))
        assertTrue(DbFiles.skip("node_modules", 2, "home"))
        assertTrue(DbFiles.skip("usr", 1, "alpine"))
        assertFalse(DbFiles.skip("usr", 1, "home"))
        assertFalse(DbFiles.skip("var", 1, "alpine"))
        assertTrue(DbFiles.skip("deep", DbFiles.MAX_DEPTH + 1, "home"))
        val header = ByteArray(100).also { "SQLite format 3\u0000".toByteArray(Charsets.ISO_8859_1).copyInto(it) }
        assertTrue(DbFiles.isSqlite(header))
        assertFalse(DbFiles.isWal(header))
        header[18] = 2; header[19] = 2
        assertTrue(DbFiles.isWal(header))
        assertFalse(DbFiles.isSqlite(ByteArray(100)))
        assertFalse(DbFiles.isSqlite(header.copyOf(50)))
    }

    @Test fun ownersMatchTheLongestPrefix() {
        val owners = listOf("var/lib/jellyfin" to "Jellyfin", "srv/blog" to "Blog", "var/lib" to "Other")
        assertEquals("Jellyfin", DbFiles.owner("var/lib/jellyfin/data/library.db", owners))
        assertEquals("Other", DbFiles.owner("var/lib/jellyfin2/x.db", owners))
        assertEquals("Blog", DbFiles.owner("srv/blog/prisma/dev.db", owners))
        assertNull(DbFiles.owner("root/x.db", owners))
        assertEquals("All", DbFiles.owner("anything.db", listOf("" to "All")))
    }

    @Test fun dbTestPlansClientPingForStoredSuperuser() {
        val maria = DbTestCore.plan("mariadb", null, 0, null, null, 3306, storedCredentialAvailable = true)
        assertEquals(DbTestCore.KIND_CLIENT_PING, maria.kind)
        assertEquals("127.0.0.1", maria.host)
        assertEquals(3306, maria.port)
        assertEquals("root", maria.user)
        assertEquals("", maria.database)
        assertTrue(maria.storedCredential)
        assertEquals(DbTestCore.TIMEOUT_CLIENT_MS, maria.timeoutMs)
        assertEquals("mariadb", maria.argv[0])
        assertTrue(maria.argv.contains("--host=127.0.0.1"))
        assertTrue(maria.argv.contains("--port=3306"))
        assertTrue(maria.argv.contains("--user=root"))
        assertTrue(maria.argv.contains("--connect-timeout=3"))
        assertTrue(maria.argv.contains("--execute=SELECT 1"))
        assertFalse(maria.argv.contains(""))
        // The password is a guest-side file substitution, never a value in the plan.
        assertTrue(maria.argv.any { it.contains(DbTestCore.MARIADB_PASSWORD_FILE) })
        assertTrue(maria.script!!.contains(DbTestCore.MARIADB_PASSWORD_FILE))
        assertTrue(maria.script!!.contains("'--host=127.0.0.1'"))

        val withDb = DbTestCore.plan("mariadb", "localhost", 3306, "root", "gitea", 3306, storedCredentialAvailable = true)
        assertEquals("localhost", withDb.host)
        assertEquals("gitea", withDb.database)
        assertTrue(withDb.argv.contains("gitea"))

        val pg = DbTestCore.plan("postgres", null, 0, null, null, 5432, storedCredentialAvailable = true)
        assertEquals(DbTestCore.KIND_CLIENT_PING, pg.kind)
        assertEquals("postgres", pg.user)
        assertEquals("postgres", pg.database)
        assertEquals(listOf("su-exec", "postgres", "psql"), pg.argv.take(3))
        assertTrue(pg.argv.contains("--dbname=postgres"))
        assertTrue(pg.argv.contains("--no-password"))
        assertTrue(pg.script!!.startsWith("PGPASSWORD=\"\$(cat ${DbTestCore.POSTGRES_PASSWORD_FILE})\""))
        assertEquals("postgres", DbTestCore.engineOf("postgresql"))
        assertEquals("mariadb", DbTestCore.engineOf("mysql"))
        assertNull(DbTestCore.engineOf("jellyfin"))
    }

    @Test fun dbTestFallsBackToTcpWithoutStoredSuperuser() {
        // Another user's login can never borrow the stored superuser password.
        val other = DbTestCore.plan("mariadb", null, 3306, "alice", null, 3306, storedCredentialAvailable = true)
        assertEquals(DbTestCore.KIND_TCP, other.kind)
        assertEquals("alice", other.user)
        assertTrue(other.argv.isEmpty())
        assertNull(other.script)
        assertFalse(other.storedCredential)
        assertEquals(DbTestCore.TIMEOUT_TCP_MS, other.timeoutMs)

        // No stored credential on this phone: honest TCP even for the superuser.
        val noStored = DbTestCore.plan("postgres", null, 5432, "postgres", null, 5432, storedCredentialAvailable = false)
        assertEquals(DbTestCore.KIND_TCP, noStored.kind)

        // An engine with no client invocation in the codebase is TCP-only too.
        val unknown = DbTestCore.plan("redis", null, 6379, null, null, 6379, storedCredentialAvailable = true)
        assertEquals(DbTestCore.KIND_TCP, unknown.kind)
        assertEquals(6379, unknown.port)
    }

    @Test fun dbTestValidationIsLoopbackAndShellSafe() {
        assertEquals("localhost", DbTestCore.plan("mariadb", "LOCALHOST", 3306, null, null, 3306, false).host)
        assertEquals("::1", DbTestCore.plan("mariadb", "[::1]", 3306, null, null, 3306, false).host)
        assertEquals("127.0.0.1", DbTestCore.plan("mariadb", " ", 3306, null, null, 3306, false).host)
        for (bad in listOf("8.8.8.8", "192.168.1.5", "0.0.0.0", "db.internal", "db; rm -rf /", "127.0.0.1' --execute='x", "a b"))
            assertThrows(bad, IllegalArgumentException::class.java) {
                DbTestCore.plan("mariadb", bad, 3306, null, null, 3306, false)
            }
        assertThrows(IllegalArgumentException::class.java) { DbTestCore.plan("mariadb", null, 70000, null, null, 3306, false) }
        assertThrows(IllegalArgumentException::class.java) { DbTestCore.plan("mariadb", null, 0, null, null, 0, false) }
        for (badUser in listOf("bad user", "a'b", "a;rm", "-root", "x".repeat(65)))
            assertThrows(badUser, IllegalArgumentException::class.java) {
                DbTestCore.plan("mariadb", null, 3306, badUser, null, 3306, false)
            }
        for (badDb in listOf("bad/name", "a b", "a'b", "a;DROP"))
            assertThrows(badDb, IllegalArgumentException::class.java) {
                DbTestCore.plan("postgres", null, 5432, null, badDb, 5432, false)
            }
    }

    @Test fun dbTestResultsAreClassifiedAndSanitized() {
        val maria = DbTestCore.plan("mariadb", null, 3306, null, null, 3306, storedCredentialAvailable = true)
        val ok = DbTestCore.interpret(maria, 0, "1\n1 row in set (0.00 sec)", 12)
        assertTrue(ok.ok)
        assertEquals("ok", ok.detailCode)
        assertEquals(12L, ok.latencyMs)
        assertTrue(ok.detail.contains("SELECT 1 succeeded"))

        val denied = DbTestCore.interpret(maria, 1,
            "ERROR 1045 (28000): Access denied for user 'root'@'127.0.0.1' (using password: YES)", 40)
        assertFalse(denied.ok)
        assertEquals("auth_failed", denied.detailCode)
        assertTrue(denied.detail.contains("Access denied"))

        val pg = DbTestCore.plan("postgres", null, 5432, null, null, 5432, storedCredentialAvailable = true)
        assertEquals("auth_failed", DbTestCore.interpret(pg, 1,
            "psql: error: FATAL: password authentication failed for user \"postgres\"", 5).detailCode)
        assertEquals("unknown_database", DbTestCore.interpret(pg, 1,
            "psql: error: FATAL: database \"nope\" does not exist", 5).detailCode)
        assertEquals("unreachable", DbTestCore.interpret(pg, 1,
            "psql: error: connection to server at \"127.0.0.1\", port 5432 failed: Connection refused", 5).detailCode)
        assertEquals("client_unavailable", DbTestCore.interpret(maria, 127,
            "/bin/sh: mariadb: not found", 5).detailCode)
        assertEquals("client_error", DbTestCore.interpret(maria, 2, "something odd", 5).detailCode)

        // The password warning line is dropped and a leaked secret value is scrubbed and bounded.
        val clean = DbTestCore.sanitize(
            "WARNING: Using a password on the command line interface can be insecure.\nAccess denied for s3cr3t! " + "x".repeat(500),
            "s3cr3t!")
        assertFalse(clean.contains("s3cr3t"))
        assertFalse(clean.contains("command line interface"))
        assertTrue(clean.length <= DbTestCore.MAX_DETAIL)
        val scrubbed = DbTestCore.interpret(maria, 1, "Access denied near s3cr3t!", 5, "s3cr3t!")
        assertFalse(scrubbed.detail.contains("s3cr3t"))

        val tcpPlan = DbTestCore.plan("mariadb", null, 3306, "alice", null, 3306, storedCredentialAvailable = true)
        val tcpOk = DbTestCore.interpretTcp(tcpPlan, true, 7)
        assertTrue(tcpOk.ok)
        assertEquals("tcp_ok", tcpOk.detailCode)
        assertTrue(tcpOk.detail.contains("Login not checked"))
        val tcpDown = DbTestCore.interpretTcp(tcpPlan, false, DbTestCore.TIMEOUT_TCP_MS.toLong())
        assertFalse(tcpDown.ok)
        assertEquals("unreachable", tcpDown.detailCode)
        assertEquals("TCP", tcpDown.kind)
    }

    // ---- Wave 21: DbRegistryCore (server-engine + linked records) --------------------------------

    private fun engineDescriptor(engine: String = "mariadb", port: Int = 3306, host: String = "127.0.0.1",
        user: String = "root", database: String = "", passwordFile: String? = "/var/lib/mariadb/.initial-password") =
        DbRegistryCore.Descriptor(DbRegistryCore.KIND_SERVER, engine, host, port, user, database,
            if (database.isEmpty()) "linked" else "default", passwordFile, "client-ping", null, "database")

    private fun linkedDescriptor(config: String = "/var/lib/phoneserver-forgejo/conf/app.ini") =
        DbRegistryCore.Descriptor(DbRegistryCore.KIND_LINKED, "", "", 0, "", "", "owner-config", null, "config", config, "database")

    private fun candidate(id: String, name: String, descriptor: DbRegistryCore.Descriptor?, installed: Boolean = true,
        state: String? = "running", passwordReadable: Boolean = true, iniText: String? = null, sqliteFilePresent: Boolean = false) =
        DbRegistryCore.Candidate(id, name, descriptor, installed, state, passwordReadable, iniText, sqliteFilePresent)

    @Test fun registryDescriptorValidationNamesEachGate() {
        assertNull(DbRegistryCore.validate(engineDescriptor()))
        assertNull(DbRegistryCore.validate(engineDescriptor("postgres", 5432, user = "postgres", database = "postgres",
            passwordFile = "/var/lib/postgres/password")))
        assertEquals(DbRegistryCore.SKIP_UNKNOWN_ENGINE, DbRegistryCore.validate(engineDescriptor(engine = "redis", port = 6379)))
        assertEquals(DbRegistryCore.SKIP_UNKNOWN_ENGINE, DbRegistryCore.validate(engineDescriptor(engine = "sqlite", port = 0)))
        assertEquals(DbRegistryCore.SKIP_DESCRIPTOR_INVALID, DbRegistryCore.validate(engineDescriptor(port = 70000)))
        assertEquals(DbRegistryCore.SKIP_DESCRIPTOR_INVALID, DbRegistryCore.validate(engineDescriptor(port = 0)))
        assertEquals(DbRegistryCore.SKIP_DESCRIPTOR_INVALID, DbRegistryCore.validate(engineDescriptor(host = "8.8.8.8")))
        assertEquals(DbRegistryCore.SKIP_DESCRIPTOR_INVALID, DbRegistryCore.validate(engineDescriptor(passwordFile = null)))
        assertEquals(DbRegistryCore.SKIP_DESCRIPTOR_INVALID, DbRegistryCore.validate(engineDescriptor(passwordFile = "relative/pass")))
        assertEquals(DbRegistryCore.SKIP_DESCRIPTOR_INVALID, DbRegistryCore.validate(engineDescriptor(passwordFile = "/var/lib/../etc/pass")))
        assertNull(DbRegistryCore.validate(linkedDescriptor()))
        assertEquals(DbRegistryCore.SKIP_DESCRIPTOR_INVALID, DbRegistryCore.validate(linkedDescriptor("conf/app.ini")))
        assertEquals("mariadb", DbRegistryCore.normalizeEngine("mysql"))
        assertEquals("mariadb", DbRegistryCore.normalizeEngine(" MariaDB "))
        assertEquals("postgres", DbRegistryCore.normalizeEngine("postgresql"))
        assertEquals("sqlite", DbRegistryCore.normalizeEngine("sqlite3"))
        assertEquals("", DbRegistryCore.normalizeEngine("mssql"))
    }

    @Test fun registryAppIniParsesMysqlSqlitePostgresWithoutSecrets() {
        val forgejo = DbRegistryCore.parseAppIni(
            "[server]\nHTTP_PORT = 13001\n[database]\nDB_TYPE = mysql\nHOST = 127.0.0.1:3306\nNAME = forgejo\nUSER = forgejo\nPASSWD = s3cr3t-never-read\n")
        assertNotNull(forgejo)
        assertEquals("mysql", forgejo!!.type)
        assertEquals("127.0.0.1", forgejo.host)
        assertEquals(3306, forgejo.port)
        assertEquals("forgejo", forgejo.name)
        assertEquals("forgejo", forgejo.user)
        assertFalse(forgejo.toString().contains("s3cr3t"))

        val explicitPort = DbRegistryCore.parseAppIni("[DATABASE]\ndb_type = postgres\nhost = localhost\nPORT = 5433\nname = \"immich\"\nPASSWORD = hunter2\n")
        assertNotNull(explicitPort)
        assertEquals("postgres", explicitPort!!.type)
        assertEquals("localhost", explicitPort.host)
        assertEquals(5433, explicitPort.port)
        assertEquals("immich", explicitPort.name)
        assertFalse(explicitPort.toString().contains("hunter2"))

        val gitea = DbRegistryCore.parseAppIni("[database]\nDB_TYPE = sqlite3\nPATH = /var/lib/phoneserver-gitea/data/gitea.db ; the embedded file\n")
        assertEquals("sqlite3", gitea!!.type)
        assertEquals("/var/lib/phoneserver-gitea/data/gitea.db", gitea.path)

        assertNull(DbRegistryCore.parseAppIni("[server]\nHTTP_PORT = 13000\n"))
        assertNull(DbRegistryCore.parseAppIni("[database]\nHOST = 127.0.0.1\n"))
        assertNull(DbRegistryCore.parseAppIni(""))
    }

    @Test fun registryPasswordUnavailableStillYieldsRecord() {
        val reg = DbRegistryCore.buildRegistry(listOf(
            candidate("mariadb", "MariaDB", engineDescriptor(), passwordReadable = false),
            candidate("postgres", "PostgreSQL", engineDescriptor("postgres", 5432, user = "postgres", database = "postgres",
                passwordFile = "/var/lib/postgres/password"), installed = false),
        ))
        val maria = reg.byId("mariadb")
        assertNotNull(maria)
        assertEquals("mariadb", maria!!.engine)
        assertEquals("127.0.0.1", maria.host)
        assertEquals(3306, maria.port)
        assertFalse(maria.passwordAvailable)
        assertEquals(listOf(DbRegistryCore.DIAG_PASSWORD_UNREADABLE), maria.diagnostics)
        assertEquals("", maria.password)
        assertEquals(DbRegistryCore.Skip("postgres", DbRegistryCore.SKIP_NOT_INSTALLED), reg.skipped.single())
    }

    @Test fun registrySkipTaxonomyCoversEveryGate() {
        val reg = DbRegistryCore.buildRegistry(listOf(
            candidate("mariadb", "MariaDB", null),
            candidate("postgres", "PostgreSQL", engineDescriptor("redis", 6379)),
            candidate("forgejo", "Forgejo", linkedDescriptor(), iniText = null),
            candidate("gitea", "Gitea", linkedDescriptor("/var/lib/phoneserver-gitea/conf/app.ini"), iniText = "[server]\nHTTP_PORT = 13000\n"),
            candidate("bogus", "Bogus", engineDescriptor(port = 70000)),
        ))
        assertTrue(reg.records.isEmpty())
        assertEquals(mapOf(
            "mariadb" to DbRegistryCore.SKIP_NO_DESCRIPTOR,
            "postgres" to DbRegistryCore.SKIP_UNKNOWN_ENGINE,
            "forgejo" to DbRegistryCore.SKIP_CONFIG_MISSING,
            "gitea" to DbRegistryCore.SKIP_CONFIG_INVALID,
            "bogus" to DbRegistryCore.SKIP_DESCRIPTOR_INVALID,
        ), reg.skipped.associate { it.id to it.reason })
    }

    @Test fun registryLinkedForgejoMysqlAndGiteaEmbedded() {
        val forgejoIni = "[database]\nDB_TYPE = mysql\nHOST = 127.0.0.1:3306\nNAME = forgejo\nUSER = forgejo\nPASSWD = s3cr3t-never-read\n"
        val giteaIni = "[database]\nDB_TYPE = sqlite3\nPATH = /var/lib/phoneserver-gitea/data/gitea.db\n"
        val reg = DbRegistryCore.buildRegistry(listOf(
            candidate("forgejo", "Forgejo", linkedDescriptor(), iniText = forgejoIni),
            candidate("gitea", "Gitea", linkedDescriptor("/var/lib/phoneserver-gitea/conf/app.ini"),
                iniText = giteaIni, sqliteFilePresent = false),
            candidate("mariadb", "MariaDB", engineDescriptor()),
        ))
        val forgejo = reg.byId("forgejo")!!
        assertEquals(DbRegistryCore.KIND_LINKED, forgejo.kind)
        assertEquals("mariadb", forgejo.engine)
        assertEquals("127.0.0.1", forgejo.host)
        assertEquals(3306, forgejo.port)
        assertEquals("forgejo", forgejo.database)
        assertEquals(DbRegistryCore.SOURCE_APP_INI, forgejo.source)
        assertEquals("forgejo", forgejo.owner)
        assertFalse(forgejo.toString().contains("s3cr3t"))
        // The engine record names the linked database it serves.
        assertEquals(listOf("forgejo"), reg.byId("mariadb")!!.databases)

        val gitea = reg.byId("gitea")!!
        assertEquals("sqlite", gitea.engine)
        assertEquals(DbRegistryCore.STATE_EMBEDDED, gitea.state)
        assertEquals(DbRegistryCore.STATE_EMBEDDED, gitea.health)
        assertEquals("/var/lib/phoneserver-gitea/data/gitea.db", gitea.path)
        assertEquals(false, gitea.filePresent)
        assertEquals(listOf(DbRegistryCore.DIAG_EMBEDDED_FILE_MISSING), gitea.diagnostics)

        val present = DbRegistryCore.buildRegistry(listOf(
            candidate("gitea", "Gitea", linkedDescriptor("/var/lib/phoneserver-gitea/conf/app.ini"),
                iniText = giteaIni, sqliteFilePresent = true),
        ))
        assertEquals(true, present.byId("gitea")!!.filePresent)
        assertTrue(present.byId("gitea")!!.diagnostics.isEmpty())

        val unknown = DbRegistryCore.buildRegistry(listOf(
            candidate("forgejo", "Forgejo", linkedDescriptor(), iniText = "[database]\nDB_TYPE = mssql\nHOST = db\nNAME = x\n"),
        ))
        assertEquals(DbRegistryCore.SKIP_UNKNOWN_ENGINE, unknown.skipped.single().reason)
    }

    @Test fun registryBackfillIsIdempotentAndKeyedById() {
        val candidates = listOf(
            candidate("mariadb", "MariaDB", engineDescriptor()),
            candidate("forgejo", "Forgejo", linkedDescriptor(),
                iniText = "[database]\nDB_TYPE = mysql\nHOST = 127.0.0.1:3306\nNAME = forgejo\n"),
            candidate("postgres", "PostgreSQL", engineDescriptor("postgres", 5432, user = "postgres", database = "postgres",
                passwordFile = "/var/lib/postgres/password"), installed = false),
        )
        val once = DbRegistryCore.buildRegistry(candidates)
        val twice = DbRegistryCore.buildRegistry(candidates + candidates)
        assertEquals(once, twice)
        assertEquals(2, twice.records.size)
        assertEquals(listOf("forgejo"), twice.byId("mariadb")!!.databases)
        assertEquals(listOf(DbRegistryCore.Skip("postgres", DbRegistryCore.SKIP_NOT_INSTALLED)), twice.skipped)
    }

    @Test fun registryHealthVerdictMapping() {
        assertEquals("running", DbRegistryCore.healthOf("running"))
        assertEquals("starting", DbRegistryCore.healthOf("starting"))
        assertEquals("starting", DbRegistryCore.healthOf("sleeping"))
        assertEquals("starting", DbRegistryCore.healthOf("degraded"))
        assertEquals("stopped", DbRegistryCore.healthOf("stopped"))
        assertEquals("stopped", DbRegistryCore.healthOf("backoff"))
        assertEquals("stopped", DbRegistryCore.healthOf("failed"))
        assertEquals("unknown", DbRegistryCore.healthOf(null))
        assertEquals("unknown", DbRegistryCore.healthOf("whatever"))
        assertEquals("embedded", DbRegistryCore.healthOf("embedded"))
        assertTrue(DbRegistryCore.isAlive("running"))
        assertTrue(DbRegistryCore.isAlive("starting"))
        assertFalse(DbRegistryCore.isAlive("stopped"))
        assertFalse(DbRegistryCore.isAlive(null))
    }

    @Test fun registryDescriptorsParseFromCatalogJson() {
        val maria = DbRegistryCore.descriptorFor(JSONObject(
            """{"id":"mariadb","port":3306,"connection":{"username":"root","passwordFile":"/var/lib/mariadb/.initial-password","engine":"mariadb","host":"127.0.0.1","database":"","databaseSource":"linked","health":"client-ping"}}"""))!!
        assertEquals(DbRegistryCore.KIND_SERVER, maria.kind)
        assertEquals("mariadb", maria.engine)
        assertEquals(3306, maria.port)
        assertEquals("root", maria.user)
        assertEquals("/var/lib/mariadb/.initial-password", maria.passwordFile)
        assertEquals("linked", maria.databaseSource)
        assertNull(DbRegistryCore.validate(maria))

        val forgejo = DbRegistryCore.descriptorFor(JSONObject(
            """{"id":"forgejo","port":13001,"database":{"kind":"linked","config":"/var/lib/phoneserver-forgejo/conf/app.ini","section":"database","health":"config"}}"""))!!
        assertEquals(DbRegistryCore.KIND_LINKED, forgejo.kind)
        assertEquals("/var/lib/phoneserver-forgejo/conf/app.ini", forgejo.config)
        assertNull(DbRegistryCore.validate(forgejo))

        assertNull(DbRegistryCore.descriptorFor(JSONObject("""{"id":"jellyfin","port":8096}""")))
        assertNull(DbRegistryCore.descriptorFor(JSONObject(
            """{"id":"unknownmod","port":9999,"connection":{"username":"moduser","passwordFile":"/var/lib/unknownmod/password"}}""")))
    }
}

