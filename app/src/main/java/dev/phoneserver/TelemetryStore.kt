package dev.phoneserver

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Bounded SQLite persistence for the telemetry aggregator: one state row
 * (the TelemetryCore snapshot JSON) in an app-private database file. The
 * snapshot itself enforces retention (buckets 7d, raw seen-keys 24h,
 * summaries 30d) at prune time, so storage stays bounded by construction.
 */
class TelemetryStore(private val ctx: Context) {
    private val dbFile: File = File(ctx.filesDir, "telemetry.db")

    @Synchronized
    fun load(): TelemetryCore.Aggregator = try {
        SQLiteDatabase.openOrCreateDatabase(dbFile, null).use { db ->
            db.execSQL("CREATE TABLE IF NOT EXISTS telemetry_state(k TEXT PRIMARY KEY, v TEXT)")
            db.rawQuery("SELECT v FROM telemetry_state WHERE k='state'", null).use { c ->
                if (c.moveToFirst()) TelemetryCore.Aggregator.fromJson(JSONObject(c.getString(0)))
                else TelemetryCore.Aggregator()
            }
        }
    } catch (_: Exception) {
        TelemetryCore.Aggregator()
    }

    @Synchronized
    fun save(agg: TelemetryCore.Aggregator) {
        try {
            SQLiteDatabase.openOrCreateDatabase(dbFile, null).use { db ->
                db.execSQL("CREATE TABLE IF NOT EXISTS telemetry_state(k TEXT PRIMARY KEY, v TEXT)")
                db.execSQL(
                    "INSERT OR REPLACE INTO telemetry_state(k,v) VALUES('state', ?)",
                    arrayOf<Any>(agg.toJson().toString()))
            }
        } catch (_: Exception) {
            // Best-effort persistence: in-memory state still serves this process.
        }
    }
}

/**
 * Ingest + summary surface shared by the MCP telemetry_report tool and the
 * dashboard telemetry routes. All entry points are synchronized so a
 * load-mutate-save cycle never interleaves between callers.
 */
object TelemetryService {

    @Synchronized
    fun reportJson(ctx: Context, args: JSONObject): String {
        if (args.toString().length > TelemetryCore.MAX_PAYLOAD_CHARS) {
            return JSONObject().put("accepted", false).put("reason", "payload-too-large").toString()
        }
        val parsed = TelemetryCore.parse(args)
        val report = parsed.report
            ?: return JSONObject().put("accepted", false).put("reason", parsed.error).toString()
        val store = TelemetryStore(ctx.applicationContext)
        val agg = store.load()
        val outcome = agg.ingest(report, System.currentTimeMillis())
        store.save(agg)
        return JSONObject()
            .put("accepted", outcome.accepted)
            .put("duplicate", outcome.duplicate)
            .put("reason", outcome.reason ?: JSONObject.NULL)
            .put("fingerprint", outcome.fingerprint ?: JSONObject.NULL)
            .put("criticalNow", outcome.criticalNow)
            .put("alertEmitted", outcome.alertEmitted)
            .toString()
    }

    @Synchronized
    fun summariesJson(ctx: Context, status: String?): JSONArray {
        val agg = TelemetryStore(ctx.applicationContext).load()
        val out = JSONArray()
        for (v in agg.summaries(System.currentTimeMillis(), status)) out.put(viewJson(v))
        return out
    }

    @Synchronized
    fun detailJson(ctx: Context, fp: String): JSONObject? {
        val agg = TelemetryStore(ctx.applicationContext).load()
        return agg.detail(fp, System.currentTimeMillis())?.let { viewJson(it) }
    }

    @Synchronized
    fun alertsJson(ctx: Context, sinceMs: Long): JSONArray {
        val agg = TelemetryStore(ctx.applicationContext).load()
        val out = JSONArray()
        for (a in agg.alertsSince(sinceMs)) {
            out.put(JSONObject().put("fingerprint", a.fingerprint).put("at", a.atMs).put("reason", a.reason))
        }
        return out
    }

    private fun viewJson(v: TelemetryCore.SummaryView): JSONObject = JSONObject()
        .put("fingerprint", v.fingerprint)
        .put("toolId", v.toolId)
        .put("taskType", v.taskType)
        .put("errorCode", v.errorCode ?: JSONObject.NULL)
        .put("errorSignature", v.errorSignature ?: JSONObject.NULL)
        .put("versionWindow", v.versionWindow)
        .put("firstSeen", v.firstSeen)
        .put("lastSeen", v.lastSeen)
        .put("totalCount", v.totalCount)
        .put("totalFailures", v.totalFailures)
        .put("windowCount", v.windowCount)
        .put("windowFailures", v.windowFailures)
        .put("windowRate", v.windowRate)
        .put("p95Ms", v.p95Ms ?: JSONObject.NULL)
        .put("queueMax", v.queueMax)
        .put("status", v.status)
        .put("trendPerMin", v.trendPerMin ?: JSONObject.NULL)
        .put("lastAlertAt", v.lastAlertAt ?: JSONObject.NULL)
}
