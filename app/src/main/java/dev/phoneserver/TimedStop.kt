package dev.phoneserver

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import org.json.JSONObject
import java.time.ZoneId

/**
 * The one timed-stop executor (REQ-20261223-120), built only from existing pieces:
 * [TimedStopCore] rules, [Config] prefs, AlarmManager (the [BootWatchdog] pattern),
 * [BootReceiver] / [ServerService] re-arm, the canonical [ServerService.stop] /
 * [ServerService.start] paths, and [Mcp.auditEvent]. Default OFF until enabled with confirm.
 *
 * Accuracy note: exact alarms are used only when Android allows them, otherwise the
 * inexact `setAndAllowWhileIdle` fallback still fires in Doze but Android may delay it.
 * On-device fire timing is NOT VERIFIED in the sandbox.
 */
object TimedStop {
    const val ACTION_STOP = "dev.phoneserver.TIMED_STOP"
    const val ACTION_RESUME = "dev.phoneserver.TIMED_RESUME"
    private const val REQ_STOP = 0x5454
    private const val REQ_RESUME = 0x5455
    private const val IMMEDIATE_MS = 500L
    private const val TAG = "timed-stop"

    /** Android-UI/API status: persisted plan, next fire, and whether exact alarms are allowed. */
    fun status(ctx: Context): JSONObject {
        val cfg = Config(ctx)
        val enabled = cfg.timedStopEnabled && cfg.timedStopAtMs > 0L
        return JSONObject()
            .put("enabled", cfg.timedStopEnabled)
            .put("mode", cfg.timedStopMode)
            .put("time", cfg.timedStopTime)
            .put("stopAt", cfg.timedStopAtMs)
            .put("resumeMinutes", cfg.timedStopResumeMinutes)
            .put("lastFireAt", cfg.timedStopLastFireAt)
            .put("lastAction", cfg.timedStopLastAction)
            .put("resumeAt", cfg.timedStopResumeAtMs)
            .put("nextFireAt", if (enabled) cfg.timedStopAtMs else 0L)
            .put("exactAlarmsAllowed", exactAllowed(ctx))
    }

    fun currentPlan(cfg: Config): TimedStopPlan? {
        if (!cfg.timedStopEnabled || cfg.timedStopAtMs <= 0L) return null
        return TimedStopPlan(cfg.timedStopMode, cfg.timedStopAtMs, cfg.timedStopTime, cfg.timedStopResumeMinutes)
    }

    /** Re-arms from boot or service start; disabled schedules leave a pending auto-resume alone. */
    fun rearm(ctx: Context) {
        val cfg = Config(ctx)
        val now = System.currentTimeMillis()
        val resumeAt = cfg.timedStopResumeAtMs
        if (resumeAt > 0L) {
            if (resumeAt <= now) runCatching { onResumeAlarm(ctx) }
                .onFailure { e -> Jobs.line("timed-stop: pending resume failed: ${e.message ?: e.javaClass.simpleName}") }
            else scheduleResumeAt(ctx, resumeAt)
        }
        if (cfg.timedStopEnabled) runCatching { arm(ctx) }
            .onFailure { e -> Jobs.line("timed-stop: re-arm failed: ${e.message ?: e.javaClass.simpleName}") }
        else cancelStopAlarm(ctx)
    }

    /** Arms the persisted plan, rolling a missed daily plan or skipping a missed one-shot. */
    fun arm(ctx: Context) {
        val cfg = Config(ctx)
        val plan = currentPlan(cfg)
        if (plan == null) {
            cancelAlarms(ctx)
            return
        }
        val now = System.currentTimeMillis()
        val d = TimedStopCore.decide(plan, now, ZoneId.systemDefault())
        when {
            d.fire -> {
                // The alarm woke us late or boot found a due plan: fire on the stop path soon.
                scheduleStopAt(ctx, now + IMMEDIATE_MS)
            }
            d.missed -> {
                val next = d.nextAtMs
                Jobs.line("timed-stop: missed while off (${plan.mode}); ${if (next != null) "next at $next" else "skipping"}")
                if (next != null) {
                    cfg.timedStopAtMs = next
                    cfg.timedStopLastAction = "missed-rolled"
                    scheduleStopAt(ctx, next)
                } else {
                    cfg.timedStopEnabled = false
                    cfg.timedStopAtMs = 0L
                    cfg.timedStopLastAction = "missed"
                    cancelAlarms(ctx)
                }
            }
            else -> scheduleStopAt(ctx, plan.stopAtMs)
        }
    }

    /** Cancels both pending alarms (disable/cancel path); does not start the server. */
    fun cancel(ctx: Context) {
        cancelAlarms(ctx)
    }

    private fun cancelAlarms(ctx: Context) {
        cancelStopAlarm(ctx)
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return
        runCatching { am.cancel(resumeIntent(ctx)) }
    }

    private fun cancelStopAlarm(ctx: Context) {
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return
        runCatching { am.cancel(stopIntent(ctx)) }
    }

    private fun stopIntent(ctx: Context): PendingIntent = PendingIntent.getBroadcast(
        ctx, REQ_STOP,
        Intent(ctx, TimedStopReceiver::class.java).setAction(ACTION_STOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun resumeIntent(ctx: Context): PendingIntent = PendingIntent.getBroadcast(
        ctx, REQ_RESUME,
        Intent(ctx, TimedStopReceiver::class.java).setAction(ACTION_RESUME),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    /** Exact alarms only when the OS allows them; otherwise the Doze-tolerant inexact fallback. */
    private fun exactAllowed(ctx: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        return runCatching {
            val am = ctx.getSystemService(AlarmManager::class.java) ?: return false
            val method = AlarmManager::class.java.getMethod("canScheduleExactAlarms")
            method.invoke(am) as? Boolean ?: false
        }.getOrDefault(false)
    }

    private fun scheduleStopAt(ctx: Context, atMs: Long) {
        schedule(ctx, atMs, stopIntent(ctx), "stop")
    }

    private fun scheduleResumeAt(ctx: Context, atMs: Long) {
        schedule(ctx, atMs, resumeIntent(ctx), "resume")
    }

    private fun schedule(ctx: Context, atMs: Long, pi: PendingIntent, what: String) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        if (am == null) {
            Jobs.line("timed-stop: AlarmManager unavailable for $what")
            return
        }
        val trigger = if (atMs > System.currentTimeMillis() + IMMEDIATE_MS) atMs else System.currentTimeMillis() + IMMEDIATE_MS
        val exact = exactAllowed(ctx)
        runCatching {
            if (exact) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, trigger, pi)
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, trigger, pi)
        }.onFailure { e ->
            // Never crash the alarm path: fall back to the inexact API once, then log.
            val fallback = runCatching { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, trigger, pi) }
            if (fallback.isFailure) Jobs.line("timed-stop: could not arm $what: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    /** Alarm/boot fire path: audit first, then the canonical [ServerService.stop]. */
    fun onStopAlarm(ctx: Context) {
        val cfg = Config(ctx)
        if (!cfg.timedStopEnabled) {
            Jobs.line("timed-stop: alarm ignored, schedule is off")
            return
        }
        val plan = currentPlan(cfg)
        if (plan == null) {
            cancelAlarms(ctx)
            return
        }
        val now = System.currentTimeMillis()
        val zone = ZoneId.systemDefault()
        val d = TimedStopCore.decide(plan, now, zone)
        if (!d.fire) {
            if (d.missed) {
                Jobs.line("timed-stop: missed while off; skipped")
                cfg.timedStopLastAction = if (d.nextAtMs != null) "missed-rolled" else "missed"
                if (d.nextAtMs != null) {
                    cfg.timedStopAtMs = d.nextAtMs
                    scheduleStopAt(ctx, d.nextAtMs)
                } else {
                    cfg.timedStopEnabled = false
                    cfg.timedStopAtMs = 0L
                    cancelAlarms(ctx)
                }
            } else if (d.nextAtMs != null) {
                scheduleStopAt(ctx, d.nextAtMs)
            }
            return
        }
        // Persist the next state BEFORE stopping the service, so a process kill after stop
        // cannot lose the rolled plan or duplicate a daily fire.
        cfg.timedStopLastFireAt = now
        cfg.timedStopLastAction = "stopped"
        if (d.nextAtMs != null) {
            cfg.timedStopAtMs = d.nextAtMs
            scheduleStopAt(ctx, d.nextAtMs)
        } else {
            cfg.timedStopEnabled = false
            cfg.timedStopAtMs = 0L
        }
        val resumeAt = TimedStopCore.resumeAt(plan, now)
        if (resumeAt != null) {
            // Persist the pending resume before stopping: a one-shot plan disables the stop
            // schedule above, and the resume alarm must still be honoured (including after reboot).
            cfg.timedStopResumeAtMs = resumeAt
            scheduleResumeAt(ctx, resumeAt)
        } else {
            cfg.timedStopResumeAtMs = 0L
        }
        TimedStopCore.runDue(plan, now, zone, audit = {
            Jobs.line("timed-stop: firing (mode=${plan.mode}, resumeMinutes=${plan.resumeMinutes})")
            runCatching {
                Mcp.instance?.auditEvent("scheduler", TAG, "server.timed_stop.fire",
                    JSONObject().put("mode", plan.mode).put("resumeMinutes", plan.resumeMinutes), null)
            }
        }, stop = {
            ServerService.stop(ctx)
        })
    }

    /** Optional auto-resume alarm: starts the server again through the canonical path. */
    fun onResumeAlarm(ctx: Context) {
        val cfg = Config(ctx)
        if (cfg.timedStopResumeAtMs <= 0L) {
            Jobs.line("timed-stop: auto-resume skipped, schedule was cancelled")
            return
        }
        Jobs.line("timed-stop: auto-resume firing")
        cfg.timedStopResumeAtMs = 0L
        cfg.timedStopLastAction = "resumed"
        runCatching {
            Mcp.instance?.auditEvent("scheduler", TAG, "server.timed_stop.resume", JSONObject(), null)
        }
        runCatching { ServerService.start(ctx) }
            .onFailure { e -> Jobs.line("timed-stop: auto-resume failed: ${e.message ?: e.javaClass.simpleName}") }
    }
}

/** Alarm broadcast receiver for [TimedStop] (explicit intents only; never exported). */
class TimedStopReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        when (intent.action) {
            TimedStop.ACTION_STOP -> runCatching { TimedStop.onStopAlarm(ctx) }
                .onFailure { e -> Jobs.line("timed-stop: fire failed: ${e.message ?: e.javaClass.simpleName}") }
            TimedStop.ACTION_RESUME -> runCatching { TimedStop.onResumeAlarm(ctx) }
                .onFailure { e -> Jobs.line("timed-stop: resume failed: ${e.message ?: e.javaClass.simpleName}") }
        }
    }
}
