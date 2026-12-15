package dev.phoneserver

import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class HttpMetricsTest {
    @Before fun setUp() = HttpMetrics.reset()
    @After fun tearDown() = HttpMetrics.reset()

    @Test fun recordsByRouteClassStatusClassAndBucket() {
        HttpMetrics.record("/api/status", 200, 0.004)  // api, 2xx, bucket 0.005
        HttpMetrics.record("/api/status", 404, 0.07)   // api, 4xx, bucket 0.1
        HttpMetrics.record("/", 200, 12.0)             // dashboard-page, 2xx, no finite bucket
        val byRoute = HttpMetrics.snapshot().associateBy { it.route }
        assertEquals(setOf("api", "dashboard-page"), byRoute.keys)

        val api = byRoute.getValue("api")
        assertEquals(2L, api.count)
        assertEquals(mapOf("2xx" to 1L, "4xx" to 1L), api.countsByStatusClass)
        assertEquals(1L, api.bucketCounts[0]) // <= 0.005
        assertEquals(1L, api.bucketCounts[4]) // <= 0.1
        assertEquals(2L, api.bucketCounts.sum())
        assertEquals(0.074, api.sumSeconds, 0.001)

        val page = byRoute.getValue("dashboard-page")
        assertEquals(1L, page.count)
        assertEquals(0L, page.bucketCounts.sum()) // slower than 10s: only in +Inf at render time
        assertEquals(12.0, page.sumSeconds, 0.001)
    }

    @Test fun unknownPathsAndRoutesClampToOther() {
        HttpMetrics.record("/some/user/12345/secret-path", 200, 0.01)
        HttpMetrics.recordRoute("totally-bogus", 503, 0.02)
        val snapshot = HttpMetrics.snapshot()
        assertEquals(listOf("other"), snapshot.map { it.route })
        assertEquals(mapOf("2xx" to 1L, "5xx" to 1L), snapshot[0].countsByStatusClass)
        assertEquals(2L, snapshot[0].count)
    }

    @Test fun exactStatusesFoldIntoClasses() {
        HttpMetrics.record("/api/x", 403, 0.01)
        HttpMetrics.record("/api/x", 404, 0.01)
        HttpMetrics.record("/api/x", 429, 0.01)
        assertEquals(mapOf("4xx" to 3L), HttpMetrics.snapshot().single().countsByStatusClass)
    }

    @Test fun nonPositiveAndNanDurationsStillCount() {
        HttpMetrics.record("/api/x", 200, 0.0)
        HttpMetrics.record("/api/x", 200, -1.0)
        HttpMetrics.record("/api/x", 200, Double.NaN)
        val snap = HttpMetrics.snapshot().single()
        assertEquals(3L, snap.count)
        assertEquals(3L, snap.bucketCounts[0])
        assertEquals(0.0, snap.sumSeconds, 0.0)
    }

    @Test fun concurrentRecordsAreNotLost() {
        val threads = 8
        val perThread = 250
        val pool = Executors.newFixedThreadPool(threads)
        repeat(threads) {
            pool.execute {
                repeat(perThread) { HttpMetrics.record("/api/status", 200, 0.002) }
            }
        }
        pool.shutdown()
        assertTrue(pool.awaitTermination(30, TimeUnit.SECONDS))
        val snap = HttpMetrics.snapshot().single()
        assertEquals((threads * perThread).toLong(), snap.count)
        assertEquals((threads * perThread).toLong(), snap.countsByStatusClass.getValue("2xx"))
        assertEquals((threads * perThread).toLong(), snap.bucketCounts.sum())
    }
}
