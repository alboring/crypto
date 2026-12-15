package com.cryptoradar.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.cryptoradar.app.domain.model.DataQualityReason
import com.cryptoradar.app.domain.model.DataQualityStatus
import com.cryptoradar.app.domain.model.SymbolMarketState
import com.cryptoradar.app.domain.model.WebSocketConnectionState
import com.cryptoradar.app.ui.components.RadarCardTitle
import com.cryptoradar.app.ui.components.RadarIcon
import com.cryptoradar.app.ui.components.RadarIconKind
import com.cryptoradar.app.ui.components.RadarPill
import com.cryptoradar.app.ui.components.RadarSurface
import com.cryptoradar.app.ui.theme.RadarAmber
import com.cryptoradar.app.ui.theme.RadarCrash
import com.cryptoradar.app.ui.theme.RadarEmerald
import com.cryptoradar.app.ui.theme.RadarTextSecondary

/**
 * App 2.2 data quality & freshness card (read-only).
 *
 * Discloses price/candle/funding/F&G/instrument-precision quality per symbol and
 * keeps "missing" separate from a real neutral zero. It never changes scoring
 * weights, alert thresholds or places orders.
 */
@Composable
fun DataQualityCard(
    markets: List<SymbolMarketState>,
    staleSymbols: Set<String>,
    connectionState: WebSocketConnectionState,
    modifier: Modifier = Modifier,
) {
    RadarSurface(modifier = modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            RadarIcon(kind = RadarIconKind.Chart, tint = RadarAmber, size = 18.dp)
            Spacer(Modifier.width(8.dp))
            RadarCardTitle(text = "数据质量与新鲜度", modifier = Modifier.weight(1f))
            val connectionLabel = when (connectionState) {
                WebSocketConnectionState.CONNECTED -> "WS 已连接"
                WebSocketConnectionState.CONNECTING -> "WS 连接中"
                WebSocketConnectionState.RECONNECTING -> "WS 重连中"
                WebSocketConnectionState.DISCONNECTED -> "WS 已断开"
            }
            RadarPill(
                text = connectionLabel,
                tone = if (connectionState == WebSocketConnectionState.CONNECTED) RadarEmerald else RadarAmber,
            )
        }
        Text(
            text = "缺失/降级不会被当作真实中性值；数据不足时不更新 S1+ 参考上限并保留上次有效值。",
            style = MaterialTheme.typography.labelSmall,
            color = RadarTextSecondary,
        )
        if (markets.isEmpty()) {
            Text(
                text = "暂无行情数据质量记录",
                style = MaterialTheme.typography.bodySmall,
                color = RadarTextSecondary,
            )
            return@RadarSurface
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            markets.forEach { market ->
                val quality = market.dataQuality
                val wsStale = market.symbol in staleSymbols
                val status = when {
                    quality == null -> DataQualityStatus.UNAVAILABLE
                    wsStale && quality.status.severity < DataQualityStatus.STALE.severity ->
                        DataQualityStatus.STALE
                    else -> quality.status
                }
                val tone = when (status) {
                    DataQualityStatus.HEALTHY -> RadarEmerald
                    DataQualityStatus.DEGRADED -> RadarAmber
                    DataQualityStatus.STALE -> RadarAmber
                    DataQualityStatus.UNAVAILABLE, DataQualityStatus.INVALID -> RadarCrash
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = market.symbol,
                        style = MaterialTheme.typography.titleSmall,
                        color = RadarTextSecondary,
                        modifier = Modifier.width(52.dp),
                    )
                    Text(
                        text = buildString {
                            append(if (quality == null) "尚无质量评估" else quality.summaryText)
                            if (wsStale && quality?.reasonCodes?.contains(DataQualityReason.WS_STALE) != true) {
                                append(" · ").append(DataQualityReason.WS_STALE.label)
                            }
                            append(" · S1+ ").append(
                                when {
                                    quality == null -> "未知"
                                    quality.isUsableForSizing -> "可更新"
                                    else -> "暂停更新（保留上次有效参考，不自动清零）"
                                },
                            )
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = RadarTextSecondary,
                        modifier = Modifier.weight(1f),
                    )
                    RadarPill(text = status.label.substringBefore("（"), tone = tone)
                }
                quality?.sources?.forEach { source ->
                    Text(
                        text = "  · ${sourceName(source.source)}：${source.status.label.substringBefore("（")} · ${source.note}",
                        style = MaterialTheme.typography.labelSmall,
                        color = RadarTextSecondary,
                    )
                }
            }
        }
        Text(
            text = "四维分为观察遥测，非交易许可信号；S1+ 仅为已持仓控仓参考，不构成买卖指令。",
            style = MaterialTheme.typography.labelSmall,
            color = RadarTextSecondary,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

private fun sourceName(source: String): String = when (source) {
    "price" -> "价格"
    "daily_candles" -> "日线"
    "funding" -> "资金费率"
    "fear_greed" -> "恐慌贪婪"
    "instrument_meta" -> "精度元数据"
    else -> source
}
