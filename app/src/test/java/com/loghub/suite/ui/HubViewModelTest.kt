package com.loghub.suite.ui

import android.app.Application
import android.content.Intent
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import com.loghub.suite.data.catalog.SuiteCatalog
import com.loghub.suite.data.model.ActivityLogEntry
import com.loghub.suite.data.model.AppThemeMode
import com.loghub.suite.data.model.BuildChannelPreference
import com.loghub.suite.data.model.CheckIntervalHours
import com.loghub.suite.data.model.HubSettings
import com.loghub.suite.data.model.InstallProgressState
import com.loghub.suite.data.model.InstalledPackageState
import com.loghub.suite.data.model.RemoteReleaseInfo
import com.loghub.suite.data.model.SuiteAppId
import com.loghub.suite.data.model.SuiteAppSpec
import com.loghub.suite.data.model.TrackedInstallRecord
import com.loghub.suite.data.model.UpdateStatus
import com.loghub.suite.data.prefs.HubPreferencesStore
import com.loghub.suite.data.remote.DownloadedApkResult
import com.loghub.suite.data.remote.GitHubReleaseClient
import com.loghub.suite.data.remote.HttpStatusException
import com.loghub.suite.installer.ApkInstaller
import com.loghub.suite.installer.AppPackageInspector
import com.loghub.suite.installer.InstallCommitOutcome
import com.loghub.suite.installer.InstallEventBus
import com.loghub.suite.installer.InstallSessionEvent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
class HubViewModelTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val mainExecutor = Executors.newSingleThreadExecutor()
    private val mainDispatcher = mainExecutor.asCoroutineDispatcher()
    private val viewModelStores = mutableListOf<ViewModelStore>()

    @Before
    fun setUp() {
        Dispatchers.setMain(mainDispatcher)
    }

    @After
    fun tearDown() {
        viewModelStores.forEach { it.clear() }
        viewModelStores.clear()
        Dispatchers.resetMain()
        mainDispatcher.close()
        mainExecutor.shutdownNow()
    }

    @Test
    fun checkAllUpdatesBoundsConcurrencyTo4PersistsSingleBatchAndHandlesWave2_404s() = runBlocking {
        val wave2Ids = setOf(
            SuiteAppId.MACROLOG,
            SuiteAppId.LEDGERLOG,
            SuiteAppId.SONICLOG,
            SuiteAppId.ORBITLOG,
            SuiteAppId.GRIDLOG,
            SuiteAppId.LATVIALOG
        )
        val prefs = FakePreferencesStore(
            initialCachedReleases = mapOf(
                // Pre-populate a stale cached release for MacroLog to verify 404 evicts it from DataStore
                SuiteAppId.MACROLOG to sampleRemote(SuiteCatalog.macroLog, versionCode = 1L)
            )
        )
        val inspector = FakeInspector(installedApps = emptyMap(), canInstall = true)

        val inFlight = AtomicInteger(0)
        val maxInFlight = AtomicInteger(0)
        var failAllWithNetworkError = false

        val releaseClient = GitHubReleaseClient(
            customTextFetcher = { url, _, _ ->
                val cur = inFlight.incrementAndGet()
                maxInFlight.accumulateAndGet(cur, Math::max)
                try {
                    Thread.sleep(35L)
                    if (failAllWithNetworkError) {
                        throw IOException("Device offline")
                    }
                    val spec = SuiteCatalog.allApps.firstOrNull {
                        url == it.updateJsonUrl || url == it.latestReleaseApiUrl
                    } ?: throw HttpStatusException(404, url)
                    if (spec.id in wave2Ids) {
                        throw HttpStatusException(404, url)
                    }
                    updateJsonFor(spec, versionCode = 2L, versionName = "2.0.0")
                } finally {
                    inFlight.decrementAndGet()
                }
            }
        )

        val vm = createViewModel(
            prefs = prefs,
            inspector = inspector,
            releaseClient = releaseClient,
            installManager = FakeApkInstaller()
        )
        vm.loadInitialStateForTest()
        vm.checkAllUpdates()
        awaitCondition { !vm.uiState.value.isCheckingAll && prefs.lastCheckMs > 0L }

        // Bounded concurrency <= 4 (and > 1 confirming actual parallel work across 11 apps)
        assertTrue("Expected maxInFlight <= 4, got ${maxInFlight.get()}", maxInFlight.get() in 2..4)
        // Single batched DataStore transaction instead of 11 separate writes
        assertEquals(1, prefs.saveCachedReleasesCalls.get())
        assertEquals(6, prefs.cachedReleases.size)
        // Stale MacroLog cached release was evicted on 404
        assertFalse(prefs.cachedReleases.containsKey(SuiteAppId.MACROLOG))

        // All 5 Wave 2 repos display calm NO_RELEASE_YET with zero red checkError
        wave2Ids.forEach { id ->
            val model = vm.uiState.value.apps.first { it.spec.id == id }
            assertEquals("Expected NO_RELEASE_YET for $id", UpdateStatus.NO_RELEASE_YET, model.evaluation.status)
            assertNull("Expected no checkError for $id", model.checkError)
            assertNull(model.remote)
        }

        // Subsequent offline refresh must NOT wipe out known NO_RELEASE_YET state
        failAllWithNetworkError = true
        val prevLastCheck = prefs.lastCheckMs
        vm.checkAllUpdates()
        awaitCondition { !vm.uiState.value.isCheckingAll && prefs.lastCheckMs > prevLastCheck }

        wave2Ids.forEach { id ->
            val model = vm.uiState.value.apps.first { it.spec.id == id }
            assertEquals("Offline error must preserve NO_RELEASE_YET for $id", UpdateStatus.NO_RELEASE_YET, model.evaluation.status)
        }
    }

    @Test
    fun updateAllPendingSerializesAll11AppsSequentiallyAndDeliversAllConfirmations() = runBlocking {
        val managedSpecs = SuiteCatalog.managedApps
        assertEquals(11, managedSpecs.size)

        val installedMap = managedSpecs.associate { spec ->
            spec.id to sampleInstalled(spec, versionCode = 1L, versionName = "1.0.0")
        }
        val cachedMap = managedSpecs.associate { spec ->
            spec.id to sampleRemote(spec, versionCode = 2L, versionName = "2.0.0")
        }

        val prefs = FakePreferencesStore(initialCachedReleases = cachedMap)
        val inspector = FakeInspector(installedApps = installedMap, canInstall = true)
        val commitOrder = CopyOnWriteArrayList<SuiteAppId>()
        val activeCommits = AtomicInteger(0)
        val maxConcurrentCommits = AtomicInteger(0)
        val commitEntered = ConcurrentHashMap<SuiteAppId, CompletableDeferred<Unit>>()
        managedSpecs.forEach { commitEntered[it.id] = CompletableDeferred() }

        val releaseClient = GitHubReleaseClient(
            customApkDownloader = { _, targetFile, _, _, onProgress ->
                targetFile.parentFile?.mkdirs()
                targetFile.writeText("fake-apk")
                onProgress(1f, 8L, 8L)
                DownloadedApkResult(targetFile, "a".repeat(64), 8L)
            }
        )
        val installer = FakeApkInstaller { appId, _, _, _, _, _, _ ->
            val concurrent = activeCommits.incrementAndGet()
            maxConcurrentCommits.accumulateAndGet(concurrent, Math::max)
            commitOrder.add(appId)
            commitEntered[appId]?.complete(Unit)
            Result.success(InstallCommitOutcome.Committed)
        }

        val vm = createViewModel(
            prefs = prefs,
            inspector = inspector,
            releaseClient = releaseClient,
            installManager = installer
        )
        vm.loadInitialStateForTest()
        assertEquals(11, vm.uiState.value.pendingUpdateCount)

        val receivedConfirmations = CopyOnWriteArrayList<SuiteAppId>()
        val effectCollector = launch(Dispatchers.Default) {
            vm.effects.collect { effect ->
                if (effect is HubUiEffect.LaunchInstallConfirmation) {
                    receivedConfirmations.add(effect.appId)
                }
            }
        }

        vm.updateAllPending()
        awaitCondition { vm.uiState.value.isBatchUpdating }

        for ((index, spec) in managedSpecs.withIndex()) {
            withTimeout(5_000L) { commitEntered.getValue(spec.id).await() }
            // Verify strictly sequential: only apps 0..index have committed so far
            assertEquals(index + 1, commitOrder.size)
            assertEquals(spec.id, commitOrder[index])

            // Emit foreground PendingUserConfirmation -> batch MUST keep waiting for terminal event
            InstallEventBus.emit(
                InstallSessionEvent.PendingUserConfirmation(
                    appId = spec.id,
                    confirmIntent = Intent(),
                    isBackground = false
                )
            )
            awaitCondition { spec.id in receivedConfirmations }
            delay(25L)
            assertEquals("Next app must not start before confirmation finishes", index + 1, commitOrder.size)
            assertTrue("isBatchUpdating must stay true mid-batch", vm.uiState.value.isBatchUpdating)

            // Finish this app's install -> batch advances to next app
            activeCommits.decrementAndGet()
            InstallEventBus.emit(
                InstallSessionEvent.Succeeded(
                    appId = spec.id,
                    targetPackageId = spec.releasePackageId,
                    versionCode = 2L,
                    isBackground = false
                )
            )
        }

        awaitCondition { !vm.uiState.value.isBatchUpdating }
        effectCollector.cancel()

        assertEquals(managedSpecs.map { it.id }, commitOrder.toList())
        assertEquals(managedSpecs.map { it.id }, receivedConfirmations.toList())
        assertEquals(1, maxConcurrentCommits.get())
    }

    @Test
    fun updateAllPendingUnblocksOnBackgroundConfirmationAndOnLaunchFailure() = runBlocking {
        val targets = listOf(SuiteCatalog.voltLog, SuiteCatalog.wiCellLog, SuiteCatalog.vektorLog)
        val prefs = FakePreferencesStore(
            initialCachedReleases = targets.associate { it.id to sampleRemote(it, 2L, "2.0.0") }
        )
        val inspector = FakeInspector(
            installedApps = targets.associate { it.id to sampleInstalled(it, 1L, "1.0.0") },
            canInstall = true
        )
        val commitSignals = targets.associate { it.id to CompletableDeferred<Unit>() }
        val releaseClient = GitHubReleaseClient(
            customApkDownloader = { _, targetFile, _, _, _ ->
                targetFile.parentFile?.mkdirs()
                targetFile.writeText("apk")
                DownloadedApkResult(targetFile, "b".repeat(64), 3L)
            }
        )
        val installer = FakeApkInstaller { appId, _, _, _, _, _, _ ->
            commitSignals[appId]?.complete(Unit)
            Result.success(InstallCommitOutcome.Committed)
        }

        val vm = createViewModel(
            prefs = prefs,
            inspector = inspector,
            releaseClient = releaseClient,
            installManager = installer,
            batchTimeoutMs = 15_000L
        )
        vm.loadInitialStateForTest()
        vm.updateAllPending()

        // App 1: background confirmation -> must unblock immediately without waiting for Succeeded
        withTimeout(3_000L) { commitSignals.getValue(SuiteAppId.VOLTLOG).await() }
        InstallEventBus.emit(
            InstallSessionEvent.PendingUserConfirmation(
                appId = SuiteAppId.VOLTLOG,
                confirmIntent = Intent(),
                isBackground = true
            )
        )

        // App 2: foreground confirmation launch fails -> onConfirmationLaunchFailed unblocks immediately
        withTimeout(3_000L) { commitSignals.getValue(SuiteAppId.WICELLLOG).await() }
        InstallEventBus.emit(
            InstallSessionEvent.PendingUserConfirmation(
                appId = SuiteAppId.WICELLLOG,
                confirmIntent = Intent(),
                isBackground = false
            )
        )
        awaitCondition {
            vm.uiState.value.apps.first { it.spec.id == SuiteAppId.WICELLLOG }.installState is
                InstallProgressState.PendingConfirmation
        }
        vm.onConfirmationLaunchFailed(SuiteAppId.WICELLLOG, "Activity launch blocked")

        // App 3: starts immediately and succeeds
        withTimeout(3_000L) { commitSignals.getValue(SuiteAppId.VEKTORLOG).await() }
        InstallEventBus.emit(
            InstallSessionEvent.Succeeded(
                appId = SuiteAppId.VEKTORLOG,
                targetPackageId = SuiteCatalog.vektorLog.releasePackageId,
                versionCode = 2L,
                isBackground = false
            )
        )

        awaitCondition { !vm.uiState.value.isBatchUpdating }
        val app2State = vm.uiState.value.apps.first { it.spec.id == SuiteAppId.WICELLLOG }.installState
        assertTrue(app2State is InstallProgressState.Failed)
        assertEquals("Activity launch blocked", (app2State as InstallProgressState.Failed).message)
    }

    @Test
    fun updateAllPendingTimeoutMarksStuckInstallingAsFailedAndPreservesPendingConfirmation() = runBlocking {
        val targets = listOf(SuiteCatalog.voltLog, SuiteCatalog.wiCellLog)
        val prefs = FakePreferencesStore(
            initialCachedReleases = targets.associate { it.id to sampleRemote(it, 2L, "2.0.0") }
        )
        val inspector = FakeInspector(
            installedApps = targets.associate { it.id to sampleInstalled(it, 1L, "1.0.0") },
            canInstall = true
        )
        val commitSignals = targets.associate { it.id to CompletableDeferred<Unit>() }
        val releaseClient = GitHubReleaseClient(
            customApkDownloader = { _, targetFile, _, _, _ ->
                targetFile.parentFile?.mkdirs()
                targetFile.writeText("apk")
                DownloadedApkResult(targetFile, "c".repeat(64), 3L)
            }
        )
        val installer = FakeApkInstaller { appId, _, _, _, _, _, _ ->
            commitSignals[appId]?.complete(Unit)
            Result.success(InstallCommitOutcome.Committed)
        }

        val vm = createViewModel(
            prefs = prefs,
            inspector = inspector,
            releaseClient = releaseClient,
            installManager = installer,
            batchTimeoutMs = 150L
        )
        vm.loadInitialStateForTest()
        vm.updateAllPending()

        // App 1 receives NO event -> stuck in Installing -> times out -> becomes Failed
        withTimeout(3_000L) { commitSignals.getValue(SuiteAppId.VOLTLOG).await() }
        // App 2 starts after App 1 times out, receives PendingConfirmation, then times out
        withTimeout(3_000L) { commitSignals.getValue(SuiteAppId.WICELLLOG).await() }
        InstallEventBus.emit(
            InstallSessionEvent.PendingUserConfirmation(
                appId = SuiteAppId.WICELLLOG,
                confirmIntent = Intent(),
                isBackground = false
            )
        )

        awaitCondition { !vm.uiState.value.isBatchUpdating }
        val app1State = vm.uiState.value.apps.first { it.spec.id == SuiteAppId.VOLTLOG }.installState
        val app2State = vm.uiState.value.apps.first { it.spec.id == SuiteAppId.WICELLLOG }.installState
        assertTrue("Stuck Installing app should become Failed on timeout, got $app1State", app1State is InstallProgressState.Failed)
        assertTrue("PendingConfirmation should stay actionable on timeout, got $app2State", app2State is InstallProgressState.PendingConfirmation)
    }

    @Test
    fun retryDownloadedApkAfterUninstallGuardsAgainstDoubleTap() = runBlocking {
        val apkFile = File(tempFolder.root, "cached.apk").apply { writeText("apk-bytes") }
        val prefs = FakePreferencesStore(
            initialCachedReleases = mapOf(SuiteAppId.VOLTLOG to sampleRemote(SuiteCatalog.voltLog, 2L, "2.0.0"))
        )
        val inspector = FakeInspector(installedApps = emptyMap(), canInstall = true)
        val commitCount = AtomicInteger(0)
        val gate = CompletableDeferred<Unit>()
        val entered = CompletableDeferred<Unit>()

        val installer = FakeApkInstaller { _, _, _, _, _, _, _ ->
            commitCount.incrementAndGet()
            entered.complete(Unit)
            gate.await()
            Result.success(InstallCommitOutcome.Committed)
        }

        val vm = createViewModel(
            prefs = prefs,
            inspector = inspector,
            releaseClient = GitHubReleaseClient(),
            installManager = installer
        )
        vm.loadInitialStateForTest()

        vm.retryDownloadedApkAfterUninstall(SuiteAppId.VOLTLOG, apkFile.absolutePath)
        withTimeout(3_000L) { entered.await() }
        // Second rapid tap while first commit is in flight must be ignored
        vm.retryDownloadedApkAfterUninstall(SuiteAppId.VOLTLOG, apkFile.absolutePath)
        gate.complete(Unit)
        delay(50L)

        assertEquals(1, commitCount.get())
    }

    @Test
    fun concurrentRebuildAppListPreservesActiveDownloadingState(): Unit = runBlocking {
        val prefs = FakePreferencesStore(
            initialCachedReleases = mapOf(SuiteAppId.VOLTLOG to sampleRemote(SuiteCatalog.voltLog, 2L, "2.0.0"))
        )
        val inspectEntered = CompletableDeferred<Unit>()
        val inspectRelease = CompletableDeferred<Unit>()
        val downloadGate = CompletableDeferred<Unit>()
        var blockNextInspect = false

        val inspector = object : AppPackageInspector {
            override fun canRequestPackageInstalls(): Boolean = true
            override fun inspect(spec: SuiteAppSpec, channelPreference: BuildChannelPreference): InstalledPackageState? {
                if (blockNextInspect && spec.id == SuiteAppId.VOLTLOG) {
                    inspectEntered.complete(Unit)
                    runBlocking { inspectRelease.await() }
                }
                return if (spec.id == SuiteAppId.VOLTLOG) sampleInstalled(spec, 1L, "1.0.0") else null
            }
            override fun launchApp(packageId: String): Boolean = true
        }

        val releaseClient = GitHubReleaseClient(
            customApkDownloader = { _, targetFile, _, _, onProgress ->
                onProgress(0.5f, 500L, 1000L)
                downloadGate.await()
                targetFile.parentFile?.mkdirs()
                targetFile.writeText("apk")
                DownloadedApkResult(targetFile, "d".repeat(64), 1000L)
            }
        )

        val vm = createViewModel(
            prefs = prefs,
            inspector = inspector,
            releaseClient = releaseClient,
            installManager = FakeApkInstaller()
        )
        vm.loadInitialStateForTest()

        // Start rebuildAppList (onForegroundResumed) while VoltLog is still Idle
        blockNextInspect = true
        vm.onForegroundResumed()
        withTimeout(3_000L) { inspectEntered.await() }

        // While rebuildAppList is suspended inspecting packages, VoltLog enters Downloading(0.5f)
        vm.installOrUpdateApp(SuiteAppId.VOLTLOG)
        awaitCondition {
            val s = vm.uiState.value.apps.first { it.spec.id == SuiteAppId.VOLTLOG }.installState
            s is InstallProgressState.Downloading && s.progress == 0.5f
        }

        // Now let rebuildAppList finish; it MUST NOT clobber Downloading(0.5f) back to Idle!
        blockNextInspect = false
        inspectRelease.complete(Unit)
        delay(80L)

        val afterRebuild = vm.uiState.value.apps.first { it.spec.id == SuiteAppId.VOLTLOG }.installState
        assertTrue("Expected Downloading to be preserved, got $afterRebuild", afterRebuild is InstallProgressState.Downloading)
        assertEquals(0.5f, (afterRebuild as InstallProgressState.Downloading).progress, 0.001f)
        downloadGate.complete(Unit)
    }

    @Test
    fun setChannelPreferenceRestartsInFlightCheckAllUpdates() = runBlocking {
        val prefs = FakePreferencesStore()
        val inspector = FakeInspector(installedApps = emptyMap(), canInstall = true)
        val firstCheckStarted = CompletableDeferred<Unit>()
        val firstCheckGate = CompletableDeferred<Unit>()
        val observedChannels = CopyOnWriteArrayList<BuildChannelPreference>()

        val releaseClient = GitHubReleaseClient(
            customTextFetcher = { url, _, _ ->
                val spec = SuiteCatalog.allApps.first { url == it.updateJsonUrl || url == it.latestReleaseApiUrl }
                val ch = prefs.settingsState.value.channelPreference
                observedChannels.add(ch)
                if (ch == BuildChannelPreference.AUTO) {
                    firstCheckStarted.complete(Unit)
                    runBlocking {
                        try {
                            firstCheckGate.await()
                        } catch (_: Throwable) {
                            // cancelled when channel changes
                        }
                    }
                }
                updateJsonFor(spec, versionCode = 3L, versionName = "3.0.0", buildType = "debug")
            }
        )

        val vm = createViewModel(
            prefs = prefs,
            inspector = inspector,
            releaseClient = releaseClient,
            installManager = FakeApkInstaller()
        )
        vm.loadInitialStateForTest()
        vm.checkAllUpdates()
        withTimeout(3_000L) { firstCheckStarted.await() }

        // Change channel while initial AUTO check is still in flight
        vm.setChannelPreference(BuildChannelPreference.DEBUG)
        firstCheckGate.complete(Unit)

        awaitCondition {
            !vm.uiState.value.isCheckingAll &&
                observedChannels.count { it == BuildChannelPreference.DEBUG } >= SuiteCatalog.allApps.size
        }
        assertTrue(observedChannels.contains(BuildChannelPreference.DEBUG))
    }

    private fun createViewModel(
        prefs: HubPreferencesStore,
        inspector: AppPackageInspector,
        releaseClient: GitHubReleaseClient,
        installManager: ApkInstaller,
        batchTimeoutMs: Long = HubViewModel.BATCH_INSTALL_TIMEOUT_MS
    ): HubViewModel {
        val store = ViewModelStore()
        viewModelStores.add(store)
        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return HubViewModel(
                    application = Application(),
                    prefs = prefs,
                    inspector = inspector,
                    releaseClient = releaseClient,
                    installManager = installManager,
                    ioDispatcher = Dispatchers.IO,
                    batchInstallTimeoutMs = batchTimeoutMs,
                    cacheDirProvider = { tempFolder.root },
                    stringProvider = { resId, args -> "str_$resId:${args.joinToString(",")}" },
                    scheduleSync = {},
                    autoStart = false
                ) as T
            }
        }
        return ViewModelProvider(store, factory)[HubViewModel::class.java]
    }

    private suspend fun awaitCondition(timeoutMs: Long = 5_000L, predicate: () -> Boolean) {
        withTimeout(timeoutMs) {
            while (!predicate()) {
                delay(15L)
            }
        }
    }

    private fun sampleInstalled(
        spec: SuiteAppSpec,
        versionCode: Long,
        versionName: String
    ) = InstalledPackageState(
        packageId = spec.releasePackageId,
        versionCode = versionCode,
        versionName = versionName,
        lastUpdateTimeMs = 1_700_000_000_000L,
        installerPackageName = "com.loghub.suite",
        isDebugVariant = false,
        signingCertSha256 = "deadbeef",
        canSilentUpdate = true
    )

    private fun sampleRemote(
        spec: SuiteAppSpec,
        versionCode: Long,
        versionName: String = "2.0.0"
    ) = RemoteReleaseInfo(
        appId = spec.id,
        tag = "v$versionName",
        versionName = versionName,
        versionCode = versionCode,
        buildType = "release",
        applicationId = spec.releasePackageId,
        apkName = "${spec.displayName}-v$versionName-release.apk",
        apkUrl = "https://github.com/viktors1982/${spec.githubRepo}/releases/download/v$versionName/${spec.displayName}-v$versionName-release.apk",
        apkSizeBytes = 5_000_000L,
        sha256 = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
        commitSha = "abc1234",
        publishedAtIso = "2026-12-18T20:00:00Z",
        publishedAtEpochMs = 1_797_624_000_000L,
        releaseNotes = "Notes",
        source = com.loghub.suite.data.model.ReleaseMetadataSource.UPDATE_JSON
    )

    private fun updateJsonFor(
        spec: SuiteAppSpec,
        versionCode: Long,
        versionName: String,
        buildType: String = "release"
    ): String {
        val pkg = if (buildType == "debug") spec.debugPackageId else spec.releasePackageId
        return """
            {
              "appId": "${spec.id.key}",
              "applicationId": "$pkg",
              "tag": "v$versionName",
              "versionName": "$versionName",
              "versionCode": $versionCode,
              "buildType": "$buildType",
              "apkName": "${spec.displayName}-v$versionName-$buildType.apk",
              "apkUrl": "https://github.com/viktors1982/${spec.githubRepo}/releases/download/v$versionName/${spec.displayName}-v$versionName-$buildType.apk",
              "apkSizeBytes": 4200000,
              "sha256": "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
              "commit": "abc1234",
              "publishedAt": "2026-12-18T20:00:00Z",
              "releaseNotes": "Release"
            }
        """.trimIndent()
    }

    private class FakePreferencesStore(
        initialSettings: HubSettings = HubSettings(),
        initialCachedReleases: Map<SuiteAppId, RemoteReleaseInfo> = emptyMap(),
        initialTracked: Map<SuiteAppId, TrackedInstallRecord> = emptyMap()
    ) : HubPreferencesStore {
        val settingsState = MutableStateFlow(initialSettings)
        val activityState = MutableStateFlow<List<ActivityLogEntry>>(emptyList())
        val cachedReleases = ConcurrentHashMap<SuiteAppId, RemoteReleaseInfo>().apply {
            putAll(initialCachedReleases)
        }
        val trackedInstalls = ConcurrentHashMap<SuiteAppId, TrackedInstallRecord>().apply {
            putAll(initialTracked)
        }
        val saveCachedReleasesCalls = AtomicInteger(0)
        @Volatile
        var lastCheckMs: Long = initialSettings.lastCheckEpochMs

        override val settingsFlow: Flow<HubSettings> = settingsState
        override val activityLogFlow: Flow<List<ActivityLogEntry>> = activityState
        override fun getCachedThemeMode(): AppThemeMode = settingsState.value.themeMode
        override suspend fun getCurrentSettings(): HubSettings = settingsState.value
        override suspend fun setThemeMode(mode: AppThemeMode) { settingsState.value = settingsState.value.copy(themeMode = mode) }
        override suspend fun setCheckInterval(interval: CheckIntervalHours) { settingsState.value = settingsState.value.copy(checkInterval = interval) }
        override suspend fun setSilentAutoUpdateEnabled(enabled: Boolean) { settingsState.value = settingsState.value.copy(silentAutoUpdateEnabled = enabled) }
        override suspend fun setWifiOnly(enabled: Boolean) { settingsState.value = settingsState.value.copy(wifiOnly = enabled) }
        override suspend fun setDetectSameVersionRebuilds(enabled: Boolean) { settingsState.value = settingsState.value.copy(detectSameVersionRebuilds = enabled) }
        override suspend fun setChannelPreference(pref: BuildChannelPreference) { settingsState.value = settingsState.value.copy(channelPreference = pref) }
        override suspend fun setGithubToken(token: String) { settingsState.value = settingsState.value.copy(githubToken = token.trim()) }
        override suspend fun recordLastCheck(epochMs: Long) {
            lastCheckMs = epochMs
            settingsState.value = settingsState.value.copy(lastCheckEpochMs = epochMs)
        }
        override suspend fun getTrackedInstalls(): Map<SuiteAppId, TrackedInstallRecord> = trackedInstalls.toMap()
        override suspend fun saveTrackedInstall(appId: SuiteAppId, record: TrackedInstallRecord) { trackedInstalls[appId] = record }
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
        }
        override suspend fun appendActivity(appId: SuiteAppId, summary: String, isError: Boolean) {
            val updated = listOf(ActivityLogEntry(System.currentTimeMillis(), appId, summary, isError)) + activityState.value
            activityState.value = updated.take(150)
        }
        override suspend fun clearActivityLog() { activityState.value = emptyList() }
    }

    private class FakeInspector(
        private val installedApps: Map<SuiteAppId, InstalledPackageState>,
        private val canInstall: Boolean
    ) : AppPackageInspector {
        override fun canRequestPackageInstalls(): Boolean = canInstall
        override fun inspect(spec: SuiteAppSpec, channelPreference: BuildChannelPreference): InstalledPackageState? =
            installedApps[spec.id]
        override fun launchApp(packageId: String): Boolean = true
    }

    private class FakeApkInstaller(
        private val onCommit: suspend (
            appId: SuiteAppId,
            apkFile: File,
            expectedPackageId: String,
            apkSha256: String,
            commitSha: String?,
            fallbackVersionCode: Long,
            isBackground: Boolean
        ) -> Result<InstallCommitOutcome> = { _, _, _, _, _, _, _ -> Result.success(InstallCommitOutcome.Committed) }
    ) : ApkInstaller {
        val prunedCount = AtomicInteger(0)
        override fun pruneStaleCachedApks(maxAgeMs: Long, excludeFile: File?): Int {
            prunedCount.incrementAndGet()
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
        ): Result<InstallCommitOutcome> = onCommit(
            appId,
            apkFile,
            expectedPackageId,
            apkSha256,
            commitSha,
            fallbackVersionCode,
            isBackground
        )
    }
}
