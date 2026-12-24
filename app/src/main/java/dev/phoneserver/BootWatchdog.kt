package dev.phoneserver

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import java.util.concurrent.TimeUnit

/**
 * A persisted periodic job that repairs the one case a boot receiver cannot cover: Android or an
 * OEM battery manager stopping the server after it started. It is not a wake lock and does no work
 * when the server is already running.
 */
object BootWatchdog {
    fun schedule(ctx: Context) {
        val scheduler = ctx.getSystemService(JobScheduler::class.java)
        if (scheduler != null) {
            val job = JobInfo.Builder(BootCore.WATCHDOG_JOB_ID, ComponentName(ctx, BootJobService::class.java))
                .setPersisted(true)
                .setPeriodic(TimeUnit.MINUTES.toMillis(BootCore.WATCHDOG_MINUTES))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_NONE)
                .build()
            runCatching { scheduler.schedule(job) }
        }
        scheduleAlarm(ctx)
    }

    /** True when the persisted periodic job is still scheduled; the alarm has no query API. */
    fun jobArmed(ctx: Context): Boolean = runCatching {
        ctx.getSystemService(JobScheduler::class.java)
            ?.allPendingJobs?.any { it.id == BootCore.WATCHDOG_JOB_ID } == true
    }.getOrDefault(false)

    fun cancel(ctx: Context) {
        runCatching { ctx.getSystemService(JobScheduler::class.java)?.cancel(BootCore.WATCHDOG_JOB_ID) }
        cancelAlarm(ctx)
    }

    private fun alarmIntent(ctx: Context) = android.app.PendingIntent.getBroadcast(
        ctx, BootCore.WATCHDOG_JOB_ID,
        android.content.Intent(ctx, BootReceiver::class.java).setAction(BootCore.KEEPALIVE),
        android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE,
    )

    /**
     * A repeating nudge that still fires in Doze. On vivo and similar skins the periodic job can be
     * deferred for a long time once the screen is off, so the alarm is the second safety net. It is
     * not a wake lock: the receiver starts the server only when autostart is on and it is not
     * running, then arms the next one.
     */
    private fun scheduleAlarm(ctx: Context) {
        val am = ctx.getSystemService(android.app.AlarmManager::class.java) ?: return
        runCatching {
            am.setAndAllowWhileIdle(
                android.app.AlarmManager.ELAPSED_REALTIME,
                android.os.SystemClock.elapsedRealtime() + TimeUnit.MINUTES.toMillis(BootCore.WATCHDOG_MINUTES),
                alarmIntent(ctx),
            )
        }
    }

    private fun cancelAlarm(ctx: Context) {
        runCatching { ctx.getSystemService(android.app.AlarmManager::class.java)?.cancel(alarmIntent(ctx)) }
    }
}

/** Runs on the JobScheduler thread and only starts the server when autostart is still on. */
class BootJobService : JobService() {
    override fun onStartJob(params: JobParameters?): Boolean {
        try {
            if (Config(this).autostart && !ServerService.active) ServerService.start(this)
        } catch (e: Exception) {
            Jobs.line("Autostart watchdog failed: ${e.message ?: e.javaClass.simpleName}")
        }
        jobFinished(params, false)
        return false
    }

    override fun onStopJob(params: JobParameters?): Boolean = true
}
