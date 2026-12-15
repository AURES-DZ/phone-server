package dev.phoneserver

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.ProtocolException
import java.net.URI
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Locale
import java.util.TimeZone

/**
 * A failed cloud transport step, classified for [CloudBackupCore.healthOf]. Messages
 * never carry credentials, the Authorization header, or a URL with userinfo (core
 * target validation already rejects userinfo endpoints).
 */
class WebDavException(
    val kind: CloudBackupCore.ErrorKind,
    message: String,
    val status: Int = 0,
) : IOException(message)

/**
 * The minimal synchronous surface [WebDavCloudSync] drives. [WebDavCloudClient]
 * implements it over HttpURLConnection; tests implement it with an in-memory fake so
 * the upload/verify/delete ordering is provable without a server.
 */
interface WebDavTransport {
    fun ensureCollection()

    /** The destination's sealed backups as manifest entries (sidecar-joined, see client docs). */
    fun listRemoteObjects(): List<CloudBackupCore.RemoteObject>

    /** Raw PUT of [bytes] at [key]; throws [WebDavException] on failure. */
    fun putObject(key: String, bytes: ByteArray)

    /** GET of [key], never returning more than [capBytes] bytes; null when absent (404). */
    fun getObject(key: String, capBytes: Long): ByteArray?

    /** DELETE of [key]; true when the server removed it, false when it was already gone. */
    fun deleteObject(key: String): Boolean
}

/** What one cloud sync run did; [health] is [CloudBackupCore.healthOf] of [attempt]. */
data class CloudSyncOutcome(
    val ok: Boolean,
    val verified: Boolean,
    val uploaded: Boolean,
    val deletedKeys: List<String>,
    val failedDeletes: Int,
    val quarantinedCount: Int,
    val attempt: CloudBackupCore.Attempt,
    val health: CloudBackupCore.HealthVerdict,
    val detail: String,
)

/**
 * WebDAV transport for cloud backups (wave 17, first transport slice of ROADMAP
 * "Cloud backup targets"; Drive/S3 are deferred). HttpURLConnection only, Basic auth
 * from the credential record, https enforced by [CloudBackupCore.targetErrors]
 * (loopback http only with the target's explicit flag).
 *
 * Storage layout inside the target's collection ([CloudBackupCore.Target.prefix]):
 * - `<backup>.psbackup.sealed` — one sealed copy. Wire format is the seal header JSON
 *   on its own line, then the AES-GCM ciphertext ([CloudBackupCore.SealedCopy]), so a
 *   later restore wave can re-open it with [downloadSealed] + openWithPassphrase.
 * - `<backup>.psbackup.sealed.meta.json` — the sidecar manifest for that copy
 *   {key,size,sha256,plainSha256,createdAt,complete,sealHeader}, where size/sha256
 *   describe the sealed container bytes. PROPFIND carries no SHA-256, so this sidecar
 *   is what lets [listObjects] hand the retention planner real RemoteObjects: an
 *   object without a valid sidecar, or whose listed size disagrees with its sidecar,
 *   comes back complete=false and is quarantined by the planner, never deleted.
 *
 * Credential/passphrase contract (SecretStore, "config" prefs):
 * - "cloudBackup.targets" — JSON array of targets ([CloudBackupCore.targetsFromJsonText]).
 * - "cloudBackup.<id>.credential" ([CloudBackupCore.credentialSecretName]) —
 *   `{"username","password","passphrase","keyVersion"?}`. The client reads only
 *   username/password for Basic auth (plus keyVersion); the passphrase is an explicit
 *   constructor/sync parameter, taken from that record by the caller.
 * Secrets are never logged: every line this file emits goes through
 * [CloudBackupCore.sanitizeLogLine] (AuditCore.redact).
 *
 * Known device risk, deliberately not worked around in this slice: PROPFIND/MKCOL via
 * `setRequestMethod` is rejected with ProtocolException by some HttpURLConnection
 * method allowlists. That surfaces as an UNREACHABLE cloud failure (local and peer
 * copies unaffected); the deferred device round-trip must confirm it on a real phone
 * and server before this leg is relied on.
 */
class WebDavCloudClient(
    val target: CloudBackupCore.Target,
    credentialJson: String?,
    passphraseChars: CharArray? = null,
) : WebDavTransport {

    private val credential: Credential = parseCredential(credentialJson)
        ?: throw WebDavException(
            CloudBackupCore.ErrorKind.AUTH_EXPIRED,
            "cloud credential missing or malformed",
        )

    /** Seal key version from the credential record (default 1); rotation re-keys new copies only. */
    val keyVersion: Int = keyVersionFromCredentialJson(credentialJson)

    private val passphraseCopy: CharArray? = passphraseChars?.copyOf()

    init {
        require(target.kind == CloudBackupCore.Kind.WEBDAV) { "WebDavCloudClient needs a WEBDAV target" }
        val errs = CloudBackupCore.targetErrors(target)
        require(errs.isEmpty()) { "invalid WebDAV target: ${errs.joinToString(",")}" }
    }

    // --- collection / listing -------------------------------------------------------------

    /** MKCOLs every missing prefix level, parents first; already-there (405) is success. */
    override fun ensureCollection() {
        val urls = collectionUrls(target.endpoint, target.prefix)
        for ((index, url) in urls.withIndex()) {
            var result = request("MKCOL", url, null, RESPONSE_CAP_BYTES)
            if (result.status == 409 && index > 0) {
                // A parent vanished under us (race or partial server): recreate, then retry once.
                request("MKCOL", urls[index - 1], null, RESPONSE_CAP_BYTES)
                result = request("MKCOL", url, null, RESPONSE_CAP_BYTES)
            }
            when (result.status) {
                200, 201, 204, 205, 405 -> Unit
                else -> throw WebDavException(
                    errorKindForStatus(result.status),
                    "MKCOL failed with HTTP ${result.status}",
                    result.status,
                )
            }
        }
    }

    /** Raw PROPFIND depth-1 entries with hrefs already mapped to collection-relative keys. */
    fun listListedObjects(): List<ListedObject> {
        val url = collectionUrl(target.endpoint, target.prefix)
        val res = request(
            "PROPFIND", url, PROPFIND_BODY, PROPFIND_CAP_BYTES,
            headers = mapOf("Depth" to "1", "Content-Type" to "application/xml; charset=utf-8"),
        )
        return when (res.status) {
            200, 207 -> parsePropfind(String(res.body, Charsets.UTF_8)).mapNotNull { raw ->
                val key = keyFromHref(raw.href, target.endpoint, target.prefix) ?: return@mapNotNull null
                ListedObject(key, raw.size, raw.etag, raw.lastModified, raw.isCollection)
            }
            404 -> emptyList()
            else -> throw WebDavException(
                errorKindForStatus(res.status),
                "PROPFIND failed with HTTP ${res.status}",
                res.status,
            )
        }
    }

    override fun listRemoteObjects(): List<CloudBackupCore.RemoteObject> = listObjects()

    /**
     * The sealed backups in the collection as [CloudBackupCore.RemoteObject]s, joined
     * with their sidecars. Objects whose sidecar is missing/invalid, or whose listed
     * size disagrees with the sidecar, are returned complete=false with whatever hash
     * is known, so the retention planner quarantines them instead of trusting them.
     */
    fun listObjects(): List<CloudBackupCore.RemoteObject> {
        val out = mutableListOf<CloudBackupCore.RemoteObject>()
        for (entry in listListedObjects()) {
            if (entry.isCollection || !entry.key.endsWith(SEALED_SUFFIX)) continue
            val meta = try {
                downloadObject(metaKey(entry.key), META_CAP_BYTES)?.let { metaFromJsonBytes(it) }
            } catch (_: Exception) {
                null
            }
            out += when {
                meta == null || meta.key != entry.key ->
                    CloudBackupCore.RemoteObject(entry.key, entry.size ?: -1L, "", entry.lastModified, false)
                entry.size != null && entry.size != meta.size ->
                    CloudBackupCore.RemoteObject(entry.key, entry.size, meta.sha256, meta.createdAt, false)
                else ->
                    CloudBackupCore.RemoteObject(entry.key, meta.size, meta.sha256, meta.createdAt, meta.complete)
            }
        }
        return out.sortedBy { it.key }
    }

    // --- object transfer ------------------------------------------------------------------

    override fun putObject(key: String, bytes: ByteArray) = putBytes(key, bytes, "application/octet-stream")

    private fun putBytes(key: String, bytes: ByteArray, contentType: String) {
        val url = objectUrl(target.endpoint, target.prefix, key)
            ?: throw IllegalArgumentException("unsafe cloud key: $key")
        val res = request(
            "PUT", url, bytes, RESPONSE_CAP_BYTES,
            headers = mapOf("Content-Type" to contentType),
            readTimeoutMs = TRANSFER_READ_TIMEOUT_MS,
        )
        if (res.status !in 200..299) {
            throw WebDavException(errorKindForStatus(res.status), "PUT failed with HTTP ${res.status}", res.status)
        }
    }

    /**
     * PUTs one sealed copy and its sidecar (container first, sidecar second, so a
     * crash in between leaves a quarantined orphan, never a trusted partial copy).
     * Returns the manifest entry the copy is listed by afterwards.
     */
    fun uploadSealed(
        key: String,
        sealed: CloudBackupCore.SealedCopy,
        createdAt: Long = System.currentTimeMillis(),
        plainSha256: String = "",
    ): CloudBackupCore.RemoteObject {
        val container = containerBytes(sealed)
        putObject(key, container)
        val meta = metaJsonText(key, container, plainSha256, createdAt, sealed.header)
        putBytes(metaKey(key), meta.toByteArray(Charsets.UTF_8), "application/json")
        return CloudBackupCore.RemoteObject(
            key, container.size.toLong(), CloudBackupCore.sha256Hex(container), createdAt, true,
        )
    }

    override fun getObject(key: String, capBytes: Long): ByteArray? = downloadObject(key, capBytes)

    /** GET of [key]; null on 404, [WebDavException] past [capBytes] or on HTTP failure. */
    fun downloadObject(key: String, capBytes: Long): ByteArray? {
        val url = objectUrl(target.endpoint, target.prefix, key)
            ?: throw IllegalArgumentException("unsafe cloud key: $key")
        val res = request(
            "GET", url, null, capBytes,
            readTimeoutMs = if (capBytes > 1024L * 1024L) TRANSFER_READ_TIMEOUT_MS else READ_TIMEOUT_MS,
        )
        return when (res.status) {
            200, 206 -> res.body
            404 -> null
            else -> throw WebDavException(
                errorKindForStatus(res.status),
                "GET failed with HTTP ${res.status}",
                res.status,
            )
        }
    }

    /** The sealed copy at [key], re-opened from its container; null when absent or malformed. */
    fun downloadSealed(key: String, capBytes: Long): CloudBackupCore.SealedCopy? =
        downloadObject(key, capBytes)?.let { parseContainer(it) }

    override fun deleteObject(key: String): Boolean {
        val url = objectUrl(target.endpoint, target.prefix, key)
            ?: throw IllegalArgumentException("unsafe cloud key: $key")
        val res = request("DELETE", url, null, RESPONSE_CAP_BYTES)
        return when (res.status) {
            200, 202, 204 -> true
            404 -> false
            else -> throw WebDavException(
                errorKindForStatus(res.status),
                "DELETE failed with HTTP ${res.status}",
                res.status,
            )
        }
    }

    /**
     * One full sync of a plain backup against this target (see [WebDavCloudSync.sync]):
     * seal, upload, verify the fresh remote copy, and only then prune. Uses the
     * passphrase given at construction; empty/absent passphrase reports a skipped,
     * unverified outcome without touching the network.
     */
    fun syncBackup(
        sourceName: String,
        plain: ByteArray,
        now: Long = System.currentTimeMillis(),
        policy: CloudBackupCore.RetentionPolicy = CloudBackupCore.RetentionPolicy(),
        verifyDownloadCapBytes: Long = DEFAULT_VERIFY_DOWNLOAD_CAP_BYTES,
        log: (String) -> Unit = {},
    ): CloudSyncOutcome = WebDavCloudSync.sync(
        transport = this,
        targetId = target.id,
        sourceName = sourceName,
        plain = plain,
        passphrase = passphraseCopy ?: CharArray(0),
        now = now,
        policy = policy,
        verifyDownloadCapBytes = verifyDownloadCapBytes,
        keyVersion = keyVersion,
        log = log,
    )

    // --- HTTP plumbing --------------------------------------------------------------------

    private class HttpResult(val status: Int, val body: ByteArray)

    private fun request(
        method: String,
        url: String,
        body: ByteArray?,
        capBytes: Long,
        headers: Map<String, String> = emptyMap(),
        readTimeoutMs: Int = READ_TIMEOUT_MS,
    ): HttpResult {
        var currentMethod = method
        var currentUrl = url
        var currentBody = body
        var redirects = 0
        while (true) {
            var redirectTo: String? = null
            var conn: HttpURLConnection? = null
            try {
                conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = currentMethod
                    connectTimeout = CONNECT_TIMEOUT_MS
                    readTimeout = readTimeoutMs
                    instanceFollowRedirects = false
                    setRequestProperty("Authorization", basicAuthHeader(credential.username, credential.password))
                    setRequestProperty("User-Agent", "PhoneServer-CloudBackup/1.0")
                    headers.forEach { (name, value) -> setRequestProperty(name, value) }
                    if (currentBody != null) {
                        doOutput = true
                        setFixedLengthStreamingMode(currentBody.size)
                        outputStream.use { it.write(currentBody) }
                    }
                }
                val status = conn.responseCode
                val location = conn.getHeaderField("Location")
                if (status in REDIRECT_CODES && !location.isNullOrBlank()) {
                    if (++redirects > MAX_REDIRECTS) {
                        throw WebDavException(CloudBackupCore.ErrorKind.UNREACHABLE, "cloud server redirected too often")
                    }
                    redirectTo = URL(URL(currentUrl), location).toString()
                    if (status == 303) {
                        currentMethod = "GET"
                        currentBody = null
                    }
                } else {
                    val stream = if (status in 200..299) conn.inputStream else conn.errorStream
                    val bytes = stream?.use { readCapped(it, capBytes) } ?: ByteArray(0)
                    return HttpResult(status, bytes)
                }
            } catch (e: WebDavException) {
                throw e
            } catch (_: ProtocolException) {
                throw WebDavException(
                    CloudBackupCore.ErrorKind.UNREACHABLE,
                    "HTTP method $currentMethod not supported by this device's HTTP stack",
                )
            } catch (e: IOException) {
                throw WebDavException(
                    CloudBackupCore.ErrorKind.UNREACHABLE,
                    "cloud request failed (${e.javaClass.simpleName})",
                )
            } finally {
                conn?.disconnect()
            }
            // Redirect hop: Authorization is re-applied above, as HttpURLConnection
            // would otherwise drop custom headers across redirects.
            currentUrl = redirectTo ?: throw WebDavException(
                CloudBackupCore.ErrorKind.UNREACHABLE, "cloud redirect without a target",
            )
        }
    }

    private fun readCapped(stream: java.io.InputStream, capBytes: Long): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val n = stream.read(buf)
            if (n < 0) break
            total += n
            if (total > capBytes) {
                throw WebDavException(CloudBackupCore.ErrorKind.UNKNOWN, "cloud response too large")
            }
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

        /** Basic-auth credential parsed from the credential record; password "" when absent. */
        data class Credential(val username: String, val password: String)

    companion object {
        const val CONNECT_TIMEOUT_MS = 10_000
        const val READ_TIMEOUT_MS = 30_000
        const val TRANSFER_READ_TIMEOUT_MS = 120_000
        const val MAX_REDIRECTS = 3
        const val PROPFIND_CAP_BYTES: Long = 8L * 1024 * 1024
        const val META_CAP_BYTES: Long = 64L * 1024
        const val RESPONSE_CAP_BYTES: Long = 1024L * 1024

        /**
         * Post-upload verification downloads the fresh copy to hash it only when the
         * sealed container is at most this large; larger copies verify by the fresh
         * listing's size plus the sidecar SHA-256 (the outcome detail names which ran).
         */
        const val DEFAULT_VERIFY_DOWNLOAD_CAP_BYTES: Long = 16L * 1024 * 1024

        const val MAX_LISTED_RESPONSES = 5000
        const val SEALED_SUFFIX = ".sealed"

        private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
        private val PROPFIND_BODY = (
            "<?xml version=\"1.0\" encoding=\"utf-8\"?>" +
                "<propfind xmlns=\"DAV:\"><prop>" +
                "<getcontentlength/><getetag/><getlastmodified/><resourcetype/>" +
                "</prop></propfind>"
            ).toByteArray(Charsets.UTF_8)

        // Hand-rolled tolerant scanner instead of DOM: no DTD/entity surface at all,
        // and real-world multistatus variants (any prefix, missing fields) parse the
        // same way. See RoutinesCore's hardened DOM use for feed parsing; a listing
        // needs only five scalar fields per response.
        private val RESPONSE_RE = Regex(
            """<([A-Za-z_][\w.-]*:)?response(?:\s[^>]*)?>(.*?)</(?:[A-Za-z_][\w.-]*:)?response\s*>""",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
        )
        private val COLLECTION_RE = Regex(
            """<(?:[A-Za-z_][\w.-]*:)?collection(?:\s[^>]*)?/?>""",
            RegexOption.IGNORE_CASE,
        )
        private val ENTITY_RE = Regex("""&(#x[0-9a-fA-F]+|#\d+|[A-Za-z]+);""")
        private val TAG_RE = Regex("""<[^>]*>""")


        /** One PROPFIND entry after href-to-key mapping; [size] null when the server omits it. */
        data class ListedObject(
            val key: String,
            val size: Long?,
            val etag: String?,
            val lastModified: Long,
            val isCollection: Boolean,
        )

        /** One raw multistatus response as the scanner sees it, before key mapping. */
        data class RawEntry(
            val href: String,
            val size: Long?,
            val etag: String?,
            val lastModified: Long,
            val isCollection: Boolean,
        )

        /** The parsed sidecar manifest of one sealed copy. */
        data class SealedMeta(
            val key: String,
            val size: Long,
            val sha256: String,
            val createdAt: Long,
            val complete: Boolean,
            val plainSha256: String,
            val header: CloudBackupCore.SealHeader?,
        )

        // --- credentials ------------------------------------------------------------------

        /**
         * Tolerant parse of the credential record: username is required (trimmed),
         * password defaults to "" when absent (anonymous-password DAV accounts),
         * unknown fields are ignored, malformed JSON is null.
         */
        fun parseCredential(jsonText: String?): Credential? {
            if (jsonText.isNullOrBlank()) return null
            return try {
                val o = JSONObject(jsonText)
                val username = o.optString("username").trim()
                if (username.isEmpty()) null else Credential(username, o.optString("password"))
            } catch (_: Exception) {
                null
            }
        }

        /** The passphrase field of the credential record, or null when absent/malformed. */
        fun passphraseFromCredentialJson(jsonText: String?): String? {
            if (jsonText.isNullOrBlank()) return null
            return try {
                JSONObject(jsonText).optString("passphrase").takeIf { it.isNotEmpty() }
            } catch (_: Exception) {
                null
            }
        }

        /** The optional keyVersion field of the credential record (default 1, at least 1). */
        fun keyVersionFromCredentialJson(jsonText: String?): Int {
            if (jsonText.isNullOrBlank()) return 1
            return try {
                JSONObject(jsonText).optInt("keyVersion", 1).coerceAtLeast(1)
            } catch (_: Exception) {
                1
            }
        }

        fun basicAuthHeader(username: String, password: String): String =
            "Basic " + Base64.getEncoder().encodeToString("$username:$password".toByteArray(Charsets.UTF_8))

        fun errorKindForStatus(code: Int): CloudBackupCore.ErrorKind = when {
            code == 401 || code == 403 -> CloudBackupCore.ErrorKind.AUTH_EXPIRED
            code == 507 || code == 413 -> CloudBackupCore.ErrorKind.QUOTA
            code == 408 || code == 429 || code == 404 || code in 500..599 -> CloudBackupCore.ErrorKind.UNREACHABLE
            else -> CloudBackupCore.ErrorKind.UNKNOWN
        }

        // --- URL building / href mapping --------------------------------------------------

        /** Percent-encodes one path segment (unreserved characters pass through). */
        fun encodeSegment(segment: String): String {
            val unreserved = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~"
            val sb = StringBuilder()
            for (b in segment.toByteArray(Charsets.UTF_8)) {
                val v = b.toInt() and 0xFF
                if (v < 128 && unreserved.indexOf(v.toChar()) >= 0) sb.append(v.toChar())
                else sb.append('%').append("%02X".format(v))
            }
            return sb.toString()
        }

        /** Percent-decodes UTF-8 (%XX bytes); invalid sequences and '+' stay literal (path rules). */
        fun percentDecode(s: String): String {
            val out = ByteArrayOutputStream()
            var i = 0
            while (i < s.length) {
                val c = s[i]
                val v = if (c == '%' && i + 2 < s.length) s.substring(i + 1, i + 3).toIntOrNull(16) else null
                if (v != null) {
                    out.write(v)
                    i += 3
                } else {
                    out.write(c.toString().toByteArray(Charsets.UTF_8))
                    i++
                }
            }
            return String(out.toByteArray(), Charsets.UTF_8)
        }

        /** A collection-relative key is safe to address when no segment escapes the prefix. */
        fun isSafeKey(key: String): Boolean {
            if (key.isBlank()) return false
            if (key.any { it.code < 0x20 || it.code == 0x7f || it == '\\' }) return false
            val segments = key.split('/')
            return segments.none { it.isEmpty() || it == ".." }
        }

        /**
         * The encoded collection URL for each cumulative prefix level, parents first,
         * each ending in '/'. Empty prefix -> empty list (the endpoint root is assumed
         * to exist already; ensureCollection is then a no-op).
         */
        fun collectionUrls(endpoint: String, prefix: String): List<String> {
            val base = endpoint.trim().trimEnd('/')
            if (base.isEmpty()) return emptyList()
            val out = mutableListOf<String>()
            var current = base
            for (segment in prefix.split('/').filter { it.isNotEmpty() }) {
                current += "/" + encodeSegment(segment)
                out += "$current/"
            }
            return out
        }

        /** The collection URL itself (trailing slash), whether or not [prefix] is empty. */
        fun collectionUrl(endpoint: String, prefix: String): String =
            collectionUrls(endpoint, prefix).lastOrNull() ?: (endpoint.trim().trimEnd('/') + "/")

        /** The encoded URL of [key] inside the collection, or null when the key is unsafe. */
        fun objectUrl(endpoint: String, prefix: String, key: String): String? {
            if (!isSafeKey(key)) return null
            return collectionUrl(endpoint, prefix) +
                key.split('/').joinToString("/") { encodeSegment(it) }
        }

        /** Decoded collection path (leading '/', no trailing '/') used to map hrefs back to keys. */
        fun collectionPath(endpoint: String, prefix: String): String {
            val endpointPath = try {
                URI(endpoint.trim()).path ?: ""
            } catch (_: Exception) {
                ""
            }
            val parts = (listOf(endpointPath.trimEnd('/')) + prefix.split('/').filter { it.isNotEmpty() })
                .filter { it.isNotEmpty() }
            val joined = parts.joinToString("/").trimStart('/')
            return if (joined.isEmpty()) "/" else "/$joined"
        }

        /**
         * Maps a PROPFIND href (absolute URL or absolute path, percent-encoded) to its
         * collection-relative key. The collection itself, hrefs outside the collection,
         * relative hrefs, and unsafe keys all map to null.
         */
        fun keyFromHref(href: String, endpoint: String, prefix: String): String? {
            val raw = href.trim()
            if (raw.isEmpty()) return null
            val path = when {
                raw.startsWith("http://", ignoreCase = true) || raw.startsWith("https://", ignoreCase = true) ->
                    try {
                        URI(raw).rawPath ?: return null
                    } catch (_: Exception) {
                        return null
                    }
                raw.startsWith("/") -> raw
                else -> return null
            }
            val cut = path.indexOfAny(charArrayOf('?', '#'))
            val decoded = percentDecode(if (cut >= 0) path.substring(0, cut) else path)
            val base = collectionPath(endpoint, prefix)
            val basePrefix = if (base == "/") "/" else "$base/"
            if (decoded == base || decoded == basePrefix) return null
            if (!decoded.startsWith(basePrefix)) return null
            val key = decoded.substring(basePrefix.length)
            return if (isSafeKey(key)) key else null
        }

        // --- PROPFIND scanner -------------------------------------------------------------

        /**
         * Tolerant multistatus scan: every `<response>` block (any namespace prefix)
         * yields its href, getcontentlength, getetag, getlastmodified (epoch millis,
         * 0 when unparseable) and collection flag. Blocks without an href are skipped,
         * malformed input yields an empty list, and at most [MAX_LISTED_RESPONSES]
         * entries are returned. Never throws.
         */
        fun parsePropfind(xml: String): List<RawEntry> {
            if (xml.isBlank()) return emptyList()
            val out = mutableListOf<RawEntry>()
            for (match in RESPONSE_RE.findAll(xml)) {
                if (out.size >= MAX_LISTED_RESPONSES) break
                val block = match.groupValues[2]
                val href = elementText(block, "href")?.takeIf { it.isNotBlank() } ?: continue
                out += RawEntry(
                    href = href,
                    size = elementText(block, "getcontentlength")?.toLongOrNull(),
                    etag = elementText(block, "getetag"),
                    lastModified = parseHttpDate(elementText(block, "getlastmodified").orEmpty()),
                    isCollection = COLLECTION_RE.containsMatchIn(block),
                )
            }
            return out
        }

        private fun elementText(block: String, localName: String): String? {
            val re = Regex(
                """<(?:[A-Za-z_][\w.-]*:)?$localName(?:\s[^>]*)?>(.*?)</(?:[A-Za-z_][\w.-]*:)?$localName\s*>""",
                setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
            )
            val inner = re.find(block)?.groupValues?.get(1) ?: return null
            return unescapeXml(TAG_RE.replace(inner, "")).trim()
        }

        /** Single-pass XML entity unescape (no double-decoding of `&amp;lt;`). */
        fun unescapeXml(s: String): String = ENTITY_RE.replace(s) { match ->
            val entity = match.groupValues[1]
            fun codePoint(cp: Int): String =
                if (cp in 1..0x10FFFF) String(Character.toChars(cp)) else match.value
            when {
                entity.startsWith("#x") || entity.startsWith("#X") ->
                    entity.substring(2).toIntOrNull(16)?.let { codePoint(it) } ?: match.value
                entity.startsWith("#") ->
                    entity.substring(1).toIntOrNull()?.let { codePoint(it) } ?: match.value
                else -> mapOf(
                    "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'",
                )[entity] ?: match.value
            }
        }

        /** HTTP-date (RFC 1123/850/asctime) to epoch millis; 0 when unparseable. */
        fun parseHttpDate(text: String): Long {
            val trimmed = text.trim()
            if (trimmed.isEmpty()) return 0L
            val attempts = listOf(
                "EEE, dd MMM yyyy HH:mm:ss zzz" to false,
                "EEEE, dd-MMM-yy HH:mm:ss zzz" to false,
                "EEE MMM dd HH:mm:ss yyyy" to true,
            )
            for ((pattern, gmt) in attempts) {
                val format = SimpleDateFormat(pattern, Locale.US).apply {
                    isLenient = false
                    if (gmt) timeZone = TimeZone.getTimeZone("GMT")
                }
                try {
                    format.parse(trimmed)?.let { return it.time }
                } catch (_: Exception) {
                    // try the next date syntax
                }
            }
            return 0L
        }

        // --- sealed container + sidecar ---------------------------------------------------

        /** The object key a backup file name uploads under (`<name>.sealed`), or null when unsafe. */
        fun sourceKey(sourceName: String): String? {
            val name = sourceName.trim()
            if (!isSafeKey(name) || name.contains('/')) return null
            return name + SEALED_SUFFIX
        }

        fun metaKey(key: String): String = "$key.meta.json"

        /** Seal header JSON line + ciphertext: the bytes stored at the object key. */
        fun containerBytes(sealed: CloudBackupCore.SealedCopy): ByteArray {
            val head = CloudBackupCore.sealHeaderToJson(sealed.header).toString()
                .toByteArray(Charsets.UTF_8)
            return head + byteArrayOf(10.toByte()) + sealed.ciphertext
        }

        /** Inverse of [containerBytes]; null when the header line is missing or invalid. */
        fun parseContainer(bytes: ByteArray): CloudBackupCore.SealedCopy? {
            var newline = -1
            for (i in bytes.indices) {
                if (bytes[i] == 10.toByte()) {
                    newline = i
                    break
                }
            }
            if (newline <= 0) return null
            val header = CloudBackupCore.sealHeaderFromJsonText(
                String(bytes, 0, newline, Charsets.UTF_8),
            ) ?: return null
            return CloudBackupCore.SealedCopy(header, bytes.copyOfRange(newline + 1, bytes.size))
        }

        /** The sidecar manifest text for a sealed container about to be uploaded. */
        fun metaJsonText(
            key: String,
            container: ByteArray,
            plainSha256: String,
            createdAt: Long,
            header: CloudBackupCore.SealHeader,
        ): String = JSONObject()
            .put("key", key)
            .put("size", container.size.toLong())
            .put("sha256", CloudBackupCore.sha256Hex(container))
            .put("plainSha256", plainSha256.trim().lowercase())
            .put("createdAt", createdAt)
            .put("complete", true)
            .put("sealHeader", CloudBackupCore.sealHeaderToJson(header))
            .toString()

        fun metaFromJsonBytes(bytes: ByteArray): SealedMeta? =
            metaFromJsonText(String(bytes, Charsets.UTF_8))

        /**
         * Tolerant sidecar parse: null when the key is blank, the size is negative, or
         * the SHA-256 is malformed — and also when a present seal header is invalid
         * (the copy then fails closed as quarantined at listing time). A missing
         * `complete` defaults to false.
         */
        fun metaFromJsonText(text: String?): SealedMeta? {
            if (text.isNullOrBlank()) return null
            return try {
                val o = JSONObject(text)
                val key = o.optString("key").trim()
                if (key.isEmpty()) return null
                val size = o.optLong("size", -1L)
                if (size < 0) return null
                val sha = o.optString("sha256").trim().lowercase()
                if (!CloudBackupCore.isSha256Hex(sha)) return null
                val header = if (o.has("sealHeader") && !o.isNull("sealHeader")) {
                    CloudBackupCore.sealHeaderFromJson(o.optJSONObject("sealHeader")) ?: return null
                } else {
                    null
                }
                SealedMeta(
                    key = key,
                    size = size,
                    sha256 = sha,
                    createdAt = o.optLong("createdAt", 0L),
                    complete = o.optBoolean("complete", false),
                    plainSha256 = o.optString("plainSha256").trim().lowercase(),
                    header = header,
                )
            } catch (_: Exception) {
                null
            }
        }
    }
}

/**
 * One cloud sync run against a [WebDavTransport], in the only safe order:
 * list, plan (core retention), upload the fresh sealed copy FIRST, verify the fresh
 * remote copy from a fresh listing (size + sidecar SHA-256 via
 * [CloudBackupCore.verifyEntry], plus a download hash when the container is within
 * [verifyDownloadCapBytes]), and only then apply the plan's deletes — object first,
 * sidecar second. Any failure before verification withholds every delete, so the
 * last good copy can never be pruned by a run that did not land its replacement.
 * Everything is reported as a [CloudSyncOutcome] whose attempt/health come from the
 * pure core; the caller logs `detail` (already sanitized here).
 */
object WebDavCloudSync {

    fun sync(
        transport: WebDavTransport,
        targetId: String,
        sourceName: String,
        plain: ByteArray,
        passphrase: CharArray,
        now: Long,
        policy: CloudBackupCore.RetentionPolicy = CloudBackupCore.RetentionPolicy(),
        verifyDownloadCapBytes: Long = WebDavCloudClient.DEFAULT_VERIFY_DOWNLOAD_CAP_BYTES,
        keyVersion: Int = 1,
        kdfIterations: Int = CloudBackupCore.KDF_ITERATIONS,
        salt: ByteArray = CloudBackupCore.newSalt(),
        nonce: ByteArray = CloudBackupCore.newNonce(),
        log: (String) -> Unit = {},
    ): CloudSyncOutcome {
        fun finish(
            ok: Boolean,
            verified: Boolean,
            uploaded: Boolean,
            deleted: List<String>,
            failedDeletes: Int,
            quarantined: Int,
            kind: CloudBackupCore.ErrorKind,
            detail: String,
        ): CloudSyncOutcome {
            val attempt = CloudBackupCore.Attempt(ok, kind, now, if (ok) 0 else 1)
            return CloudSyncOutcome(
                ok = ok,
                verified = verified,
                uploaded = uploaded,
                deletedKeys = deleted,
                failedDeletes = failedDeletes,
                quarantinedCount = quarantined,
                attempt = attempt,
                health = CloudBackupCore.healthOf(attempt),
                detail = CloudBackupCore.sanitizeLogLine(detail),
            )
        }

        fun logLine(line: String) = log(CloudBackupCore.sanitizeLogLine(line))

        val key = WebDavCloudClient.sourceKey(sourceName)
            ?: return finish(
                false, false, false, emptyList(), 0, 0,
                CloudBackupCore.ErrorKind.UNKNOWN,
                "invalid backup file name; cloud copy skipped",
            )
        if (passphrase.isEmpty()) {
            return finish(
                false, false, false, emptyList(), 0, 0,
                CloudBackupCore.ErrorKind.UNKNOWN,
                "no cloud passphrase configured; cloud copy skipped",
            )
        }
        if (targetId.isBlank()) {
            return finish(
                false, false, false, emptyList(), 0, 0,
                CloudBackupCore.ErrorKind.UNKNOWN,
                "no cloud target id; cloud copy skipped",
            )
        }

        var uploaded = false
        try {
            transport.ensureCollection()
            val existing = transport.listRemoteObjects()

            val sealed = try {
                CloudBackupCore.sealWithPassphrase(
                    String(passphrase), targetId, key, plain, keyVersion, kdfIterations, salt, nonce,
                )
            } catch (e: Exception) {
                return finish(
                    false, false, false, emptyList(), 0, 0,
                    CloudBackupCore.ErrorKind.UNKNOWN,
                    "sealing failed (${e.javaClass.simpleName}); nothing uploaded",
                )
            }
            val container = WebDavCloudClient.containerBytes(sealed)
            val fresh = CloudBackupCore.NewBackup(
                key, container.size.toLong(), CloudBackupCore.sha256Hex(container), now, true,
            )
            val plan = CloudBackupCore.planRetention(existing, fresh, policy, now)
            logLine("Cloud backup $targetId: fresh copy planned (${plan.deletes.size} to prune after verify)")

            // Same key already holding byte-identical content (deterministic re-run):
            // the manifest verdict proves it, and the upload is skipped. Any other
            // same-key content is overwritten by the PUT below, still before deletes.
            val existingFresh = existing.firstOrNull { it.key == key }
            val alreadyVerified = existingFresh != null &&
                CloudBackupCore.verifyEntry(fresh.asRemote(), existingFresh) ==
                CloudBackupCore.ManifestVerdict.OK

            if (!alreadyVerified) {
                transport.putObject(key, container)
                uploaded = true
                val meta = WebDavCloudClient.metaJsonText(
                    key, container, CloudBackupCore.sha256Hex(plain), now, sealed.header,
                )
                transport.putObject(
                    WebDavCloudClient.metaKey(key), meta.toByteArray(Charsets.UTF_8),
                )
            }

            // Verify from a fresh listing before anything may be deleted.
            val after = transport.listRemoteObjects()
            var verdict = CloudBackupCore.verifyEntry(fresh.asRemote(), after.firstOrNull { it.key == key })
            var verifyMode = "listing+manifest"
            if (verdict == CloudBackupCore.ManifestVerdict.OK &&
                container.size.toLong() <= verifyDownloadCapBytes
            ) {
                val got = transport.getObject(key, container.size.toLong())
                verifyMode = "download hash"
                verdict = when {
                    got == null -> CloudBackupCore.ManifestVerdict.MISSING_REMOTE
                    got.size != container.size -> CloudBackupCore.ManifestVerdict.SIZE_MISMATCH
                    CloudBackupCore.sha256Hex(got) != fresh.sha256 ->
                        CloudBackupCore.ManifestVerdict.HASH_MISMATCH
                    else -> CloudBackupCore.ManifestVerdict.OK
                }
            }
            if (verdict != CloudBackupCore.ManifestVerdict.OK) {
                logLine("Cloud backup $targetId: post-upload verification failed ($verdict); deletes withheld")
                return finish(
                    false, false, uploaded, emptyList(), 0, plan.quarantined.size,
                    CloudBackupCore.ErrorKind.CHECKSUM_MISMATCH,
                    "post-upload verification failed ($verdict, $verifyMode); retention deletes withheld",
                )
            }

            // Verified: now, and only now, apply the retention deletes.
            val deleted = mutableListOf<String>()
            var failedDeletes = 0
            var deleteKind = CloudBackupCore.ErrorKind.UNKNOWN
            for (doomed in plan.deletes) {
                try {
                    transport.deleteObject(doomed.key)
                    transport.deleteObject(WebDavCloudClient.metaKey(doomed.key))
                    deleted += doomed.key
                } catch (e: WebDavException) {
                    failedDeletes++
                    deleteKind = e.kind
                    logLine("Cloud backup $targetId: prune of ${doomed.key} failed (${e.kind})")
                    if (e.kind == CloudBackupCore.ErrorKind.AUTH_EXPIRED) break
                } catch (e: Exception) {
                    failedDeletes++
                    deleteKind = CloudBackupCore.ErrorKind.UNREACHABLE
                    logLine("Cloud backup $targetId: prune of ${doomed.key} failed (${e.javaClass.simpleName})")
                }
            }

            val ok = failedDeletes == 0
            val detail = buildString {
                if (uploaded) append("uploaded and verified ($verifyMode)")
                else append("already on cloud and verified ($verifyMode)")
                append("; ${deleted.size} expired cop${if (deleted.size == 1) "y" else "ies"} pruned")
                if (failedDeletes > 0) append("; $failedDeletes prune(s) failed")
                if (plan.quarantined.isNotEmpty()) {
                    append("; ${plan.quarantined.size} quarantined left untouched")
                }
            }
            return finish(
                ok, true, uploaded, deleted, failedDeletes, plan.quarantined.size,
                if (ok) CloudBackupCore.ErrorKind.UNKNOWN else deleteKind,
                detail,
            )
        } catch (e: WebDavException) {
            return finish(
                false, false, uploaded, emptyList(), 0, 0, e.kind,
                "cloud copy failed (${e.kind}); local and peer copies unaffected",
            )
        } catch (e: Exception) {
            return finish(
                false, false, uploaded, emptyList(), 0, 0,
                CloudBackupCore.ErrorKind.UNREACHABLE,
                "cloud copy failed (${e.javaClass.simpleName}); local and peer copies unaffected",
            )
        }
    }
}
