package dev.phoneserver

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class TelemetryCoreTest {
    private fun reportJson(seq: Long, outcome: String = "fail", startedAt: Long = 1_000_000_000_000L,
                           durationMs: Long = 2500, toolId: String = "toolx") = JSONObject()
        .put("v", 1).put("toolId", toolId).put("taskType", "build")
        .put("startedAt", startedAt).put("durationMs", durationMs)
        .put("outcome", outcome).put("errorCode", "E_CONN")
        .put("errorSignature", "conn-reset").put("queueDepth", 3)
        .put("version", "1.4.2").put("seq", seq)

    private fun parsed(seq: Long, outcome: String = "fail", startedAt: Long = 1_000_000_000_000L,
                       durationMs: Long = 2500, toolId: String = "toolx"): TelemetryCore.Report {
        val r = TelemetryCore.parse(reportJson(seq, outcome, startedAt, durationMs, toolId))
        assertNull(r.error)
        return r.report!!
    }

    @Test fun parseAcceptsValidAndFingerprintsStably() {
        val a = parsed(1)
        val b = parsed(2)
        assertEquals(TelemetryCore.fingerprint(a), TelemetryCore.fingerprint(b))
        val otherVersion = TelemetryCore.parse(reportJson(3).put("version", "1.5.0")).report!!
        assertNotEquals(TelemetryCore.fingerprint(a), TelemetryCore.fingerprint(otherVersion))
    }

    @Test fun parseRejectsUnknownFieldsAndSecretShapes() {
        val unknown = reportJson(1).put("payload", "raw log line")
        assertEquals("unknown-field:payload", TelemetryCore.parse(unknown).error)
        val secret = reportJson(1).put("errorSignature", "password=abc")
        assertEquals("secret-shaped:errorSignature", TelemetryCore.parse(secret).error)
        val missing = JSONObject(reportJson(1).toString()).apply { remove("seq") }
        assertEquals("missing:seq", TelemetryCore.parse(missing).error)
    }

    @Test fun floodOfDuplicatesCollapsesToOneAccepted() {
        val agg = TelemetryCore.Aggregator()
        val now = 1_000_000_000_000L
        var accepted = 0
        var duplicates = 0
        repeat(1000) {
            val o = agg.ingest(parsed(7), now)
            if (o.accepted) accepted++ else if (o.duplicate) duplicates++
        }
        assertEquals(1, accepted)
        assertEquals(999, duplicates)
        assertEquals(1, agg.summaries(now).size)
        assertEquals(1L, agg.summaries(now)[0].totalCount)
    }

    @Test fun floodOfUniqueSeqsAggregatesToOneSummary() {
        val agg = TelemetryCore.Aggregator()
        val now = 1_000_000_000_000L
        repeat(1000) { agg.ingest(parsed(it.toLong()), now) }
        val views = agg.summaries(now)
        assertEquals(1, views.size)
        assertEquals(1000L, views[0].totalCount)
        assertEquals(1000L, views[0].totalFailures)
    }

    @Test fun disabledToolIsRejectedAndNotStored() {
        val agg = TelemetryCore.Aggregator()
        agg.state.disabledTools.add("toolx")
        val o = agg.ingest(parsed(1), 1_000_000_000_000L)
        assertFalse(o.accepted)
        assertEquals("tool-disabled", o.reason)
        assertTrue(agg.summaries(1_000_000_000_000L).isEmpty())
    }

    @Test fun taskTypeIsAFixedEnumeration() {
        assertEquals("taskType:compile",
            TelemetryCore.parse(reportJson(1).put("taskType", "compile")).error)
        for (t in listOf("build", "test", "deploy", "runtime", "sync", "other")) {
            assertNull("taskType $t should parse",
                TelemetryCore.parse(reportJson(1).put("taskType", t)).error)
        }
        assertEquals("outcome:cancelled",
            TelemetryCore.parse(reportJson(1).put("outcome", "cancelled")).error)
    }

    @Test fun futureSkewBeyondToleranceRefusedAtIngest() {
        val agg = TelemetryCore.Aggregator()
        val now = 1_700_000_000_000L
        val future = parsed(1, startedAt = now + 301_000)
        val o = agg.ingest(future, now)
        assertFalse(o.accepted)
        assertEquals("skew:startedAt-future", o.reason)
        val within = parsed(2, startedAt = now + 299_000)
        assertTrue(agg.ingest(within, now).accepted)
    }

    @Test fun thresholdCrossingAlertsOnceThenSuppressesFor30Minutes() {
        val agg = TelemetryCore.Aggregator()
        val t0 = 1_000_000_000_000L
        var alerts = 0
        for (i in 0 until 25) {
            val o = agg.ingest(parsed(i.toLong()), t0)
            if (o.alertEmitted) alerts++
        }
        assertEquals(1, alerts)
        assertEquals(1, agg.alertsSince(t0).size)
        val later = agg.ingest(parsed(25), t0 + 60_000L)
        assertTrue(later.criticalNow)
        assertFalse(later.alertEmitted)
        assertEquals(1, agg.alertsSince(t0).size)
    }

    @Test fun pruneDropsOldSummaries() {
        val agg = TelemetryCore.Aggregator()
        val t0 = 1_000_000_000_000L
        agg.ingest(parsed(1, startedAt = t0), t0)
        assertEquals(1, agg.summaries(t0).size)
        assertTrue(agg.summaries(t0 + 31L * 24 * 3600 * 1000).isEmpty())
    }

    @Test fun snapshotRoundTripPreservesAggregation() {
        val agg = TelemetryCore.Aggregator()
        val t0 = 1_000_000_000_000L
        repeat(5) { agg.ingest(parsed(it.toLong()), t0) }
        val restored = TelemetryCore.Aggregator.fromJson(agg.toJson())
        val views = restored.summaries(t0)
        assertEquals(1, views.size)
        assertEquals(5L, views[0].totalCount)
        assertEquals(5L, views[0].totalFailures)
    }
}
