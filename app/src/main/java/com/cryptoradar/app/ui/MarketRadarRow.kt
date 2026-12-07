package com.cryptoradar.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.cryptoradar.app.domain.model.AiScoreMode
import com.cryptoradar.app.domain.model.SymbolMarketState
import com.cryptoradar.app.ui.theme.RadarAmber
import com.cryptoradar.app.ui.theme.RadarCard
import com.cryptoradar.app.ui.theme.RadarCrash
import com.cryptoradar.app.ui.theme.RadarEmerald
import com.cryptoradar.app.ui.theme.RadarOutline
import com.cryptoradar.app.ui.theme.RadarTextPrimary
import com.cryptoradar.app.ui.theme.RadarTextSecondary

@Composable
fun MarketRadarRow(
    markets: List<SymbolMarketState>,
    scoreMode: AiScoreMode,
    selectedSymbol: String?,
    onScoreModeChange: (AiScoreMode) -> Unit,
    onSelectSymbol: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("全市场极值雷达", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.weight(1f))
            FilterChip(
                selected = scoreMode == AiScoreMode.BOTTOM,
                onClick = { onScoreModeChange(AiScoreMode.BOTTOM) },
                label = { Text("抄底") },
            )
            Spacer(Modifier.width(6.dp))
            FilterChip(
                selected = scoreMode == AiScoreMode.TOP,
                onClick = { onScoreModeChange(AiScoreMode.TOP) },
                label = { Text("逃顶") },
            )
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            item(key = "all_symbols") {
                RadarPill(
                    label = "全部",
                    score = null,
                    selected = selectedSymbol == null,
                    scoreColor = RadarTextSecondary,
                    onClick = { onSelectSymbol("") },
                )
            }
            items(
                items = markets.sortedByDescending { it.scoreFor(scoreMode) ?: -1 },
                key = { it.symbol },
            ) { market ->
                RadarPill(
                    label = market.symbol,
                    score = market.scoreFor(scoreMode),
                    selected = selectedSymbol == market.symbol,
                    scoreColor = if (scoreMode == AiScoreMode.BOTTOM) RadarEmerald else RadarCrash,
                    onClick = { onSelectSymbol(market.symbol) },
                )
            }
        }
    }
}

@Composable
private fun RadarPill(
    label: String,
    score: Int?,
    selected: Boolean,
    scoreColor: androidx.compose.ui.graphics.Color,
    onClick: () -> Unit,
) {
    val hot = score != null && score >= 80
    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.large,
        color = if (selected) RadarCard.copy(alpha = 0.82f) else RadarCard,
        border = BorderStroke(1.dp, if (hot) RadarAmber else RadarOutline),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label.take(8), style = MaterialTheme.typography.labelMedium, color = RadarTextPrimary)
            Text(
                text = score?.let { "%02d".format(it) } ?: "—",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = when {
                    hot -> RadarAmber
                    score == null -> RadarTextSecondary
                    else -> scoreColor
                },
            )
        }
    }
}

private fun SymbolMarketState.scoreFor(mode: AiScoreMode): Int? = when (mode) {
    AiScoreMode.BOTTOM -> score?.totalScore
    AiScoreMode.TOP -> topScore?.totalScore
}
