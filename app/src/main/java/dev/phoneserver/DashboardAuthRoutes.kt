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
internal fun Dashboard.sessionValid(r: Request) = synchronized(auth) {
    localRequest(r) || (auth.session(r.cookie(COOKIE)) || auth.session(r.cookie(LEGACY_COOKIE))) ||
        AuthSecurity.bearer(r.headers)?.let { passwordMatches(it) } == true
}

internal fun Dashboard.localRequest(r: Request) = r.internal

internal fun Dashboard.login(r: Request): Response = synchronized(auth) {
    val body = r.json()
    val password = body.optString("password")
    val result = auth.password(r.client) { passwordMatches(password) }
    if (!result.accepted) return@synchronized authError(result)
    // "Keep me signed in": persistent cookie for the chosen duration (Settings default,
    // clamped 1h–30d); without it the cookie dies with the browser session while the
    // server-side expiry still follows the same chosen/default duration.
    val remember = body.optBoolean("remember", false)
    val hours = body.optInt("durationHours", cfg.sessionTimeoutHours).coerceIn(1, 720)
    newSession(r, ttlMs = hours * 3600_000L, persistent = remember)
}

internal fun Dashboard.newSession(r: Request, ttlMs: Long = cfg.sessionTimeoutHours * 3600_000L, persistent: Boolean = true): Response {
    val token = auth.newSession(ttlMs)
    val maxAge = if (persistent) "; Max-Age=${ttlMs.coerceIn(1L, AuthSecurity.MAX_SESSION_MS) / 1000}" else ""
    return Response.json(
        JSONObject().put("ok", true),
        headers = mapOf("Set-Cookie" to "$COOKIE=$token$maxAge; Path=/; HttpOnly; SameSite=Strict" +
            if (AuthSecurity.secureCookie(r.headers)) "; Secure" else ""),
    )
}

internal fun Dashboard.authorized(r: Request): Response? = synchronized(auth) {
    if (localRequest(r)) return null
    if (auth.session(r.cookie(COOKIE)) || auth.session(r.cookie(LEGACY_COOKIE))) return null
    val bearer = AuthSecurity.bearer(r.headers) ?: return Response.error(401, "log in first")
    val result = auth.password(r.client) { passwordMatches(bearer) }
    if (result.accepted) null else authError(result)
}

internal fun Dashboard.authError(result: AuthSecurity.Result, status: Int = 401): Response = if (result.retrySeconds > 0) {
    Response.json(JSONObject().put("error", "Too many password attempts. Try again in ${result.retrySeconds} seconds.")
        .put("retryAfter", result.retrySeconds), 429, mapOf("Retry-After" to result.retrySeconds.toString()))
} else Response.error(status, "Incorrect password")

internal fun Dashboard.passwordMatches(given: String) = cfg.dashboardPassword.let { pw ->
    pw.isNotEmpty() && MessageDigest.isEqual(given.toByteArray(), pw.toByteArray())
}

internal fun Dashboard.apiBase(r: Request): String {
    val scheme = if (r.headers["x-forwarded-proto"]?.startsWith("https") == true) "https" else "http"
    val host = r.headers["host"] ?: "localhost:8800"
    return "$scheme://$host"
}

internal fun Dashboard.dashboardAuthRoutes(r: Request, seg: List<String>, peer: Peer?, phoneControl: PhoneControl): Response? {
    return when {
        r.method == "POST" && seg == listOf("logout") -> {
            auth.logout(r.cookie(COOKIE)); auth.logout(r.cookie(LEGACY_COOKIE))
            Response.json(JSONObject().put("ok", true), headers = mapOf("Set-Cookie" to "$COOKIE=; Max-Age=0; Path=/; HttpOnly; SameSite=Strict"))
        }
        else -> null
    }
}
