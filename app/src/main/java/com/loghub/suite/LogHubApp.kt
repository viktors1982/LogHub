package com.loghub.suite

import android.app.Application
import com.loghub.suite.data.prefs.HubPreferencesRepository
import com.loghub.suite.data.remote.GitHubReleaseClient
import com.loghub.suite.installer.InstalledAppInspector
import com.loghub.suite.installer.PackageInstallManager
import com.loghub.suite.util.NotificationHelper
import com.loghub.suite.work.UpdateScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class AppContainer(application: Application) {
    val preferencesRepository = HubPreferencesRepository(application)
    val releaseClient = GitHubReleaseClient()
    val inspector = InstalledAppInspector(application)
    val installManager = PackageInstallManager(application, inspector)
}

class LogHubApp : Application() {

    lateinit var container: AppContainer
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        NotificationHelper.ensureChannels(this)
        appScope.launch {
            runCatching {
                container.installManager.pruneStaleCachedApks()
                val settings = container.preferencesRepository.getCurrentSettings()
                UpdateScheduler.syncSchedule(this@LogHubApp, settings)
            }
        }
    }
}
