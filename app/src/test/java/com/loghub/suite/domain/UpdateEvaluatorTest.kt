package com.loghub.suite.domain

import com.loghub.suite.data.catalog.SuiteCatalog
import com.loghub.suite.data.model.BuildChannelPreference
import com.loghub.suite.data.model.InstalledPackageState
import com.loghub.suite.data.model.ReleaseMetadataSource
import com.loghub.suite.data.model.RemoteReleaseInfo
import com.loghub.suite.data.model.TrackedInstallRecord
import com.loghub.suite.data.model.UpdateStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateEvaluatorTest {

    @Test
    fun semVerParsesPrefixesAndSuffixes() {
        assertEquals(SemVer(3, 0, 1), SemVer.parse("v3.0.1"))
        assertEquals(SemVer(3, 0, 0), SemVer.parse("3.0.0-debug"))
        assertEquals(SemVer(2, 1, 0), SemVer.parse("V2.1"))
        assertTrue(SemVer.parse("3.0.1")!! > SemVer.parse("3.0.0")!!)
        assertTrue(SemVer.parse("2.10.0")!! > SemVer.parse("2.9.9")!!)
    }

    @Test
    fun trustedUrlAllowsGitHubAndBlocksHttpOrForeignHosts() {
        assertTrue(UpdateEvaluator.isTrustedDownloadUrl("https://github.com/viktors1982/VoltLog/releases/download/v3.0.0/VoltLog-v3.0.0-release.apk"))
        assertTrue(UpdateEvaluator.isTrustedDownloadUrl("https://objects.githubusercontent.com/github-production-release-asset/foo.apk"))
        assertFalse(UpdateEvaluator.isTrustedDownloadUrl("http://github.com/viktors1982/VoltLog/releases/download/v3.0.0/a.apk"))
        assertFalse(UpdateEvaluator.isTrustedDownloadUrl("https://evil.example.com/VoltLog.apk"))
    }

    @Test
    fun parseUpdateJsonExtractsAllFields() {
        val json = """
            {
              "appId": "voltlog",
              "applicationId": "com.voltlog.battery",
              "tag": "v3.1.0",
              "versionName": "3.1.0",
              "versionCode": 7,
              "buildType": "release",
              "apkName": "VoltLog-v3.1.0-release.apk",
              "apkUrl": "https://github.com/viktors1982/VoltLog/releases/download/v3.1.0/VoltLog-v3.1.0-release.apk",
              "apkSizeBytes": 8421000,
              "sha256": "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
              "commit": "e987e81",
              "publishedAt": "2026-12-18T12:30:00Z",
              "releaseNotes": "Signed release with new charging chart"
            }
        """.trimIndent()

        val parsed = UpdateEvaluator.parseUpdateJson(SuiteCatalog.voltLog, json)
        assertEquals(SuiteCatalog.voltLog.id, parsed.appId)
        assertEquals("com.voltlog.battery", parsed.applicationId)
        assertEquals("3.1.0", parsed.versionName)
        assertEquals(7L, parsed.versionCode)
        assertEquals("release", parsed.buildType)
        assertFalse(parsed.isDebugApk)
        assertEquals(8421000L, parsed.apkSizeBytes)
        assertEquals("e987e81", parsed.commitSha)
        assertEquals(ReleaseMetadataSource.UPDATE_JSON, parsed.source)
        assertNotNull(parsed.publishedAtEpochMs)
    }

    @Test
    fun parseGitHubApiReleaseExtractsBuildCodeShaAndCommitFromExistingRepos() {
        val apiJson = """
            {
              "tag_name": "v2.0.0",
              "published_at": "2026-12-18T10:58:57Z",
              "body": "## VektorLog v2.0.0 (build 2)\n- Commit: `e93ab7d`\n- APK SHA-256: `aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa`",
              "assets": [
                {
                  "name": "VektorLog-v2.0.0-debug.apk",
                  "size": 20656732,
                  "updated_at": "2026-12-18T10:59:10Z",
                  "browser_download_url": "https://github.com/viktors1982/VektorLog/releases/download/v2.0.0/VektorLog-v2.0.0-debug.apk"
                }
              ]
            }
        """.trimIndent()

        val parsed = UpdateEvaluator.parseGitHubApiRelease(
            appSpec = SuiteCatalog.vektorLog,
            rawJson = apiJson,
            channelPreference = BuildChannelPreference.AUTO
        )
        assertNotNull(parsed)
        assertEquals("v2.0.0", parsed!!.tag)
        assertEquals(2L, parsed.versionCode)
        assertEquals("e93ab7d", parsed.commitSha)
        assertEquals("aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", parsed.sha256)
        assertEquals("com.vektorlog.gps.debug", parsed.applicationId)
        assertTrue(parsed.isDebugApk)
    }

    @Test
    fun parseGitHubApiReleasePrefersReleaseApkOverDebugWhenBothExist() {
        val apiJson = """
            {
              "tag_name": "v3.1.0",
              "body": "## VoltLog v3.1.0 (build 7)",
              "assets": [
                {
                  "name": "VoltLog-v3.1.0-debug.apk",
                  "size": 21000000,
                  "browser_download_url": "https://github.com/viktors1982/VoltLog/releases/download/v3.1.0/VoltLog-v3.1.0-debug.apk"
                },
                {
                  "name": "VoltLog-v3.1.0-release.apk",
                  "size": 7500000,
                  "browser_download_url": "https://github.com/viktors1982/VoltLog/releases/download/v3.1.0/VoltLog-v3.1.0-release.apk"
                }
              ]
            }
        """.trimIndent()

        val parsed = UpdateEvaluator.parseGitHubApiRelease(
            appSpec = SuiteCatalog.voltLog,
            rawJson = apiJson,
            channelPreference = BuildChannelPreference.AUTO
        )
        assertNotNull(parsed)
        assertEquals("release", parsed!!.buildType)
        assertEquals("com.voltlog.battery", parsed.applicationId)
    }

    @Test
    fun evaluateDetectsUpdateByVersionCode() {
        val installed = sampleInstalled(pkg = "com.voltlog.battery", code = 6, name = "3.0.0")
        val remote = sampleRemote(pkg = "com.voltlog.battery", code = 7, name = "3.0.1")

        val eval = UpdateEvaluator.evaluate(installed, remote, null, detectSameVersionRebuilds = true)
        assertEquals(UpdateStatus.UPDATE_AVAILABLE, eval.status)
    }

    @Test
    fun evaluateDetectsChannelSwitchBetweenDebugAndRelease() {
        val installed = sampleInstalled(pkg = "com.voltlog.battery.debug", code = 6, name = "3.0.0-debug", isDebug = true)
        val remote = sampleRemote(pkg = "com.voltlog.battery", code = 7, name = "3.1.0", buildType = "release")

        val eval = UpdateEvaluator.evaluate(installed, remote, null, detectSameVersionRebuilds = true)
        assertEquals(UpdateStatus.CHANNEL_SWITCH_REQUIRED, eval.status)
    }

    @Test
    fun evaluateDetectsSameVersionRebuildWhenShaChanges() {
        val installed = sampleInstalled(pkg = "com.vektorlog.gps", code = 2, name = "2.0.0")
        val remote = sampleRemote(
            pkg = "com.vektorlog.gps",
            code = 2,
            name = "2.0.0",
            sha = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb",
            commit = "1112223"
        )
        val tracked = TrackedInstallRecord(
            packageId = "com.vektorlog.gps",
            versionCode = 2,
            sha256 = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
            commitSha = "9998887",
            installedAtEpochMs = 1_700_000_000_000L
        )

        val evalOn = UpdateEvaluator.evaluate(installed, remote, tracked, detectSameVersionRebuilds = true)
        assertEquals(UpdateStatus.REBUILD_AVAILABLE, evalOn.status)

        val evalOff = UpdateEvaluator.evaluate(installed, remote, tracked, detectSameVersionRebuilds = false)
        assertEquals(UpdateStatus.UP_TO_DATE, evalOff.status)
    }

    @Test
    fun evaluateReturnsUpToDateWhenTrackedShaMatches() {
        val sha = "cccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccc"
        val installed = sampleInstalled(pkg = "com.wicelllog.analyzer", code = 4, name = "3.0.1", lastUpdateMs = 1_000L)
        val remote = sampleRemote(
            pkg = "com.wicelllog.analyzer",
            code = 4,
            name = "3.0.1",
            sha = sha,
            publishedAtMs = 999_999_999L
        )
        val tracked = TrackedInstallRecord(
            packageId = "com.wicelllog.analyzer",
            versionCode = 4,
            sha256 = sha,
            commitSha = "abc1234",
            installedAtEpochMs = 1_000L
        )

        val eval = UpdateEvaluator.evaluate(installed, remote, tracked, detectSameVersionRebuilds = true)
        assertEquals(UpdateStatus.UP_TO_DATE, eval.status)
    }

    @Test
    fun catalogMatchesBothReleaseAndDebugPackages() {
        assertEquals(SuiteCatalog.voltLog, SuiteCatalog.findByPackageId("com.voltlog.battery"))
        assertEquals(SuiteCatalog.voltLog, SuiteCatalog.findByPackageId("com.voltlog.battery.debug"))
        assertEquals(SuiteCatalog.wiCellLog, SuiteCatalog.findByPackageId("com.wicelllog.analyzer.debug"))
        assertEquals(SuiteCatalog.vektorLog, SuiteCatalog.findByPackageId("com.vektorlog.gps"))
        assertEquals(SuiteCatalog.flightLog, SuiteCatalog.findByPackageId("com.flightlog.aviation"))
        assertEquals(SuiteCatalog.flightLog, SuiteCatalog.findByPackageId("com.flightlog.aviation.debug"))
        assertEquals(SuiteCatalog.vitalLog, SuiteCatalog.findByPackageId("com.vitallog.health"))
        assertEquals(SuiteCatalog.vitalLog, SuiteCatalog.findByPackageId("com.vitallog.health.debug"))
        assertNull(SuiteCatalog.findByPackageId("com.unknown.app"))
    }

    @Test
    fun parseVitalLogUpdateJsonAndReleaseContract() {
        val json = """
            {
              "appId": "vitallog",
              "applicationId": "com.vitallog.health",
              "releasePackageId": "com.vitallog.health",
              "debugPackageId": "com.vitallog.health.debug",
              "tag": "v1.0.0",
              "versionName": "1.0.0",
              "versionCode": 1,
              "minSdk": 26,
              "buildType": "release",
              "apkName": "VitalLog-v1.0.0-release.apk",
              "apkUrl": "https://github.com/viktors1982/VitalLog/releases/download/v1.0.0/VitalLog-v1.0.0-release.apk",
              "apkSizeBytes": 3100000,
              "sha256": "fedcba9876543210fedcba9876543210fedcba9876543210fedcba9876543210",
              "commit": "abc1234",
              "publishedAt": "2026-12-18T17:00:00Z",
              "releaseNotes": "Signed minified Release APK (0 INTERNET)"
            }
        """.trimIndent()

        val parsed = UpdateEvaluator.parseUpdateJson(SuiteCatalog.vitalLog, json)
        assertEquals(SuiteCatalog.vitalLog.id, parsed.appId)
        assertEquals("com.vitallog.health", parsed.applicationId)
        assertEquals("v1.0.0", parsed.tag)
        assertEquals(1L, parsed.versionCode)
        assertFalse(parsed.isDebugApk)
        assertEquals("https://github.com/viktors1982/VitalLog/releases/latest/download/update.json", SuiteCatalog.vitalLog.updateJsonUrl)
    }

    private fun sampleInstalled(
        pkg: String,
        code: Long,
        name: String,
        isDebug: Boolean = false,
        lastUpdateMs: Long = 1_700_000_000_000L
    ) = InstalledPackageState(
        packageId = pkg,
        versionCode = code,
        versionName = name,
        lastUpdateTimeMs = lastUpdateMs,
        installerPackageName = "com.loghub.suite",
        isDebugVariant = isDebug,
        signingCertSha256 = "deadbeef",
        canSilentUpdate = true
    )

    private fun sampleRemote(
        pkg: String,
        code: Long?,
        name: String,
        buildType: String = "release",
        sha: String? = null,
        commit: String? = null,
        publishedAtMs: Long? = 1_700_000_000_000L
    ) = RemoteReleaseInfo(
        appId = SuiteCatalog.voltLog.id,
        tag = "v$name",
        versionName = name,
        versionCode = code,
        buildType = buildType,
        applicationId = pkg,
        apkName = "App-v$name-$buildType.apk",
        apkUrl = "https://github.com/viktors1982/VoltLog/releases/download/v$name/App-v$name-$buildType.apk",
        apkSizeBytes = 10_000_000L,
        sha256 = sha,
        commitSha = commit,
        publishedAtIso = null,
        publishedAtEpochMs = publishedAtMs,
        releaseNotes = "",
        source = ReleaseMetadataSource.UPDATE_JSON
    )
}
