package com.loghub.suite.data.remote

import com.loghub.suite.BuildConfig
import com.loghub.suite.data.model.BuildChannelPreference
import com.loghub.suite.data.model.RemoteReleaseInfo
import com.loghub.suite.data.model.SuiteAppSpec
import com.loghub.suite.domain.UpdateEvaluator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.security.MessageDigest

data class DownloadedApkResult(
    val file: File,
    val sha256: String,
    val sizeBytes: Long
)

class HttpStatusException(
    val statusCode: Int,
    val url: String,
    message: String = "HTTP $statusCode for $url",
    val wasRedirected: Boolean = false
) : IOException(message)

class NoReleasePublishedException(
    val appName: String
) : IOException("No release published yet for $appName")

class GitHubReleaseClient internal constructor(
    private val customLatestReleaseProbe: ((latestUrl: String) -> Boolean?)? = null,
    private val customApkDownloader: (suspend (
        urlString: String,
        targetFile: File,
        expectedSha256: String?,
        fallbackTotalBytes: Long,
        onProgress: (progress: Float, downloadedBytes: Long, totalBytes: Long) -> Unit
    ) -> DownloadedApkResult)? = null,
    private val customTextFetcher: ((urlString: String, accept: String, githubToken: String) -> String)? = null
) {

    constructor() : this(
        customLatestReleaseProbe = null,
        customApkDownloader = null,
        customTextFetcher = null
    )

    private data class OpenedConnection(
        val connection: HttpURLConnection,
        val wasRedirected: Boolean
    )

    private companion object {
        const val CONNECT_TIMEOUT_MS = 12_000
        const val READ_TIMEOUT_MS = 25_000
        const val MAX_REDIRECTS = 6
        const val BUFFER_SIZE = 32 * 1024
        val USER_AGENT = "LogHub-Android/${BuildConfig.VERSION_NAME}"
    }

    suspend fun fetchLatestRelease(
        appSpec: SuiteAppSpec,
        channelPreference: BuildChannelPreference,
        installedIsDebug: Boolean?,
        githubToken: String
    ): Result<RemoteReleaseInfo> = withContext(Dispatchers.IO) {
        runCatching {
            // 1. Primary path: direct update.json asset (no GitHub REST API rate limit!)
            val updateJsonResult = runCatching {
                val jsonText = performTextFetch(
                    urlString = appSpec.updateJsonUrl,
                    accept = "application/json",
                    githubToken = ""
                )
                UpdateEvaluator.parseUpdateJson(appSpec, jsonText)
            }.onFailure { err ->
                if (err is CancellationException) throw err
            }
            val parsedDirect = updateJsonResult.getOrNull()
            if (parsedDirect != null &&
                (channelPreference == BuildChannelPreference.AUTO ||
                    matchesPreferredChannel(parsedDirect, channelPreference))
            ) {
                return@runCatching parsedDirect
            }

            // 1b. If update.json returned an unredirected HTTP 404, verify via non-API
            //     /releases/latest HEAD probe whether any release exists before spending
            //     rate-limited api.github.com quota on brand-new repos.
            val updateJsonFailure = updateJsonResult.exceptionOrNull()
            if (parsedDirect == null &&
                updateJsonFailure is HttpStatusException &&
                updateJsonFailure.statusCode == 404 &&
                !updateJsonFailure.wasRedirected
            ) {
                val hasPublishedRelease = probeHasPublishedRelease(appSpec)
                if (hasPublishedRelease == false) {
                    throw NoReleasePublishedException(appSpec.displayName)
                }
            }

            // 2. Fallback path: GitHub Releases API (supports repos before update.json is published
            //    or selecting an explicit debug/release channel asset when both exist in a release)
            val apiResult = runCatching {
                val apiText = performTextFetch(
                    urlString = appSpec.latestReleaseApiUrl,
                    accept = "application/vnd.github+json",
                    githubToken = githubToken
                )
                UpdateEvaluator.parseGitHubApiRelease(
                    appSpec = appSpec,
                    rawJson = apiText,
                    channelPreference = channelPreference,
                    installedIsDebug = installedIsDebug
                )
            }.onFailure { err ->
                if (err is CancellationException) throw err
            }

            val apiFailure = apiResult.exceptionOrNull()
            if (apiFailure != null) {
                if (parsedDirect != null) {
                    return@runCatching parsedDirect
                }
                if (apiFailure is HttpStatusException && apiFailure.statusCode == 404) {
                    throw NoReleasePublishedException(appSpec.displayName)
                }
                throw apiFailure
            }

            val apiParsed = apiResult.getOrNull()
            if (apiParsed != null) {
                // Keep richer update.json metadata (SHA-256, versionCode) if API didn't match the override either
                if (parsedDirect != null && !matchesPreferredChannel(apiParsed, channelPreference)) {
                    return@runCatching parsedDirect
                }
                return@runCatching apiParsed
            }

            parsedDirect ?: throw IOException(
                "No installable APK found in latest GitHub Release for ${appSpec.displayName}"
            )
        }.onFailure { err ->
            if (err is CancellationException) throw err
        }
    }

    private fun matchesPreferredChannel(
        info: RemoteReleaseInfo,
        pref: BuildChannelPreference
    ): Boolean = when (pref) {
        BuildChannelPreference.AUTO -> true
        BuildChannelPreference.RELEASE -> !info.isDebugApk
        BuildChannelPreference.DEBUG -> info.isDebugApk
    }

    suspend fun downloadApk(
        urlString: String,
        targetFile: File,
        expectedSha256: String?,
        fallbackTotalBytes: Long,
        onProgress: (progress: Float, downloadedBytes: Long, totalBytes: Long) -> Unit
    ): Result<DownloadedApkResult> = withContext(Dispatchers.IO) {
        runCatching {
            require(UpdateEvaluator.isTrustedDownloadUrl(urlString)) {
                "Blocked untrusted APK download host"
            }

            customApkDownloader?.let { downloader ->
                return@runCatching downloader(
                    urlString,
                    targetFile,
                    expectedSha256,
                    fallbackTotalBytes,
                    onProgress
                )
            }

            targetFile.parentFile?.mkdirs()
            val partFile = File(targetFile.parentFile, "${targetFile.name}.part")
            if (partFile.exists()) partFile.delete()

            val opened = openConnectionFollowingRedirects(
                urlString = urlString,
                accept = "application/octet-stream",
                githubToken = ""
            )
            val conn = opened.connection
            var finalized = false
            try {
                val code = conn.responseCode
                if (code !in 200..299) {
                    throw HttpStatusException(
                        statusCode = code,
                        url = urlString,
                        message = "HTTP $code while downloading APK",
                        wasRedirected = opened.wasRedirected
                    )
                }

                val headerLength = conn.contentLengthLong
                val totalBytes = when {
                    headerLength > 0L -> headerLength
                    fallbackTotalBytes > 0L -> fallbackTotalBytes
                    else -> -1L
                }

                val digest = MessageDigest.getInstance("SHA-256")
                var downloaded = 0L
                var lastReportMs = 0L

                conn.inputStream.use { input ->
                    FileOutputStream(partFile).use { output ->
                        val buffer = ByteArray(BUFFER_SIZE)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                            digest.update(buffer, 0, read)
                            downloaded += read

                            val now = System.currentTimeMillis()
                            if (now - lastReportMs >= 80L || (totalBytes > 0L && downloaded >= totalBytes)) {
                                lastReportMs = now
                                val fraction = if (totalBytes > 0L) {
                                    (downloaded.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                                } else {
                                    0f
                                }
                                onProgress(fraction, downloaded, totalBytes)
                            }
                        }
                        output.fd.sync()
                    }
                }

                val actualSha256 = digest.digest().joinToString("") { "%02x".format(it) }
                if (!expectedSha256.isNullOrBlank() && !actualSha256.equals(expectedSha256, ignoreCase = true)) {
                    throw SecurityException(
                        "SHA-256 mismatch: expected ${expectedSha256.take(12)}..., got ${actualSha256.take(12)}..."
                    )
                }

                if (targetFile.exists()) targetFile.delete()
                if (!partFile.renameTo(targetFile)) {
                    partFile.copyTo(targetFile, overwrite = true)
                    partFile.delete()
                }
                finalized = true

                onProgress(1f, downloaded, if (totalBytes > 0L) totalBytes else downloaded)
                DownloadedApkResult(
                    file = targetFile,
                    sha256 = actualSha256,
                    sizeBytes = downloaded
                )
            } finally {
                conn.disconnect()
                if (!finalized) {
                    runCatching { partFile.delete() }
                }
            }
        }.onFailure { err ->
            if (err is CancellationException) throw err
        }
    }

    private fun probeHasPublishedRelease(appSpec: SuiteAppSpec): Boolean? {
        val latestUrl = "${appSpec.releasesPageUrl}/latest"
        customLatestReleaseProbe?.let { return it.invoke(latestUrl) }
        if (customTextFetcher != null) return null

        return runCatching {
            val conn = (URL(latestUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                requestMethod = "HEAD"
                setRequestProperty("User-Agent", USER_AGENT)
            }
            try {
                val status = conn.responseCode
                when {
                    status == 404 -> false
                    status in 301..308 && status != 304 -> {
                        val location = conn.getHeaderField("Location").orEmpty()
                        if (location.isBlank()) {
                            null
                        } else {
                            val resolved = URL(URL(latestUrl), location).toString()
                            val path = URI(resolved).path.orEmpty().trimEnd('/')
                            when {
                                path.contains("/releases/tag/") -> true
                                path.endsWith("/releases") -> false
                                else -> null
                            }
                        }
                    }
                    else -> null
                }
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
    }

    private fun performTextFetch(
        urlString: String,
        accept: String,
        githubToken: String
    ): String = customTextFetcher?.invoke(urlString, accept, githubToken)
        ?: fetchText(urlString, accept, githubToken)

    private fun fetchText(
        urlString: String,
        accept: String,
        githubToken: String
    ): String {
        val opened = openConnectionFollowingRedirects(urlString, accept, githubToken)
        val conn = opened.connection
        try {
            val code = conn.responseCode
            if (code == 403 && conn.getHeaderField("X-RateLimit-Remaining") == "0") {
                throw HttpStatusException(
                    statusCode = 403,
                    url = urlString,
                    message = "GitHub API rate limit exceeded (HTTP 403). Add an optional token in Settings or publish update.json.",
                    wasRedirected = opened.wasRedirected
                )
            }
            if (code !in 200..299) {
                throw HttpStatusException(
                    statusCode = code,
                    url = urlString,
                    wasRedirected = opened.wasRedirected
                )
            }
            return conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private fun openConnectionFollowingRedirects(
        urlString: String,
        accept: String,
        githubToken: String
    ): OpenedConnection {
        var currentUrl = urlString
        var redirects = 0
        while (redirects <= MAX_REDIRECTS) {
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                requestMethod = "GET"
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Accept", accept)
                if (githubToken.isNotBlank() && UpdateEvaluator.isTrustedApiUrl(currentUrl)) {
                    setRequestProperty("Authorization", "Bearer $githubToken")
                }
            }
            val status = conn.responseCode
            if (status in 301..308 && status != 304) {
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (location.isNullOrBlank()) {
                    throw IOException("Redirect ($status) without Location header")
                }
                val resolved = URL(URL(currentUrl), location).toString()
                if (!UpdateEvaluator.isTrustedDownloadUrl(resolved) && !UpdateEvaluator.isTrustedApiUrl(resolved)) {
                    throw SecurityException("Blocked redirect to untrusted host")
                }
                currentUrl = resolved
                redirects++
            } else {
                return OpenedConnection(conn, wasRedirected = redirects > 0)
            }
        }
        throw IOException("Too many HTTP redirects")
    }
}
