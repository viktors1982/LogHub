package com.loghub.suite.ui

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.net.toUri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Castle
import androidx.compose.material.icons.filled.CellTower
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ElectricMeter
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Flight
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.MonitorHeart
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Restaurant
import androidx.compose.material.icons.filled.SatelliteAlt
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.loghub.suite.R
import com.loghub.suite.data.model.ActivityLogEntry
import com.loghub.suite.data.model.AppThemeMode
import com.loghub.suite.data.model.BuildChannelPreference
import com.loghub.suite.data.model.CheckIntervalHours
import com.loghub.suite.data.model.HubSettings
import com.loghub.suite.data.model.InstallProgressState
import com.loghub.suite.data.model.SuiteAppId
import com.loghub.suite.data.model.SuiteAppUiModel
import com.loghub.suite.data.model.SuiteCategory
import com.loghub.suite.data.model.UpdateStatus
import com.loghub.suite.installer.InstalledAppInspector
import com.loghub.suite.ui.theme.HubColors
import com.loghub.suite.util.AppLanguage
import com.loghub.suite.util.AppLocaleManager
import com.loghub.suite.util.NotificationHelper
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date
import java.util.Locale

private enum class HubTab {
    SUITE,
    ACTIVITY,
    SETTINGS
}

internal enum class SuiteFilter {
    ALL,
    UPDATES,
    INSTALLED,
    AVAILABLE
}

internal fun filterSuiteApps(
    apps: List<SuiteAppUiModel>,
    filter: SuiteFilter
): List<SuiteAppUiModel> = when (filter) {
    SuiteFilter.ALL -> apps
    SuiteFilter.UPDATES -> apps.filter {
        it.evaluation.status == UpdateStatus.UPDATE_AVAILABLE ||
            it.evaluation.status == UpdateStatus.REBUILD_AVAILABLE ||
            it.evaluation.status == UpdateStatus.CHANNEL_SWITCH_REQUIRED
    }
    SuiteFilter.INSTALLED -> apps.filter { it.installed != null }
    SuiteFilter.AVAILABLE -> apps.filter { it.installed == null }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HubRootScreen(
    viewModel: HubViewModel,
    inspector: InstalledAppInspector
) {
    val context = LocalContext.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val activityLog by viewModel.activityLog.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    var selectedTabIndex by rememberSaveable { mutableIntStateOf(0) }
    val selectedTab = HubTab.entries[selectedTabIndex]

    var hasNotifPermission by remember {
        mutableStateOf(NotificationHelper.hasNotificationPermission(context))
    }
    val notifPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasNotifPermission = granted
    }

    LaunchedEffect(Unit) {
        viewModel.effects.collect { effect ->
            when (effect) {
                is HubUiEffect.LaunchInstallConfirmation -> {
                    runCatching {
                        effect.intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        context.startActivity(effect.intent)
                    }.onFailure { err ->
                        val msg = err.message ?: "Failed to open installer"
                        viewModel.onConfirmationLaunchFailed(effect.appId, msg)
                        launch { snackbarHostState.showSnackbar(msg) }
                    }
                }

                is HubUiEffect.ShowMessage -> {
                    launch { snackbarHostState.showSnackbar(effect.message) }
                }
            }
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = stringResource(R.string.app_name),
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = stringResource(R.string.app_subtitle),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                actions = {
                    if (uiState.isCheckingAll) {
                        CircularProgressIndicator(
                            modifier = Modifier
                                .padding(end = 16.dp)
                                .size(22.dp),
                            strokeWidth = 2.5.dp
                        )
                    } else {
                        IconButton(onClick = { viewModel.checkAllUpdates() }) {
                            Icon(
                                imageVector = Icons.Filled.Refresh,
                                contentDescription = stringResource(R.string.btn_check_now)
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = selectedTab == HubTab.SUITE,
                    onClick = { selectedTabIndex = HubTab.SUITE.ordinal },
                    icon = { Icon(Icons.Filled.Hub, contentDescription = null) },
                    label = { Text(stringResource(R.string.nav_hub)) }
                )
                NavigationBarItem(
                    selected = selectedTab == HubTab.ACTIVITY,
                    onClick = { selectedTabIndex = HubTab.ACTIVITY.ordinal },
                    icon = { Icon(Icons.Filled.History, contentDescription = null) },
                    label = { Text(stringResource(R.string.nav_activity)) }
                )
                NavigationBarItem(
                    selected = selectedTab == HubTab.SETTINGS,
                    onClick = { selectedTabIndex = HubTab.SETTINGS.ordinal },
                    icon = { Icon(Icons.Filled.Settings, contentDescription = null) },
                    label = { Text(stringResource(R.string.nav_settings)) }
                )
            }
        }
    ) { innerPadding ->
        when (selectedTab) {
            HubTab.SUITE -> SuiteTabContent(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                uiState = uiState,
                settings = settings,
                hasNotifPermission = hasNotifPermission,
                onRequestNotifPermission = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                },
                onOpenUnknownSources = {
                    runCatching { context.startActivity(inspector.buildUnknownSourcesSettingsIntent()) }
                },
                onCheckAll = { viewModel.checkAllUpdates() },
                onUpdateAll = { viewModel.updateAllPending() },
                onOpenApp = { viewModel.openApp(it) },
                onInstallOrUpdate = { viewModel.installOrUpdateApp(it) },
                onUninstallPackage = { pkg ->
                    runCatching { context.startActivity(inspector.buildUninstallIntent(pkg)) }
                },
                onRetryDownloaded = { appId, path ->
                    viewModel.retryDownloadedApkAfterUninstall(appId, path)
                },
                onLaunchConfirm = { intent ->
                    runCatching {
                        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        context.startActivity(intent)
                    }
                },
                onDismissInstallBanner = { viewModel.dismissInstallBanner(it) },
                onOpenUrl = { url -> openUrl(context, url) },
                onClearHighlight = { viewModel.clearHighlight() }
            )

            HubTab.ACTIVITY -> ActivityTabContent(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                uiState = uiState,
                activityLog = activityLog,
                onInstallOrUpdate = { viewModel.installOrUpdateApp(it) },
                onLaunchConfirm = { intent ->
                    runCatching {
                        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        context.startActivity(intent)
                    }
                },
                onDismissInstallBanner = { viewModel.dismissInstallBanner(it) },
                onOpenUrl = { url -> openUrl(context, url) },
                onClearLog = { viewModel.clearActivityLog() },
                onCopyDiagnostics = { text ->
                    val cm = context.getSystemService(ClipboardManager::class.java)
                    cm?.setPrimaryClip(ClipData.newPlainText("LogHub Diagnostics", text))
                },
                snackbarHostState = snackbarHostState
            )

            HubTab.SETTINGS -> SettingsTabContent(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                settings = settings,
                onSelectInterval = { viewModel.setCheckInterval(it) },
                onToggleSilent = { viewModel.setSilentAutoUpdateEnabled(it) },
                onToggleWifiOnly = { viewModel.setWifiOnly(it) },
                onToggleRebuilds = { viewModel.setDetectSameVersionRebuilds(it) },
                onSelectChannel = { viewModel.setChannelPreference(it) },
                onSaveToken = { viewModel.setGithubToken(it) },
                onSelectTheme = { viewModel.setThemeMode(it) },
                snackbarHostState = snackbarHostState
            )
        }
    }
}

@Composable
private fun SuiteTabContent(
    modifier: Modifier,
    uiState: HubUiState,
    settings: HubSettings,
    hasNotifPermission: Boolean,
    onRequestNotifPermission: () -> Unit,
    onOpenUnknownSources: () -> Unit,
    onCheckAll: () -> Unit,
    onUpdateAll: () -> Unit,
    onOpenApp: (SuiteAppId) -> Unit,
    onInstallOrUpdate: (SuiteAppId) -> Unit,
    onUninstallPackage: (String) -> Unit,
    onRetryDownloaded: (SuiteAppId, String) -> Unit,
    onLaunchConfirm: (Intent) -> Unit,
    onDismissInstallBanner: (SuiteAppId) -> Unit,
    onOpenUrl: (String) -> Unit,
    onClearHighlight: () -> Unit
) {
    var selectedFilterIndex by rememberSaveable { mutableIntStateOf(0) }
    val selectedFilter = SuiteFilter.entries[selectedFilterIndex]

    LaunchedEffect(uiState.highlightedAppId) {
        if (uiState.highlightedAppId != null) {
            selectedFilterIndex = SuiteFilter.ALL.ordinal
        }
    }

    val allManaged = uiState.managedApps
    val updatesCount = remember(allManaged) { filterSuiteApps(allManaged, SuiteFilter.UPDATES).size }
    val installedCount = remember(allManaged) { filterSuiteApps(allManaged, SuiteFilter.INSTALLED).size }
    val availableCount = remember(allManaged) { filterSuiteApps(allManaged, SuiteFilter.AVAILABLE).size }
    val filteredApps = remember(allManaged, selectedFilter) {
        filterSuiteApps(allManaged, selectedFilter)
    }

    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (!uiState.canInstallPackages) {
            item(key = "perm_install") {
                PermissionBannerCard(
                    icon = Icons.Filled.Security,
                    accent = HubColors.Amber,
                    title = stringResource(R.string.perm_install_title),
                    body = stringResource(R.string.perm_install_body),
                    actionLabel = stringResource(R.string.perm_install_action),
                    onAction = onOpenUnknownSources
                )
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !hasNotifPermission &&
            settings.checkInterval != CheckIntervalHours.OFF
        ) {
            item(key = "perm_notif") {
                PermissionBannerCard(
                    icon = Icons.Filled.NotificationsActive,
                    accent = HubColors.Sky,
                    title = stringResource(R.string.perm_notif_title),
                    body = stringResource(R.string.perm_notif_body),
                    actionLabel = stringResource(R.string.perm_notif_action),
                    onAction = onRequestNotifPermission
                )
            }
        }

        item(key = "summary_hero") {
            SummaryHeroCard(
                uiState = uiState,
                lastCheckEpochMs = settings.lastCheckEpochMs,
                onCheckAll = onCheckAll,
                onUpdateAll = onUpdateAll
            )
        }

        item(key = "suite_filters") {
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                items(
                    items = SuiteFilter.entries,
                    key = { it.name }
                ) { filter ->
                    val count = when (filter) {
                        SuiteFilter.ALL -> allManaged.size
                        SuiteFilter.UPDATES -> updatesCount
                        SuiteFilter.INSTALLED -> installedCount
                        SuiteFilter.AVAILABLE -> availableCount
                    }
                    val baseLabel = when (filter) {
                        SuiteFilter.ALL -> stringResource(R.string.filter_all)
                        SuiteFilter.UPDATES -> stringResource(R.string.filter_updates)
                        SuiteFilter.INSTALLED -> stringResource(R.string.filter_installed)
                        SuiteFilter.AVAILABLE -> stringResource(R.string.filter_available)
                    }
                    val chipText = if (count > 0 || filter == SuiteFilter.ALL) {
                        "$baseLabel ($count)"
                    } else {
                        baseLabel
                    }
                    FilterChip(
                        selected = selectedFilter == filter,
                        onClick = { selectedFilterIndex = filter.ordinal },
                        label = { Text(chipText) }
                    )
                }
            }
        }

        if (filteredApps.isEmpty() && selectedFilter != SuiteFilter.ALL) {
            item(key = "filter_empty") {
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val emptyMsg = when (selectedFilter) {
                            SuiteFilter.UPDATES -> stringResource(R.string.filter_empty_updates)
                            SuiteFilter.INSTALLED -> stringResource(R.string.filter_empty_installed)
                            SuiteFilter.AVAILABLE -> stringResource(R.string.filter_empty_available)
                            SuiteFilter.ALL -> ""
                        }
                        Text(
                            text = emptyMsg,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = { selectedFilterIndex = SuiteFilter.ALL.ordinal }) {
                            Text(stringResource(R.string.btn_show_all))
                        }
                    }
                }
            }
        } else {
            items(
                items = filteredApps,
                key = { it.spec.id.key }
            ) { model ->
                val isHighlighted = uiState.highlightedAppId == model.spec.id
                SuiteAppCard(
                    model = model,
                    isHighlighted = isHighlighted,
                    onClearHighlight = onClearHighlight,
                    onOpen = { onOpenApp(model.spec.id) },
                    onInstallOrUpdate = { onInstallOrUpdate(model.spec.id) },
                    onUninstallPackage = onUninstallPackage,
                    onRetryDownloaded = { path -> onRetryDownloaded(model.spec.id, path) },
                    onLaunchConfirm = onLaunchConfirm,
                    onDismissInstallBanner = { onDismissInstallBanner(model.spec.id) },
                    onOpenUrl = onOpenUrl
                )
            }
        }
    }
}

@Composable
private fun PermissionBannerCard(
    icon: ImageVector,
    accent: Color,
    title: String,
    body: String,
    actionLabel: String,
    onAction: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.55f))
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(22.dp))
                Spacer(Modifier.width(10.dp))
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
            }
            Text(
                text = body,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Button(
                onClick = onAction,
                colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color.Black)
            ) {
                Text(actionLabel, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun SummaryHeroCard(
    uiState: HubUiState,
    lastCheckEpochMs: Long,
    onCheckAll: () -> Unit,
    onUpdateAll: () -> Unit
) {
    val pending = uiState.pendingUpdateCount
    val accent = when {
        uiState.isCheckingAll -> HubColors.Sky
        pending > 0 -> HubColors.Cyan
        else -> HubColors.Emerald
    }
    val headline = when {
        uiState.isCheckingAll -> stringResource(R.string.summary_checking)
        pending > 0 -> pluralStringResource(R.plurals.summary_updates_available, pending, pending)
        else -> stringResource(R.string.summary_all_up_to_date)
    }
    val lastCheckedText = if (lastCheckEpochMs > 0L) {
        stringResource(R.string.summary_last_checked, formatTimestamp(lastCheckEpochMs))
    } else {
        stringResource(R.string.summary_never_checked)
    }

    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.4f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(CircleShape)
                        .background(accent.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (pending > 0) Icons.Filled.SystemUpdate else Icons.Filled.CheckCircle,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(24.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = headline,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = lastCheckedText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (pending > 0) {
                    Button(
                        onClick = onUpdateAll,
                        enabled = !uiState.isBatchUpdating,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = if (uiState.isBatchUpdating) {
                                stringResource(R.string.btn_updating_all)
                            } else {
                                stringResource(R.string.btn_update_all, pending)
                            },
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
                OutlinedButton(
                    onClick = onCheckAll,
                    enabled = !uiState.isCheckingAll,
                    modifier = if (pending == 0) Modifier.fillMaxWidth() else Modifier
                ) {
                    Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.btn_check_now))
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SuiteAppCard(
    model: SuiteAppUiModel,
    isHighlighted: Boolean,
    onClearHighlight: () -> Unit,
    onOpen: () -> Unit,
    onInstallOrUpdate: () -> Unit,
    onUninstallPackage: (String) -> Unit,
    onRetryDownloaded: (String) -> Unit,
    onLaunchConfirm: (Intent) -> Unit,
    onDismissInstallBanner: () -> Unit,
    onOpenUrl: (String) -> Unit
) {
    val accent = Color(model.spec.accentColorHex)
    var detailsExpanded by rememberSaveable(model.spec.id.key) { mutableStateOf(false) }

    val statusInfo = statusPillInfo(model.evaluation.status)
    val isBusy = model.installState is InstallProgressState.Downloading ||
        model.installState is InstallProgressState.Verifying ||
        model.installState is InstallProgressState.Installing

    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        border = BorderStroke(
            width = if (isHighlighted) 2.dp else 1.dp,
            color = if (isHighlighted) accent else MaterialTheme.colorScheme.outline
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Header row
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(accent.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = appIconFor(model.spec.id),
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(26.dp)
                    )
                }

                Column(modifier = Modifier.weight(1f)) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = model.spec.displayName,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.align(Alignment.CenterVertically)
                        )
                        StatusPill(
                            text = statusInfo.first,
                            color = statusInfo.second,
                            modifier = Modifier.align(Alignment.CenterVertically)
                        )
                    }
                    Text(
                        text = appDescriptionFor(model.spec.id),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(4.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = categoryLabelFor(model.spec.category),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.align(Alignment.CenterVertically)
                        )
                        if (model.spec.isZeroInternet) {
                            StatusPill(
                                text = stringResource(R.string.badge_zero_internet),
                                color = HubColors.Emerald,
                                modifier = Modifier.align(Alignment.CenterVertically)
                            )
                        }
                    }
                }

                if (isHighlighted) {
                    IconButton(onClick = onClearHighlight, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.btn_dismiss), modifier = Modifier.size(16.dp))
                    }
                }
            }

            // Version row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.65f))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = stringResource(R.string.label_installed),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    val installedText = model.installed?.let {
                        val chan = if (it.isDebugVariant) stringResource(R.string.label_debug) else stringResource(R.string.label_release)
                        "v${it.versionName} (#${it.versionCode}) · $chan"
                    } ?: stringResource(R.string.label_none)
                    Text(
                        text = installedText,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = FontFamily.Monospace
                    )
                }

                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = stringResource(R.string.label_latest),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    val latestText = when {
                        model.remote != null -> {
                            val rel = model.remote
                            val codePart = rel.versionCode?.let { " (#$it)" } ?: ""
                            val sizePart = if (rel.apkSizeBytes > 0L) " · ${formatBytes(rel.apkSizeBytes)}" else ""
                            "${rel.tag}$codePart$sizePart"
                        }
                        model.evaluation.status == UpdateStatus.NO_RELEASE_YET ->
                            stringResource(R.string.label_coming_soon)
                        else -> stringResource(R.string.label_none)
                    }
                    Text(
                        text = latestText,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = FontFamily.Monospace,
                        color = if (model.evaluation.status == UpdateStatus.UPDATE_AVAILABLE ||
                            model.evaluation.status == UpdateStatus.REBUILD_AVAILABLE
                        ) {
                            HubColors.Cyan
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        }
                    )
                }
            }

            // Installer ownership / silent auto-update indicator
            if (model.installed != null && !model.spec.isSelf) {
                val silentReady = model.installed.canSilentUpdate
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = if (silentReady) Icons.Filled.AutoAwesome else Icons.Filled.VerifiedUser,
                        contentDescription = null,
                        tint = if (silentReady) HubColors.Emerald else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(15.dp)
                    )
                    Text(
                        text = if (silentReady) {
                            stringResource(R.string.badge_silent_ready)
                        } else {
                            stringResource(R.string.badge_confirm_needed)
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (silentReady) HubColors.Emerald else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (model.installed.alsoHasOtherVariantInstalled) {
                    Text(
                        text = stringResource(R.string.badge_both_variants),
                        style = MaterialTheme.typography.labelSmall,
                        color = HubColors.Amber
                    )
                }
            }

            // Channel switch advisory
            if (model.evaluation.status == UpdateStatus.CHANNEL_SWITCH_REQUIRED &&
                model.installed != null &&
                model.remote != null
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = HubColors.Amber.copy(alpha = 0.14f)
                ) {
                    Text(
                        text = stringResource(
                            R.string.channel_switch_hint,
                            model.remote.applicationId,
                            model.installed.packageId
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = HubColors.Amber,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }

            // Check error message
            if (!model.checkError.isNullOrBlank()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        Icons.Filled.ErrorOutline,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = model.checkError,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }

            // Install progress / result banner
            InstallStateSection(
                state = model.installState,
                hasInstalledApp = model.installed != null,
                onOpenApp = onOpen,
                onUninstallPackage = onUninstallPackage,
                onRetryDownloaded = onRetryDownloaded,
                onLaunchConfirm = onLaunchConfirm,
                onDismiss = onDismissInstallBanner
            )

            // Action buttons row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (model.installed != null && !model.spec.isSelf) {
                    OutlinedButton(
                        onClick = onOpen,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.btn_open))
                    }
                }

                val isComingSoon = model.evaluation.status == UpdateStatus.NO_RELEASE_YET && model.remote == null

                val primaryLabel = when {
                    isComingSoon && model.installed == null -> stringResource(R.string.label_coming_soon)
                    model.installed == null -> stringResource(R.string.btn_install)
                    model.evaluation.status == UpdateStatus.UPDATE_AVAILABLE ||
                        model.evaluation.status == UpdateStatus.REBUILD_AVAILABLE ||
                        model.evaluation.status == UpdateStatus.CHANNEL_SWITCH_REQUIRED ->
                        stringResource(R.string.btn_update)
                    else -> stringResource(R.string.btn_reinstall)
                }

                val isEmphasized = !isComingSoon && (
                    model.installed == null ||
                        model.evaluation.status == UpdateStatus.UPDATE_AVAILABLE ||
                        model.evaluation.status == UpdateStatus.REBUILD_AVAILABLE ||
                        model.evaluation.status == UpdateStatus.CHANNEL_SWITCH_REQUIRED
                    )

                if (isEmphasized) {
                    Button(
                        onClick = onInstallOrUpdate,
                        enabled = !isBusy && model.remote != null,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(primaryLabel, fontWeight = FontWeight.SemiBold)
                    }
                } else {
                    OutlinedButton(
                        onClick = onInstallOrUpdate,
                        enabled = !isBusy && model.remote != null,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(primaryLabel)
                    }
                }
            }

            // Expandable details toggle
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { detailsExpanded = !detailsExpanded }
                    .padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.btn_details),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Icon(
                    imageVector = if (detailsExpanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            AnimatedVisibility(visible = detailsExpanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
                    Text(
                        text = stringResource(
                            R.string.detail_package,
                            model.installed?.packageId ?: model.remote?.applicationId ?: model.spec.releasePackageId
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace
                    )
                    model.remote?.commitSha?.let { commit ->
                        Text(
                            text = stringResource(R.string.detail_commit, commit.take(10)),
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                    model.remote?.sha256?.let { sha ->
                        Text(
                            text = stringResource(R.string.detail_sha256, "${sha.take(20)}…"),
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                    model.remote?.let { rel ->
                        Text(
                            text = stringResource(R.string.detail_source, rel.source.name),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        val notes = rel.releaseNotes.ifBlank { stringResource(R.string.detail_no_notes) }
                        Text(
                            text = notes.take(480),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    TextButton(
                        onClick = { onOpenUrl(model.spec.releasesPageUrl) },
                        contentPadding = PaddingValues(0.dp)
                    ) {
                        Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.btn_open_github))
                    }
                }
            }
        }
    }
}

@Composable
private fun InstallStateSection(
    state: InstallProgressState,
    hasInstalledApp: Boolean,
    onOpenApp: () -> Unit,
    onUninstallPackage: (String) -> Unit,
    onRetryDownloaded: (String) -> Unit,
    onLaunchConfirm: (Intent) -> Unit,
    onDismiss: () -> Unit
) {
    when (state) {
        InstallProgressState.Idle -> Unit

        is InstallProgressState.Downloading -> {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val label = if (state.totalBytes > 0L) {
                    val pct = (state.progress * 100f).toInt().coerceIn(0, 100)
                    stringResource(
                        R.string.progress_downloading,
                        pct,
                        formatBytes(state.downloadedBytes),
                        formatBytes(state.totalBytes)
                    )
                } else {
                    stringResource(R.string.progress_downloading_indeterminate, formatBytes(state.downloadedBytes))
                }
                Text(label, style = MaterialTheme.typography.labelSmall, color = HubColors.Cyan)
                if (state.totalBytes > 0L) {
                    LinearProgressIndicator(
                        progress = { state.progress.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }
        }

        InstallProgressState.Verifying -> {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    stringResource(R.string.progress_verifying),
                    style = MaterialTheme.typography.labelSmall,
                    color = HubColors.Sky
                )
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
        }

        InstallProgressState.Installing -> {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    stringResource(R.string.progress_installing),
                    style = MaterialTheme.typography.labelSmall,
                    color = HubColors.Cyan
                )
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
        }

        is InstallProgressState.PendingConfirmation -> {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = HubColors.Cyan.copy(alpha = 0.14f)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = stringResource(R.string.progress_waiting_confirm),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = { onLaunchConfirm(state.confirmIntent) }) {
                        Text(stringResource(R.string.btn_confirm_install))
                    }
                }
            }
        }

        is InstallProgressState.SignatureMismatch -> {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.error.copy(alpha = 0.14f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f))
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Filled.WarningAmber,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.sig_mismatch_title),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    Text(
                        text = stringResource(
                            R.string.sig_mismatch_body,
                            state.installedCertShort,
                            state.apkCertShort
                        ),
                        style = MaterialTheme.typography.bodySmall
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (hasInstalledApp) {
                            OutlinedButton(onClick = onOpenApp) {
                                Text(stringResource(R.string.btn_open))
                            }
                        }
                        OutlinedButton(onClick = { onUninstallPackage(state.targetPackageId) }) {
                            Text(stringResource(R.string.btn_uninstall_old))
                        }
                    }
                    Button(
                        onClick = { onRetryDownloaded(state.apkPath) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(stringResource(R.string.btn_install_downloaded))
                    }
                }
            }
        }

        is InstallProgressState.Succeeded -> {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = HubColors.Emerald.copy(alpha = 0.16f)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = HubColors.Emerald, modifier = Modifier.size(18.dp))
                        Text(state.detail, style = MaterialTheme.typography.bodySmall, color = HubColors.Emerald)
                    }
                    IconButton(onClick = onDismiss, modifier = Modifier.size(24.dp)) {
                        Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.btn_dismiss), modifier = Modifier.size(16.dp))
                    }
                }
            }
        }

        is InstallProgressState.Failed -> {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.error.copy(alpha = 0.14f)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Filled.ErrorOutline, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
                        Text(state.message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                    IconButton(onClick = onDismiss, modifier = Modifier.size(24.dp)) {
                        Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.btn_dismiss), modifier = Modifier.size(16.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun ActivityTabContent(
    modifier: Modifier,
    uiState: HubUiState,
    activityLog: List<ActivityLogEntry>,
    onInstallOrUpdate: (SuiteAppId) -> Unit,
    onLaunchConfirm: (Intent) -> Unit,
    onDismissInstallBanner: (SuiteAppId) -> Unit,
    onOpenUrl: (String) -> Unit,
    onClearLog: () -> Unit,
    onCopyDiagnostics: (String) -> Unit,
    snackbarHostState: SnackbarHostState
) {
    val copiedMsg = stringResource(R.string.msg_diagnostics_copied)
    var showCopiedSnack by remember { mutableStateOf(false) }
    LaunchedEffect(showCopiedSnack) {
        if (showCopiedSnack) {
            snackbarHostState.showSnackbar(copiedMsg)
            showCopiedSnack = false
        }
    }

    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        uiState.selfApp?.let { selfModel ->
            item(key = "self_update_header") {
                SectionTitle(stringResource(R.string.section_self_update))
            }
            item(key = "self_update_card") {
                SuiteAppCard(
                    model = selfModel,
                    isHighlighted = false,
                    onClearHighlight = {},
                    onOpen = {},
                    onInstallOrUpdate = { onInstallOrUpdate(selfModel.spec.id) },
                    onUninstallPackage = {},
                    onRetryDownloaded = { _ -> },
                    onLaunchConfirm = onLaunchConfirm,
                    onDismissInstallBanner = { onDismissInstallBanner(selfModel.spec.id) },
                    onOpenUrl = onOpenUrl
                )
            }
        }

        item(key = "diag_header") {
            val diagText = buildDiagnosticsReport(uiState)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                SectionTitle(stringResource(R.string.section_diagnostics))
                TextButton(
                    onClick = {
                        onCopyDiagnostics(diagText)
                        showCopiedSnack = true
                    }
                ) {
                    Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.btn_copy))
                }
            }
        }

        item(key = "diag_card") {
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    uiState.apps.forEachIndexed { idx, app ->
                        if (idx > 0) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f))
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = app.spec.displayName,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = stringResource(
                                    R.string.detail_package,
                                    app.installed?.packageId ?: stringResource(R.string.status_not_installed)
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace
                            )
                            Text(
                                text = stringResource(
                                    R.string.detail_installer,
                                    app.installed?.installerPackageName ?: stringResource(R.string.label_none)
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = stringResource(
                                    R.string.detail_cert,
                                    app.installed?.signingCertSha256?.uppercase()?.take(16)?.chunked(4)?.joinToString(":")
                                        ?: stringResource(R.string.label_none)
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }

        item(key = "log_header") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                SectionTitle(stringResource(R.string.section_activity_log))
                if (activityLog.isNotEmpty()) {
                    TextButton(onClick = onClearLog) {
                        Icon(Icons.Filled.DeleteOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.btn_clear))
                    }
                }
            }
        }

        if (activityLog.isEmpty()) {
            item(key = "empty_log") {
                Text(
                    text = stringResource(R.string.empty_activity_log),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 8.dp)
                )
            }
        } else {
            itemsIndexed(
                items = activityLog,
                key = { idx, entry -> "${idx}_${entry.timestampMs}_${entry.appId.key}" }
            ) { _, entry ->
                Card(
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = if (entry.isError) Icons.Filled.ErrorOutline else Icons.Filled.CheckCircle,
                            contentDescription = null,
                            tint = if (entry.isError) MaterialTheme.colorScheme.error else HubColors.Emerald,
                            modifier = Modifier.size(18.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = entry.summary,
                                style = MaterialTheme.typography.bodySmall
                            )
                            Text(
                                text = formatTimestamp(entry.timestampMs),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SettingsTabContent(
    modifier: Modifier,
    settings: HubSettings,
    onSelectInterval: (CheckIntervalHours) -> Unit,
    onToggleSilent: (Boolean) -> Unit,
    onToggleWifiOnly: (Boolean) -> Unit,
    onToggleRebuilds: (Boolean) -> Unit,
    onSelectChannel: (BuildChannelPreference) -> Unit,
    onSaveToken: (String) -> Unit,
    onSelectTheme: (AppThemeMode) -> Unit,
    snackbarHostState: SnackbarHostState
) {
    val context = LocalContext.current
    var currentLang by remember { mutableStateOf(AppLocaleManager.getCurrentLanguage(context)) }
    var tokenInput by remember(settings.githubToken) { mutableStateOf(settings.githubToken) }
    val tokenSavedMsg = stringResource(R.string.msg_token_saved)
    var triggerTokenSnack by remember { mutableStateOf(false) }

    LaunchedEffect(triggerTokenSnack) {
        if (triggerTokenSnack) {
            snackbarHostState.showSnackbar(tokenSavedMsg)
            triggerTokenSnack = false
        }
    }

    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item { SectionTitle(stringResource(R.string.settings_section_automation)) }

        item {
            SettingsCard {
                Text(
                    text = stringResource(R.string.settings_interval_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    CheckIntervalHours.entries.forEach { option ->
                        val label = when (option) {
                            CheckIntervalHours.OFF -> stringResource(R.string.interval_off)
                            CheckIntervalHours.HOURS_6 -> stringResource(R.string.interval_6h)
                            CheckIntervalHours.HOURS_12 -> stringResource(R.string.interval_12h)
                            CheckIntervalHours.HOURS_24 -> stringResource(R.string.interval_24h)
                        }
                        FilterChip(
                            selected = settings.checkInterval == option,
                            onClick = { onSelectInterval(option) },
                            label = { Text(label) }
                        )
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))

                SettingSwitchRow(
                    title = stringResource(R.string.settings_silent_title),
                    subtitle = stringResource(R.string.settings_silent_desc),
                    checked = settings.silentAutoUpdateEnabled,
                    onCheckedChange = onToggleSilent
                )

                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))

                SettingSwitchRow(
                    title = stringResource(R.string.settings_wifi_title),
                    subtitle = stringResource(R.string.settings_wifi_desc),
                    checked = settings.wifiOnly,
                    onCheckedChange = onToggleWifiOnly
                )

                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))

                SettingSwitchRow(
                    title = stringResource(R.string.settings_rebuilds_title),
                    subtitle = stringResource(R.string.settings_rebuilds_desc),
                    checked = settings.detectSameVersionRebuilds,
                    onCheckedChange = onToggleRebuilds
                )

                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))

                Text(
                    text = stringResource(R.string.settings_channel_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    BuildChannelPreference.entries.forEach { ch ->
                        val label = when (ch) {
                            BuildChannelPreference.AUTO -> stringResource(R.string.channel_auto)
                            BuildChannelPreference.RELEASE -> stringResource(R.string.channel_release)
                            BuildChannelPreference.DEBUG -> stringResource(R.string.channel_debug)
                        }
                        FilterChip(
                            selected = settings.channelPreference == ch,
                            onClick = { onSelectChannel(ch) },
                            label = { Text(label) }
                        )
                    }
                }
            }
        }

        item { SectionTitle(stringResource(R.string.settings_section_github)) }

        item {
            SettingsCard {
                Text(
                    text = stringResource(R.string.settings_token_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = stringResource(R.string.settings_token_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = tokenInput,
                    onValueChange = { tokenInput = it },
                    placeholder = { Text(stringResource(R.string.settings_token_hint)) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    Button(
                        onClick = {
                            onSaveToken(tokenInput)
                            triggerTokenSnack = true
                        }
                    ) {
                        Text(stringResource(R.string.btn_save))
                    }
                }
            }
        }

        item { SectionTitle(stringResource(R.string.settings_section_appearance)) }

        item {
            SettingsCard {
                Text(
                    text = stringResource(R.string.settings_theme_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    AppThemeMode.entries.forEach { mode ->
                        val label = when (mode) {
                            AppThemeMode.OLED_BLACK -> stringResource(R.string.theme_oled)
                            AppThemeMode.DARK -> stringResource(R.string.theme_dark)
                            AppThemeMode.LIGHT -> stringResource(R.string.theme_light)
                            AppThemeMode.SYSTEM -> stringResource(R.string.theme_system)
                        }
                        FilterChip(
                            selected = settings.themeMode == mode,
                            onClick = { onSelectTheme(mode) },
                            label = { Text(label) }
                        )
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))

                Text(
                    text = stringResource(R.string.settings_language_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    AppLanguage.entries.forEach { lang ->
                        val label = when (lang) {
                            AppLanguage.SYSTEM -> stringResource(R.string.lang_system)
                            AppLanguage.ENGLISH -> stringResource(R.string.lang_en)
                            AppLanguage.LATVIAN -> stringResource(R.string.lang_lv)
                        }
                        FilterChip(
                            selected = currentLang == lang,
                            onClick = {
                                currentLang = lang
                                AppLocaleManager.setLanguage(context, lang)
                            },
                            label = { Text(label) }
                        )
                    }
                }
            }
        }

        item { SectionTitle(stringResource(R.string.settings_section_about)) }

        item {
            SettingsCard {
                Text(
                    text = stringResource(R.string.about_body),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun SettingsCard(content: @Composable () -> Unit) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            content()
        }
    }
}

@Composable
private fun SettingSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 4.dp)
    )
}

@Composable
private fun StatusPill(
    text: String,
    color: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(999.dp),
        color = color.copy(alpha = 0.16f),
        border = BorderStroke(1.dp, color.copy(alpha = 0.45f))
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = color,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
        )
    }
}

@Composable
private fun statusPillInfo(status: UpdateStatus): Pair<String, Color> = when (status) {
    UpdateStatus.NOT_INSTALLED -> stringResource(R.string.status_not_installed) to MaterialTheme.colorScheme.onSurfaceVariant
    UpdateStatus.NO_RELEASE_YET -> stringResource(R.string.status_no_release_yet) to MaterialTheme.colorScheme.onSurfaceVariant
    UpdateStatus.UP_TO_DATE -> stringResource(R.string.status_up_to_date) to HubColors.Emerald
    UpdateStatus.UPDATE_AVAILABLE -> stringResource(R.string.status_update_available) to HubColors.Cyan
    UpdateStatus.REBUILD_AVAILABLE -> stringResource(R.string.status_rebuild_available) to HubColors.Sky
    UpdateStatus.CHANNEL_SWITCH_REQUIRED -> stringResource(R.string.status_channel_switch) to HubColors.Amber
    UpdateStatus.UNKNOWN -> stringResource(R.string.status_unknown) to MaterialTheme.colorScheme.onSurfaceVariant
}

private fun appIconFor(id: SuiteAppId): ImageVector = when (id) {
    SuiteAppId.VOLTLOG -> Icons.Filled.Bolt
    SuiteAppId.WICELLLOG -> Icons.Filled.CellTower
    SuiteAppId.VEKTORLOG -> Icons.Filled.Explore
    SuiteAppId.FLIGHTLOG -> Icons.Filled.Flight
    SuiteAppId.VITALLOG -> Icons.Filled.MonitorHeart
    SuiteAppId.MACROLOG -> Icons.Filled.Restaurant
    SuiteAppId.LEDGERLOG -> Icons.Filled.AccountBalanceWallet
    SuiteAppId.SONICLOG -> Icons.Filled.GraphicEq
    SuiteAppId.ORBITLOG -> Icons.Filled.SatelliteAlt
    SuiteAppId.GRIDLOG -> Icons.Filled.ElectricMeter
    SuiteAppId.LATVIALOG -> Icons.Filled.Castle
    SuiteAppId.LOGHUB -> Icons.Filled.Hub
}

@Composable
private fun appDescriptionFor(id: SuiteAppId): String = when (id) {
    SuiteAppId.VOLTLOG -> stringResource(R.string.desc_voltlog)
    SuiteAppId.WICELLLOG -> stringResource(R.string.desc_wicelllog)
    SuiteAppId.VEKTORLOG -> stringResource(R.string.desc_vektorlog)
    SuiteAppId.FLIGHTLOG -> stringResource(R.string.desc_flightlog)
    SuiteAppId.VITALLOG -> stringResource(R.string.desc_vitallog)
    SuiteAppId.MACROLOG -> stringResource(R.string.desc_macrolog)
    SuiteAppId.LEDGERLOG -> stringResource(R.string.desc_ledgerlog)
    SuiteAppId.SONICLOG -> stringResource(R.string.desc_soniclog)
    SuiteAppId.ORBITLOG -> stringResource(R.string.desc_orbitlog)
    SuiteAppId.GRIDLOG -> stringResource(R.string.desc_gridlog)
    SuiteAppId.LATVIALOG -> stringResource(R.string.desc_latvialog)
    SuiteAppId.LOGHUB -> stringResource(R.string.desc_loghub)
}

@Composable
private fun categoryLabelFor(category: SuiteCategory): String = when (category) {
    SuiteCategory.SYSTEM_ENERGY -> stringResource(R.string.cat_system_energy)
    SuiteCategory.CONNECTIVITY -> stringResource(R.string.cat_connectivity)
    SuiteCategory.NAVIGATION -> stringResource(R.string.cat_navigation)
    SuiteCategory.HEALTH_NUTRITION -> stringResource(R.string.cat_health_nutrition)
    SuiteCategory.FINANCE_HOME -> stringResource(R.string.cat_finance_home)
    SuiteCategory.ACOUSTICS_SCIENCE -> stringResource(R.string.cat_acoustics_science)
    SuiteCategory.CULTURE_HERITAGE -> stringResource(R.string.cat_culture_heritage)
    SuiteCategory.SUITE_HUB -> stringResource(R.string.cat_suite_hub)
}

private fun buildDiagnosticsReport(uiState: HubUiState): String = buildString {
    appendLine("LogHub Suite Diagnostics")
    appendLine("Android API: ${Build.VERSION.SDK_INT} (${Build.MODEL})")
    appendLine("Can install packages: ${uiState.canInstallPackages}")
    appendLine()
    uiState.apps.forEach { app ->
        appendLine("=== ${app.spec.displayName} (${app.spec.category}, zeroInternet=${app.spec.isZeroInternet}) ===")
        appendLine("Installed: ${app.installed?.packageId ?: "none"} v${app.installed?.versionName ?: "-"} (#${app.installed?.versionCode ?: 0})")
        appendLine("Installer: ${app.installed?.installerPackageName ?: "none"} | SilentReady=${app.installed?.canSilentUpdate ?: false}")
        appendLine("Cert SHA-256: ${app.installed?.signingCertSha256?.take(24) ?: "none"}")
        val remoteLabel = when {
            app.remote != null -> "${app.remote.tag} (${app.remote.buildType}) code=${app.remote.versionCode ?: "?"} src=${app.remote.source}"
            app.evaluation.status == UpdateStatus.NO_RELEASE_YET -> "no release yet"
            else -> "unchecked"
        }
        appendLine("Remote: $remoteLabel")
        appendLine("Status: ${app.evaluation.status} (${app.evaluation.reason})")
        appendLine()
    }
}

private fun formatBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val mb = bytes / (1024.0 * 1024.0)
    return if (mb >= 1.0) {
        String.format(Locale.US, "%.1f MB", mb)
    } else {
        String.format(Locale.US, "%.0f KB", bytes / 1024.0)
    }
}

private fun formatTimestamp(epochMs: Long): String =
    DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(epochMs))

private fun openUrl(context: Context, url: String) {
    val intent = Intent(Intent.ACTION_VIEW, url.toUri()).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { context.startActivity(intent) }
}
