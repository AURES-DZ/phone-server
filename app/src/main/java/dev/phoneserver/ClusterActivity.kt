package dev.phoneserver

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Executors

/**
 * Native cluster screen: the phones in the cluster, the cluster-wide edition, per-member service
 * start/stop through the local dashboard's cluster proxy (/api/nodes/<id>/services…), and the
 * allowlisted quick actions (GET /api/cluster/commands) run on this phone only through the local
 * dashboard's own session over loopback. It mirrors the dashboard's Control center without a
 * WebView; a quick action never runs on another phone from here. The client only ever picks an
 * id from the catalog — never a command.
 */
class ClusterActivity : MobileActivity() {
    companion object {
        private const val PROTECTION_TTL_MS = 30_000L

        fun open(activity: Activity) = activity.startActivity(Intent(activity, ClusterActivity::class.java))
    }

    private val worker = Executors.newSingleThreadExecutor()
    private lateinit var status: TextView
    private lateinit var selfRow: MobileUi.ListRow
    private lateinit var membersGroup: MobileUi.GroupLayout
    private lateinit var actionsGroup: MobileUi.GroupLayout
    private lateinit var controlGroup: MobileUi.GroupLayout
    private var catalog = JSONArray()
    private val ui = Handler(Looper.getMainLooper())
    private var lastCluster: JSONObject? = null
    // Members whose row is expanded to show that phone's services, and the last services read
    // per member (null while loading or after a failed read — never an empty list passed off
    // as success).
    private val expandedMembers = mutableSetOf<String>()
    private val memberServices = mutableMapOf<String, MemberServicesState>()

    // Per-member designated protected services (GET /api/nodes/<id>/services-protection), cached
    // 30 s like AppsActivity so repeated toggles do not hammer the proxy.
    private val protectionLock = Any()
    private val protectedByNode = mutableMapOf<String, Set<String>>()
    private val protectionFetchedAt = mutableMapOf<String, Long>()
    private val protectionFetching = mutableSetOf<String>()
    private val protectionCallbacks = mutableMapOf<String, MutableList<(Set<String>?, String?) -> Unit>>()

    private class MemberServicesState {
        @Volatile var services: JSONArray? = null
        @Volatile var loading = false
        @Volatile var failed = false
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val page = design.page(ClusterActivity::class.java, getString(R.string.cluster_title), getString(R.string.cluster_subtitle), back = true)
        status = design.text(getString(R.string.cluster_loading), TypeStyle.BodyMedium, design.p.onSurfaceVariant)
        page.addView(status, design.lp(bottom = Space.SM))

        val self = design.group(page, getString(R.string.cluster_self))
        selfRow = design.listRow(Icon.Phone, "", getString(R.string.cluster_loading))
        self.item(selfRow.view)

        membersGroup = design.group(page, getString(R.string.cluster_members))
        actionsGroup = design.group(page, getString(R.string.cluster_actions))
        controlGroup = design.group(page, getString(R.string.cluster_live_controls))
        for ((icon, label, pageName) in listOf(
            Triple(Icon.Bell, getString(R.string.cluster_live_notifications), "phone/notifications"),
            Triple(Icon.Logs, getString(R.string.cluster_live_calllog), "phone/calllog"),
            Triple(Icon.Mail, getString(R.string.cluster_live_messages), "phone/messages"),
            Triple(Icon.Phone, getString(R.string.cluster_live_calls), "phone/calllog"),
        )) {
            controlGroup.item(design.listRow(icon, label, getString(R.string.cluster_live_full_hint)) {
                DashboardActivity.open(this, pageName)
            }.view)
        }
        load()
    }

    override fun onResumeUnlocked() { load() }

    private fun load() {
        worker.execute {
            val result = runCatching {
                val cluster = api("GET", "/api/cluster")
                val commands = api("GET", "/api/cluster/commands")
                val edition = runCatching { api("GET", "/api/cluster/edition") }.getOrNull()
                Triple(cluster, commands, edition)
            }
            runOnUiThread {
                result.onFailure { e ->
                    status.text = e.message ?: e.javaClass.simpleName
                    design.snackbar(e.message ?: "Failed", long = true)
                }
                result.onSuccess { (cluster, commands, edition) ->
                    catalog = commands.optJSONArray("actions") ?: JSONArray()
                    status.visibility = View.GONE
                    lastCluster = cluster
                    // Expanded members re-read their services so a refresh never shows stale
                    // toggles as current; the cached rows stay until the fresh read lands.
                    expandedMembers.toList().forEach { loadMemberServices(it) }
                    drawSelf(cluster, edition)
                    drawMembers(cluster)
                    drawActions()
                }
            }
        }
    }

    private fun liveBits(st: JSONObject?, online: Boolean, lastSeenAgeMs: Long?, callState: String? = null): List<String> {
        val out = mutableListOf<String>()
        if (!online) { out += getString(R.string.cluster_offline); return out }
        if (lastSeenAgeMs != null && lastSeenAgeMs > 90_000L) out += getString(R.string.cluster_live_stale)
        // Call state is the only telephony field a peer reports (CLUSTERCALL-R1): no number, no contact.
        when (CallStateCore.fromWire(callState)) {
            CallStateCore.RINGING -> out += getString(R.string.cluster_call_ringing)
            CallStateCore.OFFHOOK -> out += getString(R.string.cluster_call_active)
        }
        val s = st ?: return out
        val mt = s.optJSONObject("metrics")
        s.optString("version").takeIf { it.isNotEmpty() }?.let { out += "v$it" }
        s.optString("android").takeIf { it.isNotEmpty() }?.let { out += getString(R.string.cluster_live_android, it) }
        mt?.let { m -> out += "CPU ${m.optDouble("cpu", 0.0).toInt()}%" }
        s.optJSONObject("modules")?.let { m -> out += "${m.optInt("running")} mods" }
        s.optJSONObject("job")?.takeIf { it.optBoolean("running") }?.optString("title")?.takeIf { it.isNotEmpty() }?.let { out += "job: $it" }
        s.optJSONObject("notifications")?.optInt("count", 0)?.takeIf { it > 0 }?.let { out += "$it ${getString(R.string.cluster_live_notifications)}" }
        return out
    }

    private fun drawSelf(cluster: JSONObject, edition: JSONObject?) {
        val self = cluster.optJSONObject("self")
        selfRow.setTitle(self?.optString("name").orEmpty().ifEmpty { getString(R.string.cluster_self) })
        val bits = mutableListOf("Phone Server ${self?.optString("version").orEmpty()}")
        edition?.optString("mode")?.let { bits.add(getString(R.string.cluster_edition) + ": " + it) }
        // Wake-listener parity with the dashboard cluster card: same state words
        // from the same status source (WakeListenerService heartbeat file).
        val wakeState = WakeListenerService.statusJson(this).optString("state")
        val wakeLabel = when (wakeState) {
            "alive" -> getString(R.string.cluster_wake_alive)
            "needs-permission" -> getString(R.string.cluster_wake_needs)
            "stopped" -> getString(R.string.cluster_wake_stopped)
            else -> null
        }
        wakeLabel?.let { bits.add(it) }
        bits.addAll(liveBits(self?.optJSONObject("status"), true, 0, self?.optString("callState")))
        (self?.optJSONArray("ips")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList())
            .let { if (it.isNotEmpty()) bits.add(it.joinToString(", ")) }
        selfRow.setSupporting(bits.joinToString(" · "))
    }

    private fun drawMembers(cluster: JSONObject) {
        membersGroup.removeAllViews()
        val members = cluster.optJSONArray("members") ?: JSONArray()
        if (members.length() == 0) {
            membersGroup.item(design.listRow(Icon.Info, getString(R.string.cluster_empty_members), trailing = Trailing.None).view)
        }
        for (i in 0 until members.length()) {
            val m = members.optJSONObject(i) ?: continue
            val online = m.optBoolean("online", true)
            val id = m.optString("id")
            val model = m.optString("model")
            if (!online || id.isEmpty()) {
                // Offline (or a member we cannot address): give the status-only line. The
                // quick-action catalog below still runs on this phone only (target=self in
                // runAction); service toggles exist only where the proxy actually answers.
                val supporting = (listOf(model) + liveBits(m.optJSONObject("status"), false, m.optLong("lastSeenAgeMs", -1), m.optString("callState")))
                    .filter { it.isNotEmpty() }.joinToString(" · ")
                val value = if (online) "" else getString(R.string.cluster_wake_offline_hint)
                val row = design.listRow(Icon.Phone, m.optString("name"), supporting,
                    trailing = Trailing.None, value = value)
                if (!online && id.isNotEmpty()) {
                    // Wake-up stays available while offline: signed UDP, Wake-on-LAN, signed
                    // SMS and local ADB are tried by the phone; the result is honest about
                    // which path answered and why it may have been refused.
                    row.view.setOnClickListener { wakeMember(id, m.optString("name"), row) }
                    row.view.isClickable = true
                    row.view.isFocusable = true
                } else {
                    row.setEnabled(false)
                }
                membersGroup.item(row.view)
                continue
            }
            val expanded = id in expandedMembers
            val state = memberServices[id]
            val live = liveBits(m.optJSONObject("status"), true, if (m.has("lastSeenAgeMs")) m.optLong("lastSeenAgeMs") else null, m.optString("callState"))
            val supporting = when {
                !expanded -> listOf(model, getString(R.string.cluster_member_services_hint)) + live
                state != null && state.loading && state.services == null ->
                    listOf(model, getString(R.string.cluster_services_loading))
                state?.failed == true -> listOf(model, getString(R.string.cluster_services_unavailable))
                // Expanded and read: the service rows below carry the state, not this line.
                else -> listOf(model)
            }.filter { it.isNotEmpty() }.joinToString(" · ").takeIf { it.isNotEmpty() }
            val row = design.listRow(Icon.Phone, m.optString("name"), supporting) {
                toggleMemberExpanded(id)
            }
            membersGroup.item(row.view)
            if (expanded) drawMemberServices(id, state)
        }
    }

    /** The expanded block under a member row: one switch row per service that phone reported. */
    private fun drawMemberServices(id: String, state: MemberServicesState?) {
        val services = state?.services ?: return
        if (state?.failed == true) return
        val entries = mutableListOf<Pair<String, String>>()
        for (i in 0 until services.length()) {
            val s = services.optJSONObject(i) ?: continue
            val name = s.optString("name")
            if (name.isNotEmpty()) entries += (name to s.optString("state"))
        }
        val box = design.column()
        if (entries.isEmpty()) {
            box.addView(design.listRow(Icon.Info, getString(R.string.cluster_services_empty),
                trailing = Trailing.None).view, design.lp())
        }
        for ((name, serviceState) in entries) {
            val row = design.switchRow(Icon.Play, name, memberServiceSupporting(serviceState),
                memberServiceOn(serviceState)) { }
            row.onChange { on -> setMemberServiceOn(id, name, row, on) }
            box.addView(row.view, design.lp())
        }
        membersGroup.item(box)
    }

    // Core switch state: the member payload carries only name+state, so module-off and
    // user-stopped keep their false defaults (see memberServiceDecision).
    private fun memberServiceOn(serviceState: String) = ServiceControlCore.switchOn(
        ServiceControlCore.parseState(serviceState),
        moduleOff = false,
        stoppedByUser = false,
    )

    /** Where one of the member's processes stands; same words as AppsActivity's Manage sheet. */
    private fun memberServiceSupporting(serviceState: String) = getString(when (serviceState) {
        "running" -> R.string.apps_service_running
        "starting" -> R.string.apps_service_starting
        "backoff" -> R.string.apps_service_restarting
        else -> R.string.apps_service_not_running
    })

    private fun toggleMemberExpanded(id: String) {
        if (!expandedMembers.remove(id)) {
            expandedMembers.add(id)
            loadMemberServices(id)
        }
        lastCluster?.let { drawMembers(it) }
    }

    /**
     * Reads one member's services through the local dashboard's cluster proxy
     * (GET /api/nodes/<id>/services, forwarded to that phone's GET /api/services). A failed
     * read clears any cached list and marks the member failed, so its row says so plainly.
     */
    private fun loadMemberServices(id: String) {
        val state = memberServices.getOrPut(id) { MemberServicesState() }
        if (state.loading) return
        state.loading = true
        state.failed = false
        worker.execute {
            val result = runCatching { apiArray("GET", "/api/nodes/${enc(id)}/services") }
            runOnUiThread {
                state.loading = false
                result.onSuccess {
                    state.services = it
                    state.failed = false
                }
                result.onFailure {
                    state.services = null
                    state.failed = true
                }
                lastCluster?.let { drawMembers(it) }
            }
        }
    }

    private fun drawActions() {
        actionsGroup.removeAllViews()
        for (i in 0 until catalog.length()) {
            val a = catalog.optJSONObject(i) ?: continue
            val risk = a.optString("risk")
            val row = design.listRow(Icon.Play, a.optString("id"),
                a.optString("dryRun") + (if (risk != "low") " · $risk" else "") + if (a.optBoolean("elevated")) " · ⚡" else "",
                trailing = Trailing.None, value = getString(R.string.cluster_run)) {
                confirmAndRun(a)
            }
            actionsGroup.item(row.view)
        }
    }

    /** Wakes an offline member through the local dashboard's multi-path route and reports honestly. */
    private fun wakeMember(id: String, name: String, row: MobileUi.ListRow) {
        if (row.value.text.toString() == getString(R.string.cluster_wake_sending)) return
        row.setValue(getString(R.string.cluster_wake_sending))
        row.setEnabled(false)
        worker.execute {
            val result = runCatching {
                api("POST", "/api/wake/send", JSONObject().put("peerId", id))
            }
            runOnUiThread {
                result.onFailure { e ->
                    row.setValue(getString(R.string.cluster_wake_refused))
                    row.setEnabled(true)
                    design.snackbar(getString(R.string.cluster_wake_failed) + ": " + (e.message ?: e.javaClass.simpleName), long = true)
                }
                result.onSuccess { r ->
                    val verified = r.optBoolean("verified")
                    val delivered = r.optBoolean("delivered")
                    val head = when {
                        verified -> getString(R.string.cluster_wake_verified)
                        delivered -> getString(R.string.cluster_wake_delivered)
                        else -> getString(R.string.cluster_wake_refused) +
                            r.optString("reason").takeIf { it.isNotEmpty() }?.let { ": $it" }.orEmpty()
                    }
                    row.setValue(when {
                        verified -> getString(R.string.cluster_wake_verified)
                        delivered -> getString(R.string.cluster_wake_delivered)
                        else -> getString(R.string.cluster_wake_refused)
                    })
                    row.setEnabled(true)
                    val lines = mutableListOf(head)
                    val attempts = r.optJSONArray("attempts")
                    if (attempts != null && attempts.length() > 0) {
                        lines += getString(R.string.cluster_wake_attempts) + ":"
                        for (i in 0 until attempts.length()) {
                            val a = attempts.optJSONObject(i) ?: continue
                            val detail = a.optString("detail")
                            val reason = a.optString("reason")
                            lines += "• ${a.optString("path").uppercase()} — ${a.optString("state")}" +
                                (if (detail.isNotEmpty()) " · $detail" else "") +
                                (if (reason.isNotEmpty()) " ($reason)" else "")
                        }
                    }
                    val next = r.optString("nextStep")
                    if (next.isNotEmpty()) lines += getString(R.string.cluster_wake_next_step) + ": " + next
                    val forceStop = r.optString("forceStop")
                    if (forceStop.isNotEmpty()) lines += forceStop
                    AlertDialog.Builder(this@ClusterActivity)
                        .setTitle(getString(R.string.cluster_wake_action) + " — " + name.ifEmpty { id })
                        .setMessage(lines.joinToString("\n"))
                        .setPositiveButton(android.R.string.ok, null)
                        .show()
                }
            }
        }
    }

    private fun confirmAndRun(a: JSONObject) {
        val id = a.optString("id")
        if (a.optString("risk") == "low") return runAction(a)
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.cluster_confirm_title, id))
            .setMessage(getString(R.string.cluster_confirm_body, a.optString("risk"), a.optString("dryRun")))
            .setPositiveButton(R.string.cluster_run) { _, _ -> runAction(a) }
            .setNegativeButton(R.string.common_cancel, null)
            .show()
    }

    private fun runAction(a: JSONObject) {
        val id = a.optString("id")
        worker.execute {
            val result = runCatching { api("POST", "/api/cluster/exec", JSONObject().put("action", id).put("target", "self")) }
            runOnUiThread {
                result.onSuccess { r ->
                    if (r.optBoolean("ok")) design.snackbar(getString(R.string.cluster_done, id))
                    else design.snackbar(getString(R.string.cluster_failed, r.optString("error")), long = true)
                }
                result.onFailure { e -> design.snackbar(getString(R.string.cluster_failed, e.message ?: ""), long = true) }
                load()
            }
        }
    }

    private fun protectionFresh(id: String): Boolean = synchronized(protectionLock) {
        val fetchedAt = protectionFetchedAt[id] ?: 0L
        fetchedAt != 0L && System.currentTimeMillis() - fetchedAt <= PROTECTION_TTL_MS
    }

    private fun protectedSet(id: String): Set<String> =
        synchronized(protectionLock) { protectedByNode[id].orEmpty() }

    /**
     * Fetches GET /api/nodes/<id>/services-protection (forwarded to that phone's
     * GET /api/services-protection) off the UI thread and hands the designated set (or the
     * failure message) to every queued callback on the UI thread. Single-flight per member:
     * toggles made while a fetch is running queue behind it instead of starting parallels.
     */
    private fun fetchProtection(id: String, callback: (Set<String>?, String?) -> Unit) {
        val start = synchronized(protectionLock) {
            val queue = protectionCallbacks.getOrPut(id) { mutableListOf() }
            queue += callback
            if (id in protectionFetching) false else { protectionFetching += id; true }
        }
        if (!start) return
        Thread({
            val result = runCatching {
                parseProtection(api("GET", "/api/nodes/${enc(id)}/services-protection"))
            }
            val services = result.getOrNull()
            val callbacks = synchronized(protectionLock) {
                protectionFetching -= id
                if (services != null) {
                    protectedByNode[id] = services
                    protectionFetchedAt[id] = System.currentTimeMillis()
                }
                protectionCallbacks.remove(id)?.toList().orEmpty()
            }
            val error = result.exceptionOrNull()?.message
            ui.post { callbacks.forEach { it(services, error) } }
        }, "cluster-service-protection").apply { isDaemon = true }.start()
    }

    private fun parseProtection(o: JSONObject): Set<String> {
        val arr = o.optJSONArray("services") ?: JSONArray()
        return (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotEmpty() } }.toSet()
    }

    /**
     * Starts or stops one service on one member phone. The member's designated protected set
     * is checked first (cached 30 s, fetched when stale or never read); a protected service
     * prompts for that phone's service password and is acted on with X-Service-Password
     * through the proxy — never silently. Anything else is POSTed straight away.
     *
     * This function only establishes that the protection set is known (fresh cache, or a
     * fetch first, failing closed while stale, as before); [dispatchMemberServiceOn] then
     * routes the toggle through [ServiceControlCore].
     */
    private fun setMemberServiceOn(id: String, name: String, row: MobileUi.SwitchRow, on: Boolean) {
        if (protectionFresh(id)) {
            dispatchMemberServiceOn(id, name, row, on, protectedService = name in protectedSet(id))
            return
        }
        // Not verified yet: fetch first, then decide. Failing closed here (revert the switch,
        // change nothing) keeps a stale cache from bypassing protection.
        fetchProtection(id) { services, error ->
            when {
                error != null -> {
                    row.set(!on)
                    val msg = getString(R.string.apps_service_password_unavailable)
                    row.row.setSupporting(msg)
                    design.snackbar(msg, long = true)
                }
                else -> dispatchMemberServiceOn(id, name, row, on,
                    protectedService = services != null && name in services)
            }
        }
    }

    /**
     * The core [ServiceControlCore.Input] for one toggle, from the signals already read in
     * this file: the state [memberServiceState] finds for [name] in the cached services
     * list, and whether the member is currently unreachable ([memberServerOff]). The member
     * payload carries only name+state, so installed/module-off/user-stopped keep the core
     * defaults (listed rows exist only for a reported service, and no module-off or
     * user-stopped signal crosses the proxy; daemon presence likewise stays at its default,
     * as it only selects the in-app transport). Protection is known by construction
     * ([dispatchMemberServiceOn] is only reached with a fresh or just-fetched set, rechecked
     * via [protectionFresh]) and no password has been given yet, so a protected service
     * comes back NEEDS_PASSWORD.
     */
    private fun memberServiceDecision(id: String, name: String, on: Boolean, protectedService: Boolean): ServiceControlCore.Decision =
        ServiceControlCore.decide(ServiceControlCore.Input(
            service = name,
            state = ServiceControlCore.parseState(memberServiceState(id, name)),
            action = if (on) ServiceControlCore.Action.START else ServiceControlCore.Action.STOP,
            surface = ServiceControlCore.Surface.CLUSTER,
            protectedService = protectedService,
            hasPassword = false,
            protectionKnown = protectionFresh(id),
            moduleOff = false,
            stoppedByUser = false,
            serverOff = memberServerOff(id),
        ))

    /** The cached reported state for one service on one member, or null (parses as UNKNOWN). */
    private fun memberServiceState(id: String, name: String): String? {
        val services = memberServices[id]?.services ?: return null
        for (i in 0 until services.length()) {
            val s = services.optJSONObject(i) ?: continue
            if (s.optString("name") == name) return s.optString("state")
        }
        return null
    }

    /**
     * Whether the member currently reads as unreachable: its last services read failed, or
     * the last cluster snapshot has it offline — the same `online` flag (default true) that
     * [drawMembers] derives, so a member absent from that snapshot keeps the optimistic
     * default and the toggle falls through to perform's existing failure handling.
     */
    private fun memberServerOff(id: String): Boolean {
        if (memberServices[id]?.failed == true) return true
        val members = lastCluster?.optJSONArray("members") ?: return false
        for (i in 0 until members.length()) {
            val m = members.optJSONObject(i) ?: continue
            if (m.optString("id") == id) return !m.optBoolean("online", true)
        }
        return false
    }

    /**
     * Routes one toggle whose protection set is known by its [ServiceControlCore] decision:
     * NEEDS_PASSWORD -> [promptMemberServicePassword] (its submission is the ALLOW+API call,
     * POSTing through the proxy with X-Service-Password); ALLOW -> [performSetMemberServiceOn]
     * (the proxy POST, as today); any other DENY reverts the switch with the existing failure
     * text. The already-running/stopped and unknown-state denies fall through to perform too:
     * a switch flip never asks for them absent a stale-row race, and perform answers those
     * exactly as before (the proxy/member's idempotent start/stop). Transport is not branched
     * on: on this surface every allowed action is API through the cluster proxy, which the
     * existing executions already encode. No pending/settle feedback is wired here — perform
     * and the password prompt already show starting/stopping, revert on failure or cancel,
     * and settle with their snackbars, as before. Nor is a services reload forced on a deny
     * (perform's failures likewise leave their text on the row until the next read).
     */
    private fun dispatchMemberServiceOn(id: String, name: String, row: MobileUi.SwitchRow, on: Boolean, protectedService: Boolean) {
        val decision = memberServiceDecision(id, name, on, protectedService)
        val compatDeny = decision.reason in setOf(
            ServiceControlCore.REASON_ALREADY_RUNNING,
            ServiceControlCore.REASON_ALREADY_STOPPED,
            ServiceControlCore.REASON_UNKNOWN_STATE,
        )
        when {
            decision.needsPassword -> promptMemberServicePassword(id, name, row, on)
            decision.kind == ServiceControlCore.Kind.DENY && !compatDeny -> {
                row.set(!on)
                val msg = getString(R.string.apps_service_failed, name, decision.reason)
                row.row.setSupporting(msg)
                design.snackbar(msg, long = true)
            }
            else -> performSetMemberServiceOn(id, name, row, on)
        }
    }

    /**
     * The password prompt for a protected service on another phone: the same sheet + secret
     * field pattern as AppsActivity. Cancelling (or closing without success) reverts the
     * switch, which the row has already flipped to the requested state, so the member row's
     * supporting text still describes the pre-toggle state.
     */
    private fun promptMemberServicePassword(id: String, name: String, row: MobileUi.SwitchRow, on: Boolean) {
        val s = design.sheet(getString(R.string.apps_service_password_title, name),
            getString(R.string.apps_service_password_body))
        val field = design.field(s.body, getString(R.string.apps_service_password_field), "", secret = true)
        var done = false
        var busy = false
        s.onClosed = { if (!done) row.set(!on) }
        s.actions(getString(if (on) R.string.apps_service_start_action else R.string.apps_service_stop_action)) {
            field.error(null)
            val password = field.value
            when {
                password.isEmpty() -> { field.error(getString(R.string.apps_service_password_required)); false }
                busy -> false
                else -> {
                    busy = true
                    startProtectedMemberServiceAction(id, name, on, password,
                        onError = { message ->
                            busy = false
                            field.error(message)
                            row.set(!on)
                            row.row.setSupporting(getString(R.string.apps_service_failed, name, message))
                            s.snackbar(message)
                        },
                        onDone = {
                            busy = false
                            done = true
                            s.close()
                            row.set(on)
                            if (on) {
                                row.row.setSupporting(getString(R.string.apps_service_starting))
                                design.snackbar(getString(R.string.apps_service_started, name))
                            } else {
                                row.row.setSupporting(getString(R.string.apps_service_stopping))
                                design.snackbar(getString(R.string.apps_service_stopped_done, name))
                            }
                            loadMemberServices(id)
                        })
                    false // keep the sheet open until the member phone answers
                }
            }
        }
        s.show()
    }

    /** POSTs start/stop for a protected service on a member through the proxy, password header included. */
    private fun startProtectedMemberServiceAction(id: String, name: String, on: Boolean, password: String,
                                                  onError: (String) -> Unit, onDone: () -> Unit) {
        val action = if (on) "start" else "stop"
        val path = "/api/nodes/${enc(id)}/services/${enc(name)}/$action"
        Thread({
            val result = runCatching {
                api("POST", path, JSONObject(), mapOf("X-Service-Password" to password))
            }
            ui.post {
                result.onFailure { e -> onError(e.message ?: e.javaClass.simpleName) }
                result.onSuccess { onDone() }
            }
        }, "cluster-protected-$name").apply { isDaemon = true }.start()
    }

    /**
     * POSTs start/stop for an undesignated service on a member through the proxy
     * (POST /api/nodes/<id>/services/<name>/start|stop). Any failure — refused, unreachable,
     * wrong phone — reverts the switch and puts the reason on the row itself.
     */
    private fun performSetMemberServiceOn(id: String, name: String, row: MobileUi.SwitchRow, on: Boolean) {
        val action = if (on) "start" else "stop"
        val path = "/api/nodes/${enc(id)}/services/${enc(name)}/$action"
        worker.execute {
            val result = runCatching { api("POST", path, JSONObject()) }
            runOnUiThread {
                result.onFailure { e ->
                    row.set(!on)
                    val msg = e.message ?: e.javaClass.simpleName
                    val text = getString(R.string.apps_service_failed, name, msg)
                    row.row.setSupporting(text)
                    design.snackbar(text, long = true)
                }
                result.onSuccess {
                    row.row.setSupporting(getString(if (on) R.string.apps_service_starting else R.string.apps_service_stopping))
                    design.snackbar(getString(if (on) R.string.apps_service_started else R.string.apps_service_stopped_done, name))
                    loadMemberServices(id)
                }
            }
        }
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    /**
     * One call to the phone's own API over loopback, with the app's own dashboard session.
     * Paths under /api/nodes/<id>/… ride the dashboard's cluster proxy to that member (see
     * Dashboard's nodes dispatch and Cluster.proxy, which also forwards X-Service-Password).
     * A non-2xx answer throws with the server's error message.
     */
    private fun api(method: String, path: String, body: JSONObject? = null,
                    headers: Map<String, String> = emptyMap()): JSONObject {
        val (code, text) = request(method, path, body, headers)
        val obj = runCatching { JSONObject(text) }.getOrNull()
            ?: throw IllegalStateException("HTTP $code")
        if (code !in 200..299) throw IllegalStateException(obj.optString("error").ifEmpty { "HTTP $code" })
        return obj
    }

    /** Like [api] for endpoints that answer a bare JSON array (GET /api/services does). */
    private fun apiArray(method: String, path: String): JSONArray {
        val (code, text) = request(method, path, null, emptyMap())
        if (code !in 200..299) {
            val msg = runCatching { JSONObject(text).optString("error") }.getOrNull()
                .orEmpty().ifEmpty { "HTTP $code" }
            throw IllegalStateException(msg)
        }
        return runCatching { JSONArray(text) }.getOrNull()
            ?: throw IllegalStateException("HTTP $code")
    }

    private fun request(method: String, path: String, body: JSONObject?,
                        headers: Map<String, String>): Pair<Int, String> {
        val port = Config(this).dashboardPort
        val conn = URL("http://127.0.0.1:$port$path").openConnection() as HttpURLConnection
        try {
            conn.requestMethod = method
            conn.connectTimeout = 8000
            conn.readTimeout = 30000
            Dashboard.sessionForPhone()?.let { conn.setRequestProperty("Cookie", it) }
            headers.forEach { (key, value) -> conn.setRequestProperty(key, value) }
            if (body != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                conn.outputStream.use { it.write(body.toString().toByteArray()) }
            }
            val code = conn.responseCode
            val text = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader()?.readText().orEmpty()
            return code to text
        } finally {
            conn.disconnect()
        }
    }
}
