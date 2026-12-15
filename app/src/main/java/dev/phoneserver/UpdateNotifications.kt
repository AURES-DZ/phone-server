package dev.phoneserver

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.Uri
import android.provider.Settings
import android.text.format.Formatter

/**
 * Notifies the phone when a new Phone Server build is published and while it downloads.
 *
 * The notification carries a Download action, so the update can be started from the phone's
 * shade without opening the dashboard. Nothing installs by itself unless the user asked for it.
 *
 * Channels are per category: updates that need a decision use [CHANNEL] (default importance),
 * the quiet variant of those uses [CHANNEL_SILENT] (low), and download progress uses
 * [CHANNEL_PROGRESS] (low). Android ignores importance and name changes on a channel that
 * already exists, so channels are never deleted or recreated to retune them — that would
 * reset the user's own choices. Silent mode and per-service policy are therefore enforced in
 * code at every post below, through the one [NotifyPolicyCore] decision ([Notify.decideFor]),
 * not by an IMPORTANCE_NONE channel.
 */
object UpdateNotifications {
    private const val CHANNEL = "updates"
    private const val CHANNEL_SILENT = "updates_silent"
    private const val CHANNEL_PROGRESS = "updates_progress"
    const val ID_AVAILABLE = 3
    const val ID_PROGRESS = 4
    const val ACTION_DOWNLOAD = "dev.phoneserver.action.UPDATE_DOWNLOAD"
    const val ACTION_DISMISS = "dev.phoneserver.action.UPDATE_DISMISS"
    const val ACTION_INSTALL = "dev.phoneserver.action.UPDATE_INSTALL"

    /** The download finished and the user asked to install it themselves (download-only mode). */
    fun notifyReady(ctx: Context) {
        // WARNING is the ready alert's core severity: its mapped importance is DEFAULT, the
        // importance CHANNEL was created with, and its channelId is CHANNEL itself.
        val decision = Notify.decideFor(
            ctx, "updates", NotifyPolicyCore.Category.UPDATES, NotifyPolicyCore.Severity.WARNING,
        )
        if (!decision.notify) return
        val nm = ctx.getSystemService(NotificationManager::class.java)
        ensureChannels(ctx)
        val b = Notification.Builder(ctx, decision.channelId)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(ctx.getString(R.string.update_ready_title))
            .setContentText(ctx.getString(R.string.update_ready_text))
            .setContentIntent(open(ctx))
            .addAction(action(ctx, R.string.update_install_action, ACTION_INSTALL, 2))
            .setAutoCancel(true)
        nm.notify(ID_PROGRESS, b.build())
    }

    fun notifyAvailable(ctx: Context, version: String, notes: String, size: Long, sound: Boolean) {
        // `sound` keeps its old meaning through the core severity table: a sounding update is
        // a WARNING (DEFAULT importance, CHANNEL), a quiet one INFO (LOW importance, posted to
        // the legacy CHANNEL_SILENT by channelFor). On suppression nothing is posted.
        val decision = Notify.decideFor(
            ctx, "updates", NotifyPolicyCore.Category.UPDATES,
            if (sound) NotifyPolicyCore.Severity.WARNING else NotifyPolicyCore.Severity.INFO,
        )
        if (!decision.notify) return
        val nm = ctx.getSystemService(NotificationManager::class.java)
        ensureChannels(ctx)
        val text = ctx.getString(
            R.string.update_available_text,
            version,
            Formatter.formatShortFileSize(ctx, size.coerceAtLeast(0)),
        )
        val b = Notification.Builder(ctx, channelFor(decision, sound))
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(ctx.getString(R.string.update_available_title, version))
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(if (notes.isBlank()) text else "$text\n\n${notes.take(800)}"))
            .setContentIntent(open(ctx))
            .addAction(action(ctx, R.string.update_download_action, ACTION_DOWNLOAD, 1))
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
        nm.notify(ID_AVAILABLE, b.build())
    }

    fun progress(ctx: Context, done: Long, total: Long) {
        // Progress is INFO in the core table (always LOW importance there); its channelId is
        // the existing CHANNEL_PROGRESS.
        val decision = Notify.decideFor(
            ctx, "updates", NotifyPolicyCore.Category.PROGRESS, NotifyPolicyCore.Severity.INFO,
        )
        if (!decision.notify) return
        val nm = ctx.getSystemService(NotificationManager::class.java)
        ensureChannels(ctx)
        val pct = if (total > 0) ((100 * done) / total).toInt() else 0
        val b = Notification.Builder(ctx, decision.channelId)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(ctx.getString(R.string.update_downloading_title))
            .setContentText(
                ctx.getString(
                    R.string.update_progress,
                    Formatter.formatShortFileSize(ctx, done.coerceAtLeast(0)),
                    Formatter.formatShortFileSize(ctx, total.coerceAtLeast(0)),
                ),
            )
            .setProgress(100, pct.coerceIn(0, 100), total <= 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
        nm.notify(ID_PROGRESS, b.build())
    }

    /**
     * The channel an updates decision posts to. The core maps every update alert to [CHANNEL];
     * the pre-core quiet variant (`sound=false`) posted to the legacy [CHANNEL_SILENT] instead,
     * and that split is preserved here so existing installs keep the exact channels — and the
     * user's own retuning of them. Decisions for any other channel pass through unchanged.
     */
    fun channelFor(decision: NotifyPolicyCore.Decision, sound: Boolean): String =
        if (!sound && decision.channelId == CHANNEL) CHANNEL_SILENT else decision.channelId

    fun clear(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.cancel(ID_AVAILABLE)
        nm.cancel(ID_PROGRESS)
    }

    fun clearProgress(ctx: Context) {
        ctx.getSystemService(NotificationManager::class.java).cancel(ID_PROGRESS)
    }

    private fun open(ctx: Context) = PendingIntent.getActivity(
        ctx, 0, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun action(ctx: Context, label: Int, action: String, request: Int) =
        Notification.Action.Builder(
            Icon.createWithResource(ctx, R.drawable.ic_stat),
            ctx.getString(label),
            PendingIntent.getBroadcast(
                ctx, request, Intent(ctx, UpdateActionReceiver::class.java).setAction(action),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            ),
        ).build()

    /**
     * Opens Android's per-channel screen for the updates channel, so the user can retune its
     * importance/sound there; falls back to the app-wide notification settings (the same
     * fallback as `PhoneControl.openAppNotifications`), then to app info. Channels are
     * created first because the channel screen needs [CHANNEL] to exist. Returns true when
     * a settings screen was opened.
     */
    fun openChannelSettings(ctx: Context): Boolean {
        ensureChannels(ctx)
        val pkg = ctx.packageName
        val channelIntent = Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).apply {
            putExtra(Settings.EXTRA_APP_PACKAGE, pkg)
            putExtra(Settings.EXTRA_CHANNEL_ID, CHANNEL)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            ctx.startActivity(channelIntent)
            return true
        } catch (_: Exception) {
        }
        val appIntent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
            putExtra(Settings.EXTRA_APP_PACKAGE, pkg)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            ctx.startActivity(appIntent)
            return true
        } catch (_: Exception) {
        }
        val infoIntent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", pkg, null)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            ctx.startActivity(infoIntent)
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun ensureChannels(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, ctx.getString(R.string.update_notif_channel), NotificationManager.IMPORTANCE_DEFAULT),
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_SILENT, ctx.getString(R.string.update_notif_channel_silent), NotificationManager.IMPORTANCE_LOW),
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_PROGRESS, ctx.getString(R.string.update_notif_channel_progress), NotificationManager.IMPORTANCE_LOW),
        )
        // Category channels for the other NotifyPolicyCore families, created at the core's
        // importance for the baseline severity that family's existing notifier already uses:
        // cluster/power/camera reuse the exact name and importance their owners create them
        // with (Cluster, Power, CameraService — camera including its silent, vibration-free
        // flags), so whichever runs first creates the identical channel. Backup/service/other
        // have no existing channel-name string, so they use the category wire name (strings.xml
        // is not edited here). Per-service channels use the daemon's own name. Android ignores
        // name/importance changes on an existing channel id, so these create calls never
        // delete, recreate or retune a channel — the user's choices on it are preserved.
        nm.createNotificationChannel(
            NotificationChannel(
                NotifyPolicyCore.channelId(NotifyPolicyCore.Category.BACKUP), "backup",
                androidImportance(NotifyPolicyCore.importance(
                    NotifyPolicyCore.Category.BACKUP, NotifyPolicyCore.Severity.WARNING)),
            ),
        )
        nm.createNotificationChannel(
            NotificationChannel(
                NotifyPolicyCore.channelId(NotifyPolicyCore.Category.CLUSTER), "Cluster pairing",
                androidImportance(NotifyPolicyCore.importance(
                    NotifyPolicyCore.Category.CLUSTER, NotifyPolicyCore.Severity.CRITICAL)),
            ),
        )
        nm.createNotificationChannel(
            NotificationChannel(
                NotifyPolicyCore.channelId(NotifyPolicyCore.Category.POWER), "Power and app use",
                androidImportance(NotifyPolicyCore.importance(
                    NotifyPolicyCore.Category.POWER, NotifyPolicyCore.Severity.WARNING)),
            ),
        )
        nm.createNotificationChannel(
            NotificationChannel(
                NotifyPolicyCore.channelId(NotifyPolicyCore.Category.CAMERA), "IPCam",
                androidImportance(NotifyPolicyCore.importance(
                    NotifyPolicyCore.Category.CAMERA, NotifyPolicyCore.Severity.INFO)),
            ).apply {
                setSound(null, null)
                enableVibration(false)
            },
        )
        nm.createNotificationChannel(
            NotificationChannel(
                NotifyPolicyCore.channelId(NotifyPolicyCore.Category.SERVICE), "service",
                androidImportance(NotifyPolicyCore.importance(
                    NotifyPolicyCore.Category.SERVICE, NotifyPolicyCore.Severity.INFO)),
            ),
        )
        nm.createNotificationChannel(
            NotificationChannel(
                NotifyPolicyCore.channelId(NotifyPolicyCore.Category.OTHER), "other",
                androidImportance(NotifyPolicyCore.importance(
                    NotifyPolicyCore.Category.OTHER, NotifyPolicyCore.Severity.INFO)),
            ),
        )
        ServerService.supervisor?.daemons?.forEach { daemon ->
            val name = daemon.spec.name
            nm.createNotificationChannel(
                NotificationChannel(
                    NotifyPolicyCore.channelId(NotifyPolicyCore.Category.SERVICE, name), name,
                    androidImportance(NotifyPolicyCore.importance(
                        NotifyPolicyCore.Category.SERVICE, NotifyPolicyCore.Severity.INFO)),
                ),
            )
        }
    }

    /** Maps a core [NotifyPolicyCore.Importance] to the Android channel importance constant. */
    private fun androidImportance(importance: NotifyPolicyCore.Importance): Int = when (importance) {
        NotifyPolicyCore.Importance.NONE -> NotificationManager.IMPORTANCE_NONE
        NotifyPolicyCore.Importance.LOW -> NotificationManager.IMPORTANCE_LOW
        NotifyPolicyCore.Importance.DEFAULT -> NotificationManager.IMPORTANCE_DEFAULT
        NotifyPolicyCore.Importance.HIGH -> NotificationManager.IMPORTANCE_HIGH
    }
}

/** Handles the notification's Download/Dismiss actions. */
class UpdateActionReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        when (intent.action) {
            UpdateNotifications.ACTION_DOWNLOAD -> Updater.installLatest(ctx)
            UpdateNotifications.ACTION_INSTALL -> Updater.applyDownloaded(ctx)
            UpdateNotifications.ACTION_DISMISS -> UpdateNotifications.clear(ctx)
        }
    }
}

