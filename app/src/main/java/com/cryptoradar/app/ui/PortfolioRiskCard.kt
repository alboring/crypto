package com.cryptoradar.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.cryptoradar.app.R
import com.cryptoradar.app.domain.model.AssetRebalancePlan
import com.cryptoradar.app.domain.model.PortfolioRiskSummary
import com.cryptoradar.app.domain.model.RebalanceAdvice
import com.cryptoradar.app.ui.components.RadarCardTitle
import com.cryptoradar.app.ui.components.RadarIcon
import com.cryptoradar.app.ui.components.RadarIconKind
import com.cryptoradar.app.ui.components.RadarPill
import com.cryptoradar.app.ui.components.RadarSurface
import com.cryptoradar.app.ui.theme.RadarAmber
import com.cryptoradar.app.ui.theme.RadarClay
import com.cryptoradar.app.ui.theme.RadarCrash
import com.cryptoradar.app.ui.theme.RadarEmerald
import com.cryptoradar.app.ui.theme.RadarTextSecondary
import java.util.Locale

/**
 * App 2.1: read-only portfolio S1+ risk summary.
 *
 * Shows the aggregated reference exposure, the correlation=1 volatility upper bound,
 * each symbol's binding reason and the friction-aware rebalance advice. It never
 * produces an order, never changes a score and never triggers a notification.
 */
@Composable
fun PortfolioRiskCard(
    summary: PortfolioRiskSummary,
    advice: RebalanceAdvice,
    assetPlan: AssetRebalancePlan? = null,
    modifier: Modifier = Modifier,
) {
    RadarSurface(modifier = modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            RadarIcon(kind = RadarIconKind.Shield, tint = RadarClay, size = 18.dp)
            Spacer(Modifier.width(8.dp))
            RadarCardTitle(
                text = stringResource(R.string.portfolio_risk_title),
                modifier = Modifier.weight(1f),
            )
            RadarPill(
                text = String.format(Locale.US, "%.0f%%", summary.targetVolCeiling * 100.0),
                tone = RadarClay,
            )
        }
        Text(
            text = stringResource(
                R.string.portfolio_risk_subtitle,
                String.format(Locale.US, "%.0f", summary.targetVolCeiling * 100.0),
            ),
            style = MaterialTheme.typography.labelSmall,
            color = RadarTextSecondary,
        )
        if (summary.items.isEmpty()) {
            Text(
                text = stringResource(R.string.portfolio_risk_empty),
                style = MaterialTheme.typography.bodySmall,
                color = RadarTextSecondary,
            )
            return@RadarSurface
        }
        Text(
            text = stringResource(
                R.string.portfolio_risk_summary,
                formatPct(summary.totalAllocatedWeight),
                formatPct(summary.cashReserveWeight),
                formatPct(summary.estimatedVolUpperBound),
            ),
            style = MaterialTheme.typography.bodySmall,
            color = RadarEmerald,
            fontWeight = FontWeight.SemiBold,
        )
        if (summary.totalBudgetUsdt != null) {
            Text(
                text = stringResource(
                    R.string.portfolio_risk_summary_budget,
                    formatUsdt(summary.allocatedBudgetUsdt ?: 0.0),
                    formatUsdt(summary.cashReserveUsdt ?: 0.0),
                ),
                style = MaterialTheme.typography.labelSmall,
                color = RadarTextSecondary,
            )
        }
        if (summary.grossCapApplied || summary.volCeilingApplied) {
            Text(
                text = stringResource(R.string.portfolio_risk_scaled),
                style = MaterialTheme.typography.labelSmall,
                color = RadarAmber,
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            summary.items.forEach { item ->
                Text(
                    text = stringResource(
                        R.string.portfolio_item_line,
                        item.symbol,
                        formatPct(item.normalizedWeight),
                        item.capReason,
                    ) + if (item.noAddAllowed) stringResource(R.string.portfolio_item_no_add) else "",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (item.noAddAllowed) RadarAmber else RadarTextSecondary,
                )
            }
        }
        if (assetPlan != null) {
            Text(
                text = assetPlan.assetAllocationStatus,
                style = MaterialTheme.typography.labelSmall,
                color = if (assetPlan.assetAllocationKnown) RadarTextSecondary else RadarAmber,
                fontWeight = FontWeight.SemiBold,
            )
            assetPlan.assetActions.forEach { action ->
                val deltaText = action.deltaWeight?.let { formatSignedPct(it) } ?: "—"
                val currentText = action.currentWeight?.let { formatPct(it) } ?: "—"
                val targetText = action.targetWeight?.let { formatPct(it) } ?: "—"
                Text(
                    text = action.symbol + " · 当前 " + currentText + "% → 参考 " + targetText +
                        "% · Δ " + deltaText + "% · " + action.action.label +
                        (action.reasonCodes.joinToString("、") { it.label }.takeIf { it.isNotBlank() }
                            ?.let { "（" + it + "）" } ?: ""),
                    style = MaterialTheme.typography.labelSmall,
                    color = when (action.action) {
                        com.cryptoradar.app.domain.model.RiskAction.ADD_BLOCKED -> RadarAmber
                        com.cryptoradar.app.domain.model.RiskAction.REDUCE_ONLY -> RadarCrash
                        com.cryptoradar.app.domain.model.RiskAction.DATA_HOLD -> RadarAmber
                        else -> RadarTextSecondary
                    },
                )
            }
            Text(
                text = assetPlan.summaryText,
                style = MaterialTheme.typography.labelSmall,
                color = if (assetPlan.portfolioAddAllowed) RadarEmerald else RadarTextSecondary,
            )
        }
        // App 2.3 fix: when per-asset advice exists, the old total-only advice is not
        // shown next to it to avoid two conflicting recommendations.
        if (assetPlan != null) return@RadarSurface
        val adviceText = if (advice.hasCurrentPosition && advice.deltaWeight != null) {
            stringResource(
                R.string.portfolio_rebalance_current,
                formatPct(advice.currentInvestedWeight ?: 0.0),
                formatPct(advice.targetInvestedWeight),
                formatSignedPct(advice.deltaWeight),
                formatPct(advice.deadbandWeight),
            ) + " · " + advice.reason
        } else {
            stringResource(R.string.portfolio_rebalance_no_position)
        }
        Text(
            text = adviceText,
            style = MaterialTheme.typography.labelSmall,
            color = if (advice.shouldRebalance) RadarAmber else RadarTextSecondary,
        )
    }
}

private fun formatPct(weight: Double): String =
    String.format(Locale.US, "%.1f", weight * 100.0)

private fun formatSignedPct(weight: Double): String =
    String.format(Locale.US, "%+.1f", weight * 100.0)

private fun formatUsdt(value: Double): String =
    String.format(Locale.US, "%.2f", value)
