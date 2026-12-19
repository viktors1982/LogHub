package com.loghub.suite.data.model

import android.content.Intent

enum class AppThemeMode {
    OLED_BLACK,
    DARK,
    LIGHT,
    SYSTEM
}

enum class BuildChannelPreference {
    AUTO,
    RELEASE,
    DEBUG
}

enum class CheckIntervalHours(val hours: Long) {
    OFF(0L),
    HOURS_6(6L),
    HOURS_12(12L),
    HOURS_24(24L);

    companion object {
        fun fromHours(hours: Long): CheckIntervalHours =
            entries.firstOrNull { it.hours == hours } ?: HOURS_12
    }
}

enum class SuiteCategory {
    SYSTEM_ENERGY,
    CONNECTIVITY,
    NAVIGATION,
    HEALTH_NUTRITION,
    FINANCE_HOME,
    ACOUSTICS_SCIENCE,
    CULTURE_HERITAGE,
    SUITE_HUB
}

enum class SuiteAppId(val key: String) {
    VOLTLOG("voltlog"),
    WICELLLOG("wicelllog"),
    VEKTORLOG("vektorlog"),
    FLIGHTLOG("flightlog"),
    VITALLOG("vitallog"),
    MACROLOG("macrolog"),
    LEDGERLOG("ledgerlog"),
    SONICLOG("soniclog"),
    ORBITLOG("orbitlog"),
    GRIDLOG("gridlog"),
    LATVIALOG("latvialog"),
    LOGHUB("loghub");

    companion object {
        fun fromKey(key: String?): SuiteAppId? =
            entries.firstOrNull { it.key.equals(key, ignoreCase = true) }
    }
}

data class SuiteAppSpec(
    val id: SuiteAppId,
    val displayName: String,
    val releasePackageId: String,
    val debugPackageId: String,
    val githubOwner: String,
    val githubRepo: String,
    val accentColorHex: Long,
    val category: SuiteCategory,
    val isZeroInternet: Boolean = false,
    val isSelf: Boolean = false
) {
    val updateJsonUrl: String
        get() = "https://github.com/$githubOwner/$githubRepo/releases/latest/download/update.json"

    val latestReleaseApiUrl: String
        get() = "https://api.github.com/repos/$githubOwner/$githubRepo/releases/latest"

    val releasesPageUrl: String
        get() = "https://github.com/$githubOwner/$githubRepo/releases"

    fun matchesPackage(packageId: String?): Boolean =
        packageId != null && (packageId == releasePackageId || packageId == debugPackageId)
}

data class InstalledPackageState(
    val packageId: String,
    val versionCode: Long,
    val versionName: String,
    val lastUpdateTimeMs: Long,
    val installerPackageName: String?,
    val isDebugVariant: Boolean,
    val signingCertSha256: String?,
    val canSilentUpdate: Boolean,
    val alsoHasOtherVariantInstalled: Boolean = false
)

enum class ReleaseMetadataSource {
    UPDATE_JSON,
    GITHUB_API
}

data class RemoteReleaseInfo(
    val appId: SuiteAppId,
    val tag: String,
    val versionName: String,
    val versionCode: Long?,
    val buildType: String,
    val applicationId: String,
    val apkName: String,
    val apkUrl: String,
    val apkSizeBytes: Long,
    val sha256: String?,
    val commitSha: String?,
    val publishedAtIso: String?,
    val publishedAtEpochMs: Long?,
    val releaseNotes: String,
    val source: ReleaseMetadataSource
) {
    val isDebugApk: Boolean
        get() = buildType.equals("debug", ignoreCase = true) ||
            applicationId.endsWith(".debug") ||
            apkName.contains("debug", ignoreCase = true)
}

data class TrackedInstallRecord(
    val packageId: String,
    val versionCode: Long,
    val sha256: String?,
    val commitSha: String?,
    val installedAtEpochMs: Long
)

enum class UpdateStatus {
    UNKNOWN,
    NO_RELEASE_YET,
    NOT_INSTALLED,
    UP_TO_DATE,
    UPDATE_AVAILABLE,
    REBUILD_AVAILABLE,
    CHANNEL_SWITCH_REQUIRED
}

data class UpdateEvaluation(
    val status: UpdateStatus,
    val reason: String
)

sealed interface InstallProgressState {
    data object Idle : InstallProgressState
    data class Downloading(
        val progress: Float,
        val downloadedBytes: Long,
        val totalBytes: Long
    ) : InstallProgressState

    data object Verifying : InstallProgressState
    data object Installing : InstallProgressState
    data class PendingConfirmation(val confirmIntent: Intent) : InstallProgressState
    data class SignatureMismatch(
        val installedCertShort: String,
        val apkCertShort: String,
        val targetPackageId: String,
        val apkPath: String
    ) : InstallProgressState

    data class Succeeded(val detail: String) : InstallProgressState
    data class Failed(val message: String) : InstallProgressState
}

data class SuiteAppUiModel(
    val spec: SuiteAppSpec,
    val installed: InstalledPackageState?,
    val remote: RemoteReleaseInfo?,
    val evaluation: UpdateEvaluation,
    val installState: InstallProgressState = InstallProgressState.Idle,
    val checkError: String? = null,
    val isChecking: Boolean = false
)

data class ActivityLogEntry(
    val timestampMs: Long,
    val appId: SuiteAppId,
    val summary: String,
    val isError: Boolean = false
)

data class HubSettings(
    val themeMode: AppThemeMode = AppThemeMode.OLED_BLACK,
    val checkInterval: CheckIntervalHours = CheckIntervalHours.HOURS_12,
    val silentAutoUpdateEnabled: Boolean = true,
    val wifiOnly: Boolean = true,
    val detectSameVersionRebuilds: Boolean = true,
    val channelPreference: BuildChannelPreference = BuildChannelPreference.AUTO,
    val githubToken: String = "",
    val lastCheckEpochMs: Long = 0L
)
