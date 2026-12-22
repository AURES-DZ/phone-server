package dev.phoneserver

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.telephony.SmsManager
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.SocketTimeoutException
import java.security.SecureRandom

/**
 * Sender side of waking a paired phone (REQ-20261222-003). One call tries every path that can
 * work, in order, stopping at the first one that is *proved*:
 *
 * 1. **Signed UDP** on [WakeProtocolCore.PORT] to every known address of the peer. The listener
 *    answers with a certificate-pinned ack, so success is verified.
 * 2. **Wake-on-LAN** magic packet when the owner saved the phone's MAC (no acknowledgement, so
 *    reported as "sent").
 * 3. **Signed SMS** when a number is saved, verified on the target by [WakeSmsReceiver] against
 *    the sender's certificate (also unacknowledged).
 * 4. **Local ADB** (`am start`) when the bridge is connected — the only path a force-stopped app
 *    can still be reached by.
 *
 * The result names every attempt and its real reason; nothing is reported as success without a
 * proof, and [WakePathsCore.nextStep] says what the user can do about a refusal.
 */
object WakeClient {
    private const val ACK_TIMEOUT_MS = 4_000
    private const val ACTIVITY = "dev.phoneserver/.MainActivity"

    fun send(ctx: Context, peerId: String, prefer: String? = null): JSONObject {
        val app = ctx.applicationContext
        val dir = File(app.filesDir, "cluster")
        val identity = try {
            ClusterIdentity.load(dir)
        } catch (_: Exception) {
            return refused("identity-unavailable")
        }
        val stateFile = File(dir, "state.json")
        val state = try {
            ClusterState(if (stateFile.exists()) stateFile.readText() else "{}", identity.fingerprint)
        } catch (_: Exception) {
            return refused("state-unavailable")
        }
        val peer = state.peer(peerId) ?: return refused("unknown-peer")
        val target = WakeTargets(app).target(peerId)
        val adbAvailable = runCatching { LocalAdbBridge.ready(app) }.getOrDefault(false)
        val paths = WakePathsCore.plan(target, adbAvailable, prefer)
        val attempts = mutableListOf<WakePathsCore.Attempt>()
        for (path in paths) {
            val attempt = when (path) {
                WakePathsCore.UDP -> tryUdp(identity, peer)
                WakePathsCore.WOL -> tryWol(target)
                WakePathsCore.SMS -> trySms(app, identity, state, target)
                WakePathsCore.ADB -> tryAdb(app)
                else -> WakePathsCore.Attempt(path, WakePathsCore.FAILED, "unknown-path")
            }
            attempts += attempt
            if (attempt.state == WakePathsCore.VERIFIED) break
        }
        val out = WakePathsCore.summary(peer.name, attempts)
        out.put("peerId", peerId)
        attempts.firstOrNull { it.path == WakePathsCore.UDP && it.state == WakePathsCore.VERIFIED }?.let { udp ->
            // Keep the original route contract for callers that read the ack fields.
            out.put("ackStatus", "started").put("ackVerified", true)
            if (!udp.detail.isEmpty()) out.put("detail", udp.detail)
        }
        return out
    }

    private fun refused(reason: String): JSONObject = JSONObject()
        .put("ok", false).put("delivered", false).put("verified", false)
        .put("path", "").put("reason", reason)
        .put("nextStep", WakePathsCore.nextStep(reason))
        .put("forceStop", WakePathsCore.FORCE_STOP_NOTE)
        .put("attempts", JSONArray())

    private fun tryUdp(identity: ClusterIdentity, peer: Peer): WakePathsCore.Attempt {
        val addresses = peer.candidates().ifEmpty { listOf(peer.address).filter { it.isNotEmpty() } }
        if (addresses.isEmpty()) {
            return WakePathsCore.Attempt(WakePathsCore.UDP, WakePathsCore.FAILED, "peer-unreachable",
                "no saved address")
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
                val rtt = System.currentTimeMillis() - started
                return WakePathsCore.Attempt(WakePathsCore.UDP, WakePathsCore.VERIFIED, "",
                    "verified ack from $host in ${rtt}ms (${result.optString("ackStatus")})")
            }
            lastReason = result.optString("reason", lastReason)
        }
        return WakePathsCore.Attempt(WakePathsCore.UDP, WakePathsCore.FAILED, lastReason,
            "tried ${addresses.size} address(es)")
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

    private fun tryWol(target: WakePathsCore.Target): WakePathsCore.Attempt {
        if (!target.hasWol) return WakePathsCore.Attempt(WakePathsCore.WOL, WakePathsCore.FAILED, "wol-failed")
        val packet = try {
            WolCore.magicPacket(target.mac)
        } catch (_: Exception) {
            return WakePathsCore.Attempt(WakePathsCore.WOL, WakePathsCore.FAILED, "wol-failed")
        }
        val targets = if (target.broadcast.isNotEmpty()) {
            listOfNotNull(runCatching { InetAddress.getByName(target.broadcast) }.getOrNull())
        } else {
            (localBroadcasts() + listOfNotNull(runCatching { InetAddress.getByName("255.255.255.255") }.getOrNull()))
                .distinct()
        }
        var sent = 0
        runCatching {
            DatagramSocket().use { sock ->
                sock.broadcast = true
                for (t in targets) {
                    runCatching {
                        sock.send(DatagramPacket(packet, packet.size, t, target.port))
                        sent++
                    }
                }
            }
        }
        return if (sent > 0) {
            WakePathsCore.Attempt(WakePathsCore.WOL, WakePathsCore.SENT, "",
                WakePathsCore.wolDetail(sent, target.port))
        } else {
            WakePathsCore.Attempt(WakePathsCore.WOL, WakePathsCore.FAILED, "wol-failed")
        }
    }

    private fun trySms(
        app: Context, identity: ClusterIdentity, state: ClusterState, target: WakePathsCore.Target,
    ): WakePathsCore.Attempt {
        if (!target.hasSms) return WakePathsCore.Attempt(WakePathsCore.SMS, WakePathsCore.FAILED, "sms-failed")
        if (app.checkSelfPermission(Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) {
            return WakePathsCore.Attempt(WakePathsCore.SMS, WakePathsCore.FAILED, "sms-denied")
        }
        val nonce = WakeSmsCore.nonce()
        val exp = System.currentTimeMillis() + WakeSmsCore.MAX_AGE_MS
        val token = try {
            WakeSmsCore.build(identity.key, state.id, nonce, exp)
        } catch (_: Exception) {
            return WakePathsCore.Attempt(WakePathsCore.SMS, WakePathsCore.FAILED, "sms-failed")
        }
        return try {
            @Suppress("DEPRECATION")
            val sms = app.getSystemService(SmsManager::class.java) ?: SmsManager.getDefault()
            val parts = sms.divideMessage(token)
            sms.sendMultipartTextMessage(target.phone, null, parts, null, null)
            WakePathsCore.Attempt(WakePathsCore.SMS, WakePathsCore.SENT, "",
                "signed wake message sent to ${maskPhone(target.phone)} — no delivery acknowledgement")
        } catch (e: Exception) {
            WakePathsCore.Attempt(WakePathsCore.SMS, WakePathsCore.FAILED, "sms-failed",
                e.javaClass.simpleName)
        }
    }

    private fun tryAdb(app: Context): WakePathsCore.Attempt {
        val res = try {
            @Suppress("NAME_SHADOWING")
            LocalAdbBridge.exec(app, "am start -n $ACTIVITY")
        } catch (_: Exception) {
            null
        } ?: return WakePathsCore.Attempt(WakePathsCore.ADB, WakePathsCore.FAILED, "adb-unavailable")
        val out = res.output
        val started = out.contains("Starting:") || out.contains("Activity started")
        return if (started) {
            WakePathsCore.Attempt(WakePathsCore.ADB, WakePathsCore.VERIFIED, "", "activity started over local ADB")
        } else {
            WakePathsCore.Attempt(WakePathsCore.ADB, WakePathsCore.FAILED, "adb-unavailable", out.take(120))
        }
    }

    private fun maskPhone(phone: String) = "***" + phone.takeLast(3)

    private fun localBroadcasts(): List<InetAddress> = try {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback && !it.name.startsWith("rmnet") && !it.name.startsWith("tun") }
            .flatMap { it.interfaceAddresses }
            .filter { it.address is Inet4Address }
            .mapNotNull { it.broadcast }
            .distinct()
    } catch (_: Exception) {
        emptyList()
    }
}
