package com.loghub.suite.work

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.loghub.suite.LogHubApp
import com.loghub.suite.R
import com.loghub.suite.data.catalog.SuiteCatalog
import com.loghub.suite.data.model.UpdateStatus
import com.loghub.suite.domain.UpdateEvaluator
import com.loghub.suite.installer.InstallCommitOutcome
import com.loghub.suite.util.NotificationHelper
import java.io.File

class AutoUpdateWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val app = applicationContext as? LogHubApp ?: return Result.failure()
        val container = app.container
        val prefs = container.preferencesRepository
        val settings = prefs.getCurrentSettings()
        val tracked = prefs.getTrackedInstalls()

        val canInstall = container.inspector.canRequestPackageInstalls()
        val notifyPendingNames = mutableListOf<String>()

        for (spec in SuiteCatalog.allApps) {
            val installed = container.inspector.inspect(spec, settings.channelPreference)
            val remoteResult = container.releaseClient.fetchLatestRelease(
                appSpec = spec,
                channelPreference = settings.channelPreference,
                installedIsDebug = installed?.isDebugVariant,
                githubToken = settings.githubToken
            )
            val remote = remoteResult.getOrNull() ?: continue
            prefs.saveCachedRelease(remote)

            val eval = UpdateEvaluator.evaluate(
                installed = installed,
                remote = remote,
                trackedInstall = tracked[spec.id],
                detectSameVersionRebuilds = settings.detectSameVersionRebuilds
            )

            val isActionableUpdate = eval.status == UpdateStatus.UPDATE_AVAILABLE ||
                eval.status == UpdateStatus.REBUILD_AVAILABLE

            if (!isActionableUpdate || installed == null) {
                continue
            }

            // Attempt truly silent unattended update only when Android allows it without user prompt
            val attemptSilent = settings.silentAutoUpdateEnabled &&
                canInstall &&
                installed.canSilentUpdate &&
                !spec.isSelf

            if (attemptSilent) {
                val apkFile = File(applicationContext.cacheDir, "apks/${spec.id.key}-${remote.tag}.apk")
                val dl = container.releaseClient.downloadApk(
                    urlString = remote.apkUrl,
                    targetFile = apkFile,
                    expectedSha256 = remote.sha256,
                    fallbackTotalBytes = remote.apkSizeBytes
                ) { _, _, _ -> }

                val downloaded = dl.getOrNull()
                if (downloaded != null) {
                    val commitRes = container.installManager.commitApkInstall(
                        appId = spec.id,
                        apkFile = downloaded.file,
                        expectedPackageId = remote.applicationId,
                        apkSha256 = downloaded.sha256,
                        commitSha = remote.commitSha,
                        fallbackVersionCode = remote.versionCode ?: installed.versionCode,
                        isBackground = true
                    )
                    when (val outcome = commitRes.getOrNull()) {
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
