package dev.phoneserver

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

// DASH-R2 structural split: moved verbatim from Dashboard.kt; behavior unchanged.
internal fun Dashboard.page(r: Request): Response {
    val etag = "\"${ctx.packageManager.getPackageInfo(ctx.packageName, 0).lastUpdateTime}\""
    val headers = SECURITY_HEADERS + mapOf("ETag" to etag, "Cache-Control" to "no-cache", "Vary" to "Accept-Encoding")
    if (r.headers["if-none-match"] == etag) return Response(304, ByteArray(0), "text/html; charset=utf-8", headers)
    val gzip = r.headers["accept-encoding"].orEmpty().contains("gzip")
    return Response(
        200, if (gzip) pageGzip else pageRaw, "text/html; charset=utf-8",
        if (gzip) headers + ("Content-Encoding" to "gzip") else headers,
    )
}

internal fun Dashboard.jsonWithEtag(r: Request, body: JSONObject): Response {
    val bytes = body.toString().toByteArray(Charsets.UTF_8)
    val etag = etagFor(bytes)
    val headers = mapOf("ETag" to etag, "Cache-Control" to "no-cache")
    if (r.method == "GET" && etagMatches(r.headers["if-none-match"], etag)) {
        return Response(304, ByteArray(0), "application/json", headers)
    }
    return Response(200, bytes, "application/json", headers)
}

internal fun Dashboard.bytesWithEtag(r: Request, bytes: ByteArray): Response {
    val etag = etagFor(bytes)
    val headers = mapOf("ETag" to etag, "Cache-Control" to "no-cache")
    if (r.method == "GET" && etagMatches(r.headers["if-none-match"], etag)) {
        return Response(304, ByteArray(0), "application/json", headers)
    }
    return Response(200, bytes, "application/json", headers)
}

internal fun Dashboard.vendor(r: Request): Response {
    val name = r.path.removePrefix("/vendor/")
    if (name !in VENDOR) return Response.error(404, "not found")
    val gz = vendorCache.getOrPut(name) {
        java.io.ByteArrayOutputStream().also { out ->
            java.util.zip.GZIPOutputStream(out).use { z -> ctx.assets.open("vendor/$name").use { it.copyTo(z) } }
        }.toByteArray()
    }
    val type = when { name.endsWith(".woff2") -> "font/woff2"; name.endsWith(".css") -> "text/css"; else -> "text/javascript" }
    val headers = mapOf("Cache-Control" to "max-age=2592000, immutable", "Vary" to "Accept-Encoding")
    return if (r.headers["accept-encoding"].orEmpty().contains("gzip")) Response(200, gz, type, headers + ("Content-Encoding" to "gzip"))
    else Response(200, ctx.assets.open("vendor/$name").use { it.readBytes() }, type, headers)
}

internal fun Dashboard.pngAsset(r: Request, directory: String, name: String): Response {
    if (!Regex("[a-z0-9-]+\\.png").matches(name)) return Response.error(404, "not found")
    val key = "$directory/$name"
    val headers = mapOf("Cache-Control" to "max-age=86400")
    pngEtagCache[key]?.let { etag ->
        if (etagMatches(r.headers["if-none-match"], etag)) {
            return Response(304, ByteArray(0), "image/png", headers + ("ETag" to etag))
        }
    }
    val bytes = try {
        ctx.assets.open("$directory/$name").use { it.readBytes() }
    } catch (_: java.io.IOException) {
        return Response.error(404, "not found")
    }
    val etag = pngEtagCache.getOrPut(key) { etagFor(bytes) }
    if (etagMatches(r.headers["if-none-match"], etag)) {
        return Response(304, ByteArray(0), "image/png", headers + ("ETag" to etag))
    }
    return Response(200, bytes, "image/png", headers + ("ETag" to etag))
}

internal fun Dashboard.i18nScriptResponse(r: Request): Response {
    val etag = "\"${ctx.packageManager.getPackageInfo(ctx.packageName, 0).lastUpdateTime}\""
    val headers = mapOf("ETag" to etag, "Cache-Control" to "no-cache", "Vary" to "Accept-Encoding")
    if (r.headers["if-none-match"] == etag) return Response(304, ByteArray(0), "text/javascript; charset=utf-8", headers)
    val gzip = r.headers["accept-encoding"].orEmpty().contains("gzip")
    return Response(
        200, if (gzip) i18nGzip else i18nScript, "text/javascript; charset=utf-8",
        if (gzip) headers + ("Content-Encoding" to "gzip") else headers,
    )
}

