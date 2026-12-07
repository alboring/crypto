package com.cryptoradar.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.cryptoradar.app.R
import com.cryptoradar.app.domain.engine.BottomBatchCalculator
import com.cryptoradar.app.domain.engine.TopBatchCalculator
import com.cryptoradar.app.domain.model.BottomBatchPlan
import com.cryptoradar.app.domain.model.SymbolMarketState
import com.cryptoradar.app.domain.model.TopBatchPlan
import com.cryptoradar.app.ui.theme.RadarCardRaised
import com.cryptoradar.app.ui.theme.RadarSheet
import com.cryptoradar.app.ui.theme.RadarCrash
import com.cryptoradar.app.ui.theme.RadarEmerald
import com.cryptoradar.app.ui.theme.RadarOutline
import com.cryptoradar.app.ui.theme.RadarTextSecondary
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale

private enum class CalculatorMode { BOTTOM, TOP }
private enum class PositionInputMode { COINS, USDT_VALUE }

private val quantityFormat: DecimalFormat by lazy {
    DecimalFormat("#,##0.########", DecimalFormatSymbols.getInstance(Locale.US))
}

@Suppress("DEPRECATION")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BottomBatchCalculatorSheet(
    market: SymbolMarketState,
    onDismiss: () -> Unit,
) {
    val basePrice = remember(market.symbol) {
        market.latestPrice
            ?: market.score?.mayerDimension?.latestPrice
            ?: market.topScore?.mayerDimension?.latestPrice
            ?: 0.0
    }
    var mode by rememberSaveable(market.symbol) { mutableStateOf(CalculatorMode.BOTTOM) }
    var totalFunds by rememberSaveable(market.symbol) { mutableStateOf("1000") }
    var positionInput by rememberSaveable(market.symbol) { mutableStateOf("") }
    var positionInputMode by rememberSaveable(market.symbol) { mutableStateOf(PositionInputMode.COINS) }
    // Re-keying on the inputs clears the copied state as soon as the displayed plan changes.
    var copied by remember(market.symbol, mode, totalFunds, positionInput, positionInputMode) {
        mutableStateOf(false)
    }
    val clipboardManager = LocalClipboardManager.current

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = RadarSheet,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(start = 20.dp, end = 20.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = if (mode == CalculatorMode.BOTTOM) {
                    stringResource(R.string.batch_title, market.symbol)
                } else {
                    stringResource(R.string.batch_top_title, market.symbol)
                },
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = if (mode == CalculatorMode.BOTTOM) {
                    stringResource(R.string.batch_desc)
                } else {
                    stringResource(R.string.batch_top_desc)
                },
                style = MaterialTheme.typography.bodySmall,
                color = RadarTextSecondary,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CalculatorModeChip(
                    label = stringResource(R.string.calculator_mode_bottom),
                    selected = mode == CalculatorMode.BOTTOM,
                    modifier = Modifier.weight(1f),
                    onClick = { mode = CalculatorMode.BOTTOM },
                )
                CalculatorModeChip(
                    label = stringResource(R.string.calculator_mode_top),
                    selected = mode == CalculatorMode.TOP,
                    modifier = Modifier.weight(1f),
                    onClick = { mode = CalculatorMode.TOP },
                )
            }

            Surface(color = RadarCardRaised, shape = MaterialTheme.shapes.medium) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(stringResource(R.string.batch_base_price), color = RadarTextSecondary)
                    Text(formatMarketPrice(basePrice), fontWeight = FontWeight.SemiBold)
                }
            }

            if (mode == CalculatorMode.BOTTOM) {
                BottomBatchContent(
                    symbol = market.symbol,
                    basePrice = basePrice,
                    totalFunds = totalFunds,
                    onTotalFundsChange = { totalFunds = it },
                    copied = copied,
                    onCopy = { text ->
                        clipboardManager.setText(AnnotatedString(text))
                        copied = true
                    },
                )
                Text(
                    text = stringResource(R.string.batch_disclaimer),
                    style = MaterialTheme.typography.labelSmall,
                    color = RadarTextSecondary,
                )
            } else {
                TopBatchContent(
                    symbol = market.symbol,
                    basePrice = basePrice,
                    positionInput = positionInput,
                    onPositionInputChange = { positionInput = it },
                    inputMode = positionInputMode,
                    onInputModeChange = { positionInputMode = it },
                    copied = copied,
                    onCopy = { text ->
                        clipboardManager.setText(AnnotatedString(text))
                        copied = true
                    },
                )
                Text(
                    text = stringResource(R.string.batch_top_disclaimer),
                    style = MaterialTheme.typography.labelSmall,
                    color = RadarTextSecondary,
                )
            }

            HorizontalAccent()
        }
    }
}

@Composable
private fun CalculatorModeChip(
    label: String,
    selected: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(12.dp)
    Surface(
        modifier = modifier.clip(shape).clickable(onClick = onClick),
        color = if (selected) RadarEmerald.copy(alpha = 0.16f) else RadarCardRaised,
        shape = shape,
    ) {
        Box(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 11.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = if (selected) RadarEmerald else RadarTextSecondary,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            )
        }
    }
}

@Composable
private fun BottomBatchContent(
    symbol: String,
    basePrice: Double,
    totalFunds: String,
    onTotalFundsChange: (String) -> Unit,
    copied: Boolean,
    onCopy: (String) -> Unit,
) {
    val amount = BottomBatchCalculator.parseTotalFundsInput(totalFunds)
    val plan = amount?.let { BottomBatchCalculator.calculate(symbol, basePrice, it) }

    OutlinedTextField(
        value = totalFunds,
        onValueChange = onTotalFundsChange,
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        label = { Text(stringResource(R.string.batch_funds_label)) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        supportingText = { Text(stringResource(R.string.batch_funds_supporting)) },
    )

    if (plan == null) {
        Text(
            text = stringResource(R.string.batch_invalid_funds),
            color = RadarCrash,
            style = MaterialTheme.typography.bodySmall,
        )
    } else {
        val copyText = buildCopyText(plan)
        plan.tiers.forEach { tier ->
            Surface(color = RadarCardRaised, shape = MaterialTheme.shapes.medium) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            stringResource(R.string.batch_tier_title, tier.level, tier.allocationPercent),
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text("${formatUsdt(tier.allocatedUsdt)} USDT", color = RadarEmerald)
                    }
                    Text(
                        stringResource(
                            R.string.batch_tier_detail,
                            tier.drawdownPercent,
                            formatMarketPrice(tier.limitPrice),
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = RadarTextSecondary,
                    )
                    Text(
                        stringResource(R.string.batch_tier_quantity, formatQuantity(tier.quantity), symbol),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }

        Surface(
            color = RadarEmerald.copy(alpha = 0.12f),
            shape = MaterialTheme.shapes.large,
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SummaryRow(stringResource(R.string.batch_avg_cost), formatMarketPrice(plan.averageCost))
                SummaryRow(
                    stringResource(R.string.batch_total_quantity),
                    "${formatQuantity(plan.totalQuantity)} $symbol",
                )
                SummaryRow(
                    stringResource(R.string.batch_safety_discount),
                    "${formatPercent(plan.safetyDiscountPercent)}%",
                )
            }
        }

        Button(
            onClick = { onCopy(copyText) },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                if (copied) stringResource(R.string.batch_copied)
                else stringResource(R.string.batch_copy),
            )
        }
    }
}

@Composable
private fun TopBatchContent(
    symbol: String,
    basePrice: Double,
    positionInput: String,
    onPositionInputChange: (String) -> Unit,
    inputMode: PositionInputMode,
    onInputModeChange: (PositionInputMode) -> Unit,
    copied: Boolean,
    onCopy: (String) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FilterChip(
            selected = inputMode == PositionInputMode.COINS,
            onClick = { onInputModeChange(PositionInputMode.COINS) },
            label = { Text(stringResource(R.string.batch_top_input_coins)) },
            modifier = Modifier.weight(1f),
        )
        FilterChip(
            selected = inputMode == PositionInputMode.USDT_VALUE,
            onClick = { onInputModeChange(PositionInputMode.USDT_VALUE) },
            label = { Text(stringResource(R.string.batch_top_input_value)) },
            modifier = Modifier.weight(1f),
        )
    }

    OutlinedTextField(
        value = positionInput,
        onValueChange = onPositionInputChange,
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        label = {
            Text(
                stringResource(
                    if (inputMode == PositionInputMode.COINS) {
                        R.string.batch_top_coins_label
                    } else {
                        R.string.batch_top_value_label
                    },
                    symbol,
                ),
            )
        },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        supportingText = { Text(stringResource(R.string.batch_top_input_supporting)) },
    )

    val amount = TopBatchCalculator.parsePositionInput(positionInput)
    val plan = amount?.let {
        TopBatchCalculator.calculate(
            symbol = symbol,
            basePrice = basePrice,
            positionInput = it,
            inputIsUsdtValue = inputMode == PositionInputMode.USDT_VALUE,
        )
    }

    if (plan == null) {
        Text(
            text = stringResource(R.string.batch_top_invalid_position),
            color = RadarCrash,
            style = MaterialTheme.typography.bodySmall,
        )
    } else {
        val copyText = buildTopCopyText(plan)
        plan.tiers.forEach { tier ->
            Surface(color = RadarCardRaised, shape = MaterialTheme.shapes.medium) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            stringResource(
                                R.string.batch_top_tier_title,
                                tier.level,
                                tier.allocationPercent,
                            ),
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text("${formatUsdt(tier.proceedsUsdt)} USDT", color = RadarCrash)
                    }
                    Text(
                        stringResource(
                            R.string.batch_top_tier_detail,
                            tier.risePercent,
                            formatMarketPrice(tier.targetPrice),
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = RadarTextSecondary,
                    )
                    Text(
                        stringResource(
                            R.string.batch_top_tier_quantity,
                            formatQuantity(tier.quantity),
                            symbol,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }

        Surface(
            color = RadarCrash.copy(alpha = 0.12f),
            shape = MaterialTheme.shapes.large,
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SummaryRow(
                    stringResource(R.string.batch_top_position_quantity),
                    "${formatQuantity(plan.totalPositionQuantity)} $symbol",
                    color = RadarCrash,
                )
                SummaryRow(
                    stringResource(R.string.batch_top_avg_sell_price),
                    formatMarketPrice(plan.averageSellPrice),
                    color = RadarCrash,
                )
                SummaryRow(
                    stringResource(R.string.batch_top_total_proceeds),
                    "${formatUsdt(plan.totalProceedsUsdt)} USDT",
                    color = RadarCrash,
                )
            }
        }

        Button(
            onClick = { onCopy(copyText) },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                if (copied) stringResource(R.string.batch_top_copied)
                else stringResource(R.string.batch_top_copy),
            )
        }
    }
}

@Composable
private fun SummaryRow(label: String, value: String, color: androidx.compose.ui.graphics.Color = RadarEmerald) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = RadarTextSecondary)
        Text(
            value,
            style = MaterialTheme.typography.bodyMedium,
            color = color,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
private fun HorizontalAccent() {
    Surface(color = RadarOutline, modifier = Modifier.fillMaxWidth().height(1.dp)) {}
}

@Composable
private fun buildCopyText(plan: BottomBatchPlan): String = buildString {
    appendLine(stringResource(R.string.copy_header, plan.symbol))
    appendLine(stringResource(R.string.copy_base_price, formatMarketPrice(plan.basePrice)))
    appendLine(stringResource(R.string.copy_total_funds, formatUsdt(plan.totalFundsUsdt)))
    plan.tiers.forEach { tier ->
        appendLine(
            stringResource(
                R.string.copy_tier,
                tier.level,
                tier.allocationPercent,
                tier.drawdownPercent,
                formatMarketPrice(tier.limitPrice),
                formatUsdt(tier.allocatedUsdt),
                formatQuantity(tier.quantity),
                plan.symbol,
            ),
        )
    }
    appendLine(stringResource(R.string.copy_all_filled))
    appendLine(stringResource(R.string.copy_avg_cost, formatMarketPrice(plan.averageCost)))
    appendLine(stringResource(R.string.copy_total_quantity, formatQuantity(plan.totalQuantity), plan.symbol))
    append(stringResource(R.string.copy_safety_discount, formatPercent(plan.safetyDiscountPercent)))
}

@Composable
private fun buildTopCopyText(plan: TopBatchPlan): String = buildString {
    appendLine(stringResource(R.string.copy_top_header, plan.symbol))
    appendLine(stringResource(R.string.copy_base_price, formatMarketPrice(plan.basePrice)))
    appendLine(
        stringResource(
            R.string.copy_top_position,
            formatQuantity(plan.totalPositionQuantity),
            plan.symbol,
            formatUsdt(plan.currentPositionValueUsdt),
        ),
    )
    plan.tiers.forEach { tier ->
        appendLine(
            stringResource(
                R.string.copy_top_tier,
                tier.level,
                tier.allocationPercent,
                tier.risePercent,
                formatMarketPrice(tier.targetPrice),
                formatQuantity(tier.quantity),
                plan.symbol,
                formatUsdt(tier.proceedsUsdt),
            ),
        )
    }
    appendLine(stringResource(R.string.copy_top_all_filled))
    appendLine(stringResource(R.string.copy_top_average_sell, formatMarketPrice(plan.averageSellPrice)))
    append(stringResource(R.string.copy_top_total_proceeds, formatUsdt(plan.totalProceedsUsdt)))
}

private fun formatUsdt(value: Double): String = String.format(Locale.US, "%.2f", value)
private fun formatPercent(value: Double): String = String.format(Locale.US, "%.2f", value)
private fun formatQuantity(value: Double): String = quantityFormat.format(value)
