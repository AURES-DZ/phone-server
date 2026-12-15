package dev.phoneserver

import org.junit.Assert.*
import org.junit.Test

class WebDavCloudClientTest {
    private val now = 1_700_000_000_000L
    private val day = 86_400_000L
    private val header = CloudBackupCore.SealHeader(
        1, 1, 4096, "AAECAwQFBgcICQoLDA0ODw==", "AAECAwQFBgcICQoL",
    )
    private val freshSource = "backup-1700000000000.psbackup"
    private val freshKey = "$freshSource.sealed"
    private val plain = "plain backup bytes".toByteArray(Charsets.UTF_8)

    private fun salt16(): ByteArray = ByteArray(16) { it.toByte() }
    private fun nonce12(): ByteArray = ByteArray(12) { it.toByte() }
    private fun sha(n: Int): String = "%064x".format(n)

    private fun validTarget() = CloudBackupCore.Target(
        "w1", CloudBackupCore.Kind.WEBDAV,
        endpoint = "https://dav.example.com/dav", prefix = "phones/main",
    )

    // --- PROPFIND scanner -------------------------------------------------------------------

    private val multistatus = """<?xml version="1.0" encoding="utf-8"?>
<D:multistatus xmlns:D="DAV:">
  <D:response>
    <D:href>/dav/phones/main/</D:href>
    <D:propstat><D:prop><D:resourcetype><D:collection/></D:resourcetype></D:prop>
    <D:status>HTTP/1.1 200 OK</D:status></D:propstat>
  </D:response>
  <D:response>
    <D:href>/dav/phones/main/backup-1.psbackup.sealed</D:href>
    <D:propstat><D:prop>
      <D:getcontentlength>1234</D:getcontentlength>
      <D:getetag>&quot;abc123&quot;</D:getetag>
      <D:getlastmodified>Wed, 01 Jan 2025 00:00:00 GMT</D:getlastmodified>
      <D:resourcetype/>
    </D:prop><D:status>HTTP/1.1 200 OK</D:status></D:propstat>
  </D:response>
  <D:response>
    <D:href>/dav/phones/main/my%20backup%20%C3%A9.sealed</D:href>
    <D:propstat><D:prop><D:getcontentlength>99</D:getcontentlength></D:prop></D:propstat>
  </D:response>
  <D:response>
    <D:propstat><D:prop><D:getcontentlength>5</D:getcontentlength></D:prop></D:propstat>
  </D:response>
</D:multistatus>"""

    @Test fun propfindParsesMultistatusAndSkipsHrefless() {
        val entries = WebDavCloudClient.parsePropfind(multistatus)
        // The hrefless response is skipped; the other three survive.
        assertEquals(3, entries.size)
        assertTrue(entries[0].isCollection)
        assertNull(entries[0].size)
        assertEquals("/dav/phones/main/backup-1.psbackup.sealed", entries[1].href)
        assertEquals(1234L, entries[1].size)
        assertEquals("\"abc123\"", entries[1].etag)
        assertEquals(1735689600000L, entries[1].lastModified)
        assertFalse(entries[1].isCollection)
        // Scanner leaves hrefs encoded; keyFromHref decodes.
        assertEquals("/dav/phones/main/my%20backup%20%C3%A9.sealed", entries[2].href)
        assertEquals(99L, entries[2].size)
        assertEquals(0L, entries[2].lastModified)
    }

    @Test fun propfindWithoutPrefixParsesToo() {
        val xml = "<multistatus><response><href>/x/a.sealed</href>" +
            "<propstat><prop><getcontentlength>7</getcontentlength></prop></propstat></response></multistatus>"
        val entries = WebDavCloudClient.parsePropfind(xml)
        assertEquals(1, entries.size)
        assertEquals(7L, entries[0].size)
    }

    @Test fun propfindMalformedAndEmptyYieldEmpty() {
        assertTrue(WebDavCloudClient.parsePropfind("").isEmpty())
        assertTrue(WebDavCloudClient.parsePropfind("not xml at all").isEmpty())
        assertTrue(WebDavCloudClient.parsePropfind("<D:multistatus>").isEmpty())
        assertTrue(WebDavCloudClient.parsePropfind("<html><body>404</body></html>").isEmpty())
    }

    @Test fun httpDateParsesRfc1123AndFailsClosed() {
        assertEquals(1735689600000L, WebDavCloudClient.parseHttpDate("Wed, 01 Jan 2025 00:00:00 GMT"))
        assertEquals(0L, WebDavCloudClient.parseHttpDate("garbage"))
        assertEquals(0L, WebDavCloudClient.parseHttpDate(""))
    }

    @Test fun xmlUnescapeSinglePass() {
        assertEquals("a & b <x> \"q\" 'a'", WebDavCloudClient.unescapeXml("a &amp; b &lt;x&gt; &quot;q&quot; &apos;a&apos;"))
        // &amp;lt; decodes once, to the literal text &lt; — never to '<'.
        assertEquals("&lt;", WebDavCloudClient.unescapeXml("&amp;lt;"))
        assertEquals("A", WebDavCloudClient.unescapeXml("&#65;"))
        assertEquals("é", WebDavCloudClient.unescapeXml("&#xE9;"))
        assertEquals("&unknown;", WebDavCloudClient.unescapeXml("&unknown;"))
    }

    // --- href mapping + URL building --------------------------------------------------------

    @Test fun keyFromHrefAbsoluteAndPath() {
        val ep = "https://dav.example.com:8080/dav"
        assertEquals(
            "backup-1.sealed",
            WebDavCloudClient.keyFromHref("https://dav.example.com:8080/dav/phones/main/backup-1.sealed", ep, "phones/main"),
        )
        assertEquals(
            "my backup.sealed",
            WebDavCloudClient.keyFromHref("/dav/phones/main/my%20backup.sealed", ep, "phones/main"),
        )
        assertEquals(
            "caf\u00E9.sealed",
            WebDavCloudClient.keyFromHref("/dav/phones/main/caf%C3%A9.sealed", ep, "phones/main"),
        )
        assertEquals(
            "sub/dir/a.sealed",
            WebDavCloudClient.keyFromHref("/dav/phones/main/sub/dir/a.sealed", ep, "phones/main"),
        )
    }

    @Test fun keyFromHrefRejectsSelfOutsideAndTraversal() {
        val ep = "https://dav.example.com/dav"
        assertNull(WebDavCloudClient.keyFromHref("/dav/phones/main/", ep, "phones/main"))
        assertNull(WebDavCloudClient.keyFromHref("/dav/phones/main", ep, "phones/main"))
        assertNull(WebDavCloudClient.keyFromHref("/dav/other/x.sealed", ep, "phones/main"))
        assertNull(WebDavCloudClient.keyFromHref("/dav/phones/main/../secret.sealed", ep, "phones/main"))
        assertNull(WebDavCloudClient.keyFromHref("relative.sealed", ep, "phones/main"))
        assertNull(WebDavCloudClient.keyFromHref("", ep, "phones/main"))
    }

    @Test fun keyFromHrefAtCollectionRoot() {
        assertEquals("a.sealed", WebDavCloudClient.keyFromHref("/a.sealed", "https://dav.example.com", ""))
        assertNull(WebDavCloudClient.keyFromHref("/", "https://dav.example.com", ""))
    }

    @Test fun collectionAndObjectUrlsEncode() {
        assertEquals(
            "https://dav.example.com/phones/main/",
            WebDavCloudClient.collectionUrl("https://dav.example.com/", "/phones/main/"),
        )
        assertEquals(
            "https://dav.example.com/dav/",
            WebDavCloudClient.collectionUrl("https://dav.example.com/dav", ""),
        )
        assertEquals(
            listOf("https://dav.example.com/a/", "https://dav.example.com/a/b%20c/"),
            WebDavCloudClient.collectionUrls("https://dav.example.com", "a/b c"),
        )
        assertTrue(WebDavCloudClient.collectionUrls("https://dav.example.com", "").isEmpty())
        assertEquals(
            "https://dav.example.com/dav/phones/main/my%20file%20%C3%A9.sealed",
            WebDavCloudClient.objectUrl(
                "https://dav.example.com/dav", "phones/main", "my file \u00E9.sealed",
            ),
        )
        assertEquals(
            "https://dav.example.com/dav/phones/main/sub/a%20b.sealed",
            WebDavCloudClient.objectUrl("https://dav.example.com/dav", "phones/main", "sub/a b.sealed"),
        )
    }

    @Test fun unsafeKeysAreRefusedEverywhere() {
        assertTrue(WebDavCloudClient.isSafeKey("a/b.sealed"))
        assertFalse(WebDavCloudClient.isSafeKey("../x.sealed"))
        assertFalse(WebDavCloudClient.isSafeKey("a//b.sealed"))
        assertFalse(WebDavCloudClient.isSafeKey(""))
        assertFalse(WebDavCloudClient.isSafeKey("a" + '\\' + "b"))
        assertNull(WebDavCloudClient.objectUrl("https://dav.example.com", "", "../evil"))
        assertNull(WebDavCloudClient.objectUrl("https://dav.example.com", "", "a" + '\\' + "b"))
        assertNull(WebDavCloudClient.sourceKey("a/b.psbackup"))
        assertNull(WebDavCloudClient.sourceKey(".."))
        assertNull(WebDavCloudClient.sourceKey(""))
        assertEquals("backup-1.psbackup.sealed", WebDavCloudClient.sourceKey("backup-1.psbackup"))
    }

    @Test fun segmentEncodeAndPercentDecode() {
        assertEquals("my%20photos", WebDavCloudClient.encodeSegment("my photos"))
        assertEquals("caf%C3%A9", WebDavCloudClient.encodeSegment("caf\u00E9"))
        assertEquals("a%2Bb", WebDavCloudClient.encodeSegment("a+b"))
        assertEquals("a~b-._x", WebDavCloudClient.encodeSegment("a~b-._x"))
        assertEquals("\u00E9", WebDavCloudClient.percentDecode("%C3%A9"))
        assertEquals("a+b", WebDavCloudClient.percentDecode("a+b"))
        assertEquals("100%", WebDavCloudClient.percentDecode("100%"))
        assertEquals("%zz", WebDavCloudClient.percentDecode("%zz"))
    }

    // --- credentials ------------------------------------------------------------------------

    @Test fun credentialParseTolerance() {
        assertEquals(
            WebDavCloudClient.Credential("alice", "s3cret"),
            WebDavCloudClient.parseCredential("""{"username":"alice","password":"s3cret","extra":1}"""),
        )
        // Password absent defaults to "" (anonymous-password DAV accounts).
        assertEquals(
            WebDavCloudClient.Credential("alice", ""),
            WebDavCloudClient.parseCredential("""{"username":"alice"}"""),
        )
        assertNull(WebDavCloudClient.parseCredential("""{"password":"x"}"""))
        assertNull(WebDavCloudClient.parseCredential("""{"username":"  "}"""))
        assertNull(WebDavCloudClient.parseCredential("""{}"""))
        assertNull(WebDavCloudClient.parseCredential("not json"))
        assertNull(WebDavCloudClient.parseCredential(""))
        assertNull(WebDavCloudClient.parseCredential(null))
    }

    @Test fun passphraseAndKeyVersionFromCredential() {
        assertEquals(
            "pw123",
            WebDavCloudClient.passphraseFromCredentialJson("""{"username":"a","passphrase":"pw123"}"""),
        )
        assertNull(WebDavCloudClient.passphraseFromCredentialJson("""{"username":"a"}"""))
        assertNull(WebDavCloudClient.passphraseFromCredentialJson("not json"))
        assertNull(WebDavCloudClient.passphraseFromCredentialJson(null))
        assertEquals(3, WebDavCloudClient.keyVersionFromCredentialJson("""{"keyVersion":3}"""))
        assertEquals(1, WebDavCloudClient.keyVersionFromCredentialJson("""{}"""))
        assertEquals(1, WebDavCloudClient.keyVersionFromCredentialJson("""{"keyVersion":0}"""))
        assertEquals(1, WebDavCloudClient.keyVersionFromCredentialJson("not json"))
    }

    @Test fun basicAuthAndStatusKindsAndTimeoutPins() {
        assertEquals("Basic dXNlcjpwYXNz", WebDavCloudClient.basicAuthHeader("user", "pass"))
        assertEquals(CloudBackupCore.ErrorKind.AUTH_EXPIRED, WebDavCloudClient.errorKindForStatus(401))
        assertEquals(CloudBackupCore.ErrorKind.AUTH_EXPIRED, WebDavCloudClient.errorKindForStatus(403))
        assertEquals(CloudBackupCore.ErrorKind.QUOTA, WebDavCloudClient.errorKindForStatus(507))
        assertEquals(CloudBackupCore.ErrorKind.QUOTA, WebDavCloudClient.errorKindForStatus(413))
        assertEquals(CloudBackupCore.ErrorKind.UNREACHABLE, WebDavCloudClient.errorKindForStatus(404))
        assertEquals(CloudBackupCore.ErrorKind.UNREACHABLE, WebDavCloudClient.errorKindForStatus(503))
        assertEquals(CloudBackupCore.ErrorKind.UNKNOWN, WebDavCloudClient.errorKindForStatus(200))
        assertEquals(10_000, WebDavCloudClient.CONNECT_TIMEOUT_MS)
        assertEquals(30_000, WebDavCloudClient.READ_TIMEOUT_MS)
        assertEquals(120_000, WebDavCloudClient.TRANSFER_READ_TIMEOUT_MS)
        assertEquals(16L * 1024 * 1024, WebDavCloudClient.DEFAULT_VERIFY_DOWNLOAD_CAP_BYTES)
    }

    @Test(expected = IllegalArgumentException::class)
    fun clientRejectsDriveTarget() {
        WebDavCloudClient(
            CloudBackupCore.Target("d1", CloudBackupCore.Kind.DRIVE),
            """{"username":"u","password":"p"}""",
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun clientRejectsPublicHttpTarget() {
        WebDavCloudClient(
            CloudBackupCore.Target("w1", CloudBackupCore.Kind.WEBDAV, endpoint = "http://dav.example.com"),
            """{"username":"u","password":"p"}""",
        )
    }

    @Test(expected = WebDavException::class)
    fun clientRejectsMissingCredential() {
        WebDavCloudClient(validTarget(), null)
    }

    // --- sealed container + sidecar -----------------------------------------------------------

    @Test fun containerRoundTripAndRejection() {
        val sealed = CloudBackupCore.sealWithPassphrase(
            "pw-test", "w1", "k.sealed", plain, 1, 1000, salt16(), nonce12(),
        )
        assertEquals(sealed, WebDavCloudClient.parseContainer(WebDavCloudClient.containerBytes(sealed)))
        assertNull(WebDavCloudClient.parseContainer(ByteArray(0)))
        assertNull(WebDavCloudClient.parseContainer("no newline here".toByteArray(Charsets.UTF_8)))
        assertNull(WebDavCloudClient.parseContainer("not json\nciphertext".toByteArray(Charsets.UTF_8)))
    }

    @Test fun metaRoundTripAndRejection() {
        val container = ByteArray(10) { 1 }
        val text = WebDavCloudClient.metaJsonText("k.sealed", container, sha(5), 12345L, header)
        val meta = WebDavCloudClient.metaFromJsonText(text)
        assertNotNull(meta)
        assertEquals("k.sealed", meta?.key)
        assertEquals(10L, meta?.size)
        assertEquals(CloudBackupCore.sha256Hex(container), meta?.sha256)
        assertEquals(12345L, meta?.createdAt)
        assertEquals(true, meta?.complete)
        assertEquals(sha(5), meta?.plainSha256)
        assertEquals(header, meta?.header)

        // Malformed hash, negative size, bad header, blank and garbage all fail closed.
        assertNull(WebDavCloudClient.metaFromJsonText("""{"key":"k","size":10,"sha256":"zz"}"""))
        assertNull(WebDavCloudClient.metaFromJsonText("""{"key":"k","size":-1,"sha256":"${sha(1)}"}"""))
        assertNull(
            WebDavCloudClient.metaFromJsonText(
                """{"key":"k","size":1,"sha256":"${sha(1)}","sealHeader":{"headerVersion":9}}""",
            ),
        )
        assertNull(WebDavCloudClient.metaFromJsonText(""))
        assertNull(WebDavCloudClient.metaFromJsonText("not json"))
        assertNull(WebDavCloudClient.metaFromJsonText(null))
        // Missing `complete` defaults to false (quarantine, never trusted).
        val noComplete = WebDavCloudClient.metaFromJsonText("""{"key":"k","size":1,"sha256":"${sha(1)}"}""")
        assertEquals(false, noComplete?.complete)
        assertNull(noComplete?.header)
    }

    // --- sync engine over a fake transport ----------------------------------------------------

    /** In-memory transport: storage plus an op log, with corruption knobs for verify tests. */
    private class FakeTransport : WebDavTransport {
        val storage = mutableMapOf<String, ByteArray>()
        val ops = mutableListOf<String>()
        var failPutKey: String? = null
        var truncateSealedOnPut = false
        var flipSealedOnPut = false

        override fun ensureCollection() {
            ops += "ensure"
        }

        override fun listRemoteObjects(): List<CloudBackupCore.RemoteObject> {
            ops += "list"
            val out = mutableListOf<CloudBackupCore.RemoteObject>()
            for (key in storage.keys.filter { it.endsWith(".sealed") }.sorted()) {
                val bytes = storage.getValue(key)
                val meta = storage[key + ".meta.json"]?.let {
                    WebDavCloudClient.metaFromJsonText(String(it, Charsets.UTF_8))
                }
                out += when {
                    meta == null || meta.key != key ->
                        CloudBackupCore.RemoteObject(key, bytes.size.toLong(), "", 0L, false)
                    meta.size != bytes.size.toLong() ->
                        CloudBackupCore.RemoteObject(key, bytes.size.toLong(), meta.sha256, meta.createdAt, false)
                    else -> CloudBackupCore.RemoteObject(
                        key, meta.size, meta.sha256, meta.createdAt, meta.complete,
                    )
                }
            }
            return out
        }

        override fun putObject(key: String, bytes: ByteArray) {
            ops += "put:$key"
            if (key == failPutKey) throw WebDavException(CloudBackupCore.ErrorKind.UNREACHABLE, "put boom")
            var stored = bytes
            if (truncateSealedOnPut && key.endsWith(".sealed")) {
                stored = bytes.copyOf((bytes.size - 1).coerceAtLeast(0))
            }
            if (flipSealedOnPut && key.endsWith(".sealed") && stored.isNotEmpty()) {
                stored = stored.copyOf().also { it[0] = (it[0].toInt() xor 1).toByte() }
            }
            storage[key] = stored
        }

        override fun getObject(key: String, capBytes: Long): ByteArray? {
            ops += "get:$key"
            val bytes = storage[key] ?: return null
            if (bytes.size > capBytes) {
                throw WebDavException(CloudBackupCore.ErrorKind.UNKNOWN, "too large")
            }
            return bytes
        }

        override fun deleteObject(key: String): Boolean {
            ops += "delete:$key"
            return storage.remove(key) != null
        }
    }

    private fun seed(fake: FakeTransport, key: String, createdAt: Long) {
        val container = ByteArray(64) { 7 }
        fake.storage[key] = container
        fake.storage[key + ".meta.json"] = WebDavCloudClient.metaJsonText(
            key, container, sha(9), createdAt, header,
        ).toByteArray(Charsets.UTF_8)
    }

    private fun runSync(
        fake: FakeTransport,
        policy: CloudBackupCore.RetentionPolicy = CloudBackupCore.RetentionPolicy(0, 0, 0, 0),
    ): CloudSyncOutcome = WebDavCloudSync.sync(
        transport = fake,
        targetId = "w1",
        sourceName = freshSource,
        plain = plain,
        passphrase = "pw-test".toCharArray(),
        now = now,
        policy = policy,
        kdfIterations = 1000,
        salt = salt16(),
        nonce = nonce12(),
    )

    private fun indexAfter(ops: List<String>, value: String, from: Int): Int {
        val rel = ops.subList(from, ops.size).indexOf(value)
        return if (rel < 0) -1 else from + rel
    }

    @Test fun syncUploadsVerifiesThenOnlyDeletes() {
        val fake = FakeTransport()
        val old1 = "backup-old1.psbackup.sealed"
        val old2 = "backup-old2.psbackup.sealed"
        seed(fake, old1, now - 20 * day)
        seed(fake, old2, now - 10 * day)

        val outcome = runSync(fake)

        assertTrue(outcome.ok)
        assertTrue(outcome.verified)
        assertTrue(outcome.uploaded)
        assertEquals(CloudBackupCore.Health.HEALTHY, outcome.health.health)
        assertEquals(listOf(old1, old2), outcome.deletedKeys)
        assertTrue(fake.storage.containsKey(freshKey))
        assertFalse(fake.storage.containsKey(old1))
        assertFalse(fake.storage.containsKey(old2))
        // Ordering: container PUT, sidecar PUT, fresh listing, verification GET,
        // and only then the first DELETE.
        val putContainer = fake.ops.indexOf("put:$freshKey")
        val putMeta = fake.ops.indexOf("put:$freshKey.meta.json")
        val verifyList = indexAfter(fake.ops, "list", putContainer)
        val verifyGet = fake.ops.indexOf("get:$freshKey")
        val firstDelete = fake.ops.indexOfFirst { it.startsWith("delete:") }
        assertTrue(putContainer >= 0 && putMeta > putContainer)
        assertTrue(verifyList > putMeta)
        assertTrue(verifyGet > verifyList)
        assertTrue(firstDelete > verifyGet)
    }

    @Test fun syncTruncatedUploadWithholdsDeletes() {
        val fake = FakeTransport()
        fake.truncateSealedOnPut = true
        val old = "backup-old.psbackup.sealed"
        seed(fake, old, now - 10 * day)

        val outcome = runSync(fake)

        assertFalse(outcome.ok)
        assertFalse(outcome.verified)
        assertTrue(outcome.detail.contains("INCOMPLETE"))
        assertEquals(CloudBackupCore.Health.DEGRADED, outcome.health.health)
        assertEquals(CloudBackupCore.ErrorKind.CHECKSUM_MISMATCH, outcome.health.errorKind)
        assertTrue(outcome.deletedKeys.isEmpty())
        assertTrue(fake.ops.none { it.startsWith("delete:") })
        assertTrue(fake.storage.containsKey(old))
    }

    @Test fun syncHashTamperedUploadWithholdsDeletes() {
        val fake = FakeTransport()
        fake.flipSealedOnPut = true
        val old = "backup-old.psbackup.sealed"
        seed(fake, old, now - 10 * day)

        val outcome = runSync(fake)

        // Size and sidecar agree; only the download hash catches the flipped byte.
        assertFalse(outcome.ok)
        assertFalse(outcome.verified)
        assertTrue(outcome.detail.contains("HASH_MISMATCH"))
        assertEquals(CloudBackupCore.ErrorKind.CHECKSUM_MISMATCH, outcome.health.errorKind)
        assertTrue(fake.ops.none { it.startsWith("delete:") })
        assertTrue(fake.storage.containsKey(old))
    }

    @Test fun syncAlreadyPresentVerifiedSkipsUploadButPrunes() {
        val fake = FakeTransport()
        val sealed = CloudBackupCore.sealWithPassphrase(
            "pw-test", "w1", freshKey, plain, 1, 1000, salt16(), nonce12(),
        )
        val container = WebDavCloudClient.containerBytes(sealed)
        fake.storage[freshKey] = container
        fake.storage[freshKey + ".meta.json"] = WebDavCloudClient.metaJsonText(
            freshKey, container, CloudBackupCore.sha256Hex(plain), now - 1000L, sealed.header,
        ).toByteArray(Charsets.UTF_8)
        val old = "backup-old.psbackup.sealed"
        seed(fake, old, now - 5 * day)

        val outcome = runSync(fake)

        assertTrue(outcome.ok)
        assertTrue(outcome.verified)
        assertFalse(outcome.uploaded)
        assertEquals(listOf(old), outcome.deletedKeys)
        assertTrue(fake.ops.none { it.startsWith("put:") })
        val secondList = indexAfter(fake.ops, "list", 1)
        val firstDelete = fake.ops.indexOfFirst { it.startsWith("delete:") }
        assertTrue(secondList > 0 && firstDelete > secondList)
    }

    @Test fun syncPutFailureDeletesNothing() {
        val fake = FakeTransport()
        fake.failPutKey = freshKey
        val old = "backup-old.psbackup.sealed"
        seed(fake, old, now - 10 * day)

        val outcome = runSync(fake)

        assertFalse(outcome.ok)
        assertFalse(outcome.verified)
        assertFalse(outcome.uploaded)
        assertEquals(CloudBackupCore.Health.UNREACHABLE, outcome.health.health)
        assertTrue(fake.ops.none { it.startsWith("delete:") })
        assertEquals(1, fake.ops.count { it == "list" })
        assertTrue(fake.storage.containsKey(old))
    }

    @Test fun syncOrphanWithoutSidecarIsQuarantinedNotDeleted() {
        val fake = FakeTransport()
        val orphan = "orphan.psbackup.sealed"
        fake.storage[orphan] = ByteArray(32) { 3 }

        val outcome = runSync(fake)

        assertTrue(outcome.ok)
        assertEquals(1, outcome.quarantinedCount)
        assertTrue(outcome.deletedKeys.isEmpty())
        assertTrue(fake.ops.none { it == "delete:$orphan" })
        assertTrue(fake.storage.containsKey(orphan))
        assertTrue(fake.storage.containsKey(freshKey))
    }

    @Test fun syncWithoutPassphraseTouchesNothing() {
        val fake = FakeTransport()
        val outcome = WebDavCloudSync.sync(
            transport = fake,
            targetId = "w1",
            sourceName = freshSource,
            plain = plain,
            passphrase = CharArray(0),
            now = now,
            kdfIterations = 1000,
            salt = salt16(),
            nonce = nonce12(),
        )
        assertFalse(outcome.ok)
        assertFalse(outcome.verified)
        assertTrue(outcome.detail.contains("passphrase"))
        assertTrue(fake.ops.isEmpty())
        assertTrue(fake.storage.isEmpty())
    }
}
