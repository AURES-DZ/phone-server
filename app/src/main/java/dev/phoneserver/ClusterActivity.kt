package dev.phoneserver

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * Native cluster screen: the phones in the cluster, the cluster-wide edition, and the allowlisted
 * quick actions (GET /api/cluster/commands) run on this phone through the local dashboard's own
 * session over loopback. It mirrors the dashboard's Control center without a WebView; running an
 * action on another phone goes from the web dashboard through /api/nodes/<id>/cluster/exec.
 * The client only ever picks an id from the catalog — never a command.
 */
class ClusterActivity : MobileActivity() {
    companion object {
        fun open(activity: Activity) = activity.startActivity(Intent(activity, ClusterActivity::class.java))
    }

    private val worker = Executors.newSingleThreadExecutor()
    private lateinit var status: TextView
    private lateinit var selfRow: MobileUi.ListRow
    private lateinit var membersGroup: MobileUi.GroupLayout
    private lateinit var actionsGroup: MobileUi.GroupLayout
    private var catalog = JSONArray()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val page = design.page(ClusterActivity::class.java, getString(R.string.cluster_title), getString(R.string.cluster_subtitle), back = true)
        status = design.text(getString(R.string.cluster_loading), TypeStyle.BodyMedium, design.p.onSurfaceVariant)
        page.addView(status, design.lp(bottom = Space.SM))

        val self = design.group(page, getString(R.string.cluster_self))
        selfRow = design.listRow(Icon.Nodes, "", getString(R.string.cluster_loading))
        self.item(selfRow.view)

        membersGroup = design.group(page, getString(R.string.cluster_members))
        actionsGroup = design.group(page, getString(R.string.cluster_actions))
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
                    drawSelf(cluster, edition)
                    drawMembers(cluster)
                    drawActions()
                }
            }
        }
    }

    private fun drawSelf(cluster: JSONObject, edition: JSONObject?) {
        val self = cluster.optJSONObject("self")
        selfRow.setTitle(self?.optString("name").orEmpty().ifEmpty { getString(R.string.cluster_self) })
        val bits = mutableListOf("Phone Server ${self?.optString("version").orEmpty()}")
        edition?.optString("mode")?.let { bits.add(getString(R.string.cluster_edition) + ": " + it) }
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
            // Display-only on purpose: the quick-action catalog runs on this phone only
            // (target=self in runAction), so a remote member's row offers no action. The
            // supporting line says so instead of letting the row imply per-member control.
            val supporting = listOf(m.optString("model"), getString(R.string.cluster_member_status_only))
                .filter { it.isNotEmpty() }.joinToString(" · ")
            val row = design.listRow(Icon.Nodes, m.optString("name"), supporting,
                trailing = Trailing.None, value = if (online) "" else getString(R.string.cluster_offline))
            row.setEnabled(online)
            membersGroup.item(row.view)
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

    /** One call to the phone's own API over loopback, with the app's own dashboard session. */
    private fun api(method: String, path: String, body: JSONObject? = null): JSONObject {
        val port = Config(this).dashboardPort
        val conn = URL("http://127.0.0.1:$port$path").openConnection() as HttpURLConnection
        try {
            conn.requestMethod = method
            conn.connectTimeout = 8000
            conn.readTimeout = 30000
            Dashboard.sessionForPhone()?.let { conn.setRequestProperty("Cookie", it) }
            if (body != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                conn.outputStream.use { it.write(body.toString().toByteArray()) }
            }
            val code = conn.responseCode
            val text = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader()?.readText().orEmpty()
            val obj = runCatching { JSONObject(text) }.getOrNull()
                ?: throw IllegalStateException("HTTP $code")
            if (code !in 200..299) throw IllegalStateException(obj.optString("error").ifEmpty { "HTTP $code" })
            return obj
        } finally {
            conn.disconnect()
        }
    }
}
