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
internal fun Dashboard.dashboardNotifyRoutes(r: Request, seg: List<String>, peer: Peer?, phoneControl: PhoneControl): Response? {
    return when {
        seg.firstOrNull() == "notify" -> notify.api(r, seg.drop(1))
        seg.firstOrNull() == "alerts" -> alerts.api(r, seg.drop(1))
        seg.firstOrNull() == "notifications" -> notificationInbox.handle(r, seg.drop(1))
        r.method == "GET" && seg == listOf("telemetry", "alerts") ->
            Response.json(JSONObject().put("alerts", TelemetryService.alertsJson(ctx, r.query["since"]?.toLongOrNull() ?: 0L)))
        r.method == "POST" && seg == listOf("phone", "apps", "notifications") -> {
            val body = r.json()
            val ok = phoneControl.openAppNotifications(body.getString("package"))
            Response.json(JSONObject().put("ok", ok).put("message", if (ok) "Opened" else "Failed"))
        }
        r.method == "GET" && seg == listOf("services-protection") -> Response.json(servicesProtectionJson())
        r.method == "PUT" && seg == listOf("services-protection") -> saveServicesProtection(r)
        r.method == "GET" && seg == listOf("notify-policies") -> Response.json(notifyPoliciesJson())
        r.method == "PUT" && seg == listOf("notify-policies") -> saveNotifyPolicies(r)
        else -> null
    }
}
