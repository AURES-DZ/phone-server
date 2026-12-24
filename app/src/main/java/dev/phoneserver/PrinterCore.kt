package dev.phoneserver

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream

/**
 * Printers: address validation, discovery merge and bounded ESC/POS payloads (PRINT-R1).
 *
 * No Android imports. The Android layer ([Printers]) supplies the sockets and the device
 * lists; this object owns every rule, so it is unit-tested directly.
 *
 * Honesty: a printer is "reachable" only after a real connection. ESC/POS text is sent as
 * UTF-8 bytes - many receipt printers only render Latin code pages, so Arabic output is
 * NOT VERIFIED until it is tried on real hardware.
 */
object PrinterCore {
    /** A receipt is small; anything larger is cut and reported, never silently sent whole. */
    const val MAX_PAYLOAD = 64 * 1024

    /** Ports tried on a LAN host, in order: raw ESC/POS first, then IPP, then LPD. */
    val PORTS = listOf(9100, 631, 515)
    const val DEFAULT_PORT = 9100

    /** A short list, so a discovery run is bounded by construction. */
    const val MAX_HOSTS = 64

    enum class Kind {
        NETWORK, BLUETOOTH, USB;

        val wire: String get() = name.lowercase()

        companion object {
            fun parse(value: String?): Kind? = entries.firstOrNull { it.wire == value?.trim()?.lowercase() }
        }
    }

    data class Address(val host: String, val port: Int = DEFAULT_PORT) {
        val wire: String get() = "$host:$port"
    }

    sealed class Verdict {
        data class Ok(val address: Address) : Verdict()
        data class Bad(val reason: String) : Verdict()
    }

    /**
     * `host`, `host:port`, `[v6]:port` or `v6` - host as an IP literal or a DNS name.
     * The port must be 1-65535. A public address is refused: printers are local.
     */
    fun parseAddress(raw: String?): Verdict {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return Verdict.Bad("Enter the printer address, like 192.168.1.50:9100")
        var host = text
        var portText = ""
        if (text.startsWith("[")) {
            val end = text.indexOf(']')
            if (end < 0) return Verdict.Bad("Close the IPv6 address with ]")
            host = text.substring(1, end)
            val rest = text.substring(end + 1)
            if (rest.startsWith(":")) portText = rest.substring(1)
            else if (rest.isNotEmpty()) return Verdict.Bad("Only :port may follow the IPv6 address")
        } else {
            val colons = text.count { it == ':' }
            if (colons == 1) {
                host = text.substringBefore(':')
                portText = text.substringAfter(':')
            }
        }
        if (host.isEmpty()) return Verdict.Bad("The address needs a host")
        if (!validHost(host)) return Verdict.Bad("That is not a host name or IP address")
        val port = if (portText.isEmpty()) DEFAULT_PORT else portText.toIntOrNull()
            ?: return Verdict.Bad("The port must be a number")
        if (port !in 1..65535) return Verdict.Bad("The port must be 1-65535")
        if (!isPrivateHost(host)) return Verdict.Bad("Printers are local: use a private LAN address, not a public one")
        return Verdict.Ok(Address(host, port))
    }

    private fun validHost(host: String): Boolean {
        if (host.length > 253 || host.any { it.isWhitespace() || it == '/' || it == '\\' }) return false
        if (host.contains(':')) return host.all { it.isDigit() || it in "abcdefABCDEF:." }
        return host.all { it.isLetterOrDigit() || it == '.' || it == '-' || it == '_' }
    }

    /**
     * True only for local addresses: IPv4 RFC1918 / CGNAT / loopback / link-local,
     * IPv6 loopback / ULA / link-local, or a name with a local suffix (.local, .lan,
     * .home, .home.arpa, .internal) or no dot at all. The public internet is never scanned.
     */
    fun isPrivateHost(host: String): Boolean {
        val h = host.trim().lowercase()
        if (h.isEmpty()) return false
        if (h.contains(':')) {
            return h == "::1" || h.startsWith("fc") || h.startsWith("fd") || h.startsWith("fe80:")
        }
        if (h == "localhost") return true
        if (h.endsWith(".local") || h.endsWith(".lan") || h.endsWith(".home") || h.endsWith(".home.arpa") || h.endsWith(".internal")) return true
        if (!h.contains('.')) return true
        val parts = h.split('.')
        if (parts.size != 4 || parts.any { it.isEmpty() || it.length > 3 || it.toIntOrNull() == null }) return false
        val n = parts.map { it.toInt() }
        if (n.any { it < 0 || it > 255 }) return false
        return n[0] == 10 || n[0] == 127 ||
            (n[0] == 192 && n[1] == 168) ||
            (n[0] == 172 && n[1] in 16..31) ||
            (n[0] == 100 && n[1] in 64..127) ||
            (n[0] == 169 && n[1] == 254)
    }

    /** Bluetooth MAC `AA:BB:CC:DD:EE:FF`, normalized to upper case, or null. */
    fun parseMac(raw: String?): String? {
        val text = raw?.trim()?.uppercase().orEmpty()
        return if (Regex("^([0-9A-F]{2}:){5}[0-9A-F]{2}$").matches(text)) text else null
    }

    /** One printer or device in the list. [status] is a short honest word, never a claim. */
    data class Printer(
        val id: String,
        val name: String,
        val kind: Kind,
        val address: String,
        val port: Int = DEFAULT_PORT,
        val status: String = STATUS_UNKNOWN,
        val saved: Boolean = false,
    ) {
        fun key(): String = "${kind.wire}|${address.lowercase()}|$port"

        fun json(): JSONObject = JSONObject()
            .put("id", id).put("name", name).put("kind", kind.wire)
            .put("address", address).put("port", port).put("status", status).put("saved", saved)

        fun withStatus(next: String): Printer = copy(status = next)
    }

    const val STATUS_UNKNOWN = "unknown"
    const val STATUS_FOUND = "found"
    const val STATUS_REACHABLE = "reachable"
    const val STATUS_SAVED = "saved"
    const val STATUS_ERROR = "error"

    fun printer(id: String, name: String, kind: Kind, address: String, port: Int = DEFAULT_PORT, status: String = STATUS_UNKNOWN): Printer =
        Printer(id, name, kind, address, port, status, saved = true)

    fun fromJson(o: JSONObject?): Printer? {
        o ?: return null
        val kind = Kind.parse(o.optString("kind")) ?: return null
        val address = o.optString("address").trim()
        if (address.isEmpty()) return null
        val port = o.optInt("port", DEFAULT_PORT)
        if (port !in 1..65535) return null
        return Printer(
            id = o.optString("id").ifEmpty { "$kind-$address-$port" },
            name = o.optString("name").ifEmpty { address },
            kind = kind, address = address, port = port,
            status = o.optString("status", STATUS_UNKNOWN), saved = o.optBoolean("saved", false),
        )
    }

    fun listJson(list: List<Printer>): JSONArray = JSONArray().apply { list.forEach { put(it.json()) } }

    /**
     * Discovery merge: one entry per kind+address+port. A saved entry keeps its name and
     * id; a found entry updates its status. Nothing saved ever disappears from the list.
     */
    fun merge(saved: List<Printer>, found: List<Printer>): List<Printer> {
        val out = LinkedHashMap<String, Printer>()
        for (p in saved) out[p.key()] = p.copy(saved = true)
        for (p in found) {
            val old = out[p.key()]
            out[p.key()] = if (old == null) p
            else old.copy(status = if (p.status == STATUS_UNKNOWN) old.status else p.status, name = old.name, saved = old.saved)
        }
        return out.values.toList()
    }

    /** Hosts a discovery run may probe: private, deduplicated and capped. */
    fun probeHosts(hosts: List<String>): List<String> =
        hosts.map { it.trim() }.filter { it.isNotEmpty() && isPrivateHost(it) }
            .distinct().take(MAX_HOSTS)

    // --- ESC/POS --------------------------------------------------------------------------

    enum class Align { LEFT, CENTER, RIGHT }

    /** POS receipt commands; every payload is bounded by [max]. */
    class EscPos(private val max: Int = MAX_PAYLOAD) {
        private val out = ByteArrayOutputStream()
        var truncated = false
            private set

        val size: Int get() = out.size()

        private fun put(bytes: ByteArray) {
            if (out.size() + bytes.size <= max) out.write(bytes)
            else {
                val room = max - out.size()
                if (room > 0) out.write(bytes, 0, room)
                truncated = true
            }
        }

        private fun put(vararg b: Int) = put(b.map { it.toByte() }.toByteArray())

        /** ESC @ - reset the printer. */
        fun init(): EscPos = apply { put(0x1B, 0x40) }

        /**
         * Text with control bytes escaped: ESC and GS would start a command, so every
         * control character except \\n becomes a space. \\n is a line feed.
         */
        fun text(s: String?): EscPos = apply {
            val raw = s.orEmpty()
            val bytes = ByteArrayOutputStream()
            for (ch in raw) {
                when {
                    ch == '\n' -> bytes.write(0x0A)
                    ch == '\r' -> {}
                    ch.code < 0x20 || ch.code == 0x7F -> bytes.write(' '.code)
                    else -> bytes.write(ch.toString().toByteArray(Charsets.UTF_8))
                }
            }
            put(bytes.toByteArray())
        }

        fun line(s: String? = ""): EscPos = apply { text(s); feed(1) }

        fun feed(n: Int = 1): EscPos = apply { repeat(n.coerceIn(0, 10)) { put(0x0A) } }

        fun align(a: Align): EscPos = apply { put(0x1B, 0x61, when (a) { Align.LEFT -> 0; Align.CENTER -> 1; Align.RIGHT -> 2 }) }

        fun bold(on: Boolean): EscPos = apply { put(0x1B, 0x45, if (on) 1 else 0) }

        /** GS V: full or partial cut. */
        fun cut(partial: Boolean = false): EscPos = apply { put(0x1D, 0x56, if (partial) 1 else 0) }

        /** ESC p 0 - the cash drawer kick. */
        fun drawerKick(): EscPos = apply { put(0x1B, 0x70, 0x00, 0x19, 0xFA) }

        fun bytes(): ByteArray = out.toByteArray()
    }

    /** A plain text receipt with the house keeping: init, wrapped text and a cut. */
    fun textReceipt(text: String, cut: Boolean = true, max: Int = MAX_PAYLOAD): Pair<ByteArray, Boolean> {
        val b = EscPos(max).init().text(text).feed(3)
        if (cut) b.cut()
        return b.bytes() to b.truncated
    }
}
