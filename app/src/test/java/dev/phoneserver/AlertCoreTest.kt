package dev.phoneserver

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class AlertCoreTest {
    private fun body(source: String = "sanad", severity: String = "warning",
                     title: String = "Sanad down", text: String = "dns failed", dedup: String = "sanad-dns-down") =
        JSONObject().put("source", source).put("severity", severity).put("title", title)
            .put("body", text).put("dedupKey", dedup)

    private fun alert(source: String = "sanad", severity: NotifyCore.Severity = NotifyCore.Severity.WARNING) =
        AlertCore.Alert(source, severity, "Sanad down", "dns failed", "sanad-dns-down")

    // --- parse ---------------------------------------------------------------------------

    @Test fun parseAcceptsAllowlistedAlert() {
        val r = AlertCore.parse(body())
        assertNull(r.reason)
        assertEquals("sanad", r.alert!!.source)
        assertEquals(NotifyCore.Severity.WARNING, r.alert.severity)
        assertEquals("sanad-dns-down", r.alert.dedupKey)
    }

    @Test fun parseRejectsUnknownSourceSeverityAndFields() {
        assertEquals("source-not-allowlisted", AlertCore.parse(body(source = "evil")).reason)
        assertEquals("bad-severity", AlertCore.parse(body(severity = "fatal")).reason)
        assertEquals("unknown-field:extra", AlertCore.parse(body().put("extra", 1)).reason)
        assertEquals("missing:title", AlertCore.parse(body(title = "  ")).reason)
        assertEquals("bad-dedupKey", AlertCore.parse(body(dedup = "a/b c")).reason)
    }

    @Test fun parseRejectsSecretShapes() {
        assertEquals("secret-shaped:body", AlertCore.parse(body(text = "token=abc123")).reason)
        assertEquals("secret-shaped:title", AlertCore.parse(body(title = "api_key: xyz")).reason)
    }

    @Test fun parseDefaultsDedupKeyFromSourceAndSeverity() {
        val r = AlertCore.parse(body(dedup = ""))
        assertEquals("sanad-warning", r.alert!!.dedupKey)
    }

    // --- signature ------------------------------------------------------------------------

    @Test fun signatureRoundTrips() {
        val a = alert()
        val ts = 1_700_000_000_000L
        val sig = AlertCore.sign("s3cr3t", a, ts)
        assertNull(AlertCore.verify("s3cr3t", a, ts, sig, ts))
        assertNull(AlertCore.verify("s3cr3t", a, ts, sig.uppercase(), ts + 60_000))
    }

    @Test fun wrongSecretAndTamperedAlertRefused() {
        val a = alert()
        val ts = 1_700_000_000_000L
        val sig = AlertCore.sign("s3cr3t", a, ts)
        assertEquals("bad-signature", AlertCore.verify("wrong", a, ts, sig, ts))
        val tampered = a.copy(body = "everything is fine")
        assertEquals("bad-signature", AlertCore.verify("s3cr3t", tampered, ts, sig, ts))
        assertEquals("bad-signature", AlertCore.verify("s3cr3t", a, ts, "not-hex", ts))
    }

    @Test fun expiredSignatureRefusedBothDirections() {
        val a = alert()
        val ts = 1_700_000_000_000L
        val sig = AlertCore.sign("s3cr3t", a, ts)
        assertEquals("expired", AlertCore.verify("s3cr3t", a, ts, sig, ts + AlertCore.WINDOW_MS + 1))
        assertEquals("expired", AlertCore.verify("s3cr3t", a, ts, sig, ts - AlertCore.WINDOW_MS - 1))
        assertNull(AlertCore.verify("s3cr3t", a, ts, sig, ts + AlertCore.WINDOW_MS))
    }

    // --- routing decision -------------------------------------------------------------------
    // Literals from the existing gates: policy/silent first (NotifyPolicyCore),
    // then enabled, min severity, critical bypasses quiet+cooldown (NotifyCore).

    private fun decide(
        severity: NotifyCore.Severity = NotifyCore.Severity.WARNING,
        policyNotifies: Boolean = true,
        policyReason: String = "ok",
        enabled: Boolean = true,
        minSeverity: NotifyCore.Severity = NotifyCore.Severity.INFO,
        quiet: Boolean = false,
        lastNotifiedMs: Long = 0,
        nowMs: Long = 1_700_000_000_000L,
        cooldownMs: Long = 30 * 60_000L,
    ) = AlertCore.decide(
        policyNotifies = policyNotifies, policyReason = policyReason, enabled = enabled,
        minSeverity = minSeverity, quiet = quiet, quietStart = 22 * 60, quietEnd = 7 * 60,
        severity = severity, nowMinute = 23 * 60, // inside the quiet window
        lastNotifiedMs = lastNotifiedMs, nowMs = nowMs, cooldownMs = cooldownMs,
    )

    @Test fun policySuppressionFilesInsteadOfNotifying() {
        val d = decide(policyNotifies = false, policyReason = "silent-mode")
        assertFalse(d.notify)
        assertEquals("silent-mode", d.reason)
        val never = decide(policyNotifies = false, policyReason = "policy-never",
            severity = NotifyCore.Severity.CRITICAL)
        assertFalse(never.notify)
        assertEquals("policy-never", never.reason)
    }

    @Test fun disabledAndBelowMinSeveritySuppress() {
        assertEquals("disabled", decide(enabled = false).reason)
        assertEquals("severity",
            decide(severity = NotifyCore.Severity.INFO, minSeverity = NotifyCore.Severity.WARNING).reason)
    }

    @Test fun criticalPassesQuietHoursAndCooldown() {
        val d = decide(severity = NotifyCore.Severity.CRITICAL, quiet = true,
            lastNotifiedMs = 1_700_000_000_000L - 1000)
        assertTrue(d.notify)
        assertEquals("ok", d.reason)
    }

    @Test fun quietSuppressesNonCritical() {
        val d = decide(quiet = true)
        assertFalse(d.notify)
        assertEquals("quiet", d.reason)
    }

    @Test fun dedupCooldownSuppressesRepeatsInsideWindowOnly() {
        val now = 1_700_000_000_000L
        val inside = decide(lastNotifiedMs = now - 29 * 60_000L, nowMs = now)
        assertFalse(inside.notify)
        assertEquals("cooldown", inside.reason)
        val outside = decide(lastNotifiedMs = now - 31 * 60_000L, nowMs = now)
        assertTrue(outside.notify)
    }

    @Test fun pruneDropsBeyondCapAndTtl() {
        val now = 1_800_000_000_000L
        val fresh = JSONObject().put("at", now)
        val old = JSONObject().put("at", now - AlertCore.INBOX_TTL_MS - 1)
        val many = (0 until AlertCore.INBOX_CAP + 50).map { JSONObject().put("at", now - it) }
        assertEquals(listOf(fresh), AlertCore.prune(listOf(old, fresh), now).filter { it.optLong("at") == now })
        assertEquals(AlertCore.INBOX_CAP, AlertCore.prune(many, now).size)
    }
}
