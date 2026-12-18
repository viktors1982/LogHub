package com.loghub.suite.installer

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import androidx.core.content.IntentCompat
import com.loghub.suite.LogHubApp
import com.loghub.suite.R
import com.loghub.suite.data.catalog.SuiteCatalog
import com.loghub.suite.data.model.SuiteAppId
import com.loghub.suite.data.model.TrackedInstallRecord
import com.loghub.suite.util.NotificationHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File

class InstallResultReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != PackageInstallManager.ACTION_INSTALL_RESULT) return

        val appId = SuiteAppId.fromKey(intent.getStringExtra(PackageInstallManager.EXTRA_APP_ID)) ?: return
        val targetPackage = intent.getStringExtra(PackageInstallManager.EXTRA_TARGET_PACKAGE).orEmpty()
        val sha256 = intent.getStringExtra(PackageInstallManager.EXTRA_SHA256)?.takeIf { it.isNotBlank() }
        val commitSha = intent.getStringExtra(PackageInstallManager.EXTRA_COMMIT_SHA)?.takeIf { it.isNotBlank() }
        val versionCode = intent.getLongExtra(PackageInstallManager.EXTRA_VERSION_CODE, 0L)
        val apkPath = intent.getStringExtra(PackageInstallManager.EXTRA_APK_PATH).orEmpty()
        val isBackground = intent.getBooleanExtra(PackageInstallManager.EXTRA_IS_BACKGROUND, false)

        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val rawMessage = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()
        val appSpec = SuiteCatalog.findById(appId)

        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirmIntent = IntentCompat.getParcelableExtra(
                    intent,
                    Intent.EXTRA_INTENT,
                    Intent::class.java
                )
                if (confirmIntent != null) {
                    if (InstallEventBus.isUiVisible && !isBackground) {
                        InstallEventBus.emit(
                            InstallSessionEvent.PendingUserConfirmation(
                                appId = appId,
                                confirmIntent = confirmIntent,
                                isBackground = false
                            )
                        )
                    } else {
                        NotificationHelper.postInstallConfirmationNeeded(
                            context = context,
                            appSpec = appSpec,
                            confirmIntent = confirmIntent
                        )
                        InstallEventBus.emit(
                            InstallSessionEvent.PendingUserConfirmation(
                                appId = appId,
                                confirmIntent = confirmIntent,
                                isBackground = true
                            )
                        )
                    }
                } else {
                    InstallEventBus.emit(
                        InstallSessionEvent.Failed(
                            appId = appId,
                            statusCode = status,
                            message = context.getString(R.string.install_err_generic),
                            isBackground = isBackground
                        )
                    )
                }
            }

            PackageInstaller.STATUS_SUCCESS -> {
                cleanupApk(apkPath)
                NotificationHelper.cancelInstallConfirmation(context, appSpec)
                val pendingResult = goAsync()
                val app = context.applicationContext as? LogHubApp
                CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                    try {
                        app?.container?.preferencesRepository?.let { repo ->
                            if (targetPackage.isNotBlank()) {
                                repo.saveTrackedInstall(
                                    appId = appId,
                                    record = TrackedInstallRecord(
                                        packageId = targetPackage,
                                        versionCode = versionCode,
                                        sha256 = sha256,
                                        commitSha = commitSha,
                                        installedAtEpochMs = System.currentTimeMillis()
                                    )
                                )
                            }
                            val msg = if (isBackground) {
                                context.getString(R.string.log_silent_updated, appSpec.displayName, versionCode)
                            } else {
                                context.getString(R.string.log_installed, appSpec.displayName, versionCode)
                            }
                            repo.appendActivity(appId = appId, summary = msg, isError = false)
                        }
                        if (isBackground) {
                            NotificationHelper.postSilentUpdateSuccess(context, appSpec)
                        }
                        InstallEventBus.emit(
                            InstallSessionEvent.Succeeded(
                                appId = appId,
                                targetPackageId = targetPackage,
                                versionCode = versionCode,
                                isBackground = isBackground
                            )
                        )
                    } finally {
                        pendingResult.finish()
                    }
                }
            }

            else -> {
                cleanupApk(apkPath)
                NotificationHelper.cancelInstallConfirmation(context, appSpec)
                val friendlyMessage = mapFailureMessage(context, status, rawMessage)
                val pendingResult = goAsync()
                val app = context.applicationContext as? LogHubApp
                CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                    try {
                        app?.container?.preferencesRepository?.appendActivity(
                            appId = appId,
                            summary = "${appSpec.displayName}: $friendlyMessage",
                            isError = true
                        )
                        InstallEventBus.emit(
                            InstallSessionEvent.Failed(
                                appId = appId,
                                statusCode = status,
                                message = friendlyMessage,
                                isBackground = isBackground
                            )
                        )
                    } finally {
                        pendingResult.finish()
                    }
                }
            }
        }
    }

    private fun cleanupApk(apkPath: String) {
        if (apkPath.isNotBlank()) {
            runCatching { File(apkPath).delete() }
        }
    }

    private fun mapFailureMessage(context: Context, status: Int, rawMessage: String): String {
        val base = when (status) {
            PackageInstaller.STATUS_FAILURE_ABORTED ->
                context.getString(R.string.install_err_aborted)
            PackageInstaller.STATUS_FAILURE_BLOCKED ->
                context.getString(R.string.install_err_blocked)
            PackageInstaller.STATUS_FAILURE_CONFLICT ->
                context.getString(R.string.install_err_conflict)
            PackageInstaller.STATUS_FAILURE_INCOMPATIBLE ->
                context.getString(R.string.install_err_incompatible)
            PackageInstaller.STATUS_FAILURE_INVALID ->
                context.getString(R.string.install_err_invalid)
            PackageInstaller.STATUS_FAILURE_STORAGE ->
                context.getString(R.string.install_err_storage)
            else -> context.getString(R.string.install_err_generic)
        }
        return if (rawMessage.isNotBlank()) "$base ($rawMessage)" else base
    }
}
