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
internal fun Dashboard.dashboardDelegateRoutes(r: Request, seg: List<String>, peer: Peer?, phoneControl: PhoneControl): Response? {
    return when {
        seg.firstOrNull() == "wol" -> wol.handle(r, seg.drop(1))
        seg.firstOrNull() == "mail" -> mail.handle(r, seg.drop(1))
        seg.firstOrNull() == "repeater" -> repeater.handle(r, seg.drop(1))
        else -> null
    }
}
