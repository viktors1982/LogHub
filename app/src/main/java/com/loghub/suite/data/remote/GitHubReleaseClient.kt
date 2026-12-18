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
    message: String = "HTTP $statusCode for $url"
) : IOException(message)

class NoReleasePublishedException(
    val appName: String
) : IOException("No release published yet for $appName")

class GitHubReleaseClient internal constructor(
    private val customTextFetcher: ((urlString: String, accept: String, githubToken: String) -> String)?
) {

    constructor() : this(customTextFetcher = null)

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

            apiResult.getOrNull() ?: parsedDirect ?: throw IOException(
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

            targetFile.parentFile?.mkdirs()
            val partFile = File(targetFile.parentFile, "${targetFile.name}.part")
            if (partFile.exists()) partFile.delete()

            val conn = openConnectionFollowingRedirects(
                urlString = urlString,
                accept = "application/octet-stream",
                githubToken = ""
            )
            try {
                val code = conn.responseCode
                if (code !in 200..299) {
                    throw IOException("HTTP $code while downloading APK")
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
                    partFile.delete()
                    throw SecurityException(
                        "SHA-256 mismatch: expected ${expectedSha256.take(12)}..., got ${actualSha256.take(12)}..."
                    )
                }

                if (targetFile.exists()) targetFile.delete()
                if (!partFile.renameTo(targetFile)) {
                    partFile.copyTo(targetFile, overwrite = true)
                    partFile.delete()
                }

                onProgress(1f, downloaded, if (totalBytes > 0L) totalBytes else downloaded)
                DownloadedApkResult(
                    file = targetFile,
                    sha256 = actualSha256,
                    sizeBytes = downloaded
                )
            } finally {
                conn.disconnect()
            }
        }.onFailure { err ->
            if (err is CancellationException) throw err
        }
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
        val conn = openConnectionFollowingRedirects(urlString, accept, githubToken)
        try {
            val code = conn.responseCode
            if (code == 403 && conn.getHeaderField("X-RateLimit-Remaining") == "0") {
                throw HttpStatusException(
                    statusCode = 403,
                    url = urlString,
                    message = "GitHub API rate limit exceeded (HTTP 403). Add an optional token in Settings or publish update.json."
                )
            }
            if (code !in 200..299) {
                throw HttpStatusException(code, urlString)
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
    ): HttpURLConnection {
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
                if (githubToken.isNotBlank() && currentUrl.startsWith("https://api.github.com/")) {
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
                if (!UpdateEvaluator.isTrustedDownloadUrl(resolved) && !resolved.startsWith("https://api.github.com/")) {
                    throw SecurityException("Blocked redirect to untrusted host")
                }
                currentUrl = resolved
                redirects++
            } else {
                return conn
            }
        }
        throw IOException("Too many HTTP redirects")
    }
}
