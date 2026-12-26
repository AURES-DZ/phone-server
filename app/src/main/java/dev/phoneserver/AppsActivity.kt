package dev.phoneserver

import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SearchView
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** The app library: install, open, update and remove apps that run inside Alpine. */
class AppsActivity : MobileActivity() {
    private lateinit var apps: Apps
    private lateinit var alpine: Alpine
    private lateinit var cfg: Config
    private val p get() = design.p

    // A location picked before storage access was granted, applied once it is.
    private var pending: Pair<AppDef, File>? = null
    private val cards = mutableListOf<Card>()
    private lateinit var pageView: LinearLayout
    private var installedHead: View? = null
    private val stateHeads = linkedMapOf<Int, View>()
    private val categoryHeads = linkedMapOf<String, View>()
    private var query = ""
    private lateinit var noMatches: TextView
    private var filter = 0
    private var subtitle: TextView? = null
    private lateinit var job: MobileUi.Banner
    private lateinit var jobProgress: LinearProgress
    private lateinit var updateAllBanner: MobileUi.Banner
    private lateinit var emptyInstalled: View
    private var errorSeen: String? = null

    // Services designated for password protection (GET /api/services-protection), cached per
    // refresh cycle so the 1 s tick does not hammer the loopback API.
    @Volatile private var protectedServices: Set<String> = emptySet()
    @Volatile private var protectionFetchedAt = 0L
    @Volatile private var protectionFetchAttemptAt = 0L
    @Volatile private var protectionFetching = false
    private val protectionCallbacks = mutableListOf<(Set<String>?, String?) -> Unit>()

    // Notification policies (GET/PUT /api/notify-policies), cached like protection above so a
    // Manage sheet reopen does not hammer the loopback API; the server store stays authoritative.
    @Volatile private var notifyPolicies: Map<String, NotifyPolicyCore.Policy> = emptyMap()
    @Volatile private var notifyPoliciesFetchedAt = 0L
    @Volatile private var notifyPoliciesFetching = false
    private val notifyPolicyCallbacks = mutableListOf<(Map<String, NotifyPolicyCore.Policy>?, String?) -> Unit>()

    // Modules whose first account is created in their own page (no stored
    // connection): the same set the dashboard's sign-in note covers.
    private val firstAccountModules = setOf(
        "memos", "immich", "homeassistant", "navidrome", "seerr", "gitea", "forgejo",
        "radicale", "jellyfin", "prometheus", "gonic",
    )

    // Catalog readiness (server ModuleReadinessCore via GET /api/modules, cached per refresh
    // cycle like protection above): app id -> wire reason ("root"/"shizuku"/"abi"/"prereq"/
    // "storage") for entries the server reports blocked. An old server without the field, or
    // a fetch that has not landed yet, reads as ready — never as blocked.
    @Volatile private var readinessBlocked: Map<String, String> = emptyMap()
    @Volatile private var readinessFetchedAt = 0L
    @Volatile private var readinessFetchAttemptAt = 0L
    @Volatile private var readinessFetching = false

    private val ui = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() { refresh(); ui.postDelayed(this, 1000) }
    }

    companion object {
        private const val CLEAR_TEXT =
            "Its settings, accounts and database are deleted and it starts like a fresh install."
        private val ERROR = Regex("error|exception|fatal|failed|insufficient|denied", RegexOption.IGNORE_CASE)
        private const val PROTECTION_TTL_MS = 30_000L
        private const val NOTIFY_POLICY_TTL_MS = 30_000L
        private const val READINESS_TTL_MS = 30_000L
    }

    private class Card(
        val app: AppDef,
        val view: LinearLayout,
        val pill: MobileUi.Pill,
        val notice: TextView,
        val progress: LinearProgress,
        val storageRow: View?,
        val storage: TextView?,
        val install: UiButton,
        val open: UiButton,
        val turnOn: UiButton,
        val update: UiButton,
        val manage: UiButton,
        val readinessBadge: TextView,
        var readinessReason: String = "",
        var installed: Boolean = false,
        var updateVisualKey: String = "",
        var primaryKey: String = "",
        var rank: Int = StateOrderCore.NOT_INSTALLED,
    )

    private fun categoryTitle(category: String) = getString(when (category) {
        "media" -> R.string.apps_category_media
        "home" -> R.string.apps_category_home
        "files" -> R.string.apps_category_files
        "dev" -> R.string.apps_category_dev
        "security" -> R.string.apps_category_security
        "mail" -> R.string.apps_category_mail
        "system" -> R.string.apps_category_system
        "network" -> R.string.apps_category_network
        "ai" -> R.string.apps_category_ai
        else -> R.string.apps_category_other
    })

    private fun stateTitle(rank: Int) = getString(when (rank) {
        StateOrderCore.RUNNING -> R.string.state_running
        StateOrderCore.STARTING -> R.string.state_starting
        StateOrderCore.FAILING -> R.string.home_needs_attention
        else -> R.string.state_stopped
    })

    /** A library section heading; hides with its cards when a search or filter leaves none visible. */
    private fun sectionHead(title: String) = design.text(title, TypeStyle.TitleSmall, p.primary).apply {
        isAccessibilityHeading = true
        visibility = View.GONE
        setPadding(0, design.dp(Space.LG), 0, design.dp(Space.XS))
    }

    private fun headFor(c: Card): View? = if (c.installed) {
        stateHeads[c.rank] ?: stateHeads[StateOrderCore.STOPPED]
    } else {
        categoryHeads[AppLibraryCore.categoryKey(c.app.category)]
    }

    private fun sameLibraryGroup(a: Card, b: Card): Boolean =
        if (a.installed || b.installed) a.installed && b.installed && a.rank == b.rank
        else AppLibraryCore.categoryKey(a.app.category) == AppLibraryCore.categoryKey(b.app.category)

    /** Places [c]'s card under its current heading, in name order among the cards already placed there. */
    private fun insertCard(c: Card) {
        val peers = cards.filter {
            it !== c && it.view.parent === pageView && sameLibraryGroup(it, c)
        }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.app.name })
        val successor = peers.firstOrNull {
            String.CASE_INSENSITIVE_ORDER.compare(c.app.name, it.app.name) < 0
        }
        val head = headFor(c)
        val at = when {
            successor != null -> pageView.indexOfChild(successor.view)
            peers.isNotEmpty() -> pageView.indexOfChild(peers.last().view) + 1
            head != null -> pageView.indexOfChild(head) + 1
            else -> pageView.childCount
        }
        pageView.addView(c.view, at.coerceIn(0, pageView.childCount))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val paths = Paths(this)
        apps = Apps(this, paths)
        alpine = Alpine(this, paths)
        cfg = Config(this)

        val page = design.page(AppsActivity::class.java, getString(R.string.nav_apps), " ")
        subtitle = page.findViewWithTag("subtitle")
        design.topAction(Icon.Refresh, "Check for updates") { checkUpdates() }
        design.topAction(Icon.Logs, "Installation activity") { activitySheet() }

        job = design.banner(Tone.Primary, Icon.Download, "", "", "View activity") { errorSeen = Jobs.error; activitySheet() }
        job.body.apply { typeface = Typeface.MONOSPACE; textSize = 12f; maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END }
        jobProgress = LinearProgress(this, p.alpha(p.onPrimaryContainer, 0.2f), p.onPrimaryContainer)
        job.view.addView(jobProgress, 1, design.lp(top = Space.MD, bottom = Space.XS))
        job.view.visibility = View.GONE
        page.addView(job.view)

        updateAllBanner = design.banner(Tone.Primary, Icon.Download, "", "", "Update all") { confirmUpdateAll() }
        updateAllBanner.view.visibility = View.GONE
        page.addView(updateAllBanner.view)

        val modules = design.group(page)
        modules.item(design.listRow(Icon.Tune, "Modules & connections", "SSH, web hosting, tunnels, camera and AI") {
            DashboardActivity.open(this, "modules")
        }.view)

        page.addView(design.header("Library"))
        val seg = design.segmented(listOf("All", "Installed", "Available"), 0) { filter = it; refresh() }
        page.addView(seg.view, design.lp(bottom = Space.MD))
        val search = SearchView(this).apply {
            isIconifiedByDefault = false
            queryHint = getString(R.string.apps_search)
            setOnQueryTextListener(object : SearchView.OnQueryTextListener {
                override fun onQueryTextSubmit(text: String) = false
                override fun onQueryTextChange(text: String): Boolean {
                    this@AppsActivity.query = text.trim()
                    applyFilter()
                    return true
                }
            })
        }
        page.addView(search)
        noMatches = design.text(getString(R.string.apps_no_matches), TypeStyle.BodyMedium).apply { visibility = View.GONE }
        page.addView(noMatches)
        emptyInstalled = design.state(Icon.Apps, "No apps installed yet", "Pick one from the library to get started. Installs run in the background.",
            "Show all apps") { seg.select(0, notify = true) }
        page.addView(emptyInstalled)
        pageView = page
        var index = 0
        // Installed apps first, grouped by state in StateOrderCore's order (the same order the
        // dashboard sorts by): Running, Starting, Needs attention, Stopped. Not-installed apps
        // come last under their category headings, as before, so search/filter behaviour is
        // unchanged; refresh() re-places a card when its rank changes (start/stop/install/
        // uninstall) instead of leaving it under a stale heading.
        installedHead = sectionHead(getString(R.string.apps_installed))
        page.addView(installedHead)
        for (rank in listOf(
            StateOrderCore.RUNNING, StateOrderCore.STARTING,
            StateOrderCore.FAILING, StateOrderCore.STOPPED,
        )) {
            val head = sectionHead(stateTitle(rank))
            stateHeads[rank] = head
            page.addView(head)
        }
        // Every catalog category gets a heading up front, even one whose apps are all installed
        // today, so an app uninstalled later has a placed heading to move under.
        val categories = apps.catalog.map { AppLibraryCore.categoryKey(it.category) }.distinct()
            .sortedWith(compareBy({ AppLibraryCore.categoryRank(it) }, { it }))
        for (category in categories) {
            val head = sectionHead(categoryTitle(category))
            categoryHeads[category] = head
            page.addView(head)
        }
        val initialRunning = ServerService.supervisor?.daemons.orEmpty().associateBy { it.spec.name }
        val (installedApps, availableApps) = apps.catalog.partition { apps.isInstalled(it) }
        val orderedInstalled = StateOrderCore.sort(
            installedApps,
            state = { worstDaemon(it, initialRunning)?.state?.name?.lowercase() },
            name = { it.name },
            installed = { true },
            enabled = { !cfg.isDisabled(it.id) },
        )
        for (app in orderedInstalled) {
            card(app, index++)
            cards.last().apply {
                installed = true
                rank = StateOrderCore.rank(
                    worstDaemon(app, initialRunning)?.state?.name?.lowercase(), true, !cfg.isDisabled(app.id),
                )
            }
            insertCard(cards.last())
        }
        for ((category, list) in availableApps.groupBy { AppLibraryCore.categoryKey(it.category) }.toList()
            .sortedWith(compareBy({ AppLibraryCore.categoryRank(it.first) }, { it.first }))) {
            for (app in list.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })) {
                card(app, index++)
                cards.last().apply {
                    installed = false
                    rank = StateOrderCore.NOT_INSTALLED
                }
                insertCard(cards.last())
            }
        }
        if (savedInstanceState == null) design.enter(page)
    }

    override fun onResumeUnlocked() {
        applyPendingIfAllowed()
        AppUpdates.maybeCheckAsync(this, force = false)
        ui.removeCallbacks(tick); ui.post(tick)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        if (requestCode == Storage.REQUEST_CODE) applyPendingIfAllowed()
    }

    override fun onPause() {
        ui.removeCallbacks(tick)
        super.onPause()
    }

    private fun card(app: AppDef, index: Int): View {
        val box = design.card(padding = Space.MD)
        val head = design.row().apply { gravity = Gravity.TOP }
        val (bg, fg) = when (index % 3) {
            0 -> p.primaryContainer to p.onPrimaryContainer
            1 -> p.secondaryContainer to p.onSecondaryContainer
            else -> p.tertiaryContainer to p.onTertiaryContainer
        }
        head.addView(FrameLayout(this).apply {
            background = design.shape(bg, Shape.MD + 2)
            addView(design.text(app.name.take(1).uppercase(), TypeStyle.TitleLarge, fg).apply { gravity = Gravity.CENTER },
                FrameLayout.LayoutParams(-1, -1))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, design.lp(design.dp(40), design.dp(40), end = Space.SM))
        val words = design.column()
        words.addView(design.text(app.name, TypeStyle.TitleMedium).apply { isAccessibilityHeading = true })
        words.addView(design.text("Port ${app.port} · ${app.size}", TypeStyle.BodySmall, p.onSurfaceVariant), design.lp(top = 2))
        head.addView(words, design.lp(0, -2, 1f))
        val pill = design.pill()
        head.addView(pill.view, design.lp(-2, -2, start = Space.SM))
        box.addView(head)

        val description = if (app.id == "mosquitto") getString(R.string.apps_mosquitto_description)
        else app.description.substringBefore(". ").let { if (it.endsWith('.')) it else "$it." }
        box.addView(design.text(description, TypeStyle.BodyMedium, p.onSurfaceVariant),
            design.lp(top = Space.SM))
        ModuleResources.of(this, app.id)?.let { resources ->
            box.addView(design.text(resources.summary, TypeStyle.BodySmall, p.onSurfaceVariant).apply {
                maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
                tooltipText = resources.summary
            }, design.lp(top = Space.XS))
        }
        // Gray readiness badge: dashed outline on the highest surface, no dot — distinct from
        // the state pill (solid container + dot: Running/Stopped/Available) and from any
        // sleeping treatment. Shown only while the server reports this entry blocked; the
        // card, its state pill and its safe data actions stay exactly as they were.
        val readinessBadge = design.text(getString(R.string.apps_readiness_blocked), TypeStyle.LabelMedium, p.onSurfaceVariant).apply {
            visibility = View.GONE
            setPadding(design.dp(Space.SM), design.dp(2), design.dp(Space.SM), design.dp(2))
            background = design.shape(p.surfaceHighest, Shape.FULL).apply {
                setStroke(design.dp(1), p.outline, design.dpf(4f), design.dpf(3f))
            }
        }
        box.addView(readinessBadge, design.lp(top = Space.SM))
        val notice = design.text("", TypeStyle.BodySmall).apply {
            setPadding(design.dp(Space.MD), design.dp(Space.SM + 2), design.dp(Space.MD), design.dp(Space.SM + 2)); visibility = View.GONE
            setTextIsSelectable(true)
        }
        box.addView(notice, design.lp(top = Space.MD))
        val progress = LinearProgress(this, p.secondaryContainer, p.primary).apply { visibility = View.GONE }
        box.addView(progress, design.lp(top = Space.MD))

        var storageRow: View? = null
        var storage: TextView? = null
        if (app.storagePath != null) {
            val r = design.row().apply { minimumHeight = design.dp(48) }
            r.addView(design.icon(Icon.Folder, p.onSurfaceVariant, 18), design.lp(design.dp(18), design.dp(18), end = Space.SM))
            storage = design.text("", TypeStyle.BodySmall, p.onSurfaceVariant).also { r.addView(it, design.lp(0, -2, 1f)) }
            r.addView(design.button("Change", ButtonKind.Text) { chooseStorage(app) }.apply { contentDescription = "Change where ${app.name} keeps its ${app.storageLabel?.lowercase()}" })
            storageRow = r
            box.addView(r, design.lp(top = Space.XS))
        }

        val actions = design.row()
        val install = design.button("Install", ButtonKind.Filled, compact = true) {
            design.haptic(box, Haptic.Confirm)
            ServerService.install(this, app)
            design.snackbar("Installing ${app.name}. You can leave this screen.")
        }
        val open = design.button("Open", ButtonKind.Filled, compact = true) {
            // A module may move its UI (AdGuard: HTTPS 8443 once TLS is on). The catalog's `open`
            // block is resolved from the module's own config; "tailnet" means the MagicDNS name,
            // because that is the name its certificate carries.
            val yaml = app.open?.config?.let { rel -> File(alpine.root, rel.trimStart('/')) }
                ?.takeIf { it.isFile }?.readText()
            val spec = ModuleOpenCore.effective(app.open, yaml)
            val tailnet = runCatching { Tailscale(Paths(this), cfg).status().optString("dnsName") }.getOrNull()
            val url = ModuleOpenCore.url(spec, app.port, "127.0.0.1", tailnet)
            if (spec?.auth.equals("basic", ignoreCase = true)) {
                // Basic modules open INSIDE the app WebView: external-browser intents may
                // strip URL userinfo and loop the login prompt (IR-001 follow-up). The
                // WebView answers Basic challenges from the catalog account by port.
                val connection = app.connection
                val password = connection?.password(alpine.root)
                if (connection == null || password == null) {
                    design.snackbar("${app.name} sign-in is not ready yet. Start ${app.name} once, then open it again.")
                } else {
                    val authed = ModuleOpenCore.withCredentials(url, connection.resolveUsername(alpine.root), password)
                    DashboardActivity.openModule(this, authed)
                }
            } else {
                runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                    .onFailure { design.snackbar("Install a browser to open ${app.name}") }
            }
        }
        val turnOn = design.button(getString(R.string.apps_turn_on), ButtonKind.Filled, compact = true) { startOrEnable(app) }
        val update = design.button("Update", ButtonKind.Tonal, compact = true) { confirmUpdate(app) }
        val manage = design.button("Manage", ButtonKind.Outlined, compact = true) { manageSheet(app) }
        for (b in listOf(install, open, turnOn, update, manage)) {
            actions.addView(b, design.lp(0, -2, 1f, start = Space.XXS, end = Space.XXS))
        }
        box.addView(actions, design.lp(top = Space.SM))
        cards += Card(app, box, pill, notice, progress, storageRow, storage, install, open, turnOn, update, manage, readinessBadge)
        return box
    }

    private fun applyFilter() {
        for (c in cards) {
            val visible = AppLibraryCore.matches(c.app.name, c.app.id, query, c.installed, filter)
            c.view.setVisibleIfChanged(visible)
        }
        installedHead?.let {
            it.setVisibleIfChanged(cards.any { c -> c.installed && c.view.visibility == View.VISIBLE })
        }
        for ((rank, head) in stateHeads) {
            head.setVisibleIfChanged(cards.any { c ->
                c.installed && c.rank == rank && c.view.visibility == View.VISIBLE
            })
        }
        for ((category, head) in categoryHeads) {
            head.setVisibleIfChanged(cards.any { c ->
                !c.installed && AppLibraryCore.categoryKey(c.app.category) == category &&
                    c.view.visibility == View.VISIBLE
            })
        }
        emptyInstalled.setVisibleIfChanged(query.isEmpty() && filter == 1 && cards.none { it.installed })
        noMatches.setVisibleIfChanged(query.isNotEmpty() && cards.none { it.view.visibility == View.VISIBLE })
    }

    private fun refresh() {
        refreshProtection()
        refreshReadiness()
        val busy = Jobs.running
        val running = ServerService.supervisor?.daemons.orEmpty().associateBy { it.spec.name }
        var installedCount = 0
        val eligible = mutableListOf<AppDef>()
        val reposition = mutableListOf<Card>()
        for (c in cards) {
            val app = c.app
            val installed = apps.isInstalled(app)
            if (installed) installedCount++
            val off = cfg.isDisabled(app.id)
            // A multi-service app is as healthy as its least healthy process.
            val d = worstDaemon(app, running)
            val mine = busy && Jobs.title?.endsWith(app.name) == true
            val upd = if (installed) AppUpdates.statusFor(this, apps, alpine, app) else null
            if (installed && upd?.eligible == true) eligible += app
            when {
                mine -> c.pill.set(Jobs.title.orEmpty().substringBefore(' '), Tone.Primary)
                !installed -> c.pill.set("Available", Tone.Neutral)
                off -> c.pill.set("Off", Tone.Neutral)
                d == null -> c.pill.set("Installed", Tone.Neutral)
                d.state == Supervisor.State.RUNNING -> c.pill.set("Running", Tone.Success)
                d.state == Supervisor.State.STARTING -> c.pill.set("Starting", Tone.Primary)
                d.state == Supervisor.State.STOPPED -> c.pill.set("Stopped", Tone.Neutral)
                else -> c.pill.set("Needs attention", Tone.Error)
            }
            // Readiness is its own axis, shown on the badge below the state pill and never
            // replacing it: a missing/absent server field reads as ready (no badge), an
            // installed-but-blocked app keeps its card, state and safe actions untouched.
            val blockedWire = readinessBlocked[app.id]
            val blocked = blockedWire != null
            val badgeText = if (blocked) readinessBadgeText(blockedWire) else ""
            val spoken = if (blocked) badgeText + if (installed) " " + getString(R.string.apps_readiness_data_kept) else "" else ""
            if (c.readinessReason != spoken) {
                c.readinessReason = spoken
                c.readinessBadge.setTextIfChanged(badgeText)
                c.readinessBadge.contentDescription = spoken.takeIf { it.isNotEmpty() }
                c.install.contentDescription = spoken.takeIf { it.isNotEmpty() }
                c.open.contentDescription = spoken.takeIf { it.isNotEmpty() }
                c.turnOn.contentDescription = spoken.takeIf { it.isNotEmpty() }
            }
            c.readinessBadge.setVisibleIfChanged(blocked)
            c.progress.setVisibleIfChanged(mine)
            // A crash loop is useless without its reason; some apps print something worth showing (a first password).
            val problem = if (installed && !off && d?.state == Supervisor.State.BACKOFF) lastError(d) else ""
            val updateWarn = if (installed && upd?.status == AppUpdatesCore.STATUS_ERROR) {
                "Couldn't check for updates: ${upd.error ?: "check failed"}"
            } else ""
            val note = if (installed && d != null) notice(app, d) else ""
            val message = listOf(problem, updateWarn, note).filter { it.isNotEmpty() }.joinToString("\n")
            c.notice.setVisibleIfChanged(message.isNotEmpty())
            if (message.isNotEmpty()) {
                c.notice.setTextIfChanged(message)
                val tone = when {
                    problem.isNotEmpty() -> Tone.Error
                    updateWarn.isNotEmpty() -> Tone.Warning
                    else -> Tone.Primary
                }
                if (c.notice.tag != tone) {
                    c.notice.tag = tone
                    c.notice.background = design.shape(design.containerOf(tone), Shape.MD)
                    c.notice.setTextColor(design.onContainerOf(tone))
                }
            }
            c.storageRow?.setVisibleIfChanged(installed)
            c.storage?.setTextIfChanged("${app.storageLabel}: " + (cfg.storageDir(app) ?: "inside the app"))

            val decision = ModuleActionCore.decide(ModuleActionCore.Input(
                installed = installed,
                enabled = !off,
                serviceState = ServiceControlCore.parseState(d?.state?.name),
                openable = app.openable,
                updateOutdated = upd?.status == AppUpdatesCore.STATUS_OUTDATED,
                jobBusy = busy,
                readiness = if (blocked) ModuleReadinessCore.Readiness(true, blockedWire ?: "") else ModuleReadinessCore.READY,
                stoppedByUser = app.serviceNames.any { it in cfg.servicesStopped },
            ))
            applyPrimaryAction(c, decision)
            c.install.setVisibleIfChanged(!installed)
            c.open.setVisibleIfChanged(installed && !off && decision.primary == ModuleActionCore.Action.OPEN)
            c.turnOn.setVisibleIfChanged(installed && (off || decision.primary == ModuleActionCore.Action.START || decision.primary == ModuleActionCore.Action.TURN_ON))
            c.update.setVisibleIfChanged(installed)
            c.manage.setVisibleIfChanged(installed)
            if (installed) applyUpdateButton(c, app, upd, busy)
            // Blocked entries get no fake activation: Install/Open/Turn-on stay disabled with
            // the badge (and its TalkBack description) as the explanation. Manage/Update are
            // safe data actions that never run the module, so they keep their old behaviour.
            c.install.isEnabled = !busy && !blocked
            c.turnOn.isEnabled = !busy && !blocked
            c.open.isEnabled = !blocked
            if (c.manage.isEnabled == busy) c.manage.isEnabled = !busy
            c.installed = installed
            val rank = StateOrderCore.rank(d?.state?.name?.lowercase(), installed, !off)
            if (rank != c.rank) {
                c.rank = rank
                reposition += c
            }
        }
        // Only cards whose state group changed move, and only once per tick at most; a card
        // staying in its group keeps its place under the reader's eye.
        for (c in reposition) {
            pageView.removeView(c.view)
            insertCard(c)
        }
        applyFilter()
        val checkingSuffix = if (AppUpdates.checking) " · Checking for updates…" else ""
        subtitle?.setTextIfChanged("$installedCount installed · ${cards.size} in the library$checkingSuffix")

        if (!busy && eligible.isNotEmpty()) {
            updateAllBanner.set(
                Tone.Primary,
                Icon.Download,
                "${eligible.size} app update${if (eligible.size == 1) "" else "s"} available",
                eligible.joinToString { it.name },
            )
            updateAllBanner.view.setVisibleIfChanged(true)
        } else {
            updateAllBanner.view.setVisibleIfChanged(false)
        }

        // The current (or last failed) job.
        val title = Jobs.title
        val error = Jobs.error
        val last = Jobs.log.tail(1).firstOrNull()?.takeUnless { it.startsWith("────") }
        when {
            busy && title != null -> {
                job.set(Tone.Primary, Icon.Download, "$title…", last ?: "Starting…")
                jobProgress.setVisibleIfChanged(true)
                job.view.setVisibleIfChanged(true)
            }
            !busy && error != null && error != errorSeen && title != null -> {
                job.set(Tone.Error, Icon.Alert, "$title didn't finish", error)
                jobProgress.setVisibleIfChanged(false)
                job.view.setVisibleIfChanged(true)
            }
            else -> job.view.setVisibleIfChanged(false)
        }
    }

    private fun setDisabled(app: AppDef, off: Boolean) {
        cfg.setDisabled(app.id, off)
        if (ServerService.running) ServerService.restart(this)
        design.snackbar(if (off) "${app.name} is off. It stays installed." else "Turning ${app.name} on…")
        refresh()
    }

    /**
     * Contextual primary action for an installed module: enable a disabled module, or clear
     * user-stops and restart the server so its stopped services start. The choice comes from
     * ModuleActionCore; execution stays on the existing ServerService seam.
     */
    private fun startOrEnable(app: AppDef) {
        if (cfg.isDisabled(app.id)) {
            setDisabled(app, false)
            return
        }
        val names = app.serviceNames.toSet()
        if (names.any { it in cfg.servicesStopped }) cfg.servicesStopped = cfg.servicesStopped - names
        if (ServerService.running) ServerService.restart(this)
        design.snackbar(getString(R.string.apps_starting, app.name))
        refresh()
    }

    /** One primary action per card, painted from ModuleActionCore's decision (no second controller). */
    private fun applyPrimaryAction(c: Card, decision: ModuleActionCore.Decision) {
        val key = "${decision.primary.wireName}|${decision.switchOn}|${decision.blocked}|${decision.readiness.reason}"
        if (c.primaryKey == key) return
        c.primaryKey = key
        val primary = decision.primary
        c.install.paint(if (primary == ModuleActionCore.Action.INSTALL) ButtonKind.Filled else ButtonKind.Tonal)
        c.open.paint(if (primary == ModuleActionCore.Action.OPEN) ButtonKind.Filled else ButtonKind.Tonal)
        when (primary) {
            ModuleActionCore.Action.START -> {
                c.turnOn.text = getString(R.string.apps_start)
                c.turnOn.icon = Icon.Play
                c.turnOn.paint(ButtonKind.Filled)
            }
            ModuleActionCore.Action.TURN_ON -> {
                c.turnOn.text = getString(R.string.apps_turn_on)
                c.turnOn.icon = Icon.Power
                c.turnOn.paint(ButtonKind.Filled)
            }
            else -> c.turnOn.paint(ButtonKind.Tonal)
        }
        c.manage.paint(if (primary == ModuleActionCore.Action.MANAGE) ButtonKind.Filled else ButtonKind.Outlined)
    }

    /** The row title for one of [app]'s processes: its service name, or the app for a single process. */
    private fun serviceLabel(app: AppDef, name: String) =
        if (app.services.isEmpty()) app.name else name.removePrefix("${app.id}-")

    /** Where one process stands; the strings keep "app off" and "process stopped" apart. */
    private fun serviceSupporting(app: AppDef, daemon: Supervisor.Daemon?, stoppedByUser: Boolean): String {
        if (cfg.isDisabled(app.id)) return getString(R.string.apps_service_module_off)
        if (stoppedByUser) return getString(R.string.apps_service_stopped_you)
        val d = daemon ?: return getString(R.string.apps_service_not_running)
        return when (d.state) {
            Supervisor.State.RUNNING -> getString(R.string.apps_service_running)
            Supervisor.State.STARTING -> getString(R.string.apps_service_starting)
            Supervisor.State.BACKOFF -> getString(R.string.apps_service_restarting)
            Supervisor.State.STOPPED -> getString(R.string.apps_service_stopped_attention)
        }
    }

    /** "Not runnable here" plus the named reason, for a known wire reason; base text alone otherwise. */
    private fun readinessBadgeText(reason: String?): String {
        val base = getString(R.string.apps_readiness_blocked)
        val named = when (reason) {
            "root" -> getString(R.string.apps_readiness_root)
            "shizuku" -> getString(R.string.apps_readiness_shizuku)
            "abi" -> getString(R.string.apps_readiness_abi)
            "prereq" -> getString(R.string.apps_readiness_prereq)
            "storage" -> getString(R.string.apps_readiness_storage)
            else -> null
        }
        return if (named.isNullOrEmpty()) base else "$base · $named"
    }

    /** The blocked map of a GET /api/modules answer: id -> wire reason. Missing fields are ready. */
    private fun parseReadiness(o: JSONObject): Map<String, String> {
        val out = mutableMapOf<String, String>()
        for (key in listOf("apps", "core")) {
            val arr = o.optJSONArray(key) ?: continue
            for (i in 0 until arr.length()) {
                val entry = arr.optJSONObject(i) ?: continue
                val id = entry.optString("id").takeIf { it.isNotEmpty() } ?: continue
                val r = entry.optJSONObject("readiness") ?: continue
                if (r.optBoolean("blocked")) out[id] = r.optString("reason")
            }
        }
        return out
    }

    private fun readinessFresh() =
        readinessFetchedAt != 0L && System.currentTimeMillis() - readinessFetchedAt <= READINESS_TTL_MS

    /**
     * Keeps the readiness map current from refresh(); single-flight on the UI thread (the
     * protection pattern, minus callbacks: a landed fetch simply re-runs refresh()). A failed
     * fetch leaves the previous map — empty at first, i.e. ready — and retries after the TTL.
     */
    private fun refreshReadiness() {
        if (readinessFresh() || readinessFetching || ServerService.supervisor == null) return
        val now = System.currentTimeMillis()
        if (now - readinessFetchAttemptAt < READINESS_TTL_MS) return
        readinessFetchAttemptAt = now
        readinessFetching = true
        Thread({
            val result = runCatching { parseReadiness(api("GET", "/api/modules")) }
            ui.post {
                readinessFetching = false
                result.onSuccess { blocked ->
                    readinessBlocked = blocked
                    readinessFetchedAt = System.currentTimeMillis()
                    refresh()
                }
            }
        }, "module-readiness").apply { isDaemon = true }.start()
    }

    private fun protectionFresh() =
        protectionFetchedAt != 0L && System.currentTimeMillis() - protectionFetchedAt <= PROTECTION_TTL_MS

    /** Keeps the protection cache current from refresh(); throttled, and only while the server is up. */
    private fun refreshProtection() {
        if (protectionFresh() || ServerService.supervisor == null) return
        if (System.currentTimeMillis() - protectionFetchAttemptAt < PROTECTION_TTL_MS) return
        fetchProtection { _, _ -> }
    }

    /**
     * Fetches GET /api/services-protection off the UI thread and hands the designated set (or
     * the failure message) to every queued callback on the UI thread. Single-flight: toggles
     * made while a fetch is running queue behind it instead of starting parallel requests.
     */
    private fun fetchProtection(callback: (Set<String>?, String?) -> Unit) {
        val start = synchronized(protectionCallbacks) {
            protectionCallbacks += callback
            if (protectionFetching) false else { protectionFetching = true; true }
        }
        if (!start) return
        protectionFetchAttemptAt = System.currentTimeMillis()
        Thread({
            val result = runCatching { parseProtection(api("GET", "/api/services-protection")) }
            val services = result.getOrNull()
            if (services != null) {
                protectedServices = services
                protectionFetchedAt = System.currentTimeMillis()
            }
            val callbacks = synchronized(protectionCallbacks) {
                protectionFetching = false
                protectionCallbacks.toList().also { protectionCallbacks.clear() }
            }
            val error = result.exceptionOrNull()?.message
            ui.post { callbacks.forEach { it(services, error) } }
        }, "service-protection").apply { isDaemon = true }.start()
    }

    private fun parseProtection(o: JSONObject): Set<String> {
        val arr = o.optJSONArray("services") ?: JSONArray()
        return (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotEmpty() } }.toSet()
    }

    private fun notifyPoliciesFresh() =
        notifyPoliciesFetchedAt != 0L && System.currentTimeMillis() - notifyPoliciesFetchedAt <= NOTIFY_POLICY_TTL_MS

    /**
     * Fetches GET /api/notify-policies off the UI thread (the [fetchProtection] single-flight
     * pattern) and hands the merged policy map (or the failure message) to every queued
     * callback on the UI thread. The map is the server store's, parsed by the same seam
     * [Notify.policiesFromJson] the store itself uses; unconfigured services read as ALL via
     * [NotifyPolicyCore.policyFor], never as a UI-side default of our own.
     */
    private fun fetchNotifyPolicies(callback: (Map<String, NotifyPolicyCore.Policy>?, String?) -> Unit) {
        val start = synchronized(notifyPolicyCallbacks) {
            notifyPolicyCallbacks += callback
            if (notifyPoliciesFetching) false else { notifyPoliciesFetching = true; true }
        }
        if (!start) return
        Thread({
            val result = runCatching { parseNotifyPolicies(api("GET", "/api/notify-policies")) }
            val policies = result.getOrNull()
            if (policies != null) {
                notifyPolicies = policies
                notifyPoliciesFetchedAt = System.currentTimeMillis()
            }
            val callbacks = synchronized(notifyPolicyCallbacks) {
                notifyPoliciesFetching = false
                notifyPolicyCallbacks.toList().also { notifyPolicyCallbacks.clear() }
            }
            val error = result.exceptionOrNull()?.message
            ui.post { callbacks.forEach { it(policies, error) } }
        }, "notify-policies").apply { isDaemon = true }.start()
    }

    /** The `policies` object of a notify-policies answer, via [Notify.policiesFromJson]. */
    private fun parseNotifyPolicies(o: JSONObject): Map<String, NotifyPolicyCore.Policy> {
        val raw = o.optJSONObject("policies")?.toString()
            ?: throw IllegalStateException(getString(R.string.common_something_wrong))
        return Notify.policiesFromJson(raw)
    }

    private fun notifyPolicyLabel(policy: NotifyPolicyCore.Policy) = getString(when (policy) {
        NotifyPolicyCore.Policy.ALL -> R.string.apps_notify_policy_all
        NotifyPolicyCore.Policy.ERRORS_ONLY -> R.string.apps_notify_policy_errors
        NotifyPolicyCore.Policy.NEVER -> R.string.apps_notify_policy_never
    })

    private fun notifyPolicyDetail(policy: NotifyPolicyCore.Policy) = getString(when (policy) {
        NotifyPolicyCore.Policy.ALL -> R.string.apps_notify_policy_all_detail
        NotifyPolicyCore.Policy.ERRORS_ONLY -> R.string.apps_notify_policy_errors_detail
        NotifyPolicyCore.Policy.NEVER -> R.string.apps_notify_policy_never_detail
    })

    /**
     * The per-service policy picker for one Manage-sheet service row: the [design.choose]
     * sheet (the storage-location pattern) over All / Errors only / Never, with the current
     * effective policy (cache, else ALL) preselected. Picking another option saves it through
     * [saveNotifyPolicy]; picking the current one closes without a request, as [design.choose]
     * already guarantees.
     */
    private fun openNotifyPolicyPicker(sheet: MobileUi.Sheet, name: String, label: String, row: MobileUi.ListRow) {
        val policies = listOf(
            NotifyPolicyCore.Policy.ALL,
            NotifyPolicyCore.Policy.ERRORS_ONLY,
            NotifyPolicyCore.Policy.NEVER,
        )
        val current = NotifyPolicyCore.policyFor(name, notifyPolicies)
        design.choose(
            getString(R.string.apps_notify_policy_row_title, label),
            policies.map { notifyPolicyLabel(it) to notifyPolicyDetail(it) },
            policies.indexOf(current),
            getString(R.string.apps_notify_policy_hint),
        ) { i -> saveNotifyPolicy(sheet, name, label, row, policies[i]) }
    }

    /**
     * Saves one service's policy with a single-entry PUT /api/notify-policies
     * `{policies: {<this service>: wire}}`. The server PUT validates every entry first, then
     * persists each named entry via [Notify.setServicePolicy] (ALL removes the entry), so one
     * entry changes only this service and every other service's stored policy is preserved —
     * the same store the dashboard editor reads back. The picker row is disabled while the
     * call runs (the settleRow pending pattern in [performSetServiceOn]) and re-enabled when
     * it settles; the row then shows the effective policy from the PUT's merged answer, and a
     * failure leaves the previous policy shown with the error in the sheet's snackbar.
     */
    private fun saveNotifyPolicy(sheet: MobileUi.Sheet, name: String, label: String, row: MobileUi.ListRow, policy: NotifyPolicyCore.Policy) {
        row.setEnabled(false)
        val body = JSONObject().put("policies", JSONObject().put(name, policy.wireName))
        Thread({
            val result = runCatching { parseNotifyPolicies(api("PUT", "/api/notify-policies", body)) }
            ui.post {
                result.onSuccess { policies ->
                    notifyPolicies = policies
                    notifyPoliciesFetchedAt = System.currentTimeMillis()
                    val effective = NotifyPolicyCore.policyFor(name, policies)
                    row.setSupporting(notifyPolicyLabel(effective))
                    row.view.contentDescription =
                        getString(R.string.apps_notify_policy_row_desc, label, notifyPolicyLabel(effective))
                    row.setEnabled(true)
                    design.snackbar(getString(R.string.apps_notify_policy_saved, label), host = sheet.frame)
                }
                result.onFailure { e ->
                    row.setEnabled(true)
                    design.snackbar(
                        getString(R.string.apps_notify_policy_failed, label, e.message ?: e.javaClass.simpleName),
                        host = sheet.frame, long = true,
                    )
                }
            }
        }, "notify-policy-$name").apply { isDaemon = true }.start()
    }

    /**
     * Starts or stops one process of [app]. A service designated for protection cannot use the
     * direct supervisor seam (it carries no credential), so it prompts for the service password
     * and goes through POST /api/services/<name>/start|stop with X-Service-Password instead;
     * everything else keeps the previous direct behavior unchanged.
     *
     * This function only establishes that the protection set is known (fresh cache, or a
     * fetch first, failing closed while stale, as before); [dispatchServiceOn] then routes
     * the toggle through [ServiceControlCore].
     */
    private fun setServiceOn(app: AppDef, name: String, row: MobileUi.SwitchRow, on: Boolean) {
        if (protectionFresh()) {
            dispatchServiceOn(app, name, row, on, protectedService = name in protectedServices)
            return
        }
        // Not verified yet: fetch first, then decide. Failing closed here (revert the switch,
        // change nothing) keeps a stale cache from bypassing protection.
        fetchProtection { services, error ->
            when {
                error != null -> {
                    // Nothing was dispatched, but the flip still settles as a failure: the
                    // feedback contract reverts the switch (protected or not, a FAILURE
                    // never offers Undo), exactly as the bare revert did before.
                    val settled = ServiceControlCore.settleFeedback(
                        if (on) ServiceControlCore.Action.START else ServiceControlCore.Action.STOP,
                        ServiceControlCore.Outcome.FAILURE, name in protectedServices)
                    if (settled.revertSwitch) row.set(!on)
                    design.snackbar(getString(R.string.apps_service_password_unavailable), long = true)
                    refresh()
                }
                else -> dispatchServiceOn(app, name, row, on,
                    protectedService = services != null && name in services)
            }
        }
    }

    /**
     * The core [ServiceControlCore.Input] for one toggle, from the signals already read in
     * this file: the daemon's state, the module-off and user-stopped switches, and whether
     * the supervisor is up at all. Protection is known by construction ([dispatchServiceOn]
     * is only reached with a fresh or just-fetched set) and no password has been given yet,
     * so a protected service comes back NEEDS_PASSWORD. Installed defaults true: these rows
     * exist only for an installed app's processes ([manageSheet] is reachable only then),
     * including a user-stopped service whose daemon is absent until the server restarts.
     */
    private fun serviceControlDecision(app: AppDef, name: String, on: Boolean, protectedService: Boolean): ServiceControlCore.Decision {
        val daemon = ServerService.supervisor?.daemons?.firstOrNull { it.spec.name == name }
        return ServiceControlCore.decide(ServiceControlCore.Input(
            service = name,
            state = ServiceControlCore.parseState(daemon?.state?.name),
            action = if (on) ServiceControlCore.Action.START else ServiceControlCore.Action.STOP,
            surface = ServiceControlCore.Surface.APP,
            protectedService = protectedService,
            daemonPresent = daemon != null,
            moduleOff = cfg.isDisabled(app.id),
            stoppedByUser = name in cfg.servicesStopped,
            serverOff = !ServerService.running,
        ))
    }

    /**
     * Routes one toggle whose protection set is known by its [ServiceControlCore] decision:
     * NEEDS_PASSWORD -> [promptServicePassword] (its submission is the ALLOW+API call);
     * ALLOW -> [performSetServiceOn] (DIRECT with a daemon present; SERVER_RESTART through
     * its ServerService.restart branch for START with none, reason text as today; STOP with
     * none settles in its local already-stopped branch, as today); any
     * other DENY reverts the switch with the existing failure text. The
     * already-running/stopped and unknown-state denies fall through to perform too: a
     * switch flip never asks for them absent a stale-sheet race, and perform answers
     * those exactly as before (including remembering a user stop).
     *
     * The toggle feedback contract lives at the settle points downstream: a non-compat
     * DENY settles here as FAILURE (revert), and allowed attempts disable the row via
     * [ServiceControlCore.pendingFeedback] while they run, then settle in
     * [performSetServiceOn]/[promptServicePassword] — success keeps today's texts (plus
     * Undo on a reversible unprotected stop), failure/cancel reverts.
     */
    private fun dispatchServiceOn(app: AppDef, name: String, row: MobileUi.SwitchRow, on: Boolean, protectedService: Boolean) {
        val decision = serviceControlDecision(app, name, on, protectedService)
        val compatDeny = decision.reason in setOf(
            ServiceControlCore.REASON_ALREADY_RUNNING,
            ServiceControlCore.REASON_ALREADY_STOPPED,
            ServiceControlCore.REASON_UNKNOWN_STATE,
        )
        when {
            decision.needsPassword -> promptServicePassword(app, name, row, on, protectedService)
            decision.kind == ServiceControlCore.Kind.DENY && !compatDeny -> {
                val settled = ServiceControlCore.settleFeedback(
                    if (on) ServiceControlCore.Action.START else ServiceControlCore.Action.STOP,
                    ServiceControlCore.Outcome.FAILURE, protectedService)
                if (settled.revertSwitch) row.set(!on)
                val msg = getString(R.string.apps_service_failed, serviceLabel(app, name), decision.reason)
                row.row.setSupporting(msg)
                design.snackbar(msg, long = true)
                refresh()
            }
            else -> performSetServiceOn(app, name, row, on, protectedService)
        }
    }

    /**
     * The password prompt for a protected service: the same sheet + secret field pattern as
     * Settings' PIN sheets. Cancelling (or closing without success) settles as CANCELLED
     * through [ServiceControlCore.settleFeedback], reverting the switch the row has already
     * flipped to the requested state; submitting shows the pending half of the contract
     * (row disabled while the API call runs) and success settles with today's texts.
     * Protected attempts never offer Undo — [ServiceControlCore.undoTarget] encodes that.
     */
    private fun promptServicePassword(app: AppDef, name: String, row: MobileUi.SwitchRow, on: Boolean, protectedService: Boolean) {
        val label = serviceLabel(app, name)
        val effective = if (on) ServiceControlCore.Action.START else ServiceControlCore.Action.STOP
        val s = design.sheet(getString(R.string.apps_service_password_title, label),
            getString(R.string.apps_service_password_body))
        val field = design.field(s.body, getString(R.string.apps_service_password_field), "", secret = true)
        var done = false
        var busy = false
        s.onClosed = {
            if (!done) {
                val settled = ServiceControlCore.settleFeedback(
                    effective, ServiceControlCore.Outcome.CANCELLED, protectedService)
                if (settled.revertSwitch) row.set(!on)
                if (!settled.pending) row.setEnabled(!cfg.isDisabled(app.id))
            }
        }
        s.actions(getString(if (on) R.string.apps_service_start_action else R.string.apps_service_stop_action)) {
            field.error(null)
            val password = field.value
            when {
                password.isEmpty() -> { field.error(getString(R.string.apps_service_password_required)); false }
                busy -> false
                else -> {
                    busy = true
                    val pending = ServiceControlCore.pendingFeedback()
                    if (pending.pending) row.setEnabled(false)
                    startProtectedServiceAction(name, on, password,
                        onError = { message ->
                            busy = false
                            // Not settled: the sheet stays open for another try, so the row
                            // goes back to its pre-submit (enabled, flipped) state behind it.
                            row.setEnabled(!cfg.isDisabled(app.id))
                            field.error(message)
                            s.snackbar(message)
                        },
                        onDone = {
                            busy = false
                            done = true
                            val settled = ServiceControlCore.settleFeedback(
                                effective, ServiceControlCore.Outcome.SUCCESS, protectedService)
                            if (!settled.pending) row.setEnabled(!cfg.isDisabled(app.id))
                            s.close()
                            if (on) {
                                row.row.setSupporting(getString(R.string.apps_service_starting))
                                design.snackbar(getString(R.string.apps_service_started, label))
                            } else {
                                row.row.setSupporting(getString(R.string.apps_service_stopped_you))
                                design.snackbar(getString(R.string.apps_service_stopped_done, label))
                            }
                            refresh()
                        })
                    false // keep the sheet open until the server answers
                }
            }
        }
        s.show()
    }

    /** POSTs start/stop for a protected service with its password; callbacks run on the UI thread. */
    private fun startProtectedServiceAction(name: String, on: Boolean, password: String,
                                             onError: (String) -> Unit, onDone: () -> Unit) {
        val action = if (on) "start" else "stop"
        val path = "/api/services/${URLEncoder.encode(name, "UTF-8")}/$action"
        Thread({
            val result = runCatching {
                api("POST", path, JSONObject(), mapOf("X-Service-Password" to password))
            }
            ui.post {
                result.onFailure { e -> onError(e.message ?: e.javaClass.simpleName) }
                result.onSuccess { onDone() }
            }
        }, "service-protected-$name").apply { isDaemon = true }.start()
    }

    /** One call to the phone's own API over loopback, with this app's own dashboard session —
     *  the ClusterActivity pattern. A non-2xx answer throws with the server's error message. */
    private fun api(method: String, path: String, body: JSONObject? = null,
                    headers: Map<String, String> = emptyMap()): JSONObject {
        val port = cfg.dashboardPort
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
            val obj = runCatching { JSONObject(text) }.getOrNull()
                ?: throw IllegalStateException("HTTP $code")
            if (code !in 200..299) throw IllegalStateException(obj.optString("error").ifEmpty { "HTTP $code" })
            return obj
        } finally {
            conn.disconnect()
        }
    }

    /**
     * Starts or stops one process of [app], mirroring the dashboard's service start/stop
     * (`Dashboard.startService`/`stopService`): persist in [Config.servicesStopped] first, then
     * [Supervisor.Daemon.startNow]/[Supervisor.Daemon.stopNow]; a missing daemon (a user-stopped
     * service has none after a server restart) comes back through a server restart.
     *
     * Feedback contract: the row is disabled via [ServiceControlCore.pendingFeedback] while
     * the attempt runs (for STOP that is the background thread below — the synchronous START
     * settles in the same frame, so nothing visibly changes there), and every completion
     * point settles through [ServiceControlCore.settleFeedback]: failure reverts the switch
     * with today's texts, success keeps them, and a reversible unprotected STOP additionally
     * offers the start-again action on its snackbar ([ServiceControlCore.undoTarget] — there
     * is no Undo string resource yet, so the existing start-action label names it).
     */
    private fun performSetServiceOn(app: AppDef, name: String, row: MobileUi.SwitchRow, on: Boolean, protectedService: Boolean) {
        val label = serviceLabel(app, name)
        val effective = if (on) ServiceControlCore.Action.START else ServiceControlCore.Action.STOP
        fun settleRow(feedback: ServiceControlCore.Feedback) {
            if (!feedback.pending) row.setEnabled(!cfg.isDisabled(app.id))
        }
        val pending = ServiceControlCore.pendingFeedback()
        if (pending.pending) row.setEnabled(false)
        val daemon = ServerService.supervisor?.daemons?.firstOrNull { it.spec.name == name }
        if (on) {
            cfg.servicesStopped = cfg.servicesStopped - name
            try {
                if (daemon != null) daemon.startNow() else ServerService.restart(this)
            } catch (e: Exception) {
                cfg.servicesStopped = cfg.servicesStopped + name
                val settled = ServiceControlCore.settleFeedback(
                    effective, ServiceControlCore.Outcome.FAILURE, protectedService)
                if (settled.revertSwitch) row.set(!on)
                settleRow(settled)
                val msg = e.message ?: e.javaClass.simpleName
                row.row.setSupporting(getString(R.string.apps_service_failed, label, msg))
                design.snackbar(getString(R.string.apps_service_failed, label, msg), long = true)
                refresh()
                return
            }
            settleRow(ServiceControlCore.settleFeedback(
                effective, ServiceControlCore.Outcome.SUCCESS, protectedService))
            row.row.setSupporting(getString(R.string.apps_service_starting))
            design.snackbar(getString(R.string.apps_service_started, label))
        } else {
            cfg.servicesStopped = cfg.servicesStopped + name
            val d = daemon
            if (d == null) {
                val settled = ServiceControlCore.settleFeedback(
                    effective, ServiceControlCore.Outcome.SUCCESS, protectedService)
                settleRow(settled)
                row.row.setSupporting(getString(R.string.apps_service_stopped_you))
                stoppedSnackbar(app, name, row, label, settled)
                refresh()
                return
            }
            row.row.setSupporting(getString(R.string.apps_service_stopping))
            // stopNow joins the daemon thread (up to its grace period); keep that off the UI thread.
            Thread({
                val error = runCatching { d.stopNow() }.exceptionOrNull()
                ui.post {
                    if (error == null) {
                        val settled = ServiceControlCore.settleFeedback(
                            effective, ServiceControlCore.Outcome.SUCCESS, protectedService)
                        settleRow(settled)
                        row.row.setSupporting(getString(R.string.apps_service_stopped_you))
                        stoppedSnackbar(app, name, row, label, settled)
                    } else {
                        cfg.servicesStopped = cfg.servicesStopped - name
                        val settled = ServiceControlCore.settleFeedback(
                            effective, ServiceControlCore.Outcome.FAILURE, protectedService)
                        if (settled.revertSwitch) row.set(!on)
                        settleRow(settled)
                        val msg = error.message ?: error.javaClass.simpleName
                        row.row.setSupporting(getString(R.string.apps_service_failed, label, msg))
                        design.snackbar(getString(R.string.apps_service_failed, label, msg), long = true)
                    }
                    refresh()
                }
            }, "service-stop-$name").apply { isDaemon = true }.start()
            return
        }
        refresh()
    }

    /**
     * The stopped snackbar for one settled STOP: today's text, plus the start-again action
     * when the feedback offers Undo (reversible and unprotected — [ServiceControlCore]
     * decides). Tapping it flips the switch back on and re-dispatches through
     * [setServiceOn], so protection is re-checked rather than assumed. There is no Undo
     * string resource yet, so the existing start-action label names the action.
     */
    private fun stoppedSnackbar(app: AppDef, name: String, row: MobileUi.SwitchRow, label: String, settled: ServiceControlCore.Feedback) {
        if (settled.offerUndo) {
            design.snackbar(getString(R.string.apps_service_stopped_done, label),
                actionLabel = getString(R.string.common_undo), long = true) {
                row.set(true)
                setServiceOn(app, name, row, true)
            }
        } else {
            design.snackbar(getString(R.string.apps_service_stopped_done, label))
        }
    }

    private fun applyUpdateButton(c: Card, app: AppDef, upd: AppUpdatesCore.UpdateInfo?, busy: Boolean) {
        val status = upd?.status ?: AppUpdatesCore.STATUS_UNKNOWN
        if (c.updateVisualKey != status) {
            c.updateVisualKey = status
            when (status) {
                AppUpdatesCore.STATUS_OUTDATED -> {
                    c.update.setTextIfChanged("Update")
                    c.update.icon = Icon.Refresh
                    c.update.paint(p.primaryContainer, p.onPrimaryContainer)
                }
                AppUpdatesCore.STATUS_CURRENT -> {
                    c.update.setTextIfChanged("Up to date")
                    c.update.icon = Icon.Check
                    c.update.paint(ButtonKind.Outlined)
                }
                AppUpdatesCore.STATUS_CHECKING -> {
                    c.update.setTextIfChanged("Checking…")
                    c.update.icon = null
                    c.update.paint(ButtonKind.Outlined)
                }
                AppUpdatesCore.STATUS_ERROR -> {
                    c.update.setTextIfChanged("Update")
                    c.update.icon = Icon.Warning
                    c.update.paint(p.warningContainer, p.onWarningContainer)
                }
                else -> {
                    c.update.setTextIfChanged("Update")
                    c.update.icon = null
                    c.update.paint(ButtonKind.Tonal)
                }
            }
        }
        val enabled = !busy && status !in setOf(AppUpdatesCore.STATUS_CURRENT, AppUpdatesCore.STATUS_CHECKING)
        if (c.update.isEnabled != enabled) c.update.isEnabled = enabled
        val tip = when (status) {
            AppUpdatesCore.STATUS_OUTDATED -> listOfNotNull(upd?.installedVersion, upd?.availableVersion)
                .joinToString(" → ").ifEmpty { "Update available" }
            AppUpdatesCore.STATUS_CURRENT -> upd?.installedVersion?.let { "Up to date ($it)" } ?: "Up to date"
            AppUpdatesCore.STATUS_CHECKING -> "Checking for updates"
            AppUpdatesCore.STATUS_ERROR -> "Couldn't check for updates: ${upd?.error ?: "check failed"}. Tap to update anyway."
            else -> "Update ${app.name}"
        }
        if (c.update.tooltipText != tip) c.update.tooltipText = tip
        if (c.update.contentDescription != tip) c.update.contentDescription = tip
    }

    private fun checkUpdates() {
        if (Jobs.running) {
            design.snackbar("Wait for the current job to finish")
            return
        }
        val started = AppUpdates.maybeCheckAsync(this, force = true)
        design.snackbar(if (started) "Checking for updates…" else "Install an app first")
        refresh()
    }

    private fun confirmUpdateAll() {
        if (Jobs.running) return
        val eligible = AppUpdates.eligibleApps(this, apps, alpine)
        if (eligible.isEmpty()) return
        design.confirm(
            "Update ${eligible.size} app${if (eligible.size == 1) "" else "s"}?",
            "Updates one by one: ${eligible.joinToString { it.name }}. Settings and data are kept; apps restart when done.",
            "Update all",
        ) {
            ServerService.updateAll(this, eligible.map { it.id })
            design.snackbar("Updating ${eligible.size} app${if (eligible.size == 1) "" else "s"}…")
            refresh()
        }
    }

    private fun confirmUpdate(app: AppDef) {
        design.confirm("Update ${app.name}?", "Downloads the newest version. Its settings and data are kept; it restarts when the update is done.",
            "Update") {
            ServerService.update(this, app)
            design.snackbar("Updating ${app.name}…")
        }
    }

    /** Less frequent and destructive actions for an installed app. */
    private fun manageSheet(app: AppDef) {
        val s = design.sheet(app.name, "Port ${app.port} · ${app.size}")
        // Sign-in details live in their own sheet (connectionSheet), mirroring
        // the dashboard's connection dialog instead of a permanent plaintext
        // block at the top of Manage.
        ModuleResources.of(this, app.id)?.let { resources ->
            s.body.addView(design.text(resources.summary, TypeStyle.BodyMedium, p.onSurfaceVariant), design.lp(bottom = Space.XS))
            val note = if (app.id == "mosquitto") getString(R.string.apps_mosquitto_resource_note) else resources.note
            if (note.isNotBlank()) s.body.addView(design.text(note, TypeStyle.BodySmall, p.onSurfaceVariant),
                design.lp(bottom = Space.MD))
        }
        val busy = Jobs.running
        val g = design.group(s.body)
        val serviceRows = mutableListOf<MobileUi.SwitchRow>()
        g.item(design.listRow(Icon.Key, getString(R.string.apps_connection_title), getString(R.string.apps_connection_body)) {
            s.close(); connectionSheet(app)
        }.view)
        val run = design.switchRow(Icon.Power, "Run this app", "When it's off, it stays installed but doesn't start", !cfg.isDisabled(app.id)) { on ->
            setDisabled(app, !on)
            for (r in serviceRows) r.setEnabled(on)
        }
        g.item(run.view)
        // Per-process start/stop, distinct from the app switch above: stopping a service is
        // remembered in Config.servicesStopped (the same seam the dashboard uses) and survives
        // server restarts, while the app itself stays installed and switchable either way.
        val daemons = ServerService.supervisor?.daemons.orEmpty().associateBy { it.spec.name }
        val moduleOff = cfg.isDisabled(app.id)
        val notifyRows = mutableListOf<Triple<String, String, MobileUi.ListRow>>()
        val policiesFresh = notifyPoliciesFresh()
        for (name in app.serviceNames) {
            val daemon = daemons[name]
            val stoppedByUser = name in cfg.servicesStopped
            // Core switch state: module-off / user-stopped render off whatever the daemon
            // last reported (daemon null parses as UNKNOWN, also off).
            val on = ServiceControlCore.switchOn(
                ServiceControlCore.parseState(daemon?.state?.name),
                moduleOff = moduleOff,
                stoppedByUser = stoppedByUser,
            )
            val row = design.switchRow(Icon.Play, serviceLabel(app, name), serviceSupporting(app, daemon, stoppedByUser), on) { }
            row.onChange { onService -> setServiceOn(app, name, row, onService) }
            row.setEnabled(!moduleOff)
            serviceRows += row
            g.item(row.view)
            // This service's notification policy, on the bell row right under its switch row:
            // the switch row's supporting text is not a stable seam for it (start/stop feedback
            // overwrites that text), so the policy rides this existing listRow's supporting
            // line instead — the current effective value, from GET /api/notify-policies when
            // fresh, else "Checking…" until the fetch below settles. The key is the daemon
            // name itself, the same key the dashboard editor lists for this service. The row
            // stays editable while the app is off: the policy gates alerts, not the process.
            val label = serviceLabel(app, name)
            val known = if (policiesFresh) NotifyPolicyCore.policyFor(name, notifyPolicies) else null
            lateinit var notifyRow: MobileUi.ListRow
            notifyRow = design.listRow(
                Icon.Bell,
                getString(R.string.apps_notify_policy_row_title, label),
                known?.let { notifyPolicyLabel(it) } ?: getString(R.string.apps_notify_policy_loading),
            ) { openNotifyPolicyPicker(s, name, label, notifyRow) }
            notifyRow.view.contentDescription = getString(
                R.string.apps_notify_policy_row_desc, label,
                known?.let { notifyPolicyLabel(it) } ?: getString(R.string.apps_notify_policy_loading),
            )
            if (known == null) notifyRow.setEnabled(false)
            notifyRows += Triple(name, label, notifyRow)
            g.item(notifyRow.view)
        }
        if (!policiesFresh) {
            if (ServerService.supervisor != null) {
                fetchNotifyPolicies { policies, error ->
                    for ((name, label, notifyRow) in notifyRows) {
                        if (error != null || policies == null) {
                            notifyRow.setSupporting(getString(R.string.apps_notify_policy_unavailable))
                            notifyRow.view.contentDescription = null
                            notifyRow.setEnabled(false)
                        } else {
                            val policy = NotifyPolicyCore.policyFor(name, policies)
                            notifyRow.setSupporting(notifyPolicyLabel(policy))
                            notifyRow.view.contentDescription = getString(
                                R.string.apps_notify_policy_row_desc, label, notifyPolicyLabel(policy))
                            notifyRow.setEnabled(true)
                        }
                    }
                    if (error != null) design.snackbar(
                        getString(R.string.apps_notify_policy_unavailable), host = s.frame, long = true)
                }
            } else {
                // No server to ask: say so on the rows instead of leaving them on "Checking…".
                for ((_, _, notifyRow) in notifyRows) {
                    notifyRow.setSupporting(getString(R.string.apps_notify_policy_unavailable))
                    notifyRow.view.contentDescription = null
                }
            }
        }
        val upd = AppUpdates.statusFor(this, apps, alpine, app)
        val (updTitle, updSub, updEnabled) = when (upd?.status) {
            AppUpdatesCore.STATUS_OUTDATED -> Triple(
                "Update",
                listOfNotNull(upd.installedVersion, upd.availableVersion).joinToString(" → ")
                    .ifEmpty { "Newer version available; data is kept" },
                !busy,
            )
            AppUpdatesCore.STATUS_CURRENT -> Triple(
                "Up to date",
                upd.installedVersion?.let { "Version $it is installed" } ?: "Already on the newest version",
                false,
            )
            AppUpdatesCore.STATUS_CHECKING -> Triple("Checking for updates…", "Checking whether a newer version is available", false)
            AppUpdatesCore.STATUS_ERROR -> Triple(
                "Update",
                "Check failed (${upd.error ?: "error"}); tap to update anyway",
                !busy,
            )
            else -> Triple("Update", "Get the newest version; data is kept", !busy)
        }
        g.item(design.listRow(Icon.Refresh, updTitle, updSub) { s.close(); confirmUpdate(app) }.also { it.setEnabled(updEnabled) }.view)
        if (app.storagePath != null) g.item(design.listRow(Icon.Folder, "${app.storageLabel} location", cfg.storageDir(app) ?: "Inside the app") {
            s.close(); chooseStorage(app)
        }.view)
        val danger = design.group(s.body)
        (danger.layoutParams as? LinearLayout.LayoutParams)?.topMargin = design.dp(Space.MD)
        danger.item(design.listRow(Icon.Trash, "Clear data", "Start over like a fresh install", Trailing.None) { s.close(); confirmClear(app) }.also { it.setEnabled(!busy) }.view)
        danger.item(design.listRow(Icon.Close, "Remove", "Uninstall ${app.name}", Trailing.None) { s.close(); confirmRemove(app) }.also {
            it.title.setTextColor(p.error); it.setEnabled(!busy)
        }.view)
        s.done()
        s.show()
    }

    /**
     * The module's sign-in details, mirroring the dashboard's connection
     * dialog: Host/Port/Username/Password read in-process from the same
     * connection store the Open button uses. Modules that create their own
     * first account (no stored connection) get the first-account guidance
     * instead of a failure — that is their designed state, not a breakage.
     */
    private fun connectionSheet(app: AppDef) {
        val s = design.sheet(getString(R.string.apps_connection_title))
        val host = Device.localIps().firstOrNull() ?: "127.0.0.1"
        val yaml = app.open?.config?.let { rel -> File(alpine.root, rel.trimStart('/')) }
            ?.takeIf { it.isFile }?.readText()
        val port = ModuleOpenCore.effective(app.open, yaml)?.port?.takeIf { it > 0 } ?: app.port
        val connection = app.connection
        val password = connection?.password(alpine.root)
        if (connection != null && password != null) {
            design.field(s.body, getString(R.string.apps_connection_host), host, mono = true).edit.isFocusable = false
            design.field(s.body, getString(R.string.apps_connection_port), port.toString(), mono = true).edit.isFocusable = false
            design.field(s.body, getString(R.string.apps_connection_username), connection.resolveUsername(alpine.root), mono = true).edit.isFocusable = false
            val pw = design.field(s.body, getString(R.string.common_password), password, secret = true, mono = true)
            pw.edit.isFocusable = false; pw.edit.isLongClickable = false
            val actions = FlowLayout(this, design.dp(Space.SM), 0)
            actions.addView(design.button(getString(R.string.common_copy), ButtonKind.Tonal, Icon.Copy) {
                design.copy(getString(R.string.apps_connection_title), password, sensitive = true, host = s.frame)
            })
            s.body.addView(actions, design.lp(top = Space.LG))
        } else if (app.id in firstAccountModules) {
            s.body.addView(design.text(getString(R.string.apps_connection_first_account), TypeStyle.BodyMedium, p.onSurfaceVariant), design.lp(top = Space.MD))
            design.field(s.body, getString(R.string.apps_connection_host), host, mono = true).edit.isFocusable = false
            design.field(s.body, getString(R.string.apps_connection_port), port.toString(), mono = true).edit.isFocusable = false
        } else {
            s.body.addView(design.text(getString(R.string.apps_connection_unavailable, app.name), TypeStyle.BodyMedium, p.onSurfaceVariant), design.lp(top = Space.MD))
        }
        s.done()
        s.show()
    }

    private fun activitySheet() {
        val s = design.sheet("Installation activity", Jobs.title?.let { if (Jobs.running) "$it…" else it })
        val output = Jobs.log.tail(80).joinToString("\n").ifEmpty { "No installation activity yet." }
        s.body.addView(design.text(output, TypeStyle.BodySmall, p.onSurfaceVariant).apply {
            typeface = Typeface.MONOSPACE; textSize = 11.5f; setTextIsSelectable(true)
            background = design.shape(p.surfaceHighest, Shape.MD)
            setPadding(design.dp(Space.MD), design.dp(Space.MD), design.dp(Space.MD), design.dp(Space.MD))
        }, design.lp(top = Space.SM))
        val r = design.row()
        r.addView(design.button("Copy", ButtonKind.Tonal, Icon.Copy) { design.copy("Installation activity", output, host = s.frame) })
        s.body.addView(r, design.lp(top = Space.MD))
        s.done(); s.show()
    }

    private fun chooseStorage(app: AppDef) {
        val volumes = Storage.volumes(this)
        val current = cfg.storageDir(app)
        val options = listOf<Pair<String, String?>>("Inside the app" to "Default · no permission needed") +
            volumes.map { it.label to "${formatSize(it.free)} free" + if (it.appDirOnly) " · deleted if Phone Server is uninstalled" else "" }
        val selected = if (current == null) 0 else volumes.indexOfFirst { Storage.folderOn(it, app).path == current }.let { if (it < 0) -1 else it + 1 }
        design.choose("${app.storageLabel} location", options, selected, "Where ${app.name} keeps its ${app.storageLabel?.lowercase()}. Existing files are not moved.") { i ->
            if (i == 0) { setStorage(app, null); return@choose }
            val volume = volumes[i - 1]
            val dir = Storage.folderOn(volume, app)
            if (!Storage.needsAccess(volume) || Storage.hasAccess(this)) {
                setStorage(app, dir)
            } else {
                pending = app to dir
                design.snackbar("Allow file access so ${app.name} can use $dir", long = true)
                Storage.requestAccess(this)
            }
        }
    }

    private fun applyPendingIfAllowed() {
        val (app, dir) = pending ?: return
        if (!Storage.hasAccess(this)) return
        pending = null
        setStorage(app, dir)
    }

    private fun setStorage(app: AppDef, dir: File?) {
        if (dir != null && !dir.isDirectory && !dir.mkdirs()) {
            design.snackbar("Couldn't create $dir", long = true)
            return
        }
        cfg.setStorageDir(app, dir?.path)
        if (ServerService.running) ServerService.restart(this)
        val sharing = apps.catalog.filter { it.storageKey == app.storageKey && it != app }.joinToString { it.name }
        design.snackbar("${app.name}${if (sharing.isEmpty()) "" else " and $sharing"} now use ${dir ?: "app storage"}. Existing files were not moved.", long = true)
    }

    private fun confirmRemove(app: AppDef) {
        val checks = listOf("Also delete its settings and database") + listOfNotNull(libraryOption(app))
        design.confirm("Remove ${app.name}?", "Keep its settings to pick up where you left off if you install it again.", "Remove",
            destructive = true, checks = checks) { checked ->
            val library = checked.getOrElse(1) { false }
            val go = {
                ServerService.uninstall(this, app, deleteData = checked[0] || library, deleteLibrary = library)
                design.snackbar("Removing ${app.name}…")
            }
            if (library) confirmLibraryDelete(app, "Remove and delete", go) else go()
        }
    }

    /** Resets an app to a fresh install, like Android's "Clear storage". */
    private fun confirmClear(app: AppDef) {
        val openCode = app.id == "opencode"
        val text = if (openCode) getString(R.string.apps_clear_opencode_warning) else CLEAR_TEXT
        val checks = listOfNotNull(libraryOption(app)) + if (openCode) listOf(getString(R.string.apps_clear_opencode_check)) else emptyList()
        design.confirm("Clear ${app.name}'s data?", text, "Clear data", destructive = true,
            checks = checks) { checked ->
            if (openCode && checked.lastOrNull() != true) {
                design.snackbar(getString(R.string.apps_clear_opencode_check), long = true)
                return@confirm
            }
            val library = checked.getOrElse(0) { false }
            val go = {
                ServerService.clearData(this, app, library)
                design.snackbar("Clearing ${app.name}'s data…")
            }
            if (library) confirmLibraryDelete(app, "Clear and delete", go) else go()
        }
    }

    /**
     * Second step before an app's library is deleted: it may hold hundreds of gigabytes and be
     * shared by other apps, so the user types [LibraryDeleteCore.PHRASE] to go ahead.
     */
    private fun confirmLibraryDelete(app: AppDef, confirmLabel: String, go: () -> Unit) {
        val label = app.storageLabel ?: "Library"
        val s = design.sheet("Delete the ${label.lowercase()}?")
        s.body.addView(design.text(LibraryDeleteCore.warning(label, cfg.storageDir(app), apps.sharing(app).map { it.name }),
            TypeStyle.BodyLarge, p.onSurfaceVariant), design.lp(top = Space.XS))
        val field = design.field(s.body, "Type \"${LibraryDeleteCore.PHRASE}\" to confirm", "", hint = LibraryDeleteCore.PHRASE)
        s.actions(confirmLabel, ButtonKind.Danger) {
            if (!LibraryDeleteCore.confirmed(field.value)) { field.error("Type \"${LibraryDeleteCore.PHRASE}\", or cancel to keep the files"); false }
            else { go(); true }
        }
        s.show()
    }

    /** The checkbox label for deleting [app]'s library, naming apps that share it; null if it has none. */
    private fun libraryOption(app: AppDef): String? {
        val label = app.storageLabel?.lowercase() ?: return null
        val sharing = apps.sharing(app).joinToString { it.name }
        return "Also delete everything in the $label" + if (sharing.isEmpty()) "" else " (also used by $sharing)"
    }

    /** An app's least healthy process, or null while any of its processes has no daemon yet. */
    private fun worstDaemon(app: AppDef, running: Map<String, Supervisor.Daemon>): Supervisor.Daemon? =
        app.serviceNames.mapNotNull { running[it] }.maxByOrNull { it.state.severity() }
            ?.takeIf { app.serviceNames.all { n -> running.containsKey(n) } }

    private fun Supervisor.State.severity() = when (this) {
        Supervisor.State.RUNNING -> 0
        Supervisor.State.STARTING -> 1
        Supervisor.State.STOPPED -> 2
        Supervisor.State.BACKOFF -> 3
    }

    /** The app's notice (see [AppDef.noticePattern]) from its recent output, if any. */
    private fun notice(app: AppDef, d: Supervisor.Daemon): String {
        val pattern = app.noticePattern ?: return ""
        val match = d.log.tail(400).asReversed().firstNotNullOfOrNull { pattern.find(it) } ?: return ""
        return app.noticeText.orEmpty().replace("$1", match.groupValues.getOrElse(1) { "" })
    }

    /** The most telling recent log line of a crash-looping daemon. */
    private fun lastError(d: Supervisor.Daemon): String {
        val lines = d.log.tail(40).filterNot { it.startsWith("! ") || it.startsWith("proot ") || it.startsWith("   at ") }
        return lines.lastOrNull { ERROR.containsMatchIn(it) } ?: lines.lastOrNull().orEmpty()
    }

    private fun formatSize(bytes: Long) =
        if (bytes >= 1L shl 30) "%.1f GB".format(bytes / (1L shl 30).toDouble()) else "${bytes shr 20} MB"
}


