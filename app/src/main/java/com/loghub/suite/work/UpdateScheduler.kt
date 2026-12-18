package com.loghub.suite.work

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.loghub.suite.data.model.CheckIntervalHours
import com.loghub.suite.data.model.HubSettings
import java.util.concurrent.TimeUnit

object UpdateScheduler {

    private const val UNIQUE_WORK_NAME = "loghub_periodic_auto_update"

    fun syncSchedule(context: Context, settings: HubSettings) {
        val wm = WorkManager.getInstance(context)
        if (settings.checkInterval == CheckIntervalHours.OFF) {
            wm.cancelUniqueWork(UNIQUE_WORK_NAME)
            return
        }

        val constraints = Constraints.Builder()
            .setRequiredNetworkType(
                if (settings.wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED
            )
            .setRequiresBatteryNotLow(true)
            .build()

        val request = PeriodicWorkRequestBuilder<AutoUpdateWorker>(
            settings.checkInterval.hours,
            TimeUnit.HOURS
        )
            .setConstraints(constraints)
            .build()

        wm.enqueueUniquePeriodicWork(
            UNIQUE_WORK_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            request
        )
    }
}
