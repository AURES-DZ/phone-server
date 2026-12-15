package dev.phoneserver

/**
 * Prometheus text exposition format (version 0.0.4) for the dashboard's
 * `GET /api/metrics` scrape endpoint: pure formatting, unit-tested, with no
 * Android or file access. [Dashboard] gathers the samples; this object only
 * renders them.
 *
 * Rendering rules (the subset of the exposition format this endpoint emits):
 * - families are emitted sorted by metric name, each preceded by its
 *   `# HELP` and `# TYPE` lines;
 * - samples inside a family are sorted by their rendered label set, and
 *   labels inside a sample are sorted by label name;
 * - label values escape `\`, `"` and newlines; HELP text escapes `\` and
 *   newlines;
 * - values use the Prometheus float spelling: integral values print without
 *   a decimal point (`1`), fractional values use the shortest round-trip
 *   form (`0.5`), and non-finite values print as `NaN`/`+Inf`/`-Inf`.
 */
object MetricsCore {
    /** Content-Type of the exposition document. */
    const val CONTENT_TYPE = "text/plain; version=0.0.4; charset=utf-8"

    /** One measurement of [name] with an optional label set. */
    data class Sample(val name: String, val labels: Map<String, String> = emptyMap(), val value: Double)

    /** All samples sharing a metric [name], with its HELP text and TYPE. */
    data class Family(val name: String, val help: String, val type: String = "gauge", val samples: List<Sample>)

    /** Escapes a label value: backslash, double quote and newline per the spec. */
    fun escapeLabelValue(value: String): String = buildString(value.length) {
        for (c in value) when (c) {
            '\\' -> append("\\\\")
            '"' -> append("\\\"")
            '\n' -> append("\\n")
            else -> append(c)
        }
    }

    /** Escapes HELP text: backslash and newline per the spec. */
    fun escapeHelp(help: String): String = buildString(help.length) {
        for (c in help) when (c) {
            '\\' -> append("\\\\")
            '\n' -> append("\\n")
            else -> append(c)
        }
    }

    /** The Prometheus spelling of a sample value. */
    fun formatValue(value: Double): String = when {
        value.isNaN() -> "NaN"
        value == Double.POSITIVE_INFINITY -> "+Inf"
        value == Double.NEGATIVE_INFINITY -> "-Inf"
        value == value.toLong().toDouble() -> value.toLong().toString()
        else -> value.toString()
    }

    /** One sample line, without a trailing newline. */
    fun formatSample(sample: Sample): String = buildString {
        append(sample.name)
        if (sample.labels.isNotEmpty()) {
            sample.labels.entries.sortedBy { it.key }.joinTo(this, separator = ",", prefix = "{", postfix = "}") {
                "${it.key}=\"${escapeLabelValue(it.value)}\""
            }
        }
        append(' ')
        append(formatValue(sample.value))
    }

    /** The whole exposition document: families and samples sorted, every line newline-terminated. */
    fun format(families: List<Family>): String = buildString {
        for (family in families.sortedBy { it.name }) {
            append("# HELP ").append(family.name).append(' ').append(escapeHelp(family.help)).append('\n')
            append("# TYPE ").append(family.name).append(' ').append(family.type).append('\n')
            for (sample in family.samples.sortedBy { formatSample(it) }) {
                append(formatSample(sample)).append('\n')
            }
        }
    }

    /** The supervisor-state value for `phoneserver_service_up`: running 1, starting 0.5, else 0. */
    fun serviceUpValue(state: String): Double = when (state.lowercase()) {
        "running" -> 1.0
        "starting" -> 0.5
        else -> 0.0
    }

    // --- RED metrics for the HTTP layer, with a hard cardinality budget -------------------------
    //
    // Label budget (never raw paths, queries, ids or exact statuses):
    // - `route` is one of [ROUTE_CLASSES] (8 values, see [routeClass]/[clampRoute]);
    // - `code` is one of [STATUS_CLASSES] (4 values, see [statusClass]);
    // - the duration histogram has [HTTP_DURATION_BUCKETS].size finite buckets plus +Inf.
    // Worst case over every route: counter 8 x 4 = 32 series, histogram 8 x (11 + 1 + _sum +
    // _count) = 112 series, 144 RED series total, independent of traffic volume or URLs seen.
    // Only observed (non-zero) series are emitted, so a quiet phone emits far fewer.

    /** The fixed route-class allowlist for RED labels. Anything else is [ROUTE_OTHER]. */
    val ROUTE_CLASSES = listOf("api", "dashboard-page", "mcp", "cluster", "static", "vendor", "guides", "other")

    /** Route class for paths that match no known family. */
    const val ROUTE_OTHER = "other"

    /** The only status-class label values emitted for `phoneserver_http_requests_total{code,route}`. */
    val STATUS_CLASSES = listOf("2xx", "3xx", "4xx", "5xx")

    /** Finite buckets (seconds) of `phoneserver_http_request_duration_seconds{route}`; +Inf is implicit. */
    val HTTP_DURATION_BUCKETS = listOf(0.005, 0.01, 0.025, 0.05, 0.1, 0.25, 0.5, 1.0, 2.5, 5.0, 10.0)

    /**
     * Maps a request [path] to its fixed route class. The path itself is never used as a label:
     * `/` and `/index.html` are the dashboard page, `/mcp…` and `/api/mcp…` are MCP, `/cluster…`
     * and `/api/cluster…` are cluster, other `/api/…` is the API, and the remaining known asset
     * families are static/vendor/guides. Everything else (unknown, malformed, empty) is "other".
     */
    fun routeClass(path: String): String = when {
        path == "/" || path == "/index.html" -> "dashboard-page"
        path == "/mcp" || path.startsWith("/mcp/") || path == "/api/mcp" || path.startsWith("/api/mcp/") -> "mcp"
        path.startsWith("/cluster/") || path == "/api/cluster" || path.startsWith("/api/cluster/") -> "cluster"
        path == "/api" || path.startsWith("/api/") -> "api"
        path.startsWith("/vendor/") -> "vendor"
        path.startsWith("/guides/") -> "guides"
        path == "/favicon.svg" || path == "/dashboard-i18n.js" || path == "/share" ||
            path.startsWith("/share/") || path.startsWith("/module-icons/") -> "static"
        else -> ROUTE_OTHER
    }

    /** [route] if it is in the allowlist, else [ROUTE_OTHER]: the cardinality clamp for callers. */
    fun clampRoute(route: String): String = if (route in ROUTE_CLASSES) route else ROUTE_OTHER

    /**
     * Buckets an HTTP [status] into its class label. 1xx folds into "2xx" (101 Switching
     * Protocols is a success, e.g. a terminal upgrade) and out-of-range >= 600 into "5xx", so
     * the label set stays exactly [STATUS_CLASSES].
     */
    fun statusClass(status: Int): String = when (status) {
        in 300..399 -> "3xx"
        in 400..499 -> "4xx"
        in 500..599 -> "5xx"
        else -> if (status >= 600) "5xx" else "2xx"
    }

    /**
     * One route class's RED totals: per-status-class request counts, per-bucket (non-cumulative)
     * duration counts over [HTTP_DURATION_BUCKETS], the duration sum in seconds, and the total
     * request count. Produced by the HTTP layer's bounded in-memory registry (`HttpMetrics`).
     */
    data class HttpRouteSnapshot(
        val route: String,
        val countsByStatusClass: Map<String, Long> = emptyMap(),
        val bucketCounts: List<Long> = emptyList(),
        val sumSeconds: Double = 0.0,
        val count: Long = 0L,
    )

    /**
     * Renders the RED families (`phoneserver_http_requests_total` counter and
     * `phoneserver_http_request_duration_seconds` histogram) from [snapshots]. Routes are
     * clamped through [clampRoute] and merged, so an unknown route can only ever land in
     * "other"; routes with no observations and status classes with no requests emit no series.
     * Empty input (or no observations) renders no families at all.
     */
    fun histogramFamilies(snapshots: List<HttpRouteSnapshot>): List<Family> {
        if (snapshots.isEmpty()) return emptyList()
        val merged = LinkedHashMap<String, HttpRouteSnapshot>()
        for (s in snapshots) {
            val route = clampRoute(s.route)
            val prev = merged[route]
            if (prev == null) {
                merged[route] = s.copy(route = route)
                continue
            }
            val counts = (prev.countsByStatusClass.keys + s.countsByStatusClass.keys).associateWith { code ->
                (prev.countsByStatusClass[code] ?: 0L) + (s.countsByStatusClass[code] ?: 0L)
            }
            val buckets = (0 until HTTP_DURATION_BUCKETS.size).map { i ->
                prev.bucketCounts.getOrElse(i) { 0L } + s.bucketCounts.getOrElse(i) { 0L }
            }
            merged[route] = HttpRouteSnapshot(route, counts, buckets,
                prev.sumSeconds + s.sumSeconds, prev.count + s.count)
        }
        val observed = merged.values.filter { it.count > 0 }
        if (observed.isEmpty()) return emptyList()
        val counterSamples = observed.flatMap { snap ->
            STATUS_CLASSES.mapNotNull { code ->
                val v = snap.countsByStatusClass[code] ?: 0L
                if (v > 0) Sample("phoneserver_http_requests_total",
                    mapOf("code" to code, "route" to snap.route), v.toDouble()) else null
            }
        }
        val durationSamples = observed.flatMap { snap ->
            val out = ArrayList<Sample>(HTTP_DURATION_BUCKETS.size + 3)
            var cumulative = 0L
            for ((i, bucket) in HTTP_DURATION_BUCKETS.withIndex()) {
                cumulative += snap.bucketCounts.getOrElse(i) { 0L }
                out += Sample("phoneserver_http_request_duration_seconds_bucket",
                    mapOf("le" to formatValue(bucket), "route" to snap.route), cumulative.toDouble())
            }
            out += Sample("phoneserver_http_request_duration_seconds_bucket",
                mapOf("le" to "+Inf", "route" to snap.route), snap.count.toDouble())
            out += Sample("phoneserver_http_request_duration_seconds_sum",
                mapOf("route" to snap.route), snap.sumSeconds)
            out += Sample("phoneserver_http_request_duration_seconds_count",
                mapOf("route" to snap.route), snap.count.toDouble())
            out
        }
        return listOf(
            Family("phoneserver_http_request_duration_seconds",
                "HTTP request duration in seconds by route class.", type = "histogram", samples = durationSamples),
            Family("phoneserver_http_requests_total",
                "HTTP requests served by route class and status class.", type = "counter", samples = counterSamples),
        ).filter { it.samples.isNotEmpty() }
    }
}
