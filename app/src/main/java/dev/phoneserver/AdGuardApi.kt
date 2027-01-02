package dev.phoneserver

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Base64
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.HttpsURLConnection

/**
 * Thin loopback client for the AdGuard Home admin API, used by the native AdGuard Home
 * dashboard routes (`/api/adguard/overview`, `/querylog`, `/filters`, ...).
 *
 * The admin password comes from AdGuard's own `.initial-password` file and is only ever sent
 * in the Basic authorization header. It is never logged, returned in JSON, or stored elsewhere.
 */
object AdGuardApi {
    data class Result(val code: Int, val text: String, val error: String?)

    private fun endpoint(ctx: Context): AdGuardEndpointCore.Endpoint? {
        val paths = Paths(ctx)
        val yaml = AdGuardTls.configText(ctx)
        return runCatching { AdGuardEndpointCore.resolve(yaml) }.getOrNull()
    }

    private fun password(ctx: Context): String {
        val paths = Paths(ctx)
        val file = File(paths.root, "alpine/var/lib/adguardhome/.initial-password")
        return runCatching { file.readText().trim() }.getOrDefault("")
    }

    /** Calls one AdGuard control API path; returns an honest error code/message on failure. */
    fun call(ctx: Context, method: String, path: String, body: String? = null): Result {
        if (AdGuardTls.configText(ctx).isBlank()) return Result(0, "", "not-installed")
        val pw = password(ctx)
        if (pw.isEmpty()) return Result(0, "", "no-password")
        val ep = endpoint(ctx) ?: return Result(0, "", "no-endpoint")
        var conn: HttpURLConnection? = null
        return try {
            val url = URL("${ep.baseUrl}$path")
            val http = url.openConnection() as HttpURLConnection
            conn = http
            http.requestMethod = method
            http.connectTimeout = 2000
            http.readTimeout = 3500
            http.setRequestProperty("Accept", "application/json")
            http.setRequestProperty("Authorization", "Basic " + Base64.getEncoder().encodeToString("admin:$pw".toByteArray()))
            val serverName = ep.serverName
            if (http is HttpsURLConnection && serverName != null) {
                http.hostnameVerifier = HostnameVerifier { _, session ->
                    HttpsURLConnection.getDefaultHostnameVerifier().verify(serverName, session)
                }
            }
            if (body != null) {
                http.doOutput = true
                http.setRequestProperty("Content-Type", "application/json")
                http.outputStream.use { it.write(body.toByteArray()) }
            }
            val code = http.responseCode
            val text = (if (code in 200..299) http.inputStream else http.errorStream)
                ?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code == 401) Result(code, text, "auth-unavailable")
            else if (code !in 200..299) Result(code, text, "http-$code")
            else Result(code, text, null)
        } catch (e: Exception) {
            Result(0, "", "unreachable: ${(e.message ?: e.javaClass.simpleName).take(120)}")
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    fun getJson(ctx: Context, path: String): Pair<JSONObject?, String?> {
        val r = call(ctx, "GET", path)
        if (r.error != null) return null to r.error
        val obj = runCatching { JSONObject(r.text) }.getOrNull()
        return if (obj == null) null to "unparseable" else obj to null
    }

    fun getArray(ctx: Context, path: String): Pair<JSONArray?, String?> {
        val r = call(ctx, "GET", path)
        if (r.error != null) return null to r.error
        val arr = runCatching { JSONArray(r.text) }.getOrNull()
        return if (arr == null) null to "unparseable" else arr to null
    }

    fun postJson(ctx: Context, path: String, body: JSONObject): Pair<JSONObject?, String?> {
        val r = call(ctx, "POST", path, body.toString())
        if (r.error != null) return null to r.error
        if (r.text.isBlank()) return JSONObject() to null
        val obj = runCatching { JSONObject(r.text) }.getOrNull()
        return if (obj == null) JSONObject() to null else obj to null
    }
}
