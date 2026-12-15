package dev.phoneserver

import org.junit.Assert.*
import org.junit.Test

class MetricsHistogramTest {
    @Test fun routeClassMapsFamiliesAndNeverProducesRawPaths() {
        assertEquals("dashboard-page", MetricsCore.routeClass("/"))
        assertEquals("dashboard-page", MetricsCore.routeClass("/index.html"))
        assertEquals("api", MetricsCore.routeClass("/api/status"))
        assertEquals("api", MetricsCore.routeClass("/api/modules"))
        assertEquals("mcp", MetricsCore.routeClass("/mcp"))
        assertEquals("mcp", MetricsCore.routeClass("/mcp/sse"))
        assertEquals("mcp", MetricsCore.routeClass("/api/mcp/audit"))
        assertEquals("cluster", MetricsCore.routeClass("/cluster/hello"))
        assertEquals("cluster", MetricsCore.routeClass("/api/cluster"))
        assertEquals("cluster", MetricsCore.routeClass("/api/cluster/commands"))
        assertEquals("vendor", MetricsCore.routeClass("/vendor/chart.js"))
        assertEquals("guides", MetricsCore.routeClass("/guides/mcp.png"))
        assertEquals("static", MetricsCore.routeClass("/favicon.svg"))
        assertEquals("static", MetricsCore.routeClass("/dashboard-i18n.js"))
        assertEquals("static", MetricsCore.routeClass("/module-icons/x.svg"))
        assertEquals("other", MetricsCore.routeClass("/definitely/not/a/known/route"))
        assertEquals("other", MetricsCore.routeClass(""))
        // Route classes exclude the segments that would explode cardinality.
        assertEquals("other", MetricsCore.routeClass("/users/12345/profile"))
    }

    @Test fun clampRouteFoldsUnknownToOther() {
        assertEquals("api", MetricsCore.clampRoute("api"))
        assertEquals("dashboard-page", MetricsCore.clampRoute("dashboard-page"))
        assertEquals("other", MetricsCore.clampRoute("other"))
        assertEquals("other", MetricsCore.clampRoute("/api/status"))
        assertEquals("other", MetricsCore.clampRoute("bogus-route"))
        assertEquals("other", MetricsCore.clampRoute(""))
        assertEquals("other", MetricsCore.clampRoute("API"))
    }

    @Test fun statusClassBucketsToFourClasses() {
        assertEquals("2xx", MetricsCore.statusClass(200))
        assertEquals("2xx", MetricsCore.statusClass(204))
        assertEquals("2xx", MetricsCore.statusClass(101)) // upgrade is a success
        assertEquals("3xx", MetricsCore.statusClass(302))
        assertEquals("3xx", MetricsCore.statusClass(304))
        assertEquals("4xx", MetricsCore.statusClass(404))
        assertEquals("4xx", MetricsCore.statusClass(429))
        assertEquals("5xx", MetricsCore.statusClass(500))
        assertEquals("5xx", MetricsCore.statusClass(503))
        assertEquals("5xx", MetricsCore.statusClass(999))
    }

    private fun apiSnapshot() = MetricsCore.HttpRouteSnapshot(
        route = "api",
        countsByStatusClass = mapOf("2xx" to 2L, "4xx" to 1L),
        // bucketCounts over [0.005, 0.01, 0.025, 0.05, 0.1, 0.25, 0.5, 1, 2.5, 5, 10]:
        // one request at/below 0.005, one at/below 0.05, one slower than every finite bucket.
        bucketCounts = listOf(1L, 0L, 0L, 1L, 0L, 0L, 0L, 0L, 0L, 0L, 0L),
        sumSeconds = 11.5,
        count = 3L,
    )

    @Test fun histogramFamiliesRenderCumulativeBucketsSumAndCount() {
        val out = MetricsCore.format(MetricsCore.histogramFamilies(listOf(apiSnapshot())))
        assertTrue(out.contains("# TYPE phoneserver_http_request_duration_seconds histogram\n"))
        assertTrue(out.contains("# TYPE phoneserver_http_requests_total counter\n"))
        // Cumulative buckets: 1 up to 0.025, 2 from 0.05 through 10, 3 at +Inf.
        assertTrue(out.contains("phoneserver_http_request_duration_seconds_bucket{le=\"0.005\",route=\"api\"} 1\n"))
        assertTrue(out.contains("phoneserver_http_request_duration_seconds_bucket{le=\"0.01\",route=\"api\"} 1\n"))
        assertTrue(out.contains("phoneserver_http_request_duration_seconds_bucket{le=\"0.025\",route=\"api\"} 1\n"))
        assertTrue(out.contains("phoneserver_http_request_duration_seconds_bucket{le=\"0.05\",route=\"api\"} 2\n"))
        assertTrue(out.contains("phoneserver_http_request_duration_seconds_bucket{le=\"0.1\",route=\"api\"} 2\n"))
        assertTrue(out.contains("phoneserver_http_request_duration_seconds_bucket{le=\"1\",route=\"api\"} 2\n"))
        assertTrue(out.contains("phoneserver_http_request_duration_seconds_bucket{le=\"10\",route=\"api\"} 2\n"))
        assertTrue(out.contains("phoneserver_http_request_duration_seconds_bucket{le=\"+Inf\",route=\"api\"} 3\n"))
        assertTrue(out.contains("phoneserver_http_request_duration_seconds_sum{route=\"api\"} 11.5\n"))
        assertTrue(out.contains("phoneserver_http_request_duration_seconds_count{route=\"api\"} 3\n"))
        // Counter carries only observed status classes (no zero series).
        assertTrue(out.contains("phoneserver_http_requests_total{code=\"2xx\",route=\"api\"} 2\n"))
        assertTrue(out.contains("phoneserver_http_requests_total{code=\"4xx\",route=\"api\"} 1\n"))
        assertFalse(out.contains("code=\"3xx\""))
        assertFalse(out.contains("code=\"5xx\""))
    }

    @Test fun histogramFamiliesClampAndMergeUnknownRoutes() {
        val stray = MetricsCore.HttpRouteSnapshot(
            route = "/api/status?user=12345", // raw path as route: must clamp to "other"
            countsByStatusClass = mapOf("2xx" to 1L),
            bucketCounts = List(MetricsCore.HTTP_DURATION_BUCKETS.size) { 0L },
            sumSeconds = 0.01, count = 1L)
        val bogus = stray.copy(route = "not-a-route", countsByStatusClass = mapOf("5xx" to 1L))
        val families = MetricsCore.histogramFamilies(listOf(apiSnapshot(), stray, bogus))
        val routes = families.flatMap { it.samples }.flatMap { it.labels.values }
        assertTrue("other" in routes)
        assertFalse(routes.contains("not-a-route"))
        assertFalse(routes.contains("/api/status?user=12345"))
        // The two unknown-route snapshots merged into one "other" series set (count 2).
        val otherCount = families.flatMap { it.samples }
            .single { it.name == "phoneserver_http_request_duration_seconds_count" && it.labels["route"] == "other" }
        assertEquals(2.0, otherCount.value, 0.0)
    }

    @Test fun histogramFamiliesEmptyOrZeroIsNoFamilies() {
        assertTrue(MetricsCore.histogramFamilies(emptyList()).isEmpty())
        assertTrue(MetricsCore.histogramFamilies(listOf(
            MetricsCore.HttpRouteSnapshot(route = "api"))).isEmpty())
    }

    @Test fun cardinalityBudgetCapsTotalRedSeries() {
        // Worst case: every route class, every status class, every bucket observed.
        val snapshots = MetricsCore.ROUTE_CLASSES.map { route ->
            MetricsCore.HttpRouteSnapshot(
                route = route,
                countsByStatusClass = MetricsCore.STATUS_CLASSES.associateWith { 1L },
                bucketCounts = List(MetricsCore.HTTP_DURATION_BUCKETS.size) { 1L },
                sumSeconds = 1.0, count = 4L)
        }
        val families = MetricsCore.histogramFamilies(snapshots)
        val series = families.flatMap { it.samples.size }
        // Counter: 8 routes x 4 codes = 32. Histogram: 8 x (11 buckets + +Inf + _sum + _count) = 112.
        assertEquals(32 + 112, series.sum())
        assertEquals(8, MetricsCore.ROUTE_CLASSES.size)
        assertEquals(11, MetricsCore.HTTP_DURATION_BUCKETS.size)
        for (sample in families.flatMap { it.samples }) {
            assertTrue(sample.labels["route"] in MetricsCore.ROUTE_CLASSES)
            if (sample.name == "phoneserver_http_requests_total") {
                assertTrue(sample.labels["code"] in MetricsCore.STATUS_CLASSES)
            }
        }
    }
}
