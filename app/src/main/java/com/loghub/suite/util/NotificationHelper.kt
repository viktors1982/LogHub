package com.loghub.suite.util

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.loghub.suite.MainActivity
import com.loghub.suite.R
import com.loghub.suite.data.catalog.SuiteCatalog
import com.loghub.suite.data.model.SuiteAppSpec

object NotificationHelper {

    private const val CHANNEL_UPDATES = "loghub_updates"
    private const val CHANNEL_SILENT = "loghub_silent_results"

    private const val NOTIF_UPDATES_SUMMARY = 4100
    private const val NOTIF_CONFIRM_BASE = 4200
    private const val NOTIF_SILENT_BASE = 4300

    fun ensureChannels(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return

        val updatesChannel = NotificationChannel(
            CHANNEL_UPDATES,
            context.getString(R.string.notif_channel_updates_name),
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = context.getString(R.string.notif_channel_updates_desc)
        }

        val silentChannel = NotificationChannel(
            CHANNEL_SILENT,
            context.getString(R.string.notif_channel_silent_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = context.getString(R.string.notif_channel_silent_desc)
        }

        manager.createNotificationChannel(updatesChannel)
        manager.createNotificationChannel(silentChannel)
    }

    fun hasNotificationPermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun postUpdatesAvailable(context: Context, appNames: List<String>) {
        if (appNames.isEmpty() || !hasNotificationPermission(context)) return
        ensureChannels(context)

        val openIntent = Intent(context, MainActivity::class.java).apply {
            action = SuiteCatalog.ACTION_CHECK_UPDATES
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(
            context,
            NOTIF_UPDATES_SUMMARY,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val title = context.resources.getQuantityString(
            R.plurals.notif_updates_title,
            appNames.size,
            appNames.size
        )
        val body = appNames.joinToString(", ")

        val notification = NotificationCompat.Builder(context, CHANNEL_UPDATES)
            .setSmallIcon(R.drawable.ic_stat_loghub)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()

        safeNotify(context, NOTIF_UPDATES_SUMMARY, notification)
    }

    fun postInstallConfirmationNeeded(
        context: Context,
        appSpec: SuiteAppSpec,
        confirmIntent: Intent
    ) {
        if (!hasNotificationPermission(context)) return
        ensureChannels(context)

        confirmIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val pi = PendingIntent.getActivity(
            context,
            NOTIF_CONFIRM_BASE + appSpec.id.ordinal,
            confirmIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_UPDATES)
            .setSmallIcon(R.drawable.ic_stat_loghub)
            .setContentTitle(context.getString(R.string.notif_confirm_title, appSpec.displayName))
            .setContentText(context.getString(R.string.notif_confirm_body))
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()

        safeNotify(context, NOTIF_CONFIRM_BASE + appSpec.id.ordinal, notification)
    }

    fun postSilentUpdateSuccess(context: Context, appSpec: SuiteAppSpec) {
        if (!hasNotificationPermission(context)) return
        ensureChannels(context)

        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(
            context,
            NOTIF_SILENT_BASE + appSpec.id.ordinal,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_SILENT)
            .setSmallIcon(R.drawable.ic_stat_loghub)
            .setContentTitle(context.getString(R.string.notif_silent_done_title, appSpec.displayName))
            .setContentText(context.getString(R.string.notif_silent_done_body))
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()

        safeNotify(context, NOTIF_SILENT_BASE + appSpec.id.ordinal, notification)
    }

    private fun safeNotify(
        context: Context,
        id: Int,
        notification: android.app.Notification
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        try {
            NotificationManagerCompat.from(context).notify(id, notification)
        } catch (_: SecurityException) {
            // Permission revoked concurrently
        }
    }
}
