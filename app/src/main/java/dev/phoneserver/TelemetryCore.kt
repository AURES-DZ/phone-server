package dev.phoneserver

import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.time.Instant

/**
 * Central bottleneck-report aggregation: pure schema/fingerprint/window logic.
 *
 * Reporters inside each project/tool send metadata ONLY (task type, times,
 * error codes/signatures, queue depths, version — schema v1, see
 * docs/TELEMETRY-AGGREGATOR.md); file contents and secrets are rejected by
 * the allowlist validation below. Aggregation is by fingerprint with
 * 1-minute buckets, 10-minute threshold windows, and a 30-minute alert
 * anti-flood per fingerprint. Persistence (SQLite snapshot) lives in
 * TelemetryStore; this core is Android-free and JVM-unit-tested.
 */
object TelemetryCore {

    data class Report(
        val toolId: String,
        val projectId: String?,
        val sessionId: String?,
        val taskType: String,
        val startedAtMs: Long,
        val durationMs: Long,
        val outcome: String,
        val errorCode: String?,
        val errorSignature: String?,
        val queueDepth: Long,
        val version: String,
        val seq: Long,
    )

    class ParseResult(val report: Report?, val error: String?)

    data class Outcome(
        val accepted: Boolean,
        val duplicate: Boolean,
        val reason: String?,
        val fingerprint: String?,
        val criticalNow: Boolean,
        val alertEmitted: Boolean,
    )

    class Bucket(
        val minute: Long,
        val fingerprint: String,
        var toolId: String,
        var taskType: String,
        var errorCode: String?,
        var errorSignature: String?,
        var versionWindow: String,
        var count: Long = 0,
        var failures: Long = 0,
        val durations: MutableList<Long> = mutableListOf(),
        var durationsTotal: Long = 0,
        var queueMax: Long = 0,
    )

    class Summary(
        val fingerprint: String,
        var toolId: String,
        var taskType: String,
        var errorCode: String?,
        var errorSignature: String?,
        var versionWindow: String,
        var firstSeen: Long = 0,
        var lastSeen: Long = 0,
        var totalCount: Long = 0,
        var totalFailures: Long = 0,
        var queueMaxOverall: Long = 0,
        var lastAlertAt: Long? = null,
    )

    data class Alert(val fingerprint: String, val atMs: Long, val reason: String)

    data class SummaryView(
        val fingerprint: String,
        val toolId: String,
        val taskType: String,
        val errorCode: String?,
        val errorSignature: String?,
        val versionWindow: String,
        val firstSeen: Long,
        val lastSeen: Long,
        val totalCount: Long,
        val totalFailures: Long,
        val windowCount: Long,
        val windowFailures: Long,
        val windowRate: Double,
        val p95Ms: Long?,
        val queueMax: Long,
        val status: String,
        val trendPerMin: Double?,
        val lastAlertAt: Long?,
    )

    class State {
        val buckets = mutableMapOf<String, Bucket>()
        val summaries = mutableMapOf<String, Summary>()
        val alerts = mutableListOf<Alert>()
        val disabledTools = mutableSetOf<String>()
        /** dedupe keys "fingerprint|toolId|seq" -> first-seen ms (insertion ordered). */
        val seen = linkedMapOf<String, Long>()
        val lastSeq = mutableMapOf<String, Long>()
    }

    private val ALLOWED = setOf(
        "v", "toolId", "projectId", "sessionId", "taskType", "startedAt",
        "durationMs", "outcome", "errorCode", "errorSignature", "queueDepth", "version", "seq",
    )
    private val SLUG = Regex("^[A-Za-z0-9._-]{1,64}$")
    private val SECRET_SHAPE = Regex("(?i)(password|secret|bearer|api[_-]?key|sk-)")

    const val BUCKET_RETENTION_MS = 7L * 24 * 3600 * 1000
    const val RAW_RETENTION_MS = 24L * 3600 * 1000
    const val SUMMARY_RETENTION_MS = 30L * 24 * 3600 * 1000
    /** Fixed task-type enumeration (client table in docs/TELEMETRY-AGGREGATOR.md). */
    val TASK_TYPES = setOf("build", "test", "deploy", "runtime", "sync", "other")
    /** Fixed outcome enumeration. */
    val OUTCOMES = setOf("ok", "fail", "timeout")
    /** Max accepted future skew of startedAt vs. server receive time. */
    const val SKEW_TOLERANCE_MS = 300_000L
    /** Max serialized report payload at the MCP ingest boundary. */
    const val MAX_PAYLOAD_CHARS = 4096
    const val MAX_SEEN_KEYS = 50_000
    const val MAX_DURATIONS_PER_BUCKET = 500
    const val ALERT_COOLDOWN_MS = 30L * 60 * 1000

    private class Reject(message: String) : Exception(message)

    fun versionWindow(version: String?): String {
        if (version.isNullOrBlank()) return "0.0"
        val parts = version.trim().split(".")
        val major = parts.getOrNull(0)?.filter { it.isDigit() }?.takeIf { it.isNotEmpty() } ?: "0"
        val minor = parts.getOrNull(1)?.filter { it.isDigit() }?.takeIf { it.isNotEmpty() } ?: "0"
        return "$major.$minor"
    }

    fun fingerprint(r: Report): String {
        val raw = listOf(r.toolId, r.taskType, r.errorCode.orEmpty(), r.errorSignature.orEmpty(), versionWindow(r.version))
            .joinToString("|")
        val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun reqString(o: JSONObject, key: String, maxLen: Int): String {
        val v = o.opt(key) ?: throw Reject("missing:$key")
        if (v !is String) throw Reject("type:$key")
        if (v.isEmpty() || v.length > maxLen) throw Reject("length:$key")
        if (SECRET_SHAPE.containsMatchIn(v)) throw Reject("secret-shaped:$key")
        return v
    }

    private fun optString(o: JSONObject, key: String, maxLen: Int): String? {
        if (!o.has(key) || o.isNull(key)) return null
        val v = o.opt(key)
        if (v !is String) throw Reject("type:$key")
        if (v.length > maxLen) throw Reject("length:$key")
        if (SECRET_SHAPE.containsMatchIn(v)) throw Reject("secret-shaped:$key")
        return v
    }

    private fun reqLong(o: JSONObject, key: String, min: Long, max: Long): Long {
        val v = o.opt(key) ?: throw Reject("missing:$key")
        if (v !is Number) throw Reject("type:$key")
        val n = v.toLong()
        if (n < min || n > max) throw Reject("range:$key")
        return n
    }

    fun parse(o: JSONObject): ParseResult = try {
        val keys = o.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            if (k !in ALLOWED) throw Reject("unknown-field:$k")
        }
        val vNum = o.opt("v") as? Number ?: throw Reject("missing:v")
        if (vNum.toInt() != 1) throw Reject("version:v")
        val toolId = reqString(o, "toolId", 64)
        if (!SLUG.matches(toolId)) throw Reject("slug:toolId")
        val projectId = optString(o, "projectId", 64)
        if (projectId != null && !SLUG.matches(projectId)) throw Reject("slug:projectId")
        val sessionId = optString(o, "sessionId", 64)
        val taskType = reqString(o, "taskType", 32)
        if (taskType !in TASK_TYPES) throw Reject("taskType:$taskType")
        val startedRaw = o.opt("startedAt") ?: throw Reject("missing:startedAt")
        val startedAtMs = when (startedRaw) {
            is Number -> startedRaw.toLong()
            is String -> try {
                Instant.parse(startedRaw).toEpochMilli()
            } catch (_: Exception) {
                throw Reject("bad-startedAt")
            }
            else -> throw Reject("type:startedAt")
        }
        if (startedAtMs < 0) throw Reject("range:startedAt")
        val durationMs = reqLong(o, "durationMs", 0, 86_400_000)
        val outcome = reqString(o, "outcome", 16)
        if (outcome !in OUTCOMES) throw Reject("outcome:$outcome")
        val errorCode = optString(o, "errorCode", 64)
        if (errorCode != null && !SLUG.matches(errorCode)) throw Reject("slug:errorCode")
        val errorSignature = optString(o, "errorSignature", 128)
        if (errorSignature != null && errorSignature.any { it == '\n' || it == '\r' }) throw Reject("shape:errorSignature")
        val queueDepth = if (o.has("queueDepth") && !o.isNull("queueDepth")) reqLong(o, "queueDepth", 0, 1_000_000) else 0L
        val version = optString(o, "version", 32) ?: ""
        val seq = reqLong(o, "seq", 0, Long.MAX_VALUE)
        ParseResult(
            Report(toolId, projectId, sessionId, taskType, startedAtMs, durationMs, outcome,
                errorCode, errorSignature, queueDepth, version, seq), null)
    } catch (e: Reject) {
        ParseResult(null, e.message)
    }

    class Aggregator(val state: State = State()) {

        fun ingest(report: Report, nowMs: Long): Outcome {
            if (report.toolId in state.disabledTools) {
                return Outcome(false, false, "tool-disabled", null, false, false)
            }
            if (report.startedAtMs > nowMs + SKEW_TOLERANCE_MS) {
                return Outcome(false, false, "skew:startedAt-future", null, false, false)
            }
            val fp = fingerprint(report)
            val last = state.lastSeq[report.toolId]
            if (last != null && report.seq <= last) {
                return Outcome(false, true, "stale-or-duplicate-seq", fp, false, false)
            }
            val dedupKey = "$fp|${report.toolId}|${report.seq}"
            if (dedupKey in state.seen) {
                return Outcome(false, true, "duplicate", fp, false, false)
            }
            prune(nowMs)
            state.seen[dedupKey] = nowMs
            while (state.seen.size > MAX_SEEN_KEYS) {
                state.seen.remove(state.seen.keys.first())
            }
            state.lastSeq[report.toolId] = report.seq
            val minute = report.startedAtMs / 60_000L
            val bucketKey = "$fp|$minute"
            val bucket = state.buckets.getOrPut(bucketKey) {
                Bucket(minute, fp, report.toolId, report.taskType, report.errorCode,
                    report.errorSignature, versionWindow(report.version))
            }
            bucket.count++
            if (report.outcome != "ok") bucket.failures++
            bucket.durationsTotal++
            if (bucket.durations.size < MAX_DURATIONS_PER_BUCKET) bucket.durations.add(report.durationMs)
            if (report.queueDepth > bucket.queueMax) bucket.queueMax = report.queueDepth
            val summary = state.summaries.getOrPut(fp) {
                Summary(fp, report.toolId, report.taskType, report.errorCode,
                    report.errorSignature, versionWindow(report.version),
                    firstSeen = report.startedAtMs, lastSeen = report.startedAtMs)
            }
            summary.toolId = report.toolId
            summary.taskType = report.taskType
            summary.errorCode = report.errorCode ?: summary.errorCode
            summary.errorSignature = report.errorSignature ?: summary.errorSignature
            summary.versionWindow = versionWindow(report.version)
            if (report.startedAtMs < summary.firstSeen) summary.firstSeen = report.startedAtMs
            if (report.startedAtMs > summary.lastSeen) summary.lastSeen = report.startedAtMs
            summary.totalCount++
            if (report.outcome != "ok") summary.totalFailures++
            if (report.queueDepth > summary.queueMaxOverall) summary.queueMaxOverall = report.queueDepth
            val (critical, reason) = criticality(fp, nowMs)
            var alertEmitted = false
            if (critical) {
                val lastAlert = summary.lastAlertAt
                if (lastAlert == null || nowMs - lastAlert >= ALERT_COOLDOWN_MS) {
                    state.alerts.add(Alert(fp, nowMs, reason))
                    if (state.alerts.size > 500) state.alerts.removeAt(0)
                    summary.lastAlertAt = nowMs
                    alertEmitted = true
                }
            }
            return Outcome(true, false, null, fp, critical, alertEmitted)
        }

        private data class WindowStats(val count: Long, val failures: Long, val durations: List<Long>, val queueMax: Long)

        private fun windowStats(fp: String, fromMs: Long, toMs: Long): WindowStats {
            val fromMin = fromMs / 60_000L
            val toMin = toMs / 60_000L
            var count = 0L
            var failures = 0L
            var queueMax = 0L
            val durations = mutableListOf<Long>()
            for ((_, b) in state.buckets) {
                if (b.fingerprint != fp || b.minute < fromMin || b.minute > toMin) continue
                count += b.count
                failures += b.failures
                durations.addAll(b.durations)
                if (b.queueMax > queueMax) queueMax = b.queueMax
            }
            return WindowStats(count, failures, durations, queueMax)
        }

        private fun percentile(values: List<Long>, q: Double): Long? {
            if (values.isEmpty()) return null
            val sorted = values.sorted()
            val idx = kotlin.math.ceil(q * sorted.size).toInt() - 1
            return sorted[idx.coerceIn(0, sorted.size - 1)]
        }

        /** (critical, reason) over the trailing 10-minute window ending at [nowMs]. */
        fun criticality(fp: String, nowMs: Long): Pair<Boolean, String> {
            val w = windowStats(fp, nowMs - 10 * 60_000L, nowMs)
            if (w.queueMax >= 100) return true to "queue-depth>=100"
            if (w.count >= 20) {
                val rate = if (w.count > 0) w.failures.toDouble() / w.count else 0.0
                if (w.failures >= 20 && rate >= 0.25) return true to "failures>=20 rate>=25%"
                val p95 = percentile(w.durations, 0.95)
                if (p95 != null && p95 >= 2000) return true to "p95>=2000ms"
            }
            return false to ""
        }

        fun prune(nowMs: Long) {
            val bucketCut = (nowMs - BUCKET_RETENTION_MS) / 60_000L
            state.buckets.keys.filter { (state.buckets[it]?.minute ?: 0) < bucketCut }
                .forEach { state.buckets.remove(it) }
            val seenCut = nowMs - RAW_RETENTION_MS
            state.seen.keys.filter { (state.seen[it] ?: 0) < seenCut }.forEach { state.seen.remove(it) }
            val summaryCut = nowMs - SUMMARY_RETENTION_MS
            state.summaries.keys.filter { (state.summaries[it]?.lastSeen ?: 0) < summaryCut }
                .forEach { state.summaries.remove(it) }
        }

        fun summaries(nowMs: Long, status: String? = null): List<SummaryView> {
            prune(nowMs)
            return state.summaries.values.map { s ->
                val cur = windowStats(s.fingerprint, nowMs - 10 * 60_000L, nowMs)
                val prev = windowStats(s.fingerprint, nowMs - 20 * 60_000L, nowMs - 10 * 60_000L - 1)
                val (critical, _) = criticality(s.fingerprint, nowMs)
                val st = when {
                    critical -> "critical"
                    cur.count == 0L && prev.count == 0L && s.totalCount > 0 -> "closed-candidate"
                    else -> "open"
                }
                val trend = if (cur.count + prev.count > 0) (cur.count - prev.count).toDouble() / 10.0 else null
                SummaryView(
                    s.fingerprint, s.toolId, s.taskType, s.errorCode, s.errorSignature, s.versionWindow,
                    s.firstSeen, s.lastSeen, s.totalCount, s.totalFailures,
                    cur.count, cur.failures,
                    if (cur.count > 0) cur.failures.toDouble() / cur.count else 0.0,
                    percentile(cur.durations, 0.95), maxOf(s.queueMaxOverall, cur.queueMax),
                    st, trend, s.lastAlertAt)
            }.filter { status == null || it.status == status }
                .sortedByDescending { it.lastSeen }
        }

        fun detail(fp: String, nowMs: Long): SummaryView? = summaries(nowMs).firstOrNull { it.fingerprint == fp }

        fun alertsSince(sinceMs: Long): List<Alert> = state.alerts.filter { it.atMs >= sinceMs }

        fun toJson(): JSONObject {
            val buckets = JSONArray()
            for (b in state.buckets.values) {
                buckets.put(JSONObject()
                    .put("minute", b.minute).put("fp", b.fingerprint).put("toolId", b.toolId)
                    .put("taskType", b.taskType).put("errorCode", b.errorCode ?: JSONObject.NULL)
                    .put("errorSignature", b.errorSignature ?: JSONObject.NULL)
                    .put("versionWindow", b.versionWindow).put("count", b.count)
                    .put("failures", b.failures)
                    .put("durations", JSONArray(b.durations))
                    .put("durationsTotal", b.durationsTotal).put("queueMax", b.queueMax))
            }
            val summaries = JSONArray()
            for (s in state.summaries.values) {
                summaries.put(JSONObject()
                    .put("fp", s.fingerprint).put("toolId", s.toolId).put("taskType", s.taskType)
                    .put("errorCode", s.errorCode ?: JSONObject.NULL)
                    .put("errorSignature", s.errorSignature ?: JSONObject.NULL)
                    .put("versionWindow", s.versionWindow).put("firstSeen", s.firstSeen)
                    .put("lastSeen", s.lastSeen).put("totalCount", s.totalCount)
                    .put("totalFailures", s.totalFailures).put("queueMaxOverall", s.queueMaxOverall)
                    .put("lastAlertAt", s.lastAlertAt ?: JSONObject.NULL))
            }
            val alerts = JSONArray()
            for (a in state.alerts) {
                alerts.put(JSONObject().put("fp", a.fingerprint).put("at", a.atMs).put("reason", a.reason))
            }
            val seen = JSONArray()
            for ((k, at) in state.seen) seen.put(JSONObject().put("k", k).put("at", at))
            val lastSeq = JSONObject()
            for ((k, v) in state.lastSeq) lastSeq.put(k, v)
            return JSONObject()
                .put("buckets", buckets).put("summaries", summaries).put("alerts", alerts)
                .put("disabledTools", JSONArray(state.disabledTools.toList()))
                .put("seen", seen).put("lastSeq", lastSeq)
        }

        companion object {
            fun fromJson(o: JSONObject?): Aggregator {
                val agg = Aggregator()
                if (o == null) return agg
                val st = agg.state
                val buckets = o.optJSONArray("buckets") ?: JSONArray()
                for (i in 0 until buckets.length()) {
                    val b = buckets.getJSONObject(i)
                    val durations = mutableListOf<Long>()
                    val darr = b.optJSONArray("durations") ?: JSONArray()
                    for (j in 0 until darr.length()) durations.add(darr.optLong(j))
                    val bucket = Bucket(
                        b.optLong("minute"), b.optString("fp"), b.optString("toolId"),
                        b.optString("taskType"),
                        if (b.isNull("errorCode")) null else b.optString("errorCode").ifEmpty { null },
                        if (b.isNull("errorSignature")) null else b.optString("errorSignature").ifEmpty { null },
                        b.optString("versionWindow"))
                    bucket.count = b.optLong("count")
                    bucket.failures = b.optLong("failures")
                    bucket.durations.addAll(durations)
                    bucket.durationsTotal = b.optLong("durationsTotal", bucket.count)
                    bucket.queueMax = b.optLong("queueMax")
                    st.buckets["${bucket.fingerprint}|${bucket.minute}"] = bucket
                }
                val summaries = o.optJSONArray("summaries") ?: JSONArray()
                for (i in 0 until summaries.length()) {
                    val s = summaries.getJSONObject(i)
                    val sum = Summary(
                        s.optString("fp"), s.optString("toolId"), s.optString("taskType"),
                        if (s.isNull("errorCode")) null else s.optString("errorCode").ifEmpty { null },
                        if (s.isNull("errorSignature")) null else s.optString("errorSignature").ifEmpty { null },
                        s.optString("versionWindow"),
                        firstSeen = s.optLong("firstSeen"), lastSeen = s.optLong("lastSeen"))
                    sum.totalCount = s.optLong("totalCount")
                    sum.totalFailures = s.optLong("totalFailures")
                    sum.queueMaxOverall = s.optLong("queueMaxOverall")
                    sum.lastAlertAt = if (s.isNull("lastAlertAt")) null else s.optLong("lastAlertAt")
                    st.summaries[sum.fingerprint] = sum
                }
                val alerts = o.optJSONArray("alerts") ?: JSONArray()
                for (i in 0 until alerts.length()) {
                    val a = alerts.getJSONObject(i)
                    st.alerts.add(Alert(a.optString("fp"), a.optLong("at"), a.optString("reason")))
                }
                val disabled = o.optJSONArray("disabledTools") ?: JSONArray()
                for (i in 0 until disabled.length()) st.disabledTools.add(disabled.optString(i))
                val seen = o.optJSONArray("seen") ?: JSONArray()
                for (i in 0 until seen.length()) {
                    val e = seen.getJSONObject(i)
                    st.seen[e.optString("k")] = e.optLong("at")
                }
                val lastSeq = o.optJSONObject("lastSeq") ?: JSONObject()
                val keys = lastSeq.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    st.lastSeq[k] = lastSeq.optLong(k)
                }
                return agg
            }
        }
    }
}
