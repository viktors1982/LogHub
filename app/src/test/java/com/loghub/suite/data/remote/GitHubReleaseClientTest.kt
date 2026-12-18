package com.loghub.suite.data.remote

import com.loghub.suite.data.catalog.SuiteCatalog
import com.loghub.suite.data.model.BuildChannelPreference
import com.loghub.suite.data.model.ReleaseMetadataSource
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GitHubReleaseClientTest {

    private val sampleReleaseUpdateJson = """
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
          "releaseNotes": "Signed release"
        }
    """.trimIndent()

    private val sampleDebugUpdateJson = """
        {
          "appId": "voltlog",
          "applicationId": "com.voltlog.battery.debug",
          "tag": "v3.1.0",
          "versionName": "3.1.0",
          "versionCode": 7,
          "buildType": "debug",
          "apkName": "VoltLog-v3.1.0-debug.apk",
          "apkUrl": "https://github.com/viktors1982/VoltLog/releases/download/v3.1.0/VoltLog-v3.1.0-debug.apk",
          "apkSizeBytes": 21000000,
          "sha256": "abcdef0123456789abcdef0123456789abcdef0123456789abcdef0123456789",
          "commit": "e987e81",
          "publishedAt": "2026-12-18T12:30:00Z",
          "releaseNotes": "Debug build"
        }
    """.trimIndent()

    private val dualAssetApiJson = """
        {
          "tag_name": "v3.1.0",
          "published_at": "2026-12-18T12:30:00Z",
          "body": "## VoltLog v3.1.0 (build 7)",
          "assets": [
            {
              "name": "VoltLog-v3.1.0-release.apk",
              "size": 8421000,
              "browser_download_url": "https://github.com/viktors1982/VoltLog/releases/download/v3.1.0/VoltLog-v3.1.0-release.apk"
            },
            {
              "name": "VoltLog-v3.1.0-debug.apk",
              "size": 21000000,
              "browser_download_url": "https://github.com/viktors1982/VoltLog/releases/download/v3.1.0/VoltLog-v3.1.0-debug.apk"
            }
          ]
        }
    """.trimIndent()

    @Test
    fun autoChannelNeverHitsApiWhenUpdateJsonSucceeds() = runTest {
        val requestedUrls = mutableListOf<String>()
        val client = GitHubReleaseClient { url, _, _ ->
            requestedUrls.add(url)
            if (url == SuiteCatalog.voltLog.updateJsonUrl) {
                sampleReleaseUpdateJson
            } else {
                throw AssertionError("GitHub API should not be called when update.json succeeded in AUTO mode: $url")
            }
        }

        // Even when installedIsDebug=true, AUTO mode uses update.json without hitting rate-limited API
        val result = client.fetchLatestRelease(
            appSpec = SuiteCatalog.voltLog,
            channelPreference = BuildChannelPreference.AUTO,
            installedIsDebug = true,
            githubToken = ""
        )

        assertTrue(result.isSuccess)
        val info = result.getOrThrow()
        assertEquals(ReleaseMetadataSource.UPDATE_JSON, info.source)
        assertEquals("v3.1.0", info.tag)
        assertEquals(listOf(SuiteCatalog.voltLog.updateJsonUrl), requestedUrls)
    }

    @Test
    fun http404FromApiReturnsNoReleasePublishedException() = runTest {
        val client = GitHubReleaseClient { url, _, _ ->
            throw HttpStatusException(404, url)
        }

        val result = client.fetchLatestRelease(
            appSpec = SuiteCatalog.macroLog,
            channelPreference = BuildChannelPreference.AUTO,
            installedIsDebug = null,
            githubToken = ""
        )

        assertTrue(result.isFailure)
        val err = result.exceptionOrNull()
        assertTrue("Expected NoReleasePublishedException, got $err", err is NoReleasePublishedException)
        assertEquals("MacroLog", (err as NoReleasePublishedException).appName)
    }

    @Test
    fun explicitChannelMismatchFallsBackToApiAndSurvivesRateLimit() = runTest {
        val apiSuccessClient = GitHubReleaseClient { url, _, _ ->
            when (url) {
                SuiteCatalog.voltLog.updateJsonUrl -> sampleDebugUpdateJson
                SuiteCatalog.voltLog.latestReleaseApiUrl -> dualAssetApiJson
                else -> throw HttpStatusException(404, url)
            }
        }
        val upgraded = apiSuccessClient.fetchLatestRelease(
            appSpec = SuiteCatalog.voltLog,
            channelPreference = BuildChannelPreference.RELEASE,
            installedIsDebug = true,
            githubToken = ""
        )
        assertTrue(upgraded.isSuccess)
        assertEquals(ReleaseMetadataSource.GITHUB_API, upgraded.getOrThrow().source)
        assertFalse(upgraded.getOrThrow().isDebugApk)

        // If API is rate-limited (403), keep the valid update.json result instead of failing
        val apiRateLimitedClient = GitHubReleaseClient { url, _, _ ->
            when (url) {
                SuiteCatalog.voltLog.updateJsonUrl -> sampleDebugUpdateJson
                SuiteCatalog.voltLog.latestReleaseApiUrl ->
                    throw HttpStatusException(403, url, "GitHub API rate limit exceeded")
                else -> throw HttpStatusException(404, url)
            }
        }
        val graceful = apiRateLimitedClient.fetchLatestRelease(
            appSpec = SuiteCatalog.voltLog,
            channelPreference = BuildChannelPreference.RELEASE,
            installedIsDebug = true,
            githubToken = ""
        )
        assertTrue(graceful.isSuccess)
        assertEquals(ReleaseMetadataSource.UPDATE_JSON, graceful.getOrThrow().source)
        assertTrue(graceful.getOrThrow().isDebugApk)
    }

    @Test
    fun apiFallbackSelectsMatchingVariantInAutoModeWhenUpdateJsonMissing() = runTest {
        val client = GitHubReleaseClient { url, _, _ ->
            when (url) {
                SuiteCatalog.voltLog.updateJsonUrl -> throw HttpStatusException(404, url)
                SuiteCatalog.voltLog.latestReleaseApiUrl -> dualAssetApiJson
                else -> throw HttpStatusException(404, url)
            }
        }

        val debugResult = client.fetchLatestRelease(
            appSpec = SuiteCatalog.voltLog,
            channelPreference = BuildChannelPreference.AUTO,
            installedIsDebug = true,
            githubToken = ""
        )
        assertTrue(debugResult.isSuccess)
        assertTrue(debugResult.getOrThrow().isDebugApk)

        val releaseResult = client.fetchLatestRelease(
            appSpec = SuiteCatalog.voltLog,
            channelPreference = BuildChannelPreference.AUTO,
            installedIsDebug = false,
            githubToken = ""
        )
        assertTrue(releaseResult.isSuccess)
        assertFalse(releaseResult.getOrThrow().isDebugApk)
    }

    @Test
    fun apiRateLimitWithoutUpdateJsonPropagatesHttp403NotNoRelease() = runTest {
        val client = GitHubReleaseClient { url, _, _ ->
            when (url) {
                SuiteCatalog.orbitLog.updateJsonUrl -> throw HttpStatusException(404, url)
                SuiteCatalog.orbitLog.latestReleaseApiUrl ->
                    throw HttpStatusException(403, url, "Rate limit exceeded")
                else -> throw HttpStatusException(404, url)
            }
        }

        val result = client.fetchLatestRelease(
            appSpec = SuiteCatalog.orbitLog,
            channelPreference = BuildChannelPreference.AUTO,
            installedIsDebug = null,
            githubToken = ""
        )

        assertTrue(result.isFailure)
        val err = result.exceptionOrNull()
        assertFalse(err is NoReleasePublishedException)
        assertTrue(err is HttpStatusException)
        assertEquals(403, (err as HttpStatusException).statusCode)
    }
}
