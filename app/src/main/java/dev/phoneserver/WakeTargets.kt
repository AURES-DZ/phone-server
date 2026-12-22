package dev.phoneserver

import android.content.Context
import org.json.JSONObject
import java.io.File

/**
 * Per-phone wake settings (REQ-20261222-003): the Wi-Fi MAC for Wake-on-LAN, the number for the
 * signed SMS wake, and an optional broadcast address/port. Kept beside the cluster state in
 * `wake-targets.json`, keyed by peer id, so removing a phone from the cluster leaves nothing
 * behind that could wake it. Every value is validated by [WakePathsCore] before it is saved;
 * a bad MAC or number is refused with the reason, never stored as-is.
 */
class WakeTargets(ctx: Context) {
    private val file = File(ctx.applicationContext.filesDir, "wake-targets.json")

    @Synchronized
    fun all(): JSONObject = try {
        if (file.exists()) JSONObject(file.readText()) else JSONObject()
    } catch (_: Exception) {
        JSONObject()
    }

    fun get(peerId: String): JSONObject = all().optJSONObject(peerId) ?: JSONObject()

    fun target(peerId: String): WakePathsCore.Target = WakePathsCore.target(get(peerId))

    /** Saved settings for every phone that has any, with the peer's name for the UI. */
    fun report(cluster: Cluster): JSONObject {
        val out = JSONObject()
        val saved = all()
        for (id in saved.keys()) {
            val t = WakePathsCore.target(saved.optJSONObject(id))
            val peer = cluster.state.peer(id)
            out.put(id, t.toJson()
                .put("name", peer?.name ?: "")
                .put("paired", peer != null)
                .put("certKnown", peer?.certDer != null))
        }
        return out
    }

    @Synchronized
    fun save(peerId: String, body: JSONObject): Result<JSONObject> {
        if (!Peer.ID.matches(peerId)) return Result.failure(IllegalArgumentException("Unknown phone"))
        val macRaw = body.optString("mac").trim()
        val phoneRaw = body.optString("phone").trim()
        val mac = if (macRaw.isEmpty()) "" else
            WolCore.parseMac(macRaw) ?: return Result.failure(
                IllegalArgumentException("The MAC address should look like 3c:7c:3f:12:34:56"))
        val phone = if (phoneRaw.isEmpty()) "" else
            WakePathsCore.normalizePhone(phoneRaw) ?: return Result.failure(
                IllegalArgumentException("Enter the number with its country code, like +213555123456"))
        val broadcast = body.optString("broadcast").trim()
        if (broadcast.isNotEmpty() && !WolCore.validIpv4(broadcast)) return Result.failure(
            IllegalArgumentException("The broadcast address should look like 192.168.1.255"))
        val port = body.optInt("port", 9)
        if (port !in 1..65535) return Result.failure(
            IllegalArgumentException("The port should be between 1 and 65535"))
        val next = JSONObject()
            .put("mac", mac).put("phone", phone).put("broadcast", broadcast).put("port", port)
            .put("updatedAt", System.currentTimeMillis())
        val everything = all().put(peerId, next)
        if (!writeDurably(file, everything.toString().toByteArray())) {
            return Result.failure(IllegalStateException("Could not save the wake settings"))
        }
        return Result.success(next)
    }

    @Synchronized
    fun remove(peerId: String) {
        val everything = all()
        if (!everything.has(peerId)) return
        everything.remove(peerId)
        writeDurably(file, everything.toString().toByteArray())
    }
}
