package com.loghub.suite.installer

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.core.net.toUri
import com.loghub.suite.data.model.BuildChannelPreference
import com.loghub.suite.data.model.InstalledPackageState
import com.loghub.suite.data.model.SuiteAppSpec
import java.io.File
import java.security.MessageDigest

data class ApkArchiveInspection(
    val packageName: String,
    val versionCode: Long,
    val versionName: String,
    val signingCertSha256: String?
)

internal interface AppPackageInspector {
    fun canRequestPackageInstalls(): Boolean
    fun inspect(
        spec: SuiteAppSpec,
        channelPreference: BuildChannelPreference = BuildChannelPreference.AUTO
    ): InstalledPackageState?
    fun launchApp(packageId: String): Boolean
}

class InstalledAppInspector(private val context: Context) : AppPackageInspector {

    private val pm: PackageManager = context.packageManager

    override fun canRequestPackageInstalls(): Boolean = pm.canRequestPackageInstalls()

    fun buildUnknownSourcesSettingsIntent(): Intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
            data = "package:${context.packageName}".toUri()
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

    override fun inspect(
        spec: SuiteAppSpec,
        channelPreference: BuildChannelPreference
    ): InstalledPackageState? {
        if (spec.isSelf) {
            return inspectPackage(
                packageId = context.packageName,
                isDebugVariant = context.packageName.endsWith(".debug"),
                isSelf = true,
                alsoHasOtherVariant = false
            )
        }

        val releaseInfo = getPackageInfoOrNull(spec.releasePackageId)
        val debugInfo = getPackageInfoOrNull(spec.debugPackageId)

        if (releaseInfo == null && debugInfo == null) return null

        val bothInstalled = releaseInfo != null && debugInfo != null
        val chosen = when {
            channelPreference == BuildChannelPreference.DEBUG && debugInfo != null ->
                Triple(spec.debugPackageId, true, debugInfo)
            releaseInfo != null ->
                Triple(spec.releasePackageId, false, releaseInfo)
            else ->
                Triple(spec.debugPackageId, true, debugInfo!!)
        }

        return buildState(
            packageId = chosen.first,
            isDebugVariant = chosen.second,
            info = chosen.third,
            isSelf = false,
            alsoHasOtherVariant = bothInstalled
        )
    }

    fun inspectExactPackage(packageId: String): InstalledPackageState? {
        return inspectPackage(
            packageId = packageId,
            isDebugVariant = packageId.endsWith(".debug"),
            isSelf = packageId == context.packageName,
            alsoHasOtherVariant = false
        )
    }

    fun inspectApkArchive(apkFile: File): ApkArchiveInspection? {
        if (!apkFile.exists() || !apkFile.isFile) return null
        val flags = signingFlags()
        val info = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageArchiveInfo(
                    apkFile.absolutePath,
                    PackageManager.PackageInfoFlags.of(flags.toLong())
                )
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageArchiveInfo(apkFile.absolutePath, flags)
            }
        } catch (_: Throwable) {
            null
        } ?: return null

        val versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            info.versionCode.toLong()
        }

        return ApkArchiveInspection(
            packageName = info.packageName,
            versionCode = versionCode,
            versionName = info.versionName ?: "",
            signingCertSha256 = extractSigningCertSha256(info)
        )
    }

    override fun launchApp(packageId: String): Boolean {
        val intent = pm.getLaunchIntentForPackage(packageId) ?: return false
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    fun buildAppInfoSettingsIntent(packageId: String): Intent =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = "package:$packageId".toUri()
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

    fun buildUninstallIntent(packageId: String): Intent =
        Intent(Intent.ACTION_DELETE).apply {
            data = "package:$packageId".toUri()
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

    private fun inspectPackage(
        packageId: String,
        isDebugVariant: Boolean,
        isSelf: Boolean,
        alsoHasOtherVariant: Boolean
    ): InstalledPackageState? {
        val info = getPackageInfoOrNull(packageId) ?: return null
        return buildState(packageId, isDebugVariant, info, isSelf, alsoHasOtherVariant)
    }

    private fun buildState(
        packageId: String,
        isDebugVariant: Boolean,
        info: PackageInfo,
        isSelf: Boolean,
        alsoHasOtherVariant: Boolean
    ): InstalledPackageState {
        val versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            info.versionCode.toLong()
        }
        val installerPkg = resolveInstallerPackage(packageId)
        val canSilentUpdate = !isSelf &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            installerPkg == context.packageName

        return InstalledPackageState(
            packageId = packageId,
            versionCode = versionCode,
            versionName = info.versionName ?: "0.0.0",
            lastUpdateTimeMs = info.lastUpdateTime,
            installerPackageName = installerPkg,
            isDebugVariant = isDebugVariant,
            signingCertSha256 = extractSigningCertSha256(info),
            canSilentUpdate = canSilentUpdate,
            alsoHasOtherVariantInstalled = alsoHasOtherVariant
        )
    }

    private fun getPackageInfoOrNull(packageId: String): PackageInfo? {
        val flags = signingFlags()
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(packageId, PackageManager.PackageInfoFlags.of(flags.toLong()))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(packageId, flags)
            }
        } catch (_: PackageManager.NameNotFoundException) {
            null
        } catch (_: Throwable) {
            null
        }
    }

    private fun resolveInstallerPackage(packageId: String): String? = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            pm.getInstallSourceInfo(packageId).installingPackageName
        } else {
            @Suppress("DEPRECATION")
            pm.getInstallerPackageName(packageId)
        }
    }.getOrNull()

    private fun signingFlags(): Int = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        PackageManager.GET_SIGNING_CERTIFICATES
    } else {
        @Suppress("DEPRECATION")
        PackageManager.GET_SIGNATURES
    }

    private fun extractSigningCertSha256(info: PackageInfo): String? {
        val certBytes: ByteArray? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val signingInfo = info.signingInfo
            val sigs = when {
                signingInfo == null -> null
                signingInfo.hasMultipleSigners() -> signingInfo.apkContentsSigners
                else -> signingInfo.signingCertificateHistory
            }
            sigs?.firstOrNull()?.toByteArray()
        } else {
            @Suppress("DEPRECATION")
            info.signatures?.firstOrNull()?.toByteArray()
        }
        if (certBytes == null || certBytes.isEmpty()) return null
        return runCatching {
            val digest = MessageDigest.getInstance("SHA-256").digest(certBytes)
            digest.joinToString("") { "%02x".format(it) }
        }.getOrNull()
    }
}
