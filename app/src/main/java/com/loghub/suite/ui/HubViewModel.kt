package com.loghub.suite.ui

import android.app.Application
import android.content.Intent
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.loghub.suite.AppContainer
import com.loghub.suite.R
import com.loghub.suite.data.catalog.SuiteCatalog
import com.loghub.suite.data.model.ActivityLogEntry
import com.loghub.suite.data.model.AppThemeMode
import com.loghub.suite.data.model.BuildChannelPreference
import com.loghub.suite.data.model.CheckIntervalHours
import com.loghub.suite.data.model.HubSettings
import com.loghub.suite.data.model.InstallProgressState
import com.loghub.suite.data.model.RemoteReleaseInfo
import com.loghub.suite.data.model.SuiteAppId
import com.loghub.suite.data.model.SuiteAppUiModel
import com.loghub.suite.data.model.TrackedInstallRecord
import com.loghub.suite.data.model.UpdateStatus
import com.loghub.suite.data.prefs.HubPreferencesStore
import com.loghub.suite.data.remote.GitHubReleaseClient
import com.loghub.suite.data.remote.NoReleasePublishedException
import com.loghub.suite.domain.UpdateEvaluator
import com.loghub.suite.installer.ApkInstaller
import com.loghub.suite.installer.AppPackageInspector
import com.loghub.suite.installer.InstallCommitOutcome
import com.loghub.suite.installer.InstallEventBus
import com.loghub.suite.installer.InstallSessionEvent
import com.loghub.suite.work.UpdateScheduler
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.coroutineContext

data class HubUiState(
    val apps: List<SuiteAppUiModel> = emptyList(),
    val canInstallPackages: Boolean = false,
    val isCheckingAll: Boolean = false,
    val isBatchUpdating: Boolean = false,
    val highlightedAppId: SuiteAppId? = null
) {
    val managedApps: List<SuiteAppUiModel>
        get() = apps.filter { !it.spec.isSelf }

    val selfApp: SuiteAppUiModel?
        get() = apps.firstOrNull { it.spec.isSelf }

    val pendingUpdateCount: Int
        get() = managedApps.count {
            it.evaluation.status == UpdateStatus.UPDATE_AVAILABLE ||
                it.evaluation.status == UpdateStatus.REBUILD_AVAILABLE
        }
}

sealed interface HubUiEffect {
    data class LaunchInstallConfirmation(
        val appId: SuiteAppId,
        val intent: Intent
    ) : HubUiEffect
    data class ShowMessage(val message: String) : HubUiEffect
}

class HubViewModel internal constructor(
    application: Application,
    private val prefs: HubPreferencesStore,
    private val inspector: AppPackageInspector,
    private val releaseClient: GitHubReleaseClient,
    private val installManager: ApkInstaller,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val batchInstallTimeoutMs: Long = BATCH_INSTALL_TIMEOUT_MS,
    private val cacheDirProvider: () -> File = { application.cacheDir },
    private val stringProvider: (resId: Int, formatArgs: Array<out Any>) -> String = { resId, args ->
        if (args.isEmpty()) application.getString(resId) else application.getString(resId, *args)
    },
    private val scheduleSync: (HubSettings) -> Unit = { UpdateScheduler.syncSchedule(application, it) },
    autoStart: Boolean = true
) : AndroidViewModel(application) {

    constructor(
        application: Application,
        container: AppContainer
    ) : this(
        application = application,
        prefs = container.preferencesRepository,
        inspector = container.inspector,
        releaseClient = container.releaseClient,
        installManager = container.installManager
    )

    internal companion object {
        const val MAX_CONCURRENT_CHECKS = 4
        const val BATCH_INSTALL_TIMEOUT_MS = 120_000L
    }

    val settings: StateFlow<HubSettings> = prefs.settingsFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = HubSettings(themeMode = prefs.getCachedThemeMode())
    )

    val activityLog: StateFlow<List<ActivityLogEntry>> = prefs.activityLogFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = emptyList()
    )

    private val _uiState = MutableStateFlow(HubUiState())
    val uiState: StateFlow<HubUiState> = _uiState.asStateFlow()

    private val _effects = Channel<HubUiEffect>(Channel.UNLIMITED)
    val effects: Flow<HubUiEffect> = _effects.receiveAsFlow()

    private val remoteCache = ConcurrentHashMap<SuiteAppId, RemoteReleaseInfo>()
    private val noReleaseApps: MutableSet<SuiteAppId> = ConcurrentHashMap.newKeySet()
    @Volatile
    private var trackedCache: Map<SuiteAppId, TrackedInstallRecord> = emptyMap()
    private val activeJobs = ConcurrentHashMap<SuiteAppId, Job>()
    private val inProgressApps: MutableSet<SuiteAppId> = ConcurrentHashMap.newKeySet()
    private val pendingInstallCompletions = ConcurrentHashMap<SuiteAppId, CompletableDeferred<InstallSessionEvent>>()
    private var checkAllJob: Job? = null
    private var batchJob: Job? = null

    init {
        observeInstallEvents()
        if (autoStart) {
            viewModelScope.launch {
                remoteCache.putAll(prefs.getCachedReleases())
                trackedCache = prefs.getTrackedInstalls()
                rebuildAppList()
                checkAllUpdates()
            }
        }
    }

    internal suspend fun loadInitialStateForTest() {
        remoteCache.putAll(prefs.getCachedReleases())
        trackedCache = prefs.getTrackedInstalls()
        rebuildAppList()
    }

    private fun getStr(resId: Int, vararg formatArgs: Any): String =
        stringProvider(resId, formatArgs)

    private fun observeInstallEvents() {
        viewModelScope.launch {
            InstallEventBus.events.collect { event ->
                when (event) {
                    is InstallSessionEvent.PendingUserConfirmation -> {
                        updateAppInstallState(
                            event.appId,
                            InstallProgressState.PendingConfirmation(event.confirmIntent)
                        )
                        if (!event.isBackground) {
                            _effects.trySend(
                                HubUiEffect.LaunchInstallConfirmation(event.appId, event.confirmIntent)
                            )
                        } else {
                            // Confirmation handed off to background notification; unblock sequential batch
                            pendingInstallCompletions.remove(event.appId)?.complete(event)
                        }
                    }

                    is InstallSessionEvent.Succeeded -> {
                        trackedCache = prefs.getTrackedInstalls()
                        val appName = SuiteCatalog.findById(event.appId).displayName
                        val msg = getStr(R.string.status_install_success, appName)
                        updateAppInstallState(event.appId, InstallProgressState.Succeeded(msg))
                        rebuildAppList(preserveInstallState = true)
                        pendingInstallCompletions.remove(event.appId)?.complete(event)
                    }

                    is InstallSessionEvent.Failed -> {
                        updateAppInstallState(event.appId, InstallProgressState.Failed(event.message))
                        rebuildAppList(preserveInstallState = true)
                        pendingInstallCompletions.remove(event.appId)?.complete(event)
                    }
                }
            }
        }
    }

    fun onConfirmationLaunchFailed(appId: SuiteAppId, message: String) {
        val spec = SuiteCatalog.findById(appId)
        updateAppInstallState(appId, InstallProgressState.Failed(message))
        pendingInstallCompletions.remove(appId)?.complete(
            InstallSessionEvent.Failed(
                appId = appId,
                statusCode = -1,
                message = message,
                isBackground = false
            )
        )
        viewModelScope.launch {
            prefs.appendActivity(appId, "${spec.displayName}: $message", isError = true)
        }
    }

    fun onForegroundResumed() {
        viewModelScope.launch {
            trackedCache = prefs.getTrackedInstalls()
            rebuildAppList(preserveInstallState = true)
        }
    }

    fun handleExternalCheckRequest(packageId: String?, autoCheck: Boolean) {
        val matched = SuiteCatalog.findByPackageId(packageId)
        _uiState.update { it.copy(highlightedAppId = matched?.id) }
        if (autoCheck) {
            checkAllUpdates()
        }
    }

    fun clearHighlight() {
        _uiState.update { it.copy(highlightedAppId = null) }
    }

    fun checkAllUpdates(forceRestart: Boolean = false) {
        if (forceRestart) {
            checkAllJob?.cancel()
        } else if (checkAllJob?.isActive == true) {
            return
        }
        val launched = viewModelScope.launch(start = CoroutineStart.LAZY) {
            val myJob = coroutineContext[Job]
            try {
                val currentSettings = prefs.getCurrentSettings()
                trackedCache = prefs.getTrackedInstalls()
                _uiState.update { state ->
                    state.copy(
                        isCheckingAll = true,
                        apps = state.apps.map { it.copy(isChecking = true, checkError = null) }
                    )
                }

                val errors = ConcurrentHashMap<SuiteAppId, String>()
                val fetchedReleases = ConcurrentHashMap<SuiteAppId, RemoteReleaseInfo>()
                val removedNoReleaseIds = ConcurrentHashMap.newKeySet<SuiteAppId>()
                val networkSemaphore = Semaphore(permits = MAX_CONCURRENT_CHECKS)

                coroutineScope {
                    SuiteCatalog.allApps.map { spec ->
                        async {
                            networkSemaphore.withPermit {
                                val installed = withContext(ioDispatcher) {
                                    inspector.inspect(spec, currentSettings.channelPreference)
                                }
                                val res = releaseClient.fetchLatestRelease(
                                    appSpec = spec,
                                    channelPreference = currentSettings.channelPreference,
                                    installedIsDebug = installed?.isDebugVariant,
                                    githubToken = currentSettings.githubToken
                                )
                                res.onSuccess { info ->
                                    remoteCache[spec.id] = info
                                    fetchedReleases[spec.id] = info
                                    noReleaseApps.remove(spec.id)
                                }.onFailure { err ->
                                    if (err is NoReleasePublishedException) {
                                        if (remoteCache.remove(spec.id) != null) {
                                            removedNoReleaseIds.add(spec.id)
                                        }
                                        noReleaseApps.add(spec.id)
                                    } else {
                                        errors[spec.id] = err.message ?: err.javaClass.simpleName
                                    }
                                }
                            }
                        }
                    }.awaitAll()
                }

                if (fetchedReleases.isNotEmpty() || removedNoReleaseIds.isNotEmpty()) {
                    prefs.saveCachedReleases(fetchedReleases.values, removedNoReleaseIds)
                }
                prefs.recordLastCheck(System.currentTimeMillis())

                val finalErrors: Map<SuiteAppId, String?> = SuiteCatalog.allApps.associate { spec ->
                    spec.id to errors[spec.id]
                }
                rebuildAppList(
                    preserveInstallState = true,
                    checkErrors = finalErrors,
                    clearChecking = true
                )
            } finally {
                if (checkAllJob === myJob) {
                    _uiState.update { state ->
                        state.copy(
                            isCheckingAll = false,
                            apps = state.apps.map { it.copy(isChecking = false) }
                        )
                    }
                }
            }
        }
        checkAllJob = launched
        launched.start()
    }

    fun installOrUpdateApp(appId: SuiteAppId) {
        if (activeJobs[appId]?.isActive == true || appId in inProgressApps) return
        val job = viewModelScope.launch {
            try {
                runInstallFlow(appId, awaitCompletion = false)
            } finally {
                activeJobs.remove(appId)
            }
        }
        activeJobs[appId] = job
    }

    fun updateAllPending() {
        if (batchJob?.isActive == true) return
        if (!inspector.canRequestPackageInstalls()) {
            _effects.trySend(
                HubUiEffect.ShowMessage(getStr(R.string.msg_enable_unknown_sources_first))
            )
            return
        }
        val targets = _uiState.value.managedApps
            .filter {
                it.evaluation.status == UpdateStatus.UPDATE_AVAILABLE ||
                    it.evaluation.status == UpdateStatus.REBUILD_AVAILABLE
            }
            .map { it.spec.id }

        if (targets.isEmpty()) return

        batchJob = viewModelScope.launch {
            _uiState.update { it.copy(isBatchUpdating = true) }
            try {
                for (id in targets) {
                    if (activeJobs[id]?.isActive == true || id in inProgressApps) continue
                    runInstallFlow(id, awaitCompletion = true)
                }
            } finally {
                _uiState.update { it.copy(isBatchUpdating = false) }
            }
        }
    }

    fun retryDownloadedApkAfterUninstall(appId: SuiteAppId, apkPath: String) {
        val file = File(apkPath)
        if (!file.exists()) {
            installOrUpdateApp(appId)
            return
        }
        if (!inProgressApps.add(appId)) return
        viewModelScope.launch {
            try {
                val model = _uiState.value.apps.firstOrNull { it.spec.id == appId } ?: return@launch
                val remote = model.remote ?: return@launch
                updateAppInstallState(appId, InstallProgressState.Installing)
                val commit = installManager.commitApkInstall(
                    appId = appId,
                    apkFile = file,
                    expectedPackageId = remote.applicationId,
                    apkSha256 = remote.sha256.orEmpty(),
                    commitSha = remote.commitSha,
                    fallbackVersionCode = remote.versionCode ?: 0L,
                    isBackground = false
                )
                handleCommitResult(appId, commit)
            } finally {
                inProgressApps.remove(appId)
            }
        }
    }

    fun openApp(appId: SuiteAppId) {
        val model = _uiState.value.apps.firstOrNull { it.spec.id == appId } ?: return
        val pkg = model.installed?.packageId ?: return
        if (!inspector.launchApp(pkg)) {
            _effects.trySend(
                HubUiEffect.ShowMessage(getStr(R.string.err_cannot_open_app, model.spec.displayName))
            )
        }
    }

    fun dismissInstallBanner(appId: SuiteAppId) {
        updateAppInstallState(appId, InstallProgressState.Idle)
    }

    fun setThemeMode(mode: AppThemeMode) {
        viewModelScope.launch { prefs.setThemeMode(mode) }
    }

    fun setCheckInterval(interval: CheckIntervalHours) {
        viewModelScope.launch {
            prefs.setCheckInterval(interval)
            scheduleSync(prefs.getCurrentSettings())
        }
    }

    fun setSilentAutoUpdateEnabled(enabled: Boolean) {
        viewModelScope.launch { prefs.setSilentAutoUpdateEnabled(enabled) }
    }

    fun setWifiOnly(enabled: Boolean) {
        viewModelScope.launch {
            prefs.setWifiOnly(enabled)
            scheduleSync(prefs.getCurrentSettings())
        }
    }

    fun setDetectSameVersionRebuilds(enabled: Boolean) {
        viewModelScope.launch {
            prefs.setDetectSameVersionRebuilds(enabled)
            rebuildAppList(preserveInstallState = true)
        }
    }

    fun setChannelPreference(pref: BuildChannelPreference) {
        viewModelScope.launch {
            prefs.setChannelPreference(pref)
            rebuildAppList(preserveInstallState = true)
            checkAllUpdates(forceRestart = true)
        }
    }

    fun setGithubToken(token: String) {
        viewModelScope.launch { prefs.setGithubToken(token) }
    }

    fun clearActivityLog() {
        viewModelScope.launch { prefs.clearActivityLog() }
    }

    private suspend fun runInstallFlow(appId: SuiteAppId, awaitCompletion: Boolean) {
        if (!inProgressApps.add(appId)) return
        try {
            if (!inspector.canRequestPackageInstalls()) {
                _effects.trySend(
                    HubUiEffect.ShowMessage(getStr(R.string.msg_enable_unknown_sources_first))
                )
                return
            }

            val currentSettings = prefs.getCurrentSettings()
            val spec = SuiteCatalog.findById(appId)
            var remote = remoteCache[appId]
            if (remote == null) {
                val installed = withContext(ioDispatcher) {
                    inspector.inspect(spec, currentSettings.channelPreference)
                }
                val fetched = releaseClient.fetchLatestRelease(
                    appSpec = spec,
                    channelPreference = currentSettings.channelPreference,
                    installedIsDebug = installed?.isDebugVariant,
                    githubToken = currentSettings.githubToken
                )
                remote = fetched.getOrElse { err ->
                    val msg = if (err is NoReleasePublishedException) {
                        noReleaseApps.add(appId)
                        getStr(R.string.status_no_release_yet)
                    } else {
                        err.message ?: getStr(R.string.err_fetch_failed)
                    }
                    updateAppInstallState(appId, InstallProgressState.Failed(msg))
                    return
                }
                remoteCache[appId] = remote
                noReleaseApps.remove(appId)
                prefs.saveCachedRelease(remote)
            }

            updateAppInstallState(appId, InstallProgressState.Downloading(0f, 0L, remote.apkSizeBytes))
            val safeTag = UpdateEvaluator.sanitizeFileNameSegment(remote.tag)
            val targetFile = File(cacheDirProvider(), "apks/fg-${spec.id.key}-$safeTag.apk")
            val downloadResult = releaseClient.downloadApk(
                urlString = remote.apkUrl,
                targetFile = targetFile,
                expectedSha256 = remote.sha256,
                fallbackTotalBytes = remote.apkSizeBytes
            ) { progress, downloaded, total ->
                updateAppInstallState(
                    appId,
                    InstallProgressState.Downloading(progress, downloaded, total)
                )
            }

            val downloaded = downloadResult.getOrElse { err ->
                val msg = err.message ?: getStr(R.string.err_download_failed)
                prefs.appendActivity(appId, "${spec.displayName}: $msg", isError = true)
                updateAppInstallState(appId, InstallProgressState.Failed(msg))
                return
            }

            updateAppInstallState(appId, InstallProgressState.Verifying)
            updateAppInstallState(appId, InstallProgressState.Installing)

            val completionWaiter = if (awaitCompletion) {
                CompletableDeferred<InstallSessionEvent>().also { deferred ->
                    pendingInstallCompletions.put(appId, deferred)?.cancel()
                }
            } else {
                null
            }

            val commitResult = installManager.commitApkInstall(
                appId = appId,
                apkFile = downloaded.file,
                expectedPackageId = remote.applicationId,
                apkSha256 = downloaded.sha256,
                commitSha = remote.commitSha,
                fallbackVersionCode = remote.versionCode ?: 0L,
                isBackground = false
            )
            handleCommitResult(appId, commitResult)

            if (completionWaiter != null) {
                if (commitResult.getOrNull() is InstallCommitOutcome.Committed) {
                    val terminalEvent = try {
                        withTimeoutOrNull(batchInstallTimeoutMs) {
                            completionWaiter.await()
                        }
                    } finally {
                        pendingInstallCompletions.remove(appId, completionWaiter)
                    }
                    if (terminalEvent == null) {
                        val currentState = _uiState.value.apps
                            .firstOrNull { it.spec.id == appId }
                            ?.installState
                        if (currentState is InstallProgressState.Installing) {
                            val timeoutMsg = getStr(R.string.install_err_timeout)
                            prefs.appendActivity(appId, "${spec.displayName}: $timeoutMsg", isError = true)
                            updateAppInstallState(appId, InstallProgressState.Failed(timeoutMsg))
                        }
                    }
                } else {
                    pendingInstallCompletions.remove(appId, completionWaiter)
                    completionWaiter.cancel()
                }
            }
        } finally {
            inProgressApps.remove(appId)
        }
    }

    private suspend fun handleCommitResult(
        appId: SuiteAppId,
        commitResult: Result<InstallCommitOutcome>
    ) {
        val spec = SuiteCatalog.findById(appId)
        commitResult.onSuccess { outcome ->
            when (outcome) {
                is InstallCommitOutcome.Committed -> {
                    // Wait for InstallResultReceiver callback via InstallEventBus
                }

                is InstallCommitOutcome.SignatureMismatch -> {
                    prefs.appendActivity(
                        appId = appId,
                        summary = getStr(R.string.log_sig_mismatch, spec.displayName),
                        isError = true
                    )
                    updateAppInstallState(
                        appId,
                        InstallProgressState.SignatureMismatch(
                            installedCertShort = outcome.installedCertShort,
                            apkCertShort = outcome.apkCertShort,
                            targetPackageId = outcome.targetPackageId,
                            apkPath = outcome.apkPath
                        )
                    )
                }
            }
        }.onFailure { err ->
            val msg = err.message ?: getStr(R.string.install_err_generic)
            prefs.appendActivity(appId, "${spec.displayName}: $msg", isError = true)
            updateAppInstallState(appId, InstallProgressState.Failed(msg))
        }
    }

    private suspend fun rebuildAppList(
        preserveInstallState: Boolean = false,
        checkErrors: Map<SuiteAppId, String?> = emptyMap(),
        clearChecking: Boolean = false
    ) {
        val currentSettings = prefs.getCurrentSettings()
        val (installedById, canInstall) = withContext(ioDispatcher) {
            val map = SuiteCatalog.allApps.associate { spec ->
                spec.id to inspector.inspect(spec, currentSettings.channelPreference)
            }
            map to inspector.canRequestPackageInstalls()
        }

        _uiState.update { state ->
            val liveById = state.apps.associateBy { it.spec.id }
            val models = SuiteCatalog.allApps.map { spec ->
                val installed = installedById[spec.id]
                val remote = remoteCache[spec.id]
                val evaluation = UpdateEvaluator.evaluate(
                    installed = installed,
                    remote = remote,
                    trackedInstall = trackedCache[spec.id],
                    detectSameVersionRebuilds = currentSettings.detectSameVersionRebuilds,
                    noReleasePublished = spec.id in noReleaseApps
                )
                val prev = liveById[spec.id]
                SuiteAppUiModel(
                    spec = spec,
                    installed = installed,
                    remote = remote,
                    evaluation = evaluation,
                    installState = if (preserveInstallState && prev != null) prev.installState else InstallProgressState.Idle,
                    checkError = if (checkErrors.containsKey(spec.id)) checkErrors[spec.id] else prev?.checkError,
                    isChecking = if (clearChecking) false else (prev?.isChecking ?: state.isCheckingAll)
                )
            }
            state.copy(
                apps = models,
                canInstallPackages = canInstall,
                isCheckingAll = if (clearChecking) false else state.isCheckingAll
            )
        }
    }

    private fun updateAppInstallState(appId: SuiteAppId, newState: InstallProgressState) {
        _uiState.update { state ->
            state.copy(
                apps = state.apps.map { item ->
                    if (item.spec.id == appId) item.copy(installState = newState) else item
                }
            )
        }
    }

    override fun onCleared() {
        pendingInstallCompletions.values.forEach { it.cancel() }
        pendingInstallCompletions.clear()
        _effects.close()
        super.onCleared()
    }

    class Factory(
        private val application: Application,
        private val container: AppContainer
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return HubViewModel(application, container) as T
        }
    }
}
