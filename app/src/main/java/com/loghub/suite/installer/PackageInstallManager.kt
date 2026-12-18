package com.loghub.suite.installer

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import com.loghub.suite.data.model.SuiteAppId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.IOException

sealed interface InstallCommitOutcome {
    data object Committed : InstallCommitOutcome
    data class SignatureMismatch(
        val installedCertShort: String,
        val apkCertShort: String,
        val targetPackageId: String,
        val apkPath: String
    ) : InstallCommitOutcome
}

internal interface ApkInstaller {
    fun pruneStaleCachedApks(
        maxAgeMs: Long = PackageInstallManager.STALE_APK_MAX_AGE_MS,
        excludeFile: File? = null
    ): Int

    suspend fun commitApkInstall(
        appId: SuiteAppId,
        apkFile: File,
        expectedPackageId: String,
        apkSha256: String,
        commitSha: String?,
        fallbackVersionCode: Long,
        isBackground: Boolean,
        skipSignaturePrecheck: Boolean = false
    ): Result<InstallCommitOutcome>
}

class PackageInstallManager(
    private val context: Context,
    private val inspector: InstalledAppInspector
) : ApkInstaller {

    companion object {
        const val ACTION_INSTALL_RESULT = "com.loghub.suite.action.INSTALL_RESULT"
        const val EXTRA_APP_ID = "loghub_app_id"
        const val EXTRA_TARGET_PACKAGE = "loghub_target_package"
        const val EXTRA_SHA256 = "loghub_sha256"
        const val EXTRA_COMMIT_SHA = "loghub_commit_sha"
        const val EXTRA_VERSION_CODE = "loghub_version_code"
        const val EXTRA_APK_PATH = "loghub_apk_path"
        const val EXTRA_IS_BACKGROUND = "loghub_is_background"
        const val STALE_APK_MAX_AGE_MS = 24L * 60L * 60L * 1000L

        internal fun pruneStaleCachedApksIn(
            dir: File,
            nowMs: Long = System.currentTimeMillis(),
            maxAgeMs: Long = STALE_APK_MAX_AGE_MS,
            excludeFile: File? = null
        ): Int {
            if (!dir.exists() || !dir.isDirectory) return 0
            val effectiveMaxAge = maxAgeMs.coerceAtLeast(0L)
            val excludedCanonical = excludeFile?.let { runCatching { it.canonicalPath }.getOrNull() }
            var deleted = 0
            dir.listFiles()?.forEach { file ->
                if (!file.isFile) return@forEach
                if (excludedCanonical != null) {
                    val fileCanonical = runCatching { file.canonicalPath }.getOrNull()
                    if (fileCanonical == excludedCanonical) return@forEach
                }
                val ageMs = nowMs - file.lastModified()
                if (ageMs > effectiveMaxAge && runCatching { file.delete() }.getOrDefault(false)) {
                    deleted++
                }
            }
            return deleted
        }
    }

    override fun pruneStaleCachedApks(
        maxAgeMs: Long,
        excludeFile: File?
    ): Int = pruneStaleCachedApksIn(
        dir = File(context.cacheDir, "apks"),
        nowMs = System.currentTimeMillis(),
        maxAgeMs = maxAgeMs,
        excludeFile = excludeFile
    )

    override suspend fun commitApkInstall(
        appId: SuiteAppId,
        apkFile: File,
        expectedPackageId: String,
        apkSha256: String,
        commitSha: String?,
        fallbackVersionCode: Long,
        isBackground: Boolean,
        skipSignaturePrecheck: Boolean
    ): Result<InstallCommitOutcome> = withContext(Dispatchers.IO) {
        runCatching {
            pruneStaleCachedApks(excludeFile = apkFile)
            if (!apkFile.exists() || apkFile.length() <= 0L) {
                throw IOException("Downloaded APK file is missing or empty")
            }

            val archive = inspector.inspectApkArchive(apkFile)
            val resolvedPackageId = archive?.packageName ?: expectedPackageId
            val resolvedVersionCode = archive?.versionCode ?: fallbackVersionCode

            // Pre-check signing certificate compatibility against currently installed package
            if (!skipSignaturePrecheck && archive?.signingCertSha256 != null) {
                val installedExact = inspector.inspectExactPackage(resolvedPackageId)
                val installedCert = installedExact?.signingCertSha256
                if (installedCert != null && !installedCert.equals(archive.signingCertSha256, ignoreCase = true)) {
                    return@runCatching InstallCommitOutcome.SignatureMismatch(
                        installedCertShort = formatShortFingerprint(installedCert),
                        apkCertShort = formatShortFingerprint(archive.signingCertSha256),
                        targetPackageId = resolvedPackageId,
                        apkPath = apkFile.absolutePath
                    )
                }
            }

            val installer = context.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                setAppPackageName(resolvedPackageId)
                setSize(apkFile.length())
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    // Android 12+ silently installs when LogHub is installer-of-record and app is not foregrounded;
                    // otherwise Android smoothly falls back to STATUS_PENDING_USER_ACTION.
                    setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    setPackageSource(PackageInstaller.PACKAGE_SOURCE_STORE)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    setRequestUpdateOwnership(true)
                }
            }

            val sessionId = installer.createSession(params)
            val session = installer.openSession(sessionId)
            try {
                FileInputStream(apkFile).use { input ->
                    session.openWrite("package.apk", 0L, apkFile.length()).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                        }
                        session.fsync(output)
                    }
                }

                val callbackIntent = Intent(context, InstallResultReceiver::class.java).apply {
                    action = ACTION_INSTALL_RESULT
                    putExtra(EXTRA_APP_ID, appId.key)
                    putExtra(EXTRA_TARGET_PACKAGE, resolvedPackageId)
                    putExtra(EXTRA_SHA256, apkSha256)
                    putExtra(EXTRA_COMMIT_SHA, commitSha ?: "")
                    putExtra(EXTRA_VERSION_CODE, resolvedVersionCode)
                    putExtra(EXTRA_APK_PATH, apkFile.absolutePath)
                    putExtra(EXTRA_IS_BACKGROUND, isBackground)
                }

                val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        PendingIntent.FLAG_MUTABLE
                    } else {
                        0
                    }

                val pendingIntent = PendingIntent.getBroadcast(
                    context,
                    sessionId,
                    callbackIntent,
                    flags
                )
                session.commit(pendingIntent.intentSender)
            } catch (t: Throwable) {
                runCatching { session.abandon() }
                runCatching { apkFile.delete() }
                throw t
            } finally {
                runCatching { session.close() }
            }

            // Android has already copied the APK bytes into the PackageInstaller session,
            // so delete the staged cache file immediately (kept only on SignatureMismatch above).
            runCatching { apkFile.delete() }

            InstallCommitOutcome.Committed
        }
    }

    private fun formatShortFingerprint(hex: String): String =
        hex.uppercase().take(16).chunked(4).joinToString(":")
}
