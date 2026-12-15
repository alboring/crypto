package com.cryptoradar.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.cryptoradar.app.R
import com.cryptoradar.app.ui.components.RadarIcon
import com.cryptoradar.app.ui.components.RadarIconKind
import com.cryptoradar.app.ui.theme.RadiusCard
import com.cryptoradar.app.ui.theme.RadarClay
import com.cryptoradar.app.ui.theme.SpaceLg
import com.cryptoradar.app.ui.theme.SpaceMd
import com.cryptoradar.app.ui.theme.SpaceSm
import com.cryptoradar.app.data.local.CryptoRadarSettings
import com.cryptoradar.app.domain.engine.BottomBatchCalculator
import com.cryptoradar.app.domain.engine.CostAwareExecutionOverlay
import com.cryptoradar.app.domain.engine.TopBatchCalculator
import com.cryptoradar.app.domain.model.BottomBatchPlan
import com.cryptoradar.app.domain.model.CostAwareDistributionOverlay
import com.cryptoradar.app.domain.model.CostAwareEntryOverlay
import com.cryptoradar.app.domain.model.ExecutionFillMode
import com.cryptoradar.app.domain.model.OkxAccountRegion
import com.cryptoradar.app.domain.model.AiSuggestedTier
import com.cryptoradar.app.domain.model.BatchCalculatorMode
import com.cryptoradar.app.domain.model.BatchPlanAuditSnapshot
import com.cryptoradar.app.domain.model.BatchPlanAuditTier
import com.cryptoradar.app.domain.model.SymbolMarketState
import com.cryptoradar.app.domain.model.TopBatchPlan
import com.cryptoradar.app.ui.theme.RadarAmber
import com.cryptoradar.app.ui.theme.RadarCard
import com.cryptoradar.app.ui.theme.RadarCardRaised
import com.cryptoradar.app.ui.theme.RadarCrash
import com.cryptoradar.app.ui.theme.RadarEmerald
import com.cryptoradar.app.ui.theme.RadarOutline
import com.cryptoradar.app.ui.theme.RadarSheet
import com.cryptoradar.app.ui.theme.RadarTextSecondary
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.roundToInt

private enum class BatchMode { ENTRY, DISTRIBUTION }
private enum class DistributionInput { COINS, USDT_VALUE }
private enum class StrategyPreset { CONSERVATIVE, BALANCED, AGGRESSIVE }

private val batchQuantityFormat: DecimalFormat by lazy {
    DecimalFormat("#,##0.########", DecimalFormatSymbols.getInstance(Locale.US))
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun BatchCalculatorCard(
    market: SymbolMarketState,
    firstOrderDiscountPercent: Int,
    stepDeclinePercent: Int,
    tierCount: Int,
    onPlanSnapshotChanged: (BatchPlanAuditSnapshot) -> Unit,
    onStrategyChange: (Int, Int, Int) -> Unit,
    onClearAiTiers: () -> Unit,
    /** App 1.0: "one click into the calculator" amount (null = no request). */
    prefillEntryBudgetUsdt: Double? = null,
    /** Changes on every request so the same amount can be applied twice. */
    prefillRequestId: Long = 0L,
    /** App 2.1: local-only cost-estimate settings. The overlay never places orders. */
    costRegion: OkxAccountRegion = OkxAccountRegion.GLOBAL_REGULAR,
    costFillMode: ExecutionFillMode = ExecutionFillMode.MAKER_LIMIT,
    tailBrakeActive: Boolean = false,
) {
    val price = market.latestPrice?.takeIf { it.isFinite() && it > 0.0 }
    val haptics = LocalHapticFeedback.current
    val clipboardManager = LocalContext.current.getSystemService(ClipboardManager::class.java)
    var mode by rememberSaveable(market.symbol) { mutableStateOf(BatchMode.ENTRY) }
    var entryBudget by rememberSaveable(market.symbol) { mutableStateOf("1000") }
    var positionInput by rememberSaveable(market.symbol) { mutableStateOf("") }
    var positionInputMode by rememberSaveable(market.symbol) { mutableStateOf(DistributionInput.COINS) }
    var showStrategySettings by rememberSaveable(market.symbol) { mutableStateOf(false) }
    // App 1.0: apply the cockpit "available space" amount as the entry budget.
    LaunchedEffect(prefillRequestId) {
        val amount = prefillEntryBudgetUsdt ?: return@LaunchedEffect
        if (prefillRequestId > 0L && amount > 0.0) {
            entryBudget = formatDecimal(amount, 2)
            mode = BatchMode.ENTRY
        }
    }
    LaunchedEffect(market.appliedAiTierMode, market.appliedAiSuggestedTiers) {
        when (market.appliedAiTierMode) {
            BatchCalculatorMode.ENTRY -> mode = BatchMode.ENTRY
            BatchCalculatorMode.DISTRIBUTION -> mode = BatchMode.DISTRIBUTION
            null -> Unit
        }
    }
    val activeCalculatorMode = if (mode == BatchMode.ENTRY) {
        BatchCalculatorMode.ENTRY
    } else {
        BatchCalculatorMode.DISTRIBUTION
    }
    val appliedAiTiers = market.appliedAiSuggestedTiers.takeIf {
        market.appliedAiTierMode == activeCalculatorMode
    }
    val entryPlan = if (price == null) null else {
        BottomBatchCalculator.parseTotalFundsInput(entryBudget)?.let {
            BottomBatchCalculator.calculate(
                symbol = market.symbol,
                basePrice = price,
                totalFundsUsdt = it,
                firstOrderDiscountPercent = firstOrderDiscountPercent,
                stepDeclinePercent = stepDeclinePercent,
                tierCount = tierCount,
                tierOverrides = appliedAiTiers,
            )
        }
    }
    val distributionPlan = if (price == null) null else {
        TopBatchCalculator.parsePositionInput(positionInput)?.let {
            TopBatchCalculator.calculate(
                symbol = market.symbol,
                basePrice = price,
                positionInput = it,
                inputIsUsdtValue = positionInputMode == DistributionInput.USDT_VALUE,
                tierOverrides = appliedAiTiers,
            )
        }
    }
    val entryOverlay = entryPlan?.let {
        CostAwareExecutionOverlay.evaluateEntry(
            plan = it,
            meta = market.instrumentMeta,
            region = costRegion,
            fillMode = costFillMode,
            tailBrakeActive = tailBrakeActive,
        )
    }
    val distributionOverlay = distributionPlan?.let {
        CostAwareExecutionOverlay.evaluateDistribution(
            plan = it,
            meta = market.instrumentMeta,
            region = costRegion,
            fillMode = costFillMode,
            tailBrakeActive = tailBrakeActive,
        )
    }
    val auditPlan = when (mode) {
        BatchMode.ENTRY -> BatchPlanAuditSnapshot(
            mode = BatchCalculatorMode.ENTRY,
            basePrice = price,
            tiers = entryPlan?.tiers.orEmpty().map { tier ->
                BatchPlanAuditTier(
                    level = tier.level,
                    price = tier.limitPrice,
                    discountPercent = tier.discountPercent,
                    weightPercent = tier.weightPercent,
                    amountUsdt = tier.allocatedUsdt,
                    quantity = tier.quantity,
                )
            },
        )
        BatchMode.DISTRIBUTION -> BatchPlanAuditSnapshot(
            mode = BatchCalculatorMode.DISTRIBUTION,
            basePrice = price,
            tiers = distributionPlan?.tiers.orEmpty().map { tier ->
                BatchPlanAuditTier(
                    level = tier.level,
                    price = tier.targetPrice,
                    discountPercent = tier.discountPercent,
                    weightPercent = tier.weightPercent,
                    amountUsdt = tier.proceedsUsdt,
                    quantity = tier.quantity,
                )
            },
        )
    }
    LaunchedEffect(auditPlan) { onPlanSnapshotChanged(auditPlan) }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(RadiusCard),
        border = BorderStroke(1.dp, RadarOutline),
        colors = CardDefaults.cardColors(containerColor = RadarCard),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(SpaceLg),
            verticalArrangement = Arrangement.spacedBy(SpaceMd),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                RadarIcon(kind = RadarIconKind.Wallet, tint = RadarClay, plate = true)
                Spacer(Modifier.width(SpaceSm))
                Text(
                    stringResource(R.string.batch_calculator_title),
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                IconButton(onClick = { showStrategySettings = true }) {
                    RadarIcon(kind = RadarIconKind.Advanced, tint = RadarTextSecondary, size = 20.dp)
                }
            }
            if (!appliedAiTiers.isNullOrEmpty()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.ai_tiers_applied),
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.labelSmall,
                        color = RadarEmerald,
                    )
                    TextButton(onClick = onClearAiTiers) {
                        Text(stringResource(R.string.ai_tiers_reset))
                    }
                }
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = mode == BatchMode.ENTRY,
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        mode = BatchMode.ENTRY
                    },
                    label = { Text(stringResource(R.string.calculator_mode_bottom)) },
                    modifier = Modifier.weight(1f),
                )
                FilterChip(
                    selected = mode == BatchMode.DISTRIBUTION,
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        mode = BatchMode.DISTRIBUTION
                    },
                    label = { Text(stringResource(R.string.calculator_mode_top)) },
                    modifier = Modifier.weight(1f),
                )
            }

            if (price == null) {
                Text(stringResource(R.string.batch_price_unavailable), color = RadarTextSecondary)
            } else if (mode == BatchMode.ENTRY) {
                OutlinedTextField(
                    value = entryBudget,
                    onValueChange = { entryBudget = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text(stringResource(R.string.batch_funds_label)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                )
                if (entryPlan == null) {
                    Text(stringResource(R.string.batch_invalid_funds), color = RadarCrash)
                } else {
                    EntryPlanTable(entryPlan)
                    entryOverlay?.let { CostOverlayEntrySummary(it) }
                    val copyText = entryPlanCopyText(entryPlan)
                    Button(
                        onClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            clipboardManager?.setPrimaryClip(ClipData.newPlainText("CryptoRadar entry plan", copyText))
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(stringResource(R.string.batch_copy)) }
                }
            } else {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = positionInputMode == DistributionInput.COINS,
                        onClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            positionInputMode = DistributionInput.COINS
                        },
                        label = { Text(stringResource(R.string.batch_top_input_coins)) },
                        modifier = Modifier.weight(1f),
                    )
                    FilterChip(
                        selected = positionInputMode == DistributionInput.USDT_VALUE,
                        onClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            positionInputMode = DistributionInput.USDT_VALUE
                        },
                        label = { Text(stringResource(R.string.batch_top_input_value)) },
                        modifier = Modifier.weight(1f),
                    )
                }
                OutlinedTextField(
                    value = positionInput,
                    onValueChange = { positionInput = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = {
                        Text(
                            if (positionInputMode == DistributionInput.COINS) {
                                stringResource(R.string.batch_top_coins_label, market.symbol)
                            } else {
                                stringResource(R.string.batch_top_value_label)
                            },
                        )
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                )
                if (distributionPlan == null) {
                    Text(stringResource(R.string.batch_top_invalid_position), color = RadarCrash)
                } else {
                    DistributionPlanTable(distributionPlan)
                    distributionOverlay?.let { CostOverlayDistributionSummary(it) }
                    val copyText = distributionPlanCopyText(distributionPlan)
                    Button(
                        onClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            clipboardManager?.setPrimaryClip(ClipData.newPlainText("CryptoRadar distribution plan", copyText))
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text(stringResource(R.string.batch_top_copy)) }
                }
            }
        }
    }

    if (showStrategySettings) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showStrategySettings = false },
            sheetState = sheetState,
            containerColor = RadarSheet,
        ) {
            StrategySettingsSheet(
                firstOrderDiscountPercent = firstOrderDiscountPercent,
                stepDeclinePercent = stepDeclinePercent,
                tierCount = tierCount,
                onApply = onStrategyChange,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun EntryPlanTable(plan: BottomBatchPlan) {
    Column(verticalArrangement = Arrangement.spacedBy(0.dp)) {
        PlanTableHeader(
            stringResource(R.string.batch_table_tier),
            stringResource(R.string.batch_table_price),
            stringResource(R.string.batch_table_amount),
            stringResource(R.string.batch_table_quantity),
        )
        HorizontalDivider(color = RadarOutline)
        plan.tiers.forEach { tier ->
            PlanTableRow(
                first = "${tier.level}档 · ${formatPercent(tier.weightPercent)}%",
                second = formatPrice(tier.limitPrice),
                third = formatUsdt(tier.allocatedUsdt),
                fourth = formatQuantity(tier.quantity),
                accent = RadarEmerald,
            )
        }
        HorizontalDivider(color = RadarOutline)
        SummaryRow(
            stringResource(R.string.batch_avg_cost),
            "${formatPrice(plan.averageCost)} USDT",
            RadarEmerald,
        )
    }
}

@Composable
private fun DistributionPlanTable(plan: TopBatchPlan) {
    Column(verticalArrangement = Arrangement.spacedBy(0.dp)) {
        PlanTableHeader(
            stringResource(R.string.batch_table_tier),
            stringResource(R.string.batch_table_price),
            stringResource(R.string.batch_table_quantity),
            stringResource(R.string.batch_table_proceeds),
        )
        HorizontalDivider(color = RadarOutline)
        plan.tiers.forEach { tier ->
            PlanTableRow(
                first = "${tier.level}档 · ${formatPercent(tier.weightPercent)}%",
                second = formatPrice(tier.targetPrice),
                third = formatQuantity(tier.quantity),
                fourth = formatUsdt(tier.proceedsUsdt),
                accent = RadarCrash,
            )
        }
        HorizontalDivider(color = RadarOutline)
        SummaryRow(
            stringResource(R.string.batch_top_avg_and_proceeds),
            "${formatPrice(plan.averageSellPrice)} USDT · ${formatUsdt(plan.totalProceedsUsdt)} USDT",
            RadarCrash,
        )
    }
}

@Composable
private fun PlanTableHeader(first: String, second: String, third: String, fourth: String) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
        listOf(first, second, third, fourth).forEachIndexed { index, value ->
            Text(
                text = value,
                modifier = Modifier.weight(if (index == 0) 1.05f else 1f),
                style = MaterialTheme.typography.labelSmall,
                color = RadarTextSecondary,
                textAlign = if (index == 0) TextAlign.Start else TextAlign.End,
            )
        }
    }
}

@Composable
private fun PlanTableRow(first: String, second: String, third: String, fourth: String, accent: androidx.compose.ui.graphics.Color) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(first, modifier = Modifier.weight(1.05f), style = MaterialTheme.typography.labelSmall, color = accent)
        Text(second, modifier = Modifier.weight(1f), style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.End)
        Text(third, modifier = Modifier.weight(1f), style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.End)
        Text(fourth, modifier = Modifier.weight(1f), style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.End)
    }
}

@Composable
private fun SummaryRow(label: String, value: String, color: androidx.compose.ui.graphics.Color) {
    Column(modifier = Modifier.fillMaxWidth().padding(top = 9.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = RadarTextSecondary)
        Text(value, style = MaterialTheme.typography.bodyMedium, color = color, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun StrategySettingsSheet(
    firstOrderDiscountPercent: Int,
    stepDeclinePercent: Int,
    tierCount: Int,
    onApply: (Int, Int, Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHapticFeedback.current
    var firstDiscount by remember(firstOrderDiscountPercent) { mutableFloatStateOf(firstOrderDiscountPercent.toFloat()) }
    var stepDecline by remember(stepDeclinePercent) { mutableFloatStateOf(stepDeclinePercent.toFloat()) }
    var tiers by remember(tierCount) { mutableFloatStateOf(tierCount.toFloat()) }
    var firstTick by remember { mutableIntStateOf(firstDiscount.roundToInt()) }
    var stepTick by remember { mutableIntStateOf(stepDecline.roundToInt()) }
    var tierTick by remember { mutableIntStateOf(tiers.roundToInt()) }

    Column(
        modifier = modifier
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.batch_strategy_title), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Text(stringResource(R.string.batch_strategy_presets), style = MaterialTheme.typography.titleSmall)
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(
                selected = firstOrderDiscountPercent == 3 && stepDeclinePercent == 6 && tierCount == 5,
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    firstDiscount = 3f
                    stepDecline = 6f
                    tiers = 5f
                    onApply(3, 6, 5)
                },
                label = { Text(stringResource(R.string.batch_preset_conservative)) },
                modifier = Modifier.weight(1f),
            )
            FilterChip(
                selected = firstOrderDiscountPercent == 0 && stepDeclinePercent == 5 && tierCount == 4,
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    firstDiscount = 0f
                    stepDecline = 5f
                    tiers = 4f
                    onApply(0, 5, 4)
                },
                label = { Text(stringResource(R.string.batch_preset_balanced)) },
                modifier = Modifier.weight(1f),
            )
            FilterChip(
                selected = firstOrderDiscountPercent == 0 && stepDeclinePercent == 3 && tierCount == 3,
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    firstDiscount = 0f
                    stepDecline = 3f
                    tiers = 3f
                    onApply(0, 3, 3)
                },
                label = { Text(stringResource(R.string.batch_preset_aggressive)) },
                modifier = Modifier.weight(1f),
            )
        }
        StrategySlider(
            title = stringResource(R.string.batch_first_discount_label, firstDiscount.roundToInt()),
            value = firstDiscount,
            valueRange = 0f..10f,
            steps = 9,
            currentTick = firstTick,
            onTick = { tick ->
                if (tick != firstTick) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                firstTick = tick
                firstDiscount = tick.toFloat()
            },
            onFinished = { onApply(firstDiscount.roundToInt(), stepDecline.roundToInt(), tiers.roundToInt()) },
        )
        StrategySlider(
            title = stringResource(R.string.batch_step_decline_label, stepDecline.roundToInt()),
            value = stepDecline,
            valueRange = 1f..10f,
            steps = 8,
            currentTick = stepTick,
            onTick = { tick ->
                if (tick != stepTick) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                stepTick = tick
                stepDecline = tick.toFloat()
            },
            onFinished = { onApply(firstDiscount.roundToInt(), stepDecline.roundToInt(), tiers.roundToInt()) },
        )
        StrategySlider(
            title = stringResource(R.string.batch_tier_count_label, tiers.roundToInt()),
            value = tiers,
            valueRange = 2f..6f,
            steps = 3,
            currentTick = tierTick,
            onTick = { tick ->
                if (tick != tierTick) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                tierTick = tick
                tiers = tick.toFloat()
            },
            onFinished = { onApply(firstDiscount.roundToInt(), stepDecline.roundToInt(), tiers.roundToInt()) },
        )
        Text(
            stringResource(R.string.batch_strategy_top_note),
            style = MaterialTheme.typography.bodySmall,
            color = RadarTextSecondary,
        )
        Spacer(modifier = Modifier.height(8.dp))
    }
}

@Composable
private fun StrategySlider(
    title: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int,
    currentTick: Int,
    onTick: (Int) -> Unit,
    onFinished: () -> Unit,
) {
    Column {
        Text(title, style = MaterialTheme.typography.bodySmall)
        Slider(
            value = value,
            onValueChange = { onTick(it.roundToInt()) },
            onValueChangeFinished = onFinished,
            valueRange = valueRange,
            steps = steps,
        )
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(valueRange.start.roundToInt().toString(), style = MaterialTheme.typography.labelSmall, color = RadarTextSecondary)
            Text(valueRange.endInclusive.roundToInt().toString(), style = MaterialTheme.typography.labelSmall, color = RadarTextSecondary)
        }
    }
}

private fun entryPlanCopyText(plan: BottomBatchPlan): String = buildString {
    appendLine("${plan.symbol} 分批抄底挂单方案")
    appendLine("P0 ${formatPrice(plan.basePrice)} · 本金 ${formatUsdt(plan.totalFundsUsdt)} USDT")
    plan.tiers.forEach { tier ->
        appendLine("${tier.level}档 ${formatPercent(tier.weightPercent)}% · 折扣 ${formatPercent(tier.discountPercent)}% · ${formatPrice(tier.limitPrice)} · ${formatUsdt(tier.allocatedUsdt)} USDT · ${formatQuantity(tier.quantity)}")
    }
    appendLine("综合持仓均价 ${formatPrice(plan.averageCost)} · 累计 ${formatQuantity(plan.totalQuantity)} ${plan.symbol}")
}

private fun distributionPlanCopyText(plan: TopBatchPlan): String = buildString {
    appendLine("${plan.symbol} 分批止盈方案")
    appendLine("P0 ${formatPrice(plan.basePrice)} · 持仓 ${formatQuantity(plan.totalPositionQuantity)} ${plan.symbol}")
    plan.tiers.forEach { tier ->
        appendLine("${tier.level}档 ${formatPercent(tier.weightPercent)}% · 折扣 ${formatPercent(tier.discountPercent)}% · ${formatPrice(tier.targetPrice)} · ${formatQuantity(tier.quantity)} ${plan.symbol} · ${formatUsdt(tier.proceedsUsdt)} USDT")
    }
    appendLine("综合卖出均价 ${formatPrice(plan.averageSellPrice)} · 预计落袋 ${formatUsdt(plan.totalProceedsUsdt)} USDT")
}

@Composable
private fun CostOverlayEntrySummary(overlay: CostAwareEntryOverlay) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(
            text = stringResource(R.string.cost_overlay_title),
            style = MaterialTheme.typography.labelMedium,
            color = RadarTextSecondary,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            text = stringResource(
                R.string.cost_overlay_region,
                overlay.region.label,
                overlay.fillMode.label,
                overlay.liquidityTier.label,
            ),
            style = MaterialTheme.typography.labelSmall,
            color = RadarTextSecondary,
        )
        Text(
            text = stringResource(R.string.cost_overlay_entry_net_avg, overlay.netEffectiveAvgPrice?.let(::formatPrice) ?: "—"),
            style = MaterialTheme.typography.bodySmall,
            color = RadarEmerald,
        )
        Text(
            text = stringResource(
                R.string.cost_overlay_amounts,
                formatPercent(overlay.executionRatio * 100.0),
                formatUsdt(overlay.executedNotionalUsdt),
                formatUsdt(overlay.plannedNotionalUsdt),
                formatUsdt(overlay.residualUsdt),
            ),
            style = MaterialTheme.typography.labelSmall,
            color = RadarTextSecondary,
        )
        Text(
            text = stringResource(
                R.string.cost_overlay_fees,
                formatUsdt(overlay.totalFeeUsdt),
                formatUsdt(overlay.totalSlippageUsdt),
                formatPercent(overlay.totalFrictionBps),
            ),
            style = MaterialTheme.typography.labelSmall,
            color = RadarTextSecondary,
        )
        val skipped = overlay.tiers.filterNot { it.executable }
        if (skipped.isNotEmpty()) {
            Text(
                text = stringResource(
                    R.string.cost_overlay_skipped,
                    skipped.joinToString("；") { "L${it.level} ${it.skipReason.orEmpty()}" },
                ),
                style = MaterialTheme.typography.labelSmall,
                color = RadarAmber,
            )
        }
        overlay.twapReason?.let { reason ->
            Text(
                text = reason,
                style = MaterialTheme.typography.labelSmall,
                color = RadarAmber,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
private fun CostOverlayDistributionSummary(overlay: CostAwareDistributionOverlay) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(
            text = stringResource(R.string.cost_overlay_title),
            style = MaterialTheme.typography.labelMedium,
            color = RadarTextSecondary,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            text = stringResource(
                R.string.cost_overlay_region,
                overlay.region.label,
                overlay.fillMode.label,
                overlay.liquidityTier.label,
            ),
            style = MaterialTheme.typography.labelSmall,
            color = RadarTextSecondary,
        )
        Text(
            text = stringResource(R.string.cost_overlay_dist_net_avg, overlay.netAvgSellPrice?.let(::formatPrice) ?: "—"),
            style = MaterialTheme.typography.bodySmall,
            color = RadarCrash,
        )
        Text(
            text = stringResource(
                R.string.cost_overlay_sell_amounts,
                formatPercent(overlay.executionRatio * 100.0),
                formatQuantity(overlay.residualQuantity),
            ),
            style = MaterialTheme.typography.labelSmall,
            color = RadarTextSecondary,
        )
        Text(
            text = stringResource(
                R.string.cost_overlay_fees,
                formatUsdt(overlay.totalFeeUsdt),
                formatUsdt(overlay.totalSlippageUsdt),
                formatPercent(overlay.totalFrictionBps),
            ),
            style = MaterialTheme.typography.labelSmall,
            color = RadarTextSecondary,
        )
        val skipped = overlay.tiers.filterNot { it.executable }
        if (skipped.isNotEmpty()) {
            Text(
                text = stringResource(
                    R.string.cost_overlay_skipped,
                    skipped.joinToString("；") { "L${it.level} ${it.skipReason.orEmpty()}" },
                ),
                style = MaterialTheme.typography.labelSmall,
                color = RadarAmber,
            )
        }
        overlay.twapReason?.let { reason ->
            Text(
                text = reason,
                style = MaterialTheme.typography.labelSmall,
                color = RadarAmber,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

private fun formatPrice(value: Double): String {
    if (!value.isFinite()) return "—"
    val absolute = abs(value)
    if (absolute >= 1.0e12 || (absolute > 0.0 && absolute < 1.0e-12)) {
        return String.format(Locale.US, "%.3e", value)
    }
    val fractionDigits = when {
        absolute >= 1_000.0 -> 2
        absolute >= 1.0 -> 4
        absolute >= 0.01 -> 6
        absolute == 0.0 -> 8
        else -> (-floor(log10(absolute)).toInt() + 3).coerceIn(8, 18)
    }
    return String.format(Locale.US, "%,.${fractionDigits}f", value)
        .trimEnd('0')
        .trimEnd('.')
}
private fun formatUsdt(value: Double): String = String.format(Locale.US, "%.2f", value)
private fun formatPercent(value: Double): String = String.format(Locale.US, "%.1f", value)
private fun formatQuantity(value: Double): String = batchQuantityFormat.format(value)
