package com.cryptoradar.app.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.cryptoradar.app.R
import com.cryptoradar.app.domain.model.AiAuditRequestContext
import com.cryptoradar.app.domain.model.AiSuggestedTier
import com.cryptoradar.app.domain.model.BatchCalculatorMode
import com.cryptoradar.app.domain.model.AiScoreMode
import com.cryptoradar.app.domain.model.WebSocketConnectionState
import com.cryptoradar.app.ui.theme.RadarAmber
import com.cryptoradar.app.domain.engine.PortfolioRiskPlanner
import com.cryptoradar.app.domain.engine.PitMarketNormalizer
import com.cryptoradar.app.domain.engine.TermLabels
import com.cryptoradar.app.ui.theme.RadarBackground
import com.cryptoradar.app.ui.theme.RadarCard
import com.cryptoradar.app.ui.theme.RadarCardRaised
import com.cryptoradar.app.ui.theme.RadarCrash
import com.cryptoradar.app.ui.theme.RadarEmerald
import com.cryptoradar.app.ui.theme.RadarOutline
import com.cryptoradar.app.ui.theme.RadarSheet
import com.cryptoradar.app.ui.theme.RadarTextPrimary
import com.cryptoradar.app.ui.theme.RadarTextSecondary
import com.cryptoradar.app.ui.theme.RadarUp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.launch

private val clockFormat: SimpleDateFormat by lazy { SimpleDateFormat("HH:mm:ss", Locale.CHINA) }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RadarHomeScreen(
    uiState: RadarUiState,
    onRefresh: () -> Unit,
    onAddSymbol: (String, () -> Unit) -> Unit,
    onClearAddError: () -> Unit,
    onRemoveSymbol: (String) -> Unit,
    modifier: Modifier = Modifier,
    requestedSymbol: String? = null,
    onRequestedSymbolHandled: () -> Unit = {},
    onDeepSeekAudit: (String, AiAuditRequestContext) -> Unit = { _, _ -> },
    onApplyAiSuggestedTiers: (String, BatchCalculatorMode?, List<AiSuggestedTier>?) -> Unit = { _, _, _ -> },
    onUpdateBatchStrategy: (Int, Int, Int) -> Unit = { _, _, _ -> },
    /** App 1.0: opens the settings page so the user can switch the data node. */
    onSwitchNode: () -> Unit = {},
) {
    val deepSeekKeyMissingMessage = stringResource(R.string.msg_deepseek_key_missing)
    val aiTierAppliedMessage = stringResource(R.string.ai_tiers_applied_message)
    val aiTierResetMessage = stringResource(R.string.ai_tiers_reset_message)
    var showAddDialog by rememberSaveable { mutableStateOf(false) }
    var expandedSymbol by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingDeleteSymbol by rememberSaveable { mutableStateOf<String?>(null) }
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()
    var scoreMode by rememberSaveable { mutableStateOf(AiScoreMode.BOTTOM) }
    var selectedRadarSymbol by rememberSaveable { mutableStateOf<String?>(null) }

    LaunchedEffect(showAddDialog) {
        if (showAddDialog) onClearAddError()
    }
    // Watch only whether the requested symbol has appeared, not the whole (250ms) market list.
    // `uiState` is a plain value parameter, so reading it inside `snapshotFlow` registers no
    // snapshot read and the flow would never re-evaluate: keying the effect on the derived
    // boolean is what actually makes the notification deep link resolve.
    val requestedSymbolPresent = requestedSymbol != null &&
        uiState.markets.any { it.symbol == requestedSymbol }
    LaunchedEffect(requestedSymbol, requestedSymbolPresent) {
        val symbol = requestedSymbol ?: return@LaunchedEffect
        if (!requestedSymbolPresent) return@LaunchedEffect
        expandedSymbol = symbol
        selectedRadarSymbol = symbol
        onRequestedSymbolHandled()
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = RadarBackground,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = stringResource(R.string.app_name),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                },
                actions = {
                    ConnectionIndicator(
                        state = uiState.connectionState,
                        hasStaleSymbols = uiState.staleSymbols.isNotEmpty(),
                    )
                    IconButton(onClick = { showAddDialog = true }) {
                        Text(
                            text = "+",
                            style = MaterialTheme.typography.headlineMedium,
                            color = RadarEmerald,
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = RadarBackground,
                    titleContentColor = RadarTextPrimary,
                ),
            )
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // App 1.0: always visible data source state with a direct fix entry.
            item(key = "cockpit_status_bar") {
                CockpitStatusBar(
                    state = uiState.connectionState,
                    hasStaleSymbols = uiState.staleSymbols.isNotEmpty(),
                    isScanning = uiState.isScanning,
                    onRetry = onRefresh,
                    onSwitchNode = onSwitchNode,
                )
            }

            item(key = "market_radar_row") {
                MarketRadarRow(
                    markets = uiState.markets,
                    scoreMode = scoreMode,
                    selectedSymbol = selectedRadarSymbol,
                    onScoreModeChange = { scoreMode = it },
                    onSelectSymbol = { symbol ->
                        if (symbol.isBlank()) {
                            selectedRadarSymbol = null
                        } else {
                            selectedRadarSymbol = symbol
                            expandedSymbol = symbol
                        }
                    },
                )
            }
            item(key = "market_overview") {
                MarketOverviewCard(
                    uiState = uiState,
                    onRefresh = onRefresh,
                )
            }

            item(key = "portfolio_risk") {
                val capsBySymbol = uiState.markets.mapNotNull { market ->
                    market.trendVolPositionCap?.let { market.symbol to it }
                }.toMap()
                val summary = remember(
                    capsBySymbol,
                    uiState.settings.totalBudgetUsdt,
                    uiState.settings.s1TargetVolCeiling,
                ) {
                    PortfolioRiskPlanner.summarize(
                        capsBySymbol = capsBySymbol,
                        totalBudgetUsdt = uiState.settings.totalBudgetUsdt,
                        targetVolCeiling = uiState.settings.s1TargetVolCeiling,
                    )
                }
                val worstFrictionBps = remember(
                    capsBySymbol.keys,
                    uiState.settings.okxAccountRegion,
                    uiState.settings.executionFillMode,
                ) {
                    capsBySymbol.keys.maxOfOrNull { symbol ->
                        PortfolioRiskPlanner.estimateRoundTripFrictionBps(
                            region = uiState.settings.okxAccountRegion,
                            fillMode = uiState.settings.executionFillMode,
                            liquidityTier = PitMarketNormalizer.inferLiquidityTier(symbol),
                        )
                    }
                }
                val advice = remember(summary, uiState.settings.positionUsdt, worstFrictionBps) {
                    PortfolioRiskPlanner.assessRebalance(
                        summary = summary,
                        currentPositionUsdt = uiState.settings.positionUsdt,
                        roundTripFrictionBps = worstFrictionBps,
                    )
                }
                val dataQualityBySymbol = uiState.markets.mapNotNull { market ->
                    market.dataQuality?.let { market.symbol to it }
                }.toMap()
                val assetPlan = remember(
                    summary,
                    uiState.settings.assetPositionUsdt,
                    uiState.settings.totalBudgetUsdt,
                    uiState.settings.positionUsdt,
                    worstFrictionBps,
                    dataQualityBySymbol,
                    uiState.staleSymbols,
                ) {
                    PortfolioRiskPlanner.buildAssetRebalancePlan(
                        summary = summary,
                        assetPositionsUsdt = uiState.settings.assetPositionUsdt,
                        totalBudgetUsdt = uiState.settings.totalBudgetUsdt,
                        fallbackTotalPositionUsdt = uiState.settings.positionUsdt,
                        roundTripFrictionBps = worstFrictionBps,
                        dataQualityBySymbol = dataQualityBySymbol,
                        marketDataHoldSymbols = uiState.staleSymbols,
                    )
                }
                PortfolioRiskCard(summary = summary, advice = advice, assetPlan = assetPlan)
            }

            item(key = "data_quality") {
                DataQualityCard(
                    markets = uiState.markets,
                    staleSymbols = uiState.staleSymbols,
                    connectionState = uiState.connectionState,
                )
            }

            uiState.errorMessage?.let { error ->
                item(key = "scan_error") {
                    BannerText(text = error, color = RadarCrash)
                }
            }

            uiState.subscriptionError?.let { error ->
                item(key = "subscription_error") {
                    BannerText(text = error, color = RadarAmber)
                }
            }

            val visibleMarkets = uiState.markets.filter {
                selectedRadarSymbol == null || it.symbol == selectedRadarSymbol
            }
            items(items = visibleMarkets, key = { it.symbol }) { market ->
                MarketCard(
                    market = market,
                    bottomAlertThreshold = uiState.settings.alertScoreThreshold,
                    topAlertThreshold = uiState.settings.topAlertThreshold,
                    batchFirstOrderDiscountPercent = uiState.settings.batchFirstOrderDiscountPercent,
                    batchStepDeclinePercent = uiState.settings.batchStepDeclinePercent,
                    batchTierCount = uiState.settings.batchTierCount,
                    scoreMode = scoreMode,
                    onScoreModeChange = { scoreMode = it },
                    expanded = expandedSymbol == market.symbol,
                    isStale = market.symbol in uiState.staleSymbols,
                    onToggle = {
                        expandedSymbol = if (expandedSymbol == market.symbol) null else market.symbol
                    },
                    onLongClick = { pendingDeleteSymbol = market.symbol },
                    onDelete = { pendingDeleteSymbol = market.symbol },
                    onDeepSeekAudit = { symbol, context ->
                        if (uiState.settings.deepseekApiKey.isBlank()) {
                            coroutineScope.launch {
                                snackbarHostState.showSnackbar(
                                    message = deepSeekKeyMissingMessage,
                                )
                            }
                        } else {
                            onDeepSeekAudit(symbol, context)
                        }
                    },
                    onApplyAiSuggestedTiers = { symbol, mode, tiers ->
                        onApplyAiSuggestedTiers(symbol, mode, tiers)
                        coroutineScope.launch {
                            snackbarHostState.showSnackbar(
                                message = if (tiers == null) aiTierResetMessage else aiTierAppliedMessage,
                            )
                        }
                    },
                    onUpdateBatchStrategy = onUpdateBatchStrategy,
                    hasDeepSeekKey = uiState.settings.deepseekApiKey.isNotBlank(),
                    costRegion = uiState.settings.okxAccountRegion,
                    costFillMode = uiState.settings.executionFillMode,
                )
            }

            if (visibleMarkets.isEmpty()) {
                item(key = "empty_markets") {
                    Card(
                        border = BorderStroke(1.dp, RadarOutline),
                        colors = CardDefaults.cardColors(containerColor = RadarCard),
                        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.empty_markets),
                            modifier = Modifier.padding(22.dp),
                            color = RadarTextSecondary,
                        )
                    }
                }
            }
        }
    }

    if (showAddDialog) {
        AddSymbolDialog(
            isAdding = uiState.isAddingSymbol,
            errorMessage = uiState.addSymbolError,
            onInputChanged = onClearAddError,
            onDismiss = { if (!uiState.isAddingSymbol) showAddDialog = false },
            onConfirm = { symbol ->
                onAddSymbol(symbol) { showAddDialog = false }
            },
        )
    }

    pendingDeleteSymbol?.let { symbol ->
        AlertDialog(
            containerColor = RadarSheet,
            onDismissRequest = { pendingDeleteSymbol = null },
            title = { Text(stringResource(R.string.delete_title, symbol)) },
            text = { Text(stringResource(R.string.delete_text)) },
            confirmButton = {
                TextButton(onClick = {
                    onRemoveSymbol(symbol)
                    if (expandedSymbol == symbol) expandedSymbol = null
                    pendingDeleteSymbol = null
                }) {
                    Text(stringResource(R.string.delete_confirm), color = RadarCrash)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteSymbol = null }) {
                    Text(stringResource(R.string.delete_cancel))
                }
            },
        )
    }

}

@Composable
private fun BannerText(text: String, color: androidx.compose.ui.graphics.Color) {
    Surface(
        color = color.copy(alpha = 0.12f),
        shape = MaterialTheme.shapes.medium,
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(14.dp),
            color = color,
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun ConnectionIndicator(state: WebSocketConnectionState, hasStaleSymbols: Boolean) {
    val transition = rememberInfiniteTransition(label = "connection_breathing")
    val alpha by transition.animateFloat(
        initialValue = 0.35f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1_100),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "connection_alpha",
    )
    val isHealthy = state == WebSocketConnectionState.CONNECTED && !hasStaleSymbols
    val color = when {
        isHealthy -> RadarEmerald
        state == WebSocketConnectionState.CONNECTED -> RadarAmber
        else -> RadarCrash
    }
    val label = when {
        state == WebSocketConnectionState.CONNECTED && hasStaleSymbols ->
            stringResource(R.string.connection_stale)
        state == WebSocketConnectionState.CONNECTED -> stringResource(R.string.connection_live)
        state == WebSocketConnectionState.CONNECTING -> stringResource(R.string.connection_connecting)
        state == WebSocketConnectionState.RECONNECTING -> stringResource(R.string.connection_reconnecting)
        else -> stringResource(R.string.connection_disconnected)
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(horizontal = 4.dp),
    ) {
        Canvas(modifier = Modifier.size(10.dp)) {
            drawCircle(color = color.copy(alpha = alpha))
        }
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = color,
        )
    }
}

@Composable
private fun MarketOverviewCard(uiState: RadarUiState, onRefresh: () -> Unit) {
    val clock = remember { clockFormat }
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        border = BorderStroke(1.dp, RadarOutline),
        colors = CardDefaults.cardColors(containerColor = RadarCardRaised),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                stringResource(R.string.radar_overview_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                FearGreedGauge(value = uiState.fearGreed?.value)
                Spacer(modifier = Modifier.width(18.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = TermLabels.fearGreed(uiState.fearGreed?.classification),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = stringResource(
                            R.string.fng_source,
                            uiState.lastScannedAtMillis?.let { clock.format(Date(it)) }
                                ?: stringResource(R.string.clock_never),
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = RadarTextSecondary,
                    )
                    Text(
                        text = stringResource(
                            R.string.flash_crash_hint,
                            String.format(Locale.US, "%.1f", uiState.settings.flashCrashThresholdPercent),
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = RadarTextSecondary,
                    )
                }
            }
            Spacer(modifier = Modifier.height(14.dp))
            OutlinedButton(
                onClick = onRefresh,
                enabled = !uiState.isScanning,
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (uiState.isScanning) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(17.dp),
                        strokeWidth = 2.dp,
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(stringResource(R.string.refresh_scanning))
                } else {
                    Text(stringResource(R.string.refresh_manual))
                }
            }
        }
    }
}

@Composable
private fun FearGreedGauge(value: Int?) {
    val safeValue = value?.coerceIn(0, 100)
    val gaugeColor = when {
        safeValue == null -> RadarTextSecondary
        safeValue <= 25 -> RadarCrash
        safeValue <= 50 -> RadarAmber
        else -> RadarEmerald
    }
    Box(modifier = Modifier.size(width = 116.dp, height = 86.dp)) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(70.dp),
        ) {
            val strokeWidth = 8.dp.toPx()
            val radius = size.width.coerceAtMost(size.height * 2f) / 2f - strokeWidth
            val center = Offset(size.width / 2f, size.height - 4.dp.toPx())
            val topLeft = Offset(center.x - radius, center.y - radius)
            val arcSize = Size(radius * 2f, radius * 2f)
            drawArc(
                color = RadarTextSecondary.copy(alpha = 0.18f),
                startAngle = 180f,
                sweepAngle = 180f,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = strokeWidth, cap = StrokeCap.Round),
            )
            if (safeValue != null) {
                val fraction = safeValue / 100f
                drawArc(
                    color = gaugeColor,
                    startAngle = 180f,
                    sweepAngle = 180f * fraction,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = strokeWidth, cap = StrokeCap.Round),
                )
                val angle = Math.toRadians((180f + 180f * fraction).toDouble())
                drawLine(
                    color = RadarTextPrimary,
                    start = center,
                    end = Offset(
                        x = center.x + (radius * 0.72f * cos(angle)).toFloat(),
                        y = center.y + (radius * 0.72f * sin(angle)).toFloat(),
                    ),
                    strokeWidth = 2.dp.toPx(),
                    cap = StrokeCap.Round,
                )
                drawCircle(color = RadarTextPrimary, radius = 3.dp.toPx(), center = center)
            }
        }
        Text(
            text = safeValue?.toString() ?: stringResource(R.string.value_placeholder),
            modifier = Modifier.align(Alignment.BottomCenter),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            color = gaugeColor,
        )
    }
}

@Composable
private fun AddSymbolDialog(
    isAdding: Boolean,
    errorMessage: String?,
    onInputChanged: () -> Unit,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var input by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        containerColor = RadarSheet,
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.add_dialog_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = input,
                    onValueChange = {
                        input = it.uppercase(Locale.US).take(24)
                        onInputChanged()
                    },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !isAdding,
                    singleLine = true,
                    label = { Text(stringResource(R.string.add_dialog_label)) },
                    placeholder = { Text(stringResource(R.string.add_dialog_placeholder)) },
                    supportingText = { Text(stringResource(R.string.add_dialog_supporting)) },
                )
                if (errorMessage != null) {
                    Text(
                        text = errorMessage,
                        color = RadarCrash,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(input) },
                enabled = input.isNotBlank() && !isAdding,
            ) {
                if (isAdding) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                } else {
                    Text(stringResource(R.string.add_dialog_confirm))
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !isAdding) {
                Text(stringResource(R.string.delete_cancel))
            }
        },
    )
}

/**
 * App 1.0 cockpit status bar.
 *
 * Always shows the data source state and, when something is wrong, a direct
 * "retry" / "switch node" entry instead of an empty screen.
 */
@Composable
private fun CockpitStatusBar(
    state: WebSocketConnectionState,
    hasStaleSymbols: Boolean,
    isScanning: Boolean,
    onRetry: () -> Unit,
    onSwitchNode: () -> Unit,
) {
    val healthy = state == WebSocketConnectionState.CONNECTED && !hasStaleSymbols
    val label = when {
        healthy && isScanning -> stringResource(R.string.cockpit_status_scanning)
        healthy -> stringResource(R.string.connection_live)
        state == WebSocketConnectionState.CONNECTED -> stringResource(R.string.connection_stale)
        state == WebSocketConnectionState.CONNECTING -> stringResource(R.string.connection_connecting)
        state == WebSocketConnectionState.RECONNECTING -> stringResource(R.string.connection_reconnecting)
        else -> stringResource(R.string.cockpit_status_offline)
    }
    Surface(
        color = if (healthy) RadarEmerald.copy(alpha = 0.12f) else RadarAmber.copy(alpha = 0.14f),
        shape = MaterialTheme.shapes.medium,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.labelMedium,
                color = RadarTextPrimary,
            )
            TextButton(onClick = onRetry) { Text(stringResource(R.string.cockpit_retry)) }
            TextButton(onClick = onSwitchNode) { Text(stringResource(R.string.cockpit_switch_node)) }
        }
    }
}
