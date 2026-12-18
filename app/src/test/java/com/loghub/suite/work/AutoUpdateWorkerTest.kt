package com.loghub.suite.work

import androidx.work.ListenableWorker
import com.loghub.suite.data.catalog.SuiteCatalog
import com.loghub.suite.data.model.ActivityLogEntry
import com.loghub.suite.data.model.AppThemeMode
import com.loghub.suite.data.model.BuildChannelPreference
import com.loghub.suite.data.model.CheckIntervalHours
import com.loghub.suite.data.model.HubSettings
import com.loghub.suite.data.model.InstalledPackageState
import com.loghub.suite.data.model.RemoteReleaseInfo
import com.loghub.suite.data.model.SuiteAppId
import com.loghub.suite.data.model.SuiteAppSpec
import com.loghub.suite.data.model.TrackedInstallRecord
import com.loghub.suite.data.prefs.HubPreferencesStore
import com.loghub.suite.data.remote.DownloadedApkResult
import com.loghub.suite.data.remote.GitHubReleaseClient
import com.loghub.suite.data.remote.HttpStatusException
import com.loghub.suite.installer.ApkInstaller
import com.loghub.suite.installer.AppPackageInspector
import com.loghub.suite.installer.InstallCommitOutcome
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

class AutoUpdateWorkerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun skipsUninstalledAppsBeforeFetchAndBoundsConcurrencyTo4() = runBlocking {
        val installedIds = setOf(
            SuiteAppId.VOLTLOG,
            SuiteAppId.WICELLLOG,
            SuiteAppId.VEKTORLOG,
            SuiteAppId.FLIGHTLOG,
            SuiteAppId.VITALLOG,
            SuiteAppId.LOGHUB
        )
        val installedMap = SuiteCatalog.allApps
            .filter { it.id in installedIds }
            .associate {
                it.id to sampleInstalled(
                    spec = it,
                    versionCode = 2L,
                    canSilent = !it.isSelf,
                    versionName = "2.0.0",
                    lastUpdateTimeMs = 1_800_000_000_000L
                )
            }

        val prefs = InMemoryPrefsStore()
        val inspector = InMemoryInspector(installedMap, canInstall = true)
        val polledApps = CopyOnWriteArrayList<SuiteAppId>()
        val inFlight = AtomicInteger(0)
        val maxInFlight = AtomicInteger(0)

        val client = GitHubReleaseClient(
            customTextFetcher = { url, _, _ ->
                val cur = inFlight.incrementAndGet()
                maxInFlight.accumulateAndGet(cur, Math::max)
                try {
                    Thread.sleep(30L)
                    val spec = SuiteCatalog.allApps.first { url == it.updateJsonUrl }
                    polledApps.add(spec.id)
                    updateJsonFor(spec, versionCode = 2L, versionName = "2.0.0")
                } finally {
                    inFlight.decrementAndGet()
                }
            }
        )
        val installer = InMemoryInstaller()
        val notified = mutableListOf<String>()

        val result = AutoUpdateWorker.execute(
            prefs = prefs,
            inspector = inspector,
            releaseClient = client,
            installManager = installer,
            cacheDir = tempFolder.root,
            isStopped = { false },
            formatSigMismatchBg = { "sig mismatch $it" },
            postUpdatesAvailable = { notified.addAll(it) }
        )

        assertEquals(ListenableWorker.Result.success(), result)
        assertEquals(1, installer.pruneCalls.get())
        // NEVER polled the 5 uninstalled Wave 2 apps!
        assertEquals(installedIds, polledApps.toSet())
        assertEquals(installedIds.size, polledApps.size)
        // Bounded to Semaphore(4)
        assertTrue("Expected maxInFlight in 2..4, got ${maxInFlight.get()}", maxInFlight.get() in 2..4)
        // Single batched cache write
        assertEquals(1, prefs.saveCachedReleasesCalls.get())
        assertEquals(installedIds.size, prefs.cachedReleases.size)
        assertTrue(notified.isEmpty())
    }

    @Test
    fun returnsRetryOnAllNetworkErrorsOrMixed404AndNetworkErrorButNotAll404s() = runBlocking {
        val installedMap = mapOf(
            SuiteAppId.VOLTLOG to sampleInstalled(SuiteCatalog.voltLog, 1L, canSilent = true),
            SuiteAppId.MACROLOG to sampleInstalled(SuiteCatalog.macroLog, 1L, canSilent = true)
        )
        val inspector = InMemoryInspector(installedMap, canInstall = true)

        // Case 1: All fetches fail with network IOException -> Result.retry()
        val allNetErrClient = GitHubReleaseClient { _, _, _ -> throw IOException("No network") }
        assertEquals(
            ListenableWorker.Result.retry(),
            AutoUpdateWorker.execute(
                prefs = InMemoryPrefsStore(),
                inspector = inspector,
                releaseClient = allNetErrClient,
                installManager = InMemoryInstaller(),
                cacheDir = tempFolder.root,
                isStopped = { false },
                formatSigMismatchBg = { it },
                postUpdatesAvailable = {}
            )
        )

        // Case 2: VoltLog fails with IOException while MacroLog returns HTTP 404 (NoReleasePublishedException)
        // Zero releases succeeded and a real network error occurred -> MUST return Result.retry()
        val mixedClient = GitHubReleaseClient { url, _, _ ->
            if (url.contains("MacroLog")) throw HttpStatusException(404, url)
            throw IOException("Transient timeout")
        }
        assertEquals(
            ListenableWorker.Result.retry(),
            AutoUpdateWorker.execute(
                prefs = InMemoryPrefsStore(),
                inspector = inspector,
                releaseClient = mixedClient,
                installManager = InMemoryInstaller(),
                cacheDir = tempFolder.root,
                isStopped = { false },
                formatSigMismatchBg = { it },
                postUpdatesAvailable = {}
            )
        )

        // Case 3: Both installed apps return HTTP 404 (no releases published yet) -> Result.success() (no retry loop!)
        val all404Client = GitHubReleaseClient { url, _, _ -> throw HttpStatusException(404, url) }
        assertEquals(
            ListenableWorker.Result.success(),
            AutoUpdateWorker.execute(
                prefs = InMemoryPrefsStore(),
                inspector = inspector,
                releaseClient = all404Client,
                installManager = InMemoryInstaller(),
                cacheDir = tempFolder.root,
                isStopped = { false },
                formatSigMismatchBg = { it },
                postUpdatesAvailable = {}
            )
        )
    }

    @Test
    fun respectsIsStoppedBeforeDownloadAndReturnsRetry() = runBlocking {
        val installedMap = mapOf(
            SuiteAppId.VOLTLOG to sampleInstalled(SuiteCatalog.voltLog, 1L, canSilent = true)
        )
        var stopped = false
        val downloadCalls = AtomicInteger(0)
        val client = GitHubReleaseClient(
            customTextFetcher = { _, _, _ ->
                updateJsonFor(SuiteCatalog.voltLog, versionCode = 2L, versionName = "2.0.0")
            },
            customApkDownloader = { _, targetFile, _, _, _ ->
                downloadCalls.incrementAndGet()
                DownloadedApkResult(targetFile, "a".repeat(64), 10L)
            }
        )
        val prefs = InMemoryPrefsStore(
            onSaveCachedReleases = { stopped = true }
        )

        val result = AutoUpdateWorker.execute(
            prefs = prefs,
            inspector = InMemoryInspector(installedMap, canInstall = true),
            releaseClient = client,
            installManager = InMemoryInstaller(),
            cacheDir = tempFolder.root,
            isStopped = { stopped },
            formatSigMismatchBg = { it },
            postUpdatesAvailable = {}
        )

        assertEquals(ListenableWorker.Result.retry(), result)
        assertEquals(0, downloadCalls.get())
    }

    @Test
    fun handlesSilentCommitNonSilentNotifySelfNotifyAndBackgroundSigMismatchCleanup() = runBlocking {
        val installedMap = mapOf(
            // Silent-ready -> downloads & commits silently
            SuiteAppId.VOLTLOG to sampleInstalled(SuiteCatalog.voltLog, 1L, canSilent = true),
            // Not silent-ready -> skips download, notifies user
            SuiteAppId.WICELLLOG to sampleInstalled(SuiteCatalog.wiCellLog, 1L, canSilent = false),
            // Silent-ready but SignatureMismatch -> deletes downloaded APK, logs activity, notifies user
            SuiteAppId.VEKTORLOG to sampleInstalled(SuiteCatalog.vektorLog, 1L, canSilent = true),
            // Self app (LogHub) -> never silent-updated, notifies user
            SuiteAppId.LOGHUB to sampleInstalled(SuiteCatalog.logHub, 1L, canSilent = false)
        )
        val prefs = InMemoryPrefsStore()
        val downloadedFiles = ConcurrentHashMap<SuiteAppId, File>()
        val client = GitHubReleaseClient(
            customTextFetcher = { url, _, _ ->
                val spec = SuiteCatalog.allApps.first { url == it.updateJsonUrl }
                updateJsonFor(spec, versionCode = 2L, versionName = "2.0.0")
            },
            customApkDownloader = { url, targetFile, _, _, _ ->
                targetFile.parentFile?.mkdirs()
                targetFile.writeText("apk-payload")
                val spec = SuiteCatalog.allApps.first { url.contains("/${it.githubRepo}/") }
                downloadedFiles[spec.id] = targetFile
                DownloadedApkResult(targetFile, "e".repeat(64), 11L)
            }
        )
        val committedApps = CopyOnWriteArrayList<SuiteAppId>()
        val installer = InMemoryInstaller { appId, apkFile, pkgId, isBg ->
            assertTrue("Worker commits must set isBackground=true", isBg)
            assertTrue("Worker APK filename should use bg- prefix", apkFile.name.startsWith("bg-"))
            if (appId == SuiteAppId.VEKTORLOG) {
                Result.success(
                    InstallCommitOutcome.SignatureMismatch(
                        installedCertShort = "AAAA",
                        apkCertShort = "BBBB",
                        targetPackageId = pkgId,
                        apkPath = apkFile.absolutePath
                    )
                )
            } else {
                committedApps.add(appId)
                apkFile.delete()
                Result.success(InstallCommitOutcome.Committed)
            }
        }
        val notified = mutableListOf<String>()

        val result = AutoUpdateWorker.execute(
            prefs = prefs,
            inspector = InMemoryInspector(installedMap, canInstall = true),
            releaseClient = client,
            installManager = installer,
            cacheDir = tempFolder.root,
            isStopped = { false },
            formatSigMismatchBg = { "$it skipped: sig mismatch" },
            postUpdatesAvailable = { notified.addAll(it) }
        )

        assertEquals(ListenableWorker.Result.success(), result)
        assertEquals(listOf(SuiteAppId.VOLTLOG), committedApps.toList())
        // WiCellLog & LogHub should NOT have downloaded APKs
        assertEquals(setOf(SuiteAppId.VOLTLOG, SuiteAppId.VEKTORLOG), downloadedFiles.keys)
        // VektorLog SignatureMismatch APK must be deleted in background
        assertFalse(downloadedFiles.getValue(SuiteAppId.VEKTORLOG).exists())
        // Activity error recorded for VektorLog
        assertEquals(1, prefs.activities.size)
        assertEquals(SuiteAppId.VEKTORLOG, prefs.activities.first().appId)
        assertTrue(prefs.activities.first().isError)
        // Notified list includes WiCellLog, VektorLog, LogHub (NOT VoltLog which silently committed)
        assertEquals(
            setOf("WiCellLog v2.0.0", "VektorLog v2.0.0", "LogHub v2.0.0"),
            notified.toSet()
        )
    }

    private fun sampleInstalled(
        spec: SuiteAppSpec,
        versionCode: Long,
        canSilent: Boolean,
        versionName: String = "1.0.0",
        lastUpdateTimeMs: Long = 1_700_000_000_000L
    ) = InstalledPackageState(
        packageId = spec.releasePackageId,
        versionCode = versionCode,
        versionName = versionName,
        lastUpdateTimeMs = lastUpdateTimeMs,
        installerPackageName = if (canSilent) "com.loghub.suite" else "com.android.packageinstaller",
        isDebugVariant = false,
        signingCertSha256 = "deadbeef",
        canSilentUpdate = canSilent
    )

    private fun updateJsonFor(
        spec: SuiteAppSpec,
        versionCode: Long,
        versionName: String
    ): String = """
        {
          "appId": "${spec.id.key}",
          "applicationId": "${spec.releasePackageId}",
          "tag": "v$versionName",
          "versionName": "$versionName",
          "versionCode": $versionCode,
          "buildType": "release",
          "apkName": "${spec.displayName}-v$versionName-release.apk",
          "apkUrl": "https://github.com/viktors1982/${spec.githubRepo}/releases/download/v$versionName/${spec.displayName}-v$versionName-release.apk",
          "apkSizeBytes": 4200000,
          "sha256": "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
          "commit": "abc1234",
          "publishedAt": "2026-12-18T20:00:00Z",
          "releaseNotes": "Release"
        }
    """.trimIndent()

    private class InMemoryPrefsStore(
        private val settings: HubSettings = HubSettings(),
        private val onSaveCachedReleases: (() -> Unit)? = null
    ) : HubPreferencesStore {
        val cachedReleases = ConcurrentHashMap<SuiteAppId, RemoteReleaseInfo>()
        val activities = CopyOnWriteArrayList<ActivityLogEntry>()
        val saveCachedReleasesCalls = AtomicInteger(0)
        override val settingsFlow: Flow<HubSettings> = MutableStateFlow(settings)
        override val activityLogFlow: Flow<List<ActivityLogEntry>> = MutableStateFlow(emptyList())
        override fun getCachedThemeMode(): AppThemeMode = settings.themeMode
        override suspend fun getCurrentSettings(): HubSettings = settings
        override suspend fun setThemeMode(mode: AppThemeMode) {}
        override suspend fun setCheckInterval(interval: CheckIntervalHours) {}
        override suspend fun setSilentAutoUpdateEnabled(enabled: Boolean) {}
        override suspend fun setWifiOnly(enabled: Boolean) {}
        override suspend fun setDetectSameVersionRebuilds(enabled: Boolean) {}
        override suspend fun setChannelPreference(pref: BuildChannelPreference) {}
        override suspend fun setGithubToken(token: String) {}
        override suspend fun recordLastCheck(epochMs: Long) {}
        override suspend fun getTrackedInstalls(): Map<SuiteAppId, TrackedInstallRecord> = emptyMap()
        override suspend fun saveTrackedInstall(appId: SuiteAppId, record: TrackedInstallRecord) {}
        override suspend fun getCachedReleases(): Map<SuiteAppId, RemoteReleaseInfo> = cachedReleases.toMap()
        override suspend fun saveCachedRelease(info: RemoteReleaseInfo) { saveCachedReleases(listOf(info)) }
        override suspend fun saveCachedReleases(
            releases: Collection<RemoteReleaseInfo>,
            removeAppIds: Collection<SuiteAppId>
        ) {
            if (releases.isEmpty() && removeAppIds.isEmpty()) return
            saveCachedReleasesCalls.incrementAndGet()
            removeAppIds.forEach { cachedReleases.remove(it) }
            releases.forEach { cachedReleases[it.appId] = it }
            onSaveCachedReleases?.invoke()
        }
        override suspend fun appendActivity(appId: SuiteAppId, summary: String, isError: Boolean) {
            activities.add(ActivityLogEntry(System.currentTimeMillis(), appId, summary, isError))
        }
        override suspend fun clearActivityLog() { activities.clear() }
    }

    private class InMemoryInspector(
        private val installed: Map<SuiteAppId, InstalledPackageState>,
        private val canInstall: Boolean
    ) : AppPackageInspector {
        override fun canRequestPackageInstalls(): Boolean = canInstall
        override fun inspect(spec: SuiteAppSpec, channelPreference: BuildChannelPreference): InstalledPackageState? =
            installed[spec.id]
        override fun launchApp(packageId: String): Boolean = true
    }

    private class InMemoryInstaller(
        private val onCommit: suspend (SuiteAppId, File, String, Boolean) -> Result<InstallCommitOutcome> =
            { _, _, _, _ -> Result.success(InstallCommitOutcome.Committed) }
    ) : ApkInstaller {
        val pruneCalls = AtomicInteger(0)
        override fun pruneStaleCachedApks(maxAgeMs: Long, excludeFile: File?): Int {
            pruneCalls.incrementAndGet()
            return 0
        }
        override suspend fun commitApkInstall(
            appId: SuiteAppId,
            apkFile: File,
            expectedPackageId: String,
            apkSha256: String,
            commitSha: String?,
            fallbackVersionCode: Long,
            isBackground: Boolean,
            skipSignaturePrecheck: Boolean
        ): Result<InstallCommitOutcome> = onCommit(appId, apkFile, expectedPackageId, isBackground)
    }
}
