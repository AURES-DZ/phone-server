package dev.phoneserver

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Vectors pinned by the Python prototype (`/tmp/opencode/dnsforward_proto.py`, wave 15):
 * every hex packet, decision row, bucket step and bind-plan row below was produced and
 * checked there first, then mirrored here byte-for-byte. 2-arg assertEquals only.
 */
class DnsForwardCoreTest {

    private fun hex(s: String): ByteArray {
        val clean = s.replace(" ", "")
        return ByteArray(clean.length / 2) { i ->
            clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
    }

    private fun hexOf(b: ByteArray): String = b.joinToString("") { "%02x".format(it.toInt() and 0xFF) }

    // example.com A query, id 0x1234, RD set (prototype vector "A").
    private val queryA = hex("123401000001000000000000076578616d706c6503636f6d0000010001")

    // ===== packet parsing ====================================================================

    @Test fun parsesValidAQuery() {
        val p = DnsForwardCore.parseQuery(queryA)
        assertEquals(4660, p?.id)
        assertEquals(256, p?.flags)
        assertEquals(true, p?.rd)
        assertEquals("example.com", p?.question?.qname)
        assertEquals(1, p?.question?.qtype)
        assertEquals(1, p?.question?.qclass)
        assertEquals(29, p?.questionEnd)
    }

    @Test fun parsesAaaaPtrAndRootQueries() {
        val aaaa = DnsForwardCore.parseQuery(hex("abcd01000001000000000000076578616d706c6503636f6d00001c0001"))
        assertEquals(43981, aaaa?.id)
        assertEquals(28, aaaa?.question?.qtype)
        assertEquals(true, aaaa?.rd)
        val ptr = DnsForwardCore.parseQuery(
            hex("0007000000010000000000000131013001300331393207696e2d61646472046172706100000c0001"),
        )
        assertEquals(7, ptr?.id)
        assertEquals(false, ptr?.rd)
        assertEquals("1.0.0.192.in-addr.arpa", ptr?.question?.qname)
        assertEquals(12, ptr?.question?.qtype)
        assertEquals(40, ptr?.questionEnd)
        val root = DnsForwardCore.parseQuery(hex("0009010000010000000000000000020001"))
        assertEquals(9, root?.id)
        assertEquals(".", root?.question?.qname)
        assertEquals(2, root?.question?.qtype)
        assertEquals(17, root?.questionEnd)
    }

    @Test fun trailingBytesAfterQuestionAreIgnored() {
        // Same A query plus a trailing EDNS-OPT-shaped additional record.
        val p = DnsForwardCore.parseQuery(queryA + hex("00002904d2000080000000"))
        assertEquals(4660, p?.id)
        assertEquals("example.com", p?.question?.qname)
        assertEquals(29, p?.questionEnd)
    }

    @Test fun rejectsMalformedQueries() {
        // Shorter than a header.
        assertEquals(null, DnsForwardCore.parseQuery(hex("123401000000")))
        // Header only: QDCOUNT=1 but no question bytes.
        assertEquals(null, DnsForwardCore.parseQuery(hex("123401000001000000000000")))
        // QDCOUNT 0 and 2.
        assertEquals(null, DnsForwardCore.parseQuery(hex("123401000000000000000000")))
        assertEquals(
            null,
            DnsForwardCore.parseQuery(hex("123401000002000000000000076578616d706c6503636f6d0000010001")),
        )
        // QR=1 (a response fed in as a query).
        assertEquals(
            null,
            DnsForwardCore.parseQuery(hex("123481800001000000000000076578616d706c6503636f6d0000010001")),
        )
        // Opcode 1.
        assertEquals(
            null,
            DnsForwardCore.parseQuery(hex("123409000001000000000000076578616d706c6503636f6d0000010001")),
        )
        // TC set on a query.
        assertEquals(
            null,
            DnsForwardCore.parseQuery(hex("123403000001000000000000076578616d706c6503636f6d0000010001")),
        )
        // Compression pointer in the question name (illegal in a query).
        assertEquals(null, DnsForwardCore.parseQuery(hex("123401000001000000000000c00c00010001")))
        // Reserved label bits (0x40...).
        assertEquals(null, DnsForwardCore.parseQuery(hex("000101000001000000000000404142430000010001")))
        // Label length overruns the packet.
        assertEquals(null, DnsForwardCore.parseQuery(hex("00010100000100000000000007657861")))
        // Non-printable byte inside a label.
        assertEquals(null, DnsForwardCore.parseQuery(hex("000101000001000000000000036101620000010001")))
    }

    @Test fun acceptsMaximumLengthLabel() {
        val name = "a".repeat(63) + ".com"
        val qname = byteArrayOf(63) + "a".repeat(63).toByteArray(Charsets.US_ASCII) +
            byteArrayOf(3) + "com".toByteArray(Charsets.US_ASCII) + byteArrayOf(0)
        val packet = hex("000101000001000000000000") + qname + hex("00010001")
        val p = DnsForwardCore.parseQuery(packet)
        assertEquals(name, p?.question?.qname)
        assertEquals(1, p?.question?.qtype)
    }

    @Test fun upstreamQueryPreservesClientIdAndBytes() {
        val out = DnsForwardCore.buildUpstreamQuery(queryA)
        assertEquals(hexOf(queryA), hexOf(out))
        assertEquals(4660, DnsForwardCore.parseQuery(out)?.id)
        // A copy, not the caller's array.
        assertEquals(true, out !== queryA)
    }

    // ===== response validation ===============================================================

    private fun headerOf(idHex: String, flagsHex: String): ByteArray =
        hex(idHex + flagsHex + "0001000000000000")

    @Test fun validatesResponses() {
        val ok = DnsForwardCore.validateResponse(0x1234, headerOf("1234", "8180"))
        assertEquals(true, ok.valid)
        assertEquals(0, ok.rcode)
        assertEquals("ok", ok.reason)
        val servfail = DnsForwardCore.validateResponse(0x1234, headerOf("1234", "8182"))
        assertEquals(true, servfail.valid)
        assertEquals(2, servfail.rcode)
        val refused = DnsForwardCore.validateResponse(0x1234, headerOf("1234", "8185"))
        assertEquals(true, refused.valid)
        assertEquals(5, refused.rcode)
        val nxdomain = DnsForwardCore.validateResponse(0x1234, headerOf("1234", "8183"))
        assertEquals(true, nxdomain.valid)
        assertEquals(3, nxdomain.rcode)
    }

    @Test fun rejectsBadResponses() {
        val mismatch = DnsForwardCore.validateResponse(0x1234, headerOf("9999", "8180"))
        assertEquals(false, mismatch.valid)
        assertEquals(-1, mismatch.rcode)
        assertEquals("id-mismatch", mismatch.reason)
        val notResponse = DnsForwardCore.validateResponse(0x1234, headerOf("1234", "0100"))
        assertEquals(false, notResponse.valid)
        assertEquals("not-response", notResponse.reason)
        val short = DnsForwardCore.validateResponse(0x1234, hex("123481"))
        assertEquals(false, short.valid)
        assertEquals("short", short.reason)
        // 4097 bytes with a valid header exceeds the UDP cap; exactly 4096 is accepted.
        val head = headerOf("1234", "8180")
        val oversize = ByteArray(4097).also { head.copyInto(it) }
        val over = DnsForwardCore.validateResponse(0x1234, oversize)
        assertEquals(false, over.valid)
        assertEquals("oversize", over.reason)
        val exact = ByteArray(4096).also { head.copyInto(it) }
        assertEquals(true, DnsForwardCore.validateResponse(0x1234, exact).valid)
    }

    // ===== upstream failover decision table ===================================================

    private fun decideRow(kind: DnsForwardCore.AttemptKind, index: Int, size: Int): DnsForwardCore.Decision =
        DnsForwardCore.decide(index, size, kind)

    @Test fun failoverDecisionTable() {
        assertEquals(DnsForwardCore.Action.ACCEPT, decideRow(DnsForwardCore.AttemptKind.SUCCESS, 0, 3).action)
        assertEquals(DnsForwardCore.Action.ACCEPT, decideRow(DnsForwardCore.AttemptKind.SUCCESS, 2, 3).action)
        assertEquals(DnsForwardCore.Action.ACCEPT, decideRow(DnsForwardCore.AttemptKind.SUCCESS, 0, 1).action)
        assertEquals(null, decideRow(DnsForwardCore.AttemptKind.SUCCESS, 0, 3).error)
        val failures = listOf(
            DnsForwardCore.AttemptKind.TIMEOUT to "timeout",
            DnsForwardCore.AttemptKind.IO_ERROR to "io-error",
            DnsForwardCore.AttemptKind.SERVFAIL to "servfail",
            DnsForwardCore.AttemptKind.REFUSED to "refused",
            DnsForwardCore.AttemptKind.BAD_RESPONSE to "bad-response",
        )
        for ((kind, word) in failures) {
            val first = decideRow(kind, 0, 3)
            assertEquals(DnsForwardCore.Action.TRY_NEXT, first.action)
            assertEquals(1, first.upstreamIndex)
            assertEquals(word, first.error)
            val last = decideRow(kind, 2, 3)
            assertEquals(DnsForwardCore.Action.FAIL, last.action)
            assertEquals(2, last.upstreamIndex)
            assertEquals(word, last.error)
            assertEquals(DnsForwardCore.Action.FAIL, decideRow(kind, 0, 1).action)
        }
        // Empty chain: immediate FAIL carrying the attempt's error word.
        val empty = decideRow(DnsForwardCore.AttemptKind.TIMEOUT, 0, 0)
        assertEquals(DnsForwardCore.Action.FAIL, empty.action)
        assertEquals("timeout", empty.error)
    }

    // ===== chain validation / parsing =========================================================

    private fun up(host: String, port: Int) = DnsForwardCore.Upstream(host, port)

    @Test fun chainValidationAcceptsAdGuardDefault() {
        assertEquals(listOf(up("127.0.0.1", 1053)), DnsForwardCore.defaultChain())
        val v = DnsForwardCore.validateChain(listOf(up("127.0.0.1", 1053)), "0.0.0.0", 53)
        assertEquals(true, v.ok)
        assertEquals(null, v.error)
        assertEquals(listOf(up("127.0.0.1", 1053)), v.upstreams)
        assertEquals("127.0.0.1:1053", DnsForwardCore.wire(up("127.0.0.1", 1053)))
    }

    @Test fun chainValidationRejectsSelfReference() {
        // Loopback upstream on the listener's own port behind a wildcard bind.
        val a = DnsForwardCore.validateChain(listOf(up("127.0.0.1", 53)), "0.0.0.0", 53)
        assertEquals(false, a.ok)
        assertEquals("self-reference", a.error)
        // The phone's own LAN address on :53 behind a wildcard bind loops too.
        val b = DnsForwardCore.validateChain(listOf(up("192.168.1.5", 53)), "0.0.0.0", 53)
        assertEquals(false, b.ok)
        assertEquals("self-reference", b.error)
        // Exact-host match behind a specific (non-wildcard, non-loopback) bind.
        val c = DnsForwardCore.validateChain(listOf(up("192.168.1.5", 1053)), "192.168.1.5", 1053)
        assertEquals(false, c.ok)
        assertEquals("self-reference", c.error)
        // Loopback bind with a loopback upstream on the same port.
        val d = DnsForwardCore.validateChain(listOf(up("127.0.0.1", 5353)), "127.0.0.1", 5353)
        assertEquals(false, d.ok)
        assertEquals("self-reference", d.error)
        // Same port but a different host behind a specific bind is fine.
        val e = DnsForwardCore.validateChain(listOf(up("192.168.1.1", 1053)), "192.168.1.5", 1053)
        assertEquals(true, e.ok)
    }

    @Test fun chainValidationRejectsBadEntriesAndDedupes() {
        assertEquals("empty-chain", DnsForwardCore.validateChain(emptyList(), "0.0.0.0", 53).error)
        assertEquals(
            "bad-upstream",
            DnsForwardCore.validateChain(listOf(up("127.0.0.1", 0)), "0.0.0.0", 53).error,
        )
        assertEquals(
            "bad-upstream",
            DnsForwardCore.validateChain(listOf(up(" ", 1053)), "0.0.0.0", 53).error,
        )
        val deduped = DnsForwardCore.validateChain(
            listOf(up("127.0.0.1", 1053), up("127.0.0.1", 1053), up("94.140.14.14", 53)),
            "0.0.0.0",
            5353,
        )
        assertEquals(true, deduped.ok)
        assertEquals(listOf(up("127.0.0.1", 1053), up("94.140.14.14", 53)), deduped.upstreams)
    }

    @Test fun parseUpstreamsSkipsMalformedEntries() {
        assertEquals(
            listOf(up("127.0.0.1", 1053), up("8.8.8.8", 53)),
            DnsForwardCore.parseUpstreams("127.0.0.1:1053, 8.8.8.8:53"),
        )
        assertEquals(
            listOf(up("127.0.0.1", 1053)),
            DnsForwardCore.parseUpstreams("garbage,127.0.0.1:0,127.0.0.1:1053"),
        )
        assertEquals(emptyList<DnsForwardCore.Upstream>(), DnsForwardCore.parseUpstreams(null))
        assertEquals(emptyList<DnsForwardCore.Upstream>(), DnsForwardCore.parseUpstreams(""))
        assertEquals(emptyList<DnsForwardCore.Upstream>(), DnsForwardCore.parseUpstreams(" , ,"))
    }

    // ===== SERVFAIL construction ================================================================

    @Test fun servfailCopiesIdAndQuestionOnly() {
        val parsed = DnsForwardCore.parseQuery(queryA)!!
        val out = DnsForwardCore.buildServfailResponse(queryA, parsed)
        // Flags 0x8182 = QR|RD|RA|SERVFAIL, QDCOUNT 1, zero answers, verbatim question.
        assertEquals("123481820001000000000000076578616d706c6503636f6d0000010001", out?.let { hexOf(it) })
        assertEquals(29, out?.size)
        // RD clear in the query stays clear in the answer (0x8082).
        val nord = hex("222200000001000000000000076578616d706c6503636f6d0000010001")
        val nordParsed = DnsForwardCore.parseQuery(nord)!!
        val nordOut = DnsForwardCore.buildServfailResponse(nord, nordParsed)
        assertEquals("222280820001000000000000076578616d706c6503636f6d0000010001", nordOut?.let { hexOf(it) })
        // A parsed view that does not fit the bytes yields null (bridge drops instead).
        val foreign = DnsForwardCore.parseQuery(
            hex("0007000000010000000000000131013001300331393207696e2d61646472046172706100000c0001"),
        )!!
        assertEquals(null, DnsForwardCore.buildServfailResponse(queryA, foreign))
    }

    // ===== query-type/class allowlist =============================================================

    @Test fun queryTypeAllowlistIsFailClosed() {
        assertEquals(true, DnsForwardCore.isAllowedQueryType(1))     // A
        assertEquals(true, DnsForwardCore.isAllowedQueryType(28))    // AAAA
        assertEquals(true, DnsForwardCore.isAllowedQueryType(12))    // PTR
        assertEquals(true, DnsForwardCore.isAllowedQueryType(65))    // HTTPS
        assertEquals(true, DnsForwardCore.isAllowedQueryType(257))   // CAA
        assertEquals(false, DnsForwardCore.isAllowedQueryType(255))  // ANY: amplification
        assertEquals(false, DnsForwardCore.isAllowedQueryType(252))  // AXFR
        assertEquals(false, DnsForwardCore.isAllowedQueryType(251))  // IXFR
        assertEquals(false, DnsForwardCore.isAllowedQueryType(41))   // OPT pseudo-record
        assertEquals(false, DnsForwardCore.isAllowedQueryType(9999)) // unknown
        assertEquals(true, DnsForwardCore.isAllowedQueryClass(1))
        assertEquals(false, DnsForwardCore.isAllowedQueryClass(3))
    }

    // ===== token bucket (injected clock) ===========================================================

    @Test fun bucketDrainsRefillsAndCaps() {
        var state: DnsForwardCore.BucketState? = null
        for (i in 0 until 22) {
            val (allowed, next) = DnsForwardCore.bucketAllow(state, 20.0, 10.0, 1000L)
            state = next
            assertEquals(i < 20, allowed)
        }
        assertEquals(DnsForwardCore.BucketState(0.0, 1000L), state)
        // +100 ms at 10/s refills exactly one token.
        val (oneMore, afterOne) = DnsForwardCore.bucketAllow(state, 20.0, 10.0, 1100L)
        assertEquals(true, oneMore)
        assertEquals(DnsForwardCore.BucketState(0.0, 1100L), afterOne)
        // +100 ms more: another token.
        val (second, afterSecond) = DnsForwardCore.bucketAllow(afterOne, 20.0, 10.0, 1200L)
        assertEquals(true, second)
        // Clock moving backwards refills nothing and never rewinds lastMs.
        val (backwards, afterBackwards) = DnsForwardCore.bucketAllow(afterSecond, 20.0, 10.0, 500L)
        assertEquals(false, backwards)
        assertEquals(afterSecond, afterBackwards)
        // Long idle refills only up to capacity (0 + 10s*10/s capped at 20, minus cost).
        val (afterIdle, idleState) = DnsForwardCore.bucketAllow(
            DnsForwardCore.BucketState(0.0, 1000L), 20.0, 10.0, 11000L,
        )
        assertEquals(true, afterIdle)
        assertEquals(DnsForwardCore.BucketState(19.0, 11000L), idleState)
    }

    @Test fun bucketEdgeCasesFailClosed() {
        // Capacity 0 denies everything (first sight still stamps state).
        val (denied, stamped) = DnsForwardCore.bucketAllow(null, 0.0, 10.0, 1000L)
        assertEquals(false, denied)
        assertEquals(DnsForwardCore.BucketState(0.0, 1000L), stamped)
        // A fractional token cannot pay a whole-token cost.
        val (partial, partialState) = DnsForwardCore.bucketAllow(
            DnsForwardCore.BucketState(0.5, 0L), 20.0, 10.0, 0L,
        )
        assertEquals(false, partial)
        assertEquals(DnsForwardCore.BucketState(0.5, 0L), partialState)
        // Defaults the bridge uses.
        assertEquals(20.0, DnsForwardCore.RATE_CAPACITY, 0.0)
        assertEquals(10.0, DnsForwardCore.RATE_REFILL_PER_SEC, 0.0)
    }

    // ===== bind plan matrix (privilege honesty) ======================================================

    private fun planRow(
        port: Int,
        tier: DnsForwardCore.PrivilegeTier,
        loopback: Boolean,
    ) = DnsForwardCore.bindPlan(port, tier, loopback)

    @Test fun bindPlanMatrix() {
        val root = DnsForwardCore.PrivilegeTier.ROOT
        val unrooted = DnsForwardCore.PrivilegeTier.UNROOTED
        // Port 53 under root: direct bind, LAN or loopback per the option.
        val direct = planRow(53, root, false)
        assertEquals(DnsForwardCore.BindMode.DIRECT53, direct.mode)
        assertEquals(53, direct.bindPort)
        assertEquals("0.0.0.0", direct.bindAddress)
        assertEquals(true, direct.attemptBind)
        assertEquals("127.0.0.1", planRow(53, root, true).bindAddress)
        // Port 53 unrooted: UNAVAILABLE plan, but the bridge attempts one bind (probe).
        val probe = planRow(53, unrooted, false)
        assertEquals(DnsForwardCore.BindMode.UNAVAILABLE, probe.mode)
        assertEquals(53, probe.bindPort)
        assertEquals(true, probe.attemptBind)
        assertEquals(true, probe.reason.contains("attempts one bind"))
        assertEquals(true, probe.reason.contains("No fallback port is substituted"))
        // Other low ports unrooted: no attempt at all.
        val low = planRow(80, unrooted, false)
        assertEquals(DnsForwardCore.BindMode.UNAVAILABLE, low.mode)
        assertEquals(0, low.bindPort)
        assertEquals(false, low.attemptBind)
        // Other low ports under root bind directly.
        assertEquals(DnsForwardCore.BindMode.DIRECT53, planRow(80, root, false).mode)
        assertEquals(80, planRow(80, root, false).bindPort)
        // Explicit high ports bind under either tier — honestly labelled high-port.
        val high = planRow(5353, unrooted, false)
        assertEquals(DnsForwardCore.BindMode.HIGH_PORT, high.mode)
        assertEquals(5353, high.bindPort)
        assertEquals("0.0.0.0", high.bindAddress)
        assertEquals(true, high.attemptBind)
        assertEquals(true, high.reason.contains("does not serve DHCP-assigned :53 clients"))
        assertEquals("127.0.0.1", planRow(5353, unrooted, true).bindAddress)
        assertEquals(DnsForwardCore.BindMode.HIGH_PORT, planRow(5353, root, false).mode)
        // Boundaries.
        assertEquals(DnsForwardCore.BindMode.HIGH_PORT, planRow(1024, unrooted, false).mode)
        assertEquals(DnsForwardCore.BindMode.UNAVAILABLE, planRow(1023, unrooted, false).mode)
        assertEquals(false, planRow(1023, unrooted, false).attemptBind)
        assertEquals(DnsForwardCore.BindMode.HIGH_PORT, planRow(65535, unrooted, true).mode)
        // Invalid ports: unavailable, no bind attempt, port 0.
        for (bad in listOf(0, 65536, -1)) {
            val p = planRow(bad, root, false)
            assertEquals(DnsForwardCore.BindMode.UNAVAILABLE, p.mode)
            assertEquals(0, p.bindPort)
            assertEquals(false, p.attemptBind)
        }
        // Wire names status will carry.
        assertEquals("direct53", DnsForwardCore.BindMode.DIRECT53.wireName)
        assertEquals("high-port", DnsForwardCore.BindMode.HIGH_PORT.wireName)
        assertEquals("unavailable", DnsForwardCore.BindMode.UNAVAILABLE.wireName)
        assertEquals("root", root.wireName)
        assertEquals("unrooted", unrooted.wireName)
        assertEquals(53, DnsForwardCore.STANDARD_DNS_PORT)
        assertEquals(1053, DnsForwardCore.DEFAULT_UPSTREAM_PORT)
    }

    // ===== TCP framing ===============================================================================

    @Test fun tcpFramingRoundTrips() {
        val framed = DnsForwardCore.frameTcp("hello".toByteArray(Charsets.UTF_8))
        assertEquals("000568656c6c6f", framed?.let { hexOf(it) })
        val back = framed?.let { DnsForwardCore.unframeTcp(it) }
        assertEquals("hello", back?.let { String(it, Charsets.UTF_8) })
        assertEquals(5, DnsForwardCore.tcpMessageLength(hex("0005")))
        assertEquals(null, DnsForwardCore.tcpMessageLength(hex("00")))
        assertEquals(null, DnsForwardCore.tcpMessageLength(hex("0000")))
    }

    @Test fun tcpFramingRejectsBadFrames() {
        assertEquals(null, DnsForwardCore.frameTcp(ByteArray(0)))
        assertEquals(null, DnsForwardCore.unframeTcp(hex("00036869"))) // declares 3, carries 2
        assertEquals(null, DnsForwardCore.unframeTcp(hex("00")))       // short prefix
        assertEquals(null, DnsForwardCore.unframeTcp(hex("0000")))     // zero length
        assertEquals(65537, DnsForwardCore.frameTcp(ByteArray(65535))?.size)
        assertEquals(null, DnsForwardCore.frameTcp(ByteArray(65536)))
    }
}
