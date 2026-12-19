package com.loghub.suite.domain

import com.loghub.suite.data.catalog.SuiteCatalog
import com.loghub.suite.data.model.BuildChannelPreference
import com.loghub.suite.data.model.InstalledPackageState
import com.loghub.suite.data.model.ReleaseMetadataSource
import com.loghub.suite.data.model.RemoteReleaseInfo
import com.loghub.suite.data.model.SuiteAppId
import com.loghub.suite.data.model.SuiteAppUiModel
import com.loghub.suite.data.model.SuiteCategory
import com.loghub.suite.data.model.TrackedInstallRecord
import com.loghub.suite.data.model.UpdateEvaluation
import com.loghub.suite.data.model.UpdateStatus
import com.loghub.suite.ui.SuiteFilter
import com.loghub.suite.ui.filterSuiteApps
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
        assertTrue(UpdateEvaluator.isTrustedDownloadUrl("https://release-assets.githubusercontent.com/abc/app.apk"))
        assertFalse(UpdateEvaluator.isTrustedDownloadUrl("http://github.com/viktors1982/VoltLog/releases/download/v3.0.0/a.apk"))
        assertFalse(UpdateEvaluator.isTrustedDownloadUrl("https://evil.example.com/VoltLog.apk"))
        // Spoofing vectors: query/fragment/userinfo/bare leading dot/suffix-hijack
        assertFalse(UpdateEvaluator.isTrustedDownloadUrl("https://evil.com?.githubusercontent.com"))
        assertFalse(UpdateEvaluator.isTrustedDownloadUrl("https://evil.com#.githubusercontent.com"))
        assertFalse(UpdateEvaluator.isTrustedDownloadUrl("https://github.com@evil.com/VoltLog.apk"))
        assertFalse(UpdateEvaluator.isTrustedDownloadUrl("https://evil.com@github.com/VoltLog.apk"))
        assertFalse(UpdateEvaluator.isTrustedDownloadUrl("https://.githubusercontent.com/VoltLog.apk"))
        assertFalse(UpdateEvaluator.isTrustedDownloadUrl("https://objects.githubusercontent.com.evil.com/VoltLog.apk"))

        assertTrue(UpdateEvaluator.isTrustedApiUrl("https://api.github.com/repos/viktors1982/VoltLog/releases/latest"))
        assertFalse(UpdateEvaluator.isTrustedApiUrl("http://api.github.com/repos/viktors1982/VoltLog/releases/latest"))
        assertFalse(UpdateEvaluator.isTrustedApiUrl("https://api.github.com@evil.com/repos/viktors1982/VoltLog/releases/latest"))
        assertFalse(UpdateEvaluator.isTrustedApiUrl("https://evil.com/api.github.com"))
    }

    @Test
    fun sanitizeFileNameSegmentPreventsTraversalAndSlashes() {
        assertEquals("v1.3.0", UpdateEvaluator.sanitizeFileNameSegment("v1.3.0"))
        assertEquals("android_v1.3.0", UpdateEvaluator.sanitizeFileNameSegment("android/v1.3.0"))
        assertEquals(".._.._evil", UpdateEvaluator.sanitizeFileNameSegment("../../evil"))
        assertEquals("latest", UpdateEvaluator.sanitizeFileNameSegment("///"))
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

    @Test
    fun parseGitHubApiReleaseAutoPrefersDebugWhenDebugInstalledAndReleaseOtherwise() {
        val dualAssetApiJson = """
            {
              "tag_name": "v3.2.0",
              "body": "## VoltLog v3.2.0 (build 8)",
              "assets": [
                {
                  "name": "VoltLog-v3.2.0-release.apk",
                  "size": 7500000,
                  "browser_download_url": "https://github.com/viktors1982/VoltLog/releases/download/v3.2.0/VoltLog-v3.2.0-release.apk"
                },
                {
                  "name": "VoltLog-v3.2.0-debug.apk",
                  "size": 21000000,
                  "browser_download_url": "https://github.com/viktors1982/VoltLog/releases/download/v3.2.0/VoltLog-v3.2.0-debug.apk"
                }
              ]
            }
        """.trimIndent()

        val forDebugInstalled = UpdateEvaluator.parseGitHubApiRelease(
            appSpec = SuiteCatalog.voltLog,
            rawJson = dualAssetApiJson,
            channelPreference = BuildChannelPreference.AUTO,
            installedIsDebug = true
        )
        assertNotNull(forDebugInstalled)
        assertEquals("debug", forDebugInstalled!!.buildType)
        assertEquals("com.voltlog.battery.debug", forDebugInstalled.applicationId)
        assertTrue(forDebugInstalled.isDebugApk)

        val forReleaseInstalled = UpdateEvaluator.parseGitHubApiRelease(
            appSpec = SuiteCatalog.voltLog,
            rawJson = dualAssetApiJson,
            channelPreference = BuildChannelPreference.AUTO,
            installedIsDebug = false
        )
        assertNotNull(forReleaseInstalled)
        assertEquals("release", forReleaseInstalled!!.buildType)
        assertEquals("com.voltlog.battery", forReleaseInstalled.applicationId)
        assertFalse(forReleaseInstalled.isDebugApk)

        val forNotInstalled = UpdateEvaluator.parseGitHubApiRelease(
            appSpec = SuiteCatalog.voltLog,
            rawJson = dualAssetApiJson,
            channelPreference = BuildChannelPreference.AUTO,
            installedIsDebug = null
        )
        assertNotNull(forNotInstalled)
        assertEquals("release", forNotInstalled!!.buildType)
        assertEquals("com.voltlog.battery", forNotInstalled.applicationId)
    }

    @Test
    fun parseGitHubApiReleaseAutoFallsBackToReleaseWhenOnlyReleaseExistsForDebugInstall() {
        val releaseOnlyApiJson = """
            {
              "tag_name": "v1.0.0",
              "body": "## MacroLog v1.0.0 (build 1)",
              "assets": [
                {
                  "name": "MacroLog-v1.0.0-release.apk",
                  "size": 5200000,
                  "browser_download_url": "https://github.com/viktors1982/MacroLog/releases/download/v1.0.0/MacroLog-v1.0.0-release.apk"
                }
              ]
            }
        """.trimIndent()

        val parsed = UpdateEvaluator.parseGitHubApiRelease(
            appSpec = SuiteCatalog.macroLog,
            rawJson = releaseOnlyApiJson,
            channelPreference = BuildChannelPreference.AUTO,
            installedIsDebug = true
        )
        assertNotNull(parsed)
        assertEquals("release", parsed!!.buildType)
        assertEquals("com.macrolog.nutrition", parsed.applicationId)
    }

    @Test
    fun evaluateReturnsNoReleaseYetWhenRepoHasNoPublishedRelease() {
        val uninstalledEval = UpdateEvaluator.evaluate(
            installed = null,
            remote = null,
            trackedInstall = null,
            detectSameVersionRebuilds = true,
            noReleasePublished = true
        )
        assertEquals(UpdateStatus.NO_RELEASE_YET, uninstalledEval.status)

        val sideloadedEval = UpdateEvaluator.evaluate(
            installed = sampleInstalled(pkg = "com.macrolog.nutrition", code = 1, name = "1.0.0"),
            remote = null,
            trackedInstall = null,
            detectSameVersionRebuilds = true,
            noReleasePublished = true
        )
        assertEquals(UpdateStatus.NO_RELEASE_YET, sideloadedEval.status)

        // When a remote release IS present, noReleasePublished=true must not mask it
        val releasedEval = UpdateEvaluator.evaluate(
            installed = null,
            remote = sampleRemote(pkg = "com.macrolog.nutrition", code = 1, name = "1.0.0"),
            trackedInstall = null,
            detectSameVersionRebuilds = true,
            noReleasePublished = true
        )
        assertEquals(UpdateStatus.NOT_INSTALLED, releasedEval.status)
    }

    @Test
    fun catalogIntegrityForAll12AppsAndLatviaLogMetadata() {
        assertEquals(12, SuiteAppId.entries.size)
        assertEquals(12, SuiteCatalog.allApps.size)
        assertEquals(11, SuiteCatalog.managedApps.size)
        assertEquals(1, SuiteCatalog.allApps.count { it.isSelf })
        assertTrue(SuiteCatalog.managedApps.none { it.isSelf })

        // Uniqueness checks across all 12 apps
        assertEquals(12, SuiteCatalog.allApps.map { it.id }.toSet().size)
        assertEquals(12, SuiteCatalog.allApps.map { it.id.key.lowercase() }.toSet().size)
        assertEquals(12, SuiteCatalog.allApps.map { it.displayName }.toSet().size)
        assertEquals(12, SuiteCatalog.allApps.map { it.releasePackageId }.toSet().size)
        assertEquals(12, SuiteCatalog.allApps.map { it.debugPackageId }.toSet().size)
        assertEquals(12, SuiteCatalog.allApps.map { it.githubRepo }.toSet().size)

        SuiteAppId.entries.forEach { id ->
            val spec = SuiteCatalog.findById(id)
            assertEquals(id, spec.id)
            assertEquals("viktors1982", spec.githubOwner)
            assertEquals("${spec.releasePackageId}.debug", spec.debugPackageId)
            assertEquals(spec, SuiteCatalog.findByPackageId(spec.releasePackageId))
            assertEquals(spec, SuiteCatalog.findByPackageId(spec.debugPackageId))
        }

        // Exact Wave 2 specs verification
        assertEquals("com.macrolog.nutrition", SuiteCatalog.macroLog.releasePackageId)
        assertEquals("MacroLog", SuiteCatalog.macroLog.githubRepo)
        assertEquals(0xFFFB7185L, SuiteCatalog.macroLog.accentColorHex)
        assertEquals(SuiteCategory.HEALTH_NUTRITION, SuiteCatalog.macroLog.category)
        assertTrue(SuiteCatalog.macroLog.isZeroInternet)

        assertEquals("com.ledgerlog.finance", SuiteCatalog.ledgerLog.releasePackageId)
        assertEquals("LedgerLog", SuiteCatalog.ledgerLog.githubRepo)
        assertEquals(0xFFF43F5EL, SuiteCatalog.ledgerLog.accentColorHex)
        assertEquals(SuiteCategory.FINANCE_HOME, SuiteCatalog.ledgerLog.category)
        assertTrue(SuiteCatalog.ledgerLog.isZeroInternet)

        assertEquals("com.soniclog.acoustics", SuiteCatalog.sonicLog.releasePackageId)
        assertEquals("SonicLog", SuiteCatalog.sonicLog.githubRepo)
        assertEquals(0xFFEC4899L, SuiteCatalog.sonicLog.accentColorHex)
        assertEquals(SuiteCategory.ACOUSTICS_SCIENCE, SuiteCatalog.sonicLog.category)
        assertTrue(SuiteCatalog.sonicLog.isZeroInternet)

        assertEquals("com.orbitlog.cosmos", SuiteCatalog.orbitLog.releasePackageId)
        assertEquals("OrbitLog", SuiteCatalog.orbitLog.githubRepo)
        assertEquals(0xFF818CF8L, SuiteCatalog.orbitLog.accentColorHex)
        assertEquals(SuiteCategory.ACOUSTICS_SCIENCE, SuiteCatalog.orbitLog.category)
        assertFalse(SuiteCatalog.orbitLog.isZeroInternet)

        assertEquals("com.gridlog.energy", SuiteCatalog.gridLog.releasePackageId)
        assertEquals("GridLog", SuiteCatalog.gridLog.githubRepo)
        assertEquals(0xFFF97316L, SuiteCatalog.gridLog.accentColorHex)
        assertEquals(SuiteCategory.SYSTEM_ENERGY, SuiteCatalog.gridLog.category)
        assertFalse(SuiteCatalog.gridLog.isZeroInternet)

        assertEquals("com.latvialog.heritage", SuiteCatalog.latviaLog.releasePackageId)
        assertEquals("LatviaLog", SuiteCatalog.latviaLog.githubRepo)
        assertEquals(0xFFDC4C5EL, SuiteCatalog.latviaLog.accentColorHex)
        assertEquals(SuiteCategory.CULTURE_HERITAGE, SuiteCatalog.latviaLog.category)
        assertTrue(SuiteCatalog.latviaLog.isZeroInternet)

        // Zero-internet flags across the full suite
        val zeroInternetIds = SuiteCatalog.allApps.filter { it.isZeroInternet }.map { it.id }.toSet()
        assertEquals(
            setOf(
                SuiteAppId.VOLTLOG,
                SuiteAppId.VITALLOG,
                SuiteAppId.MACROLOG,
                SuiteAppId.LEDGERLOG,
                SuiteAppId.SONICLOG,
                SuiteAppId.LATVIALOG
            ),
            zeroInternetIds
        )
    }

    @Test
    fun parseUpdateJsonParsesLatviaLogCiPayloadCleanly() {
        val latviaUpdateJson = """
            {
              "appId": "latvialog",
              "applicationId": "com.latvialog.heritage",
              "releasePackageId": "com.latvialog.heritage",
              "debugPackageId": "com.latvialog.heritage.debug",
              "tag": "v1.0.0",
              "versionName": "1.0.0",
              "versionCode": 1,
              "minSdk": 26,
              "buildType": "release",
              "apkName": "LatviaLog-v1.0.0-release.apk",
              "apkUrl": "https://github.com/viktors1982/LatviaLog/releases/download/v1.0.0/LatviaLog-v1.0.0-release.apk",
              "apkSizeBytes": 2621440,
              "sha256": "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
              "commit": "0deac3b",
              "publishedAt": "2026-12-19T09:00:00Z",
              "releaseNotes": "Signed minified Release APK (100% Offline, 0 INTERNET) — LatviaLog v1.0.0 (build 1, commit 0deac3b)"
            }
        """.trimIndent()

        val parsed = UpdateEvaluator.parseUpdateJson(SuiteCatalog.latviaLog, latviaUpdateJson)
        assertEquals(SuiteAppId.LATVIALOG, parsed.appId)
        assertEquals("com.latvialog.heritage", parsed.applicationId)
        assertEquals("v1.0.0", parsed.tag)
        assertEquals("1.0.0", parsed.versionName)
        assertEquals(1L, parsed.versionCode)
        assertEquals("release", parsed.buildType)
        assertFalse(parsed.isDebugApk)
        assertEquals("LatviaLog-v1.0.0-release.apk", parsed.apkName)
        assertEquals("0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef", parsed.sha256)
        assertEquals("0deac3b", parsed.commitSha)
    }

    @Test
    fun filterSuiteAppsPartitionsUpdatesInstalledAndAvailableAccurately() {
        val models = listOf(
            SuiteAppUiModel(
                spec = SuiteCatalog.voltLog,
                installed = sampleInstalled("com.voltlog.battery", 5, "2.0.0"),
                remote = sampleRemote("com.voltlog.battery", 6, "2.1.0"),
                evaluation = UpdateEvaluation(UpdateStatus.UPDATE_AVAILABLE, "update")
            ),
            SuiteAppUiModel(
                spec = SuiteCatalog.wiCellLog,
                installed = sampleInstalled("com.wicelllog.analyzer", 4, "3.0.0"),
                remote = sampleRemote("com.wicelllog.analyzer", 4, "3.0.0"),
                evaluation = UpdateEvaluation(UpdateStatus.REBUILD_AVAILABLE, "rebuild")
            ),
            SuiteAppUiModel(
                spec = SuiteCatalog.vitalLog,
                installed = sampleInstalled("com.vitallog.health", 1, "1.0.0"),
                remote = sampleRemote("com.vitallog.health", 1, "1.0.0"),
                evaluation = UpdateEvaluation(UpdateStatus.UP_TO_DATE, "up to date")
            ),
            SuiteAppUiModel(
                spec = SuiteCatalog.macroLog,
                installed = null,
                remote = null,
                evaluation = UpdateEvaluation(UpdateStatus.NO_RELEASE_YET, "coming soon")
            ),
            SuiteAppUiModel(
                spec = SuiteCatalog.gridLog,
                installed = null,
                remote = sampleRemote("com.gridlog.energy", 1, "1.0.0"),
                evaluation = UpdateEvaluation(UpdateStatus.NOT_INSTALLED, "available")
            )
        )

        assertEquals(5, filterSuiteApps(models, SuiteFilter.ALL).size)
        assertEquals(
            listOf(SuiteAppId.VOLTLOG, SuiteAppId.WICELLLOG),
            filterSuiteApps(models, SuiteFilter.UPDATES).map { it.spec.id }
        )
        assertEquals(
            listOf(SuiteAppId.VOLTLOG, SuiteAppId.WICELLLOG, SuiteAppId.VITALLOG),
            filterSuiteApps(models, SuiteFilter.INSTALLED).map { it.spec.id }
        )
        assertEquals(
            listOf(SuiteAppId.MACROLOG, SuiteAppId.GRIDLOG),
            filterSuiteApps(models, SuiteFilter.AVAILABLE).map { it.spec.id }
        )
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
