package com.loghub.suite

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.loghub.suite.data.catalog.SuiteCatalog
import com.loghub.suite.data.model.AppThemeMode
import com.loghub.suite.data.model.HubSettings
import com.loghub.suite.installer.InstallEventBus
import com.loghub.suite.ui.HubRootScreen
import com.loghub.suite.ui.HubViewModel
import com.loghub.suite.ui.theme.LogHubTheme
import com.loghub.suite.util.AppLocaleManager

class MainActivity : ComponentActivity() {

    private val viewModel: HubViewModel by viewModels {
        val app = application as LogHubApp
        HubViewModel.Factory(app, app.container)
    }

    private val packageChangeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val pkg = intent.data?.schemeSpecificPart
            if (SuiteCatalog.findByPackageId(pkg) != null) {
                viewModel.onForegroundResumed()
            }
        }
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLocaleManager.wrapContext(newBase))
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        dispatchExternalIntent(intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        if (savedInstanceState == null) {
            dispatchExternalIntent(intent)
        }

        val container = (application as LogHubApp).container
        val initialTheme = container.preferencesRepository.getCachedThemeMode()

        setContent {
            val settings by viewModel.settings.collectAsStateWithLifecycle(
                initialValue = HubSettings(themeMode = initialTheme)
            )
            val systemDark = isSystemInDarkTheme()
            val useDarkBars = when (settings.themeMode) {
                AppThemeMode.DARK, AppThemeMode.OLED_BLACK -> true
                AppThemeMode.LIGHT -> false
                AppThemeMode.SYSTEM -> systemDark
            }

            DisposableEffect(useDarkBars) {
                val style = if (useDarkBars) {
                    SystemBarStyle.dark(Color.TRANSPARENT)
                } else {
                    SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                }
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
                onDispose {}
            }

            LogHubTheme(themeMode = settings.themeMode) {
                HubRootScreen(
                    viewModel = viewModel,
                    inspector = container.inspector
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        InstallEventBus.isUiVisible = true
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addDataScheme("package")
        }
        ContextCompat.registerReceiver(
            this,
            packageChangeReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        viewModel.onForegroundResumed()
    }

    override fun onStop() {
        InstallEventBus.isUiVisible = false
        runCatching { unregisterReceiver(packageChangeReceiver) }
        super.onStop()
    }

    private fun dispatchExternalIntent(intent: Intent?) {
        if (intent?.action == SuiteCatalog.ACTION_CHECK_UPDATES) {
            val pkg = intent.getStringExtra(SuiteCatalog.EXTRA_PACKAGE_ID)
            val autoCheck = intent.getBooleanExtra(SuiteCatalog.EXTRA_AUTO_CHECK, true)
            viewModel.handleExternalCheckRequest(pkg, autoCheck)
        }
    }
}
