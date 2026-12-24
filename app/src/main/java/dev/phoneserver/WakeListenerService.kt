package dev.phoneserver

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.PowerManager
import org.json.JSONObject
import java.io.File
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.SocketTimeoutException
import java.util.Base64

/**
 * Permanent lightweight wake listener: a minimal foreground service in its
 * own process that listens on WakeProtocolCore.PORT for signed wake
 * datagrams from paired cluster phones and starts ServerService when one
 * verifies. It survives the dashboard UI being closed (the process and
 * foreground service keep running); it cannot survive force-stop, which
 * Android makes impossible for any component until the user reopens the
 * app — the status surface says so honestly instead of promising revival.
 * All protocol decisions live in WakeProtocolCore (pure, JVM-tested); this
 * service only owns the socket, the identity/peers loaded from the cluster
 * files, and the heartbeat status file the dashboard reads.
 */
class WakeListenerService : Service() {

    companion object {
        private const val PREFS = "wake_listener"
        private const val KEY_ENABLED = "enabled"
        private const val CHANNEL = "wake-listener"
        private const val NOTIF_ID = 4711

        fun enabled(ctx: Context): Boolean =
            ctx.getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(KEY_ENABLED, true)

        fun setEnabled(ctx: Context, on: Boolean) {
            ctx.getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_ENABLED, on).apply()
            if (on) ensure(ctx) else ctx.stopService(Intent(ctx, WakeListenerService::class.java))
        }

        private fun clusterDir(ctx: Context) = File(ctx.applicationContext.filesDir, "cluster")

        private fun peerFingerprints(ctx: Context): Set<String> = try {
            val dir = clusterDir(ctx)
            val identity = ClusterIdentity.load(dir)
            val stateFile = File(dir, "state.json")
            val state = ClusterState(
                if (stateFile.exists()) stateFile.readText() else "{}",
                identity.fingerprint)
            state.peers().map { it.fingerprint }.toSet()
        } catch (_: Exception) {
            emptySet()
        }

        /** Start the listener when enabled and at least one peer is paired. */
        fun ensure(ctx: Context) {
            if (!enabled(ctx.applicationContext)) return
            if (peerFingerprints(ctx.applicationContext).isEmpty()) return
            runCatching {
                ctx.applicationContext.startForegroundService(
                    Intent(ctx.applicationContext, WakeListenerService::class.java))
            }
        }

        fun statusJson(ctx: Context): JSONObject {
            val app = ctx.applicationContext
            val file = File(app.filesDir, "wake-listener-status.json")
            val saved = try {
                if (file.exists()) JSONObject(file.readText()) else JSONObject()
            } catch (_: Exception) {
                JSONObject()
            }
            val updatedAt = saved.optLong("updatedAt", 0)
            val running = updatedAt > 0 && System.currentTimeMillis() - updatedAt < 90_000
            val hasPeers = peerFingerprints(app).isNotEmpty()
            val batteryExempt = try {
                val pm = app.getSystemService(PowerManager::class.java)
                pm?.isIgnoringBatteryOptimizations(app.packageName) == true
            } catch (_: Exception) {
                false
            }
            val on = enabled(app)
            return JSONObject()
                .put("state", WakeProtocolCore.stateFor(running, on, hasPeers, batteryExempt))
                .put("port", WakeProtocolCore.PORT)
                .put("enabled", on)
                .put("hasPeers", hasPeers)
                .put("batteryExempt", batteryExempt)
                .put("lastWakeAt", saved.optLong("lastWakeAt", 0))
                .put("lastReject", saved.optString("lastReject"))
                .put("lastError", saved.optString("lastError"))
                .put("lastPath", saved.optString("lastPath"))
                .put("updatedAt", updatedAt)
        }

        /** A paired phone can also wake this phone with a signed SMS when there is no shared network. */
        const val ACTION_START_SERVER = "dev.phoneserver.wake.START_SERVER"

        /** A wake that arrived outside the UDP loop (signed SMS, local ADB) updates the same heartbeat. */
        fun noteExternalWake(ctx: Context, path: String) {
            val app = ctx.applicationContext
            val file = File(app.filesDir, "wake-listener-status.json")
            val prev = try {
                if (file.exists()) JSONObject(file.readText()) else JSONObject()
            } catch (_: Exception) {
                JSONObject()
            }
            val now = System.currentTimeMillis()
            val next = JSONObject()
                .put("updatedAt", now)
                .put("lastWakeAt", now)
                .put("lastReject", prev.optString("lastReject"))
                .put("lastError", prev.optString("lastError"))
                .put("lastPath", path)
            writeDurably(file, next.toString().toByteArray())
        }

        /** Records a refused external wake (e.g. an SMS from an unverified sender) for the status surface. */
        fun recordReject(ctx: Context, reason: String) {
            val app = ctx.applicationContext
            val file = File(app.filesDir, "wake-listener-status.json")
            val prev = try {
                if (file.exists()) JSONObject(file.readText()) else JSONObject()
            } catch (_: Exception) {
                JSONObject()
            }
            val next = JSONObject()
                .put("updatedAt", System.currentTimeMillis())
                .put("lastWakeAt", prev.optLong("lastWakeAt", 0))
                .put("lastReject", reason)
                .put("lastError", prev.optString("lastError"))
                .put("lastPath", prev.optString("lastPath"))
            writeDurably(file, next.toString().toByteArray())
        }
    }

    @Volatile private var socket: DatagramSocket? = null
    private val nonceSeen = linkedMapOf<String, Long>()
    @Volatile private var lastWakeAcceptedMs = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm?.createNotificationChannel(
            NotificationChannel(CHANNEL, "Cluster wake listener", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notif = Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle("Cluster wake listener")
            .setContentText("Listening for signed wake requests from paired phones")
            .setContentIntent(open)
            .setOngoing(true)
            .build()
        startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        Thread({ loop() }, "wake-listener").apply { isDaemon = true; start() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_START_SERVER) {
            // The receiver verified a signed SMS wake; start the server from this foreground
            // service so Android's background-start restriction does not block it.
            runCatching {
                applicationContext.startForegroundService(Intent(applicationContext, ServerService::class.java))
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        runCatching { socket?.close() }
        socket = null
        writeStatus(lastError = "stopped")
        super.onDestroy()
    }

    private fun lanNetworks(): List<Pair<ByteArray, ByteArray>> {
        val out = mutableListOf<Pair<ByteArray, ByteArray>>()
        try {
            for (iface in NetworkInterface.getNetworkInterfaces()) {
                if (!iface.isUp || iface.isLoopback) continue
                for (addr in iface.interfaceAddresses) {
                    val bytes = addr.address.address
                    if (bytes.size != 4) continue
                    val prefix = addr.networkPrefixLength.toInt().coerceIn(0, 32)
                    val mask = ByteArray(4) { i ->
                        val bits = (prefix - i * 8).coerceIn(0, 8)
                        if (bits <= 0) 0 else (0xFF shl (8 - bits)).toByte()
                    }
                    out.add(bytes to mask)
                }
            }
        } catch (_: Exception) {
        }
        return out
    }

    private fun writeStatus(lastWakeAt: Long? = null, lastReject: String? = null, lastError: String? = null,
                            lastPath: String? = null) {
        try {
            val file = File(filesDir, "wake-listener-status.json")
            val prev = try {
                if (file.exists()) JSONObject(file.readText()) else JSONObject()
            } catch (_: Exception) {
                JSONObject()
            }
            val now = System.currentTimeMillis()
            val next = JSONObject()
                .put("updatedAt", now)
                .put("lastWakeAt", lastWakeAt ?: prev.optLong("lastWakeAt", 0))
                .put("lastReject", lastReject ?: prev.optString("lastReject"))
                .put("lastError", lastError ?: prev.optString("lastError"))
                .put("lastPath", lastPath ?: prev.optString("lastPath"))
            writeDurably(file, next.toString().toByteArray())
        } catch (_: Exception) {
        }
    }

    private fun loop() {
        val sock = try {
            DatagramSocket(null).apply {
                reuseAddress = true
                bind(InetSocketAddress(WakeProtocolCore.PORT))
                soTimeout = 60_000
            }
        } catch (e: Exception) {
            Jobs.line("wake-listener: could not bind port ${WakeProtocolCore.PORT}: ${e.message}")
            writeStatus(lastError = "bind-failed")
            stopSelf()
            return
        }
        socket = sock
        writeStatus()
        val identity = ClusterIdentity.load(File(filesDir, "cluster"))
        while (true) {
            val buf = ByteArray(WakeProtocolCore.MAX_PACKET_BYTES)
            val packet = DatagramPacket(buf, buf.size)
            try {
                sock.receive(packet)
            } catch (_: SocketTimeoutException) {
                writeStatus()
                continue
            } catch (e: Exception) {
                if (sock.isClosed) return
                Jobs.line("wake-listener: receive failed: ${e.message}")
                continue
            }
            handle(identity, packet)
        }
    }

    private fun handle(identity: ClusterIdentity, packet: DatagramPacket) {
        val now = System.currentTimeMillis()
        val sourceIp = packet.address.address
        val peers = peerFingerprints(applicationContext)
        if (!WakeProtocolCore.inScope(sourceIp, lanNetworks())) {
            writeStatus(lastReject = "out-of-scope")
            Jobs.line("wake-listener: rejected (out-of-scope) from ${packet.address}")
            runCatching {
                Mcp.instance?.auditEvent("wake:unknown", "wake-listener", "wake.start-server",
                    JSONObject().put("result", "out-of-scope"), "out-of-scope")
            }
            return
        }
        val data = packet.data.copyOf(packet.length)
        // WakeProtocolCore.parseAndVerify adds an accepted nonce to the cache
        // it is given, so hand it a mutable copy and record the accepted
        // nonce (with its expiry) back into the timestamped map afterwards.
        var acceptedNonce: String? = null
        var acceptedExpiry = 0L
        val result = synchronized(nonceSeen) {
            val expired = nonceSeen.entries.filter { it.value < now }.map { it.key }
            expired.forEach { nonceSeen.remove(it) }
            val cache = nonceSeen.keys.toMutableSet()
            val r = WakeProtocolCore.parseAndVerify(data, now, peers, cache)
            r.request?.let { acceptedNonce = it.nonce; acceptedExpiry = it.expiresAtMs }
            r
        }
        val req = result.request
        if (!result.ok || req == null) {
            writeStatus(lastReject = result.reason ?: "rejected")
            Jobs.line("wake-listener: rejected (${result.reason}) from ${packet.address}")
            runCatching {
                Mcp.instance?.auditEvent("wake:" + req?.senderFingerprint?.take(12).orEmpty(), "wake-listener",
                    "wake.start-server", JSONObject().put("result", result.reason ?: "rejected"), result.reason)
            }
            return
        }
        acceptedNonce?.let { synchronized(nonceSeen) { nonceSeen[it] = acceptedExpiry } }
        if (!WakeProtocolCore.wakeAllowed(lastWakeAcceptedMs, now)) {
            writeStatus(lastReject = "rate-limited")
            Jobs.line("wake-listener: accepted wake rate-limited")
            return
        }
        lastWakeAcceptedMs = now
        // Verified signed wake from a paired phone: start the server service
        // (no-op if already running) and ack with our own signature.
        runCatching {
            applicationContext.startForegroundService(Intent(applicationContext, ServerService::class.java))
        }
        val ackExp = now + 60_000L
        val ackSig = WakeProtocolCore.signAck(identity.key, req.nonce, "started", ackExp)
        val ack = JSONObject()
            .put("v", 1)
            .put("nonce", req.nonce)
            .put("status", "started")
            .put("exp", ackExp)
            .put("cert", Base64.getEncoder().encodeToString(identity.cert.encoded))
            .put("sig", Base64.getEncoder().encodeToString(ackSig))
            .toString().toByteArray(Charsets.UTF_8)
        runCatching {
            socket?.send(DatagramPacket(ack, ack.size, packet.address, packet.port))
        }
        runCatching {
            Mcp.instance?.auditEvent("wake:" + req.senderFingerprint.take(12), "wake-listener",
                "wake.start-server", JSONObject().put("result", "started").put("nonce", req.nonce), null)
        }
        writeStatus(lastWakeAt = now, lastPath = "udp")
        Jobs.line("wake-listener: wake accepted from paired peer, server start requested")
    }
}
