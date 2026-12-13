package dev.phoneserver

import android.content.Context
import android.content.pm.PackageManager
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.InetAddress

/**
 * The phone's live IP sockets, read straight from the kernel's /proc/net tables. Android does not
 * offer a public socket-listing API, so this is the same source `ss` and `netstat` use. It needs no
 * root: the table is world-readable, and each row carries the owning uid, which [ConnectionTable.app]
 * maps back to an installed package.
 *
 * This is a read-only view. Blocking an address is done by the existing [Firewall] rules; the table
 * shows what is connected right now so a rule can be aimed at the right peer.
 */
class ConnectionTable(private val ctx: Context) {
    private val pm: PackageManager = ctx.packageManager
    private val appCache = HashMap<Int, String>()

    /** One kernel row; [rawRemote] keeps the packed form so firewall matching can reuse it. */
    data class Row(
        val proto: String,
        val local: String,
        val remote: String,
        val localPort: Int,
        val remotePort: Int,
        val state: String,
        val uid: Int,
        val inode: String,
        val listening: Boolean,
    ) {
        fun json(app: String) = JSONObject()
            .put("proto", proto).put("local", local).put("remote", remote)
            .put("localPort", localPort).put("remotePort", remotePort)
            .put("state", state).put("uid", uid).put("app", app)
            .put("listening", listening).put("inode", inode)
    }

    /** Every TCP and UDP socket the kernel will show us, listening ones included. */
    fun rows(): List<Row> {
        val out = ArrayList<Row>()
        for ((file, proto) in listOf(
            "tcp" to "tcp", "tcp6" to "tcp6", "udp" to "udp", "udp6" to "udp6",
        )) {
            val f = File("/proc/net/$file")
            if (!f.canRead()) continue
            runCatching { f.readLines() }.getOrDefault(emptyList()).drop(1).forEach { line ->
                parse(line, proto)?.let { out.add(it) }
            }
        }
        return out
    }

    fun json(limit: Int = 250): JSONObject {
        val all = rows()
        val active = all.filter { !it.listening }
        return JSONObject()
            .put("supported", File("/proc/net/tcp").canRead())
            .put("total", all.size)
            .put("listening", all.count { it.listening })
            .put("established", active.count { it.state == "ESTABLISHED" })
            .put("connections", JSONArray(all
                .sortedWith(compareBy({ it.listening }, { it.proto }, { it.localPort }))
                .take(limit.coerceIn(1, 1000))
                .map { it.json(app(it.uid)) }))
    }

    /** "com.example.app" for a uid, or the uid's name when it is a system user. */
    fun app(uid: Int): String = appCache.getOrPut(uid) {
        runCatching {
            val packages = pm.getPackagesForUid(uid)
            if (packages.isNullOrEmpty()) "uid $uid"
            else packages.joinToString(", ") { pkg ->
                runCatching { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() }
                    .getOrDefault(pkg)
            }
        }.getOrDefault("uid $uid")
    }

    private fun parse(line: String, proto: String): Row? {
        // sl local rem st tx:rx tr:when retrnsmt uid timeout inode
        val f = line.trim().split(Regex("\\s+"))
        if (f.size < 10) return null
        val (localIp, localPort) = endpoint(f[1]) ?: return null
        val (remoteIp, remotePort) = endpoint(f[2]) ?: return null
        val code = f[3].toIntOrNull(16) ?: return null
        val uid = f[7].toIntOrNull() ?: -1
        val inode = f[9]
        val listening = proto.startsWith("tcp") && code == 0x0A
        return Row(
            proto = proto,
            local = localIp,
            remote = remoteIp,
            localPort = localPort,
            remotePort = remotePort,
            state = stateName(proto, code),
            uid = uid,
            inode = inode,
            listening = listening,
        )
    }

    /** "0100007F:1F90" or a 32-hex-digit IPv6 address plus port, both little-endian words. */
    private fun endpoint(raw: String): Pair<String, Int>? {
        val colon = raw.lastIndexOf(':')
        if (colon <= 0) return null
        val hex = raw.substring(0, colon)
        val port = raw.substring(colon + 1).toIntOrNull(16) ?: return null
        val bytes = when (hex.length) {
            8 -> ByteArray(4) { i -> hex.substring(i * 2, i * 2 + 2).toInt(16).toByte() }.reversedArray()
            32 -> {
                // IPv6 is stored as four 32-bit words, each in host (little-endian) order.
                val b = ByteArray(16)
                for (w in 0 until 4) for (i in 0 until 4) {
                    b[w * 4 + i] = hex.substring(w * 8 + i * 2, w * 8 + i * 2 + 2).toInt(16).toByte()
                }
                ByteArray(16) { i ->
                    val w = i / 4
                    b[w * 4 + (3 - i % 4)]
                }
            }
            else -> return null
        }
        val address = runCatching { InetAddress.getByAddress(bytes).hostAddress ?: "" }.getOrDefault("")
        return address to port
    }

    private fun stateName(proto: String, code: Int): String = if (proto.startsWith("tcp")) when (code) {
        0x01 -> "ESTABLISHED"
        0x02 -> "SYN_SENT"
        0x03 -> "SYN_RECV"
        0x04 -> "FIN_WAIT1"
        0x05 -> "FIN_WAIT2"
        0x06 -> "TIME_WAIT"
        0x07 -> "CLOSE"
        0x08 -> "CLOSE_WAIT"
        0x09 -> "LAST_ACK"
        0x0A -> "LISTEN"
        0x0B -> "CLOSING"
        else -> "0x%02X".format(code)
    } else when (code) {
        0x01 -> "ESTABLISHED"
        0x07 -> "CLOSE"
        else -> "0x%02X".format(code)
    }
}
