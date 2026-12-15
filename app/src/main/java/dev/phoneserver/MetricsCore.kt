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
}
