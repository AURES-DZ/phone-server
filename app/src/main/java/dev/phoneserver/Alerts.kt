package dev.phoneserver

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.SecureRandom
import java.time.LocalTime
import java.util.concurrent.Executors

/**
 * Alerts v1 service: signed-source ingest, bounded inbox, delivery through the
 * existing Notify channels. Android-coupled shell only — every decision is
 * [AlertCore], the policy/silent gate is Notify.decideFor, and delivery is
 * Notify.externalAlert. The ingest endpoint is reached from Dashboard.handle
 * BEFORE the session gate (like /hooks/): its authentication is the per-source
 * HMAC in SecretStore, and every attempt (accepted or refused) is audit-logged.
 * Management routes (inbox/sources/test) stay behind the dashboard session.
 */
class Alerts(context: Context, notify: Notify = Notify(context.applicationContext)) {
    private val ctx = context.applicationContext
    private val prefs = ctx.getSharedPreferences("alerts", Context.MODE_PRIVATE)
    private val inboxFile = File(ctx.filesDir, "alerts-inbox.json")
    private val notify: Notify = notify
    private val secrets = SecretStore(ctx.getSharedPreferences("config", Context.MODE_PRIVATE))
    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "alerts").apply { isDaemon = true }
    }

    // --- signed ingest (no dashboard session; HMAC is the credential) ---------------------

    fun ingest(r: Request): Response {
        val source = r.headers["x-ps-source"]?.trim().orEmpty()
        val ts = r.headers["x-ps-timestamp"]?.trim()?.toLongOrNull()
        val sig = r.headers["x-ps-signature"]?.trim().orEmpty()
        val bodyJson = try { r.json() } catch (_: Exception) {
            audit(r.client, source.ifEmpty { "unknown" }, JSONObject(), "malformed-json")
            return Response.error(400, "malformed JSON body")
        }
        val parsed = AlertCore.parse(bodyJson)
        val alert = parsed.alert
        if (alert == null) {
            audit(r.client, source.ifEmpty { "unknown" }, JSONObject().put("reason", parsed.reason ?: "parse"), parsed.reason)
            return Response.error(400, "alert refused: ${parsed.reason}")
        }
        if (source != alert.source || ts == null || sig.isEmpty()) {
            audit(r.client, alert.source, JSONObject().put("dedupKey", alert.dedupKey), "missing-signature-headers")
            return Response.error(401, "unauthorized")
        }
        val secret = secrets.get("alert_$source")
        if (secret == null) {
            audit(r.client, alert.source, JSONObject().put("dedupKey", alert.dedupKey), "source-not-provisioned")
            return Response.error(401, "unauthorized")
        }
        val refusal = AlertCore.verify(secret, alert, ts, sig, System.currentTimeMillis())
        if (refusal != null) {
            audit(r.client, alert.source, JSONObject().put("dedupKey", alert.dedupKey), refusal)
            return Response.error(401, if (refusal == "expired") "signature expired" else "unauthorized")
        }
        val outcome = fileViaGate(alert)
        audit(r.client, alert.source,
            JSONObject().put("dedupKey", alert.dedupKey).put("reason", outcome.optString("reason")), null)
        return Response.json(outcome)
    }

    // --- dashboard-authenticated management ----------------------------------------------

    fun api(r: Request, seg: List<String>): Response {
        return when {
        r.method == "GET" && seg == listOf("inbox") ->
            Response.json(JSONObject().put("alerts", JSONArray(inbox())), headers = mapOf("Cache-Control" to "no-store"))
        r.method == "POST" && seg == listOf("inbox", "ack") -> {
            val id = r.json().optString("id")
            var found = false
            val list = inbox().map { e ->
                if (e.optString("id") == id) { found = true; JSONObject(e.toString()).put("read", true) } else e
            }
            saveInbox(list)
            if (found) Response.json(JSONObject().put("ok", true)) else Response.error(404, "unknown alert id")
        }
        r.method == "POST" && seg == listOf("inbox", "clear") -> {
            saveInbox(inbox().filter { !it.optBoolean("read", false) })
            Response.json(JSONObject().put("ok", true))
        }
        r.method == "GET" && seg == listOf("sources") -> {
            val list = JSONArray()
            for (s in AlertCore.SOURCES.sorted()) {
                list.put(JSONObject().put("source", s).put("configured", secrets.get("alert_$s") != null))
            }
            Response.json(JSONObject().put("sources", list))
        }
        r.method == "POST" && seg == listOf("sources") -> {
            val source = r.json().optString("source").trim()
            if (source !in AlertCore.SOURCES) return Response.error(400, "unknown source")
            val secret = ByteArray(32).also(SecureRandom()::nextBytes)
                .joinToString("") { "%02x".format(it) }
            secrets.put("alert_$source", secret)
            audit(r.client, source, JSONObject().put("provisioned", true), null)
            Response.json(JSONObject().put("source", source).put("secret", secret)
                .put("note", "Shown once; store it in the source's secret store. Rotating invalidates the old one."))
        }
        r.method == "POST" && seg == listOf("test") -> {
            val alert = AlertCore.Alert("phone", NotifyCore.Severity.INFO,
                "Test alert", "Signed-source alerts are wired: this arrived through the dashboard test button.",
                "selftest")
            Response.json(fileViaGate(alert))
        }
        else -> Response.error(404, "unknown alerts route")
        }
    }

    // --- gate + inbox ---------------------------------------------------------------------

    /**
     * Runs the literal gate composition and files the outcome. A notified alert
     * delivers asynchronously (Notify.externalAlert) and its entry is patched with
     * the per-channel results; a suppressed alert is still filed (decision
     * `filed`). Repeats of an unacked dedupKey within the cooldown window only
     * bump the entry's repeat counter — exactly one notification per cooldown.
     */
    @Synchronized
    private fun fileViaGate(alert: AlertCore.Alert): JSONObject {
        val now = System.currentTimeMillis()
        val settings = notify.alertSettings()
        val policy = Notify.decideFor(ctx, alert.source, "alert." + alert.source, alert.severity,
            critical = alert.severity == NotifyCore.Severity.CRITICAL)
        val lastNotified = cooldowns()[alert.dedupKey] ?: 0L
        val decision = AlertCore.decide(
            policyNotifies = policy.notify,
            policyReason = policy.reason,
            enabled = settings.enabled,
            minSeverity = settings.minSeverity,
            quiet = settings.quiet,
            quietStart = settings.quietStart,
            quietEnd = settings.quietEnd,
            severity = alert.severity,
            nowMinute = LocalTime.now().toSecondOfDay() / 60,
            lastNotifiedMs = lastNotified,
            nowMs = now,
            cooldownMs = settings.cooldownMinutes.coerceIn(0, 24 * 60) * 60_000L,
        )
        val entries = inbox().toMutableList()
        val existingIdx = entries.indexOfFirst {
            it.optString("dedupKey") == alert.dedupKey && !it.optBoolean("read", false) &&
                now - it.optLong("at", 0) <= AlertCore.INBOX_TTL_MS
        }
        if (existingIdx >= 0 && (!decision.notify || decision.reason == "cooldown")) {
            val prev = entries[existingIdx]
            val bumped = JSONObject(prev.toString())
                .put("repeats", prev.optInt("repeats", 0) + 1)
                .put("lastAt", now)
                .put("reason", decision.reason)
            entries[existingIdx] = bumped
            saveInbox(entries)
            return JSONObject().put("ok", true).put("decision", "filed").put("reason", decision.reason)
                .put("repeat", true).put("id", bumped.optString("id"))
        }
        val entry = JSONObject()
            .put("id", entryId(alert, now))
            .put("at", now)
            .put("source", alert.source)
            .put("severity", alert.severity.id)
            .put("title", alert.title)
            .put("body", alert.body)
            .put("dedupKey", alert.dedupKey)
            .put("decision", if (decision.notify) "notified" else "filed")
            .put("reason", decision.reason)
            .put("read", false)
            .put("repeats", 0)
        entries.add(0, entry)
        saveInbox(entries)
        if (decision.notify) {
            saveCooldown(alert.dedupKey, now)
            val id = entry.optString("id")
            worker.execute {
                val result = runCatching {
                    notify.externalAlert(alert.source, alert.title, alert.body, alert.severity, alert.dedupKey)
                }.getOrDefault(JSONObject().put("ok", false).put("results", JSONObject().put("error", "delivery crashed")))
                patchEntry(id) { it.put("results", result.optJSONObject("results") ?: JSONObject()) }
            }
        }
        return JSONObject().put("ok", true).put("decision", entry.optString("decision"))
            .put("reason", decision.reason).put("id", entry.optString("id"))
    }

    private fun entryId(alert: AlertCore.Alert, now: Long): String =
        AlertCore.sign("id", alert, now).take(20) + "-" + now.toString(36)

    @Synchronized
    private fun inbox(): List<JSONObject> {
        val list = try {
            val a = JSONArray(inboxFile.readText())
            (0 until a.length()).map(a::getJSONObject)
        } catch (_: Exception) {
            emptyList()
        }
        return AlertCore.prune(list, System.currentTimeMillis())
    }

    @Synchronized
    private fun saveInbox(entries: List<JSONObject>) {
        val pruned = AlertCore.prune(entries, System.currentTimeMillis())
        runCatching {
            val tmp = File(ctx.filesDir, "alerts-inbox.json.tmp")
            tmp.writeText(JSONArray(pruned).toString())
            if (!tmp.renameTo(inboxFile)) tmp.copyTo(inboxFile, overwrite = true)
        }
    }

    @Synchronized
    private fun patchEntry(id: String, edit: (JSONObject) -> Unit) {
        val list = inbox().map { e ->
            if (e.optString("id") == id) JSONObject(e.toString()).also(edit) else e
        }
        saveInbox(list)
    }

    private fun cooldowns(): Map<String, Long> = try {
        val o = JSONObject(prefs.getString("cooldowns", "{}") ?: "{}")
        o.keys().asSequence().associateWith { o.optLong(it, 0) }
    } catch (_: Exception) {
        emptyMap()
    }

    private fun saveCooldown(dedupKey: String, atMs: Long) {
        val next = JSONObject()
        for ((k, v) in cooldowns()) next.put(k, v)
        next.put(dedupKey, atMs)
        prefs.edit().putString("cooldowns", next.toString()).apply()
    }

    /**
     * REQ-20261223-087: file one alert for a source outside the allowed networks.
     * ip|port dedupe + one-hour cooldown live in [ConnectionGuardCore]; the alert body
     * carries only ip, port, verdict and time - never a token or a payload.
     */
    fun fileConnection(ip: String, port: Int) {
        if (!Config(ctx).connAlertsEnabled) return
        val key = ConnectionGuardCore.dedupKey(ip, port)
        val now = System.currentTimeMillis()
        if (!ConnectionGuardCore.shouldAlert(ip, port, cooldowns()[key] ?: 0L, now, enabled = true)) return
        saveCooldown(key, now)
        val verdict = ConnectionGuardCore.classify(ip)
        fileViaGate(
            AlertCore.Alert(
                "phone", NotifyCore.Severity.WARNING,
                "Connection attempt from outside your networks",
                "$ip:$port · ${verdict.wire} · ${java.time.Instant.ofEpochMilli(now)}",
                key,
            ),
        )
    }

    private fun audit(client: String, source: String, args: JSONObject, error: String?) {
        runCatching {
            Mcp.instance?.auditEvent(client, "alerts", "alert.ingest:$source", args, error)
        }
    }
}
