package dev.phoneserver

import org.junit.Assert.*
import org.junit.Test

class MetricsCoreTest {
    private fun sample(name: String, value: Double, vararg labels: Pair<String, String>) =
        MetricsCore.Sample(name, mapOf(*labels), value)

    @Test fun helpAndTypePrecedeEachFamily() {
        val out = MetricsCore.format(listOf(
            MetricsCore.Family("phoneserver_job_running", "1 while a job runs.", samples = listOf(
                sample("phoneserver_job_running", 1.0),
            )),
        ))
        assertEquals(
            "# HELP phoneserver_job_running 1 while a job runs.\n" +
                "# TYPE phoneserver_job_running gauge\n" +
                "phoneserver_job_running 1\n",
            out,
        )
    }

    @Test fun typeDefaultsToGaugeAndCanBeOverridden() {
        val out = MetricsCore.format(listOf(
            MetricsCore.Family("phoneserver_requests", "Requests.", type = "counter", samples = listOf(
                sample("phoneserver_requests", 3.0),
            )),
        ))
        assertTrue(out.contains("# TYPE phoneserver_requests counter\n"))
    }

    @Test fun familiesAndSamplesAreSorted() {
        val out = MetricsCore.format(listOf(
            MetricsCore.Family("phoneserver_service_up", "Up.", samples = listOf(
                sample("phoneserver_service_up", 1.0, "service" to "sshd"),
                sample("phoneserver_service_up", 0.0, "service" to "caddy"),
            )),
            MetricsCore.Family("phoneserver_build_info", "Build.", samples = listOf(
                sample("phoneserver_build_info", 1.0, "version" to "1.0.0"),
            )),
        ))
        // build_info sorts before service_up; caddy before sshd inside the family.
        assertTrue(out.indexOf("phoneserver_build_info") < out.indexOf("phoneserver_service_up{"))
        assertTrue(out.indexOf("\"caddy\"") < out.indexOf("\"sshd\""))
    }

    @Test fun labelsAreSortedAndQuoted() {
        assertEquals(
            "metric{a=\"1\",b=\"2\"} 3",
            MetricsCore.formatSample(sample("metric", 3.0, "b" to "2", "a" to "1")),
        )
        // No labels: no braces at all.
        assertEquals("metric 3", MetricsCore.formatSample(sample("metric", 3.0)))
    }

    @Test fun labelValuesEscapeBackslashQuoteAndNewline() {
        assertEquals("a\\\\b\\\"c\\nd", MetricsCore.escapeLabelValue("a\\b\"c\nd"))
        assertEquals(
            "metric{service=\"a\\\"b\\\\c\\nd\"} 1",
            MetricsCore.formatSample(sample("metric", 1.0, "service" to "a\"b\\c\nd")),
        )
        // Ordinary text is left untouched.
        assertEquals("jellyfin", MetricsCore.escapeLabelValue("jellyfin"))
    }

    @Test fun helpEscapesBackslashAndNewlineOnly() {
        assertEquals("a\\\\b\\nc\"d", MetricsCore.escapeHelp("a\\b\nc\"d"))
    }

    @Test fun valuesUsePrometheusSpelling() {
        assertEquals("1", MetricsCore.formatValue(1.0))
        assertEquals("0", MetricsCore.formatValue(0.0))
        assertEquals("0", MetricsCore.formatValue(-0.0))
        assertEquals("42", MetricsCore.formatValue(42.0))
        assertEquals("0.5", MetricsCore.formatValue(0.5))
        assertEquals("123.45", MetricsCore.formatValue(123.45))
        assertEquals("NaN", MetricsCore.formatValue(Double.NaN))
        assertEquals("+Inf", MetricsCore.formatValue(Double.POSITIVE_INFINITY))
        assertEquals("-Inf", MetricsCore.formatValue(Double.NEGATIVE_INFINITY))
    }

    @Test fun emptyInputIsEmptyDocument() {
        assertEquals("", MetricsCore.format(emptyList()))
        // A family with no samples still declares HELP/TYPE and nothing else.
        assertEquals(
            "# HELP empty_metric Nothing yet.\n# TYPE empty_metric gauge\n",
            MetricsCore.format(listOf(MetricsCore.Family("empty_metric", "Nothing yet.", samples = emptyList()))),
        )
    }

    @Test fun serviceUpValueByState() {
        assertEquals(1.0, MetricsCore.serviceUpValue("running"), 0.0)
        assertEquals(1.0, MetricsCore.serviceUpValue("RUNNING"), 0.0)
        assertEquals(0.5, MetricsCore.serviceUpValue("starting"), 0.0)
        assertEquals(0.5, MetricsCore.serviceUpValue("STARTING"), 0.0)
        assertEquals(0.0, MetricsCore.serviceUpValue("backoff"), 0.0)
        assertEquals(0.0, MetricsCore.serviceUpValue("stopped"), 0.0)
        assertEquals(0.0, MetricsCore.serviceUpValue(""), 0.0)
    }
}
