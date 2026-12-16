package com.cryptoradar.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.cryptoradar.app.data.local.AccountHistoryPolicy
import com.cryptoradar.app.domain.engine.AccountEquityHistoryAnalyzer
import com.cryptoradar.app.domain.model.AccountHistoryDeltaStatus
import com.cryptoradar.app.domain.model.AccountHistoryRange
import com.cryptoradar.app.domain.model.AccountHistoryView
import com.cryptoradar.app.domain.model.CompactAccountSnapshot
import com.cryptoradar.app.ui.components.RadarCardTitle
import com.cryptoradar.app.ui.components.RadarEmptyState
import com.cryptoradar.app.ui.components.RadarIcon
import com.cryptoradar.app.ui.components.RadarIconKind
import com.cryptoradar.app.ui.components.RadarPill
import com.cryptoradar.app.ui.components.RadarPressable
import com.cryptoradar.app.ui.components.RadarSurface
import com.cryptoradar.app.ui.theme.RadarAmber
import com.cryptoradar.app.ui.theme.RadarCardRaised
import com.cryptoradar.app.ui.theme.RadarChartGrid
import com.cryptoradar.app.ui.theme.RadarCrash
import com.cryptoradar.app.ui.theme.RadarEmerald
import com.cryptoradar.app.ui.theme.RadarOutline
import com.cryptoradar.app.ui.theme.RadarTextPrimary
import com.cryptoradar.app.ui.theme.RadarTextSecondary
import com.cryptoradar.app.ui.theme.RadiusChip
import com.cryptoradar.app.ui.theme.accentBorder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

private val HistoryTimeFormat: SimpleDateFormat
    get() = SimpleDateFormat("MM-dd HH:mm", Locale.CHINA)

/**
 * App 2.31: local account trajectory.
 *
 * Plots only the "已估值合计" recorded on this device. It is intentionally not
 * labelled as net worth or return: unpriced assets are excluded, and deposits,
 * withdrawals and trades are not separated. See [AccountEquityHistoryAnalyzer].
 */
@Composable
fun AccountHistoryCard(
    snapshots: List<CompactAccountSnapshot>,
    nowMillis: Long,
    connected: Boolean,
    onClearHistory: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    var rangeName by rememberSaveable { mutableStateOf(AccountHistoryRange.H24.name) }
    var showClearConfirm by remember { mutableStateOf(false) }
    val range = remember(rangeName) {
        runCatching { AccountHistoryRange.valueOf(rangeName) }.getOrDefault(AccountHistoryRange.H24)
    }
    val now = nowMillis.takeIf { it > 0L } ?: System.currentTimeMillis()
    val view = remember(snapshots, now, range) {
        AccountEquityHistoryAnalyzer.analyze(snapshots, now, range)
    }
    val hasUnpriced = view.unpricedPointCount > 0
    val status = when {
        !connected && snapshots.isNotEmpty() -> "历史记录" to RadarTextSecondary
        view.points.isEmpty() -> "待记录" to RadarTextSecondary
        hasUnpriced -> "含未估值点" to RadarAmber
        else -> "本机记录" to RadarEmerald
    }

    RadarSurface(modifier = modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            RadarIcon(kind = RadarIconKind.Chart, tint = RadarEmerald, plate = true)
            Spacer(Modifier.width(8.dp))
            RadarCardTitle("账户轨迹", modifier = Modifier.weight(1f))
            RadarPill(text = status.first, tone = status.second)
        }
        Text(
            "本机记录的已估值合计，不是完整净值，也不是收益率；曲线只用于观察变化方向。",
            style = MaterialTheme.typography.labelSmall,
            color = RadarTextSecondary,
        )
        if (!connected) {
            Text(
                "账户未连接：以下仅为本机历史记录，不代表当前账户状态。",
                style = MaterialTheme.typography.labelSmall,
                color = RadarAmber,
            )
        }

        RangeSelector(
            selected = range,
            onSelect = { rangeName = it.name },
        )

        if (view.points.size >= 2) {
            EquityCurve(view = view, modifier = Modifier.fillMaxWidth())
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    HistoryTimeFormat.format(Date(view.points.first().atMillis)),
                    style = MaterialTheme.typography.labelSmall,
                    color = RadarTextSecondary,
                )
                Text(
                    HistoryTimeFormat.format(Date(view.points.last().atMillis)),
                    style = MaterialTheme.typography.labelSmall,
                    color = RadarTextSecondary,
                )
            }
            EquitySummary(view = view)
        } else {
            val olderHistoryExists = view.points.isEmpty() && snapshots.isNotEmpty()
            RadarEmptyState(
                title = if (view.points.isEmpty()) "本区间暂无记录" else "仅 1 个记录点",
                description = when {
                    olderHistoryExists -> "本机已有更早记录，可切换更长区间查看；仅记录已连接账户的已估值合计。"
                    view.points.isEmpty() -> "连接只读账户并保持前台使用后会自动记录；可在上方切换区间。"
                    else -> "至少需要 2 个记录点才能绘制轨迹；继续使用后自动生成。"
                },
            )
        }

        if (hasUnpriced) {
            Text(
                "区间内有 ${view.unpricedPointCount} 个快照含未估值资产；未估值项不计入曲线，也不按 0 处理。",
                style = MaterialTheme.typography.labelSmall,
                color = RadarAmber,
            )
        }
        if (view.points.isNotEmpty()) {
            Text(
                "每约 ${AccountHistoryPolicy.MIN_SNAPSHOT_INTERVAL_MILLIS / 60_000} 分钟或权益变化 ≥ " +
                    "${String.format(Locale.US, "%.1f", AccountHistoryPolicy.SIGNIFICANT_CHANGE_RATIO * 100.0)}% 时记录一次；" +
                    "记录点最多 ${AccountHistoryPolicy.MAX_SNAPSHOTS} 个。",
                style = MaterialTheme.typography.labelSmall,
                color = RadarTextSecondary,
            )
            Text(
                view.note,
                style = MaterialTheme.typography.labelSmall,
                color = RadarTextSecondary,
            )
        }
        if (snapshots.isNotEmpty()) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = { showClearConfirm = true }) {
                    Text(
                        "清除本机轨迹",
                        style = MaterialTheme.typography.labelSmall,
                        color = RadarTextSecondary,
                    )
                }
            }
        }
    }
    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            title = { Text("清除本机账户历史") },
            text = {
                Text(
                    "将删除本机保存的账户快照轨迹与账户 AI 分析历史；不影响 OKX 连接、设置、评分或当前持仓。\n\n" +
                        "更换 OKX 账户后建议清除，避免不同账户的本机记录混合；清除后下一次账户同步会重新开始记录。",
                    style = MaterialTheme.typography.bodySmall,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showClearConfirm = false
                    onClearHistory()
                }) { Text("清除", color = RadarCrash) }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }) { Text("取消") }
            },
        )
    }
}

@Composable
private fun RangeSelector(
    selected: AccountHistoryRange,
    onSelect: (AccountHistoryRange) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        AccountHistoryRange.values().forEach { option ->
            val active = option == selected
            RadarPressable(onClick = { onSelect(option) }) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(RadiusChip))
                        .background(if (active) RadarEmerald.copy(alpha = 0.14f) else RadarCardRaised)
                        .border(
                            width = 1.dp,
                            color = if (active) accentBorder(RadarEmerald) else RadarOutline,
                            shape = RoundedCornerShape(RadiusChip),
                        )
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                ) {
                    Text(
                        text = option.label,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (active) RadarEmerald else RadarTextSecondary,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                    )
                }
            }
        }
    }
}

@Composable
private fun EquityCurve(
    view: AccountHistoryView,
    modifier: Modifier = Modifier,
) {
    val points = view.points
    val description = "账户已估值轨迹：${points.size} 个记录点，从 " +
        "${fmtUsdt(points.first().pricedEquityUsdt)} 到 ${fmtUsdt(points.last().pricedEquityUsdt)} USDT"
    Canvas(
        modifier = modifier
            .height(128.dp)
            .semantics { contentDescription = description },
    ) {
        val horizontalPad = 4.dp.toPx()
        val verticalPad = 8.dp.toPx()
        val usableWidth = (size.width - horizontalPad * 2f).coerceAtLeast(1f)
        val usableHeight = (size.height - verticalPad * 2f).coerceAtLeast(1f)
        val rawMin = view.lowUsdt ?: points.minOf { it.pricedEquityUsdt }
        val rawMax = view.highUsdt ?: points.maxOf { it.pricedEquityUsdt }
        val rawRange = (rawMax - rawMin).takeIf { it.isFinite() && it > 0.0 }
        val pad = rawRange?.let { it * 0.10 } ?: maxOf(abs(rawMax) * 0.01, 1.0)
        val low = rawMin - pad
        val high = rawMax + pad
        val valueSpan = (high - low).takeIf { it.isFinite() && it > 0.0 } ?: 1.0
        val timeStart = view.rangeStartMillis
        val timeSpan = (view.rangeEndMillis - timeStart).coerceAtLeast(1L).toDouble()

        fun xOf(millis: Long): Float {
            val fraction = ((millis - timeStart) / timeSpan).coerceIn(0.0, 1.0)
            return horizontalPad + fraction.toFloat() * usableWidth
        }

        fun yOf(equity: Double): Float {
            val fraction = ((high - equity) / valueSpan).coerceIn(0.0, 1.0)
            return verticalPad + fraction.toFloat() * usableHeight
        }

        // Three quiet horizontal guides keep the curve readable without axes chrome.
        for (i in 0..2) {
            val y = verticalPad + usableHeight * i / 2f
            drawLine(
                color = RadarChartGrid,
                start = Offset(horizontalPad, y),
                end = Offset(size.width - horizontalPad, y),
                strokeWidth = 1.dp.toPx(),
            )
        }

        val firstX = xOf(points.first().atMillis)
        val lastX = xOf(points.last().atMillis)
        val fillPath = Path().apply {
            moveTo(firstX, size.height)
            points.forEach { point ->
                lineTo(xOf(point.atMillis), yOf(point.pricedEquityUsdt))
            }
            lineTo(lastX, size.height)
            close()
        }
        drawPath(
            path = fillPath,
            brush = Brush.verticalGradient(
                colors = listOf(RadarEmerald.copy(alpha = 0.18f), Color.Transparent),
                startY = verticalPad,
                endY = size.height,
            ),
        )

        val linePath = Path().apply {
            moveTo(firstX, yOf(points.first().pricedEquityUsdt))
            points.drop(1).forEach { point ->
                lineTo(xOf(point.atMillis), yOf(point.pricedEquityUsdt))
            }
        }
        drawPath(
            path = linePath,
            color = RadarEmerald,
            style = Stroke(
                width = 2.dp.toPx(),
                cap = StrokeCap.Round,
                join = StrokeJoin.Round,
            ),
        )

        // Unpriced snapshots stay visible as amber dots but are not used for a delta.
        points.forEach { point ->
            if (point.hasUnpricedAssets) {
                drawCircle(
                    color = RadarAmber,
                    radius = 2.5.dp.toPx(),
                    center = Offset(xOf(point.atMillis), yOf(point.pricedEquityUsdt)),
                )
            }
        }
        val last = points.last()
        drawCircle(
            color = RadarTextPrimary,
            radius = 3.5.dp.toPx(),
            center = Offset(xOf(last.atMillis), yOf(last.pricedEquityUsdt)),
        )
    }
}

@Composable
private fun EquitySummary(view: AccountHistoryView) {
    val delta = view.deltaUsdt
    val deltaColor = when {
        delta == null -> RadarTextSecondary
        delta > 0.0 -> RadarEmerald
        delta < 0.0 -> RadarCrash
        else -> RadarTextPrimary
    }
    val deltaText = when (view.deltaStatus) {
        AccountHistoryDeltaStatus.KNOWN -> {
            val amount = String.format(Locale.US, "%+,.2f", delta ?: 0.0)
            val percent = view.deltaPercent?.let { String.format(Locale.US, " (%+.2f%%)", it * 100.0) }.orEmpty()
            "$amount$percent"
        }
        AccountHistoryDeltaStatus.INCOMPLETE_UNPRICED -> "— 未估值"
        AccountHistoryDeltaStatus.INSUFFICIENT_SAMPLE -> "— 样本不足"
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    "区间末已估值",
                    style = MaterialTheme.typography.labelSmall,
                    color = RadarTextSecondary,
                )
                Text(
                    "${fmtUsdt(view.lastUsdt ?: 0.0)} USDT",
                    style = MaterialTheme.typography.titleMedium,
                    color = RadarTextPrimary,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                Text(
                    "区间变化",
                    style = MaterialTheme.typography.labelSmall,
                    color = RadarTextSecondary,
                )
                Text(
                    deltaText,
                    style = MaterialTheme.typography.titleSmall,
                    color = deltaColor,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                "区间高 ${fmtUsdt(view.highUsdt ?: 0.0)}",
                style = MaterialTheme.typography.labelSmall,
                color = RadarTextSecondary,
            )
            Text(
                "区间低 ${fmtUsdt(view.lowUsdt ?: 0.0)}",
                style = MaterialTheme.typography.labelSmall,
                color = RadarTextSecondary,
            )
            Text(
                "${view.points.size} 点 · ${fmtSpan(view.spanMillis)}",
                style = MaterialTheme.typography.labelSmall,
                color = RadarTextSecondary,
            )
        }
        if (view.deltaStatus != AccountHistoryDeltaStatus.KNOWN) {
            Text(
                "端点数据不完整或样本不足，暂不计算区间变化；曲线仍展示已估值合计。",
                style = MaterialTheme.typography.labelSmall,
                color = RadarAmber,
            )
        }
    }
}

private fun fmtUsdt(value: Double): String = String.format(Locale.US, "%,.2f", value)

private fun fmtSpan(millis: Long): String {
    val minutes = millis.coerceAtLeast(0L) / 60_000L
    if (minutes < 1L) return "<1分钟"
    val days = minutes / 1_440L
    val hours = (minutes % 1_440L) / 60L
    val mins = minutes % 60L
    return when {
        days > 0L -> "${days}天${hours}小时"
        hours > 0L -> "${hours}小时${mins}分"
        else -> "${mins}分钟"
    }
}
