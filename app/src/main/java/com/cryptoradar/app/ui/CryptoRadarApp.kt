package com.cryptoradar.app.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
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
import com.cryptoradar.app.domain.model.ResearchFreshness
import com.cryptoradar.app.ui.components.RadarIcon
import com.cryptoradar.app.ui.components.RadarIconKind
import com.cryptoradar.app.ui.theme.RadarBackground
import com.cryptoradar.app.ui.theme.RadarCard
import com.cryptoradar.app.ui.theme.RadarEmerald
import com.cryptoradar.app.ui.theme.RadarTextSecondary
import com.cryptoradar.app.worker.BottomMonitorWorker
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class RadarDestination { OVERVIEW, MARKET, SETTINGS, RESEARCH }

/** Foreground REST refresh cadence while the app is resumed. */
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
    val testDoneMessage = stringResource(R.string.msg_test_done)
    val testFailedFallback = stringResource(
        R.string.msg_test_failed,
        stringResource(R.string.error_network_generic),
    )
    val testBlockedMessage = stringResource(R.string.msg_test_blocked)
    val researchLoadResult by produceState<ResearchBundleLoadResult?>(initialValue = null) {
        value = withContext(Dispatchers.IO) { ResearchBundleLoader.load(context) }
    }
    val researchBundle = (researchLoadResult as? ResearchBundleLoadResult.Loaded)?.bundle
    // Only assess after the asset has actually loaded: an initial null is "loading",
    // not a corrupt bundle. Otherwise every cold start flashes an INVALID alert and
    // writes a false research-invalid audit event before the valid load completes.
    val researchIntegrity = remember(researchLoadResult) {
        researchLoadResult?.let { ResearchBundleIntegrityChecker.assess(it) }
    }
    val researchLoadError = researchLoadResult?.let(::describeResearchLoadFailure)
    LaunchedEffect(researchBundle) { viewModel.setResearchBundle(researchBundle) }
    LaunchedEffect(researchIntegrity) {
        researchIntegrity?.let { viewModel.setResearchIntegrity(it) }
    }
    val driftAssessments by viewModel.driftAssessments.collectAsStateWithLifecycle()
    val driftReviewText by viewModel.driftReviewText.collectAsStateWithLifecycle()
    val admissionFacts = remember(researchBundle) { buildAdmissionFacts(researchBundle) }
    val liveBottomScores = remember(uiState.markets) {
        uiState.markets.mapNotNull { market ->
            market.score?.totalScore?.let { market.symbol to it }
        }.map { (symbol, score) -> symbol to score }.toMap()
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
    var destination by rememberSaveable { mutableStateOf(RadarDestination.OVERVIEW) }
    var pendingMarketSymbol by rememberSaveable { mutableStateOf<String?>(null) }
    var settingsInitialSection by rememberSaveable { mutableStateOf<String?>(null) }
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
        if (requestedSymbol != null) destination = RadarDestination.MARKET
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
            if (info?.state?.isFinished == true) testWorkId = null
        }
    }
    val refreshScope = rememberCoroutineScope()
    LifecycleResumeEffect(Unit) {
        notificationsEnabled = hasNotificationAccess(context)
        // Read-only account stream is foreground-only; it pauses on pause/dispose.
        viewModel.setAccountForeground(true)
        val refreshJob = refreshScope.launch {
            while (true) {
                delay(FOREGROUND_REFRESH_INTERVAL_MILLIS)
                viewModel.scanNow()
            }
        }
        onPauseOrDispose {
            refreshJob.cancel()
            viewModel.setAccountForeground(false)
        }
    }

    val runTest: () -> Unit = {
        when {
            notificationsEnabled -> testWorkId = onRunTestAlert()
            needsNotificationPermission(context) -> {
                runTestAfterPermission = true
                permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
            else -> {
                testStatusIsError = true
                testStatusMessage = testBlockedMessage
            }
        }
    }
    val researchIssue = remember(researchIntegrity) {
        when {
            researchIntegrity == null -> null
            !researchIntegrity.isValid -> "快照校验失败，研究参考停用"
            researchIntegrity.freshness == ResearchFreshness.EXPIRED -> "快照已过期，研究参考停用"
            else -> null
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = RadarBackground,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            NavigationBar(containerColor = RadarCard) {
                NavigationBarItem(
                    selected = destination == RadarDestination.OVERVIEW,
                    onClick = { destination = RadarDestination.OVERVIEW },
                    icon = {
                        RadarIcon(
                            kind = RadarIconKind.Target,
                            tint = if (destination == RadarDestination.OVERVIEW) RadarEmerald else RadarTextSecondary,
                            size = 22.dp,
                        )
                    },
                    label = { Text("总览") },
                    colors = navigationItemColors(),
                )
                NavigationBarItem(
                    selected = destination == RadarDestination.MARKET,
                    onClick = { destination = RadarDestination.MARKET },
                    icon = {
                        RadarIcon(
                            kind = RadarIconKind.Chart,
                            tint = if (destination == RadarDestination.MARKET) RadarEmerald else RadarTextSecondary,
                            size = 22.dp,
                        )
                    },
                    label = { Text("市场") },
                    colors = navigationItemColors(),
                )
                val settingsSelected = destination == RadarDestination.SETTINGS ||
                    destination == RadarDestination.RESEARCH
                NavigationBarItem(
                    selected = settingsSelected,
                    onClick = { destination = RadarDestination.SETTINGS },
                    icon = {
                        RadarIcon(
                            kind = RadarIconKind.Advanced,
                            tint = if (settingsSelected) RadarEmerald else RadarTextSecondary,
                            size = 22.dp,
                        )
                    },
                    label = { Text("设置") },
                    colors = navigationItemColors(),
                )
            }
        },
    ) { innerPadding ->
        Box(modifier = Modifier.fillMaxSize()) {
            when (destination) {
                RadarDestination.OVERVIEW -> OverviewScreen(
                    uiState = uiState,
                    researchIssue = researchIssue,
                    onRefreshAccount = {
                        if (uiState.accountHasCredentials) viewModel.refreshAccount() else viewModel.scanNow()
                    },
                    onConnectAccountEntry = {
                        settingsInitialSection = "ACCOUNT"
                        destination = RadarDestination.SETTINGS
                    },
                    onOpenAiSettings = {
                        settingsInitialSection = "AI"
                        destination = RadarDestination.SETTINGS
                    },
                    onPrepareAccountAnalysis = { ready -> viewModel.prepareAccountAnalysis(ready) },
                    onConfirmAccountAnalysis = viewModel::confirmAccountAnalysis,
                    onCancelAccountAnalysisPreview = viewModel::cancelAccountAnalysisPreview,
                    onOpenSymbol = { symbol ->
                        if (uiState.markets.any { it.symbol.equals(symbol, ignoreCase = true) }) {
                            pendingMarketSymbol = symbol
                        }
                        destination = RadarDestination.MARKET
                    },
                    onClearAccountHistory = viewModel::clearAccountHistory,
                    modifier = Modifier.padding(innerPadding).statusBarsPadding(),
                )
                RadarDestination.MARKET -> MarketScreen(
                    uiState = uiState,
                    onRefresh = { viewModel.scanNow() },
                    onAddSymbol = viewModel::addSymbol,
                    onClearAddError = viewModel::clearAddSymbolError,
                    onRemoveSymbol = viewModel::removeSymbol,
                    onDeepSeekAudit = viewModel::requestDeepSeekAudit,
                    onApplyAiSuggestedTiers = viewModel::applyAiSuggestedTiers,
                    onUpdateBatchStrategy = viewModel::updateBatchStrategy,
                    requestedSymbol = requestedSymbol ?: pendingMarketSymbol,
                    onRequestedSymbolHandled = {
                        if (requestedSymbol != null) onRequestedSymbolHandled()
                        pendingMarketSymbol = null
                    },
                    modifier = Modifier.padding(innerPadding).statusBarsPadding(),
                )
                RadarDestination.SETTINGS -> SettingsScreen23(
                    uiState = uiState,
                    notificationsEnabled = notificationsEnabled,
                    onAlertThresholdChange = viewModel::updateAlertScoreThreshold,
                    onTopAlertThresholdChange = viewModel::updateTopAlertThreshold,
                    onFlashCrashThresholdChange = viewModel::updateFlashCrashThreshold,
                    onBackgroundScanIntervalChange = viewModel::updateBackgroundScanInterval,
                    onTradingDisciplineChange = viewModel::updateTradingDiscipline,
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
                    onExportSnapshots = onExportSnapshots,
                    onOpenResearch = { destination = RadarDestination.RESEARCH },
                    onConnectAccount = { apiKey, secret, passphrase, alias, onResult ->
                        viewModel.connectAccount(apiKey, secret, passphrase, alias, onResult)
                    },
                    onDisconnectAccount = viewModel::disconnectAccount,
                    onRefreshAccount = viewModel::refreshAccount,
                    onAccountAiConsentChange = viewModel::updateAccountAiConsent,
                    initialSection = settingsInitialSection,
                    onInitialSectionHandled = { settingsInitialSection = null },
                    modifier = Modifier.padding(innerPadding).statusBarsPadding(),
                )
                RadarDestination.RESEARCH -> {
                    BackHandler { destination = RadarDestination.SETTINGS }
                    ResearchScreen(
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
                        // Reserve room for the floating back button in the parent Box so it
                        // never covers the admission banner on the first research card.
                        modifier = Modifier
                            .padding(innerPadding)
                            .statusBarsPadding()
                            .padding(top = 44.dp),
                    )
                    TextButton(
                        onClick = { destination = RadarDestination.SETTINGS },
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .statusBarsPadding()
                            .padding(8.dp)
                            .background(RadarCard, RoundedCornerShape(10.dp)),
                    ) { Text("‹ 返回设置", color = RadarEmerald) }
                }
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
