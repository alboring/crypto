package com.cryptoradar.app.domain.engine

import com.cryptoradar.app.domain.model.AssetCorrelationContext
import com.cryptoradar.app.domain.model.AnalysisModuleStatus
import com.cryptoradar.app.domain.model.CandlePoint
import com.cryptoradar.app.domain.model.PairCorrelation
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.sqrt

/**
 * Local return correlation over aligned UTC daily closes.
 * Log returns are used consistently; correlation is historical in the specified window only,
 * never causality and never extrapolated to future relationships.
 */
object AssetCorrelationAnalyzer {

    const val DEFAULT_WINDOW_DAYS = 30
    const val DEFAULT_MIN_SAMPLES = 20
    const val RETURN_TYPE = "log_return_close_to_close_1d_utc"
    private const val DAY_MILLIS = 24L * 60L * 60L * 1_000L

    fun analyze(
        requestedSymbols: List<String>,
        candlesBySymbol: Map<String, List<CandlePoint>>,
        nowMillis: Long,
        windowDays: Int = DEFAULT_WINDOW_DAYS,
        minSamples: Int = DEFAULT_MIN_SAMPLES,
    ): AssetCorrelationContext {
        val requested = requestedSymbols.map { it.trim().uppercase() }.filter { it.isNotEmpty() }.distinct()
        if (requested.size < 2) {
            return AssetCorrelationContext(
                status = AnalysisModuleStatus.INSUFFICIENT_SAMPLE,
                windowDays = windowDays,
                returnType = RETURN_TYPE,
                requestedSymbols = requested,
                coveredSymbols = requested.takeIf { it.isNotEmpty() && hasEnough(candlesBySymbol[it.first()], nowMillis, minSamples) } ?: emptyList(),
                missingSymbols = emptyList(),
                sampleCount = 0,
                coverageRatio = if (requested.isEmpty()) null else 0.0,
                pairs = emptyList(),
                note = if (requested.size < 2) "少于 2 个风险资产，不计算资产联动相关性"
                else "无足够日线样本",
            )
        }
        val returnsBySymbol = requested.associateWith { symbol ->
            dailyLogReturns(candlesBySymbol[symbol].orEmpty(), nowMillis)
        }
        val covered = requested.filter { (returnsBySymbol[it]?.size ?: 0) >= minSamples }
        val missing = requested.filter { it !in covered }
        val latestTs = returnsBySymbol.values.flatMap { it.keys }.maxOrNull()
        val windowCutoff = latestTs?.minus(windowDays.toLong() * DAY_MILLIS)
        val pairs = mutableListOf<PairCorrelation>()
        for (i in covered.indices) {
            for (j in i + 1 until covered.size) {
                val a = covered[i]
                val b = covered[j]
                val ra = returnsBySymbol.getValue(a)
                val rb = returnsBySymbol.getValue(b)
                val common = (ra.keys intersect rb.keys)
                    .filter { windowCutoff == null || it > windowCutoff }
                    .sorted()
                    .takeLast(windowDays)
                if (common.size < minSamples) {
                    pairs += PairCorrelation(
                        symbolA = a,
                        symbolB = b,
                        rho = null,
                        sampleCount = common.size,
                        windowDays = windowDays,
                        status = AnalysisModuleStatus.INSUFFICIENT_SAMPLE,
                        note = "对齐后有效收益样本 ${common.size} 个（至少需要 $minSamples 个）",
                    )
                } else {
                    val xs = common.map { ra.getValue(it) }
                    val ys = common.map { rb.getValue(it) }
                    val rho = pearson(xs, ys)
                    pairs += PairCorrelation(
                        symbolA = a,
                        symbolB = b,
                        rho = rho,
                        sampleCount = common.size,
                        windowDays = windowDays,
                        status = if (rho != null) AnalysisModuleStatus.PASS else AnalysisModuleStatus.INSUFFICIENT_SAMPLE,
                        note = if (rho != null) "对齐后 $windowDays 日窗口内 ${common.size} 个对齐样本；历史相关性不代表未来或因果"
                        else "收益序列方差为零或样本异常，无法计算相关系数",
                    )
                }
            }
        }
        val validPairs = pairs.filter { it.status == AnalysisModuleStatus.PASS && it.rho != null }
        val status = when {
            requested.size < 2 -> AnalysisModuleStatus.INSUFFICIENT_SAMPLE
            validPairs.isEmpty() -> AnalysisModuleStatus.INSUFFICIENT_SAMPLE
            missing.isEmpty() && validPairs.size == pairs.size -> AnalysisModuleStatus.PASS
            else -> AnalysisModuleStatus.PARTIAL
        }
        val sampleCount = validPairs.minOfOrNull { it.sampleCount } ?: 0
        return AssetCorrelationContext(
            status = status,
            windowDays = windowDays,
            returnType = RETURN_TYPE,
            requestedSymbols = requested,
            coveredSymbols = covered,
            missingSymbols = missing,
            sampleCount = sampleCount,
            coverageRatio = covered.size.toDouble() / requested.size.toDouble(),
            pairs = pairs,
            note = buildString {
                append("仅基于 UTC 日线对数收益率的 $windowDays 日窗口历史相关性，不代表因果或未来")
                if (missing.isNotEmpty()) append("；缺少足够日线的资产：${missing.joinToString("、")}（未覆盖，不冒充全组合）")
                if (validPairs.isEmpty()) append("；样本不足，不输出联动结论")
            },
        )
    }

    private fun hasEnough(candles: List<CandlePoint>?, nowMillis: Long, minSamples: Int): Boolean =
        dailyLogReturns(candles.orEmpty(), nowMillis).size >= minSamples

    private fun dailyLogReturns(candles: List<CandlePoint>, nowMillis: Long): Map<Long, Double> {
        if (candles.isEmpty()) return emptyMap()
        val closed = PitMarketNormalizer.filterClosedDailyBars(candles, nowMillis)
            .filter { it.close.isFinite() && it.close > 0.0 }
            .sortedBy { it.timestampMillis }
            .fold(mutableListOf<CandlePoint>()) { acc, point ->
                if (acc.isNotEmpty() && acc.last().timestampMillis == point.timestampMillis) acc[acc.lastIndex] = point
                else acc.add(point)
                acc
            }
        if (closed.size < 2) return emptyMap()
        val out = linkedMapOf<Long, Double>()
        for (i in 1 until closed.size) {
            val prev = closed[i - 1]
            val cur = closed[i]
            if (cur.timestampMillis - prev.timestampMillis != DAY_MILLIS) continue
            val r = ln(cur.close / prev.close)
            if (r.isFinite()) out[cur.timestampMillis] = r
        }
        return out
    }

    private fun pearson(xs: List<Double>, ys: List<Double>): Double? {
        if (xs.size != ys.size || xs.size < 2) return null
        val n = xs.size
        val meanX = xs.sum() / n
        val meanY = ys.sum() / n
        var num = 0.0
        var dx = 0.0
        var dy = 0.0
        for (i in 0 until n) {
            val ax = xs[i] - meanX
            val ay = ys[i] - meanY
            num += ax * ay
            dx += ax * ax
            dy += ay * ay
        }
        if (dx <= 1e-18 || dy <= 1e-18) return null
        val rho = num / sqrt(dx * dy)
        if (!rho.isFinite()) return null
        return rho.coerceIn(-1.0, 1.0).let { if (abs(it) < 1e-12) 0.0 else it }
    }
}
