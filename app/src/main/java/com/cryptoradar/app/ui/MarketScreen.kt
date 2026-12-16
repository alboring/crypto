package com.cryptoradar.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.cryptoradar.app.domain.model.AiAuditRequestContext
import com.cryptoradar.app.domain.model.AiScoreMode
import com.cryptoradar.app.domain.model.AiSuggestedTier
import com.cryptoradar.app.domain.model.BatchCalculatorMode
import com.cryptoradar.app.domain.model.DataQualityStatus
import com.cryptoradar.app.domain.model.SymbolMarketState
import com.cryptoradar.app.ui.components.RadarCardTitle
import com.cryptoradar.app.ui.components.RadarIcon
import com.cryptoradar.app.ui.components.RadarIconKind
import com.cryptoradar.app.ui.components.RadarPill
import com.cryptoradar.app.ui.components.RadarSurface
import com.cryptoradar.app.ui.theme.RadarAmber
import com.cryptoradar.app.ui.theme.RadarCrash
import com.cryptoradar.app.ui.theme.RadarDown
import com.cryptoradar.app.ui.theme.RadarEmerald
import com.cryptoradar.app.ui.theme.RadarTextPrimary
import com.cryptoradar.app.ui.theme.RadarTextSecondary
import com.cryptoradar.app.ui.theme.RadarUp
import java.util.Locale

private fun fmtPrice(value: Double?): String = when {
    value == null || !value.isFinite() || value <= 0.0 -> "—"
    value >= 1000.0 -> String.format(Locale.US, "%,.2f", value)
    value >= 1.0 -> String.format(Locale.US, "%.4f", value)
    else -> String.format(Locale.US, "%.6f", value)
}

/** App 2.3 market tab: watchlist only (no account equity); coin detail holds score/chart/calculator. */
@Composable
fun MarketScreen(
    uiState: RadarUiState,
    onRefresh: () -> Unit,
    onAddSymbol: (String, () -> Unit) -> Unit,
    onClearAddError: () -> Unit,
    onRemoveSymbol: (String) -> Unit,
    onDeepSeekAudit: (String, AiAuditRequestContext) -> Unit,
    onApplyAiSuggestedTiers: (String, BatchCalculatorMode?, List<AiSuggestedTier>?) -> Unit,
    onUpdateBatchStrategy: (Int, Int, Int) -> Unit,
    requestedSymbol: String? = null,
    onRequestedSymbolHandled: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    var scoreMode by rememberSaveable { mutableStateOf(AiScoreMode.BOTTOM) }
    var selectedSymbol by rememberSaveable { mutableStateOf<String?>(null) }
    var showAddDialog by rememberSaveable { mutableStateOf(false) }
    var addInput by rememberSaveable { mutableStateOf("") }
    var pendingDelete by rememberSaveable { mutableStateOf<String?>(null) }

    LaunchedEffect(showAddDialog) { if (showAddDialog) onClearAddError() }
    val requestedPresent = requestedSymbol != null && uiState.markets.any { it.symbol == requestedSymbol }
    LaunchedEffect(requestedSymbol, requestedPresent) {
        if (requestedSymbol != null && requestedPresent) {
            selectedSymbol = requestedSymbol
            onRequestedSymbolHandled()
        }
    }

    BackHandler(enabled = selectedSymbol != null) { selectedSymbol = null }
    val selectedMarket = selectedSymbol?.let { symbol -> uiState.markets.firstOrNull { it.symbol == symbol } }
    if (selectedSymbol != null && selectedMarket != null) {
        val market = selectedMarket
        LazyColumn(
            modifier = modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "detail_header") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { selectedSymbol = null }) { Text("‹ 市场") }
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "${market.symbol} 详情",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = RadarTextPrimary,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            item(key = "detail_card") {
                MarketCard(
                    market = market,
                    bottomAlertThreshold = uiState.settings.alertScoreThreshold,
                    topAlertThreshold = uiState.settings.topAlertThreshold,
                    batchFirstOrderDiscountPercent = uiState.settings.batchFirstOrderDiscountPercent,
                    batchStepDeclinePercent = uiState.settings.batchStepDeclinePercent,
                    batchTierCount = uiState.settings.batchTierCount,
                    scoreMode = scoreMode,
                    onScoreModeChange = { scoreMode = it },
                    expanded = true,
                    isStale = market.symbol in uiState.staleSymbols,
                    onToggle = { selectedSymbol = null },
                    onLongClick = { pendingDelete = market.symbol },
                    onDelete = { pendingDelete = market.symbol },
                    onDeepSeekAudit = onDeepSeekAudit,
                    onApplyAiSuggestedTiers = onApplyAiSuggestedTiers,
                    onUpdateBatchStrategy = onUpdateBatchStrategy,
                    hasDeepSeekKey = uiState.settings.deepseekApiKey.isNotBlank(),
                    costRegion = uiState.settings.okxAccountRegion,
                    costFillMode = uiState.settings.executionFillMode,
                )
            }
        }
        if (pendingDelete != null) {
            AlertDialog(
                onDismissRequest = { pendingDelete = null },
                title = { Text("移出观察列表") },
                text = { Text("将 ${pendingDelete.orEmpty()} 从市场观察列表移除？") },
                confirmButton = {
                    TextButton(onClick = {
                        pendingDelete?.let(onRemoveSymbol)
                        pendingDelete = null
                        selectedSymbol = null
                    }) { Text("移除") }
                },
                dismissButton = { TextButton(onClick = { pendingDelete = null }) { Text("取消") } },
            )
        }
        return
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "market_header") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "市场",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = RadarTextPrimary,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onRefresh) { Text(if (uiState.isScanning) "刷新中…" else "刷新") }
                TextButton(onClick = { showAddDialog = true }) { Text("+ 添加") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = scoreMode == AiScoreMode.BOTTOM,
                    onClick = { scoreMode = AiScoreMode.BOTTOM },
                    label = { Text("底部评分") },
                )
                FilterChip(
                    selected = scoreMode == AiScoreMode.TOP,
                    onClick = { scoreMode = AiScoreMode.TOP },
                    label = { Text("顶部评分") },
                )
            }
        }
        if (uiState.markets.isEmpty()) {
            item(key = "market_empty") {
                RadarSurface {
                    RadarCardTitle("观察列表为空")
                    Text("点击右上角添加币种。", style = MaterialTheme.typography.bodySmall, color = RadarTextSecondary)
                }
            }
        }
        items(items = uiState.markets, key = { it.symbol }) { market ->
            MarketRow(
                market = market,
                scoreMode = scoreMode,
                stale = market.symbol in uiState.staleSymbols,
                bottomAlertThreshold = uiState.settings.alertScoreThreshold,
                topAlertThreshold = uiState.settings.topAlertThreshold,
                onClick = { selectedSymbol = market.symbol },
            )
        }
    }

    if (showAddDialog) {
        AlertDialog(
            onDismissRequest = { showAddDialog = false },
            title = { Text("添加币种") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(
                        value = addInput,
                        onValueChange = { addInput = it.uppercase(Locale.US).take(16) },
                        singleLine = true,
                        label = { Text("例如 BTC、ETH 或 SOL") },
                    )
                    uiState.addSymbolError?.let { error ->
                        Text(error, style = MaterialTheme.typography.labelSmall, color = RadarCrash)
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    onAddSymbol(addInput) {
                        addInput = ""
                        showAddDialog = false
                    }
                }, enabled = !uiState.isAddingSymbol) { Text(if (uiState.isAddingSymbol) "验证中…" else "添加") }
            },
            dismissButton = { TextButton(onClick = { showAddDialog = false }) { Text("取消") } },
        )
    }
}

@Composable
private fun MarketRow(
    market: SymbolMarketState,
    scoreMode: AiScoreMode,
    stale: Boolean,
    bottomAlertThreshold: Int,
    topAlertThreshold: Int,
    onClick: () -> Unit,
) {
    val score = if (scoreMode == AiScoreMode.BOTTOM) market.score?.totalScore else market.topScore?.totalScore
    // Same zone semantics as the detail card: green entry only at/above the bottom alert
    // threshold, red exit only at/above the top alert threshold, amber in the watch band.
    val scoreColor = when {
        score == null -> RadarTextSecondary
        scoreMode == AiScoreMode.BOTTOM -> bottomZoneColor(score, bottomAlertThreshold)
        else -> topZoneColor(score, topAlertThreshold)
    }
    val change = market.change24hPercent
    val qualityProblem = stale || (market.dataQuality?.status != null &&
        market.dataQuality?.status != DataQualityStatus.HEALTHY)
    RadarSurface {
        Row(
            modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        market.symbol,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = RadarTextPrimary,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        fmtPrice(market.latestPrice) + " USDT",
                        style = MaterialTheme.typography.bodyMedium,
                        color = RadarTextPrimary,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        change?.let { String.format(Locale.US, "%+.2f%%", it) } ?: "24h —",
                        style = MaterialTheme.typography.labelMedium,
                        color = when {
                            change == null -> RadarTextSecondary
                            change > 0.0 -> RadarUp
                            change < 0.0 -> RadarDown
                            else -> RadarTextSecondary
                        },
                    )
                }
                Text(
                    buildString {
                        append("趋势：")
                        append(
                            when (market.trendVolPositionCap?.trendUp) {
                                true -> "向上"
                                false -> "走弱"
                                null -> "—"
                            },
                        )
                        append(" · 波动率上限 ")
                        append(
                            market.trendVolPositionCap?.let {
                                String.format(Locale.US, "%.0f%%", it.targetVolUsed * 100.0)
                            } ?: "—",
                        )
                        if (market.trendVolPositionCap?.tailBrakeActive == true) append(" · 风险刹车")
                        if (qualityProblem) append(" · 数据异常")
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = if (qualityProblem) RadarAmber else RadarTextSecondary,
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    score?.toString() ?: "—",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = scoreColor,
                )
                RadarPill(
                    text = if (scoreMode == AiScoreMode.BOTTOM) "底部分" else "顶部分",
                    tone = scoreColor,
                )
            }
        }
    }
}
