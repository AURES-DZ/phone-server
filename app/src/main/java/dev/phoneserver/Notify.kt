package dev.phoneserver

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.LocalDate
import java.time.LocalTime
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Notification Intelligence: one place that decides which server events deserve a push, sends
 * them through the ntfy and Telegram settings the user already configured for routines, and keeps
 * a short history with the result per channel.
 *
 * It never creates a second notification server. The ntfy topic or Telegram bot is the delivery
 * path; this class only adds the rules (severity, quiet hours, cooldowns), the event catalogue and
 * the history the dashboard shows.
 */
class Notify(private val context: Context) {
    private val ctx = context.applicationContext
    private val prefs = ctx.getSharedPreferences("notify", Context.MODE_PRIVATE)
    private val channels = ctx.getSharedPreferences("routines", Context.MODE_PRIVATE)
    private val historyFile = File(ctx.filesDir, "notifications.json")
    private val clock = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "notify-clock").apply { isDaemon = true }
    }
    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "notify").apply { isDaemon = true }
    }
    private val lastSent = HashMap<String, Long>()
    private val lastState = HashMap<String, Supervisor.State>()

    fun start() {
        clock.scheduleWithFixedDelay(::tick, 60, 300, TimeUnit.SECONDS)
    }

    /** One periodic pass: low battery, low storage and a module that stopped after restarts. */
    private fun tick() {
        batteryTick()
        diskTick()
        moduleTick()
        digestTick()
    }

    fun stop() {
        clock.shutdownNow()
        worker.shutdownNow()
    }

    // --- settings -------------------------------------------------------------------------

    private fun settings(): NotifyCore.Settings = NotifyCore.settingsFrom(
        enabled = prefs.getBoolean("enabled", true),
        eventsCsv = prefs.getString("events", null),
        minSeverity = prefs.getString("minSeverity", "info"),
        quiet = prefs.getBoolean("quiet", false),
        quietStart = prefs.getString("quietStart", "22:00"),
        quietEnd = prefs.getString("quietEnd", "07:00"),
        cooldown = prefs.getInt("cooldownMinutes", NotifyCore.DEFAULT_COOLDOWN_MINUTES),
        routes = routes(),
    )

    /** Per-event channel routing, stored as a small JSON object: {"job.failed":["ntfy"]}. */
    private fun routes(): Map<String, Set<String>> = runCatching {
        val o = JSONObject(prefs.getString("routes", "{}") ?: "{}")
        o.keys().asSequence().associateWith { key ->
            val a = o.optJSONArray(key) ?: return@associateWith emptySet<String>()
            (0 until a.length()).mapNotNull { a.optString(it).takeIf { c -> c.isNotEmpty() } }.toSet()
        }
    }.getOrDefault(emptyMap())

    fun status(): JSONObject {
        val s = settings()
        val events = JSONArray()
        for (e in NotifyCore.EVENTS) {
            events.put(JSONObject().put("id", e.id).put("severity", e.severity.id).put("on", e.id in s.events)
                .put("channels", JSONArray(NotifyCore.channelsFor(s, e.id).toList().sorted())))
        }
        val history = history().take(30)
        val webhook = prefs.getString("webhook", "") ?: ""
        val webhookSafe = if (webhook.isBlank()) "" else {
            try { URL(webhook).let { "${it.protocol}://${it.host}${if (it.port != -1 && it.port != it.defaultPort) ":${it.port}" else ""}" } }
            catch (_: Exception) { "configured" }
        }
        return JSONObject()
            .put("enabled", s.enabled)
            .put("events", events)
            .put("minSeverity", s.minSeverity.id)
            .put("quiet", s.quiet)
            .put("quietStart", NotifyCore.formatClock(s.quietStart))
            .put("quietEnd", NotifyCore.formatClock(s.quietEnd))
            .put("cooldownMinutes", s.cooldownMinutes)
            .put("webhook", webhookSafe)
            .put("hasWebhook", webhook.isNotBlank())
            .put("digest", prefs.getInt("digest", -1).let { if (it < 0) "" else NotifyCore.formatClock(it) })
            .put("channels", JSONObject()
                .put("ntfy", !channels.getString("ntfy_topic", "").isNullOrEmpty())
                .put("telegram", !channels.getString("telegram_token", "").isNullOrEmpty() &&
                    !channels.getString("telegram_chat", "").isNullOrEmpty()))
            .put("unread", history.count { !it.optBoolean("read", false) })
            .put("history", JSONArray(history))
    }

    // --- events ---------------------------------------------------------------------------

    /**
     * Queues a push; the caller never waits for the network. The one policy+silent gate
     * ([NotifyPolicyCore] via [decideFor]) runs first and suppresses every automatic push in
     * silent mode (or under that family's per-service policy): on suppression this returns with
     * no push queued and no history entry, exactly as the old silent-mode return did. The
     * [NotifyCore.shouldSend] rules (enabled, event on/off, min severity, quiet hours,
     * cooldown) still run after it, in [decide].
     */
    fun event(id: String, title: String, body: String, severity: NotifyCore.Severity? = null) {
        val def = NotifyCore.event(id)
        val sev = severity ?: def?.severity ?: NotifyCore.Severity.INFO
        if (!decideFor(ctx, serviceForEvent(id), id, sev).notify) return
        val tag = id
        val decision = decide(id, LocalTime.now().toSecondOfDay() / 60, tag)
        if (!decision.send) return
        worker.execute { runCatching { deliver(id, sev, title, body, tag) } }
    }

    /** Used by the test button: sends even when the event is muted, but still needs a channel. */
    fun test(): JSONObject {
        val title = "Phone Server test"
        val body = "If you can read this, notifications from the phone work."
        return deliver("test", NotifyCore.Severity.INFO, title, body, "test", force = true)
    }

    private fun decide(id: String, nowMinute: Int, tag: String): NotifyCore.Decision {
        val settings = settings()
        val last = synchronized(lastSent) { lastSent[tag] ?: 0L }
        val decision = NotifyCore.shouldSend(settings, id, nowMinute, last, System.currentTimeMillis())
        if (decision.send) return decision
        if (decision.reason == "cooldown" && id in SETTLED_EVENTS) {
            // A low battery, low storage or stopped service stays that way for hours: one
            // reminder per six hours is enough.
            val sixHoursAgo = System.currentTimeMillis() - 6 * 3600_000L
            if (last in 1 until sixHoursAgo) return NotifyCore.Decision(true, "ok")
        }
        return decision
    }

    /** Current settings for the alerts gate ([AlertCore.decide] reads the same fields). */
    fun alertSettings(): NotifyCore.Settings = settings()

    /**
     * Delivers one external alert (Alerts v1): the same channels and policy gate as
     * [deliver], but the policy service key is the alert's [source] instead of the
     * event-id family, so a per-source policy (never / errors-only / silent) applies
     * to signed external sources exactly as it does to module families. The caller
     * (Alerts) has already run the routing decision; this gate is the same one
     * deliver() always runs, so a suppression here stops the push a second time.
     */
    fun externalAlert(source: String, title: String, body: String, severity: NotifyCore.Severity, dedupKey: String): JSONObject =
        deliver("alert.$source", severity, title, body, NotifyCore.tag(dedupKey), service = source)

    private fun deliver(
        id: String,
        severity: NotifyCore.Severity,
        title: String,
        body: String,
        tag: String,
        force: Boolean = false,
        service: String? = null,
    ): JSONObject {
        // The same policy+silent gate as event() guards every non-forced delivery (pushes and
        // the daily digest alike): on suppression this returns before any attempt and before
        // appendHistory, exactly as the old silent-mode branch did — including its result JSON
        // for silent mode. The explicit test button (force) bypasses policy and silent mode,
        // as it bypassed silent mode before, and still records its history below.
        if (!force) {
            val policyDecision = decideFor(ctx, service ?: serviceForEvent(id), id, severity)
            if (!policyDecision.notify) {
                val reason = if (policyDecision.outcome == NotifyPolicyCore.Outcome.SUPPRESS_SILENT) {
                    "silent mode"
                } else {
                    policyDecision.reason
                }
                return JSONObject().put("ok", false).put("results", JSONObject().put("none", reason))
            }
        }
        val results = JSONObject()
        var attempted = false
        val route = if (force) NotifyCore.CHANNELS.toSet() else NotifyCore.channelsFor(settings(), id)
        
        // N-9: reject non-https ntfy_server when ntfy_token is set (allow http://127.0.0.1 or localhost only)
        val ntfyToken = channels.getString("ntfy_token", "").orEmpty()
        val ntfyServerRaw = channels.getString("ntfy_server", "https://ntfy.sh").orEmpty()
            .trim().ifEmpty { "https://ntfy.sh" }.trimEnd('/')
        val ntfyServer = if (ntfyToken.isNotEmpty() && ntfyServerRaw.startsWith("http://")) {
            // Only allow http:// for localhost addresses when token is set
            try {
                val url = URL(ntfyServerRaw)
                if (url.host in setOf("127.0.0.1", "localhost", "[::1]")) ntfyServerRaw else "https://ntfy.sh"
            } catch (_: Exception) { "https://ntfy.sh" }
        } else {
            ntfyServerRaw
        }
        
        val ntfyTopic = channels.getString("ntfy_topic", "").orEmpty()
        if (ntfyTopic.isNotEmpty() && "ntfy" in route) {
            attempted = true
            results.put("ntfy", try {
                val headers = buildMap {
                    put("Title", NotifyCore.headerTitle(title))
                    put("Tags", NotifyCore.tag(tag))
                    ntfyToken?.takeIf { it.isNotEmpty() }?.let { put("Authorization", "Bearer $it") }
                }
                post(
                    "$ntfyServer/${URLEncoder.encode(ntfyTopic, "UTF-8")}",
                    NotifyCore.body(body).toByteArray(),
                    "text/plain",
                    headers,
                )
                "sent"
            } catch (e: Exception) {
                // N-8: scrub token from exception message
                "failed: ${e.message?.replace(ntfyToken, "[REDACTED]") ?: e.javaClass.simpleName}"
            })
        }
        val telegramToken = channels.getString("telegram_token", "").orEmpty()
        val telegramChat = channels.getString("telegram_chat", "").orEmpty()
        if (telegramToken.isNotEmpty() && telegramChat.isNotEmpty() && "telegram" in route) {
            attempted = true
            results.put("telegram", try {
                val text = "${NotifyCore.headerTitle(title)}\n\n${NotifyCore.body(body)}".take(4000)
                val payload = JSONObject().put("chat_id", telegramChat).put("text", text)
                    .put("disable_web_page_preview", true)
                post("https://api.telegram.org/bot$telegramToken/sendMessage",
                    payload.toString().toByteArray(), "application/json")
                "sent"
            } catch (e: Exception) {
                // N-8: scrub token from exception message
                "failed: ${e.message?.replace(telegramToken, "[REDACTED]") ?: e.javaClass.simpleName}"
            })
        }
        val webhook = NotifyCore.webhookTarget(prefs.getString("webhook", ""))
        if (webhook != null) {
            attempted = true
            results.put("webhook", try {
                val payload = JSONObject().put("id", id).put("title", NotifyCore.headerTitle(title))
                    .put("body", NotifyCore.body(body)).put("severity", severity.id).put("at", System.currentTimeMillis())
                post(webhook, payload.toString().toByteArray(), "application/json")
                "sent"
            } catch (e: Exception) {
                // N-8: scrub webhook URL from exception message
                "failed: ${e.message?.replace(webhook, "[REDACTED]") ?: e.javaClass.simpleName}"
            })
        }
        if (!attempted) {
            results.put("none", "no channel configured")
            if (!force) return JSONObject().put("ok", false).put("results", results)
        } else {
            synchronized(lastSent) { lastSent[tag] = System.currentTimeMillis() }
        }
        val entry = JSONObject()
            .put("id", id)
            .put("title", NotifyCore.headerTitle(title))
            .put("body", NotifyCore.body(body))
            .put("severity", severity.id)
            .put("at", System.currentTimeMillis())
            .put("results", results)
            .put("read", false)
        appendHistory(entry)
        return JSONObject().put("ok", attempted).put("results", results)
    }

    private fun post(url: String, body: ByteArray, type: String, headers: Map<String, String> = emptyMap()) {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 10_000
            readTimeout = 20_000
            doOutput = true
            setRequestProperty("Content-Type", type)
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
            setFixedLengthStreamingMode(body.size)
            outputStream.use { it.write(body) }
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                val detail = (conn.errorStream?.use { it.readBytes().toString(Charsets.UTF_8) } ?: "").take(300)
                throw IOException("HTTP $code${if (detail.isBlank()) "" else ": $detail"}")
            }
            conn.inputStream.use { it.readBytes() }
        } finally {
            conn.disconnect()
        }
    }

    // --- battery --------------------------------------------------------------------------

    private fun batteryTick() {
        runCatching {
            val battery = ctx.getSystemService(BatteryManager::class.java) ?: return
            val level = battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            if (level !in 0..15) return
            val intent = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val charging = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) in setOf(
                BatteryManager.BATTERY_STATUS_CHARGING, BatteryManager.BATTERY_STATUS_FULL,
            )
            if (charging) return
            event("battery.low", "Phone Server: battery low", "The phone is at $level% and not charging.")
        }
    }

    /** Warns once the free space on the app's data volume drops below the threshold. */
    private fun diskTick() {
        runCatching {
            val freeMb = ctx.filesDir.usableSpace / (1024 * 1024)
            if (freeMb in 0 until LOW_DISK_MB) {
                event("disk.low", "Phone Server: storage is low",
                    "Only $freeMb MB free. Free some space or move a library; the server can fail to write and a backup will not fit.")
            }
        }
    }

    /** Warns when a supervised service gave up and stayed stopped. */
    private fun moduleTick() {
        val sup = ServerService.supervisor ?: return
        for (d in sup.daemons) {
            val prev = synchronized(lastState) { lastState[d.spec.name] }
            val now = d.state
            if (prev != null && prev != Supervisor.State.STOPPED &&
                now == Supervisor.State.STOPPED && d.restarts > 0 && !d.sleeping) {
                event("module.down", "Phone Server: ${d.spec.name} stopped",
                    "The ${d.spec.name} service stopped after ${d.restarts} restart(s). Open Modules to read its log and start it again.")
            }
            synchronized(lastState) { lastState[d.spec.name] = now }
        }
    }

    /** Once a day, at the chosen time, sends a short summary of the last day's events. */
    private fun digestTick() {
        val digestMinute = prefs.getInt("digest", -1)
        if (digestMinute < 0) return
        val now = LocalTime.now()
        val today = LocalDate.now().toEpochDay()
        if (!NotifyCore.digestDue(now.toSecondOfDay() / 60, digestMinute, prefs.getLong("digestLastDay", 0), today)) return
        prefs.edit().putLong("digestLastDay", today).apply()
        val since = System.currentTimeMillis() - 24 * 3600_000L
        val recent = history().filter { it.optLong("at", 0) >= since }
        val summary = if (recent.isEmpty()) "Nothing to report in the last day."
        else recent.take(20).joinToString("\n") { "• ${it.optString("title")}" }
        worker.execute { runCatching { deliver("digest", NotifyCore.Severity.INFO, "Phone Server daily digest", summary, "digest") } }
    }

    // --- history --------------------------------------------------------------------------

    @Synchronized
    private fun history(): List<JSONObject> = try {
        JSONArray(historyFile.readText()).let { a -> (0 until a.length()).map(a::getJSONObject) }
    } catch (_: Exception) { emptyList() }

    @Synchronized
    private fun appendHistory(entry: JSONObject) {
        val list = (listOf(entry) + history()).take(NotifyCore.HISTORY_LIMIT)
        runCatching {
            File(historyFile.parentFile, "notifications.json.tmp").apply { writeText(JSONArray(list).toString()) }
                .renameTo(historyFile)
        }
    }

    @Synchronized
    private fun markRead() {
        val list = history().onEach { it.put("read", true) }
        runCatching {
            File(historyFile.parentFile, "notifications.json.tmp").apply { writeText(JSONArray(list).toString()) }
                .renameTo(historyFile)
        }
    }

    @Synchronized
    private fun clearHistory() {
        runCatching { historyFile.delete() }
    }

    // --- API ------------------------------------------------------------------------------

    fun api(r: Request, seg: List<String>): Response = when {
        r.method == "GET" && seg.isEmpty() -> Response.json(status())
        r.method == "POST" && seg == listOf("settings") -> save(r.json())
        r.method == "POST" && seg == listOf("test") -> {
            val out = test()
            if (out.optBoolean("ok")) Response.json(out)
            else Response.error(409, "Configure ntfy or Telegram first, in the routines settings")
        }
        r.method == "POST" && seg == listOf("read") -> { markRead(); Response.json(status()) }
        r.method == "POST" && seg == listOf("clear") -> { clearHistory(); Response.json(status()) }
        else -> Response.error(404, "No such notification endpoint")
    }

    private fun save(body: JSONObject): Response {
        val events = body.optJSONArray("events")?.let { a ->
            (0 until a.length()).mapNotNull { a.optString(it) }.filter { NotifyCore.event(it) != null }
        } ?: NotifyCore.DEFAULT_EVENTS.toList()
        val quietStart = NotifyCore.parseClock(body.optString("quietStart", "22:00"), -1)
        val quietEnd = NotifyCore.parseClock(body.optString("quietEnd", "07:00"), -1)
        if (quietStart < 0 || quietEnd < 0) return Response.error(400, "Enter quiet hours as HH:mm")
        val e = prefs.edit()
            .putBoolean("enabled", body.optBoolean("enabled", true))
            .putString("events", events.joinToString(","))
            .putString("minSeverity", NotifyCore.Severity.parse(body.optString("minSeverity")).id)
            .putBoolean("quiet", body.optBoolean("quiet", false))
            .putString("quietStart", NotifyCore.formatClock(quietStart))
            .putString("quietEnd", NotifyCore.formatClock(quietEnd))
            .putInt("cooldownMinutes", body.optInt("cooldownMinutes", NotifyCore.DEFAULT_COOLDOWN_MINUTES)
                .coerceIn(0, 24 * 60))
            .putString("webhook", NotifyCore.webhookTarget(body.optString("webhook")) ?: "")
            .putInt("digest", NotifyCore.parseClock(body.optString("digest"), -1))
            .putString("routes", routesJson(body))
        e.apply()
        return Response.json(status())
    }

    /** Validates a "routes" body and keeps only events sent to a strict subset of the channels. */
    private fun routesJson(body: JSONObject): String {
        val out = JSONObject()
        body.optJSONObject("routes")?.let { r ->
            for (key in r.keys()) {
                if (NotifyCore.event(key) == null) continue
                val arr = r.optJSONArray(key) ?: continue
                val chans = (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { c -> c in NotifyCore.CHANNELS } }
                    .distinct()
                if (chans.isNotEmpty() && chans.size < NotifyCore.CHANNELS.size) out.put(key, JSONArray(chans))
            }
        }
        return out.toString()
    }

    companion object {
        /** Free space below this many MB raises `disk.low`. */
        private const val LOW_DISK_MB = 1024L

        /** Events that stay true for hours and only need a reminder every six hours. */
        private val SETTLED_EVENTS = setOf("battery.low", "disk.low", "module.down")

        /** SharedPreferences holding the interim per-service alert policies (see [policyForService]). */
        private const val POLICIES_PREFS = "notify_policies"

        /** Key of the policies JSON object (service -> policy wire name) in [POLICIES_PREFS]. */
        private const val POLICIES_KEY = "policies_json"

        /**
         * Parses a per-service policies JSON object (`{"jellyfin":"never"}`) into normalised
         * policies via [NotifyPolicyCore.policiesFrom]. Null, blank, malformed or non-object
         * input yields an empty map, which [NotifyPolicyCore.policyFor] reads as
         * [NotifyPolicyCore.Policy.ALL] for every service — exactly the behaviour before any
         * per-service policy existed. This pure seam is what NotifyWireTest covers; the Android
         * SharedPreferences read itself is [policyForService].
         */
        fun policiesFromJson(raw: String?): Map<String, NotifyPolicyCore.Policy> {
            val rawMap = runCatching {
                val o = JSONObject(raw ?: "{}")
                o.keys().asSequence().associateWith { key -> o.optString(key) }
            }.getOrDefault(emptyMap())
            return NotifyPolicyCore.policiesFrom(rawMap)
        }

        /**
         * Serialises [policies] to the stored JSON shape (`service -> wire name`), the exact
         * inverse of [policiesFromJson]: keys go through [NotifyPolicyCore.policiesFrom] first,
         * so blank keys drop, keys are trimmed/lowercased and values are written as
         * [NotifyPolicyCore.Policy.wireName]s. Pure seam (see NotifyWireTest); the prefs write
         * itself is [setServicePolicy].
         */
        fun policiesToJson(policies: Map<String, NotifyPolicyCore.Policy>): String {
            val normalised = NotifyPolicyCore.policiesFrom(
                policies.entries.associate { it.key to it.value.wireName },
            )
            val o = JSONObject()
            normalised.forEach { (service, policy) -> o.put(service, policy.wireName) }
            return o.toString()
        }

        /**
         * Pure merge behind [setServicePolicy]: [current] with [service]'s policy replaced by
         * [policy] (matched trim/case-insensitively), or removed when [policy] is
         * [NotifyPolicyCore.Policy.ALL] — ALL is the default, so it is never stored. A blank
         * [service] changes nothing beyond normalising [current]. The result is normalised via
         * [NotifyPolicyCore.policiesFrom] (sorted keys), ready for [policiesToJson].
         */
        fun mergeServicePolicy(
            current: Map<String, NotifyPolicyCore.Policy>,
            service: String,
            policy: NotifyPolicyCore.Policy,
        ): Map<String, NotifyPolicyCore.Policy> {
            val raw = current.entries.associate { it.key to it.value.wireName }.toMutableMap()
            val key = service.trim().lowercase()
            if (key.isEmpty()) return NotifyPolicyCore.policiesFrom(raw)
            raw.keys.filter { it.trim().lowercase() == key }.forEach { raw.remove(it) }
            if (policy != NotifyPolicyCore.Policy.ALL) raw[key] = policy.wireName
            return NotifyPolicyCore.policiesFrom(raw)
        }

        /** The stored policies, normalised; empty when nothing was ever set (every service ALL). */
        fun policiesSnapshot(ctx: Context): Map<String, NotifyPolicyCore.Policy> {
            val raw = ctx.applicationContext
                .getSharedPreferences(POLICIES_PREFS, Context.MODE_PRIVATE)
                .getString(POLICIES_KEY, null)
            return policiesFromJson(raw)
        }

        /**
         * Stores [policy] for [service] in the same `notify_policies`/`policies_json` prefs
         * [policyForService] reads, merging into the snapshot already there. Setting
         * [NotifyPolicyCore.Policy.ALL] removes the service's entry (ALL is the unconfigured
         * default); when no entries remain the whole `policies_json` key is removed, so a
         * cleared editor state is indistinguishable from never having set one. Returns the
         * merged snapshot. This is the write seam the dashboard policy endpoint calls.
         */
        fun setServicePolicy(
            ctx: Context,
            service: String,
            policy: NotifyPolicyCore.Policy,
        ): Map<String, NotifyPolicyCore.Policy> {
            val prefs = ctx.applicationContext
                .getSharedPreferences(POLICIES_PREFS, Context.MODE_PRIVATE)
            val merged = mergeServicePolicy(
                policiesFromJson(prefs.getString(POLICIES_KEY, null)), service, policy,
            )
            val e = prefs.edit()
            if (merged.isEmpty()) e.remove(POLICIES_KEY) else e.putString(POLICIES_KEY, policiesToJson(merged))
            e.apply()
            return merged
        }

        /**
         * The stored policy for [service], from the `notify_policies` prefs (`policies_json`,
         * a JSON object mapping service -> policy wire name, written by [setServicePolicy]).
         * Nothing stored yet means no policies, i.e. ALL for every service.
         */
        fun policyForService(ctx: Context, service: String?): NotifyPolicyCore.Policy =
            NotifyPolicyCore.policyFor(service, policiesSnapshot(ctx))

        /** Maps a [NotifyCore.Severity] onto the identical-ranked [NotifyPolicyCore.Severity]. */
        fun policySeverity(severity: NotifyCore.Severity): NotifyPolicyCore.Severity = when (severity) {
            NotifyCore.Severity.INFO -> NotifyPolicyCore.Severity.INFO
            NotifyCore.Severity.WARNING -> NotifyPolicyCore.Severity.WARNING
            NotifyCore.Severity.CRITICAL -> NotifyPolicyCore.Severity.CRITICAL
        }

        /**
         * The service key an event id answers to for policy lookup: the id's family prefix
         * (`battery.low` -> `battery`, `job.failed` -> `job`, `test` -> `test`); blank ids have
         * none. [event] carries no daemon name (a stopped module's name is only in its title),
         * so this family prefix is the finest key the push wire has today — per-daemon policy
         * keys need a service parameter on the event API, deferred with the policy UI.
         */
        fun serviceForEvent(eventId: String?): String? =
            eventId?.trim()?.lowercase()?.substringBefore('.')?.takeIf { it.isNotEmpty() }

        /**
         * Notification relay gate (§3): composes the relay policy decision ([decideFor]) with
         * [NotifyCore.shouldSend] for the `notification.relay` WARNING event (off by default,
         * never quiet-bypassing). The caller runs this before accepting any relayed post.
         */
        fun relayGate(ctx: Context, nowMinute: Int, nowMs: Long): NotifyCore.Decision {
            val policy = decideFor(ctx, "notification", NotificationRelayCore.EVENT_ID, NotifyCore.Severity.WARNING)
            if (!policy.notify) return NotifyCore.Decision(false, "policy")
            val settings = settingsFromPrefs(ctx)
            val last = ctx.getSharedPreferences("notify", Context.MODE_PRIVATE).getLong("relay_last_sent", 0L)
            return NotifyCore.shouldSend(settings, NotificationRelayCore.EVENT_ID, nowMinute, last, nowMs)
        }

        /** Records a successful relay post so the shouldSend cooldown applies. */
        fun markRelaySent(ctx: Context, nowMs: Long) {
            ctx.getSharedPreferences("notify", Context.MODE_PRIVATE).edit()
                .putLong("relay_last_sent", nowMs).apply()
        }

        /** Reads the persisted push settings; shared by [Notify] and [relayGate]. */
        fun settingsFromPrefs(ctx: Context): NotifyCore.Settings {
            val prefs = ctx.getSharedPreferences("notify", Context.MODE_PRIVATE)
            val routes = runCatching {
                val o = JSONObject(prefs.getString("routes", "{}") ?: "{}")
                o.keys().asSequence().associateWith { key ->
                    val a = o.optJSONArray(key) ?: return@associateWith emptySet<String>()
                    (0 until a.length()).mapNotNull { a.optString(it).takeIf { c -> c.isNotEmpty() } }.toSet()
                }
            }.getOrDefault(emptyMap())
            return NotifyCore.settingsFrom(
                enabled = prefs.getBoolean("enabled", true),
                eventsCsv = prefs.getString("events", null),
                minSeverity = prefs.getString("minSeverity", "info"),
                quiet = prefs.getBoolean("quiet", false),
                quietStart = prefs.getString("quietStart", "22:00"),
                quietEnd = prefs.getString("quietEnd", "07:00"),
                cooldown = prefs.getInt("cooldownMinutes", NotifyCore.DEFAULT_COOLDOWN_MINUTES),
                routes = routes,
            )
        }

        /**
         * The one push gate, wrapping silent mode and per-service policy in a single
         * [NotifyPolicyCore.decide]: the global switch comes from [Config.silentMode], the
         * policy from [policyForService]. With no policies stored, unconfigured services are
         * [NotifyPolicyCore.Policy.ALL] and this reproduces the old silent-mode gate. Callers
         * that suppress must keep their old silent side effects (here: no attempt, no history).
         */
        fun decideFor(
            ctx: Context,
            service: String?,
            eventId: String?,
            severity: NotifyCore.Severity,
            critical: Boolean = false,
        ): NotifyPolicyCore.Decision = NotifyPolicyCore.decide(
            service, eventId, policySeverity(severity), policyForService(ctx, service),
            Config(ctx.applicationContext).silentMode, critical,
        )

        /**
         * Category variant of [decideFor] for Android-channel notifiers, which know their
         * family directly instead of deriving it from an event id (see UpdateNotifications).
         */
        fun decideFor(
            ctx: Context,
            service: String?,
            category: NotifyPolicyCore.Category,
            severity: NotifyPolicyCore.Severity,
            critical: Boolean = false,
        ): NotifyPolicyCore.Decision = NotifyPolicyCore.decide(NotifyPolicyCore.Input(
            service = service,
            category = category,
            severity = severity,
            policy = policyForService(ctx, service),
            silentMode = Config(ctx.applicationContext).silentMode,
            critical = critical,
        ))

        /** Calls from the service layer use these so every pushed message reads the same. */
        fun jobFinished(notify: Notify, title: String, error: String?) {
            if (error == null) {
                notify.event("job.done", "Phone Server: job finished", title)
            } else {
                notify.event("job.failed", "Phone Server: a job failed", "$title\n\n$error")
            }
        }
    }
}
