package com.loghub.suite.data.prefs

import android.content.Context
import androidx.core.content.edit
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.loghub.suite.data.model.ActivityLogEntry
import com.loghub.suite.data.model.AppThemeMode
import com.loghub.suite.data.model.BuildChannelPreference
import com.loghub.suite.data.model.CheckIntervalHours
import com.loghub.suite.data.model.HubSettings
import com.loghub.suite.data.model.ReleaseMetadataSource
import com.loghub.suite.data.model.RemoteReleaseInfo
import com.loghub.suite.data.model.SuiteAppId
import com.loghub.suite.data.model.TrackedInstallRecord
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

private val Context.hubDataStore by preferencesDataStore(name = "loghub_prefs")

internal interface HubPreferencesStore {
    val settingsFlow: Flow<HubSettings>
    val activityLogFlow: Flow<List<ActivityLogEntry>>
    fun getCachedThemeMode(): AppThemeMode
    suspend fun getCurrentSettings(): HubSettings
    suspend fun setThemeMode(mode: AppThemeMode)
    suspend fun setCheckInterval(interval: CheckIntervalHours)
    suspend fun setSilentAutoUpdateEnabled(enabled: Boolean)
    suspend fun setWifiOnly(enabled: Boolean)
    suspend fun setDetectSameVersionRebuilds(enabled: Boolean)
    suspend fun setChannelPreference(pref: BuildChannelPreference)
    suspend fun setGithubToken(token: String)
    suspend fun recordLastCheck(epochMs: Long)
    suspend fun getTrackedInstalls(): Map<SuiteAppId, TrackedInstallRecord>
    suspend fun saveTrackedInstall(appId: SuiteAppId, record: TrackedInstallRecord)
    suspend fun getCachedReleases(): Map<SuiteAppId, RemoteReleaseInfo>
    suspend fun saveCachedRelease(info: RemoteReleaseInfo)
    suspend fun saveCachedReleases(
        releases: Collection<RemoteReleaseInfo>,
        removeAppIds: Collection<SuiteAppId> = emptyList()
    )
    suspend fun appendActivity(appId: SuiteAppId, summary: String, isError: Boolean = false)
    suspend fun clearActivityLog()
}

class HubPreferencesRepository(private val context: Context) : HubPreferencesStore {

    companion object {
        private const val THEME_CACHE_PREFS = "loghub_theme_cache"
        private const val KEY_CACHED_THEME = "theme_mode"
        internal const val MAX_ACTIVITY_ENTRIES = 150

        internal fun trimActivityLog(entries: List<ActivityLogEntry>): List<ActivityLogEntry> =
            entries.take(MAX_ACTIVITY_ENTRIES)

        internal fun decodeCachedReleasesJson(raw: String?): Map<SuiteAppId, RemoteReleaseInfo> {
            if (raw.isNullOrBlank()) return emptyMap()
            return runCatching {
                val obj = JSONObject(raw)
                val result = mutableMapOf<SuiteAppId, RemoteReleaseInfo>()
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val appId = SuiteAppId.fromKey(key) ?: continue
                    val item = obj.optJSONObject(key) ?: continue
                    val apkUrl = item.optString("apkUrl")
                    if (apkUrl.isBlank()) continue
                    result[appId] = RemoteReleaseInfo(
                        appId = appId,
                        tag = item.optString("tag"),
                        versionName = item.optString("versionName"),
                        versionCode = item.optLong("versionCode", -1L).takeIf { it > 0L },
                        buildType = item.optString("buildType", "debug"),
                        applicationId = item.optString("applicationId"),
                        apkName = item.optString("apkName"),
                        apkUrl = apkUrl,
                        apkSizeBytes = item.optLong("apkSizeBytes", 0L),
                        sha256 = item.optString("sha256").takeIf { it.isNotBlank() },
                        commitSha = item.optString("commitSha").takeIf { it.isNotBlank() },
                        publishedAtIso = item.optString("publishedAtIso").takeIf { it.isNotBlank() },
                        publishedAtEpochMs = item.optLong("publishedAtEpochMs", -1L).takeIf { it > 0L },
                        releaseNotes = item.optString("releaseNotes"),
                        source = runCatching {
                            ReleaseMetadataSource.valueOf(item.optString("source"))
                        }.getOrDefault(ReleaseMetadataSource.GITHUB_API)
                    )
                }
                result
            }.getOrDefault(emptyMap())
        }

        internal fun encodeCachedReleasesJson(map: Map<SuiteAppId, RemoteReleaseInfo>): String {
            val obj = JSONObject()
            map.forEach { (appId, rel) ->
                val item = JSONObject().apply {
                    put("tag", rel.tag)
                    put("versionName", rel.versionName)
                    put("versionCode", rel.versionCode ?: -1L)
                    put("buildType", rel.buildType)
                    put("applicationId", rel.applicationId)
                    put("apkName", rel.apkName)
                    put("apkUrl", rel.apkUrl)
                    put("apkSizeBytes", rel.apkSizeBytes)
                    put("sha256", rel.sha256 ?: "")
                    put("commitSha", rel.commitSha ?: "")
                    put("publishedAtIso", rel.publishedAtIso ?: "")
                    put("publishedAtEpochMs", rel.publishedAtEpochMs ?: -1L)
                    put("releaseNotes", rel.releaseNotes)
                    put("source", rel.source.name)
                }
                obj.put(appId.key, item)
            }
            return obj.toString()
        }

        internal fun decodeActivityLogJson(raw: String?): List<ActivityLogEntry> {
            if (raw.isNullOrBlank()) return emptyList()
            return runCatching {
                val arr = JSONArray(raw)
                buildList {
                    for (i in 0 until arr.length()) {
                        val item = arr.optJSONObject(i) ?: continue
                        val appId = SuiteAppId.fromKey(item.optString("appId")) ?: continue
                        add(
                            ActivityLogEntry(
                                timestampMs = item.optLong("timestampMs", 0L),
                                appId = appId,
                                summary = item.optString("summary"),
                                isError = item.optBoolean("isError", false)
                            )
                        )
                    }
                }
            }.getOrDefault(emptyList())
        }

        internal fun encodeActivityLogJson(entries: List<ActivityLogEntry>): String {
            val arr = JSONArray()
            entries.forEach { entry ->
                arr.put(
                    JSONObject().apply {
                        put("timestampMs", entry.timestampMs)
                        put("appId", entry.appId.key)
                        put("summary", entry.summary)
                        put("isError", entry.isError)
                    }
                )
            }
            return arr.toString()
        }

        private val KEY_THEME = stringPreferencesKey("theme_mode")
        private val KEY_CHECK_INTERVAL = longPreferencesKey("check_interval_hours")
        private val KEY_SILENT_AUTO_UPDATE = booleanPreferencesKey("silent_auto_update")
        private val KEY_WIFI_ONLY = booleanPreferencesKey("wifi_only")
        private val KEY_DETECT_REBUILDS = booleanPreferencesKey("detect_same_version_rebuilds")
        private val KEY_CHANNEL_PREF = stringPreferencesKey("channel_preference")
        private val KEY_GITHUB_TOKEN = stringPreferencesKey("github_token")
        private val KEY_LAST_CHECK = longPreferencesKey("last_check_epoch_ms")
        private val KEY_TRACKED_INSTALLS = stringPreferencesKey("tracked_installs_json")
        private val KEY_CACHED_RELEASES = stringPreferencesKey("cached_releases_json")
        private val KEY_ACTIVITY_LOG = stringPreferencesKey("activity_log_json")
    }

    override val settingsFlow: Flow<HubSettings> = context.hubDataStore.data.map { prefs ->
        HubSettings(
            themeMode = prefs[KEY_THEME]?.let { runCatching { AppThemeMode.valueOf(it) }.getOrNull() }
                ?: AppThemeMode.OLED_BLACK,
            checkInterval = CheckIntervalHours.fromHours(prefs[KEY_CHECK_INTERVAL] ?: 12L),
            silentAutoUpdateEnabled = prefs[KEY_SILENT_AUTO_UPDATE] ?: true,
            wifiOnly = prefs[KEY_WIFI_ONLY] ?: true,
            detectSameVersionRebuilds = prefs[KEY_DETECT_REBUILDS] ?: true,
            channelPreference = prefs[KEY_CHANNEL_PREF]?.let {
                runCatching { BuildChannelPreference.valueOf(it) }.getOrNull()
            } ?: BuildChannelPreference.AUTO,
            githubToken = prefs[KEY_GITHUB_TOKEN] ?: "",
            lastCheckEpochMs = prefs[KEY_LAST_CHECK] ?: 0L
        )
    }

    override val activityLogFlow: Flow<List<ActivityLogEntry>> = context.hubDataStore.data.map { prefs ->
        decodeActivityLogJson(prefs[KEY_ACTIVITY_LOG])
    }

    override fun getCachedThemeMode(): AppThemeMode {
        val raw = context.getSharedPreferences(THEME_CACHE_PREFS, Context.MODE_PRIVATE)
            .getString(KEY_CACHED_THEME, null)
        return raw?.let { runCatching { AppThemeMode.valueOf(it) }.getOrNull() }
            ?: AppThemeMode.OLED_BLACK
    }

    override suspend fun getCurrentSettings(): HubSettings = settingsFlow.first()

    override suspend fun setThemeMode(mode: AppThemeMode) {
        context.getSharedPreferences(THEME_CACHE_PREFS, Context.MODE_PRIVATE).edit {
            putString(KEY_CACHED_THEME, mode.name)
        }
        context.hubDataStore.edit { it[KEY_THEME] = mode.name }
    }

    override suspend fun setCheckInterval(interval: CheckIntervalHours) {
        context.hubDataStore.edit { it[KEY_CHECK_INTERVAL] = interval.hours }
    }

    override suspend fun setSilentAutoUpdateEnabled(enabled: Boolean) {
        context.hubDataStore.edit { it[KEY_SILENT_AUTO_UPDATE] = enabled }
    }

    override suspend fun setWifiOnly(enabled: Boolean) {
        context.hubDataStore.edit { it[KEY_WIFI_ONLY] = enabled }
    }

    override suspend fun setDetectSameVersionRebuilds(enabled: Boolean) {
        context.hubDataStore.edit { it[KEY_DETECT_REBUILDS] = enabled }
    }

    override suspend fun setChannelPreference(pref: BuildChannelPreference) {
        context.hubDataStore.edit { it[KEY_CHANNEL_PREF] = pref.name }
    }

    override suspend fun setGithubToken(token: String) {
        context.hubDataStore.edit { it[KEY_GITHUB_TOKEN] = token.trim() }
    }

    override suspend fun recordLastCheck(epochMs: Long) {
        context.hubDataStore.edit { it[KEY_LAST_CHECK] = epochMs }
    }

    override suspend fun getTrackedInstalls(): Map<SuiteAppId, TrackedInstallRecord> {
        val raw = context.hubDataStore.data.first()[KEY_TRACKED_INSTALLS] ?: return emptyMap()
        return decodeTrackedInstalls(raw)
    }

    override suspend fun saveTrackedInstall(appId: SuiteAppId, record: TrackedInstallRecord) {
        context.hubDataStore.edit { prefs ->
            val map = decodeTrackedInstalls(prefs[KEY_TRACKED_INSTALLS]).toMutableMap()
            map[appId] = record
            prefs[KEY_TRACKED_INSTALLS] = encodeTrackedInstalls(map)
        }
    }

    override suspend fun getCachedReleases(): Map<SuiteAppId, RemoteReleaseInfo> {
        val raw = context.hubDataStore.data.first()[KEY_CACHED_RELEASES] ?: return emptyMap()
        return decodeCachedReleasesJson(raw)
    }

    override suspend fun saveCachedRelease(info: RemoteReleaseInfo) {
        saveCachedReleases(listOf(info))
    }

    override suspend fun saveCachedReleases(
        releases: Collection<RemoteReleaseInfo>,
        removeAppIds: Collection<SuiteAppId>
    ) {
        if (releases.isEmpty() && removeAppIds.isEmpty()) return
        context.hubDataStore.edit { prefs ->
            val map = decodeCachedReleasesJson(prefs[KEY_CACHED_RELEASES]).toMutableMap()
            removeAppIds.forEach { map.remove(it) }
            releases.forEach { info ->
                map[info.appId] = info
            }
            prefs[KEY_CACHED_RELEASES] = encodeCachedReleasesJson(map)
        }
    }

    override suspend fun appendActivity(appId: SuiteAppId, summary: String, isError: Boolean) {
        context.hubDataStore.edit { prefs ->
            val current = decodeActivityLogJson(prefs[KEY_ACTIVITY_LOG]).toMutableList()
            current.add(
                0,
                ActivityLogEntry(
                    timestampMs = System.currentTimeMillis(),
                    appId = appId,
                    summary = summary,
                    isError = isError
                )
            )
            val trimmed = trimActivityLog(current)
            prefs[KEY_ACTIVITY_LOG] = encodeActivityLogJson(trimmed)
        }
    }

    override suspend fun clearActivityLog() {
        context.hubDataStore.edit { it.remove(KEY_ACTIVITY_LOG) }
    }

    private fun decodeTrackedInstalls(raw: String?): Map<SuiteAppId, TrackedInstallRecord> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching {
            val obj = JSONObject(raw)
            val result = mutableMapOf<SuiteAppId, TrackedInstallRecord>()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val appId = SuiteAppId.fromKey(key) ?: continue
                val item = obj.optJSONObject(key) ?: continue
                result[appId] = TrackedInstallRecord(
                    packageId = item.optString("packageId"),
                    versionCode = item.optLong("versionCode", 0L),
                    sha256 = item.optString("sha256").takeIf { it.isNotBlank() },
                    commitSha = item.optString("commitSha").takeIf { it.isNotBlank() },
                    installedAtEpochMs = item.optLong("installedAtEpochMs", 0L)
                )
            }
            result
        }.getOrDefault(emptyMap())
    }

    private fun encodeTrackedInstalls(map: Map<SuiteAppId, TrackedInstallRecord>): String {
        val obj = JSONObject()
        map.forEach { (appId, rec) ->
            val item = JSONObject().apply {
                put("packageId", rec.packageId)
                put("versionCode", rec.versionCode)
                put("sha256", rec.sha256 ?: "")
                put("commitSha", rec.commitSha ?: "")
                put("installedAtEpochMs", rec.installedAtEpochMs)
            }
            obj.put(appId.key, item)
        }
        return obj.toString()
    }
}
