/**
 * Pure file-transfer hub policy (REQ-20261230-011): settings validation, sandboxed root
 * mapping, PBKDF2 verifier generation, connection URLs and audit shaping.
 *
 * Zero Android imports — pure Kotlin/JDK + org.json, unit-tested in FileTransferCoreTest.kt.
 * Default-off: every protocol starts disabled, plaintext FTP requires an explicit
 * acknowledgement, ports must be unprivileged (>= 1024), anonymous login never exists, and
 * verifiers carry only a salted PBKDF2-HMAC-SHA256 hash (never the password).
 */
package dev.phoneserver

import org.json.JSONArray
import org.json.JSONObject
import java.nio.file.Path
import java.nio.file.Paths
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/** One file-transfer user as stored: metadata plus salted PBKDF2 verifier, never a password. */
data class FileTransferUser(
    val name: String,
    val saltHex: String,
    val hashHex: String,
    val iterations: Int,
    val readOnly: Boolean,
    val createdAt: Long,
)

/** Effective hub settings (persisted as prefs; validated by [FileTransferCore.validate]). */
data class FileTransferSettings(
    val enabled: Boolean = false,
    /** Explicit FTPS listener (AUTH TLS) on [ftpPort]. */
    val ftpEnabled: Boolean = false,
    /** Plaintext FTP (explicitly unencrypted); default off, needs [acknowledgePlaintext]. */
    val ftpPlainEnabled: Boolean = false,
    /** WebDAV over HTTPS on [webdavPort]. */
    val webdavEnabled: Boolean = false,
    val ftpPort: Int = FileTransferCore.DEFAULT_FTP_PORT,
    val webdavPort: Int = FileTransferCore.DEFAULT_WEBDAV_PORT,
    val bindHost: String = FileTransferCore.DEFAULT_BIND_HOST,
    val passiveMin: Int = FileTransferCore.DEFAULT_PASSIVE_MIN,
    val passiveMax: Int = FileTransferCore.DEFAULT_PASSIVE_MAX,
    /** Global read-only toggle: blocks every write over FTP/FTPS/WebDAV. */
    val readOnly: Boolean = true,
    /** Logical allowed roots (resolved to directories inside the app's files dir). */
    val roots: List<String> = listOf("home", "www"),
) {
    val anyProtocol: Boolean get() = ftpEnabled || ftpPlainEnabled || webdavEnabled
}

data class FileTransferCheck(val ok: Boolean, val error: String? = null)

/** Connection endpoint shown in the dashboard (ready to copy). */
data class FileTransferEndpoint(
    val protocol: String,
    val label: String,
    val url: String,
    val port: Int,
    val tls: Boolean,
    val warning: String? = null,
)

object FileTransferCore {
    const val DEFAULT_FTP_PORT = 2121
    const val DEFAULT_WEBDAV_PORT = 8444
    const val DEFAULT_BIND_HOST = "127.0.0.1"
    const val DEFAULT_PASSIVE_MIN = 50000
    const val DEFAULT_PASSIVE_MAX = 50100
    const val MAX_PASSIVE_SPAN = 200
    const val MAX_FILE_BYTES: Long = 256L * 1024 * 1024
    const val MAX_CONNECTIONS = 16
    const val IDLE_TIMEOUT_SECONDS = 300
    const val PBKDF2_ITERATIONS = 120_000
    const val SALT_BYTES = 16
    const val HASH_BYTES = 32
    const val MIN_PASSWORD_LENGTH = 12
    const val MAX_PASSWORD_LENGTH = 256
    const val MAX_USERNAME_LENGTH = 32
    const val MAX_ROOTS = 4

    /** Logical root names the app maps to real directories (never arbitrary host paths). */
    val ROOT_NAMES: Set<String> = setOf("home", "www", "apps")

    /** Ports Phone Server itself uses or reserves; unprivileged range is 1024..65535. */
    val RESERVED_PORTS: Set<Int> = setOf(8080, 8800, 8801, 8022, 4096, 3000, 1053, 8443, 8854, 8090, 8091, 8446)

    val BIND_HOSTS: Set<String> = setOf("127.0.0.1", "0.0.0.0")
    private val HOSTNAME = Regex("^[A-Za-z0-9](?:[A-Za-z0-9.-]{0,251}[A-Za-z0-9])?$")
    val USERNAME = Regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,31}$")

    /** Unambiguous password alphabet (no 0/O/1/l/I) for generated credentials. */
    const val PASSWORD_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ" +
        "abcdefghijkmnopqrstuvwxyz23456789"
    const val GENERATED_PASSWORD_LENGTH = 24

    fun validPort(port: Int): Boolean = port in 1024..65535 && port !in RESERVED_PORTS

    /** Validate a bind host: loopback, all interfaces, an IP literal or a hostname token. */
    fun validBindHost(host: String): Boolean {
        val h = host.trim()
        if (h.isEmpty() || h.length > 253) return false
        if (h in BIND_HOSTS) return true
        if (h.contains("://") || h.contains("/") || h.contains(" ")) return false
        if (h.count { it == ':' } > 1 && !h.contains('.')) return true // bare IPv6 literal
        return HOSTNAME.matches(h)
    }

    /** Full settings validation; [acknowledgePlaintext] gates the unencrypted FTP listener. */
    fun validate(s: FileTransferSettings, acknowledgePlaintext: Boolean = false): FileTransferCheck {
        if (s.passiveMin < 1024 || s.passiveMax > 65535 || s.passiveMin > s.passiveMax) {
            return FileTransferCheck(false, "passive port range must be within 1024-65535 and min <= max")
        }
        if (s.passiveMax - s.passiveMin > MAX_PASSIVE_SPAN) {
            return FileTransferCheck(false, "passive port range is too wide (max $MAX_PASSIVE_SPAN ports)")
        }
        if (!validPort(s.ftpPort)) return FileTransferCheck(false, "FTP/FTPS port must be 1024-65535 and not reserved")
        if (!validPort(s.webdavPort)) return FileTransferCheck(false, "WebDAV port must be 1024-65535 and not reserved")
        if ((s.ftpEnabled || s.ftpPlainEnabled) && s.webdavEnabled && s.ftpPort == s.webdavPort) {
            return FileTransferCheck(false, "FTP/FTPS and WebDAV cannot share the same port")
        }
        if (!validBindHost(s.bindHost)) return FileTransferCheck(false, "bind host must be 127.0.0.1, 0.0.0.0, an IP or a hostname")
        if (s.roots.isEmpty()) return FileTransferCheck(false, "at least one allowed root is required")
        if (s.roots.size > MAX_ROOTS) return FileTransferCheck(false, "at most $MAX_ROOTS allowed roots")
        if (s.roots.any { it !in ROOT_NAMES }) return FileTransferCheck(false, "unknown root: only ${ROOT_NAMES.joinToString(", ")} are allowed")
        if (s.roots.distinct().size != s.roots.size) return FileTransferCheck(false, "duplicate allowed root")
        if (s.ftpPlainEnabled && !acknowledgePlaintext) {
            return FileTransferCheck(false, "plaintext FTP sends passwords unencrypted; send acknowledgePlaintext=true to enable it")
        }
        if (s.enabled && !s.anyProtocol) {
            return FileTransferCheck(false, "enable at least one protocol (FTPS, plain FTP or WebDAV) or turn the hub off")
        }
        return FileTransferCheck(true)
    }

    /**
     * Resolve an allowed root name under [baseDir] and keep it inside it. Returns null when
     * the name is unknown or the resolved path escapes the base directory.
     */
    fun safeRootPath(baseDir: String, rootName: String): String? {
        if (rootName !in ROOT_NAMES) return null
        return try {
            val base: Path = Paths.get(baseDir).toAbsolutePath().normalize()
            val target = base.resolve(rootName).normalize()
            if (target != base && !target.startsWith(base)) return null
            target.toString()
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Check that a client-supplied path stays under one of the canonical allowed roots.
     * Rejects `..`, NUL, absolute escapes and symlink escapes when [canonical] is provided.
     */
    fun isPathInsideRoots(candidate: String, roots: List<String>, canonical: (String) -> String? = { null }): Boolean {
        if (candidate.isEmpty() || candidate.contains('\u0000')) return false
        val parts = candidate.replace('\\', '/').split('/').filter { it.isNotEmpty() }
        if (parts.any { it == "." || it == ".." }) return false
        if (Regex("^[A-Za-z]:").containsMatchIn(candidate)) return false
        for (root in roots) {
            val base = try { Paths.get(root).toAbsolutePath().normalize() } catch (_: Exception) { continue }
            val raw = try { Paths.get(candidate.replace('\\', '/')) } catch (_: Exception) { continue }
            val target = try { (if (raw.isAbsolute) raw else base.resolve(raw)).normalize() } catch (_: Exception) { continue }
            if (!target.startsWith(base)) continue
            val realBase = canonical(base.toString())?.let { runCatching { Paths.get(it).toAbsolutePath().normalize() }.getOrNull() }
            if (realBase != null) {
                val realTarget = canonical(target.toString())?.let { runCatching { Paths.get(it).toAbsolutePath().normalize() }.getOrNull() } ?: continue
                if (!realTarget.startsWith(realBase)) continue
            }
            return true
        }
        return false
    }

    /** True when the candidate path resolves without escaping one of [roots]. */
    fun resolvedInsideRoots(candidate: String, roots: List<String>): Boolean = isPathInsideRoots(candidate, roots)

    fun usernameError(name: String): String? = when {
        name.isEmpty() -> "username is required"
        name.length > MAX_USERNAME_LENGTH -> "username is too long (max $MAX_USERNAME_LENGTH)"
        !USERNAME.matches(name) -> "username may only use letters, digits, dot, dash and underscore"
        else -> null
    }

    fun passwordError(password: String): String? = when {
        password.length < MIN_PASSWORD_LENGTH -> "password must be at least $MIN_PASSWORD_LENGTH characters"
        password.length > MAX_PASSWORD_LENGTH -> "password is too long"
        password.any { it.code < 0x20 || it.code == 0x7f } -> "password contains control characters"
        else -> null
    }

    /** Cryptographically strong password with [GENERATED_PASSWORD_LENGTH] unambiguous characters. */
    fun generatePassword(random: SecureRandom = SecureRandom()): String {
        val out = StringBuilder(GENERATED_PASSWORD_LENGTH)
        repeat(GENERATED_PASSWORD_LENGTH) { out.append(PASSWORD_ALPHABET[random.nextInt(PASSWORD_ALPHABET.length)]) }
        return out.toString()
    }

    fun randomSaltHex(random: SecureRandom = SecureRandom()): String {
        val salt = ByteArray(SALT_BYTES)
        random.nextBytes(salt)
        return salt.toHex()
    }

    /** PBKDF2-HMAC-SHA256 verifier bytes. The plaintext password is never stored. */
    fun pbkdf2(password: String, salt: ByteArray, iterations: Int = PBKDF2_ITERATIONS): ByteArray {
        require(iterations >= 10_000) { "iterations too low" }
        val spec = PBEKeySpec(password.toCharArray(), salt, iterations, HASH_BYTES * 8)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    /** Build a stored verifier for [password] (new salt each call). */
    fun makeUser(
        name: String,
        password: String,
        readOnly: Boolean,
        createdAt: Long,
        iterations: Int = PBKDF2_ITERATIONS,
        random: SecureRandom = SecureRandom(),
    ): FileTransferUser {
        val upper = name.uppercase()
        require(upper != "ANONYMOUS" && upper != "FTP") { "reserved username" }
        val salt = ByteArray(SALT_BYTES).also { random.nextBytes(it) }
        val hash = pbkdf2(password, salt, iterations)
        return FileTransferUser(name, salt.toHex(), hash.toHex(), iterations, readOnly, createdAt)
    }

    /** Constant-time verification against a stored verifier. */
    fun verifyPassword(user: FileTransferUser, password: String): Boolean {
        return try {
            val salt = user.saltHex.hexToBytes() ?: return false
            val expected = user.hashHex.hexToBytes() ?: return false
            val actual = pbkdf2(password, salt, user.iterations)
            MessageDigest.isEqual(expected, actual)
        } catch (_: Exception) {
            false
        }
    }

    /** Wire format read by the native daemon: verifiers only, never plaintext. */
    fun usersJson(users: List<FileTransferUser>): String {
        val arr = JSONArray()
        for (u in users) {
            arr.put(JSONObject()
                .put("name", u.name)
                .put("salt", u.saltHex)
                .put("hash", u.hashHex)
                .put("iterations", u.iterations)
                .put("readOnly", u.readOnly))
        }
        return JSONObject().put("users", arr).toString()
    }

    fun parseUsersJson(json: String): List<FileTransferUser> {
        val root = try { JSONObject(json) } catch (_: Exception) { return emptyList() }
        val arr = root.optJSONArray("users") ?: return emptyList()
        val out = ArrayList<FileTransferUser>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val name = o.optString("name")
            val salt = o.optString("salt")
            val hash = o.optString("hash")
            if (usernameError(name) != null || salt.isEmpty() || hash.isEmpty()) continue
            out += FileTransferUser(name, salt, hash, o.optInt("iterations", PBKDF2_ITERATIONS), o.optBoolean("readOnly", false), 0L)
        }
        return out
    }

    /** Ready-to-copy endpoints for the dashboard, given LAN and optional Tailscale hostnames. */
    fun endpoints(
        s: FileTransferSettings,
        lanHost: String?,
        tailscaleHost: String?,
        sshPort: Int,
    ): List<FileTransferEndpoint> {
        val out = ArrayList<FileTransferEndpoint>()
        val hosts = listOfNotNull(lanHost?.takeIf { it.isNotBlank() }, tailscaleHost?.takeIf { it.isNotBlank() })
            .ifEmpty { listOf("127.0.0.1") }
        for (host in hosts) {
            val label = if (host == "127.0.0.1") "loopback" else host
            out += FileTransferEndpoint("sftp", "SFTP ($label)", "sftp://$host:$sshPort", sshPort, true)
            if (s.ftpEnabled) out += FileTransferEndpoint("ftps", "FTPS ($label)", "ftps://$host:${s.ftpPort}", s.ftpPort, true)
            if (s.ftpPlainEnabled) out += FileTransferEndpoint("ftp", "FTP ($label)", "ftp://$host:${s.ftpPort}", s.ftpPort, false,
                "Unencrypted: password and files travel in plain text")
            if (s.webdavEnabled) out += FileTransferEndpoint("webdav", "WebDAV HTTPS ($label)", "https://$host:${s.webdavPort}", s.webdavPort, true)
        }
        return out
    }

    /** Single audit-friendly line: control characters removed, bounded, never credentials. */
    fun auditSummary(proto: String, event: String, user: String, path: String? = null): String {
        fun clean(v: String, max: Int) = v.replace(Regex("[\\x00-\\x1f\\x7f]"), "").take(max)
        val p = proto.lowercase().filter { it in 'a'..'z' }
        val e = clean(event, 32)
        val u = clean(user, 64)
        val pathPart = path?.let { " path=" + clean(it, 200) } ?: ""
        return "$p $e user=$u$pathPart".trim()
    }

    // --- T3 dashboard API helpers (REQ-20261230-011) ---

    /** Bounded tail of the audit log (bounded size + line count, control chars removed). */
    const val AUDIT_LIMIT = 200

    /** Project audit JSONL lines onto the allowed keys only (never file contents or credentials). */
    fun auditEvents(text: String, limit: Int = AUDIT_LIMIT): JSONArray {
        val out = JSONArray()
        val lines = text.split('\n').filter { it.isNotBlank() }.takeLast(limit)
        for (line in lines) {
            val o = try { JSONObject(line) } catch (_: Exception) { continue }
            if (!o.has("event")) continue
            val e = JSONObject()
            for (key in listOf("ts", "event", "protocol", "user", "action", "path", "status", "details")) {
                if (o.has(key)) e.put(key, cleanField(o.optString(key, ""), 512))
            }
            out.put(e)
        }
        return out
    }

    /** Strip control characters and bound the length. */
    fun cleanField(value: String, max: Int): String {
        val cleaned = value.replace(Regex("[\\x00-\\x1f\\x7f]"), " ")
        return if (cleaned.length > max) cleaned.substring(0, max) else cleaned
    }

    /**
     * Merge a partial settings JSON body over [current]; missing keys keep current.
     * Wrong types keep the current value instead of failing the merge.
     */
    fun settingsFrom(current: FileTransferSettings, body: JSONObject): FileTransferSettings {
        val roots: List<String> = when (val v = body.opt("roots")) {
            null -> current.roots
            is JSONArray -> (0 until v.length()).mapNotNull { v.opt(it) as? String }
            is String -> v.split(',', ' ').map { it.trim() }.filter { it.isNotEmpty() }
            else -> current.roots
        }
        fun bool(name: String, def: Boolean) = if (body.has(name)) body.optBoolean(name) else def
        fun int(name: String, def: Int) = if (body.has(name)) body.optInt(name, def) else def
        fun str(name: String, def: String) = if (body.has(name) && body.opt(name) is String) body.optString(name) else def
        return current.copy(
            enabled = bool("enabled", current.enabled),
            ftpEnabled = bool("ftpEnabled", current.ftpEnabled),
            ftpPlainEnabled = bool("ftpPlainEnabled", current.ftpPlainEnabled),
            webdavEnabled = bool("webdavEnabled", current.webdavEnabled),
            ftpPort = int("ftpPort", current.ftpPort),
            webdavPort = int("webdavPort", current.webdavPort),
            bindHost = str("bindHost", current.bindHost),
            passiveMin = int("passiveMin", current.passiveMin),
            passiveMax = int("passiveMax", current.passiveMax),
            readOnly = bool("readOnly", current.readOnly),
            roots = roots.map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        )
    }

    /** SHA-256 fingerprint of the first certificate in a PEM blob, colon-separated uppercase hex. */
    fun certFingerprint(pem: String): String? = try {
        val cf = java.security.cert.CertificateFactory.getInstance("X.509")
        val cert = cf.generateCertificate(pem.byteInputStream())
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(cert.encoded)
        digest.joinToString(":") { "%02X".format(it) }
    } catch (_: Exception) {
        null
    }

    /** Wire endpoints for the dashboard (ready to copy). */
    fun endpointsJson(endpoints: List<FileTransferEndpoint>): JSONArray {
        val out = JSONArray()
        for (e in endpoints) {
            out.put(JSONObject()
                .put("protocol", e.protocol)
                .put("label", e.label)
                .put("url", e.url)
                .put("port", e.port)
                .put("tls", e.tls)
                .put("warning", e.warning ?: JSONObject.NULL))
        }
        return out
    }

    /** Bounded tail of the audit log (last maxBytes, never more than one partial line). */
    fun readAuditText(file: java.io.File, maxBytes: Int = 256 * 1024): String {
        if (!file.isFile) return ""
        val bytes = runCatching { file.readBytes() }.getOrDefault(ByteArray(0))
        val start = if (bytes.size > maxBytes) bytes.size - maxBytes else 0
        val text = String(bytes, start, bytes.size - start, Charsets.UTF_8)
        return if (start > 0) text.substringAfter('\n', "") else text
    }

    /** Read stored PBKDF2 verifiers; missing file means no users. */
    fun readUsersFile(file: java.io.File): List<FileTransferUser> =
        if (file.isFile) parseUsersJson(runCatching { file.readText() }.getOrDefault("")) else emptyList()

    /** Write users atomically as verifiers only (0600), never plaintext passwords. */
    fun writeUsersFile(file: java.io.File, users: List<FileTransferUser>) {
        file.parentFile?.mkdirs()
        val tmp = java.io.File(file.parentFile ?: java.io.File("."), file.name + ".tmp")
        tmp.writeText(usersJson(users))
        // Owner read/write only: 0600.
        tmp.setReadable(false, false)
        tmp.setReadable(true, true)
        tmp.setWritable(false, false)
        tmp.setWritable(true, true)
        tmp.setExecutable(false, false)
        if (!tmp.renameTo(file)) {
            file.writeText(usersJson(users))
            file.setReadable(false, false)
            file.setReadable(true, true)
            file.setWritable(false, false)
            file.setWritable(true, true)
            file.setExecutable(false, false)
        }
    }

    private fun ByteArray.toHex(): String {
        val out = StringBuilder(size * 2)
        for (b in this) {
            val v = b.toInt() and 0xff
            out.append("0123456789abcdef"[v ushr 4]).append("0123456789abcdef"[v and 0xf])
        }
        return out.toString()
    }

    private fun String.hexToBytes(): ByteArray? {
        if (length % 2 != 0) return null
        val out = ByteArray(length / 2)
        for (i in out.indices) {
            val hi = "0123456789abcdef".indexOf(lowercase()[i * 2])
            val lo = "0123456789abcdef".indexOf(lowercase()[i * 2 + 1])
            if (hi < 0 || lo < 0) return null
            out[i] = ((hi shl 4) or lo).toByte()
        }
        return out
    }
}
