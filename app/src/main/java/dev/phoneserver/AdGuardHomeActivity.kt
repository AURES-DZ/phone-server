package dev.phoneserver

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Executors

/** Flagship native AdGuard Home dashboard: overview, query log, filters, clients and settings. */
class AdGuardHomeActivity : MobileActivity() {
    private lateinit var cfg: Config
    private lateinit var paths: Paths
    private lateinit var alpine: Alpine
    private lateinit var apps: Apps
    private val p get() = design.p

    private lateinit var pill: MobileUi.Pill
    private lateinit var versionLabel: TextView
    private lateinit var protectionRow: MobileUi.SwitchRow
    private lateinit var errorBanner: MobileUi.Banner
    private lateinit var statsHost: LinearLayout
    private lateinit var tabRow: LinearLayout
    private lateinit var content: LinearLayout
    private lateinit var loadingView: LinearLayout
    private lateinit var offlineView: LinearLayout
    private var tab = 0
    private var suppressToggle = false

    private var overview: JSONObject? = null
    private var queryLog: JSONObject? = null
    private var filters: JSONObject? = null
    private var clients: JSONObject? = null
    private var rewrites: JSONObject? = null
    private var dns: JSONObject? = null
    private var dhcp: JSONObject? = null
    private var blockedServices: JSONObject? = null
    private var system: JSONObject? = null
    private var safeSearch: JSONObject? = null
    private val blockedIds = mutableSetOf<String>()
    private var queryLimit = 50
    private var lastError: String? = null

    private var queryFilter = ""
    private var querySearch = ""
    private lateinit var searchField: EditText

    private val worker = Executors.newSingleThreadExecutor()
    private val ui = Handler(Looper.getMainLooper())
    @Volatile private var loading = false
    private val tick = object : Runnable {
        override fun run() {
            refreshTab()
            ui.postDelayed(this, 15000)
        }
    }

    companion object {
        private const val EXTRA_TAB = "tab"
        fun open(activity: Activity) {
            activity.startActivity(Intent(activity, AdGuardHomeActivity::class.java))
        }
        fun open(activity: Activity, tab: Int) {
            activity.startActivity(Intent(activity, AdGuardHomeActivity::class.java).putExtra(EXTRA_TAB, tab))
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        cfg = Config(this)
        paths = Paths(this)
        paths.ensure()
        alpine = Alpine(this, paths)
        apps = Apps(this, paths)
        tab = intent.getIntExtra(EXTRA_TAB, 0).coerceIn(0, 4)

        val page = design.page(
            null,
            getString(R.string.adguard_home_title),
            getString(R.string.adguard_home_subtitle),
            back = true
        )
        design.topAction(Icon.Refresh, getString(R.string.common_refresh)) {
            design.haptic(page, Haptic.Tick)
            refreshTab(force = true)
        }

        // Hero header with protection switch.
        val hero = design.card(CardKind.Elevated)
        val head = design.row().apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(design.iconBadge(Icon.Shield, bg = p.primaryContainer, fg = p.onPrimaryContainer, sizeDp = 44), design.lp(design.dp(44), design.dp(44), end = Space.MD))
        val titles = design.column()
        titles.addView(design.text(getString(R.string.adguard_home_title), TypeStyle.TitleMedium))
        versionLabel = design.text("", TypeStyle.BodySmall, p.onSurfaceVariant)
        titles.addView(versionLabel)
        head.addView(titles, design.lp(0, -2, 1f))
        pill = design.pill(getString(R.string.adguard_loading), Tone.Neutral)
        head.addView(pill.view)
        hero.addView(head)
        protectionRow = design.switchRow(Icon.Shield, getString(R.string.adguard_protection), getString(R.string.adguard_loading), false) { on ->
            if (!suppressToggle) setProtection(on)
        }
        hero.addView(protectionRow.view, design.lp(top = Space.SM))
        page.addView(hero, design.lp(top = Space.XS))

        errorBanner = design.banner(Tone.Error, Icon.Warning, getString(R.string.adguard_error_title), null, getString(R.string.common_retry)) { refreshTab(force = true) }
        errorBanner.view.visibility = View.GONE
        page.addView(errorBanner.view, design.lp(top = Space.SM))

        statsHost = design.column()
        page.addView(statsHost, design.lp(top = Space.SM))

        tabRow = design.row()
        val tabsScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(tabRow)
        }
        page.addView(tabsScroll, design.lp(top = Space.MD))
        rebuildTabs()

        loadingView = design.loading(getString(R.string.adguard_loading))
        page.addView(loadingView)
        offlineView = design.state(
            Icon.Shield,
            getString(R.string.adguard_offline_title),
            getString(R.string.adguard_offline_body),
            getString(R.string.common_retry),
            tone = Tone.Warning
        ) { refreshTab(force = true) }
        page.addView(offlineView)
        content = design.column()
        page.addView(content)

        refreshTab()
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

    private fun rebuildTabs() {
        tabRow.removeAllViews()
        val labels = listOf(
            getString(R.string.adguard_tab_overview),
            getString(R.string.adguard_tab_queries),
            getString(R.string.adguard_tab_filters),
            getString(R.string.adguard_tab_clients),
            getString(R.string.adguard_tab_settings)
        )
        labels.forEachIndexed { i, label ->
            val on = i == tab
            val chip = design.text(label, TypeStyle.LabelLarge).apply {
                setPadding(design.dp(14), design.dp(9), design.dp(14), design.dp(9))
                background = design.shape(if (on) p.secondaryContainer else p.surfaceHigh, Shape.FULL)
                setTextColor(if (on) p.onSecondaryContainer else p.onSurfaceVariant)
                isClickable = true
                isFocusable = true
                isSelected = on
                design.role(this, "android.widget.Button")
                setOnClickListener {
                    if (tab != i) {
                        design.haptic(this, Haptic.Tick)
                        tab = i
                        rebuildTabs()
                        renderContent()
                        refreshTab()
                    }
                }
            }
            tabRow.addView(chip, design.lp(end = Space.XS))
        }
    }

    private fun selectTab(index: Int) {
        tab = index
        rebuildTabs()
        renderContent()
        refreshTab()
    }

    private fun refreshTab(force: Boolean = false) {
        if (loading && !force) return
        loading = true
        val current = tab
        worker.execute {
            val res = runCatching {
                val ov = api("GET", "/api/adguard/overview")
                overview = ov
                if (current == 1) {
                    val params = StringBuilder("/api/adguard/querylog?limit=$queryLimit")
                    if (queryFilter.isNotEmpty()) params.append("&response_status=").append(queryFilter)
                    if (querySearch.isNotEmpty()) params.append("&search=").append(URLEncoder.encode(querySearch, "UTF-8"))
                    queryLog = api("GET", params.toString())
                } else if (current == 2) {
                    filters = api("GET", "/api/adguard/filters")
                } else if (current == 3) {
                    clients = api("GET", "/api/adguard/clients")
                    rewrites = api("GET", "/api/adguard/rewrites")
                } else if (current == 4) {
                    dns = api("GET", "/api/adguard/dns")
                    dhcp = api("GET", "/api/adguard/dhcp")
                    val bs = api("GET", "/api/adguard/blocked-services")
                    blockedServices = bs
                    blockedIds.clear()
                    bs.optJSONArray("ids")?.let { a -> for (i in 0 until a.length()) blockedIds.add(a.optString(i)) }
                    safeSearch = api("GET", "/api/adguard/safe-search")
                    system = api("GET", "/api/adguard/system")
                }
                lastError = null
                "ok"
            }.getOrElse { e ->
                lastError = e.message ?: e.javaClass.simpleName
                "err"
            }
            ui.post {
                loading = false
                if (isFinishing || isDestroyed) return@post
                paintHeader()
                paintStats()
                errorBanner.view.visibility = if (lastError != null && overview?.optBoolean("available", false) == true) View.VISIBLE else View.GONE
                errorBanner.set(Tone.Error, Icon.Warning, getString(R.string.adguard_error_title), lastError)
                renderContent()
            }
        }
    }

    private fun paintHeader() {
        val ov = overview
        val avail = ov?.optBoolean("available", false) == true
        protectionRow.setEnabled(avail)
        if (!avail) {
            versionLabel.text = getString(R.string.adguard_not_available)
            pill.set(getString(R.string.adguard_state_offline), Tone.Warning)
            protectionRow.set(false, animate = false)
            return
        }
        val version = ov?.optString("version").orEmpty()
        versionLabel.text = if (version.isEmpty()) getString(R.string.adguard_version_unknown) else getString(R.string.adguard_version, version)
        val on = ov?.optBoolean("protectionEnabled", false) == true
        val running = ov?.optBoolean("running", false) == true
        pill.set(
            if (!running) getString(R.string.adguard_state_offline)
            else if (on) getString(R.string.adguard_protection_on)
            else getString(R.string.adguard_protection_off),
            if (running && on) Tone.Success else Tone.Warning
        )
        suppressToggle = true
        protectionRow.set(on, animate = true)
        suppressToggle = false
        protectionRow.setEnabled(true)
        protectionRow.row.setSupporting(
            if (on) getString(R.string.adguard_protection_detail_on) else getString(R.string.adguard_protection_detail_off)
        )
    }

    private fun paintStats() {
        statsHost.removeAllViews()
        val ov = overview
        if (ov == null || !ov.optBoolean("available", false)) {
            statsHost.visibility = View.GONE
            return
        }
        statsHost.visibility = View.VISIBLE
        val total = ov.optLong("totalQueries", 0)
        val blocked = ov.optLong("blockedQueries", 0)
        val rate = ov.optDouble("blockRate", 0.0).toFloat()
        val avg = ov.optDouble("avgProcessingMs", 0.0)
        val g1 = design.gaugeTile(Icon.Globe, getString(R.string.adguard_stat_queries), ring = false)
        g1.set(numberText(total), getString(R.string.adguard_stat_queries_caption), null, Tone.Primary)
        val g2 = design.gaugeTile(Icon.Shield, getString(R.string.adguard_stat_blocked), ring = false)
        g2.set(numberText(blocked), getString(R.string.adguard_stat_blocked_caption), null, Tone.Warning)
        val g3 = design.gaugeTile(Icon.Tune, getString(R.string.adguard_stat_rate))
        g3.set(String.format("%.1f%%", rate), getString(R.string.adguard_stat_rate_caption), (rate / 100f).coerceIn(0f, 1f), Tone.Success)
        val g4 = design.gaugeTile(Icon.Clock, getString(R.string.adguard_stat_latency), ring = false)
        g4.set(String.format("%.1f ms", avg), getString(R.string.adguard_stat_latency_caption), null, Tone.Neutral)
        design.grid(statsHost, listOf(g1.view, g2.view, g3.view, g4.view))
    }

    private fun renderContent() {
        val ov = overview
        val avail = ov?.optBoolean("available", false) == true
        content.removeAllViews()
        loadingView.visibility = if (overview == null && loading) View.VISIBLE else View.GONE
        offlineView.visibility = if (overview != null && !avail) View.VISIBLE else View.GONE
        if (!avail) return
        when (tab) {
            0 -> renderOverview(ov!!)
            1 -> renderQueries()
            2 -> renderFilters()
            3 -> renderClients()
            4 -> renderSettings()
        }
    }

    private fun renderOverview(ov: JSONObject) {
        content.addView(sectionTitle(getString(R.string.adguard_series_title)))
        content.addView(seriesCard(ov))

        content.addView(sectionTitle(getString(R.string.adguard_top_domains)))
        content.addView(topListCard(ov.optJSONArray("topDomains"), Icon.Globe))

        content.addView(sectionTitle(getString(R.string.adguard_top_blocked)))
        content.addView(topListCard(ov.optJSONArray("topBlocked"), Icon.Shield))

        content.addView(sectionTitle(getString(R.string.adguard_top_clients)))
        content.addView(topListCard(ov.optJSONArray("topClients"), Icon.Nodes))

        content.addView(sectionTitle(getString(R.string.adguard_upstream_latency)))
        content.addView(topListCard(ov.optJSONArray("avgUpstreams"), Icon.Network))

        val filtersEnabled = ov.optInt("filtersEnabled", 0)
        val filtersTotal = ov.optInt("filtersTotal", 0)
        val rules = ov.optLong("rulesTotal", 0)
        val quick = design.card(CardKind.Filled)
        quick.addView(design.listRow(Icon.Layers, getString(R.string.adguard_filters_title), getString(R.string.adguard_filters_enabled, filtersEnabled, filtersTotal), value = getString(R.string.adguard_rules_count, numberText(rules)), action = { selectTab(2) }).view)
        quick.addView(design.listRow(Icon.Nodes, getString(R.string.adguard_clients_title), getString(R.string.adguard_clients_summary, ov.optInt("clientsCount", 0), ov.optInt("rewritesCount", 0)), action = { selectTab(3) }).view)
        content.addView(quick, design.lp(top = Space.MD))
    }

    private fun seriesCard(ov: JSONObject): View {
        val card = design.card(CardKind.Filled)
        val q = arrLongs(ov.optJSONArray("dnsQueriesSeries"))
        val b = arrLongs(ov.optJSONArray("blockedSeries"))
        val n = maxOf(q.size, b.size)
        if (n == 0) {
            card.addView(design.text(getString(R.string.adguard_empty_list), TypeStyle.BodySmall, p.onSurfaceVariant))
            return card
        }
        val max = maxOf(1L, q.maxOrNull() ?: 1L)
        val bars = design.row().apply {
            gravity = Gravity.BOTTOM
            minimumHeight = design.dp(96)
        }
        val take = minOf(n, 24)
        val start = n - take
        for (i in start until n) {
            val total = q.getOrElse(i) { 0L }
            val blocked = b.getOrElse(i) { 0L }
            val col = design.column().apply {
                gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
            }
            val stack = design.column().apply {
                gravity = Gravity.BOTTOM
                minimumHeight = design.dp(((total.toFloat() / max) * 80f).toInt().coerceAtLeast(3))
            }
            val blockedH = if (total > 0) ((blocked.toFloat() / total) * ((total.toFloat() / max) * 80f)).toInt() else 0
            val allowedH = (((total.toFloat() / max) * 80f).toInt() - blockedH).coerceAtLeast(0)
            stack.addView(View(this).apply { background = design.shape(p.warning, Shape.SM); layoutParams = LinearLayout.LayoutParams(design.dp(8), design.dp(blockedH.coerceAtLeast(if (blockedH > 0) 2 else 0))) })
            stack.addView(View(this).apply { background = design.shape(p.primary, Shape.SM); layoutParams = LinearLayout.LayoutParams(design.dp(8), design.dp(allowedH.coerceAtLeast(1))) })
            col.addView(stack)
            bars.addView(col)
        }
        card.addView(bars)
        val legend = design.row().apply {
            setPadding(0, design.dp(Space.SM), 0, 0)
            gravity = Gravity.CENTER_VERTICAL
        }
        legend.addView(design.icon(Icon.Check, p.primary, 12), design.lp(design.dp(12), design.dp(12), end = Space.XS))
        legend.addView(design.text(getString(R.string.adguard_legend_queries), TypeStyle.LabelSmall, p.onSurfaceVariant), design.lp(0, -2, 1f))
        legend.addView(design.icon(Icon.Shield, p.warning, 12), design.lp(design.dp(12), design.dp(12), end = Space.XS))
        legend.addView(design.text(getString(R.string.adguard_legend_blocked), TypeStyle.LabelSmall, p.onSurfaceVariant))
        card.addView(legend)
        return card
    }

    private fun topListCard(array: JSONArray?, icon: Icon): View {
        val card = design.card(CardKind.Filled)
        if (array == null || array.length() == 0) {
            card.addView(design.text(getString(R.string.adguard_empty_list), TypeStyle.BodySmall, p.onSurfaceVariant))
            return card
        }
        var max = 1L
        for (i in 0 until array.length()) max = maxOf(max, array.optJSONObject(i)?.optLong("count", 0) ?: 0L)
        val count = minOf(array.length(), 5)
        for (i in 0 until count) {
            val o = array.optJSONObject(i) ?: continue
            val name = o.optString("name").ifEmpty { getString(R.string.adguard_unknown) }
            val value = o.optLong("count", 0)
            val row = design.row().apply {
                setPadding(0, design.dp(Space.XS), 0, design.dp(Space.XS))
                gravity = Gravity.CENTER_VERTICAL
            }
            row.addView(design.icon(icon, p.onSurfaceVariant, 16), design.lp(design.dp(16), design.dp(16), end = Space.SM))
            val col = design.column()
            col.addView(design.text(name, TypeStyle.BodyMedium).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
            val track = View(this).apply {
                background = design.shape(p.surfaceHighest, Shape.FULL)
                layoutParams = LinearLayout.LayoutParams(-1, design.dp(5))
            }
            val fillProgress = (value.toFloat() / max).coerceIn(0f, 1f)
            val bar = design.row().apply {
                background = design.shape(p.primary, Shape.FULL)
                layoutParams = LinearLayout.LayoutParams(design.dp(240), design.dp(5))
            }
            // Use a lightweight horizontal progress bar painted by weight.
            val outer = design.row().apply {
                background = design.shape(p.surfaceHighest, Shape.FULL)
                layoutParams = LinearLayout.LayoutParams(-1, design.dp(5))
            }
            if (fillProgress > 0f) {
                outer.addView(View(this).apply {
                    background = design.shape(p.primary, Shape.FULL)
                    layoutParams = LinearLayout.LayoutParams(0, design.dp(5), fillProgress)
                })
            }
            if (fillProgress < 1f) outer.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(0, design.dp(5), 1f - fillProgress) })
            col.addView(outer, design.lp(top = Space.XS))
            row.addView(col, design.lp(0, -2, 1f))
            row.addView(design.text(numberText(value), TypeStyle.LabelLarge, p.onSurfaceVariant), design.lp(start = Space.SM))
            card.addView(row)
        }
        return card
    }

    private fun renderQueries() {
        val row = design.row().apply { gravity = Gravity.CENTER_VERTICAL }
        row.addView(filterChip(getString(R.string.adguard_queries_all), "") { queryFilter = ""; queryLimit = 50; selectTab(1) }, design.lp(end = Space.XS))
        row.addView(filterChip(getString(R.string.adguard_filter_blocked), "blocked") { queryFilter = "blocked"; queryLimit = 50; selectTab(1) }, design.lp(end = Space.XS))
        row.addView(filterChip(getString(R.string.adguard_filter_allowed), "allowed") { queryFilter = "allowed"; queryLimit = 50; selectTab(1) })
        content.addView(row)

        val searchBox = design.row().apply {
            background = design.shape(p.surfaceHigh, Shape.FULL)
            setPadding(design.dp(Space.MD), 0, design.dp(Space.MD), 0)
            minimumHeight = design.dp(48)
            gravity = Gravity.CENTER_VERTICAL
        }
        searchBox.addView(design.icon(Icon.Search, p.onSurfaceVariant, 18), design.lp(design.dp(18), design.dp(18), end = Space.SM))
        searchField = EditText(this).apply {
            hint = getString(R.string.adguard_search_queries)
            setSingleLine(true)
            textSize = 15f
            setTextColor(p.onSurface)
            setHintTextColor(p.onSurfaceVariant)
            setBackgroundColor(android.graphics.Color.TRANSPARENT)
            setPadding(0, 0, 0, 0)
            setText(querySearch)
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                    querySearch = text.toString().trim()
                    queryLimit = 50
                    refreshTab(force = true)
                    true
                } else false
            }
        }
        searchBox.addView(searchField, design.lp(0, -2, 1f))
        content.addView(searchBox, design.lp(top = Space.SM))

        val log = queryLog
        if (log == null) {
            content.addView(design.loading(getString(R.string.adguard_loading_queries)), design.lp(top = Space.MD))
            return
        }
        if (!log.optBoolean("ok", false)) {
            content.addView(design.banner(Tone.Warning, Icon.Warning, getString(R.string.adguard_queries_error), log.optString("error")).view, design.lp(top = Space.SM))
            return
        }
        val entries = log.optJSONArray("entries") ?: JSONArray()
        if (entries.length() == 0) {
            content.addView(design.state(Icon.Logs, getString(R.string.adguard_no_queries), "", tone = Tone.Neutral), design.lp(top = Space.MD))
            return
        }
        for (i in 0 until entries.length()) {
            val e = entries.optJSONObject(i) ?: continue
            content.addView(queryCard(e), design.lp(top = Space.SM))
        }
        if (log.optBoolean("hasMore", false)) {
            val more = design.button(getString(R.string.adguard_load_more), ButtonKind.Tonal, icon = Icon.Refresh) {
                queryLimit += 50
                refreshTab(force = true)
            }
            content.addView(more, design.lp(top = Space.MD))
        }
    }

    private fun queryCard(e: JSONObject): View {
        val blocked = e.optBoolean("blocked", false)
        val card = design.column().apply {
            background = design.shape(if (blocked) p.alpha(p.warning, 0.10f) else p.surfaceContainer, Shape.XL - 12)
            setPadding(design.dp(Space.MD), design.dp(Space.SM), design.dp(Space.MD), design.dp(Space.SM))
            isClickable = true
            isFocusable = true
            setOnClickListener { showQueryDetail(e) }
        }
        val top = design.row().apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(design.icon(if (blocked) Icon.Shield else Icon.Check, if (blocked) p.warning else p.primary, 16), design.lp(design.dp(16), design.dp(16), end = Space.SM))
        top.addView(design.text(e.optString("domain"), TypeStyle.BodyMedium).apply {
            maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
        }, design.lp(0, -2, 1f))
        top.addView(design.pill(
            getString(if (blocked) R.string.adguard_query_blocked else R.string.adguard_query_allowed),
            if (blocked) Tone.Warning else Tone.Success
        ).view, design.lp(start = Space.SM))
        card.addView(top)
        val meta = buildString {
            append(e.optString("client").ifEmpty { getString(R.string.adguard_unknown) })
            append(" · ").append(e.optString("type"))
            val ms = e.optDouble("elapsedMs", 0.0)
            if (ms > 0) append(" · ").append(String.format("%.1f ms", ms))
            val t = e.optString("time")
            if (t.length >= 19) append(" · ").append(t.substring(11, 19))
        }
        card.addView(design.text(meta, TypeStyle.LabelSmall, p.onSurfaceVariant).apply {
            setPadding(design.dp(24), design.dp(2), 0, 0)
        })
        return card
    }

    private fun showQueryDetail(e: JSONObject) {
        val sheet = design.sheet(e.optString("domain"), e.optString("client"))
        val body = sheet.body
        val blocked = e.optBoolean("blocked", false)
        val rows = listOf(
            getString(R.string.adguard_detail_status) to getString(if (blocked) R.string.adguard_query_blocked else R.string.adguard_query_allowed),
            getString(R.string.adguard_detail_reason) to e.optString("reason").ifEmpty { "—" },
            getString(R.string.adguard_detail_client) to e.optString("client").ifEmpty { "—" },
            getString(R.string.adguard_detail_type) to e.optString("type").ifEmpty { "—" },
            getString(R.string.adguard_detail_time) to e.optString("time").ifEmpty { "—" },
            getString(R.string.adguard_detail_elapsed) to String.format("%.1f ms", e.optDouble("elapsedMs", 0.0)),
            getString(R.string.adguard_detail_upstream) to e.optString("upstream").ifEmpty { "—" }
        )
        for ((k, v) in rows) {
            val r = design.row().apply {
                setPadding(0, design.dp(Space.XS), 0, design.dp(Space.XS))
            }
            r.addView(design.text(k, TypeStyle.LabelMedium, p.onSurfaceVariant), design.lp(0, -2, 0.45f))
            r.addView(design.text(v, TypeStyle.BodyMedium).apply { setTextIsSelectable(true) }, design.lp(0, -2, 1f))
            body.addView(r)
        }
        val answers = e.optJSONArray("answer")
        if (answers != null && answers.length() > 0) {
            body.addView(design.header(getString(R.string.adguard_detail_answers)), design.lp(top = Space.SM))
            for (i in 0 until answers.length()) {
                body.addView(design.text(answers.optString(i), TypeStyle.BodyMedium).apply {
                    setPadding(0, design.dp(2), 0, design.dp(2)); setTextIsSelectable(true)
                })
            }
        }
        sheet.show()
    }

    private fun filterChip(label: String, value: String, action: () -> Unit): TextView {
        val on = queryFilter == value
        return design.text(label, TypeStyle.LabelLarge).apply {
            setPadding(design.dp(14), design.dp(8), design.dp(14), design.dp(8))
            background = design.shape(if (on) p.secondaryContainer else p.surfaceHigh, Shape.FULL)
            setTextColor(if (on) p.onSecondaryContainer else p.onSurfaceVariant)
            isClickable = true
            isFocusable = true
            design.role(this, "android.widget.Button")
            setOnClickListener { design.haptic(this, Haptic.Tick); action() }
        }
    }

    private fun renderFilters() {
        val f = filters
        if (f == null) {
            content.addView(design.loading(getString(R.string.adguard_loading)), design.lp(top = Space.MD)); return
        }
        if (!f.optBoolean("ok", false)) {
            content.addView(design.banner(Tone.Warning, Icon.Warning, getString(R.string.adguard_filters_error), f.optString("error")).view, design.lp(top = Space.SM)); return
        }
        val head = design.card(CardKind.Filled)
        head.addView(design.text(getString(R.string.adguard_filters_enabled, f.optInt("enabledCount", 0), f.optJSONArray("filters")?.length() ?: 0), TypeStyle.TitleSmall))
        head.addView(design.text(getString(R.string.adguard_rules_count, numberText(f.optLong("rulesTotal", 0))), TypeStyle.BodySmall, p.onSurfaceVariant))
        val filterSwitch = design.switchRow(Icon.Shield, getString(R.string.adguard_filters_toggle), null, f.optBoolean("enabled", false)) { on ->
            postAction("/api/adguard/filters", JSONObject().put("action", "toggle").put("enabled", on), getString(R.string.common_saved))
        }
        head.addView(filterSwitch.view, design.lp(top = Space.SM))
        val filterActions = design.row().apply { setPadding(0, design.dp(Space.SM), 0, 0) }
        filterActions.addView(design.button(getString(R.string.adguard_add_filter), ButtonKind.Tonal, icon = Icon.Plus, compact = true) { showAddFilterSheet() })
        filterActions.addView(design.button(getString(R.string.adguard_edit_rules), ButtonKind.Text, icon = Icon.Edit, compact = true) { showEditRulesSheet(f) }, design.lp(start = Space.XS))
        head.addView(filterActions)
        content.addView(head)

        content.addView(sectionTitle(getString(R.string.adguard_filters_title)))
        val arr = f.optJSONArray("filters") ?: JSONArray()
        if (arr.length() == 0) content.addView(emptyCard())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val enabled = o.optBoolean("enabled", false)
            val card = design.column().apply {
                background = design.shape(p.surfaceContainer, Shape.XL - 12)
                setPadding(design.dp(Space.MD), design.dp(Space.SM), design.dp(Space.MD), design.dp(Space.SM))
            }
            val top = design.row().apply { gravity = Gravity.CENTER_VERTICAL }
            top.addView(design.text(o.optString("name"), TypeStyle.BodyMedium).apply { maxLines = 2 }, design.lp(0, -2, 1f))
            top.addView(design.pill(
                getString(if (enabled) R.string.adguard_filter_enabled else R.string.adguard_filter_disabled),
                if (enabled) Tone.Success else Tone.Neutral
            ).view, design.lp(start = Space.SM))
            card.addView(top)
            val meta = buildString {
                append(getString(R.string.adguard_rules_count, numberText(o.optLong("rulesCount", 0))))
                val upd = o.optString("lastUpdated")
                if (upd.length >= 10) append(" · ").append(upd.substring(0, 10))
            }
            card.addView(design.text(meta, TypeStyle.LabelSmall, p.onSurfaceVariant).apply { setPadding(0, design.dp(2), 0, 0) })
            val rowActions = design.row().apply { setPadding(0, design.dp(Space.XS), 0, 0) }
            rowActions.addView(design.button(
                getString(if (enabled) R.string.adguard_disable else R.string.adguard_enable),
                ButtonKind.Tonal, compact = true
            ) {
                postAction("/api/adguard/filters", JSONObject()
                    .put("action", "toggle-url")
                    .put("url", o.optString("url"))
                    .put("name", o.optString("name"))
                    .put("whitelist", false)
                    .put("enabled", !enabled), getString(R.string.common_saved))
            })
            rowActions.addView(design.button(getString(R.string.adguard_delete), ButtonKind.Text, icon = Icon.Trash, compact = true) {
                postAction("/api/adguard/filters", JSONObject()
                    .put("action", "remove-url")
                    .put("url", o.optString("url"))
                    .put("whitelist", false), getString(R.string.common_saved))
            }, design.lp(start = Space.XS))
            card.addView(rowActions)
            content.addView(card, design.lp(top = Space.SM))
        }

        val wl = f.optJSONArray("whitelist") ?: JSONArray()
        content.addView(sectionTitle(getString(R.string.adguard_whitelist)))
        val wlCard = design.card(CardKind.Filled)
        if (wl.length() == 0) wlCard.addView(design.text(getString(R.string.adguard_empty_list), TypeStyle.BodySmall, p.onSurfaceVariant))
        for (i in 0 until wl.length()) {
            val o = wl.optJSONObject(i) ?: continue
            wlCard.addView(design.listRow(Icon.Check, o.optString("domain"), null, Trailing.None).view)
        }
        content.addView(wlCard)

        val ur = f.optJSONArray("userRules") ?: JSONArray()
        content.addView(sectionTitle(getString(R.string.adguard_user_rules)))
        val urCard = design.card(CardKind.Filled)
        if (ur.length() == 0) urCard.addView(design.text(getString(R.string.adguard_empty_list), TypeStyle.BodySmall, p.onSurfaceVariant))
        for (i in 0 until ur.length()) {
            urCard.addView(design.text(ur.optString(i), TypeStyle.LabelSmall, p.onSurfaceVariant).apply {
                setPadding(0, design.dp(3), 0, design.dp(3)); setTextIsSelectable(true)
            })
        }
        content.addView(urCard)
    }

    private fun renderClients() {
        val c = clients
        val rw = rewrites
        if (c == null) {
            content.addView(design.loading(getString(R.string.adguard_loading)), design.lp(top = Space.MD)); return
        }
        if (!c.optBoolean("ok", false)) {
            content.addView(design.banner(Tone.Warning, Icon.Warning, getString(R.string.adguard_clients_error), c.optString("error")).view, design.lp(top = Space.SM)); return
        }
        val arr = c.optJSONArray("clients") ?: JSONArray()
        content.addView(sectionTitle(getString(R.string.adguard_clients_title)))
        if (arr.length() == 0) content.addView(emptyCard())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val card = design.column().apply {
                background = design.shape(p.surfaceContainer, Shape.XL - 12)
                setPadding(design.dp(Space.MD), design.dp(Space.SM), design.dp(Space.MD), design.dp(Space.SM))
            }
            val top = design.row().apply { gravity = Gravity.CENTER_VERTICAL }
            top.addView(design.text(o.optString("name").ifEmpty { getString(R.string.adguard_unknown) }, TypeStyle.TitleSmall), design.lp(0, -2, 1f))
            val filtering = o.optBoolean("filteringEnabled", false)
            top.addView(design.pill(
                getString(if (filtering) R.string.adguard_filter_enabled else R.string.adguard_filter_disabled),
                if (filtering) Tone.Success else Tone.Neutral
            ).view)
            card.addView(top)
            val ids = o.optJSONArray("ids")
            if (ids != null && ids.length() > 0) {
                val list = (0 until ids.length()).map { ids.optString(it) }.filter { it.isNotEmpty() }
                card.addView(design.text(list.joinToString(", "), TypeStyle.BodySmall, p.onSurfaceVariant).apply {
                    setPadding(0, design.dp(2), 0, 0); setTextIsSelectable(true)
                })
            }
            val tags = o.optJSONArray("tags")
            if (tags != null && tags.length() > 0) {
                val list = (0 until tags.length()).map { tags.optString(it) }.filter { it.isNotEmpty() }
                card.addView(design.text(list.joinToString(" · "), TypeStyle.LabelSmall, p.onSurfaceVariant).apply { setPadding(0, design.dp(2), 0, 0) })
            }
            content.addView(card, design.lp(top = Space.SM))
        }
        content.addView(sectionTitle(getString(R.string.adguard_auto_clients_title, c.optInt("autoCount", 0))))
        val auto = c.optJSONArray("autoClients") ?: JSONArray()
        val autoCard = design.card(CardKind.Filled)
        if (auto.length() == 0) autoCard.addView(design.text(getString(R.string.adguard_empty_list), TypeStyle.BodySmall, p.onSurfaceVariant))
        for (i in 0 until minOf(auto.length(), 20)) {
            val o = auto.optJSONObject(i) ?: continue
            autoCard.addView(design.listRow(Icon.Nodes, o.optString("name").ifEmpty { o.optString("ip") }, o.optString("ip"), value = o.optString("source"), trailing = Trailing.None).view)
        }
        content.addView(autoCard)

        content.addView(sectionTitle(getString(R.string.adguard_rewrites_title)))
        content.addView(design.button(getString(R.string.adguard_add_rewrite), ButtonKind.Tonal, icon = Icon.Plus, compact = true) { showAddRewriteSheet() })
        val rwCard = design.card(CardKind.Filled)
        val list = rw?.optJSONArray("rewrites")
        if (list == null || list.length() == 0) rwCard.addView(design.text(getString(R.string.adguard_empty_list), TypeStyle.BodySmall, p.onSurfaceVariant))
        else for (i in 0 until list.length()) {
            val o = list.optJSONObject(i) ?: continue
            rwCard.addView(design.listRow(Icon.Network, o.optString("domain"), o.optString("answer"), Trailing.None) {
                confirmDeleteRewrite(o)
            }.view)
        }
        content.addView(rwCard, design.lp(top = Space.SM))
    }

    private fun renderSettings() {
        content.addView(sectionTitle(getString(R.string.adguard_settings_dns)))
        val d = dns
        if (d == null) {
            content.addView(design.loading(getString(R.string.adguard_loading)), design.lp(top = Space.MD)); return
        }
        val dnsCard = design.card(CardKind.Filled)
        if (!d.optBoolean("ok", false)) dnsCard.addView(design.text(d.optString("error"), TypeStyle.BodySmall, p.onSurfaceVariant))
        else {
            val ups = d.optJSONArray("upstreams") ?: JSONArray()
            if (ups.length() == 0) dnsCard.addView(design.text(getString(R.string.adguard_empty_list), TypeStyle.BodySmall, p.onSurfaceVariant))
            for (i in 0 until ups.length()) {
                dnsCard.addView(design.listRow(Icon.Globe, ups.optString(i), null, Trailing.None).view)
            }
            val bs = d.optJSONArray("bootstrap") ?: JSONArray()
            if (bs.length() > 0) {
                val list = (0 until bs.length()).map { bs.optString(it) }.filter { it.isNotEmpty() }
                dnsCard.addView(design.text(getString(R.string.adguard_bootstrap, list.joinToString(", ")), TypeStyle.LabelSmall, p.onSurfaceVariant).apply {
                    setPadding(0, design.dp(Space.XS), 0, 0)
                })
            }
            dnsCard.addView(design.button(getString(R.string.adguard_upstream_test), ButtonKind.Tonal, icon = Icon.Network, compact = true) { testUpstreams() }, design.lp(top = Space.SM))
        }
        content.addView(dnsCard)

        content.addView(sectionTitle(getString(R.string.adguard_settings_cache)))
        val cacheCard = design.card(CardKind.Filled)
        if (d.optBoolean("ok", false)) {
            cacheCard.addView(design.listRow(Icon.Storage, getString(R.string.adguard_cache_size), numberText(d.optLong("cacheSize", 0)), trailing = Trailing.None).view)
            cacheCard.addView(design.listRow(Icon.Clock, getString(R.string.adguard_cache_ttl), getString(R.string.adguard_cache_ttl_value, d.optLong("cacheTtlMin", 0), d.optLong("cacheTtlMax", 0)), trailing = Trailing.None).view)
            cacheCard.addView(design.listRow(Icon.Bolt, getString(R.string.adguard_dnssec), getString(if (d.optBoolean("dnssecEnabled", false)) R.string.adguard_on else R.string.adguard_off), trailing = Trailing.None).view)
            cacheCard.addView(design.listRow(Icon.Network, getString(R.string.adguard_ipv6), getString(if (d.optBoolean("ipv6Enabled", false)) R.string.adguard_on else R.string.adguard_off), trailing = Trailing.None).view)
            cacheCard.addView(design.listRow(Icon.Tune, getString(R.string.adguard_ratelimit), d.optInt("ratelimit", 0).toString(), trailing = Trailing.None).view)
        }
        content.addView(cacheCard)

        content.addView(sectionTitle(getString(R.string.adguard_safe_search_title)))
        val ssCard = design.card(CardKind.Filled)
        val ss = safeSearch
        if (ss == null || !ss.optBoolean("ok", false)) {
            ssCard.addView(design.text(getString(R.string.adguard_unavailable), TypeStyle.BodySmall, p.onSurfaceVariant))
        } else {
            ssCard.addView(design.switchRow(Icon.Search, getString(R.string.adguard_safe_search), null, ss.optBoolean("safeSearchEnabled", false)) { on -> setSafeSearch("safesearch", on) }.view)
            ssCard.addView(design.switchRow(Icon.Shield, getString(R.string.adguard_safe_browsing), null, ss.optBoolean("safeBrowsingEnabled", false)) { on -> setSafeSearch("safebrowsing", on) }.view)
            ssCard.addView(design.switchRow(Icon.Lock, getString(R.string.adguard_parental), null, ss.optBoolean("parentalEnabled", false)) { on -> setSafeSearch("parental", on) }.view)
        }
        content.addView(ssCard)

        content.addView(sectionTitle(getString(R.string.adguard_settings_dhcp)))
        val dh = dhcp
        val dhcpCard = design.card(CardKind.Filled)
        val dhcpOn = dh?.optBoolean("enabled", false) == true
        dhcpCard.addView(design.switchRow(Icon.Server, getString(R.string.adguard_dhcp_toggle), null, dhcpOn) { on -> setDhcp(on) }.view)
        if (dh == null || !dh.optBoolean("ok", false) || !dhcpOn) {
            dhcpCard.addView(design.text(getString(R.string.adguard_unavailable), TypeStyle.BodySmall, p.onSurfaceVariant))
        } else if (!dh.optBoolean("enabled", false)) {
            dhcpCard.addView(design.text(getString(R.string.adguard_dhcp_off), TypeStyle.BodySmall, p.onSurfaceVariant))
        } else {
            val leases = dh.optJSONArray("leases") ?: JSONArray()
            if (leases.length() == 0) dhcpCard.addView(design.text(getString(R.string.adguard_empty_list), TypeStyle.BodySmall, p.onSurfaceVariant))
            for (i in 0 until leases.length()) {
                val o = leases.optJSONObject(i) ?: continue
                dhcpCard.addView(design.listRow(Icon.Server, o.optString("hostname").ifEmpty { o.optString("mac") }, o.optString("ip"), trailing = Trailing.None).view)
            }
        }
        content.addView(dhcpCard)

        content.addView(sectionTitle(getString(R.string.adguard_settings_blocked)))
        val blCard = design.card(CardKind.Filled)
        val ids = blockedServices?.optJSONArray("ids")
        if (ids == null || ids.length() == 0) blCard.addView(design.text(getString(R.string.adguard_blocked_none), TypeStyle.BodySmall, p.onSurfaceVariant))
        else blCard.addView(design.text(getString(R.string.adguard_blocked_count, ids.length()), TypeStyle.BodyMedium))
        blCard.addView(design.button(getString(R.string.adguard_blocked_edit), ButtonKind.Tonal, icon = Icon.Tune, compact = true) { showBlockedServicesSheet() }, design.lp(top = Space.SM))

        content.addView(blCard)

        content.addView(sectionTitle(getString(R.string.adguard_settings_system)))
        val sysCard = design.card(CardKind.Filled)
        val s = system
        if (s != null && s.optBoolean("ok", false)) {
            sysCard.addView(design.listRow(Icon.Apps, getString(R.string.adguard_system_version), s.optString("version"), trailing = Trailing.None).view)
            sysCard.addView(design.listRow(Icon.Tune, getString(R.string.adguard_system_running), getString(if (s.optBoolean("running", false)) R.string.adguard_on else R.string.adguard_off), trailing = Trailing.None).view)
            val addrs = s.optJSONArray("dnsAddresses")
            if (addrs != null && addrs.length() > 0) {
                val list = (0 until addrs.length()).map { addrs.optString(it) }.filter { it.isNotEmpty() }
                sysCard.addView(design.listRow(Icon.Network, getString(R.string.adguard_system_addresses), list.joinToString(", "), trailing = Trailing.None).view)
            }
            sysCard.addView(design.listRow(Icon.Server, getString(R.string.adguard_system_ports), getString(R.string.adguard_system_ports_value, s.optInt("dnsPort", 0), s.optInt("httpPort", 0)), trailing = Trailing.None).view)
        } else sysCard.addView(design.text(getString(R.string.adguard_unavailable), TypeStyle.BodySmall, p.onSurfaceVariant))
        content.addView(sysCard)

        val web = design.button(getString(R.string.adguard_settings_web), ButtonKind.Tonal, icon = Icon.OpenExternal) {
            openWebUi()
        }
        content.addView(web, design.lp(top = Space.MD))
    }

    private fun sectionTitle(text: String): TextView = design.text(text, TypeStyle.TitleSmall).apply {
        setPadding(design.dp(4), design.dp(Space.MD), 0, design.dp(Space.XS))
    }

    private fun emptyCard(): View = design.card(CardKind.Filled).apply {
        addView(design.text(getString(R.string.adguard_empty_list), TypeStyle.BodySmall, p.onSurfaceVariant))
    }

    private fun setProtection(on: Boolean) {
        protectionRow.setEnabled(false)
        worker.execute {
            val res = runCatching { api("POST", "/api/adguard/protection", JSONObject().put("enabled", on).toString()) }
            ui.post {
                if (isFinishing || isDestroyed) return@post
                protectionRow.setEnabled(true)
                val err = res.exceptionOrNull()
                if (err != null) {
                    suppressToggle = true
                    protectionRow.set(!on, animate = true)
                    suppressToggle = false
                    design.snackbar(getString(R.string.adguard_toggle_failed, err.message ?: ""), host = content)
                    paintHeader()
                } else {
                    refreshTab(force = true)
                }
            }
        }
    }

    private fun openWebUi() {
        val app = apps.catalog.firstOrNull { it.id == "adguard" } ?: return
        val yaml = app.open?.config?.let { rel -> File(alpine.root, rel.trimStart('/')) }?.takeIf { it.isFile }?.readText()
        val spec = ModuleOpenCore.effective(app.open, yaml)
        val tailnet = runCatching { Tailscale(paths, cfg).status().optString("dnsName") }.getOrNull()
        val url = ModuleOpenCore.url(spec, app.port, "127.0.0.1", tailnet)
        val connection = app.connection
        if (spec?.auth.equals("basic", ignoreCase = true) && connection != null) {
            val password = connection.password(alpine.root)
            if (password != null) {
                val authed = ModuleOpenCore.withCredentials(url, connection.resolveUsername(alpine.root), password)
                DashboardActivity.openModule(this, authed)
                return
            }
        }
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
            .onFailure { design.snackbar(getString(R.string.modules_hub_no_browser), host = content) }
    }

    private fun arrLongs(a: JSONArray?): List<Long> {
        if (a == null) return emptyList()
        return (0 until a.length()).map { a.optLong(it, 0L) }
    }

    private fun numberText(value: Long): String {
        if (value >= 1_000_000) return String.format("%.1fM", value / 1_000_000.0)
        if (value >= 10_000) return String.format("%.1fK", value / 1_000.0)
        return value.toString()
    }

    private fun postAction(path: String, body: JSONObject, successMessage: String) {
        worker.execute {
            val res = runCatching { api("POST", path, body.toString()) }
            ui.post {
                if (isFinishing || isDestroyed) return@post
                val err = res.exceptionOrNull()
                if (err != null) {
                    design.snackbar(getString(R.string.adguard_action_failed, err.message ?: ""), host = content)
                } else {
                    design.snackbar(successMessage, host = content)
                    refreshTab(force = true)
                }
            }
        }
    }

    private fun showAddFilterSheet() {
        val sheet = design.sheet(getString(R.string.adguard_add_filter))
        val nameField = design.field(sheet.body, getString(R.string.adguard_filter_name), "")
        val urlField = design.field(sheet.body, getString(R.string.adguard_filter_url), "", hint = "https://")
        sheet.actions(getString(R.string.common_save), ButtonKind.Filled) {
            val url = urlField.value.trim()
            if (url.isEmpty() || !(url.startsWith("http://") || url.startsWith("https://"))) {
                urlField.error(getString(R.string.adguard_url_invalid))
                return@actions false
            }
            postAction("/api/adguard/filters", JSONObject()
                .put("action", "add-url")
                .put("name", nameField.value.trim().ifEmpty { url })
                .put("url", url)
                .put("whitelist", false), getString(R.string.common_saved))
            true
        }
        sheet.show()
    }

    private fun showEditRulesSheet(f: JSONObject) {
        val sheet = design.sheet(getString(R.string.adguard_edit_rules))
        val current = f.optJSONArray("userRules")?.let { a -> (0 until a.length()).joinToString("\n") { a.optString(it) } }.orEmpty()
        val rulesField = design.field(sheet.body, getString(R.string.adguard_user_rules), current, multiline = true, mono = true)
        sheet.actions(getString(R.string.common_save), ButtonKind.Filled) {
            postAction("/api/adguard/filters", JSONObject().put("action", "set-rules").put("rules", rulesField.value), getString(R.string.common_saved))
            true
        }
        sheet.show()
    }

    private fun showAddRewriteSheet() {
        val sheet = design.sheet(getString(R.string.adguard_add_rewrite))
        val domainField = design.field(sheet.body, getString(R.string.adguard_rewrite_domain), "", hint = "nas.home.arpa")
        val answerField = design.field(sheet.body, getString(R.string.adguard_rewrite_answer), "", hint = "192.168.1.30")
        sheet.actions(getString(R.string.common_save), ButtonKind.Filled) {
            val domain = domainField.value.trim()
            val answer = answerField.value.trim()
            if (domain.isEmpty() || domain.any { it.isWhitespace() }) {
                domainField.error(getString(R.string.adguard_url_invalid)); return@actions false
            }
            if (answer.isEmpty() || answer.any { it.isWhitespace() }) {
                answerField.error(getString(R.string.adguard_url_invalid)); return@actions false
            }
            postAction("/api/adguard/rewrites", JSONObject().put("action", "add").put("domain", domain).put("answer", answer), getString(R.string.common_saved))
            true
        }
        sheet.show()
    }

    private fun confirmDeleteRewrite(o: JSONObject) {
        design.confirm(
            getString(R.string.adguard_delete_rewrite_title),
            o.optString("domain") + " -> " + o.optString("answer"),
            getString(R.string.adguard_delete),
            destructive = true
        ) {
            postAction("/api/adguard/rewrites", JSONObject()
                .put("action", "delete")
                .put("domain", o.optString("domain"))
                .put("answer", o.optString("answer")), getString(R.string.adguard_rewrite_deleted))
        }
    }

    private fun setSafeSearch(kind: String, on: Boolean) {
        postAction("/api/adguard/safe-search", JSONObject().put("kind", kind).put("enabled", on), getString(R.string.common_saved))
    }

    private fun setDhcp(on: Boolean) {
        postAction("/api/adguard/dhcp", JSONObject().put("enabled", on), getString(R.string.common_saved))
    }

    private fun showBlockedServicesSheet() {
        val sheet = design.sheet(getString(R.string.adguard_blocked_edit))
        val catalog = blockedServices?.optJSONArray("catalog")
        if (catalog == null || catalog.length() == 0) {
            sheet.body.addView(design.text(getString(R.string.adguard_empty_list), TypeStyle.BodySmall, p.onSurfaceVariant))
        } else {
            for (i in 0 until minOf(catalog.length(), 200)) {
                val o = catalog.optJSONObject(i) ?: continue
                val id = o.optString("id")
                if (id.isEmpty()) continue
                val row = design.switchRow(Icon.Shield, o.optString("name").ifEmpty { id }, o.optString("group"), blockedIds.contains(id)) { on ->
                    if (on) blockedIds.add(id) else blockedIds.remove(id)
                    postAction("/api/adguard/blocked-services", JSONObject().put("ids", JSONArray(blockedIds.toList())), getString(R.string.common_saved))
                }
                sheet.body.addView(row.view)
            }
        }
        sheet.done(getString(R.string.common_done))
        sheet.show()
    }

    private fun testUpstreams() {
        val upstreams = dns?.optJSONArray("upstreams") ?: JSONArray()
        if (upstreams.length() == 0) return
        worker.execute {
            val res = runCatching {
                api("POST", "/api/adguard/upstream-test", JSONObject().put("upstreams", upstreams).toString())
            }
            ui.post {
                if (isFinishing || isDestroyed) return@post
                val out = res.getOrNull()
                val err = res.exceptionOrNull()
                when {
                    err != null -> design.snackbar(getString(R.string.adguard_upstream_failed, err.message ?: ""), host = content)
                    out?.optBoolean("ok", false) == true -> design.snackbar(getString(R.string.adguard_upstream_ok), host = content)
                    else -> design.snackbar(getString(R.string.adguard_upstream_failed, out?.optString("error").orEmpty()), host = content)
                }
            }
        }
    }

    private fun api(method: String, path: String, body: String? = null): JSONObject {
        val c = URL("http://127.0.0.1:${cfg.dashboardPort}$path").openConnection() as HttpURLConnection
        c.requestMethod = method
        c.connectTimeout = 4000
        c.readTimeout = 10000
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
