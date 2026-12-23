package dev.phoneserver

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.telephony.PhoneStateListener
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager

/**
 * Live call state for the status payload and the cluster (CLUSTERCALL-R1).
 *
 * Only the state is kept. The listener's number argument is deliberately ignored and
 * never stored, logged or sent. Without READ_PHONE_STATE (or on a device with no
 * telephony) the state stays `unknown` instead of crashing.
 */
object CallState {
    @Volatile private var state: String = CallStateCore.UNKNOWN
    private var manager: TelephonyManager? = null
    private var callback: Any? = null

    fun current(): String = state

    @SuppressLint("MissingPermission")
    fun start(ctx: Context) {
        if (manager != null) return
        val tm = ctx.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager ?: return
        manager = tm
        // An initial read costs nothing extra and avoids "unknown" until the first change.
        state = try { CallStateCore.fromCode(tm.callState) } catch (_: Exception) { CallStateCore.UNKNOWN }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val cb = object : TelephonyCallback(), TelephonyCallback.CallStateListener {
                    override fun onCallStateChanged(code: Int) { state = CallStateCore.fromCode(code) }
                }
                tm.registerTelephonyCallback(ctx.mainExecutor, cb)
                callback = cb
            } else {
                @Suppress("DEPRECATION")
                val listener = object : PhoneStateListener() {
                    @Deprecated("Deprecated in Java")
                    override fun onCallStateChanged(code: Int, number: String?) {
                        // The number is ignored on purpose: only the state is kept.
                        state = CallStateCore.fromCode(code)
                    }
                }
                @Suppress("DEPRECATION")
                tm.listen(listener, PhoneStateListener.LISTEN_CALL_STATE)
                callback = listener
            }
        } catch (_: Exception) {
            // No READ_PHONE_STATE or no telephony: stay honest at "unknown", never crash.
            state = CallStateCore.UNKNOWN
            callback = null
        }
    }

    fun stop() {
        val tm = manager ?: return
        try {
            when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && callback is TelephonyCallback ->
                    tm.unregisterTelephonyCallback(callback as TelephonyCallback)
                callback is PhoneStateListener ->
                    @Suppress("DEPRECATION") tm.listen(callback as PhoneStateListener, PhoneStateListener.LISTEN_NONE)
            }
        } catch (_: Exception) { /* stopping is best-effort */ }
        callback = null
        manager = null
        state = CallStateCore.UNKNOWN
    }
}
