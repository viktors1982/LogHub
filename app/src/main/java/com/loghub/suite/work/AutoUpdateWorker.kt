package com.loghub.suite.work

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.loghub.suite.LogHubApp
import com.loghub.suite.R
import com.loghub.suite.data.catalog.SuiteCatalog
import com.loghub.suite.data.model.InstalledPackageState
import com.loghub.suite.data.model.RemoteReleaseInfo
import com.loghub.suite.data.model.SuiteAppSpec
import com.loghub.suite.data.model.UpdateStatus
import com.loghub.suite.data.remote.NoReleasePublishedException
import com.loghub.suite.domain.UpdateEvaluator
import com.loghub.suite.installer.InstallCommitOutcome
import com.loghub.suite.util.NotificationHelper
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.File

class AutoUpdateWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    private companion object {
        const val MAX_CONCURRENT_CHECKS = 4
    }

    private data class FetchOutcome(
        val spec: SuiteAppSpec,
        val installed: InstalledPackageState,
        val result: kotlin.Result<RemoteReleaseInfo>
    )

    override suspend fun doWork(): Result {
        val app = applicationContext as? LogHubApp ?: return Result.failure()
        val container = app.container
        val prefs = container.preferencesRepository

        container.installManager.pruneStaleCachedApks()

        val settings = prefs.getCurrentSettings()
        val tracked = prefs.getTrackedInstalls()

        // Only poll apps that are actually installed on this device
        val installedTargets = SuiteCatalog.allApps.mapNotNull { spec ->
            val installed = container.inspector.inspect(spec, settings.channelPreference)
                ?: return@mapNotNull null
            spec to installed
        }

        if (installedTargets.isEmpty()) {
            prefs.recordLastCheck(System.currentTimeMillis())
            return Result.success()
        }

        val semaphore = Semaphore(permits = MAX_CONCURRENT_CHECKS)
        val fetchOutcomes = coroutineScope {
            installedTargets.map { (spec, installed) ->
                async {
                    semaphore.withPermit {
                        if (isStopped) {
                            null
                        } else {
                            val remoteResult = container.releaseClient.fetchLatestRelease(
                                appSpec = spec,
                                channelPreference = settings.channelPreference,
                                installedIsDebug = installed.isDebugVariant,
                                githubToken = settings.githubToken
                            )
                            FetchOutcome(spec, installed, remoteResult)
                        }
                    }
                }
            }.awaitAll().filterNotNull()
        }

        if (isStopped) {
            return Result.retry()
        }

        val fetchedReleases = fetchOutcomes.mapNotNull { it.result.getOrNull() }
        val networkErrorCount = fetchOutcomes.count { outcome ->
            val err = outcome.result.exceptionOrNull()
            err != null && err !is NoReleasePublishedException
        }
        if (fetchOutcomes.isNotEmpty() &&
            fetchedReleases.isEmpty() &&
            networkErrorCount == fetchOutcomes.size
        ) {
            return Result.retry()
        }

        if (fetchedReleases.isNotEmpty()) {
            prefs.saveCachedReleases(fetchedReleases)
        }

        val canInstall = container.inspector.canRequestPackageInstalls()
        val notifyPendingNames = mutableListOf<String>()

        for (outcome in fetchOutcomes) {
            if (isStopped) {
                return Result.retry()
            }

            val remote = outcome.result.getOrNull() ?: continue
            val spec = outcome.spec
            val installed = outcome.installed

            val eval = UpdateEvaluator.evaluate(
                installed = installed,
                remote = remote,
                trackedInstall = tracked[spec.id],
                detectSameVersionRebuilds = settings.detectSameVersionRebuilds
            )

            val isActionableUpdate = eval.status == UpdateStatus.UPDATE_AVAILABLE ||
                eval.status == UpdateStatus.REBUILD_AVAILABLE

            if (!isActionableUpdate) {
                continue
            }

            // Attempt truly silent unattended update only when Android allows it without user prompt
            val attemptSilent = settings.silentAutoUpdateEnabled &&
                canInstall &&
                installed.canSilentUpdate &&
                !spec.isSelf

            if (attemptSilent) {
                if (isStopped) {
                    return Result.retry()
                }
                val apkFile = File(applicationContext.cacheDir, "apks/${spec.id.key}-${remote.tag}.apk")
                val dl = container.releaseClient.downloadApk(
                    urlString = remote.apkUrl,
                    targetFile = apkFile,
                    expectedSha256 = remote.sha256,
                    fallbackTotalBytes = remote.apkSizeBytes
                ) { _, _, _ -> }

                val downloaded = dl.getOrNull()
                if (downloaded != null) {
                    if (isStopped) {
                        runCatching { downloaded.file.delete() }
                        return Result.retry()
                    }
                    val commitRes = container.installManager.commitApkInstall(
                        appId = spec.id,
                        apkFile = downloaded.file,
                        expectedPackageId = remote.applicationId,
                        apkSha256 = downloaded.sha256,
                        commitSha = remote.commitSha,
                        fallbackVersionCode = remote.versionCode ?: installed.versionCode,
                        isBackground = true
                    )
                    when (commitRes.getOrNull()) {
                        is InstallCommitOutcome.Committed -> {
                            // InstallResultReceiver will log & notify upon completion
                        }
                        is InstallCommitOutcome.SignatureMismatch -> {
                            runCatching { downloaded.file.delete() }
                            prefs.appendActivity(
                                appId = spec.id,
                                summary = applicationContext.getString(
                                    R.string.log_sig_mismatch_bg,
                                    spec.displayName
                                ),
                                isError = true
                            )
                            notifyPendingNames.add("${spec.displayName} ${remote.tag}")
                        }
                        null -> {
                            runCatching { downloaded.file.delete() }
                            notifyPendingNames.add("${spec.displayName} ${remote.tag}")
                        }
                    }
                } else {
                    notifyPendingNames.add("${spec.displayName} ${remote.tag}")
                }
            } else {
                notifyPendingNames.add("${spec.displayName} ${remote.tag}")
            }
        }

        prefs.recordLastCheck(System.currentTimeMillis())

        if (notifyPendingNames.isNotEmpty()) {
            NotificationHelper.postUpdatesAvailable(applicationContext, notifyPendingNames)
        }

        return Result.success()
    }
}
