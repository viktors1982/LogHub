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

    private const val GROUP_CONFIRM = "com.loghub.suite.GROUP_INSTALL_CONFIRM"
    private const val GROUP_SILENT = "com.loghub.suite.GROUP_SILENT_UPDATES"

    private const val NOTIF_UPDATES_SUMMARY = 4100
    private const val NOTIF_CONFIRM_SUMMARY = 4199
    private const val NOTIF_CONFIRM_BASE = 4200
    private const val NOTIF_SILENT_SUMMARY = 4299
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

        val childTitle = context.getString(R.string.notif_confirm_title, appSpec.displayName)
        val notification = NotificationCompat.Builder(context, CHANNEL_UPDATES)
            .setSmallIcon(R.drawable.ic_stat_loghub)
            .setContentTitle(childTitle)
            .setContentText(context.getString(R.string.notif_confirm_body))
            .setAutoCancel(true)
            .setContentIntent(pi)
            .setGroup(GROUP_CONFIRM)
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_SUMMARY)
            .build()

        safeNotify(context, NOTIF_CONFIRM_BASE + appSpec.id.ordinal, notification)

        val openIntent = Intent(context, MainActivity::class.java).apply {
            action = SuiteCatalog.ACTION_CHECK_UPDATES
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val summaryPi = PendingIntent.getActivity(
            context,
            NOTIF_CONFIRM_SUMMARY,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val summaryTitle = context.getString(R.string.notif_confirm_group_title)
        val summaryStyle = buildGroupInboxStyle(
            context = context,
            groupKey = GROUP_CONFIRM,
            summaryId = NOTIF_CONFIRM_SUMMARY,
            summaryTitle = summaryTitle,
            latestLine = childTitle
        )
        val summaryNotification = NotificationCompat.Builder(context, CHANNEL_UPDATES)
            .setSmallIcon(R.drawable.ic_stat_loghub)
            .setContentTitle(summaryTitle)
            .setContentText(context.getString(R.string.notif_confirm_group_body))
            .setStyle(summaryStyle)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(summaryPi)
            .setGroup(GROUP_CONFIRM)
            .setGroupSummary(true)
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_SUMMARY)
            .build()

        safeNotify(context, NOTIF_CONFIRM_SUMMARY, summaryNotification)
    }

    fun cancelInstallConfirmation(context: Context, appSpec: SuiteAppSpec) {
        val childId = NOTIF_CONFIRM_BASE + appSpec.id.ordinal
        val compat = NotificationManagerCompat.from(context)
        runCatching { compat.cancel(childId) }
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val hasRemainingChildren = runCatching {
            manager.activeNotifications.any {
                it.id != NOTIF_CONFIRM_SUMMARY &&
                    it.id != childId &&
                    it.notification.group == GROUP_CONFIRM
            }
        }.getOrDefault(false)
        if (!hasRemainingChildren) {
            runCatching { compat.cancel(NOTIF_CONFIRM_SUMMARY) }
        }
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

        val childTitle = context.getString(R.string.notif_silent_done_title, appSpec.displayName)
        val notification = NotificationCompat.Builder(context, CHANNEL_SILENT)
            .setSmallIcon(R.drawable.ic_stat_loghub)
            .setContentTitle(childTitle)
            .setContentText(context.getString(R.string.notif_silent_done_body))
            .setAutoCancel(true)
            .setContentIntent(pi)
            .setGroup(GROUP_SILENT)
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_SUMMARY)
            .build()

        safeNotify(context, NOTIF_SILENT_BASE + appSpec.id.ordinal, notification)

        val summaryPi = PendingIntent.getActivity(
            context,
            NOTIF_SILENT_SUMMARY,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val summaryTitle = context.getString(R.string.notif_silent_group_title)
        val summaryStyle = buildGroupInboxStyle(
            context = context,
            groupKey = GROUP_SILENT,
            summaryId = NOTIF_SILENT_SUMMARY,
            summaryTitle = summaryTitle,
            latestLine = childTitle
        )
        val summaryNotification = NotificationCompat.Builder(context, CHANNEL_SILENT)
            .setSmallIcon(R.drawable.ic_stat_loghub)
            .setContentTitle(summaryTitle)
            .setContentText(context.getString(R.string.notif_silent_group_body))
            .setStyle(summaryStyle)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(summaryPi)
            .setGroup(GROUP_SILENT)
            .setGroupSummary(true)
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_SUMMARY)
            .build()

        safeNotify(context, NOTIF_SILENT_SUMMARY, summaryNotification)
    }

    private fun buildGroupInboxStyle(
        context: Context,
        groupKey: String,
        summaryId: Int,
        summaryTitle: String,
        latestLine: String
    ): NotificationCompat.InboxStyle {
        val style = NotificationCompat.InboxStyle()
            .setBigContentTitle(summaryTitle)
            .setSummaryText(summaryTitle)
        val lines = LinkedHashSet<String>()
        val manager = context.getSystemService(NotificationManager::class.java)
        runCatching {
            manager?.activeNotifications
                ?.filter { it.id != summaryId && it.notification.group == groupKey }
                ?.forEach { sbn ->
                    val title = sbn.notification.extras
                        ?.getCharSequence(android.app.Notification.EXTRA_TITLE)
                        ?.toString()
                        ?.trim()
                    if (!title.isNullOrEmpty()) {
                        lines.add(title)
                    }
                }
        }
        lines.add(latestLine)
        lines.take(8).forEach { style.addLine(it) }
        return style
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
