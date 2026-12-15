package dev.phoneserver

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.security.SecureRandom

/**
 * Sender side of the permanent wake listener: a paired phone asks another
 * paired phone's listener (UDP [WakeProtocolCore.PORT]) to start its server.
 * The request is signed with this phone's cluster device key; the ack is
 * accepted only when its certificate fingerprint-pins to the peer we meant
 * to wake, its nonce echoes ours, and its signature verifies
 * ([WakeProtocolCore.parseAck]). Each known peer address is tried in turn
 * with a short timeout; the result names exactly what happened.
 */
object WakeClient {
    private const val ACK_TIMEOUT_MS = 4_000

    fun send(ctx: Context, peerId: String): JSONObject {
        val app = ctx.applicationContext
        val dir = File(app.filesDir, "cluster")
        val identity = try {
            ClusterIdentity.load(dir)
        } catch (e: Exception) {
            return JSONObject().put("ok", false).put("reason", "identity-unavailable")
        }
        val stateFile = File(dir, "state.json")
        val state = try {
            ClusterState(if (stateFile.exists()) stateFile.readText() else "{}", identity.fingerprint)
        } catch (_: Exception) {
            return JSONObject().put("ok", false).put("reason", "state-unavailable")
        }
        val peer = state.peer(peerId)
            ?: return JSONObject().put("ok", false).put("reason", "unknown-peer")
        val addresses = peer.candidates().ifEmpty { listOf(peer.address).filter { it.isNotEmpty() } }
        if (addresses.isEmpty()) {
            return JSONObject().put("ok", false).put("reason", "peer-unreachable").put("peer", peer.name)
        }
        val nonce = ByteArray(16).also(SecureRandom()::nextBytes).joinToString("") { "%02x".format(it) }
        val packet = WakeProtocolCore.buildPacket(
            identity.key, identity.cert.encoded, identity.fingerprint, nonce,
            System.currentTimeMillis() + WakeProtocolCore.EXPIRY_MS)
        var lastReason = "no-answer"
        for (host in addresses) {
            val started = System.currentTimeMillis()
            val result = trySend(host, packet, nonce, peer.fingerprint)
            if (result.optBoolean("ok")) {
                return result.put("peer", peer.name).put("address", host)
                    .put("rttMs", System.currentTimeMillis() - started)
            }
            lastReason = result.optString("reason", lastReason)
        }
        return JSONObject().put("ok", false).put("reason", lastReason).put("peer", peer.name)
            .put("tried", addresses.size)
    }

    private fun trySend(host: String, packet: ByteArray, nonce: String, expectedFingerprint: String): JSONObject {
        val addr = try {
            InetAddress.getByName(host)
        } catch (_: Exception) {
            return JSONObject().put("ok", false).put("reason", "unresolvable-address")
        }
        DatagramSocket().use { sock ->
            sock.soTimeout = ACK_TIMEOUT_MS
            sock.connect(InetSocketAddress(addr, WakeProtocolCore.PORT))
            sock.send(DatagramPacket(packet, packet.size))
            val buf = ByteArray(WakeProtocolCore.MAX_PACKET_BYTES)
            val reply = DatagramPacket(buf, buf.size)
            try {
                sock.receive(reply)
            } catch (_: SocketTimeoutException) {
                return JSONObject().put("ok", false).put("reason", "no-answer")
            }
            val data = reply.data.copyOf(reply.length)
            val ack = WakeProtocolCore.parseAck(data, nonce, expectedFingerprint, System.currentTimeMillis())
            if (!ack.verified) {
                return JSONObject().put("ok", false).put("reason", ack.reason ?: "ack-refused")
            }
            return JSONObject().put("ok", true).put("ackStatus", ack.status).put("ackVerified", true)
        }
    }
}
