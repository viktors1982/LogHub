package com.loghub.suite.installer

import com.loghub.suite.data.model.SuiteAppId
import com.loghub.suite.data.prefs.HubPreferencesRepository
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class InstallEventBusAndPrefsTest {

    @Test
    fun installEventBusBuffersHighVolumeEventsWithoutDropping() = runTest {
        assertTrue(InstallEventBus.EVENT_BUFFER_CAPACITY >= 64)

        val expectedCount = 22
        val received = mutableListOf<InstallSessionEvent>()

        val collectorJob = launch(start = CoroutineStart.UNDISPATCHED) {
            InstallEventBus.events.take(expectedCount).collect { event ->
                received.add(event)
            }
        }

        // Emit 22 events synchronously (2 events per each of 11 apps) before yielding
        val appIds = SuiteAppId.entries
        for (i in 0 until expectedCount) {
            val appId = appIds[i % appIds.size]
            InstallEventBus.emit(
                InstallSessionEvent.Succeeded(
                    appId = appId,
                    targetPackageId = "com.example.${appId.key}",
                    versionCode = (i + 1).toLong(),
                    isBackground = false
                )
            )
        }

        collectorJob.join()
        assertEquals(expectedCount, received.size)
        assertEquals(
            (1L..expectedCount.toLong()).toList(),
            received.map { (it as InstallSessionEvent.Succeeded).versionCode }
        )
    }

    @Test
    fun activityLogRetentionCapIs150() {
        assertEquals(150, HubPreferencesRepository.MAX_ACTIVITY_ENTRIES)
    }
}
