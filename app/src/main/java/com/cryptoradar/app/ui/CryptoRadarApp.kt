package com.cryptoradar.app.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.cryptoradar.app.R
import com.cryptoradar.app.data.local.ResearchBundleIntegrityChecker
import com.cryptoradar.app.data.local.ResearchBundleLoader
import com.cryptoradar.app.data.local.ResearchBundleLoadResult
import com.cryptoradar.app.data.repository.SnapshotExporter
import com.cryptoradar.app.ui.components.RadarIcon
import com.cryptoradar.app.ui.components.RadarIconKind
import com.cryptoradar.app.ui.theme.RadarBackground
import com.cryptoradar.app.ui.theme.RadarCard
import com.cryptoradar.app.ui.theme.RadarEmerald
import com.cryptoradar.app.ui.theme.RadarOutline
import com.cryptoradar.app.ui.theme.RadarTextSecondary
import com.cryptoradar.app.worker.BottomMonitorWorker
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext

private enum class RadarDestination { DASHBOARD, SETTINGS, RESEARCH }

/** Foreground REST refresh cadence while the dashboard is resumed. */
private const val FOREGROUND_REFRESH_INTERVAL_MILLIS = 5L * 60L * 1_000L

@Composable
fun CryptoRadarApp(
    viewModel: RadarViewModel,
    requestedSymbol: String?,
    onRequestedSymbolHandled: () -> Unit,
    onRunTestAlert: () -> UUID,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    // Resolved in composable scope so configuration changes (locale, font scale) are picked up.
    val testDoneMessage = stringResource(R.string.msg_test_done)
    val testFailedFallback = stringResource(
        R.string.msg_test_failed,
        stringResource(R.string.error_network_generic),
    )
    val testBlockedMessage = stringResource(R.string.msg_test_blocked)
    // The loader keeps the failure reason (missing asset vs. malformed JSON) so
    // the research page can tell the user what is actually broken. Parsing the
    // ~260 KB frozen asset happens off the main thread and is memoized process-wide.
    val researchLoadResult by produceState<ResearchBundleLoadResult?>(initialValue = null) {
        value = withContext(Dispatchers.IO) { ResearchBundleLoader.load(context) }
    }
    val researchBundle = (researchLoadResult as? ResearchBundleLoadResult.Loaded)?.bundle
    val researchIntegrity = remember(researchLoadResult) {
        ResearchBundleIntegrityChecker.assess(researchLoadResult)
    }
    val researchLoadError = researchLoadResult?.let(::describeResearchLoadFailure)
    // The drift monitor (A-06.2) needs the read-only research bundle for the
    // expectations and the app's own Room snapshots for the observation.
    LaunchedEffect(researchBundle) { viewModel.setResearchBundle(researchBundle) }
    LaunchedEffect(researchIntegrity) { viewModel.setResearchIntegrity(researchIntegrity) }
    val driftAssessments by viewModel.driftAssessments.collectAsStateWithLifecycle()
    val driftReviewText by viewModel.driftReviewText.collectAsStateWithLifecycle()
    val admissionFacts = remember(researchBundle) { buildAdmissionFacts(researchBundle) }
    // App 1.1: the research odds card matches the live bottom score band.
    val liveBottomScores = remember(uiState.markets) {
        uiState.markets.mapNotNull { market ->
            market.score?.totalScore?.let { market.symbol to it }
        }.toMap()
    }
    val exportScope = rememberCoroutineScope()
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { }
    val onExportSnapshots: () -> Unit = {
        exportScope.launch {
            try {
                val csv = viewModel.exportSnapshotsCsv()
                val json = viewModel.exportSnapshotsJson()
                exportLauncher.launch(SnapshotExporter.writeAndShare(context, csv, json).chooser)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                Toast.makeText(context, "快照导出失败，请检查设备剩余空间后重试", Toast.LENGTH_LONG).show()
            }
        }
    }
    val onExportRiskAudit: () -> Unit = {
        exportScope.launch {
            try {
                val csv = viewModel.exportRiskAuditCsv()
                val json = viewModel.exportRiskAuditJson()
                exportLauncher.launch(
                    SnapshotExporter.writeAndShare(
                        context,
                        csv,
                        json,
                        prefix = "risk_audit",
                        chooserTitle = "导出本地风险审计（JSON/CSV）",
                    ).chooser,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                Toast.makeText(context, "风险审计导出失败，请检查设备剩余空间后重试", Toast.LENGTH_LONG).show()
            }
        }
    }
    var destination by rememberSaveable { mutableStateOf(RadarDestination.DASHBOARD) }
    var notificationsEnabled by remember { mutableStateOf(hasNotificationAccess(context)) }
    var runTestAfterPermission by remember { mutableStateOf(false) }
    var testWorkId by remember { mutableStateOf<UUID?>(null) }
    var testStatusMessage by remember { mutableStateOf<String?>(null) }
    var testStatusIsError by remember { mutableStateOf(false) }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        notificationsEnabled = hasNotificationAccess(context)
        if (granted && runTestAfterPermission) testWorkId = onRunTestAlert()
        runTestAfterPermission = false
    }

    LaunchedEffect(Unit) {
        if (needsNotificationPermission(context)) {
            permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    LaunchedEffect(requestedSymbol) {
        if (requestedSymbol != null) destination = RadarDestination.DASHBOARD
    }
    LaunchedEffect(testWorkId) {
        val id = testWorkId ?: return@LaunchedEffect
        testStatusMessage = null
        WorkManager.getInstance(context).getWorkInfoByIdFlow(id).collect { info ->
            when (info?.state) {
                WorkInfo.State.SUCCEEDED -> {
                    testStatusIsError = false
                    testStatusMessage = testDoneMessage
                }
                WorkInfo.State.FAILED -> {
                    testStatusIsError = true
                    testStatusMessage = info.outputData.getString(BottomMonitorWorker.KEY_ERROR)
                        ?: testFailedFallback
                }
                else -> Unit
            }
            // Clearing the key cancels this effect once the worker reaches a terminal state.
            if (info?.state?.isFinished == true) testWorkId = null
        }
    }
    val refreshScope = rememberCoroutineScope()
    LifecycleResumeEffect(Unit) {
        notificationsEnabled = hasNotificationAccess(context)
        // The WebSocket only refreshes the last price; the 200D SMA, the Wilder RSI and the
        // trend/vol inputs all come from the REST daily candles. Without this the dashboard
        // would keep scoring against a candle history that silently goes stale on a screen
        // that stays open for hours.
        val refreshJob = refreshScope.launch {
            while (true) {
                delay(FOREGROUND_REFRESH_INTERVAL_MILLIS)
                viewModel.scanNow()
            }
        }
        onPauseOrDispose { refreshJob.cancel() }
    }

    val runTest: () -> Unit = {
        when {
            notificationsEnabled -> testWorkId = onRunTestAlert()
            needsNotificationPermission(context) -> {
                runTestAfterPermission = true
                permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
            else -> {
                // Permission granted but the user turned notifications off in system settings.
                testStatusIsError = true
                testStatusMessage = testBlockedMessage
            }
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = RadarBackground,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            NavigationBar(containerColor = RadarCard) {
                NavigationBarItem(
                    selected = destination == RadarDestination.DASHBOARD,
                    onClick = { destination = RadarDestination.DASHBOARD },
                    icon = {
                        RadarIcon(
                            kind = RadarIconKind.Target,
                            tint = if (destination == RadarDestination.DASHBOARD) RadarEmerald else RadarTextSecondary,
                            size = 22.dp,
                        )
                    },
                    label = { Text(stringResource(R.string.nav_dashboard)) },
                    colors = navigationItemColors(),
                )
                NavigationBarItem(
                    selected = destination == RadarDestination.SETTINGS,
                    onClick = { destination = RadarDestination.SETTINGS },
                    icon = {
                        RadarIcon(
                            kind = RadarIconKind.Advanced,
                            tint = if (destination == RadarDestination.SETTINGS) RadarEmerald else RadarTextSecondary,
                            size = 22.dp,
                        )
                    },
                    label = { Text(stringResource(R.string.nav_settings)) },
                    colors = navigationItemColors(),
                )
                NavigationBarItem(
                    selected = destination == RadarDestination.RESEARCH,
                    onClick = { destination = RadarDestination.RESEARCH },
                    icon = {
                        RadarIcon(
                            kind = RadarIconKind.Ledger,
                            tint = if (destination == RadarDestination.RESEARCH) RadarEmerald else RadarTextSecondary,
                            size = 22.dp,
                        )
                    },
                    label = { Text(stringResource(R.string.nav_research)) },
                    colors = navigationItemColors(),
                )
            }
        },
    ) { innerPadding ->
        Box(modifier = Modifier.fillMaxSize()) {
            when (destination) {
                RadarDestination.DASHBOARD -> RadarHomeScreen(
                    uiState = uiState,
                    onRefresh = { viewModel.scanNow() },
                    onAddSymbol = viewModel::addSymbol,
                    onClearAddError = viewModel::clearAddSymbolError,
                    onRemoveSymbol = viewModel::removeSymbol,
                    onUpdateBatchStrategy = viewModel::updateBatchStrategy,
                    onSwitchNode = { destination = RadarDestination.SETTINGS },
                    requestedSymbol = requestedSymbol,
                    onRequestedSymbolHandled = onRequestedSymbolHandled,
                    onDeepSeekAudit = viewModel::requestDeepSeekAudit,
                    onApplyAiSuggestedTiers = viewModel::applyAiSuggestedTiers,
                    modifier = Modifier.padding(innerPadding),
                )
                RadarDestination.RESEARCH -> ResearchScreen(
                    bundle = researchBundle,
                    liveBottomScores = liveBottomScores,
                    loadError = researchLoadError,
                    driftAssessments = driftAssessments,
                    onExportSnapshots = onExportSnapshots,
                    driftReviewText = driftReviewText,
                    onDriftReview = { symbol -> viewModel.requestDriftReview(symbol) },
                    admissionFacts = admissionFacts,
                    isAuditing = uiState.isResearchAuditing,
                    auditText = uiState.researchAuditText,
                    auditIsError = uiState.researchAuditIsError,
                    onResearchAudit = { snapshot, facts, target ->
                        viewModel.requestResearchAudit(snapshot, facts, target)
                    },
                    integrityReport = researchIntegrity,
                    modifier = Modifier.padding(innerPadding).statusBarsPadding(),
                )
                RadarDestination.SETTINGS -> SettingsScreen(
                    uiState = uiState,
                    notificationsEnabled = notificationsEnabled,
                    onAlertThresholdChange = viewModel::updateAlertScoreThreshold,
                    onTopAlertThresholdChange = viewModel::updateTopAlertThreshold,
                    onFlashCrashThresholdChange = viewModel::updateFlashCrashThreshold,
                    onBackgroundScanIntervalChange = viewModel::updateBackgroundScanInterval,
                    onTradingDisciplineChange = viewModel::updateTradingDiscipline,
                    onHoldRiskChange = viewModel::updateHoldRisk,
                    onSavePositionBudget = viewModel::updatePositionBudget,
                    onSaveLocalPositions = viewModel::updateLocalPositions,
                    onAllowOverBudgetChange = viewModel::updateAllowOverBudgetPosition,
                    onS1TargetVolChange = viewModel::updateS1TargetVolCeiling,
                    onExecutionCostChange = viewModel::updateExecutionCostSettings,
                    onSaveNetwork = viewModel::updateNetworkEndpoints,
                    onResetNetwork = viewModel::resetNetworkEndpoints,
                    onSaveDeepSeek = viewModel::updateDeepSeekSettings,
                    onRunTestAlert = runTest,
                    testStatusMessage = testStatusMessage,
                    testStatusIsError = testStatusIsError,
                    onTestStatusShown = { testStatusMessage = null },
                    onExportRiskAudit = onExportRiskAudit,
                    modifier = Modifier.padding(innerPadding).statusBarsPadding(),
                )
            }
        }
    }
}

@Composable
private fun navigationItemColors() = NavigationBarItemDefaults.colors(
    selectedIconColor = RadarEmerald,
    selectedTextColor = RadarEmerald,
    indicatorColor = RadarEmerald.copy(alpha = 0.12f),
    unselectedIconColor = RadarTextSecondary,
    unselectedTextColor = RadarTextSecondary,
)

private fun needsNotificationPermission(context: Context): Boolean {
    return Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
        PackageManager.PERMISSION_GRANTED
}

private fun hasNotificationAccess(context: Context): Boolean {
    return !needsNotificationPermission(context) &&
        NotificationManagerCompat.from(context).areNotificationsEnabled()
}
