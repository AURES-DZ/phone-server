package dev.phoneserver

/**
 * Pure wire/policy core for the LAN DNS forwarder (ROADMAP: "LAN DNS forwarding on port 53").
 *
 * Verified facts this design answers to (`docs/MODEM_HOME_NETWORK.md` sections 2/5/8): the
 * router DHCP hands this phone (`192.168.1.5`) as DNS, but AdGuard listens on 1053 UDP+TCP
 * (bound `0.0.0.0`) because unrooted Android cannot bind ports < 1024, and a standard LAN
 * client queries `<DNS-IP>:53`, where nothing answers. This core is the pure half of the
 * fix: [DnsForwardBridge] binds a listener and forwards through the ordered upstream chain
 * (AdGuard on 1053 first, then any configured public resolvers) using only the decisions
 * here. Nothing in this file touches a socket, a file or Android — every function takes and
 * returns ByteArrays/values, so the whole wire contract is JVM-testable.
 *
 * Honest privilege model (never dressed up as LAN serving it is not):
 * - A requested port >= 1024 is a [BindMode.HIGH_PORT]: bindable unrooted, but standard
 *   clients query :53, so a high-port listener only helps clients configured with that
 *   explicit port. The plan says so in its reason.
 * - A requested low port (< 1024, the :53 case) under the root tier is [BindMode.DIRECT53].
 * - Under the unrooted tier the :53 plan is [BindMode.UNAVAILABLE] with `attemptBind`
 *   still true: the bridge attempts one bind as-is (a few devices permit low ports) and
 *   reports `unavailable-unprivileged` if the device refuses it. No high port is ever
 *   silently substituted for a requested 53, and status never claims standard-client
 *   serving from a high-port bind.
 *
 * Forwarding model: the client's query bytes are forwarded to the upstream with the
 * transaction id preserved end-to-end ([buildUpstreamQuery]). Correctness does not rely on
 * the id: each attempt uses a fresh upstream socket and each client query runs on its own
 * thread with a single outstanding upstream request, so replies are matched by socket
 * 4-tuple by the OS and then sanity-checked by [validateResponse] (id + QR + rcode).
 * Responses are never constructed from parsed client data beyond copying the id and the
 * verbatim question section ([buildServfailResponse] copies no answer data at all).
 */
object DnsForwardCore {

    /** Standard DNS port clients query when DHCP hands them only an IP. */
    const val STANDARD_DNS_PORT = 53

    /** AdGuard Home's DNS port on this phone (see `docs/MODEM_HOME_NETWORK.md` section 2). */
    const val DEFAULT_UPSTREAM_PORT = 1053

    /** Largest UDP DNS packet the bridge buffers/accepts (plain DNS needs no more). */
    const val MAX_UDP_PACKET = 4096

    /** Largest DNS-over-TCP message (the framing length is a 16-bit field). */
    const val MAX_TCP_MESSAGE = 65535

    const val HEADER_SIZE = 12

    /** Per-source-IP token bucket defaults (LAN-scale: generous burst, hard ceiling). */
    const val RATE_CAPACITY = 20.0
    const val RATE_REFILL_PER_SEC = 10.0

    /** One upstream resolver in the forwarding chain. */
    data class Upstream(val host: String, val port: Int)

    /** The default chain: AdGuard on loopback, nothing else (public fallbacks are a pref). */
    fun defaultChain(): List<Upstream> = listOf(Upstream("127.0.0.1", DEFAULT_UPSTREAM_PORT))

    // --- query parsing ---------------------------------------------------------------------

    /** The single question of a parsed query (labels joined with dots; root is "."). */
    data class Question(val qname: String, val qtype: Int, val qclass: Int)

    /**
     * A minimally parsed client query: header fields plus its one question.
     * [questionEnd] is the offset just past the question (QTYPE+QCLASS), where any
     * additional-section bytes (e.g. an EDNS OPT record) begin; the parser ignores the rest.
     */
    data class ParsedQuery(
        val id: Int,
        val flags: Int,
        val rd: Boolean,
        val question: Question,
        val questionEnd: Int,
    )

    private fun u16(bytes: ByteArray, offset: Int): Int =
        ((bytes[offset].toInt() and 0xFF) shl 8) or (bytes[offset + 1].toInt() and 0xFF)

    /**
     * Parses a client query, or returns null (drop the packet; never guess).
     * Rejects: packets < 12 or > [MAX_UDP_PACKET] bytes, QDCOUNT != 1, QR=1 (a response),
     * opcode != 0, TC set on a query, compression pointers or reserved label bits
     * (top bits 01/10/11) in the question name — illegal in a query per RFC 1035 section
     * 4.1.2 — labels that overrun the packet, non-printable label bytes, and names
     * longer than 255 bytes. Trailing bytes after the question are allowed (EDNS).
     */
    fun parseQuery(bytes: ByteArray): ParsedQuery? {
        if (bytes.size < HEADER_SIZE || bytes.size > MAX_UDP_PACKET) return null
        val id = u16(bytes, 0)
        val flags = u16(bytes, 2)
        if (u16(bytes, 4) != 1) return null
        if (flags and 0x8000 != 0) return null
        if ((flags shr 11) and 0xF != 0) return null
        if (flags and 0x0200 != 0) return null
        var pos = HEADER_SIZE
        val labels = mutableListOf<String>()
        while (true) {
            if (pos >= bytes.size) return null
            val len = bytes[pos].toInt() and 0xFF
            if (len == 0) {
                pos++
                break
            }
            if (len and 0xC0 != 0) return null
            if (pos + 1 + len > bytes.size) return null
            val sb = StringBuilder(len)
            for (i in pos + 1 until pos + 1 + len) {
                val b = bytes[i].toInt() and 0xFF
                if (b < 0x21 || b > 0x7E) return null
                sb.append(b.toChar())
            }
            labels.add(sb.toString())
            pos += 1 + len
            if (pos - HEADER_SIZE > 255) return null
        }
        if (pos + 4 > bytes.size) return null
        val qname = if (labels.isEmpty()) "." else labels.joinToString(".")
        return ParsedQuery(
            id = id,
            flags = flags,
            rd = flags and 0x0100 != 0,
            question = Question(qname, u16(bytes, pos), u16(bytes, pos + 2)),
            questionEnd = pos + 4,
        )
    }

    /**
     * The bytes sent upstream for a validated client query: a verbatim copy, transaction
     * id preserved end-to-end (see the class KDoc for why socket 4-tuples, not ids, do the
     * matching). Callers must pass bytes [parseQuery] accepted from this same packet.
     */
    fun buildUpstreamQuery(clientBytes: ByteArray): ByteArray = clientBytes.copyOf()

    // --- response validation ---------------------------------------------------------------

    /**
     * Outcome of [validateResponse]: [valid] means "well-formed enough to act on"
     * (id matches, QR=1, within the length cap); [rcode] is the header rcode when valid,
     * else -1. A valid SERVFAIL/REFUSED is NOT accepted blindly — the bridge maps it to a
     * failover attempt kind (see [decide]); every other valid rcode (including NXDOMAIN,
     * which is a legitimate answer) is returned to the client unchanged.
     */
    data class ResponseCheck(val valid: Boolean, val rcode: Int, val reason: String)

    fun validateResponse(clientId: Int, bytes: ByteArray, maxLen: Int = MAX_UDP_PACKET): ResponseCheck {
        if (bytes.size < HEADER_SIZE) return ResponseCheck(false, -1, "short")
        if (bytes.size > maxLen) return ResponseCheck(false, -1, "oversize")
        if (u16(bytes, 0) != clientId) return ResponseCheck(false, -1, "id-mismatch")
        val flags = u16(bytes, 2)
        if (flags and 0x8000 == 0) return ResponseCheck(false, -1, "not-response")
        return ResponseCheck(true, flags and 0xF, "ok")
    }

    /**
     * Builds the SERVFAIL answer returned when the whole upstream chain failed: header
     * (QR=1, RD copied, RA=1, rcode=SERVFAIL, QDCOUNT=1) plus the client's verbatim
     * question bytes. Only the id and that raw question slice are copied — no answer,
     * authority or additional data is ever synthesized from client input. Null when
     * [parsed] does not describe [clientBytes] (the bridge then drops instead).
     */
    fun buildServfailResponse(clientBytes: ByteArray, parsed: ParsedQuery): ByteArray? {
        if (parsed.questionEnd < HEADER_SIZE || parsed.questionEnd > clientBytes.size) return null
        val flags = 0x8000 or (if (parsed.rd) 0x0100 else 0) or 0x0080 or 2
        val out = ByteArray(parsed.questionEnd)
        out[0] = (parsed.id shr 8).toByte()
        out[1] = parsed.id.toByte()
        out[2] = (flags shr 8).toByte()
        out[3] = flags.toByte()
        out[4] = 0
        out[5] = 1
        // Bytes 6..11 (ANCOUNT/NSCOUNT/ARCOUNT) stay zero.
        clientBytes.copyInto(out, HEADER_SIZE, HEADER_SIZE, parsed.questionEnd)
        return out
    }

    // --- upstream chain: failover decisions and loop prevention ----------------------------

    /** How one upstream attempt ended, as the bridge observed it. */
    enum class AttemptKind(val errorWord: String) {
        SUCCESS(""),
        TIMEOUT("timeout"),
        IO_ERROR("io-error"),
        SERVFAIL("servfail"),
        REFUSED("refused"),
        BAD_RESPONSE("bad-response"),
    }

    enum class Action { ACCEPT, TRY_NEXT, FAIL }

    /**
     * The failover decision after attempt [attemptIndex] (0-based) of a [chainSize]-link
     * chain ended as [kind]: SUCCESS accepts; timeout / I/O error / SERVFAIL / REFUSED /
     * bad response try the next link while one remains, and when the chain is exhausted
     * the last attempt's error wins ([Decision.error] carries its word). An empty chain
     * fails immediately with the attempt's error word.
     */
    data class Decision(val action: Action, val upstreamIndex: Int, val error: String?)

    fun decide(attemptIndex: Int, chainSize: Int, kind: AttemptKind): Decision = when {
        kind == AttemptKind.SUCCESS -> Decision(Action.ACCEPT, attemptIndex, null)
        attemptIndex < chainSize - 1 -> Decision(Action.TRY_NEXT, attemptIndex + 1, kind.errorWord)
        else -> Decision(Action.FAIL, attemptIndex, kind.errorWord)
    }

    /**
     * Validates a configured chain against the listener it would sit behind: every entry
     * needs a non-blank host and port 1..65535, duplicates collapse (order preserved), and
     * no entry may point back at this listener (the forwarder must never recurse into
     * itself). Self-reference means same port AND a host that can reach the bind: a
     * wildcard bind (`0.0.0.0`/`::`) matches ANY same-port upstream (a LAN address of this
     * phone loops too, and the core cannot enumerate interfaces); a loopback/wildcard bind
     * matches loopback-or-wildcard upstream hosts; a specific bind address matches only
     * that exact host.
     */
    data class ChainValidation(val ok: Boolean, val upstreams: List<Upstream>, val error: String?)

    private val LOOPBACK_OR_ANY = setOf("127.0.0.1", "0.0.0.0", "::1", "::")

    fun validateChain(upstreams: List<Upstream>, selfAddress: String, selfPort: Int): ChainValidation {
        if (upstreams.isEmpty()) return ChainValidation(false, emptyList(), "empty-chain")
        val out = mutableListOf<Upstream>()
        for (u in upstreams) {
            if (u.host.isBlank() || u.port !in 1..MAX_TCP_MESSAGE) {
                return ChainValidation(false, emptyList(), "bad-upstream")
            }
            if (u.port == selfPort) {
                val self = when {
                    selfAddress == "0.0.0.0" || selfAddress == "::" -> true
                    selfAddress in LOOPBACK_OR_ANY && u.host in LOOPBACK_OR_ANY -> true
                    u.host == selfAddress -> true
                    else -> false
                }
                if (self) return ChainValidation(false, emptyList(), "self-reference")
            }
            if (u !in out) out.add(u)
        }
        return ChainValidation(true, out, null)
    }

    /**
     * Parses a comma-separated `host:port` pref string ("127.0.0.1:1053, 8.8.8.8:53").
     * Malformed entries are skipped (the remainder still usable); blank/null yields an
     * empty list. IPv6 literals are not supported in this string form yet — use a hostname
     * or IPv4 address. Duplicates are left for [validateChain] to collapse.
     */
    fun parseUpstreams(csv: String?): List<Upstream> {
        if (csv.isNullOrBlank()) return emptyList()
        val out = mutableListOf<Upstream>()
        for (part in csv.split(',')) {
            val entry = part.trim()
            val cut = entry.lastIndexOf(':')
            if (cut <= 0 || cut == entry.length - 1) continue
            val host = entry.substring(0, cut)
            val port = entry.substring(cut + 1).toIntOrNull() ?: continue
            if (host.isBlank() || host.any { it.isWhitespace() }) continue
            if (port !in 1..MAX_TCP_MESSAGE) continue
            out.add(Upstream(host, port))
        }
        return out
    }

    /** Canonical `host:port` form for status display. */
    fun wire(upstream: Upstream): String = upstream.host + ":" + upstream.port

    // --- query-type/class allowlist (open-resolver hygiene; see bridge KDoc) ---------------

    /**
     * Standard record types a LAN client may ask this forwarder about. Deliberately
     * excludes ANY (255, amplification-prone), AXFR/IXFR (251/252, zone-transfer abuse),
     * OPT (41, only valid as an additional-section pseudo-record) and every unknown type:
     * fail closed.
     */
    private val ALLOWED_QTYPES = setOf(
        1,   // A
        2,   // NS
        5,   // CNAME
        6,   // SOA
        12,  // PTR
        13,  // HINFO
        15,  // MX
        16,  // TXT
        28,  // AAAA
        33,  // SRV
        35,  // NAPTR
        39,  // DNAME
        43,  // DS
        46,  // RRSIG
        47,  // NSEC
        48,  // DNSKEY
        50,  // NSEC3
        51,  // NSEC3PARAM
        59,  // CDS
        60,  // CDNSKEY
        61,  // OPENPGPKEY
        62,  // CSYNC
        64,  // SVCB
        65,  // HTTPS
        257, // CAA
    )

    fun isAllowedQueryType(qtype: Int): Boolean = qtype in ALLOWED_QTYPES

    /** Only the IN class is served; CH/HS legacy classes fail closed. */
    fun isAllowedQueryClass(qclass: Int): Boolean = qclass == 1

    // --- rate limiting (token bucket, injected clock) -------------------------------------

    /** Immutable per-source bucket state; the bridge keeps one per source IP. */
    data class BucketState(val tokens: Double, val lastMs: Long)

    /**
     * One token-bucket decision at [nowMs]: refills [refillPerSec] tokens/second up to
     * [capacity], then spends [cost] if affordable. A first sight starts full. A clock
     * that moves backwards refills nothing and never rewinds `lastMs`. `capacity <= 0`
     * fails closed (deny, state untouched beyond first-sight stamping).
     * Returns (allowed, newState).
     */
    fun bucketAllow(
        state: BucketState?,
        capacity: Double,
        refillPerSec: Double,
        nowMs: Long,
        cost: Double = 1.0,
    ): Pair<Boolean, BucketState> {
        if (capacity <= 0) return false to (state ?: BucketState(0.0, nowMs))
        val refill = refillPerSec.coerceAtLeast(0.0)
        var tokens: Double
        var last: Long
        if (state == null) {
            tokens = capacity
            last = nowMs
        } else {
            tokens = state.tokens
            last = state.lastMs
            val elapsed = maxOf(0L, nowMs - last)
            tokens = minOf(capacity, tokens + elapsed * refill / 1000.0)
            last = maxOf(last, nowMs)
        }
        return if (tokens >= cost) true to BucketState(tokens - cost, last)
        else false to BucketState(tokens, last)
    }

    // --- bind plan (privilege honesty) ------------------------------------------------------

    /** Privilege signal the bridge caller supplies (root tier availability, when wired). */
    enum class PrivilegeTier(val wireName: String) {
        ROOT("root"),
        UNROOTED("unrooted"),
    }

    enum class BindMode(val wireName: String) {
        DIRECT53("direct53"),
        HIGH_PORT("high-port"),
        UNAVAILABLE("unavailable"),
    }

    /**
     * The bind decision for a requested port under a privilege tier. [bindPort] is the
     * port the bridge binds when [attemptBind] is true (0 when it must not try), and
     * [bindAddress] is `127.0.0.1` for a loopback-only listener else `0.0.0.0` (LAN).
     * [reason] always says plainly what the plan does and does not achieve.
     */
    data class BindPlan(
        val bindPort: Int,
        val mode: BindMode,
        val bindAddress: String,
        val attemptBind: Boolean,
        val reason: String,
    )

    fun bindPlan(requestedPort: Int, tier: PrivilegeTier, loopbackOnly: Boolean = false): BindPlan {
        val address = if (loopbackOnly) "127.0.0.1" else "0.0.0.0"
        return when {
            requestedPort !in 1..MAX_TCP_MESSAGE -> BindPlan(
                0, BindMode.UNAVAILABLE, address, false,
                "Port $requestedPort is not a usable DNS port (1-65535); nothing was bound.",
            )
            requestedPort >= 1024 -> BindPlan(
                requestedPort, BindMode.HIGH_PORT, address, true,
                "High port $requestedPort can be bound without root, but standard DNS " +
                    "clients query port 53, so LAN clients must be pointed at " +
                    "$requestedPort explicitly; this does not serve DHCP-assigned :53 clients.",
            )
            tier == PrivilegeTier.ROOT -> BindPlan(
                requestedPort, BindMode.DIRECT53, address, true,
                "Privileged bind allowed by the root tier on port $requestedPort.",
            )
            requestedPort == STANDARD_DNS_PORT -> BindPlan(
                requestedPort, BindMode.UNAVAILABLE, address, true,
                "Unrooted Android normally cannot bind port 53; the bridge attempts one " +
                    "bind and reports unavailable-unprivileged if this device refuses it. " +
                    "No fallback port is substituted.",
            )
            else -> BindPlan(
                0, BindMode.UNAVAILABLE, address, false,
                "Port $requestedPort is below 1024 and the tier is unrooted, so nothing " +
                    "was bound. Configure a high port (>=1024) explicitly or use the root tier.",
            )
        }
    }

    // --- DNS-over-TCP framing (RFC 1035 section 4.2.2: 2-byte big-endian length) ------------

    /** Frames [message] for TCP, or null when its size cannot be framed (1..65535). */
    fun frameTcp(message: ByteArray): ByteArray? {
        if (message.size !in 1..MAX_TCP_MESSAGE) return null
        val out = ByteArray(message.size + 2)
        out[0] = (message.size shr 8).toByte()
        out[1] = message.size.toByte()
        message.copyInto(out, 2)
        return out
    }

    /** Inverse of [frameTcp]: null unless the prefix length matches the frame size exactly. */
    fun unframeTcp(framed: ByteArray): ByteArray? {
        if (framed.size < 2) return null
        val declared = u16(framed, 0)
        if (declared == 0 || framed.size != declared + 2) return null
        return framed.copyOfRange(2, framed.size)
    }

    /**
     * The message length declared by a 2-byte TCP prefix, or null when [prefix] is short
     * or declares 0. The bridge reads exactly this many bytes next; a value above
     * [MAX_TCP_MESSAGE] is impossible from a 16-bit field.
     */
    fun tcpMessageLength(prefix: ByteArray): Int? {
        if (prefix.size < 2) return null
        val declared = u16(prefix, 0)
        return if (declared >= 1) declared else null
    }
}
