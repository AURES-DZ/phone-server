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
 * reset the user's own choices. Silent mode is therefore enforced in code (the
 * `Config.silentMode` gate at every post below), not by an IMPORTANCE_NONE channel.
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
        if (Config(ctx).silentMode) return
        val nm = ctx.getSystemService(NotificationManager::class.java)
        ensureChannels(ctx)
        val b = Notification.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(ctx.getString(R.string.update_ready_title))
            .setContentText(ctx.getString(R.string.update_ready_text))
            .setContentIntent(open(ctx))
            .addAction(action(ctx, R.string.update_install_action, ACTION_INSTALL, 2))
            .setAutoCancel(true)
        nm.notify(ID_PROGRESS, b.build())
    }

    fun notifyAvailable(ctx: Context, version: String, notes: String, size: Long, sound: Boolean) {
        if (Config(ctx).silentMode) return
        val nm = ctx.getSystemService(NotificationManager::class.java)
        ensureChannels(ctx)
        val text = ctx.getString(
            R.string.update_available_text,
            version,
            Formatter.formatShortFileSize(ctx, size.coerceAtLeast(0)),
        )
        val b = Notification.Builder(ctx, if (sound) CHANNEL else CHANNEL_SILENT)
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
        if (Config(ctx).silentMode) return
        val nm = ctx.getSystemService(NotificationManager::class.java)
        ensureChannels(ctx)
        val pct = if (total > 0) ((100 * done) / total).toInt() else 0
        val b = Notification.Builder(ctx, CHANNEL_PROGRESS)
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

