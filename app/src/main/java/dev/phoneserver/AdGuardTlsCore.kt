package dev.phoneserver

/**
 * Edits the `tls:` block of AdGuard Home's `AdGuardHome.yaml` so its web UI, DNS-over-HTTPS and
 * DNS-over-TLS use a real certificate. Pure and Android-free so the text handling is unit-tested.
 *
 * The file is line-based YAML; a top-level key starts at column 0. We replace the whole `tls:`
 * block, or append one if the file has none, leaving every other setting untouched.
 */
object AdGuardTlsCore {
    fun enabled(yaml: String): Boolean {
        val block = block(yaml) ?: return false
        return Regex("(?m)^\\s*enabled:\\s*true\\s*$").containsMatchIn(block)
    }

    /** A `tls:` block with [certPath]/[keyPath], HTTPS on [httpsPort] and DoT on [dotPort]. */
    fun withTls(yaml: String, serverName: String, certPath: String, keyPath: String, httpsPort: Int, dotPort: Int): String {
        val block = buildString {
            append("tls:\n")
            append("  enabled: true\n")
            append("  server_name: ").append(scalar(serverName)).append('\n')
            append("  force_https: false\n")
            append("  port_https: ").append(httpsPort).append('\n')
            append("  port_dns_over_tls: ").append(dotPort).append('\n')
            append("  port_dns_over_quic: 0\n")
            append("  certificate_path: ").append(scalar(certPath)).append('\n')
            append("  private_key_path: ").append(scalar(keyPath)).append('\n')
        }
        return replace(yaml, block)
    }

    /** Keeps the block (and its paths) but turns encryption off. */
    fun withTlsDisabled(yaml: String): String {
        val current = block(yaml) ?: return yaml
        val off = current.lines().joinToString("\n") { line ->
            if (Regex("^\\s*enabled:\\s*true\\s*$").matches(line)) line.replace(Regex("true"), "false") else line
        }
        return yaml.replace(current, off)
    }

    /** The text of the top-level `tls:` block (without the trailing blank lines), or null. */
    private fun block(yaml: String): String? {
        val lines = yaml.split('\n')
        // Match "tls:" at column 0, optionally followed by inline content (e.g., "tls: {}", "tls: #comment")
        val start = lines.indexOfFirst { it.trimStart().startsWith("tls:") && !it.startsWith(" ") && !it.startsWith("\t") }
        if (start < 0) return null
        var end = start + 1
        while (end < lines.size) {
            val l = lines[end]
            // A new top-level key (non-empty, not indented, not a comment) ends the block.
            if (l.isNotEmpty() && l[0] != ' ' && l[0] != '\t' && !l.startsWith("#")) break
            end++
        }
        return lines.subList(start, end).joinToString("\n")
    }

    private fun replace(yaml: String, newBlock: String): String {
        val current = block(yaml) ?: return yaml.trimEnd('\n') + "\n" + newBlock
        return yaml.replace(current, newBlock)
    }

    /** YAML-quotes a scalar when it could be misread (contains ':' or starts with a special char). */
    private fun scalar(v: String): String =
        if (v.isEmpty() || v.any { it == ':' || it == '#' || it == '"' || it == '\'' } || v.first() in "-?!*&%@`") "\"" + v.replace("\"", "\\\"") + "\"" else v
}
