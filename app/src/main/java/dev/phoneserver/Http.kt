package dev.phoneserver

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicLongArray

class Request(
    val method: String,
    val path: String,
    val query: Map<String, String>,
    val headers: Map<String, String>,
    /** Request body, read on demand so uploads can stream it with [bodyTo] instead. */
    private val input: InputStream,
    val length: Long,
    val remote: String,
    /** On the cluster port: the SHA-256 fingerprint of the certificate the other phone presented. */
    val peer: String? = null,
    /** On the cluster port: the other phone's certificate DER, used to learn it for signed SMS wake. */
    val peerCert: ByteArray? = null,
    /**
     * True only for requests constructed in-process (MCP dispatch, cluster quick actions).
     * Socket-served requests always carry false: a loopback source address is NOT proof of
     * being the phone itself (any local process can connect to 127.0.0.1), so trust comes
     * from this flag, never from [remote].
     */
    val internal: Boolean = false,
) {
    /**
     * Who to rate-limit and log: the socket's address, unless that is loopback and the request
     * came through the Cloudflare tunnel, which names the real visitor in Cf-Connecting-Ip.
     * Otherwise everyone arriving through the tunnel would share one lockout.
     */
    val client: String by lazy {
        val local = remote == "127.0.0.1" || remote == "::1" || remote == "0:0:0:0:0:0:0:1" || remote.startsWith("::ffff:127.")
        val forwarded = headers["cf-connecting-ip"]?.trim().orEmpty()
        if (local && forwarded.length in 2..45 && forwarded.all { it.isLetterOrDigit() || it == '.' || it == ':' }) forwarded else remote
    }

    private var consumed = false

    val body: ByteArray by lazy {
        if (length !in 0..MAX_BODY.toLong()) throw IOException("body too large")
        consume()
        ByteArray(length.toInt()).also { b ->
            var read = 0
            while (read < b.size) {
                val n = input.read(b, read, b.size - read)
                if (n < 0) throw IOException("truncated body")
                read += n
            }
        }
    }

    /** Copies the body to [out] as it arrives; returns false if the client hung up early. */
    fun bodyTo(out: OutputStream): Boolean {
        if (length < 0) throw IOException("invalid body length")
        consume()
        val buf = ByteArray(1 shl 16)
        var left = length
        while (left > 0) {
            val n = input.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
            if (n < 0) return false
            out.write(buf, 0, n)
            left -= n
        }
        return true
    }

    private fun consume() {
        check(!consumed) { "body already read" }
        consumed = true
    }

    fun json() = JSONObject(if (body.isEmpty()) "{}" else String(body))

    fun cookie(name: String): String? = headers["cookie"]?.split(';')
        ?.map { it.trim().split('=', limit = 2) }
        ?.firstOrNull { it.size == 2 && it[0] == name }?.get(1)
}

class Response(
    val status: Int,
    val body: ByteArray,
    val contentType: String = "application/json",
    val headers: Map<String, String> = emptyMap(),
    /** Streams the body instead of [body]: [length] bytes, or until the connection closes if null. */
    val stream: ((OutputStream) -> Unit)? = null,
    val length: Long? = null,
    /** For status 101: takes over the connection (a WebSocket) once the headers are sent. */
    val upgrade: ((InputStream, OutputStream) -> Unit)? = null,
    /** Rechecked while a terminal is open, including while the connection is idle. */
    val upgradeAuthorized: (() -> Boolean)? = null,
    /** Desktop streams use chunked framing and a revocable socket lease. */
    val chunked: Boolean = false,
    val streamAuthorized: (() -> Boolean)? = null,
    /** Runs even when sending headers fails, releasing pre-reserved stream slots. */
    val onClose: (() -> Unit)? = null,
) {
    companion object {
        fun json(o: Any, status: Int = 200, headers: Map<String, String> = emptyMap()) =
            Response(status, o.toString().toByteArray(), headers = headers)

        fun error(status: Int, message: String) = json(JSONObject().put("error", message), status)

        fun ok() = json(JSONObject().put("ok", true))
    }
}

/**
 * Minimal HTTP/1.1 server for the dashboard: one short-lived thread per connection, one
 * request per connection. Enough for a handful of users on a LAN, with no dependencies.
 */
class Http(
    private val port: Int,
    /** With TLS (the cluster port), clients must present a certificate; see [ClusterTls]. */
    private val tls: javax.net.ssl.SSLContext? = null,
    private val threads: Int = 16,
    /** The address to listen on; every interface when null. */
    private val bindAddress: java.net.InetAddress? = null,
    private val handler: (Request) -> Response,
) {
    private var pool = ThreadPoolExecutor(threads, threads, 0, TimeUnit.MILLISECONDS, ArrayBlockingQueue(32))
    private val clients = ConcurrentHashMap.newKeySet<Socket>()
    private var leases = Executors.newSingleThreadScheduledExecutor()
    private var socket: ServerSocket? = null

    /** The port actually bound, e.g. when started on port 0. */
    val localPort get() = socket?.localPort ?: port

    @Synchronized
    fun start() {
        if (socket?.isClosed == false) return // already listening; rebind() handles re-listening
        if (pool.isShutdown) pool = ThreadPoolExecutor(threads, threads, 0, TimeUnit.MILLISECONDS, ArrayBlockingQueue(32))
        if (leases.isShutdown) leases = Executors.newSingleThreadScheduledExecutor()
        val server = (tls?.serverSocketFactory?.createServerSocket() ?: ServerSocket()).apply {
            reuseAddress = true
            (this as? javax.net.ssl.SSLServerSocket)?.let(ClusterTls::configureServer)
            bind(InetSocketAddress(bindAddress, port))
        }
        socket = server
        Thread({
            while (!server.isClosed) {
                val client = try {
                    server.accept()
                } catch (_: IOException) {
                    break
                }
                clients.add(client)
                try {
                    pool.execute { try { serve(client) } finally { clients.remove(client) } }
                } catch (_: RejectedExecutionException) {
                    clients.remove(client)
                    client.close()
                }
            }
        }, "http-$port").apply { isDaemon = true; start() }
    }

    fun stop() {
        socket?.close()
        pool.shutdownNow()
        leases.shutdownNow()
        clients.forEach { try { it.close() } catch (_: IOException) {} }
        clients.clear()
    }

    /**
     * Closes the listening socket and binds it again on the same address/port, so interfaces
     * that appeared after the first bind (e.g. the official Tailscale app's tun interface)
     * are listened on too. Established client sockets and the worker pool are left alone;
     * only a connection attempted in the brief gap between close and bind can be refused.
     */
    @Synchronized
    fun rebind() {
        runCatching { socket?.close() }
        socket = null
        try {
            start()
        } catch (_: Exception) {
            try {
                Thread.sleep(300)
                start()
            } catch (_: Exception) {
                // Still bound to nothing: the next interface change retries the rebind.
            }
        }
    }

    private fun serve(client: Socket) = client.use {
        client.soTimeout = 8_000
        val tlsClient = client as? javax.net.ssl.SSLSocket
        val peer = tlsClient?.let {
            try { it.startHandshake() } catch (_: IOException) { return@use }
            ClusterTls.clientFingerprint(it)
        }
        val peerCert = tlsClient?.let {
            try {
                (it.session.peerCertificates.firstOrNull() as? java.security.cert.X509Certificate)?.encoded
            } catch (_: Exception) { null }
        }
        val input = BufferedInputStream(client.getInputStream())
        var acceptEncoding = ""
        var requestPath: String? = null
        val startedNanos = System.nanoTime()
        val response = try {
            val request = read(input, client.inetAddress.hostAddress.orEmpty(), peer, peerCert)
                ?: return@use
            requestPath = request.path
            acceptEncoding = request.headers["accept-encoding"].orEmpty()
            client.soTimeout = 30_000
            try {
                handler(request)
            } catch (_: org.json.JSONException) {
                Response.error(400, "invalid JSON")
            } catch (_: IllegalArgumentException) {
                Response.error(400, "invalid request")
            } catch (_: Exception) {
                Response.error(500, "request failed")
            }
        } catch (_: Exception) {
            Response.error(400, "bad request")
        }
        // The single response choke point: every served request (handler result, handler
        // error, or a malformed request rejected by read()) is recorded exactly once here,
        // before the body is written or streamed. Duration therefore measures read + handler
        // time, not stream/upgrade lifetime, so a terminal or SSE stream held open for hours
        // does not land as one giant histogram observation. An empty connection (read()
        // returned null) recorded nothing above and returns before this line.
        HttpMetrics.record(requestPath.orEmpty(), response.status,
            (System.nanoTime() - startedNanos) / 1_000_000_000.0)
        // An uncaught exception on any thread would take down the whole app.
        try {
            if (response.upgrade != null) {
                val out = client.getOutputStream()
                val head = StringBuilder("HTTP/1.1 101 Switching Protocols\r\n")
                for ((k, v) in response.headers) head.append(k).append(": ").append(v).append("\r\n")
                out.write(head.append("\r\n").toString().toByteArray())
                out.flush()
                client.soTimeout = 0 // a terminal can sit idle for hours
                val lease = response.upgradeAuthorized?.let { valid ->
                    leases.scheduleWithFixedDelay({ if (!runCatching(valid).getOrDefault(false)) runCatching { client.close() } }, 1, 1, TimeUnit.SECONDS)
                }
                try { response.upgrade.invoke(input, out) } finally { lease?.cancel(false) }
            } else {
                write(client, response, acceptEncoding)
            }
        } catch (_: Exception) {
            // The client went away mid-download.
        } finally {
            runCatching { response.onClose?.invoke() }
        }
    }

    internal fun read(input: InputStream, remote: String, peer: String? = null, peerCert: ByteArray? = null): Request? {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(8)
        val requestLine = readLine(input, deadline) ?: return null
        val parts = requestLine.split(' ')
        if (parts.size != 3 || !Regex("[A-Z]+").matches(parts[0]) || !parts[1].startsWith('/') ||
            parts[2] !in setOf("HTTP/1.1", "HTTP/1.0")) throw IOException("bad request line")
        val headers = HashMap<String, String>()
        var bytes = requestLine.length
        while (true) {
            val line = readLine(input, deadline) ?: throw IOException("truncated headers")
            bytes += line.length + 2
            if (bytes > 32768 || headers.size >= 64) throw IOException("too many headers")
            if (line.isEmpty()) break
            val i = line.indexOf(':')
            if (i <= 0) throw IOException("invalid header")
            val name = line.substring(0, i).lowercase()
            if (!Regex("[a-z0-9!#$%&'*+.^_`|~-]+").matches(name) || headers.containsKey(name) ||
                line.substring(i + 1).any { it.code < 32 && it != '\t' || it.code == 127 }) throw IOException("invalid header")
            headers[name] = line.substring(i + 1).trim()
        }
        if (headers["host"].isNullOrEmpty() || headers.containsKey("transfer-encoding")) throw IOException("unsupported framing")
        val length = headers["content-length"]?.let {
            if (!Regex("[0-9]+").matches(it)) throw IOException("invalid length")
            it.toLongOrNull() ?: throw IOException("invalid length")
        } ?: 0
        val target = parts[1]
        val path = decodePath(target.substringBefore('?'))
        val query = target.substringAfter('?', "").split('&').filter { it.isNotEmpty() }.associate {
            decode(it.substringBefore('=')) to decode(it.substringAfter('=', ""))
        }
        return Request(parts[0], path, query, headers, input, length, remote, peer, peerCert)
    }

    private fun readLine(input: InputStream, deadline: Long): String? {
        val sb = StringBuilder()
        while (true) {
            if (System.nanoTime() > deadline) throw IOException("headers timed out")
            val c = input.read()
            if (c < 0) return if (sb.isEmpty()) null else sb.toString()
            if (c == '\n'.code) return sb.toString().trimEnd('\r')
            if (sb.length > 8192) throw IOException("line too long")
            sb.append(c.toChar())
        }
    }

    /** Content types worth compressing: HTML, text, JSON, JavaScript, SVG and XML. */
    private fun compressible(contentType: String): Boolean {
        val t = contentType.lowercase()
        return t.startsWith("text/") || t.contains("json") || t.contains("javascript") ||
            t.contains("svg") || t.contains("xml")
    }

    private fun gzipBytes(data: ByteArray): ByteArray {
        val out = java.io.ByteArrayOutputStream(data.size / 4 + 64)
        java.util.zip.GZIPOutputStream(out, 1 shl 14).use { it.write(data) }
        return out.toByteArray()
    }

    private fun write(client: Socket, r: Response, acceptEncoding: String) {
        val out = client.getOutputStream()
        val alreadyEncoded = r.headers.keys.any { it.equals("Content-Encoding", ignoreCase = true) }
        // Text (the ~900 KB dashboard page, its scripts and JSON) compresses about six times, so a
        // phone on Wi-Fi downloads ~150 KB instead of ~1 MB. Streams and chunked desktop links are
        // left untouched, and a response that already set Content-Encoding is never double-encoded.
        val gzip = r.stream == null && !r.chunked && !alreadyEncoded && r.body.size >= 1024 &&
            acceptEncoding.contains("gzip", ignoreCase = true) && compressible(r.contentType)
        val payload = if (gzip) gzipBytes(r.body) else r.body
        val head = StringBuilder()
            .append("HTTP/1.1 ").append(r.status).append(' ').append(reason(r.status)).append("\r\n")
            .append("Content-Type: ").append(r.contentType).append("\r\n")
        val length = if (r.stream != null) r.length else payload.size.toLong()
        if (r.chunked) head.append("Transfer-Encoding: chunked\r\n")
        if (length != null && !r.chunked) head.append("Content-Length: ").append(length).append("\r\n")
        if (gzip) head.append("Content-Encoding: gzip\r\n")
        if (gzip || compressible(r.contentType)) head.append("Vary: Accept-Encoding\r\n")
        head.append("Connection: close\r\n")
            .append("X-Content-Type-Options: nosniff\r\n")
        if ("Cache-Control" !in r.headers) head.append("Cache-Control: no-store\r\n")
        for ((k, v) in r.headers) head.append(k).append(": ").append(v).append("\r\n")
        head.append("\r\n")
        val buffered = BufferedOutputStream(out, 1 shl 16)
        // Preserve buffering for ordinary downloads and existing dashboard streams.
        if (r.streamAuthorized == null && !r.chunked) {
            buffered.write(head.toString().toByteArray())
            if (r.stream != null) r.stream.invoke(buffered) else buffered.write(payload)
            buffered.flush()
            return
        }
        // A socket write has no SO_TIMEOUT. Close stalled desktop writers from the lease thread.
        val writingSince = java.util.concurrent.atomic.AtomicLong(0)
        val lease = if (r.streamAuthorized != null) leases.scheduleWithFixedDelay({
            val since = writingSince.get()
            if (!runCatching { r.streamAuthorized.invoke() }.getOrDefault(false) ||
                since != 0L && System.nanoTime() - since > TimeUnit.SECONDS.toNanos(30)) runCatching { client.close() }
        }, 1, 1, TimeUnit.SECONDS) else null
        val sink = object : OutputStream() {
            override fun write(b: Int) = write(byteArrayOf(b.toByte()))
            override fun write(b: ByteArray, off: Int, len: Int) {
                if (len == 0) return
                writingSince.set(System.nanoTime())
                try {
                    if (r.chunked) buffered.write((len.toString(16) + "\r\n").toByteArray())
                    buffered.write(b, off, len)
                    if (r.chunked) buffered.write(byteArrayOf(13, 10))
                    buffered.flush()
                } finally { writingSince.set(0) }
            }
            override fun flush() = buffered.flush()
        }
        try {
            writingSince.set(System.nanoTime())
            buffered.write(head.toString().toByteArray()); buffered.flush()
            writingSince.set(0)
            if (r.stream != null) r.stream.invoke(sink) else sink.write(r.body)
            if (r.chunked) buffered.write("0\r\n\r\n".toByteArray())
            buffered.flush()
        } finally { lease?.cancel(false) }
    }

    private fun decode(s: String) = URLDecoder.decode(s, "UTF-8")

    /**
     * Path decoding keeps a literal '+' (URLDecoder alone turns it into a space, which breaks
     * every file whose name contains one, e.g. "report+final.txt"); only the query uses the
     * form-encoded '+' = space rule.
     */
    private fun decodePath(s: String) = URLDecoder.decode(s.replace("+", "%2B"), "UTF-8")

    private fun reason(status: Int) = when (status) {
        200 -> "OK"
        201 -> "Created"
        202 -> "Accepted"
        204 -> "No Content"
        206 -> "Partial Content"
        302 -> "Found"
        304 -> "Not Modified"
        400 -> "Bad Request"
        401 -> "Unauthorized"
        403 -> "Forbidden"
        404 -> "Not Found"
        405 -> "Method Not Allowed"
        409 -> "Conflict"
        413 -> "Payload Too Large"
        416 -> "Range Not Satisfiable"
        429 -> "Too Many Requests"
        502 -> "Bad Gateway"
        504 -> "Gateway Timeout"
        507 -> "Insufficient Storage"
        else -> if (status >= 500) "Server Error" else "Status"
    }

}

/** Largest body read into memory; bigger ones must be streamed with [Request.bodyTo]. */
private const val MAX_BODY = 1 shl 20

fun jsonArray(items: Iterable<Any>) = JSONArray().apply { items.forEach { put(it) } }

/**
 * Process-wide RED registry behind `GET /api/metrics`: every [Http] server (dashboard, cluster
 * port, loopback DoH) records into the same bounded structure at HTTP.serve's response choke
 * point. Memory is fixed by construction: at most one entry per [MetricsCore.ROUTE_CLASSES]
 * value (8), each holding 4 status-class counters, one counter per finite duration bucket, a
 * duration sum and a total — see the cardinality budget in [MetricsCore]. All updates are
 * atomic, so handler threads never lock against each other beyond map insertion.
 */
object HttpMetrics {
    private class Stats {
        val codes = ConcurrentHashMap<String, AtomicLong>()
        val buckets = AtomicLongArray(MetricsCore.HTTP_DURATION_BUCKETS.size)
        val sumNanos = AtomicLong(0)
        val count = AtomicLong(0)
    }

    private val byRoute = ConcurrentHashMap<String, Stats>()

    /** Records one served request by raw [path] (classified here, never stored raw). */
    fun record(path: String, status: Int, durationSeconds: Double) =
        recordRoute(MetricsCore.routeClass(path), status, durationSeconds)

    /** Records one served request by pre-classified [route] (clamped to the allowlist). */
    fun recordRoute(route: String, status: Int, durationSeconds: Double) {
        val stats = byRoute.computeIfAbsent(MetricsCore.clampRoute(route)) { Stats() }
        stats.codes.computeIfAbsent(MetricsCore.statusClass(status)) { AtomicLong(0) }.incrementAndGet()
        val secs = if (durationSeconds.isFinite() && durationSeconds > 0.0) durationSeconds else 0.0
        val bucket = MetricsCore.HTTP_DURATION_BUCKETS.indexOfFirst { secs <= it }
        if (bucket >= 0) stats.buckets.incrementAndGet(bucket)
        stats.sumNanos.addAndGet((secs * 1_000_000_000.0).toLong())
        stats.count.incrementAndGet()
    }

    /** A snapshot per observed route class, for [MetricsCore.histogramFamilies]. */
    fun snapshot(): List<MetricsCore.HttpRouteSnapshot> = byRoute.entries.map { (route, s) ->
        MetricsCore.HttpRouteSnapshot(
            route = route,
            countsByStatusClass = s.codes.mapValues { it.value.get() },
            bucketCounts = (0 until MetricsCore.HTTP_DURATION_BUCKETS.size).map { s.buckets.get(it) },
            sumSeconds = s.sumNanos.get() / 1_000_000_000.0,
            count = s.count.get(),
        )
    }

    /** Drops every recorded observation. For tests; never called in production. */
    fun reset() {
        byRoute.clear()
    }
}

