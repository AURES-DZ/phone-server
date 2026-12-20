package dev.phoneserver

/**
 * Pure text repair for AdGuard Home's `AdGuardHome.yaml` (no Android imports, no YAML library).
 *
 * Placement confirmed against the official AdGuard Home source:
 *  - `internal/configmigrate/v26.go` (schema 26+, v0.107.37) moved `protection_enabled` and
 *    `filtering_enabled` **out of `dns:`** into a new top-level `filtering:` block.
 *  - `internal/home/config.go` keeps `filters:` at the YAML **root**
 *    (`Filters []filtering.FilterYAML yaml:"filters"`) and reads the filtering flags from
 *    `Filtering *filtering.Config yaml:"filtering"`.
 *  - `internal/filtering/filtering.go` tags `Config.Filters` with `yaml:"-"`, so `filters:`
 *    is never nested under `filtering:`.
 *
 * The repair is line-based and minimal: only the required lines are added, moved or corrected,
 * all other user settings and comments are preserved verbatim, `schema_version` is never touched
 * (AdGuard Home migrates it itself), and a second pass is a no-op (idempotent).
 */
object AdGuardFilteringCore {

    /** Result of [validateAndRepair]: whether anything changed, what changed, and the new text. */
    data class RepairResult(
        val changed: Boolean,
        val changedKeys: List<String>,
        val text: String,
    )

    /**
     * The subset of AdGuard Home's `GET /control/filtering/status` response the app checks.
     * `enabled` is the runtime filtering switch; `rulesTotal` sums `rules_count` of enabled
     * filters (whitelist filters never add blocking rules).
     */
    data class ApiStatus(
        val enabled: Boolean,
        val interval: Int?,
        val enabledFilters: Int,
        val rulesTotal: Long,
    ) {
        val healthy: Boolean
            get() = enabled && enabledFilters > 0 && rulesTotal > 0
    }

    /** Parsed health snapshot used by the dashboard monitoring endpoint. */
    data class Status(
        val filteringBlock: Boolean,
        val protectionEnabled: Boolean,
        val filteringEnabled: Boolean,
        val enabledFilters: Int,
        val dotPort: Int?,
        val doqPort: Int?,
        val tlsEnabled: Boolean,
    ) {
        val healthy: Boolean
            get() = filteringBlock && protectionEnabled && filteringEnabled && enabledFilters > 0
    }

    /** Ports required by the app's encrypted DNS wiring (see AdGuardTls.kt / Doh.kt). */
    const val DOT_PORT = 8854
    const val DOQ_PORT = 0

    private const val FILTERING_KEY = "filtering"
    private const val FILTERS_KEY = "filters"
    private const val PROTECTION_KEY = "protection_enabled"
    private const val FILTERING_ENABLED_KEY = "filtering_enabled"
    private const val TLS_KEY = "tls"
    private const val DOT_KEY = "port_dns_over_tls"
    private const val DOQ_KEY = "port_dns_over_quic"
    private const val DNS_KEY = "dns"
    private const val SCHEMA_KEY = "schema_version"

    private data class Filter(val url: String, val name: String)

    private val DEFAULT_FILTERS = listOf(
        Filter(
            "https://adguardteam.github.io/HostlistsRegistry/assets/filter_1.txt",
            "AdGuard DNS filter",
        ),
        Filter(
            "https://adguardteam.github.io/HostlistsRegistry/assets/filter_2.txt",
            "AdAway Default Blocklist",
        ),
    )

    /**
     * Validates and repairs an `AdGuardHome.yaml` string.
     *
     * Ensures:
     *  1. a root-level `filtering:` block exists;
     *  2. `protection_enabled: true` and `filtering_enabled: true` sit inside `filtering:`;
     *  3. the root-level `filters:` list holds at least one `enabled: true` entry;
     *  4. if a `tls:` block exists, `port_dns_over_tls: 8854` and `port_dns_over_quic: 0`.
     *
     * `schema_version`, `http:`, users and every other key are left untouched.
     */
    fun validateAndRepair(yaml: String): RepairResult {
        val lines = yaml.split("\n").toMutableList()
        val changedKeys = LinkedHashSet<String>()
        val schema = schemaVersion(lines)

        // 0. Remove copies misplaced at the YAML root (legacy from the old root-level writer).
        //    Keys under `dns:` are only removed on schema >= 26, where AdGuard no longer reads
        //    them there; older configs keep them so AdGuard's own migration can move them.
        removeRootKey(lines, PROTECTION_KEY)?.let { changedKeys.add("$PROTECTION_KEY(moved)") }
        removeRootKey(lines, FILTERING_ENABLED_KEY)?.let { changedKeys.add("$FILTERING_ENABLED_KEY(moved)") }
        if (schema >= 26) {
            removeKeyInSection(lines, DNS_KEY, PROTECTION_KEY)?.let { changedKeys.add("$DNS_KEY.$PROTECTION_KEY(removed)") }
            removeKeyInSection(lines, DNS_KEY, FILTERING_ENABLED_KEY)?.let { changedKeys.add("$DNS_KEY.$FILTERING_ENABLED_KEY(removed)") }
        }

        // 1. Top-level filtering: block.
        var filtering = section(lines, FILTERING_KEY)
        if (filtering == null) {
            val at = insertPoint(lines)
            val ind = "  "
            lines.addAll(
                at,
                listOf(
                    "$FILTERING_KEY:",
                    "$ind$PROTECTION_KEY: true",
                    "$ind$FILTERING_ENABLED_KEY: true",
                ),
            )
            changedKeys.add(FILTERING_KEY)
            filtering = section(lines, FILTERING_KEY)!!
        } else if (normalizeHeader(lines, filtering, FILTERING_KEY)) {
            changedKeys.add(FILTERING_KEY)
            filtering = section(lines, FILTERING_KEY)!!
        }

        // 2. The two boolean flags belong inside filtering:.
        val filteringChild = childIndent(lines, filtering!!)
        for (key in listOf(PROTECTION_KEY, FILTERING_ENABLED_KEY)) {
            if (ensureValue(lines, filtering!!, filteringChild, key, "true") { it == "true" || it == "false" }) {
                changedKeys.add("$FILTERING_KEY.$key")
                filtering = section(lines, FILTERING_KEY)!!
            }
        }

        // 3. Root-level filters: must have at least one enabled entry.
        val filters = section(lines, FILTERS_KEY)
        if (filters == null) {
            val at = insertPoint(lines)
            val block = mutableListOf("$FILTERS_KEY:")
            block += filterLines("  ", startId = nextFilterId(lines, null))
            lines.addAll(at, block)
            changedKeys.add(FILTERS_KEY)
        } else if (!hasEnabledFilter(lines, filters)) {
            val indent = listIndent(lines, filters)
            val entries = filterLines(indent, startId = nextFilterId(lines, filters))
            val trimmed = lines[filters.first].trim()
            if (trimmed != "$FILTERS_KEY:") lines[filters.first] = "$FILTERS_KEY:"
            lines.addAll(filters.first + 1, entries)
            changedKeys.add(FILTERS_KEY)
        }

        // 4. tls: ports only when a tls: block exists; never create one.
        var tls = section(lines, TLS_KEY)
        if (tls != null) {
            if (normalizeHeader(lines, tls, TLS_KEY)) {
                changedKeys.add(TLS_KEY)
                tls = section(lines, TLS_KEY)!!
            }
            val tlsChild = childIndent(lines, tls)
            if (ensureValue(lines, tls, tlsChild, DOT_KEY, DOT_PORT.toString()) { it.toIntOrNull() != null }) {
                changedKeys.add("$TLS_KEY.$DOT_KEY")
                tls = section(lines, TLS_KEY)!!
            }
            if (ensureValue(lines, tls, tlsChild, DOQ_KEY, DOQ_PORT.toString()) { it.toIntOrNull() != null }) {
                changedKeys.add("$TLS_KEY.$DOQ_KEY")
            }
        }

        return RepairResult(
            changed = changedKeys.isNotEmpty(),
            changedKeys = changedKeys.toList(),
            text = lines.joinToString("\n"),
        )
    }

    /** Reads the current filtering state without modifying anything. */
    fun status(yaml: String): Status {
        val lines = yaml.split("\n")
        val filtering = section(lines, FILTERING_KEY)
        val filters = section(lines, FILTERS_KEY)
        val tls = section(lines, TLS_KEY)
        val filteringChild = if (filtering != null) childIndent(lines, filtering) else "  "
        val tlsChild = if (tls != null) childIndent(lines, tls) else "  "
        return Status(
            filteringBlock = filtering != null,
            protectionEnabled = filtering != null && boolIn(lines, filtering, filteringChild, PROTECTION_KEY),
            filteringEnabled = filtering != null && boolIn(lines, filtering, filteringChild, FILTERING_ENABLED_KEY),
            enabledFilters = if (filters != null) countEnabledFilters(lines, filters) else 0,
            dotPort = if (tls != null) intIn(lines, tls, tlsChild, DOT_KEY) else null,
            doqPort = if (tls != null) intIn(lines, tls, tlsChild, DOQ_KEY) else null,
            tlsEnabled = tls != null && boolIn(lines, tls, tlsChild, "enabled"),
        )
    }

    /**
     * Parses the JSON returned by AdGuard Home's `GET /control/filtering/status`.
     *
     * The shape is documented in AdGuardHome's openapi (FilterStatus: enabled, interval,
     * filters[], whitelist_filters[], user_rules[]; each filter has enabled/id/name/rules_count).
     * Returns null when the text is not a JSON object or has no boolean `enabled` field, so a
     * captive portal or truncated response can never be mistaken for healthy filtering.
     */
    fun parseFilteringStatus(json: String): ApiStatus? {
        val text = json.trim()
        if (!text.startsWith("{") || !text.endsWith("}")) return null
        val enabledValue = topLevelValue(text, "enabled")?.trim()
        val enabled = when (enabledValue) {
            "true" -> true
            "false" -> false
            else -> return null
        }
        val interval = topLevelValue(text, "interval")?.trim()?.toIntOrNull()
        val filters = topLevelValue(text, "filters").orEmpty()
        var enabledFilters = 0
        var rules = 0L
        if (filters.startsWith("[")) {
            for (obj in topLevelObjects(filters)) {
                if (topLevelValue(obj, "enabled")?.trim() == "true") {
                    enabledFilters++
                    rules += topLevelValue(obj, "rules_count")?.trim()?.toLongOrNull() ?: 0L
                }
            }
        }
        return ApiStatus(enabled, interval, enabledFilters, rules)
    }

    /**
     * Returns the raw JSON value for a top-level object key (string, boolean, number, or a
     * balanced object/array), skipping nested values. Only used on AdGuard's status payloads.
     */
    private fun topLevelValue(json: String, key: String): String? {
        var i = 0
        val n = json.length
        if (n < 2 || json[0] != '{') return null
        i = 1
        while (i < n) {
            while (i < n && (json[i].isWhitespace() || json[i] == ',')) i++
            if (i >= n || json[i] == '}') return null
            if (json[i] != '"') return null
            val keyStart = i
            i = skipString(json, i)
            if (i > n) return null
            val name = json.substring(keyStart + 1, i - 1)
            while (i < n && json[i].isWhitespace()) i++
            if (i >= n || json[i] != ':') return null
            i++
            while (i < n && json[i].isWhitespace()) i++
            val valueStart = i
            i = skipValue(json, i)
            if (i > n) return null
            if (name == key) return json.substring(valueStart, i)
        }
        return null
    }

    /** Every object `{...}` directly inside the given JSON array text. */
    private fun topLevelObjects(array: String): List<String> {
        val out = mutableListOf<String>()
        var i = 1 // skip '['
        val n = array.length
        while (i < n) {
            while (i < n && (array[i].isWhitespace() || array[i] == ',')) i++
            if (i >= n || array[i] == ']') break
            if (array[i] != '{') { i = skipValue(array, i); continue }
            val end = skipValue(array, i)
            if (end > n) break
            out += array.substring(i, end)
            i = end
        }
        return out
    }

    /** Index just after the closing quote of the JSON string starting at [start]. */
    private fun skipString(text: String, start: Int): Int {
        var i = start + 1
        val n = text.length
        while (i < n) {
            val c = text[i]
            if (c == '\\') { i += 2; continue }
            if (c == '"') return i + 1
            i++
        }
        return n + 1
    }

    /** Index just after the JSON value starting at [start]. */
    private fun skipValue(text: String, start: Int): Int {
        val n = text.length
        if (start >= n) return n + 1
        return when (text[start]) {
            '"' -> skipString(text, start)
            '{', '[' -> {
                var depth = 0
                var i = start
                while (i < n) {
                    val c = text[i]
                    if (c == '"') {
                        i = skipString(text, i)
                    } else {
                        if (c == '{' || c == '[') depth++
                        else if (c == '}' || c == ']') {
                            depth--
                            if (depth == 0) return i + 1
                        }
                        i++
                    }
                }
                n + 1
            }
            else -> {
                var i = start
                while (i < n && text[i] != ',' && text[i] != '}' && text[i] != ']' && !text[i].isWhitespace()) i++
                i
            }
        }
    }

    // --- line helpers -----------------------------------------------------------------

    /** A top-level key line (may carry an inline value such as `filters: []` or a comment). */
    private fun section(lines: List<String>, key: String): IntRange? {
        val start = lines.indexOfFirst { isRootKeyLine(it, key) }
        if (start < 0) return null
        var end = start + 1
        while (end < lines.size && !isRootLine(lines[end])) end++
        return start until end
    }

    private fun isRootKeyLine(line: String, key: String): Boolean {
        val t = line.trimEnd()
        return t == "$key:" || t.startsWith("$key: ") || t.startsWith("$key:\t")
    }

    private fun isRootLine(line: String): Boolean =
        line.isNotEmpty() && line[0] != ' ' && line[0] != '\t' && !line.startsWith("#")

    private fun schemaVersion(lines: List<String>): Int {
        val line = lines.firstOrNull { isRootKeyLine(it, SCHEMA_KEY) } ?: return 0
        return valueOf(line).toIntOrNull() ?: 0
    }

    /** Removes every key line at the YAML root (column 0). Returns true when any line was removed. */
    private fun removeRootKey(lines: MutableList<String>, key: String): Boolean? {
        var removed = false
        while (true) {
            val idx = lines.indexOfFirst { isRootKeyLine(it, key) }
            if (idx < 0) break
            lines.removeAt(idx)
            removed = true
        }
        return if (removed) true else null
    }

    /**
     * Turns `key: {}` (or any inline scalar/mapping on the header line) into a block header
     * `key:` so child lines can be appended validly. Trailing comments are kept.
     */
    private fun normalizeHeader(lines: MutableList<String>, range: IntRange, key: String): Boolean {
        val line = lines[range.first]
        val raw = line.substringAfter(':', "")
        val comment = raw.indexOf('#').let { if (it >= 0) raw.substring(it).trim() else null }
        val value = raw.substringBefore('#').trim()
        if (value.isEmpty()) return false
        lines[range.first] = if (comment != null) "$key: $comment" else "$key:"
        return true
    }

    /** Removes `key:` directly under the top-level [sectionKey] block. */
    private fun removeKeyInSection(lines: MutableList<String>, sectionKey: String, key: String): Boolean? {
        val range = section(lines, sectionKey) ?: return null
        val indent = childIndent(lines, range)
        val idx = (range.first + 1..range.last).firstOrNull { isKey(lines[it], indent, key) }
        if (idx == null) return null
        lines.removeAt(idx)
        return true
    }

    private fun childIndent(lines: List<String>, range: IntRange): String {
        for (i in range.first + 1..range.last) {
            val l = lines[i]
            if (l.isBlank() || l.trimStart().startsWith("#")) continue
            val ind = l.takeWhile { it == ' ' || it == '\t' }
            if (ind.isNotEmpty()) return ind
        }
        return "  "
    }

    private fun listIndent(lines: List<String>, range: IntRange): String {
        for (i in range.first + 1..range.last) {
            val l = lines[i]
            if (l.trimStart().startsWith("-")) return l.takeWhile { it == ' ' || it == '\t' }
        }
        return "  "
    }

    /** Insertion index for a new root-level block: before dhcp:/schema_version:, else at the end. */
    private fun insertPoint(lines: List<String>): Int {
        for (key in listOf("dhcp", SCHEMA_KEY)) {
            val idx = lines.indexOfFirst { isRootKeyLine(it, key) }
            if (idx >= 0) return idx
        }
        var i = lines.size - 1
        while (i >= 0 && lines[i].isBlank()) i--
        return i + 1
    }

    /** Index just after the last non-blank line of [range]. */
    private fun appendPoint(lines: List<String>, range: IntRange): Int {
        var i = range.last
        while (i > range.first && lines[i].isBlank()) i--
        return i + 1
    }

    private fun isKey(line: String, indent: String, key: String): Boolean =
        line.takeWhile { it == ' ' || it == '\t' } == indent && line.trimStart().startsWith("$key:")

    /**
     * Ensures `key: value` exists inside [range] at [indent] with [value].
     * Returns true when a line was added or changed.
     */
    private fun ensureValue(
        lines: MutableList<String>,
        range: IntRange,
        indent: String,
        key: String,
        value: String,
        matches: (String) -> Boolean,
    ): Boolean {
        val idx = (range.first + 1..range.last).firstOrNull { isKey(lines[it], indent, key) }
        if (idx == null) {
            lines.add(appendPoint(lines, range), "$indent$key: $value")
            return true
        }
        val actual = valueOf(lines[idx])
        if (actual == value && matches(actual)) return false
        val raw = lines[idx].substringAfter(':', "")
        val comment = raw.indexOf('#').let { if (it >= 0) raw.substring(it).trim() else null }
        lines[idx] = if (comment != null) "$indent$key: $value $comment" else "$indent$key: $value"
        return true
    }

    private fun boolIn(lines: List<String>, range: IntRange, indent: String, key: String): Boolean {
        val idx = (range.first + 1..range.last).firstOrNull { isKey(lines[it], indent, key) } ?: return false
        return valueOf(lines[idx]) == "true"
    }

    private fun intIn(lines: List<String>, range: IntRange, indent: String, key: String): Int? {
        val idx = (range.first + 1..range.last).firstOrNull { isKey(lines[it], indent, key) } ?: return null
        return valueOf(lines[idx]).toIntOrNull()
    }

    private fun valueOf(line: String): String =
        line.substringAfter(':', "").substringBefore('#').trim().removeSurrounding("\"").removeSurrounding("'")

    private fun hasEnabledFilter(lines: List<String>, range: IntRange): Boolean =
        countEnabledFilters(lines, range) > 0

    private fun countEnabledFilters(lines: List<String>, range: IntRange): Int {
        var count = 0
        for (i in range.first + 1..range.last) {
            val t = lines[i].trim().substringBefore('#').trim()
            if (t == "- enabled: true" || t == "enabled: true") count++
        }
        return count
    }

    private fun nextFilterId(lines: List<String>, range: IntRange?): Int {
        if (range == null) return 1
        val maxId = (range.first + 1..range.last).mapNotNull { i ->
            val t = lines[i].trim()
            if (t.startsWith("id:")) t.removePrefix("id:").trim().toIntOrNull() else null
        }.maxOrNull() ?: 0
        return maxId + 1
    }

    private fun filterLines(dashIndent: String, startId: Int): List<String> {
        val out = mutableListOf<String>()
        var id = startId
        for (f in DEFAULT_FILTERS) {
            out += "$dashIndent- enabled: true"
            out += "$dashIndent  url: ${f.url}"
            out += "$dashIndent  name: ${f.name}"
            out += "$dashIndent  id: $id"
            id++
        }
        return out
    }
}
