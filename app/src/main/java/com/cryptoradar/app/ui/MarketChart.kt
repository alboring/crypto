package com.cryptoradar.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cryptoradar.app.R
import com.cryptoradar.app.domain.model.CandlePoint
import com.cryptoradar.app.ui.theme.RadarChartBackground
import com.cryptoradar.app.ui.theme.RadarChartClose
import com.cryptoradar.app.ui.theme.RadarChartGrid
import com.cryptoradar.app.ui.theme.RadarChartPlot
import com.cryptoradar.app.ui.theme.RadarChartSma
import com.cryptoradar.app.ui.theme.RadarCrash
import com.cryptoradar.app.ui.theme.RadarEmerald
import com.cryptoradar.app.ui.theme.RadarTextPrimary
import com.cryptoradar.app.ui.theme.RadarTextSecondary
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

private const val VisibleDays = 90
private const val SmaPeriod = 200
private val ChartHeight = 240.dp

private val chartDateFormat: SimpleDateFormat
    get() = SimpleDateFormat("MM-dd", Locale.getDefault())

/**
 * Displays the latest 90 daily closes and their rolling 200-day SMA.
 * SMA windows include history before the visible range; early samples use all available history.
 */
@Composable
fun MarketChart(
    dailyCandles: List<CandlePoint>,
    modifier: Modifier = Modifier,
    orderLevels: List<ChartOrderLevel> = emptyList(),
    isDistributionPlan: Boolean = false,
) {
    val chartData = remember(dailyCandles) { buildChartData(dailyCandles) }

    Surface(
        modifier = modifier.fillMaxWidth(),
        color = RadarChartBackground,
        contentColor = RadarTextPrimary,
        shape = MaterialTheme.shapes.large,
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = stringResource(R.string.chart_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = stringResource(
                    R.string.chart_subtitle,
                    chartData.candles.size,
                    VisibleDays,
                    SmaPeriod,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = RadarTextSecondary,
            )
            Spacer(modifier = Modifier.height(12.dp))

            if (chartData.candles.isEmpty()) {
                ChartPlaceholder(
                    title = stringResource(R.string.chart_empty_title),
                    message = stringResource(R.string.chart_empty_message),
                )
            } else {
                PriceEndpoints(chartData)
                Spacer(modifier = Modifier.height(12.dp))
                PricePlot(chartData, orderLevels, isDistributionPlan)
                Spacer(modifier = Modifier.height(10.dp))
                ChartLegend(chartData.hasPartialSma)
                if (chartData.hasPartialSma) {
                    Text(
                        text = stringResource(R.string.chart_partial_note),
                        modifier = Modifier.padding(top = 6.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = RadarTextSecondary,
                    )
                }
                if (chartData.candles.size == 1) {
                    Text(
                        text = stringResource(R.string.chart_single_point),
                        modifier = Modifier.padding(top = 6.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = RadarTextSecondary,
                    )
                }
            }
        }
    }
}

@Composable
private fun PriceEndpoints(chartData: MarketChartData) {
    val first = chartData.candles.first()
    val last = chartData.candles.last()
    val formatter = remember { chartDateFormat }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column {
            Text(
                text = stringResource(R.string.chart_first_day, formatter.format(Date(first.timestampMillis))),
                style = MaterialTheme.typography.labelSmall,
                color = RadarTextSecondary,
            )
            Text(
                text = formatPrice(first.close),
                style = MaterialTheme.typography.titleSmall,
                color = RadarTextPrimary,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(
                text = stringResource(R.string.chart_latest, formatter.format(Date(last.timestampMillis))),
                style = MaterialTheme.typography.labelSmall,
                color = RadarTextSecondary,
            )
            Text(
                text = formatPrice(last.close),
                style = MaterialTheme.typography.titleSmall,
                color = RadarChartClose,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

data class ChartOrderLevel(val price: Double, val label: String)

@Composable
private fun PricePlot(
    chartData: MarketChartData,
    orderLevels: List<ChartOrderLevel>,
    isDistributionPlan: Boolean,
) {
    val validOrderLevels = orderLevels.filter { it.price.isFinite() && it.price > 0.0 }
    val allValues = chartData.closes + chartData.smaValues + validOrderLevels.map { it.price }
    val rawMin = allValues.minOrNull() ?: 0.0
    val rawMax = allValues.maxOrNull() ?: 1.0
    val rawRange = rawMax - rawMin
    val verticalPadding = if (rawRange == 0.0) {
        maxOf(abs(rawMax) * 0.02, 0.00000001)
    } else {
        rawRange * 0.08
    }
    val minValue = rawMin - verticalPadding
    val maxValue = rawMax + verticalPadding
    val valueRange = (maxValue - minValue).takeIf { it > 0.0 } ?: 1.0

    Row(modifier = Modifier.fillMaxWidth()) {
        Canvas(
            modifier = Modifier
                .weight(1f)
                .height(ChartHeight)
                .padding(end = 8.dp),
        ) {
            val cornerRadius = CornerRadius(12.dp.toPx())
            drawRoundRect(
                color = RadarChartPlot,
                size = size,
                cornerRadius = cornerRadius,
            )

            val inset = 5.dp.toPx()
            val plotWidth = (size.width - inset * 2).coerceAtLeast(0f)
            val plotHeight = (size.height - inset * 2).coerceAtLeast(0f)
            if (plotWidth == 0f || plotHeight == 0f) return@Canvas

            fun yFor(value: Double): Float {
                val fraction = ((value - minValue) / valueRange).toFloat().coerceIn(0f, 1f)
                return inset + plotHeight * (1f - fraction)
            }

            val levelColor = if (isDistributionPlan) RadarCrash else RadarEmerald
            if (validOrderLevels.size >= 2) {
                val firstY = yFor(validOrderLevels.first().price)
                val lastY = yFor(validOrderLevels.last().price)
                drawRect(
                    color = levelColor.copy(alpha = 0.08f),
                    topLeft = Offset(inset, minOf(firstY, lastY)),
                    size = androidx.compose.ui.geometry.Size(plotWidth, kotlin.math.abs(lastY - firstY)),
                )
            }

            for (step in 0..4) {
                val fraction = step / 4f
                val x = inset + plotWidth * fraction
                val y = inset + plotHeight * fraction
                drawLine(
                    color = RadarChartGrid,
                    start = Offset(inset, y),
                    end = Offset(inset + plotWidth, y),
                    strokeWidth = 1.dp.toPx(),
                )
                drawLine(
                    color = RadarChartGrid,
                    start = Offset(x, inset),
                    end = Offset(x, inset + plotHeight),
                    strokeWidth = 1.dp.toPx(),
                )
            }

            fun pointAt(index: Int, value: Double): Offset {
                val xFraction = if (chartData.closes.size == 1) {
                    0.5f
                } else {
                    index / (chartData.closes.size - 1).toFloat()
                }
                val yFraction = ((value - minValue) / valueRange).toFloat().coerceIn(0f, 1f)
                return Offset(
                    x = inset + plotWidth * xFraction,
                    y = inset + plotHeight * (1f - yFraction),
                )
            }

            val closePath = Path()
            val smaPath = Path()
            chartData.closes.forEachIndexed { index, close ->
                val closeOffset = pointAt(index, close)
                val smaOffset = pointAt(index, chartData.smaValues[index])
                if (index == 0) {
                    closePath.moveTo(closeOffset.x, closeOffset.y)
                    smaPath.moveTo(smaOffset.x, smaOffset.y)
                } else {
                    closePath.lineTo(closeOffset.x, closeOffset.y)
                    smaPath.lineTo(smaOffset.x, smaOffset.y)
                }
            }

            drawPath(
                path = smaPath,
                color = RadarChartSma,
                style = Stroke(
                    width = 1.7.dp.toPx(),
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                    pathEffect = PathEffect.dashPathEffect(
                        intervals = floatArrayOf(8.dp.toPx(), 6.dp.toPx()),
                    ),
                ),
            )
            drawPath(
                path = closePath,
                color = RadarChartClose,
                style = Stroke(
                    width = 2.4.dp.toPx(),
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round,
                ),
            )

            if (chartData.closes.size == 1) {
                val point = pointAt(0, chartData.closes.single())
                drawCircle(color = RadarChartSma, radius = 6.dp.toPx(), center = point)
                drawCircle(color = RadarChartClose, radius = 4.dp.toPx(), center = point)
            } else {
                drawCircle(
                    color = RadarChartClose,
                    radius = 3.5.dp.toPx(),
                    center = pointAt(0, chartData.closes.first()),
                )
                drawCircle(
                    color = RadarChartClose,
                    radius = 4.dp.toPx(),
                    center = pointAt(chartData.closes.lastIndex, chartData.closes.last()),
                )
            }

            validOrderLevels.forEach { level ->
                val y = yFor(level.price)
                drawLine(
                    color = levelColor.copy(alpha = 0.9f),
                    start = Offset(inset, y),
                    end = Offset(inset + plotWidth, y),
                    strokeWidth = 1.2.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx())),
                )
                drawIntoCanvas { canvas ->
                    val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                        color = levelColor.toArgb()
                        textSize = 9.sp.toPx()
                        textAlign = android.graphics.Paint.Align.RIGHT
                        typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
                    }
                    canvas.nativeCanvas.drawText(
                        "${level.label} ${formatPrice(level.price)}",
                        size.width - 4.dp.toPx(),
                        (y - 3.dp.toPx()).coerceAtLeast(10.dp.toPx()),
                        paint,
                    )
                }
            }
        }

        Column(
            modifier = Modifier
                .width(72.dp)
                .height(ChartHeight),
            verticalArrangement = Arrangement.SpaceBetween,
            horizontalAlignment = Alignment.End,
        ) {
            for (step in 4 downTo 0) {
                val value = minValue + valueRange * (step / 4.0)
                Text(
                    text = formatPrice(value),
                    style = MaterialTheme.typography.labelSmall,
                    color = RadarTextSecondary,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun ChartLegend(hasPartialSma: Boolean) {
    Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Canvas(modifier = Modifier.width(24.dp).height(12.dp)) {
                drawLine(
                    color = RadarChartClose,
                    start = Offset(0f, size.height / 2),
                    end = Offset(size.width, size.height / 2),
                    strokeWidth = 2.4.dp.toPx(),
                    cap = StrokeCap.Round,
                )
            }
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = stringResource(R.string.chart_legend_close),
                style = MaterialTheme.typography.labelSmall,
                color = RadarTextPrimary,
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Canvas(modifier = Modifier.width(24.dp).height(12.dp)) {
                drawLine(
                    color = RadarChartSma,
                    start = Offset(0f, size.height / 2),
                    end = Offset(size.width, size.height / 2),
                    strokeWidth = 1.7.dp.toPx(),
                    cap = StrokeCap.Round,
                    pathEffect = PathEffect.dashPathEffect(
                        intervals = floatArrayOf(6.dp.toPx(), 4.dp.toPx()),
                    ),
                )
            }
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = stringResource(
                    R.string.chart_legend_sma,
                    SmaPeriod,
                    if (hasPartialSma) stringResource(R.string.chart_partial_suffix) else "",
                ),
                style = MaterialTheme.typography.labelSmall,
                color = RadarTextPrimary,
            )
        }
    }
}

@Composable
private fun ChartPlaceholder(title: String, message: String) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .height(ChartHeight),
        color = RadarChartPlot,
        shape = MaterialTheme.shapes.medium,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = RadarTextPrimary,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = RadarTextSecondary,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

private data class MarketChartData(
    val candles: List<CandlePoint> = emptyList(),
    val closes: List<Double> = emptyList(),
    val smaValues: List<Double> = emptyList(),
    val hasPartialSma: Boolean = false,
)

private fun buildChartData(dailyCandles: List<CandlePoint>): MarketChartData {
    val candles = dailyCandles
        .asSequence()
        .filter { it.close.isFinite() && it.close > 0.0 }
        .sortedBy { it.timestampMillis }
        .toList()
    if (candles.isEmpty()) return MarketChartData()

    val firstVisibleIndex = (candles.size - VisibleDays).coerceAtLeast(0)
    val visibleCandles = candles.subList(firstVisibleIndex, candles.size).toList()
    val smaValues = ArrayList<Double>(visibleCandles.size)
    var windowSum = 0.0

    candles.forEachIndexed { index, candle ->
        windowSum += candle.close
        if (index >= SmaPeriod) {
            windowSum -= candles[index - SmaPeriod].close
        }
        if (index >= firstVisibleIndex) {
            val sampleCount = minOf(index + 1, SmaPeriod)
            smaValues += windowSum / sampleCount
        }
    }

    return MarketChartData(
        candles = visibleCandles,
        closes = visibleCandles.map { it.close },
        smaValues = smaValues,
        hasPartialSma = firstVisibleIndex < SmaPeriod - 1,
    )
}

private fun formatPrice(value: Double): String {
    if (!value.isFinite()) return "—"
    val absoluteValue = abs(value)
    val formatted = when {
        absoluteValue >= 1_000_000_000_000.0 ||
            (absoluteValue > 0.0 && absoluteValue < 0.00000001) -> {
            String.format(Locale.US, "%.3e", value)
        }
        absoluteValue >= 1_000.0 -> String.format(Locale.US, "%,.2f", value)
        absoluteValue >= 1.0 -> String.format(Locale.US, "%.4f", value)
        absoluteValue >= 0.01 -> String.format(Locale.US, "%.6f", value)
        else -> String.format(Locale.US, "%.8f", value)
    }
    return if (formatted.contains('.') && !formatted.contains('e', ignoreCase = true)) {
        formatted.trimEnd('0').trimEnd('.')
    } else {
        formatted
    }
}
