package com.loghub.suite.installer

import com.loghub.suite.data.catalog.SuiteCatalog
import com.loghub.suite.data.model.ActivityLogEntry
import com.loghub.suite.data.model.ReleaseMetadataSource
import com.loghub.suite.data.model.RemoteReleaseInfo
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

        val expectedCount = 24
        val received = mutableListOf<InstallSessionEvent>()

        val collectorJob = launch(start = CoroutineStart.UNDISPATCHED) {
            InstallEventBus.events.take(expectedCount).collect { event ->
                received.add(event)
            }
        }

        // Emit 24 events synchronously (2 events per each of 12 apps) before yielding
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
    fun activityLogRetentionCapIs150AndRoundTripsJson() {
        assertEquals(150, HubPreferencesRepository.MAX_ACTIVITY_ENTRIES)

        val entries = (1..180).map { idx ->
            val appId = SuiteAppId.entries[idx % SuiteAppId.entries.size]
            ActivityLogEntry(
                timestampMs = 1_800_000_000_000L - idx * 1000L,
                appId = appId,
                summary = "Entry #$idx",
                isError = idx % 7 == 0
            )
        }
        val trimmed = HubPreferencesRepository.trimActivityLog(entries)
        assertEquals(150, trimmed.size)
        assertEquals("Entry #1", trimmed.first().summary)
        assertEquals("Entry #150", trimmed.last().summary)

        val encoded = HubPreferencesRepository.encodeActivityLogJson(trimmed)
        val decoded = HubPreferencesRepository.decodeActivityLogJson(encoded)
        assertEquals(trimmed, decoded)
    }

    @Test
    fun cachedReleasesJsonRoundTripsAll12Apps() {
        val allReleases = SuiteCatalog.allApps.associate { spec ->
            spec.id to RemoteReleaseInfo(
                appId = spec.id,
                tag = "v1.4.0",
                versionName = "1.4.0",
                versionCode = 5L,
                buildType = "release",
                applicationId = spec.releasePackageId,
                apkName = "${spec.displayName}-v1.4.0-release.apk",
                apkUrl = "https://github.com/viktors1982/${spec.githubRepo}/releases/download/v1.4.0/${spec.displayName}-v1.4.0-release.apk",
                apkSizeBytes = 6_500_000L,
                sha256 = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
                commitSha = "abc1234",
                publishedAtIso = "2026-12-19T09:00:00Z",
                publishedAtEpochMs = 1_797_670_800_000L,
                releaseNotes = "Release notes for ${spec.displayName}",
                source = ReleaseMetadataSource.UPDATE_JSON
            )
        }

        val encoded = HubPreferencesRepository.encodeCachedReleasesJson(allReleases)
        val decoded = HubPreferencesRepository.decodeCachedReleasesJson(encoded)
        assertEquals(12, decoded.size)
        assertEquals(allReleases, decoded)
    }
}
