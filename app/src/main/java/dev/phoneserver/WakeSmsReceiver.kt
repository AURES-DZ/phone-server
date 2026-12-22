package dev.phoneserver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import org.json.JSONObject
import java.io.File

/**
 * Signed-SMS wake receiver (REQ-20261222-003). One of the fallback paths for a paired phone that
 * is not on the same Wi-Fi: the sender sends `PSW1|peerId|nonce|exp|signature` to the number the
 * owner saved, and this receiver verifies it against the sender's stored cluster certificate
 * before starting the server.
 *
 * The sender's phone number is never trusted. A message from any other number — or a stranger's
 * random SMS — either does not parse or fails the certificate-pinned signature check. Replays are
 * refused by a persisted nonce store because the listener and the receiver can run in different
 * processes; expired tokens are refused by [WakeSmsCore.verify]. Every refusal is named and
 * audit-logged, and nothing is started unless verification passed.
 *
 * Runs in the `:wake` process declared in the manifest so it shares the lightweight wake path.
 */
class WakeSmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val app = context.applicationContext
        val messages = try {
            Telephony.Sms.Intents.getMessagesFromIntent(intent)
        } catch (_: Exception) {
            null
        } ?: return
        val body = messages.joinToString("") { it.messageBody ?: "" }
        val token = WakeSmsCore.parse(body) ?: return
        val dir = File(app.filesDir, "cluster")
        val identity = try {
            ClusterIdentity.load(dir)
        } catch (_: Exception) {
            refuse(app, token.peerId, "identity-unavailable")
            return
        }
        val stateFile = File(dir, "state.json")
        val state = try {
            ClusterState(if (stateFile.exists()) stateFile.readText() else "{}", identity.fingerprint)
        } catch (_: Exception) {
            refuse(app, token.peerId, "state-unavailable")
            return
        }
        val peer = state.peer(token.peerId)
        if (peer == null) {
            refuse(app, token.peerId, "unknown-peer")
            return
        }
        val cert = peer.certDer
        if (cert == null) {
            // Older pairings may not have learned the certificate yet; the dashboard names this
            // reason and tells the owner how to learn it instead of accepting the SMS blindly.
            refuse(app, token.peerId, "peer-cert-unknown")
            return
        }
        val now = System.currentTimeMillis()
        val refusal = WakeSmsCore.verify(token, cert, peer.fingerprint, now)
        if (refusal != null) {
            refuse(app, token.peerId, refusal)
            return
        }
        val nonces = WakeNonceStore(File(app.filesDir, "wake-sms-nonces.json"))
        if (!nonces.accept(token.nonce, token.exp, now)) {
            refuse(app, token.peerId, "replay")
            return
        }
        // Verified signed wake from a paired phone: ask the listener to start the server. The
        // listener is a foreground service, so starting it (or delivering the action to it) is
        // allowed; the direct server start is kept as a fallback if the listener was killed.
        val asked = runCatching {
            app.startForegroundService(Intent(app, WakeListenerService::class.java)
                .setAction(WakeListenerService.ACTION_START_SERVER))
            true
        }.getOrDefault(false)
        if (!asked) {
            runCatching { app.startForegroundService(Intent(app, ServerService::class.java)) }
        }
        WakeListenerService.ensure(app)
        WakeListenerService.noteExternalWake(app, "sms")
        Jobs.line("wake-sms: accepted signed wake from ${peer.name}")
        audit(peer.id, "accepted", null)
    }

    private fun refuse(app: Context, peerId: String, reason: String) {
        Jobs.line("wake-sms: refused ($reason)")
        audit(peerId, reason, reason)
        runCatching {
            WakeListenerService.recordReject(app, reason)
        }
    }

    private fun audit(peerId: String, result: String, error: String?) {
        runCatching {
            Mcp.instance?.auditEvent("wake:${peerId.take(12)}", "wake-sms", "wake.start-server",
                JSONObject().put("result", result).put("path", "sms"), error)
        }
    }
}
