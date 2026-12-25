package dev.phoneserver

import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * Pure rules for the timed-stop service (REQ-20261223-120): one-time, daily or countdown
 * stop of Phone Server, with an optional automatic restart after [resumeMinutes]. Android-free
 * so JVM tests prove arm / fire / cancel / missed-fire decisions and the audit-before-stop
 * order; [TimedStop] is the single Android executor built on existing pieces (Config prefs,
 * AlarmManager, BootReceiver, ServerService.stop/start).
 */
class TimedStopPlan(
    val mode: String,
    val stopAtMs: Long,
    val time: String,
    val resumeMinutes: Int,
)

/** Result of a due check: whether to fire now, whether it was missed, and the next stop. */
class TimedStopDecision(val fire: Boolean, val missed: Boolean, val nextAtMs: Long?)

/** What [TimedStopCore.runDue] actually did, so the executor can persist the next state. */
class TimedStopRun(
    val fired: Boolean,
    val missed: Boolean,
    val nextStopAtMs: Long?,
    val resumeAtMs: Long?,
)

object TimedStopCore {
    const val MODE_ONCE = "once"
    const val MODE_DAILY = "daily"
    const val MODE_COUNTDOWN = "countdown"
    val MODES = setOf(MODE_ONCE, MODE_DAILY, MODE_COUNTDOWN)

    const val MIN_COUNTDOWN_MINUTES = 1
    const val MAX_COUNTDOWN_MINUTES = 1440
    const val MAX_RESUME_MINUTES = 1440
    const val MINUTE_MS = 60_000L
    /** Same honesty rule as Routines: a plan missed by hours (phone off) is not fired late. */
    const val MISSED_GRACE_MS = 3 * 60 * 60 * 1000L

    private val TIME_RE = Regex("([01]?\\d|2[0-3]):([0-5]\\d)")

    /** Parses "HH:mm" (00:00–23:59); null when malformed. */
    fun parseTime(value: String): LocalTime? {
        val m = TIME_RE.matchEntire(value.trim()) ?: return null
        return LocalTime.of(m.groupValues[1].toInt(), m.groupValues[2].toInt())
    }

    fun formatTime(time: LocalTime): String = "%02d:%02d".format(time.hour, time.minute)

    /**
     * Validates a plan and computes its next absolute stop instant. Throws
     * [IllegalArgumentException] with a user-facing message when invalid.
     */
    fun build(
        mode: String,
        time: String,
        stopAtMs: Long,
        countdownMinutes: Int,
        resumeMinutes: Int,
        nowMs: Long,
        zone: ZoneId,
    ): TimedStopPlan {
        require(mode in MODES) { "Pick a stop mode: once, daily or countdown" }
        require(resumeMinutes in 0..MAX_RESUME_MINUTES) { "Auto-resume must be 0 to $MAX_RESUME_MINUTES minutes" }
        return when (mode) {
            MODE_ONCE -> {
                require(stopAtMs > nowMs) { "Pick a stop time in the future" }
                TimedStopPlan(mode, stopAtMs, "", resumeMinutes)
            }
            MODE_DAILY -> {
                val t = parseTime(time) ?: throw IllegalArgumentException("Enter a time like 23:00")
                TimedStopPlan(mode, nextDailyMs(nowMs, t, zone), formatTime(t), resumeMinutes)
            }
            else -> {
                require(countdownMinutes in MIN_COUNTDOWN_MINUTES..MAX_COUNTDOWN_MINUTES) {
                    "Countdown must be $MIN_COUNTDOWN_MINUTES to $MAX_COUNTDOWN_MINUTES minutes"
                }
                TimedStopPlan(mode, nowMs + countdownMinutes * MINUTE_MS, "", resumeMinutes)
            }
        }
    }

    private fun nextDailyMs(nowMs: Long, t: LocalTime, zone: ZoneId): Long {
        val now = Instant.ofEpochMilli(nowMs).atZone(zone)
        var at = ZonedDateTime.of(now.toLocalDate(), t, zone).toInstant().toEpochMilli()
        if (at <= nowMs) {
            at = ZonedDateTime.of(now.toLocalDate().plusDays(1), t, zone).toInstant().toEpochMilli()
        }
        return at
    }

    /** Next firing time strictly after [nowMs]: daily repeats; once and countdown are one-shot. */
    fun nextAfter(plan: TimedStopPlan, nowMs: Long, zone: ZoneId): Long? {
        if (plan.mode != MODE_DAILY) return null
        val t = parseTime(plan.time) ?: return null
        return nextDailyMs(nowMs, t, zone)
    }

    /** Fire / missed / not-due decision for an alarm or boot check at [nowMs]. */
    fun decide(plan: TimedStopPlan, nowMs: Long, zone: ZoneId): TimedStopDecision {
        if (nowMs < plan.stopAtMs) return TimedStopDecision(false, false, plan.stopAtMs)
        if (nowMs - plan.stopAtMs > MISSED_GRACE_MS) {
            return TimedStopDecision(false, true, nextAfter(plan, nowMs, zone))
        }
        val after = if (nowMs > plan.stopAtMs) nowMs else plan.stopAtMs
        return TimedStopDecision(true, false, nextAfter(plan, after, zone))
    }

    /** When the optional auto-resume fires after a stop at [firedAtMs], or null when disabled. */
    fun resumeAt(plan: TimedStopPlan, firedAtMs: Long): Long? =
        if (plan.resumeMinutes > 0) firedAtMs + plan.resumeMinutes * MINUTE_MS else null

    /**
     * In-process fire path: audit first, then the canonical stop sink, then report the next
     * stop and auto-resume instants. A missed or not-due check invokes neither callback.
     */
    fun runDue(
        plan: TimedStopPlan,
        nowMs: Long,
        zone: ZoneId,
        audit: () -> Unit,
        stop: () -> Unit,
    ): TimedStopRun {
        val d = decide(plan, nowMs, zone)
        if (!d.fire) return TimedStopRun(false, d.missed, d.nextAtMs, null)
        audit()
        stop()
        return TimedStopRun(true, false, d.nextAtMs, resumeAt(plan, nowMs))
    }
}
