package dev.phoneserver

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.CallLog
import android.provider.Telephony
import android.telephony.SmsManager
import android.telephony.SubscriptionManager
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * Per-node telephony data plane (DEVICE-CONTROL-PROGRAM §2, §4, §5):
 * read-only call log and SMS mirrors with minimization tiers, guarded dial / call / SMS
 * requests that always confirm on the phone first, and runtime permission flows.
 *
 * Honesty: every operation checks the real Android permission/provider and returns the
 * translation key explaining what is missing instead of inventing data. Nothing sensitive
 * (number, name, SMS body) ever enters the audit trail; only masked/count/class fields do.
 */
class PhoneTelephony(private val ctx: Context) {
    private val prefs = ctx.getSharedPreferences("phone_telephony", Context.MODE_PRIVATE)

    private fun granted(permission: String): Boolean =
        ctx.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    fun permissionStatus(): JSONObject {
        val map = linkedMapOf(
            "readCallLog" to Manifest.permission.READ_CALL_LOG,
            "readSms" to Manifest.permission.READ_SMS,
            "receiveSms" to Manifest.permission.RECEIVE_SMS,
            "sendSms" to Manifest.permission.SEND_SMS,
            "callPhone" to Manifest.permission.CALL_PHONE,
            "readPhoneState" to Manifest.permission.READ_PHONE_STATE,
        )
        val grantedObj = JSONObject()
        val missing = JSONArray()
        for ((key, perm) in map) {
            val ok = granted(perm)
            grantedObj.put(key, ok)
            if (!ok) missing.put(key)
        }
        return JSONObject()
            .put("granted", grantedObj)
            .put("missing", missing)
            .put("all", missing.length() == 0)
            .put("callPlacement", callPlacementEnabled())
            .put("notificationAccess", NotificationInbox.hasNotificationAccess(ctx))
    }

    /** Opens the on-phone runtime permission dialog (must be triggered from the foreground activity). */
    fun requestPermissions(types: List<String>): JSONObject {
        val candidates = linkedMapOf(
            "readCallLog" to Manifest.permission.READ_CALL_LOG,
            "readSms" to Manifest.permission.READ_SMS,
            "receiveSms" to Manifest.permission.RECEIVE_SMS,
            "sendSms" to Manifest.permission.SEND_SMS,
            "callPhone" to Manifest.permission.CALL_PHONE,
            "readPhoneState" to Manifest.permission.READ_PHONE_STATE,
        )
        val wanted = if (types.isEmpty()) candidates.values.toList() else types.mapNotNull { candidates[it] }
        if (wanted.isEmpty()) return JSONObject().put("ok", false).put("reason", "phone.telephony.reason.unknownPermission")
        return try {
            val intent = Intent(ctx, PhonePermissionActivity::class.java)
                .putExtra("permissions", wanted.toTypedArray())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(intent)
            JSONObject().put("ok", true).put("opened", true).put("permissions", JSONArray(wanted))
        } catch (e: Exception) {
            JSONObject().put("ok", false).put("reason", "phone.telephony.reason.activityBlocked").put("message", e.message ?: "blocked")
        }
    }

    // --- Call log mirror (§2) -------------------------------------------------------------

    /**
     * Read-only call log page: keyset paging, 90-day window, type filter, masked by default.
     * [reveal] is a separate scope at the MCP layer; the provider's restricted flag is never
     * overridden. The audit record carries only {actor, windowDays, type, count, reveal}.
     */
    fun readCallLog(
        actor: String,
        type: String? = null,
        limit: Int? = null,
        cursor: String? = null,
        offset: Int? = null,
        windowDays: Int? = null,
        reveal: Boolean = false,
    ): JSONObject {
        if (!granted(Manifest.permission.READ_CALL_LOG)) {
            return unavailable("phone.telephony.needCallLogPermission", "READ_CALL_LOG")
        }
        val now = System.currentTimeMillis()
        val days = CallLogCore.clampWindowDays(windowDays)
        val from = CallLogCore.windowStart(now, days)
        val typeCode = CallLogCore.parseType(type)
        val entries = mutableListOf<CallLogCore.Entry>()
        try {
            val projection = arrayOf(
                CallLog.Calls._ID,
                CallLog.Calls.NUMBER,
                CallLog.Calls.CACHED_NAME,
                CallLog.Calls.TYPE,
                CallLog.Calls.DATE,
                CallLog.Calls.DURATION,
                CallLog.Calls.NUMBER_PRESENTATION,
            )
            val selection = buildString {
                append("${CallLog.Calls.DATE} >= ?")
                if (typeCode != null) append(" AND ${CallLog.Calls.TYPE} = ?")
            }
            val args = if (typeCode != null) arrayOf(from.toString(), typeCode.toString()) else arrayOf(from.toString())
            ctx.contentResolver.query(
                CallLog.Calls.CONTENT_URI, projection, selection, args,
                "${CallLog.Calls.DATE} DESC",
            )?.use { c ->
                val idIdx = c.getColumnIndexOrThrow(CallLog.Calls._ID)
                val numIdx = c.getColumnIndexOrThrow(CallLog.Calls.NUMBER)
                val nameIdx = c.getColumnIndexOrThrow(CallLog.Calls.CACHED_NAME)
                val typeIdx = c.getColumnIndexOrThrow(CallLog.Calls.TYPE)
                val dateIdx = c.getColumnIndexOrThrow(CallLog.Calls.DATE)
                val durIdx = c.getColumnIndexOrThrow(CallLog.Calls.DURATION)
                val presIdx = c.getColumnIndexOrThrow(CallLog.Calls.NUMBER_PRESENTATION)
                var count = 0
                while (c.moveToNext() && count < MAX_PROVIDER_ROWS) {
                    val presentation = if (c.isNull(presIdx)) CallLog.Calls.PRESENTATION_ALLOWED else c.getInt(presIdx)
                    entries += CallLogCore.Entry(
                        id = c.getLong(idIdx),
                        number = c.getString(numIdx) ?: "",
                        cachedName = c.getString(nameIdx) ?: "",
                        type = c.getInt(typeIdx),
                        time = c.getLong(dateIdx),
                        durationSec = c.getInt(durIdx),
                        restricted = presentation == CallLog.Calls.PRESENTATION_RESTRICTED,
                    )
                    count++
                }
            }
        } catch (e: SecurityException) {
            return unavailable("phone.telephony.needCallLogPermission", "READ_CALL_LOG")
        } catch (e: Exception) {
            return JSONObject().put("ok", false).put("reason", "phone.telephony.reason.provider")
                .put("message", (e.message ?: e.javaClass.simpleName).take(200))
        }
        val result = CallLogCore.query(entries, typeCode, from, now, limit ?: CallLogCore.DEFAULT_PAGE, cursor, offset ?: 0, days)
        val out = JSONArray()
        for (e in result.entries) out.put(CallLogCore.project(e, reveal))
        val audit = CallLogCore.audit(result.windowDays, typeCode, result.entries.size, reveal)
            .put("actor", actor).put("at", now)
        PhoneAudit.append(ctx, JSONObject().put("kind", "calllog.read").put("audit", audit))
        return JSONObject()
            .put("ok", true)
            .put("entries", out)
            .put("nextCursor", result.nextCursor ?: JSONObject.NULL)
            .put("hasMore", result.hasMore)
            .put("windowDays", result.windowDays)
            .put("type", result.type)
            .put("reveal", reveal)
            .put("audit", audit)
    }

    // --- SMS mirror + guarded send (§4) ----------------------------------------------------

    /**
     * Read-only SMS page in the requested minimization tier. Requires READ_SMS + RECEIVE_SMS
     * (fetch-through mirror); shows an on-phone read toast; audit carries tier/count only.
     */
    fun readSms(actor: String, tier: String? = null, query: String? = null, limit: Int? = null, offset: Int? = null): JSONObject {
        val missing = mutableListOf<String>()
        if (!granted(Manifest.permission.READ_SMS)) missing += "READ_SMS"
        if (!granted(Manifest.permission.RECEIVE_SMS)) missing += "RECEIVE_SMS"
        if (missing.isNotEmpty()) {
            return unavailable("phone.telephony.needSmsPermission", missing.joinToString("+"))
        }
        val now = System.currentTimeMillis()
        val messages = mutableListOf<SmsCore.Message>()
        try {
            val projection = arrayOf(
                Telephony.Sms._ID, Telephony.Sms.ADDRESS, Telephony.Sms.BODY,
                Telephony.Sms.DATE, Telephony.Sms.TYPE, Telephony.Sms.READ,
            )
            ctx.contentResolver.query(
                Telephony.Sms.CONTENT_URI, projection, null, null, "${Telephony.Sms.DATE} DESC",
            )?.use { c ->
                val idIdx = c.getColumnIndexOrThrow(Telephony.Sms._ID)
                val addrIdx = c.getColumnIndexOrThrow(Telephony.Sms.ADDRESS)
                val bodyIdx = c.getColumnIndexOrThrow(Telephony.Sms.BODY)
                val dateIdx = c.getColumnIndexOrThrow(Telephony.Sms.DATE)
                val typeIdx = c.getColumnIndexOrThrow(Telephony.Sms.TYPE)
                val readIdx = c.getColumnIndexOrThrow(Telephony.Sms.READ)
                var count = 0
                while (c.moveToNext() && count < MAX_PROVIDER_ROWS) {
                    messages += SmsCore.Message(
                        id = c.getLong(idIdx),
                        address = c.getString(addrIdx) ?: "",
                        body = c.getString(bodyIdx) ?: "",
                        time = c.getLong(dateIdx),
                        type = c.getInt(typeIdx),
                        read = c.getInt(readIdx) != 0,
                    )
                    count++
                }
            }
        } catch (e: SecurityException) {
            return unavailable("phone.telephony.needSmsPermission", "READ_SMS")
        } catch (e: Exception) {
            return JSONObject().put("ok", false).put("reason", "phone.telephony.reason.provider")
                .put("message", (e.message ?: e.javaClass.simpleName).take(200))
        }
        runCatching {
            Toast.makeText(ctx, ctx.getString(R.string.phone_sms_read_toast), Toast.LENGTH_SHORT).show()
        }
        // SMSUX-R1: the Phone Server copy can hide a message or keep a read state when the
        // app is not the default SMS app. The system provider is never modified here.
        val ops = smsOps()
        val hidden = smsHidden(ops)
        val reads = smsReads(ops)
        val visible = messages.mapNotNull { m ->
            when {
                m.id in hidden -> null
                reads.has(m.id.toString()) -> m.copy(read = reads.optBoolean(m.id.toString()))
                else -> m
            }
        }
        val chosentier = SmsCore.tier(tier)
        val result = SmsCore.query(visible, chosentier, query, limit ?: SmsCore.DEFAULT_PAGE, offset ?: 0, now)
        val audit = SmsCore.audit(chosentier, result.getInt("total")).put("actor", actor).put("at", now)
        PhoneAudit.append(ctx, JSONObject().put("kind", "sms.read").put("audit", audit))
        return result.put("ok", true).put("audit", audit)
            .put("isDefaultSmsApp", isDefaultSmsApp()).put("hiddenCount", hidden.size)
    }

    // --- Guarded calling (§5) and SMS send (§4) -------------------------------------------

    fun callPlacementEnabled(): Boolean = prefs.getBoolean("call_placement_enabled", false)

    fun setCallPlacementEnabled(enabled: Boolean) {
        prefs.edit().putBoolean("call_placement_enabled", enabled).apply()
    }

    /**
     * Tier 1 dial (zero permissions, ACTION_DIAL handoff) or tier 2 true placement (opt-in
     * default OFF, CALL_PHONE). Both create one on-phone confirmation card and expire in 60 s.
     */
    fun requestCall(actor: String, number: String, place: Boolean): JSONObject {
        val validation = PhoneCallCore.validate(number)
        if (!validation.ok) {
            val reason = validation.reasonKey ?: "phone.call.reason.shape"
            PhoneAudit.append(ctx, JSONObject().put("kind", "call.request").put("result", "rejected")
                .put("reason", reason).put("actor", actor))
            return JSONObject().put("ok", false).put("reason", reason)
        }
        if (place) {
            if (!callPlacementEnabled()) {
                return JSONObject().put("ok", false).put("reason", "phone.call.reason.placementOff")
            }
            if (!granted(Manifest.permission.CALL_PHONE)) {
                return unavailable("phone.call.reason.needCallPermission", "CALL_PHONE")
            }
        }
        val now = System.currentTimeMillis()
        if (!PhoneCallCore.pendingAllowed(livePendingCount(now))) {
            return JSONObject().put("ok", false).put("reason", "phone.call.reason.pending")
        }
        val times = timesOf(if (place) KEY_CALL_TIMES else KEY_DIAL_TIMES)
        if (!PhoneCallCore.rateAllowed(times, now)) {
            return JSONObject().put("ok", false).put("reason", "phone.call.reason.rate")
        }
        // APPROVE-R1: a one-time approval skips only the confirmation card. The permission,
        // placement and rate checks above already ran, and the system call screen stays.
        val approval = ApprovalCore.decide(
            Config(ctx).sensitiveApproval,
            if (place) ApprovalCore.Kind.CALL else ApprovalCore.Kind.DIAL,
            granted(Manifest.permission.CALL_PHONE),
            callPlacementEnabled(),
        )
        if (approval.route == ApprovalCore.Route.BLOCKED) {
            return JSONObject().put("ok", false).put("reason",
                if (approval.reason == "placement-off") "phone.call.reason.placementOff" else "phone.call.reason.needCallPermission")
        }
        if (approval.route == ApprovalCore.Route.DIRECT) {
            saveTimes(if (place) KEY_CALL_TIMES else KEY_DIAL_TIMES, times + now)
            val result = if (place) executeCall(validation.normalized) else executeDial(validation.normalized)
            val audit = PhoneCallCore.audit(validation.normalized, place, result)
            PhoneAudit.append(ctx, JSONObject().put("kind", "call.request").put("audit", audit)
                .put("actor", actor).put("approval", ApprovalCore.APPROVED))
            return JSONObject().put("ok", result in setOf("dialed", "fallback_view", "placed"))
                .put("result", result).put("approved", true)
                .put("mode", if (place) "ACTION_CALL" else "ACTION_DIAL")
                .put("place", place).put("confirm", "not-needed")
                .put("number", PhoneCallCore.mask(validation.normalized)).put("audit", audit)
        }
        val pending = JSONObject()
            .put("id", UUID.randomUUID().toString())
            .put("kind", if (place) PhoneCallCore.MODE_CALL else PhoneCallCore.MODE_DIAL)
            .put("number", validation.normalized)
            .put("place", place)
            .put("actor", actor)
            .put("createdAt", now)
            .put("expiresAt", now + PhoneCallCore.CONFIRM_TTL_MS)
        savePending(pending)
        saveTimes(if (place) KEY_CALL_TIMES else KEY_DIAL_TIMES, times + now)
        val posted = postConfirmNotification(pending)
        val audit = PhoneCallCore.audit(validation.normalized, place, if (posted) "requested" else "notification-suppressed")
        PhoneAudit.append(ctx, JSONObject().put("kind", "call.request").put("audit", audit).put("actor", actor))
        return JSONObject()
            .put("ok", true)
            .put("id", pending.getString("id"))
            .put("status", if (posted) "pending" else "pending-silent")
            .put("mode", if (place) "ACTION_CALL" else "ACTION_DIAL")
            .put("place", place)
            .put("fallback", if (place) "none" else "ACTION_DIAL")
            .put("confirm", "on-phone")
            .put("expiresAt", pending.getLong("expiresAt"))
            .put("number", PhoneCallCore.mask(validation.normalized))
            .put("audit", audit)
    }

    /** Guarded SMS send: validates address/body, blocks premium/short codes, confirms on phone. */
    fun requestSms(actor: String, address: String, body: String): JSONObject {
        val blocked = SmsCore.blockedReason(address)
        if (blocked != null) {
            PhoneAudit.append(ctx, JSONObject().put("kind", "sms.request").put("result", "rejected")
                .put("reason", blocked).put("actor", actor))
            return JSONObject().put("ok", false).put("reason", blocked)
        }
        if (!SmsCore.validBody(body)) return JSONObject().put("ok", false).put("reason", "phone.sms.reason.body")
        if (!granted(Manifest.permission.SEND_SMS)) {
            return unavailable("phone.sms.reason.needPermission", "SEND_SMS")
        }
        val now = System.currentTimeMillis()
        if (!PhoneCallCore.pendingAllowed(livePendingCount(now))) {
            return JSONObject().put("ok", false).put("reason", "phone.sms.reason.pending")
        }
        val times = timesOf(KEY_SMS_TIMES)
        if (!SmsCore.rateAllowed(times, now)) return JSONObject().put("ok", false).put("reason", "phone.sms.reason.rate")
        // APPROVE-R1: same rule as calls - only the confirmation card is skipped.
        val approval = ApprovalCore.decide(Config(ctx).sensitiveApproval, ApprovalCore.Kind.SMS,
            granted(Manifest.permission.SEND_SMS))
        if (approval.route == ApprovalCore.Route.DIRECT) {
            saveTimes(KEY_SMS_TIMES, times + now)
            val result = executeSms(address.trim(), body.trim())
            val audit = JSONObject().put("address", SmsCore.maskAddress(address.trim()))
                .put("tier", SmsCore.TIER_FULL).put("result", result)
            PhoneAudit.append(ctx, JSONObject().put("kind", "sms.request").put("audit", audit)
                .put("actor", actor).put("approval", ApprovalCore.APPROVED))
            return JSONObject().put("ok", result == "sent").put("result", result).put("approved", true)
                .put("confirm", "not-needed").put("address", SmsCore.maskAddress(address.trim())).put("audit", audit)
        }
        val pending = JSONObject()
            .put("id", UUID.randomUUID().toString())
            .put("kind", "sms")
            .put("address", address.trim())
            .put("body", body.trim())
            .put("actor", actor)
            .put("createdAt", now)
            .put("expiresAt", now + PhoneCallCore.CONFIRM_TTL_MS)
        savePending(pending)
        saveTimes(KEY_SMS_TIMES, times + now)
        val posted = postConfirmNotification(pending)
        val audit = JSONObject()
            .put("address", SmsCore.maskAddress(address.trim()))
            .put("tier", SmsCore.TIER_FULL)
            .put("result", if (posted) "requested" else "notification-suppressed")
        PhoneAudit.append(ctx, JSONObject().put("kind", "sms.request").put("audit", audit).put("actor", actor))
        return JSONObject()
            .put("ok", true)
            .put("id", pending.getString("id"))
            .put("status", if (posted) "pending" else "pending-silent")
            .put("confirm", "on-phone")
            .put("expiresAt", pending.getLong("expiresAt"))
            .put("address", SmsCore.maskAddress(address.trim()))
            .put("audit", audit)
    }

    /** Details for the on-phone confirmation card; only the recipient mask + SMS body. */
    fun pendingDetails(id: String): JSONObject? {
        val p = loadPending() ?: return null
        if (p.optString("id") != id) return null
        val now = System.currentTimeMillis()
        if (PhoneCallCore.expired(p.optLong("createdAt", 0), now)) {
            clearPending()
            return null
        }
        val kind = p.optString("kind")
        return JSONObject()
            .put("id", id)
            .put("kind", kind)
            .put("masked", if (kind == "sms") SmsCore.maskAddress(p.optString("address"))
                else PhoneCallCore.mask(p.optString("number")))
            .put("body", if (kind == "sms") p.optString("body") else "")
            .put("place", p.optBoolean("place", false))
            .put("expiresAt", p.optLong("expiresAt", 0))
    }

    /** Executes (or cancels) the pending on-phone confirmation. Only called from PhoneConfirmActivity. */
    fun confirmPending(id: String, approve: Boolean): JSONObject {
        val p = loadPending()
        if (p == null || p.optString("id") != id) {
            return JSONObject().put("ok", false).put("reason", "phone.confirm.reason.none")
        }
        val kind = p.optString("kind")
        val number = p.optString("number")
        val address = p.optString("address")
        val place = p.optBoolean("place", false)
        val actor = p.optString("actor")
        val now = System.currentTimeMillis()
        clearPending()
        if (PhoneCallCore.expired(p.optLong("createdAt", 0), now)) {
            PhoneAudit.append(ctx, JSONObject().put("kind", "$kind.confirm").put("actor", actor)
                .put("audit", PhoneCallCore.audit(number, place, "expired")))
            return JSONObject().put("ok", false).put("reason", "phone.confirm.reason.expired")
        }
        if (!approve) {
            val audit = if (kind == "sms") JSONObject().put("address", SmsCore.maskAddress(address))
                .put("result", "denied") else PhoneCallCore.audit(number, place, "denied")
            PhoneAudit.append(ctx, JSONObject().put("kind", "$kind.confirm").put("actor", actor).put("audit", audit))
            return JSONObject().put("ok", true).put("cancelled", true).put("result", "denied")
        }
        val result = when (kind) {
            PhoneCallCore.MODE_DIAL -> executeDial(number)
            PhoneCallCore.MODE_CALL -> executeCall(number)
            "sms" -> executeSms(address, p.optString("body"))
            else -> "unknown"
        }
        val ok = result in setOf("dialed", "fallback_view", "placed", "sent")
        val audit = if (kind == "sms") JSONObject().put("address", SmsCore.maskAddress(address))
            .put("result", result) else PhoneCallCore.audit(number, place, result)
        PhoneAudit.append(ctx, JSONObject().put("kind", "$kind.confirm").put("actor", actor).put("audit", audit))
        return JSONObject().put("ok", ok).put("result", result).put("audit", audit)
    }

    private fun executeDial(number: String): String {
        val uri = Uri.parse("tel:" + Uri.encode(number))
        val dial = Intent(Intent.ACTION_DIAL, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            ctx.startActivity(dial)
            "dialed"
        } catch (_: Exception) {
            // Honest fallback: some ROMs only expose a VIEW handler for tel: URIs.
            try {
                ctx.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                "fallback_view"
            } catch (_: Exception) {
                "no-dialer"
            }
        }
    }

    private fun executeCall(number: String): String {
        if (!granted(Manifest.permission.CALL_PHONE)) return "need-call-permission"
        if (!callPlacementEnabled()) return "placement-off"
        val intent = Intent(Intent.ACTION_CALL, Uri.parse("tel:" + Uri.encode(number)))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            ctx.startActivity(intent)
            "placed"
        } catch (_: SecurityException) {
            "need-call-permission"
        } catch (_: Exception) {
            "no-dialer"
        }
    }

    @Suppress("DEPRECATION")
    private fun executeSms(address: String, body: String): String {
        if (!granted(Manifest.permission.SEND_SMS)) return "need-send-permission"
        return try {
            val sm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                runCatching {
                    SmsManager.getDefault().createForSubscriptionId(SubscriptionManager.getDefaultSubscriptionId())
                }.getOrElse { SmsManager.getDefault() }
            } else SmsManager.getDefault()
            val parts = sm.divideMessage(body)
            if (parts.size <= 1) sm.sendTextMessage(address, null, body, null, null)
            else sm.sendMultipartTextMessage(address, null, parts, null, null)
            "sent"
        } catch (e: SecurityException) {
            "need-send-permission"
        } catch (_: Exception) {
            "send-failed"
        }
    }

    // --- inbox operations (SMSUX-R1) --------------------------------------------------------

    fun isDefaultSmsApp(): Boolean = try {
        Telephony.Sms.getDefaultSmsPackage(ctx) == ctx.packageName
    } catch (_: Exception) { false }

    private fun smsOps(): JSONObject = runCatching {
        JSONObject(prefs.getString(KEY_SMS_OPS, "{}") ?: "{}")
    }.getOrDefault(JSONObject())

    private fun saveSmsOps(o: JSONObject) { prefs.edit().putString(KEY_SMS_OPS, o.toString()).apply() }

    private fun smsHidden(o: JSONObject): LinkedHashSet<Long> = LinkedHashSet<Long>().apply {
        val a = o.optJSONArray("hidden") ?: return@apply
        for (i in 0 until a.length()) add(a.optLong(i))
    }

    private fun smsReads(o: JSONObject): JSONObject = o.optJSONObject("read") ?: JSONObject()

    private fun pushHidden(o: JSONObject, id: Long) {
        val set = smsHidden(o); set.remove(id); set.add(id)
        o.put("hidden", JSONArray().apply { set.toList().takeLast(SmsCore.MAX_OPS).forEach { put(it) } })
    }

    /**
     * Marks one message read or unread. As the default SMS app it updates the system
     * provider; otherwise it records the state in the Phone Server copy and says so.
     */
    fun setSmsRead(actor: String, id: Long, read: Boolean): JSONObject {
        val plan = SmsCore.opPlan(isDefaultSmsApp(), SmsCore.OpTarget.MESSAGE, id)
        if (plan.route == SmsCore.OpRoute.REFUSED) return JSONObject().put("ok", false).put("reason", plan.reason)
        return if (plan.route == SmsCore.OpRoute.SYSTEM) {
            if (!granted(Manifest.permission.READ_SMS)) return unavailable("phone.telephony.needSmsPermission", "READ_SMS")
            val updated = try {
                ctx.contentResolver.update(
                    Telephony.Sms.CONTENT_URI,
                    android.content.ContentValues().apply { put(Telephony.Sms.READ, if (read) 1 else 0) },
                    "${Telephony.Sms._ID} = ?", arrayOf(id.toString()),
                )
            } catch (e: Exception) {
                return JSONObject().put("ok", false).put("reason", "phone.sms.op.failed").put("message", (e.message ?: "").take(200))
            }
            PhoneAudit.append(ctx, JSONObject().put("kind", "sms.readState").put("actor", actor)
                .put("audit", JSONObject().put("id", id).put("read", read).put("route", "system").put("updated", updated)))
            JSONObject().put("ok", updated > 0).put("route", "system").put("updated", updated).put("systemCopyStays", false)
        } else {
            val o = smsOps()
            val reads = smsReads(o)
            reads.put(id.toString(), read); o.put("read", reads); saveSmsOps(o)
            PhoneAudit.append(ctx, JSONObject().put("kind", "sms.readState").put("actor", actor)
                .put("audit", JSONObject().put("id", id).put("read", read).put("route", "local")))
            JSONObject().put("ok", true).put("route", "local").put("systemCopyStays", true).put("reason", plan.reason)
        }
    }

    /**
     * Deletes one message or one conversation. Only the default SMS app can delete system
     * SMS; otherwise the Phone Server copy is hidden and the answer says the system copy
     * stays (with the way to change the default app).
     */
    fun deleteSms(actor: String, id: Long, targetText: String?, address: String?): JSONObject {
        val target = if (targetText == "conversation") SmsCore.OpTarget.CONVERSATION else SmsCore.OpTarget.MESSAGE
        val addr = address?.trim().orEmpty()
        if (target == SmsCore.OpTarget.CONVERSATION && !SmsCore.validAddress(addr)) {
            return JSONObject().put("ok", false).put("reason", "phone.sms.reason.address")
        }
        val plan = SmsCore.opPlan(isDefaultSmsApp(), target, id.takeIf { it > 0 })
        if (plan.route == SmsCore.OpRoute.REFUSED) return JSONObject().put("ok", false).put("reason", plan.reason)
        if (!granted(Manifest.permission.READ_SMS)) return unavailable("phone.telephony.needSmsPermission", "READ_SMS")
        val masked = if (addr.isEmpty()) "" else SmsCore.maskAddress(addr)
        return if (plan.route == SmsCore.OpRoute.SYSTEM) {
            val where = if (target == SmsCore.OpTarget.MESSAGE) "${Telephony.Sms._ID} = ?" else "${Telephony.Sms.ADDRESS} = ?"
            val args = if (target == SmsCore.OpTarget.MESSAGE) arrayOf(id.toString()) else arrayOf(addr)
            val deleted = try { ctx.contentResolver.delete(Telephony.Sms.CONTENT_URI, where, args) }
            catch (e: Exception) { return JSONObject().put("ok", false).put("reason", "phone.sms.op.failed").put("message", (e.message ?: "").take(200)) }
            PhoneAudit.append(ctx, JSONObject().put("kind", "sms.delete").put("actor", actor)
                .put("audit", JSONObject().put("target", target.name.lowercase()).put("route", "system")
                    .put("deleted", deleted).put("address", masked)))
            JSONObject().put("ok", deleted > 0).put("route", "system").put("deleted", deleted).put("systemCopyStays", false)
        } else {
            val o = smsOps(); var count = 0
            if (target == SmsCore.OpTarget.MESSAGE) { pushHidden(o, id); count = 1 }
            else {
                try {
                    ctx.contentResolver.query(Telephony.Sms.CONTENT_URI, arrayOf(Telephony.Sms._ID),
                        "${Telephony.Sms.ADDRESS} = ?", arrayOf(addr), "${Telephony.Sms._ID} DESC")?.use { c ->
                        while (c.moveToNext() && count < SmsCore.MAX_OPS) { pushHidden(o, c.getLong(0)); count++ }
                    }
                } catch (e: Exception) {
                    return JSONObject().put("ok", false).put("reason", "phone.sms.op.failed").put("message", (e.message ?: "").take(200))
                }
            }
            saveSmsOps(o)
            PhoneAudit.append(ctx, JSONObject().put("kind", "sms.delete").put("actor", actor)
                .put("audit", JSONObject().put("target", target.name.lowercase()).put("route", "local")
                    .put("hidden", count).put("address", masked)))
            JSONObject().put("ok", count > 0).put("route", "local").put("hidden", count)
                .put("systemCopyStays", true).put("reason", plan.reason)
        }
    }

    fun isDefaultDialerApp(): Boolean = try {
        ctx.getSystemService(android.telecom.TelecomManager::class.java)?.defaultDialerPackage == ctx.packageName
    } catch (_: Exception) { false }

    /**
     * Deletes one call-log row (MSC-R1 P3). Only the default dialer app may change the
     * system call log; otherwise nothing is deleted and the answer says so plainly.
     */
    fun deleteCallLog(actor: String, id: Long): JSONObject {
        val plan = SmsCore.opPlan(isDefaultDialerApp(), SmsCore.OpTarget.MESSAGE, id)
        if (plan.route == SmsCore.OpRoute.REFUSED) return JSONObject().put("ok", false).put("reason", plan.reason)
        if (plan.route != SmsCore.OpRoute.SYSTEM) {
            return JSONObject().put("ok", false).put("route", "local").put("systemCopyStays", true)
                .put("reason", "phone.calllog.op.notDefault")
        }
        val deleted = try {
            ctx.contentResolver.delete(CallLog.Calls.CONTENT_URI, "${CallLog.Calls._ID} = ?", arrayOf(id.toString()))
        } catch (e: Exception) {
            return JSONObject().put("ok", false).put("reason", "phone.calllog.op.failed")
                .put("message", (e.message ?: "").take(200))
        }
        PhoneAudit.append(ctx, JSONObject().put("kind", "calllog.delete").put("actor", actor)
            .put("audit", JSONObject().put("id", id).put("deleted", deleted)))
        return JSONObject().put("ok", deleted > 0).put("route", "system").put("deleted", deleted).put("systemCopyStays", false)
    }

    /** Opens Android's default-apps settings so the owner can make Phone Server the SMS app. */
    fun requestDefaultSmsApp(): JSONObject = try {
        ctx.startActivity(Intent(android.provider.Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        JSONObject().put("ok", true).put("opened", true)
    } catch (e: Exception) {
        JSONObject().put("ok", false).put("reason", "phone.sms.reason.settings")
    }

    // --- pending store / audit -------------------------------------------------------------

    private fun loadPending(): JSONObject? {
        val raw = prefs.getString(KEY_PENDING, "") ?: return null
        if (raw.isBlank()) return null
        return runCatching { JSONObject(raw) }.getOrNull()
    }

    private fun savePending(p: JSONObject) {
        prefs.edit().putString(KEY_PENDING, p.toString()).apply()
    }

    private fun clearPending() {
        prefs.edit().remove(KEY_PENDING).apply()
    }

    private fun livePendingCount(now: Long): Int {
        val p = loadPending() ?: return 0
        if (PhoneCallCore.expired(p.optLong("createdAt", 0), now)) {
            clearPending()
            return 0
        }
        return 1
    }

    private fun timesOf(key: String): List<Long> {
        val raw = prefs.getString(key, "[]") ?: "[]"
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { arr.optLong(it) }
        }.getOrDefault(emptyList())
    }

    private fun saveTimes(key: String, times: List<Long>) {
        val now = System.currentTimeMillis()
        val kept = times.filter { it in (now - CallLogCore.DAY_MS)..now }
        prefs.edit().putString(key, JSONArray(kept).toString()).apply()
    }

    private fun unavailable(reason: String, missing: String): JSONObject =
        JSONObject().put("ok", false).put("reason", reason).put("unavailable", true).put("missing", missing)

    private fun postConfirmNotification(pending: JSONObject): Boolean {
        // The confirmation notification follows the one push policy gate; in silent mode it is
        // suppressed and the request stays pending, honestly labelled `pending-silent`.
        val policy = Notify.decideFor(ctx, "phone", "phone.confirm", NotifyCore.Severity.INFO)
        if (!policy.notify) return false
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(CHANNEL_ID, ctx.getString(R.string.phone_confirm_title), NotificationManager.IMPORTANCE_HIGH)
            ch.description = ctx.getString(R.string.phone_confirm_title)
            nm.createNotificationChannel(ch)
        }
        val id = pending.optString("id")
        val kind = pending.optString("kind")
        val masked = if (kind == "sms") SmsCore.maskAddress(pending.optString("address"))
            else PhoneCallCore.mask(pending.optString("number"))
        val text = when (kind) {
            "sms" -> ctx.getString(R.string.phone_confirm_sms, masked)
            PhoneCallCore.MODE_CALL -> ctx.getString(R.string.phone_confirm_call, masked)
            else -> ctx.getString(R.string.phone_confirm_dial, masked)
        }
        val intent = Intent(ctx, PhoneConfirmActivity::class.java)
            .putExtra("id", id)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val pi = PendingIntent.getActivity(
            ctx, id.hashCode(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) Notification.Builder(ctx, CHANNEL_ID)
            else @Suppress("DEPRECATION") Notification.Builder(ctx)
        val notification = builder
            .setSmallIcon(android.R.drawable.ic_menu_call)
            .setContentTitle(ctx.getString(R.string.phone_confirm_title))
            .setContentText(text)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()
        nm.notify(NOTIF_ID, notification)
        return true
    }

    companion object {
        const val CHANNEL_ID = "phone_confirm"
        const val NOTIF_ID = 0x5048
        const val MAX_PROVIDER_ROWS = 1000
        const val KEY_PENDING = "pending_action"
        const val KEY_CALL_TIMES = "call_times"
        const val KEY_DIAL_TIMES = "dial_times"
        const val KEY_SMS_TIMES = "sms_times"
        const val KEY_SMS_OPS = "sms_ops"
    }
}

/** Append-only phone telephony audit trail: masked numbers / counts only, never bodies. */
object PhoneAudit {
    private const val FILE = "phone-audit.jsonl"
    private const val MAX_BYTES = 256 * 1024
    private val lock = Any()

    fun append(ctx: Context, event: JSONObject) {
        synchronized(lock) {
            try {
                val file = File(ctx.filesDir, FILE)
                if (file.length() > MAX_BYTES) {
                    val lines = runCatching { file.readLines().takeLast(400) }.getOrDefault(emptyList())
                    file.writeText(lines.joinToString("\n") + "\n")
                }
                val line = JSONObject(event.toString()).put("time", System.currentTimeMillis())
                file.appendText(line.toString() + "\n")
            } catch (_: Exception) { /* audit failures never block the action */ }
        }
    }

    fun tail(ctx: Context, limit: Int = 100): JSONArray {
        val out = JSONArray()
        synchronized(lock) {
            try {
                val file = File(ctx.filesDir, FILE)
                if (!file.exists()) return out
                val lines = file.readLines().takeLast(limit.coerceIn(1, 500))
                for (line in lines) runCatching { out.put(JSONObject(line)) }
            } catch (_: Exception) { /* keep what we have */ }
        }
        return out
    }
}

/** Runtime-permission request screen: forwards the system dialog and finishes. */
class PhonePermissionActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val wanted = intent.getStringArrayExtra("permissions") ?: emptyArray()
        if (wanted.isEmpty()) { finish(); return }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) requestPermissions(wanted, REQUEST_CODE)
        else finish()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_CODE) {
            val all = grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED }
            Toast.makeText(this, if (all) getString(R.string.phone_permission_granted) else getString(R.string.phone_permission_denied), Toast.LENGTH_SHORT).show()
            finish()
        }
    }

    companion object { private const val REQUEST_CODE = 7701 }
}

/** On-phone confirmation card: the only place a guarded call or SMS is actually executed. */
class PhoneConfirmActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent.getStringExtra("id").orEmpty()
        val telephony = PhoneTelephony(this)
        val details = telephony.pendingDetails(id)
        if (details == null) {
            Toast.makeText(this, getString(R.string.phone_confirm_expired), Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        val message = buildString {
            append(details.optString("masked"))
            if (details.optString("kind") == "sms") {
                append("\n\n")
                append(details.optString("body"))
            }
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.phone_confirm_title)
            .setMessage(message)
            .setPositiveButton(R.string.phone_confirm_approve) { _, _ ->
                val r = telephony.confirmPending(id, true)
                if (!r.optBoolean("ok", false)) {
                    Toast.makeText(this, r.optString("reason", "failed"), Toast.LENGTH_SHORT).show()
                }
                finish()
            }
            .setNegativeButton(R.string.phone_confirm_deny) { _, _ ->
                telephony.confirmPending(id, false)
                finish()
            }
            .setOnCancelListener { telephony.confirmPending(id, false); finish() }
            .show()
    }
}
