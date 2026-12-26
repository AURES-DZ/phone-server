package dev.phoneserver

import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Activity destination (REQ-140 Phase 2): the live job and recent service output on this phone.
 * Read-only presentation of the existing Jobs and Supervisor log rings; no new backend route
 * and no state invented here.
 */
class ActivityActivity : MobileActivity() {
    private val p get() = design.p
    private val ui = Handler(Looper.getMainLooper())
    private lateinit var jobRow: MobileUi.ListRow
    private lateinit var output: TextView
    private val tick = object : Runnable {
        override fun run() {
            refresh()
            ui.postDelayed(this, 2000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val page = design.page(ActivityActivity::class.java, getString(R.string.nav_activity),
            getString(R.string.activity_subtitle))
        val now = design.group(page, getString(R.string.activity_now))
        jobRow = design.listRow(Icon.Logs, getString(R.string.activity_idle), "", Trailing.None)
        now.item(jobRow.view)

        page.addView(design.header(getString(R.string.activity_recent), getString(R.string.activity_recent_body)))
        output = design.text("", TypeStyle.BodySmall, p.onSurfaceVariant).apply {
            typeface = Typeface.MONOSPACE
            textSize = 11.5f
            setTextIsSelectable(true)
            setPadding(design.dp(Space.MD), design.dp(Space.MD), design.dp(Space.MD), design.dp(Space.MD))
            background = design.shape(p.surfaceHighest, Shape.MD, p.outlineVariant)
        }
        val card = design.card(padding = 0)
        card.addView(output, LinearLayout.LayoutParams(-1, -2))
        page.addView(card)
        val actions = design.row()
        actions.addView(design.button(getString(R.string.common_copy), ButtonKind.Tonal, Icon.Copy) {
            design.copy(getString(R.string.logs), output.text.toString(), host = null)
        })
        page.addView(actions, design.lp(top = Space.MD))
        if (savedInstanceState == null) design.enter(page)
        refresh()
    }

    private fun recentOutput(): String {
        val serviceLines = ServerService.supervisor?.daemons.orEmpty().flatMap { d ->
            d.log.tail(16).map { "[${d.spec.name}] $it" }
        }
        val jobLines = Jobs.log.tail(12).map { "[job] $it" }
        return (serviceLines + jobLines).takeLast(48).joinToString("\n")
    }

    private fun refresh() {
        val title = Jobs.title
        val error = Jobs.error
        val last = Jobs.log.tail(1).firstOrNull()?.takeUnless { it.startsWith("────") }
        when {
            Jobs.running -> {
                jobRow.setTitle(title ?: getString(R.string.state_running))
                jobRow.setSupporting(last ?: getString(R.string.state_starting))
            }
            error != null && title != null -> {
                jobRow.setTitle(title)
                jobRow.setSupporting(error)
            }
            else -> {
                jobRow.setTitle(getString(R.string.activity_idle))
                jobRow.setSupporting(last ?: "")
            }
        }
        val lines = recentOutput()
        output.text = lines.ifEmpty { getString(R.string.activity_empty) }
        output.visibility = View.VISIBLE
    }

    override fun onResumeUnlocked() {
        ui.removeCallbacks(tick)
        ui.post(tick)
    }

    override fun onPause() {
        ui.removeCallbacks(tick)
        super.onPause()
    }
}
