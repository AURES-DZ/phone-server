package dev.phoneserver

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Base64

/**
 * Pure multi-path wake logic (REQ-20261222-003): path order and preference, honest
 * verified/sent/failed summary, named next steps, phone/MAC/target validation, signed SMS
 * verification and the file-backed replay guard. Android wiring (sockets, SmsManager, ADB,
 * receiver) is device acceptance; the decisions that must never lie are proved here.
 */
class WakePathsCoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private val now = 1_800_000_000_000L

    private fun identity(name: String) = ClusterIdentity.load(tmp.newFolder(name))

    @Test fun planOrdersPathsAndHonorsPreference() {
        val target = WakePathsCore.Target(mac = "3c:7c:3f:12:34:56", phone = "+213555123456")
        assertEquals(listOf("udp", "wol", "sms"), WakePathsCore.plan(target, adbAvailable = false))
        assertEquals(listOf("udp", "wol", "sms", "adb"), WakePathsCore.plan(target, adbAvailable = true))
        // Preference moves a usable path to the front and keeps the rest in order.
        assertEquals(listOf("sms", "udp", "wol", "adb"),
            WakePathsCore.plan(target, adbAvailable = true, prefer = "sms"))
        // A path that cannot run for this target is ignored rather than invented.
        assertEquals(listOf("udp", "wol", "sms"), WakePathsCore.plan(target, adbAvailable = false, prefer = "adb"))
        assertEquals(listOf("udp"), WakePathsCore.plan(WakePathsCore.Target(), adbAvailable = false))
        assertEquals(listOf("wol", "udp", "sms"),
            WakePathsCore.plan(WakePathsCore.Target(mac = "3c:7c:3f:12:34:56"), adbAvailable = false, prefer = "wol"))
    }

    @Test fun summaryOnlyCallsVerifiedPathsOk() {
        val verified = WakePathsCore.summary("den", listOf(
            WakePathsCore.Attempt("udp", WakePathsCore.VERIFIED, "", "ack"),
            WakePathsCore.Attempt("wol", WakePathsCore.SENT, "", "sent"),
        ))
        assertTrue(verified.getBoolean("ok"))
        assertTrue(verified.getBoolean("delivered"))
        assertTrue(verified.getBoolean("verified"))
        assertEquals("udp", verified.getString("path"))
        assertEquals("", verified.getString("reason"))
        assertEquals("", verified.getString("nextStep"))
        assertTrue(verified.getString("forceStop").contains("force-stopped"))
        assertEquals(2, verified.getJSONArray("attempts").length())

        val sent = WakePathsCore.summary("den", listOf(
            WakePathsCore.Attempt("udp", WakePathsCore.FAILED, "no-answer"),
            WakePathsCore.Attempt("wol", WakePathsCore.SENT, "", "magic packet"),
        ))
        assertFalse("sent-only is not verified success", sent.getBoolean("ok"))
        assertTrue("but it was carried somewhere", sent.getBoolean("delivered"))
        assertFalse(sent.getBoolean("verified"))
        assertEquals("wol", sent.getString("path"))
        assertEquals("", sent.getString("nextStep"))

        val failed = WakePathsCore.summary("den", listOf(
            WakePathsCore.Attempt("udp", WakePathsCore.FAILED, "no-answer"),
            WakePathsCore.Attempt("adb", WakePathsCore.FAILED, "adb-unavailable"),
        ))
        assertFalse(failed.getBoolean("ok"))
        assertFalse(failed.getBoolean("delivered"))
        assertEquals("adb-unavailable", failed.getString("reason"))
        assertTrue(failed.getString("nextStep").contains("ADB"))

        val empty = WakePathsCore.summary("den", emptyList())
        assertFalse(empty.getBoolean("ok"))
        assertEquals("no-path", empty.getString("reason"))
        assertEquals(0, empty.getJSONArray("attempts").length())
    }

    @Test fun nextStepMatchesEachRealReason() {
        assertTrue(WakePathsCore.nextStep("unknown-peer").contains("pair", ignoreCase = true))
        assertTrue(WakePathsCore.nextStep("no-answer").contains("Wi-Fi"))
        assertTrue(WakePathsCore.nextStep("peer-unreachable").contains("Wake settings"))
        assertTrue(WakePathsCore.nextStep("sms-denied").contains("SMS permission"))
        assertTrue(WakePathsCore.nextStep("sms-cert-unknown").contains("online"))
        assertTrue(WakePathsCore.nextStep("adb-unavailable").contains("ADB"))
        assertTrue(WakePathsCore.nextStep("wol-failed").contains("magic packet"))
        assertTrue(WakePathsCore.nextStep("something-new").contains("force-stopped"))
        for (reason in listOf("unknown-peer", "no-answer", "identity-unavailable", "sms-denied",
            "sms-failed", "adb-unavailable", "wol-failed")) {
            assertTrue("${reason} needs a named next step", WakePathsCore.nextStep(reason).length > 15)
        }
    }

    @Test fun phoneNormalizationRejectsShortAndPremiumNumbers() {
        assertEquals("+213555123456", WakePathsCore.normalizePhone(" +213 555 123 456 "))
        assertEquals("0555123456", WakePathsCore.normalizePhone("05-55-12-34-56"))
        assertNull(WakePathsCore.normalizePhone("123456"))
        assertNull(WakePathsCore.normalizePhone("+2135551234567890"))
        assertNull(WakePathsCore.normalizePhone("1900123456"))
        assertNull(WakePathsCore.normalizePhone("1976123456"))
        assertNull(WakePathsCore.normalizePhone(""))
    }

    @Test fun targetReadsOnlyValidSavedValues() {
        val raw = JSONObject()
            .put("mac", "3C-7C-3F-12-34-56")
            .put("phone", "+213 555 123 456")
            .put("broadcast", "not-an-ip")
            .put("port", 0)
        val t = WakePathsCore.target(raw)
        assertEquals("3c:7c:3f:12:34:56", t.mac)
        assertEquals("+213555123456", t.phone)
        assertEquals("", t.broadcast)
        assertEquals(9, t.port)
        assertTrue(t.hasWol)
        assertTrue(t.hasSms)

        val defaults = WakePathsCore.target(null)
        assertEquals("", defaults.mac)
        assertEquals("", defaults.phone)
        assertEquals("", defaults.broadcast)
        assertEquals(9, defaults.port)
        assertFalse(defaults.hasWol)
        assertFalse(defaults.hasSms)

        val withPort = WakePathsCore.target(JSONObject().put("mac", "00:00:00:00:00:00")
            .put("broadcast", "192.168.1.255").put("port", 7))
        assertEquals("", withPort.mac)
        assertEquals("192.168.1.255", withPort.broadcast)
        assertEquals(7, withPort.port)
    }

    @Test fun wolDetailNeverClaimsAcknowledgement() {
        assertTrue(WakePathsCore.wolDetail(0, 9).contains("no network"))
        val sent = WakePathsCore.wolDetail(2, 9)
        assertTrue(sent.contains("2"))
        assertTrue(sent.contains("no acknowledgement"))
    }

    @Test fun signedSmsRoundTripAndNamedRefusals() {
        val a = identity("sms-a")
        val nonce = "0123456789ab"
        val exp = now + 60_000L
        val body = WakeSmsCore.build(a.key, "0123456789abcdef", nonce, exp)
        assertTrue(body.startsWith("PSW1|0123456789abcdef|"))
        val token = WakeSmsCore.parse(body)
        assertNotNull(token)
        val t = token!!
        assertEquals("0123456789abcdef", t.peerId)
        assertEquals(nonce, t.nonce)
        assertEquals(exp, t.exp)
        assertNull("genuine token accepted",
            WakeSmsCore.verify(t, a.cert.encoded, a.fingerprint, now))
        // A changed byte in the signature must fail.
        val bad = t.copy(signature = t.signature.copyOf().also { it[it.size - 2] = (it[it.size - 2].toInt() xor 0x5f).toByte() })
        assertEquals("bad-signature", WakeSmsCore.verify(bad, a.cert.encoded, a.fingerprint, now))
        // A changed expiry (or any field) invalidates the signed canonical string.
        assertEquals("bad-signature", WakeSmsCore.verify(t.copy(exp = exp + 1), a.cert.encoded, a.fingerprint, now))
        // Expired and far-future tokens are refused before the signature check matters.
        assertEquals("expired", WakeSmsCore.verify(t, a.cert.encoded, a.fingerprint, now + 120_000L))
        assertEquals("not-yet-valid",
            WakeSmsCore.verify(t, a.cert.encoded, a.fingerprint, now - WakeSmsCore.MAX_AGE_MS))
        // A certificate that does not match the stored fingerprint is refused by name.
        assertEquals("cert-mismatch", WakeSmsCore.verify(t, a.cert.encoded, "deadbeef", now))
        // A different phone's certificate cannot verify this sender's token.
        val b = identity("sms-b")
        assertEquals("bad-signature", WakeSmsCore.verify(t, b.cert.encoded, b.fingerprint, now))
    }

    @Test fun smsParserRefusesMalformedAndForeignMessages() {
        assertNull(WakeSmsCore.parse(""))
        assertNull(WakeSmsCore.parse("hello PSW1|not-a-token"))
        assertNull(WakeSmsCore.parse("PSW1|badid|nonce12345|1800000060000|AAAA"))
        assertNull(WakeSmsCore.parse("PSW1|0123456789abcdef|short|1800000060000|AAAA"))
        assertNull(WakeSmsCore.parse("PSW1|0123456789abcdef|nonce12345|not-a-number|AAAA"))
        assertNull(WakeSmsCore.parse("PSW1|0123456789abcdef|nonce12345|1800000060000|"))
        assertNull(WakeSmsCore.parse("PSW1|0123456789abcdef|nonce12345|1800000060000|!!!!"))
        assertNull(WakeSmsCore.parse("PSW1|0123456789abcdef|nonce12345|1800000060000|AAAA|extra"))
    }

    @Test fun nonceStoreRefusesReplayPrunesAndCaps() {
        val file = File(tmp.root, "wake-sms-nonces.json")
        val store = WakeNonceStore(file)
        assertTrue(store.accept("nonce-a", now + 60_000L, now))
        assertFalse("same nonce twice is a replay", store.accept("nonce-a", now + 60_000L, now + 1_000L))
        // Once expired it is pruned; a fresh token with a new expiry is a new request.
        assertTrue(store.accept("nonce-a", now + 10_000_000L, now + 100_000L))
        for (i in 0 until WakeNonceStore.MAX + 20) {
            assertTrue(store.accept("bulk-$i", now + 10_000_000L, now + 100_000L))
        }
        assertTrue("store stays capped", store.size() <= WakeNonceStore.MAX)
        // A new process instance reads the same file and still refuses a live nonce.
        val reopened = WakeNonceStore(file)
        assertFalse(reopened.accept("bulk-1", now + 10_000_000L, now + 100_000L))
    }

    @Test fun peerCertificateIsStoredOnlyWhenItMatchesItsFingerprint() {
        val a = identity("cert-a")
        val cert = Base64.getEncoder().encodeToString(a.cert.encoded)
        val good = Peer.from(JSONObject()
            .put("id", "0123456789abcdef").put("name", "den").put("model", "Pixel")
            .put("fingerprint", a.fingerprint).put("address", "").put("port", 8888).put("cert", cert))
        assertNotNull(good)
        assertArrayEquals(a.cert.encoded, good!!.certDer!!)
        assertTrue(good.toJson().has("cert"))

        // A certificate that does not hash to the paired fingerprint is dropped, not trusted.
        val wrong = Peer.from(JSONObject()
            .put("id", "0123456789abcdee").put("name", "garage").put("model", "Pixel")
            .put("fingerprint", "00".repeat(32)).put("address", "").put("port", 8888).put("cert", cert))
        assertNotNull(wrong)
        assertNull(wrong!!.certDer)
        assertFalse(wrong.toJson().has("cert"))

        // Garbage base64 or absent cert leaves the peer usable but cert-unknown.
        val noCert = Peer.from(JSONObject()
            .put("id", "0123456789abcded").put("name", "old").put("model", "Pixel")
            .put("fingerprint", a.fingerprint).put("address", "").put("port", 8888).put("cert", "%%%"))
        assertNotNull(noCert)
        assertNull(noCert!!.certDer)
    }

    @Test fun wakeTargetsJsonReportShape() {
        val t = WakePathsCore.Target(mac = "3c:7c:3f:12:34:56", phone = "+213555123456", broadcast = "192.168.1.255", port = 9)
        val o = t.toJson()
        assertEquals("3c:7c:3f:12:34:56", o.getString("mac"))
        assertEquals("+213555123456", o.getString("phone"))
        assertEquals("192.168.1.255", o.getString("broadcast"))
        assertEquals(9, o.getInt("port"))
        // Summary attempts remain valid JSON for the dashboard/caller contract.
        val summary = WakePathsCore.summary("den", listOf(WakePathsCore.Attempt("udp", WakePathsCore.SENT, "x")))
        assertTrue(summary.get("attempts") is JSONArray)
    }
}
