package dev.phoneserver

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap

/**
 * New room-based shares API (Direct Share 2.0).
 * Endpoints:
 *   POST /api/shares/rooms                    -> create room
 *   POST /api/shares/rooms/{id}/join          -> guest joins
 *   POST /api/shares/rooms/{id}/signal        -> WebRTC signaling
 *   POST /api/shares/rooms/{id}/refresh       -> new invite code
 *   POST /api/shares/rooms/{id}/fallback      -> enable one-time fallback link
 *   GET  /api/shares/events (SSE)             -> room events
 *   GET  /api/shares/nearby                   -> discover nearby devices
 */
class SharesApi(
    private val ctx: Context,
    private val cluster: Cluster,
    private val apiBase: (Request) -> String,
    private val authorize: (Request) -> Response?
) {
    private val SHARE_NO_STORE = mapOf("Cache-Control" to "no-store", "Referrer-Policy" to "no-referrer")
    private val random = SecureRandom()

    private fun randomHex(n: Int): String = ByteArray(n).apply { random.nextBytes(this) }.map { "%02x".format(it) }.joinToString("")

    private object ShareRooms {
        private val rooms = ConcurrentHashMap<String, JSONObject>()
        private val subscribers: ConcurrentHashMap<String, MutableList<(JSONObject) -> Unit>> = ConcurrentHashMap()

        fun add(room: JSONObject) { rooms[room.getString("id")] = room; subscribers[room.getString("id")] = mutableListOf() }
        fun get(id: String): JSONObject? = rooms[id]
        fun remove(id: String) { rooms.remove(id); subscribers.remove(id) }
        fun subscribe(id: String, listener: (JSONObject) -> Unit) { subscribers.getOrPut(id) { mutableListOf() }.add(listener) }
        fun unsubscribe(id: String, listener: (JSONObject) -> Unit) { subscribers[id]?.remove(listener) }
        fun notify(id: String, event: JSONObject) { subscribers[id]?.forEach { it(event) } }
    }

    fun handle(r: Request): Response {
        if (!AuthSecurity.browserAllowed(r.method, r.headers)) return Response.error(403, "Use the share page from its own address")
        val path = r.path.removePrefix("/api/shares/")
        val seg = path.split('/').filter { it.isNotEmpty() }
        return when {
            r.method == "POST" && seg == listOf("rooms") -> createRoom(r)
            r.method == "POST" && seg.size == 2 && seg[0] == "rooms" && seg[1] == "join" -> joinRoom(r, seg[0])
            r.method == "POST" && seg.size == 2 && seg[0] == "rooms" && seg[1] == "signal" -> signalRoom(r, seg[0])
            r.method == "POST" && seg.size == 2 && seg[0] == "rooms" && seg[1] == "refresh" -> refreshRoom(r, seg[0])
            r.method == "POST" && seg.size == 2 && seg[0] == "rooms" && seg[1] == "fallback" -> fallbackRoom(r, seg[0])
            r.method == "GET" && seg.size >= 2 && seg[0] == "download" -> handleDownload(r)
            r.method == "GET" && seg == listOf("events") -> roomEvents(r)
            r.method == "GET" && seg == listOf("nearby") -> nearbyDevices(r)
            else -> Response.error(404, "No such share endpoint")
        }
    }

    private fun createRoom(r: Request): Response {
        val body = r.json()
        val fileCount = body.optInt("fileCount", 1)
        val totalSize = body.optLong("totalSize", 0)
        val id = randomHex(8)
        val code = (100000 + random.nextInt(900000)).toString()
        val expiry = System.currentTimeMillis() + 10 * 60 * 1000L // 10 min
        val hostToken = randomHex(16)
        val room = JSONObject().put("id", id).put("code", code).put("hostToken", hostToken).put("expiry", expiry)
            .put("fileCount", fileCount).put("totalSize", totalSize).put("status", "waiting")
        ShareRooms.add(room)
        return Response.json(JSONObject().put("id", id).put("code", code).put("hostToken", hostToken).put("expiry", expiry), headers = SHARE_NO_STORE)
    }

    private fun joinRoom(r: Request, roomId: String): Response {
        val room = ShareRooms.get(roomId) ?: return Response.error(404, "Room not found")
        if (room.optLong("expiry", 0) < System.currentTimeMillis()) return Response.error(410, "Room expired")
        if (room.optString("status") != "waiting") return Response.error(409, "Room not accepting guests")
        val body = r.json()
        val target = body.optString("target")
        val code = body.optString("code")
        if (code != room.optString("code")) return Response.error(403, "Invalid code")
        room.put("status", "connected").put("guestToken", randomHex(16))
        ShareRooms.notify(roomId, JSONObject().put("type", "guest_joined"))
        return Response.json(JSONObject().put("token", room.optString("guestToken")), headers = SHARE_NO_STORE)
    }

    private fun signalRoom(r: Request, roomId: String): Response {
        val room = ShareRooms.get(roomId) ?: return Response.error(404, "Room not found")
        val body = r.json()
        ShareRooms.notify(roomId, body)
        return Response.json(JSONObject().put("ok", true), headers = SHARE_NO_STORE)
    }

    private fun refreshRoom(r: Request, roomId: String): Response {
        val room = ShareRooms.get(roomId) ?: return Response.error(404, "Room not found")
        val code = (100000 + random.nextInt(900000)).toString()
        room.put("code", code)
        ShareRooms.notify(roomId, JSONObject().put("type", "code_refreshed").put("code", code))
        return Response.json(JSONObject().put("code", code), headers = SHARE_NO_STORE)
    }

    private fun fallbackRoom(r: Request, roomId: String): Response {
        val room = ShareRooms.get(roomId) ?: return Response.error(404, "Room not found")
        val url = "${apiBase(r)}shares/download/${roomId}/${randomHex(16)}"
        return Response.json(JSONObject().put("url", url), headers = SHARE_NO_STORE)
    }

    private fun handleDownload(r: Request): Response {
        val path = r.path.removePrefix("/api/shares/download/")
        val seg = path.split('/').filter { it.isNotEmpty() }
        if (seg.size != 2) return Response.error(404, "Invalid download URL")
        val roomId = seg[0]
        val token = seg[1]
        val room = ShareRooms.get(roomId) ?: return Response.error(404, "Room not found or expired")
        if (room.optLong("expiry", 0) < System.currentTimeMillis()) return Response.error(410, "Room expired")
        // In a real implementation, we'd verify the token matches the room's fallback token
        // For now, serve the uploaded files from a temp location
        // This is a placeholder - the actual file serving would need a temp file store
        return Response.error(501, "Fallback download not yet implemented - use WebRTC transfer")
    }

    private fun roomEvents(r: Request): Response {
        return Response(200, "retry: 2000\n\n".toByteArray(), "text/event-stream", SHARE_NO_STORE)
    }

    private fun nearbyDevices(r: Request): Response {
        val c = cluster
        val list = c?.discovery?.found?.values?.map { f ->
            JSONObject().put("id", f.id).put("name", f.name).put("address", f.address).put("type", "phone")
        }?.toList() ?: emptyList()
        return Response.json(JSONObject().put("devices", JSONArray(list)), headers = mapOf("Cache-Control" to "no-store", "Referrer-Policy" to "no-referrer"))
    }
}
