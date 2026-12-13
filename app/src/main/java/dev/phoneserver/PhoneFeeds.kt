package dev.phoneserver

import android.app.Activity
import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.CallLog
import android.provider.ContactsContract
import android.provider.Settings
import android.provider.Telephony
import android.telephony.SmsManager
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The phone's own inbox: notifications posted by other apps, recent SMS and the call log, read
 * through Android's public APIs and shown on the dashboard. Nothing is uploaded anywhere; the
 * list lives in memory and disappears when the app process restarts.
 *
 * Notification access is a special access ("Notification access" in Android settings), not a
 * runtime permission, so [PhoneNotificationService] must be declared in the manifest with
 * BIND_NOTIFICATION_LISTENER_SERVICE before Android will list Phone Server on that screen.
 */
class PhoneFeeds(private val ctx: Context) {
    data class Notice(
        val key: String,
        val packageName: String,
        val app: String,
        val title: String,
        val text: String,
        val time: Long,
        val ongoing: Boolean,
        val category: String,
        val silent: Boolean,
    ) {
        fun json(): JSONObject = JSONObject()
            .put("key", key).put("package", packageName).put("app", app)
            .put("title", title).put("text", text).put("time", time)
            .put("ongoing", ongoing).put("category", category).put("silent", silent)
    }

    companion object {
        private const val MAX_NOTICES = 250
        private val notices = CopyOnWriteArrayList<Notice>()

        @Volatile var listenerConnected = false
            private set

        @Volatile private var service: PhoneNotificationService? = null

        fun connected(connected: Boolean) { listenerConnected = connected }

        fun attach(service: PhoneNotificationService?) { this.service = service }

        fun add(notice: Notice) {
            notices.removeAll { it.key == notice.key }
            notices.add(0, notice)
            while (notices.size > MAX_NOTICES) notices.removeAt(notices.size - 1)
        }

        fun remove(key: String) { notices.removeAll { it.key == key } }

        fun list(): List<Notice> = notices.toList()

        fun clear() = notices.clear()

        fun dismiss(key: String): Boolean {
            val target = notices.firstOrNull { it.key == key } ?: return false
            val ok = runCatching { service?.cancelNotification(target.key); true }.getOrDefault(false)
            notices.removeAll { it.key == key }
            return ok
        }

        fun dismissAll(): Int {
            val keys = notices.map { it.key }
            runCatching { service?.cancelAllNotifications() }
            notices.clear()
            return keys.size
        }
    }

    private fun granted(permission: String) =
        ctx.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    fun permissions(): JSONObject = JSONObject()
        .put("notificationAccess", notificationAccess())
        .put("readSms", granted(android.Manifest.permission.READ_SMS))
        .put("sendSms", granted(android.Manifest.permission.SEND_SMS))
        .put("readCalls", granted(android.Manifest.permission.READ_CALL_LOG))
        .put("callPhone", granted(android.Manifest.permission.CALL_PHONE))
        .put("contacts", granted(android.Manifest.permission.READ_CONTACTS))

    /** True when this app is enabled on Settings → Apps → Special access → Notification access. */
    fun notificationAccess(): Boolean {
        val flat = Settings.Secure.getString(ctx.contentResolver, "enabled_notification_listeners").orEmpty()
        return flat.split(':').any { ComponentName.unflattenFromString(it)?.packageName == ctx.packageName }
    }

    fun status(): JSONObject = JSONObject()
        .put("connected", listenerConnected && notificationAccess())
        .put("enabled", notificationAccess())
        .put("notifications", JSONArray(list().map { it.json() }))
        .put("permissions", permissions())

    fun handle(r: Request, seg: List<String>): Response = when {
        r.method == "GET" && seg.isEmpty() -> Response.json(
            status()
                .put("messages", messages(r.query["messages"]?.toIntOrNull() ?: 60))
                .put("calls", calls(r.query["calls"]?.toIntOrNull() ?: 60))
        )
        r.method == "GET" && seg == listOf("notifications") -> Response.json(status())
        r.method == "POST" && seg == listOf("notifications", "dismiss") -> {
            val key = r.json().optString("key")
            if (key.isEmpty()) Response.error(400, "Which notification?") else
                Response.json(JSONObject().put("ok", Companion.dismiss(key)))
        }
        r.method == "POST" && seg == listOf("notifications", "dismiss-all") ->
            Response.json(JSONObject().put("dismissed", Companion.dismissAll()))
        r.method == "POST" && seg == listOf("notifications", "open") -> openApp(r.json().optString("package"))
        r.method == "POST" && seg == listOf("messages", "send") -> sendSms(r)
        r.method == "POST" && seg == listOf("calls", "call") -> call(r)
        r.method == "POST" && seg == listOf("permissions", "request") -> requestPermission(r)
        r.method == "GET" && seg == listOf("permissions") -> Response.json(permissions())
        else -> Response.error(404, "No such inbox endpoint")
    }

    // --- notifications ---------------------------------------------------------------------

    private fun openApp(pkg: String): Response {
        if (pkg.isEmpty() || pkg == ctx.packageName) return Response.error(400, "No app named")
        val launch = ctx.packageManager.getLaunchIntentForPackage(pkg)
            ?: return Response.error(404, "That app has no launcher screen")
        return runCatching {
            ctx.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            Response.ok()
        }.getOrElse { Response.error(500, it.message ?: "Android refused to open it") }
    }

    // --- SMS -------------------------------------------------------------------------------

    private fun messages(limit: Int): JSONArray {
        val out = JSONArray()
        if (!granted(android.Manifest.permission.READ_SMS)) return out
        val projection = arrayOf(
            Telephony.Sms._ID, Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE,
            Telephony.Sms.READ, Telephony.Sms.TYPE, Telephony.Sms.THREAD_ID,
        )
        runCatching {
            ctx.contentResolver.query(
                Telephony.Sms.Inbox.CONTENT_URI, projection, null, null,
                "${Telephony.Sms.DATE} DESC",
            )?.use { c ->
                val id = c.getColumnIndexOrThrow(Telephony.Sms._ID)
                val address = c.getColumnIndexOrThrow(Telephony.Sms.ADDRESS)
                val body = c.getColumnIndexOrThrow(Telephony.Sms.BODY)
                val date = c.getColumnIndexOrThrow(Telephony.Sms.DATE)
                val read = c.getColumnIndexOrThrow(Telephony.Sms.READ)
                val thread = c.getColumnIndexOrThrow(Telephony.Sms.THREAD_ID)
                var n = 0
                while (c.moveToNext() && n < limit.coerceIn(1, 300)) {
                    val number = c.getString(address) ?: ""
                    out.put(
                        JSONObject().put("id", c.getLong(id)).put("address", number)
                            .put("name", contactName(number)).put("body", c.getString(body) ?: "")
                            .put("date", c.getLong(date)).put("read", c.getInt(read) == 1)
                            .put("thread", c.getLong(thread))
                    )
                    n++
                }
            }
        }
        return out
    }

    private fun sendSms(r: Request): Response {
        if (!granted(android.Manifest.permission.SEND_SMS)) {
            PhonePermissions.request(ctx, android.Manifest.permission.SEND_SMS)
            return Response.error(403, "Grant the SMS permission on the phone, then send again")
        }
        val body = r.json()
        val to = body.optString("to").trim()
        val text = body.optString("body")
        if (to.isEmpty() || text.isBlank()) return Response.error(400, "A number and a message are required")
        return runCatching {
            @Suppress("DEPRECATION")
            val sms = if (Build.VERSION.SDK_INT >= 31) ctx.getSystemService(SmsManager::class.java) else SmsManager.getDefault()
            val parts = sms.divideMessage(text)
            if (parts.size == 1) sms.sendTextMessage(to, null, text, null, null)
            else sms.sendMultipartTextMessage(to, null, parts, null, null)
            Response.json(JSONObject().put("ok", true).put("parts", parts.size))
        }.getOrElse { Response.error(500, it.message ?: "Android refused to send the message") }
    }

    // --- calls -----------------------------------------------------------------------------

    private fun calls(limit: Int): JSONArray {
        val out = JSONArray()
        if (!granted(android.Manifest.permission.READ_CALL_LOG)) return out
        val projection = arrayOf(
            CallLog.Calls._ID, CallLog.Calls.NUMBER, CallLog.Calls.CACHED_NAME,
            CallLog.Calls.TYPE, CallLog.Calls.DATE, CallLog.Calls.DURATION,
        )
        runCatching {
            ctx.contentResolver.query(CallLog.Calls.CONTENT_URI, projection, null, null, "${CallLog.Calls.DATE} DESC")?.use { c ->
                val id = c.getColumnIndexOrThrow(CallLog.Calls._ID)
                val number = c.getColumnIndexOrThrow(CallLog.Calls.NUMBER)
                val name = c.getColumnIndexOrThrow(CallLog.Calls.CACHED_NAME)
                val type = c.getColumnIndexOrThrow(CallLog.Calls.TYPE)
                val date = c.getColumnIndexOrThrow(CallLog.Calls.DATE)
                val duration = c.getColumnIndexOrThrow(CallLog.Calls.DURATION)
                var n = 0
                while (c.moveToNext() && n < limit.coerceIn(1, 300)) {
                    val nv = c.getString(number) ?: ""
                    out.put(
                        JSONObject().put("id", c.getLong(id)).put("number", nv)
                            .put("name", c.getString(name) ?: contactName(nv))
                            .put("kind", when (c.getInt(type)) {
                                CallLog.Calls.INCOMING_TYPE -> "incoming"
                                CallLog.Calls.OUTGOING_TYPE -> "outgoing"
                                CallLog.Calls.MISSED_TYPE -> "missed"
                                CallLog.Calls.REJECTED_TYPE -> "rejected"
                                CallLog.Calls.BLOCKED_TYPE -> "blocked"
                                else -> "other"
                            })
                            .put("date", c.getLong(date)).put("duration", c.getLong(duration))
                    )
                    n++
                }
            }
        }
        return out
    }

    private fun call(r: Request): Response {
        val number = r.json().optString("number").trim()
        if (number.isEmpty()) return Response.error(400, "Which number?")
        val direct = granted(android.Manifest.permission.CALL_PHONE)
        val intent = Intent(if (direct) Intent.ACTION_CALL else Intent.ACTION_DIAL, Uri.parse("tel:${Uri.encode(number)}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { ctx.startActivity(intent); Response.json(JSONObject().put("dialed", direct)) }
            .getOrElse { Response.error(500, it.message ?: "Android refused to open the dialler") }
    }

    private fun contactName(number: String): String = runCatching {
        if (number.isBlank() || !granted(android.Manifest.permission.READ_CONTACTS)) return ""
        ctx.contentResolver.query(
            Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number)),
            arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null,
        )?.use { if (it.moveToFirst()) it.getString(0) ?: "" else "" } ?: ""
    }.getOrDefault("")

    // --- permissions -----------------------------------------------------------------------

    private fun requestPermission(r: Request): Response {
        val name = when (r.json().optString("name")) {
            "sms" -> android.Manifest.permission.READ_SMS
            "sendSms" -> android.Manifest.permission.SEND_SMS
            "calls" -> android.Manifest.permission.READ_CALL_LOG
            "callPhone" -> android.Manifest.permission.CALL_PHONE
            "contacts" -> android.Manifest.permission.READ_CONTACTS
            "notifications" -> return Response.json(JSONObject().put("opened", true)
                .put("message", "Turn on Notification access for Phone Server"))
            else -> return Response.error(400, "Unknown permission")
        }
        return Response.json(JSONObject().put("opened", PhonePermissions.request(ctx, name))
            .put("granted", granted(name)))
    }
}

/** Opens the small transparent activity that asks Android for one runtime permission. */
object PhonePermissions {
    fun granted(ctx: Context, permission: String) =
        ctx.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    fun request(ctx: Context, permission: String): Boolean {
        if (granted(ctx, permission)) return true
        return runCatching {
            ctx.startActivity(
                Intent(ctx, PermissionActivity::class.java)
                    .putExtra(PermissionActivity.EXTRA_PERMISSION, permission)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            true
        }.getOrDefault(false)
    }
}

/** A tiny, invisible activity so the web dashboard can trigger a runtime-permission dialog. */
class PermissionActivity : Activity() {
    companion object { const val EXTRA_PERMISSION = "permission" }

    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        val permission = intent.getStringExtra(EXTRA_PERMISSION)
        if (permission.isNullOrEmpty() || checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED) {
            finish(); return
        }
        requestPermissions(arrayOf(permission), 1)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        finish()
    }
}

/**
 * Captures notifications posted by any app while the user has granted Notification access.
 * Android binds and unbinds it itself; the dashboard reads what it kept in [PhoneFeeds].
 */
class PhoneNotificationService : android.service.notification.NotificationListenerService() {
    override fun onListenerConnected() {
        super.onListenerConnected()
        PhoneFeeds.connected(true)
        PhoneFeeds.attach(this)
    }

    override fun onListenerDisconnected() {
        PhoneFeeds.connected(false)
        PhoneFeeds.attach(null)
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: android.service.notification.StatusBarNotification?) {
        val sbn = sbn ?: return
        if (sbn.packageName == packageName) return
        val n = sbn.notification ?: return
        if (n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        val extras = n.extras ?: return
        val title = listOf(
            Notification.EXTRA_TITLE, Notification.EXTRA_CONVERSATION_TITLE,
        ).firstNotNullOfOrNull { extras.getCharSequence(it)?.toString()?.trim()?.takeIf(String::isNotEmpty) }.orEmpty()
        val text = listOf(
            Notification.EXTRA_TEXT, Notification.EXTRA_BIG_TEXT, Notification.EXTRA_SUB_TEXT,
            Notification.EXTRA_SUMMARY_TEXT,
        ).firstNotNullOfOrNull { extras.getCharSequence(it)?.toString()?.trim()?.takeIf(String::isNotEmpty) }.orEmpty()
        if (title.isEmpty() && text.isEmpty()) return
        val app = runCatching {
            val info = packageManager.getApplicationInfo(sbn.packageName, 0)
            packageManager.getApplicationLabel(info).toString()
        }.getOrDefault(sbn.packageName)
        val alert = n.flags and (Notification.FLAG_ONLY_ALERT_ONCE or Notification.FLAG_ONGOING_EVENT)
        PhoneFeeds.add(
            PhoneFeeds.Notice(
                key = sbn.key ?: "${sbn.packageName}:${sbn.id}",
                packageName = sbn.packageName,
                app = app,
                title = title,
                text = text,
                time = if (sbn.postTime > 0) sbn.postTime else System.currentTimeMillis(),
                ongoing = n.flags and Notification.FLAG_ONGOING_EVENT != 0,
                category = n.category ?: "",
                silent = n.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0 || alert == 0,
            )
        )
    }

    override fun onNotificationRemoved(sbn: android.service.notification.StatusBarNotification?) {
        sbn?.key?.let(PhoneFeeds::remove)
    }
}
