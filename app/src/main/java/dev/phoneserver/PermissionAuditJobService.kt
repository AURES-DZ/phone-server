package dev.phoneserver

import android.app.job.JobParameters
import android.app.job.JobService
import android.content.Context

/**
 * JobService for the daily permission audit run (24h periodic, persisted).
 * Mirrors BootJobService pattern.
 */
class PermissionAuditJobService : JobService() {

    override fun onStartJob(params: JobParameters): Boolean {
        // Run audit on background thread
        Thread({
            PermissionAudit.runAudit(this)
            jobFinished(params, false)
        }).apply { isDaemon = true }.start()
        return true // work is ongoing on background thread
    }

    override fun onStopJob(params: JobParameters): Boolean {
        return true // reschedule
    }

    companion object {
        /**
         * Enqueues the job immediately (used for manual trigger from settings).
         */
        fun enqueue(context: Context) {
            val js = context.getSystemService(android.app.job.JobScheduler::class.java) ?: return
            val component = android.content.ComponentName(context, PermissionAuditJobService::class.java)
            val job = android.app.job.JobInfo.Builder(PermissionAuditCore.JOB_ID, component)
                .setOverrideDeadline(0)
                .build()
            js.schedule(job)
        }
    }
}