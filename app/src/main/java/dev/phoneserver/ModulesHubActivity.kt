package dev.phoneserver

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/** Native Modules hub: installed services with live status and a flagship AdGuard Home entry. */
class ModulesHubActivity : MobileActivity() {
    private lateinit var cfg: Config
    private lateinit var paths: Paths
    private lateinit var apps: Apps
    private lateinit var alpine: Alpine
    private val p get() = design.p

    private lateinit var summaryRow: LinearLayout
    private lateinit var adguardPill: MobileUi.Pill
    private lateinit var adguardDetail: TextView
    private lateinit var listHost: LinearLayout
    private lateinit var emptyView: View
    private lateinit var search: EditText
    private val pills = linkedMapOf<String, MobileUi.Pill>()
    private val details = linkedMapOf<String, TextView>()
    private var query = ""

    private val worker = Executors.newSingleThreadExecutor()
    private val ui = Handler(Looper.getMainLooper())
    @Volatile private var refreshing = false
    private val tick = object : Runnable {
        override fun run() {
            refresh()
            ui.postDelayed(this, 4000)
        }
    }

    companion object {
        fun open(activity: Activity) {
            activity.startActivity(Intent(activity, ModulesHubActivity::class.java))
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        cfg = Config(this)
        paths = Paths(this)
        paths.ensure()
        apps = Apps(this, paths)
        alpine = Alpine(this, paths)

        val page = design.page(
            null,
            getString(R.string.modules_hub_title),
            getString(R.string.modules_hub_subtitle),
            back = true
        )
        design.topAction(Icon.Refresh, getString(R.string.common_refresh)) {
            design.haptic(page, Haptic.Tick)
            refresh(force = true)
            design.snackbar(getString(R.string.modules_hub_refresh_done), host = page)
        }

        summaryRow = design.row().apply {
            background = design.shape(p.surfaceContainer, Shape.XL - 8)
            setPadding(design.dp(Space.MD), design.dp(Space.MD), design.dp(Space.MD), design.dp(Space.MD))
            gravity = Gravity.CENTER_VERTICAL
        }
        page.addView(summaryRow, design.lp())

        page.addView(design.header(getString(R.string.modules_hub_adguard_title)))
        page.addView(buildAdguardHero(), design.lp(top = Space.XS))

        page.addView(design.header(getString(R.string.modules_hub_all_title)))
        search = EditText(this).apply {
            hint = getString(R.string.modules_hub_search_hint)
            setSingleLine(true)
            textSize = 15f
            setTextColor(p.onSurface)
            setHintTextColor(p.onSurfaceVariant)
            setBackgroundColor(android.graphics.Color.TRANSPARENT)
            setPadding(0, 0, 0, 0)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            contentDescription = getString(R.string.modules_hub_search_hint)
        }
        val searchBox = design.row().apply {
            background = design.shape(p.surfaceContainerHigh, Shape.FULL)
            setPadding(design.dp(Space.MD), design.dp(Space.XS), design.dp(Space.MD), design.dp(Space.XS))
            minimumHeight = design.dp(48)
            gravity = Gravity.CENTER_VERTICAL
        }
        searchBox.addView(design.icon(Icon.Search, p.onSurfaceVariant, 18), design.lp(design.dp(18), design.dp(18), end = Space.SM))
        searchBox.addView(search, design.lp(0, -2, 1f))
        page.addView(searchBox, design.lp(bottom = Space.SM))
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                query = s?.toString()?.trim()?.lowercase().orEmpty()
                renderModules()
            }
        })

        listHost = design.column()
        page.addView(listHost)
        emptyView = design.state(
            Icon.Apps,
            getString(R.string.modules_hub_empty_title),
            getString(R.string.modules_hub_empty_body),
            tone = Tone.Neutral
        )
        page.addView(emptyView)
        refresh()
    }

    private fun buildAdguardHero(): LinearLayout {
        val card = design.column().apply {
            background = design.shape(p.surfaceContainer, Shape.XL - 8)
            setPadding(design.dp(Space.MD), design.dp(Space.MD), design.dp(Space.MD), design.dp(Space.MD))
        }
        val top = design.row().apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(design.iconBadge(Icon.Shield, bg = p.primaryContainer, fg = p.onPrimaryContainer, sizeDp = 48), design.lp(design.dp(48), design.dp(48), end = Space.MD))
        val texts = design.column()
        texts.addView(design.text(getString(R.string.modules_hub_adguard_title), TypeStyle.TitleMedium))
        texts.addView(design.text(getString(R.string.modules_hub_adguard_body), TypeStyle.BodySmall, p.onSurfaceVariant))
        top.addView(texts, design.lp(0, -2, 1f))
        adguardPill = design.pill(getString(R.string.modules_hub_state_attention), Tone.Warning)
        top.addView(adguardPill, design.lp())
        card.addView(top)
        adguardDetail = design.text("", TypeStyle.LabelMedium, p.onSurfaceVariant).apply {
            setPadding(0, design.dp(Space.SM), 0, 0)
        }
        card.addView(adguardDetail)
        val actions = design.row().apply { setPadding(0, design.dp(Space.SM), 0, 0) }
        actions.addView(design.button(getString(R.string.modules_hub_adguard_open), ButtonKind.Filled, compact = true) {
            design.haptic(actions, Haptic.Confirm)
            AdGuardHomeActivity.open(this)
        }, design.lp(0, -2, 1f, end = Space.XS))
        actions.addView(design.button(getString(R.string.modules_hub_adguard_web), ButtonKind.Outlined, compact = true) {
            openModule(apps.catalog.firstOrNull { it.id == "adguard" })
        }, design.lp(0, -2, 1f, start = Space.XS))
        card.addView(actions)
        return card
    }

    override fun onResumeUnlocked() {
        ui.removeCallbacks(tick)
        ui.post(tick)
    }

    override fun onPause() {
        super.onPause()
        ui.removeCallbacks(tick)
    }

    override fun onDestroy() {
        ui.removeCallbacks(tick)
        worker.shutdownNow()
        super.onDestroy()
    }

    private fun refresh(force: Boolean = false) {
        if (refreshing && !force) return
        refreshing = true
        worker.execute {
            val installed = apps.installed()
            val daemons = runCatching { ServerService.supervisor?.daemons?.toList().orEmpty() }.getOrDefault(emptyList())
            val states = installed.map { app ->
                val names = app.services.map { it.name }.toSet()
                val matching = daemons.filter { it.spec.name in names }
                val running = matching.count { it.state == Supervisor.State.RUNNING }
                Triple(app.id, running, matching.isNotEmpty())
            }
            val ag = runCatching { api("GET", "/api/adguard/overview") }.getOrNull()
            ui.post {
                refreshing = false
                if (isFinishing || isDestroyed) return@post
                paintSummary(installed.size, states)
                paintAdguard(ag)
                renderModules(installed, states)
            }
        }
    }

    private fun paintSummary(total: Int, states: List<Triple<String, Int, Boolean>>) {
        summaryRow.removeAllViews()
        val running = states.count { it.second > 0 }
        val attention = states.count { it.second == 0 && it.third }
        summaryRow.addView(summaryStat(getString(R.string.modules_hub_summary_running), running.toString(), Tone.Success), design.lp(0, -2, 1f))
        summaryRow.addView(summaryStat(getString(R.string.modules_hub_summary_installed), total.toString(), Tone.Neutral), design.lp(0, -2, 1f))
        summaryRow.addView(summaryStat(getString(R.string.modules_hub_summary_attention), attention.toString(), if (attention > 0) Tone.Warning else Tone.Neutral), design.lp(0, -2, 1f))
    }

    private fun summaryStat(label: String, value: String, tone: Tone): LinearLayout = design.column().apply {
        gravity = Gravity.CENTER
        addView(design.text(value, TypeStyle.HeadlineSmall, when (tone) {
            Tone.Success -> p.primary
            Tone.Warning -> p.warning
            else -> p.onSurface
        }).apply { gravity = Gravity.CENTER })
        addView(design.text(label, TypeStyle.LabelSmall, p.onSurfaceVariant).apply { gravity = Gravity.CENTER })
    }

    private fun paintAdguard(ag: JSONObject?) {
        if (ag == null || !ag.optBoolean("available", false)) {
            adguardPill.set(getString(R.string.modules_hub_state_attention), Tone.Warning)
            adguardDetail.text = getString(R.string.adguard_offline_title)
            return
        }
        val on = ag.optBoolean("protectionEnabled", false)
        adguardPill.set(
            getString(if (on) R.string.adguard_protection_on else R.string.adguard_protection_off),
            if (on) Tone.Success else Tone.Warning
        )
        val queries = numberText(ag.optLong("totalQueries", 0))
        val blocked = numberText(ag.optLong("blockedQueries", 0))
        val rate = ag.optString("blockRate", "0.0")
        adguardDetail.text = getString(R.string.adguard_hero_stats, queries, blocked, rate)
    }

    private fun renderModules(installed: List<AppDef> = apps.installed(), states: List<Triple<String, Int, Boolean>>? = null) {
        val stateMap = (states ?: installed.map { app ->
            val names = app.services.map { it.name }.toSet()
            val daemons = runCatching { ServerService.supervisor?.daemons?.toList().orEmpty() }.getOrDefault(emptyList())
            val matching = daemons.filter { it.spec.name in names }
            Triple(app.id, matching.count { it.state == Supervisor.State.RUNNING }, matching.isNotEmpty())
        }).associateBy { it.first }
        val filtered = installed.filter {
            query.isEmpty() || it.name.lowercase().contains(query) || it.description.lowercase().contains(query) || it.category.lowercase().contains(query)
        }.sortedWith(compareBy({ stateMap[it.id]?.second == 0 }, { it.name.lowercase() }))

        listHost.removeAllViews()
        pills.clear()
        details.clear()
        emptyView.visibility = if (installed.isEmpty()) View.VISIBLE else View.GONE
        if (filtered.isEmpty()) {
            if (installed.isNotEmpty()) {
                listHost.addView(design.state(Icon.Search, getString(R.string.adguard_empty_list), "", tone = Tone.Neutral), design.lp(top = Space.SM))
            }
            return
        }
        for (app in filtered) {
            val st = stateMap[app.id]
            val running = st != null && st.second > 0
            val card = design.row().apply {
                background = design.shape(p.surfaceContainer, Shape.XL - 12)
                setPadding(design.dp(Space.MD), design.dp(Space.MD), design.dp(Space.MD), design.dp(Space.MD))
                gravity = Gravity.CENTER_VERTICAL
                isClickable = true
                isFocusable = true
                foreground = design.ripple(design.shape(android.graphics.Color.TRANSPARENT, Shape.XL - 12), design.shape(android.graphics.Color.WHITE, Shape.XL - 12))
                setOnClickListener {
                    design.haptic(this, Haptic.Confirm)
                    if (app.id == "adguard") AdGuardHomeActivity.open(this@ModulesHubActivity) else openModule(app)
                }
            }
            val icon = when (app.id) {
                "adguard" -> Icon.Shield
                "ssh" -> Icon.Terminal
                "caddy", "nginx" -> Icon.Globe
                "cloudflared", "tailscale" -> Icon.Network
                "filetransfer" -> Icon.Folder
                "jellyfin", "qbittorrent" -> Icon.Server
                else -> Icon.Apps
            }
            card.addView(design.iconBadge(icon, bg = if (running) p.secondaryContainer else p.surfaceContainerHigh, fg = if (running) p.onSecondaryContainer else p.onSurfaceVariant, sizeDp = 40), design.lp(design.dp(40), design.dp(40), end = Space.MD))
            val texts = design.column()
            texts.addView(design.text(app.name, TypeStyle.TitleSmall).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
            val desc = design.text(app.description, TypeStyle.BodySmall, p.onSurfaceVariant).apply {
                maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END
            }
            texts.addView(desc)
            val meta = design.text(app.category.replaceFirstChar { it.uppercase() }, TypeStyle.LabelSmall, p.onSurfaceVariant).apply {
                setPadding(0, design.dp(Space.XS), 0, 0)
            }
            texts.addView(meta)
            details[app.id] = meta
            card.addView(texts, design.lp(0, -2, 1f))
            val pill = design.pill("", if (running) Tone.Success else Tone.Warning)
            pills[app.id] = pill
            card.addView(pill, design.lp(start = Space.SM))
            listHost.addView(card, design.lp(top = Space.SM))
        }
        paintModuleStates(filtered, stateMap)
    }

    private fun paintModuleStates(filtered: List<AppDef>, stateMap: Map<String, Triple<String, Int, Boolean>>) {
        for (app in filtered) {
            val st = stateMap[app.id] ?: continue
            val pill = pills[app.id] ?: continue
            val running = st.second > 0
            pill.set(
                getString(if (running) R.string.modules_hub_state_running else R.string.modules_hub_state_stopped),
                if (running) Tone.Success else if (st.third) Tone.Warning else Tone.Neutral
            )
            val meta = details[app.id] ?: continue
            meta.text = if (st.third) getString(R.string.modules_hub_services, st.second) + " · " + app.category.replaceFirstChar { it.uppercase() }
            else app.category.replaceFirstChar { it.uppercase() }
        }
    }

    private fun openModule(app: AppDef?) {
        if (app == null) return
        if (app.id == "adguard") {
            AdGuardHomeActivity.open(this)
            return
        }
        val yaml = app.open?.config?.let { rel -> File(alpine.root, rel.trimStart('/')) }?.takeIf { it.isFile }?.readText()
        val spec = ModuleOpenCore.effective(app.open, yaml)
        val tailnet = runCatching { Tailscale(paths, cfg).status().optString("dnsName") }.getOrNull()
        val url = ModuleOpenCore.url(spec, app.port, "127.0.0.1", tailnet)
        val connection = app.connection
        if (spec?.auth.equals("basic", ignoreCase = true) && connection != null) {
            val password = connection.password(alpine.root)
            if (password == null) {
                design.snackbar(getString(R.string.modules_hub_web_not_ready, app.name), host = listHost)
            } else {
                val authed = ModuleOpenCore.withCredentials(url, connection.resolveUsername(alpine.root), password)
                DashboardActivity.openModule(this, authed)
            }
        } else {
            runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                .onFailure { design.snackbar(getString(R.string.modules_hub_no_browser), host = listHost) }
        }
    }

    private fun numberText(value: Long): String {
        if (value >= 1_000_000) return String.format("%.1fM", value / 1_000_000.0)
        if (value >= 10_000) return String.format("%.1fK", value / 1_000.0)
        return value.toString()
    }

    private fun api(method: String, path: String, body: String? = null): JSONObject {
        val c = URL("http://127.0.0.1:${cfg.dashboardPort}$path").openConnection() as HttpURLConnection
        c.requestMethod = method
        c.connectTimeout = 4000
        c.readTimeout = 8000
        c.setRequestProperty("Accept", "application/json")
        c.setRequestProperty("Cookie", Dashboard.sessionForPhone())
        if (body != null) {
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        }
        val code = c.responseCode
        val stream = if (code in 200..299) c.inputStream else c.errorStream
        val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
        if (code !in 200..299) throw IllegalStateException(text.take(200).ifEmpty { "HTTP $code" })
        return JSONObject(text)
    }
}
