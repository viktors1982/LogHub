package com.loghub.suite.domain

import com.loghub.suite.data.model.BuildChannelPreference
import com.loghub.suite.data.model.InstalledPackageState
import com.loghub.suite.data.model.ReleaseMetadataSource
import com.loghub.suite.data.model.RemoteReleaseInfo
import com.loghub.suite.data.model.SuiteAppSpec
import com.loghub.suite.data.model.TrackedInstallRecord
import com.loghub.suite.data.model.UpdateEvaluation
import com.loghub.suite.data.model.UpdateStatus
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.time.Instant

data class SemVer(
    val major: Int,
    val minor: Int,
    val patch: Int
) : Comparable<SemVer> {

    override fun compareTo(other: SemVer): Int {
        if (major != other.major) return major.compareTo(other.major)
        if (minor != other.minor) return minor.compareTo(other.minor)
        return patch.compareTo(other.patch)
    }

    companion object {
        private val REGEX = Regex("""(\d+)(?:\.(\d+))?(?:\.(\d+))?""")

        fun parse(raw: String?): SemVer? {
            if (raw.isNullOrBlank()) return null
            val cleaned = raw.trim().removePrefix("v").removePrefix("V")
            val match = REGEX.find(cleaned) ?: return null
            val major = match.groupValues[1].toIntOrNull() ?: return null
            val minor = match.groupValues.getOrNull(2)?.toIntOrNull() ?: 0
            val patch = match.groupValues.getOrNull(3)?.toIntOrNull() ?: 0
            return SemVer(major, minor, patch)
        }
    }
}

object UpdateEvaluator {

    private val BUILD_CODE_REGEX = Regex("""\(build\s+(\d+)\)""", RegexOption.IGNORE_CASE)
    private val SHA256_REGEX = Regex("""\b([a-fA-F0-9]{64})\b""")
    private val COMMIT_REGEX = Regex("""Commit:\s*\*?\*?`?([a-fA-F0-9]{7,40})`?\*?\*?""", RegexOption.IGNORE_CASE)
    private val ALLOWED_APK_HOSTS = setOf(
        "github.com",
        "objects.githubusercontent.com",
        "release-assets.githubusercontent.com",
        "github-releases.githubusercontent.com"
    )

    private const val REBUILD_CLOCK_SKEW_MS = 5 * 60 * 1000L

    fun isTrustedDownloadUrl(url: String): Boolean {
        val trimmed = url.trim()
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return false
        if (!uri.scheme.equals("https", ignoreCase = true)) return false
        if (uri.rawUserInfo != null) return false
        val host = uri.host?.lowercase()?.takeIf { it.isNotBlank() } ?: return false
        return host in ALLOWED_APK_HOSTS ||
            (host.length > ".githubusercontent.com".length && host.endsWith(".githubusercontent.com"))
    }

    fun isTrustedApiUrl(url: String): Boolean {
        val trimmed = url.trim()
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return false
        if (!uri.scheme.equals("https", ignoreCase = true)) return false
        if (uri.rawUserInfo != null) return false
        val host = uri.host?.lowercase() ?: return false
        return host == "api.github.com"
    }

    fun sanitizeFileNameSegment(raw: String): String =
        raw.trim()
            .replace(Regex("""[^A-Za-z0-9._-]"""), "_")
            .trim('_')
            .ifEmpty { "latest" }

    fun parseIsoToEpochMs(iso: String?): Long? {
        if (iso.isNullOrBlank()) return null
        return runCatching { Instant.parse(iso.trim()).toEpochMilli() }.getOrNull()
    }

    fun parseUpdateJson(appSpec: SuiteAppSpec, rawJson: String): RemoteReleaseInfo {
        val root = JSONObject(rawJson)
        val versionName = root.optString("versionName").trim()
            .ifEmpty { root.optString("tag").removePrefix("v").removePrefix("V") }
        require(versionName.isNotEmpty()) { "Missing versionName in update.json" }

        val versionCode = if (root.has("versionCode") && !root.isNull("versionCode")) {
            root.optLong("versionCode", -1L).takeIf { it > 0L }
        } else {
            null
        }
        val tag = root.optString("tag").trim().ifEmpty { "v$versionName" }
        val buildType = root.optString("buildType").trim().lowercase()
            .ifEmpty { if (root.optString("apkName").contains("release", ignoreCase = true)) "release" else "debug" }
        val applicationId = root.optString("applicationId").trim().ifEmpty {
            if (buildType == "release") appSpec.releasePackageId else appSpec.debugPackageId
        }
        val apkName = root.optString("apkName").trim()
            .ifEmpty { "${appSpec.displayName}-$tag-$buildType.apk" }
        val apkUrl = root.optString("apkUrl").trim()
        require(apkUrl.isNotEmpty() && isTrustedDownloadUrl(apkUrl)) {
            "Invalid or untrusted apkUrl in update.json"
        }
        val apkSizeBytes = root.optLong("apkSizeBytes", 0L).coerceAtLeast(0L)
        val sha256 = root.optString("sha256").trim().lowercase().takeIf { it.length == 64 }
        val commitSha = root.optString("commit").trim().lowercase().takeIf { it.length >= 7 }
        val publishedAtIso = root.optString("publishedAt").trim().takeIf { it.isNotEmpty() }
        val releaseNotes = root.optString("releaseNotes").trim()

        return RemoteReleaseInfo(
            appId = appSpec.id,
            tag = tag,
            versionName = versionName,
            versionCode = versionCode,
            buildType = buildType,
            applicationId = applicationId,
            apkName = apkName,
            apkUrl = apkUrl,
            apkSizeBytes = apkSizeBytes,
            sha256 = sha256,
            commitSha = commitSha,
            publishedAtIso = publishedAtIso,
            publishedAtEpochMs = parseIsoToEpochMs(publishedAtIso),
            releaseNotes = releaseNotes,
            source = ReleaseMetadataSource.UPDATE_JSON
        )
    }

    fun parseGitHubApiRelease(
        appSpec: SuiteAppSpec,
        rawJson: String,
        channelPreference: BuildChannelPreference = BuildChannelPreference.AUTO,
        installedIsDebug: Boolean? = null
    ): RemoteReleaseInfo? {
        val root = JSONObject(rawJson)
        val tag = root.optString("tag_name").trim()
        if (tag.isEmpty()) return null
        val versionName = tag.removePrefix("v").removePrefix("V")
        val body = root.optString("body").trim()
        val assets = root.optJSONArray("assets") ?: JSONArray()

        val apkAssets = mutableListOf<JSONObject>()
        for (i in 0 until assets.length()) {
            val item = assets.optJSONObject(i) ?: continue
            val name = item.optString("name")
            if (name.endsWith(".apk", ignoreCase = true)) {
                apkAssets.add(item)
            }
        }
        if (apkAssets.isEmpty()) return null

        val releaseApk = apkAssets.firstOrNull {
            val name = it.optString("name")
            name.contains("release", ignoreCase = true) && !name.contains("debug", ignoreCase = true)
        }
        val debugApk = apkAssets.firstOrNull {
            it.optString("name").contains("debug", ignoreCase = true)
        }

        val chosen = when (channelPreference) {
            BuildChannelPreference.RELEASE -> releaseApk ?: apkAssets.first()
            BuildChannelPreference.DEBUG -> debugApk ?: apkAssets.first()
            BuildChannelPreference.AUTO -> {
                if (installedIsDebug == true) {
                    debugApk ?: releaseApk ?: apkAssets.first()
                } else {
                    releaseApk ?: debugApk ?: apkAssets.first()
                }
            }
        }

        val apkName = chosen.optString("name").trim()
        val apkUrl = chosen.optString("browser_download_url").trim()
        if (!isTrustedDownloadUrl(apkUrl)) return null

        val isRelease = apkName.contains("release", ignoreCase = true) &&
            !apkName.contains("debug", ignoreCase = true)
        val buildType = if (isRelease) "release" else "debug"
        val applicationId = if (isRelease) appSpec.releasePackageId else appSpec.debugPackageId
        val apkSizeBytes = chosen.optLong("size", 0L).coerceAtLeast(0L)
        val updatedIso = chosen.optString("updated_at").trim()
            .ifEmpty { root.optString("published_at").trim() }
            .takeIf { it.isNotEmpty() }

        val versionCode = BUILD_CODE_REGEX.find(body)?.groupValues?.getOrNull(1)?.toLongOrNull()
        val sha256 = SHA256_REGEX.find(body)?.groupValues?.getOrNull(1)?.lowercase()
        val commitSha = COMMIT_REGEX.find(body)?.groupValues?.getOrNull(1)?.lowercase()

        return RemoteReleaseInfo(
            appId = appSpec.id,
            tag = tag,
            versionName = versionName,
            versionCode = versionCode,
            buildType = buildType,
            applicationId = applicationId,
            apkName = apkName,
            apkUrl = apkUrl,
            apkSizeBytes = apkSizeBytes,
            sha256 = sha256,
            commitSha = commitSha,
            publishedAtIso = updatedIso,
            publishedAtEpochMs = parseIsoToEpochMs(updatedIso),
            releaseNotes = body,
            source = ReleaseMetadataSource.GITHUB_API
        )
    }

    fun evaluate(
        installed: InstalledPackageState?,
        remote: RemoteReleaseInfo?,
        trackedInstall: TrackedInstallRecord?,
        detectSameVersionRebuilds: Boolean,
        noReleasePublished: Boolean = false
    ): UpdateEvaluation {
        if (remote == null) {
            if (noReleasePublished) {
                return UpdateEvaluation(
                    UpdateStatus.NO_RELEASE_YET,
                    "No GitHub release published yet"
                )
            }
            return if (installed == null) {
                UpdateEvaluation(UpdateStatus.NOT_INSTALLED, "Not installed")
            } else {
                UpdateEvaluation(UpdateStatus.UNKNOWN, "Remote release not checked")
            }
        }

        if (installed == null) {
            return UpdateEvaluation(
                UpdateStatus.NOT_INSTALLED,
                "Available ${remote.tag} (${remote.buildType})"
            )
        }

        // Different applicationId (e.g. installed .debug vs remote signed release)
        if (!installed.packageId.equals(remote.applicationId, ignoreCase = true)) {
            return UpdateEvaluation(
                UpdateStatus.CHANNEL_SWITCH_REQUIRED,
                "Installed ${installed.packageId} differs from remote ${remote.applicationId}"
            )
        }

        // Compare numeric versionCode first when available
        val remoteCode = remote.versionCode
        if (remoteCode != null) {
            if (remoteCode > installed.versionCode) {
                return UpdateEvaluation(
                    UpdateStatus.UPDATE_AVAILABLE,
                    "versionCode ${installed.versionCode} -> $remoteCode"
                )
            }
            if (remoteCode < installed.versionCode) {
                return UpdateEvaluation(
                    UpdateStatus.UP_TO_DATE,
                    "Installed versionCode ${installed.versionCode} is ahead of $remoteCode"
                )
            }
        }

        // Compare semantic versionName
        val localSemVer = SemVer.parse(installed.versionName)
        val remoteSemVer = SemVer.parse(remote.versionName)
        if (localSemVer != null && remoteSemVer != null) {
            val cmp = remoteSemVer.compareTo(localSemVer)
            if (cmp > 0) {
                return UpdateEvaluation(
                    UpdateStatus.UPDATE_AVAILABLE,
                    "versionName ${installed.versionName} -> ${remote.versionName}"
                )
            }
            if (cmp < 0) {
                return UpdateEvaluation(
                    UpdateStatus.UP_TO_DATE,
                    "Installed ${installed.versionName} is newer than ${remote.versionName}"
                )
            }
        }

        // Same version: optionally detect CI hotfix rebuilds (different sha256/commit or newer publish timestamp)
        if (detectSameVersionRebuilds) {
            if (trackedInstall != null &&
                trackedInstall.packageId == installed.packageId &&
                trackedInstall.versionCode == installed.versionCode
            ) {
                val remoteSha = remote.sha256
                val trackedSha = trackedInstall.sha256
                if (remoteSha != null && trackedSha != null && !remoteSha.equals(trackedSha, ignoreCase = true)) {
                    return UpdateEvaluation(
                        UpdateStatus.REBUILD_AVAILABLE,
                        "Newer APK SHA-256 for ${remote.tag}"
                    )
                }
                val remoteCommit = remote.commitSha
                val trackedCommit = trackedInstall.commitSha
                if (remoteCommit != null && trackedCommit != null && !remoteCommit.equals(trackedCommit, ignoreCase = true)) {
                    return UpdateEvaluation(
                        UpdateStatus.REBUILD_AVAILABLE,
                        "Newer commit $remoteCommit for ${remote.tag}"
                    )
                }
                // If tracked matches remote sha/commit, definitely up to date
                if ((remoteSha != null && trackedSha != null) || (remoteCommit != null && trackedCommit != null)) {
                    return UpdateEvaluation(UpdateStatus.UP_TO_DATE, "Exact build installed")
                }
            }

            val remotePublished = remote.publishedAtEpochMs
            if (remotePublished != null && remotePublished > installed.lastUpdateTimeMs + REBUILD_CLOCK_SKEW_MS) {
                return UpdateEvaluation(
                    UpdateStatus.REBUILD_AVAILABLE,
                    "Newer CI build published for ${remote.tag}"
                )
            }
        }

        return UpdateEvaluation(UpdateStatus.UP_TO_DATE, "Up to date")
    }
}
