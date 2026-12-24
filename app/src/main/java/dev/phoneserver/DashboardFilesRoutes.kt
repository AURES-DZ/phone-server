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
internal fun Dashboard.cameraPermission() =
    ctx.checkSelfPermission(android.Manifest.permission.CAMERA) == android.content.pm.PackageManager.PERMISSION_GRANTED

internal fun Dashboard.microphonePermission() =
    ctx.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED

internal fun Dashboard.cameraRoute(r: Request, seg: List<String>): Response {
    if (!cfg.cameraEnabled) return Response.error(409, "Enable the IPCam module first")
    val service = CameraService.instance
    val dir = CameraService.directory(ctx)
    if (r.method == "GET" && seg.isEmpty()) {
        val state = service?.request("status")?.let {
            if (it.status == 200) JSONObject(String(it.body)) else null
        } ?: JSONObject().put("armed", false)
        state.put("cameraPermission", cameraPermission())
        state.put("microphonePermission", microphonePermission())
        if (service == null) state.put("reason", if (!cameraPermission())
            "Camera permission is missing. Allow Camera for Phone Server in Android Settings → Apps → Phone Server → Permissions."
        else "IPCam is on but the camera service is not armed. Turn IPCam off and on, or open Phone Server on the phone.")
        state.put("cameras", jsonArray(CameraService.cameras(ctx)))
        val preferences = CameraPreferences(ctx)
        state.put("storage", JSONObject().put("quotaMb", preferences.quotaMb)
            .put("usedBytes", CaptureStore(dir) { preferences.quotaMb * 1024L * 1024 }.used())
            .put("freeBytes", dir.usableSpace))
        state.put("files", jsonArray(dir.listFiles().orEmpty()
            .filter { it.isFile && it.extension in setOf("jpg", "mp4", "wav") }
            .sortedByDescending { it.name }.take(100).map {
                JSONObject().put("name", it.name).put("bytes", it.length())
            }))
        return Response.json(state)
    }
    if (r.method == "GET" && seg == listOf("audio")) {
        return service?.let { Response.json(it.audio(r.query["after"]?.toLongOrNull() ?: 0)) }
            ?: Response.error(409, "Enable IPCam access in the phone app")
    }
    if (r.method == "GET" && seg.size == 2 && seg[0] == "files") {
        val name = seg[1]
        if (!Regex("[0-9]+-[0-9a-f-]+\\.(jpg|mp4|wav)").matches(name)) return Response.error(404, "No such capture")
        val file = java.io.File(dir, name)
        if (!file.isFile) return Response.error(404, "No such capture")
        return files.download(r, file)
    }
    if (r.method == "DELETE" && seg.size == 2 && seg[0] == "files") {
        val name = seg[1]
        if (!Regex("[0-9]+-[0-9a-f-]+\\.(jpg|mp4|wav)").matches(name)) return Response.error(404, "No such capture")
        val file = java.io.File(dir, name)
        if (!file.isFile) return Response.error(404, "No such capture")
        if (file.delete()) {
            Jobs.line("Deleted camera capture $name")
            return Response.json(JSONObject().put("deleted", name))
        }
        return Response.error(500, "Could not delete $name")
    }
    if (r.method == "GET" && seg == listOf("live", "frame")) {
        val live = service ?: return Response.error(409, "Enable IPCam access in the phone app")
        val (seq, jpeg) = live.nextFrame(r.query["after"]?.toLongOrNull() ?: -1) ?: return Response(204, byteArrayOf())
        return Response(200, jpeg, "image/jpeg", mapOf("X-Frame" to seq.toString(), "Cache-Control" to "no-store"))
    }
    if (r.method == "POST" && seg == listOf("settings") && service == null) {
        return try {
            val body = r.json()
            val id = body.getString("id")
            require(id in ctx.getSystemService(android.hardware.camera2.CameraManager::class.java).cameraIdList) { "Unknown camera" }
            CameraPreferences(ctx).save(id, body)
            Response.json(JSONObject().put("saved", true))
        } catch (e: Exception) { Response.error(400, e.message ?: "Invalid camera settings") }
    }
    if (r.method == "POST" && seg == listOf("storage") && service == null) {
        return try {
            val preferences = CameraPreferences(ctx)
            val quota = r.json().getInt("quotaMb")
            require(quota in 128..102400) { "Storage must be between 128 and 102400 MB" }
            val store = CaptureStore(dir) { preferences.quotaMb * 1024L * 1024 }
            check(store.activeBytes() <= quota * 1024L * 1024) { "Incomplete captures occupy more than the requested quota" }
            preferences.quotaMb = quota
            check(store.reserve(0)) { "Could not free enough capture storage" }
            Response.json(JSONObject().put("saved", true))
        } catch (e: Exception) { Response.error(400, e.message ?: "Invalid storage settings") }
    }
    if (r.method == "POST" && seg.joinToString("/") in setOf("photo", "record", "stop", "torch", "live/start", "live/stop", "microphone/start", "microphone/stop", "announce", "talk", "settings", "storage", "monitor/start", "monitor/stop")) {
        return service?.request(seg.joinToString("/"), r.json())
            ?: Response.error(409, "Enable IPCam camera and microphone access in the phone app first")
    }
    return Response.error(404, "No such IPCam endpoint")
}

internal fun Dashboard.vaultRoute(r: Request, seg: List<String>): Response = when {
    r.method == "GET" && seg.isEmpty() -> Response.json(JSONObject().put("entries", JSONArray(vault.entries())))
    r.method == "GET" && seg == listOf("count") -> Response.json(JSONObject().put("count", vault.count))
    r.method == "POST" && seg == listOf("entries") -> {
        val body = r.json()
        val id = body.optString("id").takeIf { it.isNotBlank() } ?: return Response.error(400, "Missing id")
        val module = body.optString("module")
        val label = body.optString("label")
        val username = body.optString("username")
        val password = body.optString("password").takeIf { it.isNotBlank() } ?: return Response.error(400, "Missing password")
        vault.set(id, module, label, username, password)
        Response.json(JSONObject().put("saved", true))
    }
    r.method == "DELETE" && seg.size == 1 && seg[0] == "entries" -> {
        val body = r.json()
        val id = body.optString("id").takeIf { it.isNotBlank() } ?: return Response.error(400, "Missing id")
        vault.delete(id)
        Response.json(JSONObject().put("deleted", true))
    }
    r.method == "POST" && seg == listOf("reveal") -> {
        val body = r.json()
        val id = body.optString("id").takeIf { it.isNotBlank() } ?: return Response.error(400, "Missing id")
        val password = vault.reveal(id) ?: return Response.error(404, "Entry not found")
        Response.json(JSONObject().put("password", password))
    }
    else -> Response.error(404, "No such vault endpoint")
}

internal fun Dashboard.dashboardFilesRoutes(r: Request, seg: List<String>, peer: Peer?, phoneControl: PhoneControl): Response? {
    return when {
        seg.firstOrNull() == "camera" -> cameraRoute(r, seg.drop(1))
        seg.firstOrNull() == "vault" -> vaultRoute(r, seg.drop(1))
        // Status/overview bytes are frozen for AGGREGATE_CACHE_WINDOW_MS (see the cache
        // fields by modules()): overlapping polls collapse into one Device/package
        // rebuild per window, and any writing POST clears the freeze first. The frozen
        // bytes also carry a content-hash ETag (bytesWithEtag): a poll landing inside
        // the same freeze can 304; across windows volatile fields change the tag.
        seg.firstOrNull() == "db" -> databases.handle(r, seg.drop(1).filter { it.isNotEmpty() })
        seg.firstOrNull() == "docs" -> databases.handleDocs(r, seg.drop(1).filter { it.isNotEmpty() })
        seg[0] == "files" -> files.handle(r, seg.drop(1).filter { it.isNotEmpty() })
        r.method == "GET" && seg == listOf("terminal") ->
            if (peer != null) Terminal.open(r, ServerService.running, fromPeer = true) { cluster.state.byFingerprint(r.peer) != null }
            else Terminal.open(r, ServerService.running) { sessionValid(r) }
        seg[0] == "ssh" -> ssh.handle(r, seg.drop(1))
        else -> null
    }
}
